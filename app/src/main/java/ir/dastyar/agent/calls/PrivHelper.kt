package ir.dastyar.agent.calls

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArraySet

/**
 * «دستیار ممتاز» داخلی ولورا (شبیه شیزوکو، بدون اپ جدا):
 *  ۱) جفت کردن یک‌باره با «اشکال‌زدایی بی‌سیم» (AdbPairing)
 *  ۲) «روشن کردن»: روشن کردن اشکال‌زدایی بی‌سیم (اگر ولورا اجازه‌ی WRITE_SECURE_SETTINGS را گرفته)، پیدا کردن درگاه،
 *     اتصال ADB روی TLS، و اجرای HelperMain با app_process و dex خود ولورا با کاربر shell.
 */
object PrivHelper {
    @Volatile var state: HelperLifecycle.State = HelperLifecycle.State.Stopped
        private set
    @Volatile var pairing: PairingFlow.State = PairingFlow.State.Idle
        private set
    @Volatile var lastLog: String = ""
        private set
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun notifyAll_() = listeners.forEach { try { it() } catch (_: Exception) {} }

    private fun move(e: HelperLifecycle.Event) { state = HelperLifecycle.next(state, e); notifyAll_() }
    fun movePairing(e: PairingFlow.Event): String? { val (s, code) = PairingFlow.next(pairing, e); pairing = s; notifyAll_(); return code }

    private const val MAIN = "ir.dastyar.agent.calls.helper.HelperMain"

    /** وضعیت را از نو بسنج (بدون تغییر چیزی). */
    suspend fun refresh(ctx: Context): HelperLifecycle.State = withContext(Dispatchers.IO) {
        val p = CallPrefs.get(ctx)
        val c = HelperClient.connect(p.helperPort, p.helperToken)
        val info = c?.let { HelperClient.infoOf(it.info) }
        c?.close()
        if (p.paired && pairing == PairingFlow.State.Idle) pairing = PairingFlow.State.Paired
        move(HelperLifecycle.Event.Check(Build.VERSION.SDK_INT, p.paired, info))
        state
    }

    /** اتصال برای یک تماس (یا null اگر helper روشن نیست). */
    fun connect(ctx: Context): HelperClient? { val p = CallPrefs.get(ctx); return HelperClient.connect(p.helperPort, p.helperToken) }

    // ───── جفت کردن
    suspend fun pair(ctx: Context, host: String, port: Int, code: String): Boolean = withContext(Dispatchers.IO) {
        val p = CallPrefs.get(ctx)
        if (Build.VERSION.SDK_INT < HelperLifecycle.MIN_SDK_PAIRING) { movePairing(PairingFlow.Event.Error(PairingFlow.Failure.UNSUPPORTED)); return@withContext false }
        try {
            val id = AdbIdentity.load(p)
            AdbPairing.pair(id, host, port, code)
            p.paired = true
            movePairing(PairingFlow.Event.Success)
            move(HelperLifecycle.Event.Check(Build.VERSION.SDK_INT, true, null))
            true
        } catch (e: AdbPairing.WrongCode) {
            movePairing(PairingFlow.Event.Error(PairingFlow.Failure.WRONG_CODE)); false
        } catch (e: java.io.IOException) {
            lastLog = "pair: ${e.message}"
            movePairing(PairingFlow.Event.Error(PairingFlow.Failure.NETWORK, e.javaClass.simpleName)); false
        } catch (e: Exception) {
            lastLog = "pair: $e"
            movePairing(PairingFlow.Event.Error(PairingFlow.Failure.PROTOCOL, e.javaClass.simpleName)); false
        }
    }

    fun forgetPairing(ctx: Context) {
        val p = CallPrefs.get(ctx); p.paired = false; p.adbPrivateKey = ""; p.adbCert = ""
        pairing = PairingFlow.State.Idle; move(HelperLifecycle.Event.Unpaired)
    }

    // ───── روشن کردن
    private fun wifiConnected(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    } catch (_: Exception) { false }

    private fun canWriteSecure(ctx: Context) = ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED

