package com.yvibe.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.*
import androidx.core.content.ContextCompat

/**
 * The first-run / profile dialog: two tabs, Local (name + picture) and Google (sign in).
 * `editing` = opened from Settings to change the local profile.
 */
class Onboarding(
    private val act: Activity,
    private val editing: Boolean,
    private val cb: Callbacks
) {
    interface Callbacks {
        fun pickPhoto()
        fun create(first: String, last: String, photo: Bitmap?)
        fun google()
        fun restore()
        fun skip() {}
    }

    private val d = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val night = (act.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES
    private fun c(l: String, n: String) = Color.parseColor(if (night) n else l)

    private val dlg = Dialog(act)
    var onGone: (() -> Unit)? = null
    private val avatar = ImageView(act)
    private var photo: Bitmap? = null
    private var tab = 0

    private fun pill(fill: String, stroke: String?, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(Color.parseColor(fill))
        g.cornerRadius = dp(r).toFloat()
        if (stroke != null) g.setStroke(dp(1), Color.parseColor(stroke))
        return g
    }

    private fun primary(text: String): TextView {
        val t = TextView(act)
        t.text = text
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.setPadding(dp(20), dp(14), dp(20), dp(14))
        t.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#5B21B6"), Color.parseColor("#7C3AED"))).also { it.cornerRadius = dp(26).toFloat() }
        return t
    }

    private fun link(text: String): TextView {
        val t = TextView(act)
        t.text = text
        t.gravity = Gravity.CENTER
        t.setTextColor(c("#6D3BD6", "#CDB8FF"))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.setPadding(dp(12), dp(12), dp(12), dp(12))
        return t
    }

    private fun field(hint: String, value: String): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setText(value)
        e.setHintTextColor(c("#9A97B8", "#7F7AA3"))
        e.setTextColor(c("#1E1B3A", "#F1ECFF"))
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        e.setSingleLine()
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        e.background = pill(if (night) "#2A2440" else "#F4F0FF", if (night) "#463E63" else "#D9CCF7", 16)
        return e
    }

    fun setPhoto(b: Bitmap?) {
        if (b == null) return
        photo = b
        avatar.setPadding(0, 0, 0, 0)
        avatar.imageTintList = null
        avatar.setImageBitmap(b)
    }

    fun show() {
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setCancelable(editing)
        dlg.setCanceledOnTouchOutside(editing)
        dlg.setOnDismissListener { onGone?.invoke() }

        val root = LinearLayout(act)
        root.orientation = LinearLayout.VERTICAL
        root.background = pill(if (night) "#1E1A2E" else "#FFFFFF", null, 30)
        root.setPadding(dp(22), dp(22), dp(22), dp(14))

        // title
        val plate = FrameLayout(act)
        plate.background = pill("#F4F0FF", if (night) "#463E63" else "#E4DBFB", 16)
        plate.setPadding(dp(12), dp(6), dp(12), dp(6))
        val logo = ImageView(act)
        logo.setImageResource(R.drawable.yvibe_logo)
        logo.adjustViewBounds = true
        plate.addView(logo, FrameLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT))
        val pl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pl.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(plate, pl)

        val title = TextView(act)
        title.text = if (editing) "Your local profile" else "Welcome to YVIBE"
        title.gravity = Gravity.CENTER
        title.setTextColor(c("#1E1B3A", "#F1ECFF"))
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        val tl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tl.topMargin = dp(14)
        root.addView(title, tl)

        val sub = TextView(act)
        sub.text = if (editing) "Shown in the menu and Settings" else "Choose how you want to use the app"
        sub.gravity = Gravity.CENTER
        sub.setTextColor(c("#6B6890", "#A9A5C9"))
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        root.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // tabs
        val seg = LinearLayout(act)
        seg.orientation = LinearLayout.HORIZONTAL
        seg.background = pill(if (night) "#2A2440" else "#F0EAFF", null, 22)
        seg.setPadding(dp(4), dp(4), dp(4), dp(4))
        val tLocal = TextView(act)
        val tGoogle = TextView(act)
        for ((i, t) in listOf(tLocal, tGoogle).withIndex()) {
            t.text = if (i == 0) "Local" else "Google"
            t.gravity = Gravity.CENTER
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            t.setPadding(0, dp(10), 0, dp(10))
            seg.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val sl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sl.topMargin = dp(18)
        if (!editing) root.addView(seg, sl)

        val body = FrameLayout(act)
        val bl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bl.topMargin = dp(18)
        root.addView(body, bl)

        val localView = buildLocal()
        val googleView = buildGoogle()
        body.addView(localView)
        body.addView(googleView)

        fun select(i: Int) {
            tab = i
            localView.visibility = if (i == 0) View.VISIBLE else View.GONE
            googleView.visibility = if (i == 1) View.VISIBLE else View.GONE
            for ((k, t) in listOf(tLocal, tGoogle).withIndex()) {
                if (k == i) {
                    t.setTextColor(Color.WHITE)
                    t.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#5B21B6"), Color.parseColor("#7C3AED"))).also { it.cornerRadius = dp(18).toFloat() }
                } else {
                    t.setTextColor(c("#6B6890", "#A9A5C9"))
                    t.background = null
                }
            }
        }
        tLocal.setOnClickListener { select(0) }
        tGoogle.setOnClickListener { select(1) }
        select(0)

        if (!editing) {
            val need = TextView(act)
            need.text = "Choose Local or Google to continue"
            need.gravity = Gravity.CENTER
            need.setTextColor(c("#6B6890", "#A9A5C9"))
            need.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            need.setPadding(0, dp(12), 0, dp(4))
            root.addView(need, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val sv = ScrollView(act)
        sv.isVerticalScrollBarEnabled = false
        sv.addView(root)
        dlg.setContentView(sv)
        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout((act.resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
            setDimAmount(0.6f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dlg.show()
    }

    private fun buildLocal(): View {
        val v = LinearLayout(act)
        v.orientation = LinearLayout.VERTICAL
        v.gravity = Gravity.CENTER_HORIZONTAL

        // picture
        val wrap = FrameLayout(act)
        avatar.scaleType = ImageView.ScaleType.CENTER_CROP
        avatar.setImageResource(R.drawable.ic_dr_person)
        avatar.imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#9A7BE8"))
        avatar.setPadding(dp(22), dp(22), dp(22), dp(22))
        avatar.background = pill(if (night) "#2D2542" else "#EDE5FF", null, 48)
        avatar.clipToOutline = true
        avatar.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, o: android.graphics.Outline) { o.setOval(0, 0, view.width, view.height) }
        }
        wrap.addView(avatar, FrameLayout.LayoutParams(dp(96), dp(96)))
        val badge = ImageView(act)
        badge.setImageResource(R.drawable.ic_dr_add)
        badge.imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        badge.setPadding(dp(6), dp(6), dp(6), dp(6))
        badge.background = GradientDrawable().also { it.shape = GradientDrawable.OVAL; it.setColor(Color.parseColor("#7C3AED")); it.setStroke(dp(2), if (night) Color.parseColor("#1E1A2E") else Color.WHITE) }
        wrap.addView(badge, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.BOTTOM or Gravity.END))
        wrap.setOnClickListener { cb.pickPhoto() }
        v.addView(wrap, LinearLayout.LayoutParams(dp(96), dp(96)))
        val hint = TextView(act)
        hint.text = "Tap to add a picture"
        hint.setTextColor(c("#6B6890", "#A9A5C9"))
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        hint.setPadding(0, dp(8), 0, 0)
        v.addView(hint)

        val existing = Profile.photo(act)
        if (editing && existing != null) setPhoto(existing)

        val names = LinearLayout(act)
        names.orientation = LinearLayout.HORIZONTAL
        val fn = field("First name", if (editing) Profile.first(act) else "")
        val ln = field("Last name", if (editing) Profile.last(act) else "")
        val lp1 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp1.rightMargin = dp(5)
        val lp2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp2.leftMargin = dp(5)
        names.addView(fn, lp1)
        names.addView(ln, lp2)
        val nl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        nl.topMargin = dp(16)
        v.addView(names, nl)

        val note = TextView(act)
        note.text = "Your liked videos, Watch later, playlists and subscriptions are kept on this phone under this profile."
        note.setTextColor(c("#6B6890", "#A9A5C9"))
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        note.setPadding(dp(4), dp(10), dp(4), 0)
        v.addView(note)

        val go = primary(if (editing) "Save" else "Create profile")
        go.alpha = if (fn.text.isNotBlank()) 1f else 0.45f
        fn.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { go.alpha = if (s.toString().isNotBlank()) 1f else 0.45f }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        go.setOnClickListener {
            val f = fn.text.toString().trim()
            if (f.isEmpty()) { Toast.makeText(act, "Enter your first name", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            dlg.dismiss()
            cb.create(f, ln.text.toString().trim(), photo)
        }
        val gl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gl.topMargin = dp(16)
        v.addView(go, gl)

        if (!editing) {
            val rs = link("Restore from a backup")
            rs.setOnClickListener { dlg.dismiss(); cb.restore() }
            v.addView(rs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return v
    }

    private fun buildGoogle(): View {
        val v = LinearLayout(act)
        v.orientation = LinearLayout.VERTICAL
        v.gravity = Gravity.CENTER_HORIZONTAL

        val g = TextView(act)
        g.text = "G"
        g.gravity = Gravity.CENTER
        g.setTextColor(Color.parseColor("#4285F4"))
        g.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
        g.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        g.background = GradientDrawable().also {
            it.shape = GradientDrawable.OVAL
            it.setColor(if (night) Color.parseColor("#2D2542") else Color.WHITE)
            it.setStroke(dp(1), if (night) Color.parseColor("#463E63") else Color.parseColor("#E4DBFB"))
        }
        v.addView(g, LinearLayout.LayoutParams(dp(96), dp(96)))

        val t = TextView(act)
        t.text = "Sign in with your Google account to use YouTube as you do in the official app."
        t.gravity = Gravity.CENTER
        t.setTextColor(c("#1E1B3A", "#F1ECFF"))
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        t.setPadding(dp(6), dp(14), dp(6), 0)
        v.addView(t)

        val items = listOf("Your subscriptions feed", "Likes and playlists on YouTube", "Watch history and recommendations")
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(18), dp(12), dp(18), dp(12))
        box.background = pill(if (night) "#2A2440" else "#F4F0FF", null, 18)
        for (s in items) {
            val r = TextView(act)
            r.text = "✓  " + s
            r.setTextColor(c("#4B3A8A", "#CDB8FF"))
            r.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            r.setPadding(0, dp(3), 0, dp(3))
            box.addView(r)
        }
        val bl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bl.topMargin = dp(14)
        v.addView(box, bl)

        val go = primary("Sign in with Google")
        go.setOnClickListener { dlg.dismiss(); cb.google() }
        val gl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gl.topMargin = dp(16)
        v.addView(go, gl)

        val note = TextView(act)
        note.text = "You will be taken to YouTube to sign in."
        note.gravity = Gravity.CENTER
        note.setTextColor(c("#6B6890", "#A9A5C9"))
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        note.setPadding(0, dp(10), 0, dp(2))
        v.addView(note)
        return v
    }
}
