package ir.dastyar.agent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * ۲.۲۸.۱: سیم‌کارت‌های تماس روی گوشی (TelecomManager + SubscriptionManager) و PhoneAccountHandle هر کدام.
 * گوشی دوسیم با «هر بار بپرس» (بدون سیم پیش‌فرض تماس): تماس زمان‌بندی‌شده با همان سیمی زده می‌شود که کاربر هنگام زمان‌بندی گفت.
 * لاگ فقط شماره‌ی شکاف و تعداد (نه شماره، نه ICCID).
 */
@android.annotation.SuppressLint("MissingPermission")
object SimProbe {
    fun hasPhoneState(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    fun defaultVoiceValid(): Boolean = try { SubscriptionManager.getDefaultVoiceSubscriptionId() != SubscriptionManager.INVALID_SUBSCRIPTION_ID } catch (_: Throwable) { false }

    /** پیش‌فرض تماس گوشی (TelecomManager)؛ null = «هر بار بپرس» */
    fun defaultOutgoing(ctx: Context): PhoneAccountHandle? = try {
        if (!hasPhoneState(ctx)) null else ctx.getSystemService(TelecomManager::class.java).getDefaultOutgoingPhoneAccount("tel")
    } catch (_: Throwable) { null }

    /** null وقتی اجازه‌ی «وضعیت تلفن» نیست */
    fun list(ctx: Context): List<SimChoice.Sim>? {
        if (!hasPhoneState(ctx)) return null
        return try {
            val tc = ctx.getSystemService(TelecomManager::class.java)
            val sm = ctx.getSystemService(SubscriptionManager::class.java)
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            val subs = sm.activeSubscriptionInfoList.orEmpty()
            tc.callCapablePhoneAccounts.mapNotNull { h ->
                val subId = if (Build.VERSION.SDK_INT >= 30) try { tm.getSubscriptionId(h) } catch (_: Throwable) { -1 } else -1
                val info = subs.firstOrNull { it.subscriptionId == subId } ?: subs.firstOrNull { it.subscriptionId.toString() == h.id || (it.iccId ?: "\u0000") == h.id }
                    ?: return@mapNotNull null
                val carrier = (info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: info.displayName?.toString()).orEmpty()
                SimChoice.Sim(info.simSlotIndex + 1, info.subscriptionId, SimChoice.canonCarrier(carrier).let { c -> if (c == carrier.lowercase()) carrier else c },
                    h.componentName.flattenToString(), h.id)
            }.distinctBy { it.accountId }.sortedBy { it.slot }
        } catch (_: Throwable) { null }
    }

    fun handle(component: String, id: String): PhoneAccountHandle? = try {
        ComponentName.unflattenFromString(component)?.let { PhoneAccountHandle(it, id) }
    } catch (_: Throwable) { null }

    /** پیش‌فرض گوشی برای تماس هست؟ (یا فقط یک سیم) */
    fun needsChoice(ctx: Context, sims: List<SimChoice.Sim>?): Boolean =
        sims != null && sims.size >= 2 && defaultOutgoing(ctx) == null && !defaultVoiceValid()
}
