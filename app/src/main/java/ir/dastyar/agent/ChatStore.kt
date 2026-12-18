package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(val role: String, val text: String, val time: Long = System.currentTimeMillis())

/** تاریخچه‌ی گفت‌وگو (رمزگذاری‌شده، حداکثر ۸۰ پیام). */
class ChatStore(private val prefs: Prefs) {
    private val items = mutableListOf<ChatMessage>()
    private val listeners = mutableSetOf<() -> Unit>()

    init {
        try {
            val arr = JSONArray(prefs.chatJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(ChatMessage(o.getString("r"), o.getString("t"), o.optLong("ts")))
            }
        } catch (_: Exception) {}
    }

    val messages: List<ChatMessage> get() = items.toList()

    @Synchronized
    fun add(role: String, text: String) {
        if (text.isBlank()) return
        items.add(ChatMessage(role, text.trim()))
        while (items.size > 80) items.removeAt(0)
        save()
        listeners.toList().forEach { it() }
    }

    fun clear() { items.clear(); save(); listeners.toList().forEach { it() } }

    private fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("r", it.role).put("t", it.text).put("ts", it.time)) }
        prefs.chatJson = arr.toString()
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    /** چند پیام آخر به‌عنوان زمینه برای مدل */
    /** فقط گفت‌وگوی همین چند دقیقه‌ی اخیر (بدون پیام فعلی)؛ کارهای قدیمی نباید دوباره انجام شوند. */
    fun contextText(n: Int = 4, withinMs: Long = 3 * 60_000): String {
        val now = System.currentTimeMillis()
        val recent = items.dropLast(1).filter { now - it.time < withinMs }.takeLast(n)
        return recent.joinToString("\n") { (if (it.role == "user") "کاربر: " else "دستیار: ") + it.text.take(200) }
    }
}
