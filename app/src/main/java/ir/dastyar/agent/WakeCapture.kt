package ir.dastyar.agent

/**
 * پایان ضبطِ بعد از بیدارباش (منطق خالص، با تست واحد).
 *
 * کاربرها معمولاً بعد از بوق بیدارباش مکث می‌کنند؛ اگر ضبط با اولین سکوت تمام شود، دستور گم یا نیمه‌کاره ضبط می‌شود.
 *
 * اگر اسم تنها گفته شده، تا [graceMs] منتظر شروع دستور می‌ماند (صدای بوق [ignoreMs] اول حساب نمی‌شود)؛
 * وقتی دستور شروع شد، با [endSilenceMs] سکوت تمام می‌شود. اگر دستور در همان نفس گفته شده بود، زود تمام می‌شود.
 */
class WakeCapture(
    thr: Double,
    private val commandInline: Boolean,
    private val graceMs: Int = 3500,
    private val endSilenceMs: Int = 1200,
    private val ignoreMs: Int = 400,
    private val maxMs: Int = 15000,
    /**
     * وسط موزیک: بعد از آرام شدن آهنگ، کف صدا از [calFromMs] تا [calToMs] دوباره اندازه گرفته می‌شود
     * (کمترین سطح این بازه × ۱٫۸) تا صدای کاربر روی آهنگِ آرام‌شده سکوت حساب نشود. آستانه فقط پایین می‌آید. ۰ یعنی خاموش.
     */
    private val calFromMs: Int = 0,
    private val calToMs: Int = 0,
    private val minThr: Double = 300.0,
    /**
     * ۲.۲۴: پایان تطبیقی ([WakeEos]): دستور کوتاه («بعدی»، ۴ نویسه) با سکوت کوتاه‌تر تمام می‌شود، دستور بلند مثل قبل؛
     * [endSilenceMs] سقف است. در ۲.۲۳ دستور ۴ نویسه‌ای ۵٫۶ ثانیه ضبط شد.
     */
    private val adaptive: Boolean = false,
    private val music: Boolean = false,
    private val learnedPause: Int = 0,
    /**
     * ۲.۲۵: اسم با «نتیجه‌ی نهایی» Vosk پیدا شد، یعنی کاربر جمله را همین الان تمام کرده (Vosk بعد از سکوت جمله را می‌بندد).
     * دستورِ همان نفس دیگر منتظر ۷۰۰ میلی‌ثانیه‌ی تازه نمی‌ماند (۴۵۰)، و صدای بوق بیدارباش در [ignoreMs] اول «حرف» حساب نمی‌شود.
     */
    private val finalHit: Boolean = false
) {
    var thr: Double = thr
        private set
    private var calMin = Double.MAX_VALUE
    var capMs = 0
        private set
    private var silence = 0
    private var loudRun = 0
    /** بعد از اسم، صحبت تازه (دستور) شروع شد؟ */
    var commandStarted = commandInline
        private set
    /** میلی‌ثانیه‌های بلند (حرف) بعد از شروع دستور */
    var voicedMs = 0
        private set

    /**
     * ۲.۲۵.۱: کلمه‌های Vosk بعد از اسم. لاگ ۲.۲۵ (۱۲:۵۹:۳۸): «سارا … آهنگ بذار» روی VOICE_COMMUNICATION + NS آن‌قدر آرام بود
     * که انرژی هرگز از آستانه‌ی ۳۰۰ رد نشد (voiced=0ms) و ضبط تا پایان مهلت ۳٫۵ ثانیه‌ای (end=grace) ماند. حالا هر کلمه‌ی تازه‌ی
     * Vosk هم «شروع دستور» است و وقتی انرژی حرف را نمی‌بیند، [WORD_IDLE_MS] بعد از آخرین کلمه‌ی تازه ضبط تمام می‌شود.
     */
    private var words = 0
    var lastWordAt = -1
        private set
    var startedByWords = false
        private set

    /** تعداد کلمه‌های شنیده‌شده بعد از اسم تا الان (نتیجه‌ی ناتمام + نهایی‌های قبلی) */
    fun words(count: Int) {
        if (count > words) {
            lastWordAt = capMs
            if (!commandStarted) { commandStarted = true; startedByWords = true }
        }
        words = maxOf(words, count)
    }

    /** چرا تمام شد: silence / grace (بعد از اسم حرفی نیامد) / max؛ خالی یعنی هنوز تمام نشده */
    var endReason = ""
        private set
    /** فقط اسم گفته شد و بعدش هیچ حرفی شروع نشد (ضبط با مهلت تمام شد) */
    val nameOnly get() = endReason == "grace" && !commandStarted

    /** سکوت لازم برای پایان، همین حالا */
    fun endSilenceNow(): Int = if (!adaptive) endSilenceMs else WakeEos.endSilence(voicedMs, commandInline, music, learnedPause, endSilenceMs, finalHit)

    /** یک قاب (به طول frameMs) را می‌خورد؛ true یعنی ضبط تمام است. */
    fun feed(level: Double, frameMs: Int = 100): Boolean {
        capMs += frameMs
        if (calToMs > 0 && capMs > calFromMs && capMs <= calToMs) {
            calMin = minOf(calMin, level)
            if (capMs + frameMs > calToMs) thr = maxOf(minThr, minOf(thr, calMin * 1.8))
        }
        // بوق بیدارباش (چند صد میلی‌ثانیه‌ی اول) بعد از جمله‌ی تمام‌شده حرف کاربر نیست
        val masked = finalHit && commandInline && capMs <= ignoreMs
        val loud = !masked && level > thr
        if (loud) silence = 0 else silence += frameMs
        if (loud && commandStarted) voicedMs += frameMs
        if (!commandStarted && capMs > ignoreMs) {
            loudRun = if (loud) loudRun + frameMs else 0
            if (loudRun >= 200) commandStarted = true
        }
        if (capMs >= maxMs) { endReason = "max"; return true }
        val end = endSilenceNow()
        // حرف را فقط Vosk دید (انرژی زیر آستانه): پایان با سکوتِ کلمه‌ها
        val wordsOnly = commandStarted && lastWordAt >= 0 && voicedMs < 300
        val done = when {
            wordsOnly -> capMs - lastWordAt >= WORD_IDLE_MS && silence >= minOf(end, WORD_IDLE_MS)
            commandStarted -> silence >= end && capMs >= end && (lastWordAt < 0 || capMs - lastWordAt >= minOf(end, WORD_IDLE_MS) || silence >= end + 400)
            else -> capMs >= graceMs
        }
        if (done) endReason = if (wordsOnly) "words-idle" else if (commandStarted) "silence" else "grace"
        return done
    }

    companion object {
        /** سکوت کلمه‌های Vosk (بی کلمه‌ی تازه) که پایان دستور است وقتی انرژی حرف را نمی‌بیند */
        const val WORD_IDLE_MS = 700

        /**
         * WakeCapture مناسب لحظه‌ی بیدار شدن. [preNoise] سطح صدای ۳ ثانیه‌ی پیش از اسم (روی موزیک = صدای آهنگ).
         * روی موزیک: آستانه‌ی اولیه ۰٫۹ × موزیک (آهنگ همان لحظه آرام می‌شود)، کالیبراسیون دوباره بعد از آرام شدن،
         * سکوت پایان ۱٫۵ ثانیه و مهلت شروع دستور ۵ ثانیه.
         */
        fun forWake(preNoise: Double, commandInline: Boolean, music: Boolean, learnedPause: Int = EndOfSpeech.learnedPause, finalHit: Boolean = false): WakeCapture =
            if (!music) WakeCapture(maxOf(preNoise * 2.5, 300.0), commandInline, adaptive = true, learnedPause = learnedPause, finalHit = finalHit)
            // ۲.۳۲.۲: مهلت شروع دستور روی آهنگ ۵ → ۳٫۵ ثانیه (اسم تنها زودتر به سلام می‌رسد)
            else WakeCapture(maxOf(preNoise * 0.9, 300.0), commandInline, graceMs = 3500, endSilenceMs = 1500, calFromMs = 100, calToMs = 500,
                adaptive = true, music = true, learnedPause = learnedPause, finalHit = finalHit)
    }
}

