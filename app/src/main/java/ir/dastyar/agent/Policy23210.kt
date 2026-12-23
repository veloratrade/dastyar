package ir.dastyar.agent

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * ۲.۳۲.۱۰ — قانون‌های کلی با یک نقطه‌ی تصمیم (docs/specs/policy-rules.md §12–§17، تست جدولی Policy23210Test).
 *
 *  §12 [OwnPlaybackListen.decide]  گوش دادن روی آهنگ خود ولورا: صدای نزدیک (حرف کاربر) بالاتر از پژواکِ مورد انتظار ⇒ همان لحظه آهنگ آرام (۱۵ dB)،
 *                                  مرجع AEC با همان بهره؛ بی صدای کاربر ⇒ بلندی کامل. [WakeReopen.needed] میکروفون را فقط وقتی منبع واقعاً عوض می‌شود دوباره باز می‌کند.
 *  §13 [SimRule.choose]            سیم تماس: سیمِ گفته‌شده > سیم آخرِ همین مخاطب > پیش‌فرض گوشی > سیمِ یادگرفته > یک بار پرسیدن. صفحه‌ی انتخاب سیم شکست نیست ([SimChooser]).
 *  §14 [LockedPath.decide]         صفحه‌ی قفل: کار بی‌صفحه و آهنگ آزاد؛ کار روی صفحه/حساس ⇒ یک بار «اول قفل گوشی رو باز کن» و ادامه بعد از باز شدن.
 *  §15 [TaskEnd.decide] + [MessageSlots] هیچ کاری بی‌صدا تمام نمی‌شود؛ گیرنده/متن پیامِ ناقص پیش از باز کردن اپ پرسیده می‌شود.
 *  §16 [OwnerGate.forAction] (در OwnerLock.kt) پذیرش پله‌ای به‌خاطر خطر کار؛ [RiskTier]، [SensitiveBar].
 *  §17 [AdaptRule.decide]          یادگیری صدای صاحب گوشی از نوبت‌های روشن: فقط بردار (نه صدا)، لنگرهای ثبت ثابت، سقف روزانه، محافظ مسمومیت.
 */

// ───────────────────────────────── §12 listening over Velora's own playback

/**
 * حرف کاربر روی آهنگِ پخش‌کننده‌ی خود ولورا. ریشه (لاگ ۲.۳۲.۹ ۲۲:۱۴:۱۳–۲۲:۱۵:۱۵): پژواک آهنگ کنار میکروفون، بعد از AEC هنوز
 * ERLE 3.5–10 dB، هم‌سطح یا بلندتر از صدای عادی صاحب گوشی (−22…−28 dBFS) ⇒ Vosk «no result»؛ فقط با −21 dBFS بیدار شد. آرام کردن
 * پخش تا آن لحظه فقط *بعد از* بیدارباش بود. قانون: آشکارساز صدای نزدیک روی خروجی AEC (نسبت انرژی باند گفتار خروجی به مرجع، نسبت به
 * خط پایه‌ی همان آهنگ) ⇒ آرام کردن پیش‌دستانه‌ی پخش‌کننده‌ی خود ولورا (نه اپ‌های دیگر)، و مرجع AEC با همان بهره (فیلتر معتبر می‌ماند).
 */
object OwnPlaybackListen {
    /** بهره‌ی آرام (−۱۵ dB) */
    const val DUCK_GAIN = 0.18
    /** خروجی AEC بالاتر از صدک ۹۰ ِ نسبت «خروجی/مرجع» همین آهنگ (dB) ⇒ صدای نزدیک. شبیه‌سازی: صدک ۵۰ با ۶ dB ⇒ ۰٫۳۵ آرامِ کاذب در دقیقه */
    const val TRIGGER_DB = 6.0
    const val BASE_PERCENTILE = 90
    /** از [WINDOW] بلوک آخر (۱۶ میلی‌ثانیه‌ای) چند بلوک بالای آستانه (~۶۴ از ۹۶ ms) */
    const val TRIGGER_BLOCKS = 4
    const val WINDOW = 6
    /** آرام ثابت بعد از شروع صدا (اسم + دستور کوتاه؛ بیدارباش خودش آهنگ را مکث می‌کند). وسط آرام دوباره سنجیده نمی‌شود:
     *  بعد از آرام شدن، AEC باید دوباره هم‌گرا شود و نسبت خروجی/مرجع تا آن موقع قابل‌اعتماد نیست (شبیه‌سازی: گیر کردن در حالت آرام). */
    const val DUCK_MS = 4000L
    /** بلوک‌های آهنگ برای یاد گرفتن خط پایه (~۱٫۵ ثانیه) */
    const val LEARN_BLOCKS = 90
    /** کمترین سطح مرجع باند گفتار (RMS) که «آهنگ هست» حساب می‌شود */
    const val MIN_REF_RMS = 120.0

