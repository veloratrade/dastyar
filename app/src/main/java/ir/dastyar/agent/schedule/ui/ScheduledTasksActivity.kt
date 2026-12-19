package ir.dastyar.agent.schedule.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import ir.dastyar.agent.FaDigits
import ir.dastyar.agent.Perms
import ir.dastyar.agent.R
import ir.dastyar.agent.UiKit
import ir.dastyar.agent.schedule.Actor
import ir.dastyar.agent.schedule.OpType
import ir.dastyar.agent.schedule.Recurrence
import ir.dastyar.agent.schedule.TimeExprFa
import ir.dastyar.agent.schedule.RunStage
import ir.dastyar.agent.schedule.Task
import ir.dastyar.agent.schedule.TaskPlanner
import ir.dastyar.agent.schedule.TaskStatus
import ir.dastyar.agent.schedule.run.AlarmScheduler
import ir.dastyar.agent.schedule.run.Schedule
import ir.dastyar.agent.schedule.run.ScheduleNotifier
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * ۲.۲۸ (P6، حداقلی): «کارهای زمان‌بندی‌شده» — پیش رو، تکراری فعال، انجام‌شده، ناموفق، لغوشده؛ لغو، و سابقه‌ی اجرا (مرحله و مدرک).
 * بالای صفحه: وضعیت پیش‌نیازها (آلارم دقیق، اعلان، دسترس‌پذیری، بهینه‌سازی باتری و «برنامه‌های خواب» سامسونگ).
 */
class ScheduledTasksActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        val top = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "کارهای زمان‌بندی‌شده", 22f, isBold = true).apply { setPadding(UiKit.dp(ctx, 10), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        root.addView(top)
        box = UiKit.column(this)
        root.addView(box)
        setContentView(ScrollView(this).apply { setBackgroundColor(UiKit.c(UiKit.BG)); addView(root) })
    }

    override fun onResume() { super.onResume(); render() }

    private fun statusFa(s: TaskStatus) = when (s) {
        TaskStatus.SCHEDULED -> "زمان‌بندی‌شده"; TaskStatus.RUNNING -> "در حال اجرا"; TaskStatus.RETRY_PENDING -> "دوباره امتحان می‌شود"
        TaskStatus.COMPLETED -> "انجام شد"; TaskStatus.FAILED -> "ناموفق"; TaskStatus.EXPIRED -> "از موعد گذشت"
        TaskStatus.BLOCKED_BY_PERMISSION -> "اجازه نبود"; TaskStatus.NEEDS_USER -> "نیاز به تو"; TaskStatus.CANCELLED -> "لغو شد"
        TaskStatus.PAUSED -> "متوقف"; else -> s.name
    }

