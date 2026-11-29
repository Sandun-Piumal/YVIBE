package com.yvibe.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/** A simple rounded bottom sheet with a title and a list of rows. */
class Sheet(private val act: Activity, title: String, private val bottomInset: Int) {

    class Row(val icon: Int, val label: String, val sub: String, val onClick: (() -> Unit)?)

    private val dlg = Dialog(act)
    private val root = LinearLayout(act)
    private val list = LinearLayout(act)

    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    private val night = (act.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    private fun c(light: String, dark: String) = Color.parseColor(if (night) dark else light)

    private class MaxScroll(ctx: Context, private val maxH: Int) : ScrollView(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }
    }

    init {
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        root.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(c("#FFFFFF", "#1E1A2E"))
        val r = dp(28).toFloat()
        bg.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        root.background = bg
        root.setPadding(dp(16), dp(10), dp(16), dp(14) + bottomInset)

        val handle = View(act)
        val hb = GradientDrawable()
        hb.setColor(c("#D9D3EE", "#3A3556"))
        hb.cornerRadius = dp(2).toFloat()
        handle.background = hb
        val hlp = LinearLayout.LayoutParams(dp(42), dp(4))
        hlp.gravity = Gravity.CENTER_HORIZONTAL
        hlp.bottomMargin = dp(14)
        root.addView(handle, hlp)

        val t = TextView(act)
        t.text = title
        t.setTextColor(c("#1E1B3A", "#F1ECFF"))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.maxLines = 2
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.setPadding(dp(4), 0, dp(4), dp(8))
        root.addView(t)

        list.orientation = LinearLayout.VERTICAL
        val sc = MaxScroll(act, (act.resources.displayMetrics.heightPixels * 0.62f).toInt())
        sc.addView(list)
        root.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.45f)
        }
    }

    fun setRows(rows: List<Row>) {
        list.removeAllViews()
        for (r in rows) list.addView(view(r))
    }

    fun setLoading(text: String) {
        list.removeAllViews()
        val l = LinearLayout(act)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        l.setPadding(dp(8), dp(14), dp(8), dp(14))
        val pb = ProgressBar(act)
        l.addView(pb, LinearLayout.LayoutParams(dp(26), dp(26)))
        val tv = TextView(act)
        tv.text = text
        tv.setTextColor(c("#6B6890", "#A9A5C9"))
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        tv.setPadding(dp(14), 0, 0, 0)
        l.addView(tv)
        list.addView(l)
    }

    fun show() {
        dlg.show()
        root.post {
            root.translationY = root.height.toFloat()
            root.animate().translationY(0f).setDuration(240).start()
        }
    }

    fun dismiss() {
        root.animate().translationY(root.height.toFloat()).setDuration(180).withEndAction {
            try { dlg.dismiss() } catch (e: Exception) { }
        }.start()
    }

    private fun view(r: Row): View {
        // section header: no icon and no click
        if (r.icon == 0 && r.onClick == null) {
            val h = TextView(act)
            h.text = r.label
            h.setTextColor(Color.parseColor("#7C3AED"))
            h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            h.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            h.setPadding(dp(6), dp(12), dp(6), dp(4))
            return h
        }
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(6), dp(9), dp(6), dp(9))
        val tv = TypedValue()
        act.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        row.setBackgroundResource(tv.resourceId)

        val circle = LinearLayout(act)
        val cb = GradientDrawable()
        cb.shape = GradientDrawable.OVAL
        cb.setColor(Color.parseColor("#7C3AED"))
        circle.background = cb
        circle.gravity = Gravity.CENTER
        val img = ImageView(act)
        img.setImageResource(r.icon)
        circle.addView(img, LinearLayout.LayoutParams(dp(20), dp(20)))
        row.addView(circle, LinearLayout.LayoutParams(dp(42), dp(42)))

        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(14), 0, 0, 0)
        val a = TextView(act)
        a.text = r.label
        a.setTextColor(c("#1E1B3A", "#F1ECFF"))
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        a.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        col.addView(a)
        if (r.sub.isNotEmpty()) {
            val b = TextView(act)
            b.text = r.sub
            b.setTextColor(c("#6B6890", "#A9A5C9"))
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            col.addView(b)
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val click = r.onClick
        if (click != null) {
            row.setOnClickListener {
                dismiss()
                click()
            }
        }
        return row
    }
}
