package com.anyclaw.unifiedmusic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val AppBackground = Color(0xFF100E17)
private val Panel = Color(0xFF211D2D)
private val Accent = Color(0xFFC29AFF)
private val TextPrimary = Color(0xFFF8F5FF)
private val TextSecondary = Color(0xFFB6AFC8)
private val BottomPanel = Color(0xFF17141F)
private val PinkAccent = Color(0xFFFF85AD)

private fun loadEmbeddedArtwork(context: Context, uri: Uri?): ByteArray? {
    if (uri == null) return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "content" && scheme != "file") return null
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.embeddedPicture
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

private fun decodeSampledArtwork(bytes: ByteArray, maxSizePx: Int = 192): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSizePx || bounds.outHeight / sample > maxSizePx) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }.getOrNull()
}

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
    val context = LocalContext.current.applicationContext
    var controller by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        var disposed = false

        future.addListener(
            {
                if (!disposed) {
                    runCatching { future.get() }
                        .onSuccess { controller = it }
                        .onFailure {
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
    val context = LocalContext.current
    val controller = rememberMusicController()
    val preferences = remember {
        context.getSharedPreferences("unified_music_settings", Context.MODE_PRIVATE)
    }

    var tab by rememberSaveable { mutableStateOf(0) }
    var screen by rememberSaveable { mutableStateOf("main") }
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }

    var favorites by remember {
        mutableStateOf(
            preferences.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()
        )
    }

    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var currentIndex by remember { mutableStateOf(-1) }
    var currentTitle by remember { mutableStateOf("Музыка") }
    var currentArtist by remember { mutableStateOf("Неизвестный исполнитель") }
    var currentArtworkBytes by remember { mutableStateOf<ByteArray?>(null) }
    var currentArtworkKey by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }

    val loadedArtworkKeys = remember { mutableStateMapOf<String, Boolean>() }
    val trackArtworks = remember { mutableStateMapOf<String, ImageBitmap>() }

    fun changeFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        preferences.edit().putStringSet("favorites", favorites).apply()
    }

    fun playTrack(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        player.seekToDefaultPosition(index)
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        player.play()
    }

    fun openYandex() {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://music.yandex.kz/"))
            context.startActivity(intent)
            controller?.pause()
        }.onFailure {
            Toast.makeText(context, "Не удалось открыть Яндекс Музыку", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(controller) {
        val player = controller

        fun update() {
            if (player == null) return
            val metadata = player.mediaMetadata
            val currentItem = player.currentMediaItem
            currentIndex = player.currentMediaItemIndex
            currentTitle = metadata.title?.toString()?.takeIf { it.isNotBlank() }
                ?: currentItem?.mediaId
                ?: "Музыка"
            currentArtist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
                ?: "Неизвестный исполнитель"
            currentArtworkBytes = metadata.artworkData
            currentArtworkKey = currentItem?.localConfiguration?.uri?.toString()
                ?: currentItem?.mediaId
            playing = player.isPlaying
            queue = List(player.mediaItemCount) { player.getMediaItemAt(it) }
        }

        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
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
                (player.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            delay(500)
        }
    }

    LaunchedEffect(queue) {
        val pending = queue.mapNotNull { item ->
            val uri = item.localConfiguration?.uri
            val key = uri?.toString() ?: item.mediaId
            if (key.isBlank() || loadedArtworkKeys.containsKey(key)) null
            else Triple(key, uri, item.mediaMetadata.artworkData)
        }
        for ((key, uri, inlineBytes) in pending) {
            loadedArtworkKeys[key] = true
            val bitmap = withContext(Dispatchers.IO) {
                val bytes = inlineBytes ?: loadEmbeddedArtwork(context, uri)
                bytes?.let { decodeSampledArtwork(it, 192) }
            }
            if (bitmap != null) {
                trackArtworks[key] = bitmap
            }
        }
    }

    val miniCover by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = currentArtworkBytes
    ) {
        value = null
        val bytes = currentArtworkBytes ?: return@produceState
        value = withContext(Dispatchers.Default) {
            decodeSampledArtwork(bytes, 192)
        }
    }

    val miniArtwork = miniCover ?: currentArtworkKey?.let { trackArtworks[it] }

    BackHandler(enabled = screen != "main" || tab != 0) {
        if (screen != "main") screen = "main" else tab = 0
    }

    if (screen == "player") {
        NativePlayerScreen(onBack = { screen = "main" })
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF302044), AppBackground, AppBackground)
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
