package com.zoya.ai

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Zoya screen control: scrolls, taps, goes back and types on the current
 * screen when the user asks by voice. It only acts on spoken commands and
 * never stores or sends what is on the screen.
 */
class ZoyaScreenService : AccessibilityService() {

    companion object {
        private const val TAG = "ZoyaScreen"
        @Volatile var instance: ZoyaScreenService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, ZoyaScreenService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var glow: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "screen service connected")
        if (ZoyaListenService.running) setGlow(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }
    override fun onInterrupt() { }

    override fun onDestroy() {
        setGlow(false)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        setGlow(false)
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    /** Glowing screen edge while Zoya is listening (accessibility overlay, no extra permission). */
    fun setGlow(on: Boolean) {
        main.post {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            if (on && glow == null) {
                val d = resources.displayMetrics.density
                val v = View(this)
                v.background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke((4 * d).toInt(), Color.parseColor("#C022D3EE"))
                    cornerRadius = 36 * d
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                try { wm.addView(v, lp); glow = v } catch (e: Exception) { Log.e(TAG, "glow failed: ${e.message}") }
            } else if (!on) {
                glow?.let { try { wm.removeView(it) } catch (_: Exception) { } }
                glow = null
            }
        }
    }

    /** Runs one command; callback gets (ok, short Hinglish message). Call on main thread. */
    fun execute(cmd: ScreenCommand, callback: (Boolean, String) -> Unit) {
        try {
            when (cmd) {
                is ScreenCommand.Back -> callback(performGlobalAction(GLOBAL_ACTION_BACK), "Peeche gayi")
                is ScreenCommand.Home -> callback(performGlobalAction(GLOBAL_ACTION_HOME), "Home par aa gayi")
                is ScreenCommand.Recents -> callback(performGlobalAction(GLOBAL_ACTION_RECENTS), "Recent apps")
                is ScreenCommand.Scroll -> scroll(cmd.dir, callback)
                is ScreenCommand.Click -> clickText(cmd.target, callback)
                is ScreenCommand.ClickNth -> clickNth(cmd.index, callback)
                is ScreenCommand.Type -> typeText(cmd.text, false, callback)
                is ScreenCommand.Search -> typeText(cmd.query, true, callback)
                else -> callback(false, "Ye kaam screen par nahi hota")
            }
        } catch (e: Exception) {
            Log.e(TAG, "execute failed: ${e.message}")
            callback(false, "Screen par ye nahi ho paya")
        }
    }

    /** Visible text of the app on screen, only when the user asks about it. */
    fun screenText(): String {
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString().orEmpty()
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }
        val lines = mutableListOf<String>()
        walk(root) { n ->
            if (!n.isVisibleToUser) return@walk
            val t = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (t.isNotEmpty() && t.length < 400 && lines.lastOrNull() != t) lines.add(t)
        }
        val body = lines.joinToString("\n")
        return "App: $appName\n" + if (body.length > 3500) body.take(3500) else body
    }

    // ----- scroll -----
    private fun scroll(dir: ScreenCommand.Dir, cb: (Boolean, String) -> Unit) {
        val label = when (dir) {
            ScreenCommand.Dir.DOWN -> "Neeche scroll kiya"
            ScreenCommand.Dir.UP -> "Upar scroll kiya"
            ScreenCommand.Dir.LEFT -> "Left scroll kiya"
            ScreenCommand.Dir.RIGHT -> "Right scroll kiya"
        }
        // A swipe works in every app (Chrome, YouTube, Instagram); fall back to
        // the accessibility scroll action if the gesture is refused.
        if (swipe(dir)) { cb(true, label); return }
        val node = largestScrollable(rootInActiveWindow)
        val action = if (dir == ScreenCommand.Dir.UP || dir == ScreenCommand.Dir.LEFT)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val ok = node?.performAction(action) == true
        cb(ok, if (ok) label else "Scroll nahi ho paya")
    }

    private fun swipe(dir: ScreenCommand.Dir): Boolean {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val path = Path()
        when (dir) {
            ScreenCommand.Dir.DOWN -> { path.moveTo(w / 2, h * 0.72f); path.lineTo(w / 2, h * 0.28f) }
            ScreenCommand.Dir.UP -> { path.moveTo(w / 2, h * 0.28f); path.lineTo(w / 2, h * 0.72f) }
            ScreenCommand.Dir.LEFT -> { path.moveTo(w * 0.2f, h / 2); path.lineTo(w * 0.8f, h / 2) }
            ScreenCommand.Dir.RIGHT -> { path.moveTo(w * 0.8f, h / 2); path.lineTo(w * 0.2f, h / 2) }
        }
        return dispatch(path, 320)
    }

