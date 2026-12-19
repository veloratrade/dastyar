package ir.dastyar.agent.schedule.run

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ir.dastyar.agent.AgentService
import ir.dastyar.agent.CallMonitor
import ir.dastyar.agent.FaDigits
import ir.dastyar.agent.Perms
import ir.dastyar.agent.R
import ir.dastyar.agent.schedule.Actor
import ir.dastyar.agent.schedule.MisfirePolicy
import ir.dastyar.agent.schedule.OpType
import ir.dastyar.agent.schedule.RunStage
import ir.dastyar.agent.schedule.RunState
import ir.dastyar.agent.schedule.ScheduledCallOp
import ir.dastyar.agent.schedule.ScheduledCallPolicy
import ir.dastyar.agent.schedule.Task
import ir.dastyar.agent.schedule.TaskPlanner
import ir.dastyar.agent.schedule.TaskRepository
import ir.dastyar.agent.schedule.TaskStatus
import ir.dastyar.agent.schedule.db.RunEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * ۲.۲۸ (P3/P4): اجرای کار در لحظه‌ی موعد (مشخصات بند ۴): ۱ بازیابی ▸ ۲ وضعیت (CAS) ▸ دیرکرد ▸ ۳ اجازه‌ها ▸ ۴ هدف (LOOKUP_KEY + hash)
 * ▸ ۵ و ۶ ابزار موجود از راه ActionExecutor.executeScheduled (VoiceTrust.SCHEDULED؛ بدون security.typed()، بدون تزریق به گفت‌وگو،
 * بدون بازتفسیر متن با مدل) ▸ ۷ مدرک (شماره‌گیری ≠ وصل شد) ▸ ۸ وضعیت ▸ ۹ اعلان.
 * هم‌زمانی: یک قفل سراسری؛ در هر لحظه فقط یک تماس.
 */
object TaskExecutor {
    private val callLock = Mutex()

    suspend fun fire(ctx: Context, id: String, occ: Long) {
        val repo = Schedule.repo(ctx)
        callLock.withLock {
            when (val c = repo.claim(id, occ)) {
                is TaskRepository.Claim.Ok -> execute(ctx, repo, c.task, c.run)
                TaskRepository.Claim.Duplicate -> Schedule.log("fire ${Schedule.short(id)} duplicate → skipped")
                is TaskRepository.Claim.NotRunnable -> Schedule.log("fire ${Schedule.short(id)} not runnable (${c.why}) → skipped")
            }
        }
    }

    private fun who(t: Task) = t.params?.let { if (it.raw) FaDigits.toFa(it.number) else it.name } ?: "مخاطب"

