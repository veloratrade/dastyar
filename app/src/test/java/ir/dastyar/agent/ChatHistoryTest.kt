package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۲.۱۶ §85–§86: تاریخچه‌ی گفت‌وگوها (ChatGPT) و جست‌وجو (تلگرام) — جدول قانون × ورودی */
class ChatHistoryTest {
    private fun m(role: String, t: String, at: Long) = ChatArchive.Msg(role, t, at)
    private val a = ChatArchive.Thread(1000L, listOf(m("user", "سلام، فردا ساعت ۸ برای من زنگ هشدار بذار", 900L), m("assistant", "باشه، هشدار ساعت ۸ گذاشتم.", 950L)))
    private val b = ChatArchive.Thread(5000L, listOf(m("assistant", "بله؟", 4000L), m("user", "به علي زنگ بزن", 4100L), m("assistant", "دارم به علی زنگ می‌زنم.", 4200L)))
    private val c = ChatArchive.Thread(3000L, listOf(m("user", "یه آهنگ آروم پخش کن که خیلی طولانی و قشنگ باشه و صدای پیانو داشته باشه لطفا", 2900L)))

    @Test fun titles() {
        data class R(val t: ChatArchive.Thread, val want: String)
        listOf(
            R(a, "سلام، فردا ساعت ۸ برای من زنگ هشدار بذار"),
            R(b, "به علي زنگ بزن"),                                         // first USER line, not Velora's «بله؟»
            R(c, "یه آهنگ آروم پخش کن که خیلی طولانی و قشن…"),             // trimmed to 40 chars
            R(c.copy(title = "پیانو"), "پیانو"),                              // renamed
            R(ChatArchive.Thread(1L, emptyList()), ChatThreads.FALLBACK_TITLE),
            R(ChatArchive.Thread(1L, listOf(m("assistant", "\n  جانم؟ \nخط دوم", 1L))), "جانم؟"),
        ).forEach { assertEquals(it.want, ChatThreads.title(it.t)) }
    }

    @Test fun listNewestFirst() {
        assertEquals(listOf(b.id, c.id, a.id), ChatThreads.list(listOf(a, b, c)).map { it.id })
        assertEquals(listOf(3, 1, 2), ChatThreads.list(listOf(a, b, c)).map { it.count })
    }

    @Test fun openArchivesCurrentAndContinues() {
        val cur = listOf(m("user", "هوا چطوره؟", 9000L))
        val o = ChatThreads.open(listOf(a, b), cur, 0L, "", a.id, 10_000L)!!
        assertEquals(a.msgs, o.current)
        assertEquals(a.id, o.currentId)
        assertEquals(2, o.archive.size)                       // b + the archived current one
        assertFalse(o.archive.any { it.id == a.id })
        assertTrue(o.archive.any { it.msgs == cur })
        // empty current is not archived
        assertEquals(listOf(b.id), ChatThreads.open(listOf(a, b), emptyList(), 0L, "", a.id, 10_000L)!!.archive.map { it.id })
        assertNull(ChatThreads.open(listOf(a, b), cur, 0L, "", 42L, 10_000L))
        // reopened thread keeps its id and title when archived again
        val again = ChatArchive.archive(emptyList(), o.current, 20_000L, o.currentId, "هشدار")
        assertEquals(a.id, again.single().id); assertEquals("هشدار", ChatThreads.title(again.single()))
    }

    @Test fun renameAndDelete() {
        val r = ChatThreads.rename(listOf(a, b), b.id, "  تماس   با علی ")
        assertEquals("تماس با علی", ChatThreads.title(r.first { it.id == b.id }))
        assertEquals(ChatThreads.title(a), ChatThreads.title(r.first { it.id == a.id }))
        assertEquals(listOf(a.id), ChatThreads.delete(listOf(a, b), b.id).map { it.id })
        assertEquals(2, ChatThreads.delete(listOf(a, b), 77L).size)
    }

    @Test fun archiveIdsStayUnique() {
        var t = emptyList<ChatArchive.Thread>()
        repeat(5) { t = ChatArchive.archive(t, listOf(m("user", "x", 100L)), 1000L + it) }
        assertEquals(5, t.map { it.id }.toSet().size)
        assertTrue(t.size <= ChatArchive.MAX_THREADS)
    }

    @Test fun persianNormalization() {
        data class R(val a: String, val b: String)
        listOf(
            R("علي", "علی"), R("كتاب", "کتاب"), R("می\u200cزنم", "میزنم"), R("سَلام", "سلام"), R("ـسلامـ", "سلام"),
            R("۱۲۳", "123"), R("١٢٣", "123"), R("ساعت  ۸", "ساعت 8"), R("آهنگ", "اهنگ"), R("ABC", "abc"),
            R("می زنم", "میزنم"), R("می\u200cزنم", "می زنم"), R("نیم\u200cفاصله", "نیم فاصله"),   // space = ZWNJ = none (§86)
        ).forEach { assertEquals(it.toString(), FaSearch.key(it.b), FaSearch.key(it.a)) }
    }

