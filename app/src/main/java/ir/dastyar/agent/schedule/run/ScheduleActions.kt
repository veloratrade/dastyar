package ir.dastyar.agent.schedule.run

import ir.dastyar.agent.ActionExecutor
import ir.dastyar.agent.AgentService
import ir.dastyar.agent.CallGuard
import ir.dastyar.agent.CallIntent
import ir.dastyar.agent.FinishGate
import ir.dastyar.agent.PhoneUtil
import ir.dastyar.agent.SafetyGuard
import ir.dastyar.agent.schedule.Actor
import ir.dastyar.agent.schedule.CallParams
import ir.dastyar.agent.schedule.Precision
import ir.dastyar.agent.schedule.Recurrence
import ir.dastyar.agent.schedule.SimPolicy
import ir.dastyar.agent.schedule.TaskPlanner
import ir.dastyar.agent.schedule.TimeExprFa
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * ۲.۲۸ (P2): زمان‌بندی تماس هنگام دستور کاربر. مخاطب همین الان حل می‌شود (MULTIPLE ⇒ سؤال)، کارت تأیید «کی + کِی دقیق» نشان داده
 * می‌شود (همیشه؛ تأییدهای قبلی ConfirmScope و «آره»ی ask_user روی آن اثر ندارند — ممیزی S-T3)، بعد ذخیره و آلارم.
 */
class ScheduleActions(private val service: AgentService) {
    private val ctx get() = service.applicationContext
    /** گفتار جواب آخرین زمان‌بندی موفق (برای مسیر محلی) */
    @Volatile var lastSpeech: String = ""
        private set

    suspend fun schedule(call: CallIntent.Call, at: TimeExprFa.Result.At, choice: Int, actor: Actor, source: String): String {
        val now = LocalDateTime.now()
        if (!at.at.isAfter(now)) return "PAST: این زمان گذشته است؛ از کاربر زمان آینده را بپرس."
        if (Duration.between(now, at.at).toDays() > 366) return "TOO_FAR: بیش از یک سال بعد زمان‌بندی نمی‌شود."
        val (num, msg) = service.actions.comm.resolve(call.who, choice)
        if (num == null) return msg ?: "خطا"
        // مخاطب بی LOOKUP_KEY مثل شماره‌ی خام رفتار می‌کند (در لحظه‌ی اجرا لمس لازم است)
        val raw = PhoneUtil.looksLikeNumber(call.who) || num.lookupKey.isBlank()
        val params = CallParams(num.name, num.type, num.number, CallParams.hashNumber(num.number), num.lookupKey, raw)
        val exact = AlarmScheduler.canExact(ctx)
        val zone = ZoneId.systemDefault()
        val draft = TaskPlanner.draft(call, params, at, zone, exact, actor, source)
        val simWarn = PermissionProbe.sim(ctx) == SimPolicy.Verdict.NEEDS_USER
        val card = TaskPlanner.card(draft, at.at, now, simWarn)
        val ok = service.overlay.askConfirmation(card.text, card.speech, SafetyGuard.Risk.CALL, card.desc, card.detail)
        if (!ok) return ActionExecutor.REJECTED
        val t = Schedule.repo(ctx).create(draft) ?: return "PAST: این زمان گذشته است."
        val prec = AlarmScheduler.arm(ctx, t)
        val (reply, sp) = TaskPlanner.reply(draft, at.at, now, prec == Precision.EXACT)
        lastSpeech = sp
        val extra = buildString {
            if (!ScheduleNotifier.enabled(ctx)) append(" اعلان‌های ولورا خاموش است؛ نتیجه فقط در «کارهای زمان‌بندی‌شده» دیده می‌شود.")
            if (simWarn) append(" سیم‌کارت پیش‌فرض تماس تنظیم نیست؛ آن موقع فقط خبرت می‌کنم.")
        }
        Schedule.log("created ${Schedule.short(t.id)} op=${t.op} rec=${t.e.recurrence} anchor=${t.e.anchor} in ${(t.e.nextRunAt!! - System.currentTimeMillis()) / 1000}s precision=$prec policy=${t.policy}")
        return "${FinishGate.VERIFIED} SCHEDULED ${Schedule.short(t.id)}: $reply$extra"
    }

    /** متن جواب کاربر از نتیجه‌ی موفق */
    fun replyOf(result: String): String = result.substringAfter(": ", result)

    private fun recurrenceArg(a: JSONObject, at: LocalDateTime): Recurrence {
        val r = a.optString("recurrence").lowercase()
        if (r == "daily") return Recurrence.DAILY
        if (r != "weekly") return Recurrence.NONE
        val names = a.optString("weekdays").lowercase().split(',', ' ', '،').map { it.trim() }.filter { it.isNotBlank() }
        val days = names.mapNotNull { n -> DayOfWeek.values().firstOrNull { it.name.lowercase().startsWith(n.take(3)) } }.toMutableSet()
        if (days.isEmpty()) days.add(at.dayOfWeek)
        return Recurrence(Recurrence.Kind.WEEKLY, days)
    }

