package ir.dastyar.agent

/** خلاصه‌ی سبک یک صفحه برای مقایسه (منطق خالص، با تست واحد). */
data class ScreenSnap(val pkg: String, val items: List<Item>) {
    data class Item(val role: String, val label: String, val checked: Boolean, val editable: Boolean, val text: String)

    /** اثر انگشت ساده برای این‌که بفهمیم صفحه عوض شده یا نه. */
    fun fingerprint(): Int = (pkg + "\n" + items.joinToString("\n") { "${it.role}|${it.label}|${it.checked}" }).hashCode()
}

object ScreenDiff {
    /** «صفحه عوض شد: …» یا «هیچ تغییری دیده نشد». */
    fun summarize(before: ScreenSnap?, after: ScreenSnap): String {
        if (before == null) return ""
        val out = mutableListOf<String>()
        if (before.pkg != after.pkg) out.add("اپ جلو عوض شد: ${before.pkg} ← ${after.pkg}")
        val oldLabels = before.items.map { it.label }.filter { it.isNotBlank() }.toSet()
        val newLabels = after.items.map { it.label }.filter { it.isNotBlank() }
        val added = newLabels.filter { it !in oldLabels }.distinct()
        val removed = oldLabels.count { l -> after.items.none { it.label == l } }
        if (added.isNotEmpty()) out.add("المان‌های تازه: " + added.take(5).joinToString("، ") { "«" + it.take(40) + "»" } + if (added.size > 5) " و ${added.size - 5} مورد دیگر" else "")
        if (removed > 0) out.add("$removed المان قبلی دیگر دیده نمی‌شود")
        val oldByLabel = before.items.groupBy { it.label }
        val checkedChanged = after.items.filter { a -> oldByLabel[a.label]?.let { olds -> olds.size == 1 && olds[0].checked != a.checked } == true && a.label.isNotBlank() }
        if (checkedChanged.isNotEmpty()) out.add("وضعیت تغییر کرد: " + checkedChanged.take(3).joinToString("، ") { "«${it.label.take(30)}» ${if (it.checked) "روشن/انتخاب شد" else "خاموش شد"}" })
        val oldFields = before.items.filter { it.editable }.map { it.text }
        val newFields = after.items.filter { it.editable }.map { it.text }
        if (oldFields != newFields && (oldFields.isNotEmpty() || newFields.isNotEmpty())) out.add("متن فیلد تغییر کرد")
        return if (out.isEmpty()) "هیچ تغییری روی صفحه دیده نشد." else "صفحه عوض شد: " + out.joinToString("؛ ") + "."
    }
}
