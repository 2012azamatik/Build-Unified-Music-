package com.anyclaw.unifiedmusic.data.spotify

import android.net.Uri
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class SpotifyPlaylist(
    val id: String,
    val title: String,
    val trackCount: Int,
    val coverUrl: String?
)

data class SpotifyTrack(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String?
)

class SpotifyApi(private val store: SpotifyTokenStore) {
    companion object {
        private const val API = "https://api.spotify.com/v1"
        private const val TOKEN_URL = "https://open.spotify.com/get_access_token?reason=transport&productType=web_player"
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        // Авторизация через Spotify Developer Dashboard.
        // Зарегистрируйте приложение на https://developer.spotify.com/dashboard
        // и вставьте реальный client_id вместо placeholder ниже.
        private const val SPOTIFY_PKCE_CLIENT_ID = "8a491a21b24c49e1bf682928717fa1b8"
        private const val SPOTIFY_PKCE_REDIRECT_URI = "muzon://spotify/callback"
        private const val SPOTIFY_SCOPES = "user-read-private user-read-email playlist-read-private user-library-read user-library-modify streaming user-read-playback-state user-modify-playback-state user-read-currently-playing"
        private val lock = Any()
        
        // OAuth / PKCE endpoints
        private const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
        private const val TOKEN_ENDPOINT = "https://accounts.spotify.com/api/token"
    }

