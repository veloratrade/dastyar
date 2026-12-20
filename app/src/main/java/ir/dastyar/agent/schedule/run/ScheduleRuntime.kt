package ir.dastyar.agent.schedule.run

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import ir.dastyar.agent.AudioDiag
import ir.dastyar.agent.CallMonitor
import ir.dastyar.agent.Perms
import ir.dastyar.agent.schedule.CallParams
import ir.dastyar.agent.schedule.Precision
import ir.dastyar.agent.schedule.ScheduledCallPolicy
import ir.dastyar.agent.schedule.SimPolicy
import ir.dastyar.agent.schedule.Task
import ir.dastyar.agent.schedule.TaskRepository
import ir.dastyar.agent.schedule.TaskStatus
import ir.dastyar.agent.schedule.db.KeystoreSealer
import ir.dastyar.agent.schedule.db.RoomTaskStore
import ir.dastyar.agent.schedule.db.ScheduleDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** ۲.۲۸: نمونه‌های مشترک موتور زمان‌بندی (پایگاه + کلید Keystore) و scope پس‌زمینه */
object Schedule {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + ir.dastyar.agent.DastyarApp.safeHandler("Schedule"))
    @Volatile private var repo: TaskRepository? = null

    fun repo(ctx: Context): TaskRepository = repo ?: synchronized(this) {
        repo ?: TaskRepository(RoomTaskStore(ScheduleDb.get(ctx.applicationContext)), KeystoreSealer(),
            owner = "u" + android.os.Process.myUserHandle().hashCode()).also { repo = it }
    }

    /** لاگ عیب‌یابی بدون محتوا (نه اسم، نه شماره، نه متن): فقط ۸ نویسه‌ی اول شناسه‌ی کار */
    fun log(msg: String) { try { AudioDiag.log("schedule", msg) } catch (_: Throwable) {} }
    fun short(id: String) = id.take(8)
}

/**
 * آلارم هر کار: یک PendingIntent برای هر کار (داده‌ی velora-sched://task/<id>) که همیشه برای occurrence فعلی است.
 * تماس: setExactAndAllowWhileIdle اگر اجازه‌ی آلارم دقیق هست؛ وگرنه setWindow ده‌دقیقه‌ای (و هشدار به کاربر).
 */
object AlarmScheduler {
    const val ACTION_FIRE = "ir.dastyar.agent.schedule.FIRE"
    const val EXTRA_ID = "task_id"
    const val EXTRA_OCC = "occurrence_at"
    const val WINDOW_MS = 10 * 60_000L

    fun canExact(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        try { ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() } catch (_: Throwable) { false }

    private fun intent(ctx: Context, id: String, occ: Long) = Intent(ctx, ScheduleAlarmReceiver::class.java).setAction(ACTION_FIRE)
        .setData(Uri.parse("velora-sched://task/$id")).putExtra(EXTRA_ID, id).putExtra(EXTRA_OCC, occ)

    private fun pending(ctx: Context, id: String, occ: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(ctx, id.hashCode(), intent(ctx, id, occ), flags or PendingIntent.FLAG_IMMUTABLE)

    /** آلارم occurrence فعلی؛ خروجی دقت واقعی (null اگر کار آلارم لازم ندارد) */
    fun arm(ctx: Context, t: Task): Precision? {
        val at = t.e.fireAt ?: return null
        val occ = t.e.nextRunAt ?: return null
        if (t.status != TaskStatus.SCHEDULED && t.status != TaskStatus.RETRY_PENDING) return null
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, t.id, occ, PendingIntent.FLAG_UPDATE_CURRENT) ?: return null
        val rec = t.recurrence
        val p = try {
            when {
                // ۲.۲۹: آلارم بیداری: setAlarmClock (دقیق‌ترین؛ Doze آن را عقب نمی‌اندازد؛ در نوار وضعیت آیکون آلارم)
                t.op == ir.dastyar.agent.schedule.OpType.ALARM && canExact(ctx) -> {
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, WakeAlarm.activityIntent(ctx, t.id, t.params?.text.orEmpty(), "")), pi); Precision.EXACT
                }
                // ۲.۲۹: تکرار فاصله‌دار: پنجره‌ی غیردقیق (باتری)، حداکثر یک‌سوم فاصله یا ۱۰ دقیقه
                rec.kind == ir.dastyar.agent.schedule.Recurrence.Kind.INTERVAL -> {
                    am.setWindow(AlarmManager.RTC_WAKEUP, at, minOf(WINDOW_MS, rec.intervalMin * 20_000L), pi); Precision.WINDOW
                }
                canExact(ctx) -> { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); Precision.EXACT }
                else -> { am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi); Precision.WINDOW }
            }
        } catch (_: SecurityException) { am.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pi); Precision.WINDOW }
        Schedule.log("armed ${Schedule.short(t.id)} in ${(at - System.currentTimeMillis()) / 1000}s precision=$p")
        return p
    }

    fun disarm(ctx: Context, id: String) {
        pending(ctx, id, 0, PendingIntent.FLAG_NO_CREATE)?.let { pi ->
            try { ctx.getSystemService(AlarmManager::class.java).cancel(pi) } catch (_: Throwable) {}
            pi.cancel()
        }
        Schedule.log("disarmed ${Schedule.short(id)}")
    }

    /** Verifier: آلارم این کار ثبت است؟ */
    fun isArmed(ctx: Context, id: String): Boolean = pending(ctx, id, 0, PendingIntent.FLAG_NO_CREATE) != null

    fun openExactSettings(ctx: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { try { Perms.openAppInfo(ctx) } catch (_: Exception) {} }
    }
}

