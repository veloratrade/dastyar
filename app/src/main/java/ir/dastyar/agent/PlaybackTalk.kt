package ir.dastyar.agent

/**
 * صحبت با ولورا وسط پخش موزیک (منطق خالص، با تست واحد).
 *
 * ریشه‌ی «وقتی موزیک پخش می‌کنه دیگه نمی‌شه بهش گفت بعدی»:
 *  - حالت صدای IN_COMMUNICATION که خود ضبط ولورا (VOICE_COMMUNICATION + AEC) هم‌زمان با پخش می‌سازد «تماس» حساب می‌شد
 *    (به‌خصوص در جابه‌جایی میکروفون از بیدارباش به گفت‌وگو و وقتی پخش دیرتر از ۲٫۵ ثانیه بعد از شروع ضبط شروع می‌شد)؛
 *    بیدارباش و گفت‌وگو بی‌صدا رد می‌شدند ([AudioModePolicy.attributeChange]، [PlaybackUsage]).
 *  - بعد از شروع پخش، گفت‌وگو بی‌درنگ بسته می‌شد ([FollowUpPolicy]).
 *  - «بعدی/قطع کن» به پخش‌کننده‌ی داخلیِ مکث‌شده می‌رفت حتی وقتی اپ دیگری پخش می‌کرد ([MediaRoute]).
 */

/** نوع پخش‌های فعال گوشی از روی usage آن‌ها (AudioAttributes.USAGE_*). */
object PlaybackUsage {
    const val UNKNOWN = 0
    const val MEDIA = 1
    const val VOICE_COMMUNICATION = 2
    const val VOICE_COMMUNICATION_SIGNALLING = 3
    const val GAME = 14

    /** صدای تماس اینترنتی/تلفنی (صدای طرف مقابل یا بوق انتظار): نشانه‌ی واقعی تماس */
    fun voiceCall(usages: Collection<Int>): Boolean = usages.any { it == VOICE_COMMUNICATION || it == VOICE_COMMUNICATION_SIGNALLING }

    /** موزیک/ویدیو/بازی: هرگز به‌تنهایی تماس نیست */
    fun media(usages: Collection<Int>): Boolean = usages.any { it == MEDIA || it == GAME || it == UNKNOWN }
}

/** منبع ضبط میکروفون به ترتیب ترجیح (MediaRecorder.AudioSource.*). */
object MicPolicy {
    const val MIC = 1
    const val VOICE_RECOGNITION = 6
    const val VOICE_COMMUNICATION = 7

    /**
     * نوبت گفت‌وگو. پخش‌کننده‌ی ولورا موقع گوش دادن «مکث» است (یا AEC خود ولورا مرجعش را دارد)، پس VOICE_RECOGNITION اول
     * (صدای تمیز و خطی برای رونویسی و برای AEC خودمان). فقط وقتی اپ دیگری هنوز شنیده می‌شود (فوکوس را نادیده گرفت یا فقط آرام شد)
     * VOICE_COMMUNICATION اول است (AEC سخت‌افزاری، اگر برای موزیک مرجع داشته باشد). بقیه پشتیبان‌اند (میکروفون مرده/باز نشد).
     */
    fun forTurn(otherAudible: Boolean): List<Int> =
        ordered(if (otherAudible) listOf(VOICE_COMMUNICATION, VOICE_RECOGNITION, MIC) else listOf(VOICE_RECOGNITION, MIC, VOICE_COMMUNICATION))

    /** سازگاری: playback = اپ دیگری شنیده می‌شود */
    fun sources(playback: Boolean): List<Int> = forTurn(playback)

    /**
     * حلقه‌ی بیدارباش. وقتی پخش‌کننده‌ی ولورا پخش می‌کند، AEC خودمان با مرجع دقیق کار می‌کند و به سیگنال خطی (بدون AGC/NS
     * سخت‌افزاری) نیاز دارد → VOICE_RECOGNITION. وگرنه VOICE_COMMUNICATION (موزیک اپ‌های دیگر هر لحظه ممکن است شروع شود).
     */
    fun wakeSources(ownAec: Boolean = false): List<Int> =
        ordered(if (ownAec) listOf(VOICE_RECOGNITION, MIC, VOICE_COMMUNICATION) else listOf(VOICE_COMMUNICATION, VOICE_RECOGNITION, MIC))

