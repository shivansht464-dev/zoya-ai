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

    private val question = Regex(
        "\\b(kya|kyaa|kaun|kon|kaise|kese|kab|kyu|kyun|kyon|kitna|kitne|kitni|kaha|kahan|batao|bataiye|bata do|samjhao|samjha do|suno|what|why|how|when|who|where|tell me|joke|kahani|kavita|shayari)\\b|क्या|कौन|कैसे|कब|क्यों|कितन|कहाँ|कहां|बताओ|बता दो|समझाओ",
        RegexOption.IGNORE_CASE
    )
    private val action = Regex(
        "\\b(kholo|khol\\s+do|open|chalao|chala\\s+do|play|search|dhoondo|dhundo|bhejo|bhej\\s+do|send|call|dial|lagao|laga\\s+do|dabao|click|tap|scroll|select|on\\s+karo|on\\s+kar\\s+do|off\\s+karo|off\\s+kar\\s+do|chalu\\s+karo|band\\s+karo|band\\s+kar\\s+do|badhao|badha\\s+do|ghatao|kam\\s+karo|kam\\s+kar\\s+do|set\\s+karo|type\\s+karo|likh\\s+do|delete|share|download|install|subscribe|like\\s+karo|follow\\s+karo|reply|record|photo\\s+(?:lo|khicho|kheencho)|selfie|alarm|timer|reminder|torch|flashlight|wifi|wi-fi|bluetooth|hotspot|volume|brightness)\\b|खोलो|चलाओ|भेजो|लगाओ|दबाओ|बढ़ाओ|घटाओ|चालू|बंद करो|सर्च|कॉल",
        RegexOption.IGNORE_CASE
    )

    /** After a ball tap: "wifi on karo", "volume badhao", "insta pe reels dikhao" -> phone task, not chat. Pure; unit tested. */
    fun looksLikeAction(text: String): Boolean {
        val t = text.trim()
        return t.length >= 4 && action.containsMatchIn(t) && !question.containsMatchIn(t)
    }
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
 * step, does it, verifies the screen changed, and repeats until the task is
 * done, needs the user, or is stopped ("stop" / "band karo").
 *
 * Speed: simple chains ("WhatsApp kholo aur Rahul par click karo") and tasks
 * it has done before (learned shortcuts) run as scripts without any AI call;
 * the AI only takes over if a script step fails. Runs on its own thread; UI
 * actions run on the main thread through ZoyaScreenService.
 */
object ZoyaPhoneAgent {
    private const val TAG = "ZoyaAgent"
    private const val MAX_STEPS = 30

    @Volatile var running = false
        private set
    @Volatile private var stopRequested = false
    private val main = Handler(Looper.getMainLooper())

    private const val SYSTEM = """You are Zoya Phone Agent. You control the owner's Android phone through accessibility, one step at a time.
Each turn you get the user's goal, facts about the owner, your previous steps (with whether the screen changed), and the current screen as a numbered list of UI elements: [index] Type "label" (abilities) @x,y.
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
- To use an app, prefer open_app over hunting for its icon. To find something, prefer the app's search box (type with submit=true) over long scrolling.
- Use only indices from the CURRENT screen list.
- Use the owner facts to resolve people and places ("mummy" may be saved under her name). Never invent facts.
- Never type passwords, PINs or OTPs; never make payments or purchases; never delete data, change security settings or grant permissions. Use ask_user instead.
- Only send messages, post, share or call when the goal clearly asks for it, and send exactly what the user asked.
- If you need information the user did not give (which contact, what text), use ask_user.
- After each step check the new screen: did it do what you expected? If "screen changed: NO", try a different approach. Do not repeat a failing action.
- When the goal is achieved and visible on screen, use done. Keep "message" in Hinglish, under 25 words."""

