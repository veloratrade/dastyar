package ir.dastyar.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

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
    val screenH: Int
)

/** درخت المان‌های صفحه را می‌خواند و یک فهرست شماره‌دار و فشرده برای مدل می‌سازد. */
object ScreenReader {
    private const val MAX_ELEMENTS = 160
    private const val MAX_LABEL = 80

    fun read(service: AgentService, screenW: Int, screenH: Int): ScreenState {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            service.windows
                .sortedByDescending { it.layer }
                .forEach { w ->
                    val r = w.root ?: return@forEach
                    if (r.packageName?.toString() == service.packageName) return@forEach
                    // کیبورد را هم نگه می‌داریم چون گاهی لازم است، ولی اپ خودمان نه
                    if (w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) return@forEach
                    roots.add(r)
                }
        } catch (_: Exception) { }
        if (roots.isEmpty()) service.rootInActiveWindow?.let {
            if (it.packageName?.toString() != service.packageName) roots.add(it)
        }

        val activePkg = service.rootInActiveWindow?.packageName?.toString()
            ?: roots.firstOrNull()?.packageName?.toString() ?: "نامشخص"

        val out = mutableListOf<UiElement>()
        var hasPassword = false
        val screen = Rect(0, 0, screenW, screenH)

        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || out.size >= MAX_ELEMENTS) return
            if (!n.isVisibleToUser) return
            val b = Rect(); n.getBoundsInScreen(b)
            if (!Rect.intersects(b, screen) || b.width() <= 1 || b.height() <= 1) {
                // ممکن است بچه‌ها دیده شوند
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
                return
            }
            val pwd = n.isPassword
            if (pwd) hasPassword = true
            val editable = n.isEditable
            val clickable = n.isClickable || n.isLongClickable || n.isCheckable
            val scrollable = n.isScrollable

            val label = if (pwd) "[فیلد رمز — محتوا هرگز خوانده نمی‌شود]" else buildLabel(n)
            val interesting = clickable || editable || scrollable || label.isNotBlank()
            if (interesting && (label.isNotBlank() || clickable || editable || scrollable)) {
                // متن‌های تکراری بچه را حذف کن تا فهرست کوتاه بماند
                val dup = out.lastOrNull()?.let { it.label == label && it.bounds.contains(b) && !clickable && !editable } ?: false
                if (!dup) {
                    out.add(
                        UiElement(
                            out.size, n, b, label.take(MAX_LABEL),
                            roleOf(n), clickable, editable, scrollable, pwd
                        )
                    )
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        roots.forEach { walk(it, 0) }

        val sb = StringBuilder()
        sb.append("اپ فعال: ").append(activePkg).append('\n')
        sb.append("اندازه‌ی صفحه: ${screenW}x$screenH — مختصات به مقیاس ۰ تا ۱۰۰۰ داده شده‌اند.\n")
        sb.append("المان‌ها:\n")
        for (e in out) {
            val cx = e.bounds.centerX() * 1000 / screenW.coerceAtLeast(1)
            val cy = e.bounds.centerY() * 1000 / screenH.coerceAtLeast(1)
            sb.append('[').append(e.index).append("] ").append(e.role)
            if (e.label.isNotBlank()) sb.append(" «").append(e.label).append('»')
            val flags = mutableListOf<String>()
            if (e.clickable) flags.add("clickable")
            if (e.editable) flags.add("editable")
            if (e.scrollable) flags.add("scrollable")
            if (e.isPassword) flags.add("password")
            if (e.node.isChecked) flags.add("checked")
            if (e.node.isFocused) flags.add("focused")
            if (!e.node.isEnabled) flags.add("disabled")
            if (flags.isNotEmpty()) sb.append(" {").append(flags.joinToString(",")).append('}')
            sb.append(" @(").append(cx).append(',').append(cy).append(")\n")
        }
        if (out.isEmpty()) sb.append("(هیچ المانی خوانده نشد؛ از اسکرین‌شات و tap_xy استفاده کن)\n")
        return ScreenState(activePkg, out, sb.toString(), hasPassword, screenW, screenH)
    }

    private fun buildLabel(n: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() && it !in parts }?.let { parts.add(it) }
        if (parts.isEmpty() && n.isEditable) {
            n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add("راهنما: $it") }
        }
        if (parts.isEmpty()) {
            n.viewIdResourceName?.substringAfter(":id/")?.takeIf { it.isNotEmpty() && (n.isClickable || n.isEditable) }
                ?.let { parts.add("#$it") }
        }
        return parts.joinToString(" | ").replace('\n', ' ')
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
