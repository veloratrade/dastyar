package ir.dastyar.agent.schedule

import ir.dastyar.agent.FaDigits
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * ۲.۲۹: منطق خالص کارهای غیرتماسی (با تست): نتیجه‌ی ارسال پیامک، قاعده‌ی باران، سیمِ به‌خاطرسپرده‌ی هر مخاطب، وای‌فای، و متن کارت/جواب.
 */

/** نتیجه‌ی واقعی SmsManager (sentIntent هر بخش) → وضعیت اجرا. «فرستاده شد» فقط وقتی همه‌ی بخش‌ها RESULT_OK آمد. */
object SmsOutcome {
    /** android.app.Activity.RESULT_OK */
    const val RESULT_OK = -1

    fun codeName(c: Int): String = when (c) {
        1 -> "GENERIC_FAILURE"; 2 -> "RADIO_OFF"; 3 -> "NULL_PDU"; 4 -> "NO_SERVICE"; 5 -> "LIMIT_EXCEEDED"
        else -> "ERR_$c"
    }

    private fun codeFa(c: Int): String = when (c) {
        1 -> "خطای شبکه/اپراتور"; 2 -> "رادیو خاموش است (حالت هواپیما؟)"; 3 -> "خطای ساخت پیام"; 4 -> "آنتن/سرویس نیست"
        5 -> "سقف ارسال پیامک اندروید پر شده"
        else -> "خطای ${FaDigits.toFa(c)}"
    }

    /**
     * @param results کد هر بخش (null = تا پایان مهلت جوابی نیامد)
     * @param sendError استثنای خودِ فراخوانی ارسال (SecurityException، …)
     */
    fun of(results: List<Int?>, who: String, sendError: String? = null): TaskRepository.Outcome {
        if (sendError != null) return TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE",
            "پیامک به $who فرستاده نشد: ${sendError.take(80)}", "SMS_SEND_ERROR")
        if (results.isEmpty()) return TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "پیامک به $who فرستاده نشد (پیام خالی بود).", "SMS_EMPTY")
        val failed = results.filterNotNull().firstOrNull { it != RESULT_OK }
        if (failed != null) {
            val okParts = results.count { it == RESULT_OK }
            val partial = if (okParts > 0) " (فقط ${FaDigits.toFa(okParts)} بخش از ${FaDigits.toFa(results.size)} رفت)" else ""
            return TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "پیامک به $who فرستاده نشد: ${codeFa(failed)}$partial. دوباره خودکار نمی‌فرستم.", "SMS_" + codeName(failed))
        }
        if (results.any { it == null }) return TaskRepository.Outcome(RunState.NEEDS_USER, RunStage.NONE, "NONE",
            "پیامک به $who به رادیو داده شد ولی گزارش «فرستاده شد» نیامد؛ معلوم نیست رفته. در پیام‌های گوشی نگاه کن.", "SMS_UNCONFIRMED")
        return TaskRepository.Outcome(RunState.COMPLETED, RunStage.SENT, "SMS_SENT",
            "پیامک به $who فرستاده شد (گزارش ارسال شبکه؛ رسیدن به گوشی طرف جداگانه تأیید نشده).", null, true)
    }
}

/** ۲.۲۹: «اگه بارون میاد بگو»: پیش‌بینی امروزِ open-meteo (همان منبع ویجت هوا) */
object WeatherRule {
    data class Day(val code: Int, val probMax: Int?, val sumMm: Double?)
    data class Verdict(val wet: Boolean, val snow: Boolean, val text: String)

    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${"%.4f".format(java.util.Locale.US, lat)}&longitude=${"%.4f".format(java.util.Locale.US, lon)}" +
            "&daily=weather_code,precipitation_probability_max,precipitation_sum&forecast_days=1&timezone=auto"

    fun parse(json: String): Day? = try {
        val d = JSONObject(json).getJSONObject("daily")
        val code = d.getJSONArray("weather_code").getInt(0)
        val p = d.optJSONArray("precipitation_probability_max")?.let { if (it.isNull(0)) null else it.optInt(0) }
        val s = d.optJSONArray("precipitation_sum")?.let { if (it.isNull(0)) null else it.optDouble(0) }
        Day(code, p, s)
    } catch (_: Exception) { null }

