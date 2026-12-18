package ir.dastyar.agent

/**
 * پیدا کردن قطعی اپ از روی اسمی که کاربر/مدل گفت (منطق خالص، با تست واحد).
 * ترتیب: انتخاب ذخیره‌شده‌ی کاربر ← برچسب دقیق ← برچسب یکسان‌سازی‌شده ← نام مستعار/نقش سیستمی ← شباهت با آستانه.
 * اگر دو گزینه‌ی اول نزدیک بودند یا هیچ‌کدام به آستانه نرسید، حدس نمی‌زند و AMBIGUOUS/NOT_FOUND برمی‌گرداند تا از کاربر پرسیده شود.
 */
object AppMatcher {
    data class App(val pkg: String, val labels: List<String>)
    data class Role(val defaultPkg: String?, val pkgs: List<String>)

    sealed class Result {
        data class Found(val pkg: String, val how: String) : Result()
        data class Ambiguous(val pkgs: List<String>) : Result()
        data class NotFound(val suggestions: List<String>) : Result()
    }

    fun norm(s: String): String = s.lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace('ة', 'ه').replace("آ", "ا").replace("أ", "ا").replace("إ", "ا")
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace(Regex("[\\s\\u200c\\-_.·:'’]"), "")

    /** «برنامه‌ی تلگرام» ← «تلگرام» */
    fun clean(q: String): String = q.trim().replace("\u200c", " ").replace(Regex("^(لطفا\\s+)?(برنامه\\s?ی|برنامه\\s?یه|برنامه|اپلیکیشن|اپ|app|the)\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+(app|اپ)$", RegexOption.IGNORE_CASE), "").trim()

    /** نقش‌های سیستمی: کد اندروید پکیج‌هایشان را پیدا می‌کند (پیش‌فرض گوشی اول). */
    val ROLE_ALIASES: Map<String, String> = mapOf(
        "پیامها" to "sms", "پیام" to "sms", "پیامک" to "sms", "اساماس" to "sms", "messages" to "sms", "sms" to "sms", "messaging" to "sms",
        "تلفن" to "dialer", "شمارهگیر" to "dialer", "phone" to "dialer", "dialer" to "dialer", "تماس" to "dialer",
        "دوربین" to "camera", "camera" to "camera",
        "گالری" to "gallery", "عکسها" to "gallery", "gallery" to "gallery", "photos" to "gallery",
        "مرورگر" to "browser", "browser" to "browser", "اینترنت" to "browser",
        "موزیک" to "music", "موسیقی" to "music", "music" to "music", "پخشکننده" to "music", "موزیکپلیر" to "music", "musicplayer" to "music",
        "موزیکگوشی" to "music", "موزیکخودگوشی" to "music", "برنامهموزیکگوشی" to "music", "اهنگهایگوشی" to "music",
        "تنظیمات" to "settings", "settings" to "settings",
        "ساعت" to "clock", "زنگ" to "clock", "زنگساعت" to "clock", "هشدار" to "clock", "الارم" to "clock", "clock" to "clock", "alarm" to "clock",
        "تقویم" to "calendar", "calendar" to "calendar",
        "ایمیل" to "email", "email" to "email", "رایانامه" to "email",
        "مخاطبین" to "contacts", "مخاطبها" to "contacts", "دفترچهتلفن" to "contacts", "contacts" to "contacts",
        "فایلها" to "files", "فایل" to "files", "مدیرفایل" to "files", "files" to "files", "myfiles" to "files", "filemanager" to "files",
        "ماشینحساب" to "calculator", "calculator" to "calculator",
        "نقشه" to "maps", "مسیریاب" to "maps", "maps" to "maps"
    )

