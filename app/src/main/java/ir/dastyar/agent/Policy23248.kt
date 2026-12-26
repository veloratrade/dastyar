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

/**
 * 2.32.48 §147 e — ONE general check for every media-producing request (roadmap review 2026-12-26 14:40): make / create / edit / save a
 * video, an image or audio ⇒ a successful finish needs ARTIFACT_NEW: a file of that kind written since the task began that is not one of
 * the task's inputs again (sha256, or size + duration). Without it the success sentence is replaced by honest wording and a
 * «claim_blocked» problem report goes out. Not per app, not per media type: the kind only says which MediaStore collection to look in.
 * Other proofs that a new file exists count too: the edit's own output check (§146 edit_output «[تأییدشده]»), a checked download
 * (§122 download_file/await_download «[تأییدشده]»), the app's own screenshot (global_action «[تأییدشده]» … اسکرین).
 */
object ArtifactCheck {
    enum class Kind(val store: String, val fa: String) { VIDEO("video", "ویدیو"), IMAGE("image", "عکس"), AUDIO("audio", "فایل صوتی") }
    enum class Verb { MAKE, EDIT, SAVE }
    data class Need(val kind: Kind, val verb: Verb)

    private fun n(s: String) = " " + FaDigits.toLatin(FaText.norm(s)).lowercase().replace(Regex("[.،,!؟?:;«»\"]"), " ").replace(Regex("\\s+"), " ").trim() + " "

    private val video = Regex("(ویدیو|ویدئو|فیلم|کلیپ|ریلز|reel|video|clip|استوری|story|موشن|اسلاید ?شو|slideshow|تیزر|teaser|پرومو|promo)")
    private val image = Regex("(عکس|تصویر|image|photo|picture|پوستر|poster|بنر|banner|لوگو|logo|گیف|gif|استیکر|sticker|اسکرین ?شات|screenshot|والپیپر|wallpaper)")
    private val audio = Regex("(صدا|صدام|ویس|voice|آهنگ|اهنگ|موزیک|موسیقی|پادکست|podcast|audio|رینگتون|ringtone|ریمیکس|remix)")
    private val make = Regex(" (بساز|بسازی|بسازید|بسازین|بسازش|بسازیش|بسازم|میسازی|می سازی|درست کن|درستش کن|درست بکن|تولید کن|اماده کن|آماده کن|طراحی کن|make|create|produce|generate|design)( |$)")
    private val edit = Regex("(ادیت|تدوین|ویرایش|مونتاژ|edit|کراپ|crop|برش بزن|ببرش|کاتش)")
    /** an order to save («ذخیره کن»، «سیوش کن»، «save it») — not a past/state («ویدیویی که ذخیره شد») */
    private val save = Regex(" (ذخیره|ذخیرش|ذخیرهش|سیو)(ش|شو)? ?(کن|بکن|کنی|کنید|کنین)( |$)| save ")
    /** «save» inside an app (Instagram «Save», Telegram «Saved messages») is a bookmark, not a file — unless the phone/gallery is named */
    private val appBound = Regex("(اینستا|instagram|تلگرام|telegram|ایتا|روبیکا|یوتیوب|youtube|اسپاتیفای|spotify|پینترست|pinterest|توییتر|twitter|ایکس)")
    private val toPhone = Regex("(گالری|gallery|گوشی|حافظه|دانلود|فایل|پوشه|فولدر)")
    private val question = Regex(" (چطوری|چطور|چگونه|چجوری|چه جوری|چرا|how|why|کجا|میتونی|می تونی|بلدی|can you) ")
    private val container = Regex("(پوشه|فولدر|folder|آلبوم|album|پلی ?لیست|playlist|لیست|فهرست|میانبر|shortcut|یادآور|یاداور|ریمایندر|گروه|کانال|اکانت|حساب|پیج|مخاطب|کانتکت|contact|یادداشت|نوت|note|رمز|پسورد)")

    /** Which kind of new file this request must leave behind (null = not a media-producing request). */
    fun need(text: String): Need? {
        val t = n(text)
        if (t.isBlank() || question.containsMatchIn(t)) return null
        val verb = when {
            make.containsMatchIn(t) && !container.containsMatchIn(t) -> Verb.MAKE
            edit.containsMatchIn(t) -> Verb.EDIT
            save.containsMatchIn(t) && !(appBound.containsMatchIn(t) && !toPhone.containsMatchIn(t)) && !container.containsMatchIn(t.replace(toPhone, " ")) -> Verb.SAVE
            else -> return null
        }
        val kind = when {
            video.containsMatchIn(t) -> Kind.VIDEO
            image.containsMatchIn(t) -> Kind.IMAGE
            audio.containsMatchIn(t) -> Kind.AUDIO
            verb == Verb.MAKE && MakeVideo.isMakeRequest(text) -> Kind.VIDEO   // «یه تیزر/تبلیغ بساز»
            else -> return null
        }
        return Need(kind, verb)
    }

