package ir.dastyar.agent

/**
 * نوبت‌گیری در گفت‌وگوی صوتی (منطق خالص، با تست واحد).
 *
 * [OwnVoiceGate]: وقتی ولورا روی «بلندگو» حرف می‌زند، میکروفون صدای خودش را هم می‌شنود.
 * علاوه بر VOICE_COMMUNICATION + AEC + NS، صدای خود ولورا با «مرجع پخش» رد می‌شود:
 * سطح PCM همان لحظه‌ای که از بلندگو پخش می‌شود (OutputLevel) معلوم است؛ نسبت «میکروفون ÷ پخش» (ضریب پژواک) وقتی کاربر
 * حرف نمی‌زند یاد گرفته می‌شود و حرف کاربر فقط وقتی پذیرفته می‌شود که میکروفون [echoMargin] برابر بالاتر از پژواکِ
 * پیش‌بینی‌شده (و بالاتر از کف نویز) باشد، آن هم پیوسته حدود [needMs]. با شروع (onset) صدای ولورا آرام و با تأیید کامل قطع می‌شود.
 */
class OwnVoiceGate(
    val needMs: Int = 300,
    val onsetMs: Int = 80,
    private val frameMs: Int = 20,
    val minAbs: Double = 900.0,
    val floorFactor: Double = 3.0,
    val echoMargin: Double = 2.2,
    private val calFrames: Int = 12,
    /** وقتی مرجع پخش نامعلوم است (موتور گوشی) و روی بلندگوییم: سخت‌گیرتر */
    private val strictWhenNoRef: Boolean = true
) {
    enum class Event { NONE, ONSET, CANCEL, CONFIRMED }

    private val noise = ArrayDeque<Double>()
    private val ratios = ArrayDeque<Double>()
    private var frames = 0
    var runMs = 0
        private set
    private var gap = 0
    private var onset = false
    private var confirmed = false

    /** ضریب پژواک: میکروفون ÷ پخش (صدک ۸۵ نسبت‌های اخیرِ بدون حرف کاربر) */
    fun coupling(): Double {
        if (ratios.isEmpty()) return 0.6   // پیش‌فرض محافظه‌کار تا یاد گرفته شود
        val s = ratios.sorted()
        return s[((s.size - 1) * 0.85).toInt()]
    }

    fun floor(): Double {
        if (noise.isEmpty()) return 0.0
        val s = noise.sorted()
        return s[((s.size - 1) * 0.6).toInt()]
    }

    /** آستانه‌ی این قاب برای مرجع پخش [ref] (RMS خطی، ‎-1 یعنی نامعلوم) */
    fun threshold(ref: Double): Double {
        val base = maxOf(minAbs, floor() * floorFactor)
        if (ref < 0) return if (strictWhenNoRef) base * 1.6 else base
        return maxOf(base, coupling() * ref * echoMargin)
    }

    private fun learn(mic: Double, ref: Double) {
        if (ref > 150) { ratios.addLast((mic / ref).coerceIn(0.0, 8.0)); while (ratios.size > 60) ratios.removeFirst() }
        if (ref < 150) { noise.addLast(mic); while (noise.size > 50) noise.removeFirst() }
        else { noise.addLast(minOf(mic, maxOf(0.0, mic - coupling() * ref))); while (noise.size > 50) noise.removeFirst() }
    }

    /** یک قاب ۲۰ میلی‌ثانیه‌ای: [mic] RMS میکروفون، [ref] RMS پخشِ همان لحظه (‎-1 نامعلوم). */
    fun feed(mic: Double, ref: Double): Event {
        if (confirmed) return Event.NONE
        frames++
        if (frames <= calFrames) { learn(mic, ref); return Event.NONE }
        val loud = mic > threshold(ref)
        if (loud) { runMs += frameMs; gap = 0 }
        else if (runMs > 0 && gap < 2) { gap++ }        // افت کوتاه وسط هجا (تا ۴۰ میلی‌ثانیه) بخشیده می‌شود
        else {
            val wasOnset = onset
            runMs = 0; gap = 0; onset = false
            learn(mic, ref)
            if (wasOnset) return Event.CANCEL
        }
        val need = if (ref < 0 && strictWhenNoRef) needMs + 100 else needMs
        if (runMs >= need) { confirmed = true; return Event.CONFIRMED }
        if (!onset && runMs >= onsetMs) { onset = true; return Event.ONSET }
        return Event.NONE
    }
}