    private val dead = LinkedHashSet<Int>()
    /** منبعی که روی این گوشی فقط صفر داد ته صف می‌رود (تا منبع سالمی پیدا شود) */
    @Synchronized fun markDead(src: Int) { dead.add(src) }
    @Synchronized fun markWorking(src: Int) { dead.remove(src) }
    @Synchronized fun ordered(list: List<Int>): List<Int> = list.filter { it !in dead } + list.filter { it in dead }
    @Synchronized fun resetMemory() = dead.clear()

    fun name(src: Int): String = when (src) { VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"; VOICE_RECOGNITION -> "VOICE_RECOGNITION"; MIC -> "MIC"; else -> "src$src" }
}

/**
 * پخش هنگام گوش دادن به دستور (منطق خالص، با تست):
 *  - پخش‌کننده‌ی خود ولورا → «مکث کامل» (نه آرام کردن): صدای آهنگ از بلندگو کنار میکروفون، حتی ۲۰٪، حرف کاربر را می‌پوشاند
 *    و آستانه‌ی تشخیص صحبت را بالا می‌برد (ریشه‌ی «اورب هست ولی دستور شنیده نمی‌شود» در ۲.۲۲).
 *  - اپ‌های دیگر → فوکوس موقت که آن‌ها را مکث می‌کند (GAIN_TRANSIENT)؛ اگر نشد، آرام کردن (MAY_DUCK).
 *  - پایان: پخش‌کننده‌ی خودمان ادامه می‌دهد مگر این‌که خود دستور پخش را عوض کرده باشد (مکث/توقف/آهنگ دیگر، [AssistantHold])؛
 *    اپ‌های دیگر با آزاد شدن فوکوس برمی‌گردند.
 */
class ListenHold {
    enum class State { IDLE, OWN_PAUSED, OTHER_PAUSED, OTHER_DUCKED }
    /** ترتیب آزاد کردن نسبت به فرمان پخش */
    enum class Order { KEEP, RELEASE_FIRST, RELEASE_AFTER }

    var state = State.IDLE
        private set

    /**
     * شروع گوش دادن. [ownHeld] یعنی پخش‌کننده‌ی ولورا همین الان (لحظه‌ی بیدارباش) مکث شده است.
     * [pauseOwn]، [pauseOther] و [duckOther] درخواست واقعی را انجام می‌دهند و true یعنی پذیرفته شد.
     */
    fun onListen(ownPlaying: Boolean, ownHeld: Boolean, otherPlaying: Boolean,
                 pauseOwn: () -> Boolean, pauseOther: () -> Boolean, duckOther: () -> Boolean): State {
        if (state != State.IDLE) return state
        state = when {
            ownHeld -> State.OWN_PAUSED
            ownPlaying && pauseOwn() -> State.OWN_PAUSED
            otherPlaying && pauseOther() -> State.OTHER_PAUSED
            otherPlaying && duckOther() -> State.OTHER_DUCKED
            else -> State.IDLE
        }
        return state
    }

    /**
     * فرمان سریع پخش وسط گوش دادن. صدا زیاد/کم → نگه داشته می‌ماند.
     * پخش‌کننده‌ی خودمان: خود فرمان (بعدی/مکث/پخش) وضعیت پخش را تعیین می‌کند، بعد آزاد کردن (که دیگر ادامه نمی‌دهد).
     * اپ دیگر: مکث → اول مکث، بعد آزاد کردن؛ بعدی/قبلی/پخش → اول آزاد کردن تا با صدای کامل ادامه دهد.
     */
    fun beforeCommand(cmd: MediaCommands.Cmd): Order {
        if (state == State.IDLE) return Order.KEEP
        if (cmd == MediaCommands.Cmd.VOLUME_UP || cmd == MediaCommands.Cmd.VOLUME_DOWN) return Order.KEEP
        if (state == State.OWN_PAUSED) return Order.RELEASE_AFTER
        return if (cmd == MediaCommands.Cmd.PAUSE) Order.RELEASE_AFTER else Order.RELEASE_FIRST
    }

