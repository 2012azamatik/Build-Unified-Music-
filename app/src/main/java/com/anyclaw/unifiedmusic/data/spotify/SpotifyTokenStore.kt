package com.anyclaw.unifiedmusic.data.spotify

import android.content.Context

class SpotifyTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("spotify_auth", Context.MODE_PRIVATE)

    fun getSpDc(): String? = prefs.getString("sp_dc", null)?.takeIf { it.isNotBlank() }
    fun putSpDc(spDc: String?) {
        prefs.edit().apply {
            if (spDc.isNullOrBlank()) remove("sp_dc")
            else putString("sp_dc", spDc.trim())
        }.apply()
    }

    fun getAccessToken(): String? = prefs.getString("access_token", null)?.takeIf { it.isNotBlank() }
    fun putAccessToken(token: String?, expiresAtMs: Long, isGuest: Boolean) {
        prefs.edit().apply {
            if (token.isNullOrBlank()) remove("access_token")
            else putString("access_token", token.trim())
            putLong("expires_at_ms", expiresAtMs)
            putBoolean("is_guest", isGuest)
        }.apply()
    }

    fun getExpiresAtMs(): Long = prefs.getLong("expires_at_ms", 0L)
    fun isGuest(): Boolean = prefs.getBoolean("is_guest", true)

    fun clear() {
        prefs.edit()
            .remove("sp_dc")
            .remove("access_token")
            .remove("expires_at_ms")
            .putBoolean("is_guest", true)
            .apply()
    }
}
