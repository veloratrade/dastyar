package ir.dastyar.agent.schedule.run

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ir.dastyar.agent.FaDigits
import ir.dastyar.agent.PhoneUtil
import ir.dastyar.agent.R
import ir.dastyar.agent.schedule.ConfirmPolicy
import ir.dastyar.agent.schedule.OpType
import ir.dastyar.agent.schedule.RunStage
import ir.dastyar.agent.schedule.RunState
import ir.dastyar.agent.schedule.SmsOutcome
import ir.dastyar.agent.schedule.Task
import ir.dastyar.agent.schedule.TaskPlanner
import ir.dastyar.agent.schedule.TaskRepository
import ir.dastyar.agent.schedule.WeatherRule
import ir.dastyar.agent.schedule.WifiPolicy
import ir.dastyar.agent.schedule.db.RunEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/**
 * ۲.۲۹: اجرای کارهای غیرتماسی در لحظه‌ی موعد. همان چرخه‌ی TaskExecutor (claim ▸ دیرکرد ▸ اجرا ▸ مدرک ▸ finish ▸ اعلان)؛
 * این‌جا فقط گام «اجرا + مدرک» هر نوع است. هیچ اجازه‌ای در لحظه‌ی اجرا درخواست نمی‌شود؛ هیچ موفقیتی بی مدرک گزارش نمی‌شود.
 * خروجی: (نتیجه، آیا اعلان نتیجه لازم است — یادآور/آلارم/هوا خودشان اعلان اصلی را داده‌اند).
 */
object TaskRunners {
    data class Ran(val outcome: TaskRepository.Outcome, val notifyResult: Boolean)

    private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    /** ولورا جلوی چشم کاربر است؟ (برای گفتن یادآور با صدا) */
    fun appActive(): Boolean = try {
        val st = ActivityManager.RunningAppProcessInfo(); ActivityManager.getMyMemoryState(st)
        st.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    } catch (_: Throwable) { false }

    private suspend fun speakIfActive(text: String): Boolean {
        if (!appActive()) return false
        return try { withContext(Dispatchers.Main) { ir.dastyar.agent.DastyarApp.app.speaker.speak(text) }; true } catch (_: Throwable) { false }
    }

