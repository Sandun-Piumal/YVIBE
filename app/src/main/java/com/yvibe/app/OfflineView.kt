package com.yvibe.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen "no internet" screen, drawn natively (no web page involved), so it works
 * whatever state the web view is in. Shown over the web content, below the header and bottom bar.
 */
@SuppressLint("ViewConstructor")
class OfflineView(
    ctx: Context,
    private val isOnline: () -> Boolean,
    private val onBack: () -> Unit,
    private val onDownloads: () -> Unit
) : FrameLayout(ctx) {

    private val dm = ctx.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private fun dpi(v: Int) = (v * dm.density).toInt()
    private fun col(id: Int) = ContextCompat.getColor(context, id)

    private val art = Art(ctx)
    private val waitTv = TextView(ctx)
    private val retryTv = TextView(ctx)
    private val ui = Handler(Looper.getMainLooper())
    private var busy = false

    init {
        setBackgroundColor(col(R.color.lavender))
        isClickable = true   // do not let touches fall through to the page below

        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dpi(28), dpi(8), dpi(28), dpi(110))

        box.addView(art, LinearLayout.LayoutParams(dpi(250), dpi(230)))

        val title = TextView(ctx)
        title.text = "You're offline"
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(col(R.color.ink))
        title.gravity = Gravity.CENTER
        box.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val sub = TextView(ctx)
        sub.text = "YVIBE can't reach the internet right now. Check your Wi-Fi or mobile data, then try again."
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        sub.setTextColor(col(R.color.ink_sub))
        sub.gravity = Gravity.CENTER
        sub.setLineSpacing(0f, 1.25f)
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slp.topMargin = dpi(8)
        box.addView(sub, slp)

        retryTv.text = "Try again"
        retryTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        retryTv.setTypeface(null, Typeface.BOLD)
        retryTv.setTextColor(Color.WHITE)
        retryTv.gravity = Gravity.CENTER
        val bg = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF8B45F5.toInt(), 0xFF6A27D6.toInt()))
        bg.cornerRadius = dp(26f)
        retryTv.background = bg
        retryTv.elevation = dp(6f)
        retryTv.setPadding(dpi(38), dpi(14), dpi(38), dpi(14))
        retryTv.setOnClickListener { retry() }
        val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = dpi(26)
        box.addView(retryTv, rlp)

        val dl = TextView(ctx)
        dl.text = "Open Downloads"
        dl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        dl.setTypeface(null, Typeface.BOLD)
        dl.setTextColor(0xFF7C3AED.toInt())
        dl.gravity = Gravity.CENTER
        dl.setPadding(dpi(18), dpi(12), dpi(18), dpi(12))
        dl.setOnClickListener { onDownloads() }
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlp.topMargin = dpi(8)
        box.addView(dl, dlp)

        waitTv.text = "Waiting for connection"
        waitTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        waitTv.setTextColor(col(R.color.ink_sub))
        waitTv.alpha = 0.8f
        waitTv.gravity = Gravity.CENTER
        val wlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        wlp.topMargin = dpi(14)
        box.addView(waitTv, wlp)

        addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }

    private fun retry() {
        if (busy) return
        busy = true
        retryTv.text = "Checking..."
        ui.postDelayed({
            busy = false
            if (isOnline()) {
                retryTv.text = "Try again"
                onBack()
            } else {
                retryTv.text = "Still offline - try again"
            }
        }, 900)
    }

    /** start / stop the animation together with visibility */
    fun setActive(on: Boolean) {
        if (on) {
            if (visibility != VISIBLE) retryTv.text = "Try again"
            visibility = VISIBLE
            art.start()
        } else {
            visibility = GONE
            art.stop()
        }
    }

    override fun onDetachedFromWindow() {
        art.stop()
        super.onDetachedFromWindow()
    }

    /** the moving picture: glow, ripples, floating card with a wifi sign that gets crossed out */
    private inner class Art(c: Context) : View(c) {
        private var t = 0f
        private val anim = ValueAnimator.ofFloat(0f, 1f)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val purple = 0xFF7C3AED.toInt()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)   // for the card shadow
            anim.duration = 3600
            anim.repeatCount = ValueAnimator.INFINITE
            anim.interpolator = LinearInterpolator()
            anim.addUpdateListener {
                t = it.animatedValue as Float
                val n = ((t * 3600f) / 420f).toInt() % 4
                waitTv.text = "Waiting for connection" + ".".repeat(n)
                invalidate()
            }
        }

        fun start() { if (!anim.isRunning) anim.start() }
        fun stop() { anim.cancel() }

        private fun wave(phase: Float) = (0.5f + 0.5f * sin(2.0 * PI * (t + phase))).toFloat()

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height * 0.48f

            // soft pulsing glow
            val gr = dp(100f) * (0.9f + 0.16f * wave(0f))
            p.shader = RadialGradient(cx, cy, gr, intArrayOf(0x477C3AED, 0x007C3AED), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            p.style = Paint.Style.FILL
            c.drawCircle(cx, cy, gr, p)
            p.shader = null

            // ripples
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp(2f)
            for (k in 0 until 3) {
                val q = (t + k / 3f) % 1f
                p.color = purple
                p.alpha = ((1f - q) * 150f).toInt()
                c.drawCircle(cx, cy, dp(52f) + q * dp(66f), p)
            }
            p.alpha = 255

            // sparks drifting up
            p.style = Paint.Style.FILL
            val sx = floatArrayOf(0.14f, 0.88f, 0.22f)
            val sy = floatArrayOf(0.30f, 0.44f, 0.80f)
            val sr = floatArrayOf(5f, 4f, 3.5f)
            for (k in 0 until 3) {
                val q = (t + k * 0.33f) % 1f
                p.color = 0xFFB79BFF.toInt()
                p.alpha = (sin(PI * q) * 230).toInt().coerceIn(0, 255)
                c.drawCircle(width * sx[k], height * sy[k] - q * dp(16f), dp(sr[k]), p)
            }
            p.alpha = 255

            // floating card
            val size = dp(112f)
            val dy = -dp(9f) * sin(2.0 * PI * t).toFloat()
            val rot = 1.5f * sin(2.0 * PI * t + 1.0).toFloat()
            c.save()
            c.translate(cx, cy + dy)
            c.rotate(rot)
            val r = RectF(-size / 2, -size / 2, size / 2, size / 2)
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, 0xFFA25BFF.toInt(), 0xFF6A27D6.toInt(), Shader.TileMode.CLAMP)
            p.setShadowLayer(dp(18f), 0f, dp(10f), 0x666A27D6)
            c.drawRoundRect(r, dp(34f), dp(34f), p)
            p.clearShadowLayer()
            p.shader = null

            // wifi sign, in a 64 x 64 box centred in the card
            val u = dp(64f) / 64f
            c.translate(-dp(32f), -dp(32f))
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = 5f * u
            p.color = Color.WHITE
            val arcs = arrayOf(
                floatArrayOf(8f, 26f, 32f, 4f, 56f, 26f),
                floatArrayOf(16f, 35f, 32f, 20f, 48f, 35f),
                floatArrayOf(24f, 44f, 32f, 36f, 40f, 44f)
            )
            for (i in 0 until 3) {
                val a = arcs[i]
                val path = Path()
                path.moveTo(a[0] * u, a[1] * u)
                path.quadTo(a[2] * u, a[3] * u, a[4] * u, a[5] * u)
                // outer arc lights first, inner last, then all fade
                p.alpha = (255 * (0.22f + 0.78f * wave(-0.12f * (2 - i)) )).toInt().coerceIn(0, 255)
                c.drawPath(path, p)
            }
            p.alpha = 255
            p.style = Paint.Style.FILL
            c.drawCircle(32f * u, 52f * u, 4f * u, p)

            // the slash draws itself over the sign, holds, then fades
            val s = t
            val frac = when {
                s < 0.12f -> 0f
                s < 0.5f -> (s - 0.12f) / 0.38f
                else -> 1f
            }
            val fade = if (s > 0.82f) max(0f, 1f - (s - 0.82f) / 0.18f) else 1f
            if (frac > 0f) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 6f * u
                p.color = 0xFFFFD6D6.toInt()
                p.alpha = (255 * fade).toInt()
                val x0 = 12f * u
                val y0 = 8f * u
                val x1 = 52f * u
                val y1 = 58f * u
                c.drawLine(x0, y0, x0 + (x1 - x0) * frac, y0 + (y1 - y0) * frac, p)
            }
            p.alpha = 255
            c.restore()
        }
    }
}
