package com.anyclaw.unifiedmusic.data.playlist

import android.content.Context
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class UnifiedPlaylist(
    val id: String,
    val title: String,
    val tracks: List<YandexTrack>
)

class UnifiedPlaylistStore(context: Context) {
    private val prefs = context.getSharedPreferences("unified_playlists", Context.MODE_PRIVATE)

    fun getAll(): List<UnifiedPlaylist> {
        val raw = prefs.getString("data", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                val tArr = obj.optJSONArray("tracks") ?: JSONArray()
                val tracks = buildList {
                    for (j in 0 until tArr.length()) {
                        val tObj = tArr.optJSONObject(j) ?: continue
                        val tid = tObj.optString("id").takeIf { it.isNotBlank() } ?: continue
                        add(
                            YandexTrack(
                                id = tid,
                                title = tObj.optString("title"),
                                artist = tObj.optString("artist"),
                                albumId = null,
                                durationMs = tObj.optLong("durationMs", 0L),
                                coverUrl = tObj.optString("coverUrl").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
                add(UnifiedPlaylist(id = id, title = title, tracks = tracks))
            }
        }
    }

    fun createPlaylist(title: String, initialTracks: List<YandexTrack> = emptyList()): UnifiedPlaylist {
        val list = getAll().toMutableList()
        val created = UnifiedPlaylist(
            id = UUID.randomUUID().toString(),
            title = title.trim().ifBlank { "Мой микс #${list.size + 1}" },
            tracks = initialTracks.distinctBy { "${it.artist.lowercase()}|${it.title.lowercase()}" }
        )
        list.add(0, created)
        saveAll(list)
        return created
    }

    fun mergeTracksInto(playlistId: String, newTracks: List<YandexTrack>) {
        val list = getAll().map { pl ->
            if (pl.id != playlistId) pl
            else {
                val combined = (pl.tracks + newTracks)
                    .distinctBy { "${it.artist.lowercase()}|${it.title.lowercase()}" }
                pl.copy(tracks = combined)
            }
        }
        saveAll(list)
    }

    fun removeTrack(playlistId: String, trackId: String) {
        val list = getAll().map { pl ->
            if (pl.id != playlistId) pl else pl.copy(tracks = pl.tracks.filterNot { it.id == trackId })
        }
        saveAll(list)
    }

    fun deletePlaylist(playlistId: String) {
        saveAll(getAll().filterNot { it.id == playlistId })
    }


    fun exportJson(playlistId: String? = null): String {
        val list = if (playlistId == null) getAll() else getAll().filter { it.id == playlistId }
        val arr = JSONArray()
        list.forEach { pl ->
            val tArr = JSONArray()
            pl.tracks.forEach { tr ->
                tArr.put(JSONObject().apply {
                    put("id", tr.id); put("title", tr.title); put("artist", tr.artist)
                    put("durationMs", tr.durationMs); put("coverUrl", tr.coverUrl ?: "")
                })
            }
            arr.put(JSONObject().apply { put("title", pl.title); put("tracks", tArr) })
        }
        return arr.toString(2)
    }

    fun importJson(raw: String): Int {
        val arr = runCatching { JSONArray(raw.trim()) }.getOrNull() ?: return 0
        var count = 0
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").ifBlank { "Импорт #${i + 1}" }
            val tArr = obj.optJSONArray("tracks") ?: continue
            val tracks = (0 until tArr.length()).mapNotNull { j ->
                val t = tArr.optJSONObject(j) ?: return@mapNotNull null
                val tid = t.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                YandexTrack(id = tid, title = t.optString("title"), artist = t.optString("artist"), albumId = null, durationMs = t.optLong("durationMs", 0L), coverUrl = t.optString("coverUrl").takeIf { it.isNotBlank() })
            }
            if (tracks.isNotEmpty()) { createPlaylist(title, tracks); count++ }
        }
        return count
    }

    private fun saveAll(list: List<UnifiedPlaylist>) {
        val arr = JSONArray()
        for (pl in list) {
            val tArr = JSONArray()
            for (tr in pl.tracks) {
                tArr.put(JSONObject().apply {
                    put("id", tr.id)
                    put("title", tr.title)
                    put("artist", tr.artist)
                    put("durationMs", tr.durationMs)
                    put("coverUrl", tr.coverUrl ?: "")
                })
            }
            arr.put(JSONObject().apply {
                put("id", pl.id)
                put("title", pl.title)
                put("tracks", tArr)
            })
        }
        prefs.edit().putString("data", arr.toString()).apply()
    }
}
