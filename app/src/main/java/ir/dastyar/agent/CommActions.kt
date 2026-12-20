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
    companion object {
        /** سقف انتظار برای دیدن شروع تماس بعد از ACTION_CALL */
        const val DIAL_EVIDENCE_MS = 9000L
        const val SIM_NOT_FOUND = "SIM_NOT_FOUND"
        const val SIM_UNKNOWN = "SIM_UNKNOWN"
    }

    /** @param lookupKey ۲.۲۸: ContactsContract LOOKUP_KEY (تماس زمان‌بندی‌شده مخاطب را با همین کلید و hash شماره دوباره پیدا می‌کند) */
    /** @param primary ۲.۲۹.۱: شماره‌ی پیش‌فرضِ مخاطب در اپ مخاطبین (IS_SUPER_PRIMARY) */
    data class Num(val name: String, val number: String, val type: String, val lookupKey: String = "", val primary: Boolean = false)

    /** hark-fixes: آخرین مقصد تماس (شماره‌ی حل‌شده + اسم گفتاری) برای دنباله‌ها؛ فقط در RAM */
    data class LastTarget(val number: String, val name: String, val at: Long)
    @Volatile var lastTarget: LastTarget? = null

    private fun typeFa(t: Int) = when (t) {
        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "موبایل"; ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "خانه"
        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "محل کار"; else -> "دیگر"
    }

    /** همه‌ی شماره‌های مخاطب‌هایی که اسمشان شامل همه‌ی کلمه‌های name است (ی/ي و ک/ك و نیم‌فاصله یکی حساب می‌شوند). */
    private suspend fun lookup(name: String): List<Num> = withContext(Dispatchers.IO) {
        val words = PhoneUtil.normName(name).split(' ').filter { it.isNotBlank() }
        val first = words.firstOrNull() ?: return@withContext emptyList()
        // اسم ذخیره‌شده ممکن است نیم‌فاصله/فاصله/کشیده داشته باشد («علی‌رضا» برای «علیرضا»): LIKE با % بین حرف‌ها
        val variants = setOf(first, first.replace('ی', 'ي').replace('ک', 'ك'))
        val sel = variants.joinToString(" OR ") { "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?" }
        val out = ArrayList<Num>()
        try {
            service.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY),
                // ترتیب ثابت تا «ردیف N» در دو بار جست‌وجوی پشت سر هم همان ردیف باشد
                sel, variants.map { PhoneUtil.likePattern(it) }.toTypedArray(),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC, ${ContactsContract.CommonDataKinds.Phone.NUMBER} ASC")?.use { c ->
                while (c.moveToNext() && out.size < 50) {
                    val n = c.getString(0) ?: continue; val num = c.getString(1) ?: continue
                    if (PhoneUtil.nameMatches(n, name) && out.none { it.name == n && PhoneUtil.sameNumber(it.number, num) }) out.add(Num(n, num, typeFa(c.getInt(2)), c.getString(3).orEmpty()))
                }
            }
        } catch (_: Exception) {}
        // اسم دقیق اول
        out.sortedBy { if (PhoneUtil.normName(it.name) == PhoneUtil.normName(name)) 0 else 1 }
    }

    /** ۲.۲۸.۱: همه‌ی مخاطب‌های شماره‌دار برای تطبیق گفتاری (اسم، اسم مستعار، فیلد Relation روی مخاطب‌ها) */
    private suspend fun allContacts(): Pair<List<ContactMatch.Contact>, Map<String, List<Num>>> = withContext(Dispatchers.IO) {
        val nums = LinkedHashMap<String, MutableList<Num>>()
        val names = LinkedHashMap<String, String>()
        val ids = HashMap<Long, String>()
        try {
            service.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY, ContactsContract.CommonDataKinds.Phone.CONTACT_ID, ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY),
                null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC, ${ContactsContract.CommonDataKinds.Phone.NUMBER} ASC")?.use { c ->
                while (c.moveToNext() && nums.size < 5000) {
                    val n = c.getString(0) ?: continue; val num = c.getString(1) ?: continue; val lk = c.getString(3).orEmpty().ifBlank { "name:$n" }
                    val l = nums.getOrPut(lk) { ArrayList() }
                    val prim = try { c.getInt(5) != 0 } catch (_: Exception) { false }
                    val dup = l.indexOfFirst { PhoneUtil.sameNumber(it.number, num) }
                    if (dup < 0) l.add(Num(n, num, typeFa(c.getInt(2)), c.getString(3).orEmpty(), prim))
                    else if (prim && !l[dup].primary) l[dup] = l[dup].copy(primary = true)
                    names[lk] = n; ids[c.getLong(4)] = lk
                }
            }
        } catch (_: Exception) {}
        val nick = HashMap<String, String>()
        val rel = HashMap<String, MutableSet<Relation.Kind>>()
        try {
            service.contentResolver.query(ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3),
                "${ContactsContract.Data.MIMETYPE} IN (?, ?)", arrayOf(ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Relation.CONTENT_ITEM_TYPE), null)?.use { c ->
                while (c.moveToNext()) {
                    val v = c.getString(2) ?: continue
                    if (c.getString(1) == ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE) { ids[c.getLong(0)]?.let { nick[it] = v } }
                    else {
                        // فیلد Relation (معمولاً روی مخاطب خودِ کاربر): «مادر: مریم» ⇒ مخاطب «مریم» مادر است
                        // hark-fixes: نوع با ثابت‌های واقعی اندروید (TYPE_MOTHER=8، نه ۶ که «دوست» است) و برچسب سفارشی («خاله»، «مامان‌بزرگ»)
                        val kind = Relation.kindOfType(c.getInt(3)) ?: c.getString(4)?.let { Relation.of(it) } ?: continue
                        val target = ContactMatch.base(v)
                        names.forEach { (lk, n) -> if (ContactMatch.base(n) == target) rel.getOrPut(lk) { HashSet() }.add(kind) }
                    }
                }
            }
        } catch (_: Exception) {}
        names.map { (lk, n) -> ContactMatch.Contact(n, lk, nick[lk].orEmpty(), rel[lk].orEmpty()) } to nums
    }

    // ۲.۳۲.۱۲ §35 (ContactCache): فهرست مخاطب‌ها یک بار خوانده و تا تغییر مخاطبین (ContentObserver) یا ContactCache.TTL_MS دوباره استفاده می‌شود
    @Volatile private var snapshot: Pair<List<ContactMatch.Contact>, Map<String, List<Num>>>? = null
    @Volatile private var snapshotAt = 0L
    @Volatile private var contactsChangedAt = 0L
    @Volatile private var lastSnapshotCached = false
    @Volatile private var observing = false
    private fun observeContacts() {
        if (observing) return
        observing = true
        try {
            service.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true,
                object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { contactsChangedAt = System.currentTimeMillis() }
                })
        } catch (_: Exception) { observing = false }
    }
    private suspend fun contactsSnapshot(): Pair<List<ContactMatch.Contact>, Map<String, List<Num>>> {
        observeContacts()
        val now = System.currentTimeMillis()
        snapshot?.takeIf { ContactCache.fresh(snapshotAt, now, contactsChangedAt) }?.let { lastSnapshotCached = true; return it }
        lastSnapshotCached = false
        val s = allContacts()
        if (s.first.isNotEmpty()) { snapshot = s; snapshotAt = System.currentTimeMillis() }
        return s
    }
    /** ۲.۳۲.۱۲: گرم کردن فهرست مخاطب‌ها وقتی دستور تماس/پیام شنیده شد (پیش از قفل صدا و مسیر محلی) */
    suspend fun prewarmContacts() { if (HelperActivity.has(service, Manifest.permission.READ_CONTACTS)) try { contactsSnapshot() } catch (_: Exception) {} }

    /** ۲.۲۹.۱: مخاطبی که شماره‌اش همین الان از «یادگرفته» انتخاب شد (اگر کاربر تأیید را رد کرد، ترجیح پاک می‌شود و بار بعد پرسیده می‌شود) */
    @Volatile private var autoPicked: String? = null

    /** ۲.۳۲.۱۱ §20: نوع تطبیق آخرین resolve (CallConfirm) */
    @Volatile var lastMatch: CallConfirm.Match = CallConfirm.Match.FUZZY
        private set

    /**
     * ۲.۳۲.۱۲ §34 (TurnNames): آیا [who] به مخاطبی می‌رسد؟ (بی اثر جانبی؛ برای سنجیدن اسم در رونویسی‌های دیگر همین نوبت)
     */
    suspend fun probe(who: String): TurnNames.Cand {
        if (who.isBlank() || PhoneUtil.looksLikeNumber(who)) return TurnNames.Cand(who, TurnNames.Hit.NONE)
        if (!HelperActivity.has(service, Manifest.permission.READ_CONTACTS)) return TurnNames.Cand(who, TurnNames.Hit.NONE)
        val (contacts, _) = contactsSnapshot()
        val m = ContactMatch.rank(who, contacts, null)
        return when (m.kind) {
            ContactMatch.Kind.STRONG -> TurnNames.Cand(who, TurnNames.Hit.STRONG, m.best!!.c.lookupKey)
            ContactMatch.Kind.CANDIDATES -> TurnNames.Cand(who, TurnNames.Hit.WEAK, m.ranked.joinToString("|") { it.c.lookupKey })
            ContactMatch.Kind.NONE -> TurnNames.Cand(who, TurnNames.Hit.NONE)
        }
    }

    /** ۲.۳۲.۱۲ §34: اسم از رونویسی دیگر همین نوبت آمد ⇒ تطبیق «قطعی» حساب نمی‌شود (یک سؤال §28)؛ یک بار مصرف */
    @Volatile var nextUncertain = false

    /** شماره را پیدا می‌کند. خروجی: شماره، یا پیامی برای مدل (چندتایی/نامزدها/پیدا نشد/اجازه). */
    internal suspend fun resolve(who: String, choice: Int): Pair<Num?, String?> {
        val r = resolveInner(who, choice)
        if (nextUncertain) { nextUncertain = false; if (r.first != null && lastMatch == CallConfirm.Match.EXACT) { lastMatch = CallConfirm.Match.FUZZY; AudioDiag.log("call", "stage=resolve name from another transcript of the turn → uncertain (one question)") } }
        return r
    }

    private suspend fun resolveInner(who: String, choice: Int): Pair<Num?, String?> {
        autoPicked = null
        lastMatch = CallConfirm.Match.FUZZY
        if (PhoneUtil.looksLikeNumber(who)) { lastMatch = CallConfirm.Match.NUMBER; return Num(who, PhoneUtil.clean(who), "") to null }
        if (!HelperActivity.ensure(service, "ولورا برای پیدا کردن مخاطب به اجازه‌ی مخاطبین نیاز دارد", Manifest.permission.READ_CONTACTS))
            return null to "NEED_PERMISSION: اجازه‌ی مخاطبین داده نشد. یا با ask_user شماره را بپرس، یا اپ مخاطبین/تلفن را باز کن و دستی پیدا کن."
        // ۲.۲۸.۱: اسم گفتاری/نسبت/نام مستعار یادگرفته (ContactMatch)؛ «اسم دقیق را بگو» دیگر نه
        val tq = System.currentTimeMillis()
        val (contacts, byKey) = contactsSnapshot()
        val tr = System.currentTimeMillis()
        val alias = ContactAliases.find(service.prefs.contactAliases, who)?.takeIf { a -> byKey.containsKey(a.lookupKey) }
        val m = ContactMatch.rank(who, contacts, alias?.lookupKey)
        AudioDiag.log("call", "resolve ${m.describe()} rel=${Relation.of(who)?.name?.lowercase() ?: "-"} contacts=${contacts.size} read=${tr - tq}ms${if (lastSnapshotCached) " (cached)" else ""} rank=${System.currentTimeMillis() - tr}ms")
        val list: List<Num> = when (m.kind) {
            ContactMatch.Kind.NONE -> lookup(who)
            ContactMatch.Kind.STRONG -> byKey[m.best!!.c.lookupKey].orEmpty()
            // نامزدهای مختلف: هر مخاطب با همه‌ی شماره‌هایش (ترتیب رتبه)
            ContactMatch.Kind.CANDIDATES -> m.ranked.flatMap { byKey[it.c.lookupKey].orEmpty() }
        }
        if (list.isEmpty()) return null to "NOT_FOUND: مخاطبی شبیه «$who» پیدا نشد. با ask_user بپرس به چه اسمی ذخیره شده (هر شکلی بگوید پیدا می‌شود) یا شماره را بگوید؛ از کاربر «اسم دقیق» نخواه."
        val candidates = m.kind == ContactMatch.Kind.CANDIDATES && m.ranked.size > 1
        // نمایش و انتخاب هر دو از همین یک فهرست
        val shown = ContactPick.shown(list) { it.number }
        if (choice > 0) {
            ContactPick.choose(list, choice) { it.number }?.let { picked ->
                // کاربر از بین نامزدها/چند شماره انتخاب کرد: پرسش گفتاری (مثلاً «مامانم») برای دفعه‌ی بعد یاد گرفته می‌شود
                // ۲.۲۹.۱: حتی وقتی اسم انتخاب‌شده عین پرسش است («مادر» از بین «مادر»، «مامان جون»، «مادر بزرگ»): قبلاً یاد گرفته نمی‌شد
                // و هر بار (۲۰:۵۶، ۲۰:۵۷، ۲۰:۵۸ در لاگ ۲.۲۸.۲) همان سه نامزد دوباره پرسیده می‌شد
                if (m.kind == ContactMatch.Kind.CANDIDATES && picked.lookupKey.isNotBlank()) {
                    service.prefs.contactAliases = ContactAliases.put(service.prefs.contactAliases, who, picked.lookupKey, picked.name)
                    AudioDiag.log("call", "alias learned (pick ${choice})")
                }
                // ۲.۲۹.۱: یک مخاطب با چند شماره: شماره‌ی انتخاب‌شده برای دفعه‌ی بعد (همان مخاطب) یادش می‌ماند
                if (picked.lookupKey.isNotBlank() && shown.size > 1 && shown.all { it.lookupKey == picked.lookupKey }) {
                    service.prefs.contactNumberPrefs = PreferredNumber.put(service.prefs.contactNumberPrefs, picked.lookupKey, picked.number)
                    AudioDiag.log("call", "preferred number learned (pick ${choice})")
                }
                lastMatch = CallConfirm.Match.PICKED
                return picked to null
            }
            return null to "BAD_CHOICE: ردیف $choice وجود ندارد. ردیف‌ها:\n" + rows(shown) + "\nدوباره با ask_user بپرس کدام."
        }
        val exactLookup = m.kind == ContactMatch.Kind.NONE && list.all { PhoneUtil.normName(it.name) == PhoneUtil.normName(who) }
        if (shown.size == 1 && !(m.kind == ContactMatch.Kind.CANDIDATES && m.best!!.score < ContactMatch.STRONG)) {
            lastMatch = if (m.kind == ContactMatch.Kind.STRONG || exactLookup) CallConfirm.Match.EXACT else CallConfirm.Match.FUZZY
            return shown[0] to null
        }
        // ۲.۳۲.۱۱ §20: تنها یک نامزدِ تقریبی (هم‌صدا/غلط رونویسی) با یک شماره ⇒ همان، با تطبیق FUZZY: تماس یک سؤال ترکیبی می‌پرسد
        // («به سمانه زنگ بزنم؟ با سیم یک یا دو»)، نه زنجیره‌ی «منظورت سمانه‌ست؟» ⇒ «زنگ بزنم؟» ⇒ «کدوم سیم؟»
        if (shown.size == 1 && m.kind == ContactMatch.Kind.CANDIDATES && m.ranked.size == 1) {
            lastMatch = CallConfirm.Match.FUZZY
            AudioDiag.log("call", "stage=resolve one approximate candidate (${m.best!!.why}) → one combined question")
            return shown[0] to null
        }
        // ۲.۲۹.۱ (لاگ ۲۱:۰۰:۵۹: «match=strong n=1» ولی MULTIPLE): یک مخاطبِ قطعی با چند شماره ⇒ شماره‌ی پیش‌فرض اپ مخاطبین یا
        // شماره‌ای که کاربر دفعه‌ی قبل برای همین مخاطب انتخاب کرد، بی سؤال (تأیید «به X، موبایل زنگ بزنم؟» هنوز پرسیده می‌شود)
        if (m.kind == ContactMatch.Kind.STRONG && shown.size > 1) {
            PreferredNumber.choose(shown, service.prefs.contactNumberPrefs, { it.lookupKey }, { it.number }, { it.primary })?.let { (n, why) ->
                AudioDiag.log("call", "stage=resolve one contact, ${shown.size} numbers → $why")
                lastMatch = CallConfirm.Match.EXACT
                autoPicked = if (why == "remembered") n.lookupKey else null
                return n to null
            }
        }
        return null to (if (candidates || (m.kind == ContactMatch.Kind.CANDIDATES && shown.size == 1)) ContactChoice.CANDIDATES_HEAD else "MULTIPLE: چند شماره/مخاطب پیدا شد:") + "\n" + rows(shown) +
            "\nبا ask_user کوتاه بپرس کدام (مثلاً «منظورت مامان جونه یا مادربزرگ؟» یا «علی رضایی، موبایلش که آخرش ۱۲۳ـه؟») و برای تماس confirm_risk=call بگذار، بعد همین ابزار را با choice=شماره‌ی ردیف دوباره بزن (انتخاب کاربر همان تأیید است و دوباره پرسیده نمی‌شود)."
    }

    private fun rows(shown: List<Num>) = shown.mapIndexed { i, n ->
        "${i + 1}. ${n.name} (${n.type.ifBlank { "شماره" }}، آخرش ${ContactPick.lastDigits(n.number)}) ${n.number}"
    }.joinToString("\n")

    /** place_call: تأیید ← آزاد کردن میکروفون ← ACTION_CALL (یا ACTION_DIAL اگر اجازه‌ی تماس نیست) ← بررسی صفحه‌ی تماس. */
    /**
     * @param interactive ۲.۲۸: false برای اجرای زمان‌بندی‌شده (شاید روی صفحه‌ی قفل): هیچ صفحه‌ی اجازه‌ای باز نمی‌شود (پیش‌بررسی پیش از این‌جا)
     * @param labelOverride ۲.۲۸: اسمی که در لاگ/پایان تماس نوشته شود (کار زمان‌بندی‌شده با شماره‌ی حل‌شده صدا می‌زند)
     */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun placeCall(who: String, choice: Int, confirm: suspend (SafetyGuard.Risk, String, String, String) -> Boolean, guard: CallGuard? = null,
                          interactive: Boolean = true, labelOverride: String? = null, account: android.telecom.PhoneAccountHandle? = null,
                          simRef: SimChoice.Ref? = null): String {
        val (num, msg) = resolve(who, choice)
        if (num == null) { AudioDiag.log("call", "stage=resolve result=${msg?.substringBefore(':')?.take(24) ?: "?"}"); return msg ?: "خطا" }
        val label = labelOverride ?: if (num.type.isNotBlank()) "${num.name}، ${num.type}" else num.number
        val spokenName = labelOverride?.substringBefore('،')?.takeIf { it.isNotBlank() && !PhoneUtil.looksLikeNumber(it) } ?: num.name
        // hark-fixes: سیمی که کاربر صریح گفت پیش از تأیید حل می‌شود (در کارت تأیید دیده شود؛ سیمِ نامعتبر بی‌صدا نادیده گرفته نشود)
        var refSim: SimChoice.Sim? = null
        if (account == null && simRef != null) {
            var sims0 = SimProbe.list(service)
            if (sims0 == null && interactive && HelperActivity.ensure(service, "برای تماس با سیم‌کارتی که گفتی، ولورا به اجازه‌ی «وضعیت تلفن» نیاز دارد (به محتوای تماس دسترسی ندارد).", Manifest.permission.READ_PHONE_STATE))
                sims0 = SimProbe.list(service)
            if (sims0 == null) { AudioDiag.log("call", "stage=sim result=no-phone-state"); return "$SIM_UNKNOWN: اجازه‌ی «وضعیت تلفن» نیست؛ سیم‌کارت‌ها خوانده نشد و زنگ نزدم. به کاربر بگو اجازه را بدهد یا بی سیم مشخص بگوید." }
            refSim = SimChoice.resolve(simRef, sims0)
            if (refSim == null) {
                AudioDiag.log("call", "stage=sim result=not-found sims=${sims0.size}")
                return "$SIM_NOT_FOUND: سیم‌کارتی که کاربر گفت روی گوشی پیدا نشد. سیم‌های فعال: " +
                    sims0.joinToString("، ") { it.label() }.ifBlank { "فقط یک سیم" } + ". زنگ نزدم؛ از کاربر بپرس با کدام."
            }
        }
        val simNote = refSim?.let { " با ${it.label()}" }.orEmpty()
        val confirmText = "به $label$simNote زنگ بزنم؟"
        val confirmSpoken = "بِه $spokenName زَنگ بِزَنَم؟" + (refSim?.let { " با سیمِ ${LocalFacts.words(it.slot)}" }.orEmpty())
        // دنباله‌ی تماس قبلی (redial): شماره‌ی همان مخاطبی که قبلاً حل شده بود ⇒ قطعی؛ شماره‌ی خامِ گفته‌شده همچنان NUMBER
        val match = if (interactive && labelOverride != null && lastMatch == CallConfirm.Match.NUMBER && !PhoneUtil.looksLikeNumber(labelOverride)) CallConfirm.Match.EXACT else lastMatch
        // بی‌حضور کاربر (کار زمان‌بندی‌شده): فقط همان شماره‌ی تأییدشده (lambda) — مثل قبل، پیش از هر چیز
        if (!interactive && !confirm(SafetyGuard.Risk.CALL, "dial:" + PhoneUtil.international(num.number), confirmText, confirmSpoken)) {
            AudioDiag.log("call", "stage=confirm result=rejected (scheduled)")
            return ActionExecutor.REJECTED
        }
        val had = HelperActivity.has(service, Manifest.permission.CALL_PHONE)
        val canCall = if (interactive) HelperActivity.ensure(service, "برای این‌که ولورا مستقیم تماس بگیرد، اجازه‌ی «تماس تلفنی» را بدهید", Manifest.permission.CALL_PHONE)
            else had
        AudioDiag.log("call", "stage=permission CALL_PHONE=${if (had) "granted" else if (canCall) "granted-now" else "denied"} interactive=$interactive")
        // بی‌حضور کاربر هرگز شماره‌گیر باز نمی‌ماند (تماس زده نشده ولی صفحه روشن)
        if (!interactive && !canCall) return "خطا: اجازه‌ی تماس تلفنی نیست."
        // اختیاری و فقط یک بار: اجازه‌ی «وضعیت تلفن» تا پایان تماس صادقانه گزارش شود
        if (interactive && canCall && !HelperActivity.has(service, Manifest.permission.READ_PHONE_STATE) && !service.prefs.phoneStateAsked) {
            service.prefs.phoneStateAsked = true
            HelperActivity.ensure(service, "اختیاری: با اجازه‌ی «وضعیت تلفن»، ولورا می‌فهمد تماس کی شروع شد و کی تمام شد (به محتوای تماس دسترسی ندارد).", Manifest.permission.READ_PHONE_STATE)
            CallMonitor.refreshTelephony()
        }
        // ۲.۳۲.۱۰ §13 (SimRule): همیشه سیم با یک قانون انتخاب و با TelecomManager.placeCall + EXTRA_PHONE_ACCOUNT_HANDLE زده می‌شود
        var sims = SimProbe.list(service)
        if (sims == null && interactive && canCall && !service.prefs.phoneStateAsked) {
            service.prefs.phoneStateAsked = true
            if (HelperActivity.ensure(service, "برای این‌که ولورا سیم‌کارت تماس را خودش انتخاب کند، اجازه‌ی «وضعیت تلفن» لازم است (به محتوای تماس دسترسی ندارد).", Manifest.permission.READ_PHONE_STATE)) sims = SimProbe.list(service)
        }
        val defH = SimProbe.defaultOutgoing(service)
        val sysDefault = sims?.firstOrNull { s -> defH != null && s.accountId == defH.id && s.accountComponent == defH.componentName.flattenToString() }
        var chosenSim: SimChoice.Sim? = null
        var simSource = "explicit-account"
        var simAsk = false
        if (account == null) {
            val rule = SimRule.choose(SimRule.In(sims, if (refSim != null) null else simRef, SimRule.getContact(service.prefs.contactLastSim, num.number, sims.orEmpty()),
                sysDefault, sims?.let { SimChoice.findSaved(service.prefs.callSim, it) }))
            chosenSim = refSim ?: rule.sim
            simSource = if (refSim != null) "NAMED" else rule.source.name
            simAsk = refSim == null && rule.source == SimRule.Source.ASK && sims != null && interactive && canCall
        }
        // ۲.۳۲.۱۱ §20 (CallConfirm): تماس صریحِ صاحب گوشیِ تأییدشده با مخاطب قطعی ⇒ بی «زنگ بزنم؟»؛ سؤال‌های لازم در یک جمله
        if (interactive) {
            val voiceOk = service.security.voiceOkFor("place_call")
            val plan = CallConfirm.decide(CallConfirm.In(match, voiceOk, simAsk))
            AudioDiag.log("call", "stage=plan ${plan.name} (match=${match.name.lowercase()} voiceOk=$voiceOk simNeeded=$simAsk)")
            when (plan) {
                CallConfirm.Plan.CALL_NOW -> {}
                CallConfirm.Plan.CONFIRM -> if (!confirm(SafetyGuard.Risk.CALL, "dial:" + PhoneUtil.international(num.number), confirmText,
                        if (match == CallConfirm.Match.FUZZY && voiceOk) CallConfirm.contactQuestion(spokenName) else confirmSpoken)) {
                    AudioDiag.log("call", "stage=confirm result=rejected")
                    autoPicked?.takeIf { it == num.lookupKey }?.let { lk -> service.prefs.contactNumberPrefs = PreferredNumber.remove(service.prefs.contactNumberPrefs, lk); AudioDiag.log("call", "preferred number dropped (rejected)") }
                    return ActionExecutor.REJECTED
                }
                CallConfirm.Plan.ASK_SIM, CallConfirm.Plan.CONFIRM_WITH_SIM -> {
                    val all = sims!!
                    val q = if (plan == CallConfirm.Plan.ASK_SIM) CallConfirm.simQuestion(all) else CallConfirm.combinedQuestion(label, spokenName, all)
                    AudioDiag.log("call", "stage=sim ask (sims=${all.size}, no default, nothing remembered, ${if (plan == CallConfirm.Plan.ASK_SIM) "sim only" else "confirm + sim in one question"})")
                    when (val r = askSim(q, all, combined = plan == CallConfirm.Plan.CONFIRM_WITH_SIM)) {
                        is SimAsk.Picked -> { chosenSim = r.sim; service.prefs.callSim = SimChoice.encode(r.sim); simSource = "ASKED" }
                        SimAsk.Cancelled -> { AudioDiag.log("call", "stage=confirm result=rejected (answer)"); return ActionExecutor.REJECTED }
                        SimAsk.Unanswered -> { service.callFailed(); return "SIM_UNANSWERED: سیم‌کارت معلوم نشد؛ زنگ نزدم. به کاربر کوتاه بگو «زنگ نزدم؛ بگو با سیم یک یا دو.»" }
                    }
                }
            }
        }
        // hark-fixes: مقصد آخرین تماس برای دنباله‌ها («با سیم‌کارت دو تماس بگیر»، «دوباره زنگ بزن») — فقط در حافظه‌ی اپ، نه دیسک
        if (interactive) lastTarget = LastTarget(PhoneUtil.clean(num.number), spokenName, System.currentTimeMillis())
        val acct = account ?: chosenSim?.let { SimProbe.handle(it.accountComponent, it.accountId) } ?: defH
        val slot = chosenSim?.slot ?: acct?.let { a -> sims?.firstOrNull { it.accountId == a.id }?.slot }
        val dialer = try { service.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage ?: "?" } catch (_: Throwable) { "?" }
        AudioDiag.log("call", "stage=sim sims=${sims?.size ?: "unknown(no phone-state)"} default=${if (defH != null || SimProbe.defaultVoiceValid()) "set" else "ask-every-time"} " +
            "chosen=${slot?.let { "slot$it" } ?: if (acct != null) "account" else "none"} by=$simSource dialer=$dialer")
        service.speaker.log("call: sim ${slot?.let { "slot$it" } ?: "none"} by $simSource (sims=${sims?.size ?: "?"})")
        // قبل از شروع تماس: جمله‌ی کوتاه، بعد میکروفون و فوکوس صدا آزاد شود تا با تماس تداخل نکند و گفت‌وگو خودش قطع نشود
        service.prepareForCall()
        val uri = Uri.parse("tel:" + PhoneUtil.clean(num.number))
        if (canCall) CallMonitor.trackOutgoing(label)
        var method = if (canCall) "ACTION_CALL" else "ACTION_DIAL"
        val ok = try {
            if (canCall && acct != null) {
                // TelecomManager.placeCall با سیم انتخاب‌شده (روی سامسونگ «هر بار بپرس» صفحه‌ی انتخاب سیم نمی‌آید)
                try {
                    service.getSystemService(android.telecom.TelecomManager::class.java)
                        .placeCall(uri, android.os.Bundle().apply { putParcelable(android.telecom.TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, acct) })
                    method = "telecom.placeCall+account"; true
                } catch (e: SecurityException) {
                    method = "ACTION_CALL+account"
                    service.startActivity(Intent(Intent.ACTION_CALL, uri).putExtra(android.telecom.TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, acct).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
                }
            } else { service.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
        } catch (e: Exception) { AudioDiag.log("call", "stage=intent method=$method result=exception:${e.javaClass.simpleName}"); false }
        if (!ok) { service.callFailed(); return "خطا: صفحه‌ی تماس باز نشد." }
        AudioDiag.log("call", "stage=intent method=$method result=sent")
        guard?.onDialed(label)
        // شماره‌گیر باز شد ≠ تماس گرفته شد
        if (!canCall) return CallText.dialerOnly(num.number)
        // ۲.۳۲.۱۰ §13: صفحه‌ی انتخاب سیم شکست/لغو نیست: اگر باز شد، سیم انتخاب‌شده با دسترس‌پذیری لمس می‌شود؛ اگر سیمی معلوم نیست، کاربر انتخاب می‌کند و صبر طولانی‌تر
        val chooser = handleSimChooser(chosenSim, sims.orEmpty())
        val evidence = CallMonitor.awaitDialing(if (chooser == ChooserOutcome.LEFT_TO_USER) DIAL_EVIDENCE_MS + 12_000L else DIAL_EVIDENCE_MS)
        val fg = service.foregroundPackage() ?: ""
        AudioDiag.log("call", "stage=evidence result=${evidence.name} fgDialer=${DialerPolicy.isDialer(fg)} chooser=${chooser.name.lowercase()}")
        if (evidence.name != "NONE" && chosenSim != null) service.prefs.contactLastSim = SimRule.putContact(service.prefs.contactLastSim, num.number, chosenSim)
        return CallText.afterPlace(label, evidence.name, fg)
    }

    sealed class SimAsk { data class Picked(val sim: SimChoice.Sim) : SimAsk(); object Cancelled : SimAsk(); object Unanswered : SimAsk() }

    /**
     * ۲.۳۲.۱۱ §19 (SimAnswer): یک سؤال؛ جواب نامفهوم (یا فقط «آره» به سؤال ترکیبی) ⇒ یک بار دیگر «سیم یک یا دو؟»؛ «نه/ولش کن» ⇒ لغو.
     * لاگ ۲.۳۲.۱۰ ۲۳:۴۸:۰۱ و ۲۳:۴۸:۳۶: «یک کارته دو زنگ بزنم» و «سیستم کارت هو دو» برای «سیم‌کارت دو» ⇒ unclear و تمام.
     */
    private suspend fun askSim(q: Pair<String, String>, sims: List<SimChoice.Sim>, combined: Boolean): SimAsk {
        var question = q
        for (attempt in 0..1) {
            val readings = service.askOnceAll(question.first, question.second)
            if (readings.isEmpty()) { AudioDiag.log("call", "stage=sim answer=none (attempt ${attempt + 1})"); return SimAsk.Unanswered }
            val ans = readings.first()
            val carriers = sims.map { it.carrier }.filter { it.isNotBlank() }
            // ۲.۳۲.۱۳ §41: جواب از همه‌ی رونویسی‌های همان صدا؛ دقیقاً یک سیمِ روشن ⇒ بی سؤال دوباره. لغو فقط از رونویسی اصلی.
            val first = SimAnswer.decide(ans, carriers)
            fun slotOf(r: SimAnswer.R) = (r as? SimAnswer.R.Pick)?.let { SimChoice.resolve(it.ref, sims) }?.slot
            val picked = OneAnswer.pick(slotOf(first), readings.drop(1).map { slotOf(SimAnswer.decide(it, carriers)) })
            val d = first
            val sim = if (d is SimAnswer.R.Cancel) null else picked?.let { sl -> sims.firstOrNull { it.slot == sl } }
            if (sim != null && first !is SimAnswer.R.Pick) AudioDiag.log("call", "stage=sim answer from another reading of the same audio (${readings.size} readings)")
            AudioDiag.log("call", "stage=sim answer=${when { sim != null -> "slot${sim.slot}"; d is SimAnswer.R.Cancel -> "cancel"; else -> "unclear" }} (attempt ${attempt + 1}, ${ans.length} chars)")
            if (sim != null) return SimAsk.Picked(sim)
            if (d is SimAnswer.R.Cancel) return SimAsk.Cancelled
            question = SimAnswer.AGAIN_SHOWN to SimAnswer.AGAIN_SPOKEN
        }
        return SimAsk.Unanswered
    }

    enum class ChooserOutcome { NONE, PICKED, LEFT_TO_USER }

    /** ۲.۳۲.۱۰ §13: تا ۳٫۵ ثانیه بعد از شماره‌گیری: صفحه‌ی انتخاب سیم؟ گزینه‌ی همان سیم را لمس کن (هرگز «لغو»/«برگشت») */
    private suspend fun handleSimChooser(sim: SimChoice.Sim?, sims: List<SimChoice.Sim>): ChooserOutcome {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 3500) {
            if (CallMonitor.inCall()) return ChooserOutcome.NONE
            val nodes = visibleLabelNodes()
            val labels = nodes.map { it.first }
            if (labels.isNotEmpty() && (SimChooser.looksLikeChooser(labels, sims) || (sims.isEmpty() && labels.count { Regex("(?i)(sim|سیم)\\s*[12۱۲]").containsMatchIn(it) } >= 2))) {
                val idx = sim?.let { SimChooser.pick(labels, it) }
                if (idx != null) {
                    val ok = clickNode(nodes[idx].second)
                    AudioDiag.log("call", "stage=sim-chooser shown → picked slot${sim!!.slot} via accessibility (${if (ok) "clicked" else "click failed"})")
                    if (ok) return ChooserOutcome.PICKED
                }
                AudioDiag.log("call", "stage=sim-chooser shown → left to the user (${if (sim == null) "no sim chosen" else "option not found"})")
                try { service.speaker.speak("سیم‌کارت رو روی صفحه انتخاب کن.") } catch (_: Throwable) {}
                return ChooserOutcome.LEFT_TO_USER
            }
            kotlinx.coroutines.delay(250)
        }
        return ChooserOutcome.NONE
    }

    private fun visibleLabelNodes(): List<Pair<String, android.view.accessibility.AccessibilityNodeInfo>> {
        val out = ArrayList<Pair<String, android.view.accessibility.AccessibilityNodeInfo>>()
        val roots = try { service.windows.mapNotNull { it.root } } catch (_: Throwable) { emptyList() } + listOfNotNull(try { service.rootInActiveWindow } catch (_: Throwable) { null })
        val q = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>(); roots.forEach { if (it.packageName?.toString() != service.packageName) q.add(it) }
        var guard = 0
        while (q.isNotEmpty() && guard++ < 600) {
            val n = q.removeFirst()
            val t = (n.text?.toString() ?: n.contentDescription?.toString()).orEmpty().trim()
            if (t.isNotBlank() && t.length <= 60) out.add(t to n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.add(it) }
        }
        return out
    }

    private fun clickNode(n: android.view.accessibility.AccessibilityNodeInfo): Boolean {
        var c: android.view.accessibility.AccessibilityNodeInfo? = n; var d = 0
        while (c != null && d < 5) { if (c.isClickable) return c.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK); c = c.parent; d++ }
        return false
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
        // ۲.۳۲.۱۱ §20 (همان قانون تماس، تأیید صاحب پروژه): گیرنده‌ی قطعی + متن + صدای ≥ مرز حساس ⇒ بی سؤال؛ متن روی صفحه نشان داده می‌شود
        // ۲.۳۲.۱۲ §28: همان یک نقطه‌ی تصمیم برای همه‌ی ابزارها (ConfirmPolicy)
        val direct = ConfirmPolicy.decide(ConfirmPolicy.In(SafetyGuard.Risk.SEND_MESSAGE,
            targetCertain = lastMatch == CallConfirm.Match.EXACT || lastMatch == CallConfirm.Match.PICKED, voiceOk = service.security.voiceOkFor("send_message"))) == ConfirmPolicy.D.RUN
        AudioDiag.log("message", "stage=plan ${if (direct) "SEND_NOW" else "CONFIRM"} (match=${lastMatch.name.lowercase()})")
        if (direct) service.notifyStep("پیام به ${num.name}: «${text.take(140)}»")
        else if (!confirm(SafetyGuard.Risk.SEND_MESSAGE, ConfirmScope.draftTarget(text), "پیام به $label:\n«$text»", "پیامِ «${text.take(80)}» رو بَرایِ ${num.name} بِفرِستَم؟")) return ActionExecutor.REJECTED
        // پیام در اپ آماده می‌شود؛ تپ «ارسال» با همین متن در همین اپ دیگر تأیید دوباره نمی‌خواهد
        approveFollowUp(target, text)
        try { service.startActivity(intent) } catch (e: Exception) { return "خطا: ${e.message}" }
        service.waitForUiIdle(400, 3000, needEvent = true)
        return "پیام در ${service.apps.label(target)} برای $label آماده شد (هنوز فرستاده نشده). حالا دکمه‌ی ارسال را با risk=send_message تپ کن؛ " +
            "تأیید کاربر همین الان گرفته شده و دوباره پرسیده نمی‌شود. بعد در صفحه ببین پیام در گفت‌وگو آمده باشد و finish را با evidence=متن پیام بزن."
    }

    /**
     * smart_call (شاخه‌ی تماس هوشمند): ولورا خودش با طرف مقابل حرف می‌زند (ir.dastyar.agent.calls.SmartCall).
     * اگر ممکن نیست (helper خاموش، اندروید قدیمی، گوشی پشتیبانی نمی‌کند، Wi-Fi Calling)، صادقانه می‌گوید چرا و با تأیید کاربر تماس عادی می‌گیرد.
     */
    suspend fun smartCall(who: String, goal: String, choice: Int, confirm: suspend (SafetyGuard.Risk, String, String, String) -> Boolean, guard: CallGuard? = null,
                          interactive: Boolean = true, labelOverride: String? = null, account: android.telecom.PhoneAccountHandle? = null,
                          simRef: SimChoice.Ref? = null): String {
        if (goal.isBlank()) return "خطا: goal خالی است؛ بپرس از طرف مقابل دقیقاً چه بپرسم/بگویم، یا اگر فقط تماس می‌خواهد place_call بزن."
        val (num0, msg) = resolve(who, choice)
        if (num0 == null) return msg ?: "خطا"
        val num = if (labelOverride != null) num0.copy(name = labelOverride) else num0
        val label = labelOverride ?: if (num.type.isNotBlank()) "${num.name}، ${num.type}" else num.number
        val intl = PhoneUtil.international(num.number)
        val (ready, why) = kotlinx.coroutines.withContext(Dispatchers.IO) { ir.dastyar.agent.calls.SmartCall.preflight(service) }
        val always: suspend (SafetyGuard.Risk, String, String, String) -> Boolean = { _, _, _, _ -> true }
        if (ready == null) {
            // همیشه پرسیده می‌شود (کلید جدا، هرگز از قبل تأییدشده نیست): بی‌صدا به تماس عادی نمی‌رود
            if (!confirm(SafetyGuard.Risk.CALL, SmartCallText.FALLBACK_TARGET + intl, "تماس هوشمند الان در دسترس نیست: $why\nبه $label تماس عادی بگیرم؟ (صحبت با خودتان)",
                    SmartCallText.offerSpeech(why.orEmpty()))) return ActionExecutor.REJECTED
            // همان یک تأیید بالا: تماس عادی دیگر پرسیده نمی‌شود
            val r = placeCall(num.number, 0, always, guard, interactive, labelOverride ?: num.name, account, simRef)
            return "SMART_CALL_UNAVAILABLE: $why. به‌جایش تماس عادی: $r\nبه کاربر صادقانه بگو ولورا این بار نمی‌تواند خودش حرف بزند (دلیل بالا) و خودش باید صحبت کند. هرگز نگو ولورا دارد حرف می‌زند. place_call را دوباره نزن؛ تماس گرفته شده."
        }
        // ۲.۳۲.۱۲ §28: مخاطب قطعی + هدف گفته‌شده‌ی خود کاربر + صدای کافی ⇒ بی «زنگ بزنم و بپرسم؟»
        val smartPlan = if (!interactive) ConfirmPolicy.D.ASK_ONE else ConfirmPolicy.decide(ConfirmPolicy.In(SafetyGuard.Risk.CALL,
            targetCertain = lastMatch == CallConfirm.Match.EXACT || lastMatch == CallConfirm.Match.PICKED, voiceOk = service.security.voiceOkFor("smart_call")))
        AudioDiag.log("call", "stage=plan smart ${smartPlan.name} (match=${lastMatch.name.lowercase()})")
        if (smartPlan == ConfirmPolicy.D.ASK_ONE && !confirm(SafetyGuard.Risk.CALL, "smartcall:$intl|" + goal.take(80), "ولورا به $label زنگ بزند و خودش بگوید/بپرسد:\n«${goal.take(140)}»\n(اول تماس می‌گوید دستیار هوش مصنوعی است؛ صدا ضبط نمی‌شود)",
                "بِه ${num.name} زَنگ بِزَنَم و خودَم بِپُرسَم؟")) { ready.client.close(); return ActionExecutor.REJECTED }
        val r = ir.dastyar.agent.calls.SmartCall.start(service, ready, num.name, goal) { placeCall(num.number, 0, always, guard, interactive, labelOverride ?: num.name, account, simRef) }
        if (!r.startsWith(FinishGate.VERIFIED)) return r
        return "${FinishGate.VERIFIED} تماس هوشمند با $label فرستاده شد؛ ولورا بعد از جواب دادن طرف مقابل خودش را دستیار هوش مصنوعی معرفی می‌کند و حرف می‌زند. " +
            "صفحه‌ی تماس هوشمند رونویسی زنده و دکمه‌های «خودم ادامه می‌دم» و «قطع تماس» را دارد؛ نتیجه بعد از تماس در گفت‌وگو می‌آید. " +
            "به کاربر فقط بگو «دارم زنگ می‌زنم و خودم می‌پرسم؛ نتیجه رو بعد از تماس می‌گم». نگو جواب داد یا نتیجه را حدس نزن."
    }
}
