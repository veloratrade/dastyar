package ir.dastyar.agent

/**
 * تشخیص «موزیک خود گوشی» در برابر «پخش آنلاین» (منطق خالص، با تست واحد).
 * قانون: هرگز سراغ یوتیوب/یوتیوب موزیک/اسپاتیفای نرو مگر کاربر اسمش را بیاورد یا «آنلاین» بخواهد.
 */
object MusicIntent {
    enum class Source { LOCAL, ONLINE, AUTO }

    val STREAMING_PKGS = setOf(
        "com.google.android.apps.youtube.music", "com.google.android.youtube", "com.spotify.music", "com.soundcloud.android",
        "deezer.android.app", "com.apple.android.music", "com.amazon.mp3", "com.aspiro.tidal", "com.anghami", "ir.radiojavan.android",
        "com.radiojavan.androidradio", "ir.nava.app", "com.melovaz", "ir.filimo", "com.google.android.apps.youtube.kids"
    )

    /** پخش‌کننده‌های خود سازنده‌ها، به ترتیب ترجیح. */
    val OEM_PLAYERS = listOf(
        "com.sec.android.app.music", "com.miui.player", "com.huawei.music", "com.hihonor.cloudmusic", "com.oppo.music",
        "com.heytap.music", "com.coloros.music", "com.oneplus.music", "com.android.bbkmusic", "com.motorola.motmusic",
        "com.sonyericsson.music", "com.lge.music", "com.asus.music", "com.transsion.music", "com.android.music", "com.google.android.music"
    )

    fun isStreaming(pkg: String) = pkg in STREAMING_PKGS || pkg.contains("spotify") || pkg.contains("youtube")

    private fun n(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ").replace(Regex("\\s+"), " ")

    private val onlineWords = listOf("یوتیوب", "یوتوب", "youtube", "yt music", "اسپاتیفای", "spotify", "ساندکلاد", "soundcloud", "رادیو جوان", "radiojavan",
        "آنلاین", "انلاین", "online", "اینترنت", "استریم", "stream", "دیزر", "deezer", "اپل موزیک", "apple music", "ناوا", "ملوواز")
    private val localWords = listOf("گوشی", "خود گوشی", "روی گوشی", "توی گوشی", "داخل گوشی", "حافظه", "فایل صوتی", "فایل های صوتی", "فایلای صوتی",
        "دانلود شده", "دانلودی", "آفلاین", "افلاین", "آهنگ های خودم", "آهنگای خودم", "موزیک پلیر", "پخش کننده", "برنامه موزیک", "اپ موزیک",
        "on my phone", "on the phone", "on device", "local", "offline", "my music", "my songs", "downloaded", "music player", "phone's music", "phones music")

    /** از متن درخواست کاربر (و اسم اپ اگر مدل داد) منبع را تشخیص می‌دهد. اسم اپ آنلاین همیشه برنده است. */
    fun classify(request: String, app: String = ""): Source {
        val t = n("$request $app")
        if (onlineWords.any { t.contains(n(it)) }) return Source.ONLINE
        if (localWords.any { t.contains(n(it)) }) return Source.LOCAL
        return Source.AUTO
    }

    /** «موزیک»، «موسیقی»، «برنامه موزیک گوشی»… یعنی پخش‌کننده‌ی خود گوشی، نه یوتیوب موزیک. */
    fun isLocalPlayerName(name: String): Boolean {
        val t = n(name).replace(Regex("^(برنامه ی|برنامه|اپ|اپلیکیشن)\\s+"), "").trim()
        if (onlineWords.any { t.contains(n(it)) }) return false
        val generic = setOf("موزیک", "موسیقی", "music", "آهنگ", "اهنگ", "آهنگ ها", "پخش کننده", "موزیک پلیر", "music player", "player", "پلیر",
            "موزیک گوشی", "موزیک خود گوشی", "برنامه موزیک گوشی", "آهنگ های گوشی", "موسیقی گوشی", "پخش کننده موسیقی", "media player")
        return t in generic.map { n(it) } || localWords.any { t.contains(n(it)) && (t.contains("موزیک") || t.contains("موسیقی") || t.contains("آهنگ") || t.contains("music") || t.contains("صوتی")) }
    }

    /** ترتیب انتخاب پخش‌کننده‌ی محلی: انتخاب ذخیره‌ی کاربر، OEM، و بقیه‌ی اپ‌های CATEGORY_APP_MUSIC (بدون استریم). */
    fun pickLocalPlayer(saved: String?, installed: Set<String>, categoryMusic: List<String>): String? {
        if (!saved.isNullOrBlank() && saved in installed) return saved
        OEM_PLAYERS.firstOrNull { it in installed }?.let { return it }
        return categoryMusic.firstOrNull { !isStreaming(it) && it in installed }
    }
}

/**
 * ۲.۲۵: باز کردن پخش‌کننده‌ی موزیک گوشی با open_app به‌جای play_media (منطق خالص، با تست).
 * لاگ ۲.۲۴ (۱۲:۱۸): کارِ صفحه سه قدم با اسکرین‌شات در «سامسونگ موزیک» گذراند، در حالی که پخش‌کننده‌ی داخلی ولورا (play_media)
 * بی‌باز کردن هیچ اپی پخش می‌کند. وقتی هدف open_app همان پخش‌کننده‌ی گوشی است و کاربر صریحاً «باز کردن» نخواسته، یک بار
 * (برای هر درخواست) به مدل گفته می‌شود play_media بزند.
 */
object MusicGuard {
    const val PREFIX = "NOT_OPENED_USE_PLAY_MEDIA"
    private val explicitOpen = Regex("باز ?کن|بازش ?کن|اجرا ?کن|اجراش ?کن|برو (تو|توی|داخل)|وارد .*شو|\\bopen\\b|\\blaunch\\b")

    fun redirectOpenApp(targetIsLocalPlayer: Boolean, request: String, alreadyNudgedFor: String?): Boolean {
        if (!targetIsLocalPlayer) return false
        if (alreadyNudgedFor != null && alreadyNudgedFor == request) return false
        return !explicitOpen.containsMatchIn(FaText.norm(request))
    }

    fun nudge(label: String): String = "$PREFIX: «$label» پخش‌کننده‌ی موزیک گوشی است؛ برای پخش آهنگ open_app و لمس صفحه لازم نیست. " +
        "play_media بزن (آهنگ‌های خود گوشی با پخش‌کننده‌ی داخلی ولورا در پس‌زمینه پخش می‌شوند و کاربر همان‌جا که هست می‌ماند). " +
        "فقط اگر کاربر صریحاً خواست خود اپ باز شود، دوباره open_app بزن."
}
