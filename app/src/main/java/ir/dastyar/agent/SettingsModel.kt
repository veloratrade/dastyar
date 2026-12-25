package ir.dastyar.agent

/**
 * ۲.۳۰: فهرست تنظیمات طبق پیش‌نمایش تأییدشده‌ی v2 (design/settings-preview/settings_preview.py → SECTIONS / CTRL / GROUPS):
 * ۸ بخش، ۵۵ مورد (+ «گفت‌وگوی طبیعی» تازه‌ی ۲.۳۰ = ۵۶)، هر مورد عنوان + توضیح یک‌خطی فارسی. منطق خالص (تست واحد: SettingsModelTest).
 * وضعیت‌ها از گوشی خوانده می‌شوند ([SettingsEnv])؛ در تست رندر همان داده‌ی نمونه‌ی پیش‌نمایش ([SettingsEnv.SAMPLE]).
 */
object SettingsCatalog {
    data class Item(val id: String, val title: String, val desc: String)
    data class Group(val caption: String, val ids: List<String>)
    data class Section(val id: String, val icon: String, val title: String, val desc: String, val items: List<Item>, val groups: List<Group>) {
        fun item(id: String) = items.first { it.id == id }
    }

    private fun i(id: String, t: String, d: String) = Item(id, t, d)