    // ---------- PKCE ----------
    
    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun buildAuthorizeUrl(state: String, codeChallenge: String): String {
        val params = mapOf(
            "client_id" to SPOTIFY_PKCE_CLIENT_ID,
            "response_type" to "code",
            "redirect_uri" to SPOTIFY_PKCE_REDIRECT_URI,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "scope" to SPOTIFY_SCOPES,
            "state" to state
        )
        val qs = params.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8.name()) }
        return AUTHORIZE_URL + "?" + qs
    }

    suspend fun exchangeCodeForTokens(code: String, codeVerifier: String): String {
        val req = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .post(
                FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("redirect_uri", SPOTIFY_PKCE_REDIRECT_URI)
                    .add("client_id", SPOTIFY_PKCE_CLIENT_ID)
                    .add("code_verifier", codeVerifier)
                    .build()
            )
            .build()
        return withContext(Dispatchers.IO) {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Spotify token exchange failed HTTP ${resp.code}")
                val json = JSONObject(resp.body?.string().orEmpty())
                val token = json.optString("access_token").takeIf { it.isNotBlank() } ?: throw IllegalStateException("Empty access token")
                val expiresIn = json.optLong("expires_in", 3600L)
                val refreshToken = json.optString("refresh_token", null)
                store.putAccessToken(token, System.currentTimeMillis() + expiresIn * 1000L, false)
                if (refreshToken?.isNotBlank() == true) store.putRefreshToken(refreshToken)
                token
            }
        }
    }

    private fun refreshPkceToken(): String {
        val refreshToken = store.getRefreshToken() ?: throw IllegalStateException("No PKCE refresh token")
        val req = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .post(
                FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .add("client_id", SPOTIFY_PKCE_CLIENT_ID)
                    .build()
            )
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Spotify PKCE refresh failed HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val token = json.optString("access_token").takeIf { it.isNotBlank() } ?: throw IllegalStateException("Empty access token")
            val expiresIn = json.optLong("expires_in", 3600L)
            val newRefresh = json.optString("refresh_token", null)
            store.putAccessToken(token, System.currentTimeMillis() + expiresIn * 1000L, false)
            if (newRefresh?.isNotBlank() == true) store.putRefreshToken(newRefresh) else store.putRefreshToken(refreshToken)
            return token
        }
    }
    
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun ensureTokenSync(): String = synchronized(lock) {
        val now = System.currentTimeMillis()
        val existingToken = store.getAccessToken()
        val expiresAt = store.getExpiresAtMs()
        val spDc = store.getSpDc()
        val isGuest = store.isGuest()

        // PKCE режим имеет приоритет — официальный Authorization Code + PKCE.
        if (store.isPkceAuthenticated()) {
            val existingToken = store.getAccessToken()
            if (!existingToken.isNullOrBlank() && now < expiresAt - 30_000) {
                return existingToken
            }
            return refreshPkceToken()
        }

        // Если токен валиден (с запасом 30 секунд) и режим совпадает с наличием sp_dc
        if (!existingToken.isNullOrBlank() && now < expiresAt - 30_000) {
            if ((spDc.isNullOrEmpty() && isGuest) || (!spDc.isNullOrEmpty() && !isGuest)) {
                return existingToken
            }
        }

        // Иначе запрашиваем новый токен
        val reqBuilder = Request.Builder()
            .url(TOKEN_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")

        if (!spDc.isNullOrBlank()) {
            reqBuilder.header("Cookie", "sp_dc=$spDc")
        }

        try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 401 && !spDc.isNullOrBlank()) {
                        Log.w("SpotifyApi", "sp_dc unauthorized (401), resetting to guest mode")
                        store.putSpDc(null)
                        return fetchGuestToken()
                    }
                    throw IllegalStateException("Spotify token request failed (HTTP ${resp.code})")
                }
                val bodyStr = resp.body?.string().orEmpty()
                val json = JSONObject(bodyStr)
                val token = json.optString("accessToken").takeIf { it.isNotBlank() }
                    ?: json.optString("access_token").takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("Empty token from Spotify")
                
                val expiresTimestamp = json.optLong("accessTokenExpirationTimestampMs", 0L)
                    .takeIf { it > 0L } ?: (now + 3600_000L)

                val guest = spDc.isNullOrBlank()
                store.putAccessToken(token, expiresTimestamp, guest)
                return token
            }
        } catch (e: Exception) {
            Log.e("SpotifyApi", "Failed to fetch Spotify token", e)
            // Возвращаем старый токен если есть, иначе пробрасываем ошибку
            return existingToken ?: throw e
        }
    }

    private fun fetchGuestToken(): String {
        val req = Request.Builder()
            .url(TOKEN_URL)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Spotify guest token HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val token = json.optString("accessToken").takeIf { it.isNotBlank() }
                ?: json.optString("access_token").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Empty guest token")
            val expiresTimestamp = json.optLong("accessTokenExpirationTimestampMs", 0L)
                .takeIf { it > 0L } ?: (System.currentTimeMillis() + 3600_000L)
            store.putAccessToken(token, expiresTimestamp, true)
            return token
        }
    }

    suspend fun getValidAccessToken(): String = withContext(Dispatchers.IO) {
        ensureTokenSync()
    }

    private fun getApi(path: String, retry: Boolean = true): JSONObject =
        getApiUrl(API + path, retry)

    private fun getApiUrl(url: String, retry: Boolean = true): JSONObject {
        val token = ensureTokenSync()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 401 && retry) {
                if (store.isPkceAuthenticated()) {
                    // PKCE: не превращаем сессию в guest, пытаемся обновить access token через refresh token.
                    val refreshed = runCatching { refreshPkceToken() }.getOrNull()
                    if (refreshed != null) {
                        return getApiUrl(url, false)
                    }
                    store.putAccessToken(null, 0L, false)
                    store.putRefreshToken(null)
                    throw IllegalStateException("Spotify PKCE refresh failed")
                }
                // Legacy sp_dc/guest: инвалидируем только access token; sp_dc сохраняем.
                Log.w("SpotifyApi", "API 401, invalidating access token and retrying once with saved sp_dc")
                store.putAccessToken(null, 0L, true)
                return getApiUrl(url, false)
            }
            if (resp.code == 401) {
                throw IllegalStateException("Spotify API 401: unauthorized (saved sp_dc may be invalid)")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Spotify HTTP ${resp.code}")
            }
            return JSONObject(resp.body?.string().orEmpty())
        }
    }

    private fun tracks(json: JSONObject?): List<SpotifyTrack> {
        val items = json?.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i)
            parseTrack(o?.optJSONObject("item") ?: o?.optJSONObject("track") ?: o)
        }
    }

    suspend fun searchTracks(query: String): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        tracks(getApi("/search?type=track&limit=15&q=" + Uri.encode(query.trim())).optJSONObject("tracks"))
    }

    private suspend fun fetchAllPages(path: String, parse: (JSONObject) -> List<SpotifyTrack>): List<SpotifyTrack> {
        val result = mutableListOf<SpotifyTrack>()
        var url: String? = API + path
        var guard = 0
        while (url != null && guard++ < 50) {
            val json = getApiUrl(url)
            result += parse(json)
            val next = json.optString("next").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            url = next
        }
        return result
    }

    suspend fun fetchSavedTracks(): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        runCatching { fetchAllPages("/me/tracks?limit=50", ::tracks) }
            .getOrThrow()
    }

    suspend fun fetchPlaylistTracks(playlistId: String): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        fetchAllPages("/playlists/$playlistId/tracks?limit=50", ::tracks)
    }

    suspend fun fetchUserPlaylists(): List<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        val result = mutableListOf<SpotifyPlaylist>()
        var url: String? = API + "/me/playlists?limit=50"
        var guard = 0
        while (url != null && guard++ < 50) {
            val json = getApiUrl(url)
            val items = json.optJSONArray("items")
            (0 until (items?.length() ?: 0)).forEach { i ->
                val o = items?.optJSONObject(i) ?: return@forEach
                val count = (o.optJSONObject("items") ?: o.optJSONObject("tracks"))?.optInt("total") ?: 0
                result += SpotifyPlaylist(
                    o.optString("id"),
                    o.optString("name"),
                    count,
                    o.optJSONArray("images")?.optJSONObject(0)?.optString("url")
                )
            }
            url = json.optString("next").takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        }
        result
    }

    private fun parseTrack(obj: JSONObject?): SpotifyTrack? {
        obj ?: return null
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val title = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
        val artistsArr = obj.optJSONArray("artists")
        val artist = buildList {
            if (artistsArr != null) {
                for (i in 0 until artistsArr.length()) {
                    artistsArr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.joinToString(", ").ifBlank { "Spotify" }
        val images = obj.optJSONObject("album")?.optJSONArray("images")
        val coverUrl = images?.optJSONObject(0)?.optString("url")?.takeIf { it.isNotBlank() }
        return SpotifyTrack(
            id = id,
            title = title,
            artist = artist,
            durationMs = obj.optLong("duration_ms", 0L),
            coverUrl = coverUrl
        )
    }
}
