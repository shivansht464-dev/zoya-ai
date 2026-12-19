package com.zoya.ai

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// =====================================================================
// 1) Context memory shared with the phone agent
// =====================================================================

/** Pure helpers for memory (unit tested, no Android classes). */
object MemoryRank {
    private val word = Regex("[\\p{L}\\p{N}]{3,}")
    private val secret = Regex(
        "password|passwd|passcode|\\bpin\\b|\\botp\\b|cvv|api[ _-]?key|secret|aadhaar|aadhar|pan card|card number|account number|AIza[0-9A-Za-z_-]{10,}|sk-[A-Za-z0-9]{10,}|\\d{6,}",
        RegexOption.IGNORE_CASE
    )

    fun tokens(s: String): Set<String> = word.findAll(s.lowercase()).map { it.value }.toSet()

    fun isSensitive(s: String): Boolean = secret.containsMatchIn(s)

    /** Most relevant [k] memories for [query]; falls back to the newest few. */
    fun top(query: String, items: List<String>, k: Int = 8): List<String> {
        if (items.isEmpty()) return emptyList()
        val q = tokens(query)
        val hits = items.mapIndexed { i, t -> Triple(t, tokens(t).count { it in q }, i) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })
            .take(k).map { it.first }
        return if (hits.isNotEmpty()) hits else items.takeLast(minOf(k, 4))
    }
}

/** Memories + conversation summary synced from the Zoya chat (app-private storage). */
object ZoyaMemory {
    private const val PREFS = "zoya_memory"

    fun syncFromWeb(ctx: Context, json: String?) {
        try {
            val o = JSONObject(json ?: "{}")
            val arr = o.optJSONArray("memories") ?: JSONArray()
            val clean = JSONArray()
            for (i in 0 until arr.length()) {
                val t = arr.optString(i).trim()
                if (t.isNotEmpty() && t.length <= 300 && !MemoryRank.isSensitive(t)) clean.put(t)
            }
            val summary = o.optString("summary").take(1500).takeUnless { MemoryRank.isSensitive(it) }.orEmpty()
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("items", clean.toString())
                .putString("summary", summary)
                .apply()
        } catch (e: Exception) {
            Log.e("ZoyaMemory", "sync failed: ${e.message}")
        }
    }

