package com.yvibe.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.net.URL
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Side drawer: logo, the signed-in Google account (if any), the menu, and a wave footer
 * with the credit + social links. Drawn in code so it can sit on top of the web view.
 */
class Drawer(
    private val ctx: Context,
    private val root: FrameLayout,
    private val go: (String) -> Unit
) {
    companion object {
        // put your links here (leave empty and the icon shows "link coming soon")
        const val TELEGRAM = ""
        const val WHATSAPP = ""
        const val TIKTOK = ""
    }

    private val dm = ctx.resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun col(id: Int) = ContextCompat.getColor(ctx, id)
    private fun drw(id: Int) = ContextCompat.getDrawable(ctx, id)!!.mutate()

    private val scrim = View(ctx)
    private val panel = LinearLayout(ctx)
    private var attached = false
    var isOpen = false
        private set

    private val avatar = ImageView(ctx)
    private val nameTv = TextView(ctx)
    private val mailTv = TextView(ctx)
    private val acctBox = LinearLayout(ctx)
    private val tagTv = TextView(ctx)
    private var photoUrl = ""
    private val ui = Handler(Looper.getMainLooper())

    private fun panelWidth() = min(dp(304), (dm.widthPixels * 0.84f).toInt())

    private fun topInset(): Int {
        val i = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.systemBars())
        return i?.top ?: dp(24)
    }

    private fun bottomInset(): Int {
        val i = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.systemBars())
        return i?.bottom ?: 0
    }

    private fun item(icon: Int, label: String, id: String): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(22), 0, dp(18), 0)
        val tv = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        row.setBackgroundResource(tv.resourceId)
        val ic = ImageView(ctx)
        val d = drw(icon)
        d.setTint(col(R.color.ink_sub))
        ic.setImageDrawable(d)
        row.addView(ic, LinearLayout.LayoutParams(dp(24), dp(24)))
        val t = TextView(ctx)
        t.text = label
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        t.setTextColor(col(R.color.ink))
        t.setPadding(dp(18), 0, 0, 0)
        row.addView(t)
        row.setOnClickListener { close(); go(id) }
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50))
        return row
    }

    private fun divider(): View {
        val v = View(ctx)
        v.setBackgroundColor(0x1F7C3AED)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        lp.setMargins(dp(22), dp(6), dp(22), dp(6))
        v.layoutParams = lp
        return v
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun build() {
        scrim.setBackgroundColor(0x99000000.toInt())
        scrim.setOnClickListener { close() }
        scrim.alpha = 0f

        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(col(R.color.lavender))
        panel.elevation = dp(16).toFloat()
        panel.isClickable = true

        // ---- header: logo + account card ----
        val head = LinearLayout(ctx)
        head.orientation = LinearLayout.VERTICAL
        head.background = android.graphics.drawable.LayerDrawable(arrayOf(drw(R.drawable.bg_header), Deco()))
        head.setPadding(dp(18), topInset() + dp(16), dp(18), dp(20))

        val plate = FrameLayout(ctx)
        val pb = GradientDrawable()
        pb.setColor(0xFFF4F0FF.toInt())
        pb.cornerRadius = dp(16).toFloat()
        plate.background = pb
        plate.elevation = dp(4).toFloat()
        plate.setPadding(dp(14), dp(8), dp(14), dp(8))
        val logo = ImageView(ctx)
        logo.setImageResource(R.drawable.yvibe_logo)
        logo.adjustViewBounds = true
        plate.addView(logo, FrameLayout.LayoutParams(dp(124), ViewGroup.LayoutParams.WRAP_CONTENT))
        head.addView(plate, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        tagTv.text = "Your YouTube, your way"
        tagTv.setTextColor(0xCCFFFFFF.toInt())
        tagTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        val tlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tlp.topMargin = dp(14)
        tlp.leftMargin = dp(4)
        head.addView(tagTv, tlp)

        // account card: frosted, rounded, taps through to Settings
        acctBox.orientation = LinearLayout.HORIZONTAL
        acctBox.gravity = Gravity.CENTER_VERTICAL
        acctBox.visibility = View.GONE
        val cardBg = GradientDrawable()
        cardBg.cornerRadius = dp(20).toFloat()
        cardBg.setColor(0x26FFFFFF)
        cardBg.setStroke(dp(1), 0x40FFFFFF)
        acctBox.background = cardBg
        acctBox.setPadding(dp(12), dp(12), dp(14), dp(12))
        acctBox.setOnClickListener { close(); go("settings") }

        avatar.scaleType = ImageView.ScaleType.CENTER_CROP
        avatar.clipToOutline = true
        avatar.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
        }
        val ring = FrameLayout(ctx)
        val ringBg = GradientDrawable()
        ringBg.shape = GradientDrawable.OVAL
        ringBg.setColor(Color.WHITE)
        ring.background = ringBg
        ring.elevation = dp(3).toFloat()
        ring.setPadding(dp(2), dp(2), dp(2), dp(2))
        ring.addView(avatar, FrameLayout.LayoutParams(dp(52), dp(52)))
        acctBox.addView(ring, LinearLayout.LayoutParams(dp(56), dp(56)))

        val col2 = LinearLayout(ctx)
        col2.orientation = LinearLayout.VERTICAL
        col2.setPadding(dp(14), 0, 0, 0)
        nameTv.setTextColor(Color.WHITE)
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        nameTv.setTypeface(null, Typeface.BOLD)
        nameTv.maxLines = 1
        nameTv.ellipsize = TextUtils.TruncateAt.END
        mailTv.setTextColor(0xD9FFFFFF.toInt())
        mailTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        mailTv.maxLines = 1
        mailTv.ellipsize = TextUtils.TruncateAt.END
        col2.addView(nameTv)
        val mlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        mlp.topMargin = dp(2)
        col2.addView(mailTv, mlp)
        acctBox.addView(col2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val alp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        alp.topMargin = dp(18)
        head.addView(acctBox, alp)
        panel.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- menu ----
        val list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(0, dp(8), 0, dp(8))
        list.addView(item(R.drawable.ic_dr_home, "Home", "home"))
        list.addView(item(R.drawable.ic_dr_subs, "Subscriptions", "subs"))
        list.addView(divider())
        list.addView(item(R.drawable.ic_dr_saved, "Saved videos", "saved"))
        list.addView(item(R.drawable.ic_dr_history, "Watch history", "history"))
        list.addView(item(R.drawable.ic_dr_download, "Downloads", "downloads"))
        list.addView(divider())
        list.addView(item(R.drawable.ic_dr_list, "Playlists", "playlists"))
        list.addView(item(R.drawable.ic_dr_like, "Liked videos", "liked"))
        list.addView(item(R.drawable.ic_dr_later, "Watch later", "later"))
        list.addView(divider())
        list.addView(item(R.drawable.ic_dr_settings, "Settings", "settings"))
        val sv = ScrollView(ctx)
        sv.isVerticalScrollBarEnabled = false
        sv.addView(list)
        panel.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- footer: wave + credit + social ----
        val foot = FrameLayout(ctx)
        foot.addView(WaveView(ctx), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val fc = LinearLayout(ctx)
        fc.orientation = LinearLayout.VERTICAL
        fc.gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        fc.setPadding(dp(16), dp(60), dp(16), dp(14) + bottomInset())

        val follow = TextView(ctx)
        follow.text = "Follow us"
        follow.setTextColor(0xCCFFFFFF.toInt())
        follow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        follow.gravity = Gravity.CENTER
        fc.addView(follow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val icons = LinearLayout(ctx)
        icons.orientation = LinearLayout.HORIZONTAL
        icons.gravity = Gravity.CENTER
        icons.addView(social(R.drawable.ic_telegram, "Telegram", TELEGRAM))
        icons.addView(social(R.drawable.ic_whatsapp, "WhatsApp", WHATSAPP))
        icons.addView(social(R.drawable.ic_tiktok, "TikTok", TIKTOK))
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.topMargin = dp(8)
        fc.addView(icons, ilp)

        val dev = TextView(ctx)
        dev.text = "Developed by Sandun (SPMods)"
        dev.setTextColor(Color.WHITE)
        dev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        dev.setTypeface(null, Typeface.BOLD)
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlp.topMargin = dp(10)
        fc.addView(dev, dlp)
        foot.addView(fc, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        // fixed height: a match_parent wave inside a wrap_content parent would grow to fill the whole panel
        panel.addView(foot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190) + bottomInset()))
    }

    private fun social(icon: Int, name: String, link: String): View {
        val b = FrameLayout(ctx)
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor(0x33FFFFFF)
        b.background = bg
        val ic = ImageView(ctx)
        val d = drw(icon)
        d.setTint(Color.WHITE)
        ic.setImageDrawable(d)
        b.addView(ic, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        b.contentDescription = name
        b.setOnClickListener {
            if (link.isBlank()) Toast.makeText(ctx, name + " link coming soon", Toast.LENGTH_SHORT).show()
            else try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
            }
        }
        val lp = LinearLayout.LayoutParams(dp(40), dp(40))
        lp.setMargins(dp(7), 0, dp(7), 0)
        b.layoutParams = lp
        return b
    }

    /** two layered waves, purple, drawn behind the footer text */
    private inner class WaveView(c: Context) : View(c) {
        private val p1 = Paint(Paint.ANTI_ALIAS_FLAG)
        private val p2 = Paint(Paint.ANTI_ALIAS_FLAG)
        private fun wave(top: Float, amp: Float, phase: Float, turns: Float): Path {
            val w = width.toFloat()
            val h = height.toFloat()
            val path = Path()
            path.moveTo(0f, h)
            path.lineTo(0f, top)
            var x = 0f
            while (x <= w) {
                path.lineTo(x, top + amp * sin(x / w * 2f * PI.toFloat() * turns + phase))
                x += 5f
            }
            path.lineTo(w, h)
            path.close()
            return path
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            p1.color = 0x66A25BFF
            p2.shader = LinearGradient(0f, 0f, w, 0f, 0xFF8B45F5.toInt(), 0xFF6A27D6.toInt(), Shader.TileMode.CLAMP)
            canvas.drawPath(wave(dp(30).toFloat(), dp(9).toFloat(), 0.4f, 1.3f), p1)
            canvas.drawPath(wave(dp(40).toFloat(), dp(8).toFloat(), 2.6f, 1.1f), p2)
        }
    }

    // ---------- account ----------
    /** soft translucent circles behind the header */
    private inner class Deco : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            p.color = 0x1FFFFFFF
            c.drawCircle(w * 0.94f, h * 0.10f, dp(84).toFloat(), p)
            p.color = 0x14FFFFFF
            c.drawCircle(w * 0.80f, h * 0.98f, dp(60).toFloat(), p)
            p.color = 0x10FFFFFF
            c.drawCircle(w * 0.04f, h * 0.55f, dp(38).toFloat(), p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun refreshAccount() {
        Acct.sync(ctx)
        val sp = ctx.getSharedPreferences("yvibe", Context.MODE_PRIVATE)
        val email = sp.getString("acct_email", "") ?: ""
        val name = sp.getString("acct_name", "") ?: ""
        val photo = sp.getString("acct_photo", "") ?: ""
        if (email.isBlank() && name.isBlank()) {
            if (Profile.has(ctx)) {
                // no Google account: show the local profile
                tagTv.visibility = View.GONE
                acctBox.visibility = View.VISIBLE
                nameTv.text = Profile.full(ctx)
                mailTv.text = "Local profile"
                photoUrl = "local"
                val pic = Profile.photo(ctx)
                if (pic != null) avatar.setImageBitmap(pic) else avatar.setImageDrawable(initial(Profile.full(ctx)))
                return
            }
            acctBox.visibility = View.GONE
            tagTv.visibility = View.VISIBLE
            photoUrl = ""
            return
        }
        tagTv.visibility = View.GONE
        acctBox.visibility = View.VISIBLE
        nameTv.text = name.ifBlank { email.substringBefore('@') }
        mailTv.text = if (email.isBlank()) "Signed in with Google" else email
        val key = nameTv.text.toString() + "|" + photo
        if (key != photoUrl) {
            photoUrl = key
            avatar.setImageDrawable(initial(nameTv.text.toString()))
            if (photo.isNotBlank()) {
                Thread {
                    try {
                        val bmp = BitmapFactory.decodeStream(URL(photo).openStream())
                        if (bmp != null) ui.post { if (key == photoUrl) avatar.setImageBitmap(bmp) }
                    } catch (e: Exception) {
                    }
                }.start()
            }
        }
    }

    private fun initial(n: String): android.graphics.drawable.Drawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(0x44FFFFFF)
        val bmp = Bitmap.createBitmap(dp(52), dp(52), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val pa = Paint(Paint.ANTI_ALIAS_FLAG)
        pa.color = 0xFF7C3AED.toInt()
        c.drawCircle(bmp.width / 2f, bmp.height / 2f, bmp.width / 2f, pa)
        pa.color = Color.WHITE
        pa.textSize = dp(23).toFloat()
        pa.textAlign = Paint.Align.CENTER
        pa.typeface = Typeface.DEFAULT_BOLD
        c.drawText(n.take(1).uppercase(), bmp.width / 2f, bmp.height / 2f + dp(8), pa)
        return android.graphics.drawable.BitmapDrawable(ctx.resources, bmp)
    }

    // ---------- open / close ----------
    fun open() {
        if (isOpen) return
        if (!attached) {
            build()
            root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            root.addView(panel, FrameLayout.LayoutParams(panelWidth(), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
            attached = true
        }
        refreshAccount()
        scrim.visibility = View.VISIBLE
        panel.visibility = View.VISIBLE
        scrim.bringToFront()
        panel.bringToFront()
        panel.translationX = -panelWidth().toFloat()
        isOpen = true
        panel.animate().translationX(0f).setDuration(230).setInterpolator(DecelerateInterpolator()).start()
        scrim.animate().alpha(1f).setDuration(230).start()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        panel.animate().translationX(-panelWidth().toFloat()).setDuration(190).withEndAction {
            panel.visibility = View.GONE
            scrim.visibility = View.GONE
        }.start()
        scrim.animate().alpha(0f).setDuration(190).start()
    }
}
