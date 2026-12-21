package com.anyclaw.unifiedmusic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

// Цветовая палитра

private val TextPrimary = Color(0xFFF8F5FF)
private val TextSecondary = Color(0xFFB6AFC8)
private val Panel = Color(0xFF211D2D)
private val Accent = Color(0xFFC29AFF)
private val AppBackground = Color(0xFF100E17)
private val PinkAccent = Color(0xFFFF85AD)
private val GreenAccent = Color(0xFF88DCC0)
private val BottomPanel = Color(0xFF17141F)

// Главная Activity

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    onPrimary = Color(0xFF30184C),
                    secondary = GreenAccent,
                    background = AppBackground,
                    onBackground = TextPrimary,
                    surface = Panel,
                    onSurface = TextPrimary,
                    surfaceVariant = Color(0xFF342C43),
                    onSurfaceVariant = TextSecondary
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

// Подключение к музыкальному сервису

@Composable
private fun rememberMusicController(): MediaController? {

    val context = LocalContext.current.applicationContext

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

// Основное приложение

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
            preferences.getBoolean(
                "animation",
                true
            )
        )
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
        mutableStateOf<List<MediaItem>>(
            emptyList()
        )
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

    var message by remember {
        mutableStateOf<String?>(null)
    }

    // Добавление и удаление избранного

    fun changeFavorite(id: String) {

        if (id.isBlank()) return

        favorites = if (id in favorites) {
            favorites - id
        } else {
            favorites + id
        }

        preferences.edit()
            .putStringSet(
                "favorites",
                favorites
            )
            .apply()
    }

    // Запуск выбранного трека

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

    // Синхронизация с проигрывателем

    DisposableEffect(controller) {

        val player = controller

        fun update() {

            if (player == null) return

            val metadata = player.mediaMetadata

            currentIndex = player.currentMediaItemIndex

            currentTitle = metadata.title
                ?.toString()
                ?.takeIf { it.isNotBlank() 
                } ?: player.currentMediaItem?.mediaId ?: "Музыка"

            currentArtist = metadata.artist?.toString()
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
        val p = controller ?: return@LaunchedEffect
        while (true) {
            progress = if (p.duration > 0) {
                (p.currentPosition.toFloat() / p.duration)
                    .coerceIn(0f, 1f)
            } else 0f
            delay(500)
        }
    }

    BackHandler(enabled = screen != "main" || tab != 0) {
        if (screen != "main") screen = "main"
        else tab = 0
    }

    if (screen == "player") {
        NativePlayerScreen { screen = "main" }
        return
    }

    Column(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(Color(0xFF291B40), Color(0xFF100E17))
            )
        )
    ) {
        Column(Modifier.weight(1f).padding(18.dp)) {
            Text(
                listOf("Unified Music", "Поиск", "Моя музыка", "Настройки")[tab],
                color = TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(20.dp))

            if (tab == 0) {
                Text("Твоя музыка всегда рядом", color = TextSecondary)
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = { screen = "player" },
                    modifier = Modifier.fillMaxWidth().height(60.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, null)
                    Text(" Открыть проигрыватель")
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        controller?.pause()
                        runCatching {
                            context.startActivity(Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://music.yandex.kz/")
                            ))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Яндекс Музыка")
                }
                Spacer(Modifier.height(20.dp))
                Text("В очереди: ${queue.size}", color = Accent)
            }

            if (tab == 1) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Название песни") },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (tab == 2) {
                TextButton(onClick = {
                    onlyFavorites = !onlyFavorites
                }) {
                    Text(if (onlyFavorites) "Показать все" else "Любимые")
                }
            }

            if (tab == 3) {
                Text("Unified Music", color = Accent, fontSize = 22.sp)
                Text("Android • Media3", color = TextSecondary)
                Spacer(Modifier.height(20.dp))
                Button(onClick = { screen = "player" }) {
                    Text("Управление проигрывателем")
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(queue) { index, item ->
                        val name = if (index == currentIndex) currentTitle
                            else item.mediaMetadata.title?.toString() ?: item.mediaId

                        if ((tab != 1 || name.contains(query, true)) &&
                            (tab != 2 || !onlyFavorites || item.mediaId in favorites)
                        ) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { playTrack(index) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    name,
                                    color = if (index == currentIndex) Accent else TextPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2
                                )
                                IconButton(onClick = {
                                    changeFavorite(item.mediaId)
                                }) {
                                    Icon(
                                        if (item.mediaId in favorites)
                                            Icons.Default.Favorite
                                        else Icons.Default.FavoriteBorder,
                                        null, tint = PinkAccent
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
