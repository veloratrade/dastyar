package ir.dastyar.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** اجرای اقدام‌هایی که مدل انتخاب کرده، با بررسی امنیتی قبل از اقدام‌های حساس. */
class ActionExecutor(private val service: AgentService) {

    suspend fun execute(call: FunctionCall, state: ScreenState): String {
        val a = call.args
        val desc = a.optString("description")
        val modelRisk = SafetyGuard.parseModelRisk(a.optString("risk"))

        fun element(): UiElement? = state.elements.getOrNull(a.optInt("index", -1))

        return when (call.name) {
            "tap", "long_press" -> {
                val e = element() ?: return "خطا: المان ${a.optInt("index")} وجود ندارد."
                // ردیف‌های لیست (مثل یک چت در تلگرام) متن بلند دارند و دکمه‌ی ارسال/پرداخت نیستند؛
                // فقط دکمه‌ها (متن کوتاه یا آیکون) بررسی امنیتی می‌شوند
                val isRow = e.label.length > 30
                val text = if (isRow) "" else e.label + " " + (e.node.viewIdResourceName ?: "")
                val mRisk = if (isRow && modelRisk == SafetyGuard.Risk.SEND_MESSAGE) SafetyGuard.Risk.NONE else modelRisk
                if (!confirmIfRisky(mRisk, SafetyGuard.detect(text, state.packageName), desc, e.label)) return REJECTED
                if (call.name == "tap") tap(e) else longPress(e)
            }
            "tap_xy" -> {
                if (!confirmIfRisky(modelRisk, SafetyGuard.Risk.NONE, desc, "")) return REJECTED
                val x = a.optInt("x") * state.screenW / 1000f
                val y = a.optInt("y") * state.screenH / 1000f
                if (gesture(x, y, x, y, 60)) "تپ روی ($x,$y) انجام شد." else "خطا: تپ انجام نشد."
            }
            "type_text" -> {
                val e = element() ?: return "خطا: المان ${a.optInt("index")} وجود ندارد."
                if (e.isPassword || e.node.isPassword) return "رد شد: نوشتن در فیلد رمز مجاز نیست. با ask_user از کاربر بخواه خودش وارد کند."
                val submit = a.optBoolean("submit", false)
                val auto = if (submit) SafetyGuard.detect("", state.packageName, SafetyGuard.isMessagingApp(state.packageName)) else SafetyGuard.Risk.NONE
                if (!confirmIfRisky(modelRisk, auto, desc, a.optString("text"))) return REJECTED
                typeText(e, a.optString("text"), submit)
            }
            "scroll" -> scroll(a.optString("direction", "down"), state.elements.getOrNull(a.optInt("index", -1)), state)
            "swipe" -> {
                if (!confirmIfRisky(modelRisk, SafetyGuard.Risk.NONE, desc, "")) return REJECTED
                val ok = gesture(
                    a.optInt("x1") * state.screenW / 1000f, a.optInt("y1") * state.screenH / 1000f,
                    a.optInt("x2") * state.screenW / 1000f, a.optInt("y2") * state.screenH / 1000f,
                    a.optLong("duration_ms", 350).coerceIn(50, 3000)
                )
                if (ok) "کشیدن انجام شد." else "خطا: کشیدن انجام نشد."
            }
            "global_action" -> {
                val act = when (a.optString("action")) {
                    "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                    "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                    "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                    "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                    "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                    else -> return "خطا: action نامعتبر."
                }
                if (service.performGlobalAction(act)) "انجام شد." else "خطا: انجام نشد."
            }
            "open_app" -> openApp(a.optString("name"))
            "say" -> { service.speaker.speak(a.optString("text")); "گفته شد." }
            "wait" -> { delay(a.optLong("seconds", 2).coerceIn(1, 10) * 1000); "صبر کردم." }
            else -> "خطا: تابع ناشناخته ${call.name}"
        }
    }

    private suspend fun confirmIfRisky(model: SafetyGuard.Risk, auto: SafetyGuard.Risk, desc: String, detail: String): Boolean {
        val risk = if (model != SafetyGuard.Risk.NONE) model else auto
        if (risk == SafetyGuard.Risk.NONE) return true
        val text = buildString {
            append("تأیید لازم است (").append(risk.fa).append(")\n")
            append(desc.ifBlank { "اقدام حساس" })
            if (detail.isNotBlank()) append("\n«").append(detail.take(120)).append("»")
        }
        return service.overlay.askConfirmation(text)
    }

