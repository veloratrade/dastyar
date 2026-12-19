package ir.dastyar.agent

/**
 * وضعیت پخش‌کننده‌ی داخلی ولورا برای «آیا الان پخش می‌شود؟» (منطق خالص، با تست).
 *
 * ۲.۲۴: در ۲.۲۳ پخش‌کننده «start #0 via codec» را ثبت می‌کرد، ولی بررسی پخش (waitPlaying) قبل از رسیدن اولین بافر به
 * AudioTrack تمام می‌شد (و هر بار که صدای خود ولورا پخش می‌شد شمارش را صفر می‌کرد)؛ نتیجه NOT_PLAYING بود و مسیر سریع به
 * «کار روی صفحه» می‌رفت که سامسونگ موزیک را باز کرد. حالا «در حال شروع» (رمزگشا آماده می‌شود، هنوز خطایی نداده و از مهلت
 * نگذشته) هم «پخش» حساب می‌شود، و مکث موقتِ فوکوس/گوش دادن هم (پخش خودش برمی‌گردد).
 */
object OwnPlayback {
    enum class State { IDLE, STARTING, PLAYING, PAUSED_TRANSIENT, PAUSED, FAILED }

    /** بیشترین زمانی که «در حال شروع» بدون اولین بافر پذیرفته است */
    const val START_GRACE_MS = 8000L

    fun state(
        active: Boolean,
        started: Boolean,
        playing: Boolean,
        userPaused: Boolean,
        transientPaused: Boolean,
        failed: Boolean,
        sinceStartMs: Long,
        graceMs: Long = START_GRACE_MS
    ): State = when {
        !active -> State.IDLE
        failed -> State.FAILED
        playing -> State.PLAYING
        userPaused -> State.PAUSED
        transientPaused -> State.PAUSED_TRANSIENT
        !started && sinceStartMs <= graceMs -> State.STARTING
        !started -> State.FAILED
        else -> State.PAUSED
    }

    /** برای بررسی پخش (و مسیریاب): شروع‌شدن و مکث موقت هم «پخش» است. */
    fun countsAsPlaying(s: State): Boolean = s == State.STARTING || s == State.PLAYING || s == State.PAUSED_TRANSIENT

    /**
     * یک نمونه‌ی بررسی پخش. پخش‌کننده‌ی خودمان را دقیق می‌شناسیم، پس صدای همزمان TTS ولورا آن را رد نمی‌کند؛
     * فقط «پخش اپ دیگر» (isMusicActive) وقتی ولورا خودش حرف می‌زند نامعتبر است.
     */
    fun sample(own: State, assistantSpeaking: Boolean, otherMusicActive: Boolean): Boolean =
        countsAsPlaying(own) || (!assistantSpeaking && otherMusicActive)

    /**
     * نتیجه‌ی «پخش نشد» وقتی پخش‌کننده‌ی خودمان همین چند لحظه پیش شروع شده و در حال شروع یا پخش است، نادرست است.
     * آهنگ قدیمیِ در حال پخش (مثلاً وقتی کاربر یوتیوب خواسته) آن را عوض نمی‌کند.
     */
    const val FRESH_START_MS = 15_000L
    fun overridesNotPlaying(own: State, sinceStartMs: Long): Boolean = countsAsPlaying(own) && sinceStartMs in 0..FRESH_START_MS

    /** برای waitPlaying: چند نمونه‌ی پشت‌سرهم لازم است (پخش‌کننده‌ی خودمان یکی، اپ دیگر دو تا) */
    fun hitsNeeded(own: State): Int = if (countsAsPlaying(own)) 1 else 2
}
