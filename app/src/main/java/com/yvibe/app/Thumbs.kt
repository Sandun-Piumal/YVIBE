package com.yvibe.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps a small copy (about 10-20 KB each) of the thumbnail of every video in Saved, Liked, Later,
 * History, Downloads and playlists, so those pages still show pictures without internet.
 * Files live in the app's private storage and are removed again when the video leaves every list.
 */
object Thumbs {
    private val KINDS = listOf("saved", "liked", "disliked", "later", "history", "downloads")
    private val ID = Regex("^[A-Za-z0-9_-]{6,20}$")
    private val running = AtomicBoolean(false)
    private val ui = Handler(Looper.getMainLooper())

    private fun dir(c: Context): File {
        val d = File(c.filesDir, "thumbs")
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** the saved picture as a stream, or null when we do not have it */
    fun stream(c: Context, id: String): InputStream? {
        if (!ID.matches(id)) return null
        val f = File(dir(c), "$id.jpg")
        return if (f.exists() && f.length() > 500) FileInputStream(f) else null
    }

    fun bytes(c: Context): Long {
        var n = 0L
        dir(c).listFiles()?.forEach { n += it.length() }
        return n
    }

    fun clear(c: Context) {
        dir(c).listFiles()?.forEach { it.delete() }
    }

    private fun wanted(c: Context): Set<String> {
        val out = LinkedHashSet<String>()
        for (k in KINDS) {
            val a = Lib.get(c, k)
            for (i in 0 until a.length()) a.optJSONObject(i)?.optString("id")?.let { if (ID.matches(it)) out.add(it) }
        }
        val pl = Lib.get(c, "playlists")
        for (i in 0 until pl.length()) {
            val items = pl.optJSONObject(i)?.optJSONArray("items") ?: continue
            for (m in 0 until items.length()) items.optJSONObject(m)?.optString("id")?.let { if (ID.matches(it)) out.add(it) }
        }
        return out
    }

    private fun download(c: Context, id: String): Boolean {
        return try {
            val con = URL("https://i.ytimg.com/vi/$id/mqdefault.jpg").openConnection() as HttpURLConnection
            con.connectTimeout = 8000
            con.readTimeout = 8000
            if (con.responseCode != 200) { con.disconnect(); return false }
            val bo = ByteArrayOutputStream()
            con.inputStream.use { it.copyTo(bo) }
            con.disconnect()
            val b = bo.toByteArray()
            if (b.size < 500 || b.size > 200_000) return false
            val tmp = File(dir(c), "$id.tmp")
            tmp.writeBytes(b)
            tmp.renameTo(File(dir(c), "$id.jpg"))
        } catch (e: Exception) { false }
    }

    /** fetches the missing pictures and deletes the ones nobody needs any more. Safe to call often. */
    fun sync(c: Context) {
        if (!running.compareAndSet(false, true)) return
        val app = c.applicationContext
        Thread {
            try {
                val want = wanted(app)
                // clean up
                dir(app).listFiles()?.forEach { f ->
                    val n = f.name
                    if (n.endsWith(".tmp")) f.delete()
                    else if (n.endsWith(".jpg") && !want.contains(n.removeSuffix(".jpg"))) f.delete()
                }
                var fetched = 0
                for (id in want) {
                    if (File(dir(app), "$id.jpg").exists()) continue
                    if (fetched >= 60) break          // a few at a time; the next call continues
                    if (!download(app, id)) {
                        // most likely no internet: stop, try again later
                        if (!hasNet(app)) break
                    } else fetched++
                }
            } catch (e: Exception) {
            } finally {
                running.set(false)
            }
        }.start()
    }

    private var pending = false

    /** called whenever a list changes: waits a moment so many changes make one sync */
    fun syncSoon(c: Context) {
        if (pending) return
        pending = true
        val app = c.applicationContext
        ui.postDelayed({ pending = false; sync(app) }, 1500)
    }

    private fun hasNet(c: Context): Boolean {
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val n = cm.activeNetwork ?: return false
            cm.getNetworkCapabilities(n)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } catch (e: Exception) { true }
    }
}