    private fun clockOf(t: Task, occ: Long): String {
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        val l = LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z)
        return TaskPlanner.clock(l.hour, l.minute)
    }

    suspend fun run(ctx: Context, repo: TaskRepository, t: Task, r: RunEntity): Ran {
        val p = t.params ?: return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, summary = "اطلاعات این کار خوانده نشد؛ دوباره زمان‌بندی‌اش کن.", error = "DECRYPT"), true)
        return when (t.op) {
            OpType.SMS -> sms(ctx, repo, t, r)
            OpType.MESSENGER -> messenger(ctx, t, r)
            OpType.REMINDER -> reminder(ctx, t, r, p.text)
            OpType.ALARM -> alarm(ctx, t, r, p.text)
            OpType.WIFI_OFF -> wifi(ctx, t)
            OpType.WEATHER -> weather(ctx, t, p.extra)
            else -> Ran(TaskRepository.Outcome(RunState.FAILED, summary = "نوع کار ناشناخته.", error = "UNKNOWN_OP"), true)
        }
    }

    // ───────── پیامک
    private suspend fun sms(ctx: Context, repo: TaskRepository, t: Task, r: RunEntity): Ran {
        val p = t.params!!
        val who = if (p.raw) FaDigits.toFa(p.number) else p.name
        if (p.raw || t.policy == ConfirmPolicy.ASK_AT_RUN) {
            ScheduleNotifier.composeSms(ctx, t, p.number, p.text, "وقت پیامک به $who رسید", "برای شماره‌ی ناشناس، ارسال با لمس خودت است: لمس کن تا پیام آماده شود.")
            return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, RunStage.NOTIFIED, "NOTIFIED", "پیامک به $who آماده‌ی لمس توست (خودکار فرستاده نشد).", "ASK_AT_RUN"), false)
        }
        if (!repo.authValid(t)) return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, summary = "مجوز این پیامک معتبر نیست (کار عوض شده)؛ فرستاده نشد.", error = "AUTH"), true)
        if (!has(ctx, Manifest.permission.SEND_SMS)) return Ran(TaskRepository.Outcome(RunState.BLOCKED_BY_PERMISSION, summary = "اجازه‌ی «ارسال پیامک» ولورا داده نشده؛ پیامک به $who فرستاده نشد.", error = "SEND_SMS"), true)
        val number = ContactResolver.numberFor(ctx, p)
            ?: return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, summary = "شماره‌ی $who در مخاطب‌ها عوض شده یا مخاطب پاک شده؛ به شماره‌ی دیگری خودکار پیامک نمی‌فرستم.", error = "CONTACT_CHANGED"), true)
        // سیم: همان که هنگام زمان‌بندی انتخاب شد (اگر هنوز هست)؛ وگرنه پیش‌فرض پیامک گوشی؛ گوشی دوسیمِ بی‌پیش‌فرض ⇒ سیم ذخیره‌شده‌ی ولورا یا سیم ۱
        var note = ""
        val sims = ir.dastyar.agent.SimProbe.list(ctx)
        var subId = -1
        if (p.simSubId >= 0) {
            if (sims != null && sims.none { it.subId == p.simSubId })
                return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, summary = "${p.simLabel.ifBlank { "سیم‌کارت انتخاب‌شده" }} الان روی گوشی فعال نیست؛ پیامک به $who فرستاده نشد.", error = "SIM_GONE"), true)
            subId = p.simSubId
        } else {
            val defSms = try { SubscriptionManager.getDefaultSmsSubscriptionId() } catch (_: Throwable) { -1 }
            if (defSms < 0 && sims != null && sims.size >= 2) {
                ir.dastyar.agent.schedule.SimPolicy.fallback(sims, ir.dastyar.agent.SimChoice.findSaved(ir.dastyar.agent.DastyarApp.app.prefs.callSim, sims))?.let {
                    subId = it.subId; note = " (با ${it.label()}، چون سیم پیش‌فرض پیامک تنظیم نیست)"
                }
            }
        }
        val res = sendSms(ctx, r.id, PhoneUtil.clean(number), p.text, subId)
        val o = SmsOutcome.of(res.first, who, res.second)
        return Ran(o.copy(summary = o.summary + note), true)
    }

    /** نتیجه‌ی هر بخش از sentIntent (کلید = runId:بخش) */
    private val pendingParts = ConcurrentHashMap<String, CompletableDeferred<Int>>()
    const val ACTION_SMS_SENT = "ir.dastyar.agent.schedule.SMS_SENT"
    const val SMS_WAIT_MS = 45_000L

    internal fun onSmsSent(key: String, code: Int) { pendingParts.remove(key)?.complete(code) }

    @SuppressLint("MissingPermission")
    private suspend fun sendSms(ctx: Context, runId: String, to: String, text: String, subId: Int): Pair<List<Int?>, String?> {
        if (text.isBlank()) return emptyList<Int?>() to null
        val sm: SmsManager = try {
            if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java).let { if (subId >= 0) it.createForSubscriptionId(subId) else it }
            else @Suppress("DEPRECATION") (if (subId >= 0) SmsManager.getSmsManagerForSubscriptionId(subId) else SmsManager.getDefault())
        } catch (e: Throwable) { return emptyList<Int?>() to e.javaClass.simpleName }
        val parts = try { sm.divideMessage(text) } catch (e: Throwable) { return emptyList<Int?>() to e.javaClass.simpleName }
        val waits = ArrayList<CompletableDeferred<Int>>()
        val intents = ArrayList<PendingIntent>()
        parts.forEachIndexed { i, _ ->
            val key = "$runId:$i"
            val d = CompletableDeferred<Int>(); pendingParts[key] = d; waits.add(d)
            intents.add(PendingIntent.getBroadcast(ctx, (key.hashCode()), Intent(ctx, SmsSentReceiver::class.java).setAction(ACTION_SMS_SENT)
                .setData(Uri.parse("velora-sms://sent/$key")).putExtra("key", key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        try {
            if (parts.size == 1) sm.sendTextMessage(to, null, parts[0], intents[0], null)
            else sm.sendMultipartTextMessage(to, null, parts, intents, null)
        } catch (e: Throwable) {
            parts.indices.forEach { pendingParts.remove("$runId:$it") }
            return emptyList<Int?>() to e.javaClass.simpleName
        }
        Schedule.log("sms ${Schedule.short(runId)} parts=${parts.size} sub=${if (subId >= 0) "chosen" else "default"} → waiting for sent report")
        val out = withTimeoutOrNull(SMS_WAIT_MS) { waits.map { it.await() } }
        val res: List<Int?> = out ?: waits.map { if (it.isCompleted) it.getCompleted() else null }
        parts.indices.forEach { pendingParts.remove("$runId:$it") }
        Schedule.log("sms ${Schedule.short(runId)} results=${res.joinToString(",") { it?.toString() ?: "timeout" }}")
        return res to null
    }

    // ───────── واتساپ (ارسال با لمس)
    private fun messenger(ctx: Context, t: Task, r: RunEntity): Ran {
        val p = t.params!!
        val number = ContactResolver.numberFor(ctx, p) ?: p.number
        ScheduleNotifier.composeWhatsApp(ctx, t, number, p.text, "وقت پیام واتساپ به ${p.name.ifBlank { FaDigits.toFa(p.number) }}", "«${p.text.take(120)}» — لمس کن تا واتساپ با همین متن باز شود؛ «ارسال» را خودت بزن.")
        val shown = ScheduleNotifier.isShowing(ctx, t.id)
        return Ran(TaskRepository.Outcome(if (shown) RunState.NEEDS_USER else RunState.FAILED, if (shown) RunStage.NOTIFIED else RunStage.NONE, if (shown) "NOTIFIED" else "NONE",
            if (shown) "اعلان پیام واتساپ نشان داده شد؛ ارسال با لمس توست (خودکار فرستاده نشد)." else "اعلان‌های ولورا خاموش است؛ یادآوری پیام واتساپ دیده نشد.",
            if (shown) "TAP_TO_SEND" else "NOTIF_OFF"), false)
    }

    // ───────── یادآور
    private suspend fun reminder(ctx: Context, t: Task, r: RunEntity, text: String): Ran {
        val late = System.currentTimeMillis() - r.occurrenceAt > 5 * 60_000L
        val body = text.ifBlank { "یادآور" } + if (late) "\n(دیر رسید: موعدش ساعت ${clockOf(t, r.occurrenceAt)} بود)" else ""
        ScheduleNotifier.reminder(ctx, t, "یادآور ولورا", body)
        val shown = ScheduleNotifier.isShowing(ctx, t.id)
        val spoken = speakIfActive("یادآوَری: " + text.ifBlank { "وَقتِش رِسید" })
        return when {
            shown -> Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NOTIFIED, if (spoken) "NOTIFIED+SPOKEN" else "NOTIFIED", "یادآور نشان داده شد" + (if (spoken) " و گفته شد." else "."), null, true), false)
            spoken -> Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NOTIFIED, "SPOKEN", "یادآور با صدا گفته شد (اعلان‌ها خاموش است).", null, true), false)
            else -> Ran(TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "یادآور «${text.take(60)}» نشان داده نشد: اعلان‌های ولورا خاموش است.", "NOTIF_OFF"), false)
        }
    }

    // ───────── آلارم بیداری
    private fun alarm(ctx: Context, t: Task, r: RunEntity, label: String): Ran {
        val shown = WakeAlarm.ring(ctx, t.id, label, clockOf(t, r.occurrenceAt))
        val fsi = WakeAlarm.canFullScreen(ctx)
        return if (shown) Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NOTIFIED, if (fsi) "ALARM_FULLSCREEN" else "ALARM_NOTIF",
            "آلارم ساعت ${clockOf(t, r.occurrenceAt)} زنگ زد" + (if (fsi) "." else " (فقط اعلان با صدا؛ اجازه‌ی «اعلان تمام‌صفحه» داده نشده)."), null, true), false)
        else Ran(TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "آلارم ساعت ${clockOf(t, r.occurrenceAt)} نشان داده نشد: اعلان‌های ولورا خاموش است.", "NOTIF_OFF"), false)
    }

    // ───────── وای‌فای
    @Suppress("DEPRECATION")
    private suspend fun wifi(ctx: Context, t: Task): Ran {
        val wm = ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        val on = try { wm.isWifiEnabled } catch (_: Throwable) { true }
        if (!on) return Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NONE, "WIFI_ALREADY_OFF", "وای‌فای از قبل خاموش بود.", null, true), false)
        if (WifiPolicy.mode(Build.VERSION.SDK_INT) == WifiPolicy.Mode.DIRECT) {
            val asked = try { wm.setWifiEnabled(false) } catch (_: Throwable) { false }
            delay(3000)
            val off = try { !wm.isWifiEnabled } catch (_: Throwable) { false }
            if (asked && off) return Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NONE, "WIFI_OFF", "وای‌فای خاموش شد (بررسی شد).", null, true), false)
        }
        ScheduleNotifier.wifiPanel(ctx, t)
        val shown = ScheduleNotifier.isShowing(ctx, t.id)
        return Ran(TaskRepository.Outcome(RunState.NEEDS_USER, if (shown) RunStage.NOTIFIED else RunStage.NONE, if (shown) "NOTIFIED" else "NONE",
            "وای‌فای خودکار خاموش نشد (اندروید ۱۰ به بالا اجازه نمی‌دهد)؛ " + (if (shown) "اعلان داده شد تا با یک لمس پنل وای‌فای را باز کنی." else "اعلان‌ها هم خاموش است."), "WIFI_NEEDS_TAP"), false)
    }

    // ───────── هوا
    private val http by lazy { okhttp3.OkHttpClient.Builder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build() }
    private fun get(url: String): String? = try {
        http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (_: Exception) { null }

    private suspend fun weather(ctx: Context, t: Task, cityArg: String): Ran = withContext(Dispatchers.IO) {
        val city = cityArg.ifBlank { ir.dastyar.agent.DastyarApp.app.prefs.weatherCity }
        val geo = get(ir.dastyar.agent.HomeWidgets.geocodeUrl(city))?.let { ir.dastyar.agent.HomeWidgets.parseGeocode(it) }
            ?: return@withContext Ran(TaskRepository.Outcome(RunState.FAILED, summary = "هوای $city چک نشد: اینترنت یا سرویس هوا در دسترس نبود.", error = "NETWORK"), true)
        val day = get(WeatherRule.forecastUrl(geo.first, geo.second))?.let { WeatherRule.parse(it) }
            ?: return@withContext Ran(TaskRepository.Outcome(RunState.FAILED, summary = "پیش‌بینی هوای $city گرفته نشد (اینترنت/سرویس).", error = "NETWORK"), true)
        val v = WeatherRule.verdict(day, city)
        if (!v.wet) return@withContext Ran(TaskRepository.Outcome(RunState.COMPLETED, RunStage.NONE, "FORECAST_DRY", v.text, null, true), false)
        ScheduleNotifier.reminder(ctx, t, if (v.snow) "برف در راه است" else "امروز باران می‌آید", v.text)
        val shown = ScheduleNotifier.isShowing(ctx, t.id)
        val spoken = speakIfActive(v.text)
        Ran(TaskRepository.Outcome(if (shown || spoken) RunState.COMPLETED else RunState.FAILED, if (shown || spoken) RunStage.NOTIFIED else RunStage.NONE,
            if (shown) "FORECAST_WET+NOTIFIED" else if (spoken) "FORECAST_WET+SPOKEN" else "FORECAST_WET", v.text + if (!shown && !spoken) " (اعلان‌ها خاموش بود؛ خبر داده نشد)" else "",
            if (shown || spoken) null else "NOTIF_OFF", shown || spoken), false)
    }
}

