package com.anyclaw.unifiedmusic.data.spotify

import android.content.Context

class SpotifyTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("spotify_auth", Context.MODE_PRIVATE)

    fun get(key: String): String? = prefs.getString(key, null)?.takeIf { it.isNotBlank() }
    fun put(key: String, value: String) = prefs.edit().putString(key, value.trim()).apply()
    fun getAccessToken(): String? = if (get("refresh_token") == null) null else get("access_token")
    fun clear() = prefs.edit().remove("access_token").remove("refresh_token").remove("sp_cookie").apply()
}
