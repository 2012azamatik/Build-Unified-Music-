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
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun refreshWebToken(): String = withContext(Dispatchers.IO) {
        val cookie = store.getCookie() ?: throw IllegalStateException("Spotify не подключён")
        val req = Request.Builder()
            .url("https://spotify.com")
            .header("Cookie", cookie)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36")
            .header("App-Platform", "WebPlayer")
            .build()
        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("Ошибка сессии Spotify (HTTP ${resp.code})")
            val token = JSONObject(raw).optString("accessToken").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Не удалось получить токен Spotify")
            store.saveAccessToken(token)
            token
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

    private suspend fun getApi(url: String): String {
        val token = store.getAccessToken() ?: refreshWebToken()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        return withContext(Dispatchers.IO) {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401) {
                    val fresh = refreshWebToken()
                    val retry = Request.Builder().url(url).header("Authorization", "Bearer $fresh").build()
                    client.newCall(retry).execute().use { r2 ->
                        if (!r2.isSuccessful) throw IllegalStateException("Spotify HTTP ${r2.code}")
                        return@withContext r2.body?.string().orEmpty()
                    }
                }
                if (!resp.isSuccessful) throw IllegalStateException("Spotify HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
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