/**
 * ۲.۲۴: سکوت پایان دستور بعد از بیدارباش (منطق خالص، با تست).
 *  - دستور خیلی کوتاه (کمتر از ۷۰۰ میلی‌ثانیه حرف، مثل «بعدی»): ۷۵۰ میلی‌ثانیه؛
 *  - کوتاه (تا ۱٫۵ ثانیه): ۹۰۰؛ بلند: سقف (۱۲۰۰، روی موزیک ۱۵۰۰) تا وسط جمله قطع نشود؛
 *  - دستوری که در همان نفسِ اسم گفته شد و بعد از اسم دیگر حرفی نیامد: ۷۰۰؛
 *  - روی موزیک +۳۰۰ (سطح آهنگِ آرام‌شده نوسان دارد)؛
 *  - کسی که در نوبت‌های قبل مکث‌های بلند کرده (EndOfSpeech.learnedPause): دست‌کم مکث خودش + ۲۵۰.
 */
object WakeEos {
    /** ۲.۲۵: دستورِ همان نفس با نتیجه‌ی نهایی Vosk (جمله همین الان تمام شد) و بی حرف تازه بعد از اسم */
    const val FINAL_INLINE_MS = 450
    /** سقف یادگیری مکث برای همان حالت (مکث‌های بلندِ نوبت‌های قبل این پایان را ۱٫۲ ثانیه نکند) */
    const val FINAL_INLINE_CAP_MS = 700

