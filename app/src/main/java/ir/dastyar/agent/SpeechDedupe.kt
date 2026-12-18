package ir.dastyar.agent

/**
 * 2.16 — «هر جمله را چند بار می‌گوید» (منطق خالص، با تست واحد).
 *
 * ریشه‌ی دقیق (لاگ واقعی 2.15، 20:57:50 و 20:58:15): «speak: 33 chars» دو بار پشت‌سرهم؛ دومی دقیقاً همان لحظه‌ای شروع می‌شود که
 * اولی تمام می‌شود، با تعداد بایت متفاوت (دو تولید جدای Live از یک متن). این الگوی AgentRunner است: مدل در یک نوبت
 * [say(«…»), اقدام, finish(message/speech = همان جمله)] می‌فرستد (پرامپت می‌گفت «در قدم اول با say بگو چه می‌کنی»)؛
 * say همان لحظه پخش می‌شود و finish/ask_user «تا تمام شدن say صبر می‌کند» (AgentRunner، 2.15 خط ۱۶۰–۱۶۴) و بعد همان متن را
 * با onReply دوباره می‌گوید. پیش‌گرم (prewarm) فقط در گفت‌وگوی صوتی انجام می‌شود، برای همین تکرار فقط کنار «(prewarmed)» دیده می‌شد.
 *
 * اصلاح: (۱) در هر کار، جمله‌ای که say گفته دوباره با finish/ask_user/say گفته نمی‌شود (فقط نوشته می‌شود)؛
 * (۲) لایه‌ی دوم در Speaker: همان متن (بعد از یکسان‌سازی) اگر همین الان در حال پخش است یا کمتر از [windowMs] پیش تمام شده، دوباره پخش نمی‌شود.
 */
class SpeechDedupe(private val windowMs: Long = 2500) {
    private val said = mutableListOf<String>()
    private var lastNorm = ""
    private var lastEndAt = 0L
    private var current = ""

    fun norm(t: String): String = VoiceText.normFa(t).replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()

    // ───── سطح کار (AgentRunner)
    @Synchronized fun newTask() { said.clear() }
    @Synchronized fun noteSaid(text: String) { norm(text).takeIf { it.isNotEmpty() }?.let { said.add(it) } }

    /** آیا این جمله (یا بخش اصلی‌اش) در همین کار قبلاً با say گفته شده؟ */
    @Synchronized fun alreadySaid(text: String): Boolean {
        val n = norm(text)
        if (n.isEmpty()) return false
        return said.any { s -> s == n || (minOf(s.length, n.length) >= 8 && (s.contains(n) || n.contains(s))) }
    }

    // ───── سطح پخش (Speaker)
    /** true یعنی همین متن الان در حال پخش است یا تازه پخش شده: دوباره پخش نشود. */
    @Synchronized fun shouldSkip(text: String, now: Long, speakingNow: Boolean): Boolean {
        val n = norm(text)
        if (n.isEmpty()) return false
        if (speakingNow && n == current) return true
        return !speakingNow && n == lastNorm && now - lastEndAt < windowMs
    }
    @Synchronized fun started(text: String) { current = norm(text) }
    @Synchronized fun finished(text: String, now: Long) { lastNorm = norm(text); lastEndAt = now; if (current == lastNorm) current = "" }
}