    val SECTIONS: List<Section> = listOf(
        Section("ai", "ai", "حساب و هوش مصنوعی", "کلید Gemini، مدل‌ها، سرعت پاسخ و رفتار دستیار", listOf(
            i("ai.key", "کلید Gemini", "کلید شخصی شما برای فهمیدن و جواب دادن"),
            i("ai.model", "مدل اصلی", "مغز کارهای چندمرحله‌ای روی گوشی"),
            i("ai.quick", "مدل پاسخ سریع", "برای گپ، سؤال و دستور یک‌قدمی"),
            i("ai.speed", "سرعت پاسخ", "سریع‌تر یا دقیق‌تر؛ چهار سطح"),
            i("ai.proxy", "پراکسی (Base URL)", "نشانی واسط؛ خالی یعنی مستقیم"),
            i("ai.test", "تست اتصال", "بررسی کلید و فهرست مدل‌ها"),
            i("ai.bg", "اجرای کارها در پس‌زمینه", "آهنگ و زنگ بی‌بیرون بردن شما از اپ"),
            i("ai.shot", "اسکرین‌شات هوشمند", "تصویر صفحه به مدل؛ فیلد رمز هرگز"),
            i("ai.narrate", "گزارش صوتی کارها", "وسط کار با صدا می‌گوید چه می‌کند"),
            i("ai.steps", "حداکثر اقدام", "سقف قدم‌های هر کار"),
            // ۲.۳۰ (تازه، تأییدنشده در پیش‌نمایش): کلید خاموش/روشن حافظه‌ی ساختاری، گفت‌وگوی طبیعی، تلفظ و صدای احساسی
            i("ai.natural", "گفت‌وگوی طبیعی", "حافظه، تلفظ درست، لحن هم‌حال و متن زنده"),
        ), listOf(Group("حساب و اتصال", listOf("ai.key", "ai.proxy", "ai.test")), Group("مدل‌ها", listOf("ai.model", "ai.quick", "ai.speed")),
            Group("رفتار دستیار", listOf("ai.bg", "ai.shot", "ai.narrate", "ai.steps", "ai.natural")))),
        Section("voice", "voice", "صدا و گوی", "گوی ولورا، گوینده، بیدارباش و گفت‌وگوی هم‌زمان", listOf(
            i("voice.orb", "گوی ولورا", "شکل گوی هنگام گوش دادن؛ پیش‌فرض نشان ولورا"),
            i("voice.speak", "جواب صوتی", "پاسخ‌ها با صدا خوانده شوند"),
            i("voice.voice", "گوینده", "صدای ثابت ولورا (زن/مرد) و تست صدا"),
            i("voice.wake", "گوش دادن به کلمه‌ی بیدارباش", "صدا زدن ولورا بی‌لمس، آفلاین"),
            i("voice.phrase", "کلمه‌ی بیدارباش", "اسمی که با آن صدا می‌زنید"),
            i("voice.off", "صفحه خاموش هم گوش بده", "مصرف باتری بیشتر"),
            i("voice.mute", "میکروفون خاموش", "ولورا اصلاً گوش نمی‌دهد؛ روشن کردن از همین‌جا، اعلان یا کاشی"),
            i("voice.mutekeep", "بعد از راه‌اندازی هم خاموش بماند", "وگرنه با باز شدن دوباره‌ی اپ روشن می‌شود"),
            i("voice.sens", "حساسیت", "کمتر یا بیشتر بیدار شدن"),
            i("voice.verify", "تأیید دوم کلمه (آنلاین)", "کمتر بیدار شدن بی‌جا"),
            i("voice.sound", "صدای بیدار شدن و لرزش", "بازخورد لحظه‌ی بیدار شدن"),
            i("voice.duplex", "گفت‌وگوی هم‌زمان", "وسط حرف ولورا هم می‌شنود"),
            i("voice.barge", "قطع حرف ولورا", "همیشه، فقط با هدفون یا خاموش"),
        ), listOf(Group("گوی، گوینده و گفت‌وگو", listOf("voice.orb", "voice.speak", "voice.voice", "voice.duplex", "voice.barge")),
            Group("بیدارباش", listOf("voice.wake", "voice.phrase", "voice.off", "voice.sens", "voice.verify", "voice.sound")),
            Group("میکروفون", listOf("voice.mute", "voice.mutekeep")))),
        Section("look", "look", "ظاهر و شخصی‌سازی", "پس‌زمینه‌ی گفتگو، رنگ اصلی، شیشه‌ی حباب‌ها", listOf(
            i("look.bg", "پس‌زمینه‌ی گفتگو", "طرح پیش‌فرض، شش رنگ تیره یا عکس خودتان"),
            i("look.photo", "محو و تیرگی عکس", "فقط وقتی عکس خودتان انتخاب شده"),
            i("look.accent", "رنگ اصلی", "طلایی، رزگلد، پلاتینی، زمردی، یاقوتی"),
            i("look.bubble", "شیشه‌ی حباب‌ها", "تیرگی حباب‌های گفت‌وگو"),
            i("look.city", "شهر هوا", "شهری که کارت هوا نشان می‌دهد"),
            i("look.reset", "بازگشت به پیش‌فرض", "ظاهر اولیه، با امکان برگرداندن"),
        ), listOf(Group("گفتگو", listOf("look.bg", "look.photo", "look.bubble")), Group("رنگ و کارت‌ها", listOf("look.accent", "look.city")), Group("", listOf("look.reset")))),
        Section("perm", "perm", "دسترسی‌ها", "مجوزهایی که هر قابلیت لازم دارد", listOf(
            i("perm.a11y", "کنترل صفحه (دسترس‌پذیری)", "لازم برای همه‌ی کارها روی اپ‌ها"),
            i("perm.overlay", "نمایش روی برنامه‌ها", "گوی شناور روی اپ‌های دیگر (اختیاری)"),
            i("perm.mic", "میکروفون و اعلان", "شنیدن صدای شما و اعلان‌ها"),
            i("perm.files", "دسترسی به فایل‌ها", "فرستادن و پیدا کردن فایل"),
            i("perm.comm", "مخاطبین، تماس و آهنگ‌ها", "زنگ زدن، پیام و پخش آهنگ گوشی"),
            i("perm.phone", "وضعیت تماس (اختیاری)", "میکروفون وسط تماس خاموش بماند"),
            i("perm.restricted", "رفع «تنظیم محدودشده»", "برای اپ نصب‌شده خارج از فروشگاه"),
        ), listOf(Group("لازم برای کار ولورا", listOf("perm.a11y", "perm.mic", "perm.files", "perm.comm")), Group("اختیاری", listOf("perm.overlay", "perm.phone", "perm.restricted")))),
        Section("call", "call", "تماس و پیام", "تماس هوشمند، اسم مخاطب‌ها، سیم‌کارت", listOf(
            i("call.smart", "تماس هوشمند", "گرفتن تماس بی‌لمس صفحه؛ یک بار راه‌اندازی"),
            i("call.alias", "اسم‌های یادگرفته‌ی مخاطب", "«مامان» یعنی کدام مخاطب؛ ویرایش و حذف"),
            i("call.sim", "سیم‌کارت تماس ولورا", "سیم‌کارت انتخاب‌شده برای تماس"),
            i("call.mic", "میکروفون وسط تماس خاموش", "حریم طرف تماس حفظ می‌شود"),
        ), listOf(Group("", listOf("call.smart", "call.alias", "call.sim", "call.mic")))),
        Section("bell", "bell", "اعلان‌ها و زنگ", "کارهای زمان‌بندی‌شده و صدای پایان کار", listOf(
            i("bell.tasks", "کارهای زمان‌بندی‌شده", "تماس، پیامک، واتس‌اپ، تلگرام و یادآوری"),
            i("bell.exact", "آلارم دقیق", "اجرای کار درست سر ساعت"),
            i("bell.done", "صدای امضا در پایان کار", "وقتی کاری با موفقیت تمام شد"),
            i("bell.notif", "اجازه‌ی اعلان", "پیوند کوتاه به همان مجوز"),
        ), listOf(Group("", listOf("bell.tasks", "bell.exact", "bell.done", "bell.notif")))),
        Section("lock", "lock", "حریم خصوصی و امنیت", "صدای من، ضد پخش ضبط، قفل صفحه، حافظه", listOf(
            i("lock.speaker", "فقط به صدای من جواب بده", "تا ثبت صدای شما خاموش است"),
            i("lock.enroll", "ثبت یا آزمایش صدای من", "چند جمله برای شناختن صدای شما"),
            i("lock.replay", "ضد پخش صدای ضبط‌شده", "صدای پخش‌شده از بلندگو دستور نیست"),
            // ۲.۲۹.۴ (تأیید کاربر): با قفل سخت هم آهنگ و کنترل پخش آزاد است
            i("lock.strict", "قفل سخت صفحه", "روی قفل فقط آهنگ و کنترل پخش"),
            i("lock.mem", "به خاطر سپردن گفت‌وگوها", "ولورا گفت‌وگوها را به یاد دارد"),
            i("lock.memview", "دیدن و ویرایش حافظه", "حذف تکی، افزودن و زمینه"),
            i("lock.memclear", "پاک کردن همه‌ی حافظه", "همه‌ی چیزهای ذخیره‌شده پاک شود"),
            i("lock.log", "گزارش اقدام‌ها", "آنچه ولورا انجام داد، بی‌محتوا"),
        ), listOf(Group("صدا و قفل", listOf("lock.speaker", "lock.enroll", "lock.replay", "lock.strict")), Group("حافظه و گزارش", listOf("lock.mem", "lock.memview", "lock.memclear", "lock.log")))),
        Section("info", "info", "درباره و عیب‌یابی", "نسخه، عیب‌یابی صدا و گزارش خطا", listOf(
            i("info.version", "نسخه‌ی ولورا", "نسخه‌ی شخصی"),
            i("info.diag", "عیب‌یابی صدا", "میکروفون فعال، سطح صدا و رخدادها"),
            i("info.copy", "کپی گزارش صدا", "برای فرستادن به پشتیبانی"),
            i("info.crash", "گزارش خطا", "فقط بعد از یک خطا دیده می‌شود"),
            i("info.turns", "متن نوبت‌ها در گزارش", "کوتاه‌شده، فقط برای عیب‌یابی"),
        ), listOf(Group("", listOf("info.version", "info.diag", "info.copy", "info.crash", "info.turns")))),
    )

