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

    companion object {
        @Volatile var keepAlive = false
    }
}
