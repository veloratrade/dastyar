package ir.dastyar.agent

/**
 * ۲.۲۹.۳: یک منبع حقیقت برای «صفحه‌ی اصلی ولورا همین حالا جلوی کاربر است» (MainActivity.onResume/onPause).
 * قبلاً تصمیم گوی شناور با `rootInActiveWindow` گرفته می‌شد و بیدارباش اصلاً شرطی نداشت ← دو گوی هم‌زمان (گزارش ۲.۲۹.۲).
 */
object VeloraUi {
    @Volatile var foreground = false
        private set
    /** شنونده‌ها (AgentService) برای دست‌به‌دست کردن گوی وقتی کاربر وسط گفت‌وگو بیرون می‌رود یا برمی‌گردد */
    val listeners = java.util.concurrent.CopyOnWriteArraySet<(Boolean) -> Unit>()

    fun setForeground(v: Boolean) {
        if (foreground == v) return
        foreground = v
        listeners.forEach { try { it(v) } catch (_: Throwable) {} }
    }

    /** گوی شناور (OrbStage) فقط وقتی صفحه‌ی اصلی جلو نیست */
    fun showOverlay(): Boolean = OverlayPolicy.showOverlay(foreground)
}

/** منطق خالص گوی‌ها (با تست): دقیقاً یک گوی برای هر بیدار شدن. */
object OverlayPolicy {
    fun showOverlay(appForeground: Boolean): Boolean = !appForeground

    /** کاربر وسط گفت‌وگو/کار جابه‌جا شد: گوی شناور چه کند؟ */
    enum class Handover { NONE, SHOW_OVERLAY, HIDE_OVERLAY }
    fun handover(nowForeground: Boolean, sessionActive: Boolean, taskRunning: Boolean, speaking: Boolean): Handover {
        val busy = sessionActive || taskRunning || speaking
        if (!busy) return Handover.NONE
        return if (nowForeground) Handover.HIDE_OVERLAY else Handover.SHOW_OVERLAY
    }
}

/**
 * اُرب وسط صفحه‌ی اصلی بیرون باشد یا در سربرگ (منطق خالص، با تست).
 * ۲.۲۹.۲ اُرب را تا پایان کل گفت‌وگو (تا ۲ دقیقه سکوت) بیرون نگه می‌داشت و پرده‌اش همه‌ی لمس‌ها را می‌خورد.
 * حالا: بیرون فقط وقتی نوبتی واقعاً در جریان است (گوش دادنِ نوبت اول، گوش دادن بعد از شروع حرف کاربر، فکر کردن،
 * صحبت کردن). وقتی نوبت تمام شد و گفت‌وگو فقط منتظر حرف بعدی است، به سربرگ برمی‌گردد (وضعیت سربرگ «دارم گوش می‌دم…» می‌ماند).
 */
object OrbPresence {
    fun out(state: String, awaitingFollowUp: Boolean): Boolean = when (state) {
        "thinking", "speaking" -> true
        "listening" -> !awaitingFollowUp
        else -> false
    }

    /** متن وضعیت سرویس وقتی کاربر واقعاً شروع به حرف زدن کرد (AgentService: onSpeechStart) */
    const val SPEECH_ONSET_TEXT = "دارم گوش می‌دم…"

    /**
     * انتظار برای حرف بعدی؟ [prev] وضعیت قبلی، [state]/[text] وضعیت تازه. «listening» بعد از «speaking»/«thinking» (پایان نوبت)
     * یعنی انتظار؛ «listening» با متن شروع حرف یعنی نوبت تازه. [fresh] = گفت‌وگو تازه شروع شد (دکمه/بیدارباش/میان‌بر).
     */
    fun awaiting(prevAwaiting: Boolean, prev: String, state: String, text: String, fresh: Boolean): Boolean = when {
        fresh -> false
        state != "listening" -> false
        text.trim() == SPEECH_ONSET_TEXT -> false
        prev == "speaking" || prev == "thinking" -> true
        else -> prevAwaiting
    }
}

