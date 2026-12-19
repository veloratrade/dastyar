package ir.dastyar.agent.schedule

import java.time.LocalDateTime

/**
 * ۲.۲۹: تشخیص محلی کارهای زمان‌دارِ غیرتماسی (منطق خالص، با تست):
 *  - پیامک/واتساپ: «جمعه به سعید پیام بده که فردا نمیام»، «فردا ساعت ۹ به مامانم پیامک بزن تولدت مبارک»، «… تو واتساپ …»
 *  - یادآور: «سه روز دیگه یادم بنداز اشتراکمو تمدید کنم»، «یادم بنداز فردا ساعت ۵ نون بخرم»، «اول هر ماه یادم بنداز قبض بدم»
 *  - آلارم بیداری: «فردا ساعت ۸ بیدارم کن»، «پنجشنبه ۶ صبح آلارم بذار»، «اول هر ماه ساعت ۷ بیدارم کن»
 *  - وای‌فای: «هر شب ساعت ۱۱ وای‌فای رو خاموش کن»
 *  - هوا: «هر روز ۹ صبح هوا رو چک کن و اگه بارون میاد بگو»
 * فقط وقتی جمله زمانِ آینده دارد (وگرنه مسیرهای فوری موجود). متنِ پیام هرگز برای پیدا کردن زمان خوانده نمی‌شود
 * («… پیام بده که فردا نمیام»: «فردا» مال متن است).
 */
object TaskIntentFa {
    enum class Kind { SMS, MESSENGER, REMINDER, ALARM, WIFI_OFF, WEATHER, TELEGRAM;
        val op: OpType get() = when (this) {
            SMS -> OpType.SMS; MESSENGER -> OpType.MESSENGER; REMINDER -> OpType.REMINDER; ALARM -> OpType.ALARM
            WIFI_OFF -> OpType.WIFI_OFF; WEATHER -> OpType.WEATHER; TELEGRAM -> OpType.TELEGRAM
        }
    }

    /**
     * @param who گیرنده همان‌طور که کاربر گفت (پیامک/واتساپ)
     * @param text متن پیام / یادآور / برچسب آلارم
     */
    data class Parsed(val kind: Kind, val who: String, val text: String, val found: TimeExprFa.Found, val result: TimeExprFa.Result)

    private val reminderRe = Regex("یادم (?:بنداز|بندازی|بندازید|بیار|بیاری)|یاداوری (?:کن|بکن|بذار|بزار)|یادآوری (?:کن|بکن|بذار|بزار)|یاداور (?:بذار|بزار)|یادآور (?:بذار|بزار)|بهم یاداوری|بهم یادآوری|یادت باشه (?:بهم )?بگی")
    private val alarmRe = Regex("بیدارم (?:کن|کنی)|آلارم|الارم|ساعت ?زنگ|کوک کن")
    private val wifiRe = Regex("وای ?فای|wi ?-?fi|وایفای")
    private val offRe = Regex("خاموش|قطع|ببند")
    private val weatherRe = Regex("(?:هوا|اب و هوا|آب و هوا|پیش ?بینی)(?:\\s(?:رو|را))?\\s(?:چک|ببین|نگاه|بررسی|بپرس|بگو)|(?:بارون|باران|برف)\\s(?:میاد|می ?اد|میباره|می ?باره|بیاد|ببارد)")
    private val msgNoun = setOf("پیام", "پیامک", "اسمس", "مسیج", "sms", "اس", "پیغام")
    private val msgVerb = setOf("بده", "بفرست", "بفرستی", "بزن", "بنویس", "بدی", "بذار", "بزار")
    private val messengerRe = Regex("واتساپ|واتس اپ|واتس آپ|whatsapp|واتس")
    /** ۲.۲۹.۱: «تو تلگرام به سعید بگو …» */
    val telegramRe = Regex("تلگرام|تلگرم|telegram")
    /** «بگو/بنویس/بفرست» بی «پیام» فقط وقتی پیام‌رسان نام برده شده */
    private val sayVerb = setOf("بگو", "بنویس", "بفرست", "بفرستی", "بگی")
    private val toWords = setOf("به", "برای", "واسه", "بهِ")
    private val dropWho = setOf("رو", "را", "تو", "توی", "در", "با", "از", "یه", "یک", "لطفا", "حتما")

