package com.zoya.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Natural female voice for Zoya. Order: the user's Khushi Warm Voice server
 * (when a token works), else the free Microsoft Edge neural voice
 * "Swara" (hi-IN-SwaraNeural, no key or server needed, see EdgeTts), else
 * the caller falls back to Android TTS.
 *
 * Khushi details:
 * The app token comes built into the APK (CI injects it from the GitHub secret
 * KHUSHI_APP_TOKEN, never committed). A token saved in Zoya Settings overrides it.
 * Replies are spoken sentence by sentence: the next sentence is fetched while
 * the current one plays. Short phrases are cached on the phone.
 * Any failure returns false so the caller can fall back to Android TTS.
 */
class KhushiVoice(private val context: Context) {

    companion object {
        const val TTS_URL = "https://zoya-warm-hindi-voice.lovable.app/api/public/tts"
        private const val PREFS = "zoya_voice"
        private const val KEY_TOKEN = "khushi_token"
        private const val KEY_VOICE = "khushi_voice"
        private const val TAG = "ZoyaVoice"

        /** Splits a reply into short speakable sentences. Pure; unit tested. */
        fun splitSentences(text: String, maxChunks: Int = 14): List<String> {
            val clean = text
                .replace(Regex("\\[(EMOTION|ACTION):[^\\]]*\\]", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("[*#_`>]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (clean.isEmpty()) return emptyList()
            val parts = clean.split(Regex("(?<=[.!?।\\n])\\s+"))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val merged = mutableListOf<String>()
            for (p in parts) {
                // Merge very short fragments so the voice does not sound choppy.
                if (merged.isNotEmpty() && (merged.last().length < 25 || p.length < 8)) {
                    merged[merged.size - 1] = merged.last() + " " + p
                } else {
                    merged.add(p)
                }
            }
            return merged.take(maxChunks)
        }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val pool = Executors.newFixedThreadPool(3)
    /** Each reply's player loop runs here, so an old reply can never block a new one. */
    private val speakPool = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    @Volatile private var player: MediaPlayer? = null

    private fun token(): String =
        prefs.getString(KEY_TOKEN, "").orEmpty().ifBlank { BuildConfig.KHUSHI_TOKEN.trim() }
    fun hasToken(): Boolean = token().isNotBlank()
    /** Natural voice is on unless the user picked the Android voice. */
    fun available(): Boolean = true
    fun edgeVoice(): String = prefs.getString("edge_voice", EdgeTts.DEFAULT_VOICE).orEmpty().ifBlank { EdgeTts.DEFAULT_VOICE }
    /** Khushi server is skipped for a while after it fails, so replies don't wait on it. */
    @Volatile private var khushiPausedUntil = 0L

    init { EdgeTts.log = { Log.w(TAG, it) } }
    fun voiceName(): String = prefs.getString(KEY_VOICE, "Leda").orEmpty().ifBlank { "Leda" }

    fun clearToken() { prefs.edit().remove(KEY_TOKEN).apply() }

    /** Checks the token with an empty request (400 = valid, 401 = wrong; costs no credits). */
    fun saveTokenIfValid(token: String, callback: (Boolean, String) -> Unit) {
        val t = token.trim()
        if (t.isEmpty()) { callback(false, "Token khaali hai"); return }
        pool.submit {
            var code = -1
            try {
                val c = URL(TTS_URL).openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("X-App-Token", t)
                c.doOutput = true
                c.outputStream.use { it.write("{\"text\":\"\"}".toByteArray()) }
                code = c.responseCode
                c.disconnect()
            } catch (e: Exception) {
                Log.e(TAG, "token check failed: ${e.message}")
            }
            when (code) {
                401, 403 -> callback(false, "Token galat hai. Khushi Voice wala sahi token daalein.")
                -1 -> {
                    prefs.edit().putString(KEY_TOKEN, t).apply()
                    callback(true, "Internet check nahi ho paya, token save kar diya. Awaaz test karke dekhein.")
                }
                else -> {
                    prefs.edit().putString(KEY_TOKEN, t).apply()
                    callback(true, "Khushi ki natural awaaz ON ho gayi")
                }
            }
        }
    }

    fun stop() {
        generation++
        main.post { releasePlayer() }
    }

    /**
     * Speaks [text]. [onStart] fires when audio begins, [onDone] when all
     * sentences finish, [onFail] with the sentences that were not spoken
     * (so the caller can speak the rest with Android TTS).
     */
    fun speak(
        text: String,
        onStart: () -> Unit,
        onDone: () -> Unit,
        onFail: (remainingText: String) -> Unit
    ): Boolean {
        val chunks = splitSentences(text)
        if (chunks.isEmpty()) return false
        val myGen = ++generation
        val voice = voiceName()
        speakPool.submit {
            var started = false
            var next: Future<ByteArray?>? = pool.submit<ByteArray?> { fetch(chunks[0], voice) }
            for (i in chunks.indices) {
                if (myGen != generation) return@submit
                val audio = awaitAudio(next, myGen)
                next = if (i + 1 < chunks.size) pool.submit<ByteArray?> { fetch(chunks[i + 1], voice) } else null
                if (myGen != generation) return@submit
                if (audio == null) {
                    next?.cancel(true)
                    val rest = chunks.drop(i).joinToString(" ")
                    main.post { if (myGen == generation) onFail(rest) }
                    return@submit
                }
                if (!started) { started = true; main.post { if (myGen == generation) onStart() } }
                if (!playBlocking(audio, i, myGen)) {
                    next?.cancel(true)
                    val rest = chunks.drop(i).joinToString(" ")
                    main.post { if (myGen == generation) onFail(rest) }
                    return@submit
                }
            }
            main.post { if (myGen == generation) onDone() }
        }
        return true
    }

    /** Waits for a sentence's audio, but gives up at once when a newer reply starts. */
    private fun awaitAudio(f: Future<ByteArray?>?, myGen: Long): ByteArray? {
        if (f == null) return null
        val end = System.currentTimeMillis() + 40_000
        while (System.currentTimeMillis() < end) {
            if (myGen != generation) { f.cancel(true); return null }
            try { return f.get(250, TimeUnit.MILLISECONDS) } catch (_: java.util.concurrent.TimeoutException) { } catch (_: Exception) { return null }
        }
        f.cancel(true)
        return null
    }

    private fun cacheFile(voice: String, text: String): File? = try {
        val dir = File(context.cacheDir, "khushi_cache").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("$voice|${text.trim().lowercase()}".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(32)
        File(dir, "$hash.wav")
    } catch (_: Exception) { null }

    private fun trimCache() {
        try {
            val files = File(context.cacheDir, "khushi_cache").listFiles() ?: return
            if (files.size <= 300) return
            files.sortedBy { it.lastModified() }.take(files.size - 300).forEach { it.delete() }
        } catch (_: Exception) { }
    }

    /** Voice for sentences fetched early (while the reply is still streaming). */
    private val prefetchPool = Executors.newSingleThreadExecutor()
    private val inflight = ConcurrentHashMap<String, Future<ByteArray?>>()

    /**
     * Speed: called with the partial streamed reply. Fetches the first one or
     * two complete sentences now, so speech starts the moment the reply ends.
     * The last (maybe unfinished) sentence is never fetched.
     */
    fun prefetch(partialText: String) {
        val chunks = splitSentences(partialText)
        if (chunks.size < 2) return
        val voice = voiceName()
        if (inflight.size > 12) inflight.clear()
        for (c in chunks.take(minOf(chunks.size - 1, 2))) {
            val key = "$voice|$c"
            if (inflight.containsKey(key)) continue
            inflight[key] = prefetchPool.submit<ByteArray?> { fetchDirect(c, voice) }
        }
    }

    private fun fetch(text: String, voice: String): ByteArray? {
        inflight.remove("$voice|$text")?.let { f ->
            try { f.get(20, TimeUnit.SECONDS)?.let { return it } } catch (_: Exception) { }
        }
        return fetchDirect(text, voice)
    }

    private fun fetchDirect(text: String, voice: String): ByteArray? {
        if (hasToken() && System.currentTimeMillis() > khushiPausedUntil) {
            fetchKhushi(text, voice)?.let { return it }
        }
        // Same Khushi voice (Leda) straight from Google with the user's own
        // Gemini key, when the Khushi server can't answer (e.g. its voice
        // credits ran out). Only then the different Swara voice.
        if (System.currentTimeMillis() > geminiPausedUntil) {
            fetchGeminiVoice(text, voice)?.let { return it }
        }
        return fetchEdge(text)
    }

    @Volatile private var geminiPausedUntil = 0L
    @Volatile private var geminiModel: String? = null

    /** Gemini text-to-speech with the key saved in Zoya Settings: same voice and delivery as the Khushi server. */
    private fun fetchGeminiVoice(text: String, voice: String): ByteArray? {
        val cf = cacheFile(voice, text)
        try {
            if (cf != null && cf.exists() && cf.length() > 100) { cf.setLastModified(System.currentTimeMillis()); return cf.readBytes() }
        } catch (_: Exception) { }
        val cfg = PhoneAgentConfig.load(context)
        if (cfg.apiKey.isBlank() || cfg.provider.equals("OPENAI", ignoreCase = true)) return null
        val models = listOfNotNull(geminiModel) + listOf("gemini-2.5-flash-preview-tts", "gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts")
        for (m in models.distinct()) {
            try {
                val body = JSONObject()
                    .put("contents", org.json.JSONArray().put(JSONObject().put("parts",
                        org.json.JSONArray().put(JSONObject().put("text", zoyaPrompt(text))))))
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", org.json.JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                            .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 8000
                c.readTimeout = 25000
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", cfg.apiKey)
                c.doOutput = true
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val resp = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                c.disconnect()
                if (code !in 200..299) {
                    Log.e(TAG, "Gemini voice $m HTTP $code")
                    if (code == 404 || code == 400) continue   // model name not available: next one
                    // Quota / wrong key: use the free voice for a while.
                    geminiPausedUntil = System.currentTimeMillis() + if (code == 429) 60_000L else 10 * 60_000L
                    return null
                }
                val parts = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                var pcm: ByteArray? = null
                for (i in 0 until parts.length()) {
                    val d = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data").orEmpty()
                    if (d.isNotEmpty()) { pcm = android.util.Base64.decode(d, android.util.Base64.DEFAULT); break }
                }
                if (pcm == null || pcm.size < 100) continue
                geminiModel = m
                val wav = withWavHeader(pcm)
                if (cf != null && text.length <= 200) { try { cf.writeBytes(wav); trimCache() } catch (_: Exception) { } }
                return wav
            } catch (e: Exception) {
                Log.e(TAG, "Gemini voice failed: ${e.message}")
                geminiPausedUntil = System.currentTimeMillis() + 60_000L
                return null
            }
        }
        geminiPausedUntil = System.currentTimeMillis() + 10 * 60_000L
        return null
    }

    /** Same acting direction as the Khushi server, so the voice sounds the same. */
    private fun zoyaPrompt(text: String) = listOf(
        "Speak the line below as Zoya: a warm, caring Indian girl in her early twenties, talking softly",
        "to someone she is close to, on a late-night phone call. Sound like a real person, not an",
        "announcer: relaxed conversational pace, gentle smile in the voice, small natural pauses and",
        "breaths, soft rises and falls, playful when the line is playful and tender when it is caring.",
        "Pronounce Hindi and Hinglish words the way a native Hindi speaker from Delhi or Mumbai does,",
        "with a natural urban Indian accent, even when they are written in Latin letters.",
        "Say only the line itself, exactly as written:",
        "",
        text
    ).joinToString("\n")

    private fun fetchEdge(text: String): ByteArray? {
        val v = edgeVoice()
        val cf = cacheFile("edge|$v", text)
        try {
            if (cf != null && cf.exists() && cf.length() > 100) {
                cf.setLastModified(System.currentTimeMillis())
                return cf.readBytes()
            }
        } catch (_: Exception) { }
        val audio = try { EdgeTts.synthesize(text, v) } catch (e: Exception) { Log.e(TAG, "edge voice: ${e.message}"); null }
        if (audio != null && cf != null && text.length <= 200) {
            try { cf.writeBytes(audio); trimCache() } catch (_: Exception) { }
        }
        return audio
    }

    private fun fetchKhushi(text: String, voice: String): ByteArray? {
        val cf = cacheFile(voice, text)
        try {
            if (cf != null && cf.exists() && cf.length() > 100) {
                cf.setLastModified(System.currentTimeMillis())
                return cf.readBytes()
            }
        } catch (_: Exception) { }
        val token = token()
        if (token.isBlank()) return null
        return try {
            val c = URL(TTS_URL).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            c.readTimeout = 15000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("X-App-Token", token)
            c.doOutput = true
            val body = JSONObject().put("text", text).put("voice", voice).toString()
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            var out: ByteArray? = null
            if (code == 200) {
                val bo = ByteArrayOutputStream()
                c.inputStream.use { it.copyTo(bo) }
                if (bo.size() > 100) out = bo.toByteArray()
            } else {
                Log.e(TAG, "Khushi server HTTP $code")
                // Wrong token / no credits / server down: use the free voice for a while.
                khushiPausedUntil = System.currentTimeMillis() + if (code == 401 || code == 403) 30 * 60_000L else if (code == 402) 10 * 60_000L else 3 * 60_000L
            }
            c.disconnect()
            if (out != null && cf != null && text.length <= 200) {
                try { cf.writeBytes(withWavHeader(out)); trimCache() } catch (_: Exception) { }
            }
            out?.let { withWavHeader(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Khushi fetch failed: ${e.message}")
            khushiPausedUntil = System.currentTimeMillis() + 3 * 60_000L
            null
        }
    }

    /** Raw 24 kHz 16-bit mono PCM gets a WAV header; RIFF/MP3/OGG data is kept as is. */
    private fun withWavHeader(data: ByteArray): ByteArray {
        val riff = data.size > 4 && data[0] == 'R'.code.toByte() && data[1] == 'I'.code.toByte()
        val id3 = data.size > 3 && data[0] == 'I'.code.toByte() && data[1] == 'D'.code.toByte() && data[2] == '3'.code.toByte()
        val mp3 = data.size > 2 && data[0] == 0xFF.toByte() && (data[1].toInt() and 0xE0) == 0xE0
        val ogg = data.size > 4 && data[0] == 'O'.code.toByte() && data[1] == 'g'.code.toByte()
        if (riff || id3 || mp3 || ogg) return data
        val rate = 24000
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
            .put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data.size)
        return h.array() + data
    }

    private fun releasePlayer() {
        try { player?.stop() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
    }

    private fun playBlocking(data: ByteArray, index: Int, myGen: Long): Boolean {
        val done = CountDownLatch(1)
        var ok = false
        return try {
            val f = File(context.cacheDir, "khushi_part_${index % 2}.audio")
            f.writeBytes(data)
            main.post {
                if (myGen != generation) { done.countDown(); return@post }
                try {
                    releasePlayer()
                    val mp = MediaPlayer()
                    mp.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    mp.setDataSource(f.absolutePath)
                    mp.setOnCompletionListener { done.countDown() }
                    mp.setOnErrorListener { _, _, _ -> done.countDown(); true }
                    mp.prepare()
                    mp.start()
                    player = mp
                    ok = true
                } catch (e: Exception) {
                    Log.e(TAG, "play failed: ${e.message}")
                    releasePlayer()
                    done.countDown()
                }
            }
            // Safety cap only: MP3 (Edge) is ~6 bytes/ms, PCM ~48 bytes/ms.
            val maxMs = data.size / 5L + 8000L
            val t0 = System.currentTimeMillis()
            while (!done.await(200, TimeUnit.MILLISECONDS)) {
                if (myGen != generation) break
                if (System.currentTimeMillis() - t0 > maxMs) break
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    fun shutdown() {
        stop()
        pool.shutdownNow()
        speakPool.shutdownNow()
        prefetchPool.shutdownNow()
    }
}
