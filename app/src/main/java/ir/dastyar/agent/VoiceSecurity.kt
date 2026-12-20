package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * ۲.۲۷ — امنیت و تشخیص صدا (منطق خالص، با تست واحد؛ بخش اندرویدی در SpeakerId.kt و UnlockGate.kt)
 *  #10 تشخیص صدای صاحب گوشی: بردار صدای (x-vector) مدل گوینده‌ی Vosk، روی خود گوشی، بدون سرویس یا کلید تازه ([SpeakerVerify]).
 *  #11 سطوح امنیتی روی صفحه‌ی قفل: کارهای ساده بدون باز کردن قفل، کارهای حساس فقط بعد از باز کردن قفل ([LockTier]).
 *  #12 ضد پخش دوباره‌ی صدای ضبط‌شده ([ReplayGuard]) و نشانه‌ی «خود گوشی همین حالا گفتار پخش می‌کند» ([DeviceSpeech]).
 * تصمیم نهایی هر نوبت در [VoiceTrust].
 */

/**
 * #10: مقایسه‌ی بردار صدای گوینده با صدای ثبت‌شده‌ی صاحب گوشی.
 *
 * ۲.۳۲ (docs/specs/voice-lock-2.32.0.md): امتیاز = ترکیب شباهت به «مرکز» نمونه‌ها (میانگین بردارهای یکه) و بیشترین شباهت به یک نمونه؛
 * آستانه‌ها از پراکندگی خود نمونه‌های ثبت (امتیاز «یکی‌بیرون»، leave-one-out) برای همین کاربر ساخته می‌شوند، نه از یک عدد ثابت.
 * قبلاً (۲.۲۷–۲.۳۱) امتیاز میانگین دو شباهت بیشتر بود و آستانه = میانگین شباهت دوبه‌دو − ۰٫۱۲ با کف ۰٫۴۵؛ با این مدل
 * (x-vector تلفنی ۸ کیلوهرتزی Vosk) امتیاز واقعی صاحب گوشی روی جمله‌های ۱ تا ۳ ثانیه‌ای اغلب ۰٫۳ تا ۰٫۵ است، پس کف ۰٫۴۵ خودِ
 * صاحب گوشی را رد/نامطمئن می‌کرد (لاگ ۲.۲۹.x: ۰٫۲۹–۰٫۴۵).
 */
object SpeakerVerify {
    enum class Verdict { OFF, UNAVAILABLE, VERIFIED, UNSURE, REJECTED }

    /** کمتر از این تعداد قاب (۱۰ میلی‌ثانیه‌ای) گفتار، بردار صدا قابل اعتماد نیست؛ نتیجه حداکثر «نامطمئن» است (مگر از آستانه بالاتر باشد) */
    const val MIN_FRAMES = 80
    /** ۲.۳۲: نمونه‌های ثبت صدا (قبلاً ۴): چند جمله، فاصله‌ها و مسیرهای میکروفون مختلف */
    const val ENROLL_SAMPLES = 8
    /** کمترین تعداد نمونه‌ی سالم برای ساختن نمایه */
    const val ENROLL_MIN_SAMPLES = 4
    /** کمترین گفتار هر نمونه‌ی ثبت (قاب) */
    const val ENROLL_MIN_FRAMES = 120
    /** کمترین شباهت هر نمونه‌ی ثبت به بقیه (کمتر = نمونه‌ی خراب/صدای دیگر) */
    const val ENROLL_MIN_SIM = 0.15
    /** وزن شباهت به مرکز در امتیاز ترکیبی (بقیه: بیشترین شباهت به یک نمونه) */
    const val FUSE_W = 0.7
    /** آستانه‌ی پذیرش = میانگین امتیاز یکی‌بیرون − K × انحراف معیار، در بازه‌ی مجاز موتور ([SpkEngines.params]) */
    const val ACCEPT_K = 2.0
    const val SD_FLOOR = 0.04
    val DEFAULT_ACCEPT get() = SpkEngines.CAMPP_PARAMS.defaultAccept
    val REJECT_FLOOR get() = SpkEngines.CAMPP_PARAMS.rejectFloor
    /** نمونه‌های تطبیقی (نوبت‌هایی که با فاصله‌ی زیاد تأیید شدند و گوشی باز بود) */
    /** ۲.۳۲.۲: ۸ → ۱۲؛ نمونه‌های مسیر واقعی (بافر بیدارباش + ضبط نوبت) دامنه‌ی ثبت را به دامنه‌ی استفاده نزدیک می‌کنند */
    const val ADAPT_MAX = 12
    /** ۲.۳۲.۲: ۰٫۰۸ → ۰٫۰۳ (صاحب گوشی روی نوبت‌های بلندِ تمیز 0.51–0.54 با پذیرش 0.45؛ با ۰٫۰۸ هرگز تطبیق نمی‌شد) */
    const val ADAPT_MARGIN = 0.03
    /** ۲.۳۲.۲: کمترین گفتار تمیز برای تطبیق (۱٫۵ ثانیه) */
    const val ADAPT_MIN_FRAMES = 150
    /** ۲.۳۲.۲: از این تعداد نمونه‌ی تطبیقی به بعد، خوشه‌ی «مسیر واقعی» جداگانه هم امتیاز می‌دهد */
    const val ADAPT_CLUSTER_MIN = 3
    /** موتور نمایه‌های قدیمی (۲.۲۷–۲.۳۱) */
    const val LEGACY_ENGINE = SpkEngines.VOSK