    /** ۲.۳۲.۱۱ §24: بعد از برگشت به بلندی کامل، تا این مدت دوباره آرام نمی‌شود (AEC باید با بلندی کامل دوباره هم‌گرا شود) */
    const val REARM_MS = 1500L
    /** ۲.۳۲.۱۱ §24: ERLE زیر این (AEC چیزی کم نمی‌کند یا اضافه می‌کند) ⇒ نسبت خروجی/مرجع شاهد صدای کاربر نیست */
    const val MIN_ERLE_DB = 0.0

    /** 2.32.28 §117: on the wake listener a duck that runs out its [DUCK_MS] was false (a real name ends the wake capture); after this many,
     *  no more proactive ducks in that capture. Owner 2026-12-23: «own player's music goes up and down in a rhythm» — duck 4 s, full 1.5 s
     *  (REARM), duck again on the music's own transients (same pattern as log 2.32.10 23:46:36–23:46:55). */
    const val FALSE_LATCH = 2

    enum class Reason { NOT_OWN, LEARNING, VOICE, HOLD, RELEASE, IDLE, REARM, AEC_UNTRUSTED, FALSE_LATCH }
    data class In(val ownPlaying: Boolean, val learned: Boolean, val hits: Int, val ducked: Boolean, val duckedForMs: Long,
                  /** ۲.۳۲.۱۱: از آخرین برگشت به بلندی کامل (Long.MAX_VALUE = هرگز) */
                  val sinceReleaseMs: Long = Long.MAX_VALUE,
                  /** ۲.۳۲.۱۱: ERLE همین ضبط (NaN = نامعلوم) */
                  val erleDb: Double = Double.NaN,
                  /** 2.32.28 §117: ducks in this capture that ran out without the capture ending (wake listener only) */
                  val falseDucks: Int = 0)
    data class Out(val gain: Double, val reason: Reason)

    /** تنها نقطه‌ی تصمیم. لاگ ۲.۳۲.۱۰ ۲۳:۴۶:۳۶–۲۳:۴۶:۵۵: آرام/کامل/آرام هر ~۴ ثانیه با ERLE≈−۲ dB (آرامِ پشت‌سرهم ۳ ms بعد از برگشت) */
    fun decide(i: In): Out = when {
        !i.ownPlaying -> Out(1.0, Reason.NOT_OWN)
        i.ducked && i.duckedForMs < DUCK_MS -> Out(DUCK_GAIN, Reason.HOLD)
        i.ducked -> Out(1.0, Reason.RELEASE)
        i.falseDucks >= FALSE_LATCH -> Out(1.0, Reason.FALSE_LATCH)
        !i.learned -> Out(1.0, Reason.LEARNING)
        i.sinceReleaseMs < REARM_MS -> Out(1.0, Reason.REARM)
        i.hits >= TRIGGER_BLOCKS && !i.erleDb.isNaN() && i.erleDb < MIN_ERLE_DB -> Out(1.0, Reason.AEC_UNTRUSTED)
        i.hits >= TRIGGER_BLOCKS -> Out(DUCK_GAIN, Reason.VOICE)
        else -> Out(1.0, Reason.IDLE)
    }

    /** باند گفتار ۳۰۰–۳۴۰۰ هرتز (دو biquad) */
    class Band {
        private val hp = Biquad.highpass(300.0); private val lp = Biquad.lowpass(3400.0)
        fun energy(x: DoubleArray, n: Int = x.size): Double { var s = 0.0; for (k in 0 until n) { val y = lp.step(hp.step(x[k])); s += y * y }; return s / max(1, n) }
    }

