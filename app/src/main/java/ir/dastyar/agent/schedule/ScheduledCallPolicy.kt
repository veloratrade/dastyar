package ir.dastyar.agent.schedule

import ir.dastyar.agent.CallText
import ir.dastyar.agent.FinishGate

/**
 * ۲.۲۸ (P3/P4): تصمیم‌های لحظه‌ی اجرای تماس زمان‌بندی‌شده (منطق خالص، با تست).
 * ترتیب پیش‌بررسی (مشخصات بند ۴، گام ۳ تا ۵): مجوز کار ← Accessibility ← CALL_PHONE ← مخاطبین ← در حال تماس ← سیم‌کارت پیش‌فرض.
 * هیچ اجازه‌ای در لحظه‌ی اجرا درخواست نمی‌شود (صفحه‌ی قفل): نبودنش = BLOCKED_BY_PERMISSION + اعلان.
 */
object ScheduledCallPolicy {
    /** وضعیت گوشی در لحظه‌ی اجرا (PermissionProbe) */
    data class Probe(
        val accessibility: Boolean,
        val callPhone: Boolean,
        val contacts: Boolean,
        val inCall: Boolean,
        val sim: SimPolicy.Verdict,
        val locked: Boolean = false,
        /** ۲.۲۸.۱: شناسه‌ی PhoneAccount سیم‌های فعال (خالی = نامعلوم، اجازه‌ی وضعیت تلفن نیست) */
        val simAccounts: Set<String> = emptySet()
    )

    sealed class Pre {
        object Go : Pre()
        data class Blocked(val code: String, val fa: String) : Pre()
        /** فعلاً نمی‌شود ولی امن است دوباره امتحان شود (هنوز شماره‌ای گرفته نشده) */
        data class Busy(val code: String) : Pre()
        data class NeedsUser(val code: String, val fa: String, val offerTapToCall: Boolean) : Pre()
    }

    fun pre(t: Task, p: Probe, authValid: Boolean): Pre {
        val prm = t.params ?: return Pre.NeedsUser("DECRYPT", "اطلاعات این کار خوانده نشد؛ دوباره زمان‌بندی‌اش کن.", false)
        if (prm.raw || t.policy == ConfirmPolicy.ASK_AT_RUN)
            return Pre.NeedsUser("ASK_AT_RUN", "وقت تماس با ${prm.label()} رسید. برای شماره‌ی ناشناس، قفل را باز کن و «زنگ بزن» را بزن.", true)
        if (!authValid) return Pre.NeedsUser("AUTH", "مجوز این تماس معتبر نیست (کار عوض شده)؛ برای زنگ زدن لمس کن.", true)
        if (!p.accessibility) return Pre.Blocked("ACCESSIBILITY_OFF", "سرویس دسترس‌پذیری ولورا خاموش است؛ تماس با ${prm.name} زده نشد.")
        if (!p.callPhone) return Pre.Blocked("CALL_PHONE", "اجازه‌ی «تماس تلفنی» ولورا گرفته شده؛ تماس با ${prm.name} زده نشد.")
        if (!p.contacts) return Pre.Blocked("READ_CONTACTS", "اجازه‌ی «مخاطبین» ولورا گرفته شده؛ تماس با ${prm.name} زده نشد.")
        if (p.inCall) return Pre.Busy("IN_CALL")
        // ۲.۲۸.۱: سیمِ انتخاب‌شده هنگام زمان‌بندی: همان (اگر هنوز روی گوشی است)؛ نبودِ پیش‌فرض دیگر مانع نیست
        if (prm.simAccountId.isNotBlank()) {
            if (p.simAccounts.isNotEmpty() && prm.simAccountId !in p.simAccounts)
                return Pre.NeedsUser("SIM_GONE", "${prm.simLabel.ifBlank { "سیم‌کارت انتخاب‌شده" }} الان روی گوشی فعال نیست؛ تماس با ${prm.name} خودکار زده نشد. برای زنگ زدن لمس کن.", true)
            return Pre.Go
        }
        // به این‌جا فقط وقتی می‌رسد که سیم‌ها هم خوانده نشد (اجازه‌ی «وضعیت تلفن» نیست)؛ وگرنه TaskExecutor سیم جایگزین می‌دهد
        if (p.sim == SimPolicy.Verdict.NEEDS_USER) return Pre.NeedsUser("NO_DEFAULT_SIM", "سیم‌کارت پیش‌فرض تماس تنظیم نیست و ولورا اجازه‌ی «وضعیت تلفن» را برای انتخاب سیم ندارد؛ تماس با ${prm.name} خودکار زده نشد. برای زنگ زدن لمس کن.", true)
        return Pre.Go
    }