    fun endSilence(voicedMs: Int, commandInline: Boolean, music: Boolean, learnedPause: Int, capMs: Int, finalHit: Boolean = false): Int {
        if (finalHit && commandInline && voicedMs == 0) {
            val learned = if (learnedPause > 0) minOf(learnedPause + 250, FINAL_INLINE_CAP_MS) else 0
            return maxOf(FINAL_INLINE_MS + (if (music) 300 else 0), learned).coerceAtMost(capMs)
        }
        // ۲.۳۲.۲: ۷۰۰/۷۵۰/۹۰۰ → ۶۰۰/۶۰۰/۷۰۰ (لاگ ۲.۳۲.۱: endSilence=750 در هر بیدارباش)
        val base = when {
            commandInline && voicedMs == 0 -> 600
            voicedMs < 700 -> 600
            voicedMs < 1500 -> 700
            else -> capMs
        } + (if (music) 300 else 0)
        val adapt = if (learnedPause > 0) learnedPause + 250 else 0
        return maxOf(base, adapt).coerceAtMost(capMs)
    }
}

/**
 * ۲.۲۵: چند ثانیه‌ی پیش از اسم که همراه دستور به رونویسی می‌رود (منطق خالص، با تست).
 *
 * تا ۲.۲۴ بیرون از موزیک تا ۱۵ ثانیه‌ی پیش از اسم (از پایان جمله‌ی قبلی Vosk) فرستاده می‌شد؛ در لاگ دستگاه «command capture
 * done: 9000ms» برای دستور ۴ نویسه‌ای ~۵٫۵ ثانیه‌اش سکوت/صدای پیشین بود: رونویسی کندتر (۲٫۱ به‌جای ۱٫۲ ثانیه) و حرف‌های قبلی
 * متن را به‌هم می‌ریخت (تأیید مرحله‌ی دوم رد می‌شد). حالا فقط آخرین «بخش صحبت» (همان جمله‌ی اسم) با [PAD_FRAMES] حاشیه نگه
 * داشته می‌شود: از آخر به عقب، سکوت پایانی رد می‌شود، بعد تا [GAP_FRAMES] قاب آرام پشت‌سرهم جزو همان بخش است.
 */
object WakeLead {
    const val PAD_FRAMES = 5
    const val GAP_FRAMES = 6
    const val MIN_FRAMES = 15
    const val MAX_FRAMES = 50

    /** آستانه‌ی «صحبت» برای برش: دو برابر کف صدا (دست‌کم ۱۵۰) */
    fun threshold(noise: Double): Double = maxOf(noise * 2.0, 150.0)