    /** پایان گفت‌وگو: وضعیتی که باید برگردانده شود (IDLE = کاری نیست). */
    fun onRelease(): State {
        val s = state
        state = State.IDLE
        return s
    }
}

/**
 * مکث پخش‌کننده‌ی ولورا «به‌خاطر گوش دادن» (منطق خالص، با تست). فقط همین مکث در پایان ادامه داده می‌شود؛
 * هر فرمان صریح پخش در این فاصله (مکث، توقف، بعدی، قبلی، پخش، آهنگ تازه) آن را لغو می‌کند.
 */
class AssistantHold {
    var held = false
        private set

    /** true یعنی همین الان باید مکث شود */
    fun hold(playing: Boolean): Boolean {
        if (!playing || held) return false
        held = true
        return true
    }

    /** فرمان صریح پخش (کاربر یا دستور): دیگر خودکار ادامه نده */
    fun userAction() { held = false }

    /** پایان گوش دادن: true یعنی باید ادامه‌ی پخش داده شود */
    fun release(): Boolean {
        val r = held
        held = false
        return r
    }
}

/**
 * میکروفونِ مرده: بعد از شروع ضبط، حدود ۱ ثانیه فقط صفر یا تقریباً صفر (RMS < [nearZero]). بعضی گوشی‌ها با یک منبع
 * (مثلاً VOICE_COMMUNICATION وسط پخش، یا وقتی ضبط دیگری میکروفون را دارد) فقط سکوت دیجیتال می‌دهند؛ آن‌وقت منبع بعدی امتحان می‌شود.
 */
class SilentCaptureDetector(private val windowMs: Int = 1000, private val nearZero: Double = 4.0, private val aliveMs: Int = 100) {
    enum class Verdict { PENDING, ALIVE, DEAD }
    var verdict = Verdict.PENDING
        private set
    private var ms = 0
    private var signalMs = 0
    var peak = 0.0
        private set

    fun feed(rms: Double, frameMs: Int): Verdict {
        if (verdict != Verdict.PENDING) return verdict
        ms += frameMs
        if (rms > peak) peak = rms
        if (rms >= nearZero) { signalMs += frameMs; if (signalMs >= aliveMs) verdict = Verdict.ALIVE }
        if (verdict == Verdict.PENDING && ms >= windowMs) verdict = Verdict.DEAD
        return verdict
    }
}

/**
 * تصمیم‌های ضبط نوبت گفت‌وگو بسته به پخش (منطق خالص، با تست). وقتی پخش‌کننده‌ی ولورا مکث است و اپ دیگری شنیده نمی‌شود،
 * همه‌چیز مثل حالت بی‌موزیک است: منبع VOICE_RECOGNITION، نویز نوبت قبل قابل اعتماد، پایان تطبیقی معمولی.
 * فقط وقتی هنوز پخشی شنیده می‌شود: نویز نوبت قبل (اتاق ساکت) سقف کالیبراسیون نمی‌شود (وگرنه خود آهنگ «صحبت» حساب می‌شد
 * و ضبط تا ۳۰ ثانیه تمام نمی‌شد)، پایان صحبت با افت سطح نسبت به صدای گوینده هم تشخیص داده می‌شود و سقف ضبط کوتاه است.
 */
object TurnAudio {
    data class Plan(val sources: List<Int>, val ownAec: Boolean, val trustPrior: Boolean, val playbackSafeEnd: Boolean, val maxMs: Long)
    const val PLAYBACK_MAX_MS = 12_000L