/** بررسی‌های لحظه‌ی اجرا، بدون درخواست هیچ اجازه‌ای */
object PermissionProbe {
    private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun sim(ctx: Context): SimPolicy.Verdict {
        // hark-fixes: پیش‌فرضِ TelecomManager هم حساب است (بعضی گوشی‌ها فقط آن را تنظیم می‌کنند)
        val def = (try { SubscriptionManager.getDefaultVoiceSubscriptionId() != SubscriptionManager.INVALID_SUBSCRIPTION_ID } catch (_: Throwable) { false }) ||
            ir.dastyar.agent.SimProbe.defaultOutgoing(ctx) != null
        val active = if (has(ctx, Manifest.permission.READ_PHONE_STATE)) try { ctx.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoCount } catch (_: Throwable) { null } else null
        @Suppress("DEPRECATION")
        val slots = try { val tm = ctx.getSystemService(TelephonyManager::class.java); if (Build.VERSION.SDK_INT >= 30) tm.activeModemCount else tm.phoneCount } catch (_: Throwable) { 1 }
        return SimPolicy.decide(def, active, slots)
    }

    fun snapshot(ctx: Context): ScheduledCallPolicy.Probe = ScheduledCallPolicy.Probe(
        accessibility = ir.dastyar.agent.AgentService.instance != null,
        callPhone = has(ctx, Manifest.permission.CALL_PHONE),
        contacts = has(ctx, Manifest.permission.READ_CONTACTS),
        inCall = try { CallMonitor.inCall() } catch (_: Throwable) { false },
        sim = sim(ctx),
        locked = try { ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked } catch (_: Throwable) { false },
        simAccounts = ir.dastyar.agent.SimProbe.list(ctx)?.map { it.accountId }?.toSet().orEmpty())

    fun describe(p: ScheduledCallPolicy.Probe) = "a11y=${p.accessibility} callPhone=${p.callPhone} contacts=${p.contacts} inCall=${p.inCall} sim=${p.sim} sims=${p.simAccounts.size} locked=${p.locked}"
}

/** مخاطبِ قفل‌شده هنگام زمان‌بندی: LOOKUP_KEY + hash شماره. شماره‌ی عوض‌شده ⇒ null (NEEDS_USER؛ با شماره‌ی تازه زنگ زده نمی‌شود). */
object ContactResolver {
    fun pickByHash(numbers: List<String>, hash: String): String? = numbers.firstOrNull { CallParams.hashNumber(it) == hash }

    fun numberFor(ctx: Context, p: CallParams): String? {
        if (p.raw) return p.number
        if (p.lookupKey.isBlank()) return null
        return try {
            val cr = ctx.contentResolver
            val contactUri = ContactsContract.Contacts.lookupContact(cr, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, p.lookupKey)) ?: return null
            val id = contactUri.lastPathSegment ?: return null
            val nums = ArrayList<String>()
            cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id), null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let { nums.add(it) } }
            pickByHash(nums, p.numberHash)
        } catch (_: Exception) { null }
    }
}