    /**
     * چند قاب ۱۰۰ میلی‌ثانیه‌ای آخر نگه داشته شود. [levels] سطح RMS قاب‌های پیش از اسم (قدیمی → تازه).
     * روی موزیک همان سهم قبلی ([musicFrames]) تا متن آهنگ رونویسی نشود.
     */
    fun keepFrames(levels: List<Double>, noise: Double, music: Boolean, musicFrames: Int = 33): Int {
        if (levels.isEmpty()) return 0
        if (music) return minOf(levels.size, musicFrames)
        val thr = threshold(noise)
        var i = levels.size - 1
        while (i >= 0 && levels[i] <= thr) i--
        if (i < 0) return minOf(levels.size, MIN_FRAMES)
        var start = i
        var quiet = 0
        var j = i
        while (j >= 0) {
            if (levels[j] > thr) { start = j; quiet = 0 } else if (++quiet > GAP_FRAMES) break
            j--
        }
        return (levels.size - start + PAD_FRAMES).coerceIn(MIN_FRAMES, MAX_FRAMES).coerceAtMost(levels.size)
    }

    /**
     * ۲.۲۵.۱: اسم با نتیجه‌ی نهایی و بی کلمه‌ای بعدش در همان جمله (دستور بعد از اسم می‌آید): فقط خود اسم لازم است.
     * لاگ ۲.۲۵: «pre-roll 2400ms» برای «سارا» تنها. حاشیه [TIGHT_PAD] و سقف [TIGHT_MAX] قاب؛ آستانه نسبت به کف (منبع
     * VOICE_COMMUNICATION + NS خیلی آرام است، پس کمینه‌ی مطلق پایین‌تر).
     */
    const val TIGHT_PAD = 2
    const val TIGHT_MAX = 14
    const val TIGHT_MIN = 6

    fun keepFramesTight(levels: List<Double>, noise: Double, music: Boolean, nameOnlyUtterance: Boolean): Int {
        if (!nameOnlyUtterance || music) return keepFrames(levels, noise, music)
        if (levels.isEmpty()) return 0
        val thr = maxOf(noise * 2.5, 60.0)
        var i = levels.size - 1
        while (i >= 0 && levels[i] <= thr) i--
        if (i < 0) return minOf(levels.size, TIGHT_MAX)
        var start = i
        var quiet = 0
        var j = i
        while (j >= 0) {
            if (levels[j] > thr) { start = j; quiet = 0 } else if (++quiet > 3) break
            j--
        }
        return (levels.size - start + TIGHT_PAD).coerceIn(TIGHT_MIN, TIGHT_MAX).coerceAtMost(levels.size)
    }

    /**
     * ۲.۲۵.۲: شروع اسم (ثانیه، ساعت Vosk) از زمان کلمه‌های نتیجه‌ی نهایی (Recognizer.setWords). لاگ ۲.۲۵.۱: «سارا هستی؟»
     * با pre-roll ۲۲۰۰ میلی‌ثانیه (۳۶۰۰ میلی‌ثانیه صدا، رونویسی ۲٫۵ ثانیه). حالا صدا از ~۳۰۰ میلی‌ثانیه پیش از شروع اسم فرستاده
     * می‌شود. JSON: {"alternatives":[{"result":[{"start":..,"end":..,"word":".."}],"text":".."}]} یا {"result":[...],"text":".."}.
     */
    fun nameStartSec(json: String?, phrase: String): Double? {
        if (json.isNullOrBlank()) return null
        return try {
            val o = org.json.JSONObject(json)
            val alts = o.optJSONArray("alternatives")
            val list = if (alts != null) (0 until alts.length()).mapNotNull { alts.optJSONObject(it) } else listOf(o)
            val targets = WakeMatcher.spotTargets(phrase)
            if (targets.isEmpty()) return null
            val maxLen = targets.maxOf { it.length }
            for (a in list) {
                val res = a.optJSONArray("result") ?: continue
                val words = (0 until res.length()).mapNotNull { res.optJSONObject(it) }
                    .map { WakeMatcher.normWord(it.optString("word")) to it.optDouble("start", -1.0) }
                for (i in words.indices) {
                    val sb = StringBuilder()
                    for (j in i until minOf(words.size, i + 4)) {
                        sb.append(words[j].first)
                        if (sb.length > maxLen + 2) break
                        if (WakeMatcher.isNameish(sb.toString(), targets, phrase)) return words[i].second.takeIf { it >= 0 }
                    }
                }
            }
            null
        } catch (_: Exception) { null }
    }

