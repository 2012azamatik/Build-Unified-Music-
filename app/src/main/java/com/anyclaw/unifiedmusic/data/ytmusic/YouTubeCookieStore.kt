package com.anyclaw.unifiedmusic.data.ytmusic

import android.content.Context

class YouTubeCookieStore(context: Context) {
    private val prefs = context.getSharedPreferences("ytmusic_auth", Context.MODE_PRIVATE)

    fun getCookie(): String? = prefs.getString("cookie", null)?.takeIf { it.isNotBlank() }

    fun saveCookie(cookie: String) {
        prefs.edit().putString("cookie", cookie.trim()).apply()
    }

    fun clear() {
        prefs.edit().remove("cookie").apply()
    }
}