/** تپ روی اُرب بزرگ (منطق خالص، با تست). ۲.۲۹.۲ در حالت «فکر کردن» هیچ کاری نمی‌کرد. */
object OrbTap {
    enum class Action { STOP_SPEAKING, END_SESSION, STOP_TASK, START }
    fun decide(speaking: Boolean, sessionActive: Boolean, voiceState: String, taskRunning: Boolean): Action = when {
        speaking -> Action.STOP_SPEAKING
        sessionActive && voiceState == "thinking" && taskRunning -> Action.STOP_TASK
        sessionActive -> Action.END_SESSION
        else -> Action.START
    }
}

/**
 * دیسک پخش و کارت آهنگ (منطق خالص، با تست). ۲.۲۹.۲: کارت آهنگ هنگام پخش هیچ کاری نمی‌کرد و دیسک برای پخش‌کننده‌ی
 * مکث‌شده‌ی اپ دیگر (Spotify/YouTube Music…) به‌جای ادامه، «یه آهنگ از گوشی پخش کن» اجرا می‌کرد.
 */
object MusicTap {
    enum class Action {
        /** پخش‌کننده‌ی ولورا: pause/resume */
        OWN_TOGGLE,
        /** اپ دیگر در حال پخش: کلید رسانه‌ی PLAY_PAUSE */
        MEDIA_KEY_TOGGLE,
        /** چیزی شنیده نمی‌شود: کلید رسانه‌ی PLAY به آخرین جلسه‌ی رسانه (ادامه‌ی پخش‌کننده‌ی مکث‌شده)، بعد اگر پخشی شروع نشد کار «آهنگ بذار» */
        MEDIA_KEY_PLAY_THEN_FALLBACK,
        /** کارت: باز کردن پخش‌کننده (اپ آهنگ تنظیم‌شده) */
        OPEN_PLAYER,
        /** کارت: هیچ پخشی نیست ← درخواست آهنگ */
        ASK_MUSIC
    }

    fun disc(ownActive: Boolean, otherPlaying: Boolean): Action = when {
        ownActive -> Action.OWN_TOGGLE
        otherPlaying -> Action.MEDIA_KEY_TOGGLE
        else -> Action.MEDIA_KEY_PLAY_THEN_FALLBACK
    }

    fun card(ownActive: Boolean, otherPlaying: Boolean): Action = when {
        ownActive -> Action.OWN_TOGGLE
        otherPlaying -> Action.OPEN_PLAYER
        else -> Action.ASK_MUSIC
    }

    /** بعد از کلید PLAY چقدر صبر تا ببینیم پخشی شروع شد */
    const val RESUME_CHECK_MS = 700L
}

/**
 * میان‌برهای گرد (۲.۲۹.۳، تصمیم کاربر): تپ = گوش دادن فوری با یک سؤال کوتاه؛ جوابِ کاربر با الگوی همان میان‌بر
 * به درخواست کامل تبدیل می‌شود («علی» ← «به علی زنگ بزن»)، مگر خودش جمله‌ی کامل گفته باشد.
 */
object ShortcutAsk {
    data class Ask(val question: String, val spoken: String, val template: String, val shortcut: HomeWidgets.Shortcut)

    fun of(s: HomeWidgets.Shortcut): Ask = when (s) {
        HomeWidgets.Shortcut.CALL -> Ask("به کی زنگ بزنم؟", "بِه کی زَنگ بِزَنَم؟", "به %s زنگ بزن", s)
        HomeWidgets.Shortcut.MUSIC -> Ask("چه آهنگی پخش کنم؟", "چه آهَنگی پَخش کُنَم؟", "آهنگ %s رو پخش کن", s)
        HomeWidgets.Shortcut.ALARM -> Ask("برای چه ساعتی زنگ بذارم؟", "بَرای چه ساعَتی زَنگ بِذارَم؟", "برای ساعت %s زنگ بذار", s)
        HomeWidgets.Shortcut.MESSAGE -> Ask("به کی پیام بدم و چی بنویسم؟", "بِه کی پَیام بِدَم و چی بِنِویسَم؟", "به %s پیام بده", s)
    }

