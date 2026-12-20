package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ۲.۳۲.۴: (۱) هیچ نشانه/یادداشت/دستورالعملی بلند خوانده نمی‌شود — پاک‌کننده‌ی نهایی [SpeechGuard] روی همه‌ی مسیرهای گفتار؛
 * (۲) سبک حرف زدن کاربر ([StyleProfile]) فقط از نوبت تمیز صاحب گوشی؛ (۳) یادگیری تدریجی حافظه ([LearnCues]، UserFacts).
 */
class Speech2324Test {

    private val nasty = listOf(
        "⟦گرم و صمیمی⟧ سلام!",
        "(با خنده) باشه، گذاشتم.",
        "*لبخند* حتماً.",
        "[لحن: گرم] ساعت پنجه.",
        "با لحن گرم و صمیمی گفته شود: سلام",
        "<speak>سلام<break time=\"500ms\"/> خوبی؟</speak>",
        "باشه 😊👍 انجامش دادم ✅",
        "**مهم:** فردا جلسه داری.",
        "# عنوان\n- مورد اول\n- مورد دوم",
        "آهنگ پخش نشد. هرگز نگو «داره پخش می‌شه». صادقانه و کوتاه بگو نتونستی.",
        "NOT_PLAYING: پخش‌کننده‌ی داخلی ولورا پخش را شروع نکرد. نتونستم پخشش کنم.",
        "(یادداشت برنامه: این جواب «بله»ی کاربر است.) باشه، می‌ذارم.",
        "[تأییدشده] «x» پخش شد (پخش با AudioManager تأیید شد)",
        "اوکی | بعدی • قبلی",
    )

    @Test fun guard_removesEveryMarkerKind() {
        for (n in nasty) {
            val out = SpeechGuard.forSpeech(n).text
            assertTrue("«$n» → «$out»: ${SpeechGuard.residue(out)}", SpeechGuard.residue(out).isEmpty())
        }
        // محتوای واقعی می‌ماند
        assertEquals("سلام!", SpeechGuard.forSpeech("⟦گرم⟧ سلام!").text)
        assertTrue(SpeechGuard.forSpeech("باشه 😊 انجامش دادم").text.contains("انجامش دادم"))
        assertTrue(SpeechGuard.forSpeech("آهنگ پخش نشد. هرگز نگو «داره پخش می‌شه».").text.startsWith("آهنگ پخش نشد"))
        assertTrue(SpeechGuard.forSpeech("(یادداشت برنامه: x) باشه، می‌ذارم.").text.contains("باشه، می‌ذارم"))
        // ساعت، عدد، اسم آهنگ در «» و نیم‌فاصله دست نمی‌خورد
        assertEquals("ساعت ۵:۳۰ زنگ می‌زنه.", SpeechGuard.forSpeech("ساعت ۵:۳۰ زنگ می‌زنه.").text)
        assertEquals("«آرام» رو گذاشتم.", SpeechGuard.forSpeech("«آرام» رو گذاشتم.").text)
        assertTrue(SpeechGuard.forSpeech("می‌خوام").text.contains('\u200c'))
        // فقط یادداشت بود: چیزی گفته نمی‌شود
        assertEquals("", SpeechGuard.forSpeech("(با خنده) 😊").text)
    }

    @Test fun guard_isTheLastStepOfEveryEngine() {
        for (n in nasty) {
            for (r in listOf(Expressive.LIVE.render(n, Tone.WARM), Expressive.PLAIN.render(n, Tone.AMUSED))) {
                assertTrue("render «$n» → «$r»", SpeechGuard.residue(Diacritics.strip(r)).isEmpty())
            }
            val turn = LivePayload.turn(n).getJSONObject("clientContent").getJSONArray("turns").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
            assertTrue("live turn «$turn»", SpeechGuard.residue(turn).isEmpty())
        }
        // دستورالعمل فقط در systemInstruction، هرگز در نوبت
        val setup = LivePayload.setup("m", "Leda", "fa-IR", LivePayload.systemText(true, strict = true)).toString()
        assertTrue(setup.contains("systemInstruction"))
        assertTrue(LivePayload.systemText(true, strict = true).endsWith(LivePayload.STRICT_FA))
        assertFalse(LivePayload.systemText(true, strict = false).contains(LivePayload.STRICT_FA))
    }

