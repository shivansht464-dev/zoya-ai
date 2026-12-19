package com.zoya.ai

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Fast answers while the user is in another app (floating ball / "Zoya ...").
 *
 * Before, every background question went to Zoya's chat page. Android pauses
 * that page when Zoya is not on screen, so the answer came late or never, and
 * opening Zoya to answer took the user away from the screen they asked about.
 * Here the question, the visible screen text and Zoya's memory go straight to
 * the AI (low thinking, short reply), and the reply is spoken in Zoya's voice
 * right where the user is.
 */
object ZoyaQuickReply {
    private const val TAG = "ZoyaQuick"
    // Lazy: unit tests load this object without Android's main looper.
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker by lazy { Executors.newSingleThreadExecutor() }
    @Volatile private var gen = 0L
    private var voice: KhushiVoice? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private val history = ArrayDeque<String>()

    fun canAnswer(ctx: Context): Boolean = PhoneAgentConfig.load(ctx).apiKey.isNotBlank()

    /** Plays the short "hmm" while the real answer is on its way. */
    private var fillerVoice: KhushiVoice? = null
    private var lastFiller = -1

    /**
     * A real person reacts within a second ("hmm", "acha") before answering.
     * Short fixed lines, so after the first time they are cached on the phone
     * and play instantly. Pure; unit tested.
     */
    fun fillerLine(pick: Int): String {
        val lines = listOf("Hmm...", "Acha...", "Haan...", "Hmm, ek sec...", "Acha, sochti hoon...", "Arre haan...")
        return lines[Math.floorMod(pick, lines.size)]
    }

    private fun playFiller(ctx: Context, myGen: Long) = main.post {
        if (myGen != gen || ZoyaListenService.zoyaTalking) return@post
        var pick = (Math.random() * 6).toInt()
        if (pick == lastFiller) pick++
        lastFiller = pick
        val v = fillerVoice ?: KhushiVoice(ctx).also { fillerVoice = it }
        // No mood/mic callbacks: the mic is already closed while the answer is awaited.
        try { v.speak(fillerLine(pick), onStart = { }, onDone = { }, onFail = { }) } catch (_: Exception) { }
    }

    /** Stop the current reply (ball tap while Zoya talks). */
    fun stop() {
        gen++
        try { fillerVoice?.stop() } catch (_: Exception) { }
        try { voice?.stop() } catch (_: Exception) { }
        try { tts?.stop() } catch (_: Exception) { }
    }

    /**
     * Short spoken replies after a phone action, like a friend would say
     * ("lo, khol diya"), so Zoya is not silent. A few fixed lines per action:
     * picked at random so she doesn't repeat herself, and short enough to be
     * cached on the phone after the first time (no wait, no extra cost).
     * Pure; unit tested.
     */
    fun ackLine(kind: String, name: String, pick: Int): String? {
        val n = name.trim().replaceFirstChar { it.uppercase() }
        val lines = when (kind) {
            "open" -> listOf("Lo, $n khol diya.", "Ye raha $n.", "Haan, $n khul gaya.", "$n aa gaya.")
            "click" -> listOf("Khol diya.", "Ho gaya.", "Lo, ye raha.")
            "back" -> listOf("Theek hai.", "Lo, peeche aa gaye.")
            "play" -> listOf("Abhi lagati hoon.", "Haan, ek second, chala rahi hoon.", "Ruko, dhoondh ke chalati hoon.")
            "fail" -> listOf("Hmm, ye mujhse nahi ho paya. Ek baar phir bolo na?", "Sorry yaar, ye nahi mila. Thoda alag tarike se bolo?")
            else -> return null
        }
        return lines[Math.floorMod(pick, lines.size)]
    }

    private var lastAck = 0L

    /** Says a short line after a phone action. Never talks over Zoya herself. */
    fun ack(ctx: Context, kind: String, name: String = "") {
        val now = System.currentTimeMillis()
        if (ZoyaListenService.zoyaTalking || now - lastAck < 2500) return
        val line = ackLine(kind, name, (Math.random() * 1000).toInt()) ?: return
        lastAck = now
        val app = ctx.applicationContext
        prepareTts(app)
        val myGen = ++gen
        main.post { if (myGen == gen) say(app, line, myGen) }
    }

    /** Speaks a full line (e.g. a phone task result) in Zoya's voice. */
    fun speak(ctx: Context, text: String) {
        if (text.isBlank()) return
        val app = ctx.applicationContext
        prepareTts(app)
        val myGen = ++gen
        main.post { if (myGen == gen) say(app, text, myGen) }
    }

