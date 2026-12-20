package ir.dastyar.agent

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * سهمیه و در دسترس بودن مدل‌ها (منطق خالص، با تست).
 * سهمیه‌ی رایگان روزانه نیمه‌شب به وقت اقیانوس آرام (America/Los_Angeles) نو می‌شود؛ مدلی که 429 روزانه، خطای 5xx یا بی‌پاسخی
 * (بیش از [TIMEOUT_S] ثانیه) داد تا آن موقع کنار می‌رود.
 * مدل‌های Live (صدا) جدا هستند و این‌جا نمی‌آیند.
 */
object ModelQuota {

    const val K_EXHAUSTED = "quota_exhausted"
    /**
     * سقف انتظار هر درخواست مدل. ۲.۲۵.۳: ۲۰ → ۱۲ ثانیه: لاگ ۲.۲۵.۲ (۱۴:۵۱:۳۰، ۱۵:۰۲:۴۸) مدل کار دو بار ۲۰ ثانیه بی‌جواب ماند و
     * قدم اول ۲۲ ثانیه شد (wake→first audio 24580ms)؛ مدل پشتیبان همان قدم را در ۱٫۵–۵ ثانیه جواب می‌داد.
     */
    const val TIMEOUT_S = 12L
    const val K_USAGE = "quota_usage"
    const val TODAY_TEXT = "سهمیه‌ی رایگان امروز Gemini تموم شد؛ فردا دوباره در خدمتم."
    const val TODAY_SPEECH = "سَهمیه‌یِ رایگانِ اِمروز تَموم شُد؛ فَردا دوبارِه دَر خِدمَتَم."

    private val PT: ZoneId = ZoneId.of("America/Los_Angeles")

    fun chain(primary: String, fallbacks: List<String>): List<String> = (listOf(primary.trim()) + fallbacks).filter { it.isNotBlank() }.distinct()

    /** زنجیره‌ی کار: مدل انتخابی ← 3.5-flash-lite ← 3.1-flash-lite */
    fun taskChain(primary: String) = chain(primary, Prefs.TASK_FALLBACKS)
    /** زنجیره‌ی سریع: مدل انتخابی ← 3.1-flash-lite ← flash-lite-latest */
    fun quickChain(primary: String) = chain(primary, Prefs.QUICK_FALLBACKS)

    fun pacificDay(nowMs: Long): String = Instant.ofEpochMilli(nowMs).atZone(PT).toLocalDate().toString()

    /** سقف دقیقه‌ای (با کمی صبر رفع می‌شود)، نه روزانه */
    fun isPerMinute(body: String): Boolean = body.contains("PerMinute", ignoreCase = true) && !body.contains("PerDay", ignoreCase = true)

    fun isQuotaError(code: Int, body: String): Boolean = code == 429 || (code in 400..499 && body.contains("RESOURCE_EXHAUSTED"))

    /** مدل‌هایی که امروز (PT) تمام شده‌اند */
    fun exhausted(json: String?, today: String): Set<String> = try {
        val o = JSONObject(json ?: "{}")
        o.keys().asSequence().filter { o.optString(it) == today }.toSet()
    } catch (_: Exception) { emptySet() }

    /** ثبت تمام شدن؛ روزهای قبل پاک می‌شوند */
    fun markExhausted(json: String?, model: String, today: String): String {
        val old = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        val o = JSONObject()
        old.keys().forEach { k -> if (old.optString(k) == today) o.put(k, today) }
        return o.put(model, today).toString()
    }

    fun available(chain: List<String>, exhausted: Set<String>): List<String> = chain.filter { it !in exhausted }

    // ───── کنار گذاشتن کوتاه (نه تا نیمه‌شب) برای خطای گذرا
    // قبلاً یک بی‌پاسخی ۲۰ ثانیه‌ای یا یک 503 مدل اصلی کار (gemini-4-helium) را تا نیمه‌شب PT کنار می‌گذاشت و همه‌ی کارها روی مدل lite می‌رفت.
    const val K_COOLDOWN = "quota_cooldown"
    const val COOLDOWN_TIMEOUT_MS = 10 * 60_000L
    const val COOLDOWN_5XX_MS = 5 * 60_000L
    const val COOLDOWN_QUOTA_MS = 3 * 60_000L

    fun isPerDay(body: String): Boolean = body.contains("PerDay", ignoreCase = true) || body.contains("per day", ignoreCase = true) ||
        body.contains("daily", ignoreCase = true)