    val HOME_GROUPS = listOf("دستیار" to listOf("ai", "voice", "look"), "دسترسی و ارتباط" to listOf("perm", "call", "bell"), "امنیت و پشتیبانی" to listOf("lock", "info"))

    fun section(id: String) = SECTIONS.first { it.id == id }
    fun sectionOf(itemId: String) = SECTIONS.first { s -> s.items.any { it.id == itemId } }
    val ALL_ITEMS: List<Item> get() = SECTIONS.flatMap { it.items }
    val TOTAL: Int get() = ALL_ITEMS.size
}

/** کنترل کنار هر مورد (همان انواع CTRL پیش‌نمایش). dim = به چیزی وابسته است که هنوز تنظیم نشده (کم‌رنگ). */
sealed class Ctrl {
    data class Sw(val on: Boolean, val dim: Boolean = false) : Ctrl()
    data class Value(val text: String, val dim: Boolean = false, val ltr: Boolean = false) : Ctrl()
    data class Slider(val pct: Int, val label: String, val dim: Boolean = false) : Ctrl()
    object Need : Ctrl()
    data class Ok(val text: String) : Ctrl()
    data class Btn(val label: String) : Ctrl()
    data class Danger(val label: String) : Ctrl()
    object Orb : Ctrl()
    data class Swatch(val selected: String) : Ctrl()
    data class Thumb(val label: String) : Ctrl()
    data class Plain(val text: String) : Ctrl()
    val isDim: Boolean get() = when (this) { is Sw -> dim; is Value -> dim; is Slider -> dim; else -> false }
}

