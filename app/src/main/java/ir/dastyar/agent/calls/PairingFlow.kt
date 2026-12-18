package ir.dastyar.agent.calls

/**
 * ماشین حالت جفت کردن یک‌باره با «اشکال‌زدایی بی‌سیم» (منطق خالص، با تست واحد).
 * Idle → Searching (منتظر سرویس جفت کردن در شبکه) → AwaitingCode(port) → Pairing → Paired | Failed
 */
object PairingFlow {
    enum class Failure { NO_SERVICE, WRONG_CODE, NETWORK, PROTOCOL, BAD_CODE_FORMAT, UNSUPPORTED }

    sealed class State {
        object Idle : State()
        object Searching : State()
        data class AwaitingCode(val host: String, val port: Int) : State()
        data class Pairing(val host: String, val port: Int, val attempt: Int) : State()
        object Paired : State()
        data class Failed(val why: Failure, val detail: String = "") : State()
    }

    sealed class Event {
        object Start : Event()
        data class ServiceFound(val host: String, val port: Int) : Event()
        object SearchTimeout : Event()
        data class CodeEntered(val code: String) : Event()
        /** کاربر پورت و کد را دستی وارد کرد (حالت تقسیم صفحه). */
        data class ManualEntry(val host: String, val port: Int, val code: String) : Event()
        object Success : Event()
        data class Error(val why: Failure, val detail: String = "") : Event()
        object Cancel : Event()
    }

    const val MAX_ATTEMPTS = 3

    /** کد جفت کردن: دقیقاً ۶ رقم (ارقام فارسی/عربی هم پذیرفته و تبدیل می‌شوند). */
    fun normalizeCode(raw: String): String? {
        val sb = StringBuilder()
        for (ch in raw) {
            val d = when (ch) {
                in '0'..'9' -> ch
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                ' ', '-', '\u200c' -> continue
                else -> return null
            }
            sb.append(d)
        }
        return sb.toString().takeIf { it.length == 6 }
    }

    /** خروجی: حالت بعد + کدی که باید با آن جفت کرد (اگر لازم است). */
    fun next(s: State, e: Event): Pair<State, String?> = when (e) {
        Event.Cancel -> State.Idle to null
        Event.Start -> when (s) {
            is State.Pairing -> s to null
            else -> State.Searching to null
        }
        is Event.ServiceFound -> when (s) {
            State.Searching, is State.AwaitingCode -> State.AwaitingCode(e.host, e.port) to null
            is State.Failed -> if (s.why == Failure.NO_SERVICE) State.AwaitingCode(e.host, e.port) to null else s to null
            else -> s to null
        }
        Event.SearchTimeout -> if (s == State.Searching) State.Failed(Failure.NO_SERVICE) to null else s to null
        is Event.CodeEntered -> when (s) {
            is State.AwaitingCode -> normalizeCode(e.code)?.let { State.Pairing(s.host, s.port, 1) to it }
                ?: (State.Failed(Failure.BAD_CODE_FORMAT) to null)
            else -> s to null
        }
        is Event.ManualEntry -> {
            val c = normalizeCode(e.code)
            if (c == null || e.port !in 1..65535) State.Failed(Failure.BAD_CODE_FORMAT) to null
            else State.Pairing(e.host, e.port, 1) to c
        }
        Event.Success -> if (s is State.Pairing) State.Paired to null else s to null
        is Event.Error -> if (s is State.Pairing || s == State.Searching) State.Failed(e.why, e.detail) to null else s to null
    }

    fun message(s: State): String = when (s) {
        State.Idle -> "جفت نشده"
        State.Searching -> "در «اشکال‌زدایی بی‌سیم» روی «جفت کردن دستگاه با کد» بزنید؛ ولورا منتظر است…"
        is State.AwaitingCode -> "کد ۶ رقمی را از اعلان ولورا وارد کنید (پنجره‌ی کد را نبندید)."
        is State.Pairing -> "در حال جفت کردن…"
        State.Paired -> "✓ جفت شد. حالا «روشن کردن» را بزنید."
        is State.Failed -> when (s.why) {
            Failure.NO_SERVICE -> "پنجره‌ی «جفت کردن با کد» پیدا نشد. وای‌فای باید وصل باشد و آن پنجره باز بماند."
            Failure.WRONG_CODE -> "کد اشتباه بود یا عوض شد. دوباره «جفت کردن دستگاه با کد» را بزنید."
            Failure.NETWORK -> "اتصال به گوشی برقرار نشد (${s.detail}). وای‌فای را بررسی کنید و دوباره امتحان کنید."
            Failure.PROTOCOL -> "جفت کردن کامل نشد (${s.detail})."
            Failure.BAD_CODE_FORMAT -> "کد باید ۶ رقم باشد."
            Failure.UNSUPPORTED -> "این قابلیت به اندروید ۱۲ یا بالاتر نیاز دارد."
        }
    }
}

/**
 * چرخه‌ی عمر دستیار ممتاز (helper) داخل ولورا (منطق خالص، با تست واحد).
 * بعد از هر ری‌استارت فرایند helper از بین می‌رود؛ دکمه‌ی «روشن کردن» این قدم‌ها را دوباره می‌رود:
 * EnablingWireless → FindingPort → Connecting → Launching → Verifying → Running
 */