    private fun clockOf(t: Task, occ: Long): String {
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        val l = LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z)
        return TaskPlanner.clock(l.hour, l.minute)
    }

    private suspend fun close(ctx: Context, repo: TaskRepository, t: Task, r: RunEntity, o: TaskRepository.Outcome, offerTap: Boolean, notify: Boolean = true) {
        val done = repo.finish(t.id, r.id, o)
        Schedule.log("run ${Schedule.short(t.id)} → ${o.state}/${o.stage} ${o.error ?: ""} evidence=${o.evidence}")
        if (notify) ScheduleNotifier.result(ctx, t, r.occurrenceAt, o, offerTap)
        if (done != null && done.status == TaskStatus.SCHEDULED) AlarmScheduler.arm(ctx, done)
    }

    private suspend fun execute(ctx: Context, repo: TaskRepository, t: Task, r: RunEntity) {
        val now = System.currentTimeMillis()
        val occ = r.occurrenceAt
        val name = who(t)
        Schedule.log("fire ${Schedule.short(t.id)} op=${t.op} late=${(now - occ) / 1000}s attempt=${r.attempt}")
        when (MisfirePolicy.decide(occ, now, t.e.graceMs)) {
            MisfirePolicy.Decision.TOO_EARLY -> { repo.retryLater(t.id, r.id, occ, "TOO_EARLY")?.let { AlarmScheduler.arm(ctx, it) }; return }
            MisfirePolicy.Decision.EXPIRE -> if (!t.op.isCall) {
                // ۲.۲۹: فاصله‌دارِ جاافتاده بی‌صدا به بعدی می‌رود (انباشت اعلان نه)
                val quiet = t.recurrence.kind == ir.dastyar.agent.schedule.Recurrence.Kind.INTERVAL
                close(ctx, repo, t, r, TaskRepository.Outcome(RunState.EXPIRED, summary = "«${t.op.fa}» ساعت ${clockOf(t, occ)} انجام نشد، چون ${(now - occ) / 60_000} دقیقه دیر رسید (گوشی خاموش بود یا اندروید آلارم را عقب انداخت).", error = "MISFIRE"),
                    offerTap = false, notify = !quiet)
                return
            } else {
                close(ctx, repo, t, r, TaskRepository.Outcome(RunState.EXPIRED, summary = "تماس ساعت ${clockOf(t, occ)} با $name زده نشد، چون ${(now - occ) / 60_000} دقیقه دیر رسید (گوشی خاموش بود یا اندروید آلارم را عقب انداخت). الان زنگ بزنم؟", error = "MISFIRE"),
                    offerTap = t.params != null)
                return
            }
            MisfirePolicy.Decision.RUN -> {}
        }
        // ۲.۲۹: کارهای غیرتماسی: همان چرخه، اجرای هر نوع در TaskRunners
        if (!t.op.isCall) {
            val ran = try { TaskRunners.run(ctx, repo, t, r) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { TaskRunners.Ran(TaskRepository.Outcome(RunState.FAILED, summary = "«${t.op.fa}» انجام نشد: ${e.javaClass.simpleName}", error = "RUN_ERROR"), true) }
            close(ctx, repo, t, r, ran.outcome, offerTap = false, notify = ran.notifyResult)
            return
        }
        var probe = PermissionProbe.snapshot(ctx)
        Schedule.log("pre ${Schedule.short(t.id)} ${PermissionProbe.describe(probe)} policy=${t.policy}")
        // hark-fixes (لاگ ۲.۲۸.۰، ۱۹:۲۳:۰۰ «NEEDS_USER/NONE NO_DEFAULT_SIM»): کاری که بی سیمِ ذخیره‌شده ساخته شده (نسخه‌ی قبل، یا گوشی
        // آن موقع سیم پیش‌فرض داشت) روی گوشی دوسیمِ «هر بار بپرس» دیگر بی‌صدا رها نمی‌شود: سیمِ ذخیره‌شده‌ی ولورا، وگرنه سیم ۱؛ و در
        // اعلان نتیجه گفته می‌شود با کدام سیم زده شد.
        var fallbackSim: ir.dastyar.agent.SimChoice.Sim? = null
        val p0 = t.params
        if (p0 != null && !p0.raw && p0.simAccountId.isBlank() && probe.sim == ir.dastyar.agent.schedule.SimPolicy.Verdict.NEEDS_USER) {
            val sims = ir.dastyar.agent.SimProbe.list(ctx)
            if (!sims.isNullOrEmpty()) {
                fallbackSim = ir.dastyar.agent.schedule.SimPolicy.fallback(sims, ir.dastyar.agent.SimChoice.findSaved(ir.dastyar.agent.DastyarApp.app.prefs.callSim, sims))
                fallbackSim?.let { probe = probe.copy(sim = ir.dastyar.agent.schedule.SimPolicy.Verdict.OK); Schedule.log("sim fallback ${Schedule.short(t.id)} → slot${it.slot} (no phone default, none stored)") }
            }
        }
        when (val pre = ScheduledCallPolicy.pre(t, probe, repo.authValid(t))) {
            is ScheduledCallPolicy.Pre.Blocked -> { close(ctx, repo, t, r, TaskRepository.Outcome(RunState.BLOCKED_BY_PERMISSION, summary = pre.fa, error = pre.code), offerTap = false); return }
            is ScheduledCallPolicy.Pre.NeedsUser -> { close(ctx, repo, t, r, TaskRepository.Outcome(RunState.NEEDS_USER, summary = pre.fa, error = pre.code), offerTap = pre.offerTapToCall); return }
            is ScheduledCallPolicy.Pre.Busy -> {
                val at = MisfirePolicy.retryAt(occ, now, t.e.graceMs)
                if (at != null) { repo.retryLater(t.id, r.id, at, pre.code)?.let { AlarmScheduler.arm(ctx, it) }; Schedule.log("busy ${Schedule.short(t.id)} → retry in ${(at - now) / 1000}s"); return }
                close(ctx, repo, t, r, TaskRepository.Outcome(RunState.EXPIRED, summary = "تا ۱۰ دقیقه بعد از موعد گوشی در تماس بود؛ به $name زنگ نزدم. الان زنگ بزنم؟", error = "BUSY_EXPIRED"), offerTap = true)
                return
            }
            ScheduledCallPolicy.Pre.Go -> {}
        }
        val p = t.params!!
        val number = ContactResolver.numberFor(ctx, p)
        if (number == null) {
            close(ctx, repo, t, r, TaskRepository.Outcome(RunState.NEEDS_USER, summary = "شماره‌ی $name در مخاطب‌ها عوض شده یا مخاطب پاک شده؛ با شماره‌ی دیگری خودکار زنگ نمی‌زنم.", error = "CONTACT_CHANGED"), offerTap = false)
            return
        }
        val svc = AgentService.instance
        if (svc == null) { close(ctx, repo, t, r, TaskRepository.Outcome(RunState.BLOCKED_BY_PERMISSION, summary = "سرویس دسترس‌پذیری ولورا خاموش است؛ تماس با $name زده نشد.", error = "ACCESSIBILITY_OFF"), offerTap = false); return }
        val op = ScheduledCallOp(smart = t.op == OpType.SMART_CALL, number = number, label = name, goal = p.goal, contact = !p.raw, preauthorized = repo.authValid(t),
            simAccountComponent = fallbackSim?.accountComponent ?: p.simAccountComponent, simAccountId = fallbackSim?.accountId ?: p.simAccountId)
        val res = try { svc.actions.executeScheduled(op) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.javaClass.simpleName}" }
        val o0 = ScheduledCallPolicy.outcomeOf(res, op.smart, name)
        val o = fallbackSim?.let { fs -> o0.copy(summary = o0.summary + " " + ir.dastyar.agent.schedule.SimPolicy.fallbackNote(fs.label())) } ?: o0
        close(ctx, repo, t, r, o, offerTap = false)
        if (o.stage == RunStage.INITIATED) watchEnd(repo, t, r, name)
    }

    /** مرحله‌ی «تماس تمام شد» (برگشت خط به عادی) بعداً روی همان اجرا نوشته می‌شود */
    private fun watchEnd(repo: TaskRepository, t: Task, r: RunEntity, name: String) {
        var seen = try { CallMonitor.inCall() } catch (_: Throwable) { false }
        var done = false
        lateinit var l: (Boolean) -> Unit
        l = { inCall ->
            if (inCall) seen = true
            else if (seen && !done) {
                done = true
                CallMonitor.removeListener(l)
                Schedule.scope.launch { try { repo.upgradeStage(t.id, r.id, RunStage.CALL_COMPLETED, "LINE_IDLE", "تماس با $name تمام شد (فقط پایان خط دیده شد، نه این‌که طرف جواب داد).") } catch (_: Throwable) {} }
            }
        }
        CallMonitor.addListener(l)
        Schedule.scope.launch { delay(3 * 3600_000L); CallMonitor.removeListener(l) }
    }
}