    class Profile(val enrolled: List<FloatArray>, val adapted: List<FloatArray> = emptyList(), val version: Int = 2, val engine: String = LEGACY_ENGINE) {
        val params get() = SpkEngines.params(engine)
        val all get() = enrolled + adapted
        val isEmpty get() = enrolled.isEmpty()
        /** نمایه‌ی ۲.۲۷–۲.۳۱ (۴ نمونه، بدون شناسه‌ی موتور): کار می‌کند، ولی ثبت دوباره پیشنهاد می‌شود */
        val legacy get() = version < 2
    }

    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var d = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na <= 0 || nb <= 0) return 0.0
        return d / sqrt(na * nb)
    }

    /** میانگین وزن‌دار (با تعداد قاب) بردارهای چند تکه‌ی یک ضبط */
    fun combine(parts: List<Pair<FloatArray, Int>>): Pair<FloatArray, Int>? {
        val ok = parts.filter { it.second > 0 && it.first.isNotEmpty() }
        if (ok.isEmpty()) return null
        val dim = ok[0].first.size
        val out = FloatArray(dim); var frames = 0
        for ((v, f) in ok) { if (v.size != dim) continue; for (i in 0 until dim) out[i] = out[i] + v[i] * f.toFloat(); frames += f }
        if (frames == 0) return null
        for (i in 0 until dim) out[i] = out[i] / frames.toFloat()
        return out to frames
    }

    /** مرکز نمونه‌ها: میانگین بردارهای یکه (هر نمونه هم‌وزن)، دوباره یکه */
    fun centroid(v: List<FloatArray>): FloatArray? {
        val ok = v.filter { it.isNotEmpty() }
        if (ok.isEmpty()) return null
        val dim = ok[0].size
        val c = DoubleArray(dim)
        for (x in ok) {
            if (x.size != dim) continue
            var n = 0.0; for (e in x) n += e.toDouble() * e
            n = sqrt(n); if (n <= 0) continue
            for (i in 0 until dim) c[i] += x[i] / n
        }
        var n = 0.0; for (e in c) n += e * e
        n = sqrt(n); if (n <= 0) return null
        return FloatArray(dim) { (c[it] / n).toFloat() }
    }

    /** امتیاز ترکیبی یک بردار نسبت به چند نمونه: FUSE_W × شباهت به مرکز + (۱ − FUSE_W) × بیشترین شباهت به یک نمونه */
    fun fused(v: FloatArray, samples: List<FloatArray>): Double {
        if (samples.isEmpty()) return 0.0
        val c = centroid(samples) ?: return 0.0
        val mx = samples.maxOf { cosine(v, it) }
        return FUSE_W * cosine(v, c) + (1 - FUSE_W) * mx
    }

    /** شباهت یک بردار به نمایه (نمونه‌های ثبت + تطبیقی) */
    fun score(v: FloatArray, p: Profile): Double {
        if (p.isEmpty) return 0.0
        val base = fused(v, p.all)
        // ۲.۳۲.۲: ثبت صدا (جمله‌های خوانده‌شده، نزدیک، یک نشست) با استفاده‌ی واقعی (دستور کوتاه، فاصله، مسیر بیدارباش) فرق دارد:
        // LOO ثبت 0.85 در برابر 0.51–0.54 در نوبت‌های واقعیِ تمیز. نمونه‌های تطبیقی که از همان مسیر واقعی آمده‌اند خوشه‌ی خودشان را دارند.
        return if (p.adapted.size >= ADAPT_CLUSTER_MIN) maxOf(base, fused(v, p.adapted)) else base
    }

    /** شباهت‌های دوبه‌دوی نمونه‌های ثبت (برای لاگ و پیدا کردن نمونه‌ی خراب) */
    fun pairwise(v: List<FloatArray>): List<Double> {
        val out = ArrayList<Double>()
        for (i in v.indices) for (j in i + 1 until v.size) out.add(cosine(v[i], v[j]))
        return out
    }

    /** امتیاز «یکی‌بیرون» هر نمونه‌ی ثبت: همان امتیازی که اگر آن جمله یک نوبت تازه بود می‌گرفت */
    fun looScores(v: List<FloatArray>): List<Double> {
        if (v.size < 2) return emptyList()
        return v.indices.map { i -> fused(v[i], v.filterIndexed { j, _ -> j != i }) }
    }

    class Calib(val mean: Double, val sd: Double, val accept: Double, val reject: Double)

    /** آستانه‌های همین کاربر از پراکندگی نمونه‌های ثبتش */
    fun calibrate(p: Profile): Calib {
        val k = p.params
        val g = looScores(p.enrolled)
        if (g.isEmpty()) return Calib(Double.NaN, Double.NaN, k.defaultAccept, maxOf(k.defaultAccept - k.rejectMargin, k.rejectFloor))
        val mean = g.average()
        val sd = maxOf(sqrt(g.sumOf { (it - mean) * (it - mean) } / g.size), SD_FLOOR)
        val acc = (mean - ACCEPT_K * sd).coerceIn(k.acceptMin, k.acceptMax)
        return Calib(mean, sd, acc, maxOf(acc - k.rejectMargin, k.rejectFloor))
    }

    fun acceptThreshold(p: Profile): Double = calibrate(p).accept

    /** مرز «رد»: زیر آن صدا آشکارا مال کس دیگری است؛ بین این و آستانه‌ی پذیرش «نامطمئن» */
    fun rejectThreshold(p: Profile): Double = calibrate(p).reject

    /** نمایه‌ی ضعیف: نمونه‌ها به هم کم شبیه‌اند (نویز، فاصله، صدای دیگر) یا نمایه‌ی قدیمی ۴ نمونه‌ای است */
    fun weak(p: Profile): Boolean {
        if (p.isEmpty) return false
        if (p.legacy) return true
        val c = calibrate(p)
        return !c.mean.isNaN() && c.mean < p.params.weakLoo
    }

    fun decide(score: Double, frames: Int, p: Profile): Verdict {
        if (p.isEmpty) return Verdict.OFF
        val c = calibrate(p)
        if (frames < MIN_FRAMES) return if (score >= c.accept) Verdict.VERIFIED else Verdict.UNSURE
        return when {
            score >= c.accept -> Verdict.VERIFIED
            score < c.reject -> Verdict.REJECTED
            else -> Verdict.UNSURE
        }
    }

    /**
     * ۲.۲۷.۱: چرا تشخیص صدا اجرا نشد (لاگ «speaker=OFF» در همه‌ی نوبت‌های ۱۶:۲۴ تا ۱۷:۰۸ این را نمی‌گفت):
     * صدایی ثبت نشده / کلید خاموش / مدل گوینده دانلود نشده. null یعنی روشن است.
     */
    fun offReason(switchOn: Boolean, enrolled: Boolean, modelReady: Boolean): String? = when {
        !enrolled -> "no voiceprint enrolled"
        !switchOn -> "switch off"
        !modelReady -> "speaker model not downloaded"
        else -> null
    }

    /** نمونه‌ی ثبتی که به بقیه شبیه نیست (اندیس)، یا null اگر همه خوب‌اند. ۲.۳۲: با امتیاز یکی‌بیرون (هم کمینه‌ی مطلق، هم دور از بقیه) */
    fun badEnrollSample(v: List<FloatArray>): Int? {
        if (v.size < 3) return null
        val g = looScores(v)
        val worst = g.indices.minByOrNull { g[it] } ?: return null
        val rest = g.filterIndexed { i, _ -> i != worst }
        val m = rest.average()
        val sd = maxOf(sqrt(rest.sumOf { (it - m) * (it - m) } / rest.size), SD_FLOOR)
        return if (g[worst] < ENROLL_MIN_SIM || g[worst] < m - 3 * sd) worst else null
    }

    /** نوبت تأییدشده با فاصله‌ی زیاد، گفتار کافی و گوشیِ باز (و بدون مهمان فعال): به نمونه‌های تطبیقی اضافه شود؟ */
    /**
     * ۲.۳۲.۹: دو پله. (۱) ≥ ۱٫۵ ثانیه گفتار و ≥ پذیرش + ۰٫۰۳ (مثل قبل)؛ (۲) دستور کوتاهِ واقعی (≥ [SpeakerVerify.MIN_FRAMES]) با فاصله‌ی
     * بیشتر (≥ پذیرش + [ADAPT_MARGIN_SHORT]). لاگ ۲.۳۲.۸: دستورهای صاحب گوشی ۸۹–۱۴۴ قاب بودند و تقریباً هرگز تطبیق نمی‌شد (فقط یک نوبت ۲۶۹ قابی).
     * آستانه‌ها از ثبت صدا می‌آیند و با تطبیق پایین نمی‌آیند؛ صدای دیگر (۰٫۱۴ ± ۰٫۰۹) به ≥ ۰٫۵۵ نمی‌رسد.
     */
    fun shouldAdapt(score: Double, frames: Int, p: Profile, unlocked: Boolean, guestActive: Boolean = false, clean: Boolean = true): Boolean {
        if (!unlocked || guestActive || !clean || p.isEmpty || score.isNaN()) return false
        val acc = acceptThreshold(p)
        return (frames >= ADAPT_MIN_FRAMES && score >= acc + ADAPT_MARGIN) || (frames >= MIN_FRAMES && score >= acc + ADAPT_MARGIN_SHORT)
    }
    const val ADAPT_MARGIN_SHORT = 0.10

    fun adapt(p: Profile, v: FloatArray): Profile = Profile(p.enrolled, (p.adapted + v).takeLast(ADAPT_MAX), p.version, p.engine)

    /** خواندن «spk» و «spk_frames» از نتیجه‌ی JSON تشخیص‌گر Vosk */
    fun parseSpk(json: String?): Pair<FloatArray, Int>? {
        if (json.isNullOrBlank()) return null
        val i = json.indexOf("\"spk\""); if (i < 0) return null
        val a = json.indexOf('[', i); val b = json.indexOf(']', a); if (a < 0 || b < 0) return null
        val v = json.substring(a + 1, b).split(',').mapNotNull { it.trim().toFloatOrNull() }
        if (v.isEmpty()) return null
        val f = Regex("\"spk_frames\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return v.toFloatArray() to f
    }

    // ── ذخیره‌ی نمایه (متن ساده: نمونه‌ها با «;» و عددها با «,»؛ «|» جداکننده‌ی ثبت و تطبیقی)
    // ۲.۳۲: پیشوند «2#<موتور>#»؛ بدون پیشوند = نمایه‌ی قدیمی (version 1)
    fun encode(p: Profile): String {
        fun e(l: List<FloatArray>) = l.joinToString(";") { v -> v.joinToString(",") { "%.5f".format(java.util.Locale.US, it) } }
        val body = e(p.enrolled) + "|" + e(p.adapted)
        return if (p.version >= 2) "2#${p.engine}#$body" else body
    }

    fun decode(s: String?): Profile {
        if (s.isNullOrBlank()) return Profile(emptyList())
        var version = 1; var engine = LEGACY_ENGINE; var body: String = s
        if (s.startsWith("2#")) {
            val k = s.indexOf('#', 2)
            if (k > 2) { version = 2; engine = s.substring(2, k); body = s.substring(k + 1) }
        }
        fun d(t: String) = t.split(';').filter { it.isNotBlank() }.map { v -> v.split(',').mapNotNull { it.toFloatOrNull() }.toFloatArray() }.filter { it.isNotEmpty() }
        val parts = body.split('|')
        val en = d(parts[0]); val dim = en.firstOrNull()?.size ?: 0
        val ad = if (parts.size > 1) d(parts[1]).filter { it.size == dim } else emptyList()
        // نمایه‌ی موتور دیگری (بردارها قابل مقایسه نیستند): خالی، یعنی «ثبت دوباره»
        if (!SpkEngines.known(engine)) return Profile(emptyList(), emptyList(), version, engine)
        return Profile(en.filter { it.size == dim }, ad, version, engine)
    }
}

