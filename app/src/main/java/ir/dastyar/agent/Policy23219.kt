package ir.dastyar.agent

/**
 * ۲.۳۲.۱۹ — درستی پیش از سرعت (صاحب پروژه، ۲۰۲۶-۱۲-۲۲: «تأخیر مهم نیست، صبر می‌کنم؛ نسخه‌ی بی‌خطا مهم است»).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §100). منطق خالص با تست جدولی `Policy23219Test`.
 */

// ───────────────────────────────── §100 the cloud transcript is the turn's text; live/on-device text is only a fallback

/**
 * run 50882550865 API 30 (eos): برای کلیپ «ساعت چنده؟» رونویسی زنده‌ی نهایی «تا چندی» بود؛ §95 (LiveFirst) آن را «نهایی و امن» دانست
 * (بی عدد/اسم/لاتین)، همان را متن نوبت کرد و رونویسی ابری را لغو کرد ⇒ جواب به جمله‌ای که گفته نشده بود. صدا کامل بود (voiced 1020ms).
 *
 * قانون (یک نقطه‌ی تصمیم، [decide]): رونویسی ابری هرگز به خاطر متن دیگری (متن زنده، تشخیص روی گوشی) لغو نمی‌شود؛ تا تمام شدنش صبر
 * می‌شود. ابری موفق شد ⇒ متن ابری متن نوبت است (اگر با متن زنده فرق داشت هم ابری؛ خالی هم یعنی «چیزی شنیده نشد»).
 * فقط اگر ابری شکست خورد، متن جایگزین (اول زنده، بعد روی گوشی) پذیرفته می‌شود به شرط: نهایی، بیرون از نوبت تأیید اسم، صدای ناآلوده،
 * بی حرف لاتین، بی اسم/عدد/دستور دقیق (همان مرزهای §95) و نه کوتاه (≥ [MIN_WORDS] کلمه بعد از حذف اسم). فقط‌اسم همان «بله؟» است
 * (چیزی اجرا نمی‌شود). در غیر این صورت هیچ متنی ⇒ مسیر خطای رونویسی (صادقانه «نشنیدم»؛ §18).
 */
object CloudWins {
    enum class D { WAIT_CLOUD, USE_CLOUD, USE_LIVE, USE_ON_DEVICE, NONE }

    /** متن جایگزین: [final] برای متن زنده یعنی نتیجه‌ی نهایی بعد از پایان صدا؛ [confident] برای روی گوشی همان SttPolicy.acceptOnDevice */
    data class Alt(val text: String?, val final: Boolean, val confident: Boolean = true)

    /** «ساعت چنده؟» دو کلمه است؛ متن جایگزینِ دو کلمه‌ای بی تأیید ابری پذیرفته نمی‌شود (همان خطای «تا چندی») */
    const val MIN_WORDS = 3

    private val space = Regex("\\s+")

    fun words(t: String): Int = t.trim().split(space).count { it.any(Char::isLetterOrDigit) }

    fun decide(
        cloudDone: Boolean, cloudOk: Boolean, cloudText: String?,
        live: Alt?, onDevice: Alt?,
        verifyWake: Boolean, contaminated: Boolean, wake: String = "",
    ): Pair<D, String> {
        if (!cloudDone) return D.WAIT_CLOUD to "cloud transcription still running; never cancelled for another text"
        if (cloudOk) {
            val c = cloudText?.trim().orEmpty()
            val l = live?.text?.trim().orEmpty()
            return D.USE_CLOUD to when {
                c.isBlank() -> "cloud heard nothing"
                l.isBlank() -> "cloud"
                same(c, l) -> "cloud = live"
                else -> "cloud differs from live → cloud wins"
            }
        }
        val lw = altOk(live, verifyWake, contaminated, wake)
        if (lw == null) return D.USE_LIVE to "cloud failed → final safe live text"
        val ow = altOk(onDevice, verifyWake, contaminated, wake)
        if (ow == null) return D.USE_ON_DEVICE to "cloud failed → safe on-device text"
        return D.NONE to "cloud failed; live: $lw; on-device: $ow"
    }

    /** null = قابل قبول؛ در غیر این صورت دلیل رد */
    private fun altOk(a: Alt?, verifyWake: Boolean, contaminated: Boolean, wake: String): String? {
        if (a == null) return "none"
        if (!a.confident) return "low confidence"
        val (d, why) = LiveFirst.decide(a.text, a.final, verifyWake, contaminated, wake)
        if (d != LiveFirst.D.USE_LIVE) return why
        if (why == "name only") return null
        val t = a.text?.trim().orEmpty()
        val body = if (wake.isBlank()) t else try { NameOnly.stripAll(t, wake).trim() } catch (_: Throwable) { t }
        return if (words(body) < MIN_WORDS) "short (${words(body)} words) without a cloud transcript" else null
    }

    private fun same(a: String, b: String): Boolean {
        fun n(s: String) = VoiceText.normFa(s).filter { it.isLetterOrDigit() }
        return n(a) == n(b)
    }
}

// ───────────────────────────────── §101 an unsure background voice check is repeated, not taken as «owner»

