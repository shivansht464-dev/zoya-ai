package com.zoya.ai

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** AI provider settings copied from the Zoya web settings (app-private storage). */
object PhoneAgentConfig {
    private const val PREFS = "zoya_phone_agent"

    data class Cfg(val provider: String, val apiKey: String, val model: String)

    fun save(ctx: Context, provider: String, apiKey: String, model: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("provider", provider)
            .putString("apiKey", apiKey)
            .putString("model", model)
            .apply()
    }

    fun load(ctx: Context): Cfg {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Cfg(
            p.getString("provider", "GEMINI") ?: "GEMINI",
            p.getString("apiKey", "") ?: "",
            p.getString("model", "") ?: ""
        )
    }
}

/** Decides when a sentence is a phone task for the agent. Pure Kotlin, unit tested. */
object AgentTrigger {
    private val explicit = Regex(
        "^\\s*(?:(?:hey|ok|hi)\\s+)?(?:zoya|joya|जोया|ज़ोया)?[\\s,।:]*(?:phone\\s+agent|agent|एजेंट|phone\\s+par|फोन\\s+पर|फ़ोन\\s+पर)[\\s,:।-]+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val openVerb = Regex("(kholo|khol\\s+(?:ke|kar|do)|open|खोलो|खोल\\s+के|खोल\\s+कर)", RegexOption.IGNORE_CASE)
    private val chain = Regex("\\s(?:aur|phir|then|and|uske\\s+baad|और|फिर)\\s", RegexOption.IGNORE_CASE)

    /** "Zoya agent WhatsApp kholo aur Rahul ko hi bhejo" -> "WhatsApp kholo aur Rahul ko hi bhejo". */
    fun explicitGoal(text: String): String? =
        explicit.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 3 }

    /** "YouTube kholo aur Arijit ke gaane chalao": opens an app and does more. */
    fun looksLikeMultiStep(text: String): Boolean =
        openVerb.containsMatchIn(text) && chain.containsMatchIn(" $text ")
}

/** Safety rules the agent cannot override. Pure Kotlin, unit tested. */
object PhoneAgentSafety {
    private val blockedPackages = setOf(
        "com.phonepe.app", "net.one97.paytm", "com.google.android.apps.nbu.paisa.user",
        "in.org.npci.upiapp", "com.mobikwik_new", "com.dreamplug.androidapp",
        "com.sbi.lotusintouch", "com.sbi.upi", "com.csam.icici.bank.imobile", "com.snapwork.hdfc",
        "com.axis.mobile", "com.msf.kbank.mobile", "com.google.android.apps.walletnfcrel"
    )
    private val blockedPackageWords = Regex("bank|upi|wallet|paisa|payment", RegexOption.IGNORE_CASE)

    private val alwaysBlocked = Regex(
        "\\b(pay|pay now|payment|buy|buy now|purchase|place order|checkout|send money|transfer money|money transfer|bank transfer|upi|factory reset|erase all|uninstall)\\b|भुगतान|खरीदें",
        RegexOption.IGNORE_CASE
    )
    private val sendLabel = Regex("\\b(send|post|share|submit|publish|tweet)\\b|भेजें|भेजो", RegexOption.IGNORE_CASE)
    private val sendGoal = Regex("bhej|send|message|msg|reply|post|share|submit|likh|भेज|मैसेज|शेयर", RegexOption.IGNORE_CASE)
    private val deleteLabel = Regex("\\b(delete|remove|clear all|clear data)\\b|हटाएं|मिटाएं", RegexOption.IGNORE_CASE)
    private val deleteGoal = Regex("delete|remove|hata|mita|clear|हटा|मिटा", RegexOption.IGNORE_CASE)
    private val callLabel = Regex("\\b(call|voice call|video call|dial)\\b|कॉल", RegexOption.IGNORE_CASE)
    private val callGoal = Regex("call|phone kar|phone lagao|dial|कॉल|फोन कर|फोन लगा", RegexOption.IGNORE_CASE)

