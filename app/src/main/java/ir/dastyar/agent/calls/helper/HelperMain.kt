package ir.dastyar.agent.calls.helper

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Looper
import ir.dastyar.agent.calls.HelperProtocol
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * فرایند ممتاز ولورا. با `app_process` و dex خود ولورا، با کاربر shell (uid 2000) اجرا می‌شود
 * (از راه اتصال «اشکال‌زدایی بی‌سیم» که خود ولورا برقرار می‌کند). فقط روی 127.0.0.1 گوش می‌دهد
 * و فقط به کسی که HMAC توکن را بداند جواب می‌دهد. هیچ صدایی ذخیره نمی‌کند؛ فقط بین تماس و ولورا جابه‌جا می‌کند.
 *
 * آرگومان‌ها: port tokenHex appUid
 */
object HelperMain {
    const val VERSION = 1
    @Volatile private var ctx: Context? = null

    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.getOrNull(0)?.toIntOrNull() ?: return
        val token = args.getOrNull(1)?.let { HelperProtocol.unhex(it) } ?: return
        val appUid = args.getOrNull(2)?.toIntOrNull() ?: -1
        log("start uid=${android.os.Process.myUid()} sdk=${Build.VERSION.SDK_INT} port=$port")
        try { if (Looper.getMainLooper() == null) Looper.prepareMainLooper() } catch (_: Throwable) {}
        val apk = System.getenv("CLASSPATH")
        // اگر ولورا حذف یا به‌روز شد، این فرایند خودش بسته می‌شود
        Thread {
            while (true) {
                Thread.sleep(30_000)
                if (apk != null && !java.io.File(apk).exists()) { log("apk gone, exit"); System.exit(0) }
            }
        }.apply { isDaemon = true }.start()
        val server = try { ServerSocket(port, 4, InetAddress.getByName("127.0.0.1")) } catch (t: Throwable) { log("bind failed: $t"); return }
        log("listening")
        // ساخت Context ممکن است روی بعضی گوشی‌ها کند باشد؛ نباید جلوی گوش دادن را بگیرد
        Thread { ctx = try { ShellContext.create() } catch (t: Throwable) { log("context failed: $t"); null } }.apply { isDaemon = true }.start()
        var fails = 0
        while (true) {
            val s = try { server.accept() } catch (t: Throwable) {
                // بدون مکث، سوکت مرده حلقه را با ۱۰۰٪ CPU می‌چرخاند
                fails++
                log("accept: $t ($fails)")
                if (AcceptRetry.giveUp(fails)) { log("accept keeps failing, closing server"); try { server.close() } catch (_: Exception) {}; break }
                try { Thread.sleep(AcceptRetry.backoffMs(fails)) } catch (_: InterruptedException) {}
                continue
            }
            fails = 0
            Thread { try { serve(s, token, appUid) } catch (t: Throwable) { log("client: $t") } finally { try { s.close() } catch (_: Exception) {} } }.start()
        }
    }

    private fun log(m: String) { System.err.println("velora_helper: $m") }

    private fun serve(s: Socket, token: ByteArray, appUid: Int) {
        s.tcpNoDelay = true
        val input = DataInputStream(s.getInputStream().buffered())
        val out = DataOutputStream(s.getOutputStream().buffered())
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        s.soTimeout = 5000
        HelperProtocol.write(out, HelperProtocol.T_CHALLENGE, challenge)
        val auth = HelperProtocol.read(input)
        if (auth.type != HelperProtocol.T_AUTH || !HelperProtocol.verify(token, challenge, auth.data)) { log("auth rejected"); return }
        s.soTimeout = 0
        HelperProtocol.write(out, HelperProtocol.T_AUTH_OK, info().toString().toByteArray())
        val tap = CallAudioTap(ctx, { pcm -> try { HelperProtocol.write(out, HelperProtocol.T_AUDIO_DOWN, pcm) } catch (_: Exception) {} },
            { ev -> try { HelperProtocol.write(out, HelperProtocol.T_EVENT, ev.toString().toByteArray()) } catch (_: Exception) {} })
        try {
            while (true) {
                val f = HelperProtocol.read(input)
                when (f.type) {
                    HelperProtocol.T_AUDIO_UP -> tap.inject(f.data)
                    HelperProtocol.T_REQ -> {
                        val req = JSONObject(String(f.data))
                        val resp = try { handle(req, tap) } catch (t: Throwable) { JSONObject().put("ok", false).put("error", t.toString().take(300)) }
                        resp.put("id", req.optInt("id"))
                        HelperProtocol.write(out, HelperProtocol.T_RESP, resp.toString().toByteArray())
                        if (req.optString("cmd") == "shutdown") { tap.stop(); System.exit(0) }
                    }
                }
            }
        } finally { tap.stop() }
    }

    private fun info(): JSONObject = JSONObject().put("sdk", Build.VERSION.SDK_INT).put("uid", android.os.Process.myUid())
        .put("version", VERSION).put("interceptable", CallAudioTap.interceptable(ctx)?.let { it } ?: JSONObject.NULL)

    private fun handle(req: JSONObject, tap: CallAudioTap): JSONObject {
        val ok = JSONObject().put("ok", true)
        return when (req.optString("cmd")) {
            "ping" -> ok.put("info", info())
            "start_audio" -> tap.start(req.optInt("rate", 16000)).let { r -> ok.put("rate_down", r.first).put("rate_up", r.second) }
            "stop_audio" -> { tap.stop(); ok }
            "flush_up" -> { tap.flushUp(); ok }
            "mute_mic" -> { tap.setMicMute(req.optBoolean("on")); ok }
            "call_state" -> ok.put("state", ShellExec.preciseState() ?: JSONObject.NULL).put("voice_net", ShellExec.voiceNetworkIwlan() ?: JSONObject.NULL)
            "end_call" -> { ShellExec.run("input keyevent 6"); ok }
            "shutdown" -> ok
            else -> JSONObject().put("ok", false).put("error", "unknown")
        }
    }
}