    /** حاشیه‌ی پیش از شروع اسم */
    const val NAME_PAD_MS = 300

    /**
     * چند قاب [frameMs] میلی‌ثانیه‌ای آخر لازم است تا از [NAME_PAD_MS] پیش از شروع اسم را داشته باشیم. [nameStartSample] شروع اسم
     * و [fedSamples] کل نمونه‌های داده‌شده به Vosk تا پایان قاب فعلی (هر دو در ساعت Vosk). [available] قاب‌های در دسترس،
     * [current] برش فعلی (فقط کوتاه‌تر می‌شود، هرگز بلندتر). null اگر زمان‌ها با هم نمی‌خوانند.
     */
    fun keepFromName(nameStartSample: Long, fedSamples: Long, available: Int, current: Int, frameMs: Int = 100, rate: Int = 16000): Int? {
        val back = fedSamples - nameStartSample
        if (nameStartSample < 0 || back <= 0) return null
        val perFrame = rate.toLong() * frameMs / 1000
        val need = ((back + rate.toLong() * NAME_PAD_MS / 1000 + perFrame - 1) / perFrame).toInt()
        if (need > available) return null
        return minOf(current, maxOf(need, MIN_NAME_FRAMES))
    }
    const val MIN_NAME_FRAMES = 6

    /**
     * ۲.۳۲.۵: اسم + دستور در یک نفس (لاگ ۲.۳۲.۴، ۱۵:۵۷:۵۰). از ۶۰۰۰ میلی‌ثانیه پیش‌صدا فقط ۱۵۰۰ نگه داشته شد («vosk times did not
     * match, energy cut»)؛ رونویسی ابری فقط دنباله را شنید و دستورِ اولِ جمله («آهنگ رو قطع کن برو توی تلگرام») گم شد. حالا وقتی
     * بعد از اسم کلمه هست: (۱) با زمان Vosk از شروع اسم، حتی اگر از برش انرژی بلندتر باشد (تا [INLINE_MAX_FRAMES])؛ (۲) اگر زمان‌ها
     * فقط به اندازه‌ی حاشیه‌ی پیش از اسم جا نمی‌شوند، همه‌ی پیش‌صدای موجود؛ (۳) اگر زمان‌ها اصلاً نمی‌خوانند، برش انرژی با فاصله‌ی
     * سکوت بلندتر ([INLINE_GAP_FRAMES]، مکث‌های وسط جمله) تا شروع جمله.
     */
    const val INLINE_MAX_FRAMES = 100
    const val INLINE_GAP_FRAMES = 12

    /** مثل [keepFromName] برای اسم + دستور: بلندتر شدن مجاز است (تا [cap])؛ کمبودِ فقط حاشیه = همه‌ی موجود. null = زمان‌ها نمی‌خوانند. */
    fun keepFromNameInline(nameStartSample: Long, fedSamples: Long, available: Int, cap: Int = INLINE_MAX_FRAMES, frameMs: Int = 100, rate: Int = 16000): Int? {
        val back = fedSamples - nameStartSample
        if (nameStartSample < 0 || back <= 0) return null
        val perFrame = rate.toLong() * frameMs / 1000
        val needNoPad = ((back + perFrame - 1) / perFrame).toInt()
        val need = ((back + rate.toLong() * NAME_PAD_MS / 1000 + perFrame - 1) / perFrame).toInt()
        val limit = minOf(available, cap)
        return when {
            need <= limit -> maxOf(need, MIN_NAME_FRAMES).coerceAtMost(available)
            needNoPad <= available -> limit          // فقط حاشیه‌ی ۳۰۰ میلی‌ثانیه جا نشد (اسم اول جمله‌ی بافر بود)
            else -> null                             // شروع اسم پیش از بافر است: زمان‌ها با هم نمی‌خوانند
        }
    }