/** وضعیت واقعی گوشی که تنظیمات نشان می‌دهند (در برنامه از Prefs/Perms؛ در تست‌ها و رندر CI از نمونه). */
data class SettingsEnv(
    val hasKey: Boolean, val model: String, val quickModel: String, val thinking: String, val proxy: String,
    val backgroundTasks: Boolean, val screenshot: Boolean, val narrate: Boolean, val maxSteps: Int, val natural: Boolean,
    val orbId: String, val speak: Boolean, val femaleVoice: Boolean, val diacritics: Boolean,
    val wakeOn: Boolean, val wakePhrase: String, val wakeScreenOff: Boolean, val wakeSens: Int, val wakeVerify: Boolean,
    val wakeFeedback: Boolean, val duplex: Boolean, val bargeIn: String,
    val chatBg: String, val accent: String, val bubblePct: Int, val city: String,
    val a11y: Boolean, val overlay: Boolean, val micNotif: Boolean, val files: Boolean, val comm: Boolean, val phoneState: Boolean,
    val restrictedOk: Boolean,
    val smartCallReady: Boolean, val aliases: Int, val sim: Int?, val callMic: Boolean,
    val activeTasks: Int, val exactAlarm: Boolean, val doneSound: Boolean, val notif: Boolean,
    val voiceprint: Boolean, val speakerVerify: Boolean, val antiReplay: Boolean, val lockStrict: Boolean,
    val memory: Boolean, val memItems: Int,
    val versionName: String, val versionCode: Int, val crash: Boolean,
    /** ۲.۳۲.۱۴ §58 */
    val turnLog: Boolean = false,
    /** 2.32.47 §146 e */
    val micMuted: Boolean = false, val micMuteKeep: Boolean = false,
) {
    companion object {
        /** داده‌ی نمونه‌ی پیش‌نمایش تأییدشده (settings_preview.py → CTRL) برای رندر CI و مقایسه‌ی پیکسلی */
        val SAMPLE = SettingsEnv(
            hasKey = true, model = "gemini-4-helium", quickModel = "gemini-3.5-flash-lite", thinking = "off", proxy = "",
            backgroundTasks = true, screenshot = true, narrate = false, maxSteps = 25, natural = true,
            orbId = "emblem", speak = true, femaleVoice = true, diacritics = true,
            wakeOn = false, wakePhrase = "ولورا", wakeScreenOff = false, wakeSens = 50, wakeVerify = true,
            wakeFeedback = true, duplex = true, bargeIn = "on",
            chatBg = "default", accent = "gold", bubblePct = 85, city = "تهران",
            a11y = false, overlay = true, micNotif = true, files = false, comm = true, phoneState = true, restrictedOk = true,
            smartCallReady = false, aliases = 4, sim = 1, callMic = true,
            activeTasks = 2, exactAlarm = false, doneSound = true, notif = true,
            voiceprint = false, speakerVerify = false, antiReplay = true, lockStrict = false,
            memory = true, memItems = 18, versionName = "2.30.0", versionCode = 87, crash = false,
        )
    }
}

object SettingsState {
    private fun fa(n: Int) = FaDigits.toFa(n)
    fun speedLabel(t: String) = when (t) { "off" -> "خیلی سریع"; "low" -> "سریع"; "medium" -> "متعادل"; "high" -> "دقیق"; else -> "سریع" }
    fun bargeLabel(b: String) = when (b) { "on" -> "همیشه"; "auto" -> "فقط هدفون"; "off" -> "خاموش"; else -> "همیشه" }
    fun sensLabel(p: Int) = when { p < 34 -> "کم"; p < 67 -> "متوسط"; else -> "زیاد" }

