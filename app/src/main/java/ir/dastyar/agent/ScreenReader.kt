package ir.dastyar.agent

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

data class UiElement(
    val index: Int,
    val node: AccessibilityNodeInfo,
    val bounds: Rect,
    val label: String,
    val role: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val isPassword: Boolean
)

data class ScreenState(
    val packageName: String,
    val elements: List<UiElement>,
    val description: String,
    val hasPasswordField: Boolean,
    val screenW: Int,
    val screenH: Int,
    /** خلاصه‌ی سبک برای مقایسه‌ی قبل/بعد (ScreenDiff) و بررسی مدرک finish */
    val snap: ScreenSnap = ScreenSnap(packageName, emptyList())
)

/** درخت المان‌های صفحه را می‌خواند و یک فهرست شماره‌دار و فشرده برای مدل می‌سازد. */
object ScreenReader {
    private const val MAX_ELEMENTS = 160
    private const val MAX_LABEL = 80
    /** سقف گره‌هایی که در هر خواندن پیمایش می‌شوند (هر getChild یک IPC است) */
    private const val MAX_VISITED = 2500

    /** روی ترد پس‌زمینه صدا زده می‌شود (AgentService.readScreen)، نه ترد اصلی. */
    fun read(service: AgentService, screenW: Int, screenH: Int): ScreenState {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        var keyboard = false
        try {
            // اول اپ فعال، بعد بقیه؛ کیبورد و پنجره‌ی خودمان فهرست نمی‌شوند (WindowOrder)
            // تا سهمیه‌ی المان‌ها صرف کیبورد/نوار وضعیت نشود و شماره‌ها با باز شدن کیبورد جابه‌جا نشوند.
            val ws = service.windows.mapNotNull { w ->
                val r = w.root ?: return@mapNotNull null
                val own = r.packageName?.toString() == service.packageName
                Triple(w, r, WindowOrder.W(w.type, w.layer, w.isActive, own))
            }
            keyboard = WindowOrder.keyboardOpen(ws.map { it.third })
            val order = WindowOrder.order(ws.map { it.third }, includeOwn = HandsProbe.active)
            order.forEach { o -> ws.firstOrNull { it.third === o }?.let { roots.add(it.second) } }
        } catch (_: Exception) { }
        if (roots.isEmpty()) service.rootInActiveWindow?.let {
            if (it.packageName?.toString() != service.packageName || HandsProbe.active) roots.add(it)
        }

        val activePkg = service.rootInActiveWindow?.packageName?.toString()
            ?: roots.firstOrNull()?.packageName?.toString() ?: "نامشخص"

        val out = mutableListOf<UiElement>()
        var hasPassword = false
        val screen = Rect(0, 0, screenW, screenH)
        var visited = 0
        val kept = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<AccessibilityNodeInfo, Boolean>())

