package ir.dastyar.agent

import org.json.JSONObject

/**
 * ۲.۲۹.۳: بازسازی کلمه‌های بد شنیده‌شده‌ی فارسی از روی زمینه — **مستقل از ارائه‌دهنده** (Gemini فعلاً فقط برای آزمایش است؛
 * برای انتشار عمومی OpenAI در نظر است). این فایل فقط متن پرامپت را می‌سازد و JSON جواب را می‌خواند؛ هیچ وابستگی به
 * Gemini/OkHttp/Android ندارد و با تست واحد آزموده می‌شود. پیاده‌سازی ارسال: [ContextTranscriber] (امروز GeminiClient).
 *
 * ورودی متنی کنار صوت: چند نوبت آخر گفت‌وگو، سؤال باز ولورا (اگر هست) و واژه‌نامه‌ی کوتاه (نام مخاطب‌ها و اسم‌های
 * یادگرفته، نام اپ‌ها، آهنگ‌های اخیر، حداکثر ۱۰۰). خروجی: `{"text": "...", "confidence": 0..1, "uncertain": [{"heard","guess","p"}]}`.
 * زنده (کلمه‌به‌کلمه) نیست؛ همان رونویسی بعد از پایان جمله.
 */
object SttContext {
    data class Turn(val role: String, val text: String)
    data class Request(
        val turns: List<Turn> = emptyList(),
        /** سؤالی که ولورا پرسیده و منتظر جوابش است (مثلاً «به کدوم علی؟») */
        val pendingQuestion: String? = null,
        val vocabulary: List<String> = emptyList(),
        val wakeWord: String? = null,
        /** 2.32.38 §124: §109 found other people talking in this capture ([AudioCapture.Result.otherVoices]) */
        val otherVoices: Boolean = false
    )
    data class Guess(val heard: String, val guess: String, val p: Double)
    /** [structured] = جواب JSON معتبر بود (اگر نبود، متن خام به‌عنوان رونویسی با اطمینان نامعلوم) */
    data class Result(val text: String, val confidence: Double, val uncertain: List<Guess> = emptyList(), val structured: Boolean = true)

    const val MAX_TURNS = 6
    const val MAX_TURN_CHARS = 220
    const val MAX_VOCAB = 100
    const val MAX_TERM_CHARS = 40

    /**
     * واژه‌نامه: یکتا، کوتاه، حداکثر [MAX_VOCAB]؛ ترتیب اولویت همان ترتیب ورودی‌ها. شماره‌ها (۵ رقم و بیشتر) و ایمیل‌ها
     * هرگز فرستاده نمی‌شوند (حریم خصوصی؛ فقط نام لازم است).
     */
    fun vocabulary(vararg groups: List<String>): List<String> {
        val out = LinkedHashMap<String, String>()
        for (g in groups) for (raw in g) {
            val t = raw.replace(Regex("\\s+"), " ").trim().trim('«', '»', '"', '\'')
            if (t.isEmpty() || t.length > MAX_TERM_CHARS) continue
            if (t.count { it.isDigit() } >= 5 || t.contains('@')) continue
            val key = t.lowercase()
            if (key !in out) out[key] = t
            if (out.size >= MAX_VOCAB) return out.values.toList()
        }
        return out.values.toList()
    }

    private fun clip(s: String, n: Int) = s.replace('\n', ' ').trim().let { if (it.length > n) it.take(n) + "…" else it }

    /** پرامپت متنی (انگلیسی برای مدل، داده‌ها فارسی). همان برای هر ارائه‌دهنده. */
    fun buildPrompt(req: Request, scriptRule: String = ""): String {
        val sb = StringBuilder()
        sb.append("Transcribe the attached audio exactly as spoken, in its original language and script (usually colloquial Persian).")
        sb.append(scriptRule)
        sb.append(" Use the conversation context and the vocabulary below ONLY to resolve words that are genuinely unclear in the audio:")
        sb.append(" pick the most likely word from the vocabulary or context; never add, reorder or invent words that were not spoken,")
        sb.append(" and never replace a clearly heard word. If there is no clear speech, text must be an empty string.")
        if (!req.wakeWord.isNullOrBlank()) sb.append(" The assistant's name is «${req.wakeWord}»; write it only if it is clearly said.")
        sb.append(MainSpeaker.rule(req.otherVoices))
        sb.append("\nReturn ONLY JSON: {\"text\": string, \"confidence\": number 0..1 (how sure the whole transcript is right),")
        sb.append(" \"uncertain\": [{\"heard\": what it sounded like, \"guess\": the word you chose, \"p\": 0..1}]}. ")
        sb.append("Empty uncertain list when every word was clear.")
        val turns = req.turns.filter { it.text.isNotBlank() }.takeLast(MAX_TURNS)
        if (turns.isNotEmpty()) {
            sb.append("\n\nRecent conversation (oldest first):")
            for (t in turns) sb.append("\n").append(if (t.role == "user") "User: " else "Assistant: ").append(clip(t.text, MAX_TURN_CHARS))
        }
        req.pendingQuestion?.takeIf { it.isNotBlank() }?.let { sb.append("\n\nThe assistant just asked and is waiting for the answer: ").append(clip(it, MAX_TURN_CHARS)) }
        val vocab = vocabulary(req.vocabulary)
        if (vocab.isNotEmpty()) sb.append("\n\nVocabulary (names, apps, songs): ").append(vocab.joinToString("، "))
        return sb.toString()
    }