    /** برش انرژی برای اسم + دستور: تا شروع جمله (سکوت ≥ [INLINE_GAP_FRAMES])، دست‌کم [current]، حداکثر [INLINE_MAX_FRAMES]. */
    fun keepFramesInline(levels: List<Double>, noise: Double, current: Int): Int {
        if (levels.isEmpty()) return 0
        val thr = threshold(noise)
        var i = levels.size - 1
        while (i >= 0 && levels[i] <= thr) i--
        if (i < 0) return current.coerceAtMost(levels.size)
        var start = i
        var quiet = 0
        var j = i
        while (j >= 0) {
            if (levels[j] > thr) { start = j; quiet = 0 } else if (++quiet > INLINE_GAP_FRAMES) break
            j--
        }
        return maxOf(current, levels.size - start + PAD_FRAMES).coerceAtMost(minOf(levels.size, INLINE_MAX_FRAMES))
    }

    fun rms(frame: ByteArray): Double {
        val n = frame.size / 2
        if (n == 0) return 0.0
        var sum = 0.0
        for (k in 0 until n) { val v = (frame[2 * k].toInt() and 0xff) or (frame[2 * k + 1].toInt() shl 8); sum += v.toDouble() * v }
        return kotlin.math.sqrt(sum / n)
    }
}

/**
 * ۲.۲۴: بیدارباش روی پخش اپ دیگر (منطق خالص، با تست).
 *
 * وقتی اپ دیگری (اسپاتیفای، سامسونگ موزیک…) پخش می‌کند مرجع پژواک نداریم (AudioPlaybackCapture برای اپ‌های دیگر به اجازه‌ی
 * MediaProjection در هر نشست نیاز دارد و خیلی از اپ‌ها ضبطش را ممنوع کرده‌اند)، و Vosk روی موزیک پیوسته هیچ‌وقت «نتیجه‌ی نهایی»
 * نمی‌دهد («final: no result (playback)» در لاگ ۲.۲۳). راه محافظه‌کارانه: بخش‌بندی با انرژی. صدای نزدیکِ کاربر از کف صدای آهنگ
 * (میانه‌ی ۳ ثانیه‌ی اخیر) بلندتر است؛ شروع یک «بخش» (دست‌کم [onsetMs] بالای کف × [onsetRatio]) تشخیص‌گر را از نو شروع می‌کند
 * و پایانش (افت [endMs] یا سقف [maxSegMs]) نتیجه‌ی نهایی را به زور می‌گیرد. تطبیق اسم همان WakeMatcher است (سخت‌گیری تغییری نمی‌کند).
 */
class PlaybackWakeGate(
    private val onsetRatio: Double = 1.8,
    private val minAbs: Double = 400.0,
    private val onsetMs: Int = 300,
    private val endMs: Int = 500,
    private val maxSegMs: Int = 3000,
    private val historyFrames: Int = 30,
    private val calFrames: Int = 10,
    private val frameMs: Int = 100
) {
    enum class Event { NONE, ONSET, END }

    private val hist = ArrayDeque<Double>()
    private var loudRun = 0
    private var inSeg = false
    private var segMs = 0
    private var quiet = 0
    private var segThr = 0.0
    val segmenting get() = inSeg

    fun floor(): Double {
        if (hist.isEmpty()) return 0.0
        val s = hist.sorted()
        return s[s.size / 2]
    }

    fun threshold(): Double = maxOf(floor() * onsetRatio, minAbs)

    fun feed(level: Double): Event {
        if (!inSeg) {
            if (hist.size < calFrames) { remember(level); return Event.NONE }
            if (level > threshold()) loudRun += frameMs else { loudRun = 0; remember(level) }
            if (loudRun >= onsetMs) { inSeg = true; segMs = loudRun; quiet = 0; segThr = threshold(); return Event.ONSET }
            return Event.NONE
        }
        segMs += frameMs
        if (level > segThr) quiet = 0 else quiet += frameMs
        if (quiet >= endMs || segMs >= maxSegMs) { inSeg = false; loudRun = 0; return Event.END }
        return Event.NONE
    }

    private fun remember(level: Double) { hist.addLast(level); while (hist.size > historyFrames) hist.removeFirst() }
}