    private fun whenOf(t: Task): String {
        val occ = t.e.nextRunAt ?: t.e.lastRunAt ?: return "—"
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        return TaskPlanner.whenText(LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z), t.recurrence, LocalDateTime.now())
    }

    private fun render() {
        val ctx = this
        lifecycleScope.launch {
            val all = try { Schedule.repo(ctx).all() } catch (_: Exception) { emptyList() }
            box.removeAllViews()
            // ── پیش‌نیازها
            val req = UiKit.card(ctx)
            val exact = AlarmScheduler.canExact(ctx)
            req.addView(UiKit.settingRow(ctx, "آلارم دقیق (آلارم و یادآور)", if (exact) "داده شده: تماس سر دقیقه زده می‌شود" else "داده نشده: ممکن است تا ۱۰ دقیقه دیرتر. لمس کن تا اجازه بدهی.",
                UiKit.pill(ctx, if (exact) "روشن" else "خاموش", exact)) { if (!exact) AlarmScheduler.openExactSettings(ctx) })
            val notif = ScheduleNotifier.enabled(ctx)
            req.addView(UiKit.settingRow(ctx, "اعلان‌ها", if (notif) "نتیجه‌ی هر تماس اعلان می‌شود" else "خاموش: نتیجه فقط همین‌جا دیده می‌شود", UiKit.pill(ctx, if (notif) "روشن" else "خاموش", notif)) { Perms.openAppInfo(ctx) })
            val a11y = Perms.a11y(ctx)
            req.addView(UiKit.settingRow(ctx, "دسترس‌پذیری ولورا", if (a11y) "روشن" else "خاموش: تماس زمان‌بندی‌شده زده نمی‌شود", UiKit.pill(ctx, if (a11y) "روشن" else "خاموش", a11y)) { Perms.openA11y(ctx) })
            val battery = try { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) } catch (_: Exception) { false }
            req.addView(UiKit.settingRow(ctx, "بهینه‌سازی باتری", if (battery) "ولورا محدود نیست" else "محدود است: لمس کن و «بدون محدودیت» را بزن. در سامسونگ: تنظیمات › مراقبت از دستگاه › باتری › برنامه‌هایی که هرگز به خواب نمی‌روند › ولورا",
                UiKit.pill(ctx, if (battery) "خوب" else "محدود", battery)) {
                try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } catch (_: Exception) { Perms.openAppInfo(ctx) }
            })
            // ۲.۲۹: پیامک زمان‌بندی‌شده و آلارم تمام‌صفحه
            val sms = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.SEND_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
            req.addView(UiKit.settingRow(ctx, "ارسال پیامک", if (sms) "داده شده: پیامک زمان‌بندی‌شده خودکار فرستاده می‌شود" else "داده نشده: پیامک زمان‌بندی‌شده فرستاده نمی‌شود (هنگام اولین زمان‌بندی پرسیده می‌شود)",
                UiKit.pill(ctx, if (sms) "روشن" else "خاموش", sms)) { Perms.openAppInfo(ctx) })
            val fsi = ir.dastyar.agent.schedule.run.WakeAlarm.canFullScreen(ctx)
            req.addView(UiKit.settingRow(ctx, "اعلان تمام‌صفحه (آلارم بیداری)", if (fsi) "داده شده: آلارم روی صفحه‌ی قفل باز می‌شود" else "داده نشده: آلارم فقط با اعلان و صدا می‌آید. لمس کن تا اجازه بدهی.",
                UiKit.pill(ctx, if (fsi) "روشن" else "خاموش", fsi)) {
                if (!fsi && android.os.Build.VERSION.SDK_INT >= 34) try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName"))) } catch (_: Exception) { Perms.openAppInfo(ctx) }
            })
            box.addView(req)

            val groups = listOf(
                "پیش رو" to all.filter { it.status.active && !it.recurrence.repeating },
                "تکراری فعال" to all.filter { it.status.active && it.recurrence.repeating },
                "متوقف" to all.filter { it.status == TaskStatus.PAUSED },
                "نیاز به تو / ناموفق" to all.filter { it.status in setOf(TaskStatus.FAILED, TaskStatus.EXPIRED, TaskStatus.BLOCKED_BY_PERMISSION, TaskStatus.NEEDS_USER) },
                // ۲.۲۹.۱: پیام زمان‌بندی‌شده‌ی تلگرام: سابقه («سپرده به تلگرام»)، نه «انجام‌شده»
                "سپرده به تلگرام" to all.filter { it.op.handedOff && it.status == TaskStatus.COMPLETED },
                "انجام‌شده" to all.filter { it.status == TaskStatus.COMPLETED && !it.op.handedOff },
                "لغوشده" to all.filter { it.status == TaskStatus.CANCELLED })
            if (all.isEmpty()) box.addView(UiKit.text(ctx, "هنوز کاری زمان‌بندی نشده. مثلاً بگو: «فردا ساعت ۷ عصر به سارا زنگ بزن»، «جمعه به سعید پیام بده که …»، «سه روز دیگه یادم بنداز …».", 14f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 16), 0, 0) })
            for ((title, list) in groups) {
                if (list.isEmpty()) continue
                box.addView(UiKit.section(ctx, "$title (${FaDigits.toFa(list.size)})"))
                val card = UiKit.card(ctx)
                list.take(30).forEachIndexed { i, t ->
                    if (i > 0) card.addView(UiKit.divider(ctx))
                    val sub = buildString {
                        append(whenOf(t)).append(" · ").append(if (t.op.handedOff && t.status == TaskStatus.COMPLETED) "به تلگرام سپرده شد (ارسال با خود تلگرام)" else statusFa(t.status))
                        t.lastResult?.let { append("\n").append(it.take(160)) }
                        if (t.op == OpType.SMART_CALL && !t.params?.goal.isNullOrBlank()) append("\nهدف: «${t.params!!.goal.take(80)}»")
                    }
                    val trailing = when {
                        t.status.active -> UiKit.secondaryButton(ctx, "لغو") { cancel(t) }
                        t.status == TaskStatus.PAUSED -> UiKit.secondaryButton(ctx, "ادامه") { resume(t) }
                        else -> null
                    }
                    card.addView(UiKit.settingRow(ctx, titleOf(t), sub, trailing) { actions(t) })
                }
                box.addView(card)
            }
        }
    }

    /** ۲.۲۹: عنوان هر نوع کار به فارسی */
    private fun titleOf(t: Task): String {
        val p = t.params
        return when (t.op) {
            OpType.CALL, OpType.SMART_CALL -> "${t.op.fa} با ${p?.label() ?: "؟"}"
            OpType.SMS, OpType.MESSENGER, OpType.TELEGRAM -> "${t.op.fa} به ${p?.label() ?: "؟"}" + (p?.text?.takeIf { it.isNotBlank() }?.let { "\n«${it.take(60)}»" } ?: "")
            OpType.REMINDER -> "یادآور: «${p?.text?.take(60).orEmpty()}»"
            OpType.ALARM -> "آلارم بیداری" + (p?.text?.takeIf { it.isNotBlank() }?.let { " «${it.take(30)}»" } ?: "")
            OpType.WEATHER -> "بررسی هوا" + (p?.extra?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
            OpType.WIFI_OFF -> "خاموش کردن وای‌فای"
        }
    }

    /** ۲.۲۹: لمس ردیف: سابقه، توقف/ادامه، تغییر زمان و تکرار، لغو، حذف */
    private fun actions(t: Task) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items.add("سابقه‌ی اجرا" to { history(t) })
        if (t.status.active && t.status != TaskStatus.RUNNING) items.add("توقف موقت" to { pause(t) })
        if (t.status == TaskStatus.PAUSED) items.add("ادامه" to { resume(t) })
        if (t.status != TaskStatus.RUNNING && t.status != TaskStatus.CANCELLED) items.add("تغییر زمان و تکرار" to { edit(t) })
        if (t.status.active || t.status == TaskStatus.PAUSED) items.add("لغو" to { cancel(t) })
        if (t.status != TaskStatus.RUNNING) items.add("حذف کامل" to { delete(t) })
        android.app.AlertDialog.Builder(this).setTitle(titleOf(t).substringBefore('\n'))
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }.show()
    }

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()

    private fun pause(t: Task) {
        val ctx = this
        lifecycleScope.launch {
            val u = Schedule.repo(ctx).pause(t.id, Actor.USER_TOUCH)
            AlarmScheduler.disarm(ctx, t.id)
            toast(if (u != null && !AlarmScheduler.isArmed(ctx, t.id)) "متوقف شد" else "متوقف نشد (شاید در حال اجراست)")
            render()
        }
    }

    private fun resume(t: Task) {
        val ctx = this
        lifecycleScope.launch {
            val u = Schedule.repo(ctx).resume(t.id, Actor.USER_TOUCH)
            val ok = u != null && u.status == TaskStatus.SCHEDULED && AlarmScheduler.arm(ctx, u) != null && AlarmScheduler.isArmed(ctx, u.id)
            toast(when { ok -> "ادامه پیدا کرد: ${whenOf(u!!)}"; u?.status == TaskStatus.EXPIRED -> "موعد این کار یک‌باره گذشته بود؛ زمان تازه بده."; else -> "ادامه داده نشد" })
            render()
        }
    }

    private fun delete(t: Task) {
        val ctx = this
        android.app.AlertDialog.Builder(this).setMessage("این کار و سابقه‌اش کامل پاک شود؟").setPositiveButton("حذف") { _, _ ->
            lifecycleScope.launch {
                AlarmScheduler.disarm(ctx, t.id)
                ScheduleNotifier.dismiss(ctx, t.id)
                toast(if (Schedule.repo(ctx).delete(t.id)) "حذف شد" else "حذف نشد (در حال اجراست)")
                render()
            }
        }.setNegativeButton("نه", null).show()
    }

    /** تغییر زمان: ساعت ← (یک‌باره: تاریخ) ← تکرار */
    private fun edit(t: Task) {
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        val cur = t.e.nextRunAt?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), z) } ?: LocalDateTime.now().plusHours(1)
        android.app.TimePickerDialog(this, { _, h, m ->
            val wall = java.time.LocalTime.of(h, m)
            val recs = listOf(
                "یک‌باره" to Recurrence.NONE, "هر روز" to Recurrence.DAILY,
                "هر ${TimeExprFa.weekdayFa(cur.dayOfWeek)}" to Recurrence.weekly(cur.dayOfWeek),
                "هر ماه شمسی (همان روز)" to Recurrence.monthly(ir.dastyar.agent.schedule.JalaliCal.fromGregorian(cur.toLocalDate()).third, true),
                "آخر هر ماه شمسی" to Recurrence.monthly(Recurrence.LAST, true),
                "هر ۳۰ دقیقه" to Recurrence.interval(30), "هر ۱ ساعت" to Recurrence.interval(60), "هر ۲ ساعت" to Recurrence.interval(120),
                "بدون تغییر (${TaskPlanner.whenText(cur, t.recurrence, LocalDateTime.now()).substringBefore(" ساعت").substringBefore(" (")})" to t.recurrence)
            android.app.AlertDialog.Builder(this).setTitle("تکرار").setItems(recs.map { it.first }.toTypedArray()) { _, w ->
                val rec = recs[w].second
                if (rec.repeating) applyEdit(t, if (rec.kind == Recurrence.Kind.INTERVAL) LocalDateTime.now().plusMinutes(rec.intervalMin.toLong()).toLocalDate() else java.time.LocalDate.now(),
                    if (rec.kind == Recurrence.Kind.INTERVAL) LocalDateTime.now().plusMinutes(rec.intervalMin.toLong()).toLocalTime().withSecond(0).withNano(0) else wall, rec)
                else android.app.DatePickerDialog(this, { _, y, mo, d -> applyEdit(t, java.time.LocalDate.of(y, mo + 1, d), wall, rec) },
                    cur.year, cur.monthValue - 1, cur.dayOfMonth).show()
            }.show()
        }, cur.hour, cur.minute, true).show()
    }

    private fun applyEdit(t: Task, date: java.time.LocalDate, wall: java.time.LocalTime, rec: Recurrence) {
        val ctx = this
        lifecycleScope.launch {
            val u = Schedule.repo(ctx).reschedule(t.id, date, wall, rec, Actor.USER_TOUCH)
            if (u == null) { toast("این زمان گذشته است؛ زمان آینده انتخاب کن."); return@launch }
            val ok = if (u.status == TaskStatus.PAUSED) { AlarmScheduler.disarm(ctx, u.id); true } else AlarmScheduler.arm(ctx, u) != null && AlarmScheduler.isArmed(ctx, u.id)
            toast(if (ok) "زمان عوض شد: ${whenOf(u)}" else "آلارم زمان تازه ثبت نشد")
            render()
        }
    }

    private fun cancel(t: Task) {
        val ctx = this
        android.app.AlertDialog.Builder(this).setMessage("این کار لغو شود؟").setPositiveButton("لغو کار") { _, _ ->
            lifecycleScope.launch {
                Schedule.repo(ctx).cancel(t.id, Actor.USER_TOUCH)
                AlarmScheduler.disarm(ctx, t.id)
                ScheduleNotifier.dismiss(ctx, t.id)
                render()
            }
        }.setNegativeButton("نه", null).show()
    }

    private fun stageFa(s: String) = when (s) {
        RunStage.INITIATED.name -> "شماره‌گیری شد"; RunStage.CONNECTED.name -> "وصل شد"; RunStage.CALL_COMPLETED.name -> "تماس تمام شد"
        RunStage.CONVERSATION_COMPLETED.name -> "گفت‌وگو کامل شد"; RunStage.SENT.name -> "فرستاده شد (گزارش شبکه)"
        RunStage.NOTIFIED.name -> "اعلان داده شد"; else -> "—"
    }

    private fun history(t: Task) {
        val ctx = this
        lifecycleScope.launch {
            val repo = Schedule.repo(ctx)
            val runs = repo.runs(t.id, 20)
            val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
            val text = if (runs.isEmpty()) "هنوز اجرا نشده." else runs.joinToString("\n\n") { r ->
                val l = LocalDateTime.ofInstant(Instant.ofEpochMilli(r.occurrenceAt), z)
                "${TaskPlanner.dayText(l, LocalDateTime.now())} ${TaskPlanner.clock(l.hour, l.minute)} · ${r.state} · مرحله: ${stageFa(r.stage)} · مدرک: ${r.evidence}" +
                    (repo.runSummary(r)?.let { "\n$it" } ?: "") + (r.errorCode?.let { " ($it)" } ?: "")
            }
            val tv = TextView(ctx).apply { this.text = text; textSize = 13f; setTextIsSelectable(true); setPadding(UiKit.dp(ctx, 18), UiKit.dp(ctx, 8), UiKit.dp(ctx, 18), UiKit.dp(ctx, 8)) }
            android.app.AlertDialog.Builder(ctx).setTitle("سابقه‌ی اجرا").setView(ScrollView(ctx).apply { addView(tv) }).setPositiveButton("بستن", null).show()
        }
    }
}