    /** ابزار مدل schedule_task: فقط وقتی خود درخواست کاربر دستور تماس + زمان دارد (ممیزی S-T4: محتوای صفحه/پیام کار نمی‌سازد) */
    suspend fun fromModel(a: JSONObject): String {
        val req = service.actions.calls.request.ifBlank { service.currentRequest }
        if (!CallGuard.explicitCommand(req) || !TimeExprFa.mentionsTime(req))
            return "NO_SCHEDULE_COMMAND: درخواست خود کاربر دستور تماس با زمان آینده ندارد؛ چیزی زمان‌بندی نشد. فقط به دستور صریح کاربر زمان‌بندی کن."
        val who = a.optString("who").trim()
        if (who.isBlank()) return "خطا: who خالی است."
        val smart = a.optString("op") == "smart_call" && a.optString("goal").isNotBlank()
        val now = LocalDateTime.now()
        val iso = a.optString("when").trim()
        val res: TimeExprFa.Result = when {
            iso.isNotBlank() -> try {
                val dt = LocalDateTime.parse(iso.take(16))
                TimeExprFa.Result.At(dt, when (val r = recurrenceArg(a, dt)) { Recurrence.DAILY -> TimeExprFa.Rec.Daily; Recurrence.NONE -> TimeExprFa.Rec.None; else -> TimeExprFa.Rec.Weekly(r.days) }, false)
            } catch (_: Exception) { return "خطا: when باید به شکل 2026-12-20T07:00 (زمان محلی) باشد." }
            a.optString("time_text").isNotBlank() -> TimeExprFa.parse(a.optString("time_text"), now)
            else -> TimeExprFa.parse(req, now)
        }
        return when (res) {
            is TimeExprFa.Result.At -> schedule(CallIntent.Call(who, if (smart) a.optString("goal") else ""), res, a.optInt("choice", 0), Actor.USER_VOICE, req)
            is TimeExprFa.Result.Ask -> "NEED_TIME: ${res.question} — با ask_user همین را کوتاه بپرس و بعد schedule_task را با when دقیق بزن."
            is TimeExprFa.Result.Past -> "PAST: این زمان امروز گذشته است؛ بپرس منظورش فرداست یا زمان دیگر."
            TimeExprFa.Result.None -> "NEED_TIME: زمان معلوم نیست؛ با ask_user بپرس کی."
        }
    }

    private fun whenOf(t: ir.dastyar.agent.schedule.Task): String {
        val occ = t.e.nextRunAt ?: return "—"
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        return TaskPlanner.whenText(LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z), t.recurrence, LocalDateTime.now())
    }

    suspend fun list(): String {
        val ts = Schedule.repo(ctx).active()
        if (ts.isEmpty()) return "${FinishGate.VERIFIED} هیچ کار زمان‌بندی‌شده‌ی فعالی نیست."
        return FinishGate.VERIFIED + " کارهای فعال:\n" + ts.mapIndexed { i, t ->
            "${i + 1}. id=${Schedule.short(t.id)} | ${if (t.op.name == "SMART_CALL") "تماس هوشمند" else "تماس"} با ${t.params?.label() ?: "?"} | ${whenOf(t)}"
        }.joinToString("\n")
    }

    suspend fun cancel(id: String, who: String): String {
        val repo = Schedule.repo(ctx)
        val ts = repo.active()
        val m = when {
            id.isNotBlank() -> ts.filter { it.id.startsWith(id.trim()) }
            who.isNotBlank() -> ts.filter { t -> t.params?.let { PhoneUtil.nameMatches(it.name, who) || PhoneUtil.international(it.number) == PhoneUtil.international(who) } == true }
            else -> emptyList()
        }
        if (m.isEmpty()) return "NOT_FOUND: کار فعالی با این مشخصات نیست. با list_tasks ببین."
        if (m.size > 1) return "MULTIPLE_TASKS: چند کار جور است:\n" + m.joinToString("\n") { "id=${Schedule.short(it.id)} | ${it.params?.label()} | ${whenOf(it)}" } + "\nبپرس کدام، بعد cancel_task را با id بزن."
        val t = m[0]
        repo.cancel(t.id, Actor.USER_VOICE)
        AlarmScheduler.disarm(ctx, t.id)
        ScheduleNotifier.dismiss(ctx, t.id)
        Schedule.log("cancelled ${Schedule.short(t.id)} by model tool")
        return "${FinishGate.VERIFIED} لغو شد: تماس با ${t.params?.name ?: "?"} (${whenOf(t)})."
    }
}
