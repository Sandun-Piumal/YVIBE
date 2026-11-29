package com.yvibe.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/** Grey placeholder shapes with a moving shine, shown while a page is loading. mode: 0 feed, 1 watch page, 2 shorts */
class SkeletonView(ctx: Context) : View(ctx) {
    var mode = 0
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1300
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    private fun dp(v: Float) = v * d

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) { if (!anim.isStarted) anim.start() } else anim.cancel()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    private fun box(c: Canvas, l: Float, t: Float, rt: Float, b: Float, rad: Float) {
        r.set(l, t, rt, b)
        c.drawRoundRect(r, rad, rad, paint)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        c.drawColor(if (night) 0xFF15121F.toInt() else 0xFFF4F0FF.toInt())
        val x0 = -0.7f * w + phase * 2.4f * w
        paint.shader = LinearGradient(
            x0, 0f, x0 + 0.7f * w, 0f,
            if (night) intArrayOf(0xFF272138.toInt(), 0xFF383052.toInt(), 0xFF272138.toInt()) else intArrayOf(0xFFE7DFFA.toInt(), 0xFFF9F6FF.toInt(), 0xFFE7DFFA.toInt()),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        val m = dp(14f)

        if (mode == 2) {
            box(c, dp(12f), dp(10f), w - dp(12f), h - dp(4f), dp(24f))
            return
        }

        var y = dp(12f)
        if (mode == 1) {
            val vh = w * 9f / 16f
            box(c, 0f, 0f, w, vh, 0f)
            y = vh + dp(16f)
            box(c, m, y, w - m, y + dp(18f), dp(7f)); y += dp(26f)
            box(c, m, y, w * 0.55f, y + dp(14f), dp(7f)); y += dp(32f)
            c.drawCircle(m + dp(20f), y + dp(20f), dp(20f), paint)
            box(c, m + dp(52f), y + dp(8f), m + dp(52f) + w * 0.35f, y + dp(22f), dp(7f))
            box(c, w - m - dp(96f), y + dp(4f), w - m, y + dp(36f), dp(18f)); y += dp(56f)
            var x = m
            for (i in 0 until 4) {
                box(c, x, y, x + dp(84f), y + dp(40f), dp(20f))
                x += dp(94f)
            }
            y += dp(60f)
        } else {
            var x = m
            val ws = floatArrayOf(70f, 92f, 78f, 100f, 84f)
            for (i in ws.indices) {
                if (x > w) break
                box(c, x, y, x + dp(ws[i]), y + dp(34f), dp(17f))
                x += dp(ws[i] + 10f)
            }
            y += dp(34f + 16f)
        }

        while (y < h) {
            val th = (w - 2 * m) * 9f / 16f
            box(c, m, y, w - m, y + th, dp(18f))
            y += th + dp(12f)
            c.drawCircle(m + dp(20f), y + dp(20f), dp(20f), paint)
            box(c, m + dp(52f), y + dp(4f), w - m - dp(30f), y + dp(18f), dp(7f))
            box(c, m + dp(52f), y + dp(26f), m + dp(52f) + w * 0.4f, y + dp(38f), dp(6f))
            y += dp(40f + 24f)
        }
    }
}
