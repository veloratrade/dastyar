package ir.dastyar.agent

import ir.dastyar.agent.schedule.TimeExprFa
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek

/**
 * ۲.۳۰.۱: بازبینی تلفظ کل مسیر گفتار (docs/specs/pronunciation-audit-2.30.1.md).
 * جمله‌های نمونه ← شکل گفتاری مورد انتظار (Live با اِعراب، صدای گوشی بی اِعراب)، اضافه، هم‌نگاره‌ها، و بازبینی همه‌ی رشته‌های گفتاری ثابت.
 */
class PronunciationAuditTest {
    private val K = Diacritics.Mode.KEEP
    private val S = Diacritics.Mode.STRIP
    private fun live(t: String) = Diacritics.forEngine(SpeechPrep.prepare(t), K)
    private fun phone(t: String) = Diacritics.forEngine(SpeechPrep.prepare(t), S)

    // ───── نمونه‌ها: (متن نمایش، گفتار Live، گفتار صدای گوشی)
    private val samples = listOf(
        Triple("ساعت ۷:۳۰ آلارم گذاشتم.", "ساعتِ هفت و نیم آلارم گذاشتم.", "ساعت هفت و نیم آلارم گذاشتم."),
        Triple("اسم مامانت مریمه.", "اسمِ مامانت مریمه.", "اسم مامانت مریمه."),
        Triple("پیام سارا رو فرستادم.", "پیامِ سارا رو فرستادم.", "پیام سارا رو فرستادم."),
        Triple("صفحه اول رو باز کردم.", "صفحه‌یِ اول رو باز کردم.", "صفحه‌ی اول رو باز کردم."),
        Triple("شماره علی رو پیدا کردم.", "شماره‌یِ علی رو پیدا کردم.", "شماره‌ی علی رو پیدا کردم."),
        Triple("صدای زنگ رو بلند کردم.", "صدایِ زنگ رو بلند کردم.", "صدای زنگ رو بلند کردم."),
        Triple("شب بخیر!", "شب بِخِیر!", "شب بخیر!"),                         // «شب بخیر» اضافه ندارد
        Triple("حتما می‌رسه.", "حتماً می‌رسه.", "حتمن می‌رسه."),
        Triple("فعلا تموم شد.", "فعلاً تموم شد.", "فعلن تموم شد."),
        Triple("خدا رو شکر خوبی.", "خدا رو شُکر خوبی.", "خدا رو شکر خوبی."),
        Triple("یه کیلو شکر بخر.", "یه کیلو شِکَر بخر.", "یه کیلو شکر بخر."),
        Triple("کرم ضد آفتاب بخر.", "کِرِم ضد آفتاب بخر.", "کرم ضد آفتاب بخر."),
        Triple("از کرم خدا ناامید نشو.", "از کَرَم خدا ناامید نشو.", "از کرم خدا ناامید نشو."),
        Triple("اول مهر مدرسه‌ها باز می‌شه.", "اول مِهر مدرسه‌ها باز می‌شه.", "اول مهر مدرسه‌ها باز می‌شه."),
        Triple("پایین نامه مهر بزن.", "پایین نامه مُهر بزن.", "پایین نامه مهر بزن."),
        Triple("تیم برد.", "تیم بُرد.", "تیم برد."),
        Triple("کره جنوبی برنده شد.", "کُره جنوبی برنده شد.", "کره جنوبی برنده شد."),
        Triple("نون و کره بخر.", "نون و کَره بخر.", "نون و کره بخر."),
        Triple("صدام رو داری؟", "صِدام رو داری؟", "صدام رو داری؟"),
        Triple("ولورا اینجاست.", "وِلورا اینجاست.", "ولورا اینجاست."),
        Triple("گوشی قفله.", "گوشی قفله.", "گوشی قفله."),                     // گزاره: اضافه نمی‌گیرد
        Triple("صفحه روشنه.", "صفحه روشنه.", "صفحه روشنه."),
        Triple("ساعت هفته.", "ساعت هفته.", "ساعت هفته."),
        Triple("پیام فرستاده شد.", "پیام فرستاده شد.", "پیام فرستاده شد."),
        Triple("آهنگ پخش شد.", "آهنگ پخش شد.", "آهنگ پخش شد."),
        Triple("کرم", "کرم", "کرم"),                                         // بی زمینه دست نمی‌خورد
    )

    @Test fun sampleSentencesSpokenForms() {
        for ((d, l, p) in samples) {
            assertEquals("live: $d", l, live(d))
            assertEquals("phone: $d", p, phone(d))
        }
    }

    @Test fun displayTextStaysPlain() {
        // prepare فقط روی رونوشت گفتاری کار می‌کند؛ متن ورودی تغییر نمی‌کند و رشته‌های نمایش اِعراب ندارند
        val d = "اسم مامانت مریمه."
        SpeechPrep.prepare(d)
        assertEquals("اسم مامانت مریمه.", d)
        assertFalse(TimeExprFa.weekdayFa(DayOfWeek.FRIDAY).any { it in '\u064B'..'\u0652' })
    }