    private val rainCodes = (51..67).toSet() + (80..82) + (95..99)
    private val snowCodes = (71..77).toSet() + (85..86)

    fun verdict(d: Day, city: String): Verdict {
        val snow = d.code in snowCodes
        val rainy = d.code in rainCodes || ((d.probMax ?: 0) >= 50 && (d.sumMm ?: 0.0) >= 0.5)
        val prob = d.probMax?.let { " (احتمال ${FaDigits.toFa(it)}٪)" } ?: ""
        return when {
            snow -> Verdict(true, true, "امروز در $city برف پیش‌بینی شده$prob.")
            rainy -> Verdict(true, false, "امروز در $city باران پیش‌بینی شده$prob؛ چتر یادت نره.")
            else -> Verdict(false, false, "امروز در $city باران پیش‌بینی نشده$prob.")
        }
    }
}

/**
 * ۲.۲۹: سیمِ به‌خاطرسپرده‌ی هر مخاطب (فقط وقتی خود کاربر به «یادم بمونه؟» آره گفت). کلید = hash شماره (نه اسم، نه شماره).
 * دستور همین نوبت همیشه مقدم است؛ حافظه هرگز آن را عوض نمی‌کند.
 */
object SimMemory {
    enum class Source { EXPLICIT, CONTACT_MEMORY, VELORA_DEFAULT, NONE }

    fun get(json: String, hash: String): String? = try { JSONObject(json.ifBlank { "{}" }).optString(hash).takeIf { it.isNotBlank() } } catch (_: Exception) { null }
    fun put(json: String, hash: String, enc: String): String = try { JSONObject(json.ifBlank { "{}" }).put(hash, enc).toString() } catch (_: Exception) { JSONObject().put(hash, enc).toString() }
    fun remove(json: String, hash: String): String = try { JSONObject(json.ifBlank { "{}" }).apply { remove(hash) }.toString() } catch (_: Exception) { "{}" }

    /** @param needs گوشی «هر بار بپرس» است (پیش‌فرض تماس ندارد) */
    fun <S> pick(explicit: S?, perContact: S?, velora: S?, needs: Boolean): Pair<S?, Source> = when {
        explicit != null -> explicit to Source.EXPLICIT
        perContact != null -> perContact to Source.CONTACT_MEMORY
        velora != null && needs -> velora to Source.VELORA_DEFAULT
        else -> null to Source.NONE
    }
}

/** ۲.۲۹: وای‌فای. از اندروید ۱۰ (API 29) اپ‌های عادی نمی‌توانند وای‌فای را روشن/خاموش کنند (setWifiEnabled بی‌اثر است). */
object WifiPolicy {
    enum class Mode { DIRECT, NOTIFY_PANEL }
    fun mode(sdk: Int): Mode = if (sdk < 29) Mode.DIRECT else Mode.NOTIFY_PANEL
    const val PANEL_NOTE = "اندروید ۱۰ به بالا به هیچ اپی اجازه نمی‌دهد وای‌فای را خودش خاموش کند؛ سر وقت اعلان می‌آید و با یک لمس پنل وای‌فای باز می‌شود تا خودت خاموشش کنی."
}

/** ۲.۲۹: پیش‌نویس، کارت تأیید و جواب کارهای غیرتماسی */
object TaskTexts {
    fun draft(op: OpType, params: CallParams, at: TimeExprFa.Result.At, zone: ZoneId, exact: Boolean, actor: Actor, source: String): TaskDraft {
        val rec = Recurrence.of(at.rec)
        val abs = at.absolute || rec.kind == Recurrence.Kind.INTERVAL
        val absMs = if (abs) ZonedDateTime.of(at.at, zone).toInstant().toEpochMilli() else null
        // فاصله‌دار همیشه پنجره‌ای (باتری)؛ آلارم بیداری همیشه setAlarmClock (دقیق)
        val precision = when {
            rec.kind == Recurrence.Kind.INTERVAL -> Precision.WINDOW
            exact -> Precision.EXACT
            else -> Precision.WINDOW
        }
        return TaskDraft(op = op, params = params, zoneId = zone.id, firstDate = at.at.toLocalDate(), wall = at.at.toLocalTime(),
            anchor = if (abs) Anchor.ABSOLUTE else Anchor.WALL, recurrence = rec, absoluteAt = absMs, precision = precision,
            policy = if (op.hasContact && params.raw) ConfirmPolicy.ASK_AT_RUN else if (op == OpType.MESSENGER) ConfirmPolicy.ASK_AT_RUN else ConfirmPolicy.PREAUTHORIZED,
            actor = actor, sourceText = source, graceMs = MisfirePolicy.graceFor(op, rec))
    }

