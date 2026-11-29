package com.yvibe.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebMessagePortCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Video / audio download.
 * A hidden YouTube page is opened in the background. The script yvdl.js (adapted from YTPro, MIT)
 * runs in it, passes YouTube's bot check and streams the file to the app.
 */
class Dl(private val act: Activity, private val inset: Int) {

    private var web: WebView? = null
    private var sheet: Sheet? = null
    private val ctx = act.applicationContext
    private val io = Executors.newFixedThreadPool(3)
    private val dir = File(ctx.cacheDir, "yvstream")
    private val handler = Handler(Looper.getMainLooper())
    private var videoId = ""
    private var title = ""
    private var injected = false
    private var done = false
    private val timeout = Runnable { fail("Timed out - please try again") }

    private fun toast(m: String) {
        handler.post { Toast.makeText(ctx, m, Toast.LENGTH_LONG).show() }
    }

    private fun mb(b: Long): String = if (b <= 0) "" else (b / 1048576L).coerceAtLeast(1L).toString() + " MB"

    // ---------- start ----------
    @SuppressLint("SetJavaScriptEnabled")
    fun start(id: String, t: String) {
        destroy()
        videoId = id
        title = t
        injected = false
        done = false
        dir.deleteRecursively()
        dir.mkdirs()

        val sh = Sheet(act, t, inset)
        sheet = sh
        sh.setLoading("Preparing download... the first time this can take up to a minute")
        sh.show()

        val w = YvWebView(act)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.databaseEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = true
        w.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.addJavascriptInterface(Bridge(), "Android")
        w.webViewClient = Client()
        w.alpha = 0f
        (act.window.decorView as ViewGroup).addView(w, FrameLayout.LayoutParams(2, 2))
        YvWebView.keepAlive = true
        web = w
        handler.postDelayed(timeout, 120000)
        w.loadUrl("https://m.youtube.com/watch?v=" + Uri.encode(id))
    }

    fun destroy() {
        handler.removeCallbacks(timeout)
        val w = web ?: return
        web = null
        YvWebView.keepAlive = false
        try {
            (w.parent as? ViewGroup)?.removeView(w)
            w.stopLoading()
            w.destroy()
        } catch (e: Exception) {
        }
    }

    private fun fail(msg: String) {
        if (done) return
        done = true
        handler.removeCallbacks(timeout)
        handler.post {
            sheet?.setRows(
                listOf(
                    Sheet.Row(0, "IMAGE", "", null),
                    Sheet.Row(R.drawable.ic_dl_image, "Thumbnail", "Best quality JPG") {
                        Downloader.thumb(ctx, videoId, title)
                    },
                    Sheet.Row(0, "VIDEO / AUDIO", "", null),
                    Sheet.Row(R.drawable.ic_dl_video, "Could not prepare the download", msg, null)
                )
            )
            Downloader.notify(ctx, videoId.hashCode(), title, "Failed: " + msg, 0, true)
            destroy()
        }
    }

    // ---------- the hidden page ----------
    private inner class Client : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            view.evaluateJavascript(TT_POLICY, null)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (injected || !url.contains("/watch")) return
            injected = true
            view.evaluateJavascript(TT_POLICY, null)
            view.evaluateJavascript(
                "(function(){var s=document.createElement('script');s.type='module';" +
                    "s.src='https://m.youtube.com/yv_cdn/yvdl.js';document.body.appendChild(s);})();", null
            )
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()

            // our own script
            if (url == "https://m.youtube.com/yv_cdn/yvdl.js") {
                return try {
                    WebResourceResponse(
                        "application/javascript", "utf-8", 200, "OK",
                        mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-cache"),
                        act.assets.open("yvdl.js")
                    )
                } catch (e: Exception) {
                    null
                }
            }

            // sign-in pages are left alone
            if (url.contains("accounts.google.com") || url.contains("/signin") || url.contains("accounts.youtube.com")) {
                return null
            }

