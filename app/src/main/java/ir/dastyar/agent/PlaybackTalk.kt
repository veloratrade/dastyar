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
     * وقتی چیزی پخش می‌شود، VOICE_COMMUNICATION اول است: روی بیشتر گوشی‌ها فقط این منبع حذف پژواک (AEC) سخت‌افزاری دارد
     * و صدای پخش خود گوشی را از میکروفون کم می‌کند. بدون پخش، VOICE_RECOGNITION (صدای تمیزتر برای رونویسی).
     * بقیه پشتیبان‌اند (اگر منبع اول باز نشد).
     */
    fun sources(playback: Boolean): List<Int> =
        if (playback) listOf(VOICE_COMMUNICATION, VOICE_RECOGNITION, MIC) else listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION, MIC)

    /** حلقه‌ی بیدارباش همیشه با حذف پژواک (موزیک هر لحظه ممکن است شروع شود). */
    fun wakeSources(): List<Int> = listOf(VOICE_COMMUNICATION, VOICE_RECOGNITION, MIC)

    fun name(src: Int): String = when (src) { VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"; VOICE_RECOGNITION -> "VOICE_RECOGNITION"; MIC -> "MIC"; else -> "src$src" }
}

/**
 * آرام کردن/مکث موزیک برای شنیدن کاربر و برگرداندنش بعد از کار.
 * IDLE → (شروع گوش دادن روی پخش) DUCKED یا اگر آرام کردن پذیرفته نشد PAUSED → (پایان) IDLE و برگرداندن صدا/ادامه‌ی پخش.
 */
class DuckMachine {
    enum class State { IDLE, DUCKED, PAUSED }
    /** ترتیب آزاد کردن فوکوس نسبت به فرمان پخش */
    enum class Order { KEEP, RELEASE_FIRST, RELEASE_AFTER }

    var state = State.IDLE
        private set

    /** شروع گوش دادن. [duck] و [pause] درخواست واقعی را انجام می‌دهند و true یعنی پذیرفته شد. */
    fun onListen(playing: Boolean, duck: () -> Boolean, pause: () -> Boolean): State {
        if (state != State.IDLE || !playing) return state
        state = when {
            duck() -> State.DUCKED
            pause() -> State.PAUSED
            else -> State.IDLE
        }
        return state
    }

    /**
     * فرمان سریع پخش: صدا زیاد/کم → فوکوس نگه داشته می‌شود (فقط صدای سیستم عوض می‌شود).
     * مکث → اول مکث، بعد آزاد کردن (وگرنه اپی که با فوکوس مکث کرده بود لحظه‌ای دوباره پخش می‌کرد).
     * بعدی/قبلی/پخش → اول آزاد کردن تا آهنگ با صدای کامل ادامه پیدا کند.
     */
    fun beforeCommand(cmd: MediaCommands.Cmd): Order {
        if (state == State.IDLE) return Order.KEEP
        return when (cmd) {
            MediaCommands.Cmd.VOLUME_UP, MediaCommands.Cmd.VOLUME_DOWN -> Order.KEEP
            MediaCommands.Cmd.PAUSE -> Order.RELEASE_AFTER
            else -> Order.RELEASE_FIRST
        }
    }

    /** پایان گفت‌وگو/کار: true یعنی باید صدا برگردد (فوکوس آزاد شود). */
    fun onRelease(): Boolean {
        val had = state != State.IDLE
        state = State.IDLE
        return had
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
