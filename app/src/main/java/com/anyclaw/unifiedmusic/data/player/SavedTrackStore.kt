package com.anyclaw.unifiedmusic.data.player

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylistStore
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class SavedTrack(
    val key: String,
    val mediaId: String,
    val title: String,
    val artist: String,
    val uri: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val addedAt: Long = System.currentTimeMillis()
) {
    fun toMediaItem(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
        artworkUrl?.takeIf { it.isNotBlank() }?.let { metadata.setArtworkUri(Uri.parse(it)) }
        val extras = android.os.Bundle().apply { putLong("durationMs", durationMs) }
        metadata.setExtras(extras)
        return MediaItem.Builder()
            .setUri(Uri.parse(uri))
            .setMediaId(mediaId.ifBlank { key })
            .setMediaMetadata(metadata.build())
            .build()
    }

    companion object {
        fun buildUnresolvedUri(
            identifier: String,
            title: String,
            artist: String,
            durationMs: Long
        ): String {
            val encoded = URLEncoder.encode(identifier, "UTF-8")
            return Uri.Builder()
                .scheme("unresolved")
                .authority("track")
                .appendPath(encoded)
                .appendQueryParameter("title", title)
                .appendQueryParameter("artist", artist)
                .appendQueryParameter("durationMs", durationMs.toString())
                .build()
                .toString()
        }

        fun fromYandexTrack(track: YandexTrack): SavedTrack {
            val mediaId = when {
                track.id.startsWith("yandex:") || track.id.startsWith("ytmusic:") -> track.id
                track.id.startsWith("yt_") -> "ytmusic:" + track.id.removePrefix("yt_")
                else -> "yandex:${track.id}"
            }
            val uri = buildUnresolvedUri(mediaId, track.title, track.artist, track.durationMs)
            return SavedTrack(
                key = mediaId,
                mediaId = mediaId,
                title = track.title,
                artist = track.artist,
                uri = uri,
                artworkUrl = track.coverUrl,
                durationMs = track.durationMs
            )
        }

        fun fromMediaItem(item: MediaItem): SavedTrack {
            val rawUri = item.localConfiguration?.uri?.toString().orEmpty()
            val mediaId = item.mediaId
            val title = item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: mediaId
            val artist = item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Неизвестный исполнитель"
            val durationMs = item.mediaMetadata.extras?.getLong("durationMs", 0L) ?: 0L
            val artworkUrl = item.mediaMetadata.artworkUri?.toString()

            val persistentUri = when {
                rawUri.startsWith("content://") || rawUri.startsWith("file://") -> rawUri
                rawUri.startsWith("unresolved://") -> rawUri
                mediaId.startsWith("ytmusic:") -> buildUnresolvedUri(mediaId, title, artist, durationMs)
                rawUri.contains("youtube.com/watch") -> {
                    val videoId = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(rawUri)?.groupValues?.getOrNull(1)
                    if (!videoId.isNullOrBlank()) buildUnresolvedUri("ytmusic:$videoId", title, artist, durationMs)
                    else buildUnresolvedUri(mediaId.ifBlank { title }, title, artist, durationMs)
                }
                mediaId.startsWith("yandex:") || mediaId.startsWith("sp:") || mediaId.startsWith("sp_") ->
                    buildUnresolvedUri(mediaId, title, artist, durationMs)
                rawUri.contains("googlevideo.com") ->
                    buildUnresolvedUri(mediaId.ifBlank { title }, title, artist, durationMs)
                rawUri.isNotBlank() -> rawUri
                else -> buildUnresolvedUri(mediaId.ifBlank { title }, title, artist, durationMs)
            }

            val key = mediaId.ifBlank { persistentUri }
            return SavedTrack(
                key = key,
                mediaId = mediaId.ifBlank { key },
                title = title,
                artist = artist,
                uri = persistentUri,
                artworkUrl = artworkUrl,
                durationMs = durationMs
            )
        }
    }
}

class SavedTrackStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun migrateLegacyFavorites() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        runCatching {
            val legacyMix = UnifiedPlaylistStore(appContext).getAll()
                .firstOrNull { it.title == "Любимое" }
            val legacyTracks = legacyMix?.tracks.orEmpty()
            if (legacyTracks.isNotEmpty()) {
                val current = getAll().toMutableList()
                val existing = current.map { it.key }.toMutableSet()
                legacyTracks.reversed().forEach { track ->
                    val saved = SavedTrack.fromYandexTrack(track)
                    if (saved.key !in existing) {
                        current.add(0, saved)
                        existing.add(saved.key)
                    }
                }
                saveAll(current)
            }
        }
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    fun getAll(): List<SavedTrack> {
        val raw = prefs.getString(KEY_ITEMS, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key").takeIf { it.isNotBlank() } ?: continue
                val uri = obj.optString("uri").takeIf { it.isNotBlank() } ?: continue
                add(
                    SavedTrack(
                        key = key,
                        mediaId = obj.optString("mediaId").ifBlank { key },
                        title = obj.optString("title").ifBlank { key },
                        artist = obj.optString("artist").ifBlank { "Неизвестный исполнитель" },
                        uri = uri,
                        artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() },
                        durationMs = obj.optLong("durationMs", 0L),
                        addedAt = obj.optLong("addedAt", System.currentTimeMillis())
                    )
                )
            }
        }
    }

    fun getKeys(): Set<String> = getAll().mapTo(mutableSetOf()) { it.key }

    fun contains(item: MediaItem): Boolean {
        val saved = SavedTrack.fromMediaItem(item)
        return getAll().any { it.key == saved.key || (saved.mediaId.isNotBlank() && it.mediaId == saved.mediaId) }
    }

    fun containsTrack(track: SavedTrack): Boolean {
        return getAll().any { it.key == track.key }
    }

    fun toggle(item: MediaItem): Boolean {
        val track = SavedTrack.fromMediaItem(item)
        return toggleSaved(track)
    }

    fun toggleTrack(track: SavedTrack): Boolean = toggleSaved(track)

    private fun toggleSaved(track: SavedTrack): Boolean {
        val list = getAll().toMutableList()
        val idx = list.indexOfFirst { it.key == track.key }
        val nowLiked: Boolean
        if (idx >= 0) {
            list.removeAt(idx)
            nowLiked = false
        } else {
            list.add(0, track)
            nowLiked = true
        }
        saveAll(list)
        revision++
        return nowLiked
    }

    fun remove(key: String) {
        val filtered = getAll().filterNot { it.key == key || it.mediaId == key }
        saveAll(filtered)
        revision++
    }

    fun removeMediaId(mediaId: String) {
        val filtered = getAll().filterNot { it.mediaId == mediaId || it.key == mediaId }
        saveAll(filtered)
        revision++
    }

    private fun saveAll(list: List<SavedTrack>) {
        val arr = JSONArray()
        list.forEach { track ->
            arr.put(JSONObject().apply {
                put("key", track.key)
                put("mediaId", track.mediaId)
                put("title", track.title)
                put("artist", track.artist)
                put("uri", track.uri)
                put("artworkUrl", track.artworkUrl ?: "")
                put("durationMs", track.durationMs)
                put("addedAt", track.addedAt)
            })
        }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "muzon_saved_tracks_v1"
        private const val KEY_ITEMS = "items"
        private const val KEY_MIGRATED = "migrated_legacy_favorites"

        var revision by mutableIntStateOf(0)
            private set
    }
}