    /** کنترل هر مورد از روی وضعیت واقعی؛ همان ترتیب و نوع پیش‌نمایش. */
    fun ctrl(id: String, e: SettingsEnv): Ctrl = when (id) {
        "ai.key" -> if (e.hasKey) Ctrl.Value("ذخیره شده") else Ctrl.Need
        "ai.model" -> Ctrl.Value(e.model, ltr = true)
        "ai.quick" -> Ctrl.Value(e.quickModel, ltr = true)
        "ai.speed" -> Ctrl.Value(speedLabel(e.thinking))
        "ai.proxy" -> Ctrl.Value(if (e.proxy.isBlank()) "مستقیم" else "سفارشی")
        "ai.test" -> Ctrl.Btn("تست")
        "ai.bg" -> Ctrl.Sw(e.backgroundTasks)
        "ai.shot" -> Ctrl.Sw(e.screenshot)
        "ai.narrate" -> Ctrl.Sw(e.narrate)
        "ai.steps" -> Ctrl.Value("${fa(e.maxSteps)} قدم")
        "ai.natural" -> Ctrl.Sw(e.natural)
        "voice.orb" -> Ctrl.Orb
        "voice.speak" -> Ctrl.Sw(e.speak)
        "voice.voice" -> Ctrl.Value(if (e.femaleVoice) "صدای زن" else "صدای مرد")
        "voice.wake" -> if (!e.micNotif) Ctrl.Need else Ctrl.Sw(e.wakeOn)
        "voice.phrase" -> Ctrl.Value(e.wakePhrase.ifBlank { "ولورا" }, dim = !e.wakeOn)
        "voice.off" -> Ctrl.Sw(e.wakeScreenOff, dim = !e.wakeOn)
        "voice.mute" -> Ctrl.Sw(e.micMuted)
        "voice.mutekeep" -> Ctrl.Sw(e.micMuteKeep, dim = !e.micMuted)
        "voice.sens" -> Ctrl.Slider(e.wakeSens, sensLabel(e.wakeSens), dim = !e.wakeOn)
        "voice.verify" -> Ctrl.Sw(e.wakeVerify, dim = !e.wakeOn)
        "voice.sound" -> Ctrl.Sw(e.wakeFeedback, dim = !e.wakeOn)
        "voice.duplex" -> Ctrl.Sw(e.duplex)
        "voice.barge" -> Ctrl.Value(bargeLabel(e.bargeIn))
        "look.bg" -> Ctrl.Thumb(when (e.chatBg) { "default" -> "پیش‌فرض"; "photo" -> "عکس من"; else -> "رنگ تیره" })
        "look.photo" -> if (e.chatBg == "photo") Ctrl.Value("تنظیم") else Ctrl.Value("فقط با عکس", dim = true)
        "look.accent" -> Ctrl.Swatch(e.accent)
        "look.bubble" -> Ctrl.Slider(e.bubblePct, "${fa(e.bubblePct)}٪")
        "look.city" -> Ctrl.Value(e.city.ifBlank { "تهران" })
        "look.reset" -> Ctrl.Btn("بازگشت")
        "perm.a11y" -> if (e.a11y) Ctrl.Ok("داده شده") else Ctrl.Need
        "perm.overlay" -> if (e.overlay) Ctrl.Ok("داده شده") else Ctrl.Need
        "perm.mic" -> if (e.micNotif) Ctrl.Ok("داده شده") else Ctrl.Need
        "perm.files" -> if (e.files) Ctrl.Ok("داده شده") else Ctrl.Need
        "perm.comm" -> if (e.comm) Ctrl.Ok("داده شده") else Ctrl.Need
        "perm.phone" -> if (e.phoneState) Ctrl.Ok("داده شده") else Ctrl.Value("داده نشده")
        "perm.restricted" -> if (e.restrictedOk) Ctrl.Ok("انجام شده") else Ctrl.Value("باز کردن")
        "call.smart" -> if (e.smartCallReady) Ctrl.Ok("آماده") else Ctrl.Need
        "call.alias" -> Ctrl.Value(if (e.aliases == 0) "هنوز نیست" else "${fa(e.aliases)} اسم", dim = e.aliases == 0)
        "call.sim" -> Ctrl.Value(e.sim?.let { "سیم ${fa(it)}" } ?: "هر بار بپرس")
        "call.mic" -> Ctrl.Sw(e.callMic)
        "bell.tasks" -> Ctrl.Value(if (e.activeTasks == 0) "کاری نیست" else "${fa(e.activeTasks)} کار فعال")
        "bell.exact" -> if (e.exactAlarm) Ctrl.Ok("داده شده") else Ctrl.Need
        "bell.done" -> Ctrl.Sw(e.doneSound)
        "bell.notif" -> if (e.notif) Ctrl.Ok("داده شده") else Ctrl.Need
        "lock.speaker" -> Ctrl.Sw(e.speakerVerify && e.voiceprint, dim = !e.voiceprint)
        "lock.enroll" -> Ctrl.Value(if (e.voiceprint) "ثبت شده" else "ثبت نشده")
        "lock.replay" -> Ctrl.Sw(e.antiReplay)
        "lock.strict" -> Ctrl.Sw(e.lockStrict)
        "lock.mem" -> Ctrl.Sw(e.memory)
        "lock.memview" -> Ctrl.Value("${fa(e.memItems)} مورد")
        "lock.memclear" -> Ctrl.Danger("پاک کردن")
        "lock.log" -> Ctrl.Value("")
        "info.version" -> Ctrl.Plain("vc${e.versionCode}")
        "info.diag" -> Ctrl.Value("")
        "info.copy" -> Ctrl.Btn("کپی")
        "info.turns" -> Ctrl.Sw(e.turnLog)
        "info.crash" -> if (e.crash) Ctrl.Btn("کپی") else Ctrl.Value("خطایی نیست", dim = true)
        else -> Ctrl.Value("")
    }

