package com.anyclaw.unifiedmusic.data.import

data class ImportedTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val artworkUri: String? = null,
    val sourceUri: String? = null,
    val mimeType: String? = null,
    val sizeBytes: Long? = null
)

data class ImportedPlaylist(
    val name: String,
    val tracks: List<ImportedTrack>
)

data class ImportResult(
    val imported: Int,
    val skipped: Int,
    val errors: List<String> = emptyList()
)
