package com.anyclaw.unifiedmusic.data.import

import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyPlaylist
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTrack

object SpotifyImporter {

    fun toImportedTrack(track: SpotifyTrack): ImportedTrack =
        ImportedTrack(
            id = "spotify:${track.id}",
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs,
            artworkUri = track.coverUrl
        )

    suspend fun playlists(api: SpotifyApi): List<SpotifyPlaylist> = api.fetchUserPlaylists()

    suspend fun playlistTracks(api: SpotifyApi, playlistId: String): List<ImportedTrack> =
        api.fetchPlaylistTracks(playlistId).map(::toImportedTrack)
}
