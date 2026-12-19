package com.zoya.ai

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** What Zoya is doing right now and how she feels; drives the floating ball. */
object ZoyaMood {
    enum class State { IDLE, LISTENING, HEARING, THINKING, SPEAKING }

    @Volatile var state = State.IDLE
        private set
    @Volatile var feeling = ZoyaFeelings.Feeling.CALM
        private set
    /** Mic loudness 0..1 while the user speaks. */
    @Volatile var level = 0f
        private set
    /** Time of the last tap, for a small bounce. */
    @Volatile var pokedAt = 0L
        private set

    private val main = Handler(Looper.getMainLooper())
    private val calmDown = Runnable { feeling = ZoyaFeelings.Feeling.CALM }
    private val unstick = Runnable {
        if (state == State.THINKING || state == State.SPEAKING) state = State.IDLE
        ZoyaListenService.onSpeechEnd()
    }

    /** From the background listener; never interrupts thinking or speaking. */
    fun listening(hearing: Boolean) {
        if (state == State.THINKING || state == State.SPEAKING) return
        state = if (hearing) State.HEARING else State.LISTENING
        if (!hearing) level = 0f
    }

    fun idle() {
        if (state == State.THINKING || state == State.SPEAKING) return
        state = State.IDLE
        level = 0f
    }

    fun level(rmsDb: Float) { level = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f) }

    /** The user sounds angry or sad: show it on her face while she thinks. */
    fun feelUser(text: String) {
        val f = ZoyaFeelings.ofUser(text) ?: return
        feeling = f
        main.removeCallbacks(calmDown)
        main.postDelayed(calmDown, 25000)
    }

    fun thinking() {
        state = State.THINKING
        main.removeCallbacks(unstick)
        main.postDelayed(unstick, 20000)
    }

    fun speaking(text: String) {
        feeling = ZoyaFeelings.of(text)
        state = State.SPEAKING
        main.removeCallbacks(calmDown)
        main.removeCallbacks(unstick)
        // The mic stays closed for the whole time Zoya talks, so she never hears herself.
        ZoyaListenService.onSpeechStart(text)
        // Safety net in case the "done" callback never arrives (voice download can be slow).
        main.postDelayed(unstick, 12000L + text.length * 120L)
    }

    fun doneSpeaking() {
        main.removeCallbacks(unstick)
        ZoyaListenService.onSpeechEnd()
        if (state == State.SPEAKING) state = State.IDLE
        // Keep the feeling on her face for a while, then relax.
        main.removeCallbacks(calmDown)
        main.postDelayed(calmDown, 25000)
    }

    fun poke() { pokedAt = SystemClock.uptimeMillis() }
}

/**
 * Floating Zoya ball over every app. It is an accessibility overlay, so it
 * needs no "draw over other apps" permission. Tap: Zoya listens to your next
 * words (no need to say "Zoya"); tap while she talks: she stops. Hold: open
 * Zoya. Drag: move it; it sticks to the nearest side.
 */
class ZoyaBall(private val svc: AccessibilityService) {

    companion object {
        private const val TAG = "ZoyaBall"
        private const val PREFS = "zoya_ball"
        /** True while the Zoya app itself is on screen (the ball hides then). */
        @Volatile var appOnScreen = false

        fun enabled(c: Context): Boolean =
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)

