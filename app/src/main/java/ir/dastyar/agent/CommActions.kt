package ir.dastyar.agent

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * مسیرهای مستقیم تماس و پیام: پیدا کردن مخاطب با ContactsContract، تأیید کاربر،
 * و بعد ACTION_CALL (یا ACTION_DIAL) / smsto: / واتساپ — بدون گشتن در صفحه‌های اپ مخاطبین.
 */
class CommActions(private val service: AgentService) {
    data class Num(val name: String, val number: String, val type: String)

    private fun typeFa(t: Int) = when (t) {
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "موبایل"; ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "خانه"
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "محل کار"; else -> "دیگر"
    }

    /** همه‌ی شماره‌های مخاطب‌هایی که اسمشان شامل همه‌ی کلمه‌های name است (ی/ي و ک/ك و نیم‌فاصله یکی حساب می‌شوند). */
    private suspend fun lookup(name: String): List<Num> = withContext(Dispatchers.IO) {
        val words = PhoneUtil.normName(name).split(' ').filter { it.isNotBlank() }
        val first = words.firstOrNull() ?: return@withContext emptyList()
        val variants = setOf(first, first.replace('ی', 'ي').replace('ک', 'ك'))
        val sel = variants.joinToString(" OR ") { "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?" }
        val out = ArrayList<Num>()
        try {
            service.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE),
                sel, variants.map { "%$it%" }.toTypedArray(), null)?.use { c ->
                while (c.moveToNext() && out.size < 50) {
                    val n = c.getString(0) ?: continue; val num = c.getString(1) ?: continue
                    val nn = PhoneUtil.normName(n)
                    if (words.all { nn.contains(it) } && out.none { it.name == n && PhoneUtil.sameNumber(it.number, num) }) out.add(Num(n, num, typeFa(c.getInt(2))))
                }
            }
        } catch (_: Exception) {}
        // اسم دقیق اول
        out.sortedBy { if (PhoneUtil.normName(it.name) == PhoneUtil.normName(name)) 0 else 1 }
    }

    /** شماره را پیدا می‌کند. خروجی: شماره، یا پیامی برای مدل (چندتایی/پیدا نشد/اجازه). */
    private suspend fun resolve(who: String, choice: Int): Pair<Num?, String?> {
        if (PhoneUtil.looksLikeNumber(who)) return Num(who, PhoneUtil.clean(who), "") to null
        if (!HelperActivity.ensure(service, "دستیار برای پیدا کردن مخاطب به اجازه‌ی مخاطبین نیاز دارد", Manifest.permission.READ_CONTACTS))
            return null to "NEED_PERMISSION: اجازه‌ی مخاطبین داده نشد. یا با ask_user شماره را بپرس، یا اپ مخاطبین/تلفن را باز کن و دستی پیدا کن."
        val list = lookup(who)
        if (list.isEmpty()) return null to "NOT_FOUND: مخاطبی با اسم «$who» پیدا نشد. با ask_user بپرس اسمش در مخاطبین چیست یا شماره را بگوید."
        if (choice in 1..list.size) return list[choice - 1] to null
        val distinct = list.distinctBy { PhoneUtil.international(it.number).takeLast(10) }
        if (distinct.size == 1) return distinct[0] to null
        return null to "MULTIPLE: چند شماره/مخاطب پیدا شد:\n" + distinct.take(6).mapIndexed { i, n -> "${i + 1}. ${n.name} (${n.type}) ${n.number}" }.joinToString("\n") +
            "\nبا ask_user کوتاه بپرس کدام (مثلاً «علی رضایی، موبایلش؟»)، بعد همین ابزار را با choice=شماره‌ی ردیف دوباره بزن."
    }

    /** place_call: تأیید ← آزاد کردن میکروفون ← ACTION_CALL (یا ACTION_DIAL اگر اجازه‌ی تماس نیست) ← بررسی صفحه‌ی تماس. */
    suspend fun placeCall(who: String, choice: Int, confirm: suspend (SafetyGuard.Risk, String, String, String) -> Boolean): String {
        val (num, msg) = resolve(who, choice)
        if (num == null) return msg ?: "خطا"
        val label = if (num.type.isNotBlank()) "${num.name}، ${num.type}" else num.number
        if (!confirm(SafetyGuard.Risk.CALL, "dial:" + PhoneUtil.international(num.number), "به $label زنگ بزنم؟", "بِه ${num.name} زَنگ بِزَنَم؟")) return ActionExecutor.REJECTED
        val canCall = HelperActivity.ensure(service, "برای این‌که دستیار مستقیم تماس بگیرد، اجازه‌ی «تماس تلفنی» را بدهید", Manifest.permission.CALL_PHONE)
        // قبل از شروع تماس: جمله‌ی کوتاه، بعد میکروفون و فوکوس صدا آزاد شود تا با تماس تداخل نکند و گفت‌وگو خودش قطع نشود
        service.prepareForCall()
        val uri = Uri.parse("tel:" + PhoneUtil.clean(num.number))
        val ok = try { service.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
        if (!ok) { service.callFailed(); return "خطا: صفحه‌ی تماس باز نشد." }
        service.waitForUiIdle(400, 3000, needEvent = true)
        val am = service.getSystemService(android.media.AudioManager::class.java)
        val fg = service.foregroundPackage() ?: ""
        val inCall = am.mode == android.media.AudioManager.MODE_IN_CALL || am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION
        return if (!canCall) "شماره‌گیر با شماره‌ی ${num.number} باز شد ولی اجازه‌ی تماس مستقیم نیست؛ به کاربر بگو دکمه‌ی سبز تماس را خودش بزند. (success=true فقط اگر کاربر بخواهد خودش بزند)"
        else if (inCall || listOf("dialer", "incall", "telecom", "phone", "contacts").any { fg.contains(it) }) "${FinishGate.VERIFIED} تماس با $label شروع شد (صفحه‌ی تماس: $fg)."
        else "تماس فرستاده شد ولی صفحه‌ی تماس دیده نشد (اپ جلو: $fg). صفحه را ببین."
    }

    /**
     * send_message از مسیر مستقیم: پیامک (smsto:) یا واتساپ. پیام در اپ آماده می‌شود و با یک تأیید فرستاده می‌شود:
     * تأیید همین‌جا گرفته می‌شود و فقط برای تپ ارسالِ «همین متن» در «همان اپ» یک بار معتبر است.
     */
    suspend fun sendMessage(who: String, text: String, app: String, choice: Int, confirm: suspend (SafetyGuard.Risk, String, String, String) -> Boolean, approveFollowUp: (String, String) -> Unit): String {
        if (text.isBlank()) return "خطا: متن پیام خالی است."
        val (num, msg) = resolve(who, choice)
        if (num == null) return msg ?: "خطا"
        val a = AppMatcher.norm(app)
        val whatsapp = a.contains("واتس") || a.contains("whatsapp")
        val intent = if (whatsapp) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=${PhoneUtil.international(num.number)}&text=${Uri.encode(text)}"))
                .apply { listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { service.apps.installed(it) }?.let { setPackage(it) } }
        } else Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + PhoneUtil.clean(num.number))).putExtra("sms_body", text)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val target = intent.resolveActivity(service.packageManager)?.packageName
            ?: return "خطا: اپی برای ${if (whatsapp) "واتساپ" else "پیامک"} پیدا نشد."
        val label = if (num.type.isNotBlank()) "${num.name} (${num.type})" else num.number
        if (!confirm(SafetyGuard.Risk.SEND_MESSAGE, ConfirmScope.draftTarget(text), "پیام به $label:\n«$text»", "پیامِ «${text.take(80)}» رو بَرایِ ${num.name} بِفرِستَم؟")) return ActionExecutor.REJECTED
        // پیام در اپ آماده می‌شود؛ تپ «ارسال» با همین متن در همین اپ دیگر تأیید دوباره نمی‌خواهد
        approveFollowUp(target, text)
        try { service.startActivity(intent) } catch (e: Exception) { return "خطا: ${e.message}" }
        service.waitForUiIdle(400, 3000, needEvent = true)
        return "پیام در ${service.apps.label(target)} برای $label آماده شد (هنوز فرستاده نشده). حالا دکمه‌ی ارسال را با risk=send_message تپ کن؛ " +
            "تأیید کاربر همین الان گرفته شده و دوباره پرسیده نمی‌شود. بعد در صفحه ببین پیام در گفت‌وگو آمده باشد و finish را با evidence=متن پیام بزن."
    }
}