    class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
        fun step(x: Double): Double { val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = x; y2 = y1; y1 = y; return y }
        companion object {
            private fun mk(f: Double, hp: Boolean, fs: Double = 16000.0, q: Double = 0.7071): Biquad {
                val w = 2 * Math.PI * f / fs; val c = kotlin.math.cos(w); val al = kotlin.math.sin(w) / (2 * q); val a0 = 1 + al
                return if (hp) Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
                else Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - al) / a0)
            }
            fun highpass(f: Double) = mk(f, true)
            fun lowpass(f: Double) = mk(f, false)
        }
    }

    /**
     * آشکارساز: هر بلوک AEC (خروجی پاک‌شده + مرجع هم‌تراز). x = نسبت انرژی باند گفتار خروجی (هموار ~۳۰ ms) به مرجع (هموار ~۱۰۰ ms،
     * دنباله‌ی اتاق). خط پایه = صدک ۹۰ ِ x در ۳ ثانیه‌ی آهنگِ بی صدای کاربر و با بلندی کامل. صدای نزدیک = x ≥ پایه + [TRIGGER_DB].
     * نسبت است: مستقل از بلندی آهنگ و از ERLE همین گوشی؛ صدک ۹۰ ضربه‌ها و گذارهای آهنگ را جزو «پژواک عادی» می‌گیرد.
     */
    class Detector(private val block: Int = 256) {
        private val bandOut = Band(); private val bandRef = Band()
        private var outS = 0.0; private var refS = 0.0
        private val aOut = exp(-block / 16000.0 / 0.030); private val aRef = exp(-block / 16000.0 / 0.100)
        private val hist = DoubleArray(188); private var hN = 0; private var hPos = 0
        private var base = Double.NaN; private var sinceSort = 0
        private val recent = BooleanArray(WINDOW); private var rPos = 0
        var learnedBlocks = 0; private set
        var lastExcessDb = 0.0; private set
        var lastEo = 0.0; private set
        var lastEr = 0.0; private set
        val learned get() = learnedBlocks >= LEARN_BLOCKS && !base.isNaN()
        val hits get() = recent.count { it }
        fun debug() = "out=${"%.0f".format(sqrt(outS))} ref=${"%.0f".format(sqrt(refS))} base=${"%.1f".format(base)}"

        fun reset() { hN = 0; hPos = 0; base = Double.NaN; learnedBlocks = 0; recent.fill(false); outS = 0.0; refS = 0.0 }

        /** یک بلوک؛ [ducked]: پخش همین حالا آرام است (نه یادگیری، نه تشخیص). true = این بلوک صدای نزدیک دارد */
        fun feed(out: DoubleArray, ref: DoubleArray, ducked: Boolean = false): Boolean {
            val eo = bandOut.energy(out, block); val er = bandRef.energy(ref, block)
            lastEo = eo; lastEr = er
            outS = aOut * outS + (1 - aOut) * eo
            refS = aRef * refS + (1 - aRef) * er
            var voice = false
            if (!ducked && sqrt(refS) >= MIN_REF_RMS) {
                val x = 10 * log10((outS + 1.0) / (refS + 1.0))
                lastExcessDb = if (base.isNaN()) 0.0 else x - base
                voice = learned && lastExcessDb >= TRIGGER_DB
                if (!voice) {
                    hist[hPos] = x; hPos = (hPos + 1) % hist.size; if (hN < hist.size) hN++
                    learnedBlocks++
                    if (++sinceSort >= 8 || base.isNaN()) { sinceSort = 0; val s = hist.copyOf(hN); s.sort(); base = s[minOf(hN - 1, hN * BASE_PERCENTILE / 100)] }
                }
            } else lastExcessDb = 0.0
            recent[rPos] = voice; rPos = (rPos + 1) % WINDOW
            if (ducked) recent.fill(false)
            return voice
        }
    }

    /** وضعیت آرام/کامل یک ضبط (زمان با ساعت تزریقی) — [decide] را صدا می‌زند */
    class Controller(private val countsFalse: Boolean = false, private val clock: () -> Long = System::currentTimeMillis) {
        var falseDucks = 0; private set
        val det = Detector()
        var ducked = false; private set
        private var duckedAt = 0L
        var lastReason = Reason.IDLE; private set
        /** بهره‌ی تازه، یا null اگر عوض نشد */
        private var releasedAt = Long.MIN_VALUE
        fun onBlock(out: DoubleArray, ref: DoubleArray, ownPlaying: Boolean, erleDb: Double = Double.NaN): Double? {
            val now = clock()
            det.feed(out, ref, ducked)
            val since = if (releasedAt == Long.MIN_VALUE) Long.MAX_VALUE else now - releasedAt
            val o = decide(In(ownPlaying, det.learned, det.hits, ducked, if (ducked) now - duckedAt else 0L, since, erleDb, falseDucks))
            if (o.reason == Reason.RELEASE && countsFalse) falseDucks++
            lastReason = o.reason
            val want = o.gain < 1.0
            if (want == ducked) return null
            ducked = want; if (want) duckedAt = now else releasedAt = now
            return o.gain
        }
    }
}

/** ۲.۳۲.۱۰ §12: باز کردن دوباره‌ی میکروفون بیدارباش وقتی پخش‌کننده‌ی ولورا شروع/تمام شد — فقط اگر منبع یا جلوه‌ها واقعاً عوض می‌شوند. */
object WakeReopen {
    /** لاگ ۲.۳۲.۹ ۲۲:۱۴:۱۲→۲۲:۱۴:۱۳: همان VOICE_RECOGNITION دوباره باز شد (~۱ ثانیه کر، AEC از نو) */
    fun needed(currentSource: Int, wantFirstSource: Int, currentEffects: Boolean, wantEffects: Boolean, capturing: Boolean): Boolean =
        !capturing && (currentSource != wantFirstSource || currentEffects != wantEffects)
}

// ───────────────────────────────── §13 SIM choice for calls

object SimRule {
    enum class Source { NAMED, CONTACT_LAST, SYSTEM_DEFAULT, REMEMBERED, SINGLE, ASK, NO_PHONE_STATE, NAMED_NOT_FOUND }
    data class In(
        val sims: List<SimChoice.Sim>?,        // null = بی اجازه‌ی «وضعیت تلفن»
        val named: SimChoice.Ref?,              // سیمِ گفته‌شده در همین درخواست
        val contactLast: SimChoice.Sim?,        // سیم آخرِ همین مخاطب (حافظه‌ی ولورا)
        val systemDefault: SimChoice.Sim?,      // پیش‌فرض تماس گوشی (TelecomManager)
        val remembered: SimChoice.Sim?          // جواب «با کدوم سیم؟» که ولورا به خاطر سپرد
    )
    data class Out(val sim: SimChoice.Sim?, val source: Source)

