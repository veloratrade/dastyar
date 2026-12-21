package ir.dastyar.agent

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * ۲.۳۲.۱۶ §85–§86: «گفت‌وگوهای قبلی» از منوی ≡ — فهرست مثل ChatGPT (تازه‌ترین اول، عنوان خودکار، تاریخ؛ لمس = باز کردن و ادامه؛
 * لمس طولانی = تغییر نام / حذف با یک تأیید) و جست‌وجو مثل تلگرام (آیکون ذره‌بین → نوار کامل با برگشت و ×، نتیجه‌ی فوری،
 * «گفت‌وگوها» بعد «پیام‌ها» با فرستنده، تاریخ و واژه‌های پررنگ؛ جست‌وجوهای اخیر). همان رنگ‌های تیره/طلایی کشو.
 */
class ChatHistoryActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_ID = "thread_id"
        const val EXTRA_MSG = "msg_index"
        const val EXTRA_QUERY = "query"
        private val BG = Color.rgb(10, 9, 7)
        private val CARD = Color.rgb(22, 20, 16)
        private val GOLD = Color.rgb(243, 202, 93)
        private val CREAM = Color.rgb(240, 230, 210)
        private val SUB = Color.rgb(160, 150, 130)
    }

    private val store get() = DastyarApp.app.chat
    private lateinit var body: LinearLayout
    private lateinit var header: FrameLayout
    private lateinit var titleBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var input: EditText
    private var searching = false

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private fun text(s: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = if (bold) VeloraType.bold(this@ChatHistoryActivity) else VeloraType.medium(this@ChatHistoryActivity)
        textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.START
    }

    private fun iconButton(label: String, desc: String, onClick: () -> Unit) = text(label, 20f, GOLD, true).apply {
        contentDescription = desc; gravity = Gravity.CENTER; setPadding(dp(14f), dp(8f), dp(14f), dp(8f)); setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        header = FrameLayout(this).apply { setPadding(dp(8f), dp(28f), dp(8f), dp(8f)) }
        titleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(iconButton("→", "برگشت") { finish() })
            addView(text("گفت‌وگوهای قبلی", 18f, CREAM, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconButton("⌕", "جست‌وجو در گفت‌وگوها") { openSearch() })
        }
        input = EditText(this).apply {
            hint = "جست‌وجو"; setHintTextColor(SUB); setTextColor(CREAM); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = VeloraType.medium(this@ChatHistoryActivity); background = null; isSingleLine = true; textDirection = View.TEXT_DIRECTION_RTL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (searching) render() }
            })
            setOnEditorActionListener { _, _, _ -> store.rememberSearch(text.toString()); true }
        }
        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(18f).toFloat(); setStroke(dp(1f), Color.argb(120, 243, 202, 93)) }
            addView(iconButton("→", "بستن جست‌وجو") { closeSearch() })
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconButton("×", "پاک کردن") { input.setText("") })
        }
        header.addView(titleBar); header.addView(searchBar)
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14f), dp(4f), dp(14f), dp(24f)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (searching) closeSearch() else super.onBackPressed() }

    private fun openSearch() {
        searching = true; titleBar.visibility = View.GONE; searchBar.visibility = View.VISIBLE
        input.requestFocus(); getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
        render()
    }

    private fun closeSearch() {
        searching = false; input.setText(""); searchBar.visibility = View.GONE; titleBar.visibility = View.VISIBLE
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
        render()
    }

    private fun section(t: String) = text(t, 13f, GOLD, true).apply { setPadding(dp(6f), dp(16f), dp(6f), dp(6f)) }

    private fun card(vararg lines: View, onClick: () -> Unit, onLong: (() -> Unit)? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16f).toFloat() }
        lines.forEach { addView(it) }
        isClickable = true; setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) }
    }

    private fun highlighted(s: FaSearch.Snippet): CharSequence = SpannableString(s.text).apply {
        s.highlights.forEach { r ->
            val a = r.first.coerceIn(0, length); val b = (r.last + 1).coerceIn(a, length)
            setSpan(ForegroundColorSpan(GOLD), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(BackgroundColorSpan(Color.argb(50, 243, 202, 93)), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun render() {
        body.removeAllViews()
        val now = System.currentTimeMillis()
        if (!searching) {
            val rows = store.history()
            if (rows.isEmpty()) { body.addView(text("هنوز گفت‌وگوی قبلی‌ای نیست.\nبا «گفت‌وگوی جدید» گفت‌وگوی فعلی این‌جا می‌ماند.", 14f, SUB).apply { setPadding(dp(6f), dp(24f), dp(6f), 0) }); return }
            rows.forEach { r ->
                body.addView(card(text(r.title, 15.5f, CREAM, true), text(ChatHistory.dateLabel(r.endedAt, now) + " · " + FaDigits.toFa(r.count) + " پیام", 12.5f, SUB),
                    onClick = { open(r.id, -1, "") }, onLong = { actions(r) }))
            }
            return
        }
        val q = input.text.toString()
        if (FaSearch.key(q).isEmpty()) {
            val recent = store.recentSearches()
            if (recent.isEmpty()) return
            body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(section("جست‌وجوهای اخیر"), LinearLayout.LayoutParams(0, -2, 1f))
                addView(text("پاک کردن", 13f, SUB).apply { setPadding(dp(8f), dp(16f), dp(8f), dp(6f)); setOnClickListener { store.clearRecentSearches(); render() } })
            })
            recent.forEach { s -> body.addView(card(text(s, 15f, CREAM), onClick = { input.setText(s); input.setSelection(s.length) })) }
            return
        }
        val hits = store.search(q)
        if (hits.isEmpty()) { body.addView(text("چیزی پیدا نشد.", 14f, SUB).apply { setPadding(dp(6f), dp(24f), dp(6f), 0) }); return }
        val chats = hits.filter { it.kind == FaSearch.Kind.CHAT }
        val msgs = hits.filter { it.kind == FaSearch.Kind.MESSAGE }
        if (chats.isNotEmpty()) {
            body.addView(section("گفت‌وگوها"))
            chats.forEach { h -> body.addView(card(text(highlighted(h.snippet), 15.5f, CREAM, true), text(ChatHistory.dateLabel(h.time, now), 12.5f, SUB),
                onClick = { store.rememberSearch(q); open(h.threadId, -1, "") })) }
        }
        if (msgs.isNotEmpty()) {
            body.addView(section("پیام‌ها"))
            msgs.forEach { h ->
                val who = if (h.role == "user") "شما" else "ولورا"
                body.addView(card(text("$who · ${h.title}", 13f, GOLD), text(highlighted(h.snippet), 14.5f, CREAM), text(ChatHistory.dateLabel(h.time, now), 12f, SUB),
                    onClick = { store.rememberSearch(q); open(h.threadId, h.msgIndex, q) }))
            }
        }
    }

    private fun open(id: Long, msgIndex: Int, q: String) {
        val ok = id == ChatStore.CURRENT_ID || store.openThread(id)
        if (!ok) { render(); return }
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_ID, id).putExtra(EXTRA_MSG, msgIndex).putExtra(EXTRA_QUERY, q))
        finish()
    }

    private fun actions(r: ChatHistory.Row) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(r.title)
            .setItems(arrayOf("تغییر نام", "حذف")) { _, which -> if (which == 0) rename(r) else confirmDelete(r) }
            .show()
    }

    private fun rename(r: ChatHistory.Row) {
        val e = EditText(this).apply { setText(r.title); setSelection(text.length); isSingleLine = true }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("تغییر نام").setView(FrameLayout(this).apply { setPadding(dp(20f), dp(8f), dp(20f), 0); addView(e) })
            .setPositiveButton("ذخیره") { _, _ -> store.renameThread(r.id, e.text.toString()); render() }
            .setNegativeButton("نه", null).show()
    }

    private fun confirmDelete(r: ChatHistory.Row) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("حذف گفت‌وگو")
            .setMessage("«${r.title}» حذف شود؟ حافظه‌ی ولورا پاک نمی‌شود.")
            .setPositiveButton("حذف") { _, _ -> store.deleteThread(r.id); render() }
            .setNegativeButton("نه", null).show()
    }
}