/**
 * ۲.۲۵: آمار VAD قطع حرف ولورا برای «عیب‌یابی صدا» (منطق خالص، با تست): هر [everyFrames] قاب یک خط با صدک‌های میکروفون
 * (بعد از AEC)، مرجع پخش و آستانه، و در پایان بیشترین نسبت میکروفون به آستانه. تا ۲.۲۴ هیچ خطی نبود و معلوم نبود چرا قطع
 * حرف هیچ‌وقت فعال نمی‌شود.
 */
class BargeStats(private val everyFrames: Int = 100) {
    private val mic = ArrayList<Double>()
    private val refs = ArrayList<Double>()
    private val thrs = ArrayList<Double>()
    var frames = 0
        private set
    var maxMic = 0.0
        private set
    /** بیشترین میکروفون ÷ آستانه (۱ یا بیشتر یعنی دست‌کم یک قاب «بلند» بود) */
    var maxRatio = 0.0
        private set
    var onsets = 0
    var cancels = 0

    /** true یعنی وقت یک خط آمار است ([window]) */
    fun feed(micRms: Double, ref: Double, thr: Double): Boolean {
        frames++
        mic.add(micRms); thrs.add(thr)
        if (ref >= 0) refs.add(ref)
        if (micRms > maxMic) maxMic = micRms
        if (thr > 0) maxRatio = maxOf(maxRatio, micRms / thr)
        return frames % everyFrames == 0
    }

    private fun pct(l: List<Double>, p: Double): Double = if (l.isEmpty()) -1.0 else l.sorted()[((l.size - 1) * p).toInt()]

    /** خط آمار پنجره‌ی اخیر و پاک کردن آن */
    fun window(coupling: Double, floor: Double, erleDb: Double?): String {
        val line = "mic p50=${pct(mic, 0.5).toInt()} p90=${pct(mic, 0.9).toInt()} max=${pct(mic, 1.0).toInt()} " +
            "ref p50=${pct(refs, 0.5).toInt()} thr p50=${pct(thrs, 0.5).toInt()} coupling=${"%.2f".format(coupling)} floor=${floor.toInt()}" +
            (if (erleDb != null) " ERLE=${"%.1f".format(erleDb)}dB" else "")
        mic.clear(); refs.clear(); thrs.clear()
        return line
    }

    fun summary(): String = "frames=$frames maxMic=${maxMic.toInt()} maxMic/thr=${"%.2f".format(maxRatio)} onsets=$onsets cancels=$cancels"
}

/**
 * پایان صحبت تطبیقی: معمولاً ۷۰۰ تا ۹۰۰ میلی‌ثانیه سکوت (جواب سریع)، ولی اگر کاربر وسط همین جمله
 * (یا در نوبت‌های قبل) مکث کرده و بعد ادامه داده، صبر به اندازه‌ی مکث‌های خودش بیشتر می‌شود (تا [capMs]) تا وسط حرفش قطع نشود.
 */
class EndOfSpeech(
    // ۲.۳۲.۲: ۹۰۰/۷۵۰/۱۴۰۰ → ۷۰۰/۶۰۰/۱۲۰۰ (لاگ ۲.۳۲.۱: کاربر «کند گوش می‌ده»؛ مکث‌های خود کاربر همچنان با learnedPause بلندترش می‌کند)
    private val shortMs: Int = 700,
    private val flowingMs: Int = 600,
    private val capMs: Int = 1200,
    private val prior: Int = 0
) {
    var speechMs = 0
        private set
    var silenceMs = 0
        private set
    /** بلندترین مکثی که بعدش کاربر دوباره حرف زد (در همین ضبط) */
    var longestResumedPause = 0
        private set

    fun needed(): Int {
        // ۲.۳۲.۱۵ §76 (Hangover): حرف کوتاه‌تر از ۱ ثانیه با ۱ ثانیه سکوت تمام می‌شود (diag 344، 369)
        val base = Hangover.base(speechMs, shortMs, flowingMs)
        val learned = maxOf(longestResumedPause, prior)
        val adapt = if (learned > 0) learned + 250 else 0
        return maxOf(base, adapt).coerceAtMost(capMs)
    }

    /** true یعنی صحبت تمام شد. */
    fun feed(loud: Boolean, frameMs: Int = 20): Boolean {
        if (loud) {
            if (silenceMs >= 200 && speechMs > 0) longestResumedPause = maxOf(longestResumedPause, silenceMs)
            silenceMs = 0; speechMs += frameMs
            return false
        }
        silenceMs += frameMs
        return speechMs > 0 && silenceMs >= needed()
    }

    companion object {
        /** مکث‌های تأییدشده‌ی کاربر در نوبت‌های قبل (میانگین نمایی؛ برای نوبت بعد) */
        @Volatile var learnedPause = 0
            private set

        fun learn(resumedPause: Int) {
            if (resumedPause <= 0) { learnedPause = (learnedPause * 0.8).toInt(); return }
            learnedPause = if (learnedPause == 0) resumedPause else (learnedPause * 0.6 + resumedPause * 0.4).toInt()
        }

        fun resetLearned() { learnedPause = 0 }
    }
}