/**
 * #11: سطح هر ابزار روی صفحه‌ی قفل.
 * OPEN: کارهای ساده (ساعت/جواب، تایمر و آلارم، آهنگ، کنترل پخش، چراغ‌قوه)؛
 * CONTACT_CALL: تماس با مخاطب ذخیره‌شده (بدون باز کردن قفل فقط وقتی صدای صاحب گوشی تأیید شده یا تشخیص صدا خاموش است)؛
 * UNLOCK: پیام، تماس با شماره‌ی ناشناس، هر کار روی صفحه (پرداخت، باز کردن اپ…)، فایل، حافظه.
 */
object LockTier {
    enum class Tier { OPEN, CONTACT_CALL, UNLOCK }
    enum class Gate { ALLOW, NEED_UNLOCK }

    const val LOCKED_PREFIX = "LOCKED:"
    const val LOCKED_RESULT = "$LOCKED_PREFIX گوشی قفل است و کاربر قفل را باز نکرد؛ این کار حساس فقط با گوشیِ باز انجام می‌شود. " +
        "به کاربر کوتاه بگو اول قفل گوشی را باز کند و دوباره بگوید. ابزار دیگری امتحان نکن؛ finish کن."

    const val SUSPECT_PREFIX = "SUSPECT:"
    const val SUSPECT_RESULT = "$SUSPECT_PREFIX این دستور هم‌زمان با پخش گفتار از بلندگوی خود گوشی شنیده شد (ممکن است صدای ضبط‌شده باشد)؛ کار حساس انجام نمی‌شود. " +
        "به کاربر کوتاه بگو برای این کار، وقتی پخشی نیست دوباره بگوید یا آن را تایپ کند. ابزار دیگری امتحان نکن؛ finish کن."