    /** اپ‌های مشهور: اسم فارسی/انگلیسی ← پکیج‌ها به ترتیب ترجیح. */
    val KNOWN: Map<String, List<String>> = mapOf(
        "تلگرام" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus", "org.thunderdog.challegram"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus", "org.thunderdog.challegram"),
        "واتساپ" to listOf("com.whatsapp", "com.whatsapp.w4b"), "واتساب" to listOf("com.whatsapp", "com.whatsapp.w4b"), "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "اینستاگرام" to listOf("com.instagram.android"), "اینستا" to listOf("com.instagram.android"), "instagram" to listOf("com.instagram.android"),
        "کروم" to listOf("com.android.chrome"), "chrome" to listOf("com.android.chrome"),
        "یوتیوب" to listOf("com.google.android.youtube"), "youtube" to listOf("com.google.android.youtube"),
        "یوتیوبموزیک" to listOf("com.google.android.apps.youtube.music"), "youtubemusic" to listOf("com.google.android.apps.youtube.music"), "ytmusic" to listOf("com.google.android.apps.youtube.music"),
        "چتجیپیتی" to listOf("com.openai.chatgpt"), "چتجیبیتی" to listOf("com.openai.chatgpt"), "chatgpt" to listOf("com.openai.chatgpt"), "چتجی‌پی‌تی" to listOf("com.openai.chatgpt"),
        "جمینای" to listOf("com.google.android.apps.bard"), "جمنای" to listOf("com.google.android.apps.bard"), "gemini" to listOf("com.google.android.apps.bard"),
        "جیمیل" to listOf("com.google.android.gm"), "gmail" to listOf("com.google.android.gm"),
        "گوگلمپ" to listOf("com.google.android.apps.maps"), "googlemaps" to listOf("com.google.android.apps.maps"),
        "پلیاستور" to listOf("com.android.vending"), "گوگلپلی" to listOf("com.android.vending"), "playstore" to listOf("com.android.vending"),
        "بازار" to listOf("com.farsitel.bazaar"), "کافهبازار" to listOf("com.farsitel.bazaar"), "bazaar" to listOf("com.farsitel.bazaar"),
        "مایکت" to listOf("ir.mservices.market"), "myket" to listOf("ir.mservices.market"),
        "ایتا" to listOf("ir.eitaa.messenger"), "eitaa" to listOf("ir.eitaa.messenger"),
        "روبیکا" to listOf("ir.resaneh1.iptv"), "rubika" to listOf("ir.resaneh1.iptv"),
        "بله" to listOf("ir.nasim"), "bale" to listOf("ir.nasim"),
        "سروش" to listOf("mobi.mmdt.ottplus"), "soroush" to listOf("mobi.mmdt.ottplus"),
        "شاد" to listOf("ir.medu.shad"), "اسنپ" to listOf("cab.snapp.passenger"), "snapp" to listOf("cab.snapp.passenger"),
        "دیوار" to listOf("ir.divar"), "divar" to listOf("ir.divar"), "دیجیکالا" to listOf("com.digikala"), "digikala" to listOf("com.digikala"),
        "نشان" to listOf("org.rajman.neshan.traffic"), "neshan" to listOf("org.rajman.neshan.traffic"), "بلد" to listOf("ir.balad"), "balad" to listOf("ir.balad"),
        "اسپاتیفای" to listOf("com.spotify.music"), "spotify" to listOf("com.spotify.music"),
        "تویتر" to listOf("com.twitter.android"), "توییتر" to listOf("com.twitter.android"), "ایکس" to listOf("com.twitter.android"), "twitter" to listOf("com.twitter.android"),
        "فیسبوک" to listOf("com.facebook.katana"), "facebook" to listOf("com.facebook.katana"),
        "تلگرامایکس" to listOf("org.thunderdog.challegram"), "telegramx" to listOf("org.thunderdog.challegram")
    ).mapKeys { norm(it.key) }

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun score(q: String, app: App, rawQ: String): Int {
        var best = 0
        for (l in app.labels) {
            val nl = norm(l)
            if (nl.isEmpty()) continue
            val s = when {
                nl == q -> 100
                l.lowercase().split(Regex("[\\s\\u200c]+")).map { norm(it) }.contains(q) && q.length >= 3 -> 82
                nl.startsWith(q) && q.length >= 3 -> 75
                nl.contains(q) && q.length >= 4 -> 62
                else -> {
                    val sim = 1.0 - lev(q, nl).toDouble() / maxOf(q.length, nl.length)
                    if (sim >= 0.7) (sim * 80).toInt() else 0
                }
            }
            if (s > best) best = s
        }
        val last = app.pkg.substringAfterLast('.').lowercase()
        if (q.length >= 4 && rawQ.all { it.code < 128 } && (last == q)) best = maxOf(best, 70)
        return best
    }

    fun match(query: String, apps: List<App>, roles: Map<String, Role>, remembered: Map<String, String> = emptyMap()): Result {
        val raw = clean(query)
        var q = norm(raw)
        if (q.isEmpty()) return Result.NotFound(emptyList())
        val installed = apps.associateBy { it.pkg }

        remembered[q]?.let { if (it in installed) return Result.Found(it, "remembered") }

        // ۱. برچسب دقیق، ۲. برچسب یکسان‌سازی‌شده
        val exact = apps.filter { a -> a.labels.any { it.trim().equals(raw, ignoreCase = true) } }.map { it.pkg }.distinct()
        if (exact.size == 1) return Result.Found(exact[0], "exact")
        val normEq = apps.filter { a -> a.labels.any { norm(it) == q } }.map { it.pkg }.distinct()

        // ۳. اپ‌های مشهور و نقش‌های سیستمی
        val known = KNOWN[q]?.firstOrNull { it in installed }
        if (known != null) return Result.Found(known, "known")
        val roleName = ROLE_ALIASES[q]
        if (roleName != null) {
            val r = roles[roleName]
            if (r != null) {
                if (r.defaultPkg != null && r.defaultPkg in installed) return Result.Found(r.defaultPkg, "role-default")
                val ps = r.pkgs.filter { it in installed }.distinct()
                if (ps.size == 1) return Result.Found(ps[0], "role")
                if (ps.size > 1) {
                    val inter = normEq.filter { it in ps }
                    if (inter.size == 1) return Result.Found(inter[0], "role+label")
                    return Result.Ambiguous(ps.take(3))
                }
            }
        }
        if (normEq.size == 1) return Result.Found(normEq[0], "normalized")
        if (normEq.size > 1) return Result.Ambiguous(normEq.take(3))
        if (exact.size > 1) return Result.Ambiguous(exact.take(3))

        // ۴. شباهت با آستانه؛ «تلگرامو» ← «تلگرام»
        fun fuzzy(qq: String) = apps.map { it to score(qq, it, raw) }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<App, Int>> { it.second }.thenBy { it.first.pkg })
        var ranked = fuzzy(q)
        if ((ranked.firstOrNull()?.second ?: 0) < 60 && q.length > 3 && (q.endsWith("و") || q.endsWith("رو"))) {
            q = q.removeSuffix("رو").removeSuffix("و"); ranked = fuzzy(q)
            KNOWN[q]?.firstOrNull { it in installed }?.let { return Result.Found(it, "known") }
        }
        val top = ranked.firstOrNull() ?: return Result.NotFound(emptyList())
        if (top.second < 60) return Result.NotFound(ranked.take(3).map { it.first.pkg })
        val second = ranked.getOrNull(1)
        if (second != null && top.second - second.second < 10) return Result.Ambiguous(ranked.take(3).map { it.first.pkg })
        return Result.Found(top.first.pkg, "fuzzy")
    }
}