    /** همه‌ی جمله‌های ثابتی که مستقیم گفته می‌شوند (سلام‌ها، «یه لحظه…»، جواب‌های محلی) تمیزند */
    @Test fun cannedSpeechIsClean() {
        val lines = WakeGreeting.ALL.map { it.spoken } + Vary.ACKS + Vary.GOODBYE + (Vary.HEAR + Vary.HERE + Vary.HELLO + Vary.HELLO_HOW).map { it.second } +
            Vary.openedApp("تلگرام").map { it.second } +
            ContextGreeting.raw(ContextGreeting.Ctx(1_000_000_000L, 9, 1L, "علی", "شادمهر", 999_000_000L, "مریم", 999_999_000L, "سفر", 999_999_000L)).map { it.spoken } +
            ContextGreeting.raw(ContextGreeting.Ctx(1_000_000_000L, 23, 1L, formal = true)).map { it.spoken }
        for (l in lines) assertTrue("«$l» ${SpeechGuard.residue(l)}", SpeechGuard.residue(l).isEmpty())
        // عنوان آهنگ با شکلک در سلام نمی‌آید
        val emo = ContextGreeting.raw(ContextGreeting.Ctx(1_000_000_000L, 9, song = "عشق 💔", songAt = 999_000_000L))
        assertTrue(emo.none { it.kind == ContextGreeting.Kind.SONG })
    }