    suspend fun start(ctx: Context): HelperLifecycle.State = withContext(Dispatchers.IO) {
        val p = CallPrefs.get(ctx)
        refresh(ctx)
        if (state is HelperLifecycle.State.Running || state is HelperLifecycle.State.NotPaired || state is HelperLifecycle.State.Unsupported) return@withContext state
        move(HelperLifecycle.Event.StartPressed)
        fun fail(d: String): HelperLifecycle.State { lastLog = d; move(HelperLifecycle.Event.StepFailed(d)); return state }

        // ۱) اشکال‌زدایی بی‌سیم
        if (!wifiConnected(ctx)) return@withContext fail("وای‌فای وصل نیست")
        val wifiAdbOn = try { Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) == 1 } catch (_: Exception) { false }
        if (!wifiAdbOn) {
            if (!canWriteSecure(ctx)) return@withContext fail("خاموش است و ولورا هنوز اجازه‌ی روشن کردنش را ندارد")
            try { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 1) } catch (e: Exception) { return@withContext fail(e.javaClass.simpleName) }
            delay(2500)
        }
        move(HelperLifecycle.Event.WirelessOn)

        // ۲) درگاه
        val found = AdbDiscovery.find(ctx, AdbDiscovery.CONNECT, 8000)
        val host = found?.first ?: "127.0.0.1"
        val port = found?.second ?: p.lastConnectPort
        if (port <= 0) return@withContext fail("سرویس اتصال در شبکه دیده نشد")
        p.lastConnectPort = port
        move(HelperLifecycle.Event.PortFound)

        // ۳) اتصال
        val id = AdbIdentity.load(p)
        val conn = try {
            try { AdbConnection.open(id, host, port) } catch (e: java.net.ConnectException) { if (host != "127.0.0.1") AdbConnection.open(id, "127.0.0.1", port) else throw e }
        } catch (e: AdbConnection.Companion.NotAuthorized) { return@withContext fail("گوشی کلید ولورا را نشناخت") }
          catch (e: Exception) { return@withContext fail(e.javaClass.simpleName) }
        move(HelperLifecycle.Event.AdbConnected)

        // ۴) راه‌اندازی
        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val tokenHex = HelperProtocol.hex(token)
        val hport = 20000 + SecureRandom().nextInt(40000)
        val cmd = try {
            HelperProtocol.launchCommand(ctx.applicationInfo.sourceDir, MAIN, hport, tokenHex, ctx.applicationInfo.uid, ctx.packageName)
        } catch (e: IllegalArgumentException) { conn.close(); return@withContext fail("مسیر نصب ولورا غیرعادی است") }
        val outText = try { conn.use { it.shell(cmd, 12000) } } catch (e: Exception) { return@withContext fail(e.javaClass.simpleName) }
        if (!outText.contains("VELORA_LAUNCHED")) return@withContext fail(outText.take(120).ifBlank { "بی‌جواب" })
        p.helperPort = hport; p.helperToken = tokenHex
        move(HelperLifecycle.Event.Launched)

        // ۵) بررسی
        for (i in 0 until 30) {
            delay(500)
            val c = HelperClient.connect(hport, tokenHex) ?: continue
            val info = HelperClient.infoOf(c.info); c.close()
            move(HelperLifecycle.Event.Verified(info))
            return@withContext state
        }
        val tail = try {
            AdbConnection.open(id, host, port).use { it.shell("tail -n 4 /data/local/tmp/velora_helper.log 2>&1", 5000) }
        } catch (_: Exception) {
            try { AdbConnection.open(id, "127.0.0.1", port).use { it.shell("tail -n 4 /data/local/tmp/velora_helper.log 2>&1", 5000) } } catch (_: Exception) { "" }
        }.replace("velora_helper: ", "").trim().take(300)
        fail(if (tail.isBlank()) "فرایند بالا نیامد" else "فرایند بالا نیامد: $tail")
    }

    suspend fun stop(ctx: Context) = withContext(Dispatchers.IO) {
        connect(ctx)?.use { it.request("shutdown", timeoutMs = 1500) }
        move(HelperLifecycle.Event.StopPressed)
    }
}