    fun needCount(sectionId: String, e: SettingsEnv) = SettingsCatalog.section(sectionId).items.count { ctrl(it.id, e) == Ctrl.Need }
    fun needTotal(e: SettingsEnv) = SettingsCatalog.SECTIONS.sumOf { needCount(it.id, e) }
    /** اولین بخشی که موردی «نیاز به دسترسی» دارد (دکمه‌ی «بررسی») */
    fun firstNeed(e: SettingsEnv): String? = SettingsCatalog.SECTIONS.firstOrNull { needCount(it.id, e) > 0 }?.id

    /** توضیح نسخه: «۲.۳۰.۰ · نسخه‌ی شخصی» */
    fun versionDesc(e: SettingsEnv) = "${FaDigits.toFa(e.versionName)}، نسخه‌ی شخصی"
}

/** جستجو در همه‌ی موارد: فارسی/عربی یکسان، بی‌نیم‌فاصله و اعراب، هر واژه باید در عنوان/توضیح/نام بخش باشد. */
object SettingsSearch {
    fun norm(s: String): String {
        val sb = StringBuilder()
        for (c in s.lowercase()) when (c) {
            'ي', 'ى' -> sb.append('ی'); 'ك' -> sb.append('ک'); 'ة' -> sb.append('ه'); 'أ', 'إ', 'آ' -> sb.append('ا'); 'ؤ' -> sb.append('و')
            '\u200c', '\u200d', '«', '»', '(', ')', '،', ',', '؛', '.', '…', '-', '/' -> sb.append(' ')
            in '\u064B'..'\u0652', '\u0670' -> {}
            else -> sb.append(c)
        }
        return FaDigits.toLatin(sb.toString()).replace(Regex("\\s+"), " ").trim()
    }

    data class Hit(val section: SettingsCatalog.Section, val item: SettingsCatalog.Item)

    fun filter(query: String): List<Hit> {
        val words = norm(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<Hit>(); val weak = ArrayList<Hit>()
        for (s in SettingsCatalog.SECTIONS) for (it in s.items) {
            val title = norm(it.title); val all = norm(it.title + " " + it.desc + " " + s.title)
            val squash = all.replace(" ", "")
            if (words.all { w -> all.contains(w) || squash.contains(w) }) {
                if (words.all { w -> title.contains(w) || title.replace(" ", "").contains(w) }) out.add(Hit(s, it)) else weak.add(Hit(s, it))
            }
        }
        return out + weak
    }
}
