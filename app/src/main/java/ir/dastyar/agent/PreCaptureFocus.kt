package ir.dastyar.agent

/**
 * ۲.۲۴: پخش اپ‌های دیگر پیش از باز کردن میکروفون (منطق خالص، با تست).
 *
 * در ۲.۲۳ «otherAudible=false» بود در حالی که موزیک اپ دیگری بلند پخش می‌شد: بررسی وقتی صدای خود ولورا (بوق/«بفرمایید») تازه
 * تمام شده بود یا هنوز پخش می‌شد کلاً «نه» برمی‌گرداند. حالا پیکربندی‌های پخش فعال (getActivePlaybackConfigurations) شمرده
 * می‌شوند و سهم خود ولورا (یک AudioTrack موزیک برای پخش‌کننده‌ی داخلی، یک AudioTrack گفتار برای TTS) از آن کم می‌شود.
 */
object OtherPlayback {
    /** usage/contentType مطابق android.media.AudioAttributes */
    const val USAGE_UNKNOWN = 0
    const val USAGE_MEDIA = 1
    const val USAGE_GAME = 14
    const val CONTENT_SPEECH = 1
    const val CONTENT_MUSIC = 2

    data class Config(val usage: Int, val contentType: Int)

    private fun audibleUsage(u: Int) = u == USAGE_MEDIA || u == USAGE_GAME || u == USAGE_UNKNOWN

    /** ۲.۲۵.۳: AudioTrack صدای خود ولورا تا چند صد میلی‌ثانیه بعد از پایان جمله هنوز در پخش‌های فعال اندروید هست */
    const val OWN_TAIL_MS = 1500L

    /**
     * صدای خود ولورا «همین حالا» (یا تا [OWN_TAIL_MS] پیش) پخش می‌شد؟ لاگ ۲.۲۵.۲ (۱۵:۰۲:۰۳): ۳۴ میلی‌ثانیه بعد از پایان جمله،
     * پیکربندیِ (USAGE_MEDIA، SPEECH) همان جمله «پخش اپ دیگر» حساب شد → ضبط با VOICE_COMMUNICATION که روی این گوشی
     * تقریباً صفر داد (noise=5 peak=20) → ۲۰ ثانیه «no speech».
     */
    fun ownSpeakingNow(isSpeaking: Boolean, endedAt: Long, now: Long): Boolean =
        isSpeaking || (endedAt > 0 && now >= endedAt && now - endedAt < OWN_TAIL_MS)

    /**
     * @param configs پخش‌های فعال (همه‌ی اپ‌ها، شامل خود ولورا)
     * @param ownPlayer پخش‌کننده‌ی داخلی ولورا همین حالا صدا می‌دهد
     * @param ownSpeaking صدای ولورا (TTS/بوق) همین حالا پخش می‌شود
     * @param musicActive AudioManager.isMusicActive (برای گوشی‌هایی که پیکربندی‌ها را نمی‌دهند)
     */
    fun detect(configs: List<Config>, ownPlayer: Boolean, ownSpeaking: Boolean, musicActive: Boolean): Boolean {
        var music = configs.count { audibleUsage(it.usage) && it.contentType != CONTENT_SPEECH }
        var speech = configs.count { audibleUsage(it.usage) && it.contentType == CONTENT_SPEECH }
        if (ownPlayer) music = (music - 1).coerceAtLeast(0)
        if (ownSpeaking) speech = (speech - 1).coerceAtLeast(0)
        if (music + speech > 0) return true
        // بدون پیکربندی: isMusicActive فقط وقتی خود ولورا هیچ صدایی ندارد معتبر است
        return configs.isEmpty() && musicActive && !ownPlayer && !ownSpeaking
    }
}

/**
 * ۲.۲۸.۱: پخش برای بیدارباش (منطق خالص). صدای خود ولورا (TTS/Live، گفتار) «پخش اپ دیگر» نیست: وقتی ولورا حرف می‌زند (یا تا
 * [OtherPlayback.OWN_TAIL_MS] بعدش) همه‌ی پیکربندی‌های گفتاری مال ولوراست و فقط موزیک/بازیِ اپ دیگر حساب می‌شود؛ isMusicActive هم
 * در آن لحظه معتبر نیست (خود ولورا روشنش می‌کند).
 */
object WakePlayback {
    fun active(configs: List<OtherPlayback.Config>, ownSpeaking: Boolean, musicActive: Boolean): Boolean {
        val media = configs.filter { it.usage == OtherPlayback.USAGE_MEDIA || it.usage == OtherPlayback.USAGE_GAME || it.usage == OtherPlayback.USAGE_UNKNOWN }
        if (ownSpeaking) return media.any { it.contentType != OtherPlayback.CONTENT_SPEECH }
        return musicActive || media.isNotEmpty()
    }
}

/**
 * پیش از ضبط: اگر اپ دیگری پخش می‌کند، اول فوکوس موقت (GAIN_TRANSIENT، اگر نشد MAY_DUCK) گرفته و کمی صبر می‌شود تا آن اپ
 * مکث کند یا آرام شود؛ بعد میکروفون باز می‌شود. منطق تصمیم و صبر خالص است ([FocusWait]).
 */
object PreCaptureFocus {
    enum class Action { NONE, REQUEST }

    /** @param alreadyHeld فوکوس همین گفت‌وگو قبلاً گرفته شده (MediaFocus.held) */
    fun decide(otherAudible: Boolean, alreadyHeld: Boolean): Action = if (otherAudible && !alreadyHeld) Action.REQUEST else Action.NONE

    /** سقف صبر برای مکث اپ دیگر (بیشتر از این، دستور کاربر دیر شنیده می‌شود) */
    const val MAX_WAIT_MS = 700L
    const val POLL_MS = 50L
}

/** صبر بعد از گرفتن فوکوس: تا اپ دیگر ساکت شود (دو نمونه‌ی پشت‌سرهم) یا مهلت تمام شود. */
class FocusWait(private val maxMs: Long = PreCaptureFocus.MAX_WAIT_MS, private val quietNeeded: Int = 2) {
    enum class Verdict { WAIT, PAUSED, TIMEOUT }
    private var quiet = 0
    var elapsedMs = 0L
        private set

    fun feed(otherAudible: Boolean, stepMs: Long = PreCaptureFocus.POLL_MS): Verdict {
        elapsedMs += stepMs
        quiet = if (otherAudible) 0 else quiet + 1
        if (quiet >= quietNeeded) return Verdict.PAUSED
        if (elapsedMs >= maxMs) return Verdict.TIMEOUT
        return Verdict.WAIT
    }
}