    /** بررسی متن منبع: هیچ مسیر صدا بی پاک‌کننده‌ی نهایی نیست */
    @Test fun sourceScan_everySpeechEntryPointIsGuarded() {
        val dir = listOf(File("src/main/java/ir/dastyar/agent"), File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
        val speaker = File(dir, "Speaker.kt").readText()
        // صدای گوشی: هر tts.speak با forSpeech
        val ttsCalls = Regex("tts\\.speak\\(([^\\n]*)").findAll(speaker).map { it.groupValues[1] }.toList()
        assertTrue(ttsCalls.isNotEmpty())
        for (c in ttsCalls) assertTrue("tts.speak without guard: $c", c.contains("SafeSpeechText.forSpeech"))
        // Live: هر live.speak با Expressive.LIVE.render
        val liveCalls = Regex("live\\.speak\\(([^\\n]*)").findAll(speaker).map { it.groupValues[1] }.toList()
        for (c in liveCalls) assertTrue("live.speak without render: $c", c.contains("Expressive.LIVE.render") || c.startsWith("text,"))
        // ۲.۳۲.۹: اول قانون پرکننده (FillerRule)، بعد همان پاک‌کننده‌ی گفتار
        assertTrue(speaker.contains("FillerRule.strip(text)") && speaker.contains("SafeSpeechText.forSpeechResult(unfilled)"))
        // LivePayload.turn و Expressive با forSpeech
        assertTrue(File(dir, "LiveTts.kt").readText().contains("put(\"text\", SafeSpeechText.forSpeech(text))"))
        val natural = File(dir, "Natural.kt").readText()
        assertEquals(2, Regex("Diacritics\\.forEngine\\(SafeSpeechText\\.forSpeech\\(text\\)").findAll(natural).count())
        // هیچ فایل دیگری مستقیم TextToSpeech.speak صدا نمی‌زند
        val others = dir.walk().filter { it.isFile && it.extension == "kt" && it.name != "Speaker.kt" }
            .filter { Regex("\\btts\\.speak\\(|TextToSpeech\\(").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("direct TTS in $others", others.isEmpty())
    }

    @Test fun leakDetection_findsSpokenToneWords() {
        assertTrue(SafeSpeechText.spokenLeaks("با لحن گرم و صمیمی گفته شود سلام", "سلام").isNotEmpty())
        assertTrue(SafeSpeechText.spokenLeaks("سلام، خوبی؟", "سلام، خوبی؟").isEmpty())
    }

    // ───── سبک حرف زدن
    @Test fun style_detectsColloquialFormalEnglishSlangAndAddress() {
        val c = StyleMirror.features("سارا جون یه آهنگ بذار دیگه داداش", "سارا")!!
        assertTrue(c.colloquial > 0.6)
        assertTrue("داداش" in c.slang)
        assertTrue(c.address.contains("سارا جون"))
        val f = StyleMirror.features("لطفاً بفرمایید آیا امکان پخش آهنگ را دارید", "سارا")!!
        assertTrue(f.colloquial < 0.4); assertTrue(f.polite)
        val e = StyleMirror.features("اوکی play next song please", "سارا")!!
        assertTrue(e.english > 0.5)
        assertEquals(null, StyleMirror.features("آره", "سارا"))

        val p = StyleProfile()
        repeat(3) { p.observe("سارا جون یه آهنگ بذار دیگه داداش", 0.2) }
        assertEquals("", p.promptLine())                       // هنوز کم
        p.observe("داداش اینو واسم بفرست دیگه", 0.2)
        assertTrue(p.ready)
        val line = p.promptLine()
        assertTrue(line, line.contains("خودمانی") && line.contains("«داداش»"))
        assertFalse(p.formal)
        // ذخیره و بازخوانی
        val q = StyleProfile.fromJson(p.toJson())
        assertEquals(p.turns, q.turns); assertEquals(p.slang, q.slang)
        val fp = StyleProfile(); repeat(5) { fp.observe("لطفاً بفرمایید آیا امکان دارد را ارسال نمایید") }
        assertTrue(fp.formal)
        assertTrue(ContextGreeting.raw(ContextGreeting.Ctx(0L, 9, formal = true)).all { !it.shown.contains("بفرما.") && !it.shown.contains("بگو.") })
    }

    @Test fun style_andLearning_onlyFromCleanOwnerTurns() {
        val V = SpeakerVerify.Verdict.VERIFIED; val U = SpeakerVerify.Verdict.UNSURE; val OFF = SpeakerVerify.Verdict.OFF
        assertTrue(StyleMirror.mayLearn(guest = false, typed = false, verdict = V, contaminated = false))
        assertTrue(StyleMirror.mayLearn(guest = false, typed = true, verdict = U, contaminated = true))     // تایپ خود کاربر
        assertTrue(StyleMirror.mayLearn(guest = false, typed = false, verdict = OFF, contaminated = false)) // قفل صدا خاموش
        assertFalse(StyleMirror.mayLearn(guest = true, typed = false, verdict = V, contaminated = false))    // مهمان
        assertFalse(StyleMirror.mayLearn(guest = false, typed = false, verdict = V, contaminated = true))    // روی آهنگ/وسط حرف ولورا
        assertFalse(StyleMirror.mayLearn(guest = false, typed = false, verdict = U, contaminated = false))   // نامطمئن با قفل
        assertFalse(StyleMirror.mayLearn(guest = false, typed = false, verdict = SpeakerVerify.Verdict.REJECTED, contaminated = false))
        assertFalse(StyleMirror.mayLearn(guest = false, typed = false, verdict = V, contaminated = false, replay = true))
    }

    // ───── یادگیری تدریجی حافظه
    @Test fun learnCues_kindsAndRateLimit() {
        assertEquals(LearnCues.Kind.EXPLICIT, LearnCues.kind("یادت باشه مامانم اسمش مریمه", natural = false))
        assertEquals(LearnCues.Kind.NONE, LearnCues.kind("من قهوه‌ی تلخ دوست دارم", natural = false))   // خاموش: فقط صریح
        assertEquals(LearnCues.Kind.SELF, LearnCues.kind("من قهوه‌ی تلخ دوست دارم", natural = true))
        assertEquals(LearnCues.Kind.SELF, LearnCues.kind("خواهرم فردا میاد خونه‌مون", natural = true))
        assertEquals(LearnCues.Kind.VOCAB, LearnCues.kind("وقتی میگم خونه منظورم خونه‌ی مامانمه", natural = true))
        assertEquals(LearnCues.Kind.CORRECTION, LearnCues.kind("نه، منظورم این بود که سمانه", natural = true))
        assertEquals(LearnCues.Kind.NONE, LearnCues.kind("ساعت چنده", natural = true))
        assertTrue(LearnCues.allow(LearnCues.Kind.SELF, 0L, 1000L))
        assertFalse(LearnCues.allow(LearnCues.Kind.SELF, 1000L, 1000L + 60_000L))
        assertTrue(LearnCues.allow(LearnCues.Kind.CORRECTION, 1000L, 1000L + 60_000L))
        assertFalse(LearnCues.allow(LearnCues.Kind.NONE, 0L, 1000L))
    }

    @Test fun memory_learnCorrectDedupe() {
        val f = UserFacts()
        assertEquals(UserFacts.AddResult.ADDED, f.add("کاربر قهوه‌ی تلخ دوست دارد", 1L, FactKind.PREFERENCE))
        // همان واقعیت دوباره: تکراری نمی‌شود
        assertEquals(UserFacts.AddResult.EXISTS, f.add("کاربر قهوه‌ی تلخ دوست دارد", 2L, FactKind.PREFERENCE))
        assertEquals(1, f.items.count { it.kind != FactKind.OUTDATED })
        // اصلاح: نسخه‌ی قدیمی «قدیمی» علامت می‌خورد، تازه اضافه می‌شود
        f.add("خواهر کاربر اسمش سمیه است", 3L)
        assertEquals(UserFacts.AddResult.UPDATED, f.add("خواهر کاربر اسمش سمانه است", 4L, replaces = "خواهر کاربر اسمش سمیه است"))
        assertTrue(f.items.any { it.text.contains("سمیه") && it.kind == FactKind.OUTDATED })
        assertTrue(f.items.any { it.text.contains("سمانه") && it.kind == FactKind.FACT && it.ts == 4L })
        // کلمه‌ی تازه‌ی کاربر
        assertEquals(UserFacts.AddResult.ADDED, f.add("کاربر به خانه‌ی مادرش «خونه» می‌گوید", 5L, FactKind.PREFERENCE))
        // رمز ذخیره نمی‌شود
        assertEquals(UserFacts.AddResult.REJECTED_SENSITIVE, f.add("رمز کارت کاربر ۱۲۳۴ است", 6L))
        assertTrue(LearnCues.VOCAB_RULE.contains("nicknames"))
    }
}