            // images and ads are not needed here - skip them so the page loads faster
            if (!request.isForMainFrame) {
                val h = request.url.host ?: ""
                if (h.endsWith("ytimg.com") || h.endsWith("ggpht.com") || h.contains("doubleclick") ||
                    h.contains("googleads") || h.contains("googlesyndication") || url.contains("/pagead/") ||
                    url.contains("/api/stats/ads") || url.contains("/ptracking")
                ) {
                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))
                }
            }

            // the YouTube page itself: removed the security-policy rules so the script can load its libraries
            if (request.isForMainFrame && (url.contains("m.youtube.com") || url.contains("www.youtube.com"))) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.requestMethod = request.method
                    for ((k, v) in request.requestHeaders) {
                        if (!k.equals("Accept-Encoding", true)) c.setRequestProperty(k, v)
                    }
                    val ck = CookieManager.getInstance().getCookie(url)
                    if (ck != null) c.setRequestProperty("Cookie", ck)
                    c.connect()
                    val headers = HashMap<String, String>()
                    for ((k, v) in c.headerFields) {
                        if (k == null) continue
                        val n = k.lowercase()
                        if (n == "content-security-policy" || n == "content-security-policy-report-only" ||
                            n == "content-length" || n == "transfer-encoding" || n == "content-encoding"
                        ) continue
                        headers[k] = v.joinToString(", ")
                    }
                    var html = c.inputStream.bufferedReader().readText()
                    html = html.replace(
                        Regex("<meta[^>]*http-equiv=[\"']?Content-Security-Policy[\"']?[^>]*>", RegexOption.IGNORE_CASE), ""
                    )
                    return WebResourceResponse(
                        "text/html", "utf-8", c.responseCode, "OK", headers,
                        ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                    )
                } catch (e: Exception) {
                    return null
                }
            }

            // Google's bot-check script, needs permission headers to be readable from the page
            if (url.startsWith("https://www.google.com/js/") || url.startsWith("https://www.google.com/recaptcha/")) {
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.setRequestProperty("User-Agent", request.requestHeaders["User-Agent"] ?: "")
                    c.setRequestProperty("Referer", "https://www.youtube.com/")
                    c.instanceFollowRedirects = true
                    c.connectTimeout = 10000
                    c.readTimeout = 10000
                    c.connect()
                    val mime = c.contentType ?: "application/javascript"
                    val headers = mapOf(
                        "Access-Control-Allow-Origin" to "*",
                        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
                        "Access-Control-Allow-Headers" to "*",
                        "Cross-Origin-Resource-Policy" to "cross-origin"
                    )
                    return WebResourceResponse(
                        mime.substringBefore(";"), "utf-8", c.responseCode, "OK", headers, c.inputStream
                    )
                } catch (e: Exception) {
                    return null
                }
            }
            return null
        }
    }

    // ---------- called by the script ----------
    private inner class Bridge {
        @JavascriptInterface
        fun showToast(m: String) { toast(m) }

        @JavascriptInterface
        fun isWebViewSupported(): Boolean =
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)

        @JavascriptInterface
        fun hasStoragePermission(): Boolean = true

        @JavascriptInterface
        fun getAllCookies(url: String): String = CookieManager.getInstance().getCookie(url) ?: ""

        @JavascriptInterface
        fun requestBinaryPort(fileName: String) {
            act.runOnUiThread { openStream(fileName) }
        }

        @JavascriptInterface
        fun onDownloadProgress(label: String, pct: Int, bytes: Long) {
            Downloader.notify(ctx, videoId.hashCode(), title, label + " - " + (bytes / 1048576L) + " MB", pct, false)
        }

        @JavascriptInterface
        fun dlStage(m: String) { handler.post { if (!done && sheet != null) sheet?.setLoading(m) } }

        @JavascriptInterface
        fun dlFormats(json: String) { handler.post { onFormats(json) } }

        @JavascriptInterface
        fun dlError(msg: String) { fail(msg) }

        @JavascriptInterface
        fun dlDone(fileName: String, t: String, kind: String) {
            io.execute { finishSingle(fileName, t, kind) }
        }

        @JavascriptInterface
        fun dlMux(video: String, audio: String, t: String, label: String) {
            io.execute { finishMux(video, audio, t) }
        }
    }

    // ---------- what the user can pick ----------
    private fun onFormats(json: String) {
        handler.removeCallbacks(timeout)
        val o = try { JSONObject(json) } catch (e: Exception) { fail("Bad answer from YouTube"); return }
        title = o.optString("title", title)
        val rows = ArrayList<Sheet.Row>()
        rows.add(Sheet.Row(0, "IMAGE", "", null))
        rows.add(Sheet.Row(R.drawable.ic_dl_image, "Thumbnail", "Best quality JPG") {
            Downloader.thumb(ctx, videoId, title)
            destroy()
        })
        val vids = o.optJSONArray("video")
        if (vids != null && vids.length() > 0) {
            rows.add(Sheet.Row(0, "VIDEO", "", null))
            for (i in 0 until vids.length()) {
                val v = vids.getJSONObject(i)
                val sel = JSONObject()
                    .put("videoItag", v.optInt("videoItag"))
                    .put("audioItag", v.optInt("audioItag"))
                    .put("langId", v.optString("langId"))
                    .put("track", "VIDEO_AND_AUDIO")
                rows.add(Sheet.Row(R.drawable.ic_dl_video, v.optString("label"), mb(v.optLong("size"))) { run(sel) })
            }
        }
        val a = o.optJSONObject("audio")
        if (a != null) {
            rows.add(Sheet.Row(0, "AUDIO", "", null))
            val sel = JSONObject()
                .put("videoItag", JSONObject.NULL)
                .put("audioItag", a.optInt("audioItag"))
                .put("langId", a.optString("langId"))
                .put("track", "AUDIO_ONLY")
            rows.add(Sheet.Row(R.drawable.ic_dl_audio, "Audio only (M4A)", mb(a.optLong("size"))) { run(sel) })
        }
        sheet?.setRows(rows)
    }

    private fun run(sel: JSONObject) {
        toast("Download started - keep the app open until it finishes")
        Downloader.notify(ctx, videoId.hashCode(), title, "Starting...", 0, false)
        handler.postDelayed(timeout, 20L * 60L * 1000L)
        web?.evaluateJavascript("window.yvdlStart(" + sel.toString() + ");", null)
    }

    // ---------- file transfer from the page ----------
    private fun openStream(fileName: String) {
        val w = web ?: return
        val ch = WebViewCompat.createWebMessageChannel(w)
        val local = ch[0]
        val js = ch[1]
        val os = FileOutputStream(File(dir, fileName))
        local.setWebMessageCallback(object : WebMessagePortCompat.WebMessageCallbackCompat() {
            override fun onMessage(port: WebMessagePortCompat, message: WebMessageCompat?) {
                if (message == null) return
                io.execute {
                    try {
                        if (message.type == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                            os.write(message.arrayBuffer)
                        } else if (message.type == WebMessageCompat.TYPE_STRING && message.data == "END") {
                            os.flush()
                            os.close()
                            port.close()
                        }
                    } catch (e: Exception) {
                    }
                }
            }
        })
        WebViewCompat.postWebMessage(w, WebMessageCompat("PORT_FOR:" + fileName, arrayOf(js)), Uri.EMPTY)
    }

    private fun finishSingle(fileName: String, t: String, kind: String) {
        val nid = videoId.hashCode()
        try {
            Thread.sleep(600)   // let the last chunk be written
            val f = File(dir, fileName)
            val audio = kind == "audio"
            val where = Downloader.publish(
                ctx, f, Downloader.safe(t) + (if (audio) ".m4a" else ".mp4"),
                if (audio) "audio/mp4" else "video/mp4", if (audio) 2 else 0
            )
            Downloader.notify(ctx, nid, t, "Saved: " + where, 100, true)
            toast("Saved: " + where)
        } catch (e: Exception) {
            Downloader.notify(ctx, nid, t, "Failed: " + e.message, 0, true)
            toast("Download failed: " + e.message)
        } finally {
            handler.post { done = true; handler.removeCallbacks(timeout); destroy() }
        }
    }

    private fun finishMux(video: String, audio: String, t: String) {
        val nid = videoId.hashCode()
        try {
            Thread.sleep(800)
            Downloader.notify(ctx, nid, t, "Joining video and audio...", -1, false)
            val out = File(dir, "out_" + System.currentTimeMillis() + ".mp4")
            Downloader.mux(File(dir, video), File(dir, audio), out)
            val where = Downloader.publish(ctx, out, Downloader.safe(t) + ".mp4", "video/mp4", 0)
            Downloader.notify(ctx, nid, t, "Saved: " + where, 100, true)
            toast("Saved: " + where)
        } catch (e: Exception) {
            Downloader.notify(ctx, nid, t, "Failed: " + e.message, 0, true)
            toast("Download failed: " + e.message)
        } finally {
            handler.post { done = true; handler.removeCallbacks(timeout); destroy() }
        }
    }

    companion object {
        const val TT_POLICY =
            "if (window.trustedTypes && window.trustedTypes.createPolicy && !window.trustedTypes.defaultPolicy) {" +
                "window.trustedTypes.createPolicy('default', {createHTML: function(s){return s;}, " +
                "createScriptURL: function(s){return s;}, createScript: function(s){return s;}});}"
    }
}