    /** تنها نقطه‌ی تصمیم */
    fun choose(i: In): Out {
        val sims = i.sims ?: return Out(null, Source.NO_PHONE_STATE)
        if (i.named != null) return SimChoice.resolve(i.named, sims)?.let { Out(it, Source.NAMED) } ?: Out(null, Source.NAMED_NOT_FOUND)
        if (sims.size == 1) return Out(sims[0], Source.SINGLE)
        if (sims.isEmpty()) return Out(null, Source.SINGLE)
        fun live(s: SimChoice.Sim?) = s?.let { x -> sims.firstOrNull { it.accountId == x.accountId && it.accountComponent == x.accountComponent } }
        live(i.contactLast)?.let { return Out(it, Source.CONTACT_LAST) }
        live(i.systemDefault)?.let { return Out(it, Source.SYSTEM_DEFAULT) }
        live(i.remembered)?.let { return Out(it, Source.REMEMBERED) }
        return Out(null, Source.ASK)
    }

    /** «با کدوم سیم‌کارت؟ یک (ایرانسل) یا دو (همراه اول)» */
    fun question(sims: List<SimChoice.Sim>): Pair<String, String> {
        fun p(s: SimChoice.Sim) = "${FaDigits.toFa(s.slot)}${if (s.carrier.isNotBlank()) " (${s.carrier})" else ""}"
        fun sp(s: SimChoice.Sim) = "${LocalFacts.words(s.slot)}${if (s.carrier.isNotBlank()) "، ${s.carrier}" else ""}"
        return "با کدوم سیم‌کارت؟ ${sims.joinToString(" یا ") { p(it) }}" to "با کُدوم سیم‌کارت؟ ${sims.joinToString(" یا ") { sp(it) }}"
    }

    /** حافظه‌ی «سیم آخر هر مخاطب»: کلید = ۱۰ رقم آخر شماره؛ مقدار = encode سیم. فقط در تنظیمات اپ (نه لاگ). */
    fun contactKey(number: String): String = number.filter { it.isDigit() }.takeLast(10)
    fun putContact(map: String, number: String, sim: SimChoice.Sim, max: Int = 200): String {
        val o = try { org.json.JSONObject(map.ifBlank { "{}" }) } catch (_: Exception) { org.json.JSONObject() }
        val k = contactKey(number); if (k.length < 5) return map
        o.remove(k); o.put(k, SimChoice.encode(sim))
        while (o.length() > max) { val first = o.keys().next(); o.remove(first) }
        return o.toString()
    }
    fun getContact(map: String, number: String, sims: List<SimChoice.Sim>): SimChoice.Sim? {
        val o = try { org.json.JSONObject(map.ifBlank { "{}" }) } catch (_: Exception) { return null }
        val v = o.optString(contactKey(number)).ifBlank { return null }
        return SimChoice.findSaved(v, sims)
    }
}

/** گفتار محاوره‌ای سیم داخل درخواست: «با سیم ۲»، «از خط ایرانسلم»، «با همراهم»، «با سیم‌کارت دومی»، «رو MTN». */
object SimPhrase {
    private val carrierStems = listOf("ایرانسل", "همراه", "رایتل", "شاتل")
    private val possessive = listOf("مونه", "مون", "مه", "مو", "م", "ه")
    private fun prep(t: String): String = FaDigits.toLatin(t).replace('\u200c', ' ').replace("سیمکارت", "سیم کارت").lowercase()
        .split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
            when {
                w == "mtn" -> "ایرانسل"
                w == "mci" -> "همراه اول"
                w == "سیمم" || w == "خطم" -> w.dropLast(1)
                else -> carrierStems.firstOrNull { c -> w.startsWith(c) && w.length > c.length && w.removePrefix(c) in possessive }
                    ?.let { c -> if (c == "همراه") "همراه اول" else c } ?: w
            }
        }.replace("همراه اول اول", "همراه اول")

    fun extract(text: String, carriers: List<String> = SimChoice.KNOWN_CARRIERS): Pair<String, SimChoice.Ref>? =
        SimChoice.extract(prep(text), carriers)

    fun answer(text: String, carriers: List<String> = emptyList()): SimChoice.Ref? = SimChoice.parseAnswer(prep(text), carriers)
}