    private fun tap(x: Float, y: Float): Boolean {
        val path = Path()
        path.moveTo(x, y)
        return dispatch(path, 60)
    }

    private fun dispatch(path: Path, durationMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return dispatchGesture(g, null, null)
    }

    private fun largestScrollable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        walk(root) { n ->
            if (n.isScrollable && n.isVisibleToUser) {
                val r = Rect(); n.getBoundsInScreen(r)
                val area = r.width() * r.height()
                if (area > bestArea) { bestArea = area; best = n }
            }
        }
        return best
    }

    // ----- click -----
    private fun clickText(target: String, cb: (Boolean, String) -> Unit) {
        val want = target.lowercase().trim()
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        walk(rootInActiveWindow) { n ->
            if (!n.isVisibleToUser) return@walk
            val label = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase().trim()
            if (label.isEmpty()) return@walk
            val score = ScreenMatch.score(label, want)
            if (score > bestScore) { bestScore = score; best = n }
        }
        val node = best
        if (node == null) { cb(false, "Screen par \"$target\" nahi mila"); return }
        cb(clickNode(node), "\"$target\" par click kiya")
    }

    private fun clickNth(index: Int, cb: (Boolean, String) -> Unit) {
        val h = resources.displayMetrics.heightPixels
        val w = resources.displayMetrics.widthPixels
        val items = mutableListOf<Pair<Rect, AccessibilityNodeInfo>>()
        walk(rootInActiveWindow) { n ->
            if (!n.isClickable || !n.isVisibleToUser) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            // Big tappable rows/cards below the top bar = results, videos, posts.
            if (r.top > h * 0.12 && r.width() > w * 0.5 && r.height() > h * 0.06 && r.height() < h * 0.7) items.add(r to n)
        }
        // Drop containers that hold another candidate, keep the inner cards.
        val cards = items.filter { (r, _) -> items.none { (o, _) -> o != r && r.contains(o) && r.height() > o.height() * 1.6 } }
            .sortedWith(compareBy({ it.first.top }, { it.first.left }))
            .distinctBy { it.first.top / 40 }
        val pick = cards.getOrNull(index - 1)
        if (pick == null) { cb(false, "$index number wala item screen par nahi dikha"); return }
        cb(clickNode(pick.second), "$index number wale par click kiya")
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
        }
        val r = Rect(); node.getBoundsInScreen(r)
        return tap(r.exactCenterX(), r.exactCenterY())
    }

    // ----- type / search -----
    private fun typeText(text: String, submit: Boolean, cb: (Boolean, String) -> Unit) {
        var field = findEditable()
        if (field == null && submit) {
            // Open the app's search box first (search icon / "Search" text).
            var searchBtn: AccessibilityNodeInfo? = null
            walk(rootInActiveWindow) { n ->
                if (searchBtn != null || !n.isVisibleToUser) return@walk
                val label = ((n.contentDescription?.toString() ?: "") + " " + (n.text?.toString() ?: "")).lowercase()
                if (label.contains("search") || label.contains("खोज")) searchBtn = n
            }
            val btn = searchBtn
            if (btn != null) {
                clickNode(btn)
                main.postDelayed({ finishTyping(findEditable(), text, true, cb) }, 900)
                return
            }
        }
        finishTyping(field, text, submit, cb)
    }

    private fun finishTyping(field: AccessibilityNodeInfo?, text: String, submit: Boolean, cb: (Boolean, String) -> Unit) {
        if (field == null) { cb(false, "Likhne ki jagah nahi mili, pehle text box par click karwao"); return }
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) { cb(false, "Likh nahi paayi"); return }
        if (submit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                main.postDelayed({
                    val f = findEditable() ?: field
                    f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }, 300)
            }
            cb(true, "\"$text\" search kiya")
        } else cb(true, "\"$text\" likh diya")
    }

    private fun findEditable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        var found: AccessibilityNodeInfo? = null
        walk(root) { n -> if (found == null && n.isEditable && n.isVisibleToUser) found = n }
        return found
    }

    // ===== AI phone agent support (used by ZoyaPhoneAgent) =====
    class AgentSnapshot(val pkg: String, val appName: String, val text: String, val nodes: List<AccessibilityNodeInfo>)

    /** Numbered list of visible elements on the current screen, for the AI agent. */
    fun agentSnapshot(maxNodes: Int = 120): AgentSnapshot {
        val root = rootInActiveWindow ?: return AgentSnapshot("", "", "", emptyList())
        val pkg = root.packageName?.toString().orEmpty()
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val sb = StringBuilder()
        walk(root) { n ->
            if (nodes.size >= maxNodes || !n.isVisibleToUser) return@walk
            val label = agentLabel(n)
            val interactive = n.isClickable || n.isLongClickable || n.isEditable || n.isScrollable || n.isCheckable
            if (!interactive && label.isEmpty()) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() <= 1 || r.height() <= 1) return@walk
            val flags = mutableListOf<String>()
            if (n.isClickable) flags.add("tap")
            if (n.isLongClickable) flags.add("long")
            if (n.isEditable) flags.add("edit")
            if (n.isScrollable) flags.add("scroll")
            if (n.isCheckable) flags.add(if (n.isChecked) "on" else "off")
            if (n.isSelected) flags.add("selected")
            val cls = n.className?.toString()?.substringAfterLast('.') ?: "View"
            sb.append('[').append(nodes.size).append("] ").append(cls)
            if (label.isNotEmpty()) sb.append(" \"").append(label).append('"')
            if (flags.isNotEmpty()) sb.append(" (").append(flags.joinToString(",")).append(')')
            sb.append(" @").append(r.centerX()).append(',').append(r.centerY()).append('\n')
            nodes.add(n)
        }
        return AgentSnapshot(pkg, appName, sb.toString(), nodes)
    }

    /** Short readable label; never exposes password field contents. */
    fun agentLabel(n: AccessibilityNodeInfo): String {
        if (n.isPassword) return "(password field)"
        var t = n.text?.toString()?.trim().orEmpty()
        if (t.isEmpty()) t = n.contentDescription?.toString()?.trim().orEmpty()
        if (t.isEmpty() && Build.VERSION.SDK_INT >= 26) t = n.hintText?.toString()?.trim().orEmpty()
        if (t.isEmpty()) t = n.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
        t = t.replace('\n', ' ').replace('"', '\'')
        return if (t.length > 70) t.take(70) + "..." else t
    }

    fun agentTap(node: AccessibilityNodeInfo): Boolean = clickNode(node)

    fun agentLongPress(node: AccessibilityNodeInfo): Boolean {
        if (node.isLongClickable && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return true
        val r = Rect(); node.getBoundsInScreen(r)
        val path = Path()
        path.moveTo(r.exactCenterX(), r.exactCenterY())
        return dispatch(path, 900)
    }

    fun agentScroll(dir: ScreenCommand.Dir): Boolean {
        if (swipe(dir)) return true
        val node = largestScrollable(rootInActiveWindow) ?: return false
        val action = if (dir == ScreenCommand.Dir.UP || dir == ScreenCommand.Dir.LEFT)
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        return node.performAction(action)
    }

    /** Types into the given field (or the focused/first editable one). Refuses password fields. */
    fun agentType(node: AccessibilityNodeInfo?, text: String, submit: Boolean): Boolean {
        val field = node?.takeIf { it.isEditable } ?: findEditable() ?: return false
        if (field.isPassword) return false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            main.postDelayed({
                val f = findEditable() ?: field
                f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }, 300)
        }
        return true
    }

    private fun walk(root: AccessibilityNodeInfo?, visit: (AccessibilityNodeInfo) -> Unit) {
        if (root == null) return
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var count = 0
        while (stack.isNotEmpty() && count < 4000) {
            val n = stack.removeLast()
            count++
            visit(n)
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.addLast(it) }
        }
    }
}

/** Pure text matching for "X par click karo"; unit tested. */
object ScreenMatch {
    fun score(label: String, want: String): Int {
        val l = label.lowercase().trim()
        val w = want.lowercase().trim()
        if (w.isEmpty() || l.isEmpty()) return 0
        return when {
            l == w -> 100
            l.startsWith(w) -> 80
            Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(l) -> 60
            l.contains(w) -> 40
            w.split(" ").filter { it.length > 2 }.let { words -> words.isNotEmpty() && words.all { l.contains(it) } } -> 30
            else -> 0
        }
    }
}