    private val open = setOf("say", "media_control", "set_alarm", "flashlight", "wait")
    /** play_media با این kindها صوتی است (خالی = پیش‌فرض music) */
    val AUDIO_KINDS = setOf("", "music", "audio", "song", "songs", "track", "podcast", "radio", "آهنگ", "موزیک", "موسیقی")

    /** ۲.۲۹.۴: ابزارهایی که با «قفل سخت» هم روی صفحه‌ی قفل آزادند: پخش صوتی (play_media با kind صوتی) و کنترل پخش/صدا. */
    val STRICT_MEDIA_ACTIONS = setOf("", "play", "pause", "resume", "toggle", "play_pause", "next", "previous", "prev", "stop",
        "volume_up", "volume_down", "mute", "unmute", "status")
    fun isMedia(tool: String, kind: String = "", action: String = ""): Boolean = when (tool) {
        "play_media" -> kind.trim().lowercase() in AUDIO_KINDS
        "media_control" -> action.trim().lowercase() in STRICT_MEDIA_ACTIONS
        else -> false
    }

    /** شماره‌ی تلفن (نه اسم مخاطب): «غریبه» */
    fun isRawNumber(who: String): Boolean = who.count { it.isDigit() || it in '۰'..'۹' || it in '٠'..'٩' } >= 5

    fun classify(tool: String, who: String = "", kind: String = "", action: String = ""): Tier = when {
        tool in open -> Tier.OPEN
        // ۲.۲۹.۳: هر نوع صوتی (music/audio/song/…) مثل music آزاد؛ فقط ویدیو (صفحه را نشان می‌دهد) قفل می‌خواهد.
        // اپی که پشت قفل باید جلو بیاید را خود MusicActions با UnlockGate (و دلیل گفته‌شده) درخواست می‌کند.
        tool == "play_media" -> if (kind.trim().lowercase() in AUDIO_KINDS) Tier.OPEN else Tier.UNLOCK
        tool == "global_action" -> if (action == "lock_screen") Tier.OPEN else Tier.UNLOCK
        tool == "place_call" || tool == "smart_call" -> if (who.isBlank() || isRawNumber(who)) Tier.UNLOCK else Tier.CONTACT_CALL
        // ۲.۲۸: زمان‌بندی تماس هم‌سطح خود تماس است؛ فهرست/لغو کارها (اسم مخاطب‌ها) فقط با گوشیِ باز
        tool == "schedule_task" -> if (who.isBlank() || isRawNumber(who)) Tier.UNLOCK else Tier.CONTACT_CALL
        else -> Tier.UNLOCK
    }