/** صفحه‌ی انتخاب سیم شماره‌گیر (اگر با وجود EXTRA_PHONE_ACCOUNT_HANDLE باز شد): کدام گزینه را لمس کنیم؟ */
object SimChooser {
    private val simWord = Regex("(?i)(sim|سیم|اسلات|slot|خط)\\s*(?:کارت)?\\s*([12۱۲])")
    /** [labels] متن گزینه‌های قابل لمس صفحه؛ اندیس گزینه یا null */
    fun pick(labels: List<String>, sim: SimChoice.Sim): Int? {
        val want = SimChoice.canonCarrier(sim.carrier)
        val norm = labels.map { FaText.norm(it).lowercase() }
        if (sim.carrier.isNotBlank()) norm.indexOfFirst { l -> l.isNotBlank() && (SimChoice.canonCarrier(l) == want || (want.length >= 3 && l.contains(want))) }.takeIf { it >= 0 }?.let { idx ->
            // اپراتور تکراری (هر دو سیم ایرانسل): به شماره‌ی شکاف برگرد
            if (norm.count { l -> SimChoice.canonCarrier(l) == want || (want.length >= 3 && l.contains(want)) } == 1) return idx
        }
        val slotIdx = norm.indexOfFirst { l -> simWord.find(l)?.groupValues?.get(2)?.let { FaDigits.toLatin(it).toIntOrNull() } == sim.slot }
        return slotIdx.takeIf { it >= 0 }
    }
    /** صفحه‌ی جلو صفحه‌ی انتخاب سیم است؟ (دو گزینه‌ی سیم یا دو اپراتور شناخته‌شده) */
    fun looksLikeChooser(labels: List<String>, sims: List<SimChoice.Sim>): Boolean {
        val norm = labels.map { FaText.norm(it).lowercase() }
        val slots = norm.mapNotNull { simWord.find(it)?.groupValues?.get(2) }.map { FaDigits.toLatin(it) }.toSet()
        if (slots.size >= 2) return true
        val cs = sims.map { SimChoice.canonCarrier(it.carrier) }.filter { it.length >= 3 }.toSet()
        return cs.size >= 2 && cs.all { c -> norm.any { it.contains(c) || SimChoice.canonCarrier(it) == c } }
    }
}

// ───────────────────────────────── §14 locked screen path

object LockedPath {
    enum class Need { NONE, MEDIA, SCREEN, SENSITIVE }
    enum class D { RUN, ASK_UNLOCK, REFUSE }
    const val UNLOCK_TEXT = "اول قفل گوشی رو باز کن."
    const val UNLOCK_SPOKEN = "اوّل قفلِ گوشی رو باز کن."
    const val REFUSE_TEXT = "باشه؛ هر وقت قفل رو باز کردی دوباره بگو."

    /** تنها نقطه‌ی تصمیم. [askedThisTurn]: همین نوبت یک بار «اول قفل…» گفته شد و باز نشد */
    fun decide(need: Need, locked: Boolean, askedThisTurn: Boolean): D = when {
        !locked -> D.RUN
        need == Need.NONE || need == Need.MEDIA -> D.RUN
        askedThisTurn -> D.REFUSE
        else -> D.ASK_UNLOCK
    }
}

// ───────────────────────────────── §15 a task never ends silently; message slots before the app

object TaskEnd {
    enum class State { REPLIED, ASKED, USER_STOPPED, ENDED_SILENT, FAILED_SILENT }
    data class Line(val text: String, val spoken: String)

    /** کار تمام شد؛ اگر نه جواب داده شد و نه سؤال و نه کاربر خودش قطع کرد ⇒ یک خط صادقانه */
    fun decide(state: State, lastTool: String?, appLabel: String?): Line? = when (state) {
        State.REPLIED, State.ASKED, State.USER_STOPPED -> null
        State.ENDED_SILENT, State.FAILED_SILENT -> when {
            lastTool == "open_app" && !appLabel.isNullOrBlank() -> Line("$appLabel رو باز کردم ولی کار تموم نشد؛ دوباره بگو چی کار کنم.", "$appLabel رو باز کردم وَلی کار تَموم نَشُد؛ دوباره بِگو چی کار کُنَم.")
            lastTool != null && lastTool in setOf("type_text", "tap", "tap_xy", "scroll", "swipe", "long_press", "pinch", "set_value") -> Line("کار نیمه‌کاره موند؛ انجامش ندادم.", "کار نیمه‌کاره موند؛ اَنجامِش نَدادَم.")
            else -> Line("نتونستم انجامش بدم؛ یه بار دیگه بگو.", "نَتونِستَم اَنجامِش بِدَم؛ یه بار دیگه بِگو.")
        }
    }
}

object MessageSlots {
    data class Slots(val app: String, val recipient: String?, val text: String?)
    private val apps = linkedMapOf("تلگرام" to "تلگرام", "telegram" to "تلگرام", "واتساپ" to "واتساپ", "واتس اپ" to "واتساپ", "whatsapp" to "واتساپ",
        "ایتا" to "ایتا", "بله" to "بله", "روبیکا" to "روبیکا", "اس ام اس" to "پیامک", "پیامک" to "پیامک", "sms" to "پیامک")
    private val msgVerb = Regex("(پیام|پیغام|مسیج|مسج|پی ?ام)\\s*(بده|بدی|بدید|بفرست|بفرستی|بزن|بنویس|بذار)|(بنویس|بگو|بفرست)\\b")
    private val toWho = Regex("(?:^|\\s)(?:به|برای|واسه)\\s+([^\\s،,]+(?:\\s+(?:جان|خانم|آقا|جون))?)")
    private val textMark = Regex("(?:\\sکه\\s|\\sبگو\\s|\\sبنویس\\s|\\sبگو:|\\sبنویس:|[«\"])(.+)$")

