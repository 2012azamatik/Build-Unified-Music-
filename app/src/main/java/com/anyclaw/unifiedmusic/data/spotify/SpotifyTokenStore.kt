package com.anyclaw.unifiedmusic.data.spotify

import android.content.Context

class SpotifyTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("spotify_auth", Context.MODE_PRIVATE)

    fun getClientId(): String = prefs.getString("client_id", "") ?: ""
    fun saveClientId(id: String) = prefs.edit().putString("client_id", id.trim()).apply()

    fun getAccessToken(): String? = prefs.getString("access_token", null)?.takeIf { it.isNotBlank() }
    fun getRefreshToken(): String? = prefs.getString("refresh_token", null)?.takeIf { it.isNotBlank() }
    fun getVerifier(): String? = prefs.getString("code_verifier", null)

    fun saveVerifier(v: String) = prefs.edit().putString("code_verifier", v).apply()

    fun saveTokens(access: String, refresh: String?) {
        prefs.edit().apply {
            putString("access_token", access.trim())
            if (!refresh.isNullOrBlank()) putString("refresh_token", refresh.trim())
        }.apply()
    }

    fun clear() {
        prefs.edit().remove("access_token").remove("refresh_token").remove("code_verifier").apply()
    }
}
