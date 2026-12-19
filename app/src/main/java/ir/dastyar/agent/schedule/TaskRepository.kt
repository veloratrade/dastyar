package ir.dastyar.agent.schedule

import ir.dastyar.agent.schedule.db.EventEntity
import ir.dastyar.agent.schedule.db.RunEntity
import ir.dastyar.agent.schedule.db.Sealer
import ir.dastyar.agent.schedule.db.TaskEntity
import ir.dastyar.agent.schedule.db.TaskStore
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/**
 * ۲.۲۸: منطق ماندگاری کار (منطق خالص روی [TaskStore]؛ با تست JVM روی MemoryTaskStore):
 * ساختن، لغو، گرفتن اجرا (CAS + کلید یکتای (task_id, occurrence_at))، پایان اجرا و occurrence بعدی، دوباره امتحان،
 * بازیابی اجرای یتیم (هرگز دوباره شماره‌گیری نمی‌شود)، و محاسبه‌ی دوباره بعد از تغییر منطقه/ساعت.
 */
class TaskRepository(
    private val store: TaskStore,
    private val sealer: Sealer,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val owner: String = "owner"
) {
    sealed class Claim {
        data class Ok(val task: Task, val run: RunEntity) : Claim()
        /** همین occurrence قبلاً گرفته شده (آلارم دوباره، boot + آلارم، …) */
        object Duplicate : Claim()
        /** کار لغو شده/تمام شده، یا آلارمِ occurrence قدیمی */
        data class NotRunnable(val why: String) : Claim()
    }

    data class Outcome(val state: RunState, val stage: RunStage = RunStage.NONE, val evidence: String = "NONE",
                       val summary: String = "", val error: String? = null, val verified: Boolean = false)

    private fun ev(taskId: String, event: String, actor: Actor = Actor.SYSTEM, detail: String = "") =
        EventEntity(taskId = taskId, at = clock(), event = event, actor = actor.name, detail = detail.take(120))

    fun decorate(e: TaskEntity): Task = Task(e, CallParams.fromJson(sealer.open(e.paramsEnc)), sealer.open(e.sourceTextEnc), sealer.open(e.lastResultEnc))

    /** مجوز کار (ممیزی S-T2): بسته به نوع عملیات + شماره + هدف + شناسه و نسخه‌ی کار. هر ویرایش هدف/شماره آن را باطل می‌کند. */
    fun authFor(id: String, version: Int, op: OpType, p: CallParams): String =
        sealer.mac("$id|$version|${op.name}|${ir.dastyar.agent.PhoneUtil.international(p.number)}|${p.goal}")

    fun authValid(t: Task): Boolean {
        val p = t.params ?: return false
        return t.policy == ConfirmPolicy.PREAUTHORIZED && t.e.authHash != null && t.e.authHash == authFor(t.id, t.e.version, t.op, p)
    }

    /** اولین occurrence (UTC ms)؛ null یعنی در گذشته است */
    fun firstOccurrence(d: TaskDraft, now: Long = clock()): Long? {
        if (d.anchor == Anchor.ABSOLUTE) return d.absoluteAt?.takeIf { it > now }
        return Recurrence.nextInstant(d.recurrence, d.firstDate, d.wall, ZoneId.of(d.zoneId), now)
    }

    suspend fun create(d: TaskDraft): Task? {
        val now = clock()
        val first = firstOccurrence(d, now) ?: return null
        val id = UUID.randomUUID().toString()
        val e0 = TaskEntity(
            id = id, ownerId = owner, createdAt = now, updatedAt = now, version = 1, opType = d.op.name,
            paramsEnc = sealer.seal(d.params.toJson()), zoneId = d.zoneId, wallTime = d.wall.toString(), firstDate = d.firstDate.toString(),
            anchor = d.anchor.name, recurrence = d.recurrence.encode(), nextRunAt = first, fireAt = first, status = TaskStatus.SCHEDULED.name,
            precision = d.precision.name, confirmPolicy = d.policy.name, authHash = null, graceMs = d.graceMs, retryMax = 0,
            source = d.actor.name, sourceTextEnc = d.sourceText.takeIf { it.isNotBlank() }?.let { sealer.seal(it.take(300)) },
            lastResultEnc = null, lastError = null, lastRunAt = null)
        val e = if (d.policy == ConfirmPolicy.PREAUTHORIZED) e0.copy(authHash = authFor(id, 1, d.op, d.params)) else e0
        store.tx {
            store.insertTask(e)
            store.addEvent(ev(id, "CREATED", d.actor, "${d.op.name} ${d.recurrence.encode()} ${d.anchor.name}"))
            store.addEvent(ev(id, "CONFIRMED", d.actor, d.policy.name))
        }
        return decorate(e)
    }

    suspend fun get(id: String): Task? = store.task(id)?.let { decorate(it) }
    suspend fun all(): List<Task> = store.allTasks().map { decorate(it) }
    suspend fun active(): List<Task> = all().filter { it.status.active }
    suspend fun runs(id: String, limit: Int = 20) = store.runs(id, limit)
    suspend fun events(id: String, limit: Int = 50) = store.events(id, limit)
    fun runSummary(r: RunEntity): String? = sealer.open(r.resultEnc)

    suspend fun cancel(id: String, actor: Actor): Task? = store.tx {
        val e = store.task(id) ?: return@tx null
        val st = TaskStatus.valueOf(e.status)
        if (st == TaskStatus.CANCELLED) return@tx decorate(e)
        if (!st.active && st != TaskStatus.PAUSED && st != TaskStatus.NEEDS_USER && st != TaskStatus.BLOCKED_BY_PERMISSION) return@tx null
        // RUNNING: تماسی که همین الان زده شده قطع نمی‌شود؛ فقط occurrence بعدی دیگر نیست
        val u = e.copy(status = TaskStatus.CANCELLED.name, fireAt = null,
            updatedAt = clock(), version = e.version + 1, authHash = null)
        store.updateTask(u)
        store.addEvent(ev(id, "CANCELLED", actor, st.name))
        decorate(u)
    }

    /** گام ۱ و ۲ اجرا: بازیابی و وضعیت (CAS). occurrence = next_run_at همان لحظه‌ای که آلارم برایش گذاشته شده بود. */
    suspend fun claim(id: String, occurrence: Long): Claim = store.tx {
        val now = clock()
        val e = store.task(id) ?: return@tx Claim.NotRunnable("NOT_FOUND")
        val st = TaskStatus.valueOf(e.status)
        if (st != TaskStatus.SCHEDULED && st != TaskStatus.RETRY_PENDING) return@tx if (st == TaskStatus.RUNNING && e.nextRunAt == occurrence) Claim.Duplicate else Claim.NotRunnable(st.name)
        if (e.nextRunAt != occurrence) return@tx Claim.NotRunnable("STALE_OCCURRENCE")
        val existing = store.run(id, occurrence)
        val run: RunEntity
        if (existing != null) {
            if (existing.state != RunState.RETRY_PENDING.name) return@tx Claim.Duplicate
            run = existing.copy(state = RunState.RUNNING.name, startedAt = now, firedAt = now, attempt = existing.attempt + 1)
            store.updateRun(run)
        } else {
            run = RunEntity(UUID.randomUUID().toString(), id, occurrence, now, now, null, 1, RunState.RUNNING.name, RunStage.NONE.name, false, "NONE", null, null)
            if (!store.insertRun(run)) return@tx Claim.Duplicate
        }
        val u = e.copy(status = TaskStatus.RUNNING.name, updatedAt = now)
        store.updateTask(u)
        store.addEvent(ev(id, "RUN_STARTED", detail = "attempt ${run.attempt}"))
        Claim.Ok(decorate(u), run)
    }

    /** گام ۸: وضعیت. تکراری ⇒ occurrence بعدی و SCHEDULED؛ یک‌باره ⇒ وضعیت پایانی. خروجی: کار به‌روز (اگر SCHEDULED است، آلارم بگذار). */
    suspend fun finish(taskId: String, runId: String, o: Outcome): Task? = store.tx {
        val now = clock()
        val e = store.task(taskId) ?: return@tx null
        val r = store.runs(taskId, 200).firstOrNull { it.id == runId }
        if (r != null) store.updateRun(r.copy(finishedAt = now, state = o.state.name, stage = o.stage.name, evidence = o.evidence.take(40), verified = o.verified,
            resultEnc = o.summary.takeIf { it.isNotBlank() }?.let { sealer.seal(it.take(500)) }, errorCode = o.error?.take(60)))
        val occ = r?.occurrenceAt ?: e.nextRunAt ?: now
        val rec = Recurrence.decode(e.recurrence)
        val cancelled = e.status == TaskStatus.CANCELLED.name
        val next = if (!cancelled && rec.repeating) nextFor(e, maxOf(occ, now)) else null
        val status = when {
            cancelled -> TaskStatus.CANCELLED
            next != null -> TaskStatus.SCHEDULED
            else -> when (o.state) {
                RunState.COMPLETED -> TaskStatus.COMPLETED
                RunState.EXPIRED -> TaskStatus.EXPIRED
                RunState.BLOCKED_BY_PERMISSION -> TaskStatus.BLOCKED_BY_PERMISSION
                RunState.NEEDS_USER -> TaskStatus.NEEDS_USER
                RunState.CANCELLED -> TaskStatus.CANCELLED
                else -> TaskStatus.FAILED
            }
        }
        val u = e.copy(status = status.name, nextRunAt = if (status == TaskStatus.SCHEDULED) next else e.nextRunAt,
            fireAt = if (status == TaskStatus.SCHEDULED) next else null, updatedAt = now,
            lastResultEnc = o.summary.takeIf { it.isNotBlank() }?.let { sealer.seal(it.take(500)) } ?: e.lastResultEnc,
            lastError = o.error, lastRunAt = now)
        store.updateTask(u)
        store.addEvent(ev(taskId, "RUN_FINISHED", detail = "${o.state.name}/${o.stage.name}${o.error?.let { " $it" } ?: ""}"))
        decorate(u)
    }

    /** پیش از شماره‌گیری کار ممکن نبود (در حال تماس): همان occurrence دوباره در [fireAt]. فقط برای مرحله‌ی NONE. */
    suspend fun retryLater(taskId: String, runId: String, fireAt: Long, code: String): Task? = store.tx {
        val e = store.task(taskId) ?: return@tx null
        val r = store.runs(taskId, 200).firstOrNull { it.id == runId } ?: return@tx null
        if (r.stage != RunStage.NONE.name) return@tx null
        store.updateRun(r.copy(state = RunState.RETRY_PENDING.name, errorCode = code))
        if (e.status == TaskStatus.CANCELLED.name) return@tx decorate(e)
        val u = e.copy(status = TaskStatus.RETRY_PENDING.name, fireAt = fireAt, updatedAt = clock(), lastError = code)
        store.updateTask(u)
        store.addEvent(ev(taskId, "RETRY_PENDING", detail = code))
        decorate(u)
    }

    /** آلارم زودتر از موعد رسید (ساعت دستگاه عقب رفت): کار دست نمی‌خورد، فقط آلارم دوباره */
    suspend fun tooEarly(taskId: String): Task? = store.task(taskId)?.let { decorate(it) }

    private fun nextFor(e: TaskEntity, after: Long): Long? {
        if (e.anchor == Anchor.ABSOLUTE.name && !Recurrence.decode(e.recurrence).repeating) return null
        val z = try { ZoneId.of(e.zoneId) } catch (_: Exception) { zone() }
        return Recurrence.nextInstant(Recurrence.decode(e.recurrence), LocalDate.parse(e.firstDate), LocalTime.parse(e.wallTime), z, after)
    }

    /**
     * بعد از مرگ فرایند یا ری‌استارت: اجرایی که RUNNING مانده (بیش از [staleMs]) ⇒ FAILED(INTERRUPTED).
     * **تماس دوباره زده نمی‌شود** (ممیزی S-T7، سناریوی ۱۳)؛ کار تکراری به occurrence بعدی می‌رود.
     */
    suspend fun recoverOrphans(processStart: Long, staleMs: Long = 10 * 60_000L): List<Task> {
        val now = clock()
        val out = ArrayList<Task>()
        for (r in store.runsInState(RunState.RUNNING.name)) {
            // اجرایی که همین فرایند شروع کرده و هنوز تازه است یتیم نیست (گیرنده‌ی آلارم ممکن است هم‌زمان با شروع اپ در حال اجرا باشد)
            if (r.startedAt >= processStart && now - r.startedAt < staleMs) continue
            finish(r.taskId, r.id, Outcome(RunState.FAILED, RunStage.valueOf(r.stage), r.evidence, "اجرا وسط کار قطع شد (برنامه بسته شد یا گوشی ری‌استارت شد)؛ دوباره امتحان نشد.", "INTERRUPTED"))?.let { out.add(it) }
        }
        return out
    }

    /**
     * تغییر منطقه‌ی زمانی یا ساعت دستگاه: کار WALL («۷ صبح») در منطقه‌ی تازه‌ی دستگاه دوباره حساب می‌شود؛ کار ABSOLUTE جابه‌جا نمی‌شود.
     * خروجی: کارهای فعال (برای آلارم دوباره).
     */
    suspend fun onClockOrZoneChange(): List<Task> = store.tx {
        val now = clock()
        val z = zone()
        val out = ArrayList<Task>()
        for (e in store.allTasks()) {
            val st = TaskStatus.valueOf(e.status)
            if (st != TaskStatus.SCHEDULED && st != TaskStatus.RETRY_PENDING) continue
            if (e.anchor == Anchor.WALL.name && st == TaskStatus.SCHEDULED) {
                val rec = Recurrence.decode(e.recurrence)
                val next = if (rec.repeating) Recurrence.nextInstant(rec, LocalDate.parse(e.firstDate), LocalTime.parse(e.wallTime), z, now - 1)
                    else ZonedDateTime.of(LocalDate.parse(e.firstDate), LocalTime.parse(e.wallTime), z).toInstant().toEpochMilli()
                if (next != null && (next != e.nextRunAt || e.zoneId != z.id)) {
                    val u = e.copy(zoneId = z.id, nextRunAt = next, fireAt = next, updatedAt = now)
                    store.updateTask(u)
                    store.addEvent(ev(e.id, "RESCHEDULED", detail = "zone ${e.zoneId}→${z.id}"))
                    out.add(decorate(u)); continue
                }
            }
            out.add(decorate(e))
        }
        out
    }

    /** نوشتن مرحله‌ی دیرتر (مثلاً پایان تماس) روی اجرای تمام‌شده؛ مرحله هرگز پایین نمی‌آید */
    suspend fun upgradeStage(taskId: String, runId: String, stage: RunStage, evidence: String, summary: String?): Unit = store.tx {
        val r = store.runs(taskId, 200).firstOrNull { it.id == runId } ?: return@tx
        if (RunStage.valueOf(r.stage).ordinal >= stage.ordinal) return@tx
        store.updateRun(r.copy(stage = stage.name, evidence = evidence.take(40), verified = true,
            resultEnc = summary?.let { sealer.seal(it.take(500)) } ?: r.resultEnc))
        store.task(taskId)?.let { e -> if (summary != null) store.updateTask(e.copy(lastResultEnc = sealer.seal(summary.take(500)), updatedAt = clock())) }
        store.addEvent(ev(taskId, "STAGE", detail = stage.name))
    }
}