    @Test fun matchRangesMapBackToOriginal() {
        val t = "دارم به علی زنگ می‌زنم."
        assertEquals(listOf(8..10), FaSearch.ranges(t, "علي"))
        val r = FaSearch.ranges(t, "میزنم").single()
        assertEquals("می‌زنم", t.substring(r.first, r.last + 1))
        val h = FaSearch.ranges("ساعت ۸ و ساعت 8", "8")
        assertEquals(2, h.size)
        assertTrue(FaSearch.ranges(t, "   ").isEmpty())
    }

    @Test fun snippetHighlights() {
        val long = "اول " + "کلمه ".repeat(30) + "هدف اینجاست " + "پایان ".repeat(30)
        val s = FaSearch.snippet(long, "هدف")!!
        assertTrue(s.text.startsWith("…")); assertTrue(s.text.endsWith("…"))
        assertEquals("هدف", s.text.substring(s.highlights.first().first, s.highlights.first().last + 1))
        assertNull(FaSearch.snippet(long, "ناموجود"))
    }

    @Test fun groupedResults() {
        val hits = FaSearch.search("علی", listOf(a, b, c))
        assertEquals(FaSearch.Kind.CHAT, hits.first().kind)                    // title «به علي زنگ بزن» matches first
        assertEquals(b.id, hits.first().threadId)
        val msgs = hits.filter { it.kind == FaSearch.Kind.MESSAGE }
        assertEquals(listOf(2, 1), msgs.map { it.msgIndex })                     // newest message first
        assertEquals("assistant", msgs.first().role)
        assertTrue(FaSearch.search("", listOf(a, b)).isEmpty())
        assertEquals(2, FaSearch.search("۸", listOf(a, b, c)).count { it.kind == FaSearch.Kind.MESSAGE })
    }

    @Test fun inChatNavigation() {
        val msgs = listOf("علی", "سلام", "به علي زنگ بزن", "ALI", "علی‌رضا")
        val hits = FaSearch.inChat("علی", msgs)
        assertEquals(listOf(0, 2, 4), hits)
        assertEquals("۳ از ۱۲", FaSearch.counter(2, 12))
        assertEquals("نتیجه‌ای نیست", FaSearch.counter(0, 0))
        data class S(val pos: Int, val up: Boolean, val want: Int)
        listOf(S(0, false, 1), S(2, false, 0), S(0, true, 2), S(1, true, 0)).forEach { assertEquals(it.toString(), it.want, FaSearch.step(it.pos, 3, it.up)) }
        assertEquals(0, FaSearch.step(0, 0, true))
    }

    @Test fun recentSearches() {
        var l = emptyList<String>()
        l = RecentSearches.add(l, "علی"); l = RecentSearches.add(l, "هشدار"); l = RecentSearches.add(l, "علي ")
        assertEquals(listOf("علي", "هشدار"), l)                                 // same normalized key moves to the top
        repeat(20) { l = RecentSearches.add(l, "q$it") }
        assertEquals(RecentSearches.MAX, l.size)
        assertEquals(l, RecentSearches.add(l, "   "))
    }

    @Test fun jalaliDate() {
        assertEquals(Triple(1405, 9, 30), JalaliLabel.of(2026, 12, 21))
        assertEquals(Triple(1403, 1, 1), JalaliLabel.of(2024, 3, 20))
    }

    @Test fun spaceZwnjNoneMatchAndMapBack() {
        val t = "فردا می‌زنم بهش"
        listOf("می زنم", "میزنم", "می\u200cزنم").forEach { q ->
            val r = FaSearch.ranges(t, q).single()
            assertEquals(q, "می‌زنم", t.substring(r.first, r.last + 1))
        }
    }

    // §89
    @Test fun dateLabels() {
        val z = java.util.TimeZone.getTimeZone("Asia/Tehran")
        fun at(y: Int, mo: Int, d: Int, h: Int = 12) = java.util.Calendar.getInstance(z).apply { clear(); set(y, mo - 1, d, h, 5) }.timeInMillis
        data class R(val at: Long, val now: Long, val want: String)
        listOf(
            R(at(2026, 12, 21, 9), at(2026, 12, 21, 23), "۰۹:۰۵"),
            R(at(2026, 12, 20, 23), at(2026, 12, 21, 0), "دیروز"),
            R(at(2026, 12, 31, 22), at(2027, 1, 1, 1), "دیروز"),                 // across the Gregorian new year
            R(at(2026, 12, 1), at(2026, 12, 21), "۱۰ آذر"),
            R(at(2025, 12, 1), at(2026, 12, 21), "۱۰ آذر ۱۴۰۴"),                 // another Persian year shows the year
        ).forEach { assertEquals(it.toString(), it.want, ChatThreads.dateLabel(it.at, it.now, z)) }
    }

    @Test fun archiveDateIsLastActivity() {
        val cur = listOf(m("user", "سلام", 500L), m("assistant", "جانم؟", 700L))
        assertEquals(700L, ChatArchive.archive(emptyList(), cur, 10_000L).single().endedAt)
        // reopening and leaving without a new message keeps the thread's place in the list
        val o = ChatThreads.open(listOf(a, b, c), emptyList(), 0L, "", a.id, 99_000L)!!
        val back = ChatArchive.archive(o.archive, o.current, 99_000L, o.currentId, o.currentTitle)
        assertEquals(listOf(b.id, c.id, a.id), ChatThreads.list(back).map { it.id })
        assertEquals(200, ChatArchive.MAX_MSGS); assertEquals(100, ChatArchive.MAX_THREADS)
    }
}
