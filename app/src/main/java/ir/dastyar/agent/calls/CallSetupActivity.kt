package ir.dastyar.agent.calls

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import ir.dastyar.agent.R
import ir.dastyar.agent.UiKit
import kotlinx.coroutines.launch

/** تنظیمات «تماس هوشمند»: جفت کردن یک‌باره، روشن کردن بعد از هر ری‌استارت، وضعیت و راهنمای فارسی. */
class CallSetupActivity : AppCompatActivity() {
    private lateinit var helperStatus: TextView
    private lateinit var pairStatus: TextView
    private val listener: () -> Unit = { runOnUiThread { paint() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val p = CallPrefs.get(this)
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        val top = UiKit.row(this)
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "تماس هوشمند", 22f, isBold = true).apply { setPadding(UiKit.dp(ctx, 10), 0, 0, 0) })
        root.addView(top)
        root.addView(UiKit.text(this, "ولورا به‌جای شما زنگ می‌زند و با طرف مقابل حرف می‌زند (مثلاً «زنگ بزن به رستوران و بپرس امشب جا دارن؟»). " +
            "اول تماس همیشه می‌گوید دستیار هوش مصنوعی است. صدای تماس ضبط نمی‌شود. هر وقت خواستید با یک لمس خودتان ادامه می‌دهید یا قطع می‌کنید.", 13f, UiKit.MUTED))

        // ───── وضعیت
        root.addView(UiKit.section(this, "وضعیت"))
        val st = UiKit.card(this)
        helperStatus = UiKit.text(this, "", 14f); pairStatus = UiKit.text(this, "", 13f, UiKit.MUTED)
        st.addView(helperStatus); st.addView(pairStatus)
        if (Build.VERSION.SDK_INT < HelperLifecycle.MIN_SDK_CALL_AUDIO)
            st.addView(UiKit.text(this, "این گوشی اندروید ${Build.VERSION.RELEASE} است؛ تماس هوشمند به اندروید ۱۳ یا بالاتر نیاز دارد. ولورا به‌جایش تماس عادی می‌گیرد.", 13f, UiKit.DANGER))
        st.addView(UiKit.primaryButton(this, "روشن کردن") {
            lifecycleScope.launch { PrivHelper.start(ctx); paint() }
        })
        st.addView(UiKit.secondaryButton(this, "خاموش کردن") { lifecycleScope.launch { PrivHelper.stop(ctx); paint() } })
        root.addView(st)

        // ───── جفت کردن
        root.addView(UiKit.section(this, "جفت کردن (فقط یک بار)"))
        val pc = UiKit.card(this)
        pc.addView(UiKit.text(this, """
۱. گوشی را به وای‌فای وصل کنید.
۲. «گزینه‌های برنامه‌نویس» را روشن کنید: تنظیمات ← درباره‌ی گوشی ← هفت بار روی «شماره‌ی ساخت» بزنید.
۳. دکمه‌ی «شروع جفت کردن» را بزنید؛ ولورا یک اعلان می‌گذارد و صفحه‌ی گزینه‌های برنامه‌نویس باز می‌شود.
۴. «اشکال‌زدایی بی‌سیم» را روشن کنید، واردش شوید و «جفت کردن دستگاه با کد» را بزنید.
۵. بدون بستن آن پنجره، نوار اعلان را پایین بکشید و کد ۶ رقمی را در اعلان ولورا بنویسید.
بعد از جفت شدن، «روشن کردن» را بزنید. بعد از هر ری‌استارت گوشی فقط همان «روشن کردن» لازم است (وای‌فای باید وصل باشد).
سامسونگ: «Auto Blocker» باید خاموش باشد. شیائومی: ممکن است «USB debugging (Security settings)» هم لازم شود.
""".trim(), 13f))
        pc.addView(UiKit.primaryButton(this, "شروع جفت کردن") {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            PairingService.start(ctx)
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (_: Exception) {
                Toast.makeText(ctx, "گزینه‌های برنامه‌نویس هنوز روشن نیست (قدم ۲)", Toast.LENGTH_LONG).show()
            }
        })
        // حالت دستی (تقسیم صفحه)
        pc.addView(UiKit.text(this, "یا دستی (مثلاً در حالت تقسیم صفحه): پورت و کدی که پنجره نشان می‌دهد", 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val portIn = UiKit.input(this, "پورت (عدد بعد از دونقطه، مثل 37425)", ltr = true)
        val codeIn = UiKit.input(this, "کد ۶ رقمی", ltr = true)
        pc.addView(portIn); pc.addView(codeIn)
        pc.addView(UiKit.secondaryButton(this, "جفت کردن دستی") {
            val port = PairingFlow.normalizeCode(portIn.text.toString().padStart(6, '0'))?.toIntOrNull() ?: -1
            val code = PrivHelper.movePairing(PairingFlow.Event.ManualEntry("127.0.0.1", port, codeIn.text.toString()))
            if (code == null) { paint(); return@secondaryButton }
            lifecycleScope.launch { PrivHelper.pair(ctx, "127.0.0.1", port, code); paint() }
        })
        pc.addView(UiKit.secondaryButton(this, "فراموش کردن جفت") { PrivHelper.forgetPairing(ctx); paint() })
        root.addView(pc)

        // ───── رفتار
        root.addView(UiKit.section(this, "رفتار"))
        val bc = UiKit.card(this)
        val sw = MaterialSwitch(this).apply { isChecked = p.enabled; setOnCheckedChangeListener { _, b -> p.enabled = b } }
        bc.addView(UiKit.settingRow(this, "تماس هوشمند روشن", "اگر خاموش باشد یا ممکن نباشد، ولورا فقط تماس عادی می‌گیرد", sw))
        bc.addView(UiKit.divider(this))
        val owner = UiKit.input(this, "اسم شما برای معرفی (مثلاً «آقای جهان»)", p.ownerName)
        bc.addView(owner)
        bc.addView(UiKit.secondaryButton(this, "ذخیره‌ی اسم") { p.ownerName = owner.text.toString(); Toast.makeText(ctx, "ذخیره شد", Toast.LENGTH_SHORT).show() })
        bc.addView(UiKit.divider(this))
        val mute = MaterialSwitch(this).apply { isChecked = p.muteMic; setOnCheckedChangeListener { _, b -> p.muteMic = b } }
        bc.addView(UiKit.settingRow(this, "بی‌صدا کردن میکروفون گوشی (آزمایشی)", "روی بعضی گوشی‌ها صدای ولورا را هم قطع می‌کند؛ اگر طرف مقابل ولورا را نشنید خاموشش کنید", mute))
        root.addView(bc)

        root.addView(UiKit.text(this, "پیش‌نیاز: اندروید ۱۳+، تماس معمولی سیم‌کارت (نه Wi-Fi Calling و نه واتساپ)، و گوشی‌ای که مسیر صدای تماس را باز گذاشته باشد. روی همه‌ی گوشی‌ها کار نمی‌کند.", 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, UiKit.dp(ctx, 24)) })
        setContentView(ScrollView(this).apply { setBackgroundColor(UiKit.c(UiKit.BG)); addView(root) })
    }

    override fun onStart() { super.onStart(); PrivHelper.addListener(listener); lifecycleScope.launch { PrivHelper.refresh(this@CallSetupActivity); paint() } }
    override fun onStop() { PrivHelper.removeListener(listener); super.onStop() }

    private fun paint() {
        helperStatus.text = "دستیار ممتاز: " + HelperLifecycle.message(PrivHelper.state)
        pairStatus.text = "جفت کردن: " + PairingFlow.message(PrivHelper.pairing)
    }
}