/** گزارش ارسال هر بخش پیامک (sentIntent) */
class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != TaskRunners.ACTION_SMS_SENT) return
        val key = intent.getStringExtra("key") ?: return
        TaskRunners.onSmsSent(key, resultCode)
    }
}

/**
 * ۲.۲۹: آلارم بیداری خود ولورا: اعلان با کانال آلارم (صدای آلارم، USAGE_ALARM) + fullScreenIntent به [WakeAlarmActivity] روی صفحه‌ی قفل.
 * «۱۰ دقیقه بعد» با setAlarmClock جدا (کار تازه‌ای ساخته نمی‌شود).
 */
object WakeAlarm {
    const val CH = "velora_wake_alarm"
    const val ACTION_SNOOZE_FIRE = "ir.dastyar.agent.schedule.SNOOZE_FIRE"
    const val EXTRA_LABEL = "label"
    const val SNOOZE_MS = 10 * 60_000L
    fun notifKey(id: String) = "alarm:$id"

    fun canFullScreen(ctx: Context): Boolean = Build.VERSION.SDK_INT < 34 ||
        try { ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() } catch (_: Throwable) { false }

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "آلارم بیداری ولورا", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "آلارم‌هایی که ولورا برای روزهای بعد یا تکراری ماهانه می‌گذارد"
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                enableVibration(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            })
        }
    }

    fun activityIntent(ctx: Context, id: String, label: String, clock: String) = PendingIntent.getActivity(ctx, notifKey(id).hashCode(),
        Intent(ctx, WakeAlarmActivity::class.java).setData(Uri.parse("velora-sched://alarm/$id")).putExtra(AlarmScheduler.EXTRA_ID, id)
            .putExtra(EXTRA_LABEL, label).putExtra("clock", clock).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** خروجی: اعلان آلارم واقعاً نشان داده شد (پیش از باز شدن صفحه‌ی آلارم بررسی می‌شود) */
    @SuppressLint("MissingPermission")
    fun ring(ctx: Context, id: String, label: String, clock: String): Boolean {
        channel(ctx)
        val pi = activityIntent(ctx, id, label, clock)
        val b = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora)
            .setContentTitle("آلارم $clock").setContentText(label.ifBlank { "وقت بیدار شدن" })
            .setPriority(NotificationCompat.PRIORITY_MAX).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setOngoing(true).setAutoCancel(false)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), android.media.AudioManager.STREAM_ALARM)
            .setContentIntent(pi).setFullScreenIntent(pi, true)
            .addAction(0, "خاموش", stopIntent(ctx, id))
            .addAction(0, "۱۰ دقیقه بعد", snoozeIntent(ctx, id, label, clock))
        // صدای اعلان تا لمس/خاموش تکرار می‌شود (INSISTENT)؛ صفحه‌ی آلارم که باز شد اعلان را برمی‌دارد و خودش زنگ می‌زند
        val n = b.build().apply { flags = flags or android.app.Notification.FLAG_INSISTENT }
        try { NotificationManagerCompat.from(ctx).notify(notifKey(id).hashCode(), n) } catch (_: SecurityException) {}
        val shown = ScheduleNotifier.isShowing(ctx, notifKey(id))
        // گوشی باز است: صفحه‌ی آلارم مستقیم (fullScreenIntent روی گوشی باز فقط heads-up است)
        try { if (!ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) pi.send() } catch (_: Throwable) {}
        Schedule.log("alarm rang ${Schedule.short(id)} shown=$shown fsi=${canFullScreen(ctx)}")
        return shown
    }

    private fun stopIntent(ctx: Context, id: String) = PendingIntent.getBroadcast(ctx, notifKey(id).hashCode() + 1,
        Intent(ctx, WakeAlarmReceiver::class.java).setAction(WakeAlarmReceiver.ACTION_STOP).setData(Uri.parse("velora-sched://alarm-stop/$id")).putExtra(AlarmScheduler.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun snoozeIntent(ctx: Context, id: String, label: String, clock: String) = PendingIntent.getBroadcast(ctx, notifKey(id).hashCode() + 2,
        Intent(ctx, WakeAlarmReceiver::class.java).setAction(WakeAlarmReceiver.ACTION_SNOOZE).setData(Uri.parse("velora-sched://alarm-snooze/$id"))
            .putExtra(AlarmScheduler.EXTRA_ID, id).putExtra(EXTRA_LABEL, label).putExtra("clock", clock),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun stop(ctx: Context, id: String) {
        try { NotificationManagerCompat.from(ctx).cancel(notifKey(id).hashCode()) } catch (_: Throwable) {}
        WakeAlarmActivity.current?.let { a -> a.runOnUiThread { a.finish() } }
    }

    fun snooze(ctx: Context, id: String, label: String, clock: String) {
        stop(ctx, id)
        val at = System.currentTimeMillis() + SNOOZE_MS
        val fire = PendingIntent.getBroadcast(ctx, notifKey(id).hashCode() + 3, Intent(ctx, WakeAlarmReceiver::class.java).setAction(ACTION_SNOOZE_FIRE)
            .setData(Uri.parse("velora-sched://alarm-snoozed/$id")).putExtra(AlarmScheduler.EXTRA_ID, id).putExtra(EXTRA_LABEL, label).putExtra("clock", clock),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val am = ctx.getSystemService(AlarmManager::class.java)
        try { am.setAlarmClock(AlarmManager.AlarmClockInfo(at, activityIntent(ctx, id, label, clock)), fire) }
        catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire) }
        Schedule.log("alarm snoozed ${Schedule.short(id)} 10m")
    }
}

class WakeAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return
        val label = intent.getStringExtra(WakeAlarm.EXTRA_LABEL).orEmpty()
        val clock = intent.getStringExtra("clock").orEmpty()
        when (intent.action) {
            ACTION_STOP -> WakeAlarm.stop(ctx.applicationContext, id)
            ACTION_SNOOZE -> WakeAlarm.snooze(ctx.applicationContext, id, label, clock)
            WakeAlarm.ACTION_SNOOZE_FIRE -> { WakeAlarm.ring(ctx.applicationContext, id, label, clock) }
        }
    }
    companion object { const val ACTION_STOP = "ir.dastyar.agent.schedule.ALARM_STOP"; const val ACTION_SNOOZE = "ir.dastyar.agent.schedule.ALARM_SNOOZE" }
}