    fun items(ctx: Context): List<String> = try {
        val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("items", "[]") ?: "[]")
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun summary(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("summary", "").orEmpty()

    /** Short block for the phone agent prompt ("mummy" -> contact name etc.). */
    fun contextFor(ctx: Context, goal: String): String {
        val top = MemoryRank.top(goal, items(ctx), 8)
        val sum = summary(ctx)
        if (top.isEmpty() && sum.isBlank()) return ""
        return buildString {
            append("Known facts about the owner (use them to resolve names like mummy, bhai, office; never invent):\n")
            top.forEach { append("- ").append(it).append('\n') }
            if (sum.isNotBlank()) append("Recent conversation summary: ").append(sum.take(500)).append('\n')
        }
    }
}

// =====================================================================
// 2) UI automation scripts (routines, quick plans, learned shortcuts)
// =====================================================================

/** One step of a phone script. */
sealed class Step {
    data class Open(val app: String) : Step()
    data class Tap(val targets: List<String>) : Step()
    data class TypeText(val text: String, val submit: Boolean) : Step()
    data class Scroll(val dir: ScreenCommand.Dir) : Step()
    object Back : Step()
    object Home : Step()
    data class Wait(val ms: Long) : Step()
    data class Expect(val targets: List<String>) : Step()
    /** Any other parsed screen command (OpenIn, SearchOpen, ClickNth, SendMessage...). */
    data class Screen(val cmd: ScreenCommand) : Step()
    /** Needs the AI agent ("agent: Rahul ki last photo kholo"). */
    data class Agent(val goal: String) : Step()
}

/** Script text <-> steps. Pure; unit tested. */
object RoutineScript {
    private val strong = Regex("\\s*(?:[;\\n]+|\\s(?:aur\\s+phir|aur\\s+fir|phir|fir|then|uske\\s+baad|उसके\\s+बाद|फिर)\\s)\\s*", RegexOption.IGNORE_CASE)
    private val weak = Regex("\\s*(?:,|\\s(?:aur|and|और)\\s)\\s*", RegexOption.IGNORE_CASE)
    private val colon = Regex("^(open|tap|click|type|likho|search|expect|check|agent)\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val waitRe = Regex("^(?:wait|ruko|intezaar karo|intezar karo|रुको)(?:\\s+(\\d+(?:\\.\\d+)?))?\\s*(?:s|sec|second|seconds|second tak)?$", RegexOption.IGNORE_CASE)
    private val expectRe = Regex("^(?:expect|verify|check karo ki|dekho ki)\\s+(.+?)(?:\\s+(?:dikhe|dikh raha hai|hai|aaye))?$", RegexOption.IGNORE_CASE)
    private val agentRe = Regex("^(?:agent|ai)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private fun alts(s: String) = s.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    fun parseStep(raw: String): Step? {
        val s = raw.trim().trimEnd('.', '।', '!')
        if (s.isEmpty()) return null
        colon.find(s)?.let { m ->
            val arg = m.groupValues[2].trim()
            return when (m.groupValues[1].lowercase()) {
                "open" -> Step.Open(arg)
                "tap", "click" -> Step.Tap(alts(arg))
                "type", "likho" -> Step.TypeText(arg, false)
                "search" -> Step.TypeText(arg, true)
                "expect", "check" -> Step.Expect(alts(arg))
                else -> Step.Agent(arg)
            }
        }
        waitRe.find(s)?.let { m ->
            val sec = m.groupValues[1].toDoubleOrNull() ?: 1.5
            return Step.Wait((sec.coerceIn(0.2, 15.0) * 1000).toLong())
        }
        expectRe.find(s)?.let { return Step.Expect(alts(it.groupValues[1])) }
        agentRe.find(s)?.let { return Step.Agent(it.groupValues[1].trim()) }
        return when (val c = ScreenCommand.parse(s)) {
            null, is ScreenCommand.Stop, is ScreenCommand.ReadScreen -> Step.Agent(s)
            is ScreenCommand.OpenApp -> Step.Open(c.name)
            is ScreenCommand.Click -> Step.Tap(listOf(c.target))
            is ScreenCommand.Type -> Step.TypeText(c.text, false)
            is ScreenCommand.Search -> Step.TypeText(c.query, true)
            is ScreenCommand.Scroll -> Step.Scroll(c.dir)
            is ScreenCommand.Back -> Step.Back
            is ScreenCommand.Home -> Step.Home
            else -> Step.Screen(c)
        }
    }

    /**
     * "WhatsApp kholo aur Rahul par click karo, phir hi likho" -> 3 steps.
     * "phir/then/;" always split. "aur/," split only when every part is a
     * known step, so typed text like "hi aur kaise ho likho" stays whole.
     */
    fun parse(script: String): List<Step> {
        val out = mutableListOf<Step>()
        for (piece in script.split(strong).map { it.trim() }.filter { it.isNotEmpty() }) {
            val parts = piece.split(weak).map { it.trim() }.filter { it.isNotEmpty() }
            val parsed = parts.map { parseStep(it) }
            if (parts.size > 1 && parsed.none { it == null || it is Step.Agent }) out.addAll(parsed.filterNotNull())
            else parseStep(piece)?.let { out.add(it) }
        }
        return out
    }

    /** Step -> one script line (null when it cannot be written as a line). */
    fun line(step: Step): String? = when (step) {
        is Step.Open -> "open: ${step.app}"
        is Step.Tap -> "tap: ${step.targets.joinToString("|")}"
        is Step.TypeText -> (if (step.submit) "search: " else "type: ") + step.text
        is Step.Scroll -> "scroll ${step.dir.name.lowercase()}"
        is Step.Back -> "back"
        is Step.Home -> "home"
        is Step.Wait -> "wait ${step.ms / 1000.0}"
        is Step.Expect -> "expect: ${step.targets.joinToString("|")}"
        is Step.Agent -> "agent: ${step.goal}"
        is Step.Screen -> null
    }

    fun toScript(steps: List<Step>): String? {
        val lines = steps.map { line(it) ?: return null }
        return lines.joinToString("\n")
    }
}

/** Fast path: simple chains run without asking the AI. Pure; unit tested. */
object QuickPlan {
    fun plan(goal: String): List<Step>? {
        val steps = RoutineScript.parse(goal)
        if (steps.isEmpty() || steps.any { it is Step.Agent }) return null
        // Messages keep their own confirmation flow (MessageSender / AI agent).
        if (steps.any { it is Step.Screen && it.cmd is ScreenCommand.SendMessage }) return null
        // A single step is already handled by the normal screen command path.
        return if (steps.size >= 2 || steps.first() is Step.Open) steps else null
    }

