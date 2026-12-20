package ir.dastyar.agent

/**
 * ۲.۲۵.۳: رونویسیِ «حرف کاربر» وسط صدای ولورا که در واقع پژواک همان جمله‌ی خود ولوراست (منطق خالص، با تست).
 *
 * لاگ ۲.۲۵.۲ (SM-A266B): پژواک «یه لحظه، دارم فکر می‌کنم…» حرف کاربر تأیید شد، Vosk پنج کلمه دید و رونویسی ۲۴ نویسه داد؛
 * تصمیم وسط کار MODIFY شد و کار جاری با «یه لحظه دارم فکر می‌کنم» به‌عنوان درخواست تازه جایگزین شد (۱۵:۰۱:۳۶، ۱۵:۰۲:۵۳، ۱۵:۱۵:۴۸).
 * اگر دست‌کم [MIN_TOKENS] کلمه است و دست‌کم [SHARE] کلمه‌هایش به همان ترتیب در جمله‌ی در حال پخش بود، پژواک است.
 * «یه لحظه» یا «نه صبر کن» (دو کلمه) هرگز پژواک حساب نمی‌شود: کاربر واقعاً همین‌ها را برای قطع کردن می‌گوید.
 */
object SelfEcho {
    const val MIN_TOKENS = 3
    const val SHARE = 0.8
    /**
     * ۲.۳۲.۸: رونویسیِ بلند (≥ [LONG_TOKENS] کلمه) با سهم کمتر ([LONG_SHARE]): رونویسیِ پژواکِ طولانی کلمه‌هایی را بد می‌شنود. لاگ ۱۹:۲۱:۱۶
     * ۲.۳۲.۷: «و در آخر چک کردن آهنگ، تنظیم آلارم و تایمر، گرفتن اسکرین‌شات و باز کردن برنامه ه…» (۸٫۴ ثانیه، صدای خود ولورا) فقط ~۷۰٪
     * با جواب هم‌ترتیب بود و با ۸۰٪ پژواک شناخته نمی‌شد. جمله‌ی کوتاه کاربر (کمتر از ۸ کلمه) همان قاعده‌ی سخت قبلی را دارد.
     */
    const val LONG_TOKENS = 8
    const val LONG_SHARE = 0.6

    /**
     * تنها تصمیمِ «این رونویسی پژواک حرف خود ولوراست؟». [spoken] جمله‌ای که لحظه‌ی قطع در حال پخش بود، [lastReply] کل آخرین جواب
     * (پژواک می‌تواند از هر جای جواب باشد). فقط برای صدایی صدا زده می‌شود که هم‌زمان با گفتن ولورا ضبط شد.
     */
    fun isEcho(transcript: String, spoken: String, lastReply: String = ""): Boolean {
        if (transcript.isBlank() || (spoken.isBlank() && lastReply.isBlank())) return false
        val t = WakeMatcher.tokens(FaDigits.toLatin(transcript))
        if (t.size < MIN_TOKENS) return false
        val need = kotlin.math.ceil(t.size * (if (t.size >= LONG_TOKENS) LONG_SHARE else SHARE)).toInt()
        return listOf(spoken, lastReply).filter { it.isNotBlank() }.distinct().any { ref ->
            val s = WakeMatcher.tokens(FaDigits.toLatin(ref))
            s.isNotEmpty() && lcs(t, s) >= need
        }
    }

    /** ۲.۳۲.۸: «برنامه ها» / «برنامه‌ها»، «بزن» / «بزنم»: نیم‌فاصله حذف و پیشوند هم‌خوان (≥ ۳ حرف) هم یکی است (رونویسی پژواک دقیق نیست) */
    private fun same(x: String, y: String): Boolean {
        if (x == y) return true
        val a = x.replace("\u200c", ""); val b = y.replace("\u200c", "")
        if (a == b) return true
        return minOf(a.length, b.length) >= 3 && (a.startsWith(b) || b.startsWith(a))
    }

    private fun lcs(a: List<String>, b: List<String>): Int {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) for (j in 1..b.size)
            d[i][j] = if (same(a[i - 1], b[j - 1])) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        return d[a.size][b.size]
    }
}
