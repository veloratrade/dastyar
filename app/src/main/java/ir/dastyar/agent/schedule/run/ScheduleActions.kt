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

    /** ۲.۲۸.۱: کار منتظر جواب «با کدوم سیم‌کارت؟» (مسیر محلی و مدل هر دو) */
    data class PendingSim(val call: CallIntent.Call, val at: TimeExprFa.Result.At, val choice: Int, val actor: Actor, val source: String,
                          val sims: List<ir.dastyar.agent.SimChoice.Sim>, val suggested: ir.dastyar.agent.SimChoice.Sim?, val time: Long,
                          /** ۲.۲۹: کار غیرتماسی (پیامک) منتظر سیم */
                          val spec: TaskSpec? = null)

    /** ۲.۲۹: درخواست کار غیرتماسی (پیامک/واتساپ/یادآور/آلارم/وای‌فای/هوا) */
    data class TaskSpec(val op: ir.dastyar.agent.schedule.OpType, val who: String, val text: String, val extra: String = "", val intervalRaised: Boolean = false)

    /** ۲.۲۹: «سیم X رو برای سعید یادم بمونه؟» (حافظه‌ی سیمِ هر مخاطب؛ فقط با «آره»ی صریح) */
    data class ContactSimOffer(val sim: ir.dastyar.agent.SimChoice.Sim, val hash: String, val name: String, val time: Long)
    @Volatile var contactSimOffer: ContactSimOffer? = null
    @Volatile var pendingSim: PendingSim? = null
    fun pendingSimValid(now: Long = System.currentTimeMillis()) = pendingSim?.let { now - it.time < SIM_WAIT_MS } == true
    /** ۲.۲۸.۱: پیشنهاد «این سیم رو برای تماس‌های ولورا یادم بمونه؟» بعد از انتخاب سیم */
    @Volatile var rememberOffer: Pair<ir.dastyar.agent.SimChoice.Sim, Long>? = null
    /** لحظه‌ی آخرین زمان‌بندیِ تأییدشده (ذخیره + آلارم) — برای ClaimGuard */
    @Volatile var lastCreatedAt: Long = 0L

    companion object {
        const val SIM_WAIT_MS = 3 * 60_000L
        const val NEED_SIM = "NEED_SIM"
        const val FAILED_SAVE = "FAILED_SAVE"
    }

    /** ۲.۳۲.۱۲ §28: مخاطبِ همین زمان‌بندی دقیقاً یکی بود (اسم دقیق یا انتخاب کاربر)؛ شماره‌ی خام قطعی نیست */
    private fun targetCertain(): Boolean = service.actions.comm.lastMatch.let { it == ir.dastyar.agent.CallConfirm.Match.EXACT || it == ir.dastyar.agent.CallConfirm.Match.PICKED }

    suspend fun schedule(call: CallIntent.Call, at: TimeExprFa.Result.At, choice: Int, actor: Actor, source: String,
                         simRef: ir.dastyar.agent.SimChoice.Ref? = null, simPicked: ir.dastyar.agent.SimChoice.Sim? = null): String {
        val now = LocalDateTime.now()
        if (ir.dastyar.agent.schedule.ModelWhen.tooSoon(at, now)) { Schedule.log("reject when=too-soon"); return "PAST: این زمان گذشته یا همین الان است؛ از کاربر زمان آینده را بپرس." }
        if (Duration.between(now, at.at).toDays() > 366) return "TOO_FAR: بیش از یک سال بعد زمان‌بندی نمی‌شود."
        val (num, msg) = service.actions.comm.resolve(call.who, choice)
        if (num == null) return msg ?: "خطا"
        // مخاطب بی LOOKUP_KEY مثل شماره‌ی خام رفتار می‌کند (در لحظه‌ی اجرا لمس لازم است)
        val raw = PhoneUtil.looksLikeNumber(call.who) || num.lookupKey.isBlank()
        // ۲.۲۸.۱: سیم‌کارت. صریح (در جمله یا جواب سؤال) ← سیمِ ذخیره‌شده‌ی ولورا ← اگر گوشی «هر بار بپرس» است: یک سؤال
        var sims = ir.dastyar.agent.SimProbe.list(ctx)
        if (sims == null && (simRef != null || PermissionProbe.sim(ctx) == SimPolicy.Verdict.NEEDS_USER))
            if (ir.dastyar.agent.HelperActivity.ensure(service, "برای انتخاب سیم‌کارت تماس، ولورا به اجازه‌ی «وضعیت تلفن» نیاز دارد (به محتوای تماس دسترسی ندارد).", android.Manifest.permission.READ_PHONE_STATE))
                sims = ir.dastyar.agent.SimProbe.list(ctx)
        val saved = sims?.let { ir.dastyar.agent.SimChoice.findSaved(service.prefs.callSim, it) }
        val needs = ir.dastyar.agent.SimProbe.needsChoice(ctx, sims)
        // ۲.۲۹: سیمِ به‌خاطرسپرده‌ی همین مخاطب (فقط وقتی همین نوبت سیمی گفته نشده)
        val contactSim = if (simPicked == null && simRef == null && sims != null && !raw)
            ir.dastyar.agent.schedule.SimMemory.get(service.prefs.contactSims, CallParams.hashNumber(num.number))?.let { ir.dastyar.agent.SimChoice.findSaved(it, sims) } else null
        val sim: ir.dastyar.agent.SimChoice.Sim? = simPicked ?: contactSim ?: when {
            simRef != null && sims != null -> ir.dastyar.agent.SimChoice.resolve(simRef, sims, saved) ?: run {
                pendingSim = PendingSim(call, at, choice, actor, source, sims!!, saved, System.currentTimeMillis())
                val (q, _) = ir.dastyar.agent.SimChoice.question(sims!!, saved)
                Schedule.log("sim decision=ask(unmatched-ref) sims=${sims!!.size}")
                return "$NEED_SIM: $q — با ask_user همین را بپرس و بعد schedule_task را با sim (شماره‌ی شکاف یا اسم اپراتور) دوباره بزن."
            }
            saved != null && needs -> saved
            needs -> {
                pendingSim = PendingSim(call, at, choice, actor, source, sims!!, null, System.currentTimeMillis())
                val (q, _) = ir.dastyar.agent.SimChoice.question(sims!!, null)
                Schedule.log("sim decision=ask sims=${sims!!.size}")
                return "$NEED_SIM: $q — با ask_user همین را بپرس و بعد schedule_task را با sim (شماره‌ی شکاف یا اسم اپراتور) دوباره بزن."
            }
            else -> null
        }
        Schedule.log("sim decision=${when { sim == null -> if (needs) "none" else "phone-default"; simPicked != null || simRef != null -> "chosen-slot${sim.slot}"; else -> "velora-saved-slot${sim.slot}" }}")
        val params = CallParams(num.name, num.type, num.number, CallParams.hashNumber(num.number), num.lookupKey, raw,
            simSlot = sim?.slot ?: 0, simAccountComponent = sim?.accountComponent.orEmpty(), simAccountId = sim?.accountId.orEmpty(), simCarrier = sim?.carrier.orEmpty())
        val exact = AlarmScheduler.canExact(ctx)
        val zone = ZoneId.systemDefault()
        val draft = TaskPlanner.draft(call, params, at, zone, exact, actor, source)
        val simWarn = sim == null && PermissionProbe.sim(ctx) == SimPolicy.Verdict.NEEDS_USER
        val card = TaskPlanner.card(draft, at.at, now, simWarn)
        // ۲.۳۲.۱۲ §28 (ConfirmPolicy): مخاطب قطعی + زمان معلوم + صدای کافی ⇒ بی سؤال (متن کار روی صفحه)؛ وگرنه یک سؤال گفتاری
        val plan = ir.dastyar.agent.ConfirmPolicy.decide(ir.dastyar.agent.ConfirmPolicy.In(SafetyGuard.Risk.CALL,
            targetCertain = targetCertain(), voiceOk = service.security.voiceOkFor("schedule_task")))
        Schedule.log("confirm policy=${plan.name} op=call")
        if (plan == ir.dastyar.agent.ConfirmPolicy.D.RUN) service.notifyStep(card.text.take(160))
        val ok = plan == ir.dastyar.agent.ConfirmPolicy.D.RUN || service.overlay.askConfirmation(card.text, card.speech, SafetyGuard.Risk.CALL, card.desc, card.detail)
        if (!ok) { Schedule.log("confirm card rejected"); return ActionExecutor.REJECTED }
        // ۲.۲۸.۱: فقط بعد از ذخیره + آلارم + بازخوانی «زمان‌بندی کردم» گفته می‌شود
        val repo = Schedule.repo(ctx)
        val created = repo.createOrExisting(draft) ?: run { Schedule.log("create failed (past)"); return "PAST: این زمان گذشته است." }
        if (created.duplicate) return duplicateReply(created.task)
        val t = created.task
        val prec = AlarmScheduler.arm(ctx, t)
        val check = repo.get(t.id)
        val okSaved = prec != null && check != null && check.status.active && (check.e.nextRunAt ?: 0L) > System.currentTimeMillis() + 30_000L && AlarmScheduler.isArmed(ctx, t.id)
        if (!okSaved) {
            Schedule.log("create ${Schedule.short(t.id)} verify FAILED armed=${prec != null} active=${check?.status?.active} ahead=${((check?.e?.nextRunAt ?: 0L) - System.currentTimeMillis()) / 1000}s")
            try { repo.cancel(t.id, Actor.SYSTEM); AlarmScheduler.disarm(ctx, t.id) } catch (_: Throwable) {}
            return "$FAILED_SAVE: کار ذخیره یا آلارمش ثبت نشد؛ چیزی زمان‌بندی نشد. صادقانه به کاربر بگو زمان‌بندی نشد."
        }
        val (reply, sp) = TaskPlanner.reply(draft, at.at, now, prec == Precision.EXACT)
        lastSpeech = sp
        lastCreatedAt = System.currentTimeMillis()
        val extra = buildString {
            if (!ScheduleNotifier.enabled(ctx)) append(" اعلان‌های ولورا خاموش است؛ نتیجه فقط در «کارهای زمان‌بندی‌شده» دیده می‌شود.")
            if (simWarn) append(" سیم‌کارت پیش‌فرض تماس تنظیم نیست و سیم‌ها خوانده نشد؛ آن موقع فقط خبرت می‌کنم.")
            // سیم را خود کاربر همین الان انتخاب کرد و ولورا هنوز سیم ذخیره‌شده ندارد: یک پیشنهاد
            if (sim != null && (simPicked != null || simRef != null) && service.prefs.callSim.isBlank()) {
                rememberOffer = sim to System.currentTimeMillis()
                append(" ${sim.label()} رو برای تماس‌های ولورا یادم بمونه؟")
            } else if (sim != null && (simPicked != null || simRef != null) && !raw && contactSim == null) {
                // ۲.۲۹: سیم پیش‌فرض ولورا هست ولی برای این مخاطب سیم دیگری گفت: پیشنهاد به‌خاطرسپردن برای همین مخاطب
                contactSimOffer = ContactSimOffer(sim, CallParams.hashNumber(num.number), num.name, System.currentTimeMillis())
                append(" ${sim.label()} رو برای ${num.name} یادم بمونه؟")
            }
        }
        Schedule.log("created ${Schedule.short(t.id)} op=${t.op} rec=${t.e.recurrence} anchor=${t.e.anchor} in ${(t.e.nextRunAt!! - System.currentTimeMillis()) / 1000}s precision=$prec policy=${t.policy} sim=${sim?.let { "slot${it.slot}" } ?: "default"} verified=true")
        return "${FinishGate.VERIFIED} SCHEDULED ${Schedule.short(t.id)}: $reply$extra"
    }

    /** ۲.۲۹: همان کار از قبل هست (ضدتکرار): کار دوم ساخته نمی‌شود؛ آلارم همان یکی دوباره ثبت می‌شود */
    private fun duplicateReply(t: ir.dastyar.agent.schedule.Task): String {
        if (t.status.active) AlarmScheduler.arm(ctx, t)
        Schedule.log("create duplicate of ${Schedule.short(t.id)} → not created")
        lastCreatedAt = System.currentTimeMillis()
        lastSpeech = "این کار از قَبل زَمان‌بَندی شُده."
        val st = if (t.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED) " (ولی الان متوقف است؛ از «کارهای زمان‌بندی‌شده» ادامه‌اش بده)" else ""
        return "${FinishGate.VERIFIED} DUPLICATE ${Schedule.short(t.id)}: همین کار از قبل زمان‌بندی شده (${t.op.fa}، ${whenOf(t)})$st؛ کار تکراری ساخته نشد."
    }

    /**
     * ۲.۲۹: زمان‌بندی کار غیرتماسی. پیامک: مخاطب همین الان حل می‌شود (همان resolve/ContactMatch تماس)، سیم مثل تماس، کارت تأیید
     * (متن + گیرنده). یادآور/آلارم/وای‌فای/هوا: بی کارت (کار برگشت‌پذیر)، ولی «گذاشتم» فقط بعد از ذخیره + آلارم + بازخوانی.
     */
    suspend fun scheduleTask(spec: TaskSpec, at: TimeExprFa.Result.At, choice: Int, actor: Actor, source: String,
                             simRef: ir.dastyar.agent.SimChoice.Ref? = null, simPicked: ir.dastyar.agent.SimChoice.Sim? = null): String {
        val op = spec.op
        val now = LocalDateTime.now()
        if (ir.dastyar.agent.schedule.ModelWhen.tooSoon(at, now)) { Schedule.log("reject when=too-soon op=$op"); return "PAST: این زمان گذشته یا همین الان است؛ از کاربر زمان آینده را بپرس." }
        if (Duration.between(now, at.at).toDays() > 366) return "TOO_FAR: بیش از یک سال بعد زمان‌بندی نمی‌شود."
        // ۲.۲۹.۱: تلگرام: پیش‌شرط‌ها پیش از هر کاری (گوشی باز، تلگرام نصب، یک‌باره، متن)
        val tgPkg = if (op == ir.dastyar.agent.schedule.OpType.TELEGRAM) ir.dastyar.agent.schedule.TelegramFlow.pickPackage { p -> try { ctx.packageManager.getPackageInfo(p, 0); true } catch (_: Exception) { false } } else null
        if (op == ir.dastyar.agent.schedule.OpType.TELEGRAM) {
            val locked = try { ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked } catch (_: Throwable) { false }
            ir.dastyar.agent.schedule.TelegramFlow.precheck(tgPkg, locked, spec.text, ir.dastyar.agent.schedule.Recurrence.of(at.rec).repeating, at.at, now, a11y = true)?.let { b ->
                Schedule.log("telegram precheck ${b.name}"); return ir.dastyar.agent.schedule.TelegramFlow.blockText(b)
            }
        }
        if ((op == ir.dastyar.agent.schedule.OpType.SMS || op == ir.dastyar.agent.schedule.OpType.MESSENGER) && spec.text.isBlank())
            return "NEED_TEXT: متن پیام معلوم نیست؛ با ask_user بپرس چه بنویسم."
        var params = CallParams.noContact(spec.text, spec.extra)
        var sim: ir.dastyar.agent.SimChoice.Sim? = null
        var contactSim: ir.dastyar.agent.SimChoice.Sim? = null
        if (op.hasContact) {
            if (spec.who.isBlank()) return "خطا: who خالی است."
            val (num, msg) = service.actions.comm.resolve(spec.who, choice)
            if (num == null) return msg ?: "خطا"
            val raw = PhoneUtil.looksLikeNumber(spec.who) || num.lookupKey.isBlank()
            params = CallParams(num.name, num.type, num.number, CallParams.hashNumber(num.number), num.lookupKey, raw, text = spec.text, extra = spec.extra)
            if (op == ir.dastyar.agent.schedule.OpType.SMS && !raw) {
                if (!ir.dastyar.agent.HelperActivity.ensure(service, "برای فرستادن خودکار پیامک سر وقت، ولورا به اجازه‌ی «ارسال پیامک» نیاز دارد (پیام‌هایت را نمی‌خواند).", android.Manifest.permission.SEND_SMS))
                    return "NEED_PERMISSION: اجازه‌ی «ارسال پیامک» داده نشد؛ پیامک زمان‌بندی نشد. صادقانه بگو بدون این اجازه نمی‌شود خودکار فرستاد."
                // سیم: دستور همین نوبت ← سیمِ به‌خاطرسپرده‌ی همین مخاطب ← سیم ذخیره‌شده‌ی ولورا ← گوشی دوسیمِ بی‌پیش‌فرض پیامک: یک سؤال
                val sims = ir.dastyar.agent.SimProbe.list(ctx)
                if (sims != null && sims.size >= 2) {
                    val saved = ir.dastyar.agent.SimChoice.findSaved(service.prefs.callSim, sims)
                    contactSim = ir.dastyar.agent.schedule.SimMemory.get(service.prefs.contactSims, params.numberHash)?.let { ir.dastyar.agent.SimChoice.findSaved(it, sims) }
                    val explicit = simPicked ?: simRef?.let { r -> ir.dastyar.agent.SimChoice.resolve(r, sims, saved) ?: run {
                        pendingSim = PendingSim(CallIntent.Call(spec.who, ""), at, choice, actor, source, sims, saved, System.currentTimeMillis(), spec)
                        return "$NEED_SIM: " + ir.dastyar.agent.SimChoice.question(sims, saved).first + " — با ask_user همین را بپرس و بعد schedule_task را با sim دوباره بزن."
                    } }
                    val needs = (try { android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId() } catch (_: Throwable) { -1 }) < 0
                    val (picked, src) = ir.dastyar.agent.schedule.SimMemory.pick(explicit, contactSim, saved, needs)
                    if (picked == null && needs) {
                        pendingSim = PendingSim(CallIntent.Call(spec.who, ""), at, choice, actor, source, sims, null, System.currentTimeMillis(), spec)
                        return "$NEED_SIM: " + ir.dastyar.agent.SimChoice.question(sims, null).first.replace("تماس", "پیامک") + " — با ask_user همین را بپرس و بعد schedule_task را با sim دوباره بزن."
                    }
                    sim = picked
                    Schedule.log("sms sim decision=${src.name.lowercase()}${picked?.let { " slot${it.slot}" } ?: ""}")
                }
                sim?.let { params = params.copy(simSlot = it.slot, simAccountComponent = it.accountComponent, simAccountId = it.accountId, simCarrier = it.carrier, simSubId = it.subId) }
            }
        }
        if (op == ir.dastyar.agent.schedule.OpType.WEATHER && params.extra.isBlank()) params = params.copy(extra = service.prefs.weatherCity)
        val exact = AlarmScheduler.canExact(ctx)
        val zone = ZoneId.systemDefault()
        val draft = ir.dastyar.agent.schedule.TaskTexts.draft(op, params, at, zone, exact, actor, source)
        // کارت تأیید: پیامک/واتساپ همیشه (متن + گیرنده + زمان)؛ تأییدهای قبلی اثری ندارند
        if (op.hasContact) {
            val card = ir.dastyar.agent.schedule.TaskTexts.card(draft, at.at, now, spec.intervalRaised)
            // ۲.۳۲.۱۲ §28: گیرنده‌ی قطعی + متن و زمانِ گفته‌شده + صدای کافی ⇒ بی سؤال؛ وگرنه یک سؤال گفتاری
            val plan = ir.dastyar.agent.ConfirmPolicy.decide(ir.dastyar.agent.ConfirmPolicy.In(SafetyGuard.Risk.SEND_MESSAGE,
                targetCertain = targetCertain(), paramsCertain = spec.text.isNotBlank(), voiceOk = service.security.voiceOkFor("schedule_task")))
            Schedule.log("confirm policy=${plan.name} op=$op")
            if (plan == ir.dastyar.agent.ConfirmPolicy.D.RUN) service.notifyStep(card.text.take(160))
            val ok = plan == ir.dastyar.agent.ConfirmPolicy.D.RUN || service.overlay.askConfirmation(card.text, card.speech, SafetyGuard.Risk.SEND_MESSAGE, card.desc, card.detail)
            if (!ok) { Schedule.log("confirm card rejected op=$op"); return ActionExecutor.REJECTED }
        }
        if (op == ir.dastyar.agent.schedule.OpType.TELEGRAM) return telegramNow(tgPkg!!, params, draft, at, now)
        val repo = Schedule.repo(ctx)
        val created = repo.createOrExisting(draft) ?: return "PAST: این زمان گذشته است."
        if (created.duplicate) return duplicateReply(created.task)
        val t = created.task
        val prec = AlarmScheduler.arm(ctx, t)
        val check = repo.get(t.id)
        val okSaved = prec != null && check != null && check.status.active && (check.e.nextRunAt ?: 0L) > System.currentTimeMillis() + 30_000L && AlarmScheduler.isArmed(ctx, t.id)
        if (!okSaved) {
            Schedule.log("create ${Schedule.short(t.id)} op=$op verify FAILED armed=${prec != null} active=${check?.status?.active}")
            try { repo.cancel(t.id, Actor.SYSTEM); AlarmScheduler.disarm(ctx, t.id) } catch (_: Throwable) {}
            return "$FAILED_SAVE: کار ذخیره یا آلارمش ثبت نشد؛ چیزی زمان‌بندی نشد. صادقانه به کاربر بگو زمان‌بندی نشد."
        }
        val (reply, sp) = ir.dastyar.agent.schedule.TaskTexts.reply(draft, at.at, now, prec == Precision.EXACT)
        lastSpeech = sp
        lastCreatedAt = System.currentTimeMillis()
        val extra = buildString {
            if (spec.intervalRaised) append(" کمترین فاصله‌ی تکرار ${ir.dastyar.agent.FaDigits.toFa(ir.dastyar.agent.schedule.Recurrence.MIN_INTERVAL_MIN)} دقیقه است (برای باتری)، پس همان را گذاشتم.")
            if (draft.recurrence.kind == ir.dastyar.agent.schedule.Recurrence.Kind.INTERVAL) append(" تکرار فاصله‌دار با آلارم غیردقیق اجرا می‌شه (چند دقیقه جابه‌جایی ممکنه).")
            if (!ScheduleNotifier.enabled(ctx)) append(" اعلان‌های ولورا خاموش است؛ " + if (op == ir.dastyar.agent.schedule.OpType.SMS) "نتیجه فقط در «کارهای زمان‌بندی‌شده» دیده می‌شود." else "بدون اعلان، این کار سر وقت دیده نمی‌شود؛ از تنظیمات روشنش کن.")
            if (op == ir.dastyar.agent.schedule.OpType.ALARM && !WakeAlarm.canFullScreen(ctx)) append(" اجازه‌ی «اعلان تمام‌صفحه» نیست؛ آلارم با اعلان و صدا می‌آید، نه صفحه‌ی کامل.")
            if (sim != null && contactSim == null && (simPicked != null || simRef != null) && !params.raw) {
                contactSimOffer = ContactSimOffer(sim!!, params.numberHash, params.name, System.currentTimeMillis())
                append(" ${sim!!.label()} رو برای ${params.name} یادم بمونه؟")
            }
        }
        Schedule.log("created ${Schedule.short(t.id)} op=${t.op} rec=${t.e.recurrence} anchor=${t.e.anchor} in ${(t.e.nextRunAt!! - System.currentTimeMillis()) / 1000}s precision=$prec policy=${t.policy} verified=true")
        return "${FinishGate.VERIFIED} SCHEDULED ${Schedule.short(t.id)}: $reply$extra"
    }

    /** ۲.۲۹.۱: بعد از کارت تأیید: همین الان در تلگرام زمان‌بندی؛ «شد» فقط با مدرک (TelegramScheduler)، بعد سابقه در ولورا */
    private suspend fun telegramNow(pkg: String, params: CallParams, draft: ir.dastyar.agent.schedule.TaskDraft, at: TimeExprFa.Result.At, now: LocalDateTime): String {
        service.notifyStep("زمان‌بندی پیام در تلگرام…")
        val r = try { TelegramScheduler(service) { Schedule.log(it) }.run(pkg, params.name, params.number, null, params.text, at.at) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Schedule.log("telegram error ${e.javaClass.simpleName}"); TelegramScheduler.Result.Failed(ir.dastyar.agent.schedule.TelegramFlow.Stage.OPEN_CHAT, false) }
        if (r is TelegramScheduler.Result.Failed) {
            Schedule.log("telegram failed stage=${r.stage} textLeft=${r.textLeft}")
            return ir.dastyar.agent.schedule.TelegramFlow.failText(r.stage, r.textLeft)
        }
        val (reply, sp) = ir.dastyar.agent.schedule.TaskTexts.reply(draft, at.at, now, true)
        val t = try { Schedule.repo(ctx).recordHandedOff(draft, "به تلگرام سپرده شد: «${params.text.take(80)}» (ارسال با خود تلگرام؛ در «پیام‌های زمان‌بندی‌شده»ی همان چت)") } catch (_: Exception) { null }
        Schedule.log("telegram scheduled verified=true record=${t?.id?.let { Schedule.short(it) } ?: "none"}")
        lastSpeech = sp
        lastCreatedAt = System.currentTimeMillis()
        return "${FinishGate.VERIFIED} SCHEDULED ${t?.id?.let { Schedule.short(it) } ?: "telegram"}: $reply"
    }

    /** ۲.۲۹: «آره» به «سیم X رو برای Y یادم بمونه؟» */
    fun acceptContactSim(o: ContactSimOffer): String {
        service.prefs.contactSims = ir.dastyar.agent.schedule.SimMemory.put(service.prefs.contactSims, o.hash, ir.dastyar.agent.SimChoice.encode(o.sim))
        Schedule.log("contact sim remembered slot${o.sim.slot}")
        return "باشه، از این به بعد برای ${o.name} ${o.sim.label()} رو برمی‌دارم (مگه اینکه همون موقع سیم دیگه‌ای بگی)."
    }

    /** جواب «با کدوم سیم‌کارت؟» (null = جواب سیم نبود) */
    suspend fun answerSim(answer: String): String? {
        val p = pendingSim?.takeIf { pendingSimValid() } ?: return null
        val ref = ir.dastyar.agent.SimChoice.parseAnswer(answer, p.sims.map { it.carrier }) ?: return null
        val sim = ir.dastyar.agent.SimChoice.resolve(ref, p.sims, p.suggested)
        Schedule.log("sim answer ref=${ref.javaClass.simpleName} matched=${sim?.let { "slot${it.slot}" } ?: "none"}")
        if (sim == null) { pendingSim = p.copy(time = System.currentTimeMillis()); return "$NEED_SIM: " + ir.dastyar.agent.SimChoice.question(p.sims, p.suggested).first }
        pendingSim = null
        p.spec?.let { return scheduleTask(it, p.at, p.choice, p.actor, p.source, simPicked = sim) }
        return schedule(p.call, p.at, p.choice, p.actor, p.source, simPicked = sim)
    }

    /** متن جواب کاربر از نتیجه‌ی موفق */
    fun replyOf(result: String): String = result.substringAfter(": ", result)

    private fun recurrenceArg(a: JSONObject, at: LocalDateTime): Recurrence {
        val r = a.optString("recurrence").lowercase()
        if (r == "daily") return Recurrence.DAILY
        // ۲.۲۹: ماهانه (پیش‌فرض ماه شمسی) و فاصله‌دار
        if (r == "monthly") {
            val jal = a.optString("calendar").lowercase() != "gregorian"
            val d = a.optInt("day_of_month", 0).let { if (it == -1 || it == 99) Recurrence.LAST else it }
            val day = if (d == Recurrence.LAST || d in 1..31) d else if (jal) ir.dastyar.agent.schedule.JalaliCal.fromGregorian(at.toLocalDate()).third else at.dayOfMonth
            return Recurrence.monthly(day, jal)
        }
        if (r == "interval") {
            val m = a.optInt("interval_minutes", 0)
            return if (m > 0) Recurrence.interval(m.coerceIn(Recurrence.MIN_INTERVAL_MIN, Recurrence.MAX_INTERVAL_MIN)) else Recurrence.NONE
        }
        if (r != "weekly") return Recurrence.NONE
        val names = a.optString("weekdays").lowercase().split(',', ' ', '،').map { it.trim() }.filter { it.isNotBlank() }
        val days = names.mapNotNull { n -> DayOfWeek.values().firstOrNull { it.name.lowercase().startsWith(n.take(3)) } }.toMutableSet()
        if (days.isEmpty()) days.add(at.dayOfWeek)
        return Recurrence(Recurrence.Kind.WEEKLY, days)
    }

    private fun opArg(s: String): ir.dastyar.agent.schedule.OpType? = when (s.lowercase()) {
        "sms" -> ir.dastyar.agent.schedule.OpType.SMS
        "whatsapp", "messenger" -> ir.dastyar.agent.schedule.OpType.MESSENGER
        "telegram" -> ir.dastyar.agent.schedule.OpType.TELEGRAM
        "reminder" -> ir.dastyar.agent.schedule.OpType.REMINDER
        "alarm" -> ir.dastyar.agent.schedule.OpType.ALARM
        "wifi_off" -> ir.dastyar.agent.schedule.OpType.WIFI_OFF
        "weather_check", "weather" -> ir.dastyar.agent.schedule.OpType.WEATHER
        else -> null
    }

    /**
     * ۲.۲۹: schedule_task برای کارهای غیرتماسی. گارد: خودِ درخواست کاربر (نه صفحه/پیام) هم زمان دارد هم همین نوع کار را می‌خواهد.
     * تجزیه‌ی محلی جمله‌ی کاربر (گیرنده، متن، زمان) بر آرگومان‌های مدل مقدم است.
     */
    private suspend fun fromModelTask(op: ir.dastyar.agent.schedule.OpType, a: JSONObject, req: String): String {
        if (!ir.dastyar.agent.schedule.TaskIntentFa.userAsked(op, req))
            return "NO_SCHEDULE_COMMAND: درخواست خود کاربر دستور «${op.fa}» با زمان آینده ندارد؛ چیزی زمان‌بندی نشد. فقط به دستور صریح کاربر زمان‌بندی کن."
        val now = LocalDateTime.now()
        val local = ir.dastyar.agent.schedule.TaskIntentFa.analyze(req, now)?.takeIf { it.kind.op == op }
        val who = local?.who?.ifBlank { null } ?: a.optString("who").trim()
        val text = local?.text?.ifBlank { null } ?: a.optString("text").trim().ifBlank { a.optString("goal").trim() }
        var why = "local"
        var res: TimeExprFa.Result = local?.result ?: TimeExprFa.Result.None
        if (res is TimeExprFa.Result.None) {
            why = "time-text"
            res = a.optString("time_text").takeIf { it.isNotBlank() }?.let { TimeExprFa.parse(ir.dastyar.agent.CallNorm.normalize(it).text, now) } ?: TimeExprFa.Result.None
        }
        if (res is TimeExprFa.Result.None && a.optString("when").isNotBlank()) {
            why = "model-when"
            val dt = try { LocalDateTime.parse(a.optString("when").trim().take(16)) } catch (_: Exception) { null }
            res = if (dt == null || Duration.between(now, dt).seconds < ir.dastyar.agent.schedule.ModelWhen.NEAR_NOW_S) TimeExprFa.Result.Ask(TimeExprFa.AskKind.NEED_TIME, "کِی؟", "کِی؟")
                else TimeExprFa.Result.At(dt, Recurrence.toRec(recurrenceArg(a, dt)), false)
        }
        Schedule.log("model schedule_task op=$op time=$why result=${res.javaClass.simpleName}")
        val simRef = a.optString("sim").takeIf { it.isNotBlank() }?.let { ir.dastyar.agent.SimChoice.parseAnswer(it) } ?: ir.dastyar.agent.CallNorm.normalize(req).sim
        val spec = TaskSpec(op, who, text, if (op == ir.dastyar.agent.schedule.OpType.WEATHER) a.optString("city").trim() else "", local?.found?.intervalRaised == true)
        return when (res) {
            is TimeExprFa.Result.At -> scheduleTask(spec, res, a.optInt("choice", 0), Actor.USER_VOICE, req, simRef)
            is TimeExprFa.Result.Ask -> "NEED_TIME: ${res.question} — با ask_user همین را کوتاه بپرس و بعد schedule_task را با time_text (همان کلمه‌های کاربر) بزن."
            is TimeExprFa.Result.Past -> "PAST: این زمان امروز گذشته است؛ بپرس منظورش فرداست یا زمان دیگر."
            TimeExprFa.Result.None -> "NEED_TIME: زمان معلوم نیست؛ با ask_user بپرس کی."
        }
    }

    /** ابزار مدل schedule_task: فقط وقتی خود درخواست کاربر دستور تماس + زمان دارد (ممیزی S-T4: محتوای صفحه/پیام کار نمی‌سازد) */
    suspend fun fromModel(a: JSONObject): String {
        val req = service.actions.calls.request.ifBlank { service.currentRequest }
        opArg(a.optString("op"))?.let { return fromModelTask(it, a, req) }
        val reqN = ir.dastyar.agent.CallNorm.normalize(req).text
        if (!ir.dastyar.agent.CallNorm.mentionsCall(req) || (!TimeExprFa.mentionsTime(reqN) && !TimeExprFa.mentionsTime(req)))
            return "NO_SCHEDULE_COMMAND: درخواست خود کاربر دستور تماس با زمان آینده ندارد؛ چیزی زمان‌بندی نشد. فقط به دستور صریح کاربر زمان‌بندی کن."
        val who = a.optString("who").trim()
        if (who.isBlank()) return "خطا: who خالی است."
        val smart = a.optString("op") == "smart_call" && a.optString("goal").isNotBlank()
        val now = LocalDateTime.now()
        // ۲.۲۸.۱: زمانِ جمله‌ی خود کاربر مقدم بر when مدل؛ when نزدیکِ «الان» پذیرفته نمی‌شود؛ زمانِ نامعلوم هرگز «الان» نمی‌شود
        val (res0, why) = ir.dastyar.agent.schedule.ModelWhen.reconcile(req, a.optString("when"), a.optString("time_text"), now)
        val res = if (res0 is TimeExprFa.Result.At && why == "model-when") res0.copy(rec = when (val r = recurrenceArg(a, res0.at)) {
            Recurrence.DAILY -> TimeExprFa.Rec.Daily; Recurrence.NONE -> TimeExprFa.Rec.None; else -> TimeExprFa.Rec.Weekly(r.days) }) else res0
        Schedule.log("model schedule_task time=$why result=${res.javaClass.simpleName}")
        val simRef = a.optString("sim").takeIf { it.isNotBlank() }?.let { ir.dastyar.agent.SimChoice.parseAnswer(it) }
            ?: ir.dastyar.agent.CallNorm.normalize(req).sim
        return when (res) {
            is TimeExprFa.Result.At -> schedule(CallIntent.Call(who, if (smart) a.optString("goal") else ""), res, a.optInt("choice", 0), Actor.USER_VOICE, req, simRef)
            is TimeExprFa.Result.Ask -> "NEED_TIME: ${res.question} — با ask_user همین را کوتاه بپرس و بعد schedule_task را با time_text (همان کلمه‌های کاربر) بزن."
            is TimeExprFa.Result.Past -> "PAST: این زمان امروز گذشته است؛ بپرس منظورش فرداست یا زمان دیگر."
            TimeExprFa.Result.None -> "NEED_TIME: زمان معلوم نیست؛ با ask_user بپرس کی."
        }
    }

    private fun whenOf(t: ir.dastyar.agent.schedule.Task): String {
        val occ = t.e.nextRunAt ?: return "—"
        val z = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        return TaskPlanner.whenText(LocalDateTime.ofInstant(Instant.ofEpochMilli(occ), z), t.recurrence, LocalDateTime.now())
    }

    private fun label(t: ir.dastyar.agent.schedule.Task): String {
        val p = t.params
        return when {
            t.op.hasContact -> "${t.op.fa} ${if (t.op.isCall) "با" else "به"} ${p?.label() ?: "?"}" + (if (!t.op.isCall && !p?.text.isNullOrBlank()) " «${p!!.text.take(40)}»" else "")
            t.op == ir.dastyar.agent.schedule.OpType.REMINDER -> "یادآور «${p?.text?.take(50).orEmpty()}»"
            t.op == ir.dastyar.agent.schedule.OpType.ALARM -> "آلارم" + (p?.text?.takeIf { it.isNotBlank() }?.let { " «${it.take(30)}»" } ?: "")
            else -> t.op.fa
        }
    }

    suspend fun list(): String {
        val ts = Schedule.repo(ctx).all().filter { it.status.active || it.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED }
        if (ts.isEmpty()) return "${FinishGate.VERIFIED} هیچ کار زمان‌بندی‌شده‌ی فعالی نیست."
        return FinishGate.VERIFIED + " کارهای فعال:\n" + ts.mapIndexed { i, t ->
            "${i + 1}. id=${Schedule.short(t.id)} | ${label(t)} | ${whenOf(t)}" + if (t.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED) " | متوقف" else ""
        }.joinToString("\n")
    }

    /** پیدا کردن کار با id کوتاه، اسم مخاطب، یا کلمه‌ای از متن/نوع */
    private suspend fun match(id: String, who: String, pausedToo: Boolean = true): List<ir.dastyar.agent.schedule.Task> {
        val ts = Schedule.repo(ctx).all().filter { it.status.active || (pausedToo && it.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED) }
        val w = who.trim()
        return when {
            id.isNotBlank() -> ts.filter { it.id.startsWith(id.trim()) }
            w.isNotBlank() -> ts.filter { t -> t.params?.let { p ->
                (p.name.isNotBlank() && PhoneUtil.nameMatches(p.name, w)) || (p.number.isNotBlank() && PhoneUtil.international(p.number) == PhoneUtil.international(w)) ||
                    (p.text.isNotBlank() && ir.dastyar.agent.FaText.norm(p.text).contains(ir.dastyar.agent.FaText.norm(w)))
            } == true || ir.dastyar.agent.FaText.norm(t.op.fa).contains(ir.dastyar.agent.FaText.norm(w)) }
            else -> emptyList()
        }
    }

    private fun multiple(m: List<ir.dastyar.agent.schedule.Task>, tool: String) =
        "MULTIPLE_TASKS: چند کار جور است:\n" + m.joinToString("\n") { "id=${Schedule.short(it.id)} | ${label(it)} | ${whenOf(it)}" } + "\nبپرس کدام، بعد $tool را با id بزن."

    suspend fun cancel(id: String, who: String): String {
        val repo = Schedule.repo(ctx)
        val m = match(id, who)
        if (m.isEmpty()) return "NOT_FOUND: کار فعالی با این مشخصات نیست. با list_tasks ببین."
        if (m.size > 1) return multiple(m, "cancel_task")
        val t = m[0]
        repo.cancel(t.id, Actor.USER_VOICE)
        AlarmScheduler.disarm(ctx, t.id)
        ScheduleNotifier.dismiss(ctx, t.id)
        Schedule.log("cancelled ${Schedule.short(t.id)} by model tool")
        return "${FinishGate.VERIFIED} لغو شد: ${label(t)} (${whenOf(t)})."
    }

    /** ۲.۲۹: pause_task / resume_task */
    suspend fun pause(id: String, who: String, resume: Boolean): String {
        val repo = Schedule.repo(ctx)
        val m = match(id, who).filter { if (resume) it.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED else it.status != ir.dastyar.agent.schedule.TaskStatus.PAUSED }
        if (m.isEmpty()) return "NOT_FOUND: کار ${if (resume) "متوقفی" else "فعالی"} با این مشخصات نیست. با list_tasks ببین."
        if (m.size > 1) return multiple(m, if (resume) "resume_task" else "pause_task")
        val t = m[0]
        if (!resume) {
            val u = repo.pause(t.id, Actor.USER_VOICE) ?: return "خطا: این کار الان در حال اجراست و متوقف نشد."
            AlarmScheduler.disarm(ctx, t.id)
            val ok = !AlarmScheduler.isArmed(ctx, t.id) && u.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED
            Schedule.log("paused ${Schedule.short(t.id)} verified=$ok")
            return if (ok) "${FinishGate.VERIFIED} متوقف شد: ${label(t)}. هر وقت بخواهی «ادامه بده»." else "خطا: متوقف کردن تأیید نشد."
        }
        val u = repo.resume(t.id, Actor.USER_VOICE) ?: return "خطا: ادامه داده نشد."
        if (u.status != ir.dastyar.agent.schedule.TaskStatus.SCHEDULED) return "EXPIRED: موعد این کار یک‌باره گذشته بود؛ ادامه ممکن نیست. اگر می‌خواهی زمان تازه بگو."
        val prec = AlarmScheduler.arm(ctx, u)
        val ok = prec != null && AlarmScheduler.isArmed(ctx, u.id)
        Schedule.log("resumed ${Schedule.short(t.id)} verified=$ok")
        return if (ok) "${FinishGate.VERIFIED} ادامه پیدا کرد: ${label(u)} — بعدی ${whenOf(u)}." else "$FAILED_SAVE: آلارم کار دوباره ثبت نشد."
    }

    /** ۲.۲۹: edit_task (زمان/تکرار؛ گیرنده و متن عوض نمی‌شوند). فقط به دستور خود کاربر با زمان تازه. */
    suspend fun edit(a: JSONObject): String {
        val req = service.actions.calls.request.ifBlank { service.currentRequest }
        val tt = a.optString("time_text").ifBlank { req }
        if (!TimeExprFa.mentionsTime(req)) return "NO_SCHEDULE_COMMAND: درخواست خود کاربر زمان تازه ندارد؛ چیزی عوض نشد."
        val m = match(a.optString("id"), a.optString("who"))
        if (m.isEmpty()) return "NOT_FOUND: کاری با این مشخصات نیست. با list_tasks ببین."
        if (m.size > 1) return multiple(m, "edit_task")
        val t = m[0]
        val now = LocalDateTime.now()
        val res = TimeExprFa.parse(ir.dastyar.agent.CallNorm.normalize(tt).text, now)
        val at = when (res) {
            is TimeExprFa.Result.At -> res
            is TimeExprFa.Result.Ask -> return "NEED_TIME: ${res.question} — با ask_user بپرس و edit_task را با time_text دوباره بزن."
            is TimeExprFa.Result.Past -> return "PAST: این زمان گذشته است."
            TimeExprFa.Result.None -> return "NEED_TIME: زمان تازه معلوم نیست؛ با ask_user بپرس."
        }
        val rec = when {
            at.rec != TimeExprFa.Rec.None -> Recurrence.of(at.rec)
            a.optString("recurrence").isNotBlank() -> recurrenceArg(a, at.at)
            else -> t.recurrence
        }
        val zone = try { ZoneId.of(t.e.zoneId) } catch (_: Exception) { ZoneId.systemDefault() }
        val abs = if (at.absolute && !rec.repeating) java.time.ZonedDateTime.of(at.at, zone).toInstant().toEpochMilli() else null
        val u = Schedule.repo(ctx).reschedule(t.id, at.at.toLocalDate(), at.at.toLocalTime(), rec, Actor.USER_VOICE, abs) ?: return "PAST: زمان تازه گذشته است یا کار قابل ویرایش نیست."
        if (u.status == ir.dastyar.agent.schedule.TaskStatus.PAUSED) { AlarmScheduler.disarm(ctx, u.id); return "${FinishGate.VERIFIED} زمان عوض شد (کار متوقف است): ${label(u)} — ${whenOf(u)}." }
        val prec = AlarmScheduler.arm(ctx, u)
        if (prec == null || !AlarmScheduler.isArmed(ctx, u.id)) return "$FAILED_SAVE: آلارم زمان تازه ثبت نشد."
        Schedule.log("edited ${Schedule.short(t.id)} rec=${u.e.recurrence} verified=true")
        return "${FinishGate.VERIFIED} زمان عوض شد: ${label(u)} — ${whenOf(u)}."
    }
}
