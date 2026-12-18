package ir.dastyar.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

/**
 * فهرست اپ‌های نصب‌شده (با برچسب فارسی و انگلیسی) و نقش‌های سیستمی (پیامک پیش‌فرض، شماره‌گیر، دوربین…).
 * انتخاب اپ با AppMatcher (قطعی) است؛ مدل فقط اسم را می‌دهد و کد پکیج را انتخاب می‌کند.
 */
class AppResolver(private val ctx: Context, private val prefs: Prefs) {
    private val pm: PackageManager get() = ctx.packageManager
    @Volatile private var cache: List<AppMatcher.App>? = null
    @Volatile private var cacheAt = 0L

    private fun query(i: Intent): List<ResolveInfo> = try {
        if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(i, 0)
    } catch (_: Exception) { emptyList() }

    private fun resolveDefault(i: Intent): String? = try {
        val r = if (Build.VERSION.SDK_INT >= 33) pm.resolveActivity(i, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        else @Suppress("DEPRECATION") pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
        r?.activityInfo?.packageName?.takeIf { it != "android" && !it.contains("resolver") }
    } catch (_: Exception) { null }

    fun installed(pkg: String) = try { pm.getPackageInfo(pkg, 0); true } catch (_: Exception) { false }

    /** برچسب اپ به زبان دیگر (اگر گوشی فارسی است انگلیسی، وگرنه فارسی). */
    private fun otherLabels(ri: ResolveInfo): List<String> {
        val res = try { pm.getResourcesForApplication(ri.activityInfo.applicationInfo) } catch (_: Exception) { return emptyList() }
        val id = if (ri.activityInfo.labelRes != 0) ri.activityInfo.labelRes else ri.activityInfo.applicationInfo.labelRes
        if (id == 0) return emptyList()
        return listOf(Locale.ENGLISH, Locale("fa")).mapNotNull { loc ->
            try {
                val conf = Configuration(res.configuration).apply { setLocale(loc) }
                @Suppress("DEPRECATION") android.content.res.Resources(res.assets, res.displayMetrics, conf).getString(id)
            } catch (_: Exception) { null }
        }
    }

    fun apps(): List<AppMatcher.App> {
        val c = cache
        if (c != null && System.currentTimeMillis() - cacheAt < 5 * 60_000) return c
        val list = query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
            .filter { it.activityInfo.packageName != ctx.packageName }
            .groupBy { it.activityInfo.packageName }
            .map { (pkg, ris) ->
                val labels = ris.flatMap { ri -> listOf(ri.loadLabel(pm).toString()) + otherLabels(ri) } +
                    (try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { "" })
                AppMatcher.App(pkg, labels.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
            }
        cache = list; cacheAt = System.currentTimeMillis()
        return list
    }

    fun label(pkg: String): String = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }

    private fun category(cat: String): AppMatcher.Role {
        val i = Intent(Intent.ACTION_MAIN).addCategory(cat)
        return AppMatcher.Role(resolveDefault(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, cat)), query(i).map { it.activityInfo.packageName }.distinct())
    }

    /** پخش‌کننده‌ی موزیک خود گوشی (بدون یوتیوب/اسپاتیفای مگر کاربر انتخابش کرده باشد). */
    fun localMusicPlayer(): String? {
        val musicCat = query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)).map { it.activityInfo.packageName }.distinct()
        val defaultMusic = resolveDefault(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
        val audioView = query(Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("content://media/external/audio/media/1"), "audio/*")).map { it.activityInfo.packageName }
        val all = (listOfNotNull(defaultMusic) + musicCat + audioView).distinct()
        val inst = (all + MusicIntent.OEM_PLAYERS.filter { installed(it) }).toSet()
        return MusicIntent.pickLocalPlayer(prefs.musicApp.ifBlank { null }, inst, all)
    }

    fun roles(): Map<String, AppMatcher.Role> {
        val m = HashMap<String, AppMatcher.Role>()
        val sms = try { android.provider.Telephony.Sms.getDefaultSmsPackage(ctx) } catch (_: Exception) { null }
        m["sms"] = AppMatcher.Role(sms, query(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:"))).map { it.activityInfo.packageName }.distinct())
        val dialer = try { ctx.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null }
        m["dialer"] = AppMatcher.Role(dialer, query(Intent(Intent.ACTION_DIAL)).map { it.activityInfo.packageName }.distinct())
        val camI = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        m["camera"] = AppMatcher.Role(resolveDefault(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) ?: resolveDefault(camI), query(camI).map { it.activityInfo.packageName }.distinct())
        m["gallery"] = category(Intent.CATEGORY_APP_GALLERY)
        val browserDefault = resolveDefault(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")))
        m["browser"] = category(Intent.CATEGORY_APP_BROWSER).let { AppMatcher.Role(browserDefault ?: it.defaultPkg, it.pkgs) }
        val music = localMusicPlayer()
        m["music"] = AppMatcher.Role(music, listOfNotNull(music))
        m["settings"] = AppMatcher.Role(resolveDefault(Intent(Settings.ACTION_SETTINGS)), query(Intent(Settings.ACTION_SETTINGS)).map { it.activityInfo.packageName })
        val clockI = Intent(AlarmClock.ACTION_SHOW_ALARMS)
        m["clock"] = AppMatcher.Role(resolveDefault(clockI), query(clockI).map { it.activityInfo.packageName }.distinct())
        m["calendar"] = category(Intent.CATEGORY_APP_CALENDAR)
        m["email"] = category(Intent.CATEGORY_APP_EMAIL)
        m["contacts"] = category(Intent.CATEGORY_APP_CONTACTS)
        m["calculator"] = category(Intent.CATEGORY_APP_CALCULATOR)
        m["maps"] = category(Intent.CATEGORY_APP_MAPS)
        val files = if (Build.VERSION.SDK_INT >= 29) category(Intent.CATEGORY_APP_FILES) else AppMatcher.Role(null, emptyList())
        val knownFiles = listOf("com.sec.android.app.myfiles", "com.google.android.apps.nbu.files", "com.mi.android.globalFileexplorer", "com.android.fileexplorer",
            "com.huawei.filemanager", "com.coloros.filemanager", "com.google.android.documentsui", "com.android.documentsui").filter { installed(it) }
        m["files"] = AppMatcher.Role(files.defaultPkg, (files.pkgs + knownFiles).distinct())
        return m
    }

    fun match(name: String): AppMatcher.Result = AppMatcher.match(name, apps(), roles(), prefs.appAliases)

    /** Intent باز کردن یک پکیج؛ برای تنظیمات و دوربین که گاهی لانچر ندارند هم کار می‌کند. */
    fun launchIntent(pkg: String): Intent? {
        pm.getLaunchIntentForPackage(pkg)?.let { return it }
        val s = Intent(Settings.ACTION_SETTINGS).setPackage(pkg); if (query(s).isNotEmpty()) return s
        val c = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setPackage(pkg); if (query(c).isNotEmpty()) return c
        return null
    }

    fun remember(alias: String, pkg: String) {
        val k = AppMatcher.norm(AppMatcher.clean(alias)); if (k.isEmpty()) return
        prefs.appAliases = prefs.appAliases + (k to pkg)
    }
}
