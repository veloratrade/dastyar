package ir.dastyar.agent

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** گفت‌وگوهای مشترک تنظیمات و منوی ≡ (حافظه، گزارش اقدام‌ها، اسم‌های یادگرفته) — همان رفتار ۲.۲۹.۳ */
object SettingsDialogs {
    private val prefs get() = DastyarApp.app.prefs

    /** فهرست چیزهایی که ولورا درباره‌ی کاربر به یاد دارد: حذف تکی، افزودن دستی، و دیدن زمینه‌ی فعلی. */
    fun memory(a: Activity, changed: () -> Unit = {}) {
        val m = DastyarApp.app.memory
        val facts = m.facts.items.toList()
        val items = (facts.map { "• " + it.text + when (it.kind) { FactKind.FACT -> ""; FactKind.PREFERENCE -> " (ترجیح)"; FactKind.TEMPORARY -> " (موقت)"; FactKind.ASSUMPTION -> " (حدس)"; FactKind.OUTDATED -> " (قدیمی؛ دیگر درست نیست)" } } + listOf("＋ افزودن چیز تازه", "زمینه‌ی فعلی و آخرین گفت‌وگوها…")).toTypedArray()
        AlertDialog.Builder(a)
            .setTitle(if (facts.isEmpty()) "حافظه ولورا (هنوز چیزی ذخیره نشده)" else "حافظه ولورا — برای حذف روی هر مورد بزنید")
            .setItems(items) { _, i ->
                when {
                    i < facts.size -> AlertDialog.Builder(a).setMessage("«${facts[i].text}» فراموش شود؟")
                        .setPositiveButton("فراموش کن") { _, _ -> m.removeFactAt(i); changed(); memory(a, changed) }
                        .setNegativeButton("نه") { _, _ -> memory(a, changed) }.show()
                    i == facts.size -> {
                        val input = UiKit.input(a, "مثلاً: خواهرم اسمش ساراست")
                        AlertDialog.Builder(a).setTitle("افزودن به حافظه").setView(input)
                            .setPositiveButton("ذخیره") { _, _ ->
                                val r = m.addFact(input.text.toString())
                                Toast.makeText(a, if (r == UserFacts.AddResult.REJECTED_SENSITIVE) "رمز، کد و شماره‌ی کارت ذخیره نمی‌شود" else "ذخیره شد", Toast.LENGTH_SHORT).show()
                                changed(); memory(a, changed)
                            }.setNegativeButton("لغو", null).show()
                    }
                    else -> {
                        val txt = m.systemBlock().ifBlank { "هنوز چیزی به یاد نمانده." }
                        val tv = TextView(a).apply { text = txt; textSize = 12f; setTextIsSelectable(true); setPadding(UiKit.dp(a, 16), UiKit.dp(a, 8), UiKit.dp(a, 16), UiKit.dp(a, 8)) }
                        AlertDialog.Builder(a).setTitle("آنچه ولورا الان به یاد دارد")
                            .setView(ScrollView(a).apply { addView(tv) })
                            .setPositiveButton("بستن", null)
                            .setNegativeButton("فراموش کردن گفت‌وگوها") { _, _ -> m.clearConversation(); changed() }.show()
                    }
                }
            }
            .setPositiveButton("بستن", null)
            .show()
    }

    fun clearMemory(a: Activity, changed: () -> Unit = {}) {
        AlertDialog.Builder(a)
            .setTitle("پاک کردن همه‌ی حافظه؟")
            .setMessage("همه‌ی گفت‌وگوهای به‌یادمانده، زمینه (آخرین شخص، آهنگ، کار نیمه‌کاره) و چیزهایی که ولورا درباره‌ی شما ذخیره کرده پاک می‌شود. برگشت‌پذیر نیست.")
            .setPositiveButton("پاک کن") { _, _ -> DastyarApp.app.memory.clearAll(); changed(); Toast.makeText(a, "حافظه پاک شد", Toast.LENGTH_SHORT).show() }
            .setNegativeButton("نه", null).show()
    }

    fun actionLog(a: Activity) {
        val lines = prefs.actionLog.split('\n').filter { it.isNotBlank() }.takeLast(80).reversed()
        val df = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
        val text = if (lines.isEmpty()) "هنوز اقدامی ثبت نشده." else lines.joinToString("\n") { l ->
            val p = l.split('|')
            if (p.size < 5) l else "${df.format(java.util.Date(p[0].toLongOrNull() ?: 0))}  ${p[1]}  ${p[2]}  ${if (p[3] != "NONE") p[3] + "  " else ""}${p[4]}"
        }
        val tv = TextView(a).apply {
            this.text = text; textSize = 11f; setTextIsSelectable(true); textDirection = View.TEXT_DIRECTION_LTR
            setPadding(UiKit.dp(context, 16), UiKit.dp(context, 8), UiKit.dp(context, 16), UiKit.dp(context, 8))
        }
        AlertDialog.Builder(a)
            .setTitle("گزارش اقدام‌ها (${lines.size})")
            .setView(ScrollView(a).apply { addView(tv) })
            .setPositiveButton("بستن", null)
            .setNegativeButton("پاک کردن گزارش") { _, _ -> prefs.actionLog = ""; Toast.makeText(a, "پاک شد", Toast.LENGTH_SHORT).show() }
            .show()
    }

    /** ۲.۲۸.۱: فهرست اسم‌های یادگرفته؛ لمس = تغییر اسم یا حذف */
    fun aliases(a: Activity, changed: () -> Unit = {}) {
        val list = ContactAliases.decode(prefs.contactAliases)
        if (list.isEmpty()) {
            AlertDialog.Builder(a).setTitle("اسم‌های یادگرفته").setMessage("هنوز چیزی یاد نگرفتم. وقتی بگی «به مامانم زنگ بزن» و از بین مخاطب‌ها یکی رو انتخاب کنی، این‌جا می‌آید.")
                .setPositiveButton("باشه", null).show(); return
        }
        val items = list.map { "«${it.key}» ⇒ ${it.label}" }.toTypedArray()
        AlertDialog.Builder(a).setTitle("اسم‌های یادگرفته").setItems(items) { _, i ->
            val al = list[i]
            val input = android.widget.EditText(a).apply { setText(al.key) }
            AlertDialog.Builder(a).setTitle("«${al.key}» ⇒ ${al.label}").setView(input)
                .setPositiveButton("ذخیره‌ی اسم") { _, _ -> val t = input.text.toString().trim(); if (t.isNotBlank()) prefs.contactAliases = ContactAliases.rename(prefs.contactAliases, al.key, t); changed() }
                .setNeutralButton("حذف") { _, _ -> prefs.contactAliases = ContactAliases.remove(prefs.contactAliases, al.key); changed() }
                .setNegativeButton("بستن", null).show()
        }.setNegativeButton("بستن", null).show()
    }
}