    /**
     * @param restricted گوشی قفل است یا نوبت مشکوک به پخش صدای ضبط‌شده بود ([VoiceTrust.restricted])
     * @param strict تنظیم «هیچ کاری روی صفحه‌ی قفل»
     */
    /** ۲.۳۰.۲: ابزارهایی که روی گوشی هیچ اثری ندارند (حتی با «قفل سخت» آزاد) */
    val HARMLESS = setOf("say", "wait")

    fun gate(tier: Tier, restricted: Boolean, speaker: SpeakerVerify.Verdict, strict: Boolean = false, media: Boolean = false, harmless: Boolean = false): Gate {
        if (!restricted) return Gate.ALLOW
        // ۲.۲۹.۴ (تأیید کاربر): حتی با «قفل سخت»، پخش آهنگ/صدا و کنترل پخش روی صفحه‌ی قفل آزاد است؛ بقیه باز کردن قفل می‌خواهد.
        // ۲.۳۰.۲: «say» (جمله‌ی کوتاه همراه کار) و «wait» هیچ کاری روی گوشی نمی‌کنند؛ قبلاً با «قفل سخت» همین‌ها هم صفحه‌ی
        // باز کردن قفل را بالا می‌آوردند (مثلاً «باشه، الان پخش می‌کنم» پیش از play_media).
        if (strict) return if ((media || harmless) && tier == Tier.OPEN) Gate.ALLOW else Gate.NEED_UNLOCK
        return when (tier) {
            Tier.OPEN -> Gate.ALLOW
            Tier.CONTACT_CALL -> if (speaker == SpeakerVerify.Verdict.VERIFIED || speaker == SpeakerVerify.Verdict.OFF) Gate.ALLOW else Gate.NEED_UNLOCK
            Tier.UNLOCK -> Gate.NEED_UNLOCK
        }
    }

    /**
     * ۲.۲۸: قفل برای اجرای کار زمان‌بندی‌شده (کاربر حاضر نیست؛ صفحه‌ی باز کردن قفل نشان داده نمی‌شود).
     *  - OPEN: آزاد؛
     *  - CONTACT_CALL (مخاطب حل‌شده هنگام زمان‌بندی): فقط با مجوز PREAUTHORIZED همان کار (تصمیم کاربر: حتی با گوشی قفل)؛
     *  - UNLOCK (شماره‌ی خام، پیام، …): هرگز خودکار؛ اعلان ← باز کردن قفل ← لمس.
     */
    fun gateScheduled(tier: Tier, preauthorized: Boolean, ev: VoiceTrust.Evidence = VoiceTrust.SCHEDULED): Gate {
        if (!ev.scheduled) return Gate.NEED_UNLOCK
        return when (tier) {
            Tier.OPEN -> Gate.ALLOW
            Tier.CONTACT_CALL -> if (preauthorized) Gate.ALLOW else Gate.NEED_UNLOCK
            Tier.UNLOCK -> Gate.NEED_UNLOCK
        }
    }

    /** یادداشت برای مدل وقتی گوشی قفل است (تا قدم بیهوده برندارد و اطلاعات شخصی را بلند نگوید) */
    fun modelHint(strict: Boolean): String = if (strict)
        "(یادداشت برنامه: گوشی قفل است و کاربر «قفل سخت» را روشن کرده. فقط پخش آهنگ/صدا (play_media) و کنترل پخش و صدا (media_control: " +
            "مکث، ادامه، بعدی، قبلی، بلندی صدا) بدون باز کردن قفل انجام می‌شود؛ جوابت را با finish بده. هر ابزار دیگری اول باز کردن قفل می‌خواهد. " +
            "اگر play_media نتیجه‌ی NOT_PLAYING/NOT_FOUND داد علت همان متن است، آن را به قفل نسبت نده. اطلاعات شخصی (حافظه، مخاطب‌ها، پیام‌ها) را بلند نگو.)"
    else "(یادداشت برنامه: گوشی قفل است. بدون باز کردن قفل فقط کارهای ساده انجام می‌شود: جواب کوتاه/ساعت، تایمر و آلارم، آهنگ و کنترل پخش (play_media پشت قفل هم کار می‌کند؛ " +
        "اگر نتیجه‌اش NOT_PLAYING/NOT_FOUND بود علت همان متن است، آن را به قفل نسبت نده و برای آهنگ ابزار صفحه نزن)، چراغ‌قوه" +
        " و تماس با مخاطب ذخیره‌شده. پیام، تماس با شماره‌ی ناشناس، پرداخت و هر کار روی صفحه اول باز کردن قفل می‌خواهد (برنامه خودش صفحه‌ی قفل را نشان می‌دهد)." +
        " اطلاعات شخصی (حافظه، مخاطب‌ها، پیام‌ها) را بلند نگو.)"
}

/** #12: پخش‌های فعال خود گوشی (usage/contentType اندروید): آیا همین حالا گفتاری از بلندگوی گوشی پخش می‌شود (نه صدای خود ولورا)؟ */
object DeviceSpeech {
    fun playing(configs: List<OtherPlayback.Config>, ownSpeaking: Boolean, headphones: Boolean): Boolean {
        if (headphones || ownSpeaking) return false
        return configs.any { (it.usage == OtherPlayback.USAGE_MEDIA || it.usage == OtherPlayback.USAGE_UNKNOWN || it.usage == USAGE_VOICE_COMMUNICATION) &&
            it.contentType == OtherPlayback.CONTENT_SPEECH }
    }
    const val USAGE_VOICE_COMMUNICATION = 2
}

