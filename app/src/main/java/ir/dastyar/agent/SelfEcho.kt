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

    fun isEcho(transcript: String, spoken: String): Boolean {
        if (spoken.isBlank() || transcript.isBlank()) return false
        val t = WakeMatcher.tokens(FaDigits.toLatin(transcript))
        val s = WakeMatcher.tokens(FaDigits.toLatin(spoken))
        if (t.size < MIN_TOKENS || s.isEmpty()) return false
        return lcs(t, s) >= kotlin.math.ceil(t.size * SHARE).toInt()
    }

    private fun lcs(a: List<String>, b: List<String>): Int {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) for (j in 1..b.size)
            d[i][j] = if (a[i - 1] == b[j - 1]) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        return d[a.size][b.size]
    }
}