/** صفحه‌ی آلارم (روی قفل، صفحه را روشن می‌کند)؛ صدای آلارم تا «خاموش»/«۱۰ دقیقه بعد» یا حداکثر ۱۰ دقیقه */
class WakeAlarmActivity : Activity() {
    private var ringtone: Ringtone? = null
    private val stopper = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ID) ?: return finish()
        val label = intent.getStringExtra(WakeAlarm.EXTRA_LABEL).orEmpty()
        val clock = intent.getStringExtra("clock").orEmpty()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(48, 48, 48, 48); setBackgroundColor(0xFF101015.toInt()) }
        root.addView(TextView(this).apply { text = clock.ifBlank { "آلارم" }; textSize = 44f; setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER })
        root.addView(TextView(this).apply { text = label.ifBlank { "وقت بیدار شدن" }; textSize = 20f; setTextColor(0xFFDDDDDD.toInt()); gravity = Gravity.CENTER; setPadding(0, 24, 0, 48) })
        root.addView(android.widget.Button(this).apply { text = "خاموش"; textSize = 20f; setOnClickListener { WakeAlarm.stop(applicationContext, id); finish() } })
        root.addView(android.widget.Button(this).apply { text = "۱۰ دقیقه بعد"; textSize = 18f; setOnClickListener { WakeAlarm.snooze(applicationContext, id, label, clock); finish() } })
        setContentView(root)
        try { NotificationManagerCompat.from(this).cancel(WakeAlarm.notifKey(id).hashCode()) } catch (_: Throwable) {}
        try {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        } catch (_: Throwable) {}
        stopper.postDelayed({ ringtone?.stop() }, 10 * 60_000L)
    }

    override fun onDestroy() {
        stopper.removeCallbacksAndMessages(null)
        try { ringtone?.stop() } catch (_: Throwable) {}
        if (current === this) current = null
        super.onDestroy()
    }

    companion object { @Volatile var current: WakeAlarmActivity? = null }
}
