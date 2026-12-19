package ir.dastyar.agent

import ir.dastyar.agent.schedule.ScheduleIntent
import ir.dastyar.agent.schedule.ScheduledCallPolicy
import ir.dastyar.agent.schedule.SimPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

/** hark-fixes: مخاطب نسبی، دنباله‌ی سیم، تاریخچه‌ی بی‌حافظه، سیم جایگزین کار زمان‌بندی‌شده */
class HarkFixesTest {
    @Before fun wake() { WakeName.phrase = "سارا" }

    private fun c(vararg names: String) = names.mapIndexed { i, n -> ContactMatch.Contact(n, "k$i") }

    @Test fun relationTypesMatchAndroidConstants() {
        // ContactsContract.CommonDataKinds.Relation: TYPE_MOTHER=8 (۶ = TYPE_FRIEND)، FATHER=5، BROTHER=2، SISTER=13، SPOUSE=14
        assertEquals(Relation.Kind.MOTHER, Relation.kindOfType(8))
        assertNull(Relation.kindOfType(6))
        assertEquals(Relation.Kind.FATHER, Relation.kindOfType(5))
        assertEquals(Relation.Kind.SPOUSE, Relation.kindOfType(4))
        assertEquals(Relation.Kind.SPOUSE, Relation.kindOfType(10))
        assertNull(Relation.kindOfType(0))
    }

    @Test fun relationWords() {
        val exp = mapOf(
            "مادر" to Relation.Kind.MOTHER, "مادرم" to Relation.Kind.MOTHER, "مامانم" to Relation.Kind.MOTHER, "مامی" to Relation.Kind.MOTHER, "ننه" to Relation.Kind.MOTHER,
            "mom" to Relation.Kind.MOTHER, "مادر جان" to Relation.Kind.MOTHER, "مادرعزیزم" to Relation.Kind.MOTHER, "مامان جونم" to Relation.Kind.MOTHER, "مامانمو" to Relation.Kind.MOTHER,
            "بابام" to Relation.Kind.FATHER, "دد" to Relation.Kind.FATHER, "dad" to Relation.Kind.FATHER,
            "آبجی" to Relation.Kind.SISTER, "داداشم" to Relation.Kind.BROTHER,
            "خانمم" to Relation.Kind.SPOUSE, "شوهرم" to Relation.Kind.SPOUSE, "عشقم" to Relation.Kind.SPOUSE, "همسرم" to Relation.Kind.SPOUSE,
            "مادربزرگم" to Relation.Kind.GRANDMOTHER, "مامان‌بزرگ" to Relation.Kind.GRANDMOTHER, "بی‌بی" to Relation.Kind.GRANDMOTHER,
            "پدربزرگ" to Relation.Kind.GRANDFATHER, "بابابزرگ" to Relation.Kind.GRANDFATHER, "آقاجون" to Relation.Kind.GRANDFATHER,
            "خاله‌م" to Relation.Kind.AUNT_MATERNAL, "عمه" to Relation.Kind.AUNT_PATERNAL, "دایی" to Relation.Kind.UNCLE_MATERNAL, "عموم" to Relation.Kind.UNCLE_PATERNAL)
        for ((q, k) in exp) assertEquals(q, k, Relation.of(q))
        assertNull(Relation.of("مریم"))
        assertNull(Relation.of("مادرزن"))
    }

    @Test fun motherAnyFormFindsSingleMotherContact() {
        for (saved in listOf("مادرم", "مامان", "مادر", "مامان جون", "Mom", "Mother", "مامانی"))
            for (q in listOf("مادر", "مادرم", "مامان", "مامانم", "مامی", "مادر جان", "mom")) {
                val r = ContactMatch.rank(q, c(saved, "مریم", "مامان بزرگ", "علی"))
                assertEquals("«$q» vs «$saved»", ContactMatch.Kind.STRONG, r.kind)
                assertEquals("«$q» vs «$saved»", saved, r.best!!.c.name)
            }
    }

    @Test fun severalMotherLikeContactsAsk() {
        val r = ContactMatch.rank("مادر", c("Mom", "مادرم", "مامان", "سارا"))
        assertEquals(ContactMatch.Kind.CANDIDATES, r.kind)
        assertEquals(3, r.ranked.size)
    }

    @Test fun grandAndAuntsAndSpouse() {
        val cs = c("مامان بزرگ", "آقاجون", "خاله مریم", "خاله زهرا", "دایی رضا", "عشقم", "مامان")
        assertEquals("مامان بزرگ", ContactMatch.rank("مادربزرگم", cs).let { assertEquals(ContactMatch.Kind.STRONG, it.kind); it.best!!.c.name })
        assertEquals("آقاجون", ContactMatch.rank("پدربزرگ", cs).best!!.c.name)
        assertEquals(ContactMatch.Kind.CANDIDATES, ContactMatch.rank("خاله", cs).kind)
        assertEquals("دایی رضا", ContactMatch.rank("داییم", cs).best!!.c.name)
        assertEquals("عشقم", ContactMatch.rank("خانمم", cs).best!!.c.name)
        // «مامان» نباید مامان‌بزرگ را بگیرد
        assertEquals("مامان", ContactMatch.rank("مامانم", cs).best!!.c.name)
    }

