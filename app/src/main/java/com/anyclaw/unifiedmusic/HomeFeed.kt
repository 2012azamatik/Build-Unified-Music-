package com.anyclaw.unifiedmusic

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.anyclaw.unifiedmusic.data.yandex.YandexMusicApi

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
import com.anyclaw.unifiedmusic.data.player.SavedTrack
import com.anyclaw.unifiedmusic.data.player.SavedTrackStore

const val FAVORITES = "Любимое"

fun favoritesList(store: UnifiedPlaylistStore): UnifiedPlaylist =
    store.getAll().firstOrNull { it.title == FAVORITES } ?: store.createPlaylist(FAVORITES)

@Composable
fun FavoriteButton(track: YandexTrack) {
    val context = LocalContext.current
    val store = remember { SavedTrackStore(context) }
    val savedTrack = remember(track.id, track.title, track.artist, track.durationMs, track.coverUrl) {
        SavedTrack.fromYandexTrack(track)
    }
    var liked by remember(savedTrack.key) { mutableStateOf(store.containsTrack(savedTrack)) }
    IconButton(onClick = {
        liked = store.toggleTrack(savedTrack)
    }, modifier = Modifier.size(36.dp)) {
        Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Избранное",
            tint = Color(0xFFFF85AD))
    }
}

private val coverCache = mutableMapOf<String, ImageBitmap>()

@Composable
private fun Cover(url: String?, api: YandexMusicApi?, modifier: Modifier) {
    val image by produceState(coverCache[url], url, api) {
        if (value == null && url != null && api != null) {
            value = runCatching {
                api.downloadCoverBytes(url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size).asImageBitmap() }
            }.getOrNull()?.also { coverCache[url] = it }
        }
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x33FFFFFF)), Alignment.Center) {
        val bitmap = image
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Default.MusicNote, null, tint = Color.White)
    }
}

@Composable
private fun Tile(title: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.height(40.dp).clip(shape).background(Color(0x1FFFFFFF)).glassEdge(shape)
        .clickable(onClick = onClick).padding(horizontal = 14.dp), Alignment.Center) {
        Text(title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Header(title: String) =
    Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Shelf(title: String, tracks: List<YandexTrack>, api: YandexMusicApi?, onTrack: (YandexTrack) -> Unit) {
    if (tracks.isEmpty()) return
    Header(title)
    Spacer(Modifier.height(10.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tracks.take(20)) { t ->
            Column(Modifier.width(140.dp).clickable { onTrack(t) }) {
                Cover(t.coverUrl, api, Modifier.size(140.dp))
                Text(t.title, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artist, color = Color.Gray, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun HomeFeed(modifier: Modifier, playlists: List<UnifiedPlaylist>, api: YandexMusicApi?,
             liked: List<YandexTrack>, chart: List<YandexTrack>, onTrack: (YandexTrack) -> Unit,
             wave: @Composable () -> Unit, onFavorites: () -> Unit, onDownloads: () -> Unit,
             onChart: () -> Unit, onYoutube: () -> Unit, onPlaylist: (String) -> Unit,
             onNewPlaylist: () -> Unit) {
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Tile("♥ Любимое", Modifier, onFavorites) }
                item { Tile("↓ Скачанное", Modifier, onDownloads) }
                item { Tile("Чарт", Modifier, onChart) }
                item { Tile("YouTube", Modifier, onYoutube) }
            }
        }
        item { wave() }
        if (liked.isNotEmpty()) item { Header("Быстрый выбор") }
        items(liked.take(4)) { t ->
            Row(Modifier.fillMaxWidth().clickable { onTrack(t) }, verticalAlignment = Alignment.CenterVertically) {
                Cover(t.coverUrl, api, Modifier.size(54.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(t.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = Color.Gray, fontSize = 13.sp, maxLines = 1)
                }
                FavoriteButton(t)
            }
        }
        item { Column { Shelf("Вам нравится", liked.drop(4), api, onTrack) } }
        item { Column { Shelf("Чарт", chart, api, onTrack) } }
        item { Header("Ваши плейлисты") }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Tile("＋ Новый", Modifier, onNewPlaylist) }
                items(playlists.filter { it.title != FAVORITES }) { p ->
                    Column(Modifier.width(140.dp).clickable { onPlaylist(p.id) }) {
                        Cover(p.tracks.firstOrNull()?.coverUrl, api, Modifier.size(140.dp))
                        Text(p.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