    private fun who(p: CallParams) = if (p.raw) FaDigits.toFa(p.number) else p.name

    /** (متن کارت، گفتار، توضیح کوتاه، جزئیات) */
    fun card(d: TaskDraft, at: LocalDateTime, now: LocalDateTime, intervalRaised: Boolean = false, smsPermissionMissing: Boolean = false): TaskPlanner.Card {
        val p = d.params
        val whenT = TaskPlanner.whenText(at, d.recurrence, now)
        val approx = when {
            d.recurrence.kind == Recurrence.Kind.INTERVAL -> "\nتکرار فاصله‌دار با آلارم غیردقیق اجرا می‌شود (برای باتری؛ ممکن است چند دقیقه جابه‌جا شود)." +
                if (intervalRaised) " کمترین فاصله ${FaDigits.toFa(Recurrence.MIN_INTERVAL_MIN)} دقیقه است." else ""
            d.op == OpType.ALARM -> ""
            d.precision == Precision.WINDOW -> "\n⚠ اجازه‌ی «آلارم و یادآور» نیست؛ ممکن است تا ۱۰ دقیقه دیرتر اجرا شود."
            else -> ""
        }
        val (title, body, how, speech) = when (d.op) {
            OpType.SMS -> Quad("زمان‌بندی پیامک", "به ${p.label()}\nمتن: «${p.text.take(300)}»" + (if (p.simLabel.isNotBlank()) "\nبا ${p.simLabel}" else ""),
                if (p.raw) "سر وقت اعلان می‌آید؛ چون شماره در مخاطب‌ها نیست، با لمس تو فرستاده می‌شود."
                else "سر وقت بدون پرسیدن دوباره فرستاده می‌شود (حتی با گوشی قفل) و فقط اگر شبکه «فرستاده شد» گزارش کرد، می‌گویم فرستاده شد." +
                    if (smsPermissionMissing) "\n⚠ اجازه‌ی «ارسال پیامک» ولورا داده نشده؛ بدون آن فرستاده نمی‌شود." else "",
                "بِه ${if (p.raw) "این شُماره" else p.name} پَیامَک بِفرِستَم؟")
            OpType.MESSENGER -> Quad("زمان‌بندی پیام واتساپ", "به ${p.label()}\nمتن: «${p.text.take(300)}»",
                "واتساپ ارسال خودکار در پس‌زمینه ندارد: سر وقت اعلان می‌آید، با لمس آن واتساپ با همین متن باز می‌شود و «ارسال» را خودت می‌زنی.",
                "سَرِ وَقت یادِت می‌اَندازَم پَیامِ واتساپ رو بِفرِستی؟")
            OpType.REMINDER -> Quad("زمان‌بندی یادآور", "«${p.text.ifBlank { "یادآور" }.take(200)}»", "سر وقت اعلان می‌آید (و اگر ولورا باز باشد، با صدا هم می‌گویم).", "یادآوَر رو بِذارَم؟")
            OpType.ALARM -> Quad("آلارم بیداری", p.text.takeIf { it.isNotBlank() }?.let { "«${it.take(80)}»" } ?: "آلارم",
                "آلارم خود ولورا: سر وقت صفحه‌ی آلارم با صدای زنگ (حتی روی قفل) و دکمه‌ی «خاموش» و «۱۰ دقیقه بعد». در اپ ساعت گوشی دیده نمی‌شود؛ در «کارهای زمان‌بندی‌شده» است.",
                "آلارم رو بِذارَم؟")
            OpType.WIFI_OFF -> Quad("خاموش کردن وای‌فای", "وای‌فای",
                if (WifiPolicy.mode(android.os.Build.VERSION.SDK_INT) == WifiPolicy.Mode.DIRECT) "سر وقت وای‌فای خاموش می‌شود و نتیجه را بررسی می‌کنم." else WifiPolicy.PANEL_NOTE,
                "بِذارَم؟")
            OpType.WEATHER -> Quad("بررسی هوا", "شهر: ${p.extra.ifBlank { "شهر ویجت هوا" }}", "سر وقت پیش‌بینی امروز را می‌گیرم و فقط اگر باران یا برف بیاید اعلان می‌دهم (نتیجه همیشه در سابقه‌ی کار هست).", "بِذارَم؟")
            OpType.TELEGRAM -> Quad("پیام زمان‌بندی‌شده در تلگرام", "به ${p.label()}\nمتن: «${p.text.take(300)}»",
                "با «زمان‌بندی پیام» خود تلگرام (Schedule message): همین الان چت را در تلگرام باز می‌کنم، متن را می‌نویسم و برای همین زمان زمان‌بندی می‌کنم؛ " +
                    "سر وقت خود تلگرام می‌فرستد (حتی اگر ولورا خاموش باشد). گوشی باید همین الان باز باشد و چند ثانیه دست به صفحه نزن.",
                "پیامِ تِلِگرام رو بَرایِ ${who(p)} زَمان‌بَندی کُنَم؟")
            else -> Quad(d.op.fa, p.label(), "", "بِذارَم؟")
        }
        val text = "$title\n$body\n$whenT (${d.zoneId})\n$how$approx"
        return TaskPlanner.Card(text, speech, title, text.substringAfter('\n'))
    }