    /**
     * ۲.۳۲.۱۰ (بازبینی): اسم اپی که کلمه‌ی روزمره هم هست («بله») فقط بعد از «تو/توی/در/با» اسم اپ است؛ «بله، به علی پیام بده…» = «آره».
     * قانون کلی برای همه‌ی اسم‌های دوپهلو، نه استثنای یک جمله.
     */
    val EVERYDAY_WORD_APPS = setOf("بله")
    private fun appRe(k: String): Regex =
        if (k in EVERYDAY_WORD_APPS) Regex("(?:^|\\s)(?:تو|توی|در|با)\\s+$k(?=[\\s،,.!؟?]|$)")
        else Regex("(?:^|\\s|تو\\s|توی\\s|در\\s|با\\s)$k(?:\\s|$)")

    /** فقط درخواستِ پیام در یک پیام‌رسان؛ وگرنه null */
    fun parse(request: String): Slots? {
        val t = " " + FaText.norm(request).lowercase().replace('ي', 'ی').replace('ك', 'ک') + " "
        val app = apps.entries.firstOrNull { (k, _) -> appRe(k).containsMatchIn(t) }?.value ?: return null
        if (!msgVerb.containsMatchIn(t)) return null
        val stripped = t.replace(Regex("(?:تو|توی|در|با)\\s+${Regex.escape(app)}"), " ")
        var who = toWho.find(stripped)?.groupValues?.get(1)?.trim()
        if (who != null && who in setOf("من", "خودم", "کی", "چی", "اون", "این")) who = if (who == "من" || who == "خودم") who else null
        val txt = textMark.find(stripped)?.groupValues?.get(1)?.trim()?.trim('»', '"', '«')?.takeIf { it.split(' ').count { w -> w.isNotBlank() } >= 1 && !msgVerb.matches(it) }
        val textClean = txt?.takeUnless { it.matches(Regex("(پیام|پیغام)?\\s*(بده|بفرست|بزن)\\s*")) }
        return Slots(app, who?.takeIf { it.isNotBlank() }, textClean?.takeIf { it.isNotBlank() })
    }

    enum class Ask { NONE, RECIPIENT, TEXT }
    fun missing(s: Slots): Ask = when { s.recipient == null -> Ask.RECIPIENT; s.text == null -> Ask.TEXT; else -> Ask.NONE }

    fun question(s: Slots, a: Ask): Pair<String, String> = when (a) {
        Ask.RECIPIENT -> "تو ${s.app} به کی بفرستم؟" to "تو ${s.app} بِه کی بِفرِستَم؟"
        Ask.TEXT -> "به ${s.recipient} چی بنویسم؟" to "بِه ${s.recipient} چی بِنِویسَم؟"
        Ask.NONE -> "" to ""
    }

    /** جواب کاربر + درخواست ناقص ⇒ درخواست کامل */
    fun complete(s: Slots, a: Ask, answer: String): String {
        val ans = answer.trim()
        return when (a) {
            Ask.RECIPIENT -> if (s.text != null) "تو ${s.app} به $ans پیام بده که ${s.text}" else "تو ${s.app} به $ans پیام بده"
            Ask.TEXT -> "تو ${s.app} به ${s.recipient} پیام بده که $ans"
            Ask.NONE -> ans
        }
    }
}

// ───────────────────────────────── §16 risk-tiered acceptance

object RiskTier {
    enum class T { LOW, SENSITIVE }
    private val sensitiveTools = setOf("place_call", "smart_call", "send_message", "share_file", "remember", "forget", "read_page", "schedule_task", "edit_task", "cancel_task")

    /** خطر ابزار: تماس، فرستادن پیام/فایل، حافظه/اطلاعات خصوصی، خواندن صفحه/پیام‌ها، کارهای زمان‌دار، تنظیمات، و هر لمسی با risk */
    fun of(tool: String, risk: String = "", openAppTarget: String = ""): T = when {
        tool in sensitiveTools -> T.SENSITIVE
        (tool == "tap" || tool == "tap_xy" || tool == "type_text") && risk.isNotBlank() && risk != "none" -> T.SENSITIVE
        tool == "open_app" && Regex("(?i)(تنظیمات|settings|پیام|messages|تلگرام|telegram|واتس|whatsapp|گالری|gallery|بانک|bank)").containsMatchIn(openAppTarget) -> T.SENSITIVE
        else -> T.LOW
    }
}

/**
 * مرز پذیرش کار حساس، برای هر صاحب گوشی از امتیازهای واقعی تأییدشده‌ی خودش (نه LOO ثبت که در لاگ‌ها 0.85 در برابر 0.45–0.82 واقعی است):
 * clamp(میانگین − K·انحراف، [FLOOR], [CEIL]). کف 0.55 = بالای دنباله‌ی صدای دیگر (CAM++ روی LibriSpeech: 0.15–0.21 ± 0.10–0.11 ⇒ +3σ ≈ 0.48–0.54).
 */
