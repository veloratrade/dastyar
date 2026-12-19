package ir.dastyar.agent.schedule.run

import ir.dastyar.agent.ActionExecutor
import ir.dastyar.agent.AgentService
import ir.dastyar.agent.CallGuard
import ir.dastyar.agent.CallIntent
import ir.dastyar.agent.FinishGate
import ir.dastyar.agent.PhoneUtil
import ir.dastyar.agent.SafetyGuard
import ir.dastyar.agent.schedule.Actor
import ir.dastyar.agent.schedule.CallParams
import ir.dastyar.agent.schedule.Precision
import ir.dastyar.agent.schedule.Recurrence
import ir.dastyar.agent.schedule.SimPolicy
import ir.dastyar.agent.schedule.TaskPlanner
import ir.dastyar.agent.schedule.TimeExprFa
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * ۲.۲۸ (P2): زمان‌بندی تماس هنگام دستور کاربر. مخاطب همین الان حل می‌شود (MULTIPLE ⇒ سؤال)، کارت تأیید «کی + کِی دقیق» نشان داده
 * می‌شود (همیشه؛ تأییدهای قبلی ConfirmScope و «آره»ی ask_user روی آن اثر ندارند — ممیزی S-T3)، بعد ذخیره و آلارم.
 */
class ScheduleActions(private val service: AgentService) {
    private val ctx get() = service.applicationContext
    /** گفتار جواب آخرین زمان‌بندی موفق (برای مسیر محلی) */
    @Volatile var lastSpeech: String = ""
        private set

    /** ۲.۲۸.۱: کار منتظر جواب «با کدوم سیم‌کارت؟» (مسیر محلی و مدل هر دو) */
    data class PendingSim(val call: CallIntent.Call, val at: TimeExprFa.Result.At, val choice: Int, val actor: Actor, val source: String,
                          val sims: List<ir.dastyar.agent.SimChoice.Sim>, val suggested: ir.dastyar.agent.SimChoice.Sim?, val time: Long)
    @Volatile var pendingSim: PendingSim? = null
    fun pendingSimValid(now: Long = System.currentTimeMillis()) = pendingSim?.let { now - it.time < SIM_WAIT_MS } == true
    /** ۲.۲۸.۱: پیشنهاد «این سیم رو برای تماس‌های ولورا یادم بمونه؟» بعد از انتخاب سیم */
    @Volatile var rememberOffer: Pair<ir.dastyar.agent.SimChoice.Sim, Long>? = null
    /** لحظه‌ی آخرین زمان‌بندیِ تأییدشده (ذخیره + آلارم) — برای ClaimGuard */
    @Volatile var lastCreatedAt: Long = 0L

    companion object {
        const val SIM_WAIT_MS = 3 * 60_000L
        const val NEED_SIM = "NEED_SIM"
        const val FAILED_SAVE = "FAILED_SAVE"
    }

