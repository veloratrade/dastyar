package ir.dastyar.agent.schedule

import org.json.JSONObject

/**
 * ۲.۲۸: مدل کار زمان‌بندی‌شده (منطق خالص). فعلاً فقط تماس (CALL / SMART_CALL)؛ بقیه‌ی انواع بعداً به همین مدل اضافه می‌شوند.
 * چرخه‌ی حالت (مشخصات بند ۸): DRAFT → AWAITING_CONFIRMATION → SCHEDULED → RUNNING → COMPLETED | FAILED | RETRY_PENDING |
 * EXPIRED | BLOCKED_BY_PERMISSION | NEEDS_USER؛ و CANCELLED. کار تکراری بعد از هر اجرا دوباره SCHEDULED می‌شود.
 */
enum class TaskStatus { DRAFT, AWAITING_CONFIRMATION, SCHEDULED, RUNNING, COMPLETED, FAILED, RETRY_PENDING, CANCELLED, EXPIRED, BLOCKED_BY_PERMISSION, NEEDS_USER, PAUSED;
    val active get() = this == SCHEDULED || this == RETRY_PENDING || this == RUNNING
}

enum class RunState { RUNNING, COMPLETED, FAILED, RETRY_PENDING, EXPIRED, BLOCKED_BY_PERMISSION, NEEDS_USER, CANCELLED }

/** مرحله‌ای که مدرکش واقعاً دیده شد (هرگز بالاتر از مدرک گزارش نمی‌شود؛ ممیزی بخش ۴.۳) */
enum class RunStage { NONE, INITIATED, CONNECTED, CALL_COMPLETED, CONVERSATION_COMPLETED,
    /** ۲.۲۹: پیامک: رادیو «فرستاده شد» گزارش داد (RESULT_OK برای همه‌ی بخش‌ها)؛ یادآور/آلارم/هوا: اعلان واقعاً نشان داده شد */
    SENT, NOTIFIED }

/**
 * ۲.۲۸: CALL، SMART_CALL. ۲.۲۹: SMS (پیامک خودکار با SmsManager)، MESSENGER (واتساپ: سر وقت اعلانِ «بفرست» — ارسال با لمس خود کاربر)،
 * REMINDER (اعلان + گفتن اگر ولورا فعال است)، ALARM (آلارم بیداری خود موتور: setAlarmClock + اعلان تمام‌صفحه + صدا)،
 * WIFI_OFF (اندروید ≤ ۹ مستقیم؛ ۱۰ به بالا فقط اعلان + پنل وای‌فای)، WEATHER (پیش‌بینی open-meteo؛ فقط اگر باران/برف است اعلان).
 */
enum class OpType { CALL, SMART_CALL, SMS, MESSENGER, REMINDER, ALARM, WIFI_OFF, WEATHER,
    /** ۲.۲۹.۱: پیام زمان‌بندی‌شده‌ی خودِ تلگرام («Schedule message»)؛ همان لحظه‌ی ساخت در تلگرام ثبت می‌شود، ولورا سر وقت کاری نمی‌کند (فقط سابقه) */
    TELEGRAM;
    val isCall get() = this == CALL || this == SMART_CALL
    /** کاری که مخاطب دارد (حل‌شده هنگام زمان‌بندی) */
    val hasContact get() = isCall || this == SMS || this == MESSENGER || this == TELEGRAM
    /** ۲.۲۹.۱: کار به اپ دیگری سپرده شده (آلارمی در ولورا ندارد) */
    val handedOff get() = this == TELEGRAM
    val fa: String get() = when (this) {
        CALL -> "تماس"; SMART_CALL -> "تماس هوشمند"; SMS -> "پیامک"; MESSENGER -> "پیام واتساپ"; REMINDER -> "یادآور"
        ALARM -> "آلارم بیداری"; WIFI_OFF -> "خاموش کردن وای‌فای"; WEATHER -> "بررسی هوا"; TELEGRAM -> "پیام زمان‌بندی‌شده‌ی تلگرام"
    }
}

/**
 * تصمیم کاربر (۲۰۲۶-۱۲-۱۹): تماس با مخاطبی که هنگام زمان‌بندی حل و تأیید شد، سر وقت بی‌پرسش (PREAUTHORIZED)، حتی با گوشی قفل.
 * شماره‌ی خام/ناشناس: ASK_AT_RUN (اعلان ← باز کردن قفل ← لمس).
 */