object SensitiveBar {
    const val FLOOR = 0.55
    const val CEIL = 0.65
    const val K = 1.0
    const val MIN_HISTORY = 10
    /**
     * ۲.۳۲.۱۰ (تنظیم): شواهد ترکیبی = امتیازِ میانگینِ بردارهای دو صدای صاحب گوشی (دستور + نوبت دوم، یا نوبتِ تأییدشده‌ی قبلی همین
     * گفت‌وگو + این نوبت). میانگین دو بردار نویز را کم می‌کند و امتیاز صدای شبیه را هم بالا می‌برد، پس مرزش [COMBINED_MARGIN] بالاتر است.
     * شبیه‌سازی (docs/specs/evidence/sim-2.32.10-sensitive-tier.txt، مرز ۰٫۵۵): ردِ کاذب صاحب گوشی ۲۱٪ تک‌نوبت → ۶٪ بعد از یک «یه بار دیگه بگو»
     * (با پیوستگی ۴٫۴٪، سؤال ۱٫۸٪)؛ پذیرش صدای شبیه ۲٫۴٪ (همان تک‌نوبت؛ قانون قبلی ۳٫۲٪)؛ صدای ناآشنا ۰.
     */
    const val COMBINED_MARGIN = 0.08

    /** §16/§17 فقط برای موتور CAM++ (عددهای این‌جا روی توزیع CAM++ سنجیده شده‌اند؛ Vosk x-vector توزیع دیگری دارد ⇒ رفتار ۲.۳۲.۹) */
    fun applies(engine: String): Boolean = engine == SpkEngines.CAMPP

    fun bar(history: List<Double>, accept: Double): Double {
        val h = history.filter { !it.isNaN() }
        val lo = max(FLOOR, accept + 0.10)
        if (h.size < MIN_HISTORY) return lo
        val m = h.average(); val sd = sqrt(h.sumOf { (it - m) * (it - m) } / h.size)
        return (m - K * sd).coerceIn(lo, max(lo, CEIL))
    }
}

// ───────────────────────────────── §17 adaptive enrolment (embeddings only)

object AdaptRule {
    const val POOL = 12
    const val PER_DAY = 6
    const val MIN_FRAMES = 120
    /** فاصله از مرز کار حساس */
    const val OVER_BAR = 0.05
    /** نمونه‌ی تازه باید با لنگرهای ثبت (نه خوشه‌ی تطبیقی) هم‌خوان باشد */
    const val ANCHOR_MIN = 0.55
    const val MIN_SNR_DB = 12.0

    enum class D { ADD, ADD_REPLACE_OLDEST, ADD_REPLACE_WEAKEST, SKIP }
    data class In(val score: Double, val anchorScore: Double, val frames: Int, val clean: Boolean, val snrDb: Double, val sessionVerified: Boolean,
                  val wakeOrSessionContinuity: Boolean, val guest: Boolean, val unlocked: Boolean, val today: Int, val poolSize: Int,
                  val weakestAnchorInPool: Double, val bar: Double)
    data class Out(val d: D, val why: String)

    /** تنها نقطه‌ی تصمیم */
    fun decide(i: In): Out = when {
        i.guest -> Out(D.SKIP, "guest")
        !i.clean -> Out(D.SKIP, "not clean (own playback/overlap)")
        i.snrDb < MIN_SNR_DB -> Out(D.SKIP, "snr ${"%.1f".format(java.util.Locale.US, i.snrDb)} < $MIN_SNR_DB")
        i.frames < MIN_FRAMES -> Out(D.SKIP, "frames ${i.frames} < $MIN_FRAMES")
        !i.wakeOrSessionContinuity -> Out(D.SKIP, "no verified continuity")
        i.score.isNaN() || i.score < i.bar + OVER_BAR -> Out(D.SKIP, "score ${"%.2f".format(java.util.Locale.US, i.score)} < bar+${OVER_BAR}")
        i.anchorScore.isNaN() || i.anchorScore < max(ANCHOR_MIN, i.bar) -> Out(D.SKIP, "anchors disagree ${"%.2f".format(java.util.Locale.US, i.anchorScore)}")
        i.today >= PER_DAY -> Out(D.SKIP, "daily limit $PER_DAY")
        i.poolSize < POOL -> Out(D.ADD, "add")
        i.weakestAnchorInPool < i.anchorScore -> Out(D.ADD_REPLACE_WEAKEST, "replace weakest")
        else -> Out(D.ADD_REPLACE_OLDEST, "replace oldest")
    }

    /** ۲.۳۲.۱۰ (بازبینی b): نمایه فقط وقتی نوشته می‌شود که نمونه‌ای اضافه/جایگزین یا کنار رفت */
    fun changed(d: D, pruned: Boolean): Boolean = d != D.SKIP || pruned

