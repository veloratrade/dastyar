package ir.dastyar.agent

/**
 * 2.32.48 §147 (docs/specs/policy-rules.md §147, table test Policy23248Test).
 *
 * Owner phone report 2026-12-26 14:28 (SM-A266B): «یک ویدیو تبلیغاتی بساز» → Velora only saved a video and said «ساختم». Root cause (code):
 * the §146 make-video pattern needed the verb right after the noun («ویدیو بساز»), so «ویدیو تبلیغاتی بساز» / «یه کلیپ کوتاه برای کافه درست کن»
 * had no EDIT goal (GoalGate §118 required nothing ⇒ any finish was accepted), RequestRoute sent the 4-word request to the QUICK path (no
 * edit_plan there), and a model reply «ساختم» was never compared with a real output. Pure rules only (no Android types); callers:
 * [EditCheck.isEditRequest] (⇒ GoalGate EDIT + edit_plan), [RequestRoute.classify], [GoalGate.withClaim], [GoalGate.honest], [EditDirector].
 */
object MakeVideo {
    private fun n(s: String) = " " + FaDigits.toLatin(FaText.norm(s)).lowercase().replace(Regex("[.،,!؟?:;«»\"]"), " ").replace(Regex("\\s+"), " ").trim() + " "

    /** the thing to make is a video (any word form: «ویدیوی»، «کلیپش»، «ریلز») */
    private val videoNoun = Regex("(ویدیو|ویدئو|فیلم|کلیپ|ریلز|ریل |reel|video|clip|استوری|story|موشن|اسلاید ?شو|slideshow|شورتس|shorts)")
    /** an advertising/promo piece — a video even without the word «ویدیو», unless it is clearly text/picture */
    private val promoNoun = Regex("(تبلیغ|تیزر|پرومو|promo|teaser|advert|commercial| ad |اینترو|intro|معرفی محصول|کمپین)")
    private val promoStyle = Regex("(تبلیغ|تیزر|پرومو|promo|teaser|advert|commercial| ad |معرفی محصول|کمپین|فروش|حراج|تخفیف|برند|محصول)")
    private val notVideo = Regex("(متن|کپشن|caption|text|پوستر|poster|بنر|banner|لوگو|logo|عکس|تصویر|image|photo|picture)")
    /** «make» in any common form, anywhere in the sentence (not only right after the noun as in 2.32.47) */
    private val makeVerb = Regex(" (بساز|بسازی|بسازید|بسازین|بسازش|بسازیش|بسازم|میسازی|می سازی|میسازید|درست کن|درستش کن|درست بکن|تولید کن|اماده کن|آماده کن|make|create|produce|generate)( |$)")
    /** a container that holds videos is not a video («یه پوشه برای ویدیوها بساز»، «پلی‌لیست کلیپ بساز») */
    private val container = Regex("(پوشه|فولدر|folder|آلبوم|album|پلی ?لیست|playlist|لیست|فهرست|میانبر|shortcut|یادآور|یاداور|ریمایندر|گروه|کانال|اکانت|حساب|پیج|صفحه)")
    private val question = Regex(" (چطوری|چطور|چگونه|چجوری|چه جوری|چرا|how|why|کجا|میتونی|می تونی|بلدی|can you) ")

    /** «یک ویدیو تبلیغاتی بساز»، «یه تیزر برای کافه‌م درست کن»، «make a promo video» — an order to MAKE a video. */
    fun isMakeRequest(text: String): Boolean {
        val t = n(text)
        if (t.isBlank() || question.containsMatchIn(t) || !makeVerb.containsMatchIn(t) || container.containsMatchIn(t)) return false
        if (videoNoun.containsMatchIn(t)) return true
        return promoNoun.containsMatchIn(t) && !notVideo.containsMatchIn(t)
    }

    /** an advertising piece: hook, text overlay, music, call-to-action end card ([EditDirector.Style.PROMO]) */
    fun isPromo(text: String): Boolean = promoStyle.containsMatchIn(n(text))

    // ── §147 c: a «made it» claim needs a verified new video
    private val strongClaim = Regex(" (ساختم|ساختمش|ساختیم|ساخته شد|ساخته شده|درست کردم|درستش کردم|ادیت کردم|ادیتش کردم|ادیت شد|تدوین کردم|تدوینش کردم|تدوین شد|ویرایش کردم|ویرایشش کردم|ویرایش شد|مونتاژ کردم|مونتاژ شد|made|created|edited|produced)( |$)")
    private val weakClaim = Regex(" (اماده شد|آماده شد|اماده است|آماده است|اماده ست|آماده ست|آمادست|امادست|درست شد|ready|done)( |$)")

    /**
     * The reply says a video was made/edited: a creation verb + a video word in the reply, or (for a make/edit request) the verb alone
     * («ساختم!»). «آماده شد / درست شد» count only for a make/edit request (a downloaded video «آماده است» is not a made one).
     */
    fun claimsMadeVideo(reply: String, request: String = ""): Boolean {
        val t = n(reply)
        if (t.isBlank()) return false
        val asked = EditCheck.isEditRequest(request)
        val mentions = videoNoun.containsMatchIn(t) || promoNoun.containsMatchIn(t)
        if (strongClaim.containsMatchIn(t)) return mentions || asked
        return asked && weakClaim.containsMatchIn(t)
    }

    // ── §147 d: the honest reply — what really happened + ONE question with Velora's own proposal
    fun honest(editResult: String, savedSomething: Boolean, request: String): String {
        val what = when {
            editResult.startsWith(EditCheck.Out.SAME_AS_SOURCE.name) -> "فقط همون ویدیوی قبلی دوباره ذخیره شد"
            editResult.startsWith(EditCheck.Out.NO_OUTPUT.name) -> "ویدیوی تازه‌ای ذخیره نشد"
            savedSomething -> "فقط یه ویدیو ذخیره شد و هیچ برش و ویرایشی روش انجام نشد"
            else -> "هنوز ویرایشی انجام ندادم"
        }
        val kind = if (isPromo(request)) "تبلیغاتی " else ""
        return "ویدیو رو نساختم؛ $what. با تازه‌ترین کلیپ‌هات یه ویدیوی ${kind}کوتاه با برش، آهنگ و متن توی ویرایشگر بسازم؟"
    }

    /** tools whose success may have written a video file (camera, screen record, a tap on Save) — for [honest]'s «what happened» */
    val SAVING_TOOLS = setOf("camera", "global_action", "tap", "tap_xy", "share_file", "download_file")
}
