package com.anyclaw.unifiedmusic.data.ytmusic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class YtMusicTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val coverUrl: String?
)

data class YtMusicPlaylist(
    val id: String,
    val title: String,
    val author: String?,
    val coverUrl: String?,
    val trackCount: Int? = null
)

class YouTubeMusicApi(private val cookieProvider: () -> String? = { null }) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun searchSongs(query: String): List<YtMusicTrack> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()

        val innertube = runCatching {
            val payload = baseContext().apply { put("query", clean) }
            val raw = postInnertube("search", payload, useAuth = false)
            extractTracksFromJson(JSONObject(raw))
        }.getOrDefault(emptyList())

        if (innertube.isNotEmpty()) return@withContext innertube
        searchViaNewPipe(clean)
    }

    suspend fun fetchExploreTracks(): List<YtMusicTrack> = withContext(Dispatchers.IO) {
        val charts = runCatching {
            val payload = baseContext().apply { put("browseId", "FEmusic_charts") }
            val raw = postInnertube("browse", payload, useAuth = false)
            extractTracksFromJson(JSONObject(raw))
        }.getOrDefault(emptyList())

        if (charts.isNotEmpty()) return@withContext charts
        searchSongs("Топ хиты музыка 2026")
    }

    suspend fun fetchLikedTracks(): List<YtMusicTrack> = withContext(Dispatchers.IO) {
        val payload = baseContext().apply { put("browseId", "FEmusic_liked_videos") }
        val raw = postInnertube("browse", payload, useAuth = true)
        extractTracksFromJson(JSONObject(raw))
    }

    suspend fun fetchPlaylists(): List<YtMusicPlaylist> = withContext(Dispatchers.IO) {
        val payload = baseContext().apply { put("browseId", "FEmusic_library_landing") }
        val raw = runCatching { postInnertube("browse", payload, useAuth = true) }.getOrNull() ?: return@withContext emptyList()
        extractPlaylistsFromJson(JSONObject(raw))
    }

    suspend fun fetchPlaylistTracks(playlistId: String): List<YtMusicTrack> = withContext(Dispatchers.IO) {
        val cleanId = playlistId.trim()
        if (cleanId.isEmpty()) {
            emptyList()
        } else {
            runCatching {
                val payload = baseContext().apply { put("browseId", cleanId) }
                val raw = postInnertube("browse", payload, useAuth = true)
                extractTracksFromJson(JSONObject(raw))
            }.getOrDefault(emptyList())
        }
    }

    private fun searchViaNewPipe(query: String): List<YtMusicTrack> = runCatching {
        val extractor = ServiceList.YouTube.getSearchExtractor("$query audio")
        extractor.fetchPage()
        extractor.initialPage.items.filterIsInstance<StreamInfoItem>().take(25).mapNotNull { item ->
            val vid = item.url?.substringAfter("v=")?.substringBefore("&")
                ?: item.url?.substringAfterLast("/")?.substringBefore("?")
                ?: return@mapNotNull null
            YtMusicTrack(
                videoId = vid,
                title = item.name ?: return@mapNotNull null,
                artist = item.uploaderName ?: "YouTube Music",
                durationMs = if (item.duration > 0) item.duration * 1000L else 0L,
                coverUrl = item.thumbnails.lastOrNull()?.url
            )
        }
    }.getOrDefault(emptyList())

    private fun baseContext(): JSONObject = JSONObject().apply {
        put("context", JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20260301.01.00")
                put("hl", "ru")
                put("gl", "KZ")
            })
        })
    }

    private fun postInnertube(endpoint: String, bodyJson: JSONObject, useAuth: Boolean): String {
        val host = "music.youtube.com"
        val url = "https://$host/youtubei/v1/$endpoint?prettyPrint=false"
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
            .header("Origin", "https://$host")
            .header("Referer", "https://$host/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", "1.20260301.01.00")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))

        val cookie = if (useAuth) cookieProvider()?.trim().orEmpty() else ""
        if (cookie.isNotEmpty()) {
            reqBuilder.header("Cookie", cookie)
            extractSapisid(cookie)?.let { sapisid ->
                val ts = System.currentTimeMillis() / 1000L
                val hash = sha1("$ts $sapisid https://$host")
                reqBuilder.header("Authorization", "SAPISIDHASH ${ts}_$hash")
                reqBuilder.header("X-Origin", "https://$host")
                reqBuilder.header("X-Goog-AuthUser", "0")
            }
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("YT Music HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    private fun extractTracksFromJson(root: JSONObject): List<YtMusicTrack> {
        val results = mutableListOf<YtMusicTrack>()
        val seen = mutableSetOf<String>()
        walkJson(root) { obj ->
            val renderer = obj.optJSONObject("musicResponsiveListItemRenderer")
                ?: obj.optJSONObject("musicTwoRowItemRenderer")
                ?: return@walkJson
            parseRenderer(renderer)?.let { track ->
                if (seen.add(track.videoId)) {
                    results.add(track)
                }
            }
        }
        return results
    }

    private fun extractPlaylistsFromJson(root: JSONObject): List<YtMusicPlaylist> {
        val results = mutableListOf<YtMusicPlaylist>()
        val seen = mutableSetOf<String>()
        walkJson(root) { obj ->
            val renderer = obj.optJSONObject("musicTwoRowItemRenderer")
                ?: obj.optJSONObject("musicResponsiveListItemRenderer")
                ?: return@walkJson
            
            val nav = renderer.optJSONObject("navigationEndpoint")
            val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId")
            if (browseId == null || (!browseId.startsWith("VL") && !browseId.startsWith("PL") && !browseId.startsWith("FEmusic_library_privately_owned_release"))) return@walkJson

            val title = readRunsText(renderer.optJSONObject("title"))
            if (title.isBlank()) return@walkJson
            
            val author = readRunsText(renderer.optJSONObject("subtitle"))
            val thumbs = renderer.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val coverUrl = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")
            
            if (seen.add(browseId)) {
                results.add(YtMusicPlaylist(browseId, title, author, coverUrl))
            }
        }
        return results
    }

    private fun parseRenderer(renderer: JSONObject): YtMusicTrack? {
        val videoId = renderer.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: renderer.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: renderer.optJSONObject("overlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: return null

        val flexColumns = renderer.optJSONArray("flexColumns")
        var title = ""
        var artist = ""
        var durationMs = 0L

        if (flexColumns != null && flexColumns.length() > 0) {
            title = readRunsText(flexColumns.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
            val secondRuns = flexColumns.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")?.optJSONArray("runs")
            if (secondRuns != null) {
                val parts = mutableListOf<String>()
                for (i in 0 until secondRuns.length()) {
                    val txt = secondRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                    if (txt.isEmpty() || txt == "•" || txt == "Песня" || txt == "Song" || txt == "Видео") continue
                    if (txt.matches(Regex("\\d{1,2}:\\d{2}(:\\d{2})?"))) durationMs = parseDurationMs(txt)
                    else if (parts.isEmpty()) parts.add(txt)
                }
                artist = parts.joinToString(", ")
            }
        } else {
            title = readRunsText(renderer.optJSONObject("title"))
            artist = readRunsText(renderer.optJSONObject("subtitle"))
        }

        if (title.isBlank()) return null
        val thumbs = renderer.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val coverUrl = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")?.takeIf { it.isNotBlank() }

        return YtMusicTrack(videoId, title, artist.ifBlank { "YouTube Music" }, durationMs, coverUrl)
    }

    private fun readRunsText(textObj: JSONObject?): String {
        val runs = textObj?.optJSONArray("runs") ?: return ""
        return buildString { for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty()) }.trim()
    }

    private fun parseDurationMs(text: String): Long {
        val parts = text.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            else -> 0L
        }
    }

    private fun walkJson(node: Any?, visitor: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                visitor(node)
                val keys = node.keys()
                while (keys.hasNext()) walkJson(node.opt(keys.next()), visitor)
            }
            is JSONArray -> for (i in 0 until node.length()) walkJson(node.opt(i), visitor)
        }
    }

    private fun extractSapisid(cookie: String): String? =
        cookie.split(";").map { it.trim() }.firstOrNull { it.startsWith("SAPISID=") || it.startsWith("__Secure-3PAPISID=") }?.substringAfter("=")?.takeIf { it.isNotBlank() }

    private fun sha1(input: String): String =
        MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
