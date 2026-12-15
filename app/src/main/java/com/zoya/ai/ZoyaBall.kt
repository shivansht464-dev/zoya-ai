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
        // Safety net in case the "done" callback never arrives.
        main.postDelayed(unstick, 6000L + text.length * 110L)
    }

    fun doneSpeaking() {
        main.removeCallbacks(unstick)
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
    private val size = (84 * density).toInt()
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
            MainActivity.stopSpeakingFromOutside()
            ZoyaMood.doneSpeaking()
            return
        }
        // The next words go straight to Zoya, no "Zoya ..." needed.
        ZoyaListenService.setUserStopped(svc, false)
        ZoyaListenService.muteUntil = 0
        ZoyaListenService.followUpUntil = System.currentTimeMillis() + 12000
        ZoyaMood.listening(false)
        if (!ZoyaListenService.running) {
            try {
                ZoyaListenService.start(svc)
            } catch (e: Exception) {
                // Android refused to start the mic from the background: open Zoya.
                Log.e(TAG, "listen start failed: ${e.message}")
                openApp()
                return
            }
        }
        Toast.makeText(svc, "Zoya: Haan, bolo…", Toast.LENGTH_SHORT).show()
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
                    if (moved) snapToSide() else if (!longFired) tap()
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

/** The glowing orb with Zoya's little face. Colour and face follow her feeling. */
@SuppressLint("ViewConstructor")
class ZoyaBallView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.4f * d
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 70 }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 11f * d; isFakeBoldText = true }
    private val rect = RectF()
    private val path = Path()
    private val start = SystemClock.uptimeMillis()

    init {
        contentDescription = "Zoya"
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private fun colors(f: ZoyaFeelings.Feeling): Pair<Int, Int> = when (f) {
        ZoyaFeelings.Feeling.CALM -> Color.parseColor("#9BE7FF") to Color.parseColor("#5B5BF0")
        ZoyaFeelings.Feeling.HAPPY -> Color.parseColor("#FFE9A0") to Color.parseColor("#F59E0B")
        ZoyaFeelings.Feeling.LOVE -> Color.parseColor("#FFC2E2") to Color.parseColor("#E1306C")
        ZoyaFeelings.Feeling.SAD -> Color.parseColor("#C7D2FE") to Color.parseColor("#475A86")
        ZoyaFeelings.Feeling.EXCITED -> Color.parseColor("#FFD0F7") to Color.parseColor("#B026FF")
        ZoyaFeelings.Feeling.CARING -> Color.parseColor("#C6F7E2") to Color.parseColor("#0F9D8A")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val listeningService = ZoyaListenService.running
        var state = ZoyaMood.state
        val sleeping = !listeningService && (state == ZoyaMood.State.IDLE || state == ZoyaMood.State.LISTENING || state == ZoyaMood.State.HEARING)
        if (sleeping) state = ZoyaMood.State.IDLE
        val feeling = ZoyaMood.feeling
        val (inner, outer) = colors(feeling)

        val cx = width / 2f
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

        // Soft glow
        val glowR = r * 1.75f
        glowPaint.shader = RadialGradient(cx, cy, glowR,
            intArrayOf(withAlpha(outer, if (sleeping) 70 else 150), withAlpha(outer, 0)), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, glowR, glowPaint)

        // Listening ripples
        if (state == ZoyaMood.State.LISTENING || state == ZoyaMood.State.HEARING) {
            val speed = if (state == ZoyaMood.State.HEARING) 1.6f else 0.8f
            for (i in 0..1) {
                val ph = ((t * speed + i * 0.5f) % 1f)
                ringPaint.color = withAlpha(inner, ((1f - ph) * 170).toInt())
                canvas.drawCircle(cx, cy, r * (1.02f + ph * 0.62f), ringPaint)
            }
        }

        // Orb
        orbPaint.shader = RadialGradient(cx - r * 0.35f, cy - r * 0.4f, r * 1.5f,
            intArrayOf(inner, outer, darker(outer)), floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP)
        orbPaint.alpha = if (sleeping) 215 else 255
        canvas.drawCircle(cx, cy, r, orbPaint)
        rect.set(cx - r * 0.62f, cy - r * 0.8f, cx - r * 0.05f, cy - r * 0.42f)
        canvas.drawOval(rect, shine)

        drawFace(canvas, cx, cy, r, t, state, feeling, sleeping)

        // Thinking dots orbit around her
        if (state == ZoyaMood.State.THINKING) {
            for (i in 0..2) {
                val a = t * 3.2f + i * 0.55f
                fill.alpha = 230 - i * 60
                canvas.drawCircle(cx + cos(a) * r * 1.28f, cy + sin(a) * r * 1.28f, (2.6f - i * 0.4f) * d, fill)
            }
            fill.alpha = 255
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
        val ex = r * 0.34f
        val lookUp = if (state == ZoyaMood.State.THINKING) -r * 0.08f else 0f
        val ey = cy - r * 0.12f + lookUp
        val e = r * 0.12f
        val blink = !sleeping && (t % 4.2f) > 4.05f
        line.strokeWidth = 2.4f * d * (r / (22f * d))
        for (side in listOf(-1f, 1f)) {
            val x = cx + side * ex
            when {
                sleeping || blink -> c.drawLine(x - e, ey, x + e, ey, line)
                f == ZoyaFeelings.Feeling.LOVE -> heart(c, x, ey, e * 1.25f)
                f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.EXCITED -> {
                    rect.set(x - e, ey - e * 0.6f, x + e, ey + e * 1.2f)
                    c.drawArc(rect, 200f, 140f, false, line)
                }
                f == ZoyaFeelings.Feeling.SAD -> {
                    c.drawCircle(x, ey + e * 0.2f, e * 0.75f, fill)
                    c.drawLine(x - side * e * 1.1f, ey - e * 1.0f, x + side * e * 0.9f, ey - e * 1.7f, line)
                }
                else -> c.drawCircle(x, ey, e * 0.85f, fill)
            }
        }
        // Cheeks when happy / in love
        if (!sleeping && (f == ZoyaFeelings.Feeling.LOVE || f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.EXCITED)) {
            fill.color = Color.parseColor("#FF7BAC"); fill.alpha = 110
            c.drawCircle(cx - r * 0.55f, cy + r * 0.12f, r * 0.11f, fill)
            c.drawCircle(cx + r * 0.55f, cy + r * 0.12f, r * 0.11f, fill)
            fill.color = Color.WHITE; fill.alpha = 255
        }

        val my = cy + r * 0.3f
        val mw = r * 0.28f
        when {
            state == ZoyaMood.State.SPEAKING -> {
                val open = r * (0.05f + 0.13f * abs(sin(t * 13f)) * (0.6f + 0.4f * abs(sin(t * 3.7f))))
                rect.set(cx - mw * 0.75f, my - open, cx + mw * 0.75f, my + open)
                c.drawOval(rect, fill)
            }
            sleeping -> c.drawCircle(cx, my, r * 0.05f, fill)
            state == ZoyaMood.State.THINKING -> c.drawLine(cx - mw * 0.5f, my, cx + mw * 0.3f, my - r * 0.04f, line)
            f == ZoyaFeelings.Feeling.SAD -> {
                rect.set(cx - mw, my, cx + mw, my + mw * 1.2f)
                c.drawArc(rect, 200f, 140f, false, line)
            }
            f == ZoyaFeelings.Feeling.EXCITED -> {
                rect.set(cx - mw, my - mw * 0.9f, cx + mw, my + mw * 0.9f)
                c.drawArc(rect, 0f, 180f, true, fill)
            }
            state == ZoyaMood.State.HEARING -> {
                rect.set(cx - mw * 0.45f, my - r * 0.07f, cx + mw * 0.45f, my + r * 0.07f)
                c.drawOval(rect, fill)
            }
            else -> {
                val wide = if (f == ZoyaFeelings.Feeling.HAPPY || f == ZoyaFeelings.Feeling.LOVE) 1.15f else 0.85f
                rect.set(cx - mw * wide, my - mw * 0.9f, cx + mw * wide, my + mw * 0.6f)
                c.drawArc(rect, 20f, 140f, false, line)
            }
        }
    }

    private fun heart(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x, y + s * 0.85f)
        path.cubicTo(x - s * 1.4f, y - s * 0.1f, x - s * 0.6f, y - s * 1.1f, x, y - s * 0.35f)
        path.cubicTo(x + s * 0.6f, y - s * 1.1f, x + s * 1.4f, y - s * 0.1f, x, y + s * 0.85f)
        path.close()
        c.drawPath(path, fill)
    }

    private fun withAlpha(color: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    private fun darker(color: Int) = Color.rgb((Color.red(color) * 0.6f).toInt(), (Color.green(color) * 0.6f).toInt(), (Color.blue(color) * 0.6f).toInt())
}