    suspend fun schedule(call: CallIntent.Call, at: TimeExprFa.Result.At, choice: Int, actor: Actor, source: String,
                         simRef: ir.dastyar.agent.SimChoice.Ref? = null, simPicked: ir.dastyar.agent.SimChoice.Sim? = null): String {
        val now = LocalDateTime.now()
        if (ir.dastyar.agent.schedule.ModelWhen.tooSoon(at, now)) { Schedule.log("reject when=too-soon"); return "PAST: این زمان گذشته یا همین الان است؛ از کاربر زمان آینده را بپرس." }
        if (Duration.between(now, at.at).toDays() > 366) return "TOO_FAR: بیش از یک سال بعد زمان‌بندی نمی‌شود."
        val (num, msg) = service.actions.comm.resolve(call.who, choice)
        if (num == null) return msg ?: "خطا"
        // مخاطب بی LOOKUP_KEY مثل شماره‌ی خام رفتار می‌کند (در لحظه‌ی اجرا لمس لازم است)
        val raw = PhoneUtil.looksLikeNumber(call.who) || num.lookupKey.isBlank()
        // ۲.۲۸.۱: سیم‌کارت. صریح (در جمله یا جواب سؤال) ← سیمِ ذخیره‌شده‌ی ولورا ← اگر گوشی «هر بار بپرس» است: یک سؤال
        var sims = ir.dastyar.agent.SimProbe.list(ctx)
        if (sims == null && (simRef != null || PermissionProbe.sim(ctx) == SimPolicy.Verdict.NEEDS_USER))
            if (ir.dastyar.agent.HelperActivity.ensure(service, "برای انتخاب سیم‌کارت تماس، ولورا به اجازه‌ی «وضعیت تلفن» نیاز دارد (به محتوای تماس دسترسی ندارد).", android.Manifest.permission.READ_PHONE_STATE))
                sims = ir.dastyar.agent.SimProbe.list(ctx)
        val saved = sims?.let { ir.dastyar.agent.SimChoice.findSaved(service.prefs.callSim, it) }
        val needs = ir.dastyar.agent.SimProbe.needsChoice(ctx, sims)
        val sim: ir.dastyar.agent.SimChoice.Sim? = simPicked ?: when {
            simRef != null && sims != null -> ir.dastyar.agent.SimChoice.resolve(simRef, sims, saved) ?: run {
                pendingSim = PendingSim(call, at, choice, actor, source, sims!!, saved, System.currentTimeMillis())
                val (q, _) = ir.dastyar.agent.SimChoice.question(sims!!, saved)
                Schedule.log("sim decision=ask(unmatched-ref) sims=${sims!!.size}")
                return "$NEED_SIM: $q — با ask_user همین را بپرس و بعد schedule_task را با sim (شماره‌ی شکاف یا اسم اپراتور) دوباره بزن."
            }
            saved != null && needs -> saved
            needs -> {
                pendingSim = PendingSim(call, at, choice, actor, source, sims!!, null, System.currentTimeMillis())
                val (q, _) = ir.dastyar.agent.SimChoice.question(sims!!, null)
                Schedule.log("sim decision=ask sims=${sims!!.size}")
                return "$NEED_SIM: $q — با ask_user همین را بپرس و بعد schedule_task را با sim (شماره‌ی شکاف یا اسم اپراتور) دوباره بزن."
            }
            else -> null
        }
        Schedule.log("sim decision=${when { sim == null -> if (needs) "none" else "phone-default"; simPicked != null || simRef != null -> "chosen-slot${sim.slot}"; else -> "velora-saved-slot${sim.slot}" }}")
        val params = CallParams(num.name, num.type, num.number, CallParams.hashNumber(num.number), num.lookupKey, raw,
            simSlot = sim?.slot ?: 0, simAccountComponent = sim?.accountComponent.orEmpty(), simAccountId = sim?.accountId.orEmpty(), simCarrier = sim?.carrier.orEmpty())
        val exact = AlarmScheduler.canExact(ctx)
        val zone = ZoneId.systemDefault()
        val draft = TaskPlanner.draft(call, params, at, zone, exact, actor, source)
        val simWarn = sim == null && PermissionProbe.sim(ctx) == SimPolicy.Verdict.NEEDS_USER
        val card = TaskPlanner.card(draft, at.at, now, simWarn)
        val ok = service.overlay.askConfirmation(card.text, card.speech, SafetyGuard.Risk.CALL, card.desc, card.detail)
        if (!ok) { Schedule.log("confirm card rejected"); return ActionExecutor.REJECTED }
        // ۲.۲۸.۱: فقط بعد از ذخیره + آلارم + بازخوانی «زمان‌بندی کردم» گفته می‌شود
        val repo = Schedule.repo(ctx)
        val t = repo.create(draft) ?: run { Schedule.log("create failed (past)"); return "PAST: این زمان گذشته است." }
        val prec = AlarmScheduler.arm(ctx, t)
        val check = repo.get(t.id)
        val okSaved = prec != null && check != null && check.status.active && (check.e.nextRunAt ?: 0L) > System.currentTimeMillis() + 30_000L && AlarmScheduler.isArmed(ctx, t.id)
        if (!okSaved) {
            Schedule.log("create ${Schedule.short(t.id)} verify FAILED armed=${prec != null} active=${check?.status?.active} ahead=${((check?.e?.nextRunAt ?: 0L) - System.currentTimeMillis()) / 1000}s")
            try { repo.cancel(t.id, Actor.SYSTEM); AlarmScheduler.disarm(ctx, t.id) } catch (_: Throwable) {}
            return "$FAILED_SAVE: کار ذخیره یا آلارمش ثبت نشد؛ چیزی زمان‌بندی نشد. صادقانه به کاربر بگو زمان‌بندی نشد."
        }
        val (reply, sp) = TaskPlanner.reply(draft, at.at, now, prec == Precision.EXACT)
        lastSpeech = sp
        lastCreatedAt = System.currentTimeMillis()
        val extra = buildString {
            if (!ScheduleNotifier.enabled(ctx)) append(" اعلان‌های ولورا خاموش است؛ نتیجه فقط در «کارهای زمان‌بندی‌شده» دیده می‌شود.")
            if (simWarn) append(" سیم‌کارت پیش‌فرض تماس تنظیم نیست و سیم‌ها خوانده نشد؛ آن موقع فقط خبرت می‌کنم.")
            // سیم را خود کاربر همین الان انتخاب کرد و ولورا هنوز سیم ذخیره‌شده ندارد: یک پیشنهاد
            if (sim != null && (simPicked != null || simRef != null) && service.prefs.callSim.isBlank()) {
                rememberOffer = sim to System.currentTimeMillis()
                append(" ${sim.label()} رو برای تماس‌های ولورا یادم بمونه؟")
            }
        }
        Schedule.log("created ${Schedule.short(t.id)} op=${t.op} rec=${t.e.recurrence} anchor=${t.e.anchor} in ${(t.e.nextRunAt!! - System.currentTimeMillis()) / 1000}s precision=$prec policy=${t.policy} sim=${sim?.let { "slot${it.slot}" } ?: "default"} verified=true")
        return "${FinishGate.VERIFIED} SCHEDULED ${Schedule.short(t.id)}: $reply$extra"
    }

