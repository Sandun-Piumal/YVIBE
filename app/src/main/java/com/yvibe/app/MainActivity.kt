package com.yvibe.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import android.os.Handler
import android.os.Looper
import android.app.PictureInPictureParams
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.webkit.CookieManager
import java.net.HttpURLConnection
import java.net.URL
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.ByteArrayInputStream

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var drawer: Drawer
    private var restoreReplace = false
    private var onboarding: Onboarding? = null
    private var onboardShowing = false
    @Volatile private var noMediaUntil = 0L   // after leaving a video / Short the old page may still report its state
    private var googleGraceUntil = 0L      // while signing in, the dialog is not shown again
    private val pickPhoto = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onboarding?.setPhoto(loadSquare(uri))
    }

    private fun onboarded(): Boolean {
        val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
        if (sp.getBoolean("onboarded", false)) return true
        // already signed in with Google (an account was seen), or a profile exists: nothing more to ask
        if ((sp.getString("acct_email", "") ?: "").isNotBlank() || (sp.getString("acct_name", "") ?: "").isNotBlank() || Profile.has(applicationContext)) {
            sp.edit().putBoolean("onboarded", true).apply()
            return true
        }
        return false
    }

    /** a page of YouTube finished loading: if neither a profile nor a Google sign-in exists, ask again */
    private fun checkOnboard() {
        if (onboarded() || onboardShowing || System.currentTimeMillis() < googleGraceUntil) return
        web.evaluateJavascript("(function(){try{return !!(window.ytcfg&&ytcfg.get&&ytcfg.get('LOGGED_IN'));}catch(e){return false;}})()") { r ->
            if (r == "true") {
                getSharedPreferences("yvibe", MODE_PRIVATE).edit().putBoolean("onboarded", true).apply()
            } else if (!onboarded() && !onboardShowing && System.currentTimeMillis() >= googleGraceUntil) {
                showOnboarding(false)
            }
        }
    }
    private val pickBackup = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) doRestore(uri) else if (!onboarded()) showOnboarding(false)
    }
    private val queue = ArrayList<String>()   // a playlist being played from the library
    private var queueName = ""
    private lateinit var progress: ProgressBar
    private lateinit var header: View
    private lateinit var normalRow: View
    private lateinit var searchRow: View
    private lateinit var searchInput: EditText
    private lateinit var skel: SkeletonView
    private lateinit var sug: android.widget.ScrollView
    private lateinit var sugBox: LinearLayout
    private lateinit var bottomNav: View
    private lateinit var insetsController: WindowInsetsControllerCompat

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var statusTop = 0
    private var navInset = 0
    private var watchMode = false
    private var shortsMode = false
    private var hasBrowsed = false   // true once you open anything other than the welcome page

    private class Tab(
        val box: View, val icon: ImageView, val label: TextView, val bar: View,
        val url: String, val outline: Int, val filled: Int
    )
    private val tabs = mutableListOf<Tab>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(themeMode())
        setTheme(R.style.Theme_YVIBE)          // leave the splash theme
        super.onCreate(savedInstanceState)
        delegate.localNightMode = themeMode()   // the saved choice always wins over the phone's mode
        hasBrowsed = getSharedPreferences("yvibe", MODE_PRIVATE).getBoolean("used", false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val root = findViewById<View>(R.id.root)
        web = findViewById(R.id.webView)
        progress = findViewById(R.id.progress)
        header = findViewById(R.id.header)
        normalRow = findViewById(R.id.normalRow)
        searchRow = findViewById(R.id.searchRow)
        searchInput = findViewById(R.id.searchInput)
        bottomNav = findViewById(R.id.bottomNav)

        insetsController = WindowInsetsControllerCompat(window, root)
        insetsController.isAppearanceLightStatusBars = false      // white icons on the purple header
        insetsController.isAppearanceLightNavigationBars = true

        // header goes under the status bar, bottom nav floats above the gesture bar
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusTop = bars.top
            navInset = bars.bottom
            applyHeaderPadding()
            val lp = bottomNav.layoutParams as FrameLayout.LayoutParams
            lp.bottomMargin = bars.bottom + dp(14)
            bottomNav.layoutParams = lp
            insets
        }

        web.setBackgroundColor(Color.TRANSPARENT)
        // make sure the page can take the keyboard (Google sign-in fields, comment box ...)
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.setOnTouchListener { v, e ->
            if (e.action == android.view.MotionEvent.ACTION_DOWN && !v.hasFocus()) v.requestFocus()
            false
        }

        val wc = findViewById<FrameLayout>(R.id.webContainer)
        skel = SkeletonView(this)
        skel.visibility = View.GONE
        wc.addView(skel, 1, FrameLayout.LayoutParams(-1, -1))
        offlineV = OfflineView(this, { reach("https://m.youtube.com/generate_204") || reach("https://www.gstatic.com/generate_204") }, { backOnline() }, { web.loadUrl(LIB_URL + "#downloads") })
        offlineV.visibility = View.GONE
        wc.addView(offlineV, FrameLayout.LayoutParams(-1, -1))
        watchNetwork()
        probeNow()
        sug = android.widget.ScrollView(this)
        sug.setBackgroundColor(ContextCompat.getColor(this, R.color.lavender))
        sug.visibility = View.GONE
        sugBox = LinearLayout(this)
        sugBox.orientation = LinearLayout.VERTICAL
        sugBox.setPadding(0, dp(6), 0, dp(120))
        sug.addView(sugBox, FrameLayout.LayoutParams(-1, -2))
        wc.addView(sug, FrameLayout.LayoutParams(-1, -1))

        setupHeader()
        setupTabs()
        setupWebView()

        // media notification buttons -> the page's video
        PlaybackService.controller = { action, arg ->
            runOnUiThread {
                if (action == "close") {
                    (miniWeb ?: web).evaluateJavascript("window.__yvCtl&&window.__yvCtl('pause',0);", null)
                    finishAndRemoveTask()
                    return@runOnUiThread
                }
                (miniWeb ?: web).evaluateJavascript("window.__yvCtl&&window.__yvCtl('" + action + "'," + arg + ");", null)
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
        }
        updateBell()
        handleNotifIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    ::drawer.isInitialized && drawer.isOpen -> drawer.close()
                    searchRow.visibility == View.VISIBLE -> closeSearch()
                    watchMode && pf("mini") && PlaybackService.playing && web.canGoBack() -> minimize()
                    web.canGoBack() -> web.goBack()
                    else -> if (PlaybackService.playing) moveTaskToBack(true) else finish()
                }
            }
        })

        if (savedInstanceState == null) web.loadUrl(if (hasBrowsed) BASE else START_URL) else web.restoreState(savedInstanceState)
        if (savedInstanceState == null && !onboarded()) {
            web.post { showOnboarding(false) }
        }
    }

    private fun applyHeaderPadding() {
        if (watchMode) header.setPadding(header.paddingLeft, statusTop, header.paddingRight, 0)
        else header.setPadding(header.paddingLeft, statusTop + dp(4), header.paddingRight, dp(10))
    }

    /** While a video is open: no purple header, no bottom bar (like the official app). */
    private fun setWatchMode(on: Boolean) {
        if (on == watchMode) return
        watchMode = on
        val container = findViewById<View>(R.id.webContainer)
        val clp = container.layoutParams as LinearLayout.LayoutParams
        val corners = listOf<View>(findViewById(R.id.cornerTl), findViewById(R.id.cornerTr))
        if (on) {
            searchInput.clearFocus()
            normalRow.visibility = View.GONE
            searchRow.visibility = View.GONE
            if (::sug.isInitialized) sug.visibility = View.GONE
            header.setBackgroundColor(Color.BLACK)
            clp.topMargin = 0
            corners.forEach { it.visibility = View.GONE }
            bottomNav.visibility = View.GONE
        } else {
            header.setBackgroundResource(R.drawable.bg_header)
            normalRow.visibility = View.VISIBLE
            clp.topMargin = 0
            corners.forEach { it.visibility = View.VISIBLE }
            bottomNav.visibility = View.VISIBLE
        }
        container.layoutParams = clp
        applyHeaderPadding()
    }

    // Shorts: show the player as a rounded card that stops above the bottom bar
    private fun setShortsMode(on: Boolean) {
        if (on == shortsMode) return
        shortsMode = on
        val container = findViewById<View>(R.id.webContainer)
        val clp = container.layoutParams as LinearLayout.LayoutParams
        val wlp = web.layoutParams as FrameLayout.LayoutParams
        clp.topMargin = 0
        clp.leftMargin = 0
        clp.rightMargin = 0
        if (on) {
            clp.bottomMargin = navInset + dp(14 + 72 + 10)
            wlp.leftMargin = dp(12)
            wlp.rightMargin = dp(12)
            wlp.topMargin = dp(10)
            web.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(24).toFloat())
                }
            }
            web.clipToOutline = true
        } else {
            clp.bottomMargin = 0
            wlp.leftMargin = 0
            wlp.rightMargin = 0
            wlp.topMargin = 0
            web.clipToOutline = false
        }
        container.layoutParams = clp
        web.layoutParams = wlp
    }

    // ---------- Header: menu, search, bell ----------
    private fun setupHeader() {
        drawer = Drawer(this, findViewById<FrameLayout>(R.id.root)) { id ->
            val url = when (id) {
                "home" -> if (hasBrowsed) BASE else START_URL
                "subs" -> {
                    val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
                    // signed in: YouTube's own feed; otherwise the channels kept on this phone
                    if ((sp.getString("acct_email", "") ?: "").isNotBlank() || (sp.getString("acct_name", "") ?: "").isNotBlank()) "$BASE/feed/subscriptions"
                    else ACCOUNT_URL + "#subs"
                }
                "history" -> LIB_URL + "#history"
                "saved" -> LIB_URL
                "downloads" -> LIB_URL + "#downloads"
                "playlists" -> LIB_URL + "#playlists"
                "liked" -> ACCOUNT_URL + "#liked"
                "later" -> ACCOUNT_URL + "#later"
                else -> SETTINGS_URL
            }
            if (id != "home") closeMini(true)
            stopPagePlayback()
            web.loadUrl(url)
        }
        findViewById<View>(R.id.menuBtn).setOnClickListener { drawer.open() }

        findViewById<View>(R.id.bellBtn).setOnClickListener {
            web.loadUrl(NOTIF_URL)
        }

        findViewById<View>(R.id.searchBtn).setOnClickListener { openSearch() }
        findViewById<View>(R.id.searchBack).setOnClickListener { closeSearch() }
        findViewById<View>(R.id.searchGo).setOnClickListener { doSearch() }
        searchInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { doSearch(); true } else false
        }
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                if (searchRow.visibility == View.VISIBLE) suggest(e?.toString() ?: "")
            }
        })
    }

    // ---------- search suggestions (like the official app) ----------
    private val sugH = Handler(Looper.getMainLooper())
    private var sugSeq = 0

    private fun recents(): List<String> {
        val out = ArrayList<String>()
        try {
            val a = org.json.JSONArray(getSharedPreferences("yvibe", MODE_PRIVATE).getString("recents", "[]"))
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveRecent(q: String) {
        val l = recents().filter { !it.equals(q, true) }.toMutableList()
        l.add(0, q)
        val a = org.json.JSONArray()
        l.take(12).forEach { a.put(it) }
        getSharedPreferences("yvibe", MODE_PRIVATE).edit().putString("recents", a.toString()).apply()
    }

    private fun suggest(q: String) {
        sugH.removeCallbacksAndMessages(null)
        val my = ++sugSeq
        if (q.isBlank()) { showSug(recents(), true); return }
        sugH.postDelayed({
            Thread {
                try {
                    val c = URL("https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=" + Uri.encode(q))
                        .openConnection() as HttpURLConnection
                    c.connectTimeout = 4000
                    c.readTimeout = 4000
                    val arr = org.json.JSONArray(c.inputStream.bufferedReader().readText()).getJSONArray(1)
                    val l = ArrayList<String>()
                    for (i in 0 until arr.length()) l.add(arr.getString(i))
                    runOnUiThread { if (my == sugSeq && searchRow.visibility == View.VISIBLE) showSug(l, false) }
                } catch (e: Exception) {
                }
            }.start()
        }, 150)
    }

    private fun showSug(items: List<String>, recent: Boolean) {
        sugBox.removeAllViews()
        sug.visibility = View.VISIBLE
        val ink = ContextCompat.getColor(this, R.color.ink)
        for (t in items) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(18), 0, dp(6), 0)
            val ic = ImageView(this)
            ic.setImageResource(if (recent) R.drawable.ic_sug_clock else R.drawable.ic_sug_search)
            row.addView(ic, LinearLayout.LayoutParams(dp(22), dp(22)))
            val tv = TextView(this)
            tv.text = t
            tv.setTextColor(ink)
            tv.textSize = 16f
            tv.maxLines = 1
            tv.ellipsize = android.text.TextUtils.TruncateAt.END
            tv.setPadding(dp(16), 0, dp(8), 0)
            row.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
            val fill = ImageView(this)
            fill.setImageResource(R.drawable.ic_sug_fill)
            fill.setPadding(dp(10), dp(10), dp(10), dp(10))
            fill.setOnClickListener { searchInput.setText(t); searchInput.setSelection(t.length) }
            row.addView(fill, LinearLayout.LayoutParams(dp(44), dp(44)))
            row.setOnClickListener { searchInput.setText(t); searchInput.setSelection(t.length); doSearch() }
            sugBox.addView(row, LinearLayout.LayoutParams(-1, dp(50)))
        }
    }

    private val skelH = Handler(Looper.getMainLooper())
    private val skelHide = Runnable { hideSkeleton() }

    private fun showSkeleton(url: String) {
        if (!url.startsWith("http") || url.contains("yvibe.local")) { hideSkeleton(); return }
        showSkeletonMode(
            when {
                url.contains("/watch") -> 1
                url.contains("/shorts") -> 2
                else -> 0
            }
        )
    }

    private var startupChecking = true
    private var skelWanted = -1

    private var lastOk = 0L

    private fun showSkeletonMode(mode: Int) {
        // check the connection first, on every page change: no loading screen while offline
        if (startupChecking || !netOnline || probeFailed || forcedOffline) {
            skelWanted = mode
            skelH.removeCallbacks(skelHide)
            skel.visibility = View.GONE
            return
        }
        if (System.currentTimeMillis() - lastOk > 3000) {
            // result is old: test now, the loading screen follows only if the internet is really there
            skelWanted = mode
            skel.visibility = View.GONE
            probeNow()
            return
        }
        skelWanted = -1
        skel.mode = mode
        skel.visibility = View.VISIBLE
        skelH.removeCallbacks(skelHide)
        skelH.postDelayed(skelHide, 9000)
    }

    private fun hideSkeleton() {
        skelWanted = -1
        skelH.removeCallbacks(skelHide)
        skel.visibility = View.GONE
    }

    // ---------- theme: system / light / dark ----------
    private fun themeName() = getSharedPreferences("yvibe", MODE_PRIVATE).getString("theme", "system") ?: "system"

    private fun themeMode(): Int = when (themeName()) {
        "light" -> AppCompatDelegate.MODE_NIGHT_NO
        "dark" -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    private fun isNight() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** our own pages get class "dk" when the app is dark */
    private fun page(html: String) =
        if (isNight()) html.replaceFirst("<html lang=\"en\">", "<html lang=\"en\" class=\"dk\">") else html

    @Suppress("DEPRECATION")
    private fun applyWebDark(w: WebView) {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                WebSettingsCompat.setForceDark(
                    w.settings,
                    when (themeName()) {
                        "dark" -> WebSettingsCompat.FORCE_DARK_ON
                        "light" -> WebSettingsCompat.FORCE_DARK_OFF
                        else -> WebSettingsCompat.FORCE_DARK_AUTO
                    }
                )
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                WebSettingsCompat.setForceDarkStrategy(
                    w.settings, WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING
                )
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(w.settings, false)
            }
        } catch (e: Exception) {
        }
    }

    /** App settings (true = on). Keys: bg, mini, hist */
    private fun pf(k: String, d: Boolean = true) =
        getSharedPreferences("yvibe", MODE_PRIVATE).getBoolean("s_" + k, d)

    private fun imm() = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager

    private fun openSearch() {
        normalRow.visibility = View.GONE
        searchRow.visibility = View.VISIBLE
        searchInput.requestFocus()
        imm().showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        suggest(searchInput.text.toString())
    }

    private fun closeSearch() {
        sug.visibility = View.GONE
        sugH.removeCallbacksAndMessages(null)
        searchRow.visibility = View.GONE
        normalRow.visibility = View.VISIBLE
        searchInput.clearFocus()
        imm().hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun doSearch() {
        val q = searchInput.text.toString().trim()
        if (q.isEmpty()) return
        saveRecent(q)
        web.loadUrl("$BASE/results?search_query=" + Uri.encode(q))
        closeSearch()
    }

    // ---------- Bottom navigation ----------
    private fun tab(id: String, url: String, outline: Int, filled: Int): Tab {
        fun v(suffix: String) = findViewById<View>(resources.getIdentifier("nav$id$suffix", "id", packageName))
        return Tab(v(""), v("Icon") as ImageView, v("Label") as TextView, v("Bar"), url, outline, filled)
    }

    private fun setupTabs() {
        tabs += tab("Home", BASE, R.drawable.ic_home, R.drawable.ic_home_f)
        tabs += tab("Shorts", "$BASE/shorts", R.drawable.ic_shorts, R.drawable.ic_shorts_f)
        tabs += tab("Subs", LIB_URL, R.drawable.ic_saved, R.drawable.ic_saved_f)
        tabs += tab("You", SETTINGS_URL, R.drawable.ic_settings, R.drawable.ic_settings_f)
        tabs.forEachIndexed { i, t ->
            t.box.setOnClickListener {
                if (i != 0) closeMini(true)
                stopPagePlayback()
                selectTab(i)
                // Home shows the welcome page until you have actually used the app,
                // after that it is the normal home feed.
                web.loadUrl(if (i == 0 && !hasBrowsed) START_URL else t.url)
            }
        }
        selectTab(0)
    }

    /** stop whatever the page is playing (a Short, a video) before we leave it */
    private fun stopPagePlayback() {
        if (miniWeb == null) {
            // close the player and its notification too, not only pause it
            noMediaUntil = System.currentTimeMillis() + 4000
            PlaybackService.stop(applicationContext)
        }
        web.evaluateJavascript("(function(){try{document.querySelectorAll('video,audio').forEach(function(v){try{v.pause();v.muted=true;}catch(e){}});}catch(e){}})()", null)
    }

    private fun selectTab(index: Int) {
        val purple = ContextCompat.getColor(this, R.color.purple)
        val sub = ContextCompat.getColor(this, R.color.ink_sub)
        tabs.forEachIndexed { i, t ->
            val on = i == index
            t.icon.setImageResource(if (on) t.filled else t.outline)
            t.icon.setColorFilter(if (on) purple else sub)
            t.label.setTextColor(if (on) purple else sub)
            t.label.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            t.bar.visibility = View.INVISIBLE   // no line under the selected tab
        }
    }

    /** the same page as the library, with the tabs of the local account */
    private val mineHtml: String by lazy {
        val a = LIB_HTML.indexOf("<div class=\"tabs\">")
        val b = LIB_HTML.indexOf("</div>", a) + 6
        LIB_HTML.substring(0, a) +
            "<div class=\"tabs\"><button class=\"tab\" id=\"t-liked\">Liked</button>" +
            "<button class=\"tab\" id=\"t-later\">Watch later</button>" +
            "<button class=\"tab\" id=\"t-subs\">Subscriptions</button></div>" +
            LIB_HTML.substring(b).replace("var DEF = 'saved';", "var DEF = 'liked';")
    }

    private fun tabForUrl(url: String): Int {
        val path = Uri.parse(url).path ?: "/"
        return when {
            url.contains("yvibe.local/notifications") -> -1
            url.contains("yvibe.local/library") -> 2
            url.contains("yvibe.local/settings") || url.contains("yvibe.local/account") -> 3
            path.startsWith("/shorts") -> 1
            path.startsWith("/feed/library") || path.startsWith("/feed/history") ||
                path.startsWith("/playlist") -> -1
            else -> 0
        }
    }

    // ---------- remove the empty strip above the video player ----------
    // The page tells us how tall that strip is (in CSS px); we slide the WebView up by that
    // amount so the strip is clipped off, and extend it at the bottom so nothing is lost.
    private var cropPx = 0

    private inner class CropBridge {
        var isMini = false

        @JavascriptInterface
        fun nav(mode: Int) {
            if (isMini) return
            runOnUiThread { showSkeletonMode(mode) }
        }

        @JavascriptInterface
        fun ready() {
            if (isMini) return
            runOnUiThread { hideSkeleton() }
        }

        @JavascriptInterface
        fun crop(cssPx: Double) {
            if (isMini) return
            runOnUiThread { applyCrop(cssPx) }
        }

        @JavascriptInterface
        fun watch(on: Boolean) {
            if (isMini) return
            runOnUiThread {
                if (on && miniWeb != null) closeMini(false)   // another video opened
                setWatchMode(on)
            }
        }

        @JavascriptInterface
        fun media(title: String, artist: String, art: String, playing: Boolean, pos: Double, dur: Double) {
            if (!isMini && miniWeb != null) return
            if (!pf("bg")) return
            if (System.currentTimeMillis() < noMediaUntil) return   // we just closed the player
            PlaybackService.push(
                applicationContext,
                PlaybackService.State(title, artist, art, playing, pos.toLong(), dur.toLong())
            )
        }

        @JavascriptInterface
        fun setGet(): String {
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
            Acct.sync(applicationContext)
            val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
            return JSONObject().put("bg", pf("bg")).put("mini", pf("mini")).put("hist", pf("hist")).put("pip", pf("pip"))
                .put("theme", themeName()).put("ver", ver)
                .put("acctName", sp.getString("acct_name", "") ?: "")
                .put("acctEmail", sp.getString("acct_email", "") ?: "")
                .put("acctPhoto", sp.getString("acct_photo", "") ?: "")
                .put("profName", Profile.full(applicationContext))
                .put("profPic", Profile.dataUri(applicationContext))
                .put("nLiked", Lib.get(applicationContext, "liked").length())
                .put("nDisliked", Lib.get(applicationContext, "disliked").length())
                .put("nLater", Lib.get(applicationContext, "later").length())
                .put("nSubs", Lib.get(applicationContext, "subs").length())
                .toString()
        }

        @JavascriptInterface
        fun setTheme(m: String) {
            val changed = themeName() != m
            getSharedPreferences("yvibe", MODE_PRIVATE).edit().putString("theme", m).commit()
            if (!changed) return
            runOnUiThread {
                // full restart so every screen, page and colour is rebuilt in the new look
                val i = packageManager.getLaunchIntentForPackage(packageName)
                i?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                web.postDelayed({
                    try { PlaybackService.instance?.stopSelf() } catch (e: Exception) {}
                    if (i != null) startActivity(i)
                    finishAffinity()
                    Runtime.getRuntime().exit(0)
                }, 250)
            }
        }

        @JavascriptInterface
        fun setPut(key: String, v: Boolean) {
            getSharedPreferences("yvibe", MODE_PRIVATE).edit().putBoolean("s_" + key, v).apply()
        }

        @JavascriptInterface
        fun clearData(kind: String) {
            when (kind) {
                "history", "saved", "downloads" -> Lib.clear(applicationContext, kind)
                "recents" -> getSharedPreferences("yvibe", MODE_PRIVATE).edit().remove("recents").apply()
                "cache" -> runOnUiThread {
                    web.clearCache(true)
                    cacheDir.listFiles()?.forEach { if (it.name != "yvstream") it.deleteRecursively() }
                }
            }
            runOnUiThread { Toast.makeText(this@MainActivity, "Done", Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun notifSettings() {
            runOnUiThread {
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                    )
                } catch (e: Exception) {
                }
            }
        }

        /** the signed-in Google account, reported by the page (empty = signed out) */
        @JavascriptInterface
        fun account(name: String, email: String, photo: String) {
            val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
            sp.edit().putString("acct_name", name).putString("acct_email", email).putString("acct_photo", photo).apply()
            if (name.isNotBlank() || email.isNotBlank()) sp.edit().putBoolean("onboarded", true).apply()
            runOnUiThread { if (::drawer.isInitialized) drawer.refreshAccount() }
        }

        @JavascriptInterface
        fun resetWelcome() {
            hasBrowsed = false
            getSharedPreferences("yvibe", MODE_PRIVATE).edit().putBoolean("used", false).apply()
            runOnUiThread { Toast.makeText(this@MainActivity, "The welcome page will show on Home", Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun libGet(kind: String): String = Lib.get(applicationContext, kind).toString()

        @JavascriptInterface
        fun libRemove(kind: String, id: String) { Lib.remove(applicationContext, kind, id) }

        @JavascriptInterface
        fun openFile(uri: String, kind: String) {
            runOnUiThread {
                try {
                    val mime = when (kind) { "video" -> "video/*"; "image" -> "image/*"; else -> "audio/*" }
                    val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                    i.setDataAndType(android.net.Uri.parse(uri), mime)
                    i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(i)
                } catch (e: Exception) {
                    android.widget.Toast.makeText(applicationContext, "Cannot open this file (moved or deleted?)", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun libClear(kind: String) { Lib.clear(applicationContext, kind) }

        @JavascriptInterface
        fun isSaved(id: String): Boolean = Lib.isSaved(applicationContext, id)

        @JavascriptInterface
        fun toggleSave(id: String, title: String, channel: String): Boolean {
            return if (Lib.isSaved(applicationContext, id)) {
                Lib.remove(applicationContext, "saved", id)
                false
            } else {
                Lib.add(applicationContext, "saved", id, title, channel)
                true
            }
        }

        @JavascriptInterface
        fun histShort(id: String, title: String, channel: String) {
            if (!pf("hist")) return
            Lib.add(applicationContext, "history", id, title, channel, "short")
        }

        @JavascriptInterface
        fun toggleSaveShort(id: String, title: String, channel: String): Boolean {
            return if (Lib.isSaved(applicationContext, id)) {
                Lib.remove(applicationContext, "saved", id)
                false
            } else {
                Lib.add(applicationContext, "saved", id, title, channel, "short")
                true
            }
        }

        @JavascriptInterface
        fun editProfile() { runOnUiThread { showOnboarding(true) } }

        @JavascriptInterface
        fun backup() { runOnUiThread { doBackup() } }

        @JavascriptInterface
        fun restore() { runOnUiThread { showRestoreSheet() } }

        @JavascriptInterface
        fun isLiked(id: String): Boolean = Lib.has(applicationContext, "liked", id)

        @JavascriptInterface
        fun isDisliked(id: String): Boolean = Lib.has(applicationContext, "disliked", id)

        /** like / unlike kept on the phone (works signed in or not); a like clears a dislike */
        @JavascriptInterface
        fun setLiked(id: String, title: String, channel: String, on: Boolean) {
            if (on) {
                Lib.remove(applicationContext, "disliked", id)
                Lib.add(applicationContext, "liked", id, title, channel)
            } else Lib.remove(applicationContext, "liked", id)
        }

        @JavascriptInterface
        fun setDisliked(id: String, title: String, channel: String, on: Boolean) {
            if (on) {
                Lib.remove(applicationContext, "liked", id)
                Lib.add(applicationContext, "disliked", id, title, channel)
            } else Lib.remove(applicationContext, "disliked", id)
        }

        @JavascriptInterface
        fun isSub(path: String): Boolean = Lib.has(applicationContext, "subs", path)

        /** subscriptions kept on the phone (path = /@handle or /channel/ID) */
        @JavascriptInterface
        fun setSub(path: String, name: String, on: Boolean) {
            if (on) Lib.add(applicationContext, "subs", path, name, "")
            else Lib.remove(applicationContext, "subs", path)
        }

        @JavascriptInterface
        fun isLater(id: String): Boolean = Lib.has(applicationContext, "later", id)

        @JavascriptInterface
        fun toggleLater(id: String, title: String, channel: String): Boolean {
            return if (Lib.has(applicationContext, "later", id)) {
                Lib.remove(applicationContext, "later", id)
                false
            } else {
                Lib.add(applicationContext, "later", id, title, channel)
                true
            }
        }

        @JavascriptInterface
        fun plAdd(id: String, title: String, channel: String) {
            runOnUiThread { showPlaylistSheet(id, title, channel) }
        }

        @JavascriptInterface
        fun plNew() {
            runOnUiThread { askPlaylistName { n -> Lib.plCreate(applicationContext, n); refreshLib() } }
        }

        /** play a library playlist from `start` (a video id); the videos then follow one another */
        @JavascriptInterface
        fun plPlay(pid: String, start: String) {
            val all = Lib.get(applicationContext, "playlists")
            for (i in 0 until all.length()) {
                val p = all.getJSONObject(i)
                if (p.optString("id") != pid) continue
                val items = p.optJSONArray("items") ?: return
                val ids = ArrayList<String>()
                for (k in 0 until items.length()) ids.add(items.getJSONObject(k).optString("id"))
                if (ids.isEmpty()) return
                val from = if (start.isEmpty() || !ids.contains(start)) ids[0] else start
                runOnUiThread {
                    queue.clear(); queue.addAll(ids); queueName = p.optString("name")
                    Toast.makeText(this@MainActivity, "Playing " + queueName, Toast.LENGTH_SHORT).show()
                    web.loadUrl("https://m.youtube.com/watch?v=" + from)
                }
                return
            }
        }

        /** the page says a video finished: move on to the next video of the playlist (if there is one) */
        @JavascriptInterface
        fun queueEnded(vid: String) {
            val at = queue.indexOf(vid)
            if (at < 0) return
            runOnUiThread {
                if (at + 1 >= queue.size) {
                    queue.clear()
                    Toast.makeText(this@MainActivity, "End of playlist", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Next: " + (at + 2) + " / " + queue.size, Toast.LENGTH_SHORT).show()
                    web.loadUrl("https://m.youtube.com/watch?v=" + queue[at + 1])
                }
            }
        }

        @JavascriptInterface
        fun plDelete(pid: String) { Lib.plDelete(applicationContext, pid) }

        @JavascriptInterface
        fun plRemoveItem(pid: String, vid: String) { Lib.plRemoveItem(applicationContext, pid, vid) }

        @JavascriptInterface
        fun hist(id: String, title: String, channel: String) {
            if (!pf("hist")) return
            Lib.add(applicationContext, "history", id, title, channel)
        }

        @JavascriptInterface
        fun playlistMenu(listId: String, title: String, url: String, itemsJson: String) {
            runOnUiThread { showPlaylistMenu(listId, title, url, itemsJson) }
        }

        @JavascriptInterface
        fun notifList(): String = Notif.listJson(applicationContext)

        @JavascriptInterface
        fun notifStatus(): String = Notif.status(applicationContext)

        @JavascriptInterface
        fun notifFetch() {
            Thread {
                if (Notif.fetch(applicationContext)) Notif.postNew(applicationContext, false)
                runOnUiThread {
                    updateBell()
                    if ((web.url ?: "").contains("yvibe.local/notifications")) web.evaluateJavascript("if(window.load)load()", null)
                }
            }.start()
        }

        @JavascriptInterface
        fun notifAll() {
            Notif.markAllRead(applicationContext)
            runOnUiThread { updateBell() }
        }

        @JavascriptInterface
        fun notifOpen(id: String, url: String) {
            Notif.markRead(applicationContext, id)
            runOnUiThread {
                updateBell()
                openNotifLink(url)
            }
        }

        @JavascriptInterface
        fun itemMenu(id: String, title: String, channel: String, isShort: Boolean) {
            runOnUiThread { showItemMenu(id, title, channel, isShort) }
        }

        @JavascriptInterface
        fun toast(msg: String) {
            runOnUiThread { Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun share(url: String, title: String) {
            runOnUiThread { showShare(url, title) }
        }

        @JavascriptInterface
        fun downloadImage(url: String, fallback: String, title: String) {
            Downloader.imageUrl(applicationContext, url, fallback, title)
        }

        @JavascriptInterface
        fun download(id: String, title: String, visitorData: String) {
            runOnUiThread { showDownload(id, title, visitorData) }
        }

        @JavascriptInterface
        fun votes(id: String) {
            Thread {
                try {
                    val c = URL("https://returnyoutubedislikeapi.com/votes?videoId=" + Uri.encode(id))
                        .openConnection() as HttpURLConnection
                    c.connectTimeout = 8000
                    c.readTimeout = 8000
                    val txt = c.inputStream.bufferedReader().readText()
                    c.disconnect()
                    val j = JSONObject(txt).toString()
                    runOnUiThread {
                        web.evaluateJavascript(
                            "window.__yvVotes&&window.__yvVotes(" + JSONObject.quote(id) + "," + j + ");", null
                        )
                    }
                } catch (e: Exception) {
                }
            }.start()
        }

        @JavascriptInterface
        fun mediaEnd() {
            if (!isMini && miniWeb != null) return
            PlaybackService.stop(applicationContext)
        }

        @JavascriptInterface
        fun shorts(on: Boolean) {
            runOnUiThread { setShortsMode(on) }
        }
    }

    // ---------- first-run / profile dialog ----------
    private fun loadSquare(uri: Uri): Bitmap? {
        return try {
            val o = android.graphics.BitmapFactory.Options()
            o.inJustDecodeBounds = true
            contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (o.outWidth / sample > 1200 || o.outHeight / sample > 1200) sample *= 2
            val o2 = android.graphics.BitmapFactory.Options()
            o2.inSampleSize = sample
            val b = contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, o2) }
            if (b == null) null else Profile.square(b)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not open that picture", Toast.LENGTH_SHORT).show()
            null
        }
    }

    private fun showOnboarding(editing: Boolean) {
        if (!editing && onboardShowing) return
        val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
        if (!editing) onboardShowing = true
        onboarding = Onboarding(this, editing, object : Onboarding.Callbacks {
            override fun pickPhoto() { this@MainActivity.pickPhoto.launch(arrayOf("image/*")) }
            override fun create(first: String, last: String, photo: Bitmap?) {
                Profile.save(applicationContext, first, last, photo)
                sp.edit().putBoolean("onboarded", true).apply()
                if (::drawer.isInitialized) drawer.refreshAccount()
                Toast.makeText(this@MainActivity, "Hi " + first + "!", Toast.LENGTH_SHORT).show()
                if ((web.url ?: "").contains("yvibe.local/settings")) web.reload()
            }
            override fun google() {
                // counted as done once the page shows a signed-in account
                googleGraceUntil = System.currentTimeMillis() + 180000
                web.loadUrl("https://m.youtube.com/feed/library")
                web.postDelayed({ web.requestFocus() }, 400)
            }
            override fun restore() { showRestoreSheet() }
        })
        onboarding?.onGone = { if (!editing) onboardShowing = false }
        onboarding?.show()
    }

    // ---------- backup and restore ----------
    private fun restartApp() {
        val i = packageManager.getLaunchIntentForPackage(packageName)
        i?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        web.postDelayed({
            try { PlaybackService.instance?.stopSelf() } catch (e: Exception) {}
            if (i != null) startActivity(i)
            finishAffinity()
            Runtime.getRuntime().exit(0)
        }, 500)
    }

    private fun doBackup() {
        try {
            val sp = getSharedPreferences("yvibe", MODE_PRIVATE)
            val o = JSONObject()
            o.put("app", "yvibe").put("v", 1).put("ts", System.currentTimeMillis())
            o.put("lib", Lib.export(applicationContext))
            o.put("profile", JSONObject().put("first", Profile.first(applicationContext)).put("last", Profile.last(applicationContext))
                .put("photo", Profile.photoB64(applicationContext)))
            o.put("prefs", JSONObject()
                .put("s_bg", pf("bg")).put("s_mini", pf("mini")).put("s_hist", pf("hist")).put("s_pip", pf("pip"))
                .put("theme", sp.getString("theme", "system") ?: "system"))
            val name = "yvibe_backup_" + java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"
            val bytes = o.toString(1).toByteArray(Charsets.UTF_8)
            if (Build.VERSION.SDK_INT >= 29) {
                val v = android.content.ContentValues()
                v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download")
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            } else {
                val d = java.io.File(getExternalFilesDir(null), "YVIBE"); d.mkdirs()
                java.io.File(d, name).writeBytes(bytes)
            }
            Toast.makeText(this, "Backup saved to Downloads: " + name, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Backup failed: " + e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun showRestoreSheet() {
        val sheet = Sheet(this, "Restore from a backup", navInset)
        sheet.setRows(listOf(
            Sheet.Row(R.drawable.ic_dr_add, "Add to what is on this phone", "Nothing is removed; the backup is merged in") {
                sheet.dismiss(); restoreReplace = false; pickBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
            },
            Sheet.Row(R.drawable.ic_dr_history, "Replace everything", "This phone's lists and settings become the backup") {
                sheet.dismiss(); restoreReplace = true; pickBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        ))
        sheet.show()
    }

    private fun doRestore(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
            val o = JSONObject(text)
            if (o.optString("app") != "yvibe" || o.optJSONObject("lib") == null) {
                Toast.makeText(this, "This is not a YVIBE backup file", Toast.LENGTH_LONG).show()
                return
            }
            Lib.import(applicationContext, o.getJSONObject("lib"), restoreReplace)
            val p = o.optJSONObject("prefs")
            if (restoreReplace && p != null) {
                val e = getSharedPreferences("yvibe", MODE_PRIVATE).edit()
                for (k in listOf("s_bg", "s_mini", "s_hist", "s_pip")) if (p.has(k)) e.putBoolean(k, p.optBoolean(k))
                if (p.has("theme")) e.putString("theme", p.optString("theme", "system"))
                e.commit()
            }
            val pr = o.optJSONObject("profile")
            if (pr != null && pr.optString("first").isNotBlank() && (restoreReplace || !Profile.has(applicationContext))) {
                Profile.save(applicationContext, pr.optString("first"), pr.optString("last"), null)
                Profile.setPhotoB64(applicationContext, pr.optString("photo"))
            }
            getSharedPreferences("yvibe", MODE_PRIVATE).edit().putBoolean("onboarded", true).commit()
            Toast.makeText(this, "Restored. Restarting…", Toast.LENGTH_SHORT).show()
            restartApp()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not restore: " + e.message, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- playlists ----------
    private fun refreshLib() {
        if ((web.url ?: "").let { it.contains("yvibe.local/library") || it.contains("yvibe.local/account") }) web.evaluateJavascript("if(window.render)render()", null)
    }

    private fun askPlaylistName(done: (String) -> Unit) {
        PromptDialog.show(this, "New playlist", "Playlist name", "Create", done)
    }

    private fun showPlaylistSheet(vid: String, title: String, channel: String) {
        val sheet = Sheet(this, "Add to playlist", navInset)
        val rows = ArrayList<Sheet.Row>()
        rows.add(Sheet.Row(R.drawable.ic_dr_add, "New playlist", "") {
            sheet.dismiss()
            askPlaylistName { n ->
                val id = Lib.plCreate(applicationContext, n)
                Lib.plAdd(applicationContext, id, vid, title, channel)
                Toast.makeText(this, "Added to " + n, Toast.LENGTH_SHORT).show()
            }
        })
        val all = Lib.get(applicationContext, "playlists")
        for (i in 0 until all.length()) {
            val p = all.getJSONObject(i)
            val items = p.optJSONArray("items")
            var has = false
            if (items != null) for (k in 0 until items.length()) if (items.getJSONObject(k).optString("id") == vid) has = true
            val n = items?.length() ?: 0
            val pid = p.optString("id")
            val name = p.optString("name")
            rows.add(Sheet.Row(R.drawable.ic_dr_list, name, if (has) "Already added" else n.toString() + (if (n == 1) " video" else " videos")) {
                sheet.dismiss()
                val added = Lib.plAdd(applicationContext, pid, vid, title, channel)
                Toast.makeText(this, if (added) "Added to " + name else "Already in " + name, Toast.LENGTH_SHORT).show()
            })
        }
        sheet.setRows(rows)
        sheet.show()
    }

    private fun showPlaylistMenu(listId: String, titleIn: String, url: String, itemsJson: String) {
        val ctx = applicationContext
        val title = if (titleIn.isBlank()) "Playlist" else titleIn
        val sheet = Sheet(this, title, navInset)
        val rows = ArrayList<Sheet.Row>()
        rows.add(Sheet.Row(R.drawable.ic_dr_saved, "Save playlist to Library", "Copies these videos into your own playlist") {
            sheet.dismiss()
            try {
                val arr = org.json.JSONArray(itemsJson)
                val pid = Lib.plCreate(ctx, title)
                for (i in 0 until arr.length()) {
                    val it = arr.getJSONArray(i)
                    Lib.plAdd(ctx, pid, it.getString(0), it.optString(1), it.optString(2))
                }
                Toast.makeText(this, "Saved " + arr.length() + " videos", Toast.LENGTH_SHORT).show()
                refreshLib()
            } catch (e: Exception) {
                Toast.makeText(this, "Could not save playlist", Toast.LENGTH_SHORT).show()
            }
        })
        rows.add(Sheet.Row(R.drawable.ic_share_apps, "Share playlist", "") {
            sheet.dismiss()
            showShare(url, title)
        })
        rows.add(Sheet.Row(R.drawable.ic_link, "Copy link", "") {
            sheet.dismiss()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("link", url))
            Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
        })
        sheet.setRows(rows)
        sheet.show()
    }

    // ---------- no internet: a native screen over the page ----------
    private var offlineFrom = ""
    private var failRetry = 0
    private var forcedOffline = false
    private var loadFailed = false
    private var probeFailed = false
    private var lastProbe = 0L
    private val probeH = android.os.Handler(android.os.Looper.getMainLooper())
    private val probeLoop = object : Runnable {
        override fun run() {
            if (::offlineV.isInitialized && offlineV.visibility == View.VISIBLE) {
                probeNow()
                probeH.postDelayed(this, 4000)
            }
        }
    }
    private var netOnline = true
    private lateinit var offlineV: OfflineView
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null

    private fun isOnline(): Boolean {
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val n = cm.activeNetwork ?: return false
            val nc = cm.getNetworkCapabilities(n) ?: return false
            nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (e: Exception) { true }
    }

    /** the screen shows when there is no internet and the page is not one of our own (those work offline) */
    private fun updateOffline() {
        if (!::offlineV.isInitialized) return
        val u = web.url ?: ""
        val own = u.contains("yvibe.local")
        // while a video or short is open, a short drop in the network should not cover it (unless loading really failed)
        val playing = u.contains("/watch") || u.contains("/shorts")
        // the offline screen appears only when the real internet test has failed
        val show = !own && probeFailed && (!playing || loadFailed)
        // while a failed page is being checked, keep the system error page out of sight
        web.alpha = if (!own && forcedOffline && !probeFailed) 0f else 1f
        val was = offlineV.visibility == View.VISIBLE
        if (show) hideSkeleton()
        offlineV.setActive(show)
        if (show && !was) {
            probeH.removeCallbacks(probeLoop)
            probeH.postDelayed(probeLoop, 4000)
        }
    }

    /** a quick real test: can we reach the internet? (the phone can say "connected" while nothing gets through) */
    private fun reach(url: String): Boolean {
        return try {
            val con = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            con.connectTimeout = 2500
            con.readTimeout = 2500
            con.useCaches = false
            con.requestMethod = "GET"
            val code = con.responseCode
            con.disconnect()
            code in 200..399
        } catch (e: Exception) { false }
    }

    private fun probeNow() {
        lastProbe = System.currentTimeMillis()
        Thread {
            val ok = reach("https://m.youtube.com/generate_204") || reach("https://www.gstatic.com/generate_204")
            runOnUiThread {
                if (ok) lastOk = System.currentTimeMillis()
                if (startupChecking) startupChecking = false
                if (ok) {
                    if (!netOnline || probeFailed || forcedOffline) backOnline()
                } else {
                    probeFailed = true
                    updateOffline()
                }
                if (ok && skelWanted >= 0 && !offlineV.isShown) showSkeletonMode(skelWanted)
            }
        }.start()
    }

    private fun backOnline() {
        val wasShown = ::offlineV.isInitialized && offlineV.visibility == View.VISIBLE
        val wasSuspect = forcedOffline && failRetry < 2
        if (forcedOffline) failRetry++
        netOnline = true
        forcedOffline = false
        loadFailed = false
        probeFailed = false
        updateOffline()
        if (wasShown || wasSuspect) {
            val u = web.url ?: ""
            if (offlineFrom.isNotBlank()) web.loadUrl(offlineFrom)
            else if (u.isBlank() || u.startsWith("chrome-error") || u == "about:blank") web.loadUrl(BASE)
            else web.reload()
            offlineFrom = ""
        }
    }

    private fun watchNetwork() {
        netOnline = isOnline()
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                private fun check() {
                    runOnUiThread {
                        val on = isOnline()
                        netOnline = on; probeNow()
                    }
                }
                override fun onAvailable(network: android.net.Network) = check()
                override fun onLost(network: android.net.Network) = check()
                override fun onCapabilitiesChanged(network: android.net.Network, nc: android.net.NetworkCapabilities) = check()
            }
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (e: Exception) { }
    }

    private fun updateBell() {
        val n = Notif.unread(applicationContext)
        findViewById<View>(R.id.bellDot).visibility = if (n > 0) View.VISIBLE else View.GONE
    }

    private var lastNotifFetch = 0L

    private fun refreshNotifs() {
        val now = System.currentTimeMillis()
        if (now - lastNotifFetch < 120000L) { updateBell(); return }
        lastNotifFetch = now
        Thread {
            if (Notif.fetch(applicationContext)) Notif.postNew(applicationContext, true)
            runOnUiThread { updateBell() }
        }.start()
    }

    private fun openNotifLink(url: String) {
        if (url.isBlank()) return
        val u = try { Uri.parse(url) } catch (e: Exception) { return }
        val h = u.host ?: return
        when {
            h == "youtu.be" -> {
                closeMini(false)
                web.loadUrl("https://m.youtube.com/watch?v=" + (u.lastPathSegment ?: ""))
            }
            h.endsWith("youtube.com") -> { closeMini(false); web.loadUrl(url.replace("://www.youtube.com", "://m.youtube.com")) }
            else -> try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
        }
    }

    private fun handleNotifIntent(i: Intent?) {
        if (i == null || !i.hasExtra("open_notif")) return
        val id = i.getStringExtra("open_notif") ?: ""
        val url = i.getStringExtra("open_url") ?: ""
        i.removeExtra("open_notif")
        i.removeExtra("open_url")
        Notif.markRead(applicationContext, id)
        updateBell()
        web.postDelayed({
            if (url.isNotBlank()) openNotifLink(url) else web.loadUrl(NOTIF_URL)
        }, 700)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotifIntent(intent)
    }

    private fun showItemMenu(id: String, titleIn: String, channel: String, isShort: Boolean) {
        val ctx = applicationContext
        val title = if (titleIn.isBlank()) "Video" else titleIn
        val url = if (isShort) "https://www.youtube.com/shorts/" + id else "https://youtu.be/" + id
        val sheet = Sheet(this, title, navInset)
        val later = Lib.has(ctx, "later", id)
        val saved = Lib.has(ctx, "saved", id)
        val rows = ArrayList<Sheet.Row>()
        rows.add(Sheet.Row(R.drawable.ic_dr_later, if (later) "Remove from Watch later" else "Save to Watch later", "") {
            sheet.dismiss()
            if (later) Lib.remove(ctx, "later", id) else Lib.add(ctx, "later", id, title, channel, if (isShort) "short" else "")
            Toast.makeText(this, if (later) "Removed from Watch later" else "Saved to Watch later", Toast.LENGTH_SHORT).show()
            refreshLib()
        })
        rows.add(Sheet.Row(R.drawable.ic_dr_list, "Add to playlist", "") {
            sheet.dismiss()
            showPlaylistSheet(id, title, channel)
        })
        rows.add(Sheet.Row(R.drawable.ic_dr_saved, if (saved) "Remove from Saved" else "Save", "") {
            sheet.dismiss()
            if (saved) Lib.remove(ctx, "saved", id) else Lib.add(ctx, "saved", id, title, channel, if (isShort) "short" else "")
            Toast.makeText(this, if (saved) "Removed from Saved" else "Saved", Toast.LENGTH_SHORT).show()
            refreshLib()
        })
        rows.add(Sheet.Row(R.drawable.ic_dl_video, "Download", "") {
            sheet.dismiss()
            showDownload(id, title, "")
        })
        rows.add(Sheet.Row(R.drawable.ic_share_apps, "Share", "") {
            sheet.dismiss()
            showShare(url, title)
        })
        rows.add(Sheet.Row(R.drawable.ic_link, "Copy link", "") {
            sheet.dismiss()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("link", url))
            Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
        })
        sheet.setRows(rows)
        sheet.show()
    }

    // ---------- Share + Download bottom sheets ----------
    private fun mb(b: Long): String = if (b <= 0) "" else (b / 1048576L).coerceAtLeast(1L).toString() + " MB"

    private fun showShare(url: String, title: String) {
        val sheet = Sheet(this, title, navInset)
        sheet.setRows(
            listOf(
                Sheet.Row(R.drawable.ic_link, "Copy link", url) {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("link", url))
                    Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                },
                Sheet.Row(R.drawable.ic_share_apps, "Share to other apps", "WhatsApp, Telegram, Messages...") {
                    val i = Intent(Intent.ACTION_SEND)
                    i.type = "text/plain"
                    i.putExtra(Intent.EXTRA_SUBJECT, title)
                    i.putExtra(Intent.EXTRA_TEXT, title + "\n" + url)
                    startActivity(Intent.createChooser(i, "Share"))
                }
            )
        )
        sheet.show()
    }

    private var dl: Dl? = null

    private fun showDownload(id: String, title: String, visitorData: String) {
        if (dl == null) dl = Dl(this, navInset)
        dl?.start(id, title)
    }


    // ---------- mini player: back from a playing video keeps it playing in a small movable window ----------
    private val MINI_ON_JS = """
(function () {
  var v = document.querySelector('video');
  if (!v) return;
  var st = document.getElementById('yv-mini-css');
  if (!st) { st = document.createElement('style'); st.id = 'yv-mini-css'; (document.head || document.documentElement).appendChild(st); }
  st.textContent =
    'html.yv-mini,body.yv-mini{background:#000!important;overflow:hidden!important}' +
    'body.yv-mini *{visibility:hidden!important}' +
    'body.yv-mini video{visibility:visible!important;position:fixed!important;left:0!important;top:0!important;' +
    'width:100vw!important;height:100vh!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important}';
  window.__yvAnc = [];
  for (var e = v.parentElement; e && e !== document.documentElement; e = e.parentElement) {
    window.__yvAnc.push([e, e.getAttribute('style')]);
    e.style.setProperty('transform', 'none', 'important');
    e.style.setProperty('contain', 'none', 'important');
    e.style.setProperty('filter', 'none', 'important');
    e.style.setProperty('overflow', 'visible', 'important');
  }
  // the page sometimes pauses the video while it is being resized: keep it playing during the change
  var was = !v.paused, t0 = Date.now();
  window.__yvUserPause = false;
  window.__yvPauseFn = function () {
    if (was && !window.__yvUserPause && Date.now() - t0 < 4000) {
      setTimeout(function () { if (v.paused && !window.__yvUserPause) { var p = v.play(); if (p && p.catch) p.catch(function () {}); } }, 120);
    }
  };
  v.addEventListener('pause', window.__yvPauseFn);
  document.documentElement.classList.add('yv-mini');
  document.body.classList.add('yv-mini');
  window.__yvMini = function (on) {
    if (on) return;
    try { v.removeEventListener('pause', window.__yvPauseFn); } catch (e) {}
    document.documentElement.classList.remove('yv-mini');
    document.body.classList.remove('yv-mini');
    var s2 = document.getElementById('yv-mini-css'); if (s2) s2.remove();
    (window.__yvAnc || []).forEach(function (a) {
      if (a[1] === null) a[0].removeAttribute('style'); else a[0].setAttribute('style', a[1]);
    });
    window.__yvAnc = [];
    window.dispatchEvent(new Event('resize'));
  };
  window.dispatchEvent(new Event('resize'));
})();
"""

    private var miniWeb: WebView? = null
    private var miniBox: FrameLayout? = null
    private var miniBridge: CropBridge? = null
    private var curBridge: CropBridge? = null
    private var miniCrop = 0

    private fun minimize() {
        val old = web
        val hist = old.copyBackForwardList()
        var prev = BASE
        for (i in hist.currentIndex - 1 downTo 0) {
            val u = hist.getItemAtIndex(i)?.url ?: continue
            if (u.startsWith("http") && !u.contains("/watch") && !u.contains("/shorts")) { prev = u; break }
        }
        closeMini(false)
        val container = findViewById<FrameLayout>(R.id.webContainer)
        val ow = old.width.coerceAtLeast(1)
        val oh = old.height.coerceAtLeast(1)
        miniCrop = cropPx

        // The playing page stays exactly where it is in the view tree (moving a WebView pauses its video).
        // A fresh page for browsing is added behind it.
        val nw = YvWebView(this)
        nw.setBackgroundColor(Color.TRANSPARENT)
        container.addView(nw, 0, FrameLayout.LayoutParams(-1, -1))
        container.removeView(skel)
        container.addView(skel, 1, FrameLayout.LayoutParams(-1, -1))
        miniBridge = curBridge
        miniBridge?.isMini = true
        miniWeb = old
        web = nw
        cropPx = 0
        setupWebView()
        setWatchMode(false)
        setShortsMode(false)
        web.loadUrl(prev)

        val w = dp(230)
        val h = w * 9 / 16
        val vh = ow * 9 / 16
        val sc = w.toFloat() / ow
        // no script is run in the playing page (that made it pause): the page is only scaled down and
        // clipped to its player area, which is the 16:9 strip at the top
        old.layoutParams = FrameLayout.LayoutParams(ow, oh, Gravity.TOP or Gravity.START)
        old.pivotX = 0f
        old.pivotY = 0f
        old.scaleX = sc
        old.scaleY = sc
        old.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, miniCrop, ow, miniCrop + vh, dp(14) / sc)
            }
        }
        old.clipToOutline = true
        val tx0 = (container.width - w - dp(12)).toFloat()
        val ty0 = (container.height - h - navInset - dp(14 + 72 + 16)).toFloat()
        old.translationX = tx0
        old.translationY = ty0 - miniCrop * sc

        // transparent layer on top of the video: drag, tap and the controls
        val box = FrameLayout(this)
        val ctl = FrameLayout(this)
        ctl.setBackgroundColor(0x77000000)
        ctl.visibility = View.GONE
        val hideCtl = Runnable { ctl.visibility = View.GONE }
        fun showCtl() {
            ctl.visibility = View.VISIBLE
            ctl.removeCallbacks(hideCtl)
            ctl.postDelayed(hideCtl, 3500)
        }
        fun icon(res: Int, size: Int, gravity: Int, m: Int, onClick: () -> Unit): ImageView {
            val v = ImageView(this)
            v.setImageResource(res)
            v.setPadding(dp(size / 4), dp(size / 4), dp(size / 4), dp(size / 4))
            v.setOnClickListener { showCtl(); onClick() }
            val l = FrameLayout.LayoutParams(dp(size), dp(size), gravity)
            l.setMargins(m, m, m, m)
            ctl.addView(v, l)
            return v
        }
        icon(R.drawable.ic_mini_expand, 36, Gravity.TOP or Gravity.START, dp(2)) { expandMini() }
        icon(R.drawable.ic_mini_close, 36, Gravity.TOP or Gravity.END, dp(2)) { closeMini(true) }
        val pp = icon(if (PlaybackService.playing) R.drawable.ic_pause else R.drawable.ic_play, 48, Gravity.CENTER, 0) {}
        pp.setOnClickListener {
            showCtl()
            miniWeb?.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){if(v.paused){window.__yvUserPause=false;v.play();}else{window.__yvUserPause=true;v.pause();}}})();", null)
            pp.postDelayed({ pp.setImageResource(if (PlaybackService.playing) R.drawable.ic_pause else R.drawable.ic_play) }, 400)
        }

        val touch = View(this)
        var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f; var moved = false
        touch.setOnTouchListener { _, e ->
            when (e.action) {
                android.view.MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; dx = box.translationX; dy = box.translationY; moved = false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val mx = e.rawX - sx; val my = e.rawY - sy
                    if (Math.abs(mx) > dp(8) || Math.abs(my) > dp(8)) moved = true
                    if (moved) {
                        val nx = (dx + mx).coerceIn(0f, (container.width - w).toFloat().coerceAtLeast(0f))
                        val lowest = container.height - h - (if (bottomNav.visibility == View.VISIBLE) navInset + dp(14 + 72 + 10) else 0)
                        val ny = (dy + my).coerceIn(0f, lowest.toFloat().coerceAtLeast(0f))
                        box.translationX = nx; box.translationY = ny
                        miniWeb?.translationX = nx; miniWeb?.translationY = ny - miniCrop * sc
                    }
                }
                android.view.MotionEvent.ACTION_UP -> if (!moved) {
                    if (ctl.visibility == View.VISIBLE) ctl.visibility = View.GONE else showCtl()
                }
            }
            true
        }
        box.addView(touch, FrameLayout.LayoutParams(-1, -1))
        box.addView(ctl, FrameLayout.LayoutParams(-1, -1))
        container.addView(box, FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START))
        box.translationX = tx0
        box.translationY = ty0
        miniBox = box
        // the header / bottom bar change the container size right now, so place the window once the layout is final
        container.post {
            val tx = (container.width - w - dp(12)).toFloat()
            val ty = (container.height - h - navInset - dp(14 + 72 + 14)).toFloat()
            box.translationX = tx
            box.translationY = ty
            miniWeb?.translationX = tx
            miniWeb?.translationY = ty - miniCrop * sc
        }
    }

    /** stop = true: the user closed it, so the notification goes too. */
    private fun closeMini(stop: Boolean) {
        val m = miniWeb ?: return
        miniWeb = null
        miniBridge = null
        miniBox?.let { (it.parent as? ViewGroup)?.removeView(it) }
        miniBox = null
        (m.parent as? ViewGroup)?.removeView(m)
        try { m.stopLoading(); m.destroy() } catch (e: Exception) {}
        if (stop) PlaybackService.stop(applicationContext)
    }

    private fun expandMini() {
        val m = miniWeb ?: return
        val cur = web
        val container = findViewById<FrameLayout>(R.id.webContainer)
        miniBox?.let { container.removeView(it) }
        miniBox = null
        container.removeView(cur)
        try { cur.stopLoading(); cur.destroy() } catch (e: Exception) {}
        container.removeView(skel)
        container.addView(skel, 1, FrameLayout.LayoutParams(-1, -1))
        m.evaluateJavascript("window.__yvMini&&window.__yvMini(false);", null)
        m.scaleX = 1f
        m.scaleY = 1f
        m.translationX = 0f
        m.translationY = -miniCrop.toFloat()
        m.clipToOutline = false
        val lp = FrameLayout.LayoutParams(-1, -1)
        lp.bottomMargin = -miniCrop
        m.layoutParams = lp
        web = m
        curBridge = miniBridge
        curBridge?.isMini = false
        miniWeb = null
        miniBridge = null
        cropPx = miniCrop
        setWatchMode(true)
    }

    private fun applyCrop(cssPx: Double) {
        val px = (cssPx * resources.displayMetrics.density).toInt().coerceIn(0, 400)
        if (px == cropPx) return
        cropPx = px
        val lp = web.layoutParams as FrameLayout.LayoutParams
        lp.bottomMargin = -px
        web.layoutParams = lp
        web.translationY = -px.toFloat()
    }

    // ---------- WebView ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        // NOTE: keep any extra WebView settings you already had in your old app
        // (user agent, cookies, etc.) -- paste them here.
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }

        curBridge = CropBridge()
        web.addJavascriptInterface(curBridge!!, "YV")
        applyWebDark(web)


        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (view !== web) return
                showSkeleton(url)
                injectCss(view)
                if (url.startsWith("http") && !url.contains("yvibe.local") && !hasBrowsed) {
                    hasBrowsed = true
                    getSharedPreferences("yvibe", MODE_PRIVATE).edit().putBoolean("used", true).apply()
                }
                if (miniWeb != null && !url.contains("/watch") && tabForUrl(url) != 0) closeMini(true)
                if (!url.contains("/watch")) applyCrop(0.0)
                setWatchMode(url.contains("/watch"))
                setShortsMode(url.contains("/shorts") || url.contains("m.youtube.com/feed/"))
                selectTab(tabForUrl(url))
                if (url.startsWith("http") && !url.contains("yvibe.local")) {
                    if (!forcedOffline) loadFailed = false
                    if (System.currentTimeMillis() - lastProbe > 8000) probeNow()
                }
                updateOffline()
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                injectCss(view)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                super.onReceivedError(view, request, error)
                if (view !== web || !request.isForMainFrame) return
                val u = request.url.toString()
                if (!u.startsWith("http") || u.contains("yvibe.local")) return
                val c = error.errorCode
                val d = error.description?.toString() ?: ""
                // no connection / name not found / cannot connect / timed out / network changed ...
                val netErr = c == WebViewClient.ERROR_HOST_LOOKUP || c == WebViewClient.ERROR_CONNECT ||
                    c == WebViewClient.ERROR_TIMEOUT || c == WebViewClient.ERROR_IO ||
                    Regex("INTERNET_DISCONNECTED|NETWORK_CHANGED|NAME_NOT_RESOLVED|CONNECTION_|TIMED_OUT|ADDRESS_UNREACHABLE|PROXY|NETWORK_ACCESS").containsMatchIn(d)
                if (netErr || !isOnline()) {
                    offlineFrom = u
                    loadFailed = true
                    if (failRetry < 2) forcedOffline = true
                    updateOffline()
                    probeNow()   // decide with a real internet test
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (view === web) {
                    // the system error page ("Webpage not available") is a finished page too: never trust it
                    val ttl = (view.title ?: "").lowercase()
                    if (ttl.contains("not available") || ttl.contains("webpage not")) {
                        if (url.startsWith("http") && !url.contains("yvibe.local")) offlineFrom = url
                        loadFailed = true
                        if (failRetry < 2) forcedOffline = true
                        updateOffline()
                        probeNow()
                    } else if (!loadFailed && url.startsWith("http") && !url.contains("yvibe.local") &&
                        isOnline() && !probeFailed && System.currentTimeMillis() - lastOk < 15000) { forcedOffline = false; failRetry = 0 }
                    updateOffline()
                }
                if (view === web) {
                    skelH.removeCallbacks(skelHide)
                    skelH.postDelayed(skelHide, 3500)
                }
                if (url.startsWith("http") && !url.contains("yvibe.local")) injectUi(view)   // not on our own welcome page
                if (view === web && url.contains("youtube.com")) {
                    Acct.sync(applicationContext)
                    if (::drawer.isInitialized) drawer.refreshAccount()
                }
                if (view === web && (url.contains("youtube.com") || url == START_URL)) view.postDelayed({ checkOnboard() }, 3500)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url.toString()
                // our own pages ask for ".../vi/<id>/mqdefault.jpg": use the saved copy when there is one
                if (u.startsWith("https://i.ytimg.com/vi/") && u.endsWith("/mqdefault.jpg")) {
                    val id = u.removePrefix("https://i.ytimg.com/vi/").removeSuffix("/mqdefault.jpg")
                    val st = Thumbs.stream(applicationContext, id)
                    if (st != null) {
                        val r = WebResourceResponse("image/jpeg", null, st)
                        r.responseHeaders = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=3600")
                        return r
                    }
                }
                if (u == START_URL) {
                    return WebResourceResponse(
                        "text/html", "utf-8", ByteArrayInputStream(page(WELCOME_HTML).toByteArray(Charsets.UTF_8))
                    )
                }
                if (u.startsWith(NOTIF_URL)) {
                    return WebResourceResponse(
                        "text/html", "utf-8", ByteArrayInputStream(page(NOTIF_HTML).toByteArray(Charsets.UTF_8))
                    )
                }
                if (u.startsWith(SETTINGS_URL)) {
                    return WebResourceResponse(
                        "text/html", "utf-8", ByteArrayInputStream(page(SETTINGS_HTML).toByteArray(Charsets.UTF_8))
                    )
                }
                if (u.startsWith(ACCOUNT_URL)) {
                    return WebResourceResponse(
                        "text/html", "utf-8", ByteArrayInputStream(page(mineHtml).toByteArray(Charsets.UTF_8))
                    )
                }
                if (u.startsWith(LIB_URL)) {
                    return WebResourceResponse(
                        "text/html", "utf-8", ByteArrayInputStream(page(LIB_HTML).toByteArray(Charsets.UTF_8))
                    )
                }
                if (u == LOGO_URL) {
                    return WebResourceResponse("image/png", null, resources.openRawResource(R.drawable.yvibe_logo))
                }
                if (BLOCKED.any { u.contains(it) }) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val host = request.url.host ?: return false
                val internal = host == "yvibe.local" || host.endsWith("youtube.com") || host.endsWith("google.com") ||
                    host.endsWith("gstatic.com") || host.endsWith("googlevideo.com")
                if (internal && request.isForMainFrame && host.endsWith("youtube.com")) {
                    val u = request.url.toString()
                    val fixed = YvWebView.withHl(u)
                    if (fixed != u) { view.loadUrl(fixed); return true }
                }
                if (internal) return false
                startActivity(Intent(Intent.ACTION_VIEW, request.url))
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view !== web) return
                progress.progress = newProgress
                injectCss(view)
            }

            // Fullscreen video
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                (window.decorView as ViewGroup).addView(
                    view, FrameLayout.LayoutParams(-1, -1)
                )
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }

            override fun onHideCustomView() = hideCustomView()
        }
    }

    private fun hideCustomView() {
        val v = customView ?: return
        (window.decorView as ViewGroup).removeView(v)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        insetsController.show(WindowInsetsCompat.Type.systemBars())
    }

    /** CSS to hide the website's own top bar / bottom bar (we draw native ones). */
    /** Hides the site's own bars. Called early and often so they never flash on screen. */
    private fun injectCss(view: WebView) {
        val url = view.url ?: return
        if (!url.startsWith("http") || url.contains("yvibe.local")) return
        val css = JSONObject.quote(HIDE_SITE_BARS_CSS)
        view.evaluateJavascript(
            "(function(){var s=document.getElementById('yvibe-css');" +
                "if(!s){s=document.createElement('style');s.id='yvibe-css';" +
                "(document.head||document.documentElement).appendChild(s);}" +
                "s.textContent=$css;document.documentElement.classList.toggle('yv-dk'," + isNight() + ");})();", null
        )
    }

    private fun injectUi(view: WebView) {
        injectCss(view)
        view.evaluateJavascript(USER_SCRIPT, null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    private var inPip = false
    private var pipMini = false
    private var pipHeader = View.VISIBLE
    private var pipNav = View.VISIBLE

    private fun tapWeb() {
        // a see-through cover takes the tap, so it cannot press anything on the page
        web.evaluateJavascript("(function(){var e=document.createElement('div');e.id='yvCurtain';e.style.cssText='position:fixed;z-index:2147483647;left:0;top:0;width:100%;height:100%';document.body.appendChild(e);})();", null)
        val t = android.os.SystemClock.uptimeMillis()
        val x = web.width / 2f
        val d = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, 10f, 0)
        web.dispatchTouchEvent(d)
        val up = android.view.MotionEvent.obtain(t, t + 15, android.view.MotionEvent.ACTION_UP, x, 10f, 0)
        web.dispatchTouchEvent(up)
        d.recycle()
        up.recycle()
        web.evaluateJavascript("var c=document.getElementById('yvCurtain');if(c)c.remove();", null)
    }

    private val PIP_ON_JS = """
(function () {
  var v = document.querySelector('video');
  if (!v) return;
  window.__yvPipOn = true;
  if (!window.__yvPipHook) {
    window.__yvPipHook = true;
    var op = HTMLMediaElement.prototype.pause;
    HTMLMediaElement.prototype.pause = function () {
      if (window.__yvPipOn) {
        if (this.paused) { var p = this.play(); if (p && p.catch) p.catch(function () {}); }
        return;
      }
      return op.apply(this, arguments);
    };
  }
  try { if (!document.fullscreenElement && v.requestFullscreen) v.requestFullscreen(); } catch (e) {}
  var p2 = v.play(); if (p2 && p2.catch) p2.catch(function () {});
})();
"""

    private val PIP_OFF_JS = """
(function () {
  window.__yvPipOn = false;
  var v = document.querySelector('video');
  try { if (document.fullscreenElement && document.exitFullscreen) document.exitFullscreen(); } catch (e) {}
  if (v) { v.pause(); setTimeout(function () { var p = v.play(); if (p && p.catch) p.catch(function () {}); }, 20); }
})();
"""

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 26 || !pf("pip") || miniWeb != null) return
        val u = web.url ?: return
        if (!u.contains("/watch") || !PlaybackService.playing) return
        try {
            // WebView only allows fullscreen after a touch, so a tap is sent first
            tapWeb()
            web.evaluateJavascript(PIP_ON_JS, null)
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } catch (e: Exception) { }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            try { drawer.close() } catch (e: Exception) { }
            web.onResume()
            web.evaluateJavascript("window.__yvBg=true;", null)
            pipHeader = header.visibility
            pipNav = bottomNav.visibility
            tapWeb()
            web.evaluateJavascript(PIP_ON_JS, null)
            web.postDelayed({
                if (inPip && customView == null) {
                    // fullscreen did not start: at least hide our own bars so only the player area shows
                    header.visibility = View.GONE
                    bottomNav.visibility = View.GONE
                    web.evaluateJavascript(MINI_ON_JS, null)
                    pipMini = true
                }
            }, 350)
        } else {
            web.evaluateJavascript(PIP_OFF_JS, null)
            if (pipMini) web.evaluateJavascript("if(window.__yvMini)window.__yvMini(false);", null)
            pipMini = false
            header.visibility = pipHeader
            bottomNav.visibility = pipNav
            web.postDelayed({ hideCustomView() }, 150)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotifs()
        Thumbs.syncSoon(applicationContext)
        if (::web.isInitialized) web.evaluateJavascript("window.__yvBg=false;", null)
        miniWeb?.evaluateJavascript("window.__yvBg=false;", null)
    }

    override fun onPause() {
        super.onPause()
        if (::web.isInitialized) web.evaluateJavascript("window.__yvBg=" + pf("bg") + ";", null)
        miniWeb?.evaluateJavascript("window.__yvBg=" + pf("bg") + ";", null)
    }

    override fun onStop() {
        super.onStop()
        if (inPip && Build.VERSION.SDK_INT >= 26 && isInPictureInPictureMode) {
            web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.pause();})();", null)
            PlaybackService.stop(applicationContext)
            return
        }
        if (pf("bg")) {
            web.evaluateJavascript("window.__yvBg=true;", null)
            // keep the page (and its video) running while the app is in the background
            web.onResume()
            miniWeb?.onResume()
            web.resumeTimers()
        }
    }

    override fun onDestroy() {
        try { netCb?.let { (getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(it) } } catch (e: Exception) { }
        dl?.destroy()
        miniWeb?.destroy()
        PlaybackService.controller = null
        PlaybackService.stop(applicationContext)
        web.destroy()
        super.onDestroy()
    }

    companion object {
        /** Makes the page believe it is always visible, so the video is not paused in the background. */
        const val VIS_JS = """
(function () {
  if (window.__yvVis) return;
  window.__yvVis = true;
  try {
    var dp = Document.prototype;
    ['hidden', 'webkitHidden'].forEach(function (n) {
      Object.defineProperty(dp, n, { configurable: true, get: function () { return false; } });
    });
    ['visibilityState', 'webkitVisibilityState'].forEach(function (n) {
      Object.defineProperty(dp, n, { configurable: true, get: function () { return 'visible'; } });
    });
  } catch (e) {}
  try {
    Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
    Object.defineProperty(document, 'webkitHidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(document, 'webkitVisibilityState', { configurable: true, get: function () { return 'visible'; } });
  } catch (e) {}
  try { document.hasFocus = function () { return true; }; } catch (e) {}
  window.addEventListener('blur', function (e) { if (e.target === window) e.stopImmediatePropagation(); }, true);
  ['freeze', 'pagehide'].forEach(function (n) {
    window.addEventListener(n, function (e) { e.stopImmediatePropagation(); }, true);
  });
  ['visibilitychange', 'webkitvisibilitychange'].forEach(function (n) {
    document.addEventListener(n, function (e) { e.stopImmediatePropagation(); }, true);
    window.addEventListener(n, function (e) { e.stopImmediatePropagation(); }, true);
  });
})();
"""

        const val LOGO_URL = "https://yvibe.local/logo.png"

        const val WELCOME_HTML = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>YVIBE</title>
<style>
  *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
  html,body{margin:0;height:100%}
  body{
    font-family:system-ui,-apple-system,"Noto Sans",Roboto,sans-serif;
    color:#1e1b3a;
    background:linear-gradient(180deg,#f8f5ff 0%,#efe6ff 55%,#fae6ff 100%);
    min-height:100vh;overflow-x:hidden;position:relative;
  }
  .orb{position:fixed;border-radius:50%;filter:blur(60px);opacity:.45;z-index:0;animation:float 9s ease-in-out infinite}
  .o1{width:240px;height:240px;background:#a25bff;left:-80px;top:-40px}
  .o2{width:220px;height:220px;background:#7c3aed;right:-90px;top:42%;animation-delay:-3s}
  .o3{width:240px;height:240px;background:#ff7ad9;left:-40px;bottom:-60px;animation-delay:-6s}
  @keyframes float{0%,100%{transform:translateY(0)}50%{transform:translateY(-18px)}}
  @keyframes bob{0%,100%{transform:translateY(3px)}50%{transform:translateY(-3px)}}
  main{position:relative;z-index:1;display:flex;flex-direction:column;align-items:center;
       padding:40px 24px 32px;text-align:center;min-height:100vh}
  .logo-img{width:250px;max-width:82%;height:auto;margin-top:6px}
  h1{margin:16px 0 10px;font-size:32px;line-height:1.15;letter-spacing:-.8px;font-weight:800}
  h1 span{background:linear-gradient(90deg,#6d28d9,#c026d3);-webkit-background-clip:text;background-clip:text;color:transparent}
  .sub{margin:0;max-width:300px;font-size:16px;color:#6b6890;line-height:1.55}
  .pointer{margin-top:22px;display:inline-flex;align-items:center;gap:8px;padding:11px 18px;border-radius:24px;
           background:rgba(255,255,255,.72);border:1px solid #fff;font-weight:700;font-size:14px;color:#3b2a6b;
           box-shadow:0 10px 24px rgba(124,58,237,.18)}
  .pointer svg{animation:bob 1.4s ease-in-out infinite}
  .label{margin:32px 0 12px;font-size:13px;font-weight:700;color:#6b6890;letter-spacing:.4px;text-transform:uppercase}
  .grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;width:100%;max-width:360px}
  a.card{display:flex;align-items:center;gap:10px;padding:14px;border-radius:22px;text-decoration:none;color:#1e1b3a;
         background:rgba(255,255,255,.62);border:1px solid rgba(255,255,255,.95);
         box-shadow:0 10px 26px rgba(124,58,237,.16);font-weight:700;font-size:14px}
  a.card:active{transform:scale(.97)}
  .dot{width:34px;height:34px;border-radius:12px;flex:none}
  .d1{background:linear-gradient(135deg,#ff7ad9,#ffb36e)}
  .d2{background:linear-gradient(135deg,#7c3aed,#a855f7)}
  .d3{background:linear-gradient(135deg,#6d28d9,#38bdf8)}
  .d4{background:linear-gradient(135deg,#f59e0b,#ef4444)}
  .d5{background:linear-gradient(135deg,#38bdf8,#7c3aed)}
  .d6{background:linear-gradient(135deg,#ec4899,#7c3aed)}
  html.dk body{background:linear-gradient(180deg,#15121F 0%,#1E1830 55%,#2A1633 100%);color:#F1ECFF}
  html.dk .orb{opacity:.25}
  html.dk .sub,html.dk .label{color:#A9A5C9}
  html.dk .pointer{background:rgba(255,255,255,.10);border-color:rgba(255,255,255,.14);color:#E7DEFF}
  html.dk a.card{background:rgba(255,255,255,.08);border-color:rgba(255,255,255,.12);color:#F1ECFF;box-shadow:none}
</style>
</head>
<body>
<div class="orb o1"></div><div class="orb o2"></div><div class="orb o3"></div>
<main>
  <img class="logo-img" src="https://yvibe.local/logo.png" alt="YVIBE">

  <h1>Search for your<br><span>next favourite video</span></h1>
  <p class="sub">Songs, shows, news, tutorials or anything you feel like watching. Just search and press play.</p>

  <div class="pointer">
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#7c3aed" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 19V5M6 11l6-6 6 6"/></svg>
    Type in the search bar above
  </div>

  <div class="label">Or start with</div>
  <div class="grid">
    <a class="card" href="https://m.youtube.com/results?search_query=trending+videos"><span class="dot d1"></span>Trending</a>
    <a class="card" href="https://m.youtube.com/results?search_query=sinhala+songs"><span class="dot d2"></span>Sinhala songs</a>
    <a class="card" href="https://m.youtube.com/results?search_query=gaming"><span class="dot d3"></span>Gaming</a>
    <a class="card" href="https://m.youtube.com/results?search_query=learn+something+new"><span class="dot d4"></span>Learning</a>
    <a class="card" href="https://m.youtube.com/results?search_query=news+today"><span class="dot d5"></span>News</a>
    <a class="card" href="https://m.youtube.com/results?search_query=live"><span class="dot d6"></span>Live</a>
  </div>
</main>
</body>
</html>
"""

        const val BASE = "https://m.youtube.com"

        // First page shown when the app opens (and for the Home tab).
        const val LIB_HTML = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:#F4F0FF;font-family:Roboto,system-ui,sans-serif;color:#1E1B3A}
body{padding:14px 14px 130px}
.tabs{display:flex;gap:10px;margin:2px -14px 14px;padding:0 14px;overflow-x:auto;white-space:nowrap}
.tabs::-webkit-scrollbar{display:none}
.tab{flex:0 0 auto;padding:10px 18px;border-radius:20px;background:rgba(255,255,255,.92);border:1px solid #fff;font-weight:600;font-size:14px;color:#1E1B3A;font-family:inherit}
.tab.on{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
.bar{display:flex;align-items:center;justify-content:space-between;margin:2px 4px 6px}
.cnt{color:#6B6890;font-size:13px}
.clear{color:#7C3AED;font-weight:700;font-size:13px;border:0;background:none;font-family:inherit}
.day{font-size:13px;font-weight:700;color:#6B6890;margin:16px 4px 8px}
.card{display:flex;gap:12px;background:#fff;border-radius:18px;padding:10px;margin-bottom:12px;box-shadow:0 4px 14px rgba(124,58,237,.10)}
.th{flex:0 0 150px;height:84px;border-radius:12px;overflow:hidden;background:#e6defa}
.th img{width:100%;height:100%;object-fit:cover;display:block}
.inf{flex:1;min-width:0;display:flex;flex-direction:column;justify-content:center}
.ti{font-size:14px;font-weight:600;line-height:1.3;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.ch{font-size:12px;color:#6B6890;margin-top:5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.rm{flex:0 0 36px;align-self:center;height:36px;border-radius:18px;border:0;background:#F4F0FF;padding:0}
.rm svg{width:18px;height:18px;stroke:#7C3AED;fill:none;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.pills{display:flex;gap:8px;margin:0 4px 10px;flex-wrap:wrap}
.pill{padding:6px 14px;border-radius:16px;background:rgba(255,255,255,.92);border:1px solid #E4DBFB;font-size:12.5px;font-weight:600;color:#6B6890;font-family:inherit}
.pill.on{background:#EDE5FF;color:#5B21B6;border-color:#C9B6FA}
.ic{flex:0 0 64px;height:64px;border-radius:14px;background:#EDE5FF;display:flex;align-items:center;justify-content:center;align-self:center}
.ic svg{width:28px;height:28px;stroke:#7C3AED;fill:none;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.empty{text-align:center;color:#6B6890;margin-top:80px;font-size:15px;line-height:1.6;padding:0 20px}
.empty b{display:block;color:#1E1B3A;font-size:19px;margin-bottom:6px}
html.dk,html.dk body{background:#15121F;color:#F1ECFF}
html.dk .tab,html.dk .pill{background:rgba(255,255,255,.10);border-color:rgba(255,255,255,.14);color:#F1ECFF}
html.dk .tab.on{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
html.dk .pill.on{background:#2D2542;color:#CDB8FF;border-color:#4A3D78}
html.dk .card{background:#201B30;box-shadow:none}
html.dk .th,html.dk .ic{background:#2D2542}
html.dk .rm{background:#2D2542}
html.dk .cnt,html.dk .day,html.dk .ch,html.dk .empty{color:#A9A5C9}
html.dk .empty b{color:#F1ECFF}
html.dk .clear{color:#B79BFF}
</style>
</head>
<body>
<div class="tabs">
  <button class="tab" id="t-saved">Saved</button>
  <button class="tab" id="t-playlists">Playlists</button>
  <button class="tab" id="t-history">History</button>
  <button class="tab" id="t-downloads">Downloads</button>
</div>
<div id="list"></div>
<script>
var DEF = 'saved';
var KINDS = ['saved', 'liked', 'later', 'playlists', 'history', 'downloads', 'subs'];
var kind = DEF, plOpen = null;
function fromHash() {
  var h = location.hash.slice(1);
  kind = KINDS.indexOf(h) >= 0 ? h : DEF;
  plOpen = null;
}
fromHash();
try { if (kind === 'playlists' && history.state && history.state.pl) plOpen = history.state.pl; } catch (e) {}
var flt = 'all';
var ld = 'liked';
function dataKey() { return kind === 'liked' ? ld : kind; }
var LISTI = '<svg viewBox="0 0 24 24"><path d="M4 6h12 M4 12h12 M4 18h8 M18 14v6 M15 17h6"/></svg>';
var ICONS = {video:'<svg viewBox="0 0 24 24"><rect x="3" y="5" width="18" height="14" rx="3"/><path d="M10 9l5 3-5 3z"/></svg>', image:'<svg viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="16" rx="3"/><circle cx="9" cy="10" r="1.6"/><path d="M4 18l5-5 4 4 3-3 4 4"/></svg>', audio:'<svg viewBox="0 0 24 24"><path d="M9 18V6l10-2v12"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="16" r="2.5"/></svg>'};
var NAMES = {video:'Video', image:'Image', audio:'Audio'};
var TRASH = '<svg viewBox="0 0 24 24"><path d="M4 7h16 M9 7V4h6v3 M6 7l1 13h10l1-13 M10 11v6 M14 11v6"/></svg>';

function load(k) {
  try { return JSON.parse(YV.libGet(k)); } catch (e) { return []; }
}
function esc(s) {
  return String(s || '').replace(/[&<>"]/g, function (c) {
    return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c];
  });
}
function dayLabel(ts) {
  var d = new Date(ts), t = new Date();
  var a = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  var b = new Date(t.getFullYear(), t.getMonth(), t.getDate()).getTime();
  var diff = Math.round((b - a) / 86400000);
  if (diff <= 0) return 'Today';
  if (diff === 1) return 'Yesterday';
  return d.toDateString().slice(4);
}
function chName(it) { return it.title || String(it.id).replace(/^\/(channel\/|@)?/, '') || '?'; }
function pls() {
  try { return JSON.parse(YV.libGet('playlists')); } catch (e) { return []; }
}
function renderPlaylists(box) {
  var all = pls();
  var h = '';
  if (plOpen) {
    var p = null;
    for (var a = 0; a < all.length; a++) if (all[a].id === plOpen) p = all[a];
    if (!p) { plOpen = null; renderPlaylists(box); return; }
    var its = p.items || [];
    h += '<div class="bar"><button class="clear" id="plback">\u2039 Playlists</button><button class="clear" id="plplay">\u25b6 Play all</button><button class="clear" id="pldel">Delete</button></div>';
    h += '<div class="day">' + esc(p.name) + ' \u00b7 ' + its.length + (its.length === 1 ? ' video' : ' videos') + '</div>';
    if (!its.length) h += '<div class="empty"><b>Empty playlist</b>Tap Playlist under a video to add it here.</div>';
    for (var i = 0; i < its.length; i++) {
      var it = its[i];
      h += '<div class="card" data-id="' + esc(it.id) + '">' +
           '<div class="th"><img loading="lazy" src="https://i.ytimg.com/vi/' + esc(it.id) + '/mqdefault.jpg"></div>' +
           '<div class="inf"><div class="ti">' + esc(it.title) + '</div><div class="ch">' + esc(it.channel) + '</div></div>' +
           '<button class="rm" data-plrm="' + esc(it.id) + '">' + TRASH + '</button></div>';
    }
    box.innerHTML = h;
    return;
  }
  h += '<div class="bar"><span class="cnt">' + all.length + (all.length === 1 ? ' playlist' : ' playlists') + '</span><button class="clear" id="plnew">+ New playlist</button></div>';
  if (!all.length) h += '<div class="empty"><b>No playlists yet</b>Create one here, or tap Playlist under any video.</div>';
  for (var j = 0; j < all.length; j++) {
    var q = all[j], n = (q.items || []).length;
    var first = n ? q.items[0].id : '';
    h += '<div class="card" data-pl="' + esc(q.id) + '">' +
         (first ? '<div class="th"><img loading="lazy" src="https://i.ytimg.com/vi/' + esc(first) + '/mqdefault.jpg"></div>' : '<div class="ic">' + LISTI + '</div>') +
         '<div class="inf"><div class="ti">' + esc(q.name) + '</div><div class="ch">' + n + (n === 1 ? ' video' : ' videos') + '</div></div>' +
         '<button class="rm" data-pldel="' + esc(q.id) + '">' + TRASH + '</button></div>';
  }
  box.innerHTML = h;
}
function render() {
  KINDS.forEach(function (k) { var e = document.getElementById('t-' + k); if (e) e.className = 'tab' + (kind === k ? ' on' : ''); });
  if (kind === 'playlists') { renderPlaylists(document.getElementById('list')); return; }
  var items = load(dataKey());
  if (kind === 'downloads' && flt !== 'all') items = items.filter(function (x) { return x.channel === flt; });
  var box = document.getElementById('list');
  var pills = '';
  if (kind === 'downloads') {
    var fl = [['all', 'All'], ['video', 'Video'], ['image', 'Images'], ['audio', 'Audio']];
    pills = '<div class="pills">';
    for (var q = 0; q < fl.length; q++) pills += '<button class="pill' + (flt === fl[q][0] ? ' on' : '') + '" data-f="' + fl[q][0] + '">' + fl[q][1] + '</button>';
    pills += '</div>';
  }
  if (kind === 'liked') {
    pills = '<div class="pills"><button class="pill' + (ld === 'liked' ? ' on' : '') + '" data-ld="liked">Liked</button>' +
            '<button class="pill' + (ld === 'disliked' ? ' on' : '') + '" data-ld="disliked">Disliked</button></div>';
  }
  if (!items.length) {
    if (kind === 'liked') {
      box.innerHTML = pills + (ld === 'liked'
        ? '<div class="empty"><b>No liked videos</b>Videos you like are kept here, even when you are not signed in.</div>'
        : '<div class="empty"><b>No disliked videos</b>Videos you dislike are kept here.</div>');
      return;
    }
    if (kind === 'downloads') { box.innerHTML = pills + '<div class="empty"><b>No downloads</b>Videos, thumbnails and audio you download will be listed here.</div>'; return; }
    box.innerHTML = kind === 'saved'
      ? '<div class="empty"><b>Nothing saved yet</b>Tap Save under a video and it will show up here.</div>'
      : (kind === 'subs'
        ? '<div class="empty"><b>No subscriptions yet</b>Channels you subscribe to are listed here, even when you are not signed in.</div>'
        : kind === 'liked'
        ? '<div class="empty"><b>No liked videos</b>Videos you like are kept here, even when you are not signed in.</div>'
      : kind === 'later'
        ? '<div class="empty"><b>Nothing in Watch later</b>Tap Later on a video to keep it for another time.</div>'
        : '<div class="empty"><b>No watch history</b>Videos you watch will be listed here.</div>');
    return;
  }
  var h = pills + '<div class="bar"><span class="cnt">' + items.length + (kind === 'downloads' ? (items.length === 1 ? ' file' : ' files') : kind === 'subs' ? (items.length === 1 ? ' channel' : ' channels') : (items.length === 1 ? ' video' : ' videos')) +
          '</span><button class="clear" id="clr">' + ((kind === 'saved' || kind === 'later' || kind === 'liked' || kind === 'subs') ? 'Remove all' : (kind === 'downloads' ? 'Clear list' : 'Clear history')) + '</button></div>';
  var lastDay = '';
  for (var i = 0; i < items.length; i++) {
    var it = items[i];
    if (kind === 'history') {
      var dl = dayLabel(it.ts);
      if (dl !== lastDay) { lastDay = dl; h += '<div class="day">' + esc(dl) + '</div>'; }
    }
    if (kind === 'subs') {
      h += '<div class="card" data-ch="' + esc(it.id) + '">' +
           '<div class="ic" style="font-weight:700;font-size:22px;color:#7C3AED">' + esc(chName(it).charAt(0).toUpperCase()) + '</div>' +
           '<div class="inf"><div class="ti">' + esc(chName(it)) + '</div><div class="ch">' + esc(it.id) + '</div></div>' +
           '<button class="rm" data-rm="' + esc(it.id) + '">' + TRASH + '</button></div>';
      continue;
    }
    if (kind === 'downloads') {
      h += '<div class="card" data-uri="' + esc(it.id) + '" data-type="' + esc(it.channel) + '">' +
           '<div class="ic">' + (ICONS[it.channel] || ICONS.video) + '</div>' +
           '<div class="inf"><div class="ti">' + esc(it.title) + '</div><div class="ch">' + (NAMES[it.channel] || '') + ' \u00b7 ' + esc(dayLabel(it.ts)) + '</div></div>' +
           '<button class="rm" data-rm="' + esc(it.id) + '">' + TRASH + '</button></div>';
      continue;
    }
    h += '<div class="card" data-id="' + esc(it.id) + '" data-short="' + (it.type === 'short' ? '1' : '') + '">' +
         '<div class="th"><img loading="lazy" src="https://i.ytimg.com/vi/' + esc(it.id) + '/mqdefault.jpg"></div>' +
         '<div class="inf"><div class="ti">' + esc(it.title) + '</div><div class="ch">' + (it.type === 'short' ? 'Shorts \u00b7 ' : '') + esc(it.channel) + '</div></div>' +
         '<button class="rm" data-rm="' + esc(it.id) + '">' + TRASH + '</button></div>';
  }
  box.innerHTML = h;
}
KINDS.forEach(function (k) {
  var e = document.getElementById('t-' + k);
  if (e) e.onclick = function () { kind = k; plOpen = null; history.replaceState(null, '', '#' + k); render(); };
});
window.onhashchange = function () { fromHash(); render(); };
// "back" inside a playlist returns to the list of playlists
window.onpopstate = function (e) {
  if (kind === 'playlists') { plOpen = (e.state && e.state.pl) ? e.state.pl : null; render(); }
};
document.getElementById('list').onclick = function (e) {
  if (kind === 'playlists') {
    if (e.target.closest('#plnew')) { YV.plNew(); return; }
    if (e.target.closest('#plback')) { if (history.state && history.state.pl) history.back(); else { plOpen = null; render(); } return; }
    if (e.target.closest('#plplay')) { YV.plPlay(plOpen, ''); return; }
    if (e.target.closest('#pldel')) {
      if (confirm('Delete this playlist?')) { YV.plDelete(plOpen); if (history.state && history.state.pl) history.back(); else { plOpen = null; render(); } }
      return;
    }
    var pr = e.target.closest('[data-plrm]');
    if (pr) { YV.plRemoveItem(plOpen, pr.getAttribute('data-plrm')); render(); return; }
    var pd = e.target.closest('[data-pldel]');
    if (pd) { if (confirm('Delete this playlist?')) { YV.plDelete(pd.getAttribute('data-pldel')); render(); } return; }
    var pc = e.target.closest('.card');
    if (pc && pc.getAttribute('data-pl')) { plOpen = pc.getAttribute('data-pl'); history.pushState({ pl: plOpen }, '', '#playlists'); render(); return; }
    if (pc && pc.getAttribute('data-id')) YV.plPlay(plOpen, pc.getAttribute('data-id'));
    return;
  }
  var pl = e.target.closest('.pill');
  if (pl && pl.getAttribute('data-ld')) { ld = pl.getAttribute('data-ld'); render(); return; }
  if (pl) { flt = pl.getAttribute('data-f'); render(); return; }
  var rm = e.target.closest('.rm');
  if (rm) { YV.libRemove(dataKey(), rm.getAttribute('data-rm')); render(); return; }
  if (e.target.closest('#clr')) {
    if (confirm(kind === 'subs' ? 'Remove all subscriptions?' : kind === 'liked' ? (ld === 'liked' ? 'Remove all liked videos?' : 'Remove all disliked videos?') : kind === 'later' ? 'Remove all Watch later videos?' : kind === 'saved' ? 'Remove all saved videos?' : (kind === 'downloads' ? 'Clear the downloads list? (files stay in your gallery)' : 'Clear your watch history?'))) { YV.libClear(dataKey()); render(); }
    return;
  }
  var c = e.target.closest('.card');
  if (c && c.getAttribute('data-ch')) { location.href = 'https://m.youtube.com' + c.getAttribute('data-ch'); return; }
  if (c && c.getAttribute('data-uri')) { YV.openFile(c.getAttribute('data-uri'), c.getAttribute('data-type')); return; }
  if (c) location.href = 'https://m.youtube.com/' + (c.getAttribute('data-short') ? 'shorts/' : 'watch?v=') + c.getAttribute('data-id');
};
render();
</script>
</body>
</html>
"""


        const val NOTIF_HTML = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:#F4F0FF;font-family:Roboto,system-ui,sans-serif;color:#1E1B3A}
body{padding:14px 14px 130px}
.bar{display:flex;align-items:center;justify-content:space-between;margin:2px 4px 12px}
.hd{font-size:20px;font-weight:700}
.all{color:#7C3AED;font-weight:700;font-size:13px;border:0;background:none;font-family:inherit;padding:6px 4px}
.card{display:flex;gap:12px;background:#fff;border-radius:18px;padding:12px;margin-bottom:12px;box-shadow:0 4px 14px rgba(124,58,237,.10)}
.ic{flex:0 0 44px;height:44px;border-radius:14px;background:#EDE5FF;display:flex;align-items:center;justify-content:center;position:relative}
.ic svg{width:22px;height:22px;stroke:#7C3AED;fill:none;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.dot{position:absolute;top:-3px;right:-3px;width:11px;height:11px;border-radius:50%;background:#E5362B;border:2px solid #fff}
.tx{flex:1;min-width:0}
.ti{font-size:15px;line-height:1.3;font-weight:600}
.card.rd .ti{font-weight:500}
.bd{font-size:13.5px;line-height:1.45;color:#4B4870;margin-top:4px;white-space:pre-wrap;word-wrap:break-word}
.im{width:100%;max-height:190px;object-fit:cover;border-radius:12px;margin-top:10px;display:block}
.tm{font-size:12px;color:#6B6890;margin-top:8px}
.go{display:inline-block;margin-top:8px;font-size:12.5px;font-weight:700;color:#7C3AED}
.st{margin:18px 6px 0;font-size:11px;color:#8A86A8;text-align:center;word-wrap:break-word}
.empty{text-align:center;color:#6B6890;margin-top:90px;font-size:15px;line-height:1.6;padding:0 20px}
.empty b{display:block;color:#1E1B3A;font-size:19px;margin-bottom:6px}
html.dk,html.dk body{background:#15121F;color:#F1ECFF}
html.dk .card{background:#201B30;box-shadow:none}
html.dk .ic{background:#2D2542}
html.dk .dot{border-color:#201B30}
html.dk .bd{color:#C9C5E4}
html.dk .tm,html.dk .empty{color:#A9A5C9}
html.dk .empty b{color:#F1ECFF}
html.dk .all,html.dk .go{color:#B79BFF}
</style>
</head>
<body>
<div class="bar"><div class="hd">Notifications</div><button class="all" id="all">Mark all read</button></div>
<div id="list"></div>
<div class="st" id="st"></div>
<script>
function ago(ms) {
  var s = Math.max(0, (Date.now() - ms) / 1000);
  if (s < 90) return 'Just now';
  if (s < 3600) return Math.round(s / 60) + ' min ago';
  if (s < 86400) return Math.round(s / 3600) + ' h ago';
  var d = Math.round(s / 86400);
  if (d < 30) return d + (d === 1 ? ' day ago' : ' days ago');
  return new Date(ms).toLocaleDateString();
}
var BELL = '<svg viewBox="0 0 24 24"><path d="M6 17V11a6 6 0 0 1 12 0v6l2 2H4z M10 21h4"/></svg>';
function load() {
  var stEl = document.getElementById('st') || document.createElement('div');
  try { stEl.textContent = '[v5] ' + YV.notifStatus(); } catch (e) { stEl.textContent = '[v5] status error: ' + e; }
  var items = [];
  try { items = JSON.parse(YV.notifList()); } catch (e) {}
  var box = document.getElementById('list');
  while (box.firstChild) box.removeChild(box.firstChild);
  document.getElementById('all').style.display = items.some(function (x) { return !x.read; }) ? '' : 'none';
  if (!items.length) {
    var em = document.createElement('div');
    em.className = 'empty';
    var b = document.createElement('b');
    b.textContent = 'No notifications yet';
    em.appendChild(b);
    em.appendChild(document.createTextNode('News and updates from YVIBE will show up here.'));
    box.appendChild(em);
    return;
  }
  items.forEach(function (it) {
   try {
    var c = document.createElement('div');
    c.className = 'card' + (it.read ? ' rd' : '');
    var ic = document.createElement('div');
    ic.className = 'ic';
    var NS = 'http://www.w3.org/2000/svg';
    var sv = document.createElementNS(NS, 'svg');
    sv.setAttribute('viewBox', '0 0 24 24');
    var pt = document.createElementNS(NS, 'path');
    pt.setAttribute('d', 'M6 17V11a6 6 0 0 1 12 0v6l2 2H4z M10 21h4');
    sv.appendChild(pt);
    ic.appendChild(sv);
    if (!it.read) { var d = document.createElement('span'); d.className = 'dot'; ic.appendChild(d); }
    var tx = document.createElement('div');
    tx.className = 'tx';
    var t = document.createElement('div'); t.className = 'ti'; t.textContent = it.title; tx.appendChild(t);
    if (it.body) { var bd = document.createElement('div'); bd.className = 'bd'; bd.textContent = it.body; tx.appendChild(bd); }
    if (it.image) { var im = document.createElement('img'); im.className = 'im'; im.src = it.image; tx.appendChild(im); }
    var tm = document.createElement('div'); tm.className = 'tm'; tm.textContent = ago(it.ms); tx.appendChild(tm);
    if (it.url) { var g = document.createElement('div'); g.className = 'go'; g.textContent = 'Open'; tx.appendChild(g); }
    c.appendChild(ic);
    c.appendChild(tx);
    c.addEventListener('click', function () { YV.notifOpen(String(it.id), it.url || ''); it.read = true; if (!it.url) load(); });
    box.appendChild(c);
   } catch (e) {
    var er = document.createElement('div');
    er.className = 'st';
    er.textContent = 'item error: ' + e;
    box.appendChild(er);
   }
  });
}
document.getElementById('all').addEventListener('click', function () { YV.notifAll(); load(); });
load();
YV.notifFetch();
</script>
</body>
</html>
"""

        const val SETTINGS_HTML = """
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:#F4F0FF;font-family:Roboto,system-ui,sans-serif;color:#1E1B3A}
body{padding:14px 14px 130px}
h1{font-size:24px;margin:6px 6px 14px}
.sec{font-size:12.5px;font-weight:700;letter-spacing:.6px;color:#6B6890;margin:20px 8px 8px;text-transform:uppercase}
.card{background:#fff;border-radius:20px;box-shadow:0 4px 14px rgba(124,58,237,.10);overflow:hidden}
.row{display:flex;align-items:center;gap:12px;padding:14px 16px;border-top:1px solid #F0EAFF;min-height:60px}
.row:first-child{border-top:0}
.row:active{background:#F8F5FF}
.ic{flex:0 0 38px;height:38px;border-radius:12px;background:#EDE5FF;display:flex;align-items:center;justify-content:center}
.ic svg{width:20px;height:20px;stroke:#7C3AED;fill:none;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.tx{flex:1;min-width:0}
.t{font-size:15px;font-weight:600}
.s{font-size:12.5px;color:#6B6890;margin-top:2px;line-height:1.35}
.go{color:#B6A6E8;font-size:20px}
.red .t{color:#B3261E}
.red .ic{background:#FDECEA}
.red .ic svg{stroke:#B3261E}
.sw{flex:0 0 46px;height:28px;border-radius:14px;background:#D9D0F0;position:relative;transition:background .2s}
.sw:after{content:'';position:absolute;top:3px;left:3px;width:22px;height:22px;border-radius:11px;background:#fff;box-shadow:0 1px 3px rgba(0,0,0,.25);transition:transform .2s}
.on .sw{background:linear-gradient(135deg,#5B21B6,#7C3AED)}
.on .sw:after{transform:translateX(18px)}
html.dk,html.dk body{background:#15121F;color:#F1ECFF}
html.dk .card{background:#201B30;box-shadow:none}
html.dk .row{border-top-color:#2D2742}
html.dk .row:active{background:#2A2440}
html.dk .ic{background:#2D2542}
html.dk .s,html.dk .sec,html.dk .ver{color:#A9A5C9}
html.dk .go{color:#6C62A0}
html.dk .sw{background:#463E63}
html.dk .red .t{color:#FF8A80}
html.dk .red .ic{background:#3A1E22}
html.dk .red .ic svg{stroke:#FF8A80}
html.dk .seg{background:#2D2542}
html.dk .seg div{color:#A9A5C9}
html.dk .seg div.on{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
.seg{display:flex;margin:0 16px 14px;background:#EDE5FF;border-radius:14px;padding:4px}
.seg div{flex:1;text-align:center;padding:10px 0;border-radius:11px;font-size:14px;font-weight:600;color:#6B6890}
.seg div.on{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
.ver{text-align:center;color:#6B6890;font-size:12.5px;margin:22px 0 0}
.acct{display:flex;background:#fff;border-radius:22px;box-shadow:0 4px 14px rgba(124,58,237,.10);overflow:hidden}
.ah{flex:1;min-width:0;padding:20px 10px 16px;text-align:center}
.ah:active{background:#F8F5FF}
.ah+.ah{border-left:1px solid #F0EAFF}
.av{width:60px;height:60px;border-radius:50%;margin:0 auto 10px;display:flex;align-items:center;justify-content:center;overflow:hidden;font-size:26px;font-weight:700;color:#fff}
.av.loc{background:linear-gradient(135deg,#5B21B6,#8B5CF6)}
.av.goo{background:#fff;border:1px solid #E4DBFB;color:#4285F4}
.av.pic{background:#EDE5FF}
.av img{width:100%;height:100%;object-fit:cover}
.av svg{width:30px;height:30px;stroke:#fff;fill:none;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
.an{font-size:15px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0 4px}
.as{font-size:12px;color:#6B6890;margin-top:3px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;padding:0 4px}
.ab{display:inline-block;margin-top:12px;padding:7px 16px;border-radius:15px;background:#EDE5FF;color:#5B21B6;font-size:12.5px;font-weight:700}
.ab.fill{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
html.dk .acct{background:#201B30;box-shadow:none}
html.dk .ah:active{background:#2A2440}
html.dk .ah+.ah{border-left-color:#2D2742}
html.dk .av.goo{background:#2D2542;border-color:#463E63}
html.dk .av.pic{background:#2D2542}
html.dk .as{color:#A9A5C9}
html.dk .ab{background:#2D2542;color:#CDB8FF}
html.dk .ab.fill{background:linear-gradient(135deg,#5B21B6,#7C3AED);color:#fff}
</style>
</head>
<body>
<h1>Settings</h1>
<div id="app"></div>
<script>
var I = {
  play: '<svg viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>',
  mini: '<svg viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="14" rx="3"/><rect x="12" y="11" width="7" height="5" rx="1.5"/></svg>',
  hist: '<svg viewBox="0 0 24 24"><path d="M4 12a8 8 0 1 0 2.5-5.8 M4 4v4h4 M12 8v4l3 2"/></svg>',
  trash: '<svg viewBox="0 0 24 24"><path d="M4 7h16 M9 7V4h6v3 M6 7l1 13h10l1-13 M10 11v6 M14 11v6"/></svg>',
  save: '<svg viewBox="0 0 24 24"><path d="M6 3h12a1 1 0 0 1 1 1v17l-7-4-7 4V4a1 1 0 0 1 1-1z"/></svg>',
  dl: '<svg viewBox="0 0 24 24"><path d="M12 4v12 M7 11l5 5 5-5 M5 20h14"/></svg>',
  user: '<svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/><path d="M4 21c1-4 4-6 8-6s7 2 8 6"/></svg>',
  list: '<svg viewBox="0 0 24 24"><path d="M4 6h12 M4 12h12 M4 18h8 M18 14v6 M15 17h6"/></svg>',
  phone: '<svg viewBox="0 0 24 24"><rect x="7" y="2.5" width="10" height="19" rx="2.5"/><path d="M11 18.5h2"/></svg>',
  like: '<svg viewBox="0 0 24 24"><path d="M7 11v9H4v-9z M7 11l4-8c1.5 0 2.5 1 2.5 2.5V9H19a2 2 0 0 1 2 2.3l-1.2 7A2 2 0 0 1 17.8 20H7"/></svg>',
  clock: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
  bell: '<svg viewBox="0 0 24 24"><path d="M6 17V11a6 6 0 0 1 12 0v6l2 2H4z M10 21h4"/></svg>',
  broom: '<svg viewBox="0 0 24 24"><path d="M5 20l5-9 4 2-3 7z M14 4l6 6"/></svg>',
  hi: '<svg viewBox="0 0 24 24"><path d="M3 11l9-7 9 7 M5 10v10h14V10"/></svg>'
};
var S = {};
try { S = JSON.parse(YV.setGet()); } catch (e) {}

function toggle(key, icon, title, sub) {
  return '<div class="row' + (S[key] ? ' on' : '') + '" data-tg="' + key + '"><div class="ic">' + I[icon] + '</div>' +
    '<div class="tx"><div class="t">' + title + '</div><div class="s">' + sub + '</div></div><div class="sw"></div></div>';
}
function act(id, icon, title, sub, cls) {
  return '<div class="row ' + (cls || '') + '" data-act="' + id + '"><div class="ic">' + I[icon] + '</div>' +
    '<div class="tx"><div class="t">' + title + '</div>' + (sub ? '<div class="s">' + sub + '</div>' : '') + '</div><div class="go">›</div></div>';
}
function sec(t) { return '<div class="sec">' + t + '</div>'; }

function seg() {
  var o = [['system', 'System'], ['light', 'Light'], ['dark', 'Dark']], h = '<div class="seg">';
  for (var i = 0; i < o.length; i++) h += '<div data-theme="' + o[i][0] + '" class="' + ((S.theme || 'system') === o[i][0] ? 'on' : '') + '">' + o[i][1] + '</div>';
  return h + '</div>';
}

function accounts() {
  var signed = !!(S.acctEmail || S.acctName);
  var nm = S.acctName || (S.acctEmail ? S.acctEmail.split('@')[0] : '');
  var pa = S.profPic ? '<div class="av pic"><img src="' + S.profPic + '"></div>'
    : (S.profName ? '<div class="av loc">' + S.profName.charAt(0).toUpperCase() + '</div>' : '<div class="av loc">' + I.phone + '</div>');
  var loc = '<div class="ah" data-act="m:liked">' + pa +
    '<div class="an">' + (S.profName || 'This phone') + '</div>' +
    '<div class="as">' + (S.nLiked || 0) + ' liked \u00b7 ' + (S.nLater || 0) + ' later \u00b7 ' + (S.nSubs || 0) + ' subs</div>' +
    '<div class="ab">Open</div></div>';
  var av = signed
    ? (S.acctPhoto ? '<div class="av pic"><img src="' + S.acctPhoto + '"></div>' : '<div class="av loc">' + nm.charAt(0).toUpperCase() + '</div>')
    : '<div class="av goo">G</div>';
  var goo = '<div class="ah" data-act="u:https://m.youtube.com/feed/library">' + av +
    '<div class="an">' + (signed ? nm : 'Google account') + '</div>' +
    '<div class="as">' + (signed ? (S.acctEmail || 'Signed in') : 'Not signed in') + '</div>' +
    '<div class="ab' + (signed ? '' : ' fill') + '">' + (signed ? 'Open account' : 'Sign in') + '</div></div>';
  return '<div class="acct">' + loc + goo + '</div>' +
    '<div class="s" style="padding:10px 10px 0">This phone keeps your likes, Watch later and subscriptions on the device. The Google account opens YouTube, where signing in gives you your full library.</div>';
}

document.getElementById('app').innerHTML =
  sec('Accounts') + accounts() +
  sec('On this phone') + '<div class="card">' +
    act('profile', 'user', 'Local profile', S.profName ? S.profName : 'Create your profile: name and picture') +
    act('m:liked', 'like', 'Liked videos', (S.nLiked || 0) + ' liked \u00b7 ' + (S.nDisliked || 0) + ' disliked') +
    act('m:later', 'clock', 'Watch later', (S.nLater || 0) + (S.nLater === 1 ? ' video' : ' videos')) +
    act('m:subs', 'list', 'Subscriptions', (S.nSubs || 0) + (S.nSubs === 1 ? ' channel' : ' channels')) +
  '</div>' +
  sec('Appearance') + '<div class="card" style="padding-top:14px">' + seg() +
    '<div class="s" style="padding:0 16px 14px">System follows your phone. The whole app changes, and the screen restarts once.</div>' +
  '</div>' +
  sec('Playback') + '<div class="card">' +
    toggle('bg', 'play', 'Background play', 'Keep playing when you leave the app or turn the screen off') +
    toggle('mini', 'mini', 'Mini player', 'Going back from a playing video keeps it in a small window') +
    toggle('pip', 'mini', 'Picture-in-picture', 'Pressing Home while a video plays shows it in a floating window') +
  '</div>' +
  sec('Downloads') + '<div class="card">' +
    act('downloads', 'dl', 'Downloaded files', 'Videos: Movies/YVIBE · Audio: Music/YVIBE · Images: Pictures/YVIBE') +
  '</div>' +
  sec('Backup and restore') + '<div class="card">' +
    act('backup', 'dl', 'Back up now', 'Saved, liked, watch later, playlists, subscriptions, history and settings go to one file in Downloads') +
    act('restore', 'list', 'Restore from a backup', 'Add to, or replace, what is on this phone') +
  '</div>' +
  sec('Notifications') + '<div class="card">' +
    act('notif', 'bell', 'Notification settings', 'Allow or block the player notification') +
  '</div>' +
  sec('Privacy and storage') + '<div class="card">' +
    toggle('hist', 'hist', 'Save watch history', 'Videos and Shorts you watch are listed in History') +
    act('c:history', 'trash', 'Clear watch history', '', 'red') +
    act('c:saved', 'trash', 'Clear saved videos', '', 'red') +
    act('c:downloads', 'trash', 'Clear downloads list', 'The files stay in your gallery', 'red') +
    act('c:recents', 'trash', 'Clear recent searches', '', 'red') +
    act('c:cache', 'broom', 'Clear cache', 'Frees space, you stay signed in', 'red') +
  '</div>' +
  sec('About') + '<div class="card">' +
    act('welcome', 'hi', 'Show the welcome page again', '') +
  '</div>' +
  '<div class="ver">YVIBE' + (S.ver ? ' · version ' + S.ver : '') + '</div>';

document.getElementById('app').onclick = function (e) {
  var th = e.target.closest('[data-theme]');
  if (th) {
    var m = th.getAttribute('data-theme');
    if ((S.theme || 'system') !== m) { S.theme = m; YV.setTheme(m); }
    return;
  }
  var tg = e.target.closest('[data-tg]');
  if (tg) {
    var k = tg.getAttribute('data-tg');
    S[k] = !S[k];
    tg.classList.toggle('on', !!S[k]);
    YV.setPut(k, !!S[k]);
    return;
  }
  var a = e.target.closest('[data-act]');
  if (!a) return;
  var id = a.getAttribute('data-act');
  if (id === 'downloads') location.href = 'https://yvibe.local/library#downloads';
  else if (id === 'notif') YV.notifSettings();
  else if (id === 'profile') YV.editProfile();
  else if (id === 'backup') YV.backup();
  else if (id === 'restore') YV.restore();
  else if (id === 'welcome') YV.resetWelcome();
  else if (id.indexOf('m:') === 0) location.href = 'https://yvibe.local/account#' + id.slice(2);
  else if (id.indexOf('u:') === 0) location.href = id.slice(2);
  else if (id.indexOf('c:') === 0) {
    var what = id.slice(2);
    if (confirm('Are you sure?')) YV.clearData(what);
  }
};
</script>
</body>
</html>
"""

        const val LIB_URL = "https://yvibe.local/library"
        const val ACCOUNT_URL = "https://yvibe.local/account"   // this phone: liked, watch later, subscriptions
        const val SETTINGS_URL = "https://yvibe.local/settings"
        const val NOTIF_URL = "https://yvibe.local/notifications"
        const val START_URL = "https://yvibe.local/welcome"   // served from WELCOME_HTML below, no extra file

        // Requests containing any of these are dropped (ad servers / ad tracking)
        val BLOCKED = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "/pagead/", "/api/stats/ads", "/ptracking", "/get_midroll_info"
        )

        // Element names can change on the site; adjust if a bar reappears.
        const val HIDE_SITE_BARS_CSS = """
            /* site's own bars (we draw native ones) */
            ytm-mobile-topbar-renderer, header.mobile-topbar-header, .mobile-topbar-header,
            ytm-pivot-bar-renderer, ytm-pivot-bar-item-renderer, .pivot-bar-wrapper,
            ytm-search-header, ytm-searchbox,
            ytm-feed-nudge-renderer, ytm-home-logo { display: none !important; }

            /* ads */
            ytm-promoted-sparkles-web-renderer, ytm-promoted-video-renderer,
            ytm-companion-ad-renderer, ytm-ad-slot-renderer,
            ytm-in-feed-ad-layout-renderer, ytm-display-ad-renderer,
            ytm-statement-banner-renderer, ytm-brand-video-singleton-renderer,
            .ytp-ad-overlay-container, .ytp-ad-module, .ad-container,
            ytm-rich-item-renderer:has(ytm-ad-slot-renderer),
            ytm-item-section-renderer:has(ytm-ad-slot-renderer) { display: none !important; }

            /* ---------- YVIBE purple skin ---------- */
            html, body, ytm-app { background: #F4F0FF !important; }
            html {
                --yt-spec-base-background: #F4F0FF !important;
                --yt-spec-general-background-a: #F4F0FF !important;
                --yt-spec-general-background-b: #F4F0FF !important;
                --yt-spec-general-background-c: #F4F0FF !important;
                --yt-spec-text-primary: #1E1B3A !important;
                --yt-spec-text-secondary: #6B6890 !important;
            }
            ytm-browse, ytm-search, ytm-watch, ytm-feed-filter-chip-bar-renderer {
                background: transparent !important;
            }
            body { padding-bottom: 100px !important; }

            ytm-chip-cloud-chip-renderer .chip-container {
                background: rgba(255,255,255,0.8) !important;
                border: 1px solid #FFFFFF !important;
                border-radius: 16px !important;
               
                color: #1E1B3A !important;
            }
            ytm-chip-cloud-chip-renderer[selected] .chip-container,
            ytm-chip-cloud-chip-renderer.selected .chip-container,
            ytm-chip-cloud-chip-renderer .chip-container.selected,
            ytm-chip-cloud-chip-renderer .chip-container[aria-selected="true"] {
                background: linear-gradient(135deg, #5B21B6, #7C3AED) !important;
                color: #FFFFFF !important;
               
            }
            .media-item-thumbnail-container, ytm-thumbnail-cover, .video-thumbnail-container-large {
                border-radius: 16px !important;
                overflow: hidden !important;
            }

            /* chips, pinned bar, thumbnails (classes are set by the script below) */
            .yv-pin { top: 0 !important; transform: none !important; background: #F4F0FF !important; z-index: 5 !important; }
            .yv-gone, .yv-hide { display: none !important; }
            .slim-video-action-bar-actions button[aria-label^="Like" i]:not([aria-label*="comment" i]),
            .slim-video-action-bar-actions button[aria-label^="Dislike" i]:not([aria-label*="comment" i]),
            .slim-video-action-bar-actions button[aria-label^="Share" i],
            .slim-video-action-bar-actions button[aria-label^="Save" i],
            .slim-video-action-bar-actions button[aria-label^="Report" i],
            .slim-video-action-bar-actions button[aria-label^="Download" i],
            .slim-video-action-bar-actions button[aria-label^="Clip" i],
            .slim-video-action-bar-actions button[aria-label^="Thanks" i],
            .slim-video-action-bar-actions button[aria-label^="Remix" i] { display: none !important; }
            ytm-backstage-post-renderer button[aria-label^="Like" i], ytm-backstage-post-renderer button[aria-label^="Dislike" i],
            ytm-backstage-post-renderer [aria-label*="omment" i], ytm-post-renderer button[aria-label^="Like" i],
            ytm-post-renderer button[aria-label^="Dislike" i], ytm-post-renderer [aria-label*="omment" i] { display: none !important; }
            .yv-pacts .yv-act { display: flex !important; }
            .yv-acts { display: flex; gap: 8px; width: 100%; box-sizing: border-box; padding: 4px 12px 12px; overflow-x: auto;
                       -webkit-overflow-scrolling: touch; flex: 0 0 100%; }
            .yv-acts::-webkit-scrollbar { display: none; }
            .yv-act { flex: 0 0 auto; display: flex; align-items: center; gap: 7px; height: 40px; padding: 0 15px; border-radius: 20px;
                      border: 1px solid #FFFFFF; background: rgba(255,255,255,0.92); color: #1E1B3A; font: 600 14px Roboto, sans-serif; }
            .yv-act svg { width: 20px; height: 20px; fill: none; stroke: #1E1B3A; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
            .yv-d svg { transform: scaleY(-1); }
            .yv-act.on { background: linear-gradient(135deg, #5B21B6, #7C3AED); color: #FFFFFF; }
            .yv-act.on svg { stroke: #FFFFFF; }
            .yv-subbtn { flex: 0 0 auto; height: 36px; padding: 0 18px; border-radius: 18px; border: 0; background: #1E1B3A; color: #FFFFFF;
                         font: 600 14px Roboto, sans-serif; margin-left: 8px; }
            .yv-subbtn.yv-subwide { width: 100%; height: 48px; border-radius: 24px; margin: 0; font-size: 16px; }
            .yv-subbtn.on { background: #EDE5FF; color: #5B21B6; }
            html.yv-dk .yv-subbtn { background: #F1ECFF; color: #1E1B3A; }
            html.yv-dk .yv-subbtn.on { background: rgba(255,255,255,0.12); color: #F1ECFF; }
            .yv-owact { display: flex; gap: 8px; align-items: center; margin-left: auto; flex: 0 0 auto; }
            .yv-oa { display: flex; align-items: center; gap: 6px; height: 36px; padding: 0 13px; border-radius: 18px; border: 1px solid #E4DBFB;
                     background: rgba(255,255,255,0.92); color: #1E1B3A; font: 600 13px Roboto, sans-serif; white-space: nowrap; }
            .yv-oa svg { width: 18px; height: 18px; fill: none; stroke: #1E1B3A; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
            .yv-oa.on { background: linear-gradient(135deg, #5B21B6, #7C3AED); color: #FFFFFF; border-color: transparent; }
            .yv-oa.on svg { stroke: #FFFFFF; }
            .yv-chip-first { margin-left: 12px !important; }
            .yv-chip { background: rgba(255,255,255,0.88) !important; border: 1px solid #FFFFFF !important; border-radius: 16px !important; }
            .yv-chip, .yv-chip * { color: #1E1B3A !important; }
            .yv-chip-on { background: linear-gradient(135deg, #5B21B6, #7C3AED) !important; }
            .yv-chip-on, .yv-chip-on * { color: #FFFFFF !important; }

            /* ---------- dark mode (class set by the app) ---------- */
            html.yv-dk, html.yv-dk body, html.yv-dk ytm-app { background: #15121F !important; }
            html.yv-dk {
                --yt-spec-base-background: #15121F !important;
                --yt-spec-general-background-a: #15121F !important;
                --yt-spec-general-background-b: #15121F !important;
                --yt-spec-general-background-c: #15121F !important;
                --yt-spec-raised-background: #201B30 !important;
                --yt-spec-menu-background: #201B30 !important;
                --yt-spec-10-percent-layer: rgba(255,255,255,0.12) !important;
                --yt-spec-badge-chip-background: rgba(255,255,255,0.12) !important;
                --yt-spec-text-primary: #F1ECFF !important;
                --yt-spec-text-secondary: #A9A5C9 !important;
                --yt-spec-icon-active-other: #F1ECFF !important;
                --yt-spec-icon-inactive: #A9A5C9 !important;
                --yt-spec-call-to-action: #B79BFF !important;
            }
            html.yv-dk .yv-pin { background: #15121F !important; }
            html.yv-dk ytm-chip-cloud-chip-renderer .chip-container {
                background: rgba(255,255,255,0.12) !important; border-color: rgba(255,255,255,0.14) !important; color: #F1ECFF !important;
            }
            html.yv-dk ytm-chip-cloud-chip-renderer[selected] .chip-container,
            html.yv-dk ytm-chip-cloud-chip-renderer.selected .chip-container,
            html.yv-dk ytm-chip-cloud-chip-renderer .chip-container.selected,
            html.yv-dk ytm-chip-cloud-chip-renderer .chip-container[aria-selected="true"] {
                background: linear-gradient(135deg, #5B21B6, #7C3AED) !important; color: #FFFFFF !important;
            }
            html.yv-dk .yv-chip { background: rgba(255,255,255,0.12) !important; border-color: rgba(255,255,255,0.14) !important; }
            html.yv-dk .yv-chip, html.yv-dk .yv-chip * { color: #F1ECFF !important; }
            html.yv-dk .yv-chip.yv-chip-on { background: linear-gradient(135deg, #5B21B6, #7C3AED) !important; }
            html.yv-dk .yv-chip.yv-chip-on, html.yv-dk .yv-chip.yv-chip-on * { color: #FFFFFF !important; }
            html.yv-dk .yv-act { background: rgba(255,255,255,0.10); border-color: rgba(255,255,255,0.14); color: #F1ECFF; }
            html.yv-dk .yv-act svg { stroke: #F1ECFF; }
            html.yv-dk .yv-act.on { background: linear-gradient(135deg, #5B21B6, #7C3AED); color: #FFFFFF; }
            html.yv-dk .yv-act.on svg { stroke: #FFFFFF; }
            html.yv-dk .yv-oa { background: rgba(255,255,255,0.10); border-color: rgba(255,255,255,0.14); color: #F1ECFF; }
            html.yv-dk .yv-oa svg { stroke: #F1ECFF; }
            html.yv-dk .yv-oa.on { background: linear-gradient(135deg, #5B21B6, #7C3AED); color: #FFFFFF; }
            html.yv-dk .yv-oa.on svg { stroke: #FFFFFF; }
            .yv-thumb { margin-left: 12px !important; margin-right: 12px !important; width: auto !important; border-radius: 16px !important; overflow: hidden !important; }

            /* ---------- comments panel: tighter rows ---------- */
            ytm-comment-thread-renderer, ytm-comment-renderer { padding-top: 6px !important; padding-bottom: 4px !important; margin: 0 !important; }
            ytm-comment-action-buttons-renderer, .comment-action-buttons, ytm-comment-action-buttons-renderer > div {
              min-height: 0 !important; height: auto !important; margin-top: 0 !important; margin-bottom: 0 !important;
              padding-top: 0 !important; padding-bottom: 0 !important; }
            ytm-comment-action-buttons-renderer button, ytm-comment-action-buttons-renderer .yt-spec-button-shape-next {
              min-height: 32px !important; height: 32px !important; }
            ytm-comment-replies-renderer, ytm-comment-replies-renderer > *, .comment-replies-header {
              min-height: 0 !important; margin-top: 0 !important; margin-bottom: 0 !important;
              padding-top: 0 !important; padding-bottom: 0 !important; }
            ytm-comment-renderer .comment-content, ytm-comment-renderer .comment-text, .comment-text {
              margin-bottom: 0 !important; padding-bottom: 0 !important; }
            ytm-comment-renderer .comment-text, ytm-comment-renderer .comment-content, ytm-comment-renderer .comment-text span {
              font-size: 14px !important; line-height: 20px !important; }
            ytm-comment-thread-renderer ytm-expandable-text-renderer, ytm-comment-thread-renderer .expandable-text { margin-bottom: 0 !important; }
            ytm-comments-entry-point-header-renderer, ytm-engagement-panel-section-list-renderer { --yt-spec-base-background: transparent; }
        """

        // PASTE YOUR EXISTING SCRIPT BETWEEN THE QUOTES BELOW
        const val USER_SCRIPT = """
(function () {
  if (window.__yvibeClean) return;
  window.__yvibeClean = true;

  function findText(str) {
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    var n;
    while ((n = w.nextNode())) {
      if (n.nodeValue && n.nodeValue.indexOf(str) > -1) return n.parentElement;
    }
    return null;
  }

  function up(el, levels) {
    var i = 0;
    while (el.parentElement && i < levels && el.parentElement !== document.body) {
      el = el.parentElement;
      i++;
    }
    return el;
  }

  function hide(el) {
    el.style.display = 'none';
    el.setAttribute('data-yv', '1');
  }

  function clean() {
    if (!document.body) return;

    // put back whatever we hid last time, then decide again
    var prev = document.querySelectorAll('[data-yv]');
    for (var i = 0; i < prev.length; i++) {
      prev[i].style.display = '';
      prev[i].removeAttribute('data-yv');
    }

    // only the empty home page of a signed-out user
    if (location.pathname !== '/') return;
    var nudge = findText('Try searching to get started');
    if (!nudge) return;

    // empty home (nothing watched yet): show our welcome page instead
    location.replace('https://yvibe.local/welcome');
    return;
    var nudgeBox = up(nudge, 4);

    // the site's own search row (placeholder text or input)
    var search = document.querySelector('input[placeholder*="Search"]') ||
                 findText('Search YouTube');

    if (search) {
      // hide everything inside the block that holds both the search row and the card
      var a = nudgeBox;
      while (a.parentElement && !a.contains(search)) a = a.parentElement;
      var kids = a.children;
      for (var j = 0; j < kids.length; j++) hide(kids[j]);
    } else {
      hide(nudgeBox);
    }
  }

  clean();
  setInterval(clean, 400);
})();

// ---------- remove the empty space at the top (not on video pages) ----------
(function () {
  var mods = [];

  function remember(el) {
    if (el.hasAttribute('data-yv-style')) return;
    el.setAttribute('data-yv-style', el.getAttribute('style') || '');
    mods.push(el);
  }

  function restoreAll() {
    for (var i = 0; i < mods.length; i++) {
      var el = mods[i];
      if (el.hasAttribute('data-yv-style')) {
        var s = el.getAttribute('data-yv-style');
        if (s) el.setAttribute('style', s); else el.removeAttribute('style');
        el.removeAttribute('data-yv-style');
      }
    }
    mods = [];
  }

  function zeroTop() {
    var path = location.pathname;
    // leave the video / shorts pages exactly as the site built them
    if (path.indexOf('/watch') === 0 || path.indexOf('/shorts') === 0 ||
        path.indexOf('/playlist') === 0 || path.indexOf('/embed') === 0) {
      if (mods.length) restoreAll();
      return;
    }
    var target = document.querySelector('ytm-feed-filter-chip-bar-renderer') ||
                 document.querySelector('ytm-media-item');
    if (!target) return;
    if (window.scrollY > 5) return;
    remember(target);
    target.style.setProperty('top', '0px', 'important');
    // no chip bar here (search results etc.): keep a small gap under the header
    if (target.tagName.toLowerCase() === 'ytm-media-item') {
      target.style.setProperty('margin-top', '14px', 'important');
    }
    var el = target.parentElement;
    while (el && el !== document.documentElement) {
      var cs = getComputedStyle(el);
      var pt = parseFloat(cs.paddingTop) > 0;
      var mt = parseFloat(cs.marginTop) > 0;
      if (pt || mt) remember(el);
      if (pt) el.style.setProperty('padding-top', '0', 'important');
      if (mt) el.style.setProperty('margin-top', '0', 'important');
      var sib = el.previousElementSibling;
      while (sib) {
        var empty = sib.textContent.trim() === '' && !sib.querySelector('img, video, svg, input');
        if (empty && sib.getBoundingClientRect().height > 0) {
          remember(sib);
          sib.style.setProperty('display', 'none', 'important');
        }
        sib = sib.previousElementSibling;
      }
      el = el.parentElement;
    }
  }
  setInterval(zeroTop, 500);
})();

// ---------- tell the app when a video page is open ----------
(function () {
  if (window.__yvMode) return;
  window.__yvMode = true;
  var last = null, lastS = null;
  function tick() {
    var w = location.pathname.indexOf('/watch') === 0;
    if (w !== last) { last = w; try { YV.watch(w); } catch (e) {} }
    var sh = location.pathname.indexOf('/shorts') === 0 || location.pathname.indexOf('/feed/') === 0;
    if (sh !== lastS) { lastS = sh; try { YV.shorts(sh); } catch (e) {} }
  }
  tick();
  setInterval(tick, 300);
})();

// ---------- cut the empty strip above the video player ----------
(function () {
  if (window.__yvCrop) return;
  window.__yvCrop = true;
  var last = -1;

  function report(v) {
    if (v === last) return;
    last = v;
    try { YV.crop(v); } catch (e) {}
  }

  function measure() {
    if (location.pathname.indexOf('/watch') !== 0) { report(0); return; }
    var box = document.querySelector('.html5-video-player') || document.querySelector('video');
    if (!box) return;
    if (window.scrollY > 1) return;          // only trust it while at the top
    var r = box.getBoundingClientRect();
    if (r.height < 50) return;
    var g = Math.round(r.top);
    if (g < 0 || g > 150) return;
    report(g <= 2 ? 0 : g);
  }
  setInterval(measure, 400);
})();

// ---------- hide the site's own top / bottom bars whenever they appear ----------
(function () {
  if (window.__yvBars) return;
  window.__yvBars = true;
  var sel = 'ytm-app > *, body > *, header, nav, [class*="topbar"], [class*="pivot"], ' +
            '[class*="bottom-bar"], [class*="search-header"]';

  function hide(el) {
    el.style.setProperty('display', 'none', 'important');
    el.setAttribute('data-yv-bar', '1');
  }

  function sweep() {
    var vh = window.innerHeight, vw = window.innerWidth;
    var els = document.querySelectorAll(sel);
    for (var i = 0; i < els.length; i++) {
      var el = els[i];
      if (el.getAttribute('data-yv-bar')) continue;
      var cs = getComputedStyle(el);
      if (cs.position !== 'fixed' && cs.position !== 'sticky') continue;
      if (cs.display === 'none') continue;
      var r = el.getBoundingClientRect();
      if (r.width < vw * 0.8 || r.height > 140) continue;
      if (el.querySelector('video, .html5-video-player')) continue;   // never touch the player
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      var atBottom = r.bottom >= vh - 4 && r.top > vh - 150;
      var atTop = r.top <= 4;
      if (atBottom && /Home/.test(txt) && /(Shorts|You|Subscriptions)/.test(txt)) {
        hide(el);
      } else if (atTop && (el.querySelector('input, [role="search"], ytm-searchbox, ytm-home-logo') ||
                 /topbar|search-header/i.test(el.tagName + ' ' + el.className))) {
        hide(el);
      }
    }
  }
  setInterval(sweep, 300);
})();

// ---------- purple skin: chips, pinned chip bar, thumbnails ----------
(function () {
  if (window.__yvSkin) return;
  window.__yvSkin = true;

  function isDark(rgb) {
    var m = (rgb || '').match(/[\d.]+/g);
    if (!m || m.length < 3) return false;
    var a = m.length > 3 ? parseFloat(m[3]) : 1;
    if (a < 0.3) return false;
    return (+m[0] + +m[1] + +m[2]) < 330;
  }

  function lightSolid(rgb) {
    var m = (rgb || '').match(/[\d.]+/g);
    if (!m || m.length < 3) return false;
    var a = m.length > 3 ? parseFloat(m[3]) : 1;
    return a > 0.6 && (+m[0] + +m[1] + +m[2]) > 600;
  }

  function findAllChip() {
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    var n;
    while ((n = w.nextNode())) {
      if (n.nodeValue.trim() !== 'All') continue;
      var e = n.parentElement;
      for (var i = 0; i < 6 && e; i++) {
        var r = e.getBoundingClientRect();
        var cs = getComputedStyle(e);
        if (r.top < 420 && r.height >= 26 && r.height <= 60 &&
            parseFloat(cs.borderTopLeftRadius) >= 6) return e;
        e = e.parentElement;
      }
    }
    return null;
  }

  function skin() {
    var p = location.pathname;
    if (p.indexOf('/shorts') === 0) return;
    if (!document.body) return;
    var onWatch = p.indexOf('/watch') === 0;
    var onFeed = p.indexOf('/feed/') === 0;

    // chips
    var first = null;
    if (!onWatch) {
      first = window.__yvFirst;
      if (!first || !first.isConnected) {
        first = null;
        window.__yvFirstTry = (window.__yvFirstTry || 0) + 1;
        if (window.__yvFirstTry % 2 === 1) first = findAllChip();   // the text search is costly: not on every tick
        window.__yvFirst = first;
      }
    }
    if (first) {
      var cls = first.classList.length ? first.classList[0] : '';
      var sel = first.tagName + (cls ? '.' + CSS.escape(cls) : '');
      var top = first.getBoundingClientRect().top;
      var list = document.querySelectorAll(sel);
      for (var i = 0; i < list.length; i++) {
        var el = list[i];
        var r = el.getBoundingClientRect();
        if (Math.abs(r.top - top) > 6 || r.height < 20) continue;
        el.classList.remove('yv-chip', 'yv-chip-on');     // read the site's own colour first
        var bgc = getComputedStyle(el).backgroundColor;
        var dark = isDark(bgc) || (document.documentElement.classList.contains('yv-dk') && lightSolid(bgc));
        el.classList.add('yv-chip');
        if (dark) el.classList.add('yv-chip-on');
      }
      first.classList.add('yv-chip-first');
      // remove the compass / drawer chip that sits before "All"
      var up = first;
      for (var u = 0; u < 3 && up && up !== document.body; u++) {
        var sb = up.previousElementSibling;
        while (sb) {
          if (sb.textContent.trim() === '' && sb.getBoundingClientRect().height < 80) {
            sb.classList.add('yv-gone');
          }
          sb = sb.previousElementSibling;
        }
        up = up.parentElement;
      }
      // keep the chip bar pinned at the very top while scrolling
      var a = first.parentElement;
      for (var j = 0; j < 10 && a && a !== document.body; j++) {
        var pos = getComputedStyle(a).position;
        if (pos === 'sticky' || pos === 'fixed') { a.classList.add('yv-pin'); break; }
        a = a.parentElement;
      }
    }

    // big video thumbnails: side margins + rounded corners
    var imgs = document.querySelectorAll('img');
    for (var k = 0; k < imgs.length; k++) {
      var img = imgs[k];
      if (onFeed) break;
      if (img.closest('ytm-backstage-post-renderer, ytm-post-renderer')) continue;
      if (img.__yvDone || (img.__yvSmall || 0) > 3) continue;
      var ir = img.getBoundingClientRect();
      if (ir.width < 250 || ir.height < 120) { img.__yvSmall = (img.__yvSmall || 0) + 1; continue; }
      if (onWatch && img.closest('.html5-video-player, #player, ytm-player, .player-container, #player-container-id')) continue;
      if (onWatch && ir.top < 120 && window.scrollY < 5) continue;
      var best = img, cur = img;
      for (var d = 0; d < 4; d++) {
        var par = cur.parentElement;
        if (!par || par === document.body) break;
        var pr = par.getBoundingClientRect();
        if (Math.abs(pr.width - ir.width) <= 4 && pr.height >= ir.height - 4 && pr.height <= ir.height + 8) {
          best = par; cur = par;
        } else break;
      }
      if (best !== document.body && !best.classList.contains('yv-thumb')) best.classList.add('yv-thumb');
      img.__yvDone = true;
    }
  }
  setInterval(skin, 900);
})();

// ---------- watch page: our own action bar (like / dislike / share / download / save) ----------
(function () {
  if (window.__yvActs) return;
  window.__yvActs = true;

  var LIKE = 'M7 11v9H4v-9z M7 11l4-8c1.5 0 2.5 1 2.5 2.5V9H19a2 2 0 0 1 2 2.3l-1.2 7A2 2 0 0 1 17.8 20H7';
  var P = {
    like: LIKE,
    dislike: LIKE,
    share: 'M4 12v7a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-7 M12 16V4 M7 9l5-5 5 5',
    download: 'M12 4v12 M7 11l5 5 5-5 M5 20h14',
    save: 'M6 3h12a1 1 0 0 1 1 1v17l-7-4-7 4V4a1 1 0 0 1 1-1z',
    plist: 'M4 6h12 M4 12h12 M4 18h8 M18 14v6 M15 17h6',
    later: 'M12 7v5l3 2 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0'
  };
  var RE_LIKE = /^like\b(?!.*comment)/i;
  var RE_DISLIKE = /^dislike\b(?!.*comment)/i;
  var RE_HIDE = /^(like|dislike|share|save|report|download|clip|thanks|remix)\b(?!.*comment)/i;

  var NS = 'http://www.w3.org/2000/svg';
  function svg(n) {
    var el = document.createElementNS(NS, 'svg');
    el.setAttribute('viewBox', '0 0 24 24');
    var pa = document.createElementNS(NS, 'path');
    pa.setAttribute('d', P[n]);
    el.appendChild(pa);
    return el;
  }

  function vidId() {
    var m = location.search.match(/[?&]v=([^&]+)/);
    return (location.pathname.indexOf('/watch') === 0 && m) ? m[1] : '';
  }

  function find(re) {
    var bs = document.querySelectorAll('button[aria-label]');
    for (var i = 0; i < bs.length; i++) {
      if (bs[i].closest('.yv-acts')) continue;
      if (re.test(bs[i].getAttribute('aria-label') || '')) return bs[i];
    }
    return null;
  }

  function trim0(s) { return s.slice(-2) === '.0' ? s.slice(0, -2) : s; }
  function fmt(n) {
    n = +n;
    if (!isFinite(n)) return '';
    if (n >= 1e9) return trim0((n / 1e9).toFixed(1)) + 'B';
    if (n >= 1e6) return trim0((n / 1e6).toFixed(n >= 1e7 ? 0 : 1)) + 'M';
    if (n >= 1e3) return trim0((n / 1e3).toFixed(n >= 1e4 ? 0 : 1)) + 'K';
    return String(n);
  }

  function info() {
    var t = '', a = '';
    try {
      var m = navigator.mediaSession && navigator.mediaSession.metadata;
      if (m) { t = m.title || ''; a = m.artist || ''; }
    } catch (e) {}
    if (!t) t = (document.title || '').split(' - YouTube')[0];
    if (!a) {
      var c = document.querySelector('ytm-slim-owner-renderer a[href^="/@"], .slim-owner-channel-name, a[href^="/@"]');
      if (c) a = (c.textContent || '').trim();
    }
    return [t, a];
  }

  // hide the site's own like / dislike / share / save / flag buttons (not the Subscribe button)
  function hideOriginals() {
    var box = document.querySelector('.slim-video-action-bar-actions');
    var bs = (box || document).querySelectorAll('button[aria-label]');
    for (var i = 0; i < bs.length; i++) {
      var b = bs[i];
      if (b.closest('.yv-acts, .yv-hide')) continue;
      if (!RE_HIDE.test(b.getAttribute('aria-label') || '')) continue;
      if (b.closest('ytm-comment-thread-renderer, ytm-comment-renderer, ytm-comments-entry-point-header-renderer, [role="dialog"], ytm-bottom-sheet-renderer, ytm-engagement-panel-section-list-renderer')) continue;
      var el = b;
      for (var k = 0; k < 4 && box; k++) {
        var p = el.parentElement;
        if (!p || p.children.length !== 1) break;
        if (p.querySelector('.yv-acts')) break;
        if (p === box || (box && p.contains(box))) break;
        if (p.querySelector('a[href^="/@"], a[href^="/channel/"], ytm-subscribe-button-renderer')) break;
        if (p.getBoundingClientRect().height > 90) break;
        el = p;
      }
      el.classList.add('yv-hide');
    }
  }

  // the "•••" button next to Subscribe
  function hideMore() {
    var scope = document.querySelectorAll('ytm-slim-owner-renderer, .slim-video-action-bar-actions, ytm-slim-video-action-bar-renderer');
    for (var i = 0; i < scope.length; i++) {
      var bs = scope[i].querySelectorAll('button[aria-label], ytm-menu-renderer, ytm-menu button');
      for (var j = 0; j < bs.length; j++) {
        var b = bs[j];
        if (b.closest('.yv-acts, .yv-hide')) continue;
        var l = b.getAttribute('aria-label') || '';
        if (/subscribe|bell|notification/i.test(l)) continue;
        if (b.tagName === 'YTM-MENU-RENDERER' || /^(more|action menu|more actions|more options)/i.test(l)) {
          if (!b.querySelector('ytm-subscribe-button-renderer, [aria-label*="ubscribe" i]')) b.classList.add('yv-hide');
        }
      }
    }
  }

  // a playlist from the library: when a video ends (or is about to), go to the next one
  if (!window.__yvEnd) {
    window.__yvEnd = true;
    var doneFor = '';
    var onEnd = function (e) {
      try {
        var v = e.target;
        if (!v || v.tagName !== 'VIDEO') return;
        var id = vidId();
        if (!id || doneFor === id) return;
        if (document.querySelector('.ad-showing, .ytp-ad-player-overlay, [class*="ad-interrupting"]')) return;
        if (!(v.duration > 5)) return;
        if (e.type !== 'ended' && v.duration - v.currentTime > 1.2) return;
        doneFor = id;
        YV.queueEnded(id);
      } catch (x) {}
    };
    document.addEventListener('ended', onEnd, true);
    document.addEventListener('timeupdate', onEnd, true);
  }

  // ---- owner row: hide "•••", put "Playlist" and "Later" on that line ----
  function subBtn() {
    var bs = document.querySelectorAll('button, ytm-subscribe-button-renderer');
    for (var i = 0; i < bs.length; i++) {
      var b = bs[i];
      if (b.closest('.yv-acts, .yv-owact, .yv-subbtn, ytm-comment-thread-renderer, [role="dialog"]')) continue;
      var t = ((b.getAttribute('aria-label') || '') + ' ' + (b.textContent || '')).trim();
      if (/^(subscribe|subscribed)\b/i.test(t) && (b.getBoundingClientRect().width > 20 || b.closest('[data-yvh]'))) return b;
    }
    return null;
  }

  function ownerRow() {
    var sb = subBtn();
    if (!sb || sb.closest(PLAYER)) return null;
    var prev = sb, el = sb.parentElement;
    for (var i = 0; i < 8 && el && el !== document.body; i++) {
      if (el.getBoundingClientRect().width >= window.innerWidth * 0.85) return { row: el, sub: prev };
      prev = el;
      el = el.parentElement;
    }
    return null;
  }

  function oBtn(act, icon, label) {
    var b = document.createElement('button');
    b.className = 'yv-oa';
    b.setAttribute('data-o', act);
    b.appendChild(svg(icon));
    var sp = document.createElement('span');
    sp.textContent = label;
    b.appendChild(sp);
    return b;
  }

  function signedIn() {
    try { return !!(window.ytcfg && ytcfg.get && ytcfg.get('LOGGED_IN')); } catch (e) { return false; }
  }

  function chanPath(row) {
    var a = row.querySelector('a[href^="/@"], a[href^="/channel/"]') ||
            document.querySelector('.slim-video-metadata-header a[href^="/@"], ytm-slim-video-metadata-section-renderer a[href^="/@"], ytm-slim-owner-renderer a[href^="/@"], ytm-slim-owner-renderer a[href^="/channel/"]');
    return a ? (a.getAttribute('href') || '').split('?')[0] : '';
  }

  function syncSub() {
    var m = document.querySelector('.yv-subbtn');
    if (!m) return;
    var on = false;
    try { on = YV.isSub(m.getAttribute('data-p')); } catch (e) {}
    m.textContent = on ? 'Subscribed' : 'Subscribe';
    m.classList.toggle('on', on);
  }

  // Subscribe: the site's own button when signed in (mirrored on the phone); our own one when not.
  // row = the owner row on a video page (null on a channel page)
  function subscribeLocal(row, path, name, wideBtn) {
    var sb = subBtn();
    if (!sb || !path) return;
    var holder = sb, n = 0;
    while (holder.parentElement && holder.parentElement !== row && n < 3 && holder.parentElement.children.length === 1 &&
           !holder.parentElement.querySelector('img, a[href]')) { holder = holder.parentElement; n++; }
    var mine = document.querySelector('.yv-subbtn');
    if (!signedIn()) {
      holder.classList.add('yv-hide');
      holder.setAttribute('data-yvh', '1');
      if (!mine || mine.getAttribute('data-p') !== path || mine.parentNode !== holder.parentNode) {
        if (mine) mine.remove();
        mine = document.createElement('button');
        mine.className = 'yv-subbtn' + (wideBtn ? ' yv-subwide' : '');
        mine.setAttribute('data-p', path);
        mine.setAttribute('data-n', name || '');
        mine.addEventListener('click', function (e) {
          e.stopPropagation();
          e.preventDefault();
          var on = !YV.isSub(path);
          YV.setSub(path, mine.getAttribute('data-n') || path.replace(/^\/(channel\/|@)?/, ''), on);
          syncSub();
          YV.toast(on ? 'Subscribed' : 'Unsubscribed');
        }, true);
        holder.parentNode.insertBefore(mine, holder.nextSibling);
      } else if (name) mine.setAttribute('data-n', name);
      syncSub();
    } else {
      if (mine) mine.remove();
      if (holder.getAttribute('data-yvh')) { holder.classList.remove('yv-hide'); holder.removeAttribute('data-yvh'); }
      var on2 = /^subscribed/i.test(((sb.getAttribute('aria-label') || '') + ' ' + (sb.textContent || '')).trim());
      try { if (YV.isSub(path) !== on2) YV.setSub(path, name || path.replace(/^\/(channel\/|@)?/, ''), on2); } catch (e) {}
    }
  }

  function chanName(row) {
    var a = row.querySelector('a[href^="/@"], a[href^="/channel/"]');
    var t = a ? ((a.textContent || '').trim() || (a.getAttribute('aria-label') || '').trim()) : '';
    if (!t) { var im = row.querySelector('img[alt]'); t = im ? (im.getAttribute('alt') || '').trim() : ''; }
    if (!t) t = (info()[1] || '').trim();
    return t;
  }

  // channel pages: the big Subscribe button gets the same treatment
  function chanPage() {
    var m = location.pathname.match(/^\/(@[^\/]+|channel\/[^\/]+|c\/[^\/]+|user\/[^\/]+)/);
    return m ? '/' + m[1] : '';
  }
  setInterval(function () {
    try {
      var p = chanPage();
      if (!p) { if (!vidId()) { var st = document.querySelector('.yv-subbtn'); if (st) st.remove(); } return; }
      var h = document.querySelector('h1');
      var nm = h ? (h.textContent || '').trim() : '';
      if (!nm) nm = (document.title || '').split(' - YouTube')[0].trim();
      subscribeLocal(null, p, nm, true);
    } catch (e) {}
  }, 1000);

  function ownerBtns() {
    var vid = vidId();
    var g = document.querySelector('.yv-owact');
    var o = ownerRow();
    if (!o) return;
    var row = o.row, sub = o.sub;
    try { subscribeLocal(row, chanPath(row), chanName(row), false); } catch (e) {}
    // hide icon-only buttons (the "•••") that are not part of the subscribe block
    var more = null;
    var cands = row.querySelectorAll('button, ytm-menu-renderer');
    for (var i = 0; i < cands.length; i++) {
      var c = cands[i];
      if (sub.contains(c) || c.closest('.yv-owact')) continue;
      if ((c.textContent || '').trim() !== '' || c.querySelector('img')) continue;
      c.classList.add('yv-hide');
      var top = c;
      while (top.parentElement && top.parentElement !== row) top = top.parentElement;
      if (top !== c && !top.contains(sub) && !top.querySelector('img, a[href]')) { top.classList.add('yv-hide'); }
      more = more || top;
    }
    if (!g || g.getAttribute('data-vid') !== vid || g.parentElement !== row) {
      if (g) g.remove();
      g = document.createElement('div');
      g.className = 'yv-owact';
      g.setAttribute('data-vid', vid);
      g.appendChild(oBtn('plist', 'plist', 'Playlist'));
      g.appendChild(oBtn('later', 'later', 'Later'));
      if (getComputedStyle(row).display.indexOf('flex') < 0) g.style.cssText = 'float:right;margin:4px 0';
      g.addEventListener('click', function (e) {
        var b = e.target.closest('.yv-oa');
        if (!b) return;
        e.stopPropagation();
        e.preventDefault();
        var v = vidId();
        var inf = info();
        if (b.getAttribute('data-o') === 'plist') YV.plAdd(v, inf[0], inf[1]);
        else {
          var on = YV.toggleLater(v, inf[0], inf[1]);
          syncLater();
          YV.toast(on ? 'Added to Watch later' : 'Removed from Watch later');
        }
      }, true);
      row.insertBefore(g, more && more.parentElement === row ? more : null);
    }
    syncLater();
  }

  function syncLater() {
    var g = document.querySelector('.yv-owact');
    if (!g) return;
    var b = g.querySelector('[data-o="later"]');
    if (!b) return;
    var on = false;
    try { on = YV.isLater(vidId()); } catch (e) {}
    b.classList.toggle('on', on);
  }

  function btn(act, icon, label, cls, labelCls) {
    var b = document.createElement('button');
    b.className = 'yv-act' + (cls ? ' ' + cls : '');
    b.setAttribute('data-a', act);
    b.appendChild(svg(icon));
    var sp = document.createElement('span');
    sp.className = labelCls;
    sp.textContent = label;
    b.appendChild(sp);
    return b;
  }

  function build(vid) {
    var bar = document.createElement('div');
    bar.className = 'yv-acts';
    bar.setAttribute('data-vid', vid);
    bar.appendChild(btn('like', 'like', 'Like', '', 'n'));
    bar.appendChild(btn('dislike', 'dislike', 'Dislike', 'yv-d', 'n'));
    bar.appendChild(btn('share', 'share', 'Share', '', 'l'));
    bar.appendChild(btn('download', 'download', 'Download', '', 'l'));
    bar.appendChild(btn('save', 'save', 'Save', '', 's'));
    bar.addEventListener('click', onClick);
    return bar;
  }

  function onClick(e) {
    var b = e.target.closest('.yv-act');
    if (!b) return;
    var a = b.getAttribute('data-a');
    var vid = vidId();
    if (!vid) return;
    var inf = info();
    if (a === 'like' || a === 'dislike') {
      // kept on the phone always; sent to YouTube too when signed in
      var isL = a === 'like';
      var ob = find(isL ? RE_LIKE : RE_DISLIKE);
      var srv = !!ob && ob.getAttribute('aria-pressed') === 'true';
      var loc = isL ? YV.isLiked(vid) : YV.isDisliked(vid);
      var signed = false;
      try { signed = !!(window.ytcfg && ytcfg.get && ytcfg.get('LOGGED_IN')); } catch (x) {}
      if (srv || loc) {
        if (srv && ob) ob.click();
        if (isL) YV.setLiked(vid, inf[0], inf[1], false); else YV.setDisliked(vid, inf[0], inf[1], false);
      } else {
        if (signed && ob) ob.click();
        if (isL) YV.setLiked(vid, inf[0], inf[1], true); else YV.setDisliked(vid, inf[0], inf[1], true);
      }
      sync();
      setTimeout(sync, 400);
    } else if (a === 'share') {
      YV.share('https://m.youtube.com/watch?v=' + vid, inf[0]);
    } else if (a === 'download') {
      var vd = '';
      try { vd = (window.ytcfg && ytcfg.get && ytcfg.get('VISITOR_DATA')) || ''; } catch (e) {}
      YV.download(vid, inf[0], vd);
    } else if (a === 'save') {
      var on = YV.toggleSave(vid, inf[0], inf[1]);
      sync();
      YV.toast(on ? 'Saved to your library' : 'Removed from saved');
    }
  }

  function sync() {
    var bar = document.querySelector('.yv-acts');
    if (!bar) return;
    var l = find(RE_LIKE), d = find(RE_DISLIKE);
    var lk = false, dk = false;
    try { lk = YV.isLiked(vidId()); dk = YV.isDisliked(vidId()); } catch (x) {}
    bar.querySelector('[data-a="like"]').classList.toggle('on', lk || (!!l && l.getAttribute('aria-pressed') === 'true'));
    bar.querySelector('[data-a="dislike"]').classList.toggle('on', dk || (!!d && d.getAttribute('aria-pressed') === 'true'));
    var sv = bar.querySelector('[data-a="save"]');
    var saved = false;
    try { saved = YV.isSaved(vidId()); } catch (e) {}
    sv.classList.toggle('on', saved);
    sv.querySelector('.s').textContent = saved ? 'Saved' : 'Save';
  }

  window.__yvVotes = function (vid, j) {
    var bar = document.querySelector('.yv-acts');
    if (!bar || bar.getAttribute('data-vid') !== vid || !j) return;
    if (j.likes != null) bar.querySelector('[data-a="like"] .n').textContent = fmt(j.likes);
    if (j.dislikes != null) bar.querySelector('[data-a="dislike"] .n').textContent = fmt(j.dislikes);
  };

  function wide(el) {
    var w = window.innerWidth * 0.8;
    for (var i = 0; i < 6 && el && el !== document.body; i++) {
      if (el.getBoundingClientRect().width >= w) return el;
      el = el.parentElement;
    }
    return null;
  }

  var PLAYER = 'ytm-player, #player, .player-container, #player-container-id, .html5-video-player, ytm-custom-control';
  var tries = 0, bad = 0, lastVid = '';

  // places we can put the bar, best first; each one is tried until the bar is really visible
  function anchors() {
    var out = [];
    var box = document.querySelector('.slim-video-action-bar-actions');
    if (box) out.push(box);
    var ow = document.querySelector('ytm-slim-owner-renderer');
    if (ow && !ow.closest(PLAYER)) { var w = wide(ow); if (w) out.push(w); out.push(ow); }
    var m = document.querySelector('ytm-slim-video-metadata-section-renderer, ytm-slim-video-information-renderer');
    if (m && !m.closest(PLAYER)) out.push(m);
    var r = document.querySelector('ytm-slim-video-action-bar-renderer');
    if (r) out.push(r);
    return out;
  }

  function shown(bar) {
    var r = bar.getBoundingClientRect();
    if (r.height < 20 || r.width < 100) return false;
    if (r.bottom < 0 || r.top > window.innerHeight) return true;   // scrolled away: cannot judge
    var y = Math.min(Math.max(r.top + r.height / 2, 1), window.innerHeight - 1);
    var e = document.elementFromPoint(r.left + 40, y);
    return !!(e && (bar === e || bar.contains(e)));
  }

  function place(bar, vid) {
    var list = anchors();
    if (!list.length) return false;
    var a = list[tries % list.length];
    if (!a.parentNode) return false;
    a.parentNode.insertBefore(bar, a.nextSibling);
    return true;
  }

  function tick() {
    var vid = vidId();
    var bar = document.querySelector('.yv-acts:not(.yv-pacts)');
    if (!vid) {
      if (bar) bar.remove();
      var og = document.querySelector('.yv-owact');
      if (og) og.remove();
      return;
    }
    if (vid !== lastVid) { lastVid = vid; tries = 0; bad = 0; }
    try { hideOriginals(); hideMore(); ownerBtns(); } catch (e) {}

    if (!bar || !bar.isConnected || bar.getAttribute('data-vid') !== vid) {
      if (bar) bar.remove();
      bar = build(vid);
      if (!place(bar, vid)) return;
      bad = 0;
      try { YV.votes(vid); } catch (e) {}
    } else if (!shown(bar) || bar.closest(PLAYER)) {
      if (++bad >= 2) { bad = 0; tries++; place(bar, vid); }
    } else bad = 0;
    try { sync(); } catch (e) {}
  }

  // watch history: once the video has really started playing
  function history() {
    var vid = vidId();
    if (!vid) return;
    var v = document.querySelector('video');
    if (v && !v.paused && v.currentTime > 2 && window.__yvHist !== vid) {
      window.__yvHist = vid;
      var inf = info();
      try { YV.hist(vid, inf[0], inf[1]); } catch (e) {}
    }
  }

  setInterval(function () { try { tick(); } catch (e) {} }, 1000);
  setInterval(function () { try { history(); } catch (e) {} }, 2000);
})();

// ---------- background playback: media notification ----------
(function () {
  if (window.__yvMedia) return;
  window.__yvMedia = true;
  var lastKey = '';
  var offCount = 0;
  ['touchstart', 'click'].forEach(function (n) {
    document.addEventListener(n, function () { window.__yvTouch = Date.now(); }, { capture: true, passive: true });
  });

  function vid() { return document.querySelector('video'); }

  function meta() {
    var t = '', a = '', art = '';
    try {
      var m = navigator.mediaSession && navigator.mediaSession.metadata;
      if (m) {
        t = m.title || '';
        a = m.artist || '';
        var im = m.artwork;
        if (im && im.length) art = im[im.length - 1].src || '';
      }
    } catch (e) {}
    if (!t) t = (document.title || '').split(' - YouTube')[0];
    if (!a) {
      try {
        var ch = document.querySelector('ytm-slim-owner-renderer a[href^="/@"], .slim-owner-channel-name, ytm-slim-owner-renderer .yt-core-attributed-string');
        if (ch) a = (ch.textContent || '').trim();
      } catch (e) {}
    }
    if (!art) {
      var id = '';
      var q = location.search.match(/[?&]v=([^&]+)/);
      if (q) id = q[1];
      else { var sm = location.pathname.match(/\/shorts\/([^/?]+)/); if (sm) id = sm[1]; }
      if (id) art = 'https://i.ytimg.com/vi/' + id + '/hqdefault.jpg';
    }
    return [t, a, art];
  }

  function report(force) {
    var p = location.pathname;
    var v = vid();
    var on = (p.indexOf('/watch') === 0 || p.indexOf('/shorts') === 0) &&
             v && v.readyState > 0 && isFinite(v.duration) && v.duration > 0;
    var onPath = (p.indexOf('/watch') === 0 || p.indexOf('/shorts') === 0);
    if (onPath && !on) return;     // next video is still loading: keep the notification
    if (!on) {
      // switching to the next video briefly looks like "no video": wait before closing the notification
      if (window.__yvOn && ++offCount >= 8) { window.__yvOn = false; lastKey = ''; try { YV.mediaEnd(); } catch (e) {} }
      return;
    }
    offCount = 0;
    if (document.querySelector('.html5-video-player.ad-showing')) return;
    var m = meta();
    var playing = !v.paused && !v.ended;
    var key = m[0] + '|' + m[1] + '|' + m[2] + '|' + playing;
    if (!force && key === lastKey) return;
    lastKey = key;
    window.__yvOn = true;
    try { YV.media(m[0], m[1], m[2], playing, v.currentTime * 1000, v.duration * 1000); } catch (e) {}
  }

  ['play', 'pause', 'seeked', 'loadedmetadata', 'ended'].forEach(function (n) {
    document.addEventListener(n, function (e) {
      // the page paused the video by itself while the app is in the background: start it again
      if (n === 'pause' && window.__yvBg && !window.__yvUserPause && Date.now() - (window.__yvTouch || 0) > 1500) {
        var pv = e.target;
        if (pv && pv.tagName === 'VIDEO' && !pv.ended) {
          setTimeout(function () {
            if (window.__yvBg && !window.__yvUserPause) { try { pv.play(); } catch (x) {} }
          }, 80);
          return;
        }
      }
      setTimeout(function () { report(n === 'seeked'); }, 50);
    }, true);
  });
  setInterval(function () { report(false); }, 1000);

  function nextLink() {
    var cur = location.search;
    var as = document.querySelectorAll('a[href^="/watch?v="]');
    for (var i = 0; i < as.length; i++) {
      if (as[i].closest('.html5-video-player, #player, ytm-player')) continue;
      if (cur.indexOf(as[i].getAttribute('href').split('&')[0].replace('/watch', '')) >= 0) continue;
      return as[i];
    }
    return null;
  }

  window.__yvCtl = function (a, arg) {
    var v = vid();
    if (!v) return;
    if (a !== 'pause') window.__yvUserPause = false;
    if (a === 'play') { v.play(); }
    else if (a === 'pause') { window.__yvUserPause = true; v.pause(); }
    else if (a === 'seek') { v.currentTime = arg / 1000; }
    else if (a === 'next') {
      var b = document.querySelector('.ytp-next-button, .player-controls-middle-next, button[aria-label="Next video"]');
      if (b) b.click();
      else { var l = nextLink(); if (l) l.click(); }
    } else if (a === 'prev') {
      if (v.currentTime > 5) { v.currentTime = 0; }
      else {
        var pb = document.querySelector('.ytp-prev-button, button[aria-label="Previous video"]');
        if (pb) pb.click(); else v.currentTime = 0;
      }
    }
    setTimeout(function () { report(true); }, 200);
  };
})();

// ---------- loading placeholder: also when the site opens a video / page without reloading ----------
(function () {
  if (window.__yvReady) return;
  window.__yvReady = true;
  var iv = 0;
  function arm() {
    clearInterval(iv);
    var n = 0, t0 = Date.now();
    iv = setInterval(function () {
      n++;
      var ok = false;
      try {
        var v = document.querySelector('video');
        if (location.pathname.indexOf('/watch') === 0 || location.pathname.indexOf('/shorts') === 0) {
          ok = !!v && v.readyState >= 2;
        } else {
          ok = !!document.querySelector('ytm-rich-item-renderer, ytm-media-item, ytm-compact-video-renderer, ytm-video-with-context-renderer, ytm-reel-item-renderer, ytm-shorts-lockup-view-model, ytm-playlist-video-renderer, ytm-channel-list-item-renderer');
        }
      } catch (e) {}
      if ((ok && Date.now() - t0 > 600) || n > 70) { clearInterval(iv); try { YV.ready(); } catch (e) {} }
    }, 150);
  }
  function mode(u) { return u.indexOf('/watch') > -1 ? 1 : (u.indexOf('/shorts') > -1 ? 2 : 0); }
  function nav(u) {
    try { YV.nav(mode(u)); } catch (e) {}
    arm();
  }
  arm();

  // the address changes without a page load
  var lastPath = location.pathname + location.search;
  ['pushState', 'replaceState'].forEach(function (k) {
    var orig = history[k];
    history[k] = function () {
      var r = orig.apply(this, arguments);
      try {
        var p = location.pathname + location.search;
        if (p !== lastPath) { lastPath = p; nav(p); }
      } catch (e) {}
      return r;
    };
  });
  window.addEventListener('popstate', function () {
    var p = location.pathname + location.search;
    if (p !== lastPath) { lastPath = p; nav(p); }
  });

  // a tap on a video / short: show the placeholder right away, before the site has even answered
  document.addEventListener('click', function (e) {
    try {
      var a = e.target.closest && e.target.closest('a[href]');
      if (!a || a.closest('.yv-sh, .yv-acts, .yv-pacts')) return;
      if (e.ctrlKey || e.metaKey) return;
      var h = a.getAttribute('href') || '';
      if (h.indexOf('/watch?v=') < 0 && h.indexOf('/shorts/') < 0) return;
      var m = h.match(/[?&]v=([^&]+)/);
      if (m && location.pathname.indexOf('/watch') === 0 && location.search.indexOf(m[1]) > -1) return;
      nav(h);
    } catch (x) {}
  }, true);
})();

// ---------- the first (drawer / compass) chip must never be seen ----------
(function () {
  function sweep() {
    var f = window.__yvFirst;
    if (!f || !f.isConnected) return;
    var fr = f.getBoundingClientRect();
    if (fr.height < 10) return;
    // 1) icon-only siblings before "All" (the way it worked before)
    var up = f;
    for (var u = 0; u < 3 && up && up !== document.body; u++) {
      var sb = up.previousElementSibling;
      while (sb) {
        if (!sb.classList.contains('yv-gone') && sb.textContent.trim() === '' && sb.getBoundingClientRect().height < 80) sb.classList.add('yv-gone');
        sb = sb.previousElementSibling;
      }
      up = up.parentElement;
    }
    // 2) by position: anything with no text that sits on the same line, left of "All"
    var box = f.parentElement && f.parentElement.parentElement ? f.parentElement.parentElement : f.parentElement;
    if (!box) return;
    var all = box.querySelectorAll('*');
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (el === f || f.contains(el) || el.contains(f) || el.classList.contains('yv-gone')) continue;
      var r = el.getBoundingClientRect();
      if (r.width < 8 || r.height < 8 || r.width > 90) continue;
      if (r.right > fr.left + 4 || Math.abs(r.top - fr.top) > 30) continue;
      if ((el.textContent || '').trim() !== '') continue;
      var t = el;
      while (t.parentElement && t.parentElement !== box && (t.parentElement.textContent || '').trim() === '' &&
             t.parentElement.getBoundingClientRect().width < 100 && !t.parentElement.contains(f)) t = t.parentElement;
      t.classList.add('yv-gone');
    }
  }
  setInterval(function () { try { sweep(); } catch (e) {} }, 400);
})();

// ---------- community posts: our own button row (like / dislike / comments / download) ----------
(function () {
  if (window.__yvPosts) return;
  window.__yvPosts = true;
  var NS = 'http://www.w3.org/2000/svg';
  var LIKE = 'M7 11v9H4v-9z M7 11l4-8c1.5 0 2.5 1 2.5 2.5V9H19a2 2 0 0 1 2 2.3l-1.2 7A2 2 0 0 1 17.8 20H7';
  var P = { like: LIKE, dislike: LIKE, comment: 'M4 5h16v11H9l-5 4z', download: 'M12 4v12 M7 11l5 5 5-5 M5 20h14' };
  var RE = { like: /^like\b/i, dislike: /^dislike\b/i, comment: /comment/i };
  function svg(n) {
    var el = document.createElementNS(NS, 'svg');
    el.setAttribute('viewBox', '0 0 24 24');
    var pa = document.createElementNS(NS, 'path');
    pa.setAttribute('d', P[n]);
    el.appendChild(pa);
    return el;
  }
  function nat(post, re) {
    var bs = post.querySelectorAll('button[aria-label], a[aria-label]');
    for (var i = 0; i < bs.length; i++) {
      if (bs[i].closest('.yv-pacts')) continue;
      if (re.test(bs[i].getAttribute('aria-label') || '')) return bs[i];
    }
    return null;
  }
  function count(b) {
    if (!b) return '';
    var t = ((b.innerText || '') + ' ' + ((b.parentElement && b.parentElement.innerText) || '')).replace(/\s+/g, ' ');
    var m = t.match(/\d[\d.,]*\s?[KMB]?/);
    return m ? m[0].trim() : '';
  }
  function mk(act, label, cls) {
    var b = document.createElement('button');
    b.className = 'yv-act' + (cls ? ' ' + cls : '');
    b.setAttribute('data-a', act);
    b.appendChild(svg(act));
    var sp = document.createElement('span');
    sp.textContent = label;
    b.appendChild(sp);
    return b;
  }
  function bestImage(post) {
    var imgs = post.querySelectorAll('img'), best = null, bv = 0;
    for (var i = 0; i < imgs.length; i++) {
      var r = imgs[i].getBoundingClientRect();
      if (r.width < 200) continue;
      var vis = Math.min(r.right, window.innerWidth) - Math.max(r.left, 0);
      if (vis > bv) { bv = vis; best = imgs[i]; }
    }
    return best;
  }
  function build(post) {
    var bar = document.createElement('div');
    bar.className = 'yv-acts yv-pacts';
    bar.appendChild(mk('like', 'Like'));
    bar.appendChild(mk('dislike', 'Dislike', 'yv-d'));
    bar.appendChild(mk('comment', 'Comments'));
    bar.appendChild(mk('download', 'Download'));
    bar.addEventListener('click', function (e) {
      var b = e.target.closest('.yv-act');
      if (!b) return;
      e.stopPropagation();
      var a = b.getAttribute('data-a');
      if (a === 'download') {
        var im = bestImage(post);
        if (!im) { YV.toast('No picture in this post'); return; }
        var src = im.currentSrc || im.src;
        var big = src.replace(/=[swh]\d[^?]*$/, '=s0');
        var who = ((post.innerText || '').split('\n')[0] || 'post').slice(0, 40);
        YV.downloadImage(big, src, who + ' post');
      } else {
        var n = nat(post, RE[a]);
        if (n) n.click();
        setTimeout(function () { sync(post); }, 400);
      }
    });
    return bar;
  }
  function sync(post) {
    var bar = post.querySelector('.yv-pacts');
    if (!bar) return;
    var l = nat(post, RE.like), d = nat(post, RE.dislike), c = nat(post, RE.comment);
    var set = function (a, t) { var el = bar.querySelector('[data-a="' + a + '"] span'); if (el && t) el.textContent = t; };
    bar.querySelector('[data-a="like"]').classList.toggle('on', !!l && l.getAttribute('aria-pressed') === 'true');
    bar.querySelector('[data-a="dislike"]').classList.toggle('on', !!d && d.getAttribute('aria-pressed') === 'true');
    set('like', count(l));
    set('comment', count(c));
  }
  // the site's action row = the block that holds the like button and sits next to the pictures
  function nativeRow(post) {
    var seed = nat(post, RE.like) || nat(post, RE.comment);
    if (!seed) return null;
    var el = seed;
    for (var k = 0; k < 10 && el && el !== post; k++) {
      var par = el.parentElement;
      if (!par) break;
      var imgs = par.querySelectorAll('img');
      for (var i = 0; i < imgs.length; i++) {
        if (!el.contains(imgs[i])) return el;
      }
      el = par;
    }
    return null;
  }
  function place(post, bar) {
    var row = nativeRow(post);
    if (row && row.parentElement) {
      row.classList.add('yv-hide');
      row.parentElement.insertBefore(bar, row);
      return;
    }
    post.appendChild(bar);
    var all = post.querySelectorAll('button[aria-label], a[aria-label]');
    for (var j = 0; j < all.length; j++) {
      var b = all[j];
      if (b.closest('.yv-pacts')) continue;
      var lab = b.getAttribute('aria-label') || '';
      if (RE.like.test(lab) || RE.dislike.test(lab) || RE.comment.test(lab)) b.classList.add('yv-hide');
    }
  }
  function processPosts() {
    try {
      var posts = document.querySelectorAll('ytm-backstage-post-renderer, ytm-post-renderer');
      for (var i = 0; i < posts.length; i++) {
        var post = posts[i];
        if (!post.querySelector('.yv-pacts')) {
          if (!nat(post, RE.like) && !nat(post, RE.comment)) continue;
          place(post, build(post));
        }
        sync(post);
      }
    } catch (e) {}
  }
  var queued = false;
  new MutationObserver(function () {
    if (queued) return;
    queued = true;
    requestAnimationFrame(function () { queued = false; processPosts(); });
  }).observe(document.documentElement, { childList: true, subtree: true });
  setInterval(processPosts, 900);
  processPosts();
})();

// ---------- Shorts: the site's button column is hidden, ours is drawn instead ----------
(function () {
  if (window.__yvShorts) return;
  window.__yvShorts = true;

  var st = document.createElement('style');
  st.textContent =
    '.yv-sh{position:fixed;right:12px;bottom:84px;z-index:2147483000;display:flex;flex-direction:column;gap:12px;align-items:center}' +
    '.yv-sh button{all:unset;display:flex;flex-direction:column;align-items:center;gap:3px;color:#fff;font:600 11px Roboto,system-ui,sans-serif;text-shadow:0 1px 3px rgba(0,0,0,.7)}' +
    '.yv-sh .c{width:44px;height:44px;border-radius:22px;background:rgba(30,27,58,.55);display:flex;align-items:center;justify-content:center}' +
    '.yv-sh svg{width:23px;height:23px;stroke:#fff;fill:none;stroke-width:1.9;stroke-linecap:round;stroke-linejoin:round}' +
    '.yv-sh .d svg{transform:rotate(180deg)}' +
    '.yv-sh .on svg{fill:#fff}' +
    '.yv-shh{opacity:0!important;pointer-events:none!important}';
  (document.head || document.documentElement).appendChild(st);

  var NS = 'http://www.w3.org/2000/svg';
  var LIKE = 'M7 11v9H4v-9z M7 11l4-8c1.5 0 2.5 1 2.5 2.5V9H19a2 2 0 0 1 2 2.3l-1.2 7A2 2 0 0 1 17.8 20H7';
  var P = {
    like: LIKE, dislike: LIKE,
    comment: 'M4 5h16v11H9l-5 4z',
    share: 'M4 12v7a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-7 M12 16V4 M7 9l5-5 5 5',
    download: 'M12 4v12 M7 11l5 5 5-5 M5 20h14',
    save: 'M6 3h12a1 1 0 0 1 1 1v17l-7-4-7 4V4a1 1 0 0 1 1-1z'
  };
  var RE = { like: /^like\b/i, dislike: /^dislike\b/i, comment: /comment/i, share: /^share\b/i };
  var RE_ALL = /^(like|dislike|share|remix)\b|comment/i;

  function svg(n) {
    var el = document.createElementNS(NS, 'svg');
    el.setAttribute('viewBox', '0 0 24 24');
    var pa = document.createElementNS(NS, 'path');
    pa.setAttribute('d', P[n]);
    el.appendChild(pa);
    return el;
  }
  function sid() {
    var m = location.pathname.match(/^\/shorts\/([^\/?#]+)/);
    return m ? m[1] : '';
  }
  function trim0(s) { return s.slice(-2) === '.0' ? s.slice(0, -2) : s; }
  function fmt(n) {
    n = +n;
    if (!isFinite(n)) return '';
    if (n >= 1e9) return trim0((n / 1e9).toFixed(1)) + 'B';
    if (n >= 1e6) return trim0((n / 1e6).toFixed(n >= 1e7 ? 0 : 1)) + 'M';
    if (n >= 1e3) return trim0((n / 1e3).toFixed(n >= 1e4 ? 0 : 1)) + 'K';
    return String(n);
  }
  function info() {
    var t = '', a = '';
    try {
      var m = navigator.mediaSession && navigator.mediaSession.metadata;
      if (m) { t = m.title || ''; a = m.artist || ''; }
    } catch (e) {}
    if (!t) t = (document.title || '').split(' - YouTube')[0];
    return [t, a];
  }
  function chan() {
    var c = document.querySelector('a[href^="/@"]');
    return c ? (c.textContent || '').trim() : '';
  }
  function nat(re) {
    var bs = document.querySelectorAll('button[aria-label]');
    for (var i = 0; i < bs.length; i++) {
      if (bs[i].closest('.yv-sh')) continue;
      if (re.test(bs[i].getAttribute('aria-label') || '')) return bs[i];
    }
    return null;
  }
  function nativeCount(b) {
    if (!b) return '';
    var t = ((b.innerText || '') + ' ' + ((b.parentElement && b.parentElement.innerText) || '')).replace(/\s+/g, ' ');
    var m = t.match(/\d[\d.,]*\s?[KMB]?/);
    return m ? m[0].trim() : '';
  }

  function mk(act, label, cls) {
    var b = document.createElement('button');
    b.setAttribute('data-a', act);
    if (cls) b.className = cls;
    var c = document.createElement('div');
    c.className = 'c';
    c.appendChild(svg(act));
    b.appendChild(c);
    var sp = document.createElement('span');
    sp.textContent = label;
    b.appendChild(sp);
    return b;
  }
  function build() {
    var bar = document.createElement('div');
    bar.className = 'yv-sh';
    bar.appendChild(mk('like', 'Like'));
    bar.appendChild(mk('dislike', 'Dislike', 'd'));
    bar.appendChild(mk('comment', 'Comments'));
    bar.appendChild(mk('share', 'Share'));
    bar.appendChild(mk('download', 'Download'));
    bar.appendChild(mk('save', 'Save'));
    bar.addEventListener('click', function (e) {
      var b = e.target.closest('button');
      if (!b) return;
      var id = sid();
      if (!id) return;
      var a = b.getAttribute('data-a');
      var inf = info();
      if (a === 'like' || a === 'dislike' || a === 'comment') {
        var n = nat(RE[a]);
        if (n) n.click();
        setTimeout(sync, 400);
      } else if (a === 'share') {
        YV.share('https://m.youtube.com/shorts/' + id, inf[0]);
      } else if (a === 'download') {
        var vd = '';
        try { vd = (window.ytcfg && ytcfg.get && ytcfg.get('VISITOR_DATA')) || ''; } catch (x) {}
        YV.download(id, inf[0], vd);
      } else {
        var on = YV.toggleSaveShort(id, inf[0], inf[1] || chan());
        sync();
        YV.toast(on ? 'Saved to your library' : 'Removed from saved');
      }
    });
    return bar;
  }
  function setLabel(bar, a, txt) {
    var el = bar.querySelector('[data-a="' + a + '"] span');
    if (el && txt) el.textContent = txt;
  }
  function sync() {
    var bar = document.querySelector('.yv-sh');
    if (!bar) return;
    var l = nat(RE.like), d = nat(RE.dislike), c = nat(RE.comment);
    bar.querySelector('[data-a="like"]').classList.toggle('on', !!l && l.getAttribute('aria-pressed') === 'true');
    bar.querySelector('[data-a="dislike"]').classList.toggle('on', !!d && d.getAttribute('aria-pressed') === 'true');
    if (!bar.getAttribute('data-votes')) setLabel(bar, 'like', nativeCount(l));
    setLabel(bar, 'comment', nativeCount(c));
    var sv = bar.querySelector('[data-a="save"]');
    var saved = false;
    try { saved = YV.isSaved(sid()); } catch (e) {}
    sv.classList.toggle('on', saved);
    sv.querySelector('span').textContent = saved ? 'Saved' : 'Save';
  }

  // like / dislike counts
  var prevVotes = window.__yvVotes;
  window.__yvVotes = function (vid, j) {
    if (prevVotes) { try { prevVotes(vid, j); } catch (e) {} }
    var bar = document.querySelector('.yv-sh');
    if (!bar || vid !== sid() || !j) return;
    if (j.likes != null) { bar.setAttribute('data-votes', '1'); setLabel(bar, 'like', fmt(j.likes)); }
    if (j.dislikes != null) setLabel(bar, 'dislike', fmt(j.dislikes));
  };

  // hide the site's own button column (the whole column, so no stray labels stay behind)
  function hideNative() {
    var seed = nat(RE.like) || nat(RE.share);
    if (!seed || seed.closest('.yv-shh')) return;
    var el = seed;
    for (var k = 0; k < 8 && el && el !== document.body; k++) {
      var cnt = 0, bs = el.querySelectorAll('button[aria-label]');
      for (var i = 0; i < bs.length; i++) if (RE_ALL.test(bs[i].getAttribute('aria-label') || '')) cnt++;
      var tall = el.getBoundingClientRect().height > window.innerHeight * 0.8;
      if (el.querySelector('a[href^="/@"], ytm-subscribe-button-renderer') || tall) break;
      if (cnt >= 3) { el.classList.add('yv-shh'); return; }
      el = el.parentElement;
    }
    var all = document.querySelectorAll('button[aria-label]');
    for (var j = 0; j < all.length; j++) {
      var b = all[j];
      if (b.closest('.yv-sh') || !RE_ALL.test(b.getAttribute('aria-label') || '')) continue;
      if (b.closest('[role="dialog"], ytm-bottom-sheet-renderer, ytm-comment-thread-renderer')) continue;
      var w = b.parentElement && b.parentElement.children.length === 1 ? b.parentElement : b;
      w.classList.add('yv-shh');
    }
  }

  // the music / channel tile under the buttons
  function hideTile() {
    var imgs = document.querySelectorAll('img');
    for (var i = 0; i < imgs.length; i++) {
      var im = imgs[i];
      if (im.__yvT || im.closest('.yv-sh, [role="dialog"], ytm-bottom-sheet-renderer, ytm-engagement-panel-section-list-renderer')) continue;
      var r = im.getBoundingClientRect();
      if (r.width > 20 && r.width < 130 && r.left > window.innerWidth * 0.65 && r.top > window.innerHeight * 0.55 && r.top < window.innerHeight) {
        im.__yvT = 1;
        var el = im.closest('button, a') || im.parentElement;
        if (el) el.classList.add('yv-shh');
      }
    }
  }

  // our buttons must not sit on top of the comments / any panel
  function panelOpen() {
    var ps = document.querySelectorAll('ytm-engagement-panel, ytm-engagement-panel-section-list-renderer, ytm-bottom-sheet-renderer, [role="dialog"]');
    for (var i = 0; i < ps.length; i++) if (ps[i].offsetHeight > 120) return true;
    return false;
  }
  setInterval(function () {
    try {
      var b = document.querySelector('.yv-sh');
      if (b) b.style.display = panelOpen() ? 'none' : 'flex';
    } catch (e) {}
  }, 250);

  var last = '';
  setInterval(function () {
    try {
      var id = sid();
      var bar = document.querySelector('.yv-sh');
      if (!id) { if (bar) bar.remove(); last = ''; return; }
      if (!bar) { document.body.appendChild(build()); bar = document.querySelector('.yv-sh'); last = ''; }
      if (id !== last) {
        last = id;
        bar.removeAttribute('data-votes');
        ['like', 'dislike'].forEach(function (a) { setLabel(bar, a, a === 'like' ? 'Like' : 'Dislike'); });
        try { YV.votes(id); } catch (e) {}
        // counts as watched once it has been on screen for a moment
        setTimeout(function () {
          try {
            if (sid() !== id) return;
            var inf = info();
            YV.histShort(id, inf[0], inf[1] || chan());
          } catch (e) {}
        }, 2000);
      }
      hideNative();
      hideTile();
      sync();
    } catch (e) {}
  }, 700);
})();

// ---------- signed-in Google account (shown in the side drawer) ----------
(function () {
  if (window.__yvAcct) return;
  window.__yvAcct = true;
  function findKey(o, k, d) {
    if (!o || typeof o !== 'object' || d > 14) return null;
    if (o[k]) return o[k];
    for (var key in o) {
      var r = findKey(o[key], k, d + 1);
      if (r) return r;
    }
    return null;
  }
  function txt(x) {
    if (!x) return '';
    if (typeof x === 'string') return x;
    if (x.simpleText) return x.simpleText;
    if (x.runs && x.runs.length) return x.runs.map(function (r) { return r.text; }).join('');
    return '';
  }
  function sapHash() {
    var m = /(?:^|;\s*)(?:__Secure-3PAPISID|SAPISID)=([^;]+)/.exec(document.cookie);
    if (!m || !window.crypto || !crypto.subtle) return Promise.resolve(null);
    var ts = Math.floor(Date.now() / 1000);
    var data = new TextEncoder().encode(ts + ' ' + m[1] + ' ' + location.origin);
    return crypto.subtle.digest('SHA-1', data).then(function (buf) {
      var hex = Array.prototype.map.call(new Uint8Array(buf), function (b) { return ('0' + b.toString(16)).slice(-2); }).join('');
      return 'SAPISIDHASH ' + ts + '_' + hex;
    });
  }
  function retrySoon() { last = Date.now() - 19 * 60 * 1000; }
  function sync() {
    try {
      if (!window.ytcfg || !ytcfg.get) return;
      var li = ytcfg.get('LOGGED_IN');
      if (li === false) { YV.account('', '', ''); return; }
      var key = ytcfg.get('INNERTUBE_API_KEY');
      var ctx = ytcfg.get('INNERTUBE_CONTEXT');
      if (!key || !ctx) { retrySoon(); return; }
      sapHash().then(function (auth) {
        var h = { 'content-type': 'application/json', 'x-goog-authuser': '0', 'x-origin': location.origin };
        if (auth) h['authorization'] = auth;
        var cn = ytcfg.get('INNERTUBE_CONTEXT_CLIENT_NAME'), cv = ytcfg.get('INNERTUBE_CONTEXT_CLIENT_VERSION');
        if (cn) h['x-youtube-client-name'] = String(cn);
        if (cv) h['x-youtube-client-version'] = String(cv);
        return fetch('/youtubei/v1/account/account_menu?key=' + key, {
          method: 'POST',
          credentials: 'include',
          headers: h,
          body: JSON.stringify({ context: ctx })
        });
      }).then(function (r) { return r.json(); }).then(function (j) {
        var h = findKey(j, 'activeAccountHeaderRenderer', 0);
        if (!h) { retrySoon(); return; }
        var ph = h.accountPhoto && h.accountPhoto.thumbnails;
        var url = ph && ph.length ? ph[ph.length - 1].url : '';
        YV.account(txt(h.accountName), txt(h.email), url || '');
      }).catch(function () { retrySoon(); });
    } catch (e) {}
  }
  var last = 0;
  function maybe() {
    var now = Date.now();
    if (now - last < 20 * 60 * 1000) return;
    if (!window.ytcfg || !ytcfg.get || !ytcfg.get('INNERTUBE_API_KEY')) return;
    last = now;
    sync();
  }
  setInterval(maybe, 2500);
})();

// ---------- ads ----------
(function () {
  if (window.__yvibeAds) return;
  window.__yvibeAds = true;

  // strip ad data from the player/feed JSON before the page uses it
  function strip(o) {
    try {
      if (!o || typeof o !== 'object') return o;
      if (o.adPlacements) o.adPlacements = [];
      if (o.playerAds) o.playerAds = [];
      if (o.adSlots) o.adSlots = [];
      if (o.playerResponse) strip(o.playerResponse);
      if (o.response) strip(o.response);
    } catch (e) {}
    return o;
  }
  var origParse = JSON.parse;
  JSON.parse = function () { return strip(origParse.apply(this, arguments)); };
  if (window.Response && Response.prototype.json) {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      return origJson.apply(this, arguments).then(strip);
    };
  }

  // skip video ads that still get through
  var muteSaved = null;
  function tick() {
    var player = document.querySelector('.html5-video-player');
    var v = document.querySelector('video');
    var adOn = player && player.classList.contains('ad-showing');
    if (adOn && v) {
      if (muteSaved === null) muteSaved = v.muted;
      v.muted = true;
      if (isFinite(v.duration) && v.duration > 0) v.currentTime = v.duration;
      v.playbackRate = 16;
    } else if (v && muteSaved !== null) {
      v.muted = false;
      v.playbackRate = 1;
      muteSaved = null;
    }
    // always start with sound on (watch + shorts pages only, once per video)
    var pp = location.pathname;
    if (v && !adOn && (pp.indexOf('/watch') === 0 || pp.indexOf('/shorts') === 0)) {
      if (!v.__yvHook) {
        v.__yvHook = true;
        v.addEventListener('loadstart', function () { v.__yvUn = false; });
      }
      if (!v.paused && !v.__yvUn) {
        v.__yvUn = true;
        if (v.muted) {
          v.muted = false;
          try { var mp = document.getElementById('movie_player'); if (mp && mp.unMute) mp.unMute(); } catch (e) {}
        }
        if (v.volume < 0.05) v.volume = 1;
      }
    }
    var btns = document.querySelectorAll(
      '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, ' +
      '.ytp-ad-skip-button-container button, .ytp-ad-overlay-close-button'
    );
    for (var i = 0; i < btns.length; i++) btns[i].click();
  }
  setInterval(tick, 300);
})();

// ---------- feed item three-dot menu: replaced by our own sheet ----------
(function () {
  if (window.__yvItemMenu) return;
  window.__yvItemMenu = true;
  var CONT = 'ytm-video-with-context-renderer,ytm-compact-video-renderer,ytm-rich-item-renderer,' +
    'yt-lockup-view-model,ytm-shorts-lockup-view-model,ytm-reel-item-renderer,ytm-playlist-video-renderer,' +
    'ytm-media-item,ytm-compact-radio-renderer';
  function menuBtn(t) {
    for (var e = t, n = 0; e && e !== document.body && n < 6; e = e.parentElement, n++) {
      if (e.tagName === 'BUTTON' || e.getAttribute && e.getAttribute('role') === 'button' || (e.tagName || '').indexOf('-') > 0) {
        var a = ((e.getAttribute && e.getAttribute('aria-label')) || '').toLowerCase();
        var c = ((e.className && e.className.baseVal === undefined ? e.className : '') + '').toLowerCase();
        if (/action menu|more options|more actions|^more$/.test(a) || /media-item-menu|menu-button|__menu/.test(c)) return e;
      }
    }
    return null;
  }
  function idOf(h) {
    var m = /[?&]v=([\w-]{6,})/.exec(h) || /\/shorts\/([\w-]{6,})/.exec(h);
    return m ? m[1] : null;
  }
  function find(btn) {
    var node = btn;
    for (var n = 0; node && node !== document.body && n < 10; node = node.parentElement, n++) {
      var as = node.querySelectorAll ? node.querySelectorAll('a[href*="/watch?v="],a[href*="/shorts/"]') : [];
      var ids = {}, cnt = 0, first = null, short = false;
      for (var i = 0; i < as.length; i++) {
        var id = idOf(as[i].getAttribute('href') || '');
        if (id && !ids[id]) { ids[id] = 1; cnt++; if (!first) { first = id; short = (as[i].getAttribute('href') || '').indexOf('/shorts/') >= 0; } }
      }
      if (cnt > 1) return { multi: node };
      if (cnt === 1) return { id: first, short: short, box: node };
    }
    return null;
  }
  function txt(box, sels) {
    for (var i = 0; i < sels.length; i++) {
      var e = box.querySelector(sels[i]);
      var t = e && (e.getAttribute('title') || e.textContent || '').replace(/\s+/g, ' ').trim();
      if (t) return t;
    }
    return '';
  }
  document.addEventListener('click', function (ev) {
    try {
      if (!window.YV || !YV.itemMenu) return;
      var btn = menuBtn(ev.target);
      if (!btn) return;
      var r = find(btn);
      if (!r) return;
      if (r.multi) {
        var lm = /[?&]list=([\w-]+)/.exec(location.search);
        if (!lm || location.pathname.indexOf('/watch') !== 0 || !YV.playlistMenu) return;
        var items = [], seen = {};
        var pa = r.multi.querySelectorAll('a[href*="/watch?v="]');
        for (var k = 0; k < pa.length && items.length < 200; k++) {
          var pid = idOf(pa[k].getAttribute('href') || '');
          if (!pid || seen[pid]) continue;
          seen[pid] = 1;
          var pit = pa[k].closest('ytm-compact-video-renderer,ytm-playlist-panel-video-renderer,ytm-video-with-context-renderer,yt-lockup-view-model,li') || pa[k];
          var ptl = txt(pit, ['h3', '.media-item-headline', '[class*="title"]', '[class*="headline"]']) || pa[k].getAttribute('aria-label') || '';
          items.push([pid, ptl, txt(pit, ['.subhead-text', '[class*="byline"]'])]);
        }
        var ptitle = '';
        for (var q = btn.parentElement, d = 0; q && d < 6 && !ptitle; q = q.parentElement, d++) {
          ptitle = txt(q, ['h2', 'h3', '[class*="title"]']);
        }
        ev.preventDefault();
        ev.stopPropagation();
        ev.stopImmediatePropagation();
        YV.playlistMenu(lm[1], ptitle, location.href, JSON.stringify(items));
        return;
      }
      var title = txt(r.box, ['h3', '.media-item-headline', '.yt-lockup-metadata-view-model-wiz__title', '[class*="headline"]', 'a[title]']);
      if (!title) { var a = r.box.querySelector('a[aria-label]'); title = a ? a.getAttribute('aria-label') : ''; }
      var chan = txt(r.box, ['.subhead-text', '.media-item-byline', '.yt-content-metadata-view-model-wiz__metadata-text', 'ytm-badge-and-byline-renderer', '[class*="byline"]']);
      ev.preventDefault();
      ev.stopPropagation();
      ev.stopImmediatePropagation();
      YV.itemMenu(r.id, title, chan, r.short);
    } catch (e) {}
  }, true);
})();

// ---------- comments: remove the big empty gaps (works from the like button, whatever the tags are called) ----------
(function () {
  if (window.__yvCmt) return;
  window.__yvCmt = true;
  var LIKE = /^like\b.*comment|like this comment/i;
  function zero(e) {
    var st = e.style;
    st.setProperty('margin-top', '0', 'important');
    st.setProperty('margin-bottom', '0', 'important');
    st.setProperty('padding-top', '0', 'important');
    st.setProperty('padding-bottom', '0', 'important');
    st.setProperty('min-height', '0', 'important');
  }
  function fix() {
    try {
      if (location.pathname.indexOf('/watch') !== 0) return;
      var bs = document.querySelectorAll('button[aria-label]');
      for (var i = 0; i < bs.length; i++) {
        var b = bs[i];
        if (b.__yvC || !LIKE.test(b.getAttribute('aria-label') || '')) continue;
        b.__yvC = true;
        var e = b.parentElement, last = null;
        for (var n = 0; e && e !== document.body && n < 8; e = e.parentElement, n++) {
          var cnt = e.querySelectorAll('button[aria-label]').length;
          var likes = 0, all = e.querySelectorAll('button[aria-label]');
          for (var k = 0; k < all.length; k++) if (LIKE.test(all[k].getAttribute('aria-label') || '')) likes++;
          if (likes !== 1) break;
          // leave the comment text alone: stop once this level also holds the author line
          if (e.querySelector('a[href*="/@"], a[href*="/channel/"], h3')) { last = e; break; }
          zero(e);
          last = e;
        }
        if (last) {
          last.style.setProperty('padding-bottom', '10px', 'important');
          last.style.setProperty('margin-bottom', '0', 'important');
        }
      }
    } catch (x) {}
  }
  setInterval(fix, 700);
})();
"""
    }
}
