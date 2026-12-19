package ir.dastyar.agent.schedule.run

import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import ir.dastyar.agent.AgentService
import ir.dastyar.agent.schedule.TelegramFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.resume

/**
 * ۲.۲۹.۱: اجرای «Schedule message» خود تلگرام با دسترسی‌پذیری، همان لحظه‌ی ساخت (کاربر حاضر، گوشی باز).
 * مراحل: باز کردن چت (tg://resolve با نام کاربری/شماره، وگرنه جست‌وجوی تلگرام) ← بررسی عنوان چت ← نوشتن متن ← لمس طولانی «ارسال» ←
 * «زمان‌بندی پیام» ← چرخاندن چرخ‌های روز/ساعت/دقیقه با بازخورد متن دکمه‌ی تأیید ← تأیید ← دیدن نشانه‌ی «پیام‌های زمان‌بندی‌شده».
 * هر شکستی صادقانه گزارش می‌شود و متنِ نوشته‌شده در کادر پیام می‌ماند ([TelegramFlow.failText]).
 */
class TelegramScheduler(private val service: AgentService, private val log: (String) -> Unit) {
    sealed class Result {
        object Scheduled : Result()
        data class Failed(val stage: TelegramFlow.Stage, val textLeft: Boolean) : Result()
    }

    private fun roots(pkg: String): List<AccessibilityNodeInfo> = try {
        service.windows.mapNotNull { it.root }.filter { it.packageName?.toString() == pkg }
            .ifEmpty { listOfNotNull(service.rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg }) }
    } catch (_: Exception) { emptyList() }

    private fun all(pkg: String): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, d: Int) {
            if (n == null || d > 40 || out.size > 1500) return
            out.add(n); for (i in 0 until n.childCount) walk(n.getChild(i), d + 1)
        }
        roots(pkg).forEach { walk(it, 0) }
        return out
    }

    private fun label(n: AccessibilityNodeInfo) = (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")

    private suspend fun waitFor(pkg: String, ms: Long, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) {
            all(pkg).firstOrNull(pred)?.let { return it }
            delay(200)
        }
        return null
    }

    private suspend fun gesture(x: Float, y: Float, ms: Long): Boolean = suspendCancellableCoroutine { cont ->
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, ms)).build()
        val ok = service.dispatchGesture(g, object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    private suspend fun click(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n; var d = 0
        while (c != null && d < 6) { if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true; c = c.parent; d++ }
        val r = Rect(); n.getBoundsInScreen(r)
        return !r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), 60)
    }

    private suspend fun longPress(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n; var d = 0
        while (c != null && d < 4) { if (c.isLongClickable && c.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true; c = c.parent; d++ }
        val r = Rect(); n.getBoundsInScreen(r)
        return !r.isEmpty && gesture(r.exactCenterX(), r.exactCenterY(), 900)
    }

    private fun input(pkg: String) = all(pkg).filter { it.isEditable && it.isVisibleToUser }.maxByOrNull { val r = Rect(); it.getBoundsInScreen(r); r.bottom }

    private suspend fun openChat(pkg: String, name: String, number: String, username: String?): Boolean {
        val uri = TelegramFlow.chatUri(username, number)
        if (uri != null) {
            try {
                service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                service.waitForForeground(pkg, 6000)
                delay(900)
                if (input(pkg) != null && TelegramFlow.titleMatches(all(pkg).map { label(it) }, name)) { log("telegram chat opened via ${uri.substringBefore('=')}"); return true }
            } catch (e: Exception) { log("telegram resolve intent failed: ${e.javaClass.simpleName}") }
        }
        // جست‌وجوی خود تلگرام: اسم مخاطب، اولین نتیجه‌ای که همان اسم است
        try {
            service.startActivity(service.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false)
            service.waitForForeground(pkg, 6000); delay(700)
            val search = waitFor(pkg, 3000) { TelegramFlow.isSearch(it.contentDescription?.toString()) || TelegramFlow.isSearch(it.text?.toString()) } ?: return false
            click(search); delay(600)
            val field = waitFor(pkg, 2500) { it.isEditable } ?: return false
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name) })
            delay(1500)
            val hit = all(pkg).firstOrNull { !it.isEditable && it.isVisibleToUser && TelegramFlow.titleMatches(listOf(label(it)), name) } ?: return false
            click(hit); delay(1000)
            val ok = input(pkg) != null && TelegramFlow.titleMatches(all(pkg).map { label(it) }, name)
            log("telegram chat via search ok=$ok")
            return ok
        } catch (_: Exception) { return false }
    }

    /** بستن پنجره‌ها/منوها (Back) بدون پاک کردن متن کادر پیام */
    private fun back() { try { service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) } catch (_: Exception) {} }

    suspend fun run(pkg: String, name: String, number: String, username: String?, text: String, at: LocalDateTime): Result {
        if (!openChat(pkg, name, number, username)) {
            // چتی باز شد ولی مال او نبود؟ (امنیت: چیزی نوشته نشد)
            return Result.Failed(if (input(pkg) != null) TelegramFlow.Stage.WRONG_CHAT else TelegramFlow.Stage.OPEN_CHAT, false)
        }
        val box = input(pkg) ?: return Result.Failed(TelegramFlow.Stage.TYPE_TEXT, false)
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val typed = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
        delay(500)
        box.refresh()
        if (!typed || box.text?.toString()?.contains(text.take(15)) != true) return Result.Failed(TelegramFlow.Stage.TYPE_TEXT, false)
        log("telegram text typed (${text.length} chars)")
        val send = waitFor(pkg, 2500) { TelegramFlow.isSendButton(it.contentDescription?.toString()) } ?: return Result.Failed(TelegramFlow.Stage.SEND_BUTTON, true)
        if (!longPress(send)) return Result.Failed(TelegramFlow.Stage.SEND_BUTTON, true)
        val item = waitFor(pkg, 2500) { TelegramFlow.isScheduleItem(label(it)) } ?: run { back(); return Result.Failed(TelegramFlow.Stage.MENU, true) }
        click(item); delay(900)
        // پنجره‌ی زمان‌بندی: دکمه‌ای که متنش تاریخ و ساعت دارد، و سه چرخ (روز، ساعت، دقیقه) از چپ به راست
        val today = LocalDate.now()
        fun button(): Pair<AccessibilityNodeInfo, TelegramFlow.Shown>? = all(pkg).firstNotNullOfOrNull { n ->
            val l = label(n).trim(); if (l.length > 80 || n.isEditable) null else TelegramFlow.parseButton(l, today)?.let { n to it }
        }
        var b = button() ?: run { back(); return Result.Failed(TelegramFlow.Stage.PICKER, true) }
        val wheels = all(pkg).filter { it.isScrollable && it.isVisibleToUser }
        log("telegram picker: scrollables=${wheels.size} shown=${b.second}")
        // کدام چرخ کدام است؟ هر چرخ یک قدم جلو، دیدن این‌که روز/ساعت/دقیقه‌ی دکمه عوض شد، و یک قدم برگشت (ترتیب چپ/راست در فارسی و انگلیسی فرق دارد)
        val role = HashMap<Int, AccessibilityNodeInfo>()   // 0 روز، 1 ساعت، 2 دقیقه
        for (w in wheels) {
            if (role.size == 3) break
            val before = b.second
            if (!w.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) continue
            delay(150)
            val after = button()?.second ?: continue
            val r = when { after.date != before.date -> 0; after.hour != before.hour -> 1; after.minute != before.minute -> 2; else -> -1 }
            w.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD); delay(150)
            b = button() ?: break
            if (r >= 0 && r !in role) role[r] = w
        }
        if (role.size < 3) { log("telegram picker: wheels identified=${role.keys}"); back(); return Result.Failed(TelegramFlow.Stage.PICKER, true) }
        // هر چرخ: قدم‌به‌قدم، با بازخواندن دکمه بعد از هر قدم (سقف قدم‌ها؛ حلقه‌ی بی‌پایان ندارد)
        suspend fun turn(wheel: AccessibilityNodeInfo, need: () -> Int, cap: Int): Boolean {
            var guard = 0
            while (need() != 0 && guard < cap) {
                val act = if (need() > 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                if (!wheel.performAction(act)) return false
                delay(120); guard++
                b = button() ?: return false
            }
            return need() == 0
        }
        val ok = turn(role[0]!!, { TelegramFlow.steps(b.second, at).days }, 370) &&
            turn(role[1]!!, { TelegramFlow.steps(b.second, at).hours }, 30) &&
            turn(role[2]!!, { TelegramFlow.steps(b.second, at).minutes }, 70)
        b = button() ?: run { back(); return Result.Failed(TelegramFlow.Stage.PICKER, true) }
        if (!ok || !TelegramFlow.matches(b.second, at)) { log("telegram picker mismatch shown=${b.second}"); back(); return Result.Failed(TelegramFlow.Stage.PICKER, true) }
        if (!click(b.first)) { back(); return Result.Failed(TelegramFlow.Stage.CONFIRM, true) }
        delay(1500)
        // مدرک: متن از کادر رفت و نشانه‌ی «پیام‌های زمان‌بندی‌شده» دیده شد
        val boxNow = input(pkg)?.text?.toString().orEmpty()
        val indicator = waitFor(pkg, 3000) { TelegramFlow.isScheduledIndicator(label(it)) } != null
        log("telegram verify textCleared=${!boxNow.contains(text.take(15))} indicator=$indicator")
        return if (indicator && !boxNow.contains(text.take(15))) Result.Scheduled else Result.Failed(TelegramFlow.Stage.VERIFY, boxNow.contains(text.take(15)))
    }
}
