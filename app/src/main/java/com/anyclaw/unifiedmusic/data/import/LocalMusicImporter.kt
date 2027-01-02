package com.anyclaw.unifiedmusic.data.import

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File

object LocalMusicImporter {

    private val supportedExtensions = setOf("mp3", "flac", "wav", "m4a", "ogg", "aac")

    fun isSupported(uri: Uri, displayName: String? = null): Boolean {
        val name = (displayName ?: uri.lastPathSegment ?: "").lowercase()
        val ext = name.substringAfterLast('.', "")
        return ext in supportedExtensions
    }

    fun readMetadata(context: Context, uri: Uri): ImportedTrack? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim().orEmpty().ifEmpty { uri.lastPathSegment?.substringBeforeLast('.') ?: "Unknown" }
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim().orEmpty().ifEmpty { "Unknown artist" }
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.trim()
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val size = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.takeIf { it >= 0 } }
            }.getOrNull()
            ImportedTrack(
                id = uri.toString(),
                title = title,
                artist = artist,
                album = album,
                durationMs = duration,
                sourceUri = uri.toString(),
                mimeType = mime,
                sizeBytes = size
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun importUris(context: Context, uris: List<Uri>): Pair<List<ImportedTrack>, List<String>> {
        val tracks = mutableListOf<ImportedTrack>()
        val errors = mutableListOf<String>()
        for (uri in uris) {
            val track = readMetadata(context, uri)
            if (track != null) tracks += track else errors += uri.toString()
        }
        return tracks to errors
    }

    fun duplicateKey(track: ImportedTrack): String =
        "${track.title.lowercase()}|${track.artist.lowercase()}|${track.sizeBytes ?: 0L}"
}