    private fun clickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var d = 0
        while (cur != null && d < 8) {
            if (cur.isClickable) return cur
            cur = cur.parent; d++
        }
        return null
    }

    private suspend fun tap(e: UiElement): String {
        val target = clickableAncestor(e.node)
        if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "تپ روی [${e.index}] انجام شد."
        val x = e.bounds.exactCenterX(); val y = e.bounds.exactCenterY()
        return if (gesture(x, y, x, y, 60)) "تپ (با لمس) روی [${e.index}] انجام شد." else "خطا: تپ انجام نشد."
    }

    private suspend fun longPress(e: UiElement): String {
        var cur: AccessibilityNodeInfo? = e.node
        var d = 0
        while (cur != null && d < 8) {
            if (cur.isLongClickable && cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return "لمس طولانی انجام شد."
            cur = cur.parent; d++
        }
        val x = e.bounds.exactCenterX(); val y = e.bounds.exactCenterY()
        return if (gesture(x, y, x, y, 800)) "لمس طولانی انجام شد." else "خطا: لمس طولانی انجام نشد."
    }

    private suspend fun typeText(e: UiElement, text: String, submit: Boolean): String {
        val n = e.node
        if (!n.isFocused) n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            // بعضی اپ‌ها SET_TEXT را قبول نمی‌کنند: از طریق کلیپ‌بورد جای‌گذاری کن
            try {
                val cm = service.getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("dastyar", text))
                delay(150)
                ok = n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (_: Exception) {}
        }
        if (!ok) return "خطا: نوشتن در [${e.index}] ممکن نشد."
        if (submit) {
            delay(300)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val imeEnter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                if (!n.performAction(imeEnter)) return "متن نوشته شد ولی Enter کار نکرد؛ دکمه‌ی جستجو/ارسال را تپ کن."
            } else return "متن نوشته شد؛ برای ثبت، دکمه‌ی جستجو/ارسال را تپ کن."
        }
        return "متن در [${e.index}] نوشته شد${if (submit) " و Enter زده شد" else ""}."
    }

    private suspend fun scroll(dir: String, e: UiElement?, state: ScreenState): String {
        if (e != null && e.scrollable) {
            val act = if (dir == "down" || dir == "right") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (e.node.performAction(act)) return "اسکرول $dir انجام شد."
        }
        val w = state.screenW.toFloat(); val h = state.screenH.toFloat()
        val ok = when (dir) {
            "down" -> gesture(w / 2, h * 0.72f, w / 2, h * 0.30f, 350)
            "up" -> gesture(w / 2, h * 0.30f, w / 2, h * 0.72f, 350)
            "left" -> gesture(w * 0.25f, h / 2, w * 0.80f, h / 2, 300)
            else -> gesture(w * 0.80f, h / 2, w * 0.25f, h / 2, 300)
        }
        return if (ok) "اسکرول $dir انجام شد." else "خطا: اسکرول انجام نشد."
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long): Boolean {
        val path = Path().apply { moveTo(x1.coerceAtLeast(0f), y1.coerceAtLeast(0f)); lineTo(x2.coerceAtLeast(0f), y2.coerceAtLeast(0f)) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration.coerceAtLeast(1)))
            .build()
        service.overlay.setTouchable(false)
        delay(60)
        val result = suspendCancellableCoroutine { cont ->
            val ok = service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
            if (!ok && cont.isActive) cont.resume(false)
        }
        service.overlay.setTouchable(true)
        return result
    }

    private fun norm(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "").replace(" ", "")

    private fun openApp(name: String): String {
        val pm = service.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = if (Build.VERSION.SDK_INT >= 33)
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
        val q = norm(name)
        val aliases = mapOf(
            "تلگرام" to "telegram", "واتساپ" to "whatsapp", "اینستاگرام" to "instagram", "کروم" to "chrome",
            "یوتیوب" to "youtube", "تنظیمات" to "settings", "دوربین" to "camera", "گالری" to "gallery",
            "پیامک" to "messages", "پیام‌ها" to "messages", "مخاطبین" to "contacts", "تلفن" to "phone",
            "ساعت" to "clock", "تقویم" to "calendar", "نقشه" to "maps", "جیمیل" to "gmail", "ماشین‌حساب" to "calculator",
            "پلی‌استور" to "playstore", "بازار" to "bazaar", "ایتا" to "eitaa", "روبیکا" to "rubika", "بله" to "bale"
        )
        val alt = aliases.entries.firstOrNull { norm(it.key) == q }?.value
        val scored = apps.map { ri ->
            val label = norm(ri.loadLabel(pm).toString())
            val pkg = ri.activityInfo.packageName.lowercase()
            val score = when {
                label == q || (alt != null && label == alt) -> 100
                label.startsWith(q) -> 80
                label.contains(q) || (alt != null && (label.contains(alt) || pkg.contains(alt))) -> 60
                pkg.contains(q) -> 40
                else -> 0
            }
            score to ri
        }.filter { it.first > 0 && it.second.activityInfo.packageName != service.packageName }
            .sortedByDescending { it.first }

        val best = scored.firstOrNull()?.second
            ?: return "اپی با اسم «$name» پیدا نشد. چند اپ نصب‌شده: " +
                apps.take(40).joinToString("، ") { it.loadLabel(pm).toString() }
        val launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName)
            ?: return "خطا: اپ قابل اجرا نیست."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        service.startActivity(launch)
        return "اپ «${best.loadLabel(pm)}» باز شد."
    }

    companion object { const val REJECTED = "REJECTED: کاربر این اقدام را تأیید نکرد. دوباره امتحانش نکن؛ finish کن." }
}
