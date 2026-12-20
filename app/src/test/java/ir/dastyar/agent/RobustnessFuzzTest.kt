package ir.dastyar.agent

import org.junit.Test
import kotlin.random.Random

/**
 * ۲.۳۰.۲: «هیچ ورودی‌ای کرش نکند» — مسیر گفتار (پاک‌سازی صحنه، اِعراب، اضافه، آماده‌سازی گفتاری، لحن، خنده)، فهم لحن کاربر،
 * یادگیری تلفظ، و بارگذاری حافظه از داده‌ی قدیمی/خراب (مهاجرت) روی صدها ورودی واقعی و تصادفی.
 */
class RobustnessFuzzTest {
    private val samples = listOf(
        "", " ", "سلام", "باشه، الان پخش می‌کنم.", "(با خنده) حتماً!", "[لحن: گرم] صفحه‌ی اول", "*لبخند* خوبم", "{با هیجان} آره",
        "⟦گرم⟧ سلام", "با لحن گرم و صمیمی گفته شود: سلام", "warmly: hello", "ساعت ۷:۳۰ صبح زنگ بزن", "https://example.com/a{b}",
        "Day Night 05 – ???", "فایل report_2026.pdf رو بفرست", "ولورا رو وِلورا بخون", "«حتماً» رو «حَتماً» بخون", "😀😀 عالیه",
        "\u200c\u200c", "ـــــ", "؟؟؟", "!!!", "...", "\n\n", "(", ")", "((()))", "[[", "]]", "{{", "}}", "<<>>", "**", "***a***",
        "مامانِ علی‌رضا", "خانه‌ی ما", "کتابِ", "ه", "ا", "ی", "\u064e\u064f\u0650", "َ ُ ِ", "123456789012345", "۰۹۱۲۱۲۳۴۵۶۷",
        "I'm laughing (laughs) okay", "in a soft voice: ok", "tone: warm", "لحن: آرام\nادامه", "با صدای آرام گفته شود", "x".repeat(3000),
    )

    private fun random(r: Random): String {
        val alphabet = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیآءئؤةي ك ‌۰۱۲۳۴۵۶۷۸۹0123456789(){}[]<>*:؛،.!?؟«»\"'\\/\n\tَُِّْ ًٌٍـ⟦⟧😀abcXYZ-_"
        return String(CharArray(r.nextInt(0, 120)) { alphabet[r.nextInt(alphabet.length)] })
    }

    private fun inputs(): List<String> { val r = Random(2302); return samples + List(600) { random(r) } }

    @Test fun speechPipelineNeverThrows() {
        val dict = PronunciationDict.decode("""{"ولورا":"وِلورا"}""")
        for (t in inputs()) {
            StageDirections.clean(t); StageDirections.spokenLeaks(t, t.take(10))
            SafeSpeechText.strip(t)
            Diacritics.repair(t); Diacritics.forEngine(t, Diacritics.Mode.KEEP); Diacritics.forEngine(t, Diacritics.Mode.STRIP); Diacritics.strip(t)
            if (t.isNotBlank() && !t.contains(' ')) Ezafe.attach(t)
            SpeechPrep.prepare(t, dict); SpeechPrep.prepare(t)
            for (tone in Tone.values()) { Expressive.LIVE.render(t, tone); Expressive.PLAIN.render(t, tone) }
            Expressive.scrubTextLaugh(t); NaturalTalk.trimStock(t)
            UserMood.detect(t); PronunciationLearn.parse(t); PastReference.detect(t); CorrectionCue.detect(t)
            TurnFallback.cleanTranscript(t); TurnFallback.forError(t)
            ToneGuard().decide(Tone.of(t), t)
        }
    }

    @Test fun pronunciationDictDecodeGarbage() {
        for (s in listOf(null, "", "{", "[]", "null", "{\"a\":1}", "{\"\":\"\"}", "not json", "{\"x\":{\"y\":[1,2]}}") + inputs().take(80))
            PronunciationDict.decode(s).encode()
    }

    @Test fun memoryMigrationFromOldOrBrokenData() {
        val olds = listOf(null, "", "{", "[]", "null", "{\"turns\":5}", "{\"turns\":[{\"u\":1}]}", "{\"summary\":\"x\"}",
            "[{\"u\":\"سلام\",\"a\":\"سلام!\",\"ts\":1}]", "{\"items\":[\"قدیمی بدون نوع\"]}", "{\"items\":[{\"t\":\"x\",\"k\":\"UNKNOWN_KIND\"}]}",
            "{\"contact\":{\"v\":\"علی\"},\"pending\":{\"bad\":true}}", "\u0000\u0001") + inputs().take(60)
        for (s in olds) {
            val h = ConversationHistory.fromJson(s); h.toJson()
            val c = ContextState.fromJson(s); c.toJson()
            val f = UserFacts.fromJson(s); f.toJson()
        }
        // انبار کامل با داده‌ی خراب همه‌ی کلیدها
        val kv = object : MemKV {
            val m = HashMap<String, String?>()
            override fun get(key: String): String? = m[key]
            override fun put(key: String, value: String) { m[key] = value }
        }
        for (s in olds.take(20)) {
            listOf(MemoryStore.K_HISTORY, MemoryStore.K_CONTEXT, MemoryStore.K_FACTS, MemoryStore.K_SUMMARY).forEach { k -> kv.m[k] = s }
            val st = MemoryStore(kv)
            st.beginTurn("سلام"); st.onTool("play_media", org.json.JSONObject().put("query", "x"), "ok"); st.endTurn("باشه")
            st.systemBlock(); st.recentTurns(); st.resolve("همونو دوباره بذار"); st.remember("کاربر چای دوست دارد"); st.forget("چای")
        }
    }
}