        fun setEnabled(c: Context, on: Boolean) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
            ZoyaScreenService.instance?.refreshBall()
        }
    }

    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = svc.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val density = svc.resources.displayMetrics.density
    private val size = (100 * density).toInt()
    private var view: ZoyaBallView? = null
    private var lp: WindowManager.LayoutParams? = null

    fun refresh() = main.post { if (enabled(svc) && !appOnScreen) show() else hide() }

    fun hide() = main.post {
        view?.let { try { wm.removeView(it) } catch (_: Exception) { } }
        view = null
        lp = null
    }

    private fun show() {
        if (view != null) return
        val dm = svc.resources.displayMetrics
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("x", dm.widthPixels - size)
            y = prefs.getInt("y", (dm.heightPixels * 0.55f).toInt())
        }
        clamp(p)
        val v = ZoyaBallView(svc)
        v.setOnTouchListener(Touch())
        try { wm.addView(v, p); view = v; lp = p } catch (e: Exception) { Log.e(TAG, "ball failed: ${e.message}") }
    }

    private fun clamp(p: WindowManager.LayoutParams) {
        val dm = svc.resources.displayMetrics
        p.x = p.x.coerceIn(-size / 6, dm.widthPixels - size + size / 6)
        p.y = p.y.coerceIn((24 * density).toInt(), dm.heightPixels - size - (24 * density).toInt())
    }

    private fun snapToSide() {
        val v = view ?: return
        val p = lp ?: return
        val dm = svc.resources.displayMetrics
        clamp(p)
        val target = if (p.x + size / 2 < dm.widthPixels / 2) -size / 8 else dm.widthPixels - size + size / 8
        ValueAnimator.ofInt(p.x, target).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                if (view !== v) return@addUpdateListener
                p.x = it.animatedValue as Int
                try { wm.updateViewLayout(v, p) } catch (_: Exception) { }
            }
            start()
        }
        prefs.edit().putInt("x", target).putInt("y", p.y).apply()
    }

    private fun tap() {
        view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        ZoyaMood.poke()
        if (ZoyaMood.state == ZoyaMood.State.SPEAKING) {
            ZoyaQuickReply.stop()
            MainActivity.stopSpeakingFromOutside()
            ZoyaMood.doneSpeaking()
            return
        }
        // The next words go straight to Zoya, no "Zoya ..." needed.
        ZoyaListenService.setUserStopped(svc, false)
        ZoyaListenService.muteUntil = 0
        ZoyaListenService.followUpUntil = System.currentTimeMillis() + 12000
        ZoyaMood.listening(false)
        if (ZoyaListenService.running) {
            ZoyaListenService.instance?.listenNow()
            Toast.makeText(svc, "Zoya: Haan, bolo…", Toast.LENGTH_SHORT).show()
            return
        }
        // Mic must be started from a visible screen (Android 11+), so use the
        // invisible tap screen instead of starting the service from here.
        try {
            ZoyaScreenService.launch(svc, Intent(svc, ZoyaTapActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        } catch (e: Exception) {
            Log.e(TAG, "tap screen failed: ${e.message}")
            openApp()
        }
    }

    /** Double tap: Zoya stops talking, stops any phone task and closes the mic. */
    private fun turnOff() {
        view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        ZoyaQuickReply.stop()
        MainActivity.stopSpeakingFromOutside()
        if (ZoyaPhoneAgent.running) ZoyaPhoneAgent.stop()
        ZoyaListenService.followUpUntil = 0
        ZoyaListenService.awaitingReplyUntil = 0
        ZoyaListenService.setUserStopped(svc, true)
        ZoyaListenService.stop(svc)
        ZoyaMood.doneSpeaking()
        ZoyaMood.idle()
        Toast.makeText(svc, "Zoya off. Ek tap karke phir bulao", Toast.LENGTH_SHORT).show()
    }

    private fun openApp() {
        try {
            ZoyaScreenService.launch(svc, Intent(svc, MainActivity::class.java))
        } catch (e: Exception) { Log.e(TAG, "open failed: ${e.message}") }
    }

    private inner class Touch : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        private var longFired = false
        private var lastTapUp = 0L
        private val singleTap = Runnable { tap() }
        private val slop = ViewConfiguration.get(svc).scaledTouchSlop
        private val longPress = Runnable {
            if (!moved) {
                longFired = true
                view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openApp()
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val p = lp ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    moved = false; longFired = false
                    main.postDelayed(longPress, 550)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) { moved = true; main.removeCallbacks(longPress) }
                    if (moved) {
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        try { wm.updateViewLayout(v, p) } catch (_: Exception) { }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (moved) snapToSide()
                    else if (!longFired) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTapUp < 320) {
                            // Double tap: Zoya off.
                            lastTapUp = 0; main.removeCallbacks(singleTap); turnOff()
                        } else {
                            lastTapUp = now
                            main.removeCallbacks(singleTap); main.postDelayed(singleTap, 300)
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (moved) snapToSide()
                }
            }
            return true
        }
    }
}