    /** Why the agent cannot take [goal] right now, or null when it can. */
    fun cannotRun(ctx: Context, goal: String): String? {
        if (running) return "Main pehle se ek kaam kar rahi hoon. Rokne ke liye 'stop' bolo."
        if (ZoyaScreenService.instance == null) return "Settings > Accessibility mein 'Zoya Screen Control' ON karo."
        val hasKey = PhoneAgentConfig.load(ctx).apiKey.isNotBlank()
        if (!hasKey && RoutineStore.learned(ctx, goal) == null && QuickPlan.plan(goal) == null)
            return "Phone agent ke liye Zoya Settings mein Gemini ya OpenAI API key daalo."
        return null
    }

    /** Starts the agent. Returns null on success, or a Hinglish error. */
    fun start(ctx: Context, goal: String): String? {
        val g = goal.trim()
        cannotRun(ctx, g)?.let { return it }
        val app = ctx.applicationContext
        val learned = RoutineStore.learned(app, g)
        val script = learned ?: QuickPlan.plan(g)
        launch(app, g) { loop(app, PhoneAgentConfig.load(app), g, script, learned != null) }
        return null
    }

    /** Runs a saved routine; AI steps / failures go to the AI agent when a key is set. */
    fun startSteps(ctx: Context, title: String, steps: List<Step>): String? {
        if (steps.isEmpty()) return "Is routine mein koi step nahi hai."
        if (running) return "Main pehle se ek kaam kar rahi hoon. Rokne ke liye 'stop' bolo."
        if (ZoyaScreenService.instance == null) return "Settings > Accessibility mein 'Zoya Screen Control' ON karo."
        val app = ctx.applicationContext
        val goal = "$title: " + steps.mapNotNull { RoutineScript.line(it) }.joinToString("; ")
        launch(app, goal) { loop(app, PhoneAgentConfig.load(app), goal, steps, false, title) }
        return null
    }

    private fun launch(app: Context, goal: String, work: () -> Unit) {
        running = true
        stopRequested = false
        Thread({
            try {
                work()
            } catch (e: Exception) {
                Log.e(TAG, "agent failed", e)
                report(app, "error", "Kaam beech mein ruk gaya: ${e.message ?: "error"}")
            } finally {
                running = false
            }
        }, "zoya-phone-agent").start()
    }

    fun stop() { stopRequested = true }