    /** the kind a reply claims to have made/edited/saved («ویدیو رو ساختم»، «عکس ذخیره شد») — for [GoalGate.withClaim] */
    private val claim = Regex(" (ساختم|ساختمش|ساختیم|ساخته شد|ساخته شده|درست کردم|درستش کردم|ادیت کردم|ادیتش کردم|ادیت شد|تدوین کردم|تدوین شد|ویرایش کردم|ویرایشش کردم|ویرایش شد|مونتاژ کردم|ذخیره کردم|ذخیرش کردم|ذخیره شد|ذخیره شده|سیو شد|سیو کردم|طراحی کردم|made|created|edited|saved|produced)( |$)")
    fun claimedKind(reply: String): Kind? {
        val t = n(reply)
        if (!claim.containsMatchIn(t)) return null
        return when { video.containsMatchIn(t) -> Kind.VIDEO; image.containsMatchIn(t) -> Kind.IMAGE; audio.containsMatchIn(t) -> Kind.AUDIO; else -> null }
    }

    // ── the decision on the file the app found
    const val TOOL = "artifact_check"
    enum class Out { ARTIFACT_NEW, ARTIFACT_SAME, ARTIFACT_NONE, ARTIFACT_UNKNOWN }
    /** a duration this close counts as the same length (same as §146) */
    const val SAME_DUR_MS = 250L

    /** [out] the newest file of the kind written since the task began (null = none); [inputs] the task's files that existed before it */
    fun compare(out: EditCheck.Media?, inputs: List<EditCheck.Media>): Pair<Out, String> {
        if (out == null) return Out.ARTIFACT_NONE to "no new file of this kind since the task began"
        if (out.size <= 0) return Out.ARTIFACT_NONE to "the new file is empty"
        inputs.firstOrNull { it.sha256 != null && it.sha256 == out.sha256 }?.let { return Out.ARTIFACT_SAME to "same bytes as «${it.name.take(40)}» (sha256)" }
        // no bytes to compare (a large file, or a size that matched nothing): same size and same length is the same file
        inputs.firstOrNull { (it.sha256 == null || out.sha256 == null) && it.size == out.size && kotlin.math.abs(it.durationMs - out.durationMs) <= SAME_DUR_MS }
            ?.let { return Out.ARTIFACT_SAME to "same size and length as «${it.name.take(40)}»" }
        return Out.ARTIFACT_NEW to "«${out.name.take(40)}» ${out.size} B ${out.durationMs} ms, differs from ${inputs.size} input(s)"
    }

    fun evidence(o: Out, why: String) = "${o.name}: $why"

    /** what the gate accepts as ARTIFACT_NEW proof */
    fun proven(tools: List<Pair<String, String>>, kind: Kind?): Boolean = tools.any { (t, r) ->
        (t == TOOL && r.startsWith(Out.ARTIFACT_NEW.name)) ||
            (t == GoalGate.EDIT_TOOL && r.startsWith(FinishGate.VERIFIED)) ||
            ((t == "download_file" || t == "await_download") && r.startsWith(FinishGate.VERIFIED)) ||
            (kind == Kind.IMAGE && t == "global_action" && r.startsWith(FinishGate.VERIFIED) && r.contains("اسکرین"))
    }

    /** the honest sentence that replaces a blocked success claim (never «ساختم/ذخیره شد») */
    fun honest(need: Need, result: String): String {
        val k = need.kind.fa
        val what = when {
            result.startsWith(Out.ARTIFACT_SAME.name) -> "فقط همون $k قبلی دوباره ذخیره شد"
            result.startsWith(Out.ARTIFACT_UNKNOWN.name) -> "نتونستم فایل‌های گوشی رو ببینم که مطمئن بشم"
            else -> "فایل تازه‌ای توی گوشی ندیدم"
        }
        return when (need.verb) {
            Verb.SAVE -> "$k ذخیره نشد؛ $what. دوباره امتحان کنم؟"
            Verb.EDIT -> "$k رو ویرایش نکردم؛ $what. دوباره امتحان کنم؟"
            Verb.MAKE -> "$k رو نساختم؛ $what. دوباره امتحان کنم؟"
        }
    }

    const val REPORT_TAG = "claim_blocked"
}