    /** جواب «با کدوم سیم‌کارت؟» (null = جواب سیم نبود) */
    suspend fun answerSim(answer: String): String? {
        val p = pendingSim?.takeIf { pendingSimValid() } ?: return null
        val ref = ir.dastyar.agent.SimChoice.parseAnswer(answer, p.sims.map { it.carrier }) ?: return null
        val sim = ir.dastyar.agent.SimChoice.resolve(ref, p.sims, p.suggested)
        Schedule.log("sim answer ref=${ref.javaClass.simpleName} matched=${sim?.let { "slot${it.slot}" } ?: "none"}")
        if (sim == null) { pendingSim = p.copy(time = System.currentTimeMillis()); return "$NEED_SIM: " + ir.dastyar.agent.SimChoice.question(p.sims, p.suggested).first }
        pendingSim = null
        return schedule(p.call, p.at, p.choice, p.actor, p.source, simPicked = sim)
    }

    /** متن جواب کاربر از نتیجه‌ی موفق */
    fun replyOf(result: String): String = result.substringAfter(": ", result)

    private fun recurrenceArg(a: JSONObject, at: LocalDateTime): Recurrence {
        val r = a.optString("recurrence").lowercase()
        if (r == "daily") return Recurrence.DAILY
        if (r != "weekly") return Recurrence.NONE
        val names = a.optString("weekdays").lowercase().split(',', ' ', '،').map { it.trim() }.filter { it.isNotBlank() }
        val days = names.mapNotNull { n -> DayOfWeek.values().firstOrNull { it.name.lowercase().startsWith(n.take(3)) } }.toMutableSet()
        if (days.isEmpty()) days.add(at.dayOfWeek)
        return Recurrence(Recurrence.Kind.WEEKLY, days)
    }

