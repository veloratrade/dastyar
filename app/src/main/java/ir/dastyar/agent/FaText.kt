package ir.dastyar.agent

/**
 * یکسان‌سازی مشترک متن فارسی (منطق خالص، با تست واحد) — یک جا برای SafetyGuard، نام مخاطب و اسم دستیار:
 * ي/ى/ك/ۀ/أ/إ عربی یکی، کشیده (ـ)، اعراب، ZWJ و نویسه‌های جهت (LRM/RLM/…) حذف، حروف کوچک.
 * نیم‌فاصله دست نمی‌خورد تا هر مصرف‌کننده خودش تصمیم بگیرد (فاصله یا حذف).
 */
object FaText {
    private val strip = Regex("[\\u0640\\u064B-\\u065F\\u0670\\u200b\\u200d\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]")
    /** فقط نویسه‌های نامرئی جهت/فاصله‌ی صفر (برای شماره تلفن) */
    private val bidi = Regex("[\\u200b\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]")

    fun base(s: String): String = strip.replace(
        s.lowercase().replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace('ۀ', 'ه').replace('أ', 'ا').replace('إ', 'ا'), "")

    /** نیم‌فاصله = فاصله (برای جست‌وجوی کلمه‌ها در برچسب‌ها) */
    /** ۲.۳۲.۱۲ §35: یک بار ساخته می‌شود (هر norm یک Regex تازه می‌ساخت) */
    private val ws = Regex("\\s+")
    fun norm(s: String): String = base(s).replace("\u200c", " ").replace(ws, " ").trim()

    /** نیم‌فاصله حذف («علی‌رضا» = «علیرضا») */
    fun normJoined(s: String): String = base(s).replace("\u200c", "").replace(ws, " ").trim()

    fun stripBidi(s: String): String = bidi.replace(s, "")
}
