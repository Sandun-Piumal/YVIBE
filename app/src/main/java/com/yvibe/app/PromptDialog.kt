package com.yvibe.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** A rounded text-input dialog in the app's look (light / dark). */
object PromptDialog {
    fun show(act: Activity, title: String, hint: String, ok: String, done: (String) -> Unit) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val night = (act.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        fun c(l: String, n: String) = Color.parseColor(if (night) n else l)

        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(act)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(22), dp(22), dp(22), dp(16))
        val bg = GradientDrawable()
        bg.setColor(c("#FFFFFF", "#1E1A2E"))
        bg.cornerRadius = dp(28).toFloat()
        root.background = bg

        val t = TextView(act)
        t.text = title
        t.setTextColor(c("#1E1B3A", "#F1ECFF"))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        root.addView(t)

        val input = EditText(act)
        input.hint = hint
        input.setHintTextColor(c("#9A97B8", "#7F7AA3"))
        input.setTextColor(c("#1E1B3A", "#F1ECFF"))
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_DONE
        input.setSingleLine()
        input.setPadding(dp(16), dp(12), dp(16), dp(12))
        val ib = GradientDrawable()
        ib.setColor(c("#F4F0FF", "#2A2440"))
        ib.cornerRadius = dp(16).toFloat()
        ib.setStroke(dp(1), c("#D9CCF7", "#463E63"))
        input.background = ib
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.topMargin = dp(16)
        root.addView(input, ilp)

        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        rlp.topMargin = dp(20)

        val cancel = TextView(act)
        cancel.text = "Cancel"
        cancel.setTextColor(c("#6B6890", "#A9A5C9"))
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        cancel.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        cancel.setPadding(dp(18), dp(10), dp(18), dp(10))
        cancel.setOnClickListener { dlg.dismiss() }
        row.addView(cancel)

        val create = TextView(act)
        create.text = ok
        create.setTextColor(Color.WHITE)
        create.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        create.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        create.setPadding(dp(24), dp(10), dp(24), dp(10))
        val cb = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#5B21B6"), Color.parseColor("#7C3AED")))
        cb.cornerRadius = dp(22).toFloat()
        create.background = cb
        create.alpha = 0.45f
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.leftMargin = dp(6)
        row.addView(create, clp)
        root.addView(row, rlp)

        fun submit() {
            val n = input.text.toString().trim()
            if (n.isEmpty()) return
            dlg.dismiss()
            done(n)
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { create.alpha = if (s.toString().trim().isEmpty()) 0.45f else 1f }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        create.setOnClickListener { submit() }
        input.setOnEditorActionListener { _, _, _ -> submit(); true }

        dlg.setContentView(root)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((act.resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.5f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dlg.show()
        input.requestFocus()
    }
}
