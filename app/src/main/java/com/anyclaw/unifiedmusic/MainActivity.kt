package com.anyclaw.unifiedmusic

import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore
import kotlinx.coroutines.delay
import java.util.Calendar

private const val YANDEX_CLIENT_ID =
    "90816e153f034c5aadf6b885050be22e"

private val TextPrimary = Color(0xFFF8F5FF)
private val TextSecondary = Color(0xFFB5AFC6)
private val Panel = Color(0xFF211E2D)
private val Accent = Color(0xFFC29AFF)
private val AppBackground = Color(0xFF100E17)
private val PinkAccent = Color(0xFFFF85AD)

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    onPrimary = Color(0xFF30184C),
                    background = AppBackground,
                    onBackground = TextPrimary,
                    surface = Panel,
                    onSurface = TextPrimary,
                    secondary = Color(0xFF9FDCD4),
                    surfaceVariant = Color(0xFF342C43),
                    onSurfaceVariant = TextSecondary
                )
            ) {
                UnifiedMusicApp()
            }
        }
    }
}

// Подключение к фоновому проигрывателю
@Composable
private fun rememberMusicController(): MediaController? {

    val context = LocalContext.current.applicationContext

    var controller by remember {
        mutableStateOf<MediaController?>(null)
    }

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
                    controller = runCatching {
                        future.get()
                    }.getOrNull()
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

    val context = LocalContext.current

    val preferences = remember {
        context.getSharedPreferences(
            "unified_music_settings",
            Context.MODE_PRIVATE
        )
    }

    val controller = rememberMusicController()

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

    var animation by remember {
        mutableStateOf(
            preferences.getBoolean("animation", true)
        )
    }

    var favorites by remember {
        mutableStateOf(
            preferences.getStringSet(
                "favorites",
                emptySet()
            )?.toSet() ?: emptySet()
        )
    }

    var queue by remember {
        mutableStateOf<List<MediaItem>>(emptyList())
    }

    var currentIndex by remember {
        mutableStateOf(0)
    }

    var currentTitle by remember {
        mutableStateOf("")
    }

    var currentArtist by remember {
        mutableStateOf("")
    }

    var playing by remember {
        mutableStateOf(false)
    }

    var progress by remember {
        mutableStateOf(0f)
    }

    fun changeFavorite(id: String) {

        if (id.isBlank()) return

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

    // Синхронизация с Media3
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
                ?: ""

            currentArtist = metadata.artist
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: "Неизвестный исполнитель"

            playing = player.playWhenReady &&
                    player.playbackState != Player.STATE_ENDED &&
                    player.playbackState != Player.STATE_IDLE

            queue = List(player.mediaItemCount) { index ->
                player.getMediaItemAt(index)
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

    // Прогресс мини-плеера
    LaunchedEffect(controller) {

        val player = controller ?: return@LaunchedEffect

        while (true) {

            val duration = player.duration

            progress = if (duration > 0L) {
                (player.currentPosition.toFloat() /
                    duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

            delay(500)
        }
    }

    // Обработка системной кнопки "Назад"
    BackHandler(
        enabled = screen != "main" || tab != 0
    ) {
        if (screen != "main") {
            screen = "main"
        } else {
            tab = 0
        }
    }

    when (screen) {

        "account" -> {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = AppBackground
            ) {
                YandexAccountScreen {
                    screen = "main"
                }
            }
            return
        }

        "yandex" -> {
            YandexMusicScreen {
                screen = "main"
            }
            return
        }

        "player" -> {
            NativePlayerScreen {
                screen = "main"
            }
            return
        }
    }

    SoftBackground(animation) {

        Column(
            modifier = Modifier.fillMaxSize()
        ) {

            Box(
                modifier = Modifier.weight(1f)
            ) {

                when (tab) {

                    0 -> HomeScreen(
                        trackCount = queue.size,
                        favoriteCount = queue.count {
                            it.mediaId in favorites
                        },
                        onAccount = {
                            screen = "account"
                        },
                        onPlayer = {
                            screen = "player"
                        },
                        onYandex = {
                            controller?.pause()
                            screen = "yandex"
                        },
                        onFavorites = {
                            onlyFavorites = true
                            tab = 2
                        },
                        onLibrary = {
                            onlyFavorites = false
                            tab = 2
                        }
                    )

                    1 -> MusicListScreen(
                        title = "Поиск",
                        tracks = queue,
                        currentIndex = currentIndex,
                        currentTitle = currentTitle,
                        currentArtist = currentArtist,
                        favorites = favorites,
                        query = query,
                        searchMode = true,
                        onlyFavorites = false,
                        onQueryChange = { query = it },
                        onFilterChange = {},
                        onPlay = { playTrack(it) },
                        onFavorite = { changeFavorite(it) },
                        onOpenPlayer = {
                            screen = "player"
                        }
                    )

                    2 -> MusicListScreen(
                        title = "Моя музыка",
                        tracks = queue,
                        currentIndex = currentIndex,
                        currentTitle = currentTitle,
                        currentArtist = currentArtist,
                        favorites = favorites,
                        query = "",
                        searchMode = false,
                        onlyFavorites = onlyFavorites,
                        onQueryChange = {},
                        onFilterChange = {
                            onlyFavorites = it
                        },
                        onPlay = { playTrack(it) },
                        onFavorite = { changeFavorite(it) },
                        onOpenPlayer = {
                            screen = "player"
                        }
                    )

                    else -> SettingsScreen(
                        animation = animation,
                        onAnimationChange = {
                            animation = it

                            preferences.edit()
                                .putBoolean("animation", it)
                                .apply()
                        },
                        onAccount = {
                            screen = "account"
                        },
                        onPlayer = {
                            screen = "player"
                        }
                    )
                }
            }

            // Мини-плеер
            if (queue.isNotEmpty()) {

                MiniPlayer(
                    title = currentTitle,
                    artist = currentArtist,
                    playing = playing,
                    progress = progress,
                    onOpen = {
                        screen = "player"
                    },
                    onPlayPause = {

                        val player = controller

                        if (player != null) {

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

                                player.play()
                            }
                        }
                    },
                    onNext = {
                        controller?.seekToNextMediaItem()
                    }
                )
            }

            // Нижняя навигация
            NavigationBar(
                containerColor = Color(0xFF17141F),
                tonalElevation = 0.dp
            ) {

                val items = listOf(
                    "Главная" to Icons.Default.Home,
                    "Поиск" to Icons.Default.Search,
                    "Музыка" to Icons.Default.LibraryMusic,
                    "Настройки" to Icons.Default.Settings
                )

                items.forEachIndexed { index, item ->

                    NavigationBarItem(
                        selected = tab == index,
                        onClick = {
                            tab = index

                            if (index == 2) {
                                onlyFavorites = false
                            }
                        },
                        icon = {
                            Icon(
                                item.second,
                                contentDescription = item.first
                            )
                        },
                        label = {
                            Text(
                                item.first,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent,
                            selectedTextColor = Accent,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary,
                            indicatorColor = Color(0xFF38284D)
                        )
                    )
                }
            }
        }
    }
}

// Анимированный фон
@Composable
private fun SoftBackground(
    animated: Boolean,
    content: @Composable () -> Unit
) {

    val shift = if (animated) {

        val transition = rememberInfiniteTransition(
            label = "background"
        )

        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 15000,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "gradient"
        )

        value

    } else {
        0.5f
    }

    val brush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF100E17),
            Color(0xFF211731),
            Color(0xFF171421),
            Color(0xFF100E17)
        ),
        start = Offset(
            -400f + shift * 650f,
            -400f
        ),
        end = Offset(
            900f + shift * 650f,
            1600f
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(brush)
    ) {
        content()
    }
}

