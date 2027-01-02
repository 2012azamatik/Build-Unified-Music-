package com.anyclaw.unifiedmusic.data.import

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream

object PlaylistFileParser {

    fun parseM3u(input: InputStream, name: String = "Imported playlist"): ImportedPlaylist {
        val tracks = mutableListOf<ImportedTrack>()
        var pendingTitle: String? = null
        var pendingArtist: String? = null
        BufferedReader(input.reader()).useLines { lines ->
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#EXTM3U")) continue
                if (trimmed.startsWith("#EXTINF:")) {
                    val info = trimmed.substringAfter("#EXTINF:").substringAfter(",")
                    val parts = info.split(" - ", limit = 2)
                    pendingArtist = parts.getOrNull(0)?.trim()
                    pendingTitle = parts.getOrNull(1)?.trim() ?: info.trim()
                    continue
                }
                if (trimmed.startsWith("#")) continue
                tracks += ImportedTrack(
                    id = trimmed,
                    title = pendingTitle ?: trimmed.substringAfterLast('/').substringBeforeLast('.'),
                    artist = pendingArtist ?: "Unknown artist"
                )
                pendingTitle = null
                pendingArtist = null
            }
        }
        return ImportedPlaylist(name, tracks)
    }

    fun parseCsv(input: InputStream, name: String = "Imported playlist"): ImportedPlaylist {
        val tracks = mutableListOf<ImportedTrack>()
        BufferedReader(input.reader()).useLines { lines ->
            lines.forEachIndexed { index, raw ->
                if (index == 0 && raw.lowercase().contains("title")) return@forEachIndexed
                val cols = raw.split(",")
                if (cols.size < 2) return@forEachIndexed
                tracks += ImportedTrack(
                    id = "csv-$index",
                    title = cols[0].trim().trim('"'),
                    artist = cols[1].trim().trim('"'),
                    album = cols.getOrNull(2)?.trim()?.trim('"')
                )
            }
        }
        return ImportedPlaylist(name, tracks)
    }

    fun parseJson(input: InputStream, name: String = "Imported playlist"): ImportedPlaylist {
        val text = input.bufferedReader().readText()
        val root = org.json.JSONTokener(text).nextValue()
        val arr: JSONArray = when (root) {
            is JSONArray -> root
            is JSONObject -> root.optJSONArray("tracks") ?: JSONArray()
            else -> JSONArray()
        }
        val tracks = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            ImportedTrack(
                id = o.optString("id", "json-$i"),
                title = o.optString("title", "Unknown"),
                artist = o.optString("artist", "Unknown artist"),
                album = o.optString("album").takeIf { it.isNotBlank() },
                artworkUri = o.optString("artwork").takeIf { it.isNotBlank() }
                    ?: o.optString("cover").takeIf { it.isNotBlank() }
            )
        }
        val playlistName = if (root is JSONObject) root.optString("name", name) else name
        return ImportedPlaylist(playlistName.ifBlank { name }, tracks)
    }
}