/** ساخت Context برای فرایند shell (برای AudioManager و AppOps باید اسم بسته با uid جور باشد: com.android.shell). */
object ShellContext {
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    fun create(): Context {
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        val sys = at.getMethod("getSystemContext").invoke(thread) as Context
        return try { sys.createPackageContext("com.android.shell", 0) } catch (_: Throwable) { sys }
    }
}

object ShellExec {
    fun run(cmd: String, timeoutMs: Long = 4000): String = try {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val out = StringBuilder()
        val r = Thread { try { out.append(p.inputStream.bufferedReader().readText()) } catch (_: Exception) {} }.apply { start() }
        r.join(timeoutMs); p.destroy()
        out.toString()
    } catch (_: Exception) { "" }

    fun preciseState(): Int? = ir.dastyar.agent.calls.PreciseCallParser.foregroundState(run("dumpsys telephony.registry", 3000))

    /** تماس الان از راه Wi-Fi Calling (IWLAN) است؟ null = نامعلوم. */
    fun voiceNetworkIwlan(): Boolean? {
        val d = run("dumpsys telephony.registry", 3000)
        val rat = Regex("getRilVoiceRadioTechnology=(\\d+)").findAll(d).map { it.groupValues[1].toInt() }.toList()
        if (rat.isEmpty()) return null
        // RIL_RADIO_TECHNOLOGY_IWLAN = 18
        return rat.any { it == 18 }
    }
}

/** تلاش دوباره‌ی accept (منطق خالص، با تست واحد): مکث کوتاه رو به افزایش، و بعد از ۲۰ شکست پشت‌سرهم رها کردن. */
internal object AcceptRetry {
    const val MAX_FAILS = 20
    fun giveUp(consecutiveFails: Int) = consecutiveFails >= MAX_FAILS
    fun backoffMs(consecutiveFails: Int): Long = (50L * consecutiveFails).coerceIn(50L, 1000L)
}