    // ───── ۲.۲۴: یادداشت روزانه‌ی «سهمیه تمام شد»
    // 429ای که نشانه‌ی «روزانه» نداشت فقط ۳ دقیقه کنار می‌رفت و مدل تمام‌شده (مثلاً gemini-4-helium) هر چند دقیقه دوباره امتحان
    // می‌شد (هر بار یک درخواست هدر و چند صد میلی‌ثانیه تأخیر). حالا دومین 429ِ غیردقیقه‌ای همان مدل در همان روز PT یعنی
    // «تمام شده تا نیمه‌شب PT».
    const val K_QUOTA_HITS = "quota_hits"
    const val DAY_AFTER_HITS = 2

    /** ثبت یک 429 غیردقیقه‌ای برای [model] در [today]؛ (json تازه، تعداد امروز) */
    fun noteQuotaHit(json: String?, model: String, today: String): Pair<String, Int> {
        val old = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        val hits = if (old.optString("day") == today) old.optJSONObject("hits") ?: JSONObject() else JSONObject()
        val n = hits.optInt(model, 0) + 1
        hits.put(model, n)
        return JSONObject().put("day", today).put("hits", hits).toString() to n
    }

    /** با این تعداد 429 امروز، مدل تا نیمه‌شب PT کنار برود؟ */
    fun exhaustedAfterHits(hitsToday: Int): Boolean = hitsToday >= DAY_AFTER_HITS

    // ───── پاک کردن کنارگذاشته‌ها با به‌روزرسانی برنامه
    // کنارگذاشته‌های ذخیره‌شده با منطق نسخه‌های قبل (مثلاً «تا نیمه‌شب» برای بی‌پاسخی) بعد از نصب نسخه‌ی تازه معتبر نیستند.
    const val K_APP_VERSION = "quota_app_version"

    fun upgraded(storedVersion: String?, currentVersion: Int): Boolean = storedVersion != currentVersion.toString()

    /** @return true اگر کنارگذاشته‌ها پاک شدند */
    fun resetOnUpgrade(kv: MemKV, currentVersion: Int): Boolean {
        if (!upgraded(kv.get(K_APP_VERSION), currentVersion)) return false
        kv.put(K_EXHAUSTED, "{}"); kv.put(K_COOLDOWN, "{}"); kv.put(K_QUOTA_HITS, "{}"); kv.put(K_APP_VERSION, currentVersion.toString())
        return true
    }

    /** چرا مدل کنار گذاشته می‌شود و تا کی. null یعنی کنار نمی‌رود (مثلاً خطای تنظیمات/درخواست). */
    enum class Skip { DAY, COOLDOWN }
    fun skipFor(code: Int, body: String, timeout: Boolean): Pair<Skip, Long>? = when {
        timeout -> Skip.COOLDOWN to COOLDOWN_TIMEOUT_MS
        // فقط سقف روزانه‌ی صریح تا نیمه‌شب؛ 429 بی‌نشانه چند دقیقه
        isQuotaError(code, body) && isPerDay(body) -> Skip.DAY to 0L
        isQuotaError(code, body) && !isPerMinute(body) -> Skip.COOLDOWN to COOLDOWN_QUOTA_MS
        code == 404 -> Skip.DAY to 0L
        code >= 500 -> Skip.COOLDOWN to COOLDOWN_5XX_MS
        else -> null
    }

    /** مدل‌هایی که الان در دوره‌ی کنار گذاشتن کوتاه‌اند */
    fun cooling(json: String?, nowMs: Long): Set<String> = try {
        val o = JSONObject(json ?: "{}")
        o.keys().asSequence().filter { o.optLong(it) > nowMs }.toSet()
    } catch (_: Exception) { emptySet() }

    /** ثبت کنار گذاشتن کوتاه تا [untilMs]؛ موارد منقضی پاک می‌شوند */
    fun markCooldown(json: String?, model: String, untilMs: Long, nowMs: Long): String {
        val old = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        val o = JSONObject()
        old.keys().forEach { k -> if (old.optLong(k) > nowMs) o.put(k, old.optLong(k)) }
        return o.put(model, untilMs).toString()
    }

    fun clearCooldown(json: String?, model: String): String {
        val o = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        o.remove(model); return o.toString()
    }