object HelperLifecycle {
    enum class Step { ENABLING_WIRELESS, FINDING_PORT, CONNECTING, LAUNCHING, VERIFYING }

    sealed class State {
        data class Unsupported(val reason: String) : State()
        object NotPaired : State()
        object Stopped : State()
        data class Starting(val step: Step) : State()
        data class Running(val info: HelperInfo) : State()
        data class Failed(val step: Step, val detail: String) : State()
    }

    data class HelperInfo(val sdk: Int, val interceptable: Boolean?, val version: Int, val uid: Int)

    sealed class Event {
        data class Check(val sdk: Int, val paired: Boolean, val running: HelperInfo?) : Event()
        object StartPressed : Event()
        object WirelessOn : Event()
        object PortFound : Event()
        object AdbConnected : Event()
        object Launched : Event()
        data class Verified(val info: HelperInfo) : Event()
        data class StepFailed(val detail: String) : Event()
        object StopPressed : Event()
        object Lost : Event()
        object Unpaired : Event()
    }

    const val MIN_SDK_PAIRING = 31
    const val MIN_SDK_CALL_AUDIO = 33

    fun next(s: State, e: Event): State = when (e) {
        is Event.Check -> when {
            e.sdk < MIN_SDK_PAIRING -> State.Unsupported("اندروید ۱۲ یا بالاتر لازم است")
            e.running != null -> State.Running(e.running)
            !e.paired -> State.NotPaired
            s is State.Starting -> s
            s is State.Failed -> s
            else -> State.Stopped
        }
        Event.StartPressed -> when (s) {
            State.Stopped, is State.Failed -> State.Starting(Step.ENABLING_WIRELESS)
            else -> s
        }
        Event.WirelessOn -> if (s is State.Starting && s.step == Step.ENABLING_WIRELESS) State.Starting(Step.FINDING_PORT) else s
        Event.PortFound -> if (s is State.Starting && s.step == Step.FINDING_PORT) State.Starting(Step.CONNECTING) else s
        Event.AdbConnected -> if (s is State.Starting && s.step == Step.CONNECTING) State.Starting(Step.LAUNCHING) else s
        Event.Launched -> if (s is State.Starting && s.step == Step.LAUNCHING) State.Starting(Step.VERIFYING) else s
        is Event.Verified -> if (s is State.Starting) State.Running(e.info) else s
        is Event.StepFailed -> if (s is State.Starting) State.Failed(s.step, e.detail) else s
        Event.StopPressed, Event.Lost -> if (s is State.Running || s is State.Starting) State.Stopped else s
        Event.Unpaired -> if (s is State.Unsupported) s else State.NotPaired
    }

    fun message(s: State): String = when (s) {
        is State.Unsupported -> "پشتیبانی نمی‌شود: ${s.reason}"
        State.NotPaired -> "هنوز جفت نشده. یک بار «جفت کردن» را انجام دهید."
        State.Stopped -> "خاموش است (بعد از هر ری‌استارت گوشی این‌طور می‌شود). «روشن کردن» را بزنید."
        is State.Starting -> when (s.step) {
            Step.ENABLING_WIRELESS -> "روشن کردن اشکال‌زدایی بی‌سیم…"
            Step.FINDING_PORT -> "پیدا کردن درگاه اشکال‌زدایی…"
            Step.CONNECTING -> "اتصال امن به گوشی…"
            Step.LAUNCHING -> "راه‌اندازی دستیار ممتاز ولورا…"
            Step.VERIFYING -> "بررسی دستیار…"
        }
        is State.Running -> buildString {
            append("✓ روشن است")
            when {
                s.info.sdk < MIN_SDK_CALL_AUDIO -> append("، ولی صدای تماس به اندروید ۱۳+ نیاز دارد")
                s.info.interceptable == true -> append(" · مسیر صدای تماس پشتیبانی می‌شود")
                s.info.interceptable == false -> append(" · این گوشی مسیر صدای تماس را گزارش نمی‌کند (تماس هوشمند کار نمی‌کند)")
                else -> append(" · پشتیبانی صدای تماس هنوز بررسی نشده")
            }
        }
        is State.Failed -> when (s.step) {
            Step.ENABLING_WIRELESS -> "اشکال‌زدایی بی‌سیم روشن نشد: ${s.detail}. به وای‌فای وصل شوید و خودتان آن را در گزینه‌های برنامه‌نویس روشن کنید، بعد دوباره بزنید."
            Step.FINDING_PORT -> "درگاه اشکال‌زدایی بی‌سیم پیدا نشد: ${s.detail}. مطمئن شوید «اشکال‌زدایی بی‌سیم» روشن است."
            Step.CONNECTING -> "اتصال رد شد: ${s.detail}. اگر جفت کردن را در تنظیمات گوشی پاک کرده‌اید، دوباره جفت کنید."
            Step.LAUNCHING -> "راه‌اندازی نشد: ${s.detail}"
            Step.VERIFYING -> "دستیار جواب نداد: ${s.detail}"
        }
    }
}
