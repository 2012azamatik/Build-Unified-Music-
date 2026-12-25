package com.anyclaw.unifiedmusic.data.spotify

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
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
        private const val SCOPES = "user-library-read playlist-read-private playlist-read-collaborative"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun buildAuthUrl(clientId: String): String {
        store.saveClientId(clientId)
        val bytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        store.saveVerifier(verifier)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        return Uri.Builder()
            .scheme("https")
            .authority("https://spotify.com")
            .appendPath("authorize")
            .appendQueryParameter("client_id", clientId.trim())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("scope", SCOPES)
            .build()
            .toString()
    }

    suspend fun exchangeCodeOrRedirect(input: String): Boolean = withContext(Dispatchers.IO) {
        val raw = input.trim()
        if (raw.startsWith("BQ") && !raw.contains("://")) {
            store.saveTokens(raw, null)
            return@withContext true
        }
        val code = if (raw.contains("code=")) {
            Uri.parse(raw).getQueryParameter("code") ?: raw.substringAfter("code=").substringBefore("&")
        } else raw
        val clientId = store.getClientId()
        val verifier = store.getVerifier() ?: throw IllegalStateException("Сначала откройте ссылку входа")

        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", REDIRECT_URI)
            .add("code_verifier", verifier)
            .build()

        val req = Request.Builder().url("https://spotify.com").post(body).build()
        client.newCall(req).execute().use { resp ->
            val txt = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Spotify OAuth HTTP ${resp.code}")
            val json = JSONObject(txt)
            store.saveTokens(json.getString("access_token"), json.optString("refresh_token"))
            true
        }
    }

    suspend fun searchTracks(query: String): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        val q = Uri.encode(query.trim())
        val json = JSONObject(getApi("https://spotify.com"))
        val items = json.optJSONObject("tracks")?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                parseTrack(items.optJSONObject(i))?.let(::add)
            }
        }
    }

    suspend fun fetchSavedTracks(): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        val json = JSONObject(getApi("https://spotify.com"))
        val items = json.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                parseTrack(items.optJSONObject(i)?.optJSONObject("track"))?.let(::add)
            }
        }
    }

    suspend fun fetchUserPlaylists(): List<SpotifyPlaylist> = withContext(Dispatchers.IO) {
        val json = JSONObject(getApi("https://spotify.com"))
        val items = json.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
                val count = obj.optJSONObject("tracks")?.optInt("total", 0) ?: 0
                val cover = obj.optJSONArray("images")?.optJSONObject(0)?.optString("url")
                add(SpotifyPlaylist(id = id, title = title, trackCount = count, coverUrl = cover))
            }
        }
    }

    suspend fun fetchPlaylistTracks(playlistId: String): List<SpotifyTrack> = withContext(Dispatchers.IO) {
        val json = JSONObject(getApi("https://spotify.com"))
        val items = json.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                parseTrack(items.optJSONObject(i)?.optJSONObject("track"))?.let(::add)
            }
        }
    }

    private fun getApi(url: String): String {
        val token = store.getAccessToken() ?: throw IllegalStateException("Spotify не подключён")
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 401 && refreshToken()) {
                val newToken = store.getAccessToken().orEmpty()
                val retry = Request.Builder().url(url).header("Authorization", "Bearer $newToken").build()
                client.newCall(retry).execute().use { r2 ->
                    if (!r2.isSuccessful) throw IllegalStateException("Spotify HTTP ${r2.code}")
                    return r2.body?.string().orEmpty()
                }
            }
            if (!resp.isSuccessful) throw IllegalStateException("Spotify HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun refreshToken(): Boolean {
        val refresh = store.getRefreshToken() ?: return false
        val clientId = store.getClientId().takeIf { it.isNotBlank() } ?: return false
        val body = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .build()
        val req = Request.Builder().url("https://spotify.com").post(body).build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val json = JSONObject(resp.body?.string().orEmpty())
                store.saveTokens(json.getString("access_token"), json.optString("refresh_token"))
                true
            }
        }.getOrDefault(false)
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