/** اعلان‌های کار زمان‌بندی‌شده (کانال پراهمیت). اعلان خاموش ⇒ نتیجه فقط در صفحه‌ی «کارهای زمان‌بندی‌شده». */
object ScheduleNotifier {
    const val CH = "velora_schedule"

    fun enabled(ctx: Context) = Perms.notif(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "کارهای زمان‌بندی‌شده", NotificationManager.IMPORTANCE_HIGH).apply { description = "نتیجه‌ی تماس‌های زمان‌بندی‌شده" })
    }

    private fun listIntent(ctx: Context) = PendingIntent.getActivity(ctx, 7301, Intent(ctx, ir.dastyar.agent.schedule.ui.ScheduledTasksActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** «زنگ بزن» (باز کردن قفل + لمس) */
    private fun tapCall(ctx: Context, id: String, occ: Long) = PendingIntent.getActivity(ctx, id.hashCode() + 1,
        Intent(ctx, ScheduledCallActivity::class.java).setData(Uri.parse("velora-sched://call/$id")).putExtra(AlarmScheduler.EXTRA_ID, id).putExtra(AlarmScheduler.EXTRA_OCC, occ)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun cancelAction(ctx: Context, id: String) = PendingIntent.getBroadcast(ctx, id.hashCode() + 2,
        Intent(ctx, ScheduleActionReceiver::class.java).setAction(ScheduleActionReceiver.ACTION_CANCEL).setData(Uri.parse("velora-sched://cancel/$id")).putExtra(AlarmScheduler.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: String, title: String, text: String, call: Long?, cancel: Boolean) {
        if (!enabled(ctx)) { Schedule.log("notify ${Schedule.short(id)} skipped: notifications off"); return }
        channel(ctx)
        val b = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setAutoCancel(true).setContentIntent(listIntent(ctx))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // روی صفحه‌ی قفل اسم مخاطب نشان داده نمی‌شود
            .setPublicVersion(NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle("ولورا: کار زمان‌بندی‌شده").build())
        if (call != null) b.addAction(0, "زنگ بزن", tapCall(ctx, id, call)).setContentIntent(tapCall(ctx, id, call))
        if (cancel) b.addAction(0, "لغو کار", cancelAction(ctx, id))
        try { NotificationManagerCompat.from(ctx).notify(id.hashCode(), b.build()) } catch (_: SecurityException) {}
    }

    fun result(ctx: Context, t: Task, occ: Long, o: TaskRepository.Outcome, offerTap: Boolean) {
        val name = t.params?.let { if (it.raw) FaDigits.toFa(it.number) else it.name } ?: "مخاطب"
        if (!t.op.isCall) {
            val subject = if (t.op.hasContact) "${t.op.fa} به $name" else t.op.fa
            val title = when (o.state) {
                RunState.COMPLETED -> "$subject: انجام شد"
                RunState.BLOCKED_BY_PERMISSION -> "$subject انجام نشد (اجازه)"
                RunState.NEEDS_USER -> "$subject: نیاز به تو"
                RunState.EXPIRED -> "$subject انجام نشد (دیر شد)"
                else -> "$subject ناموفق بود"
            }
            post(ctx, t.id, title, o.summary, null, cancel = t.recurrence.repeating)
            return
        }
        val (title, text) = ScheduledCallPolicy.notice(o, name)
        post(ctx, t.id, title, text, if (offerTap && t.params != null) occ else null, cancel = t.recurrence.repeating)
    }

    /** ۲.۲۹: اعلان با id این کار واقعاً روی گوشی هست؟ (مدرک «نشان داده شد») */
    fun isShowing(ctx: Context, key: String): Boolean = try {
        ctx.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == key.hashCode() }
    } catch (_: Throwable) { false }

    @SuppressLint("MissingPermission")
    private fun postWith(ctx: Context, id: String, title: String, text: String, tap: PendingIntent?, tapLabel: String?, cancel: Boolean) {
        if (!enabled(ctx)) { Schedule.log("notify ${Schedule.short(id)} skipped: notifications off"); return }
        channel(ctx)
        val b = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setAutoCancel(true).setContentIntent(tap ?: listIntent(ctx))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle("ولورا: کار زمان‌بندی‌شده").build())
        if (tap != null && tapLabel != null) b.addAction(0, tapLabel, tap)
        if (cancel) b.addAction(0, "لغو کار", cancelAction(ctx, id))
        try { NotificationManagerCompat.from(ctx).notify(id.hashCode(), b.build()) } catch (_: SecurityException) {}
    }

    /** یادآور / خبر باران (متن خود یادآور؛ روی صفحه‌ی قفل فقط «کار زمان‌بندی‌شده») */
    fun reminder(ctx: Context, t: Task, title: String, text: String) = postWith(ctx, t.id, title, text, null, null, t.recurrence.repeating)

    private fun activity(ctx: Context, code: Int, i: Intent) = PendingIntent.getActivity(ctx, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** پیامک آماده با لمس (شماره‌ی ناشناس) */
    fun composeSms(ctx: Context, t: Task, number: String, body: String, title: String, text: String) =
        postWith(ctx, t.id, title, text, activity(ctx, t.id.hashCode() + 5, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + ir.dastyar.agent.PhoneUtil.clean(number))).putExtra("sms_body", body)), "آماده کن", t.recurrence.repeating)

    /** واتساپ با متن آماده (ارسال با لمس کاربر) */
    fun composeWhatsApp(ctx: Context, t: Task, number: String, body: String, title: String, text: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=${ir.dastyar.agent.PhoneUtil.international(number)}&text=${Uri.encode(body)}"))
        listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg -> try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Exception) { false } }?.let { i.setPackage(it) }
        postWith(ctx, t.id, title, text, activity(ctx, t.id.hashCode() + 6, i), "باز کن", t.recurrence.repeating)
    }

    /** پنل وای‌فای (اندروید ۱۰+) */
    fun wifiPanel(ctx: Context, t: Task) {
        val i = if (Build.VERSION.SDK_INT >= 29) Intent(android.provider.Settings.Panel.ACTION_WIFI) else Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        postWith(ctx, t.id, "وقت خاموش کردن وای‌فای", "اندروید اجازه نمی‌دهد ولورا خودش وای‌فای را خاموش کند؛ لمس کن تا پنل وای‌فای باز شود.", activity(ctx, t.id.hashCode() + 7, i), "پنل وای‌فای", t.recurrence.repeating)
    }

    fun interrupted(ctx: Context, t: Task) {
        val name = t.params?.name ?: "مخاطب"
        if (!t.op.isCall) { post(ctx, t.id, "«${t.op.fa}» نیمه‌کاره ماند", "اجرای کار وسطش قطع شد (برنامه بسته شد یا گوشی ری‌استارت شد)؛ برای جلوگیری از تکرار، دوباره انجام نشد.", null, false); return }
        post(ctx, t.id, "تماس با $name نیمه‌کاره ماند", "اجرای کار وسطش قطع شد (برنامه بسته شد یا گوشی ری‌استارت شد)؛ برای جلوگیری از تماس تکراری دوباره زنگ نزدم.", null, false)
    }

    fun dismiss(ctx: Context, id: String) { try { NotificationManagerCompat.from(ctx).cancel(id.hashCode()) } catch (_: Throwable) {} }
}

