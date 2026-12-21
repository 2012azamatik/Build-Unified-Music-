package com.anyclaw.unifiedmusic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay

private val AppBackground = Color(0xFF100E17)
private val Panel = Color(0xFF211D2D)
private val Accent = Color(0xFFC29AFF)
private val TextPrimary = Color(0xFFF8F5FF)
private val TextSecondary = Color(0xFFB6AFC8)
private val BottomPanel = Color(0xFF17141F)
private val PinkAccent = Color(0xFFFF85AD)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = AppBackground,
                    surface = Panel,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppBackground
                ) {
                    UnifiedMusicApp()
                }
            }
        }
    }
}

@Composable
private fun rememberMusicController(): MediaController? {

    val context =
        androidx.compose.ui.platform.LocalContext.current
            .applicationContext

    var controller by remember {
        mutableStateOf<MediaController?>(null)
    }

    DisposableEffect(context) {

        val token = SessionToken(
            context,
            ComponentName(
                context,
                PlaybackService::class.java
            )
        )

        val future = MediaController.Builder(
            context,
            token
        ).buildAsync()

        var disposed = false

        future.addListener(
            {
                if (!disposed) {
                    runCatching {
                        future.get()
                    }.onSuccess {
                        controller = it
                    }.onFailure {
                        Toast.makeText(
                            context,
                            "Ошибка подключения проигрывателя",
                            Toast.LENGTH_SHORT
                        ).show()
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

    return controller
}

@Composable
private fun UnifiedMusicApp() {

    val context =
        androidx.compose.ui.platform.LocalContext.current

    val controller = rememberMusicController()

    val preferences = remember {
        context.getSharedPreferences(
            "unified_music_settings",
            Context.MODE_PRIVATE
        )
    }

    var tab by rememberSaveable {
        mutableStateOf(0)
    }

    var screen by rememberSaveable {
        mutableStateOf("main")
    }

    var query by rememberSaveable {
        mutableStateOf("")
    }

    var onlyFavorites by rememberSaveable {
        mutableStateOf(false)
    }

    var favorites by remember {
        mutableStateOf(
            preferences.getStringSet(
                "favorites",
                emptySet()
            )?.toSet() ?: emptySet<String>()
        )
    }

    var queue by remember {
        mutableStateOf<List<MediaItem>>(emptyList())
    }

    var currentIndex by remember {
        mutableStateOf(-1)
    }

    var currentTitle by remember {
        mutableStateOf("Музыка")
    }

    var currentArtist by remember {
        mutableStateOf("Неизвестный исполнитель")
    }

    var playing by remember {
        mutableStateOf(false)
    }

    var progress by remember {
        mutableStateOf(0f)
    }

    fun changeFavorite(id: String) {

        favorites = if (id in favorites) {
            favorites - id
        } else {
            favorites + id
        }

        preferences.edit()
            .putStringSet("favorites", favorites)
            .apply()
    }

    fun playTrack(index: Int) {

        val player = controller ?: return

        if (index !in 0 until player.mediaItemCount) {
            return
        }

        player.seekToDefaultPosition(index)

        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }

        player.play()
    }

    fun openYandex() {

        runCatching {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://music.yandex.kz/")
            )

            context.startActivity(intent)
            controller?.pause()

        }.onFailure {
            Toast.makeText(
                context,
                "Не удалось открыть Яндекс Музыку",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    DisposableEffect(controller) {

        val player = controller

        fun update() {

            if (player == null) return

            val metadata = player.mediaMetadata

            currentIndex = player.currentMediaItemIndex

            currentTitle = metadata.title
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: player.currentMediaItem?.mediaId
                ?: "Музыка"

            currentArtist = metadata.artist
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: "Неизвестный исполнитель"

            playing = player.isPlaying

            queue = List(player.mediaItemCount) {
                player.getMediaItemAt(it)
            }
        }

        val listener = object : Player.Listener {

            override fun onEvents(
                player: Player,
                events: Player.Events
            ) {
                update()
            }
        }

        player?.addListener(listener)

        update()

        onDispose {
            player?.removeListener(listener)
        }
    }

    LaunchedEffect(controller) {

        val player = controller ?: return@LaunchedEffect

        while (true) {

            val duration = player.duration

            progress = if (duration > 0) {
                (
                    player.currentPosition.toFloat() /
                        duration.toFloat()
                ).coerceIn(0f, 1f)
            } else {
                0f
            }

            delay(500)
        }
    }

    BackHandler(
        enabled = screen != "main" || tab != 0
    ) {
        if (screen != "main") {
            screen = "main"
        } else {
            tab = 0
        }
    }

    if (screen == "player") {

        NativePlayerScreen(
            onBack = {
                screen = "main"
            }
        )

        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF302044),
                        AppBackground,
                        AppBackground
                    )
                )
            )
    ) {

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
        ) {

            Spacer(Modifier.height(24.dp))

            Text(
                text = when (tab) {
                    0 -> "Unified Music"
                    1 -> "Поиск"
                    2 -> "Моя музыка"
                    else -> "Настройки"
                },
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 30.sp
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = when (tab) {
                    0 -> "Твоя музыка. Твои правила."
                    1 -> "Найди любимый трек"
                    2 -> "Треки и избранное"
                    else -> "Управление приложением"
                },
                color = TextSecondary,
                fontSize = 15.sp
            )

            Spacer(Modifier.height(20.dp))

            if (tab == 0) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(125.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFF814BD8),
                                    Color(0xFF513597)
                                )
                            )
                        )
                        .clickable {
                            screen = "player"
                        }
                        .padding(20.dp)
                ) {

                    Column(
                        modifier = Modifier.align(
                            Alignment.CenterStart
                        )
                    ) {

                        Text(
                            text = "Мой плеер",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 23.sp
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = "Добавить музыку",
                            color = Color.White.copy(
                                alpha = 0.85f
                            )
                        )
                    }

                    Icon(
                        imageVector = Icons.Default.PlayCircle,
                        contentDescription = "Открыть плеер",
                        tint = Color.White,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(58.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = { openYandex() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFD600),
                        contentColor = Color.Black
                    )
                ) {

                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null
                    )

                    Spacer(Modifier.width(10.dp))

                    Text(
                        text = "Яндекс Музыка",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                }

                Spacer(Modifier.height(18.dp))

                Text(
                    text = "Очередь воспроизведения",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp
                )

                Spacer(Modifier.height(10.dp))
            }

            if (tab == 1) {

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    placeholder = {
                        Text("Название трека")
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" }
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Очистить"
                                )
                            }
                        }
                    }
                )

                Spacer(Modifier.height(16.dp))
            }

            if (tab == 2) {

                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {

                    FilterChip(
                        selected = !onlyFavorites,
                        onClick = {
                            onlyFavorites = false
                        },
                        label = {
                            Text("Все треки")
                        }
                    )

                    FilterChip(
                        selected = onlyFavorites,
                        onClick = {
                            onlyFavorites = true
                        },
                        label = {
                            Text("Избранное")
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Favorite,
                                contentDescription = null,
                                tint = PinkAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
            if (tab == 3) {

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement =
                        Arrangement.spacedBy(12.dp)
                ) {

                    item {

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = Panel
                        ) {

                            Column(
                                modifier = Modifier.padding(18.dp)
                            ) {

                                Text(
                                    text = "Проигрыватель",
                                    color = Accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.sp
                                )

                                Spacer(Modifier.height(12.dp))

                                Text(
                                    text = "Фоновое воспроизведение",
                                    color = TextPrimary
                                )

                                Spacer(Modifier.height(6.dp))

                                Text(
                                    text = if (controller != null) {
                                        "Проигрыватель подключён"
                                    } else {
                                        "Подключение..."
                                    },
                                    color = TextSecondary
                                )

                                Spacer(Modifier.height(14.dp))

                                Button(
                                    onClick = {
                                        screen = "player"
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Открыть проигрыватель")
                                }
                            }
                        }
                    }

                    item {

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = Panel
                        ) {

                            Column(
                                modifier = Modifier.padding(18.dp)
                            ) {

                                Text(
                                    text = "Яндекс Музыка",
                                    color = Accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.sp
                                )

                                Spacer(Modifier.height(8.dp))

                                Text(
                                    text = "Открыть официальный сервис",
                                    color = TextSecondary
                                )

                                Spacer(Modifier.height(12.dp))

                                Button(
                                    onClick = {
                                        openYandex()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Открыть Яндекс Музыку")
                                }
                            }
                        }
                    }

                    item {

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = Panel
                        ) {

                            Column(
                                modifier = Modifier.padding(18.dp)
                            ) {

                                Text(
                                    text = "О приложении",
                                    color = Accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.sp
                                )

                                Spacer(Modifier.height(10.dp))

                                Text(
                                    text = "Unified Music",
                                    color = TextPrimary,
                                    fontSize = 18.sp
                                )

                                Spacer(Modifier.height(6.dp))

                                Text(
                                    text = "Треков в очереди: ${queue.size}",
                                    color = TextSecondary
                                )

                                Text(
                                    text = "В избранном: ${favorites.size}",
                                    color = TextSecondary
                                )
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(16.dp))
                    }
                }

            } else {

                val visibleTracks = queue
                    .withIndex()
                    .filter { indexed ->

                        val item = indexed.value

                        val title = item.mediaMetadata.title
                            ?.toString()
                            ?: item.mediaId

                        val artist = item.mediaMetadata.artist
                            ?.toString()
                            ?: ""

                        when (tab) {

                            1 -> {
                                title.contains(
                                    query.trim(),
                                    ignoreCase = true
                                ) ||
                                artist.contains(
                                    query.trim(),
                                    ignoreCase = true
                                )
                            }

                            2 -> {
                                !onlyFavorites ||
                                    item.mediaId in favorites
                            }

                            else -> true
                        }
                    }

                if (visibleTracks.isEmpty()) {

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment =
                            Alignment.CenterHorizontally
                    ) {

                        Icon(
                            imageVector = Icons.Default.LibraryMusic,
                            contentDescription = null,
                            tint = Accent,
                            modifier = Modifier.size(62.dp)
                        )

                        Spacer(Modifier.height(14.dp))

                        Text(
                            text = when {
                                tab == 1 && query.isNotBlank() ->
                                    "Ничего не найдено"

                                tab == 2 && onlyFavorites ->
                                    "Нет избранных треков в очереди"

                                else ->
                                    "Добавь свою музыку"
                            },
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )

                        Spacer(Modifier.height(14.dp))

                        Button(
                            onClick = {
                                screen = "player"
                            },
                            shape = RoundedCornerShape(16.dp)
                        ) {

                            Icon(
                                Icons.Default.Add,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text("Открыть плеер")
                        }
                    }

                } else {

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {

                        itemsIndexed(visibleTracks) {
                                _, indexed ->

                            val index = indexed.index
                            val item = indexed.value

                            val selected = index == currentIndex

                            val title = if (selected) {
                                currentTitle
                            } else {
                                item.mediaMetadata.title
                                    ?.toString()
                                    ?: item.mediaId
                            }

                            val artist = if (selected) {
                                currentArtist
                            } else {
                                item.mediaMetadata.artist
                                    ?.toString()
                                    ?: "Неизвестный исполнитель"
                            }

                            val favorite =
                                item.mediaId in favorites

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        playTrack(index)
                                    },
                                color = if (selected) {
                                    Color(0xFF392754)
                                } else {
                                    Panel
                                },
                                shape = RoundedCornerShape(18.dp)
                            ) {

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {

                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(
                                                RoundedCornerShape(14.dp)
                                            )
                                            .background(
                                                Accent.copy(
                                                    alpha = 0.18f
                                                )
                                            ),
                                        contentAlignment =
                                            Alignment.Center
                                    ) {

                                        Icon(
                                            imageVector =
                                                if (selected && playing) {
                                                    Icons.Default.Equalizer
                                                } else {
                                                    Icons.Default.MusicNote
                                                },
                                            contentDescription = null,
                                            tint = Accent,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }

                                    Spacer(Modifier.width(12.dp))

                                    Column(
                                        modifier = Modifier.weight(1f)
                                    ) {

                                        Text(
                                            text = title,
                                            color = if (selected) {
                                                Accent
                                            } else {
                                                TextPrimary
                                            },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            maxLines = 1,
                                            overflow =
                                                TextOverflow.Ellipsis
                                        )

                                        Spacer(Modifier.height(4.dp))

                                        Text(
                                            text = artist,
                                            color = TextSecondary,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow =
                                                TextOverflow.Ellipsis
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            changeFavorite(item.mediaId)
                                        }
                                    ) {

                                        Icon(
                                            imageVector = if (favorite) {
                                                Icons.Default.Favorite
                                            } else {
                                                Icons.Default.FavoriteBorder
                                            },
                                            contentDescription =
                                                "Избранное",
                                            tint = if (favorite) {
                                                PinkAccent
                                            } else {
                                                TextSecondary
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }

        // Мини-плеер

        if (queue.isNotEmpty()) {

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = 12.dp,
                        vertical = 6.dp
                    ),
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF322445)
            ) {

                Column {

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                screen = "player"
                            }
                            .padding(
                                horizontal = 12.dp,
                                vertical = 10.dp
                            ),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {

                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            Color(0xFFA871FF),
                                            Color(0xFF6638B5)
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {

                            Icon(
                                Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {

                            Text(
                                text = currentTitle,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(Modifier.height(3.dp))

                            Text(
                                text = currentArtist,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(
                            onClick = {

                                controller?.let { player ->

                                    if (player.playWhenReady) {

                                        player.pause()

                                    } else {

                                        if (
                                            player.playbackState ==
                                            Player.STATE_ENDED
                                        ) {
                                            player.seekToDefaultPosition()
                                        }

                                        if (
                                            player.playbackState ==
                                            Player.STATE_IDLE
                                        ) {
                                            player.prepare()
                                        }

                                        player.play()
                                    }
                                }
                            }
                        ) {

                            Icon(
                                imageVector = if (playing) {
                                    Icons.Default.Pause
                                } else {
                                    Icons.Default.PlayArrow
                                },
                                contentDescription = "Пуск или пауза",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                                                IconButton(
                            onClick = {
                                controller?.let { player ->
                                    if (player.hasNextMediaItem()) {
                                        player.seekToNextMediaItem()
                                        player.play()
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Следующий трек",
                                tint = Color.White,
                                modifier = Modifier.size(29.dp)
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = Accent,
                        trackColor = Color.White.copy(alpha = 0.12f)
                    )
                }
            }
        }

        NavigationBar(
            containerColor = BottomPanel,
            tonalElevation = 0.dp
        ) {
            val titles = listOf("Главная", "Поиск", "Музыка", "Настройки")
            val icons = listOf(
                Icons.Default.Home,
                Icons.Default.Search,
                Icons.Default.LibraryMusic,
                Icons.Default.Settings
            )

            titles.forEachIndexed { index, title ->
                NavigationBarItem(
                    selected = tab == index,
                    onClick = { tab = index },
                    icon = {
                        Icon(
                            imageVector = icons[index],
                            contentDescription = title
                        )
                    },
                    label = {
                        Text(
                            text = title,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Accent,
                        selectedTextColor = Accent,
                        unselectedIconColor = TextSecondary,
                        unselectedTextColor = TextSecondary,
                        indicatorColor = Accent.copy(alpha = 0.17f)
                    )
                )
            }
        }
    }
}

              