    /** نمونه‌های تطبیقیِ موجود که با لنگرها هم‌خوان نیستند (مثلاً از ۲.۳۲.۹ با مرز پایین‌تر) کنار می‌روند */
    fun prune(adapted: List<FloatArray>, anchors: List<FloatArray>, min: Double = ANCHOR_MIN): List<FloatArray> =
        adapted.filter { SpeakerVerify.fused(it, anchors) >= min }

    fun apply(adapted: List<FloatArray>, anchors: List<FloatArray>, v: FloatArray, d: D): List<FloatArray> = when (d) {
        D.SKIP -> adapted
        D.ADD -> adapted + v
        D.ADD_REPLACE_OLDEST -> adapted.drop(1) + v
        D.ADD_REPLACE_WEAKEST -> { val w = adapted.indices.minByOrNull { SpeakerVerify.fused(adapted[it], anchors) } ?: 0; adapted.filterIndexed { k, _ -> k != w } + v }
    }
}

/** ۲.۳۲.۱۰ §17: SNR ساده‌ی یک ضبط: صدک ۹۰ به صدک ۱۰ انرژی قاب‌های ۲۰ میلی‌ثانیه‌ای (dB) */
object ClipSnr {
    fun db(s: ShortArray, frame: Int = 320): Double {
        if (s.size < frame * 10) return Double.NaN
        val e = ArrayList<Double>()
        var i = 0
        while (i + frame <= s.size) { var a = 0.0; for (k in i until i + frame) a += s[k].toDouble() * s[k]; e.add(a / frame + 1.0); i += frame }
        e.sort()
        return 10 * log10(e[(e.size * 9) / 10] / e[e.size / 10])
    }
}

/** ۲.۳۲.۱۰ (تنظیم): میانگین بردارهای صدا (هر کدام یکه‌شده) — «شواهد ترکیبی» دو صدای یک نفر */
object VoiceCombine {
    fun mean(vs: List<FloatArray?>): FloatArray? {
        val xs = vs.filterNotNull().filter { it.isNotEmpty() }
        if (xs.size < 2 || xs.any { it.size != xs[0].size }) return null
        val out = DoubleArray(xs[0].size)
        for (v in xs) { var n = 0.0; for (e in v) n += e.toDouble() * e; n = sqrt(n); if (n <= 0) return null; for (k in v.indices) out[k] += v[k] / n }
        var n = 0.0; for (e in out) n += e * e; n = sqrt(n); if (n <= 0) return null
        return FloatArray(out.size) { (out[it] / n).toFloat() }
    }
}

/**
 * ۲.۳۲.۱۰ §12 (بازبینی e): بیدارباش ضعیف از «شکل اول‌پوشیده‌ی اسم» روی آهنگ خود ولورا ([WakeMatcher.spotPlayback]) همیشه به سنجش ابری اسم
 * می‌رسد: نه پیش از آن رد می‌شود (بافر روی آهنگ هرگز «صدای دیگر» نیست) و نه قاعده‌ی «وسط موزیک مرحله‌ی ۲ را نادیده بگیر» شاملش می‌شود.
 * تنها نقطه‌ی تصمیم بعد از رونویسی ابری: [decide].
 */
object VariantWake {
    enum class D { NAME, VARIANT_BOTH, NOT_HEARD }

    /** [n] کلمه‌ی اول (به شمارش [WakeMatcher.tokens]) از متن اصلی برداشته می‌شود؛ بقیه همان‌طور که نوشته شده */
    private fun dropWords(text: String, n: Int): String {
        val words = text.trim().split(Regex("\\s+")); var seen = 0; var k = 0
        while (k < words.size && seen < n) { seen += WakeMatcher.tokens(words[k]).size; k++ }
        return words.drop(k).joinToString(" ").trimStart('،', ',', ' ')
    }

    /** قاعده‌ی «موزیک ⇒ مرحله‌ی ۲ پذیرفته» فقط برای بیدارباش مطمئن روی آهنگ؛ بیدارباش ضعیف مثل بی‌موزیک سنجیده می‌شود */
    fun musicRule(music: Boolean, variant: Boolean): Boolean = music && !variant

    /**
     * [transcript] رونویسی ابری نوبت بیدارباش. اسم در متن ⇒ [D.NAME]. اسم نیست ولی یک تا سه کلمه‌ی اولِ متن خودشان شکل اول‌پوشیده‌ی اسم‌اند
     * و بعدش حرفی هست ⇒ [D.VARIANT_BOTH] (دو تشخیص‌گر مستقل اول جمله شکلی از اسم شنیدند). وگرنه [D.NOT_HEARD] (مسیر عادیِ رد مرحله‌ی ۲).
     */
    fun decide(transcript: String, phrase: String): Pair<D, String> {
        if (WakeMatcher.verifyReason(transcript, phrase) == null) return D.NAME to transcript
        val t = WakeMatcher.tokens(transcript)
        for (j in 0 until minOf(3, t.size)) {
            val head = t.subList(0, j + 1).joinToString("")
            if (WakeMatcher.playbackVariant(head, phrase) && t.size > j + 1) return D.VARIANT_BOTH to dropWords(transcript, j + 1)
        }
        return D.NOT_HEARD to transcript
    }
}
