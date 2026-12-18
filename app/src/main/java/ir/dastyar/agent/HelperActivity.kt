package ir.dastyar.agent

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * اکتیویتی شفاف و کوتاه‌عمر برای کارهایی که فقط از یک اکتیویتی ممکن‌اند:
 * - گرفتن اجازه‌ی زمان اجرا (مخاطبین، تماس، فایل‌های صوتی/عکس) با یک پیام روشن،
 * - باز کردن انتخابگر فایل سیستم (SAF) وقتی دسترسی کامل به فایل‌ها داده نشده،
 * - نگه داشتن میکروفون: شروع MicHoldService در حالت پیش‌زمینه (راه جایگزین اندروید ۱۴).
 */
class HelperActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.action) {
            ACT_PERMS -> {
                val perms = intent.getStringArrayExtra(EXTRA_PERMS) ?: emptyArray()
                intent.getStringExtra(EXTRA_MSG)?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
                if (perms.isEmpty()) { done(); return }
                requestPermissions(perms, 11)
            }
            ACT_PICK -> {
                val mime = intent.getStringExtra(EXTRA_MIME) ?: "*/*"
                Toast.makeText(this, "فایل مورد نظر را انتخاب کنید", Toast.LENGTH_SHORT).show()
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime), 12)
                } catch (_: Exception) { pickResult?.complete(null); done() }
            }
            ACT_HOLD_MIC -> { MicHoldService.start(this); done() }
            else -> done()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permResult?.complete(grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED })
        done()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        if (uri != null) try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        pickResult?.complete(uri)
        done()
    }

    private fun done() { finish(); overridePendingTransition(0, 0) }

    override fun onDestroy() {
        // اگر کاربر بدون جواب بیرون رفت
        if (isFinishing) { permResult?.let { if (!it.isCompleted) it.complete(false) } }
        super.onDestroy()
    }

    companion object {
        const val ACT_PERMS = "ir.dastyar.agent.PERMS"
        const val ACT_PICK = "ir.dastyar.agent.PICK"
        const val ACT_HOLD_MIC = "ir.dastyar.agent.HOLD_MIC"
        const val EXTRA_PERMS = "perms"; const val EXTRA_MSG = "msg"; const val EXTRA_MIME = "mime"
        @Volatile private var permResult: CompletableDeferred<Boolean>? = null
        @Volatile private var pickResult: CompletableDeferred<Uri?>? = null

        fun has(ctx: Context, vararg perms: String) = perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

        /** اجازه را می‌گیرد (اگر نداشت) و تا ۶۰ ثانیه منتظر جواب کاربر می‌ماند. */
        suspend fun ensure(ctx: Context, message: String, vararg perms: String): Boolean {
            if (has(ctx, *perms)) return true
            val d = CompletableDeferred<Boolean>(); permResult = d
            try {
                ctx.startActivity(Intent(ctx, HelperActivity::class.java).setAction(ACT_PERMS)
                    .putExtra(EXTRA_PERMS, perms).putExtra(EXTRA_MSG, message)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Exception) { return false }
            withTimeoutOrNull(60_000) { d.await() }
            return has(ctx, *perms)
        }

        /** انتخابگر فایل سیستم؛ تا ۲ دقیقه منتظر انتخاب کاربر می‌ماند. */
        suspend fun pick(ctx: Context, mime: String): Uri? {
            val d = CompletableDeferred<Uri?>(); pickResult = d
            try {
                ctx.startActivity(Intent(ctx, HelperActivity::class.java).setAction(ACT_PICK).putExtra(EXTRA_MIME, mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } catch (_: Exception) { return null }
            return withTimeoutOrNull(120_000) { d.await() }
        }

        fun holdMicFromForeground(ctx: Context) = try {
            ctx.startActivity(Intent(ctx, HelperActivity::class.java).setAction(ACT_HOLD_MIC)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)); true
        } catch (_: Exception) { false }
    }
}