    fun reply(d: TaskDraft, at: LocalDateTime, now: LocalDateTime, exact: Boolean): Pair<String, String> {
        val p = d.params
        val w = TaskPlanner.whenText(at, d.recurrence, now)
        val base = when (d.op) {
            OpType.SMS -> if (p.raw) "باشه، $w یادت می‌ندازم پیامک رو به ${who(p)} بفرستی." else "باشه، $w پیامک رو به ${who(p)} می‌فرستم" + (if (p.simLabel.isNotBlank()) " (با ${p.simLabel})." else ".")
            OpType.MESSENGER -> "باشه، $w اعلان می‌دم که پیام واتساپ به ${who(p)} رو با یه لمس بفرستی."
            OpType.REMINDER -> "باشه، $w یادت می‌ندازم" + (if (p.text.isNotBlank()) ": «${p.text.take(80)}»." else ".")
            OpType.ALARM -> "باشه، آلارم $w گذاشته شد (آلارم خود ولورا، نه اپ ساعت)."
            OpType.WIFI_OFF -> if (WifiPolicy.mode(android.os.Build.VERSION.SDK_INT) == WifiPolicy.Mode.DIRECT) "باشه، $w وای‌فای رو خاموش می‌کنم."
                else "باشه، $w اعلان می‌دم تا با یه لمس وای‌فای رو خاموش کنی (اندروید ۱۰ به بالا اجازه‌ی خاموش کردن خودکار نمی‌ده)."
            OpType.TELEGRAM -> "باشه، پیام تلگرام به ${who(p)} برای $w توی خود تلگرام زمان‌بندی شد (پیام‌های زمان‌بندی‌شده‌ی همون چت)."
            OpType.WEATHER -> "باشه، $w هوا رو چک می‌کنم و اگه بارون یا برف بیاد خبرت می‌کنم."
            else -> "باشه، $w."
        }
        val warn = if (!exact && d.op != OpType.ALARM && d.op != OpType.TELEGRAM && d.recurrence.kind != Recurrence.Kind.INTERVAL) " اجازه‌ی آلارم دقیق نیست، پس ممکنه تا ۱۰ دقیقه دیرتر بشه." else ""
        return base + warn to "باشه، گُذاشتَم."
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: String)
}