    fun isBlockedPackage(pkg: String): Boolean =
        pkg.isNotEmpty() && (pkg in blockedPackages || blockedPackageWords.containsMatchIn(pkg))

    /** Null when the tap is allowed, otherwise a short Hinglish reason. */
    fun tapBlockReason(label: String, goal: String): String? {
        val l = label.trim()
        if (l.isEmpty()) return null
        if (alwaysBlocked.containsMatchIn(l)) return "\"$l\" jaisa payment/purchase/reset step main nahi dabaungi, ye aap khud karein."
        if (deleteLabel.containsMatchIn(l) && !deleteGoal.containsMatchIn(goal)) return "\"$l\" se kuch delete ho sakta hai, aapne ye nahi kaha tha."
        if (sendLabel.containsMatchIn(l) && !sendGoal.containsMatchIn(goal)) return "\"$l\" dabane se kuch bhej/post ho jayega, aapne ye nahi kaha tha."
        if (callLabel.containsMatchIn(l) && !callGoal.containsMatchIn(goal)) return "\"$l\" se call lag jayegi, aapne call ko nahi kaha tha."
        return null
    }
}

/**
 * AI phone agent: reads the current screen, asks the AI for the single next
 * step, does it, and repeats until the task is done, needs the user, or is
 * stopped ("stop" / "band karo"). Runs on its own thread; UI actions run on
 * the main thread through ZoyaScreenService.
 */
object ZoyaPhoneAgent {
    private const val TAG = "ZoyaAgent"
    private const val MAX_STEPS = 30

    @Volatile var running = false
        private set
    @Volatile private var stopRequested = false
    private val main = Handler(Looper.getMainLooper())

    private const val SYSTEM = """You are Zoya Phone Agent. You control the owner's Android phone through accessibility, one step at a time.
Each turn you get the user's goal, your previous steps, and the current screen as a numbered list of UI elements: [index] Type "label" (abilities) @x,y.
Reply with ONLY one JSON object for the single next action, with a short "reason":
{"reason":"...","action":"tap","index":N}
{"reason":"...","action":"long_press","index":N}
{"reason":"...","action":"type","index":N,"text":"...","submit":false}   (index of an editable field; submit=true presses enter/search)
{"reason":"...","action":"scroll","direction":"down"}   (down, up, left or right)
{"reason":"...","action":"open_app","app":"WhatsApp"}
{"reason":"...","action":"back"} / "home" / "recents" / "notifications" / "quick_settings"
{"reason":"...","action":"wait"}   (screen is still loading)
{"reason":"...","action":"done","message":"short Hinglish summary for the user"}
{"reason":"...","action":"ask_user","message":"short Hinglish question or problem"}
Rules:
- To use an app, prefer open_app over hunting for its icon.
- Use only indices from the CURRENT screen list.
- Never type passwords, PINs or OTPs; never make payments or purchases; never delete data, change security settings or grant permissions. Use ask_user instead.
- Only send messages, post, share or call when the goal clearly asks for it, and send exactly what the user asked.
- If you need information the user did not give (which contact, what text), use ask_user.
- If the screen did not change after your last action, try a different approach. Do not repeat the same failing action.
- When the goal is achieved, use done. Keep "message" in Hinglish, under 25 words."""

    /** Starts the agent. Returns null on success, or a Hinglish error. */
    fun start(ctx: Context, goal: String): String? {
        if (running) return "Main pehle se ek kaam kar rahi hoon. Rokne ke liye 'stop' bolo."
        val cfg = PhoneAgentConfig.load(ctx)
        if (cfg.apiKey.isBlank()) return "Phone agent ke liye Zoya Settings mein Gemini ya OpenAI API key daalo."
        if (ZoyaScreenService.instance == null) return "Settings > Accessibility mein 'Zoya Screen Control' ON karo."
        running = true
        stopRequested = false
        val app = ctx.applicationContext
        Thread({
            try {
                loop(app, cfg, goal.trim())
            } catch (e: Exception) {
                Log.e(TAG, "agent failed", e)
                report(app, "error", "Kaam beech mein ruk gaya: ${e.message ?: "error"}")
            } finally {
                running = false
            }
        }, "zoya-phone-agent").start()
        return null
    }