    /** نتیجه‌ی رشته‌ای CommActions.placeCall/smartCall → وضعیت اجرا. مرحله هرگز بالاتر از مدرک نیست (INITIATED ≠ CONNECTED). */
    fun outcomeOf(result: String, smart: Boolean, who: String): TaskRepository.Outcome {
        val r = result.trim()
        return when {
            r.startsWith("SMART_CALL_UNAVAILABLE") -> {
                val why = r.removePrefix("SMART_CALL_UNAVAILABLE:").substringBefore(". به‌جایش").trim()
                val inner = r.substringAfter("به‌جایش تماس عادی:", "").trim()
                val dialed = inner.startsWith(FinishGate.VERIFIED)
                TaskRepository.Outcome(if (dialed) RunState.COMPLETED else RunState.NEEDS_USER, if (dialed) RunStage.INITIATED else RunStage.NONE,
                    if (dialed) evidenceOf(inner) else "NONE",
                    (if (dialed) "تماس عادی با $who گرفته شد (در حال شماره‌گیری)" else "شماره‌گیری با $who فرستاده شد ولی شروع تماس دیده نشد") +
                        "؛ سؤال پرسیده نشد چون تماس هوشمند در دسترس نبود: ${why.take(120)}", if (dialed) "SMART_FALLBACK" else "SMART_FALLBACK_NOT_CONFIRMED", dialed)
            }
            r.startsWith(FinishGate.VERIFIED) && smart -> TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED, "SMART_START",
                "تماس هوشمند با $who شروع شد (در حال شماره‌گیری)؛ نتیجه‌ی گفت‌وگو در اعلان «نتیجه‌ی تماس هوشمند» می‌آید.", null, true)
            r.startsWith(FinishGate.VERIFIED) -> TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED, evidenceOf(r),
                "با $who در حال شماره‌گیری بود (تماس فرستاده شد؛ این یعنی جواب دادن طرف نیست).", null, true)
            r.startsWith("NOT_CONFIRMED") -> TaskRepository.Outcome(RunState.NEEDS_USER, RunStage.NONE, "NONE",
                "شماره‌گیری با $who فرستاده شد ولی شروع تماس دیده نشد؛ شاید گوشی سیم‌کارت پرسیده. دوباره خودکار زنگ نمی‌زنم.", "NOT_CONFIRMED")
            r.startsWith(ir.dastyar.agent.LockTier.LOCKED_PREFIX) -> TaskRepository.Outcome(RunState.NEEDS_USER, RunStage.NONE, "NONE",
                "گوشی قفل بود و این تماس بی‌حضور تو مجاز نبود.", "LOCKED")
            r == ir.dastyar.agent.ActionExecutor.REJECTED -> TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "تماس با $who مجوز نداشت؛ زده نشد.", "AUTH_REJECTED")
            r.startsWith(ir.dastyar.agent.CallGuard.ALREADY_CALLED) -> TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "تماس تکراری جلوگیری شد.", "DUPLICATE")
            r.startsWith("شماره‌گیر با شماره") -> TaskRepository.Outcome(RunState.NEEDS_USER, RunStage.NONE, "DIALER_ONLY", "فقط شماره‌گیر باز شد؛ تماس زده نشد.", "DIALER_ONLY")
            else -> TaskRepository.Outcome(RunState.FAILED, RunStage.NONE, "NONE", "تماس با $who انجام نشد: ${r.removePrefix("خطا:").trim().take(120)}", "DIAL_FAILED")
        }
    }

    private fun evidenceOf(r: String) = when {
        r.contains(CallText.OFFHOOK) || r.contains("off-hook") -> "LINE_OFFHOOK"
        r.contains("حالت تماس") -> "AUDIO_MODE"
        else -> "DIALING"
    }

    /** متن اعلان نتیجه (عنوان، متن) */
    fun notice(o: TaskRepository.Outcome, who: String): Pair<String, String> = when (o.state) {
        RunState.COMPLETED -> "تماس زمان‌بندی‌شده: $who" to o.summary
        RunState.EXPIRED -> "تماس با $who انجام نشد" to o.summary
        RunState.BLOCKED_BY_PERMISSION -> "تماس با $who زده نشد (اجازه)" to o.summary
        RunState.NEEDS_USER -> "تماس با $who: نیاز به تو" to o.summary
        else -> "تماس با $who ناموفق بود" to o.summary
    }
}

/** ۲.۲۸: سیم‌کارت دوگانه (منطق خالص). پیش‌فرض تماس تنظیم است ⇒ همان؛ وگرنه با بیش از یک سیم (یا نامعلوم روی گوشی دوسیم) ⇒ کاربر. */
object SimPolicy {
    enum class Verdict { OK, NEEDS_USER }

    /**
     * @param defaultVoiceValid SubscriptionManager.getDefaultVoiceSubscriptionId() معتبر است
     * @param activeSims تعداد سیم فعال (null اگر اجازه‌ی وضعیت تلفن نیست)
     * @param slots تعداد شکاف/مودم
     */
    /** hark-fixes: سیمِ جایگزین برای کار بی‌سیم روی گوشی «هر بار بپرس»: سیم ذخیره‌شده‌ی ولورا، وگرنه کمترین شکاف (سیم ۱) */
    fun fallback(sims: List<ir.dastyar.agent.SimChoice.Sim>, saved: ir.dastyar.agent.SimChoice.Sim?): ir.dastyar.agent.SimChoice.Sim? =
        saved?.takeIf { s -> sims.any { it.accountId == s.accountId } } ?: sims.minByOrNull { it.slot }

    fun fallbackNote(label: String) = "(با $label زده شد، چون سیم پیش‌فرض تماس تنظیم نیست و هنگام زمان‌بندی سیمی انتخاب نشده بود؛ «سیم تماس ولورا» از تنظیمات عوض می‌شود.)"

    fun decide(defaultVoiceValid: Boolean, activeSims: Int?, slots: Int): Verdict = when {
        defaultVoiceValid -> Verdict.OK
        activeSims != null -> if (activeSims <= 1) Verdict.OK else Verdict.NEEDS_USER
        slots <= 1 -> Verdict.OK
        else -> Verdict.NEEDS_USER
    }
}
