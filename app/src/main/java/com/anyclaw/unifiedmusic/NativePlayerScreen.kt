package com.anyclaw.unifiedmusic

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.anyclaw.unifiedmusic.data.player.SavedTrackStore
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylistStore
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PlayerAccent = Color(0xFFC29AFF)
private val PlayerSurface = Color(0xFF211D30)
private val PlayerSecondary = Color(0xFFB8B1C8)

@Composable
fun NativePlayerScreen(controller: MediaController?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var speed by remember { mutableFloatStateOf(1f) }

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var volume by remember { mutableFloatStateOf(1f) }

    var showQueueDialog by remember { mutableStateOf(false) }
    var showLyricsScreen by remember { mutableStateOf(false) }
    var queueFilter by remember { mutableStateOf("") }
    var likedTick by remember { mutableIntStateOf(0) }

    val savedStore = remember { SavedTrackStore(context) }
    val mixStore = remember { UnifiedPlaylistStore(context) }

    fun refreshFromPlayer(p: Player?) {
        val player = p ?: return
        currentIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        queue = List(player.mediaItemCount) { player.getMediaItemAt(it) }
        playing = player.isPlaying
        buffering = player.playbackState == Player.STATE_BUFFERING
        shuffle = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        speed = player.playbackParameters.speed
        volume = player.volume.coerceIn(0f, 1f)
        if (!dragging) position = player.currentPosition.coerceAtLeast(0L)
        duration = player.duration.coerceAtLeast(0L)
    }

    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                refreshFromPlayer(player)
            }

            override fun onPlayerError(error: PlaybackException) {
                refreshFromPlayer(controller)
            }
        }
        controller?.addListener(listener)
        refreshFromPlayer(controller)
        onDispose { controller?.removeListener(listener) }
    }

    LaunchedEffect(controller) {
        val player = controller ?: return@LaunchedEffect
        while (true) {
            if (!dragging) position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            playing = player.isPlaying
            buffering = player.playbackState == Player.STATE_BUFFERING
            delay(250L)
        }
    }

    val currentItem = queue.getOrNull(currentIndex)
    val title = currentItem?.mediaMetadata?.title?.toString()?.takeIf { it.isNotBlank() }
        ?: currentItem?.mediaId?.takeIf { it.isNotBlank() }
        ?: "Выбери музыку"
    val artist = currentItem?.mediaMetadata?.artist?.toString()?.takeIf { it.isNotBlank() }
        ?: if (currentItem == null) "Muzon" else "Неизвестный исполнитель"
    val artworkUrl = currentItem?.mediaMetadata?.artworkUri?.toString()
    val artworkBytes = currentItem?.mediaMetadata?.artworkData

    val cover by produceState<ImageBitmap?>(initialValue = null, artworkBytes, artworkUrl, currentIndex) {
        value = artworkBytes?.let { decodePlayerArtwork(it) }
        if (value == null && !artworkUrl.isNullOrBlank()) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = java.net.URL(artworkUrl).openConnection().apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                    }
                    val bytes = conn.inputStream.use { it.readBytes() }
                    decodePlayerArtwork(bytes)
                }.getOrNull()
            }
        }
    }

    val liked = remember(currentItem, likedTick) {
        currentItem?.let { savedStore.contains(it) } ?: false
    }

    val progress = if (duration > 0L) (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
    val gradientColors = listOf(Color(0xFF4D3173), Color(0xFF231B36), Color(0xFF0D0C13))

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(gradientColors))
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Свернуть", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("СЕЙЧАС ИГРАЕТ", color = PlayerSecondary, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold)
                Text("Muzon", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            IconButton(onClick = { queueFilter = ""; showQueueDialog = true }) {
                Icon(Icons.Default.QueueMusic, contentDescription = "Открыть очередь", tint = Color.White, modifier = Modifier.size(26.dp))
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF56328A), Color(0xFF8D5FD3), Color(0xFF345D85)))),
            contentAlignment = Alignment.Center
        ) {
            val image = cover
            if (image != null) {
                Image(bitmap = image, contentDescription = "Обложка", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(110.dp))
            }
            if (buffering) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(46.dp))
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(artist, color = PlayerSecondary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = {
                val item = controller?.currentMediaItem ?: return@IconButton
                savedStore.toggle(item)
                likedTick++
                Toast.makeText(context, if (!liked) "Добавлено в избранное" else "Убрано из избранного", Toast.LENGTH_SHORT).show()
            }) {
                Icon(
                    imageVector = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = "Избранное",
                    tint = if (liked) Color(0xFFFF85AD) else Color.White,
                    modifier = Modifier.size(27.dp)
                )
            }
            IconButton(onClick = {
                val shareText = if (artist.isNotBlank()) "$artist — $title" else title
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareText)
                }
                context.startActivity(Intent.createChooser(send, "Поделиться треком"))
            }) {
                Icon(Icons.Default.Share, contentDescription = "Поделиться", tint = PlayerSecondary, modifier = Modifier.size(23.dp))
            }
        }

        Slider(
            value = if (dragging) dragValue else progress,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = {
                val target = (dragValue * duration.toFloat()).toLong()
                controller?.seekTo(target.coerceAtLeast(0L))
                position = target.coerceAtLeast(0L)
                dragging = false
            },
            enabled = controller != null && duration > 0L && controller.isCurrentMediaItemSeekable,
            colors = SliderDefaults.colors(thumbColor = PlayerAccent, activeTrackColor = PlayerAccent, inactiveTrackColor = Color(0xFF4A425A)),
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val shownPos = if (dragging) (dragValue * duration.toFloat()).toLong() else position
            Text(formatTime(shownPos), color = PlayerSecondary, fontSize = 12.sp)
            Text(if (duration > 0L) formatTime(duration) else "--:--", color = PlayerSecondary, fontSize = 12.sp)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { controller?.let { it.shuffleModeEnabled = !shuffle; shuffle = it.shuffleModeEnabled } }, enabled = queue.isNotEmpty()) {
                Icon(Icons.Default.Shuffle, contentDescription = "Перемешать", tint = if (shuffle) PlayerAccent else PlayerSecondary, modifier = Modifier.size(26.dp))
            }
            IconButton(onClick = {
                controller?.let { player ->
                    if (player.hasPreviousMediaItem() || player.currentPosition > 3000L) player.seekToPrevious()
                    else player.seekToDefaultPosition(0)
                }
            }, enabled = queue.isNotEmpty()) {
                Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий", tint = Color.White, modifier = Modifier.size(38.dp))
            }
            Surface(
                modifier = Modifier.size(78.dp),
                shape = CircleShape,
                color = PlayerAccent
            ) {
                IconButton(
                    onClick = {
                        val player = controller ?: return@IconButton
                        if (player.playWhenReady || player.isPlaying) {
                            player.pause()
                        } else {
                            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition(0)
                            if (player.playbackState == Player.STATE_IDLE) player.prepare()
                            player.play()
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    enabled = controller != null && (queue.isNotEmpty() || currentItem != null)
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (playing) "Пауза" else "Играть",
                        tint = Color(0xFF1E1230),
                        modifier = Modifier.size(44.dp)
                    )
                }
            }
            IconButton(onClick = {
                controller?.let { player ->
                    if (player.hasNextMediaItem()) player.seekToNextMediaItem() else player.seekToDefaultPosition(0)
                }
            }, enabled = queue.isNotEmpty()) {
                Icon(Icons.Default.SkipNext, contentDescription = "Следующий", tint = Color.White, modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = {
                controller?.let { player ->
                    val next = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    player.repeatMode = next
                    repeatMode = next
                    val label = when (next) {
                        Player.REPEAT_MODE_ALL -> "Повтор очереди"
                        Player.REPEAT_MODE_ONE -> "Повтор трека"
                        else -> "Без повтора"
                    }
                    Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
                }
            }) {
                Icon(
                    imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    contentDescription = "Режим повтора",
                    tint = if (repeatMode == Player.REPEAT_MODE_OFF) PlayerSecondary else PlayerAccent,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PlayerExtrasOverlay(player = controller)
            Surface(
                onClick = {
                    val speeds = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 0.75f)
                    val next = speeds.firstOrNull { it > speed + 0.01f } ?: speeds.first()
                    speed = next
                    controller?.setPlaybackSpeed(next)
                    PlayerSettings.setPlaybackSpeed(context, next)
                },
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC211D2D)
            ) {
                Text(
                    text = String.format(Locale.ROOT, "%.2f×", speed).replace(".00", "").replace(".0", ""),
                    color = PlayerAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 15.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.VolumeDown, contentDescription = null, tint = PlayerSecondary, modifier = Modifier.size(20.dp))
            Slider(
                value = volume,
                onValueChange = { volume = it; controller?.volume = it },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                colors = SliderDefaults.colors(thumbColor = PlayerAccent, activeTrackColor = PlayerAccent, inactiveTrackColor = Color(0xFF3C354B))
            )
            Icon(Icons.Default.VolumeUp, contentDescription = null, tint = PlayerSecondary, modifier = Modifier.size(20.dp))
        }

        OutlinedButton(
            onClick = { queueFilter = ""; showQueueDialog = true },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            shape = RoundedCornerShape(16.dp)
        ) {
            Icon(Icons.Default.QueueMusic, contentDescription = null, tint = PlayerAccent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Очередь (${queue.size})", color = PlayerAccent, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = { showLyricsScreen = true },
            enabled = currentItem != null,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PlayerAccent, contentColor = Color(0xFF1E1230))
        ) {
            Icon(Icons.Default.Lyrics, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Текст песни", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(14.dp))
    }

    if (showLyricsScreen) {
        LyricsScreen(player = controller, onClose = { showLyricsScreen = false })
    }

    if (showQueueDialog) {
        Dialog(onDismissRequest = { showQueueDialog = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = 650.dp),
                shape = RoundedCornerShape(26.dp),
                color = PlayerSurface
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Очередь воспроизведения", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text("${queue.size} трек(ов)", color = PlayerSecondary, fontSize = 12.sp)
                        }
                        IconButton(onClick = { showQueueDialog = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = Color.White)
                        }
                    }

                    OutlinedTextField(
                        value = queueFilter,
                        onValueChange = { queueFilter = it },
                        singleLine = true,
                        placeholder = { Text("Поиск по очереди", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(19.dp)) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        shape = RoundedCornerShape(14.dp)
                    )

                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            val player = controller ?: return@TextButton
                            if (queue.size < 2) return@TextButton
                            val current = player.currentMediaItem
                            val currentPos = player.currentPosition.coerceAtLeast(0L)
                            val others = queue.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
                            val reordered = listOfNotNull(current) + others
                            player.setMediaItems(reordered, 0, currentPos)
                            Toast.makeText(context, "Порядок очереди перемешан", Toast.LENGTH_SHORT).show()
                        }) { Text("Перемешать", color = PlayerAccent, fontSize = 12.sp) }

                        TextButton(onClick = {
                            val player = controller ?: return@TextButton
                            val current = player.currentMediaItem
                            val currentPos = player.currentPosition.coerceAtLeast(0L)
                            val unique = queue.distinctBy { item -> item.mediaId.ifBlank { item.localConfiguration?.uri.toString() } }
                            if (unique.size == queue.size) {
                                Toast.makeText(context, "Дубликатов нет", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            val newIndex = (current?.let { item -> unique.indexOfFirst { it === item || it.mediaId == item.mediaId } } ?: 0).coerceAtLeast(0)
                            player.setMediaItems(unique, newIndex, currentPos)
                            Toast.makeText(context, "Дубликаты удалены", Toast.LENGTH_SHORT).show()
                        }) { Text("Убрать дубли", color = PlayerAccent, fontSize = 12.sp) }

                        TextButton(onClick = {
                            if (queue.isEmpty()) return@TextButton
                            val tracks = queue.map { item ->
                                YandexTrack(
                                    id = item.mediaId.removePrefix("yandex:"),
                                    title = item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: item.mediaId,
                                    artist = item.mediaMetadata.artist?.toString() ?: "Неизвестный исполнитель",
                                    albumId = null,
                                    durationMs = item.mediaMetadata.extras?.getLong("durationMs", 0L) ?: 0L,
                                    coverUrl = item.mediaMetadata.artworkUri?.toString()
                                )
                            }
                            val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
                            mixStore.createPlaylist("Очередь ($stamp)", tracks)
                            Toast.makeText(context, "Очередь сохранена в «Мои миксы»", Toast.LENGTH_SHORT).show()
                        }) { Text("В микс", color = PlayerAccent, fontSize = 12.sp) }
                    }

                    val filtered = queue.withIndex().filter { (_, item) ->
                        val q = queueFilter.trim()
                        q.isBlank() || item.mediaMetadata.title?.toString().orEmpty().contains(q, ignoreCase = true) ||
                            item.mediaMetadata.artist?.toString().orEmpty().contains(q, ignoreCase = true)
                    }

                    if (filtered.isEmpty()) {
                        Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                            Text(if (queue.isEmpty()) "Очередь пуста" else "Ничего не найдено", color = PlayerSecondary)
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            itemsIndexed(filtered, key = { _, pair -> pair.index }) { _, pair ->
                                val index = pair.index
                                val item = pair.value
                                val isCurrent = index == currentIndex
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isCurrent) Color(0xFF47325F) else Color(0xFF2A2436)
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(
                                            modifier = Modifier.weight(1f).clickable {
                                                controller?.let { player ->
                                                    player.seekToDefaultPosition(index)
                                                    player.play()
                                                }
                                            }.padding(4.dp)
                                        ) {
                                            Text(
                                                text = (if (isCurrent) "▶ " else "") + (item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: item.mediaId),
                                                color = if (isCurrent) PlayerAccent else Color.White,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                fontSize = 14.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(item.mediaMetadata.artist?.toString().orEmpty(), color = PlayerSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = { controller?.moveMediaItem(index, index - 1) }, enabled = index > 0, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Default.ArrowUpward, contentDescription = "Выше", tint = if (index > 0) PlayerSecondary else PlayerSecondary.copy(alpha = 0.25f), modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { controller?.moveMediaItem(index, index + 1) }, enabled = index < queue.lastIndex, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Default.ArrowDownward, contentDescription = "Ниже", tint = if (index < queue.lastIndex) PlayerSecondary else PlayerSecondary.copy(alpha = 0.25f), modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = {
                                            val player = controller ?: return@IconButton
                                            if (player.mediaItemCount > 1) player.removeMediaItem(index)
                                            else Toast.makeText(context, "В очереди должен остаться хотя бы один трек", Toast.LENGTH_SHORT).show()
                                        }, modifier = Modifier.size(32.dp)) {
                                            Icon(Icons.Default.Close, contentDescription = "Удалить из очереди", tint = Color(0xFFFF85AD), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun decodePlayerArtwork(bytes: ByteArray): ImageBitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
}.getOrNull()

private fun formatTime(milliseconds: Long): String {
    val total = (milliseconds.coerceAtLeast(0L)) / 1000L
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total % 60L
    return if (hours > 0L) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
}
