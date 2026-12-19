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

        /**
         * Starts an activity even when Zoya is in the background. Android
         * blocks background activity starts for normal apps, but a running
         * accessibility service is allowed, so launch through it first.
         */
        fun launch(context: Context, intent: Intent): Boolean {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            instance?.let { svc ->
                try { svc.startActivity(intent); return true } catch (e: SecurityException) { throw e } catch (e: Exception) { Log.e(TAG, "launch via service failed: ${e.message}") }
            }
            context.startActivity(intent)
            return true
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var glow: View? = null
    private var ball: ZoyaBall? = null

    /** Shows or hides the floating Zoya ball (setting + whether Zoya is on screen). */
    fun refreshBall() { ball?.refresh() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "screen service connected")
        if (ZoyaListenService.running) setGlow(true)
        ball = ZoyaBall(this).also { it.refresh() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }
    override fun onInterrupt() { }

    override fun onDestroy() {
        ball?.hide(); ball = null
        setGlow(false)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        ball?.hide(); ball = null
        setGlow(false)
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    /**
     * The glowing screen border is turned off for good (users found the line
     * around the whole screen distracting). The ball alone shows listening.
     * Any old border view is still removed.
     */
    @Suppress("UNUSED_PARAMETER")
    fun setGlow(on: Boolean) = setGlowInternal(false)

    private fun setGlowInternal(on: Boolean) {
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

    /**
     * Root of the app the user is looking at. rootInActiveWindow can point at
     * the keyboard, a system bar or our own overlay, which made taps miss.
     */
    fun appRoot(): AccessibilityNodeInfo? {
        try {
            val apps = windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            val pick = apps.firstOrNull { it.isActive } ?: apps.firstOrNull { it.isFocused }
                ?: apps.maxByOrNull { w -> Rect().also { w.getBoundsInScreen(it) }.let { it.width() * it.height() } }
            pick?.root?.let { if (it.packageName?.toString() != packageName) return it }
        } catch (e: Exception) { Log.e(TAG, "windows failed: ${e.message}") }
        return rootInActiveWindow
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
                is ScreenCommand.SearchOpen -> searchOpen(cmd.query, callback)
                is ScreenCommand.OpenIn -> openIn(cmd.app, cmd.target, callback)
                is ScreenCommand.SendMessage -> MessageSender.send(this, cmd.contact, cmd.text, callback)
                else -> callback(false, "Ye kaam screen par nahi hota")
            }
        } catch (e: Exception) {
            Log.e(TAG, "execute failed: ${e.message}")
            callback(false, "Screen par ye nahi ho paya")
        }
    }

    /** Visible text of the app on screen, only when the user asks about it. */
    fun screenText(): String {
        val root = appRoot() ?: return ""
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
        val node = largestScrollable(appRoot())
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

    private fun tap(x: Float, y: Float, onCancelled: (() -> Unit)? = null): Boolean {
        val path = Path()
        path.moveTo(x, y)
        return dispatch(path, 70, onCancelled)
    }

    private fun dispatch(path: Path, durationMs: Long, onCancelled: (() -> Unit)? = null): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val fallback: (() -> Unit)? = onCancelled
        val cb: GestureResultCallback? = if (fallback == null) null else object : GestureResultCallback() {
            override fun onCancelled(gestureDescription: GestureDescription?) { main.post { fallback.invoke() } }
        }
        return try { dispatchGesture(g, cb, main) } catch (e: Exception) { Log.e(TAG, "gesture failed: ${e.message}"); false }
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
    private fun clickText(target: String, cb: (Boolean, String) -> Unit) = clickAny(listOf(target), cb)

    /**
     * Taps the element that best matches any of the heard versions of a name
     * (the recognizer gives several: "राहुल", "Rahul", "rahul ki"). Hindi words
     * are matched to English labels by sound (Translit / ScreenMatch).
     */
    fun clickAny(targets: List<String>, cb: (Boolean, String) -> Unit) {
        val wants = targets.map { it.lowercase().trim() }.filter { it.isNotEmpty() }.distinct()
        if (wants.isEmpty()) { cb(false, "Kis par click karna hai?"); return }
        val node = findByText(wants)
        val shown = targets.first()
        if (node == null) { cb(false, "Screen par \"$shown\" nahi mila"); return }
        cb(clickNode(node), "\"$shown\" par click kiya")
    }

    private fun findByText(wants: List<String>, minScore: Int = 30): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        walk(appRoot()) { n ->
            if (!n.isVisibleToUser || n.isEditable) return@walk
            val label = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase().trim()
            if (label.isEmpty() || label.length > 200) return@walk
            var score = wants.maxOf { ScreenMatch.score(label, it) }
            if (score > 0 && (n.isClickable || n.parent?.isClickable == true)) score += 5
            if (score > bestScore) { bestScore = score; best = n }
        }
        return if (bestScore >= minScore) best else null
    }

    /** "arijit singh likh ke open karo": search, then open the matching / first result. */
    private fun searchOpen(query: String, cb: (Boolean, String) -> Unit) {
        typeText(query, true) { ok, msg ->
            if (!ok) { cb(false, msg); return@typeText }
            main.postDelayed({
                val node = findByText(listOf(query.lowercase()), 40)
                if (node != null) cb(clickNode(node), "\"$query\" khol diya")
                else clickNth(1) { ok2, _ -> cb(ok2, if (ok2) "\"$query\" ka pehla result khola" else "\"$query\" search kiya, result nahi mila") }
            }, 2200)
        }
    }

    /** "WhatsApp mein Rahul ki chat kholo": open the app, wait, tap the name. */
    private fun openIn(app: String, target: String, cb: (Boolean, String) -> Unit) {
        if (!AppLauncher.open(this, app)) {
            clickAny(listOf(target)) { ok, msg -> cb(ok, if (ok) msg else "$app app nahi mila") }
            return
        }
        fun attempt(left: Int) {
            main.postDelayed({
                val node = findByText(listOf(target.lowercase()), 40)
                when {
                    node != null -> cb(clickNode(node), "$app mein \"$target\" khola")
                    left > 0 -> attempt(left - 1)
                    else -> typeText(target, true) { ok, _ ->
                        if (!ok) { cb(false, "$app khula, par \"$target\" nahi mila"); return@typeText }
                        main.postDelayed({
                            val n2 = findByText(listOf(target.lowercase()), 40)
                            if (n2 != null) cb(clickNode(n2), "$app mein \"$target\" khola")
                            else cb(false, "$app khula, par \"$target\" nahi mila")
                        }, 1800)
                    }
                }
            }, if (left == 2) 2200L else 1200L)
        }
        attempt(2)
    }

    // ----- messages -----
    private val sendLabel = Regex("^(send|send message|send sms|भेजें|भेजो|bhejen|भेजें बटन)$", RegexOption.IGNORE_CASE)

    /** Send / भेजें button of the chat on screen (WhatsApp, Messages, Telegram, Instagram). */
    fun findSendButton(): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        walk(appRoot()) { n ->
            if (found != null || !n.isVisibleToUser) return@walk
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            val id = n.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
            if (sendLabel.matches(desc) || sendLabel.matches(text) || id == "send" || id.startsWith("send_btn") ||
                id.startsWith("send_button") || id == "send_message_button" || id == "compose_message_send") found = n
        }
        return found
    }

    fun tapSend(): Boolean = findSendButton()?.let { clickNode(it) } ?: false

    /** Types [text] in the chat on screen and presses Send. */
    fun sendHere(text: String, cb: (Boolean, String) -> Unit) {
        val field = findEditable()
        if (field == null) { cb(false, "Message likhne ki jagah nahi mili. Pehle chat kholo."); return }
        if (field.isPassword) { cb(false, "Password field mein nahi likhungi"); return }
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { cb(false, "Likh nahi paayi"); return }
        fun press(left: Int) {
            main.postDelayed({
                when {
                    tapSend() -> cb(true, "Message bhej diya")
                    left > 0 -> press(left - 1)
                    else -> cb(false, "Message likh diya, Send button nahi mila. Send dabao.")
                }
            }, 500)
        }
        press(3)
    }

    fun clickNth(index: Int, cb: (Boolean, String) -> Unit) {
        val h = resources.displayMetrics.heightPixels
        val w = resources.displayMetrics.widthPixels
        val items = mutableListOf<Pair<Rect, AccessibilityNodeInfo>>()
        walk(appRoot()) { n ->
            if (!n.isClickable || !n.isVisibleToUser) return@walk
            val r = Rect(); n.getBoundsInScreen(r)
            // Big tappable rows/cards below the top bar = results, videos, posts.
            if (r.top > h * 0.1 && r.bottom < h * 0.97 && r.width() > w * 0.45 && r.height() > h * 0.045 && r.height() < h * 0.7) {
                val label = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()
                if (n.isEditable || Regex("archived|archive|search|खोज|meta ai").containsMatchIn(label)) return@walk
                items.add(r to n)
            }
        }
        // Drop containers that hold another candidate, keep the inner cards.
        val cards = items.filter { (r, _) -> items.none { (o, _) -> o != r && r.contains(o) && r.height() > o.height() * 1.6 } }
            .sortedWith(compareBy({ it.first.top }, { it.first.left }))
            .distinctBy { it.first.top / 40 }
        val pick = if (index < 0) cards.lastOrNull() else cards.getOrNull(index - 1)
        val name = if (index < 0) "aakhri" else "$index number"
        if (pick == null) { cb(false, "$name wala item screen par nahi dikha"); return }
        cb(clickNode(pick.second), "$name wale par click kiya")
    }

    /**
     * Taps like a finger at the visible centre of the element (works in
     * WhatsApp, Instagram, Compose apps that ignore ACTION_CLICK). If the
     * element is off screen or the gesture is refused, uses ACTION_CLICK on
     * the nearest clickable parent that is not a whole-screen container.
     */
    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        val r = visibleBounds(node)
        if (r != null) {
            if (tap(r.exactCenterX(), r.exactCenterY()) { actionClick(node) }) return true
        }
        return actionClick(node)
    }

    private fun actionClick(node: AccessibilityNodeInfo): Boolean {
        val screen = resources.displayMetrics.widthPixels.toLong() * resources.displayMetrics.heightPixels
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 8) {
            if (n.isClickable) {
                val b = Rect(); n.getBoundsInScreen(b)
                if (b.width().toLong() * b.height() < screen * 0.85 && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            n = n.parent; depth++
        }
        return false
    }

    /** Part of the element that is on screen, or null when it is hidden. */
    private fun visibleBounds(node: AccessibilityNodeInfo): Rect? {
        val r = Rect(); node.getBoundsInScreen(r)
        val screen = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        if (!r.intersect(screen) || r.width() < 4 || r.height() < 4) return null
        return r
    }

    // ----- type / search -----
    private fun typeText(text: String, submit: Boolean, cb: (Boolean, String) -> Unit) {
        var field = findEditable()
        if (field == null && submit) {
            // Open the app's search box first (search icon / "Search" text).
            var searchBtn: AccessibilityNodeInfo? = null
            walk(appRoot()) { n ->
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

    fun findEditable(): AccessibilityNodeInfo? {
        val root = appRoot() ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        var found: AccessibilityNodeInfo? = null
        walk(root) { n -> if (found == null && n.isEditable && n.isVisibleToUser) found = n }
        return found
    }

    // ===== Script / agent verification helpers =====
    /** Cheap fingerprint of what is on screen, to see if an action changed it. */
    fun screenSignature(): String {
        val root = appRoot() ?: return ""
        val sb = StringBuilder(root.packageName?.toString().orEmpty())
        var c = 0
        walk(root) { n ->
            if (c >= 160 || !n.isVisibleToUser) return@walk
            val t = n.text ?: n.contentDescription
            if (!t.isNullOrEmpty()) { sb.append('|').append(t.take(40)); c++ }
            else if (n.isEditable || n.isScrollable) { sb.append("|#"); c++ }
        }
        return sb.toString()
    }

    fun currentPackage(): String = appRoot()?.packageName?.toString().orEmpty()

    fun hasText(targets: List<String>): Boolean =
        findByText(targets.map { it.lowercase().trim() }.filter { it.isNotEmpty() }, 40) != null

    fun editableText(): String = findEditable()?.text?.toString().orEmpty()

    // ===== AI phone agent support (used by ZoyaPhoneAgent) =====
    class AgentSnapshot(val pkg: String, val appName: String, val text: String, val nodes: List<AccessibilityNodeInfo>)

    /** Numbered list of visible elements on the current screen, for the AI agent. */
    fun agentSnapshot(maxNodes: Int = 90): AgentSnapshot {
        val root = appRoot() ?: return AgentSnapshot("", "", "", emptyList())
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
        val node = largestScrollable(appRoot()) ?: return false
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
