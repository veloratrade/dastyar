package ir.dastyar.agent

/*
 * ۲.۳۲.۸ — قانون‌های کلی تازه (docs/specs/policy-rules.md §5). همان قانون صاحب پروژه: یک نقطه‌ی تصمیم، جدول، نه وصله‌ی تک‌جمله‌ای.
 *  - [QuickSpeech]: طول جواب گفتاریِ مسیر سریع (مدل) — کوتاه، بی فهرست بلند.
 * بقیه‌ی تغییرهای ۲.۳۲.۸ داخل قانون‌های قبلی‌اند: OwnerGate (OwnerLock.kt)، SelfEcho، ClipAudit، DuplexMachine، NearEndDetector.
 */

/**
 * قانون ۵ — جواب گفتاری مسیر سریع کوتاه است. لاگ ۱۹:۲۰:۵۹ و ۱۹:۲۱:۳۹ ۲.۳۲.۷: «چیکار دیگه انجام میدی» ⇒ فهرست ۱۲۸ نویسه‌ای (۱۲ ثانیه
 * صدا)، دو بار. پرامپت «یکی دو جمله» می‌گوید ولی مدل رعایت نکرد؛ این تنها نقطه‌ی تصمیم روی متن گفتاری است (متن نمایش‌داده‌شده دست نمی‌خورد).
 *
 *  | ورودی (متن گفتاری)                                         | نتیجه                                                    |
 *  |------------------------------------------------------------|----------------------------------------------------------|
 *  | ≤ [MAX_WORDS] کلمه                                         | همان                                                     |
 *  | چند جمله، بیش از [MAX_WORDS]                               | جمله‌ها از اول تا جایی که جمع ≤ [MAX_WORDS] (دست‌کم یکی)   |
 *  | جمله‌ی اولِ بلند که فهرست است (≥ [LIST_ITEMS] قلم با «،»)    | سه قلم اول + «و چند کار دیگه.»                            |
 *  | جمله‌ی اولِ بلند بی فهرست                                    | همان جمله‌ی اول (بریدن وسط جمله بدتر از بلندی است)         |
 */
object QuickSpeech {
    const val MAX_WORDS = 14
    /** فهرست: دست‌کم این‌قدر قلم جداشده با «،» یا «,» */
    const val LIST_ITEMS = 4
    const val KEEP_ITEMS = 3
    const val LIST_TAIL = "و چند کار دیگه."

    data class Fit(val text: String, val why: String?)

    private val sentenceEnd = Regex("(?<=[.!؟?…])\\s+|\\n+")
    private fun words(t: String) = t.split(Regex("[\\s،,.!؛;:؟?]+")).filter { it.isNotBlank() }

    /** تنها تصمیم: متن گفتاری کوتاه‌شده (یا همان) و علت (null = دست نخورد) */
    fun fit(spoken: String): Fit {
        val t = spoken.trim()
        if (t.isBlank() || words(t).size <= MAX_WORDS) return Fit(t, null)
        val sentences = t.split(sentenceEnd).map { it.trim() }.filter { it.isNotBlank() }
        val first = sentences.firstOrNull() ?: return Fit(t, null)
        if (words(first).size <= MAX_WORDS) {
            val sb = StringBuilder(first); var n = words(first).size
            for (s in sentences.drop(1)) { val w = words(s).size; if (n + w > MAX_WORDS) break; sb.append(' ').append(s); n += w }
            return Fit(sb.toString(), "R5 ${words(t).size} words → ${n} (whole sentences)")
        }
        val items = first.split(Regex("[،,]")).map { it.trim() }.filter { it.isNotBlank() }
        if (items.size >= LIST_ITEMS) {
            val head = items.take(KEEP_ITEMS).joinToString("، ")
            return Fit("$head $LIST_TAIL", "R5 list of ${items.size} items → first $KEEP_ITEMS")
        }
        return Fit(first, if (sentences.size > 1) "R5 first sentence only (long, no list)" else null)
    }
}
