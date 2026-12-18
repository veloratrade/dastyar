package ir.dastyar.agent

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * شروع گفت‌وگوی صوتی بدون میکروفونِ همیشه روشن:
 * از «دستیار پیش‌فرض گوشی» (کشیدن از گوشه / نگه داشتن دکمه)، دوبار زدن دکمه‌ی کناری، یا آیکون «صحبت با دستیار».
 */
class VoiceLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svc = AgentService.instance
        when {
            !Perms.mic(this) || DastyarApp.app.prefs.apiKey.isBlank() || !DastyarApp.app.prefs.onboardingDone ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            svc == null -> {
                Toast.makeText(this, "اول «کنترل صفحه» دستیار را روشن کنید", Toast.LENGTH_LONG).show()
                Perms.openA11y(this)
            }
            else -> svc.startVoiceSession(fromWake = false)
        }
        finish()
        overridePendingTransition(0, 0)
    }
}
