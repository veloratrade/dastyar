package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۰: گفت‌وگوی طبیعی، حافظه‌ی ساختاری، تلفظ، صدای احساسی (docs/specs/plan-2.30.md) */
class NaturalTalkTest {
    // ───────── لحن
    @Test fun neverLaughAtPainFearOrSadness() {
        for (u in listOf("مامانم فوت کرد", "می‌ترسم تنهایی برم", "خیلی درد دارم", "حالم بده", "عصبانی‌ام از دستش")) {
            val g = ToneGuard()
            val t = g.decide(Tone.AMUSED, u)
            assertTrue("$u → $t", t in setOf(Tone.GENTLE, Tone.REASSURING, Tone.FIRM_CALM))
            assertNotEquals(Tone.CHEERFUL, ToneGuard().decide(Tone.CHEERFUL, u))
        }
    }

    @Test fun laughIsRareAndFollowsJokes() {
        val g = ToneGuard()
        assertEquals(Tone.AMUSED, g.decide(Tone.AMUSED, "یه جوک بگو خخخ"))
        // خنده‌ی پشت‌سرهم ⇒ فقط لبخند
        assertEquals(Tone.CHEERFUL, g.decide(Tone.AMUSED, "یکی دیگه بگو"))
        assertEquals(Tone.CHEERFUL, g.decide(Tone.AMUSED, "باز هم"))
        g.decide(null, "ساعت چنده"); g.decide(null, "آلارم بذار")
        assertEquals(Tone.AMUSED, g.decide(Tone.AMUSED, "هههه خیلی باحال بود"))
    }

    @Test fun continuityFromSeriousToLaughNeedsAJoke() {
        val g = ToneGuard()
        assertEquals(Tone.GENTLE, g.decide(null, "دلم گرفته"))
        assertEquals(Tone.WARM, g.decide(Tone.AMUSED, "باشه ممنون"))
    }

    @Test fun moodWithoutModelTone() {
        assertEquals(Tone.REASSURING, ToneGuard().decide(null, "نگرانم نکنه دیر برسم"))
        assertEquals(Tone.CHEERFUL, ToneGuard().decide(null, "قبول شدم!"))
        assertEquals(Tone.NEUTRAL, ToneGuard().decide(null, "ساعت چنده؟"))
        assertEquals(Tone.SERIOUS, ToneGuard().decide(Tone.SERIOUS, "قرارداد رو بخون"))
    }

    @Test fun liveGetsOnlyTheTextNeverADirectionNote() {
        // ۲.۳۰.۱: باگ گوشی — یادداشت لحن «⟦…⟧» بلند خوانده می‌شد. حالا هیچ لحنی به متن نمی‌چسبد.
        for (t in Tone.values()) {
            val s = Expressive.LIVE.render("باشه، فردا ساعت هفت بیدارت می‌کنم.", t)
            assertEquals("باشه، فردا ساعت هفت بیدارت می‌کنم.", s)
            assertFalse(s.contains("⟦")); assertFalse(s.contains("لحن")); assertFalse(s.contains("گرم و صمیمی"))
        }
        assertEquals("سلام", Expressive.PLAIN.render("⟦گرم و صمیمی، با لبخند ملایم⟧ سلام", Tone.AMUSED))
        // قاعده‌ی سیستم (یک بار): لحن را خودش انتخاب کند، هرگز به زبان نیاورد، صدا عوض نشود
        assertTrue(Expressive.LIVE_RULE.contains("خودت از معنی"))
        assertTrue(Expressive.LIVE_RULE.contains("هرگز دستورالعمل، لحن یا حالت گفتن را به زبان نیاور"))
        assertTrue(Expressive.LIVE_RULE.contains("صدایت را عوض نکن"))
        assertFalse(Expressive.LIVE_RULE.contains("⟦"))
    }

    @Test fun textLaughIsRemovedFromSpeech() {
        val (a, la) = Expressive.scrubTextLaugh("هاها، این خیلی باحال بود 😂")
        assertFalse(a.contains("😂")); assertTrue(la)
        val (b, lb) = Expressive.scrubTextLaugh("haha ok fine")
        assertTrue(lb); assertFalse(b.lowercase().contains("haha"))
        val (c, lc) = Expressive.scrubTextLaugh("خخخخ عالیه")
        assertTrue(lc); assertEquals("عالیه", c)
        val (d, ld) = Expressive.scrubTextLaugh("باشه، آلارمو گذاشتم.")
        assertFalse(ld); assertEquals("باشه، آلارمو گذاشتم.", d)
        val (e, le) = Expressive.scrubTextLaugh("چه جالب (خنده)")
        assertTrue(le); assertEquals("چه جالب", e)
    }