// Главная страница
@Composable
private fun HomeScreen(
    trackCount: Int,
    favoriteCount: Int,
    onAccount: () -> Unit,
    onPlayer: () -> Unit,
    onYandex: () -> Unit,
    onFavorites: () -> Unit,
    onLibrary: () -> Unit
) {

    val hour = Calendar.getInstance()
        .get(Calendar.HOUR_OF_DAY)

    val greeting = when (hour) {
        in 5..11 -> "Доброе утро"
        in 12..17 -> "Добрый день"
        in 18..22 -> "Добрый вечер"
        else -> "Доброй ночи"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {

        Spacer(Modifier.height(28.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    greeting,
                    color = TextSecondary,
                    fontSize = 15.sp
                )

                Text(
                    "Unified Music",
                    color = TextPrimary,
                    fontSize = 29.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Surface(
                shape = CircleShape,
                color = Color(0xFF38294D)
            ) {
                IconButton(
                    onClick = onAccount
                ) {
                    Icon(
                        Icons.Default.AccountCircle,
                        contentDescription = "Аккаунт",
                        tint = Accent,
                        modifier = Modifier.size(31.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(26.dp))

        // Главная карточка
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF602EB0),
                            Color(0xFF9255D4),
                            Color(0xFF44699F)
                        )
                    )
                )
        ) {

            Icon(
                Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.14f),
                modifier = Modifier
                    .size(175.dp)
                    .align(Alignment.CenterEnd)
            )

            Column(
                modifier = Modifier.padding(24.dp)
            ) {

                Text(
                    "Твоя музыка",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    if (trackCount > 0) {
                        "В очереди: $trackCount"
                    } else {
                        "Любимые песни всегда рядом"
                    },
                    color = Color(0xFFF0E4FF),
                    fontSize = 15.sp
                )

                Spacer(Modifier.height(26.dp))

                Button(
                    onClick = onPlayer,
                    colors = B