package com.yvibe.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/** Saves a video's thumbnail, video or audio into the phone's gallery. */
object Downloader {

    class Fmt(
        val height: Int, val url: String, val mime: String, val size: Long,
        val hasAudio: Boolean, val audioOnly: Boolean, val bitrate: Int, val ua: String
    )

    private class Cl(val ua: String, val num: String, val ver: String, val json: () -> JSONObject, val embed: Boolean)

    private const val UA_VR =
        "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    private const val UA_IOS =
        "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
    private const val UA_TV =
        "Mozilla/5.0 (PlayStation; PlayStation 4/12.00) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.4 Safari/605.1.15"
    private const val CH = "yvibe_dl"
    private val ui = Handler(Looper.getMainLooper())

    private val clients = listOf(
        Cl(UA_VR, "28", "1.60.19", {
            JSONObject().put("clientName", "ANDROID_VR").put("clientVersion", "1.60.19")
                .put("deviceMake", "Oculus").put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32).put("osName", "Android").put("osVersion", "12L")
        }, false),
        Cl(UA_IOS, "5", "20.10.4", {
            JSONObject().put("clientName", "IOS").put("clientVersion", "20.10.4")
                .put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")
        }, false),
        Cl(UA_TV, "85", "2.0", {
            JSONObject().put("clientName", "TVHTML5_SIMPLY_EMBEDDED_PLAYER").put("clientVersion", "2.0")
        }, true)
    )

    // ---------- what can be downloaded ----------
    fun fetchFormats(id: String, visitorData: String, cookie: String): List<Fmt> {
        var lastErr = "not available"
        for (cl in clients) {
            try {
                val r = tryClient(cl, id, visitorData, cookie)
                if (r.isNotEmpty()) return r
                lastErr = "no direct streams"
            } catch (e: Exception) {
                lastErr = e.message ?: lastErr
            }
        }
        throw IOException(lastErr)
    }

    private fun tryClient(cl: Cl, id: String, visitorData: String, cookie: String): List<Fmt> {
        val client = cl.json().put("hl", "en").put("gl", "US")
        if (visitorData.isNotEmpty()) client.put("visitorData", visitorData)
        val ctx = JSONObject().put("client", client)
        if (cl.embed) ctx.put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
        val body = JSONObject()
            .put("videoId", id).put("contentCheckOk", true).put("racyCheckOk", true)
            .put("context", ctx)
        val c = URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", cl.ua)
        c.setRequestProperty("X-YouTube-Client-Name", cl.num)
        c.setRequestProperty("X-YouTube-Client-Version", cl.ver)
        c.setRequestProperty("Origin", "https://www.youtube.com")
        if (visitorData.isNotEmpty()) c.setRequestProperty("X-Goog-Visitor-Id", visitorData)
        if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
        c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
        val txt = stream.bufferedReader().readText()
        c.disconnect()
        val j = JSONObject(txt)
        val sd = j.optJSONObject("streamingData")
            ?: throw IOException(j.optJSONObject("playabilityStatus")?.optString("reason", "") ?: "Not available")
        val out = ArrayList<Fmt>()
        for (key in listOf("formats", "adaptiveFormats")) {
            val arr = sd.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val url = o.optString("url", "")
                if (url.isEmpty()) continue
                val mime = o.optString("mimeType", "")
                val audioOnly = mime.startsWith("audio/")
                val hasAudio = audioOnly || (key == "formats" && o.has("audioQuality"))
                out.add(
                    Fmt(
                        o.optInt("height", 0), url, mime,
                        o.optString("contentLength", "0").toLongOrNull() ?: 0L,
                        hasAudio, audioOnly, o.optInt("bitrate", 0), cl.ua
                    )
                )
            }
        }
        return out
    }

    // ---------- public actions ----------
    /** Saves a picture from a web address (used for community posts). */
    fun imageUrl(ctx: Context, url: String, fallback: String, title: String) {
        Thread {
            val f = File(ctx.cacheDir, "yv_post.jpg")
            try {
                toast(ctx, "Saving picture...")
                val ok = get(url, f) || get(fallback, f)
                if (!ok) throw IOException("picture not found")
                val where = publish(ctx, f, safe(title) + ".jpg", "image/jpeg", 1)
                toast(ctx, "Picture saved: " + where)
            } catch (e: Exception) {
                toast(ctx, "Picture failed: " + e.message)
            } finally {
                f.delete()
            }
        }.start()
    }

    fun thumb(ctx: Context, id: String, title: String) {
        Thread {
            val f = File(ctx.cacheDir, "yv_thumb.jpg")
            try {
                toast(ctx, "Saving thumbnail...")
                val ok = get("https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg", f) ||
                    get("https://i.ytimg.com/vi/" + id + "/hqdefault.jpg", f)
                if (!ok) throw IOException("thumbnail not found")
                val where = publish(ctx, f, safe(title) + ".jpg", "image/jpeg", 1)
                toast(ctx, "Thumbnail saved: " + where)
            } catch (e: Exception) {
                toast(ctx, "Thumbnail failed: " + e.message)
            } finally {
                f.delete()
            }
        }.start()
    }

    fun video(ctx: Context, id: String, title: String, label: String, v: Fmt, a: Fmt?) {
        Thread {
            val nid = id.hashCode()
            val dir = File(ctx.cacheDir, "yvdl_" + id)
            dir.mkdirs()
            try {
                toast(ctx, "Download started - see the notification")
                val needAudio = !v.hasAudio && a != null
                val total = v.size + (if (needAudio) a!!.size else 0L)
                var done = 0L
                var lastPct = -2
                val prog: (Long) -> Unit = { n ->
                    done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else -1
                    if (pct != lastPct) {
                        lastPct = pct
                        notify(ctx, nid, title, label + " - downloading", pct, false)
                    }
                }
                notify(ctx, nid, title, label + " - starting", 0, false)
                val out: File
                if (!needAudio) {
                    out = File(dir, "v.mp4")
                    fetchTo(v.url, v.size, out, v.ua, prog)
                } else {
                    val vf = File(dir, "v.mp4")
                    val af = File(dir, "a.m4a")
                    fetchTo(v.url, v.size, vf, v.ua, prog)
                    fetchTo(a!!.url, a.size, af, a.ua, prog)
                    notify(ctx, nid, title, "Joining video and audio...", -1, false)
                    out = File(dir, "o.mp4")
                    mux(vf, af, out)
                }
                val where = publish(ctx, out, safe(title) + " " + label + ".mp4", "video/mp4", 0)
                notify(ctx, nid, title, "Saved: " + where, 100, true)
                toast(ctx, "Saved: " + where)
            } catch (e: Exception) {
                notify(ctx, nid, title, "Failed: " + e.message, 0, true)
                toast(ctx, "Download failed: " + e.message)
            } finally {
                dir.deleteRecursively()
            }
        }.start()
    }

    fun audio(ctx: Context, id: String, title: String, a: Fmt) {
        Thread {
            val nid = id.hashCode() + 1
            val dir = File(ctx.cacheDir, "yvdl_" + id + "_a")
            dir.mkdirs()
            try {
                toast(ctx, "Download started - see the notification")
                var done = 0L
                var lastPct = -2
                val f = File(dir, "a.m4a")
                fetchTo(a.url, a.size, f, a.ua) { n ->
                    done += n
                    val pct = if (a.size > 0) (done * 100 / a.size).toInt() else -1
                    if (pct != lastPct) {
                        lastPct = pct
                        notify(ctx, nid, title, "Audio - downloading", pct, false)
                    }
                }
                val where = publish(ctx, f, safe(title) + ".m4a", "audio/mp4", 2)
                notify(ctx, nid, title, "Saved: " + where, 100, true)
                toast(ctx, "Saved: " + where)
            } catch (e: Exception) {
                notify(ctx, nid, title, "Failed: " + e.message, 0, true)
                toast(ctx, "Download failed: " + e.message)
            } finally {
                dir.deleteRecursively()
            }
        }.start()
    }

    // ---------- helpers ----------
    private fun toast(ctx: Context, m: String) {
        ui.post { Toast.makeText(ctx, m, Toast.LENGTH_LONG).show() }
    }

    fun notify(ctx: Context, nid: Int, title: String, text: String, pct: Int, done: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val b = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(!done)
        if (!done) b.setProgress(100, if (pct < 0) 0 else pct, pct < 0)
        nm.notify(nid, b.build())
    }

    fun safe(t: String): String {
        val s = t.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (s.isEmpty()) "YVIBE" else s.take(80)
    }

    private fun get(url: String, out: File): Boolean {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 20000
        return try {
            if (c.responseCode != 200) false
            else {
                c.inputStream.use { ins -> out.outputStream().use { ins.copyTo(it) } }
                true
            }
        } finally {
            c.disconnect()
        }
    }

    /** Downloads in 9 MB pieces, the way the YouTube apps do. */
    private fun open(url: String, ua: String, pos: Long, end: Long, mode: Int): HttpURLConnection {
        val u = if (mode == 1) url + (if (url.contains("?")) "&" else "?") + "range=" + pos + "-" + end else url
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", ua)
        c.setRequestProperty("Accept-Encoding", "identity")
        c.setRequestProperty("Origin", "https://www.youtube.com")
        c.setRequestProperty("Referer", "https://www.youtube.com/")
        if (mode == 0) c.setRequestProperty("Range", "bytes=" + pos + "-" + end)
        return c
    }

    /** Downloads in 9 MB pieces. If the server refuses one way it tries the other two ways. */
    private fun fetchTo(url: String, size: Long, out: File, ua: String, onBytes: (Long) -> Unit) {
        val chunk = 9_437_184L
        out.outputStream().use { os ->
            var pos = 0L
            var mode = 0
            val buf = ByteArray(64 * 1024)
            while (size <= 0L || pos < size) {
                val end = if (size > 0) minOf(pos + chunk - 1, size - 1) else pos + chunk - 1
                var c = open(url, ua, pos, end, mode)
                var code = c.responseCode
                while (code !in 200..299 && pos == 0L && mode < 2) {
                    c.disconnect()
                    mode++
                    c = open(url, ua, pos, end, mode)
                    code = c.responseCode
                }
                if (code !in 200..299) {
                    c.disconnect()
                    throw IOException("server said " + code)
                }
                var got = 0L
                c.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        os.write(buf, 0, n)
                        got += n
                        onBytes(n.toLong())
                    }
                }
                c.disconnect()
                pos += got
                if (got <= 0L) break
                if (mode == 2) break
                if (size <= 0L && got < chunk) break
            }
        }
    }

    fun mux(video: File, audio: File, out: File) {
        val vx = MediaExtractor()
        val ax = MediaExtractor()
        vx.setDataSource(video.path)
        ax.setDataSource(audio.path)
        val vi = track(vx, "video/")
        val ai = track(ax, "audio/")
        if (vi < 0 || ai < 0) throw IOException("cannot join streams")
        vx.selectTrack(vi)
        ax.selectTrack(ai)
        val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val vt = m.addTrack(vx.getTrackFormat(vi))
        val at = m.addTrack(ax.getTrackFormat(ai))
        m.start()
        copy(vx, m, vt)
        copy(ax, m, at)
        m.stop()
        m.release()
        vx.release()
        ax.release()
    }

    private fun track(x: MediaExtractor, prefix: String): Int {
        for (i in 0 until x.trackCount) {
            val mime = x.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(prefix)) return i
        }
        return -1
    }

    private fun copy(x: MediaExtractor, m: MediaMuxer, t: Int) {
        val buf = ByteBuffer.allocate(2 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buf.clear()
            val n = x.readSampleData(buf, 0)
            if (n < 0) break
            info.set(0, n, x.sampleTime, x.sampleFlags)
            m.writeSampleData(t, buf, info)
            x.advance()
        }
    }

    /** kind: 0 = video, 1 = image, 2 = audio. Returns a short place name. */
    fun publish(ctx: Context, f: File, name: String, mime: String, kind: Int): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val coll = when (kind) {
                0 -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                1 -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val rel = when (kind) { 0 -> "Movies/YVIBE"; 1 -> "Pictures/YVIBE"; else -> "Music/YVIBE" }
            val v = ContentValues()
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            v.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val uri = ctx.contentResolver.insert(coll, v) ?: throw IOException("cannot create file")
            ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            val done = ContentValues()
            done.put(MediaStore.MediaColumns.IS_PENDING, 0)
            ctx.contentResolver.update(uri, done, null, null)
            try {
                Lib.add(ctx, "downloads", uri.toString(), name.substringBeforeLast('.'),
                    when (kind) { 0 -> "video"; 1 -> "image"; else -> "audio" })
            } catch (e: Exception) {
            }
            return rel
        }
        val dir = File(ctx.getExternalFilesDir(null), "YVIBE")
        dir.mkdirs()
        f.copyTo(File(dir, name), true)
        return dir.path
    }
}
