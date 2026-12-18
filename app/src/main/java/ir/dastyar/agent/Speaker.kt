package ir.dastyar.agent

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** خواندن پاسخ‌ها با TextToSpeech. متن‌ها از طرف مدل اعراب‌گذاری‌شده می‌آیند تا تلفظ درست باشد. */
class Speaker(context: Context, private val prefs: Prefs) {
    private var ready = false
    private var queued: String? = null
    var languageAvailable = true
        private set

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            applyLanguage()
            queued?.let { speak(it) }
            queued = null
        }
    }

    fun applyLanguage() {
        val loc = if (prefs.language.startsWith("fa")) Locale("fa", "IR") else Locale.US
        val r = tts.setLanguage(loc)
        languageAvailable = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setSpeechRate(prefs.speechRate)
    }

    fun speak(text: String) {
        if (text.isBlank()) return
        if (!ready) { queued = text; return }
        applyLanguage()
        // ایموجی و نشانه‌های اضافی را حذف کن؛ اعراب (U+064B..U+0652) حفظ می‌شود
        val clean = text.replace(Regex("[\\p{So}\\p{Cn}*_#`]"), " ")
        tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "dastyar-${System.currentTimeMillis()}")
    }

    fun stop() { if (ready) tts.stop() }
    fun shutdown() { tts.shutdown() }
}