/**
 * وقتی کاربر وسط جواب ولورا حرف می‌زند: چه مقدار از جواب واقعاً گفته شد (تا موقعیت پخش)، و یادداشتی برای مدل که
 * جواب بعدی دنباله‌ی همان حرف باشد (آن‌چه شنیده تکرار نشود، رشته‌ی حرف گم نشود).
 */
object Interruption {
    /** تخمین طول گفتن متن فارسی (حدود ۱۴ نویسه در ثانیه) */
    fun estimateMs(text: String): Long = text.length * 70L + 300L

    /** کسر گفته‌شده: موقعیت پخش ÷ کل (اگر کل نامعلوم، تخمین از طول متن). */
    fun fraction(playedMs: Long, totalMs: Long, text: String): Double {
        val total = if (totalMs > 0) maxOf(totalMs, playedMs) else estimateMs(text)
        if (total <= 0) return 0.0
        return (playedMs.toDouble() / total).coerceIn(0.0, 1.0)
    }

    /**
     * متن را در کسر [fraction] می‌بُرد: فقط کلمه‌های کاملاً گفته‌شده (کلمه‌ی نیمه‌کاره جزو نگفته‌هاست).
     * خروجی: (گفته‌شده، نگفته).
     */
    fun split(text: String, fraction: Double): Pair<String, String> {
        val t = text.trim()
        if (t.isEmpty()) return "" to ""
        if (fraction >= 0.98) return t to ""
        if (fraction <= 0.0) return "" to t
        val cut = (t.length * fraction).toInt().coerceIn(0, t.length)
        // عقب برو تا مرز کلمه (فاصله یا علامت)
        var i = cut
        while (i > 0 && i < t.length && !t[i].isWhitespace() && t[i - 1].isLetterOrDigit()) i--
        val spoken = t.substring(0, i).trimEnd()
        return spoken to t.substring(i).trim()
    }

    /** متنی که در تاریخچه جای جواب کامل می‌نشیند. */
    fun historyText(spoken: String, unspoken: String): String =
        if (unspoken.isBlank()) spoken
        else (if (spoken.isBlank()) "" else "$spoken…") + " [کاربر این‌جا حرفم را قطع کرد؛ این بخش گفته نشد: «${MemText.short(unspoken, 200)}»]"

    /** یادداشت برای مدل همراه با حرف تازه‌ی کاربر. */
    fun hint(spoken: String, unspoken: String): String = buildString {
        append("(یادداشت برنامه: کاربر وسط جواب قبلی‌ات حرفت را قطع کرد. ")
        if (spoken.isNotBlank()) append("او فقط این را شنید: «${MemText.short(spoken, 300)}». ") else append("او تقریباً هیچ‌چیز از جوابت را نشنید. ")
        if (unspoken.isNotBlank()) append("این بخش گفته نشد: «${MemText.short(unspoken, 300)}». ")
        append("آن‌چه شنیده را تکرار نکن؛ به حرف تازه‌اش جواب بده و اگر هنوز لازم است، رشته‌ی حرف را از همان‌جا ادامه بده. اگر حرف تازه‌اش موضوع را عوض کرده، بقیه‌ی جواب قبلی را ول کن.)")
    }
}
