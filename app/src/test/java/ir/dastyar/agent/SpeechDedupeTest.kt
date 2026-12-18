package ir.dastyar.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.16: «هر جمله را دو بار می‌گوید» — بازسازی لاگ واقعی 2.15 (20:57:50 و 20:58:15). */
class SpeechDedupeTest {
    /** شبیه‌سازی مسیر AgentRunner: [say(x), اقدام, finish(speech=x)] در یک نوبت. */
    private fun speaksForTurn(sayText: String, finishMsg: String, finishSpeech: String, fixed: Boolean): Int {
        val d = SpeechDedupe()
        d.newTask()
        var speaks = 0
        // say
        if (!fixed || !d.alreadySaid(sayText)) { speaks++; d.noteSaid(sayText) }
        // finish (بعد از تمام شدن say)
        val repeat = fixed && (d.alreadySaid(finishSpeech.ifBlank { finishMsg }) || d.alreadySaid(finishMsg))
        if (!repeat) speaks++
        return speaks
    }

    @Test fun sayThenFinishSameText_reproducesDoubleSpeak_andFixSpeaksOnce() {
        val x = "باشه، زنگو گذاشتم واسه هفت صبح."
        assertTrue(speaksForTurn(x, x, "", fixed = false) == 2)           // 2.15: دو بار «speak: 33 chars»
        assertTrue(speaksForTurn(x, x, "", fixed = true) == 1)
        // speech اعراب‌دار همان جمله هم تکرار حساب می‌شود
        assertTrue(speaksForTurn(x, x, "باشه، زَنگو گُذاشتَم واسه هَفت صُبح.", fixed = true) == 1)
    }

    @Test fun differentFinalResultStillSpoken() {
        assertTrue(speaksForTurn("دارم تلگرامو باز می‌کنم", "به سارا فرستادم.", "", fixed = true) == 2)
    }

    @Test fun newTaskForgetsPreviousSays() {
        val d = SpeechDedupe()
        d.newTask(); d.noteSaid("باشه، الان پخشش می‌کنم")
        d.newTask()
        assertFalse(d.alreadySaid("باشه، الان پخشش می‌کنم"))
    }

    @Test fun speakerLayerSkipsBackToBackSameText() {
        val d = SpeechDedupe(windowMs = 2500)
        val t = "باشه، زنگو گذاشتم واسه هفت صبح."
        assertFalse(d.shouldSkip(t, 0, speakingNow = false))
        d.started(t)
        assertTrue(d.shouldSkip(t, 100, speakingNow = true))        // هم‌زمان: دو صدا زدن برای یک جواب
        d.finished(t, 4800)
        assertTrue(d.shouldSkip(t, 4900, speakingNow = false))      // بلافاصله بعد از تمام شدن (الگوی لاگ)
        assertFalse(d.shouldSkip(t, 9000, speakingNow = false))     // بعد از یک نوبت شنیدن، تکرار عمدی مجاز است
        assertFalse(d.shouldSkip("یه جمله‌ی دیگه", 4900, speakingNow = false))
    }

    @Test fun legitRepromptAfterListeningIsNotBlocked() {
        val d = SpeechDedupe()
        d.started(TurnFallback.DIDNT_GET_SPOKEN); d.finished(TurnFallback.DIDNT_GET_SPOKEN, 1000)
        // دست‌کم ۳ ثانیه پنجره‌ی گوش دادن بین دو «نفهمیدم»
        assertFalse(d.shouldSkip(TurnFallback.DIDNT_GET_SPOKEN, 1000 + 3500, false))
    }
}
