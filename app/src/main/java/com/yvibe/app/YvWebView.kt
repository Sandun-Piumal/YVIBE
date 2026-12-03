package com.yvibe.app

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.webkit.WebView

/**
 * A WebView that is never told it became invisible while a video is playing.
 * Without this Chromium hides the page when the app goes to the background and the video stops.
 */
class YvWebView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    override fun onWindowVisibilityChanged(visibility: Int) {
        val hiding = visibility == View.GONE || visibility == View.INVISIBLE
        if (hiding && (PlaybackService.instance != null || keepAlive)) return   // keep playing in the background
        super.onWindowVisibilityChanged(visibility)
    }

    // the site follows the Google account's language; the app's buttons are matched by their English names
    override fun loadUrl(url: String) { super.loadUrl(withHl(url)) }
    override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) { super.loadUrl(withHl(url), additionalHttpHeaders) }

    companion object {
        @Volatile var keepAlive = false

        fun withHl(u: String): String {
            if (!(u.startsWith("https://m.youtube.com") || u.startsWith("https://www.youtube.com") || u.startsWith("https://youtube.com"))) return u
            if (u.contains("hl=")) return u
            val hash = u.indexOf('#')
            val base = if (hash >= 0) u.substring(0, hash) else u
            val frag = if (hash >= 0) u.substring(hash) else ""
            return base + (if (base.contains("?")) "&" else "?") + "hl=en" + frag
        }
    }
}
