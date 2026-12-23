package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject

/** [shown] 2.32.39 §128: what the screen shows instead of [text] (the user's live words for an AI-corrected transcript); null = [text] */
data class ChatMessage(val role: String, val text: String, val time: Long = System.currentTimeMillis(), val shown: String? = null)

/** تاریخچه‌ی گفت‌وگو (رمزگذاری‌شده، حداکثر [ChatArchive.MAX_MSGS] پیام). */
class ChatStore(private val prefs: Prefs) {
    private val items = mutableListOf<ChatMessage>()
    private val listeners = mutableSetOf<() -> Unit>()

    init {
        try {
            val arr = JSONArray(prefs.chatJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(ChatMessage(o.getString("r"), o.getString("t"), o.optLong("ts"), o.optString("s", "").ifBlank { null }))
            }
        } catch (_: Exception) {}
    }

    val messages: List<ChatMessage> get() = items.toList()

    /** 2.32.39 §128: the messages as the screen shows them ([ChatMessage.shown] in place of the text); the model keeps reading [messages] */
    val display: List<ChatMessage> get() = items.map { m -> m.shown?.let { m.copy(text = it) } ?: m }

    @Synchronized
    fun add(role: String, raw: String, shown: String? = null) {
        // ۲.۳۰.۱: پیام ولورا هرگز توضیح صحنه/لحن («(با خنده)»، «با لحن گرم … گفته شود») نشان نمی‌دهد، از هر مسیری که آمده باشد
        val text = if (role == "assistant") SafeSpeechText.strip(raw) else raw
        if (text.isBlank()) return
        items.add(ChatMessage(role, text.trim(), shown = shown?.trim()?.takeIf { it.isNotBlank() && role == "user" }))
        while (items.size > ChatArchive.MAX_MSGS) items.removeAt(0)  // ۲.۳۲.۱۶ §89: همان سقف بایگانی
        save()
        listeners.toList().forEach { it() }
    }

    fun clear() { items.clear(); prefs.chatCurrentMeta = ""; save(); listeners.toList().forEach { it() } }

    /**
     * ۲.۳۲.۱۴ §56: «گفت‌وگوی جدید» = رشته‌ی دیدنی تازه؛ پیام‌های همین رشته بایگانی می‌شوند (ChatArchive، محدود) و ولورا بعداً می‌تواند
     * با اشاره‌ی کاربر به گذشته («یادته…») آن‌ها را بخواند. هیچ صدایی ذخیره نمی‌شود (فقط متن).
     */
    @Synchronized
    fun newThread() {
        val (id, title) = currentMeta()
        prefs.chatArchiveJson = encodeArchive(ChatArchive.archive(archived(), currentMsgs(), System.currentTimeMillis(), id, title))
        prefs.chatCurrentMeta = ""
        clear()
    }

    private fun currentMsgs() = items.map { ChatArchive.Msg(it.role, it.text, it.time) }

    /** ۲.۳۲.۱۶ §85: شناسه/نام گفت‌وگوی جاری (۰/خالی = گفت‌وگوی تازه، شناسه از اولین پیام) */
    fun currentMeta(): Pair<Long, String> = prefs.chatCurrentMeta.let { m -> (m.substringBefore('|').toLongOrNull() ?: 0L) to m.substringAfter('|', "") }

    /** ۲.۳۲.۱۶ §85: فهرست گفت‌وگوهای قبلی برای کشو (تازه‌ترین اول) */
    fun history(): List<ChatThreads.Row> = ChatThreads.list(archived())

    /** ۲.۳۲.۱۶ §88: گفت‌وگوی جاری از تاریخچه باز شده (نه «گفت‌وگوی جدید») ⇒ زمینه‌ی مدل از خود همین گفت‌وگو، بی مرز سنی */
    fun reopened(): Boolean = currentMeta().first > 0L

    /** ۲.۳۲.۱۶ §85: باز کردن گفت‌وگوی قبلی برای خواندن و ادامه؛ گفت‌وگوی جاری بایگانی می‌شود */
    @Synchronized
    fun openThread(id: Long): Boolean {
        val (cid, ctitle) = currentMeta()
        val o = ChatThreads.open(archived(), currentMsgs(), cid, ctitle, id, System.currentTimeMillis()) ?: return false
        prefs.chatArchiveJson = encodeArchive(o.archive)
        prefs.chatCurrentMeta = "${o.currentId}|${o.currentTitle}"
        items.clear(); o.current.forEach { items.add(ChatMessage(it.role, it.text, it.time)) }
        save(); listeners.toList().forEach { it() }
        return true
    }

    @Synchronized fun renameThread(id: Long, title: String) { prefs.chatArchiveJson = encodeArchive(ChatThreads.rename(archived(), id, title)) }
    @Synchronized fun deleteThread(id: Long) { prefs.chatArchiveJson = encodeArchive(ChatThreads.delete(archived(), id)) }