/**
 * #12: ضد پخش دوباره. ضبطِ پخش‌شده از بلندگو همان موج است که از یک کانال (بلندگو + اتاق) گذشته: در طیف لگاریتمی، کانال یک
 * مقدار ثابت در هر باند است که با کم کردن میانگین هر باند (CMN) حذف می‌شود و الگوی زمانی تقریباً عیناً می‌ماند؛ ولی دو بار
 * گفتنِ زنده‌ی یک جمله هیچ‌وقت هم‌زمان قاب‌به‌قاب جور نمی‌شود (سرعت، مکث‌ها، آهنگ صدا). پس اثر انگشت هر نوبت پذیرفته‌شده
 * نگه داشته می‌شود و نوبتی که با یکی از آن‌ها تقریباً عیناً (با یک جابه‌جایی زمانی ثابت) جور شود، پخش دوباره است.
 * محدودیت: اولین پخش یک ضبط که گوشی خود جمله‌ی اصلی را نشنیده بود با این روش شناخته نمی‌شود (برای آن [DeviceSpeech] و
 * سطح‌های قفل [LockTier] هست).
 */
object ReplayGuard {
    const val RATE = 16000
    const val WIN = 512
    const val HOP = 320                 // ۲۰ میلی‌ثانیه
    const val BANDS = 16
    const val MAX_FRAMES = 150          // ۳ ثانیه‌ی اول بخش گفتار
    const val MIN_FRAMES = 50           // کمتر از ۱ ثانیه گفتار: بررسی نمی‌شود (اسم تنها یا «بعدی» زیاد تکرار می‌شوند)
    const val MAX_LAG = 12              // ۲۴۰ میلی‌ثانیه
    const val THRESHOLD = 0.90
    const val KEEP = 30
    const val TTL_MS = 7L * 24 * 3600_000L

    class Print(val frames: Array<FloatArray>, val at: Long) { val size get() = frames.size }

    private val window = DoubleArray(WIN) { 0.5 - 0.5 * cos(2 * PI * it / (WIN - 1)) }
    /** مرز باندها (هرتز، فاصله‌ی مل) از ۱۵۰ تا ۷۰۰۰ */
    private val edges: IntArray = run {
        fun mel(f: Double) = 2595 * kotlin.math.log10(1 + f / 700)
        fun hz(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
        val lo = mel(150.0); val hi = mel(7000.0)
        IntArray(BANDS + 1) { i -> (hz(lo + (hi - lo) * i / BANDS) * WIN / RATE).toInt().coerceIn(1, WIN / 2) }
    }

    fun pcm16(bytes: ByteArray): ShortArray = ShortArray(bytes.size / 2) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xff)).toShort() }

    /** اثر انگشت: انرژی لگاریتمی باندها در بخش گفتار، با حذف میانگین هر باند (کانال) و هم‌اندازه کردن هر قاب. null اگر گفتار کم است. */
    fun fingerprint(pcm: ShortArray, now: Long = 0L): Print? {
        val n = (pcm.size - WIN) / HOP + 1
        if (n < MIN_FRAMES) return null
        val feats = ArrayList<DoubleArray>(n); val energy = DoubleArray(n)
        val re = DoubleArray(WIN); val im = DoubleArray(WIN)
        for (f in 0 until n) {
            val o = f * HOP
            var e = 0.0
            for (i in 0 until WIN) { val v = pcm[o + i] / 32768.0; e += v * v; re[i] = v * window[i]; im[i] = 0.0 }
            energy[f] = 10 * kotlin.math.log10(e / WIN + 1e-10)
            fft(re, im)
            val b = DoubleArray(BANDS)
            for (k in 0 until BANDS) { var s = 0.0; for (j in edges[k] until max(edges[k + 1], edges[k] + 1)) s += re[j] * re[j] + im[j] * im[j]; b[k] = ln(s + 1e-9) }
            feats.add(b)
        }
        // بخش گفتار: قاب‌های بالاتر از کف نویز + ۱۲ دسی‌بل، از اولین تا آخرین
        val floor = energy.sorted()[n / 5]
        val voiced = energy.indices.filter { energy[it] > floor + 12 }
        if (voiced.size < MIN_FRAMES / 2) return null
        val a = voiced.first(); val z = min(voiced.last(), a + MAX_FRAMES - 1)
        if (z - a + 1 < MIN_FRAMES) return null
        val seg = feats.subList(a, z + 1)
        val mean = DoubleArray(BANDS); for (v in seg) for (k in 0 until BANDS) mean[k] += v[k] / seg.size
        val out = Array(seg.size) { i ->
            val v = DoubleArray(BANDS) { k -> seg[i][k] - mean[k] }
            val norm = sqrt(v.sumOf { it * it }).takeIf { it > 1e-6 } ?: 1.0
            FloatArray(BANDS) { k -> (v[k] / norm).toFloat() }
        }
        return Print(out, now)
    }

    /** بیشترین شباهت قاب‌به‌قاب دو اثر انگشت با یک جابه‌جایی زمانی ثابت (۱ = عین هم) */
    fun similarity(x: Print, y: Print): Double {
        val shorter = min(x.size, y.size); val longer = max(x.size, y.size)
        if (shorter < MIN_FRAMES || shorter < longer * 0.85) return 0.0
        var best = -1.0
        for (lag in -MAX_LAG..MAX_LAG) {
            var s = 0.0; var c = 0
            for (i in 0 until x.size) {
                val j = i + lag; if (j < 0 || j >= y.size) continue
                val a = x.frames[i]; val b = y.frames[j]
                var d = 0.0; for (k in 0 until BANDS) d += a[k] * b[k]
                s += d; c++
            }
            if (c >= shorter * 0.8) best = max(best, s / c)
        }
        return best
    }

    data class Match(val score: Double, val replay: Boolean)

    fun check(p: Print, history: List<Print>, now: Long, threshold: Double = THRESHOLD): Match {
        var best = 0.0
        for (h in history) if (now - h.at <= TTL_MS || h.at == 0L) best = max(best, similarity(p, h))
        return Match(best, best >= threshold)
    }

    fun remember(history: List<Print>, p: Print, now: Long): List<Print> =
        (history.filter { now - it.at <= TTL_MS } + p).takeLast(KEEP)

    // ── ذخیره (بایت: هر عدد ×۱۲۷)
    fun encode(list: List<Print>): ByteArray {
        val o = java.io.ByteArrayOutputStream(); val d = java.io.DataOutputStream(o)
        d.writeInt(1); d.writeInt(list.size)
        for (p in list) { d.writeLong(p.at); d.writeInt(p.size); for (f in p.frames) for (v in f) d.writeByte((v * 127).toInt().coerceIn(-127, 127)) }
        d.flush(); return o.toByteArray()
    }

    fun decode(b: ByteArray?): List<Print> = try {
        if (b == null || b.isEmpty()) emptyList() else {
            val d = java.io.DataInputStream(b.inputStream())
            if (d.readInt() != 1) emptyList() else List(d.readInt()) {
                val at = d.readLong(); val n = d.readInt()
                Print(Array(n) { FloatArray(BANDS) { d.readByte() / 127f } }, at)
            }
        }
    } catch (_: Exception) { emptyList() }

    /** نسبت انرژی باند پایین (۸۰–۲۵۰ هرتز) به گفتار (۲۵۰–۴۰۰۰) به دسی‌بل؛ فقط برای لاگ (بلندگوهای کوچک بم را کم پخش می‌کنند) */
    fun lowBandDb(pcm: ShortArray): Double {
        val n = (pcm.size - WIN) / HOP + 1
        if (n <= 0) return Double.NaN
        val re = DoubleArray(WIN); val im = DoubleArray(WIN)
        var lo = 0.0; var mid = 0.0
        val l1 = 80 * WIN / RATE; val l2 = 250 * WIN / RATE; val m2 = 4000 * WIN / RATE
        val es = DoubleArray(n)
        for (f in 0 until n) { var e = 0.0; for (i in 0 until WIN) { val v = pcm[f * HOP + i].toDouble(); e += v * v }; es[f] = e }
        val thr = es.sorted()[(n * 0.6).toInt().coerceAtMost(n - 1)]
        for (f in 0 until n) {
            if (es[f] < thr) continue
            for (i in 0 until WIN) { re[i] = pcm[f * HOP + i] * window[i]; im[i] = 0.0 }
            fft(re, im)
            for (j in l1 until l2) lo += re[j] * re[j] + im[j] * im[j]
            for (j in l2 until m2) mid += re[j] * re[j] + im[j] * im[j]
        }
        return if (mid <= 0) Double.NaN else 10 * kotlin.math.log10(lo / mid + 1e-12)
    }

    /** FFT درجا (طول توان ۲) */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** تصمیم امنیتی هر نوبت صوتی (منطق خالص). */