        fun child(n: AccessibilityNodeInfo, i: Int): AccessibilityNodeInfo? = try { n.getChild(i) } catch (_: Exception) { null }
        fun release(n: AccessibilityNodeInfo) {
            // در API کمتر از 33 گره‌هایی که نگه نمی‌داریم باید recycle شوند تا حافظه/IPC نشت نکند
            if (Build.VERSION.SDK_INT < 33 && n !in kept) try { @Suppress("DEPRECATION") n.recycle() } catch (_: Exception) {}
        }

        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null) return
            if (depth > 40 || out.size >= MAX_ELEMENTS || ++visited > MAX_VISITED) return
            if (!n.isVisibleToUser) return
            val b = Rect(); n.getBoundsInScreen(b)
            if (!Rect.intersects(b, screen) || b.width() <= 1 || b.height() <= 1) {
                // ممکن است بچه‌ها دیده شوند
                for (i in 0 until n.childCount) { val c = child(n, i) ?: continue; walk(c, depth + 1); release(c) }
                return
            }
            val pwd = n.isPassword
            if (pwd) hasPassword = true
            val editable = n.isEditable
            val clickable = n.isClickable || n.isLongClickable || n.isCheckable
            val scrollable = n.isScrollable

            val label = if (pwd) "[فیلد رمز — محتوا هرگز خوانده نمی‌شود]" else buildLabel(n)
            // 2.32.41 §135: a slider (RangeInfo) is a control even when it is neither clickable nor labelled (SeekBar)
            val ranged = try { n.rangeInfo != null } catch (_: Exception) { false }
            val interesting = clickable || editable || scrollable || ranged || label.isNotBlank()
            if (interesting) {
                // متن‌های تکراری بچه را حذف کن تا فهرست کوتاه بماند
                val dup = out.lastOrNull()?.let { it.label == label && it.bounds.contains(b) && !clickable && !editable } ?: false
                if (!dup) {
                    kept.add(n)
                    out.add(
                        UiElement(
                            out.size, n, b, label.take(MAX_LABEL),
                            roleOf(n), clickable, editable, scrollable, pwd
                        )
                    )
                }
            }
            for (i in 0 until n.childCount) { val c = child(n, i) ?: continue; walk(c, depth + 1); release(c) }
        }
        roots.forEach { walk(it, 0) }

        val sb = StringBuilder()
        sb.append("اپ فعال: ").append(activePkg).append('\n')
        sb.append("اندازه‌ی صفحه: ${screenW}x$screenH — مختصات به مقیاس ۰ تا ۱۰۰۰ داده شده‌اند.\n")
        if (keyboard) sb.append("(کیبورد باز است؛ کلیدهایش فهرست نشده‌اند. برای نوشتن type_text و برای Enter/جستجو submit=true بزن.)\n")
        sb.append("المان‌ها:\n")
        for (e in out) {
            val cx = e.bounds.centerX() * 1000 / screenW.coerceAtLeast(1)
            val cy = e.bounds.centerY() * 1000 / screenH.coerceAtLeast(1)
            sb.append('[').append(e.index).append("] ").append(e.role)
            if (e.label.isNotBlank()) sb.append(" «").append(TextMask.maskSensitive(e.label)).append('»')
            val flags = mutableListOf<String>()
            if (e.clickable) flags.add("clickable")
            if (e.editable) flags.add("editable")
            if (e.scrollable) flags.add("scrollable")
            if (e.isPassword) flags.add("password")
            if (e.node.isChecked) flags.add("checked")
            if (e.node.isFocused) flags.add("focused")
            if (!e.node.isEnabled) flags.add("disabled")
            // 2.32.41 §135: a slider's range and value (set_value sets it exactly), and the box of sliders/lists (drag inside, timeline strips)
            val ri = try { e.node.rangeInfo } catch (_: Exception) { null }
            if (ri != null) flags.add("range ${num(ri.min)}..${num(ri.max)}=${num(ri.current)}")
            if (flags.isNotEmpty()) sb.append(" {").append(flags.joinToString(",")).append('}')
            sb.append(" @(").append(cx).append(',').append(cy).append(")")
            if (ri != null || e.scrollable) sb.append(" box(").append(e.bounds.left * 1000 / screenW.coerceAtLeast(1)).append(',')
                .append(e.bounds.top * 1000 / screenH.coerceAtLeast(1)).append(',').append(e.bounds.right * 1000 / screenW.coerceAtLeast(1)).append(',')
                .append(e.bounds.bottom * 1000 / screenH.coerceAtLeast(1)).append(')')
            sb.append('\n')
        }
        if (out.isEmpty()) sb.append("(هیچ المانی خوانده نشد؛ از اسکرین‌شات و tap_xy استفاده کن)\n")
        val snap = ScreenSnap(activePkg, out.map { e ->
            // برچسب‌ها در خلاصه‌ی تغییر صفحه هم به مدل می‌روند، پس کد یک‌بارمصرف/کارت/شبا ماسک می‌شود
            ScreenSnap.Item(e.role, TextMask.maskSensitive(e.label), e.node.isChecked, e.editable,
                if (e.editable && !e.isPassword && !e.node.isShowingHintText) e.node.text?.toString().orEmpty() else "")
        })
        return ScreenState(activePkg, out, sb.toString(), hasPassword, screenW, screenH, snap)
    }

    private fun num(v: Float): String = if (v == Math.round(v).toFloat()) Math.round(v).toString() else String.format(java.util.Locale.US, "%.2f", v)

    private fun buildLabel(n: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() && it !in parts }?.let { parts.add(it) }
        if (parts.isEmpty() && n.isEditable) {
            n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add("راهنما: $it") }
        }
        // دکمه‌ی فقط‌آیکون: برچسب از متن/توضیح بچه‌ها (تا دو سطح)، تا مدل حدس نزند
        if (parts.isEmpty() && n.isClickable) childLabel(n, 0)?.let { parts.add(it) }
        if (parts.isEmpty()) {
            n.viewIdResourceName?.substringAfter(":id/")?.takeIf { it.isNotEmpty() && (n.isClickable || n.isEditable) }
                ?.let { parts.add("#$it") }
        }
        return parts.joinToString(" | ").replace('\n', ' ')
    }

    private fun childLabel(n: AccessibilityNodeInfo, depth: Int): String? {
        if (depth >= 2) return null
        for (i in 0 until minOf(n.childCount, 6)) {
            val c = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
            val t = (c.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: c.text?.toString()?.trim()?.takeIf { it.isNotEmpty() })
            val r = t ?: childLabel(c, depth + 1)
            if (r != null) return r.take(MAX_LABEL)
        }
        return null
    }

    private fun roleOf(n: AccessibilityNodeInfo): String {
        val c = n.className?.toString()?.substringAfterLast('.') ?: "View"
        return when {
            n.isEditable -> "EditText"
            c.contains("Button") -> "Button"
            c.contains("Switch") || c.contains("CheckBox") || c.contains("Radio") -> c
            c.contains("Image") -> "Image"
            c.contains("Text") -> "Text"
            c.contains("Recycler") || c.contains("ListView") || c.contains("ScrollView") -> "List"
            else -> c
        }
    }
}