    /** کلمه‌های فعلِ کار و پرکننده‌ها که در متن یادآور/برچسب نمی‌مانند */
    private val reminderFill = setOf("که", "بهم", "من", "منو", "رو", "لطفا", "حتما", "یادم", "بنداز", "بندازی", "بندازید", "بیار", "بیاری",
        "یاداوری", "یادآوری", "یاداور", "یادآور", "کن", "بکن", "بذار", "بزار", "یادت", "باشه", "بگی")

    fun analyze(text: String, now: LocalDateTime): Parsed? {
        val t = TimeExprFa.tokens(text)
        if (t.isEmpty()) return null
        val joined = t.joinToString(" ")
        // ترتیب: یادآور (ممکن است «زنگ بزنم» داشته باشد) ← پیام ← آلارم ← وای‌فای ← هوا
        if (reminderRe.containsMatchIn(joined)) return reminder(t, now)
        message(t, joined, now)?.let { return it }
        if (alarmRe.containsMatchIn(joined) && !joined.contains("تایمر")) return alarm(t, joined, now)
        if (wifiRe.containsMatchIn(joined.lowercase()) && offRe.containsMatchIn(joined)) return simple(Kind.WIFI_OFF, t, now)
        if (weatherRe.containsMatchIn(joined)) return simple(Kind.WEATHER, t, now)
        return null
    }

    /** زمانِ آینده‌ی واقعی (نه فقط «صبح» بی ساعت و بی روز) */
    private fun timed(f: TimeExprFa.Found?): Boolean = f != null && (f.hasDate || f.rec != TimeExprFa.Rec.None || f.relMinutes != null || f.hour != null)

    private fun reminder(t: List<String>, now: LocalDateTime): Parsed? {
        val f = TimeExprFa.scan(t.joinToString(" ")) ?: return null
        if (!timed(f)) return null
        val body = f.tokens.filterIndexed { i, _ -> i !in f.consumed }.dropWhile { it in reminderFill }.filter { it != "یادم" && it != "بنداز" }
            .let { b -> b.dropWhile { it in reminderFill } }
        val txt = body.joinToString(" ").trim().removePrefix("که ").trim()
        return Parsed(Kind.REMINDER, "", txt, f, TimeExprFa.resolve(f, now))
    }

    private fun message(t: List<String>, joined: String, now: LocalDateTime): Parsed? {
        // «پیام بده/پیامک بزن/اس ام اس بده»
        var v = -1; var vEnd = -1
        for (i in t.indices) {
            val w = t[i]
            if (w == "اس" && t.getOrNull(i + 1) == "ام" && t.getOrNull(i + 2) == "اس") {
                if (t.getOrNull(i + 3) in msgVerb) { v = i; vEnd = i + 3; break }
            } else if (w in msgNoun && w != "اس") {
                val k = if (t.getOrNull(i + 1) in setOf("رو", "را")) i + 2 else i + 1
                if (t.getOrNull(k) in msgVerb) { v = i; vEnd = k; break }
            }
        }
        val telegram = telegramRe.containsMatchIn(joined.lowercase())
        val messenger = messengerRe.containsMatchIn(joined.lowercase())
        if (v < 0 && (telegram || messenger)) {
            // «جمعه ساعت ۸ تو تلگرام به سعید بگو …»: فعل «بگو» خودش جداکننده‌ی متن است
            val b = t.indices.firstOrNull { t[it] in sayVerb && (0 until it).any { j -> t[j] in toWords } }
            if (b != null) {
                val body = t.subList(b + 1, t.size).let { if (it.firstOrNull() == "که") it.drop(1) else it }.joinToString(" ").trim()
                val f = TimeExprFa.scan(t.subList(0, b).joinToString(" ")) ?: return null
                if (!timed(f)) return null
                val rest = f.tokens.filterIndexed { i, _ -> i !in f.consumed }.filter { !messengerRe.containsMatchIn(it.lowercase()) && !telegramRe.containsMatchIn(it.lowercase()) }
                val to = rest.indexOfFirst { it in toWords }
                val who = (if (to >= 0) rest.subList(to + 1, rest.size) else rest).filter { it !in dropWho && it !in toWords && it !in msgNoun }.joinToString(" ").trim()
                if (who.isBlank()) return null
                return Parsed(if (telegram) Kind.TELEGRAM else Kind.MESSENGER, who, body, f, TimeExprFa.resolve(f, now))
            }
        }
        if (v < 0) return null
        // متن: بعد از «که»/«بگو»/«:» پس از فعل، وگرنه هرچه بعد از فعل است
        var bodyStart = vEnd + 1
        var k = vEnd + 1
        var whoAfter: List<String> = emptyList()
        val sep = (vEnd + 1 until t.size).firstOrNull { t[it] == "که" || t[it] == "بگو" || t[it] == "بنویس" }
        if (sep != null) { whoAfter = t.subList(vEnd + 1, sep); bodyStart = sep + 1; if (t.getOrNull(bodyStart) == "که") bodyStart++ }
        else if (t.getOrNull(k) in toWords) {
            // «پیام بده به سعید …» بی «که»: گیرنده یک کلمه بعد از «به»
            whoAfter = t.subList(k, minOf(k + 2, t.size)); bodyStart = minOf(k + 2, t.size)
        }
        val body = t.subList(minOf(bodyStart, t.size), t.size).joinToString(" ").trim()
        // زمان فقط از بخشِ پیش از متن
        val head = t.subList(0, v) + whoAfter
        val f = TimeExprFa.scan(head.joinToString(" ")) ?: return null
        if (!timed(f)) return null
        val rest = f.tokens.filterIndexed { i, _ -> i !in f.consumed }.filter { !messengerRe.containsMatchIn(it.lowercase()) && !telegramRe.containsMatchIn(it.lowercase()) }
        val to = rest.indexOfFirst { it in toWords }
        val who = (if (to >= 0) rest.subList(to + 1, rest.size) else rest).filter { it !in dropWho && it !in toWords && it !in msgNoun }.joinToString(" ").trim()
        if (who.isBlank()) return null
        return Parsed(if (telegram) Kind.TELEGRAM else if (messenger) Kind.MESSENGER else Kind.SMS, who, body, f, TimeExprFa.resolve(f, now))
    }

