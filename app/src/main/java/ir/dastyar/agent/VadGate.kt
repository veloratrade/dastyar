package ir.dastyar.agent

/**
 * دروازه‌ی تشخیص صحبت (منطق خالص، با تست واحد).
 *
 * کاربر معمولاً همان لحظه‌ای که جواب دستیار تمام می‌شود حرف می‌زند (یا ته‌صدای بلندگو/بلوتوث هنوز در میکروفون است)؛
 * کالیبراسیون باید طوری باشد که صدای خود کاربر «نویز» حساب نشود:
 *  - کالیبراسیون از «چارک پایین» قاب‌ها حساب می‌شود (نه میانگین)، پس چند قاب ساکت بین هجاها کافی است؛
 *  - اگر سطح نویز نوبت قبلی (همین چند دقیقه پیش) معلوم است، کالیبراسیون از دو برابر آن بالاتر نمی‌رود؛
 *  - نویز سریع پایین می‌آید و خیلی آهسته بالا می‌رود (ته‌صدای دستیار زود فراموش می‌شود)؛
 *  - قاب‌های کاملاً صفر (میکروفونی که اندروید بی‌صدا کرده) در نویز حساب نمی‌شوند و شمرده می‌شوند.
 */
class VadGate(
    /** سطح نویز اندازه‌گیری‌شده در نوبت قبل؛ ۰ یعنی نامعلوم. */
    private val prior: Double = 0.0,
    val minThreshold: Double = 320.0,
    val factor: Double = 2.6,
    private val calFrames: Int = 15,
    private val frameMs: Int = 20,
    /**
     * ۲.۲۹.۳: آستانه‌ی نسبی به کف نویز: کف مطلق ۳۲۰ (≈ −۴۰ dBFS) صدای ۱–۲ متری را در اتاق ساکت از دست می‌داد.
     * با relative، کف مطلق [RELATIVE_MIN] است و آستانه همچنان ≥ نویز × factor (≈ ۸ dB بالای کف).
     */
    val relative: Boolean = false,
    /** ۲.۳۲.۱۵ §76 (CaptureHold): بعد از شروع حرف آستانه‌ی «هنوز حرف» پایین‌تر (فقط ضبط نوبت) */
    val hold: Boolean = false
) {
    var noise = 0.0
        private set
    private val cal = ArrayList<Double>()
    /** میلی‌ثانیه‌های پشت‌سرهمِ کاملاً صفر (میکروفون بی‌صدا شده) */
    var zeroMs = 0
        private set
    /** آیا تا حالا حتی یک قاب صدای واقعی (غیرصفر) آمده؟ */
    var gotSignal = false
        private set

    val calibrated get() = cal.size >= calFrames

    /** کمترین سطح نویز بعد از کالیبراسیون در این ضبط (برای نوبت بعد؛ ته‌صدای دستیار در اول ضبط حسابش نمی‌شود) */
    var floor = 0.0
        private set

    /** ۲.۳۲.۱۶ §78: آخرین قاب «قوی» بود (بالای آستانه‌ی شروع) — همان «قاب گفتار» ضبط و سنجش صدا */
    var lastStrong = false
        private set
    /** ۲.۳۲.۱۶ §77: میلی‌ثانیه از آخرین قاب قوی (برای پل آستانه‌ی نگه‌داشت) */
    var sinceStrongMs = 0
        private set

    fun threshold(): Double = if (relative) relativeThreshold(noise, factor) else maxOf(noise * factor, minThreshold)

    companion object {
        /** کف مطلق در حالت نسبی (≈ −۴۷ dBFS) */
        const val RELATIVE_MIN = 150.0
        /** SNR لازم در حالت نسبی: ≥ ۸ dB بالای کف نویز */
        const val RELATIVE_SNR_DB = 8.0
        fun relativeThreshold(noise: Double, factor: Double = 2.6): Double =
            maxOf(noise * maxOf(factor, Math.pow(10.0, RELATIVE_SNR_DB / 20.0)), RELATIVE_MIN)
    }

    /**
     * یک قاب را می‌خورد و می‌گوید «بلند» (احتمالاً صحبت) هست یا نه.
     * @param speaking آیا گیرنده الان در حالت ضبط صحبت است (آن‌وقت نویز به‌روز نمی‌شود)
     */
    fun feed(rms: Double, speaking: Boolean): Boolean {
        if (rms < 0.5) { zeroMs += frameMs; lastStrong = false; sinceStrongMs += frameMs; return false }
        zeroMs = 0
        gotSignal = true
        if (!calibrated) {
            cal.add(rms)
            val s = cal.sorted()
            var est = s[(s.size - 1) / 4]
            if (prior > 0) est = minOf(est, prior * 2)
            noise = est
            if (cal.size == calFrames) floor = noise
            lastStrong = rms > threshold()
            sinceStrongMs = if (lastStrong) 0 else sinceStrongMs + frameMs
            return lastStrong
        }
        lastStrong = rms > threshold()
        sinceStrongMs = if (lastStrong) 0 else sinceStrongMs + frameMs
        // ۲.۳۲.۱۶ §77 (HoldBridge): آستانه‌ی پایین نگه‌داشت فقط نزدیک آخرین قاب قوی
        val loud = if (hold) HoldBridge.loud(lastStrong, HoldBridge.holdAllowed(noise) && CaptureHold.loud(rms, noise, threshold(), speaking), sinceStrongMs) else lastStrong
        if (!speaking) {
            if (floor == 0.0 || noise < floor) floor = noise
            // پایین آمدن سریع (ته‌صدای دستیار/بلوتوث زود فراموش شود)، بالا رفتن آهسته و فقط با قاب‌های غیرِبلند
            if (rms < noise) noise = noise * 0.7 + rms * 0.3
            else if (!loud) noise = noise * 0.99 + rms * 0.01
        }
        return loud
    }
}

/**
 * تشخیص شروع صحبت با پنجره (منطق خالص، با تست واحد).
 *
 * هجاهای فارسی (به‌خصوص «نه»، «آره»، «بزن» و صامت‌های سایشی س/ش/ف) بین قاب‌ها افت دارند، پس شمارش قاب‌های «پشت‌سرهم»
 * جمله‌های کوتاه یا آرام را از دست می‌دهد. به‌جای آن: اگر در ۲۰۰
 * نویز ثابت زیر آستانه هنوز هیچ‌وقت قاب بلند نمی‌دهد، پس حساسیت به نویز تغییری نمی‌کند.
 */
class SpeechOnset(private val window: Int = 10, private val need: Int = 5) {
    private val recent = ArrayDeque<Boolean>()
    private var loudCount = 0
    fun feed(loud: Boolean): Boolean {
        recent.addLast(loud); if (loud) loudCount++
        if (recent.size > window) { if (recent.removeFirst()) loudCount-- }
        return loud && loudCount >= need
    }
    fun reset() { recent.clear(); loudCount = 0 }
}