/** Zoya's glossy glass-bubble orb with a cute face, matching the app icon. Colour and face follow her feeling. */
@SuppressLint("ViewConstructor")
class ZoyaBallView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val irisPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val ink = Color.parseColor("#3A1452")
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 2.4f * d
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.FILL }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f * d; isFakeBoldText = true }
    private val rect = RectF()
    private val path = Path()
    private val rotM = android.graphics.Matrix()
    private val start = SystemClock.uptimeMillis()

    init {
        contentDescription = "Zoya"
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** light centre, main body, iridescent accent */
    private data class Palette(val light: Int, val mid: Int, val accent: Int)

    private fun colors(f: ZoyaFeelings.Feeling): Palette = when (f) {
        ZoyaFeelings.Feeling.CALM -> Palette(Color.parseColor("#FCE8FF"), Color.parseColor("#B57CFF"), Color.parseColor("#5EE7FF"))
        ZoyaFeelings.Feeling.HAPPY -> Palette(Color.parseColor("#FFF6DC"), Color.parseColor("#FFB46B"), Color.parseColor("#FF7BAC"))
        ZoyaFeelings.Feeling.LOVE -> Palette(Color.parseColor("#FFE4F2"), Color.parseColor("#FF6FB5"), Color.parseColor("#C77DFF"))
        ZoyaFeelings.Feeling.SAD -> Palette(Color.parseColor("#E8EDFF"), Color.parseColor("#8EA2E8"), Color.parseColor("#7FD3FF"))
        ZoyaFeelings.Feeling.EXCITED -> Palette(Color.parseColor("#FFE6FC"), Color.parseColor("#D36BFF"), Color.parseColor("#FF5FD2"))
        ZoyaFeelings.Feeling.CARING -> Palette(Color.parseColor("#E6FFF6"), Color.parseColor("#5ED6B5"), Color.parseColor("#7CC8FF"))
        ZoyaFeelings.Feeling.ANGRY -> Palette(Color.parseColor("#FFE1DA"), Color.parseColor("#FF4B4B"), Color.parseColor("#FF9F43"))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val listeningService = ZoyaListenService.running
        var state = ZoyaMood.state
        val sleeping = !listeningService && (state == ZoyaMood.State.IDLE || state == ZoyaMood.State.LISTENING || state == ZoyaMood.State.HEARING)
        if (sleeping) state = ZoyaMood.State.IDLE
        val feeling = ZoyaMood.feeling
        val pal = colors(feeling)

        val angry = feeling == ZoyaFeelings.Feeling.ANGRY && !sleeping
        val cx = width / 2f + if (angry) sin(t * 38f) * 0.9f * d * (if (state == ZoyaMood.State.SPEAKING) 1.6f else 0.6f) else 0f
        val cy = height / 2f
        val sincePoke = (SystemClock.uptimeMillis() - ZoyaMood.pokedAt) / 1000f
        val bounce = if (sincePoke in 0f..0.4f) sin(sincePoke / 0.4f * Math.PI.toFloat()) * 0.12f else 0f
        val breathe = sin(t * if (sleeping) 1.2f else 2.2f) * 0.035f
        val voice = when (state) {
            ZoyaMood.State.HEARING -> ZoyaMood.level * 0.14f
            ZoyaMood.State.SPEAKING -> abs(sin(t * 9f)) * 0.06f
            else -> 0f
        }
        val r = 22f * d * (1f + breathe + voice + bounce)

        // Soft two-tone glow behind the bubble
        val glowR = r * 1.8f
        val ga = if (sleeping) 80 else 170
        glowPaint.shader = RadialGradient(cx, cy, glowR,
            intArrayOf(withAlpha(pal.mid, ga), withAlpha(pal.accent, ga / 3), withAlpha(pal.accent, 0)),
            floatArrayOf(0.45f, 0.75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, glowR, glowPaint)

        // Listening ripples
        if (state == ZoyaMood.State.LISTENING || state == ZoyaMood.State.HEARING) {
            val speed = if (state == ZoyaMood.State.HEARING) 1.6f else 0.8f
            for (i in 0..1) {
                val ph = ((t * speed + i * 0.5f) % 1f)
                ringPaint.color = withAlpha(if (i == 0) pal.accent else pal.mid, ((1f - ph) * 190).toInt())
                canvas.drawCircle(cx, cy, r * (1.04f + ph * 0.62f), ringPaint)
            }
        }

        // Speaking: soft sound waves flowing out (listening ripples go the other way, faster)
        if (state == ZoyaMood.State.SPEAKING) {
            for (i in 0..2) {
                val ph = ((t * 1.1f + i / 3f) % 1f)
                ringPaint.strokeWidth = (3.2f - ph * 2.4f) * d
                ringPaint.color = withAlpha(if (i % 2 == 0) pal.mid else pal.accent, ((1f - ph) * (if (angry) 230 else 170)).toInt())
                canvas.drawCircle(cx, cy, r * (1.0f + ph * 0.75f), ringPaint)
            }
            ringPaint.strokeWidth = 2f * d
        }

        // Glass bubble body
        orbPaint.shader = RadialGradient(cx - r * 0.2f, cy - r * 0.3f, r * 1.25f,
            intArrayOf(pal.light, blend(pal.light, pal.mid, 0.55f), pal.mid, blend(pal.mid, ink, 0.25f)),
            floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        orbPaint.alpha = if (sleeping) 225 else 255
        canvas.drawCircle(cx, cy, r, orbPaint)

        // Slowly turning iridescent swirl (pink / violet / cyan like the icon)
        irisPaint.shader = android.graphics.SweepGradient(cx, cy,
            intArrayOf(withAlpha(pal.accent, 0), withAlpha(pal.accent, 120), withAlpha(Color.parseColor("#FF8AD8"), 90),
                withAlpha(pal.mid, 0), withAlpha(pal.accent, 0)), null).also {
            rotM.setRotate((t * 25f) % 360f, cx, cy); it.setLocalMatrix(rotM)
        }
        canvas.drawCircle(cx, cy, r, irisPaint)

        // Bright rim
        rimPaint.strokeWidth = r * 0.07f
        rimPaint.shader = android.graphics.SweepGradient(cx, cy,
            intArrayOf(Color.WHITE, withAlpha(pal.accent, 230), withAlpha(Color.WHITE, 120), withAlpha(pal.accent, 230), Color.WHITE), null)
        rimPaint.alpha = if (sleeping) 150 else 230
        canvas.drawCircle(cx, cy, r - rimPaint.strokeWidth / 2f, rimPaint)

        // Glossy highlights
        rect.set(cx - r * 0.7f, cy - r * 0.82f, cx - r * 0.02f, cy - r * 0.3f)
        shinePaint.shader = android.graphics.LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
            withAlpha(Color.WHITE, 190), withAlpha(Color.WHITE, 0), Shader.TileMode.CLAMP)
        canvas.save(); canvas.rotate(-25f, rect.centerX(), rect.centerY()); canvas.drawOval(rect, shinePaint); canvas.restore()
        white.alpha = 220
        canvas.drawCircle(cx - r * 0.55f, cy - r * 0.1f, r * 0.06f, white)
        white.alpha = 255

        drawFace(canvas, cx, cy, r, t, state, feeling, sleeping)

        // Twinkling sparkles and a tiny heart when she's happy
        if (!sleeping) {
            for (i in 0..2) {
                val tw = (sin(t * 2.4f + i * 2.1f) + 1f) / 2f
                val a = -0.9f + i * 2.3f
                star(canvas, cx + cos(a) * r * 1.38f, cy + sin(a) * r * 1.38f, (1.6f + tw * 2.2f) * d, (tw * 230).toInt())
            }
            if (feeling == ZoyaFeelings.Feeling.LOVE || feeling == ZoyaFeelings.Feeling.HAPPY) {
                val ph = (t * 0.45f) % 1f
                white.color = Color.parseColor("#FFC1DC"); white.alpha = ((1f - ph) * 255).toInt()
                heart(canvas, cx + r * 0.92f, cy - r * (0.85f + ph * 0.5f), r * 0.16f, white)
                white.color = Color.WHITE; white.alpha = 255
            }
        }

        // Thinking dots orbit around her
        if (state == ZoyaMood.State.THINKING) {
            for (i in 0..2) {
                val a = t * 3.2f + i * 0.55f
                white.alpha = 230 - i * 60
                canvas.drawCircle(cx + cos(a) * r * 1.3f, cy + sin(a) * r * 1.3f, (2.6f - i * 0.4f) * d, white)
            }
            white.alpha = 255
        }
        if (sleeping) {
            val ph = (t * 0.5f) % 1f
            text.alpha = ((1f - ph) * 230).toInt()
            canvas.drawText("z", cx + r * 0.7f, cy - r * (0.7f + ph * 0.5f), text)
        }

        postInvalidateDelayed(if (sleeping) 60L else 33L)
    }

    private fun drawFace(c: Canvas, cx: Float, cy: Float, r: Float, t: Float,
                         state: ZoyaMood.State, f: ZoyaFeelings.Feeling, sleeping: Boolean) {
        val ex = r * 0.36f
        val lookUp = if (state == ZoyaMood.State.THINKING) -r * 0.08f else 0f
        val ey = cy - r * 0.06f + lookUp
        val e = r * 0.13f
        val blink = !sleeping && (t % 4.2f) > 4.05f
        line.strokeWidth = 2.2f * d * (r / (22f * d))
        for (side in listOf(-1f, 1f)) {
            val x = cx + side * ex
            when {
                sleeping || blink -> {
                    // closed, relaxed eyes curving down
                    rect.set(x - e, ey - e * 0.9f, x + e, ey + e * 0.5f)
                    c.drawArc(rect, 20f, 140f, false, line)
                }
                f == ZoyaFeelings.Feeling.LOVE -> {
                    fill.color = Color.parseColor("#E0245E"); heart(c, x, ey, e * 1.3f, fill); fill.color = ink
                }
                f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.EXCITED || f == ZoyaFeelings.Feeling.CALM && state == ZoyaMood.State.SPEAKING -> {
                    // smiling closed eyes with little lashes, like the icon
                    rect.set(x - e, ey - e * 0.7f, x + e, ey + e * 1.1f)
                    c.drawArc(rect, 200f, 140f, false, line)
                    val lx = x + side * e * 0.95f
                    c.drawLine(lx, ey - e * 0.05f, lx + side * e * 0.45f, ey - e * 0.4f, line)
                }
                f == ZoyaFeelings.Feeling.ANGRY -> {
                    eye(c, x, ey + e * 0.25f, e * 0.75f)
                    // eyebrow slanting down toward the nose
                    c.drawLine(x + side * e * 1.1f, ey - e * 1.5f, x - side * e * 0.9f, ey - e * 0.75f, line)
                }
                f == ZoyaFeelings.Feeling.SAD -> {
                    eye(c, x, ey + e * 0.2f, e * 0.8f)
                    c.drawLine(x - side * e * 1.1f, ey - e * 1.0f, x + side * e * 0.9f, ey - e * 1.7f, line)
                }
                else -> eye(c, x, ey, e)
            }
        }
        // Rosy cheeks
        if (!sleeping || f != ZoyaFeelings.Feeling.SAD) {
            val strong = f == ZoyaFeelings.Feeling.LOVE || f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.EXCITED
            val cr = r * 0.17f
            for (side in listOf(-1f, 1f)) {
                val bx = cx + side * r * 0.58f; val by = cy + r * 0.2f
                white.shader = RadialGradient(bx, by, cr, intArrayOf(withAlpha(Color.parseColor("#FF5C9A"), if (strong) 170 else 110),
                    withAlpha(Color.parseColor("#FF5C9A"), 0)), null, Shader.TileMode.CLAMP)
                c.drawCircle(bx, by, cr, white)
            }
            white.shader = null
        }

        val my = cy + r * 0.32f
        val mw = r * 0.22f
        when {
            state == ZoyaMood.State.SPEAKING -> {
                val open = r * (0.05f + 0.12f * abs(sin(t * 13f)) * (0.6f + 0.4f * abs(sin(t * 3.7f))))
                rect.set(cx - mw * 0.8f, my - open, cx + mw * 0.8f, my + open)
                c.drawOval(rect, fill)
                fill.color = Color.parseColor("#FF7BA6")
                rect.set(cx - mw * 0.45f, my, cx + mw * 0.45f, my + open * 0.9f)
                c.drawOval(rect, fill); fill.color = ink
            }
            sleeping -> c.drawCircle(cx, my, r * 0.045f, fill)
            state == ZoyaMood.State.THINKING -> c.drawLine(cx - mw * 0.5f, my, cx + mw * 0.3f, my - r * 0.04f, line)
            f == ZoyaFeelings.Feeling.ANGRY -> {
                // small pout
                rect.set(cx - mw * 0.7f, my + r * 0.02f, cx + mw * 0.7f, my + mw * 1.0f)
                c.drawArc(rect, 210f, 120f, false, line)
            }
            f == ZoyaFeelings.Feeling.SAD -> {
                rect.set(cx - mw, my, cx + mw, my + mw * 1.2f)
                c.drawArc(rect, 200f, 140f, false, line)
            }
            f == ZoyaFeelings.Feeling.EXCITED -> {
                rect.set(cx - mw, my - mw * 0.9f, cx + mw, my + mw * 0.9f)
                c.drawArc(rect, 0f, 180f, true, fill)
            }
            state == ZoyaMood.State.HEARING -> {
                rect.set(cx - mw * 0.4f, my - r * 0.06f, cx + mw * 0.4f, my + r * 0.06f)
                c.drawOval(rect, fill)
            }
            else -> {
                val wide = if (f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.LOVE) 1.15f else 0.9f
                rect.set(cx - mw * wide, my - mw * 0.9f, cx + mw * wide, my + mw * 0.6f)
                c.drawArc(rect, 20f, 140f, false, line)
            }
        }
    }

    /** Big shiny dark eye with sparkle highlights */
    private fun eye(c: Canvas, x: Float, y: Float, e: Float) {
        rect.set(x - e * 0.78f, y - e, x + e * 0.78f, y + e)
        c.drawOval(rect, fill)
        white.alpha = 240; c.drawCircle(x + e * 0.25f, y - e * 0.4f, e * 0.32f, white)
        white.alpha = 180; c.drawCircle(x - e * 0.25f, y + e * 0.4f, e * 0.14f, white)
        white.alpha = 255
    }

    private fun star(c: Canvas, x: Float, y: Float, s: Float, a: Int) {
        path.reset()
        path.moveTo(x, y - s)
        path.quadTo(x, y, x + s, y); path.quadTo(x, y, x, y + s)
        path.quadTo(x, y, x - s, y); path.quadTo(x, y, x, y - s)
        path.close()
        white.alpha = a.coerceIn(0, 255); c.drawPath(path, white); white.alpha = 255
    }

    private fun heart(c: Canvas, x: Float, y: Float, s: Float, p: Paint) {
        path.reset()
        path.moveTo(x, y + s * 0.85f)
        path.cubicTo(x - s * 1.4f, y - s * 0.1f, x - s * 0.6f, y - s * 1.1f, x, y - s * 0.35f)
        path.cubicTo(x + s * 0.6f, y - s * 1.1f, x + s * 1.4f, y - s * 0.1f, x, y + s * 0.85f)
        path.close()
        c.drawPath(path, p)
    }

    private fun withAlpha(color: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    private fun blend(a: Int, b: Int, k: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt())
}
