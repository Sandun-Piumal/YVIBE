package com.yvibe.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/** The local profile: first name, last name, picture. Kept on the phone only. */
object Profile {
    private fun sp(c: Context) = c.getSharedPreferences("yvibe", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "profile.jpg")

    fun first(c: Context): String = sp(c).getString("prof_first", "") ?: ""
    fun last(c: Context): String = sp(c).getString("prof_last", "") ?: ""
    fun has(c: Context): Boolean = first(c).isNotBlank()
    fun full(c: Context): String = (first(c) + " " + last(c)).trim()

    fun save(c: Context, first: String, last: String, photo: Bitmap?) {
        sp(c).edit().putString("prof_first", first.trim()).putString("prof_last", last.trim()).commit()
        if (photo != null) file(c).outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    fun photo(c: Context): Bitmap? = if (file(c).exists()) BitmapFactory.decodeFile(file(c).absolutePath) else null

    /** the picture as base64 (for the backup file and the settings page), or "" */
    fun photoB64(c: Context): String {
        val f = file(c)
        if (!f.exists()) return ""
        return Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
    }

    fun setPhotoB64(c: Context, b64: String) {
        if (b64.isBlank()) return
        file(c).writeBytes(Base64.decode(b64, Base64.NO_WRAP))
    }

    fun dataUri(c: Context): String {
        val b = photoB64(c)
        return if (b.isEmpty()) "" else "data:image/jpeg;base64," + b
    }

    /** centre-crop to a square and scale down */
    fun square(src: Bitmap, size: Int = 320): Bitmap {
        val s = minOf(src.width, src.height)
        val x = (src.width - s) / 2
        val y = (src.height - s) / 2
        val crop = Bitmap.createBitmap(src, x, y, s, s)
        return Bitmap.createScaledBitmap(crop, size, size, true)
    }
}