    fun normalizeGoal(goal: String): String =
        goal.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
}

/** Voice/text commands for routines. Pure; unit tested. */
sealed class RoutineCommand {
    data class Save(val name: String, val script: String) : RoutineCommand()
    data class Run(val name: String) : RoutineCommand()
    data class Delete(val name: String) : RoutineCommand()
    object ListAll : RoutineCommand()

    companion object {
        private const val R = "(?:routine|rutin|script|shortcut|रूटीन|रुटीन)"
        private const val RUN = "(?:chalao|chala do|chalu karo|run karo|run|start karo|start|shuru karo|karo|चलाओ|चालू करो)"
        private val wake = Regex("^\\s*(?:hey\\s+|ok\\s+)?(?:zoya|joya|जोया|ज़ोया)[\\s,।]*", RegexOption.IGNORE_CASE)
        private val save1 = Regex("^(?:naya\\s+|new\\s+)?$R\\s+(?:banao|bana do|save karo|save|create|add)\\s+(.+?)\\s*[:\\-–=]\\s*(.+)$", RegexOption.IGNORE_CASE)
        private val save2 = Regex("^(.+?)\\s+(?:naam\\s+ka\\s+|wala\\s+)?$R\\s+(?:banao|bana do|save karo|save)\\s*[:\\-–=]\\s*(.+)$", RegexOption.IGNORE_CASE)
        private val run1 = Regex("^$R\\s+$RUN\\s+(.+)$", RegexOption.IGNORE_CASE)
        private val run2 = Regex("^(.+?)\\s+(?:wala\\s+|wali\\s+|ka\\s+)?$R\\s+$RUN$", RegexOption.IGNORE_CASE)
        private val del1 = Regex("^$R\\s+(.+?)\\s+(?:delete karo|delete|hatao|hata do|mita do)$", RegexOption.IGNORE_CASE)
        private val del2 = Regex("^(?:delete|hatao)\\s+$R\\s+(.+)$", RegexOption.IGNORE_CASE)
        private val list = Regex("^(?:mere\\s+|meri\\s+|saare\\s+|sab\\s+|all\\s+)?(?:routines|routine list|scripts|shortcuts|रूटीन)(?:\\s+(?:dikhao|batao|list|list karo|kaun se hain|kya hain))?$", RegexOption.IGNORE_CASE)

        fun parse(raw: String?): RoutineCommand? {
            val s = (raw ?: "").replace(wake, " ").trim().trimEnd('.', '।', '!', '?')
            if (s.isEmpty()) return null
            if (list.matches(s)) return ListAll
            save1.find(s)?.let { return Save(it.groupValues[1].trim().lowercase(), it.groupValues[2].trim()) }
            save2.find(s)?.let { return Save(it.groupValues[1].trim().lowercase(), it.groupValues[2].trim()) }
            del1.find(s)?.let { return Delete(it.groupValues[1].trim().lowercase()) }
            del2.find(s)?.let { return Delete(it.groupValues[1].trim().lowercase()) }
            run1.find(s)?.let { return Run(it.groupValues[1].trim().lowercase()) }
            run2.find(s)?.let { return Run(it.groupValues[1].trim().lowercase()) }
            return null
        }
    }
}

/** Saved routines + shortcuts learned from successful agent tasks. */
object RoutineStore {
    private const val PREFS = "zoya_routines"
    private const val MAX_LEARNED = 40