    fun plan(ownPlaying: Boolean, ownRefLive: Boolean, otherAudible: Boolean, maxMs: Long): Plan {
        val aec = ownPlaying && ownRefLive
        val audible = ownPlaying || otherAudible
        return Plan(
            sources = MicPolicy.forTurn(otherAudible && !ownPlaying),
            ownAec = aec,
            trustPrior = !audible,
            playbackSafeEnd = audible,
            maxMs = if (audible) minOf(maxMs, PLAYBACK_MAX_MS) else maxMs
        )
    }
}

/**
 * پایان صحبت روی پخشی که هنوز شنیده می‌شود: صدای آهنگ همیشه بالای آستانه‌ی نویز است، پس «سکوت» هیچ‌وقت نمی‌رسد.
 * به‌جایش وقتی سطح [endMs] میلی‌ثانیه زیر [dropRatio] × سطح صحبت گوینده ماند (و دست‌کم [minSpeechMs] صحبت بود)، تمام است.
 */
class PlaybackSpeechEnd(private val dropRatio: Double = 0.5, private val endMs: Int = 1100, private val minSpeechMs: Int = 500) {
    var speechLevel = 0.0
        private set
    private var speechMs = 0
    private var lowMs = 0

    fun feed(rms: Double, loud: Boolean, frameMs: Int): Boolean {
        if (loud && rms >= speechLevel * dropRatio) {
            speechLevel = if (speechLevel == 0.0) rms else maxOf(0.95 * speechLevel + 0.05 * rms, rms * 0.6)
            speechMs += frameMs
        }
        if (speechLevel > 0 && rms < speechLevel * dropRatio) lowMs += frameMs else lowMs = 0
        return speechMs >= minSpeechMs && lowMs >= endMs
    }
}

/** فرمان پخش به کدام پخش‌کننده برسد. */
object MediaRoute {
    enum class Target { LOCAL, OTHER }

    /**
     * @param localActive پخش‌کننده‌ی داخلی ولورا صف دارد (حتی اگر مکث است)
     * @param otherPlaying اپ دیگری الان پخش می‌کند
     * @param lastOwnerLocal لحظه‌ی آرام/مکث کردن، صاحب پخش کدام بود (null = نامعلوم)
     */
    fun target(localActive: Boolean, localPlaying: Boolean, otherPlaying: Boolean, lastOwnerLocal: Boolean?): Target = when {
        localPlaying -> Target.LOCAL
        otherPlaying -> Target.OTHER
        lastOwnerLocal == true && localActive -> Target.LOCAL
        lastOwnerLocal == false -> Target.OTHER
        localActive -> Target.LOCAL
        else -> Target.OTHER
    }
}

/**
 * گوش دادن به ادامه‌ی حرف کاربر بعد از شروع پخش (بدون نیاز به اسم).
 * روی موزیک، رونویسی ممکن است متن خود آهنگ باشد؛ پس فقط این‌ها اجرا می‌شوند:
 * فرمان پخش («بعدی»، «قطع کن»، اسم آهنگ تازه)، جمله‌ای که اسم ولورا در آن است، یا صدایی که خیلی بلندتر از آهنگ است
 * (گوینده‌ی نزدیک به گوشی، [CLOSE_TALK_SNR]). بدون پخش، هر جمله‌ای.
 */
object FollowUpPolicy {
    /** مدت گوش دادن بعد از جواب «پخش شد» */
    const val WINDOW_MS = 7000L
    /** سقف ضبط روی موزیک (پایان جمله روی آهنگ پیوسته دیرتر پیدا می‌شود) */
    const val MAX_MS = 10_000L
    const val CLOSE_TALK_SNR = 4.0

    fun accept(text: String, playback: Boolean, mediaCommand: Boolean, songRequest: Boolean, wakeSaid: Boolean, snr: Double): Boolean = when {
        text.isBlank() -> false
        mediaCommand || songRequest -> true
        !playback -> true
        wakeSaid -> true
        else -> snr >= CLOSE_TALK_SNR
    }
}