    private val verbs = mapOf(
        HomeWidgets.Shortcut.CALL to listOf("زنگ", "تماس", "بگیر"),
        HomeWidgets.Shortcut.MUSIC to listOf("پخش", "بذار", "بزار", "آهنگ", "اهنگ"),
        HomeWidgets.Shortcut.ALARM to listOf("زنگ", "آلارم", "بیدار", "هشدار", "تایمر"),
        HomeWidgets.Shortcut.MESSAGE to listOf("پیام", "بنویس", "بفرست", "پیامک")
    )

    private val question = setOf("چی", "چیه", "چه", "کی", "کیه", "کجا", "کدوم", "کدام", "چطور", "چرا", "چند", "چقدر")
    private val verbForm = Regex("^ن?می(خوا|دون|گ|کن|ش|تون|ا|زن)")
    const val MAX_VALUE_WORDS = 4

    /**
     * ۲.۳۲.۷: جواب «فقط مقدار» است (اسم، آهنگ، ساعت)؟ الگوی میان‌بر فقط روی چنین جوابی؛ جمله‌ی منفی/لغو ([CancelRule])، بله/نه،
     * سؤال، فعل («نمی‌دونم»، «می‌خوام…») یا جمله‌ی بلند همان‌طور که گفته شد به مدل می‌رود (نیت میان‌بر فقط اشاره است).
     */
    fun isValue(answer: String): Boolean {
        val n = VoiceText.normFa(answer)
        val w = n.split(' ').filter { it.isNotBlank() }
        if (w.isEmpty() || w.size > MAX_VALUE_WORDS) return false
        if (CancelRule.decide(answer, true) != CancelRule.Kind.NONE) return false
        if (VoiceText.yesNoVerdict(answer) != null) return false
        return w.none { it in question || verbForm.containsMatchIn(it) }
    }

    /** یادداشت برای مدل وقتی جواب «فقط مقدار» نبود */
    fun hint(a: Ask): String = "(یادداشت برنامه: ولورا پرسیده بود «${a.question}»؛ این جمله جواب کاربر است. فقط اگر واقعاً همان کار را خواسته انجامش بده؛ اگر نخواسته یا مطمئن نیستی، کاری نکن و کوتاه بپرس.)"

    /** جواب کاربر به سؤال میان‌بر ← درخواستی که به عامل می‌رود (جواب غیرِ مقدار: همان جمله) */
    fun request(a: Ask, answer: String): String {
        val t = answer.trim().trimEnd('.', '،', '!', '؟', '?')
        if (t.isBlank()) return ""
        if (CancelRule.decide(t, true) != CancelRule.Kind.NONE) return t
        // «یه آهنگ آروم» / «ساعت هفت زنگ بذار»: خودش فعل دارد ← همان جمله
        if (verbs.getValue(a.shortcut).any { t.contains(it) }) return t
        // پیام: «علی که دیر میام» ← «به علی پیام بده که دیر میام»
        if (a.shortcut == HomeWidgets.Shortcut.MESSAGE && t.contains(" که ")) {
            val who = t.substringBefore(" که ").removePrefix("به ").trim(); val body = t.substringAfter(" که ").trim()
            return "به $who پیام بده که $body"
        }
        if (!isValue(t)) return t
        val arg = if (a.shortcut == HomeWidgets.Shortcut.CALL || a.shortcut == HomeWidgets.Shortcut.MESSAGE) t.removePrefix("به ").trim()
            else if (a.shortcut == HomeWidgets.Shortcut.ALARM) t.removePrefix("ساعت ").trim() else t
        return a.template.format(arg)
    }
}
