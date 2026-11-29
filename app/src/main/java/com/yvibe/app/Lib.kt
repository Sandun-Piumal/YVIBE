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
}
