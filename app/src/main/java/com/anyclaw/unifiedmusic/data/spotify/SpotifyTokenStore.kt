package com.anyclaw.unifiedmusic.data.spotify

import android.content.Context

class SpotifyTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("spotify_auth", Context.MODE_PRIVATE)

    fun getCookie(): String? = prefs.getString("sp_cookie", null)?.takeIf { it.isNotBlank() }
    fun getAccessToken(): String? = prefs.getString("access_token", null)?.takeIf { it.isNotBlank() }

    fun saveSession(cookie: String, accessToken: String?) {
        prefs.edit().apply {
            putString("sp_cookie", cookie.trim())
            if (!accessToken.isNullOrBlank()) putString("access_token", accessToken.trim())
        }.apply()
    }

    fun saveAccessToken(token: String) {
        prefs.edit().putString("access_token", token.trim()).apply()
    }

    fun clear() {
        prefs.edit().remove("sp_cookie").remove("access_token").apply()
    }
}