    // ───── اِعراب هرگز جدا خوانده نشود
    @Test fun repairNeverLeavesAnOrphanMark() {
        assertEquals("جمعه‌یِ هفته‌یِ بعد", Diacritics.repair("جمعهِ هفته‌یِ بعد"))       // باگ TimeExprFa ۲.۳۰
        assertEquals("ساعتِ سه‌یِ صبح", Diacritics.repair("ساعتِ سهِ صبح"))
        assertEquals("ساعتِ دویِ صبح", Diacritics.repair("ساعتِ دوِ صبح"))
        assertEquals("ساعتِ دهِ صبح", Diacritics.repair("ساعتِ دهِ صبح"))                 // «ده» با «ه» خوانده‌شده
        assertEquals("ساعتِ نهِ شب", Diacritics.repair("ساعتِ نهِ شب"))
        assertEquals("راهِ خونه", Diacritics.repair("راهِ خونه"))
        assertEquals("سلام", Diacritics.repair("ِسلام"))                                // نشانه‌ی اول متن
        assertEquals("۱۲ دقیقه", Diacritics.repair("۱۲ِ دقیقه"))                       // نشانه بعد از عدد
        assertEquals("آخرش ۱۲۳ه", Diacritics.repair("آخرش ۱۲۳ـه"))                    // کشیده حذف
        assertTrue(Diacritics.repair("مَِن").count { it in '\u064E'..'\u0650' } == 1)
        assertEquals("مَحَلِّ کار", Diacritics.repair("مَحَلِّ کار"))                      // تشدید + حرکت مجاز
        assertEquals("کتاب", Diacritics.repair("کتاَب"))
        assertFalse(Diacritics.repair("کتاَب").contains("اَ"))                          // حرکت روی «ا»ی میانی
        assertEquals("اِمروز", Diacritics.repair("اِمروز"))                              // «اِ»ی اول واژه درست است
        assertEquals("می‌اَندازَم", Diacritics.repair("می‌اَندازَم"))
        for (s in listOf("جمعهِ", "ِسلام", "۱۲ِ", "مَِن", "کتاَب"))
            assertTrue(s, Diacritics.problems(Diacritics.repair(s)).isEmpty())
    }

    @Test fun keepModeForLiveStripModeForPhone() {
        val spoken = "مُنتَظِرِ جَوابِتَم؛ حتماً بِگو. شماره‌یِ علی، صفحهٔ اول."
        val k = Diacritics.forEngine(spoken, K)
        assertTrue(k.contains("مُنتَظِرِ")); assertTrue(k.contains("حتماً"))
        val p = Diacritics.forEngine(spoken, S)
        assertFalse(p.any { it in '\u064B'..'\u0652' || it == '\u0654' })
        assertEquals("منتظر جوابتم؛ حتمن بگو. شماره‌ی علی، صفحه‌ی اول.", p)
        // تنوین با املای آوایی؛ «اً» هیچ‌وقت جدا خوانده نمی‌شود
        assertEquals("واقعن؟ معمولن آره، تقریبن.", Diacritics.forEngine("واقعاً؟ معمولاً آره، تقریباً.", S))
        assertEquals("حتماً", Diacritics.forEngine("حتماً", K))
    }

    @Test fun ezafeAttach() {
        assertEquals("ساعتِ", Ezafe.attach("ساعت"))
        assertEquals("جمعه‌یِ", Ezafe.attach("جمعه"))
        assertEquals("سه‌یِ", Ezafe.attach("سه"))
        assertEquals("دهِ", Ezafe.attach("ده"))
        assertEquals("یازدهِ", Ezafe.attach("یازده"))
        assertEquals("نهِ", Ezafe.attach("نه"))
        assertEquals("دویِ", Ezafe.attach("دو"))
        assertEquals("صدایِ", Ezafe.attach("صدا"))
        assertEquals("صدایِ", Ezafe.attach("صدای"))
        assertEquals("سی‌یِ", Ezafe.attach("سی"))
        assertEquals("باتری‌یِ", Ezafe.attach("باتری"))
        assertEquals("ماهِ", Ezafe.attach("ماه"))
        assertEquals("سرِ", Ezafe.attach("سر"))
        assertEquals("ساعَتِ", Ezafe.attach("ساعَتِ"))                                   // از قبل دارد
    }

    @Test fun cannedSpokenFormsFixedIn2301() {
        // تاریخ امروز: «سهِ مهره» → «سه‌یِ مِهره»
        val (_, sp) = LocalFacts.date(2026, 9, 25, java.util.Calendar.FRIDAY)
        assertTrue(sp, sp.contains("سه‌یِ مِهره"))
        assertTrue(sp, sp.contains("جُمعه"))
        assertTrue(Diacritics.problems(sp).toString(), Diacritics.problems(sp).isEmpty())
        // روزهای هفته / ساعت‌ها با اضافه‌ی درست
        for (d in DayOfWeek.values()) assertTrue(Diacritics.problems(Ezafe.attach(TimeExprFa.weekdaySpoken(d)) + " هَفته").isEmpty())
        for (h in 1..12) { val s = "ساعَتِ ${Ezafe.attach(LocalFacts.words(h))} صُبح"; assertTrue(s, Diacritics.problems(s).isEmpty()) }
    }

    /**
     * بازبینی همه‌ی رشته‌های گفتاریِ ثابت در کد: هر رشته‌ی فارسی که اِعراب دارد (یعنی شکل گفتاری است) نباید نشانه‌ی تنها،
     * کسره‌ی اضافه روی «ه»ی بی‌صدا، حرکت روی «ا»ی میانی یا حرکت دوتایی داشته باشد.
     */
    @Test fun everyHardCodedSpokenStringIsClean() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        val lit = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
        val bad = ArrayList<String>()
        var checked = 0
        root.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            f.readLines().forEachIndexed { i, line ->
                for (m in lit.findAll(line)) {
                    val s = m.groupValues[1]
                    if (s.none { it in '\u064B'..'\u0652' } || !Regex("[\\u0600-\\u06FF]{2}").containsMatchIn(s)) continue
                    if (s.contains("\\u") || s.contains("(?") || s.contains("\\\\s") || s.contains("[^")) continue   // regex
                    checked++
                    val p = Diacritics.problems(s)
                    if (p.isNotEmpty()) bad.add("${f.name}:${i + 1}: «$s» $p")
                }
            }
        }
        assertTrue("checked $checked", checked > 150)
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
