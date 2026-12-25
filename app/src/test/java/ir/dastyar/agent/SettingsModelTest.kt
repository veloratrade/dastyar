package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ۲.۳۰: فهرست تنظیمات = پیش‌نمایش تأییدشده‌ی v2 (settings_preview.py)، وضعیت‌ها، جستجو. */
class SettingsModelTest {
    private fun root() = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }
    private val script by lazy { root().resolve("design/settings-preview/settings_preview.py").readText() }

    /** موارد تازه یا تغییرکرده‌ی ۲.۳۰ (در گزارش علامت خورده‌اند) */
    private val changed = setOf("ai.natural", "lock.strict", "info.version", "info.turns", "lock.mute", "lock.mutekeep")   // 2.32.47 §146 e

    @Test fun inventoryMatchesApprovedPreview() {
        assertEquals(8, SettingsCatalog.SECTIONS.size)
        assertEquals(58, SettingsCatalog.TOTAL)                       // 2.32.47 §146 e: + «میکروفون خاموش» + «خاموش ماندن پس از راه‌اندازی»
        // before: 56 = ۵۵ پیش‌نمایش + «گفت‌وگوی طبیعی» + ۲.۳۲.۱۴ «متن نوبت‌ها در گزارش» − ۲.۳۲.۱۵ «اعراب‌گذاری کامل» (§73)
        assertEquals(SettingsCatalog.TOTAL, SettingsCatalog.ALL_ITEMS.map { it.id }.toSet().size)
        for (s in SettingsCatalog.SECTIONS) {
            assertTrue(s.title, script.contains("\"${s.title}\", \"${s.desc}\""))
            // هر مورد دقیقاً در یک گروه
            assertEquals(s.items.map { it.id }.sorted(), s.groups.flatMap { it.ids }.sorted())
            for (it in s.items) if (it.id !in changed) assertTrue("${it.id} «${it.title}» / «${it.desc}»", script.contains("(\"${it.title}\", \"${it.desc}\""))
        }
        assertTrue(script.contains("(\"قفل سخت صفحه\""))
        assertEquals("روی قفل فقط آهنگ و کنترل پخش", SettingsCatalog.section("lock").item("lock.strict").desc)
    }

    @Test fun sampleStatesMatchPreviewControls() {
        val e = SettingsEnv.SAMPLE
        // پیش‌نمایش ۵ مورد داشت (بیدارباش «نیاز به دسترسی» با میکروفونِ داده‌شده — داده‌ی نمونه‌ی ناسازگار)؛ برنامه وضعیت واقعی را
        // نشان می‌دهد: با میکروفون و اعلانِ داده‌شده، بیدارباش یک کلید است ⇒ ۴
        assertEquals(4, SettingsState.needTotal(e))
        assertEquals(listOf(0, 0, 0, 2, 1, 1, 0, 0), SettingsCatalog.SECTIONS.map { SettingsState.needCount(it.id, e) })
        assertEquals(Ctrl.Value("ذخیره شده"), SettingsState.ctrl("ai.key", e))
        assertEquals(Ctrl.Value("gemini-4-helium", ltr = true), SettingsState.ctrl("ai.model", e))
        assertEquals(Ctrl.Value("خیلی سریع"), SettingsState.ctrl("ai.speed", e))
        assertEquals(Ctrl.Value("۲۵ قدم"), SettingsState.ctrl("ai.steps", e))
        assertEquals(Ctrl.Need, SettingsState.ctrl("voice.wake", e.copy(micNotif = false)))
        assertEquals(Ctrl.Value("ولورا", dim = true), SettingsState.ctrl("voice.phrase", e))
        assertEquals(Ctrl.Slider(50, "متوسط", dim = true), SettingsState.ctrl("voice.sens", e))
        assertEquals(Ctrl.Slider(85, "۸۵٪"), SettingsState.ctrl("look.bubble", e))
        assertEquals(Ctrl.Sw(false, dim = true), SettingsState.ctrl("lock.speaker", e))
        assertEquals(Ctrl.Value("۱۸ مورد"), SettingsState.ctrl("lock.memview", e))
        assertEquals(Ctrl.Plain("vc87"), SettingsState.ctrl("info.version", e))
        assertEquals("perm", SettingsState.firstNeed(e.copy(micNotif = true)))
    }

    @Test fun realStatesFollowThePhone() {
        val all = SettingsEnv.SAMPLE.copy(a11y = true, files = true, smartCallReady = true, exactAlarm = true)
        assertEquals(0, SettingsState.needTotal(all))
        assertEquals(null, SettingsState.firstNeed(all))
        val noKey = all.copy(hasKey = false)
        assertEquals(Ctrl.Need, SettingsState.ctrl("ai.key", noKey))
        assertEquals("ai", SettingsState.firstNeed(noKey))
        // بیدارباش روشن ⇒ موارد وابسته کم‌رنگ نیستند
        val wake = all.copy(wakeOn = true)
        assertFalse(SettingsState.ctrl("voice.off", wake).isDim)
        assertEquals(Ctrl.Sw(true), SettingsState.ctrl("voice.wake", wake))
        assertEquals(Ctrl.Value("هر بار بپرس"), SettingsState.ctrl("call.sim", all.copy(sim = null)))
        assertEquals(Ctrl.Sw(true), SettingsState.ctrl("lock.strict", all.copy(lockStrict = true)))
    }

    @Test fun searchFiltersTheItems() {
        fun ids(q: String) = SettingsSearch.filter(q).map { it.item.id }
        assertTrue(ids("").isEmpty())
        assertTrue(ids("گوی").contains("voice.orb"))
        assertTrue(ids("بیدارباش").containsAll(listOf("voice.wake", "voice.phrase")))
        assertEquals("voice.wake", ids("بیدارباش").first())                 // تطبیق عنوان اول
        assertTrue(ids("قفل").contains("lock.strict"))
        assertTrue(ids("كليد").contains("ai.key"))                            // ي/ك عربی
        assertTrue(ids("صدای من").contains("lock.speaker"))
        assertTrue(ids("صدای‌من").contains("lock.speaker"))                   // نیم‌فاصله
        assertTrue(ids("پراکسی").contains("ai.proxy"))
        assertTrue(ids("gemini").contains("ai.key"))
        assertTrue(ids("زرافه آبی").isEmpty())
        assertTrue(ids("حافظه").containsAll(listOf("lock.memview", "lock.memclear")))
        // همه‌ی ۵۶ مورد با عنوان خودشان پیدا می‌شوند
        for (it in SettingsCatalog.ALL_ITEMS) assertTrue(it.title, ids(it.title).contains(it.id))
    }
}