/**
 * run 50896822417 API 30 (madahi_lock1, synthetic مداحی over a locked phone): §90's check of the first 3 s window scored 0.33 with
 * reject 0.33 («owner_like», only because it was not below the bar) and the capture was never checked again: 13.9 s were recorded,
 * then the whole clip scored 0.32 (halves 0.27/0.29) and the turn was dropped as «other voice» with no line at all.
 * Rule (one decision point, [next]): a window score ≥ accept ⇒ owner-like, stop checking; < reject ⇒ other ⇒ close (§83 line);
 * in between ⇒ UNSURE ⇒ keep listening and check the next fresh 3 s window, at most [MAX_CHECKS] checks in one capture; no result
 * (lock off, engine missing, timeout) ⇒ keep listening and stop checking (never close on a guess, as §90).
 */
object BackgroundRecheck {
    enum class D { CLOSE, CHECK_AGAIN, STOP_CHECKING }
    const val MAX_CHECKS = 5

    fun voice(score: Double, windowMs: Long, reject: Double, accept: Double, available: Boolean): BackgroundClose.Voice = when {
        !available || score.isNaN() || reject.isNaN() || accept.isNaN() || windowMs < BackgroundClose.MIN_WINDOW_MS -> BackgroundClose.Voice.UNKNOWN
        score < reject -> BackgroundClose.Voice.OTHER
        score < accept -> BackgroundClose.Voice.UNSURE
        else -> BackgroundClose.Voice.OWNER_LIKE
    }

    /** [checksDone] = checks finished in this capture, this one included */
    fun next(v: BackgroundClose.Voice, checksDone: Int): D = when (v) {
        BackgroundClose.Voice.OTHER -> D.CLOSE
        BackgroundClose.Voice.UNSURE -> if (checksDone < MAX_CHECKS) D.CHECK_AGAIN else D.STOP_CHECKING
        BackgroundClose.Voice.OWNER_LIKE, BackgroundClose.Voice.UNKNOWN -> D.STOP_CHECKING
    }
}

// ───────────────────────────────── §102 a cloud transcript no independent text agrees with gets a second opinion

/**
 * run 50896822417 API 30 (wake): synthetic «ولورا … ساعت چنده؟»; the wake recogniser (Vosk) heard «و لورا ساعت چنده», the cloud STT
 * (gemini-3.1-flash-lite) wrote «ولورا، صبح‌بخیر.» and Velora answered «صبح بخیر!…» — a confident wrong text, nothing disagreed with it.
 * Rule: after the cloud transcript (§100), the independent texts of the same audio — the wake recogniser's words after the name, the final
 * live transcript, the on-device text — are compared with it (letters only, name removed, similarity ≥ [SIMILAR]; «شب بخیر» vs «صبح بخیر» is 0.71). If at least one
 * exists and none agrees ([needed]), a second cloud transcription runs on a different model (plain prompt, no context). [choose]:
 * second ≈ first ⇒ first; second ≈ an independent text ⇒ second; no second (no other model, error, timeout) ⇒ first (as §100);
 * second empty, or three different texts ⇒ ASK_AGAIN: nothing runs, «مطمئن نشدم چی گفتی؛ دوباره بگو.» (a wake turn greets and listens, §WakeEmpty).
 */
object SttSecondOpinion {
    enum class D { KEEP_FIRST, USE_SECOND, ASK_AGAIN }
    const val SIMILAR = 0.8
    /** متن خطا (کوچک) که [TurnFallback.forError] به جمله‌ی «مطمئن نشدم» تبدیل می‌کند */
    const val ERROR = "stt: transcripts disagree (§102)"
    /** متن مستقلِ کوتاه‌تر از این (حرف) مقایسه نمی‌شود */
    const val MIN_LETTERS = 3

    fun key(t: String?, wake: String): String {
        val s = t?.trim().orEmpty()
        if (s.isEmpty()) return ""
        val body = if (wake.isBlank()) s else try { NameOnly.stripAll(s, wake) } catch (_: Throwable) { s }
        return VoiceText.normFa(body).filter { it.isLetterOrDigit() }
    }

    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** ۲.۳۲.۲۳ §110: one agreement test for every comparison here ([SttAgree.agrees]: app names in one script, or the same command) */
    private fun agrees(a: String, b: String, wake: String) = SttAgree.agrees(a, b, wake)

    /** independent texts long enough to compare */
    private fun usable(others: List<String>, wake: String) = others.filter { key(it, wake).length >= MIN_LETTERS }

    fun needed(cloud: String, others: List<String>, wake: String): Boolean {
        val c = key(cloud, wake)
        if (c.isEmpty()) return false   // name only / empty: handled by the name-only rules
        val o = usable(others, wake)
        return o.isNotEmpty() && o.none { agrees(cloud, it, wake) }
    }

    fun choose(first: String, second: String?, others: List<String>, wake: String): Pair<D, String> {
        // §110: the first text already agrees with an independent text ⇒ it stays, whatever a second model wrote
        if (usable(others, wake).any { agrees(first, it, wake) }) return D.KEEP_FIRST to "the first text agrees with an independent text (§110)"
        val s = key(second, wake)
        if (second == null) return D.KEEP_FIRST to "no second opinion (no other model / failed)"
        if (s.isEmpty()) return D.ASK_AGAIN to "second model heard nothing; the first text is unconfirmed"
        if (agrees(second, first, wake)) return D.KEEP_FIRST to "second model agrees with the first"
        if (usable(others, wake).any { agrees(second, it, wake) }) return D.USE_SECOND to "second model agrees with the independent text"
        return D.ASK_AGAIN to "three different texts"
    }

    /** مدل نظر دوم: اولین مدل قابل‌استفاده‌ی زنجیره غیر از مدل اول */
    fun pickModel(usable: List<String>, firstModel: String): String? = usable.firstOrNull { it != firstModel }
}
