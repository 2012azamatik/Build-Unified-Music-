package com.anyclaw.unifiedmusic

import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PlayerAccent = Color(0xFFBD9AFF)
private val PlayerSurface = Color(0xFF211D30)
private val PlayerSecondary = Color(0xFFB8B1C8)

@Composable
fun NativePlayerScreen(onBack: () -> Unit) {

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var controller by remember {
        mutableStateOf<MediaController?>(null)
    }

    var error by remember {
        mutableStateOf<String?>(null)
    }

    var url by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("Выбери музыку") }
    var artist by remember { mutableStateOf("Unified Music") }

    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }

    var volume by remember { mutableStateOf(1f) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatMode by remember {
        mutableStateOf(Player.REPEAT_MODE_OFF)
    }

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }

    var currentIndex by remember { mutableStateOf(0) }
    var queue by remember {
        mutableStateOf<List<MediaItem>>(emptyList())
    }

    var artwork by remember {
        mutableStateOf<ByteArray?>(null)
    }

    var showQueue by remember { mutableStateOf(false) }
    var showLink by remember { mutableStateOf(false) }
    var loadingFiles by remember { mutableStateOf(false) }

    // Подключение к фоновому сервису
    DisposableEffect(context) {

        val token = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )

        val future = MediaController.Builder(context, token)
            .buildAsync()

        var disposed = false

        future.addListener(
            {
                if (!disposed) {
                    try {
                        controller = future.get()
                    } catch (_: Exception) {
                        error = "Не удалось подключиться к проигрывателю"
                    }
                }
            },
            ContextCompat.getMainExecutor(context)
        )

        onDispose {
            disposed = true
            MediaController.releaseFuture(future)
        }
    }

    // Обновление информации о треке
    DisposableEffect(controller) {

        val player = controller

        fun refresh() {
            if (player == null) return

            val metadata = player.mediaMetadata
            val item = player.currentMediaItem

            title = metadata.title?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: item?.mediaId?.takeIf { it.isNotBlank() }
                ?: "Выбери музыку"

            artist = metadata.artist?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: if (item == null) {
                    "Unified Music"
                } else {
                    "Неизвестный исполнитель"
                }

            artwork = metadata.artworkData

            playing = player.playWhenReady &&
                    player.playbackState != Player.STATE_ENDED &&
                    player.playbackState != Player.STATE_IDLE

            buffering = player.playbackState ==
                    Player.STATE_BUFFERING

            shuffle = player.shuffleModeEnabled
            repeatMode = player.repeatMode
            currentIndex = player.currentMediaItemIndex
            volume = player.volume

            queue = List(player.mediaItemCount) { index ->
                player.getMediaItemAt(index)
            }

            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
        }

        val listener = object : Player.Listener {

            override fun onEvents(
                player: Player,
                events: Player.Events
            ) {
                refresh()
            }

            override fun onPlayerError(
                exception: PlaybackException
            ) {
                error = when (exception.errorCode) {

                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
                        "Нет подключения к интернету"

                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                        "Сервер слишком долго не отвечает"

                    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                        "Аудиофайл не найден"

                    PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                        "Нет доступа к аудиофайлу"

                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                        "Сервер не разрешил воспроизведение"

                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                        "Неподдерживаемый формат аудио"

                    else ->
                        "Не удалось воспроизвести трек"
                }
            }
        }

        player?.addListener(listener)
        refresh()

        onDispose {
            player?.removeListener(listener)
        }
    }

    // Обновление ползунка воспроизведения
    LaunchedEffect(controller) {
        val player = controller ?: return@LaunchedEffect

        while (true) {
            if (!dragging) {
                position = player.currentPosition.coerceAtLeast(0L)
                duration = player.duration.coerceAtLeast(0L)
            }

            delay(300)
        }
    }

    // Загрузка встроенной обложки
    val cover by produceState<androidx.compose.ui.graphics.ImageBitmap?>(
        initialValue = null,
        key1 = artwork
    ) {
        value = null

        val bytes = artwork ?: return@produceState

        value = withContext(Dispatchers.Default) {
            runCatching {
                val bounds = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }

                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size, bounds
                )

                var sample = 1

                while (
                    bounds.outWidth / sample > 1200 ||
                    bounds.outHeight / sample > 1200
                ) {
                    sample *= 2
                }

                val options = BitmapFactory.Options().apply {
                    inSampleSize = sample
                }

                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size, options
                )?.asImageBitmap()
            }.getOrNull()
        }
    }

    fun playItems(items: List<MediaItem>) {
        val player = controller ?: return
        if (items.isEmpty()) return

        error = null
        dragging = false
        position = 0L

        player.setMediaItems(items)
        player.prepare()
        player.play()
    }

    // Выбор нескольких аудиофайлов
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->

        if (uris.isNotEmpty()) {
            scope.launch {

                loadingFiles = true

                try {
                    val items = withContext(Dispatchers.IO) {

                        uris.distinct().map { uri ->

                            runCatching {
                                context.contentResolver
                                    .takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    )
                            }

                            val fileName = runCatching {
                                context.contentResolver.query(
                                    uri,
                                    arrayOf(OpenableColumns.DISPLAY_NAME),
                                    null,
                                    null,
                                    null
                                )?.use { cursor ->
                                    if (cursor.moveToFirst()) {
                                        cursor.getString(0)
                                    } else {
                                        null
                                    }
                                }
                            }.getOrNull()
                                ?: uri.lastPathSegment
                                ?: "Аудиотрек"

                            MediaItem.Builder()
                                .setUri(uri)
                                .setMediaId(
                                    fileName.substringBeforeLast(".")
                                )
                                .build()
                        }
                    }

                    playItems(items)

                } catch (_: Exception) {
                    error = "Не удалось открыть выбранные файлы"
                } finally {
                    loadingFiles = false
                }
            }
        }
    }

    PlayerExtrasOverlay(player = controller)
    val hasTrack = queue.isNotEmpty()

    val progress = if (duration > 0L) {
        (position.toFloat() / duration.toFloat())
            .coerceIn(0f, 1f)
    } else {
        0f
    }

    val sliderColors = SliderDefaults.colors(
        thumbColor = PlayerAccent,
        activeTrackColor = PlayerAccent,
        inactiveTrackColor = Color(0xFF494057)
    )

    val targetTopColor = remember(artwork) { extractDominantBgColor(artwork) }
    val animatedTopColor by animateColorAsState(
        targetValue = targetTopColor,
        animationSpec = tween(durationMillis = 600),
        label = "playerBgTop"
    )
    val animatedMidColor by animateColorAsState(
        targetValue = targetTopColor.copy(
            red = targetTopColor.red * 0.45f,
            green = targetTopColor.green * 0.45f,
            blue = targetTopColor.blue * 0.45f
        ),
        animationSpec = tween(durationMillis = 600),
        label = "playerBgMid"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        animatedTopColor,
                        animatedMidColor,
                        Color(0xFF0D0C13)
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {

        // Верхняя панель
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            IconButton(onClick = onBack) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = "Свернуть",
                    tint = Color.White,
                    modifier = Modifier.size(32.dp)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "СЕЙЧАС ИГРАЕТ",
                    fontSize = 11.sp,
                    color = PlayerSecondary,
                    letterSpacing = 2.sp
                )

                Text(
                    "Unified Music",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            IconButton(
                onClick = { showQueue = true }
            ) {
                Icon(
                    Icons.Default.QueueMusic,
                    contentDescription = "Очередь",
                    tint = Color.White
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Обложка альбома
        Box(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF56328A),
                            Color(0xFF9063D3),
                            Color(0xFF385E8B)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {

            val image = cover

            if (image != null) {

                Image(
                    bitmap = image,
                    contentDescription = "Обложка альбома",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

            } else {

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(105.dp)
                    )

                    Spacer(Modifier.height(16.dp))

                    Text(
                        "Unified Music",
                        color = Color.White,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (buffering || loadingFiles) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.size(48.dp)
                )
            }
        }

        Spacer(Modifier.height(26.dp))

        // Информация о композиции
        Text(
            text = title,
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(5.dp))

        Text(
            text = artist,
            color = PlayerSecondary,
            fontSize = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))

        // Ползунок воспроизведения
        Slider(
            value = if (dragging) dragValue else progress,
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                val target = (dragValue * duration).toLong()
                controller?.seekTo(target)
                position = target
                dragging = false
            },
            enabled = duration > 0L &&
                    controller?.isCurrentMediaItemSeekable == true,
            colors = sliderColors,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {

            Text(
                playerTime(
                    if (dragging) {
                        (dragValue * duration).toLong()
                    } else {
                        position
                    }
                ),
                color = PlayerSecondary,
                fontSize = 13.sp
            )

            Text(
                if (duration > 0L) playerTime(duration) else "--:--",
                color = PlayerSecondary,
                fontSize = 13.sp
            )
        }

        Spacer(Modifier.height(14.dp))

        // Основные кнопки
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {

            // Случайный порядок
            IconButton(
                onClick = {
                    controller?.shuffleModeEnabled = !shuffle
                },
                enabled = hasTrack
            ) {
                Icon(
                    Icons.Default.Shuffle,
                    contentDescription = "Перемешать",
                    tint = if (shuffle) {
                        PlayerAccent
                    } else {
                        PlayerSecondary
                    },
                    modifier = Modifier.size(25.dp)
                )
            }

            // Предыдущий трек
            IconButton(
                onClick = {
                    controller?.seekToPrevious()
                },
                enabled = hasTrack
            ) {
                Icon(
                    Icons.Default.SkipPrevious,
                    contentDescription = "Предыдущий трек",
                    tint = Color.White,
                    modifier = Modifier.size(39.dp)
                )
            }

            // Главная кнопка
            Surface(
                modifier = Modifier.size(76.dp),
                shape = CircleShape,
                color = PlayerAccent
            ) {
                IconButton(
                    onClick = {

                        val player = controller
                            ?: return@IconButton

                        if (playing) {
                            player.pause()
                        } else {

                            if (
                                player.playbackState ==
                                Player.STATE_ENDED
                            ) {
                                player.seekToDefaultPosition(0)
                            }

                            if (
                                player.playbackState ==
                                Player.STATE_IDLE
                            ) {
                                player.prepare()
                            }

                            error = null
                            player.play()
                        }
                    },
                    enabled = hasTrack,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = if (playing) {
                            Icons.Default.Pause
                                                    } else {
                            Icons.Default.PlayArrow
                        },
                        contentDescription = if (playing) "Пауза" else "Воспроизвести",
                        tint = Color(0xFF241438),
                        modifier = Modifier.size(43.dp)
                    )
                }
            }

            IconButton(
                onClick = {
                    controller?.let { p ->
                        if (p.hasNextMediaItem()) p.seekToNextMediaItem()
                    }
                },
                enabled = hasTrack
            ) {
                Icon(Icons.Default.SkipNext, contentDescription = "Следующий трек", tint = Color.White, modifier = Modifier.size(39.dp))
            }

            IconButton(
                onClick = {
                    controller?.repeatMode = when (repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                },
                enabled = hasTrack
            ) {
                Icon(
                    imageVector = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    contentDescription = "Повтор",
                    tint = if (repeatMode == Player.REPEAT_MODE_OFF) PlayerSecondary else PlayerAccent,
                    modifier = Modifier.size(25.dp)
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.VolumeDown, contentDescription = "Тише", tint = PlayerSecondary)
            Slider(
                value = volume.coerceIn(0f, 1f),
                onValueChange = { volume = it; controller?.volume = it },
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                colors = sliderColors
            )
            Icon(Icons.Default.VolumeUp, contentDescription = "Громче", tint = PlayerSecondary)
        }

        Spacer(Modifier.height(18.dp))

        Button(
            onClick = { picker.launch(arrayOf("audio/*")) },
            enabled = controller != null && !loadingFiles,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PlayerAccent, contentColor = Color(0xFF241438))
        ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text(text = if (loadingFiles) "Загрузка..." else "Выбрать музыку с телефона", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        Spacer(Modifier.height(12.dp))

        OutlinedButton(
            onClick = { showLink = true },
            enabled = controller != null,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(18.dp)
        ) {
            Icon(Icons.Default.Link, contentDescription = null, tint = PlayerAccent)
            Spacer(Modifier.width(10.dp))
            Text("Воспроизвести по ссылке", color = PlayerAccent)
        }

        Spacer(Modifier.height(12.dp))

        OutlinedButton(
            onClick = { showQueue = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.QueueMusic, contentDescription = null, tint = PlayerAccent)
            Spacer(Modifier.width(10.dp))
            Text("Очередь: ${queue.size}", color = PlayerAccent)
        }

        error?.let { message ->
            Spacer(Modifier.height(16.dp))
            Surface(color = Color(0xFF51252F), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Text(text = message, color = Color(0xFFFFB1C1), modifier = Modifier.padding(16.dp), textAlign = TextAlign.Center)
            }
        }

        Spacer(Modifier.height(32.dp))
    }
        if (showLink) {
        AlertDialog(
            onDismissRequest = { showLink = false },
            containerColor = PlayerSurface,
            title = { Text("Ссылка на музыку", color = Color.White) },
            text = {
                Column {
                    Text("Введи прямую HTTPS-ссылку на аудиофайл", color = PlayerSecondary)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("https://example.com/music.mp3") },
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = Uri.parse(url.trim())
                    if (uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
                        val item = MediaItem.Builder().setUri(uri).setMediaId("Аудио по ссылке").build()
                        playItems(listOf(item))
                        showLink = false
                        url = ""
                    } else {
                        error = "Нужна правильная HTTPS-ссылка"
                        showLink = false
                    }
                }) { Text("Слушать", color = PlayerAccent) }
            },
            dismissButton = {
                TextButton(onClick = { showLink = false }) { Text("Отмена", color = PlayerSecondary) }
            }
        )
    }

    if (showQueue) {
        AlertDialog(
            onDismissRequest = { showQueue = false },
            containerColor = PlayerSurface,
            title = { Text("Очередь воспроизведения", color = Color.White, fontSize = 20.sp) },
            text = {
                if (queue.isEmpty()) {
                    Text("Добавь музыку с телефона", color = PlayerSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(queue) { index, item ->
                            val selected = index == currentIndex
                            val trackTitle = item.mediaMetadata.title?.toString() ?: item.mediaId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) Color(0xFF493366) else Color(0xFF30283E))
                                    .clickable {
                                        controller?.let { p ->
                                            p.seekToDefaultPosition(index)
                                            if (p.playbackState == Player.STATE_IDLE) p.prepare()
                                            error = null
                                            p.play()
                                        }
                                        showQueue = false
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (selected && playing) Icons.Default.Equalizer else Icons.Default.MusicNote,
                                    contentDescription = null,
                                    tint = PlayerAccent
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = if (selected) title else trackTitle,
                                    color = if (selected) PlayerAccent else Color.White,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQueue = false }) { Text("Закрыть", color = PlayerAccent) }
            }
        )
    }
}

private fun playerTime(milliseconds: Long): String {
    val total = milliseconds.coerceAtLeast(0L) / 1000L
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total % 60L
    return if (hours > 0L) {
        java.lang.String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        java.lang.String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}

private fun extractDominantBgColor(bytes: ByteArray?): Color {
    val defaultColor = Color(0xFF302044)
    if (bytes == null || bytes.isEmpty()) return defaultColor
    return runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return defaultColor
        var bestScore = -1f
        var bestColor = defaultColor
        val hsv = FloatArray(3)
        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                val pixel = bmp.getPixel(x, y)
                android.graphics.Color.colorToHSV(pixel, hsv)
                val sat = hsv[1]
                val valBr = hsv[2]
                if (valBr in 0.15f..0.90f) {
                    val score = sat * 2f + (1f - kotlin.math.abs(valBr - 0.5f))
                    if (score > bestScore) {
                        bestScore = score
                        hsv[2] = (valBr * 0.42f).coerceIn(0.14f, 0.34f)
                        hsv[1] = (sat * 0.85f).coerceIn(0.25f, 0.85f)
                        bestColor = Color(android.graphics.Color.HSVToColor(hsv))
                    }
                }
            }
        }
        bmp.recycle()
        bestColor
    }.getOrDefault(defaultColor)
}