    private fun loop(ctx: Context, cfg: PhoneAgentConfig.Cfg, goal: String, script: List<Step>?, fromLearned: Boolean, title: String? = null) {
        report(ctx, "start", "Kaam shuru: ${title ?: goal}")
        val history = mutableListOf<String>()
        val trace = mutableListOf<Step>()
        var learnable = title == null

        // ---- Fast path: run the script without AI, verifying each step ----
        if (script != null) {
            val out = RoutineRunner.run(ctx, script, goal, { stopRequested }) { report(ctx, "step", it) }
            if (stopRequested) { report(ctx, "stopped", "Theek hai, kaam rok diya."); return }
            if (out.ok) {
                report(ctx, "done", if (title != null) "$title poora ho gaya." else "Ho gaya! (${script.size} steps, bina AI ke)")
                return
            }
            if (out.blocked) { report(ctx, "blocked", out.message); return }
            if (fromLearned) RoutineStore.forgetLearned(ctx, goal)
            if (cfg.apiKey.isBlank()) {
                report(ctx, "ask", "${out.message}. AI se aage karne ke liye Settings mein API key daalo.")
                return
            }
            trace.addAll(script.take(out.doneSteps))
            script.take(out.doneSteps).forEach { history.add("script: ${RoutineScript.line(it) ?: it} -> OK") }
            history.add(
                if (out.needsAgent != null) "Now do this part yourself: ${out.needsAgent}" +
                    script.drop(out.doneSteps + 1).mapNotNull { RoutineScript.line(it) }.let { if (it.isEmpty()) "" else ". Then: " + it.joinToString("; ") }
                else "script failed: ${out.message}. Continue the goal from the current screen."
            )
            if (out.needsAgent != null) learnable = false
        }

        val memory = ZoyaMemory.contextFor(ctx, goal)
        var lastScreen = ""
        var sameCount = 0
        // ---- Brain: plan first, then act, verify, and recover from failures ----
        var plan: List<String> = emptyList()
        var doneWhen = ""
        fun makePlan(note: String) {
            val svc0 = ZoyaScreenService.instance ?: return
            val s0 = RoutineRunner.onMain { svc0.agentSnapshot() } ?: return
            val p = try {
                parsePlan(callLlm(cfg, buildString {
                    append("Goal: ").append(goal).append('\n')
                    if (memory.isNotBlank()) append(memory)
                    if (note.isNotEmpty()) append(note).append('\n')
                    append("Current app: ").append(s0.appName).append('\n')
                    append("Screen elements:\n").append(s0.text.take(3000))
                }, PLANNER))
            } catch (e: Exception) { Log.w(TAG, "plan failed: ${e.message}"); null } ?: return
            plan = p.first; doneWhen = p.second
            report(ctx, "plan", "Plan: " + plan.take(4).joinToString(" → ").take(140))
        }
        makePlan("")
        var failStreak = 0
        var recoveries = 0
        var rejections = 0
        for (step in 1..MAX_STEPS) {
            if (stopRequested) { report(ctx, "stopped", "Theek hai, kaam rok diya."); return }
            val svc = ZoyaScreenService.instance
            if (svc == null) { report(ctx, "error", "Zoya Screen Control band ho gaya, Accessibility mein ON karo."); return }
            val snap = RoutineRunner.onMain { svc.agentSnapshot() }
            if (snap == null) { report(ctx, "error", "Screen padh nahi paayi."); return }
            if (PhoneAgentSafety.isBlockedPackage(snap.pkg)) {
                report(ctx, "blocked", "${snap.appName} payment/banking app hai. Suraksha ke liye yahan aap khud kaam karein.")
                return
            }
            if (snap.text == lastScreen) sameCount++ else sameCount = 0
            lastScreen = snap.text

            val prompt = buildString {
                append("Goal: ").append(goal).append('\n')
                if (memory.isNotBlank()) append(memory)
                if (plan.isNotEmpty()) {
                    append("Plan (follow it, adapt if the screen differs):\n")
                    plan.forEachIndexed { i, p -> append(i + 1).append(". ").append(p).append('\n') }
                    if (doneWhen.isNotEmpty()) append("Finished when: ").append(doneWhen).append('\n')
                }
                append("Step: ").append(step).append(" of ").append(MAX_STEPS).append('\n')
                append("Previous steps:\n")
                if (history.isEmpty()) append("(none)\n") else history.takeLast(10).forEach { append(it).append('\n') }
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
                "done" -> {
                    // Verify: check the real screen before telling the user it is done.
                    if (rejections < 2 && cfg.apiKey.isNotBlank()) {
                        val verdict = try {
                            parseVerdict(callLlm(cfg, buildString {
                                append("Goal: ").append(goal).append('\n')
                                if (doneWhen.isNotEmpty()) append("Success check: ").append(doneWhen).append('\n')
                                append("Current app: ").append(snap.appName).append('\n')
                                append("Screen elements:\n").append(snap.text.take(4000))
                            }, VERIFIER))
                        } catch (_: Exception) { null }
                        if (verdict != null && !verdict.first) {
                            rejections++
                            history.add("step $step: you said done, but the CHECK says not finished: ${verdict.second.ifBlank { "goal not visible" }}. Continue.")
                            report(ctx, "step", "Check: abhi poora nahi hua, phir se koshish…")
                            continue
                        }
                    }
                    if (learnable && trace.isNotEmpty() && trace.size <= 20) RoutineStore.saveLearned(ctx, goal, trace)
                    report(ctx, "done", act.optString("message").ifBlank { "Kaam ho gaya." })
                    return
                }
                "ask_user", "fail" -> { report(ctx, "ask", act.optString("message").ifBlank { "Mujhe aapki madad chahiye." }); return }
            }
            val before = RoutineRunner.signature()
            val node: AccessibilityNodeInfo? = snap.nodes.getOrNull(act.optInt("index", -1))
            val nodeLabel = node?.let { n -> RoutineRunner.onMain { svc.agentLabel(n) } }.orEmpty()
            val result = perform(svc, snap, act, goal)
            if (result.startsWith("BLOCKED")) { report(ctx, "blocked", result.removePrefix("BLOCKED: ")); return }

            // Verify instead of sleeping a fixed time: continue as soon as the screen settles.
            val changed = when {
                !result.startsWith("OK") -> false
                name == "wait" -> { Thread.sleep(1500); true }
                else -> RoutineRunner.waitForChange(before, if (name == "open_app") 4000L else 2500L) { stopRequested }
            }
            val brief = JSONObject(act.toString()).apply { remove("reason") }.toString().take(160)
            history.add("step $step: $brief -> $result; screen changed: ${if (changed) "yes" else "NO"}")
            Log.i(TAG, "step $step $brief -> $result changed=$changed")
            // Retry with a new approach after repeated failures.
            if (!changed && name != "wait") failStreak++ else failStreak = 0
            if (failStreak >= 3) {
                failStreak = 0
                recoveries++
                if (recoveries > 3) { report(ctx, "ask", "Kai tareeke try kiye par ye kaam nahi ho raha. Ek baar aap dekh lo."); return }
                history.add("RECOVERY: 3 steps in a row did nothing. Went back one screen. Use a completely different approach.")
                RoutineRunner.onMain { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
                Thread.sleep(900)
                report(ctx, "step", "Ye tareeka nahi chala, doosra try kar rahi hoon…")
                makePlan("Previous attempt failed (${history.takeLast(3).joinToString(" | ").take(400)}). Make a different plan.")
            }
            if (result.startsWith("OK")) {
                val learned = toStep(name, act, nodeLabel)
                if (learned == null) { if (name != "wait") learnable = false } else trace.add(learned)
            }
            report(ctx, "step", "Step $step: " + act.optString("reason").ifBlank { name }.take(60))
        }
        report(ctx, "ask", "$MAX_STEPS steps ho gaye par kaam poora nahi hua. Ek baar aap dekh lo.")
    }

    /** Agent action -> replayable script step (labels, not screen indices). */
    private fun toStep(name: String, a: JSONObject, label: String): Step? = when (name) {
        "open_app" -> a.optString("app").takeIf { it.isNotBlank() }?.let { Step.Open(it) }
        "tap", "click" -> label.takeIf { it.isNotBlank() && it.length <= 60 && !it.contains("password") && !it.endsWith("...") }?.let { Step.Tap(listOf(it)) }
        "type" -> a.optString("text").takeIf { it.isNotBlank() }?.let { Step.TypeText(it, a.optBoolean("submit", false)) }
        "scroll" -> Step.Scroll(when (a.optString("direction").lowercase()) {
            "up" -> ScreenCommand.Dir.UP; "left" -> ScreenCommand.Dir.LEFT; "right" -> ScreenCommand.Dir.RIGHT; else -> ScreenCommand.Dir.DOWN
        })
        "back" -> Step.Back
        "home" -> Step.Home
        else -> null
    }

    private fun perform(svc: ZoyaScreenService, snap: ZoyaScreenService.AgentSnapshot, a: JSONObject, goal: String): String {
        val name = a.optString("action").lowercase().trim()
        val node: AccessibilityNodeInfo? = snap.nodes.getOrNull(a.optInt("index", -1))
        fun ok(b: Boolean) = if (b) "OK" else "FAILED"
        return RoutineRunner.onMain {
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

    internal fun parseAction(raw: String): JSONObject? {
        val s = raw.indexOf('{')
        val e = raw.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try { JSONObject(raw.substring(s, e + 1)) } catch (_: Exception) { null }
    }

    // ----- AI calls (same provider and key as Zoya chat) -----
    private fun callLlm(cfg: PhoneAgentConfig.Cfg, prompt: String, system: String = SYSTEM): String {
        // Retry: a weak network or a busy server should not end the task.
        var last: Exception? = null
        for (attempt in 0 until 3) {
            if (stopRequested) return ""
            try {
                return if (cfg.provider.equals("OPENAI", ignoreCase = true)) openAi(cfg, prompt, system) else gemini(cfg, prompt, system)
            } catch (e: Exception) {
                last = e
                if (e.message.orEmpty().contains("API key")) throw e
                Thread.sleep(1000L * (attempt + 1))
            }
        }
        throw last ?: IllegalStateException("AI error")
    }

    private const val PLANNER = """You plan tasks for an Android phone agent. Given the user's goal and the current screen, reply with ONLY JSON:
{"steps":["short step 1","short step 2",...],"done_when":"what must be visible on screen when the goal is fully achieved"}
3 to 8 steps, each a small concrete action in English. Prefer opening apps directly and using search boxes. Never plan payments, passwords or deleting data."""

    private const val VERIFIER = """You check whether a phone task is really finished. Given the goal, the success check and the CURRENT screen, reply with ONLY JSON:
{"achieved":true|false,"missing":"what is still missing, in short English (empty when achieved)"}
Be strict: achieved only when the screen clearly shows the goal is done."""

    /** Pure; unit tested. Reads the planner's JSON. */
    internal fun parsePlan(raw: String): Pair<List<String>, String>? {
        val o = parseAction(raw) ?: return null
        val arr = o.optJSONArray("steps") ?: return null
        val steps = (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }.take(10)
        if (steps.isEmpty()) return null
        return steps to o.optString("done_when").trim()
    }

    /** Pure; unit tested. Reads the verifier's JSON; null when unclear (then the agent trusts "done"). */
    internal fun parseVerdict(raw: String): Pair<Boolean, String>? {
        val o = parseAction(raw) ?: return null
        if (!o.has("achieved")) return null
        return o.optBoolean("achieved", false) to o.optString("missing").trim()
    }

    /** Models that accepted the low-thinking setting (fast replies) on this key. */
    private val noThinkingConfig = mutableSetOf<String>()

    /** Low thinking = much faster single-step answers. Null when the model has no such setting. */
    internal fun fastThinking(model: String): JSONObject? = when {
        model.contains("2.5-flash") -> JSONObject().put("thinkingBudget", 0)
        model.startsWith("gemini-3") -> JSONObject().put("thinkingLevel", "low")
        else -> null
    }

    private fun gemini(cfg: PhoneAgentConfig.Cfg, prompt: String, system: String): String {
        val models = listOf(cfg.model, "gemini-2.5-flash-lite", "gemini-2.5-flash").filter { it.isNotBlank() }.distinct()
        var lastErr = "Gemini error"
        for (m in models) {
            for (fast in listOf(true, false)) {
                val thinking = if (fast && m !in noThinkingConfig) fastThinking(m) else null
                if (fast && thinking == null) continue
                val gen = JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json")
                if (thinking != null) gen.put("thinkingConfig", thinking)
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", gen)
                val (code, text) = post(
                    "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    body.toString(), mapOf("x-goog-api-key" to cfg.apiKey)
                )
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
                lastErr = "Gemini $code"
                // 400 with the thinking setting: try the same model without it.
                if (thinking != null && code == 400) { noThinkingConfig.add(m); continue }
                break
            }
            if (!(lastErr.endsWith("404") || lastErr.endsWith("400") || lastErr.endsWith("403"))) break
        }
        throw IllegalStateException("$lastErr (API key / model check karo)")
    }

    private fun openAi(cfg: PhoneAgentConfig.Cfg, prompt: String, system: String): String {
        val body = JSONObject()
            .put("model", "gpt-4o-mini")
            .put("temperature", 0.2)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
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
            c.connectTimeout = 12000
            c.readTimeout = 40000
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
        // Outside the Zoya screen, say the result out loud (like a person would).
        if (status in setOf("done", "ask", "blocked", "error") && !ZoyaBall.appOnScreen)
            ZoyaQuickReply.speak(ctx, msg.replace(Regex("\\(.*?\\)"), "").trim())
        main.post {
            Toast.makeText(ctx, "Zoya: $msg", if (status == "step") Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            MainActivity.agentUpdate(status, msg)
        }
    }
}