    fun stop() { stopRequested = true }

    private fun loop(ctx: Context, cfg: PhoneAgentConfig.Cfg, goal: String) {
        report(ctx, "start", "Kaam shuru: $goal")
        val history = mutableListOf<String>()
        var lastScreen = ""
        var sameCount = 0
        for (step in 1..MAX_STEPS) {
            if (stopRequested) { report(ctx, "stopped", "Theek hai, kaam rok diya."); return }
            val svc = ZoyaScreenService.instance
            if (svc == null) { report(ctx, "error", "Zoya Screen Control band ho gaya, Accessibility mein ON karo."); return }
            val snap = onMain { svc.agentSnapshot() }
            if (snap == null) { report(ctx, "error", "Screen padh nahi paayi."); return }
            if (PhoneAgentSafety.isBlockedPackage(snap.pkg)) {
                report(ctx, "blocked", "${snap.appName} payment/banking app hai. Suraksha ke liye yahan aap khud kaam karein.")
                return
            }
            if (snap.text == lastScreen) sameCount++ else sameCount = 0
            lastScreen = snap.text

            val prompt = buildString {
                append("Goal: ").append(goal).append('\n')
                append("Step: ").append(step).append(" of ").append(MAX_STEPS).append('\n')
                append("Previous steps:\n")
                if (history.isEmpty()) append("(none)\n") else history.takeLast(12).forEach { append(it).append('\n') }
                if (sameCount >= 1) append("WARNING: the screen did not change after your last action. Try something different.\n")
                append("Current app: ").append(snap.appName).append(" (").append(snap.pkg).append(")\n")
                append("Screen elements:\n").append(snap.text.ifBlank { "(no readable elements)" })
            }
            val raw = callLlm(cfg, prompt)
            if (stopRequested) { report(ctx, "stopped", "Theek hai, kaam rok diya."); return }
            val act = parseAction(raw)
            if (act == null) { history.add("step $step: (AI reply was not valid JSON, reply with one JSON object)"); continue }
            val name = act.optString("action").lowercase().trim()
            when (name) {
                "done" -> { report(ctx, "done", act.optString("message").ifBlank { "Kaam ho gaya." }); return }
                "ask_user", "fail" -> { report(ctx, "ask", act.optString("message").ifBlank { "Mujhe aapki madad chahiye." }); return }
            }
            val result = perform(svc, snap, act, goal)
            val brief = JSONObject(act.toString()).apply { remove("reason") }.toString().take(160)
            history.add("step $step: $brief -> $result")
            Log.i(TAG, "step $step $brief -> $result")
            if (result.startsWith("BLOCKED")) { report(ctx, "blocked", result.removePrefix("BLOCKED: ")); return }
            report(ctx, "step", "Step $step: " + act.optString("reason").ifBlank { name }.take(60))
            Thread.sleep(
                when (name) {
                    "wait" -> 2500L
                    "open_app" -> 2200L
                    else -> 1400L
                }
            )
        }
        report(ctx, "ask", "$MAX_STEPS steps ho gaye par kaam poora nahi hua. Ek baar aap dekh lo.")
    }

