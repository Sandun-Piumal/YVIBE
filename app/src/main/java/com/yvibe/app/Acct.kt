package com.yvibe.app

import android.content.Context
import android.webkit.CookieManager

/** Knows whether a Google account is signed in on YouTube, from the cookies (does not depend on the page). */
object Acct {
    fun signedIn(): Boolean {
        val cm = CookieManager.getInstance()
        for (u in listOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")) {
            val ck = cm.getCookie(u) ?: continue
            if (ck.contains("SAPISID=") || ck.contains("__Secure-3PAPISID=") || ck.contains("LOGIN_INFO=")) return true
        }
        return false
    }

    private fun hasAnyCookie(): Boolean {
        val cm = CookieManager.getInstance()
        return !(cm.getCookie("https://m.youtube.com") ?: "").isBlank()
    }

    /** keeps the saved account in step with the cookies: signed in without a name -> "Google account", signed out -> cleared */
    fun sync(ctx: Context) {
        val sp = ctx.getSharedPreferences("yvibe", Context.MODE_PRIVATE)
        val name = sp.getString("acct_name", "") ?: ""
        val email = sp.getString("acct_email", "") ?: ""
        val has = name.isNotBlank() || email.isNotBlank()
        if (signedIn()) {
            if (!has) sp.edit().putString("acct_name", "Google account").putBoolean("onboarded", true).apply()
        } else if (has && hasAnyCookie()) {
            sp.edit().putString("acct_name", "").putString("acct_email", "").putString("acct_photo", "").apply()
        }
    }
}