/**
 * لمس «زنگ بزن» در اعلان (شماره‌ی ناشناس، اجرای ازدست‌رفته، سیم‌کارت نامعلوم): این Activity روی صفحه‌ی قفل نشان داده نمی‌شود،
 * پس اندروید اول باز کردن قفل را می‌خواهد. بعد کارت «زنگ بزنم؟»؛ فقط با لمس «زنگ بزن» تماس گرفته می‌شود.
 */
class ScheduledCallActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return finish()
        val occ = intent.getLongExtra(AlarmScheduler.EXTRA_OCC, -1L)
        val app = applicationContext
        Schedule.scope.launch {
            val repo = Schedule.repo(app)
            val t = repo.get(id)
            val p = t?.params
            runOnUiThread {
                if (p == null || isFinishing) { finish(); return@runOnUiThread }
                val label = p.label()
                AlertDialog.Builder(this@ScheduledCallActivity)
                    .setTitle("تماس زمان‌بندی‌شده")
                    .setMessage("به $label زنگ بزنم؟")
                    .setPositiveButton("زنگ بزن") { _, _ ->
                        val can = androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        val i = Intent(if (can) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + ir.dastyar.agent.PhoneUtil.clean(p.number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        val ok = try { startActivity(i); true } catch (_: Exception) { false }
                        Schedule.scope.launch {
                            try {
                                val r = repo.runs(id, 50).firstOrNull { it.occurrenceAt == occ }
                                if (r != null && ok && can) repo.upgradeStage(id, r.id, RunStage.INITIATED, "USER_TAP", "با لمس تو شماره‌گیری شد.")
                            } catch (_: Throwable) {}
                            ScheduleNotifier.dismiss(app, id)
                        }
                        finish()
                    }
                    .setNegativeButton("نه") { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            }
        }
    }
}
