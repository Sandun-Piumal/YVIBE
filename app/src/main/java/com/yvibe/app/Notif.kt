package com.yvibe.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Notifications come from a JSON file in a public GitHub repo. Change URL below to point somewhere else.
 * File format: [ {"id":"1","title":"..","body":"..","date":"2026-12-02T10:00:00+05:30","url":"https://m.youtube.com/watch?v=..","image":"https://..","expires":"2026-12-31"} ]
 * (or {"notifications":[ ... ]}).  Only id and title are required.
 */
object Notif {
    const val URL = "https://raw.githubusercontent.com/Sandun-Piumal/Notifications/main/sinkey_notifications.json"
    const val CHANNEL = "yvibe_news"
    private const val WORK = "yvibe_news_check"

    private fun sp(c: Context) = c.getSharedPreferences("yvibe_notif", Context.MODE_PRIVATE)

    /** called once when the app process starts */
    fun init(c: Context) {
        if (sp(c).getLong("install", 0L) == 0L) sp(c).edit().putLong("install", System.currentTimeMillis()).apply()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL) == null) {
                val ch = NotificationChannel(CHANNEL, "News and updates", NotificationManager.IMPORTANCE_HIGH)
                ch.description = "Messages from YVIBE"
                nm.createNotificationChannel(ch)
            }
        }
        try {
            val req = PeriodicWorkRequestBuilder<NotifWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        } catch (e: Exception) { }
    }

    private fun parse(s: String): Pair<Long, Boolean>? {
        if (s.isBlank()) return null
        val pats = listOf("yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")
        for (p in pats) {
            try {
                val f = SimpleDateFormat(p, Locale.US)
                if (p.endsWith("'Z'")) f.timeZone = TimeZone.getTimeZone("UTC")
                val d = f.parse(s.trim()) ?: continue
                return Pair(d.time, p == "yyyy-MM-dd")
            } catch (e: Exception) { }
        }
        return null
    }

    private fun startOfDay(t: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** downloads the file and keeps it. Returns false if there was no network / bad file. */
    fun fetch(c: Context): Boolean {
        return try {
            val con = URL(URL + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            con.connectTimeout = 10000
            con.readTimeout = 10000
            con.setRequestProperty("Cache-Control", "no-cache")
            val txt = con.inputStream.bufferedReader().readText()
            con.disconnect()
            // forgiving: a missing comma between two items is added, a BOM is dropped
            val t = txt.trim().trimStart('\uFEFF').replace(Regex("\\}\\s*\\{"), "},{")
            val arr = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray("notifications") ?: JSONArray()
            sp(c).edit().putString("cache", arr.toString()).putLong("last", System.currentTimeMillis())
                .putString("err", "").putInt("n", arr.length()).apply()
            true
        } catch (e: Exception) {
            sp(c).edit().putString("err", e.javaClass.simpleName + ": " + (e.message ?: "")).apply()
            false
        }
    }

    /** notifications the person may see: newer than the install, not expired. Newest first. */
    fun visible(c: Context): List<JSONObject> {
        val install = sp(c).getLong("install", 0L)
        val now = System.currentTimeMillis()
        val out = ArrayList<Triple<Long, Int, JSONObject>>()
        val arr = try { JSONArray(sp(c).getString("cache", "[]")) } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id").isBlank() || o.optString("title").isBlank()) continue
            val d = parse(o.optString("date"))
            val ms = d?.first ?: install
            val cut = if (d?.second == true) startOfDay(install) else install
            if (d != null && ms < cut) continue
            if (ms > now + 60000L) continue          // dated in the future: not yet
            val ex = parse(o.optString("expires"))
            if (ex != null && (if (ex.second) ex.first + 86400000L else ex.first) < now) continue
            out.add(Triple(ms, i, o))
        }
        // newest first; items with the same date: the one lower in the file is newer
        out.sortWith(compareByDescending<Triple<Long, Int, JSONObject>> { it.first }.thenByDescending { it.second })
        return out.map { it.third.put("ms", it.first) }
    }

    private fun set(c: Context, key: String): MutableSet<String> {
        val a = try { JSONArray(sp(c).getString(key, "[]")) } catch (e: Exception) { JSONArray() }
        val s = HashSet<String>()
        for (i in 0 until a.length()) s.add(a.optString(i))
        return s
    }

    private fun save(c: Context, key: String, s: Set<String>) {
        sp(c).edit().putString(key, JSONArray(s.toList().takeLast(500)).toString()).apply()
    }

    fun isRead(c: Context, id: String) = set(c, "read").contains(id)

    fun unread(c: Context): Int {
        val r = set(c, "read")
        return visible(c).count { !r.contains(it.optString("id")) }
    }

    fun markRead(c: Context, id: String) {
        val r = set(c, "read"); r.add(id); save(c, "read", r)
    }

    fun markAllRead(c: Context) {
        val r = set(c, "read")
        for (o in visible(c)) r.add(o.optString("id"))
        save(c, "read", r)
        try { NotificationManagerCompat.from(c).cancelAll() } catch (e: Exception) { }
    }

    /** one line telling what happened on the last check (shown at the bottom of the page) */
    fun status(c: Context): String {
        val last = sp(c).getLong("last", 0L)
        val err = sp(c).getString("err", "") ?: ""
        val perm = Build.VERSION.SDK_INT < 33 ||
            c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = NotificationManagerCompat.from(c).areNotificationsEnabled()
        return (if (err.isNotBlank()) "Error: " + err else if (last == 0L) "Not checked yet"
            else "Checked " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(last)) +
                " - file has " + sp(c).getInt("n", 0) + ", visible " + visible(c).size) +
            " - notifications " + (if (perm && nm) "allowed" else "BLOCKED")
    }

    /** the JSON the notifications page shows */
    fun listJson(c: Context): String {
        val r = set(c, "read")
        val a = JSONArray()
        for (o in visible(c)) a.put(JSONObject(o.toString()).put("read", r.contains(o.optString("id"))))
        return a.toString()
    }

    /** posts a phone notification for every new item that was not shown before */
    fun postNew(c: Context, post: Boolean) {
        val shown = set(c, "shown")
        val items = visible(c).filter { !shown.contains(it.optString("id")) }
        if (items.isEmpty()) return
        val can = Build.VERSION.SDK_INT < 33 ||
            c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        for (o in items.take(5).reversed()) {
            val id = o.optString("id")
            if (post && can) {
                try { show(c, o) } catch (e: Exception) { }
            }
            if (post && !can) continue
            shown.add(id)
        }
        if (!post) for (o in items) shown.add(o.optString("id"))
        save(c, "shown", shown)
    }

    private fun show(c: Context, o: JSONObject) {
        val id = o.optString("id")
        val i = Intent(c, MainActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        i.putExtra("open_notif", id)
        val link = o.optString("url")
        if (link.isNotBlank()) i.putExtra("open_url", link)
        val pi = PendingIntent.getActivity(c, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(o.optString("title"))
            .setContentText(o.optString("body"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(o.optString("body")))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pi)
        val img = o.optString("image")
        if (img.startsWith("http")) {
            try {
                val con = URL(img).openConnection() as HttpURLConnection
                con.connectTimeout = 8000
                con.readTimeout = 8000
                val bmp = BitmapFactory.decodeStream(con.inputStream)
                con.disconnect()
                if (bmp != null) b.setLargeIcon(bmp).setStyle(NotificationCompat.BigPictureStyle().bigPicture(bmp).bigLargeIcon(null as android.graphics.Bitmap?))
            } catch (e: Exception) { }
        }
        NotificationManagerCompat.from(c).notify(id.hashCode(), b.build())
    }
}
