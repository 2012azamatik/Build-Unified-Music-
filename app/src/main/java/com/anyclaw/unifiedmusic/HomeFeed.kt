package com.anyclaw.unifiedmusic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylist
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylistStore
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack

const val FAVORITES = "Любимое"

fun favoritesList(store: UnifiedPlaylistStore): UnifiedPlaylist =
    store.getAll().firstOrNull { it.title == FAVORITES } ?: store.createPlaylist(FAVORITES)

@Composable
fun FavoriteButton(track: YandexTrack) {
    val context = LocalContext.current
    val store = remember { UnifiedPlaylistStore(context) }
    var liked by remember(track.id) {
        mutableStateOf(store.getAll().any { p -> p.title == FAVORITES && p.tracks.any { it.id == track.id } })
    }
    IconButton(onClick = {
        val list = favoritesList(store)
        if (liked) store.removeTrack(list.id, track.id) else store.mergeTracksInto(list.id, listOf(track))
        liked = !liked
    }, modifier = Modifier.size(36.dp)) {
        Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Любимое",
            tint = Color(0xFFFF85AD))
    }
}

@Composable
private fun Tile(title: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(64.dp).clip(RoundedCornerShape(14.dp))
        .background(Brush.linearGradient(listOf(color, Color(0xFF211D2D))))
        .clickable(onClick = onClick).padding(14.dp), contentAlignment = Alignment.CenterStart) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun HomeFeed(modifier: Modifier, playlists: List<UnifiedPlaylist>, wave: @Composable () -> Unit,
             onFavorites: () -> Unit, onDownloads: () -> Unit, onChart: () -> Unit,
             onYoutube: () -> Unit, onPlaylist: (String) -> Unit, onNewPlaylist: () -> Unit) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("♥ Любимое", Color(0xFFB0336B), Modifier.weight(1f), onFavorites)
                Tile("↓ Скачанное", Color(0xFF2E7D6B), Modifier.weight(1f), onDownloads)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Чарт", Color(0xFF8A5A20), Modifier.weight(1f), onChart)
                Tile("YouTube", Color(0xFF9B2F35), Modifier.weight(1f), onYoutube)
            }
        }
        item { wave() }
        item { Text("Плейлисты", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Tile("＋ Новый", Color(0xFF4C2B73), Modifier.width(130.dp), onNewPlaylist) }
                items(playlists.filter { it.title != FAVORITES }) { p ->
                    Tile("${p.title} (${p.tracks.size})", Color(0xFF34508F), Modifier.width(150.dp)) {
                        onPlaylist(p.id)
                    }
                }
            }
        }
    }
}
