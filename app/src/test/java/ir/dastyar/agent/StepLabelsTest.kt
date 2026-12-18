package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class StepLabelsTest {
    @Test fun stripsLeadingStepLabels() {
        assertEquals("باز کردن تلگرام", StepLabels.clean("قدم ۲: باز کردن تلگرام"))
        assertEquals("باز کردن تلگرام", StepLabels.clean("قدم 3 - باز کردن تلگرام"))
        assertEquals("زدن دکمه‌ی ارسال", StepLabels.clean("(قدم ۴) زدن دکمه‌ی ارسال"))
        assertEquals("پیدا کردن مخاطب", StepLabels.clean("قدم ۱ از ۵: پیدا کردن مخاطب"))
        assertEquals("open settings", StepLabels.clean("Step 2: open settings"))
    }

    @Test fun keepsRealWords() {
        assertEquals("برای قدم زدن برنامه بذار", StepLabels.clean("برای قدم زدن برنامه بذار"))
        assertEquals("قدم زدن رو شروع کن", StepLabels.clean("قدم زدن رو شروع کن"))
        assertEquals("انجام شد.", StepLabels.clean("انجام شد."))
    }

    @Test fun noUserFacingStepLabelInUiOrReplies() {
        assertFalse(StepLabels.maxReached.first.contains("قدم"))
        assertFalse(StepLabels.maxReached.second.contains("قدم"))
        // هیچ رشته‌ی نمایشی «قدم $step» یا «قدم N» در کد اپ نمانده باشد (فقط توضیح‌های کد مجازند)
        val dir = listOf(File("src/main/java/ir/dastyar/agent"), File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
        val bad = Regex("\"[^\"]*قدم\\s*(\\$|[0-9۰-۹])[^\"]*\"")
        dir.listFiles()!!.filter { it.name.endsWith(".kt") }.forEach { f ->
            f.readLines().filter { !it.trimStart().startsWith("//") && !it.trimStart().startsWith("*") }.forEach { line ->
                assertFalse("${f.name}: $line", bad.containsMatchIn(line))
            }
        }
        val res = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
        res?.walkTopDown()?.filter { it.name.endsWith(".xml") }?.forEach { f -> assertFalse(f.path, Regex("قدم\\s*[0-9۰-۹%]").containsMatchIn(f.readText())) }
    }
}