object VoiceTrust {
    enum class Replay { NONE, DUPLICATE, DEVICE_SPEECH }

    /**
     * ۲.۳۲.۴: قفل صدا نوبت را برای گفت‌وگوی صاحب گوشی پذیرفت («نه آشکارا صدای دیگر»، جمله‌ی کوتاه) ⇒ شواهد کار «رد» نیست، «نامطمئن» است
     * (لاگ ۲.۳۲.۳، ۱۵:۰۴:۴۵: «task starts restricted … speaker=REJECTED score=0.31» برای جمله‌ی ۱٫۸ ثانیه‌ای خود صاحب گوشی).
     * کارهای حساس همچنان «تأییدشده» می‌خواهند؛ این فقط «رد» نادرست را برنمی‌دارد.
     */
    fun ownerSessionEvidence(ev: Evidence, ownerAccepted: Boolean): Evidence =
        if (ownerAccepted && ev.speaker == SpeakerVerify.Verdict.REJECTED) ev.copy(speaker = SpeakerVerify.Verdict.UNSURE) else ev

    data class Evidence(
        val speaker: SpeakerVerify.Verdict = SpeakerVerify.Verdict.OFF,
        val score: Double = Double.NaN,
        val frames: Int = 0,
        val replay: Replay = Replay.NONE,
        val replayScore: Double = Double.NaN,
        val typed: Boolean = false,
        /** ۲.۲۸: اجرای کار زمان‌بندی‌شده (نه نوبت صوتی/تایپی)؛ قاعده‌ی قفلش [LockTier.gateScheduled] است */
        val scheduled: Boolean = false,
        /** ۲.۲۸.۱: REJECTED با نمونه‌ی صدای ضعیف وسط گفت‌وگوی فعال → UNSURE (جواب داده می‌شود؛ کار حساس روی قفل باز کردن قفل می‌خواهد) */
        val softened: Boolean = false,
        /** ۲.۳۲: نوبت از مهمانِ مجاز (قفل صدای صاحب گوشی روشن، اجازه‌ی ۵ دقیقه‌ای) — [GuestPolicy] */
        val guest: Boolean = false
    ) {
        fun describe(): String = "speaker=$speaker${if (score.isNaN()) "" else " score=${"%.2f".format(java.util.Locale.US, score)}"} frames=$frames" +
            " replay=$replay${if (replayScore.isNaN()) "" else " replayScore=${"%.2f".format(java.util.Locale.US, replayScore)}"}${if (typed) " typed" else ""}${if (scheduled) " scheduled" else ""}${if (softened) " softened(weakProfile,inSession)" else ""}${if (guest) " guest" else ""}"
    }

