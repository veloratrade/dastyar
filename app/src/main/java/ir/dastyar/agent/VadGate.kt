package ir.dastyar.agent

/**
 * دروازه‌ی تشخیص صحبت (منطق خالص، با تست واحد).
 *
 * ریشه‌ی باگ «دستور دوم را نمی‌شنود»: قبلاً سطح نویز از «میانگین» ۳۰۰ میلی‌ثانیه‌ی اول ضبط حساب می‌شد.
 * در نوبت دوم گفت‌وگو کاربر معمولاً همان لحظه‌ای که جواب دستیار تمام می‌شود شروع به حرف زدن می‌کند (یا ته‌صدای
 * بلندگو/بلوتوث هنوز در میکروفون است)؛ پس خودِ صدای کاربر «نویز» حساب می‌شد، آستانه ۲٫۶ برابر صدای خودش می‌شد و
 * هیچ قابی «بلند» نبود. بدتر این‌که قاب‌های «نه‌چندان بلند» نویز را باز بالا می‌کشیدند، پس تا آخر پنجره‌ی ۹ ثانیه‌ای
 * هیچ حرفی تشخیص داده نمی‌شد و گفت‌وگو با «سکوت» بسته می‌شد. در نوبت اول این اتفاق نمی‌افتاد چون کاربر منتظر صدای
 * بیدار شدن می‌ماند و ضبط بعد از آن شروع می‌شد.
 *
 * حالا:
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
    private val frameMs: Int = 20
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

    fun threshold(): Double = maxOf(noise * factor, minThreshold)

    /**
     * یک قاب را می‌خورد و می‌گوید «بلند» (احتمالاً صحبت) هست یا نه.
     * @param speaking آیا گیرنده الان در حالت ضبط صحبت است (آن‌وقت نویز به‌روز نمی‌شود)
     */
    fun feed(rms: Double, speaking: Boolean): Boolean {
        if (rms < 0.5) { zeroMs += frameMs; return false }
        zeroMs = 0
        gotSignal = true
        if (!calibrated) {
            cal.add(rms)
            val s = cal.sorted()
            var est = s[(s.size - 1) / 4]
            if (prior > 0) est = minOf(est, prior * 2)
            noise = est
            if (cal.size == calFrames) floor = noise
            return rms > threshold()
        }
        val loud = rms > threshold()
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
 * 2.16: تشخیص شروع صحبت با پنجره (منطق خالص، با تست واحد).
 *
 * ریشه‌ی «جمله‌ی کوتاه/آرام را نمی‌شنود»: AudioCapture شروع صحبت را فقط با ۱۲۰ میلی‌ثانیه (۶ قاب) «بلندِ پشت‌سرهم» می‌پذیرفت
 * و هر قاب غیرِبلند شمارنده را صفر می‌کرد. هجاهای فارسی (به‌خصوص «نه»، «آره»، «بزن» و صامت‌های سایشی س/ش/ف) بین قاب‌ها
 * افت دارند؛ پس شمارنده مدام صفر می‌شد و جمله‌ی کوتاه یا آرام اصلاً «صحبت» حساب نمی‌شد (پنجره تمام می‌شد → پایان گفت‌وگو).
 * حالا: اگر در ۲۰۰ میلی‌ثانیه‌ی اخیر دست‌کم ۵ قاب بلند (۱۰۰ میلی‌ثانیه) بود و قاب فعلی هم بلند است، صحبت شروع شده.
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