    val builtins = linkedMapOf(
        "whatsapp status" to "open: WhatsApp\ntap: Updates|Status",
        "instagram reels" to "open: Instagram\ntap: Reels",
        "youtube shorts" to "open: YouTube\ntap: Shorts",
        "wifi" to "open: Settings\ntap: Network & internet|Connections|Wi-Fi|WLAN",
        "bluetooth" to "open: Settings\ntap: Connected devices|Connections|Bluetooth"
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun obj(ctx: Context, key: String) = try { JSONObject(prefs(ctx).getString(key, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }

    fun all(ctx: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>(builtins)
        val o = obj(ctx, "user")
        o.keys().forEach { k -> out[k] = o.optJSONObject(k)?.optString("script").orEmpty() }
        return out
    }

    fun isBuiltin(name: String) = name in builtins

    fun save(ctx: Context, name: String, script: String) {
        val o = obj(ctx, "user")
        o.put(name.lowercase().trim(), JSONObject().put("script", script).put("at", System.currentTimeMillis()))
        prefs(ctx).edit().putString("user", o.toString()).apply()
    }

    fun delete(ctx: Context, name: String): Boolean {
        val o = obj(ctx, "user")
        val key = find(ctx, name)?.first ?: return false
        if (!o.has(key)) return false
        o.remove(key)
        prefs(ctx).edit().putString("user", o.toString()).apply()
        return true
    }

    /** Exact name, then a name that contains / is contained in what was said. */
    fun find(ctx: Context, name: String): Pair<String, String>? {
        val want = name.lowercase().trim().removeSuffix(" wala").removeSuffix(" wali").trim()
        val all = all(ctx)
        all[want]?.let { return want to it }
        return all.entries.firstOrNull { want.contains(it.key) || it.key.contains(want) }?.let { it.key to it.value }
    }

    fun learned(ctx: Context, goal: String): List<Step>? {
        val script = obj(ctx, "learned").optJSONObject(QuickPlan.normalizeGoal(goal))?.optString("script") ?: return null
        return RoutineScript.parse(script).takeIf { it.isNotEmpty() && it.none { s -> s is Step.Agent } }
    }

    fun saveLearned(ctx: Context, goal: String, steps: List<Step>) {
        val script = RoutineScript.toScript(steps) ?: return
        val o = obj(ctx, "learned")
        o.put(QuickPlan.normalizeGoal(goal), JSONObject().put("script", script).put("at", System.currentTimeMillis()))
        if (o.length() > MAX_LEARNED) {
            val oldest = o.keys().asSequence().minByOrNull { o.optJSONObject(it)?.optLong("at") ?: 0L }
            if (oldest != null) o.remove(oldest)
        }
        prefs(ctx).edit().putString("learned", o.toString()).apply()
    }

    fun forgetLearned(ctx: Context, goal: String) {
        val o = obj(ctx, "learned")
        o.remove(QuickPlan.normalizeGoal(goal))
        prefs(ctx).edit().putString("learned", o.toString()).apply()
    }

    fun learnedCount(ctx: Context): Int = obj(ctx, "learned").length()
    fun clearLearned(ctx: Context) { prefs(ctx).edit().remove("learned").apply() }

    fun toJson(ctx: Context): String {
        val arr = JSONArray()
        all(ctx).forEach { (k, v) -> arr.put(JSONObject().put("name", k).put("script", v).put("builtin", isBuiltin(k))) }
        return JSONObject().put("routines", arr).put("learned", learnedCount(ctx)).toString()
    }

    /** Handles a routine voice/text command; returns (ok, Hinglish reply). */
    fun handle(ctx: Context, cmd: RoutineCommand): Pair<Boolean, String> = when (cmd) {
        is RoutineCommand.ListAll -> {
            val names = all(ctx).keys.joinToString(", ")
            true to "Aapke routines: $names. Chalane ke liye bolo: \"<naam> routine chalao\"."
        }
        is RoutineCommand.Save -> {
            val steps = RoutineScript.parse(cmd.script)
            when {
                cmd.name.isBlank() || steps.isEmpty() -> false to "Routine samajh nahi aaya. Aise bolo: routine banao subah: WhatsApp kholo, phir YouTube kholo"
                steps.size > 25 -> false to "Ek routine mein 25 se zyada steps nahi."
                else -> { save(ctx, cmd.name, cmd.script); true to "\"${cmd.name}\" routine save ho gaya (${steps.size} steps). Chalane ke liye bolo: \"${cmd.name} routine chalao\"." }
            }
        }
        is RoutineCommand.Delete -> {
            if (delete(ctx, cmd.name)) true to "\"${cmd.name}\" routine hata diya."
            else false to "\"${cmd.name}\" naam ka apna routine nahi mila (built-in routine delete nahi hote)."
        }
        is RoutineCommand.Run -> {
            val r = find(ctx, cmd.name)
            if (r == null) false to "\"${cmd.name}\" naam ka routine nahi mila. \"routines dikhao\" bolkar list dekho."
            else {
                val steps = RoutineScript.parse(r.second)
                val err = ZoyaPhoneAgent.startSteps(ctx, "Routine '${r.first}'", steps)
                if (err == null) true to "\"${r.first}\" routine chala rahi hoon." else false to err
            }
        }
    }
}

/**
 * Runs script steps on the phone and verifies each one (app opened, screen
 * changed, text appeared). Blocking: call from a worker thread.
 */
object RoutineRunner {
    private const val TAG = "ZoyaRoutine"
    private val main = Handler(Looper.getMainLooper())

    class Outcome(val ok: Boolean, val doneSteps: Int, val message: String, val blocked: Boolean = false, val needsAgent: String? = null)

    fun <T> onMain(timeoutMs: Long = 6000, block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val latch = CountDownLatch(1)
        var out: T? = null
        main.post {
            try { out = block() } catch (e: Exception) { Log.e(TAG, "main op failed: ${e.message}") } finally { latch.countDown() }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out
    }

    /** Runs an async screen action that reports through a callback. */
    private fun await(timeoutMs: Long, start: ((Boolean, String) -> Unit) -> Unit): Pair<Boolean, String> {
        val latch = CountDownLatch(1)
        var res = false to "time out"
        main.post {
            try { start { ok, msg -> res = ok to msg; latch.countDown() } }
            catch (e: Exception) { res = false to (e.message ?: "error"); latch.countDown() }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return res
    }

    fun signature(): String = onMain { ZoyaScreenService.instance?.screenSignature() }.orEmpty()

    /** Waits until the screen differs from [before] and settles. False if it never changed. */
    fun waitForChange(before: String, maxMs: Long, stop: () -> Boolean = { false }): Boolean {
        val t0 = System.currentTimeMillis()
        var last = before
        var changed = false
        while (System.currentTimeMillis() - t0 < maxMs && !stop()) {
            Thread.sleep(if (changed) 180L else 220L)
            val now = signature()
            if (!changed) { if (now.isNotEmpty() && now != before) { changed = true; last = now } }
            else if (now == last) return true else last = now
        }
        return changed
    }

    private fun waitForText(targets: List<String>, maxMs: Long, stop: () -> Boolean): Boolean {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < maxMs && !stop()) {
            if (onMain { ZoyaScreenService.instance?.hasText(targets) } == true) return true
            Thread.sleep(300)
        }
        return false
    }

    fun run(ctx: Context, steps: List<Step>, goal: String, stop: () -> Boolean, progress: (String) -> Unit): Outcome {
        for ((i, step) in steps.withIndex()) {
            if (stop()) return Outcome(false, i, "stopped")
            val svc = ZoyaScreenService.instance ?: return Outcome(false, i, "Zoya Screen Control band hai")
            val pkg = onMain { svc.currentPackage() }.orEmpty()
            if (PhoneAgentSafety.isBlockedPackage(pkg)) return Outcome(false, i, "Payment/banking app mein main kaam nahi karti.", blocked = true)
            val label = RoutineScript.line(step) ?: step.toString()
            progress("${i + 1}/${steps.size}: $label")
            val before = signature()
            val res: Pair<Boolean, String> = when (step) {
                is Step.Agent -> return Outcome(false, i, "AI step", needsAgent = step.goal)
                is Step.Wait -> { Thread.sleep(step.ms); true to "waited" }
                is Step.Open -> {
                    val opened = onMain { AppLauncher.open(svc, step.app) } == true
                    if (!opened) false to "'${step.app}' app nahi mila"
                    else {
                        // Verify: a different app came to the front (or it was already open).
                        val t0 = System.currentTimeMillis()
                        var now = pkg
                        while (System.currentTimeMillis() - t0 < 4500 && now == pkg && !stop()) {
                            Thread.sleep(200); now = onMain { svc.currentPackage() }.orEmpty()
                        }
                        waitForChange(signature(), 900, stop)
                        true to "opened"
                    }
                }
                is Step.Tap -> {
                    val reason = step.targets.firstNotNullOfOrNull { PhoneAgentSafety.tapBlockReason(it, goal) }
                    if (reason != null) return Outcome(false, i, reason, blocked = true)
                    tapVerified(svc, step.targets, before, stop)
                }
                is Step.TypeText -> {
                    val r = await(8000) { cb -> svc.execute(if (step.submit) ScreenCommand.Search(step.text) else ScreenCommand.Type(step.text), cb) }
                    if (r.first && step.submit) waitForChange(before, 3000, stop)
                    if (r.first && !step.submit) {
                        Thread.sleep(150)
                        val typed = onMain { svc.editableText() }.orEmpty()
                        if (typed.isNotEmpty() && !typed.contains(step.text.take(8), ignoreCase = true)) false to "likha hua text match nahi hua" else r
                    } else r
                }
                is Step.Scroll -> {
                    val ok = onMain { svc.agentScroll(step.dir) } == true
                    if (ok) waitForChange(before, 1200, stop)
                    ok to "scroll"
                }
                is Step.Back -> {
                    val ok = onMain { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } == true
                    if (ok) waitForChange(before, 1500, stop)
                    ok to "back"
                }
                is Step.Home -> {
                    val ok = onMain { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) } == true
                    if (ok) waitForChange(before, 1500, stop)
                    ok to "home"
                }
                is Step.Expect -> {
                    if (waitForText(step.targets, 6000, stop)) true to "seen" else false to "screen par \"${step.targets.first()}\" nahi dikha"
                }
                is Step.Screen -> {
                    val r = await(15000) { cb -> svc.execute(step.cmd, cb) }
                    if (r.first) waitForChange(before, 2500, stop)
                    r
                }
            }
            Log.i(TAG, "step ${i + 1} $label -> ${res.first} ${res.second}")
            if (!res.first) return Outcome(false, i, "Step ${i + 1} ($label): ${res.second}")
        }
        return Outcome(true, steps.size, "ok")
    }

    /** Taps a label; retries while the screen loads, then scrolls once; verifies the screen changed. */
    private fun tapVerified(svc: ZoyaScreenService, targets: List<String>, before: String, stop: () -> Boolean): Pair<Boolean, String> {
        var lastMsg = "nahi mila"
        for (attempt in 0 until 4) {
            if (stop()) return false to "stopped"
            if (attempt == 3) { onMain { svc.agentScroll(ScreenCommand.Dir.DOWN) }; Thread.sleep(700) }
            val r = await(5000) { cb -> svc.clickAny(targets, cb) }
            if (r.first) {
                // Tapped once: never tap again (could toggle a like / follow twice).
                return if (waitForChange(before, 3000, stop)) true to r.second else false to "tap hua par screen nahi badli"
            }
            lastMsg = r.second
            Thread.sleep(650)
        }
        return false to lastMsg
    }
}