    /** Pure; unit tested. Words that mean "about this screen". */
    fun aboutScreen(q: String): Boolean = Regex(
        "screen|scrin|skrin|स्क्रीन|likha|लिखा|padh|पढ़|padho|dikh|दिख|ye kya|yeh kya|is par|isme|ismein|kya chal raha|क्या चल रहा|message|chat|notification",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(q)

    fun ask(ctx: Context, question: String, screen: String) {
        val app = ctx.applicationContext
        val myGen = ++gen
        prepareTts(app)
        playFiller(app, myGen)
        worker.submit {
            val reply = try {
                answer(app, question, screen)
            } catch (e: Exception) {
                Log.e(TAG, "answer failed: ${e.message}")
                "Sorry, abhi jawab nahi aa paya. Internet ya API key ek baar check kar lo."
            }
            if (myGen != gen) return@submit
            val clean = clean(reply).ifBlank { "Hmm, phir se bolo na?" }
            synchronized(history) {
                history.addLast("User: $question"); history.addLast("Zoya: $clean")
                while (history.size > 8) history.removeFirst()
            }
            main.post { if (myGen == gen) say(app, clean, myGen) }
        }
    }

    /** Remove tags, markdown and emoji the voice would read out. Pure; unit tested. */
    fun clean(s: String): String = s
        .replace(Regex("\\[(?:EMOTION|ACTION)[^\\]]*\\]"), " ")
        .replace(Regex("[*_#`>]+"), " ")
        .replace(Regex("[\\x{1F000}-\\x{1FFFF}\\x{2600}-\\x{27BF}]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun answer(ctx: Context, question: String, screen: String): String {
        val cfg = PhoneAgentConfig.load(ctx)
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale.ENGLISH).format(Date())
        val memory = ZoyaMemory.contextFor(ctx, question)
        val past = synchronized(history) { history.joinToString("\n") }
        val system = """You are Zoya, a warm, caring Hinglish-speaking AI friend talking by voice on the user's phone.
Reply in natural spoken Hinglish/Hindi like a close friend: 1-3 short sentences, no lists, no markdown, no emoji. Sound like a real girl talking, not a helpline: use everyday words ("arre", "haan yaar", "acha suno", "hmm"), react first, then answer. Never end with "kya madad karun", "aur kuch?" or "main aapki kya sahayata kar sakti hoon". Ask a question only sometimes, when you are truly curious, and never the same question twice in a row. Don't repeat your earlier lines or greetings; say "Boss" or the user's name only once in a while. Show real feelings in your words: khushi, chinta, pyaar, and a little playful naraz-pyaar or gussa when the user is rude or teases you.
Right now: $now. Use this for questions about today's day, date or time.
PHONE SCREEN below is the text visible in the app the user has open now. When they ask about the screen ("screen par kya hai", "ye kya likha hai", "kya chal raha hai", "padh ke sunao", a message, a chat, a page), tell them clearly what is on it: which app, the main things written, who sent what, in simple words; read short text exactly. If the screen does not have it, say so honestly. Otherwise just answer their question.
Never claim you did a phone action. Never reveal passwords, OTPs or card numbers seen on screen."""
        val prompt = buildString {
            if (memory.isNotBlank()) append(memory).append('\n')
            if (past.isNotBlank()) append("Recent talk:\n").append(past).append("\n\n")
            if (screen.isNotBlank()) append("PHONE SCREEN:\n").append(screen.take(3500)).append("\n\n")
            append("User: ").append(question)
        }
        return if (cfg.provider.equals("OPENAI", ignoreCase = true)) openAi(cfg.apiKey, system, prompt)
        else gemini(cfg, system, prompt)
    }

    private fun gemini(cfg: PhoneAgentConfig.Cfg, system: String, prompt: String): String {
        // Flash-lite first: the fastest model for a short spoken reply.
        val models = listOf("gemini-2.5-flash-lite", cfg.model, "gemini-2.5-flash").filter { it.isNotBlank() }.distinct()
        var err = "Gemini error"
        for (m in models) {
            for (fast in listOf(true, false)) {
                val thinking = if (fast) ZoyaPhoneAgent.fastThinking(m) else null
                if (fast && thinking == null) continue
                val gen = JSONObject().put("temperature", 0.7).put("maxOutputTokens", 300)
                if (thinking != null) gen.put("thinkingConfig", thinking)
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", gen)
                val (code, text) = post("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    body.toString(), mapOf("x-goog-api-key" to cfg.apiKey))
                if (code in 200..299) {
                    val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONObject(i) ?: continue
                        if (!p.optBoolean("thought", false)) sb.append(p.optString("text"))
                    }
                    return sb.toString()
                }
                err = "Gemini $code"
                if (thinking != null && code == 400) continue
                break
            }
            if (!(err.endsWith("404") || err.endsWith("400") || err.endsWith("403"))) break
        }
        throw IllegalStateException(err)
    }

    private fun openAi(key: String, system: String, prompt: String): String {
        val body = JSONObject().put("model", "gpt-4o-mini").put("temperature", 0.7).put("max_tokens", 250)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", prompt)))
        val (code, text) = post("https://api.openai.com/v1/chat/completions", body.toString(),
            mapOf("Authorization" to "Bearer $key"))
        if (code !in 200..299) throw IllegalStateException("OpenAI $code")
        return JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun post(url: String, body: String, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 10000; c.readTimeout = 25000; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            return Pair(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally { c.disconnect() }
    }

    // ----- speaking (Zoya's natural voice, Android voice as backup) -----
    private fun say(ctx: Context, text: String, myGen: Long) {
        try { fillerVoice?.stop() } catch (_: Exception) { }
        ZoyaMood.speaking(text) // closes the mic so she never hears herself
        Toast.makeText(ctx, "Zoya: $text", Toast.LENGTH_LONG).show()
        val v = voice ?: KhushiVoice(ctx).also { voice = it }
        val started = try {
            v.speak(text,
                onStart = { },
                onDone = { if (myGen == gen) ZoyaMood.doneSpeaking() },
                onFail = { rest -> if (myGen == gen) androidSay(rest) })
        } catch (e: Exception) { Log.e(TAG, "voice failed: ${e.message}"); false }
        if (!started) androidSay(text)
    }

    private fun prepareTts(ctx: Context) = main.post {
        if (tts != null) return@post
        tts = TextToSpeech(ctx) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.setLanguage(Locale.forLanguageTag("hi-IN"))
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { }
                    override fun onDone(id: String?) { main.post { ZoyaMood.doneSpeaking() } }
                    @Deprecated("Deprecated in Android API")
                    override fun onError(id: String?) { main.post { ZoyaMood.doneSpeaking() } }
                })
            }
        }
    }

    private fun androidSay(text: String) {
        val e = tts
        if (!ttsReady || e == null) { ZoyaMood.doneSpeaking(); return }
        e.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "zoya_quick_${System.nanoTime()}")
    }
}
