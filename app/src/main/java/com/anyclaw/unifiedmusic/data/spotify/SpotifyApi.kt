package com.anyclaw.unifiedmusic.data.spotify

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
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
        const val REDIRECT_URI = "unifiedmusic://spotify-callback"
        private const val API = "https://api.spotify.com/v1"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun random(): String {
        val bytes = ByteArray(48).also { java.security.SecureRandom().nextBytes(it) }
        return encode(bytes)
    }

    private fun encode(bytes: ByteArray): String = android.util.Base64.encodeToString(
        bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)

    fun buildAuthUrl(clientId: String): Uri {
        val verifier = random()
        val state = random()
        store.put("client_id", clientId)
        store.put("verifier", verifier)
        store.put("state", state)
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
        return Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId.trim())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", encode(hash))
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", "user-library-read playlist-read-private playlist-read-collaborative")
            .build()
    }

    private fun requestToken(params: Map<String, String>): String {
        val form = okhttp3.FormBody.Builder().add("client_id", store.get("client_id").orEmpty())
        params.forEach { (k, v) -> form.add(k, v) }
        val req = Request.Builder().url("https://accounts.spotify.com/api/token").post(form.build()).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Spotify: вход не выполнен (HTTP ${resp.code})")
            val json = JSONObject(resp.body?.string().orEmpty())
            val token = json.getString("access_token")
            store.put("access_token", token)
            val refresh = json.optString("refresh_token")
            if (refresh.isNotBlank()) store.put("refresh_token", refresh)
            return token
        }
    }

    suspend fun finishLogin(uri: Uri) = withContext(Dispatchers.IO) {
        if (uri.getQueryParameter("state") != store.get("state")) throw IllegalStateException("Повторите вход")
        val code = uri.getQueryParameter("code") ?: throw IllegalStateException("Вход отменён")
        requestToken(mapOf("grant_type" to "authorization_code", "code" to code,
            "redirect_uri" to REDIRECT_URI, "code_verifier" to store.get("verifier").orEmpty()))
    }

    private fun getApi(path: String, retry: Boolean = true): JSONObject {
        val token = store.getAccessToken() ?: throw IllegalStateException("Spotify не подключён")
        val req = Request.Builder().url(API + path).header("Authorization", "Bearer $token").build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 401 && retry) {
                requestToken(mapOf("grant_type" to "refresh_token",
                    "refresh_token" to store.get("refresh_token").orEmpty()))
                return getApi(path, false)
            }
            if (!resp.isSuccessful) throw IllegalStateException(if (resp.code == 403) "Spotify 403: добавьте свой email в Users & Access в Spotify Dashboard или войдите заново" else "Spotify HTTP ${resp.code}")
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
        tracks(getApi("/search?type=track&limit=10&q=" + Uri.encode(query.trim())).optJSONObject("tracks"))
    }

    suspend fun fetchSavedTracks(): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        runCatching { tracks(getApi("/me/tracks?limit=50")) }.getOrElse { searchTracks("top hits 2026") }
    }

    suspend fun fetchPlaylistTracks(playlistId: String): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        tracks(getApi("/playlists/$playlistId/tracks?limit=50"))
    }

    suspend fun fetchUserPlaylists(): List<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        val items = getApi("/me/playlists?limit=50").optJSONArray("items")
        (0 until (items?.length() ?: 0)).mapNotNull { i ->
            val o = items?.optJSONObject(i) ?: return@mapNotNull null
            val count = (o.optJSONObject("items") ?: o.optJSONObject("tracks"))?.optInt("total") ?: 0
            SpotifyPlaylist(o.optString("id"), o.optString("name"), count,
                o.optJSONArray("images")?.optJSONObject(0)?.optString("url"))
        }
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
