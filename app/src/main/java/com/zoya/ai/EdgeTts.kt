package com.zoya.ai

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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Free natural female voice (Microsoft Edge "Read Aloud" neural voices, e.g.
 * hi-IN-SwaraNeural). No server, account or API key: the phone talks to the
 * same public endpoint the Edge browser uses. Returns MP3 bytes or null.
 * Pure JVM (no Android classes) so it can be tested off the phone.
 */
object EdgeTts {
    const val DEFAULT_VOICE = "hi-IN-SwaraNeural"
    private const val WSS = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
    private const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"

    @Volatile private var clockSkewSeconds = 0.0
    var log: (String) -> Unit = { }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /** "hi-IN-SwaraNeural" -> full service voice name. */
    fun fullVoiceName(voice: String): String {
        val m = Regex("^([a-z]{2,})-([A-Z]{2,})-(.+Neural)$").find(voice) ?: return voice
        val (lang, region, name) = m.destructured
        return "Microsoft Server Speech Text to Speech Voice ($lang-$region, $name)"
    }

    fun ssml(text: String, voice: String, rate: String = "+0%", pitch: String = "+0Hz"): String =
        "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='${fullVoiceName(voice)}'><prosody pitch='$pitch' rate='$rate' volume='+0%'>" +
            escapeXml(text) + "</prosody></voice></speak>"

    private fun jsDate(): String {
        val f = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date())
    }

    /** Audio bytes from one binary frame ("Path:audio"), or null. */
    fun audioFromFrame(b: ByteArray): ByteArray? {
        if (b.size < 2) return null
        val hl = ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
        if (hl + 2 > b.size) return null
        val header = String(b, 2, hl, Charsets.UTF_8)
        if (!header.contains("Path:audio")) return null
        return b.copyOfRange(hl + 2, b.size)
    }

    fun synthesize(text: String, voice: String = DEFAULT_VOICE, rate: String = "+0%", pitch: String = "+0Hz"): ByteArray? {
        if (text.isBlank()) return null
        val first = attempt(text, voice, rate, pitch)
        if (first.audio != null) return first.audio
        // 403 usually means the phone clock is off: correct it from the server Date and retry once.
        if (first.serverDate != null) {
            clockSkewSeconds = first.serverDate / 1000.0 - System.currentTimeMillis() / 1000.0
            return attempt(text, voice, rate, pitch).audio
        }
        return null
    }

    private class Result(val audio: ByteArray?, val serverDate: Long?)

    private fun attempt(text: String, voice: String, rate: String, pitch: String): Result {
        val id = UUID.randomUUID().toString().replace("-", "")
        val token = EdgeDrm.secMsGec(System.currentTimeMillis() / 1000.0 + clockSkewSeconds)
        val url = "$WSS?TrustedClientToken=${EdgeDrm.TRUSTED_CLIENT_TOKEN}&ConnectionId=$id" +
            "&Sec-MS-GEC=$token&Sec-MS-GEC-Version=${EdgeDrm.SEC_MS_GEC_VERSION}"
        val req = Request.Builder().url(url)
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Origin", ORIGIN)
            .header("User-Agent", UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "muid=" + UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT) + ";")
            .build()
        val out = ByteArrayOutputStream()
        val latch = CountDownLatch(1)
        var ended = false
        var serverDate: Long? = null
        val ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val ts = jsDate()
                webSocket.send(
                    "X-Timestamp:$ts\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                        "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\"," +
                        "\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"
                )
                webSocket.send(
                    "X-RequestId:$id\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:${ts}Z\r\nPath:ssml\r\n\r\n" +
                        ssml(text, voice, rate, pitch)
                )
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    ended = true
                    webSocket.close(1000, null)
                    latch.countDown()
                }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                audioFromFrame(bytes.toByteArray())?.let { synchronized(out) { out.write(it) } }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                log("edge voice failed: ${response?.code} ${t.message}")
                if (response?.code == 403) {
                    serverDate = response.headers.getDate("Date")?.time
                }
                latch.countDown()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { latch.countDown() }
        })
        if (!latch.await(25, TimeUnit.SECONDS)) ws.cancel()
        val audio = synchronized(out) { out.toByteArray() }
        return Result(if (ended && audio.size > 200) audio else null, serverDate)
    }
}
