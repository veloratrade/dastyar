package ir.dastyar.agent

/**
 * «اجرای کارها در پس‌زمینه» (منطق خالص، با تست واحد).
 *  - [musicRoutes]: ترتیب راه‌های پخش؛ اول راه‌هایی که کاربر را از اپی که در آن است بیرون نمی‌برند.
 *  - [returnTo]: بعد از کاری که مجبور شد اپ دیگری را جلو بیاورد، کاربر به همان اپ قبلی برگردد یا نه، و چطور.
 */
object BackgroundPolicy {
    enum class MusicRoute {
        /** پخش‌کننده‌ی داخلی ولورا (فایل‌های خود گوشی): هیچ اپی باز نمی‌شود */
        IN_APP_PLAYER,
        /** اتصال MediaBrowser به سرویس پخش اپ و playFromSearch: اپ جلو نمی‌آید */
        MEDIA_BROWSER,
        /** راه قدیمی: MEDIA_PLAY_FROM_SEARCH / باز کردن اپ (بعدش برگشت خودکار) */
        FOREGROUND_INTENT
    }

    /**
     * @param local موزیک خود گوشی (نه آنلاین)
     * @param haveTracks فایل‌های صوتی خوانده شد (اجازه هست و چیزی پیدا شد)
     * @param namedPlayer کاربر اسم یک پخش‌کننده را آورده («با سامسونگ موزیک پخش کن»)
     * @param hasBrowser اپ مقصد سرویس MediaBrowser دارد
     */
    fun musicRoutes(enabled: Boolean, local: Boolean, haveTracks: Boolean, namedPlayer: Boolean, hasBrowser: Boolean, locked: Boolean = false): List<MusicRoute> {
        val out = ArrayList<MusicRoute>()
        // ۲.۲۹.۳ (گزارش گوشی: «آهنگ گوشی روی صفحه‌ی قفل پخش نشد»): پشت قفل هیچ اپی جلو نمی‌آید (FOREGROUND_INTENT پشت
        // keyguard باز می‌شود و پخش نمی‌کند)، پس راه‌های پس‌زمینه اول‌اند حتی وقتی «اجرای کارها در پس‌زمینه» خاموش است.
        // اپ نام‌برده: MediaBrowser همان اپ، بعد پخش‌کننده‌ی داخلی؛ FOREGROUND_INTENT فقط آخر و فقط بعد از باز کردن قفل (UnlockGate).
        if (locked) {
            if (local && haveTracks && !namedPlayer) return listOf(MusicRoute.IN_APP_PLAYER)
            if (hasBrowser) out.add(MusicRoute.MEDIA_BROWSER)
            if (local && haveTracks) out.add(MusicRoute.IN_APP_PLAYER)
            out.add(MusicRoute.FOREGROUND_INTENT)
            return out
        }
        if (local) {
            // موزیک خود گوشی با پخش‌کننده‌ی داخلی هیچ‌وقت اپ دیگری را باز نمی‌کند
            if (enabled && haveTracks && !namedPlayer) return listOf(MusicRoute.IN_APP_PLAYER)
            if (enabled && hasBrowser) out.add(MusicRoute.MEDIA_BROWSER)
            out.add(MusicRoute.FOREGROUND_INTENT)
            if (haveTracks) out.add(MusicRoute.IN_APP_PLAYER)
            return out.distinct()
        }
        if (enabled && hasBrowser) out.add(MusicRoute.MEDIA_BROWSER)
        out.add(MusicRoute.FOREGROUND_INTENT)
        return out
    }

    /** ۲.۲۹.۳: پشت قفل، FOREGROUND_INTENT فقط بعد از باز کردن قفل (UnlockGate با دلیل گفته‌شده) */
    fun needsUnlock(route: MusicRoute, locked: Boolean): Boolean = locked && route == MusicRoute.FOREGROUND_INTENT

    enum class Return { NONE, RELAUNCH, HOME, OWN_APP }

    /** ابزارهایی که خودِ نتیجه‌شان جلو آمدن یک صفحه است (کاربر می‌خواهد آن را ببیند): برگشت نه. */
    val FOREGROUND_GOAL_TOOLS = setOf("open_url", "camera", "place_call", "smart_call", "pick_file",
        "global_action_home", "global_action_recents", "global_action_notifications", "global_action_quick_settings",
        "global_action_split_screen", "global_action_power_dialog", "global_action_lock_screen")

    /** نام ثبت‌شده‌ی ابزار برای تصمیم برگشت (global_action با نوعش). */
    fun toolKey(name: String, action: String?): String = if (name == "global_action" && !action.isNullOrBlank()) "global_action_$action" else name

    /** درخواست‌هایی که کاربر می‌خواهد خودِ اپ/صفحه را ببیند («تلگرام رو باز کن»، «نشونم بده»). */
    private val seeIntent = Regex("باز ?کن|بازش کن|اجرا کن|نشون ?(م )?بده|نشونم|ببینم|بیار ?بالا|برو (تو|توی|به|داخل)|بریم (تو|توی)|ببرم|open|show me|launch|go to")

    fun wantsToSee(request: String): Boolean = seeIntent.containsMatchIn(FaText.norm(request).lowercase())

    /** سیستم (پنل اعلان، قفل صفحه) جای برگشتن نیست. */
    private fun isSystemSurface(pkg: String) = pkg == "com.android.systemui" || pkg == "android" || pkg.endsWith(".permissioncontroller")

    /**
     * @param origin اپی که کاربر هنگام شروع کار در آن بود (null یعنی معلوم نیست)
     * @param current اپی که الان جلوست
     * @param own پکیج خود ولورا
     * @param launchers پکیج‌های صفحه‌ی اصلی (لانچر)
     * @param tools ابزارهایی که در این کار اجرا شد
     * @param success کار با موفقیت تمام شد
     * @param pendingQuestion ولورا سؤالی پرسیده و کار ادامه دارد
     * @param videoPlayed ویدیو پخش شد (کاربر می‌خواهد ببیند)
     */
    fun returnTo(
        enabled: Boolean, origin: String?, current: String?, own: String, launchers: Set<String>,
        tools: Set<String>, request: String, success: Boolean, pendingQuestion: Boolean,
        callPlaced: Boolean = false, videoPlayed: Boolean = false
    ): Return {
        if (!enabled || origin.isNullOrBlank() || current.isNullOrBlank()) return Return.NONE
        if (origin == current || isSystemSurface(origin)) return Return.NONE
        if (!success || pendingQuestion || callPlaced || videoPlayed) return Return.NONE
        if (tools.isEmpty() || tools.any { it in FOREGROUND_GOAL_TOOLS }) return Return.NONE
        if (wantsToSee(request)) return Return.NONE
        // اپ تازه را خود کاربر جلو آورده (مثلاً وسط کار اپ را عوض کرده)؟ فقط وقتی ولورا اپ‌ها را عوض کرده برگرد
        val switched = tools.any { it in APP_SWITCHING_TOOLS }
        if (!switched) return Return.NONE
        return when {
            origin == own -> Return.OWN_APP
            origin in launchers -> Return.HOME
            else -> Return.RELAUNCH
        }
    }

    /** ابزارهایی که ممکن است اپ دیگری را جلو بیاورند (کار روی اپ دیگر به‌عنوان «وسیله»). */
    val APP_SWITCHING_TOOLS = setOf("open_app", "play_media", "send_message", "set_alarm", "share_file", "tap", "tap_xy", "type_text",
        "long_press", "swipe", "scroll", "global_action_back", "media_control", "pinch", "set_value")
}