/** آلارم کار رسید. کار در Schedule.scope ادامه پیدا می‌کند؛ گیرنده حداکثر ~۸ ثانیه نگه داشته می‌شود. */
class ScheduleAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != AlarmScheduler.ACTION_FIRE) return
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return
        val occ = intent.getLongExtra(AlarmScheduler.EXTRA_OCC, -1L)
        if (occ < 0) return
        val app = ctx.applicationContext
        val pr = goAsync()
        // wake lock تا شماره‌گیری و دیدن مدرکش (گیرنده زودتر آزاد می‌شود)
        val wl = try { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "velora:schedule").apply { acquire(60_000) } } catch (_: Throwable) { null }
        val job = Schedule.scope.launch {
            try { TaskExecutor.fire(app, id, occ) } catch (e: Throwable) { Schedule.log("fire ${Schedule.short(id)} crashed: ${e.javaClass.simpleName}") }
            finally { try { if (wl?.isHeld == true) wl.release() } catch (_: Throwable) {} }
        }
        Schedule.scope.launch { withTimeoutOrNull(8_000) { job.join() }; try { pr.finish() } catch (_: Throwable) {} }
    }
}

/** ری‌استارت، به‌روزرسانی اپ، تغییر ساعت/منطقه، تغییر اجازه‌ی آلارم دقیق: آلارم‌ها دوباره */
class ScheduleSystemReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val a = intent.action ?: return
        val reason = when (a) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> ScheduleBootstrap.Reason.BOOT
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> ScheduleBootstrap.Reason.CLOCK
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> ScheduleBootstrap.Reason.EXACT_PERMISSION
            else -> return
        }
        val pr = goAsync()
        Schedule.scope.launch {
            try { withTimeoutOrNull(8_000) { ScheduleBootstrap.rearm(ctx.applicationContext, reason) } } catch (_: Throwable) {}
            finally { try { pr.finish() } catch (_: Throwable) {} }
        }
    }
}

/** دکمه‌ی «لغو» اعلان */
class ScheduleActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_CANCEL) return
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return
        val app = ctx.applicationContext
        val pr = goAsync()
        Schedule.scope.launch {
            try {
                Schedule.repo(app).cancel(id, ir.dastyar.agent.schedule.Actor.USER_TOUCH)
                AlarmScheduler.disarm(app, id)
                ScheduleNotifier.dismiss(app, id)
            } catch (_: Throwable) {} finally { try { pr.finish() } catch (_: Throwable) {} }
        }
    }
    companion object { const val ACTION_CANCEL = "ir.dastyar.agent.schedule.CANCEL" }
}

/** شروع فرایند (DastyarApp)، boot، تغییر ساعت: بازیابی اجرای یتیم و آلارم دوباره‌ی همه‌ی کارهای فعال */
object ScheduleBootstrap {
    enum class Reason { APP_START, BOOT, CLOCK, EXACT_PERMISSION }

    suspend fun rearm(ctx: Context, reason: Reason) {
        val repo = Schedule.repo(ctx)
        val processStart = System.currentTimeMillis() - (android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis())
        val orphans = repo.recoverOrphans(processStart)
        orphans.forEach { t -> ScheduleNotifier.interrupted(ctx, t) }
        val tasks = if (reason == Reason.CLOCK) repo.onClockOrZoneChange() else repo.active()
        var n = 0
        for (t in tasks) if (t.status == TaskStatus.SCHEDULED || t.status == TaskStatus.RETRY_PENDING) { AlarmScheduler.arm(ctx, t); n++ }
        Schedule.log("rearm reason=$reason armed=$n orphans=${orphans.size} exact=${AlarmScheduler.canExact(ctx)}")
    }

    fun onAppStart(ctx: Context) {
        Schedule.scope.launch { try { rearm(ctx, Reason.APP_START) } catch (e: Throwable) { Schedule.log("app-start rearm failed: ${e.javaClass.simpleName}") } }
    }
}