enum class ConfirmPolicy { PREAUTHORIZED, ASK_AT_RUN }

/** EXACT = setExactAndAllowWhileIdle؛ WINDOW = setWindow (اجازه‌ی آلارم دقیق نیست؛ «حدوداً») */
enum class Precision { EXACT, WINDOW }

/** WALL = «ساعت ۷ صبح» (با تغییر منطقه، همان ساعت محلی)؛ ABSOLUTE = «نیم ساعت دیگه» (لحظه‌ی مطلق) */
enum class Anchor { WALL, ABSOLUTE }

enum class Actor { USER_VOICE, USER_TOUCH, USER_TYPED, SYSTEM }

/** پارامترهای تماس (کل این شیء رمزگذاری‌شده ذخیره می‌شود) */
data class CallParams(
    val name: String,
    val type: String,
    val number: String,
    /** hash شماره‌ی بین‌المللی (تشخیص «شماره‌ی مخاطب عوض شد» در لحظه‌ی اجرا) */
    val numberHash: String,
    /** ContactsContract LOOKUP_KEY (خالی برای شماره‌ی خام) */
    val lookupKey: String,
    val raw: Boolean,
    val goal: String = "",
    /** ۲.۲۸.۱: سیم انتخاب‌شده هنگام زمان‌بندی (گوشی دوسیم «هر بار بپرس»)؛ ۰ = پیش‌فرض گوشی */
    val simSlot: Int = 0,
    val simAccountComponent: String = "",
    val simAccountId: String = "",
    val simCarrier: String = "",
    /** ۲.۲۹: متن پیامک/پیام، متن یادآور، برچسب آلارم */
    val text: String = "",
    /** ۲.۲۹: شناسه‌ی اشتراک سیم برای SmsManager (‎-1 = پیش‌فرض پیامک گوشی) */
    val simSubId: Int = -1,
    /** ۲.۲۹: پیام‌رسان (whatsapp) یا شهر (هوا) */
    val extra: String = ""
) {
    val last3 get() = number.filter { it.isDigit() }.takeLast(3)
    /** «سارا (موبایل، آخرش ۱۲۳)» */
    fun label(): String = if (raw) ir.dastyar.agent.FaDigits.toFa(number) else
        "$name (${type.ifBlank { "شماره" }}، آخرش ${ir.dastyar.agent.FaDigits.toFa(last3)})"

    fun toJson(): String = JSONObject().put("name", name).put("type", type).put("number", number).put("hash", numberHash)
        .put("lookup", lookupKey).put("raw", raw).put("goal", goal)
        .put("simSlot", simSlot).put("simComp", simAccountComponent).put("simId", simAccountId).put("simCarrier", simCarrier)
        .put("text", text).put("simSub", simSubId).put("extra", extra).toString()

    val simLabel: String get() = if (simSlot <= 0) "" else "سیم ${ir.dastyar.agent.FaDigits.toFa(simSlot)}" + (if (simCarrier.isNotBlank()) " ($simCarrier)" else "")

    companion object {
        fun fromJson(s: String?): CallParams? = if (s == null) null else try {
            val o = JSONObject(s)
            CallParams(o.optString("name"), o.optString("type"), o.optString("number"), o.optString("hash"), o.optString("lookup"), o.optBoolean("raw"), o.optString("goal"),
                o.optInt("simSlot", 0), o.optString("simComp"), o.optString("simId"), o.optString("simCarrier"),
                o.optString("text"), o.optInt("simSub", -1), o.optString("extra"))
        } catch (_: Exception) { null }

        /** ۲.۲۹: پارامتر کار بی مخاطب (یادآور، آلارم، وای‌فای، هوا) */
        fun noContact(text: String = "", extra: String = "") = CallParams("", "", "", "", "", raw = false, text = text, extra = extra)

        fun hashNumber(number: String): String {
            val intl = ir.dastyar.agent.PhoneUtil.international(number)
            val d = java.security.MessageDigest.getInstance("SHA-256").digest(("velora-call:" + intl).toByteArray())
            return d.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}

/** پیش‌نویس کار (هنوز ذخیره نشده): خروجی Planner و ورودی TaskRepository.create */
data class TaskDraft(
    val op: OpType,
    val params: CallParams,
    val zoneId: String,
    val firstDate: java.time.LocalDate,
    val wall: java.time.LocalTime,
    val anchor: Anchor,
    val recurrence: Recurrence,
    /** برای ABSOLUTE: لحظه‌ی دقیق (UTC ms) */
    val absoluteAt: Long? = null,
    val precision: Precision = Precision.EXACT,
    val policy: ConfirmPolicy,
    val actor: Actor,
    val sourceText: String,
    val graceMs: Long = MisfirePolicy.CALL_GRACE_MS
)

/** کار با پارامترهای رمزگشایی‌شده */
data class Task(val e: ir.dastyar.agent.schedule.db.TaskEntity, val params: CallParams?, val sourceText: String?, val lastResult: String?) {
    val id get() = e.id
    val status get() = TaskStatus.valueOf(e.status)
    val op get() = OpType.valueOf(e.opType)
    val recurrence get() = Recurrence.decode(e.recurrence)
    val policy get() = ConfirmPolicy.valueOf(e.confirmPolicy)
}

/**
 * سیاست اجرای دیرهنگام (ممیزی S-T8): تماسی که بیش از ۱۰ دقیقه دیر رسیده (گوشی خاموش بود، Doze، …) زده نمی‌شود؛ EXPIRED + اعلان.
 * آلارمی که زودتر از موعد رسید (تغییر ساعت دستگاه) دوباره برای موعد گذاشته می‌شود.
 */
object MisfirePolicy {
    const val CALL_GRACE_MS = 10 * 60_000L
    /** ۲.۲۹: مهلت دیرکرد هر نوع کار: پیامک ۳۰ دقیقه، یادآور ۱۲ ساعت (یادآور دیر هم مفید است؛ با «دیر» گفته می‌شود)، آلارم ۳۰ دقیقه، بقیه ۱ ساعت.
     *  تکرار فاصله‌دار: حداکثر نصف فاصله (occurrence جاافتاده انباشته نمی‌شود). */
    fun graceFor(op: OpType, rec: Recurrence): Long {
        val base = when (op) {
            OpType.CALL, OpType.SMART_CALL -> CALL_GRACE_MS
            OpType.SMS, OpType.MESSENGER -> 30 * 60_000L
            OpType.REMINDER -> 12 * 3600_000L
            OpType.ALARM -> 30 * 60_000L
            OpType.WIFI_OFF, OpType.WEATHER, OpType.TELEGRAM -> 3600_000L
        }
        return if (rec.kind == Recurrence.Kind.INTERVAL) minOf(base, rec.intervalMin * 30_000L) else base
    }
    /** «در حال تماس»: هر ۲ دقیقه دوباره، تا پایان مهلت */
    const val BUSY_RETRY_MS = 2 * 60_000L
    const val EARLY_TOLERANCE_MS = 60_000L

    enum class Decision { RUN, EXPIRE, TOO_EARLY }

    fun decide(occurrenceAt: Long, now: Long, graceMs: Long): Decision = when {
        now < occurrenceAt - EARLY_TOLERANCE_MS -> Decision.TOO_EARLY
        now - occurrenceAt > graceMs -> Decision.EXPIRE
        else -> Decision.RUN
    }

    /** دوباره امتحان (فقط پیش از شماره‌گیری) تا وقتی از مهلت نگذشته */
    fun retryAt(occurrenceAt: Long, now: Long, graceMs: Long): Long? {
        val at = now + BUSY_RETRY_MS
        return if (at - occurrenceAt <= graceMs) at else null
    }
}

/**
 * عملیات ساخت‌یافته‌ی ذخیره‌شده که در لحظه‌ی اجرا به ActionExecutor.executeScheduled داده می‌شود (متن کاربر دوباره به مدل نمی‌رود).
 * @param number شماره‌ای که همین الان با LOOKUP_KEY + hash دوباره پیدا شد
 * @param contact مخاطب حل‌شده (CONTACT_CALL)؛ false = شماره‌ی خام (UNLOCK)
 */
data class ScheduledCallOp(val smart: Boolean, val number: String, val label: String, val goal: String, val contact: Boolean, val preauthorized: Boolean,
                           val simAccountComponent: String = "", val simAccountId: String = "")