    /**
     * ۲.۲۸.۱ (لاگ ۱۹:۱۳:۱۸): با نمونه‌ی صدای ضعیف، نوبت بعدی صاحب گوشی وسط گفت‌وگو (score=0.10، ۹۰ قاب) REJECTED و دور ریخته شد.
     * وقتی نمونه ضعیف است، نوبت پیگیری داخل گفت‌وگوی فعال (نه نوبت بیدارباش) هرگز به‌خاطر صدا دور ریخته نمی‌شود: UNSURE می‌شود
     * (کار حساس با گوشی قفل همچنان باز کردن قفل می‌خواهد). پخش دوباره (DUPLICATE) همچنان دور ریخته می‌شود.
     */
    fun softenWeak(e: Evidence, weakProfile: Boolean, wakeTurn: Boolean, inSession: Boolean): Evidence =
        if (e.speaker == SpeakerVerify.Verdict.REJECTED && weakProfile && !wakeTurn && inSession && !e.typed)
            e.copy(speaker = SpeakerVerify.Verdict.UNSURE, softened = true) else e

    val TYPED = Evidence(typed = true)
    /** ۲.۲۸: اجرای کار زمان‌بندی‌شده. شاهد صوتیِ آخرین نوبت (VoiceSecurityHub.current) هرگز برای آن استفاده نمی‌شود (ممیزی B8). */
    val SCHEDULED = Evidence(scheduled = true)

    /** نوبت کنار گذاشته شود (به آن جواب داده نشود)؟ صدای کس دیگری (#10) یا پخش دوباره‌ی یک ضبط (#12) */
    fun drop(e: Evidence): Boolean = !e.typed && (e.speaker == SpeakerVerify.Verdict.REJECTED || e.replay == Replay.DUPLICATE)

    /** محدود به کارهای ساده؟ گوشی قفل است، یا خود گوشی گفتار پخش می‌کرد (ممکن است صدای ضبط‌شده‌ی صاحب گوشی باشد) */
    fun restricted(locked: Boolean, e: Evidence): Boolean = locked || (!e.typed && e.replay == Replay.DEVICE_SPEECH)

    /** نوبت بعد از قطع: دلیل کنار گذاشتن برای لاگ */
    fun dropReason(e: Evidence): String = when {
        e.speaker == SpeakerVerify.Verdict.REJECTED -> "speaker-mismatch"
        e.replay == Replay.DUPLICATE -> "replay"
        else -> ""
    }
}

/** ۲.۲۷ (#10): پایان ضبط یک نمونه‌ی ثبت صدا با انرژی (قاب‌های ۱۰۰ میلی‌ثانیه‌ای؛ منطق خالص). */
class EnrollEndpoint(private val maxMs: Int = 7000, private val waitMs: Int = 5000) {
    enum class State { WAITING, SPEAKING, DONE, NO_SPEECH }
    var state = State.WAITING; private set
    private var t = 0; private var noise = -1.0; private var speechMs = 0; private var silentMs = 0; private var loud = 0
    val voicedMs get() = speechMs

    fun feed(rms: Double, ms: Int = 100): State {
        if (state == State.DONE || state == State.NO_SPEECH) return state
        t += ms
        if (t <= 300) { noise = if (noise < 0) rms else minOf(noise, rms); return state }
        val thr = maxOf(noise * 3, 250.0)
        if (rms > thr) { loud++; speechMs += ms; silentMs = 0; if (loud >= 2) state = State.SPEAKING } else { loud = 0; if (state == State.SPEAKING) silentMs += ms }
        if (state == State.SPEAKING && speechMs >= 800 && silentMs >= 900) state = State.DONE
        else if (state == State.WAITING && t >= waitMs) state = State.NO_SPEECH
        else if (t >= maxMs) state = if (speechMs >= 800) State.DONE else State.NO_SPEECH
        return state
    }
}

/**
 * ۲.۲۷.۱ (#10): صفحه‌ی ثبت صدا میکروفون را تنها در دست دارد. لاگ ۲.۲۷.۰ (۱۷:۰۷:۱۵ تا ۱۷:۰۷:۵۰): وسط ثبت صدا بیدارباش دوباره
 * گوش داد (گفت‌وگوی قبلی آن را از سر گرفت)، جمله‌ی ثبت «سارا، یه آهنگ شاد بذار» بیدارش کرد و آهنگ «این شاد» جست‌وجو شد، و
 * ولورا هم‌زمان حرف زد (speak 69 chars) و صدایش در نمونه‌ی ثبت افتاد («sample #4 inconsistent»). تا وقتی این صفحه باز است
 * بیدارباش گوش نمی‌دهد و گفت‌وگوی صوتی شروع نمی‌شود (سقف ۱۰ دقیقه، اگر صفحه بی‌خبر بسته شد).
 */
object EnrollGuard {
    const val MAX_MS = 10 * 60_000L
    @Volatile private var since = 0L
    fun begin(now: Long = System.currentTimeMillis()) { since = now }
    fun end() { since = 0L }
    fun active(now: Long = System.currentTimeMillis()): Boolean = since > 0 && now - since < MAX_MS
}
