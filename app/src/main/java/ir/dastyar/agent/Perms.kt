package ir.dastyar.agent

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

object Perms {
    /**
     * ۲.۳۰.۲: «کنترل صفحه» قابل‌استفاده است؟ (سرویس واقعاً وصل، یا چند ثانیه‌ی اول بعد از شروع فرایند که روشن است و اندروید هنوز وصلش
     * می‌کند). قبلاً «روشن در تنظیمات» را کافی می‌دانست؛ سرویسِ کرش‌کرده هم «روشن» حساب می‌شد (A11yCheck).
     */
    fun a11y(ctx: Context): Boolean = A11yCheck.state(ctx).let { it == A11yCheck.State.RUNNING || it == A11yCheck.State.STARTING }
    fun mic(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun notif(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** «نمایش روی برنامه‌های دیگر» */
    fun overlay(ctx: Context) = Settings.canDrawOverlays(ctx)
    fun openOverlay(ctx: Context) = try {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
    } catch (_: Exception) { openAppInfo(ctx) }

    fun openA11y(ctx: Context) = try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) } catch (_: Exception) { openAppInfo(ctx) }
    fun openAppInfo(ctx: Context) { try { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).apply { if (ctx !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }) } catch (_: Exception) {} }

    val runtime: Array<String> get() = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    else arrayOf(Manifest.permission.RECORD_AUDIO)
}
