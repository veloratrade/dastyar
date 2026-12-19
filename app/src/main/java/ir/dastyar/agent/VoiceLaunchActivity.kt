package ir.dastyar.agent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * شروع گفت‌وگوی صوتی بدون میکروفونِ همیشه روشن:
 * از «دستیار پیش‌فرض گوشی» (کشیدن از گوشه / نگه داشتن دکمه)، یا دکمه‌ی کناری وقتی ولورا «دستیار دیجیتال پیش‌فرض» است (۲.۲۹.۴: آیکون جدای «صحبت با ولورا» از لانچر برداشته شد).
 * همچنین دکمه‌ی «صحبت با ولورا» در اعلان‌ها (وسط موزیک): موزیک آرام می‌شود و ولورا گوش می‌دهد.
 */
class VoiceLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val svc = AgentService.instance
        when {
            !Perms.mic(this) || DastyarApp.app.prefs.apiKey.isBlank() || !DastyarApp.app.prefs.onboardingDone ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            svc == null -> {
                Toast.makeText(this, "اول «کنترل صفحه» ولورا را روشن کنید", Toast.LENGTH_LONG).show()
                Perms.openA11y(this)
            }
            // همیشه با آرام کردن موزیکِ در حال پخش (اگر هست)
            else -> svc.talkNow()
        }
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_TALK = "talk"
        fun talkIntent(ctx: Context): Intent = Intent(ctx, VoiceLaunchActivity::class.java)
            .putExtra(EXTRA_TALK, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}
