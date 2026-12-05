package com.yvibe.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saved videos + watch history, kept on the phone. */
object Lib {
    private fun sp(c: Context) = c.getSharedPreferences("yvibe_lib", Context.MODE_PRIVATE)

    fun get(c: Context, kind: String): JSONArray =
        try { JSONArray(sp(c).getString(kind, "[]")) } catch (e: Exception) { JSONArray() }

    private fun put(c: Context, kind: String, a: JSONArray) {
        sp(c).edit().putString(kind, a.toString()).apply()
        Thumbs.syncSoon(c)
    }

    fun isSaved(c: Context, id: String): Boolean {
        val a = get(c, "saved")
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == id) return true
        return false
    }

    /** Adds to the top (an older copy of the same video is replaced). */
    fun add(c: Context, kind: String, id: String, title: String, channel: String, type: String = "") {
        val old = get(c, kind)
        val out = JSONArray()
        out.put(
            JSONObject().put("id", id).put("title", title).put("channel", channel)
                .put("ts", System.currentTimeMillis()).apply { if (type.isNotEmpty()) put("type", type) }
        )
        for (i in 0 until old.length()) {
            val o = old.getJSONObject(i)
            if (o.optString("id") != id && out.length() < 500) out.put(o)
        }
        put(c, kind, out)
    }

    fun remove(c: Context, kind: String, id: String) {
        val old = get(c, kind)
        val out = JSONArray()
        for (i in 0 until old.length()) {
            val o = old.getJSONObject(i)
            if (o.optString("id") != id) out.put(o)
        }
        put(c, kind, out)
    }

    fun clear(c: Context, kind: String) = put(c, kind, JSONArray())

    fun has(c: Context, kind: String, id: String): Boolean {
        val a = get(c, kind)
        for (i in 0 until a.length()) if (a.getJSONObject(i).optString("id") == id) return true
        return false
    }

    // ---- playlists: [{id, name, ts, items:[{id,title,channel}]}], newest first ----
    fun plCreate(c: Context, name: String): String {
        val id = System.currentTimeMillis().toString()
        val old = get(c, "playlists")
        val out = JSONArray()
        out.put(JSONObject().put("id", id).put("name", name).put("ts", System.currentTimeMillis()).put("items", JSONArray()))
        for (i in 0 until old.length()) out.put(old.getJSONObject(i))
        put(c, "playlists", out)
        return id
    }

    /** false when the video was already in that playlist */
    fun plAdd(c: Context, pid: String, vid: String, title: String, channel: String): Boolean {
        val all = get(c, "playlists")
        var added = false
        for (i in 0 until all.length()) {
            val p = all.getJSONObject(i)
            if (p.optString("id") != pid) continue
            val items = p.optJSONArray("items") ?: JSONArray()
            for (k in 0 until items.length()) if (items.getJSONObject(k).optString("id") == vid) return false
            val out = JSONArray()
            for (k in 0 until items.length()) out.put(items.getJSONObject(k))
            out.put(JSONObject().put("id", vid).put("title", title).put("channel", channel).put("ts", System.currentTimeMillis()))
            p.put("items", out)
            added = true
        }
        put(c, "playlists", all)
        return added
    }

    fun plRemoveItem(c: Context, pid: String, vid: String) {
        val all = get(c, "playlists")
        for (i in 0 until all.length()) {
            val p = all.getJSONObject(i)
            if (p.optString("id") != pid) continue
            val items = p.optJSONArray("items") ?: continue
            val out = JSONArray()
            for (k in 0 until items.length()) if (items.getJSONObject(k).optString("id") != vid) out.put(items.getJSONObject(k))
            p.put("items", out)
        }
        put(c, "playlists", all)
    }

    fun plDelete(c: Context, pid: String) = remove(c, "playlists", pid)

    // ---- backup / restore ----
    private val BACKUP_KINDS = listOf("saved", "liked", "disliked", "later", "playlists", "subs", "history")

    fun export(c: Context): JSONObject {
        val o = JSONObject()
        for (k in BACKUP_KINDS) o.put(k, get(c, k))
        return o
    }

    /** replace = overwrite what is here; otherwise the backup is added to it (nothing is lost) */
    fun import(c: Context, o: JSONObject, replace: Boolean) {
        for (k in BACKUP_KINDS) {
            val inc = o.optJSONArray(k) ?: continue
            if (replace) { put(c, k, inc); continue }
            val cur = get(c, k)
            if (k == "playlists") {
                for (i in 0 until inc.length()) {
                    val ip = inc.getJSONObject(i)
                    var hit: JSONObject? = null
                    for (j in 0 until cur.length()) if (cur.getJSONObject(j).optString("id") == ip.optString("id")) hit = cur.getJSONObject(j)
                    if (hit == null) { cur.put(ip); continue }
                    val items = hit.optJSONArray("items") ?: JSONArray()
                    val seen = HashSet<String>()
                    for (m in 0 until items.length()) seen.add(items.getJSONObject(m).optString("id"))
                    val add = ip.optJSONArray("items") ?: JSONArray()
                    for (m in 0 until add.length()) if (seen.add(add.getJSONObject(m).optString("id"))) items.put(add.getJSONObject(m))
                    hit.put("items", items)
                }
                put(c, k, cur)
                continue
            }
            val all = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            for (i in 0 until cur.length()) { val x = cur.getJSONObject(i); if (seen.add(x.optString("id"))) all.add(x) }
            for (i in 0 until inc.length()) { val x = inc.getJSONObject(i); if (seen.add(x.optString("id"))) all.add(x) }
            all.sortByDescending { it.optLong("ts") }
            val out = JSONArray()
            for (x in all) if (out.length() < 500) out.put(x)
            put(c, k, out)
        }
    }
}