    private fun perform(svc: ZoyaScreenService, snap: ZoyaScreenService.AgentSnapshot, a: JSONObject, goal: String): String {
        val name = a.optString("action").lowercase().trim()
        val node: AccessibilityNodeInfo? = snap.nodes.getOrNull(a.optInt("index", -1))
        fun ok(b: Boolean) = if (b) "OK" else "FAILED"
        return onMain {
            when (name) {
                "tap", "click" -> {
                    if (node == null) "FAILED: index not on screen"
                    else PhoneAgentSafety.tapBlockReason(svc.agentLabel(node), goal)?.let { "BLOCKED: $it" }
                        ?: ok(svc.agentTap(node))
                }
                "long_press" -> {
                    if (node == null) "FAILED: index not on screen"
                    else PhoneAgentSafety.tapBlockReason(svc.agentLabel(node), goal)?.let { "BLOCKED: $it" }
                        ?: ok(svc.agentLongPress(node))
                }
                "type" -> {
                    val text = a.optString("text")
                    if (text.isBlank()) "FAILED: empty text"
                    else if (svc.agentType(node, text, a.optBoolean("submit", false))) "OK"
                    else "FAILED: no editable field, tap the text box first"
                }
                "scroll" -> {
                    val dir = when (a.optString("direction").lowercase()) {
                        "up" -> ScreenCommand.Dir.UP
                        "left" -> ScreenCommand.Dir.LEFT
                        "right" -> ScreenCommand.Dir.RIGHT
                        else -> ScreenCommand.Dir.DOWN
                    }
                    ok(svc.agentScroll(dir))
                }
                "open_app" -> {
                    val app = a.optString("app").trim()
                    if (app.isEmpty()) "FAILED: app name missing"
                    else if (AppLauncher.open(svc, app)) "OK" else "FAILED: app '$app' not installed"
                }
                "back" -> ok(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                "home" -> ok(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                "recents" -> ok(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS))
                "notifications" -> ok(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS))
                "quick_settings" -> ok(svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS))
                "wait" -> "OK"
                else -> "FAILED: unknown action '$name'"
            }
        } ?: "FAILED: action timed out"
    }

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var out: T? = null
        main.post {
            try { out = block() } catch (e: Exception) { Log.e(TAG, "main op failed: ${e.message}") } finally { latch.countDown() }
        }
        latch.await(6, TimeUnit.SECONDS)
        return out
    }

    private fun parseAction(raw: String): JSONObject? {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try { JSONObject(raw.substring(s, e + 1)) } catch (_: Exception) { null }
    }

    // ----- AI calls (same provider and key as Zoya chat) -----
    private fun callLlm(cfg: PhoneAgentConfig.Cfg, prompt: String): String =
        if (cfg.provider.equals("OPENAI", ignoreCase = true)) openAi(cfg, prompt) else gemini(cfg, prompt)

    private fun gemini(cfg: PhoneAgentConfig.Cfg, prompt: String): String {
        val models = listOf(cfg.model, "gemini-2.5-flash", "gemini-2.5-flash-lite").filter { it.isNotBlank() }.distinct()
        var lastErr = "Gemini error"
        for (m in models) {
            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                .put("generationConfig", JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"))
            val (code, text) = post(
                "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                body.toString(), mapOf("x-goog-api-key" to cfg.apiKey)
            )
            if (code in 200..299) {
                val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
                val sb = StringBuilder()
                for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                return sb.toString()
            }
            lastErr = "Gemini $code"
            if (code != 404 && code != 400 && code != 403) break
        }
        throw IllegalStateException("$lastErr (API key / model check karo)")
    }

    private fun openAi(cfg: PhoneAgentConfig.Cfg, prompt: String): String {
        val body = JSONObject()
            .put("model", "gpt-4o-mini")
            .put("temperature", 0.2)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", SYSTEM))
                .put(JSONObject().put("role", "user").put("content", prompt)))
        val (code, text) = post(
            "https://api.openai.com/v1/chat/completions", body.toString(),
            mapOf("Authorization" to "Bearer ${cfg.apiKey}")
        )
        if (code !in 200..299) throw IllegalStateException("OpenAI $code (API key check karo)")
        return JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
            ?.optJSONObject("message")?.optString("content").orEmpty()
    }

    private fun post(url: String, body: String, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 45000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Pair(code, text)
        } finally {
            c.disconnect()
        }
    }

    private fun report(ctx: Context, status: String, msg: String) {
        Log.i(TAG, "$status: $msg")
        main.post {
            Toast.makeText(ctx, "Zoya: $msg", if (status == "step") Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            MainActivity.agentUpdate(status, msg)
        }
    }
}
