package ir.dastyar.agent

import android.app.Application

/** نمونه‌های مشترک بین اپ و سرویس‌ها. */
class DastyarApp : Application() {
    val prefs by lazy { Prefs(this) }
    val speaker by lazy { Speaker(this, prefs) }
    val chat by lazy { ChatStore(prefs) }

    override fun onCreate() {
        super.onCreate()
        app = this
    }

    companion object {
        lateinit var app: DastyarApp
            private set
    }
}