    // ───── ۲.۳۰.۲ (بازبینی): 429 دقیقه‌ای و زنجیره‌ی پشتیبان
    // گوشی کاربر (SM-A266B): gemini-3.5-flash-lite مدام 429 می‌داد. 429 دقیقه‌ای قبلاً هیچ اثری نداشت (مدل هر بار دوباره امتحان
    // می‌شد، با ۲٫۵ ثانیه صبر روی همان مدل و یک درخواست موازی دیگر به همان مدل)، و وقتی همه 429 دقیقه‌ای می‌دادند
    // کاربر «سهمیه‌ی امروز تموم شد؛ فردا» می‌شنید که درست نبود.
    const val COOLDOWN_MINUTE_DEFAULT_MS = 30_000L
    const val COOLDOWN_MINUTE_MIN_MS = 5_000L
    const val COOLDOWN_MINUTE_MAX_MS = 60_000L
    /** متن خطای سقف دقیقه‌ای (TurnFallback آن را «فعلاً تموم شده؛ کمی بعد» می‌گوید، نه «فردا») */
    const val MINUTE_TEXT = "سهمیه‌ی دقیقه‌ای Gemini (429) پر شده؛ چند ثانیه بعد دوباره بگو."

    /** مدت کنار گذاشتن مدل بعد از 429 دقیقه‌ای: retryDelay خود سرور («"retryDelay": "37s"») در بازه‌ی ۵ تا ۶۰ ثانیه، وگرنه ۳۰ ثانیه. */
    fun minuteCooldownMs(body: String): Long {
        val m = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"").find(body) ?: return COOLDOWN_MINUTE_DEFAULT_MS
        val ms = ((m.groupValues[1].toDoubleOrNull() ?: return COOLDOWN_MINUTE_DEFAULT_MS) * 1000).toLong()
        return ms.coerceIn(COOLDOWN_MINUTE_MIN_MS, COOLDOWN_MINUTE_MAX_MS)
    }

    /**
     * مدل‌هایی که این درخواست امتحان می‌کند: بدون تمام‌شده‌های امروز و بدون کنارگذاشته‌های کوتاه؛ ولی اگر همه فقط «کوتاه» کنار رفته‌اند
     * (سقف دقیقه‌ای، 5xx، بی‌پاسخی) باز هم امتحان می‌شوند — کنار گذاشتن کوتاه فقط ترتیب را عوض می‌کند و کاربر هرگز بی هیچ تلاشی
     * جواب «تموم شد» نمی‌گیرد. خنک‌شده‌ها آخر صف می‌آیند.
     */
    fun usable(chain: List<String>, dayExhausted: Set<String>, cooling: Set<String>): List<String> {
        val notDay = chain.filter { it !in dayExhausted }
        val fresh = notDay.filter { it !in cooling }
        return fresh + notDay.filter { it in cooling }
    }

    /**
     * چرا هیچ مدلی جواب نداد: «سهمیه‌ی امروز تموم شد؛ فردا» فقط وقتی همه‌ی مدل‌های زنجیره واقعاً سقف روزانه دارند؛
     * اگر دست‌کم یکی فقط 429 (دقیقه‌ای/بی‌نشانه) داد ⇒ MINUTE («کمی بعد»)؛ وگرنه BUSY.
     */
    enum class AllOut { DAY, MINUTE, BUSY }
    fun allOut(chain: List<String>, dayExhausted: Set<String>, anyQuota: Boolean): AllOut = when {
        chain.isNotEmpty() && chain.all { it in dayExhausted } -> AllOut.DAY
        anyQuota -> AllOut.MINUTE
        else -> AllOut.BUSY
    }

    /** شمارش فراخوانی‌های امروز به تفکیک مدل */
    fun addUsage(json: String?, today: String, model: String): String {
        val old = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        val day = if (old.optString("day") == today) old.optJSONObject("calls") ?: JSONObject() else JSONObject()
        day.put(model, day.optInt(model, 0) + 1)
        return JSONObject().put("day", today).put("calls", day).toString()
    }

    fun usageLine(json: String?, today: String): String {
        val o = try { JSONObject(json ?: "{}") } catch (_: Exception) { JSONObject() }
        val c = if (o.optString("day") == today) o.optJSONObject("calls") else null
        if (c == null || c.length() == 0) return "calls today (PT $today): 0"
        val parts = c.keys().asSequence().sorted().map { "$it=${c.optInt(it)}" }.toList()
        return "calls today (PT $today): " + parts.joinToString(", ") + " (total ${parts.sumOf { it.substringAfter('=').toInt() }})"
    }
}
