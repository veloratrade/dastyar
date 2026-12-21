package ir.dastyar.agent

/**
 * ۲.۳۲.۱۸ — رفع‌های اجرای شبیه‌ساز (Emulator smoke، run 50834188818). هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §98–§99).
 * منطق خالص با تست جدولی `Policy23218Test`. §98 (بازسازی «شخصی‌سازی» بیرون از لمس/اندازه‌گیری) در `PersonalizePage.requestRebuild` است.
 */

// ───────────────────────────────── §99 a turn cut off by the accessibility service going away is never silent

/**
 * run 50834188818 API 30 (logcat 1797868113–1797868265): پیام تایپی «این یک پیام آزمایشی است؛ …» مسیر «کار» گرفت؛ وسط گام مدل،
 * سرویس دسترس‌پذیری (AgentService، میزبان همه‌ی کارها) unbind شد («[a11y] state=ENABLED_NOT_RUNNING»)، `onDestroy` کار را `cancel` کرد و
 * ۱۵۰ ثانیه هیچ جواب، خطا یا لاگی نیامد. روی گوشی واقعی هم همین می‌شود اگر سیستم یا کاربر «کنترل صفحه» را وسط کار قطع کند.
 * قانون: سرویس وسط نوبتی می‌رود که هنوز جواب/سؤالی نداده ⇒ یک خط صادق در گفت‌وگو (بی صدا، چون سرویسِ گوینده در حال رفتن است).
 * نوبت جواب داده یا نوبتی در کار نیست ⇒ هیچ.
 */
object ServiceLoss {
    enum class D { NONE, HONEST_LINE }
    const val TEXT = "کار نیمه‌کاره ماند، چون «کنترل صفحه» قطع شد. دوباره بفرست."

    fun decide(turnActive: Boolean, repliedThisTurn: Boolean): D =
        if (turnActive && !repliedThisTurn) D.HONEST_LINE else D.NONE
}