    // ───────── گفت‌وگوی طبیعی
    @Test fun stockPhrasesTrimmed() {
        assertEquals("آلارمو واسه هفت گذاشتم.", NaturalTalk.trimStock("حتماً! آلارمو واسه هفت گذاشتم."))
        assertEquals("پیامو فرستادم.", NaturalTalk.trimStock("پیامو فرستادم. چطور می‌تونم کمکت کنم؟"))
        assertEquals("حتماً!", NaturalTalk.trimStock("حتماً!"))                 // چیزی نمی‌ماند ⇒ دست نمی‌خورد
        assertEquals("البته که می‌شه.", NaturalTalk.trimStock("البته که می‌شه."))  // «البته که» عبارت کلیشه‌ای اول نیست
        assertTrue(NaturalTalk.promptBlock().contains("tone"))
        assertTrue(NaturalTalk.promptBlock().contains("هرگز چیزی را که آن‌جا نیست"))
    }

    // ───────── ارجاع به گذشته
    @Test fun pastReferencesFoundOrAskInsteadOfInventing() {
        val now = 10L * 86_400_000L
        val turns = listOf(
            MemTurn(now - 2 * 86_400_000L, "پروژه‌ی سایت فروشگاه رو با علی شروع کردیم", "باشه، یادم می‌مونه پروژه‌ی سایت فروشگاه."),
            MemTurn(now - 86_400_000L, "تصمیم گرفتیم جلسه رو بذاریم سه‌شنبه", "باشه، جلسه سه‌شنبه."),
            MemTurn(now - 3600_000L, "آهنگ بذار", "پخش شد."))
        assertTrue(PastReference.detect("همون پروژه قبلی رو ادامه بدیم"))
        assertTrue(PastReference.detect("یادت هست چی تصمیم گرفتیم؟"))
        assertTrue(PastReference.detect("مثل دفعه قبل"))
        assertFalse(PastReference.detect("آهنگ بذار"))
        val p = PastReference.find("همون پروژه قبلی رو ادامه بدیم", turns, emptyList(), "", now)
        assertTrue(p.first().text.contains("سایت فروشگاه"))
        val d = PastReference.find("یادت هست چی تصمیم گرفتیم؟", turns, emptyList(), "", now)
        assertTrue(d.first().text.contains("سه‌شنبه"))
        val none = PastReference.find("مثل دفعه قبل کیک شکلاتی سفارش بده", turns.take(1), emptyList(), "", now)
        assertTrue(none.isEmpty())
        assertTrue(PastReference.note(none, now).contains("حدس نزن"))
    }

    // ───────── حافظه‌ی ساختاری
    @Test fun correctionsOutdateOldFactsAndKindsAreKept() {
        val f = UserFacts()
        assertEquals(UserFacts.AddResult.ADDED, f.add("خواهرِ کاربر اسمش سمیه است", 1L))
        assertEquals(UserFacts.AddResult.UPDATED, f.add("خواهرِ کاربر اسمش سمانه است", 2L, replaces = "خواهرِ کاربر اسمش سمیه است"))
        assertEquals(FactKind.OUTDATED, f.items.first { it.text.contains("سمیه") }.kind)
        assertEquals(FactKind.FACT, f.items.first { it.text.contains("سمانه") }.kind)
        f.add("کاربر چای را بدون شکر دوست دارد", 3L, FactKind.PREFERENCE)
        f.add("کاربر این هفته در شیراز است", 4L, FactKind.TEMPORARY, days = 3)
        val block = f.block(500, now = 5L)
        assertTrue(block.contains(FactKind.PREFERENCE.fa)); assertTrue(block.contains(FactKind.TEMPORARY.fa)); assertTrue(block.contains(FactKind.OUTDATED.fa))
        // ترتیب: قدیمی‌ها بعد از واقعیت‌ها
        assertTrue(block.indexOf("سمانه") < block.indexOf("سمیه"))
        // موقت منقضی
        assertTrue(f.purge(4L + 4 * 86_400_000L))
        assertFalse(f.items.any { it.text.contains("شیراز") })
        // JSON رفت و برگشت + سازگاری با قالب قدیمی
        val g = UserFacts.fromJson(f.toJson())
        assertEquals(f.items, g.items)
        val old = UserFacts.fromJson("[{\"t\":\"مامانِ کاربر اسمش مریمه\",\"ts\":5}]")
        assertEquals(FactKind.FACT, old.items.single().kind)
        assertEquals("چیزهایی که کاربر خودش گفته (حافظه‌ی بلندمدت):\n- مامانِ کاربر اسمش مریمه", old.block(100))
    }

