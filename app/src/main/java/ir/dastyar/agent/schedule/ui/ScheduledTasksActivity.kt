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
            box.addView(req)

            val groups = listOf(
                "پیش رو" to all.filter { it.status.active && !it.recurrence.repeating },
                "تکراری فعال" to all.filter { it.status.active && it.recurrence.repeating },
                "نیاز به تو / ناموفق" to all.filter { it.status in setOf(TaskStatus.FAILED, TaskStatus.EXPIRED, TaskStatus.BLOCKED_BY_PERMISSION, TaskStatus.NEEDS_USER) },
                "انجام‌شده" to all.filter { it.status == TaskStatus.COMPLETED },
                "لغوشده" to all.filter { it.status == TaskStatus.CANCELLED })
            if (all.isEmpty()) box.addView(UiKit.text(ctx, "هنوز کاری زمان‌بندی نشده. مثلاً بگو: «فردا ساعت ۷ عصر به سارا زنگ بزن».", 14f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 16), 0, 0) })
            for ((title, list) in groups) {
                if (list.isEmpty()) continue
                box.addView(UiKit.section(ctx, "$title (${FaDigits.toFa(list.size)})"))
                val card = UiKit.card(ctx)
                list.take(30).forEachIndexed { i, t ->
                    if (i > 0) card.addView(UiKit.divider(ctx))
                    val kind = if (t.op == OpType.SMART_CALL) "تماس هوشمند" else "تماس"
                    val sub = buildString {
                        append(whenOf(t)).append(" · ").append(statusFa(t.status))
                        t.lastResult?.let { append("\n").append(it.take(160)) }
                        if (t.op == OpType.SMART_CALL && !t.params?.goal.isNullOrBlank()) append("\nهدف: «${t.params!!.goal.take(80)}»")
                    }
                    val trailing = if (t.status.active) UiKit.secondaryButton(ctx, "لغو") { cancel(t) } else null
                    card.addView(UiKit.settingRow(ctx, "$kind با ${t.params?.label() ?: "؟"}", sub, trailing) { history(t) })
                }
                box.addView(card)
            }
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
        RunStage.CONVERSATION_COMPLETED.name -> "گفت‌وگو کامل شد"; else -> "—"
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