    private fun alarm(t: List<String>, joined: String, now: LocalDateTime): Parsed? {
        val f0 = TimeExprFa.scan(joined) ?: return null
        if (!timed(f0)) return null
        // آلارم بیداری: ۱ تا ۱۱ بی صبح/شب = صبح (مثل مسیر اپ ساعت)
        val f = if (f0.period == TimeExprFa.Period.NONE && f0.hour != null && f0.hour in 1..11) f0.copy(period = TimeExprFa.Period.AM) else f0
        val label = f.tokens.filterIndexed { i, _ -> i !in f.consumed }.filter { it !in setOf("بیدارم", "کن", "کنی", "آلارم", "الارم", "بذار", "بزار", "ساعت", "زنگ", "کوک", "رو", "یه", "برام", "واسم", "لطفا", "برای", "واسه", "که") }
            .joinToString(" ").trim()
        return Parsed(Kind.ALARM, "", label, f, TimeExprFa.resolve(f, now))
    }

    private fun simple(k: Kind, t: List<String>, now: LocalDateTime): Parsed? {
        // «… و اگه بارون میاد بگو»: زمان فقط از بخش پیش از شرط
        val cut = t.indexOfFirst { it == "اگه" || it == "اگر" }.let { if (it < 0) t.size else it }
        val f = TimeExprFa.scan(t.subList(0, cut).joinToString(" ")) ?: return null
        if (!timed(f)) return null
        return Parsed(k, "", "", f, TimeExprFa.resolve(f, now))
    }

    /** نوبت تازه‌ی کاربر (نه محتوای صفحه/پیام) این نوع کار را خواسته؟ (گارد ابزار مدل؛ ممیزی S-T4) */
    fun userAsked(op: OpType, request: String): Boolean {
        val j = TimeExprFa.tokens(request).joinToString(" ")
        if (!TimeExprFa.mentionsTime(request)) return false
        return when (op) {
            OpType.CALL, OpType.SMART_CALL -> ir.dastyar.agent.CallNorm.mentionsCall(request)
            OpType.TELEGRAM -> telegramRe.containsMatchIn(j.lowercase())
            OpType.SMS, OpType.MESSENGER -> Regex("پیام|پیامک|اس ام اس|اسمس|مسیج|sms|پیغام|واتس").containsMatchIn(j.lowercase())
            OpType.REMINDER -> reminderRe.containsMatchIn(j) || j.contains("یاداور") || j.contains("یادآور") || j.contains("یادم")
            OpType.ALARM -> alarmRe.containsMatchIn(j)
            OpType.WIFI_OFF -> wifiRe.containsMatchIn(j.lowercase())
            OpType.WEATHER -> j.contains("هوا") || Regex("بارون|باران|برف|پیش ?بینی").containsMatchIn(j)
        }
    }
}