    /** ابزار مدل schedule_task: فقط وقتی خود درخواست کاربر دستور تماس + زمان دارد (ممیزی S-T4: محتوای صفحه/پیام کار نمی‌سازد) */
    suspend fun fromModel(a: JSONObject): String {
        val req = service.actions.calls.request.ifBlank { service.currentRequest }
        val reqN = ir.dastyar.agent.CallNorm.normalize(req).text
        if (!ir.dastyar.agent.CallNorm.mentionsCall(req) || (!TimeExprFa.mentionsTime(reqN) && !TimeExprFa.mentionsTime(req)))
            return "NO_SCHEDULE_COMMAND: درخواست خود کاربر دستور تماس با زمان آینده ندارد؛ چیزی زمان‌بندی نشد. فقط به دستور صریح کاربر زمان‌بندی کن."
        val who = a.optString("who").trim()
        if (who.isBlank()) return "خطا: who خالی است."
        val smart = a.optString("op") == "smart_call" && a.optString("goal").isNotBlank()
        val now = LocalDateTime.now()
        // ۲.۲۸.۱: زمانِ جمله‌ی خود کاربر مقدم بر when مدل؛ when نزدیکِ «الان» پذیرفته نمی‌شود؛ زمانِ نامعلوم هرگز «الان» نمی‌شود
        val (res0, why) = ir.dastyar.agent.schedule.ModelWhen.reconcile(req, a.optString("when"), a.optString("time_text"), now)
        val res = if (res0 is TimeExprFa.Result.At && why == "model-when") res0.copy(rec = when (val r = recurrenceArg(a, res0.at)) {
            Recurrence.DAILY -> TimeExprFa.Rec.Daily; Recurrence.NONE -> TimeExprFa.Rec.None; else -> TimeExprFa.Rec.Weekly(r.days) }) else res0
        Schedule.log("model schedule_task time=$why result=${res.javaClass.simpleName}")
        val simRef = a.optString("sim").takeIf { it.isNotBlank() }?.let { ir.dastyar.agent.SimChoice.parseAnswer(it) }
            ?: ir.dastyar.agent.CallNorm.normalize(req).sim
        return when (res) {
            is TimeExprFa.Result.At -> schedule(CallIntent.Call(who, if (smart) a.optString("goal") else ""), res, a.optInt("choice", 0), Actor.USER_VOICE, req, simRef)
            is TimeExprFa.Result.Ask -> "NEED_TIME: ${res.question} — با ask_user همین را کوتاه بپرس و بعد schedule_task را با time_text (همان کلمه‌های کاربر) بزن."
            is TimeExprFa.Result.Past -> "PAST: این زمان امروز گذشته است؛ بپرس منظورش فرداست یا زمان دیگر."
            TimeExprFa.Result.None -> "NEED_TIME: زمان معلوم نیست؛ با ask_user بپرس کی."
        }
    }

    private fun whenOf(t: ir.dastyar.agent.schedule.Task): String {
        val occ = t.e.nextRunAt ?: return "—"
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        return TaskPlanner.whenText(LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z), t.recurrence, LocalDateTime.now())
    }

    suspend fun list(): String {
        val ts = Schedule.repo(ctx).active()
        if (ts.isEmpty()) return "${FinishGate.VERIFIED} هیچ کار زمان‌بندی‌شده‌ی فعالی نیست."
        return FinishGate.VERIFIED + " کارهای فعال:\n" + ts.mapIndexed { i, t ->
            "${i + 1}. id=${Schedule.short(t.id)} | ${if (t.op.name == "SMART_CALL") "تماس هوشمند" else "تماس"} با ${t.params?.label() ?: "?"} | ${whenOf(t)}"
        }.joinToString("\n")
    }

    suspend fun cancel(id: String, who: String): String {
        val repo = Schedule.repo(ctx)
        val ts = repo.active()
        val m = when {
            id.isNotBlank() -> ts.filter { it.id.startsWith(id.trim()) }
            who.isNotBlank() -> ts.filter { t -> t.params?.let { PhoneUtil.nameMatches(it.name, who) || PhoneUtil.international(it.number) == PhoneUtil.international(who) } == true }
            else -> emptyList()
        }
        if (m.isEmpty()) return "NOT_FOUND: کار فعالی با این مشخصات نیست. با list_tasks ببین."
        if (m.size > 1) return "MULTIPLE_TASKS: چند کار جور است:\n" + m.joinToString("\n") { "id=${Schedule.short(it.id)} | ${it.params?.label()} | ${whenOf(it)}" } + "\nبپرس کدام، بعد cancel_task را با id بزن."
        val t = m[0]
        repo.cancel(t.id, Actor.USER_VOICE)
        AlarmScheduler.disarm(ctx, t.id)
        ScheduleNotifier.dismiss(ctx, t.id)
        Schedule.log("cancelled ${Schedule.short(t.id)} by model tool")
        return "${FinishGate.VERIFIED} لغو شد: تماس با ${t.params?.name ?: "?"} (${whenOf(t)})."
    }
}