    @Test fun normalizationArabicLettersAndDigits() {
        assertEquals(ContactMatch.Kind.STRONG, ContactMatch.rank("علي رضايي", c("علی رضایی", "مریم")).kind)
        assertEquals(ContactMatch.Kind.STRONG, ContactMatch.rank("علی ۲", c("علی 2", "مریم")).kind)
        assertEquals(ContactMatch.Kind.STRONG, ContactMatch.rank("مريم جان", c("مریم", "خاله مریم")).kind)
    }

    @Test fun simFollowUps() {
        for ((t, n) in listOf("با سیم‌کارت دو تماس بگیر" to 2, "با سیم دو بگیرش" to 2, "سیم دوم" to 2, "با خط یک بزن" to 1, "با سیم ۲ زنگ بزن" to 2, "سیمکارت دوم" to 2)) {
            val f = CallFollowUp.parse(t)
            assertTrue("$t → $f", f is CallFollowUp.Kind.WithSim && (f.ref as SimChoice.Ref.Slot).n == n)
        }
        assertTrue(CallFollowUp.parse("با ایرانسل بگیر").let { it is CallFollowUp.Kind.WithSim && it.ref == SimChoice.Ref.Carrier("ایرانسل") })
        assertTrue(CallFollowUp.parse("این بار با همراه اول بزنش").let { it is CallFollowUp.Kind.WithSim && it.ref == SimChoice.Ref.Carrier("همراه اول") })
        assertEquals(CallFollowUp.Kind.Redial, CallFollowUp.parse("دوباره زنگ بزن"))
        assertEquals(CallFollowUp.Kind.Redial, CallFollowUp.parse("یه بار دیگه بگیرش"))
        for (t in listOf("دو", "دومی", "نه", "به بابا زنگ بزن", "با سیم دو به بابا زنگ بزن", "دوباره آهنگ بذار")) assertNull(t, CallFollowUp.parse(t))
        assertTrue(CallFollowUp.valid(1000L, 1000L + 60_000L))
        assertTrue(!CallFollowUp.valid(1000L, 1000L + CallFollowUp.WINDOW_MS + 1))
    }

    @Test fun simAnswerWithCallVerb() {
        // جواب «با کدوم سیم‌کارت؟» با فعل: قبلاً «تماس» جواب را باطل می‌کرد
        assertEquals(SimChoice.Ref.Slot(2), SimChoice.parseAnswer("با سیم‌کارت دو تماس بگیر"))
        assertEquals(SimChoice.Ref.Slot(1), SimChoice.parseAnswer("سیم یک"))
    }

    @Test fun callWithSimInSameSentence() {
        val a = ScheduleIntent.analyze("به مامان با سیم دو زنگ بزن", LocalDateTime.of(2026, 12, 19, 19, 12))
        assertEquals("مامان", a.immediate?.who)
        assertEquals(SimChoice.Ref.Slot(2), a.sim)
    }

    @Test fun chatHistoryWithoutMemory() {
        val now = 10_000_000L
        val msgs = listOf(
            ChatMessage("user", "قدیمی", now - 3_600_000L), ChatMessage("assistant", "جواب قدیمی", now - 3_590_000L),
            ChatMessage("user", "به مامان زنگ بزن", now - 60_000L), ChatMessage("assistant", "دارم به مامان زنگ می‌زنم.", now - 55_000L),
            ChatMessage("user", "با سیم‌کارت دو تماس بگیر", now))
        val p = ChatHistory.pairs(msgs, now, "با سیم‌کارت دو تماس بگیر")
        assertEquals(listOf("به مامان زنگ بزن" to "دارم به مامان زنگ می‌زنم."), p)
    }

    private fun sim(slot: Int) = SimChoice.Sim(slot, slot, if (slot == 1) "همراه اول" else "ایرانسل", "comp", "acc$slot")

    @Test fun scheduledCallSimFallback() {
        val sims = listOf(sim(2), sim(1))
        assertEquals(1, SimPolicy.fallback(sims, null)!!.slot)
        assertEquals(2, SimPolicy.fallback(sims, sim(2))!!.slot)
        assertEquals(1, SimPolicy.fallback(sims, SimChoice.Sim(3, 3, "", "comp", "gone"))!!.slot)
        assertNull(SimPolicy.fallback(emptyList(), null))
        assertTrue(SimPolicy.fallbackNote("سیم ۱").contains("سیم ۱"))
        // سیم جایگزین ⇒ پیش‌بررسی دیگر NO_DEFAULT_SIM نمی‌دهد (Probe با sim=OK)
        val p = ScheduledCallPolicy.Probe(true, true, true, false, SimPolicy.Verdict.OK)
        assertEquals(SimPolicy.Verdict.OK, p.sim)
    }
}