    /** ۲.۳۲.۱۶ §86: جست‌وجو در همه‌ی گفت‌وگوها (جاری + بایگانی)؛ شناسه‌ی گفت‌وگوی جاری = [CURRENT_ID] */
    fun search(q: String): List<FaSearch.Hit> {
        val cur = currentMsgs()
        val all = archived() + if (cur.isEmpty()) emptyList() else listOf(ChatArchive.Thread(System.currentTimeMillis(), cur, CURRENT_ID, currentMeta().second))
        return FaSearch.search(q, all)
    }

    fun recentSearches(): List<String> = RecentSearches.decode(prefs.chatRecentSearches)
    fun rememberSearch(q: String) { prefs.chatRecentSearches = RecentSearches.encode(RecentSearches.add(recentSearches(), q)) }
    fun clearRecentSearches() { prefs.chatRecentSearches = "[]" }

    fun archived(): List<ChatArchive.Thread> = try {
        val arr = JSONArray(prefs.chatArchiveJson)
        val seen = HashSet<Long>()
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i); val ms = o.getJSONArray("m")
            val t = ChatArchive.Thread(o.optLong("e"), (0 until ms.length()).map { j -> ms.getJSONObject(j).let { m -> ChatArchive.Msg(m.getString("r"), m.getString("t"), m.optLong("ts")) } })
            val id0 = o.optLong("id", 0L).takeIf { it > 0L } ?: t.id
            var id = id0; while (!seen.add(id)) id++
            t.copy(id = id, title = o.optString("ti", ""))
        }
    } catch (_: Exception) { emptyList() }

    private fun encodeArchive(ts: List<ChatArchive.Thread>): String = JSONArray().also { a ->
        ts.forEach { t -> a.put(JSONObject().put("e", t.endedAt).put("id", t.id).put("ti", t.title).put("m", JSONArray().also { m -> t.msgs.forEach { x -> m.put(JSONObject().put("r", x.role).put("t", x.text).put("ts", x.time)) } })) }
    }.toString()

    companion object { const val CURRENT_ID = -1L }

    private fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("r", it.role).put("t", it.text).put("ts", it.time).apply { it.shown?.let { s -> put("s", s) } }) }
        prefs.chatJson = arr.toString()
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** چند پیام آخر به‌عنوان زمینه برای مدل */
    /** فقط گفت‌وگوی همین چند دقیقه‌ی اخیر (بدون پیام فعلی)؛ کارهای قدیمی نباید دوباره انجام شوند. */
    fun contextText(n: Int = 4, withinMs: Long = 3 * 60_000): String {
        val now = System.currentTimeMillis()
        val recent = items.dropLast(1).filter { now - it.time < withinMs }.takeLast(n)
        return recent.joinToString("\n") { (if (it.role == "user") "کاربر: " else "ولورا: ") + it.text.take(200) }
    }
}

/**
 * hark-fixes: وقتی «حافظه‌ی ولورا» خاموش است، هر درخواست بی هیچ تاریخچه‌ای به Gemini می‌رفت (recentTurns فقط با حافظه‌ی روشن)
 * و دنباله‌ها («با سیم‌کارت دو تماس بگیر»، «اون یکی»، «ساعت هشت باشه») فهمیده نمی‌شد. گفت‌وگوی همین جلسه (ChatStore، همان چیزی که
 * کاربر روی صفحه می‌بیند) به‌صورت چند نوبت تازه‌ی user/model فرستاده می‌شود؛ چیزی در حافظه‌ی بلندمدت ذخیره نمی‌شود (منطق خالص، با تست).
 */
object ChatHistory {
    const val MAX_AGE_MS = 20 * 60_000L
    const val MAX_PAIRS = 4

    /** جفت‌های (کاربر، دستیار) تازه، بی خودِ درخواست فعلی (آخرین پیام کاربر) */
    fun pairs(msgs: List<ChatMessage>, now: Long, request: String, maxPairs: Int = MAX_PAIRS, maxAgeMs: Long = MAX_AGE_MS): List<Pair<String, String>> {
        var list = msgs.filter { now - it.time in 0..maxAgeMs }
        // پیام آخر همین درخواست است (AgentService پیش از اجرا اضافه‌اش می‌کند)
        if (list.isNotEmpty() && list.last().role == "user" && list.last().text.trim() == request.trim()) list = list.dropLast(1)
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i < list.size) {
            val m = list[i]
            if (m.role == "user") {
                // چند پیام پشت‌سرهم دستیار یک جواب‌اند
                val replies = ArrayList<String>()
                var k = i + 1
                while (k < list.size && list[k].role != "user") { replies.add(list[k].text); k++ }
                if (replies.isNotEmpty()) out.add(m.text.take(600) to replies.joinToString("\n").take(400))
                i = k
            } else i++
        }
        return out.takeLast(maxPairs)
    }
}