    @Test fun typedExtractionParses() {
        val t = FactCues.parseTyped("```json\n[{\"fact\":\"کاربر دیگر گیاه‌خوار نیست\",\"kind\":\"fact\",\"replaces\":\"کاربر گیاه‌خوار است\"},{\"fact\":\"کاربر تا جمعه مهمان دارد\",\"kind\":\"temporary\",\"days\":4},\"کاربر قهوه دوست دارد\",{\"fact\":\"x\"}]\n```")
        assertEquals(3, t.size)
        assertEquals("کاربر گیاه‌خوار است", t[0].replaces)
        assertEquals(FactKind.TEMPORARY, t[1].kind); assertEquals(4, t[1].days)
        assertEquals(FactKind.FACT, t[2].kind)
        assertTrue(FactCues.promptTyped("x", "y", listOf("a")).contains("Never invent"))
        assertTrue(CorrectionCue.detect("نه، اسمش سمانه‌ست"))
        assertTrue(CorrectionCue.detect("من دیگه گیاه‌خوار نیستم"))
        assertFalse(CorrectionCue.detect("آهنگ بذار"))
    }

    // ───────── تلفظ و متن گفتاری
    @Test fun speechTextIsSeparateAndPersian() {
        val d = "ساعت ۷:۳۰ با WhatsApp به علی پیام دادم؛ حتما می‌رسه. باتری ۸۵٪ه."
        val s = SpeechPrep.prepare(d)
        assertTrue(s, s.contains("هفت و نیم")); assertTrue(s.contains("واتس‌اَپ")); assertTrue(s.contains("حتماً"))
        assertTrue(s.contains("هشتاد و پنج درصد")); assertFalse(s.contains("WhatsApp"))
        // عربی‌نویسی ی/ک
        assertEquals("کیک", SpeechPrep.prepare("كيك"))
        assertEquals("هزار و چهارصد و چهار", SpeechPrep.numberWords(1404))
        assertEquals("دویست و پنجاه هزار", SpeechPrep.numberWords(250_000))
        // لینک خوانده نمی‌شود
        assertEquals("این لینک رو ببین", SpeechPrep.prepare("این https://x.y/z رو ببین"))
    }

    @Test fun homographsOnlyWithContext() {
        assertTrue(SpeechPrep.prepare("مسابقه‌ی کشتی امشبه").contains("کُشتی"))
        assertTrue(SpeechPrep.prepare("کشتی از بندر حرکت کرد").contains("کِشتی"))
        assertTrue(SpeechPrep.prepare("خدا رو شکر").contains("شُکر"))
        assertTrue(SpeechPrep.prepare("کرم ضد آفتاب بخر").contains("کِرِم"))
        // بی زمینه: دست نمی‌خورد
        assertEquals("کرم", SpeechPrep.prepare("کرم"))
        // داخل واژه‌ی دیگر دست نمی‌خورد
        assertEquals("گلدان", SpeechPrep.prepare("گلدان"))
    }

    @Test fun userPronunciationWins() {
        val dict = PronunciationDict(); dict.put("ولورا", "وِلُورا"); dict.put("Hark", "هارک")
        assertTrue(SpeechPrep.prepare("من ولورا هستم", dict).contains("وِلُورا"))
        assertEquals(PronunciationDict.decode(dict.encode()).user, dict.user)
        assertEquals(0, PronunciationDict.decode("not json").user.size)
    }

    @Test fun pronunciationCorrectionsAreRecognised() {
        assertEquals("ولورا" to "وِلورا", PronunciationLearn.parse("ولورا رو وِلورا بخون"))
        assertEquals("کشتی" to "کُشتی", PronunciationLearn.parse("کشتی رو «کُشتی» بگو"))
        assertEquals("مهسا" to "مَهسا", PronunciationLearn.parse("تلفظ درست مهسا: مَهسا"))
        assertEquals("ولورا" to "وِلورا", PronunciationLearn.parse("وَلورا نه، وِلورا بگو"))
        // دستورهای عادی تلفظ حساب نمی‌شوند
        assertNull(PronunciationLearn.parse("سلام رو به علی بگو"))
        assertNull(PronunciationLearn.parse("پیام رو بلند بخون"))
        assertNull(PronunciationLearn.parse("آهنگ بذار"))
        assertTrue(PronunciationLearn.reply("ولورا", "وِلورا").first.contains("از این به بعد"))
    }
}
