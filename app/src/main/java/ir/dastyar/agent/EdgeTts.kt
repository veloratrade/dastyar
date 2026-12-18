package ir.dastyar.agent

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * صدای فارسی رایگان و بدون محدودیت روزانه (سرویس «خواندن با صدای بلند» مایکروسافت اج).
 * صداها: fa-IR-DilaraNeural (زن)، fa-IR-FaridNeural (مرد). خروجی MP3.
 */
object EdgeTts {
    const val FEMALE = "fa-IR-DilaraNeural"
    const val MALE = "fa-IR-FaridNeural"
    val VOICES = listOf(FEMALE to "دلارا (زن)", MALE to "فرید (مرد)")
    private const val TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val CHROMIUM = "143.0.3650.75"
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&apos;").replace("\"", "&quot;")

    private fun now(): String {
        val f = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    private fun fullVoice(v: String): String {
        // fa-IR-DilaraNeural → Microsoft Server Speech Text to Speech Voice (fa-IR, DilaraNeural)
        val parts = v.split("-")
        if (parts.size < 3) return v
        return "Microsoft Server Speech Text to Speech Voice (${parts[0]}-${parts[1]}, ${parts.drop(2).joinToString("-")})"
    }

    suspend fun synth(text: String, voice: String, rate: Int = 0): ByteArray = withTimeout(15_000) {
        suspendCancellableCoroutine { cont ->
            val id = UUID.randomUUID().toString().replace("-", "")
            val url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=$TOKEN" +
                "&ConnectionId=$id&Sec-MS-GEC=${EdgeGec.token()}&Sec-MS-GEC-Version=2-$CHROMIUM"
            val major = CHROMIUM.substringBefore(".")
            val req = Request.Builder().url(url)
                .header("Pragma", "no-cache").header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=${UUID.randomUUID().toString().replace("-", "").uppercase()};")
                .build()
            val audio = ByteArrayOutputStream()
            val ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("X-Timestamp:${now()}\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                        "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"}," +
                        "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n")
                    val r = (if (rate >= 0) "+" else "") + rate + "%"
                    val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
                        "<voice name='${fullVoice(voice)}'><prosody pitch='+0Hz' rate='$r' volume='+0%'>${esc(text)}</prosody></voice></speak>"
                    webSocket.send("X-RequestId:$id\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${now()}Z\r\nPath:ssml\r\n\r\n$ssml")
                }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val b = bytes.toByteArray()
                    if (b.size < 2) return
                    val hl = ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)
                    if (2 + hl > b.size) return
                    val headers = String(b, 2, hl, Charsets.UTF_8)
                    if (headers.contains("Path:audio")) audio.write(b, 2 + hl, b.size - 2 - hl)
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("Path:turn.end")) {
                        webSocket.close(1000, null)
                        if (cont.isActive) {
                            if (audio.size() > 0) cont.resume(audio.toByteArray())
                            else cont.resumeWithException(Exception("صدایی برنگشت"))
                        }
                    }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (cont.isActive) cont.resumeWithException(Exception("Edge TTS: ${response?.code ?: ""} ${t.message}"))
                }
            })
            cont.invokeOnCancellation { ws.cancel() }
        }
    }
}
