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
        // dark panel with rounded top corners, like the Home page under the header
        background = object : android.graphics.drawable.Drawable() {
            private val bp = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun draw(c: Canvas) {
                val w = bounds.width().toFloat()
                val h = bounds.height().toFloat()
                val rad = dp(24f)
                // header purple showing through the two corners
                bp.shader = LinearGradient(0f, 0f, w, 0f, 0xFFA25BFF.toInt(), 0xFF6A27D6.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, rad, bp)
                bp.shader = null
                bp.color = col(R.color.lavender)
                val path = Path()
                path.addRoundRect(RectF(0f, 0f, w, h + rad), floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f), Path.Direction.CW)
                c.drawPath(path, bp)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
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
        val t0 = System.currentTimeMillis()
        Thread {
            val ok = try { isOnline() } catch (e: Exception) { false }
            val wait = 900 - (System.currentTimeMillis() - t0)
            if (wait > 0) try { Thread.sleep(wait) } catch (e: Exception) { }
            ui.post {
                busy = false
                if (ok) {
                    retryTv.text = "Try again"
                    onBack()
                } else {
                    retryTv.text = "Still offline - try again"
                }
            }
        }.start()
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

            // thin flowing curves across the page, like the ones in the header
            val cvx = width / 360f
            val cvy = height / 140f * 0.45f
            val lines = arrayOf(
                floatArrayOf(-20f, 100f, 50f, 20f, 130f, 130f, 220f, 70f, 340f, 10f, 400f, 60f),
                floatArrayOf(-20f, 120f, 70f, 60f, 150f, 140f, 250f, 90f, 350f, 60f, 400f, 100f),
                floatArrayOf(-20f, 70f, 60f, 10f, 160f, 90f, 240f, 40f, 340f, 20f, 400f, 30f)
            )
            val offs = floatArrayOf(0.05f, 0.62f, 0.34f)
            val cp = Path()
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            for (k in 0 until 3) {
                val l = lines[k]
                val dy = height * offs[k] + dp(10f) * sin(2.0 * PI * (t + k * 0.33f)).toFloat()
                cp.reset()
                cp.moveTo(l[0] * cvx, l[1] * cvy + dy)
                cp.cubicTo(l[2] * cvx, l[3] * cvy + dy, l[4] * cvx, l[5] * cvy + dy, l[6] * cvx, l[7] * cvy + dy)
                // smooth continuation (mirrored control point)
                cp.cubicTo(
                    (2 * l[6] - l[4]) * cvx, (2 * l[7] - l[5]) * cvy + dy,
                    l[8] * cvx, l[9] * cvy + dy, l[10] * cvx, l[11] * cvy + dy
                )
                p.strokeWidth = dp(1.4f)
                p.color = 0xFFB794FF.toInt()
                p.alpha = 70 - k * 12
                c.drawPath(cp, p)
            }
            p.alpha = 255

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
            // three round wifi curves, all centred on the dot
            val ccx = 32f * u
            val ccy = 50f * u
            val radii = floatArrayOf(11f, 23f, 35f)
            for (i in 0 until 3) {
                val rr = radii[i] * u
                // inner arc lights first, outer last
                p.alpha = (255 * (0.45f + 0.55f * wave(-0.12f * i))).toInt().coerceIn(0, 255)
                c.drawArc(RectF(ccx - rr, ccy - rr, ccx + rr, ccy + rr), -135f, 90f, false, p)
            }
            p.alpha = 255
            p.style = Paint.Style.FILL
            c.drawCircle(ccx, ccy, 4f * u, p)

            // the slash draws itself over the sign, holds, then fades
            val s = t
            val frac = when {
                s < 0.12f -> 0f
                s < 0.5f -> (s - 0.12f) / 0.38f
                else -> 1f
            }
            val fade = if (s > 0.82f) max(0f, 1f - (s - 0.82f) / 0.18f) else 1f
            if (frac > 0f) {
                val x0 = 10f * u
                val y0 = 10f * u
                val x1 = 54f * u
                val y1 = 56f * u
                val ex = x0 + (x1 - x0) * frac
                val ey = y0 + (y1 - y0) * frac
                p.style = Paint.Style.STROKE
                p.strokeCap = Paint.Cap.ROUND
                // dark edge so the slash cuts cleanly through the curves
                p.strokeWidth = 11f * u
                p.color = 0xFF7A33E0.toInt()
                p.alpha = (255 * fade).toInt()
                c.drawLine(x0, y0, ex, ey, p)
                p.strokeWidth = 5f * u
                p.color = Color.WHITE
                p.alpha = (255 * fade).toInt()
                c.drawLine(x0, y0, ex, ey, p)
            }
            p.alpha = 255
            c.restore()
        }
    }
}