    /** جواب مدل ← نتیجه. حصار ```json، متن پیش/پس از JSON و عددهای بیرون بازه تحمل می‌شوند؛ JSON نامعتبر ← null. */
    fun parse(raw: String?): Result? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val a = s.indexOf('{'); val b = s.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        val o = try { JSONObject(s.substring(a, b + 1)) } catch (_: Exception) { return null }
        if (!o.has("text")) return null
        val text = o.optString("text", "").trim()
        val conf = o.optDouble("confidence", Double.NaN).let { if (it.isNaN()) 1.0 else it.coerceIn(0.0, 1.0) }
        val un = ArrayList<Guess>()
        o.optJSONArray("uncertain")?.let { arr ->
            for (i in 0 until arr.length()) {
                val g = arr.optJSONObject(i) ?: continue
                val guess = g.optString("guess", "").trim()
                if (guess.isEmpty()) continue
                un.add(Guess(g.optString("heard", "").trim(), guess, g.optDouble("p", Double.NaN).let { if (it.isNaN()) conf else it.coerceIn(0.0, 1.0) }))
            }
        }
        return Result(text, conf, un, structured = true)
    }

    /** جواب غیر JSON (مدل دستور را نادیده گرفت): خود متن، با اطمینان نامعلوم (بی پرسش تأیید) */
    fun fallback(raw: String): Result = Result(raw.trim(), 1.0, emptyList(), structured = false)
}

/** درز ارائه‌دهنده: امروز GeminiClient؛ بعداً OpenAI (gpt-4o-transcribe/Responses با همان پرامپت و همان parse). */
interface ContextTranscriber {
    suspend fun transcribeInContext(wav: ByteArray, req: SttContext.Request): SttContext.Result
}

/**
 * سیاست تأیید (منطق خالص، با تست): فقط **یک** پرسش کوتاه، و فقط وقتی اطمینان کم است یا کار حساس است
 * (تماس/پیام/پرداخت) و دست‌کم یک کلمه حدسی بوده.
 */
object SttConfirm {
    enum class Decision { RUN, CONFIRM }
    const val LOW = 0.5
    const val SENSITIVE_MIN = 0.8

    private val sensitiveWords = listOf("زنگ بزن", "زنگ بگیر", "تماس", "شماره", "پیام", "پیامک", "اس ام اس", "بفرست", "بنویس به",
        "واتساپ", "واتس‌اپ", "تلگرام", "پرداخت", "واریز", "کارت به کارت", "انتقال", "پول", "بانک", "خرید")

    fun sensitive(text: String): Boolean { val t = VoiceText.normFa(text); return sensitiveWords.any { t.contains(VoiceText.normFa(it)) } }

    fun decide(r: SttContext.Result, sensitive: Boolean): Decision {
        if (!r.structured || r.text.isBlank()) return Decision.RUN
        if (r.confidence < LOW) return Decision.CONFIRM
        if (sensitive && r.confidence < SENSITIVE_MIN && r.uncertain.isNotEmpty()) return Decision.CONFIRM
        return Decision.RUN
    }

    /** «منظورت «علی» بود؟» (کلمه‌ی حدسی با کمترین اطمینان)، وگرنه کل جمله */
    fun question(r: SttContext.Result): String {
        val g = r.uncertain.minByOrNull { it.p }
        return if (g != null) "منظورت «${g.guess}» بود؟" else "درست شنیدم؟ «${r.text.take(60)}»"
    }
}

// ───────────────────────────────── §124 other voices in the capture ⇒ the STT transcribes only the main speaker

/**
 * 2.32.38 §124 (docs/specs/policy-rules.md §124, table test Policy23238Test). CI §109 owner_bg_lock1 (owner command + another voice from the
 * same moment, −9 dB): §109 cut the capture to the owner's part and §113 dropped the previous turns, but the cloud STT still wrote the OTHER
 * voice's sentence (runs 51325102015, 51339845384, 51342840628, 51343892248 API 30: «لوت فان سورس رو به هم بریز…», «روز هم ساختم … آخر هفته»)
 * while the live transcript of the same audio had the owner's «لطفاً ساعت رو بهم بگو. ساعت چند؟»; the §102 second opinion (plain prompt)
 * also wrote the room. Nothing in either prompt said which of two overlapping speakers is the user. Phone 2026-12-22 20:16 is the same scene
 * (people talking around the owner). Rule, one decision point [rule]: when §109 found other voices, both STT prompts (the context prompt and
 * the §102 second opinion) say to transcribe only the main speaker — the closest, loudest voice talking to the assistant — and never the
 * background voices or a mix of both. No other voices ⇒ the prompts are exactly as before. The turn's text rules (§100/§102/§110) are unchanged;
 * the voice check is unchanged (it never reads the text).
 */
object MainSpeaker {
    const val RULE = " Other people are talking in the background of this recording. Transcribe ONLY the main speaker: the closest, loudest" +
        " voice, who is talking to the assistant. Never write the background voices' words, and never mix words of different speakers into one" +
        " sentence. If the main speaker's words are not clear, return an empty text rather than the background speech."

    fun rule(otherVoices: Boolean): String = if (otherVoices) RULE else ""
}

