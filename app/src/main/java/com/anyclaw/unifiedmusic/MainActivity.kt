package com.anyclaw.unifiedmusic

import android.content.Intent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import java.util.concurrent.atomic.AtomicBoolean
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.anyclaw.unifiedmusic.data.stream.YouTubeStreamResolver
import com.anyclaw.unifiedmusic.data.yandex.YandexMusicApi
import com.anyclaw.unifiedmusic.data.yandex.YandexPlaylist
import com.anyclaw.unifiedmusic.data.offline.DownloadedTrack
import com.anyclaw.unifiedmusic.data.offline.TrackDownloader
import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyPlaylist
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTokenStore
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTrack
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylist
import com.anyclaw.unifiedmusic.data.playlist.UnifiedPlaylistStore
import com.anyclaw.unifiedmusic.data.player.SavedTrack
import com.anyclaw.unifiedmusic.data.player.SavedTrackStore
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack
import com.anyclaw.unifiedmusic.data.ytmusic.YouTubeCookieStore
import com.anyclaw.unifiedmusic.data.ytmusic.YouTubeMusicApi
import com.anyclaw.unifiedmusic.data.ytmusic.YtMusicTrack
import com.anyclaw.unifiedmusic.data.ytmusic.YtMusicPlaylist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AppBackground = Color(0xFF100E17)
private val Panel get() = if (Glass.on) Color(0x26FFFFFF) else Color(0xFF1C1A23)
private val Accent = Color(0xFFC29AFF)
private val TextPrimary = Color(0xFFF8F5FF)
private val TextSecondary = Color(0xFFB6AFC8)
private val BottomPanel get() = if (Glass.on) Color(0x40FFFFFF) else Color(0xFF121116)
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
    // Состояние PKCE-обратного звонка (Custom Tabs / системный браузер),
    // делится с composable-интерфейсом для обмена кода на токены.
    val pkceCallbackCode = mutableStateOf<String?>(null)
    val pkceCallbackState = mutableStateOf<String?>(null)
    val pkceCallbackError = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleSpotifyCallback(intent)
        Glass.load(this)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = AppBackground,
                    surface = Color(0xFF211D2D),
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = AppBackground) {
                    UnifiedMusicApp(
                        pkceCallbackCode = pkceCallbackCode,
                        pkceCallbackState = pkceCallbackState,
                        pkceCallbackError = pkceCallbackError
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSpotifyCallback(intent)
    }

    private fun handleSpotifyCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "muzon" || uri.host != "spotify" || uri.path != "/callback") return
        // Защита от повторного использования authorization code: если уже авторизованы — игнорируем.
        val store = SpotifyTokenStore(this)
        if (store.isPkceAuthenticated()) {
            runCatching { intent.setData(null) }
            return
        }
        pkceCallbackError.value = uri.getQueryParameter("error")
        pkceCallbackCode.value = uri.getQueryParameter("code")
        pkceCallbackState.value = uri.getQueryParameter("state")
        // Очищаем URI, чтобы повторное использование одного и того же кода было невозможно.
        runCatching { intent.setData(null) }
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
                            Toast.makeText(context, "Ошибка подключения проигрывателя", Toast.LENGTH_SHORT).show()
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
private fun UnifiedMusicApp(
    pkceCallbackCode: MutableState<String?>,
    pkceCallbackState: MutableState<String?>,
    pkceCallbackError: MutableState<String?>,
) {
    val context = LocalContext.current
    val controller = rememberMusicController()
    val preferences = remember {
        context.getSharedPreferences("unified_music_settings", Context.MODE_PRIVATE)
    }
    val coroutineScope = rememberCoroutineScope()
    val yandexTokenStore = remember { YandexTokenStore(context) }
    var yandexToken by remember { mutableStateOf(yandexTokenStore.read()?.takeIf { it.isNotBlank() }) }
    val isYandexConnected = yandexToken != null
    val yandexApi = remember(yandexToken) { yandexToken?.let { YandexMusicApi(it) } }
    val streamResolver = remember { YouTubeStreamResolver(context = context) }
    var showYandexAuthDialog by remember { mutableStateOf(false) }
    var showManualTokenDialog by remember { mutableStateOf(false) }
    var manualTokenInput by remember { mutableStateOf("") }
    var lastStreamDiagnostic by remember { mutableStateOf<String?>(null) }

    var tab by rememberSaveable { mutableStateOf(0) }
    var screen by rememberSaveable { mutableStateOf("main") }
    var query by rememberSaveable { mutableStateOf("") }
    var onlyFavorites by rememberSaveable { mutableStateOf(false) }

    var homeSource by rememberSaveable { mutableStateOf("home") }
    var searchSource by rememberSaveable { mutableStateOf("queue") }
    var librarySource by rememberSaveable { mutableStateOf("all") }

    var yandexLikedTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }
    var yandexChartTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }
    var yandexWaveTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }
    var yandexPlaylists by remember { mutableStateOf<List<YandexPlaylist>>(emptyList()) }
    var selectedPlaylist by remember { mutableStateOf<YandexPlaylist?>(null) }
    var yandexPlaylistTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }
    var yandexSearchTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }
    val ytCookieStore = remember { YouTubeCookieStore(context) }
    var ytCookie by remember { mutableStateOf(ytCookieStore.getCookie()) }
    var showYtCookieDialog by remember { mutableStateOf(false) }
    var ytCookieInput by remember { mutableStateOf("") }
    val ytMusicApi = remember { YouTubeMusicApi { ytCookieStore.getCookie() } }
    var ytExploreTracks by remember { mutableStateOf<List<YtMusicTrack>>(emptyList()) }
    var ytSearchTracks by remember { mutableStateOf<List<YtMusicTrack>>(emptyList()) }
    var ytLikedTracks by remember { mutableStateOf<List<YtMusicTrack>>(emptyList()) }
    var ytPlaylists by remember { mutableStateOf<List<YtMusicPlaylist>>(emptyList()) }
    var selectedYtPlaylist by remember { mutableStateOf<YtMusicPlaylist?>(null) }
    var ytPlaylistTracks by remember { mutableStateOf<List<YtMusicTrack>>(emptyList()) }
    val spStore = remember { SpotifyTokenStore(context) }
    var spToken by remember { mutableStateOf(spStore.getAccessToken()) }
    var spIsGuest by remember { mutableStateOf(spStore.isGuest()) }
    var spHasDc by remember { mutableStateOf(spStore.getSpDc() != null || spStore.isPkceAuthenticated()) }
    var showSpDialog by remember { mutableStateOf(false) }
    val spApi = remember { SpotifyApi(spStore) }

    var spSavedTracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var spSearchTracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var spPlaylists by remember { mutableStateOf<List<SpotifyPlaylist>>(emptyList()) }
    var selectedSpPlaylist by remember { mutableStateOf<SpotifyPlaylist?>(null) }
    var spPlaylistTracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var yandexLoading by remember { mutableStateOf(false) }
    var yandexError by remember { mutableStateOf<String?>(null) }
    var homeLoading by remember { mutableStateOf(false) }
    var homeError by remember { mutableStateOf<String?>(null) }
    var waveLoading by remember { mutableStateOf(false) }
    var waveError by remember { mutableStateOf<String?>(null) }
    var spotifyHomeLoading by remember { mutableStateOf(false) }
    var spotifyHomeError by remember { mutableStateOf<String?>(null) }
    var homeRequestId by remember { mutableStateOf(0) }
    var waveRequestId by remember { mutableStateOf(0) }
    var spotifyHomeRequestId by remember { mutableStateOf(0) }
    var resolvingTrackId by remember { mutableStateOf<String?>(null) }
    var downloadingTrackId by remember { mutableStateOf<String?>(null) }
    var downloadedTracks by remember { mutableStateOf<List<DownloadedTrack>>(TrackDownloader.getDownloadedTracks(context)) }
    val yandexCovers = remember { mutableStateMapOf<String, ImageBitmap>() }
    val loadedYandexCoverIds = remember { mutableStateMapOf<String, Boolean>() }

    val savedStore = remember { SavedTrackStore(context).also { it.migrateLegacyFavorites() } }
    var favorites by remember { mutableStateOf(savedStore.getKeys()) }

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

    fun logoutYandex() {
        yandexTokenStore.clear()
        yandexToken = null
        homeSource = "queue"
        searchSource = "queue"
        librarySource = if (onlyFavorites) "favorites" else "all"
        yandexLikedTracks = emptyList()
        yandexChartTracks = emptyList()
        yandexWaveTracks = emptyList()
        yandexPlaylists = emptyList()
        selectedPlaylist = null
        yandexPlaylistTracks = emptyList()
        yandexSearchTracks = emptyList()
        yandexError = null
        homeError = null
        waveError = null
        spotifyHomeError = null
        homeRequestId++
        waveRequestId++
        spotifyHomeRequestId++
        homeLoading = false
        waveLoading = false
        spotifyHomeLoading = false
        Toast.makeText(context, "Вы вышли из Яндекс ID", Toast.LENGTH_SHORT).show()
    }

    fun loadYandexLiked() {
        val api = yandexApi ?: return
        coroutineScope.launch {
            yandexLoading = true
            yandexError = null
            runCatching { api.fetchLikedTracks() }
                .onSuccess { yandexLikedTracks = it }
                .onFailure { yandexError = it.message ?: "Не удалось загрузить треки" }
            yandexLoading = false
        }
    }

    fun loadYandexChart() {
        val api = yandexApi ?: return
        coroutineScope.launch {
            yandexLoading = true
            yandexError = null
            runCatching { api.fetchChartTracks() }
                .onSuccess { yandexChartTracks = it }
                .onFailure { yandexError = it.message ?: "Не удалось загрузить чарт" }
            yandexLoading = false
        }
    }

    fun loadHomeFeed(force: Boolean = false) {
        val api = yandexApi ?: run {
            homeError = "Войдите в Яндекс Музыку в Настройках"
            return
        }
        val tokenAtStart = yandexToken
        val needLiked = force || yandexLikedTracks.isEmpty()
        val needChart = force || yandexChartTracks.isEmpty()
        if (!needLiked && !needChart) return
        val requestId = ++homeRequestId
        coroutineScope.launch {
            homeLoading = true
            homeError = null
            val likedDeferred = if (needLiked) async { runCatching { api.fetchLikedTracks() } } else null
            val chartDeferred = if (needChart) async { runCatching { api.fetchChartTracks() } } else null
            val liked = likedDeferred?.await()
            val chart = chartDeferred?.await()
            if (requestId != homeRequestId || yandexToken != tokenAtStart) return@launch
            liked?.onSuccess { yandexLikedTracks = it }
            chart?.onSuccess { yandexChartTracks = it }
            val failures = listOfNotNull(
                liked?.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { "Любимые треки: $it" },
                chart?.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { "Чарт: $it" }
            )
            val succeeded = (liked?.isSuccess == true) || (chart?.isSuccess == true)
            homeError = if (!succeeded && failures.isNotEmpty()) failures.joinToString("\n") else null
            homeLoading = false
        }
    }

    fun loadYandexWave(append: Boolean = false) {
        val api = yandexApi ?: run {
            waveError = "Войдите в Яндекс Музыку в Настройках"
            return
        }
        val tokenAtStart = yandexToken
        val requestId = ++waveRequestId
        coroutineScope.launch {
            if (!append) { waveLoading = true; waveError = null }
            val lastId = if (append) yandexWaveTracks.lastOrNull()?.id else null
            val result = runCatching { api.fetchMyWaveTracks(lastId) }
            if (requestId != waveRequestId || yandexToken != tokenAtStart) return@launch
            result
                .onSuccess { fresh ->
                    if (fresh.isEmpty() && !append) {
                        waveError = "Моя волна не вернула треки"
                    } else {
                        yandexWaveTracks = if (append) (yandexWaveTracks + fresh).distinctBy { it.id } else fresh
                    }
                }
                .onFailure { if (!append) waveError = it.message ?: "Ошибка Моей волны" }
            if (!append) waveLoading = false
        }
    }

    fun loadYandexPlaylists() {
        val api = yandexApi ?: return
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { api.fetchUserPlaylists() }
                .onSuccess { yandexPlaylists = it }
                .onFailure { yandexError = it.message ?: "Ошибка плейлистов" }
            yandexLoading = false
        }
    }

    fun openYandexPlaylist(playlist: YandexPlaylist) {
        val api = yandexApi ?: return
        selectedPlaylist = playlist; yandexPlaylistTracks = emptyList()
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { api.fetchPlaylistTracks(playlist.kind, playlist.ownerUid) }
                .onSuccess { yandexPlaylistTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка треков плейлиста" }
            yandexLoading = false
        }
    }

    fun loadYtExplore() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { ytMusicApi.fetchExploreTracks() }
                .onSuccess { ytExploreTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка YT Music" }
            yandexLoading = false
        }
    }

    fun loadYtLiked() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { ytMusicApi.fetchLikedTracks() }
                .onSuccess { ytLikedTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка лайков YT Music" }
            yandexLoading = false
        }
    }

    fun loadYtPlaylists() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { ytMusicApi.fetchPlaylists() }
                .onSuccess { ytPlaylists = it }
                .onFailure { yandexError = it.message ?: "Ошибка плейлистов YT" }
            yandexLoading = false
        }
    }

    fun openYtPlaylist(pl: YtMusicPlaylist) {
        selectedYtPlaylist = pl; ytPlaylistTracks = emptyList()
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { ytMusicApi.fetchPlaylistTracks(pl.id) }
                .onSuccess { ytPlaylistTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка треков плейлиста YT" }
            yandexLoading = false
        }
    }

    fun searchYtMusic(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) { ytSearchTracks = emptyList(); return }
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching { ytMusicApi.searchSongs(trimmed) }
                .onSuccess { ytSearchTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка поиска YT Music" }
            yandexLoading = false
        }
    }

    fun playYtTrack(yt: YtMusicTrack) {
        val player = controller ?: return
        if (resolvingTrackId != null) return
        coroutineScope.launch {
            resolvingTrackId = "yt_${yt.videoId}"
            try {
                val localFile = TrackDownloader.findAudioFile(context, "yt_${yt.videoId}")
                val streamUrl = if (localFile != null) {
                    lastStreamDiagnostic = "offline (${localFile.name})"
                    Uri.fromFile(localFile).toString()
                } else {
                    val resolved = streamResolver.resolveByVideoId(yt.videoId)
                    lastStreamDiagnostic = resolved.diagnostic
                    resolved.url
                }
                val coverBytes = yandexApi?.downloadCoverBytes(yt.coverUrl)
                val meta = MediaMetadata.Builder()
                    .setTitle(yt.title).setArtist(yt.artist)
                    .apply {
                        yt.coverUrl?.let { setArtworkUri(Uri.parse(it)) }
                        if (coverBytes != null) setArtworkData(coverBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }.build()
                val mediaId = "ytmusic:${yt.videoId}"
                val item = MediaItem.Builder().setUri(Uri.parse(streamUrl)).setMediaId(mediaId).setMediaMetadata(meta).build()
                var existing = -1
                for (i in 0 until player.mediaItemCount) { if (player.getMediaItemAt(i).mediaId == mediaId) { existing = i; break } }
                val idx = if (existing >= 0) { player.replaceMediaItem(existing, item); existing } else { player.addMediaItem(item); player.mediaItemCount - 1 }
                player.seekToDefaultPosition(idx); player.prepare(); player.play()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Ошибка YT Music", Toast.LENGTH_LONG).show()
            } finally { resolvingTrackId = null }
        }
    }

    fun loadSpSaved() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching {
                spApi.getValidAccessToken()
                spSavedTracks = spApi.fetchSavedTracks()
            }.onFailure { yandexError = it.message ?: "Ошибка Spotify" }
            yandexLoading = false
        }
    }

    fun loadSpotifyHome() {
        val requestId = ++spotifyHomeRequestId
        coroutineScope.launch {
            spotifyHomeLoading = true
            spotifyHomeError = null
            val result = runCatching {
                spApi.getValidAccessToken()
                spSavedTracks = spApi.fetchSavedTracks()
            }
            if (requestId != spotifyHomeRequestId) return@launch
            result.onFailure { spotifyHomeError = it.message ?: "Ошибка Spotify" }
            spotifyHomeLoading = false
        }
    }

    val pkceExchangeInProgress = remember { AtomicBoolean(false) }

    LaunchedEffect(pkceCallbackCode.value) {
        val code = pkceCallbackCode.value
        val state = pkceCallbackState.value
        val error = pkceCallbackError.value
        if (error != null) {
            spotifyHomeError = "Ошибка Spotify (PKCE): $error"
            pkceCallbackCode.value = null
            pkceCallbackState.value = null
            pkceCallbackError.value = null
            return@LaunchedEffect
        }
        if (code.isNullOrBlank()) return@LaunchedEffect
        if (!pkceExchangeInProgress.compareAndSet(false, true)) {
            // Защита от параллельного обмена: новый callback не запускает второй обмен.
            pkceCallbackCode.value = null
            pkceCallbackState.value = null
            pkceCallbackError.value = null
            return@LaunchedEffect
        }
        try {
            if (spStore.isPkceAuthenticated()) {
                spStore.putPkceCodeVerifier(null)
                spStore.putPkceState(null)
                pkceCallbackCode.value = null
                pkceCallbackState.value = null
                pkceCallbackError.value = null
                return@LaunchedEffect
            }
            // Защита от повторного/параллельного обмена одного authorization code.
            pkceCallbackCode.value = null
            val storedState = spStore.getPkceState()
            val codeVerifier = spStore.getPkceCodeVerifier()
            if (storedState == null || storedState != state || codeVerifier == null) {
                spotifyHomeError = "Ошибка Spotify (PKCE): несовпадение состояния (state)"
                spStore.putPkceCodeVerifier(null)
                spStore.putPkceState(null)
                pkceCallbackCode.value = null
                pkceCallbackState.value = null
                pkceCallbackError.value = null
                return@LaunchedEffect
            }
            runCatching {
                spApi.exchangeCodeForTokens(code, codeVerifier)
            }.onSuccess {
                spStore.putPkceCodeVerifier(null)
                spStore.putPkceState(null)
                spToken = spStore.getAccessToken()
                spIsGuest = spStore.isGuest()
                spHasDc = spStore.getSpDc() != null || spStore.isPkceAuthenticated()
                spotifyHomeError = null
                loadSpotifyHome()
                showSpDialog = false
            }.onFailure { err ->
                spStore.putPkceCodeVerifier(null)
                spStore.putPkceState(null)
                spotifyHomeError = "Ошибка Spotify (PKCE): ${err.message ?: err}"
            }
            pkceCallbackCode.value = null
            pkceCallbackState.value = null
            pkceCallbackError.value = null
        } finally {
            pkceExchangeInProgress.set(false)
        }
    }

    fun loadSpPlaylists() {
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching {
                spApi.getValidAccessToken()
                spPlaylists = spApi.fetchUserPlaylists()
            }.onFailure { yandexError = it.message ?: "Ошибка плейлистов Spotify" }
            yandexLoading = false
        }
    }

    fun openSpPlaylist(pl: SpotifyPlaylist) {
        selectedSpPlaylist = pl; spPlaylistTracks = emptyList()
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching {
                spApi.getValidAccessToken()
                spPlaylistTracks = spApi.fetchPlaylistTracks(pl.id)
            }.onFailure { yandexError = it.message ?: "Ошибка треков плейлиста" }
            yandexLoading = false
        }
    }

    fun searchSpotify(q: String) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) { spSearchTracks = emptyList(); return }
        coroutineScope.launch {
            yandexLoading = true; yandexError = null
            runCatching {
                spApi.getValidAccessToken()
                spSearchTracks = spApi.searchTracks(trimmed)
            }.onFailure { yandexError = it.message ?: "Ошибка поиска Spotify" }
            yandexLoading = false
        }
    }

    fun searchYandex(searchQuery: String) {
        val api = yandexApi ?: return
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            yandexSearchTracks = emptyList()
            yandexError = null
            return
        }
        coroutineScope.launch {
            yandexLoading = true
            yandexError = null
            runCatching { api.searchTracks(trimmed) }
                .onSuccess { yandexSearchTracks = it }
                .onFailure { yandexError = it.message ?: "Ошибка поиска в Яндекс Музыке" }
            yandexLoading = false
        }
    }

    var similarTracks by remember { mutableStateOf<List<YandexTrack>>(emptyList()) }

    fun playYandexTrack(track: YandexTrack) {
        val api = yandexApi
        val player = controller ?: run {
            Toast.makeText(context, "Проигрыватель ещё подключается", Toast.LENGTH_SHORT).show()
            return
        }
        if (resolvingTrackId != null) return

        coroutineScope.launch {
            similarTracks = emptyList()
            resolvingTrackId = track.id
            try {
                val localFile = TrackDownloader.findAudioFile(context, track.id)
                val streamUrl = if (localFile != null) {
                    lastStreamDiagnostic = "offline (${localFile.name})"
                    Uri.fromFile(localFile).toString()
                } else {
                    val isRestartingSame = player.currentMediaItem?.mediaId == "yandex:${track.id}" || player.playerError != null
                    val resolved = streamResolver.resolve(
                        title = track.title,
                        artist = track.artist,
                        expectedDurationMs = track.durationMs,
                        forceRefresh = isRestartingSame
                    )
                    lastStreamDiagnostic = resolved.diagnostic
                    resolved.url
                }
                val coverBytes = api?.downloadCoverBytes(track.coverUrl)

                val metadataBuilder = MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                track.coverUrl?.takeIf { it.isNotBlank() }?.let { coverUrl ->
                    metadataBuilder.setArtworkUri(Uri.parse(coverUrl))
                }
                if (coverBytes != null) {
                    metadataBuilder.setArtworkData(coverBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                }

                val mediaId = "yandex:${track.id}"
                val item = MediaItem.Builder()
                    .setUri(Uri.parse(streamUrl))
                    .setMediaId(mediaId)
                    .setMediaMetadata(metadataBuilder.build())
                    .build()

                if (coverBytes != null) {
                    val decoded = withContext(Dispatchers.Default) {
                        decodeSampledArtwork(coverBytes, 192)
                    }
                    if (decoded != null) {
                        trackArtworks[streamUrl] = decoded
                        yandexCovers[track.id] = decoded
                    }
                }

                var existingIndex = -1
                for (i in 0 until player.mediaItemCount) {
                    if (player.getMediaItemAt(i).mediaId == mediaId) {
                        existingIndex = i
                        break
                    }
                }

                val targetIndex = if (existingIndex >= 0) {
                    player.replaceMediaItem(existingIndex, item)
                    existingIndex
                } else {
                    player.addMediaItem(item)
                    player.mediaItemCount - 1
                }

                player.seekToDefaultPosition(targetIndex)
                player.prepare()
                player.play()

                if (yandexWaveTracks.any { it.id == track.id } && yandexWaveTracks.indexOfFirst { it.id == track.id } >= yandexWaveTracks.size - 3) loadYandexWave(append = true)
                val activeList = listOf(yandexWaveTracks, yandexPlaylistTracks, yandexSearchTracks, yandexLikedTracks, yandexChartTracks)
                    .firstOrNull { list -> list.any { it.id == track.id } }
                    .orEmpty()
                val nextIndex = activeList.indexOfFirst { it.id == track.id } + 1
                if (nextIndex in activeList.indices) {
                    val nextTrack = activeList[nextIndex]
                    coroutineScope.launch(Dispatchers.IO) {
                        runCatching {
                            streamResolver.resolve(
                                title = nextTrack.title,
                                artist = nextTrack.artist,
                                expectedDurationMs = nextTrack.durationMs
                            )
                        }
                        if (yandexCovers[nextTrack.id] == null) {
                            val nextBytes = api?.downloadCoverBytes(nextTrack.coverUrl)
                            if (nextBytes != null) {
                                decodeSampledArtwork(nextBytes, 192)?.let { bmp ->
                                    yandexCovers[nextTrack.id] = bmp
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    e.message ?: "Не удалось запустить трек",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                resolvingTrackId = null
            }
        }
    }

    fun downloadYandexTrack(track: YandexTrack) {
        if (downloadingTrackId != null) return
        coroutineScope.launch {
            downloadingTrackId = track.id
            try {
                val resolved = streamResolver.resolve(track.title, track.artist, track.durationMs)
                val coverBytes = yandexApi?.downloadCoverBytes(track.coverUrl)
                TrackDownloader.downloadTrack(context, track, resolved.url, coverBytes, resolved.mimeType)
                downloadedTracks = TrackDownloader.getDownloadedTracks(context)
                Toast.makeText(context, "Скачано: ${track.title}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: "Ошибка скачивания", Toast.LENGTH_LONG).show()
            } finally {
                downloadingTrackId = null
            }
        }
    }

    fun playDownloadedTrack(dl: DownloadedTrack) {
        playYandexTrack(YandexTrack(id = dl.id, title = dl.title, artist = dl.artist, albumId = null, durationMs = dl.durationMs, coverUrl = null))
    }

    fun changeFavorite(item: MediaItem) {
        savedStore.toggle(item)
        favorites = savedStore.getKeys()
    }

    fun buildQueueItem(track: YandexTrack, offlinePath: String? = null): MediaItem {
        val localFile = offlinePath?.let { java.io.File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val uriString = if (localFile != null) {
            Uri.fromFile(localFile).toString()
        } else {
            val identifier = if (track.id.startsWith("yt_")) {
                "ytmusic:" + track.id.removePrefix("yt_")
            } else {
                track.id
            }
            SavedTrack.buildUnresolvedUri(identifier, track.title, track.artist, track.durationMs)
        }
        val mediaId = when {
            track.id.startsWith("yandex:") || track.id.startsWith("ytmusic:") -> track.id
            else -> "yandex:${track.id}"
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setExtras(android.os.Bundle().apply { putLong("durationMs", track.durationMs) })
        track.coverUrl?.takeIf { it.isNotBlank() }?.let { metadata.setArtworkUri(Uri.parse(it)) }
        return MediaItem.Builder()
            .setUri(Uri.parse(uriString))
            .setMediaId(mediaId)
            .setMediaMetadata(metadata.build())
            .build()
    }

    fun playYandexList(tracks: List<YandexTrack>, clicked: YandexTrack) {
        val player = controller ?: return
        if (tracks.isEmpty()) return
        similarTracks = emptyList()
        val offlinePaths = TrackDownloader.getDownloadedTracks(context).associate { it.id to it.audioPath }
        val items = tracks.map { buildQueueItem(it, offlinePaths[it.id]) }
        val startIndex = tracks.indexOfFirst { it.id == clicked.id }.coerceAtLeast(0).coerceIn(0, items.lastIndex)
        player.setMediaItems(items, startIndex, 0L)
        player.prepare()
        player.play()
    }

    fun playSavedTracks(tracks: List<SavedTrack>, startIndex: Int) {
        val player = controller ?: return
        if (tracks.isEmpty()) return
        val items = tracks.map { it.toMediaItem() }
        player.setMediaItems(items, startIndex.coerceIn(0, items.lastIndex), 0L)
        player.prepare()
        player.play()
    }

    fun playTrack(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        player.seekToDefaultPosition(index)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    DisposableEffect(controller) {
        val player = controller
        fun update() {
            if (player == null) return
            val metadata = player.mediaMetadata
            val currentItem = player.currentMediaItem
            currentIndex = player.currentMediaItemIndex
            currentTitle = metadata.title?.toString()?.takeIf { it.isNotBlank() }
                ?: currentItem?.mediaId ?: "Музыка"
            currentArtist = metadata.artist?.toString()?.takeIf { it.isNotBlank() }
                ?: "Неизвестный исполнитель"
            currentArtworkBytes = metadata.artworkData
            currentArtworkKey = currentItem?.localConfiguration?.uri?.toString() ?: currentItem?.mediaId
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
        onDispose { player?.removeListener(listener) }
    }

    LaunchedEffect(controller) {
        val player = controller ?: return@LaunchedEffect
        while (true) {
            val duration = player.duration
            progress = if (duration > 0) {
                (player.currentPosition.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else 0f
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
            if (bitmap != null) trackArtworks[key] = bitmap
        }
    }

    val activeYtTracks: List<YtMusicTrack>? = when {
        tab == 0 && homeSource == "yt" -> ytExploreTracks
        tab == 0 && homeSource == "yt_home" && selectedYtPlaylist != null -> ytPlaylistTracks
        tab == 1 && searchSource == "yt" -> ytSearchTracks
        tab == 2 && librarySource == "yt_likes" && ytCookie != null -> ytLikedTracks
        else -> null
    }

    val activeSpTracks: List<SpotifyTrack>? = when {
        tab == 1 && searchSource == "spotify" -> spSearchTracks
        tab == 0 && homeSource == "spotify_home" -> spSavedTracks
        tab == 2 && librarySource == "spotify" -> spSavedTracks
        tab == 2 && librarySource == "sp_playlists" && selectedSpPlaylist != null -> spPlaylistTracks
        else -> null
    }

    val activeYandexTracks: List<YandexTrack>? = when {
        tab == 0 && homeSource == "wave" && isYandexConnected -> yandexWaveTracks
        tab == 0 && homeSource == "likes" && isYandexConnected -> yandexLikedTracks
        tab == 0 && homeSource == "chart" && isYandexConnected -> yandexChartTracks
        tab == 1 && searchSource == "yandex" && isYandexConnected -> yandexSearchTracks
        tab == 2 && librarySource == "yandex" && isYandexConnected -> yandexLikedTracks
        tab == 2 && librarySource == "playlists" && selectedPlaylist != null && isYandexConnected -> yandexPlaylistTracks
        else -> null
    }

    var lyricsTrackDialog by remember { mutableStateOf<YandexTrack?>(null) }
    val autoNext by rememberUpdatedState<(String) -> Unit> { mediaId ->
            val id = mediaId.removePrefix("yandex:")
            val list = listOf(yandexWaveTracks, yandexPlaylistTracks, yandexSearchTracks,
                yandexLikedTracks, yandexChartTracks, similarTracks).firstOrNull { l -> l.any { it.id == id } }.orEmpty()
        val next = list.getOrNull(list.indexOfFirst { it.id == id } + 1)
        val api = yandexApi
        if (next != null) playYandexTrack(next)
        else if (api != null && mediaId.startsWith("yandex:")) coroutineScope.launch {
            runCatching { api.fetchSimilar(id) }.onSuccess { found ->
                similarTracks = found.filter { t -> queue.none { it.mediaId == "yandex:${t.id}" } }
                similarTracks.firstOrNull()?.let { playYandexTrack(it) }
            }.onFailure { Toast.makeText(context, "Не удалось найти похожие", Toast.LENGTH_SHORT).show() }
        }
    }
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                val player = controller ?: return
                if (state == Player.STATE_ENDED && !player.hasNextMediaItem()) {
                    player.currentMediaItem?.mediaId?.let { autoNext(it) }
                }
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }

    val mixStore = remember { UnifiedPlaylistStore(context) }
    var unifiedMixes by remember { mutableStateOf(mixStore.getAll()) }
    var selectedMixId by remember { mutableStateOf<String?>(null) }
    var tracksToMerge by remember { mutableStateOf<List<YandexTrack>?>(null) }
    var newMixTitleInput by remember { mutableStateOf("") }
    var showWelcomeDialog by remember {
        mutableStateOf(!preferences.getBoolean("welcome_shown", false) && !isYandexConnected && ytCookie == null && spToken == null)
    }

    LaunchedEffect(Unit) {
        if (homeSource == "queue") {
            homeSource = "home"
            if (isYandexConnected) loadHomeFeed()
        }
    }

    LaunchedEffect(tab, searchSource, query, yandexApi) {
        if (tab == 1 && searchSource == "spotify") {
            val trimmed = query.trim()
            if (trimmed.length >= 2) { delay(if (screen == "player") 450L else 1500L); searchSpotify(trimmed) }
            return@LaunchedEffect
        }
        if (tab == 1 && searchSource == "yt") {
            val trimmed = query.trim()
            if (trimmed.length >= 2) { delay(if (screen == "player") 450L else 1500L); searchYtMusic(trimmed) }
            return@LaunchedEffect
        }
        if (tab == 1 && searchSource == "yandex" && yandexApi != null) {
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                delay(if (screen == "player") 450L else 1500L)
                searchYandex(trimmed)
            } else if (trimmed.isEmpty()) {
                yandexSearchTracks = emptyList()
                yandexError = null
            }
        }
    }

    LaunchedEffect(activeYandexTracks, yandexApi) {
        val api = yandexApi ?: return@LaunchedEffect
        val tracks = activeYandexTracks ?: return@LaunchedEffect
        for (track in tracks) {
            val url = track.coverUrl ?: continue
            if (loadedYandexCoverIds.containsKey(track.id)) continue
            loadedYandexCoverIds[track.id] = true
            val bitmap = withContext(Dispatchers.IO) {
                api.downloadCoverBytes(url)?.let { decodeSampledArtwork(it, 160) }
            }
            if (bitmap != null) {
                yandexCovers[track.id] = bitmap
            }
        }
    }

    val miniCover by produceState<ImageBitmap?>(initialValue = null, key1 = currentArtworkBytes) {
        value = null
        val bytes = currentArtworkBytes ?: return@produceState
        value = withContext(Dispatchers.Default) { decodeSampledArtwork(bytes, 192) }
    }

    val miniArtwork = miniCover ?: currentArtworkKey?.let { trackArtworks[it] }

    BackHandler(enabled = screen != "main" || tab != 0) {
        if (screen != "main") screen = "main" else tab = 0
    }

    if (screen == "player") {
        NativePlayerScreen(controller = controller, onBack = { screen = "main" })
        return
    }

    if (showWelcomeDialog) {
        AlertDialog(
            onDismissRequest = {
                preferences.edit().putBoolean("welcome_shown", true).apply()
                showWelcomeDialog = false
            },
            title = { Text("Добро пожаловать в Muzon", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Выберите сервис для входа или слушайте музыку без регистрации:", fontSize = 14.sp, color = TextSecondary)
                    Button(
                        onClick = {
                            preferences.edit().putBoolean("welcome_shown", true).apply()
                            showWelcomeDialog = false
                            showYandexAuthDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD600), contentColor = Color.Black)
                    ) { Text("Войти в Яндекс Музыку", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = {
                            preferences.edit().putBoolean("welcome_shown", true).apply()
                            showWelcomeDialog = false
                            showYtCookieDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4E45), contentColor = Color.White)
                    ) { Text("Войти в YouTube Music", fontWeight = FontWeight.Bold) }
                    Button(
                        onClick = {
                            preferences.edit().putBoolean("welcome_shown", true).apply()
                            showWelcomeDialog = false
                            showSpDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black)
                    ) { Text("Войти в Spotify", fontWeight = FontWeight.Bold) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preferences.edit().putBoolean("welcome_shown", true).apply()
                    showWelcomeDialog = false
                }) { Text("Продолжить без входа") }
            }
        )
    }

    if (tracksToMerge != null) {
        val pending = tracksToMerge!!
        AlertDialog(
            onDismissRequest = { tracksToMerge = null },
            title = { Text("Добавить в микс (${pending.size} трек.)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newMixTitleInput,
                        onValueChange = { newMixTitleInput = it },
                        label = { Text("Новый микс (название)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            mixStore.createPlaylist(newMixTitleInput, pending)
                            unifiedMixes = mixStore.getAll()
                            newMixTitleInput = ""
                            tracksToMerge = null
                            Toast.makeText(context, "Создан новый микс!", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("+ Создать и перенести") }
                    if (unifiedMixes.isNotEmpty()) {
                        Text("Или объединить с существующим:", fontSize = 13.sp, color = TextSecondary)
                        unifiedMixes.forEach { mix ->
                            OutlinedButton(
                                onClick = {
                                    mixStore.mergeTracksInto(mix.id, pending)
                                    unifiedMixes = mixStore.getAll()
                                    tracksToMerge = null
                                    Toast.makeText(context, "Добавлено в «${mix.title}»", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("${mix.title} (${mix.tracks.size})") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { tracksToMerge = null }) { Text("Отмена") } }
        )
    }

    if (lyricsTrackDialog != null) {
        val lt = lyricsTrackDialog!!
        var lText by remember(lt.id) { mutableStateOf<String?>(null) }
        LaunchedEffect(lt.id) {
            try {
                lText = LyricsRepository.fetchLyrics(lt.title, lt.artist, context)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lText = "Не удалось загрузить текст: ${e.message ?: "неизвестная ошибка"}"
            }
        }
        AlertDialog(
            onDismissRequest = { lyricsTrackDialog = null },
            title = { Text("${lt.title} — ${lt.artist}", maxLines = 2) },
            text = {
                if (lText == null) Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
                else Column(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())) { Text(lText.orEmpty(), fontSize = 14.sp, lineHeight = 20.sp) }
            },
            confirmButton = { TextButton(onClick = { lyricsTrackDialog = null }) { Text("Закрыть") } }
        )
    }

    if (showSpDialog) {
        SpotifyLoginDialog(onDismiss = { showSpDialog = false })
    }

    if (showYtCookieDialog) {
        YtMusicWebLoginDialog(
            onDismiss = { showYtCookieDialog = false },
            onCookieCaptured = { cookie ->
                ytCookieStore.saveCookie(cookie)
                ytCookie = ytCookieStore.getCookie()
                showYtCookieDialog = false
                Toast.makeText(context, "YouTube Music подключён!", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showYandexAuthDialog) {
        YandexAuthDialog(
            onDismiss = { showYandexAuthDialog = false },
            onSuccess = { token ->
                yandexTokenStore.save(token)
                yandexToken = token
                yandexWaveTracks = emptyList()
                yandexChartTracks = emptyList()
                yandexLikedTracks = emptyList()
                yandexError = null
                homeError = null
                waveError = null
                homeRequestId++
                waveRequestId++
                homeLoading = false
                waveLoading = false
                lastStreamDiagnostic = null
                showYandexAuthDialog = false
            }
        )
    }

    if (showManualTokenDialog) {
        AlertDialog(
            onDismissRequest = { showManualTokenDialog = false },
            containerColor = Panel,
            title = {
                Text("Токен Яндекс Музыки", color = TextPrimary, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Вставьте OAuth-токен с правами доступа к Яндекс Музыке (например, y0_...).",
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = manualTokenInput,
                        onValueChange = { manualTokenInput = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("y0_...") }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = manualTokenInput.trim()
                        if (trimmed.isNotEmpty()) {
                            yandexTokenStore.save(trimmed)
                            yandexToken = trimmed
                            yandexWaveTracks = emptyList()
                            yandexChartTracks = emptyList()
                            yandexLikedTracks = emptyList()
                            yandexError = null
                            homeError = null
                            waveError = null
                            homeRequestId++
                            waveRequestId++
                            homeLoading = false
                            waveLoading = false
                            lastStreamDiagnostic = null
                            manualTokenInput = ""
                            showManualTokenDialog = false
                            Toast.makeText(context, "Токен сохранён", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualTokenDialog = false }) {
                    Text("Отмена", color = TextSecondary)
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .muzonBackground()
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
                    0 -> "Muzon"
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
                var waveSetting by rememberSaveable { mutableStateOf<String?>(null) }
                var waveAutoPlay by remember { mutableStateOf(false) }
                LaunchedEffect(waveAutoPlay, yandexWaveTracks) {
                    if (waveAutoPlay && yandexWaveTracks.isNotEmpty()) {
                        waveAutoPlay = false
                        playYandexList(yandexWaveTracks, yandexWaveTracks.first())
                    }
                }
                fun startWave() {
                    val api = yandexApi ?: run {
                        waveError = "Войдите в Яндекс Музыку в Настройках"
                        return
                    }
                    homeSource = "wave"
                    api.waveSetting = waveSetting
                    yandexWaveTracks = emptyList()
                    waveError = null
                    waveAutoPlay = true
                    loadYandexWave()
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    @Composable
                    fun source(id: String, title: String, selected: Boolean, load: () -> Unit) {
                        FilterChip(selected = selected,
                            onClick = {
                                homeSource = id
                                android.util.Log.d("HomeTabs", "tab=$id")
                                load()
                            }, label = { Text(title) })
                    }
                    source(
                        "home", "Главная",
                        selected = homeSource == "home" || homeSource == "chart" || homeSource == "yt" || homeSource == "likes"
                    ) {
                        if (isYandexConnected) loadHomeFeed() else homeError = null
                    }
                    source("wave", "Волна", selected = homeSource == "wave") {
                        if (!isYandexConnected) {
                            waveError = "Войдите в Яндекс Музыку в Настройках"
                        } else if (yandexWaveTracks.isEmpty()) {
                            loadYandexWave()
                        }
                    }
                    source("spotify_home", "Spotify", selected = homeSource == "spotify_home") {
                        if (spToken == null) {
                            spotifyHomeError = "Войдите в Spotify в Настройках"
                        } else if (spSavedTracks.isEmpty()) {
                            loadSpotifyHome()
                        }
                    }
                    source("yt_home", "YouTube", selected = homeSource == "yt_home") {
                        if (ytCookie == null) {
                            homeError = "Войдите в YouTube Music в Настройках"
                        } else if (ytPlaylists.isEmpty()) {
                            loadYtPlaylists()
                        }
                    }
                    source("queue", "Очередь (${queue.size})", selected = homeSource == "queue") {}
                }
                Spacer(Modifier.height(6.dp))
                if (homeSource == "home") {
                    fun openMix(id: String?) {
                        unifiedMixes = mixStore.getAll()
                        selectedMixId = id
                        librarySource = "mixes"
                        tab = 2
                    }
                    LaunchedEffect(yandexApi) {
                        if (isYandexConnected) loadHomeFeed()
                    }
                    if (homeLoading && yandexLikedTracks.isEmpty() && yandexChartTracks.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = Accent)
                                Spacer(Modifier.height(12.dp))
                                Text("Загрузка главной…", color = TextSecondary, fontSize = 14.sp)
                            }
                        }
                    } else {
                        if (homeError != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = Panel
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(homeError ?: "Ошибка", color = PinkAccent, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { loadHomeFeed(force = true) }) { Text("Повторить", color = Accent) }
                                }
                            }
                        }
                        HomeFeed(
                            api = yandexApi,
                            liked = yandexLikedTracks,
                            chart = yandexChartTracks,
                            onTrack = { t ->
                            when {
                                yandexLikedTracks.any { it.id == t.id } -> playYandexList(yandexLikedTracks, t)
                                yandexChartTracks.any { it.id == t.id } -> playYandexList(yandexChartTracks, t)
                                else -> playYandexTrack(t)
                            }
                        },
                            modifier = Modifier.weight(1f),
                            playlists = mixStore.getAll(),
                            wave = {
                                if (isYandexConnected) {
                                    WaveHero(waveSetting, onPlay = { startWave() },
                                        onSetting = { waveSetting = it; startWave() })
                                }
                            },
                            onFavorites = { librarySource = "favorites"; onlyFavorites = true; tab = 2 },
                            onDownloads = { librarySource = "offline"; tab = 2 },
                            onChart = { homeSource = "chart"; loadYandexChart() },
                            onYoutube = { homeSource = "yt"; loadYtExplore() },
                            onPlaylist = { openMix(it) },
                            onNewPlaylist = { openMix(mixStore.createPlaylist("").id) }
                        )
                    }
                }
            }

            if (tab == 1) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    placeholder = {
                        Text(
                            if (searchSource == "yandex" && isYandexConnected) {
                                "Трек или исполнитель в Яндексе"
                            } else {
                                "Название трека"
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    query = ""
                                    yandexSearchTracks = emptyList()
                                    yandexError = null
                                }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Очистить")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (searchSource == "yandex" && isYandexConnected) {
                                searchYandex(query)
                            }
                        }
                    )
                )
                Spacer(Modifier.height(10.dp))
                val searchPills = buildList {
                    add(Triple("yt", "YT Music") { searchSource = "yt"; if (query.trim().length >= 2) searchYtMusic(query) })
                    if (isYandexConnected) {
                        add(Triple("yandex", "Яндекс") { searchSource = "yandex"; if (query.trim().length >= 2) searchYandex(query) })
                    }
                    if (spToken != null) {
                        add(Triple("spotify", "Spotify") { searchSource = "spotify"; if (query.trim().length >= 2) searchSpotify(query) })
                    }
                    add(Triple("queue", "В очереди") { searchSource = "queue" })
                }
                SourcePillRow(items = searchPills, selectedKey = searchSource)
                Spacer(Modifier.height(12.dp))
            }

            if (tab == 2) {
                val libPills = buildList {
                    add(Triple("mixes", "Мои миксы (${unifiedMixes.size})") { librarySource = "mixes"; selectedMixId = null; unifiedMixes = mixStore.getAll() })
                    add(Triple("all", "Все треки") { librarySource = "all"; onlyFavorites = false })
                    add(Triple("favorites", "Избранное (${favorites.size})") { librarySource = "favorites"; onlyFavorites = true })
                    if (isYandexConnected) {
                        add(Triple("yandex", "Яндекс") { librarySource = "yandex"; if (yandexLikedTracks.isEmpty()) loadYandexLiked() })
                        add(Triple("playlists", "Плейлисты") { librarySource = "playlists"; selectedPlaylist = null; if (yandexPlaylists.isEmpty()) loadYandexPlaylists() })
                    }
                    if (ytCookie != null) {
                        add(Triple("yt_likes", "YT Лайки") { librarySource = "yt_likes"; if (ytLikedTracks.isEmpty()) loadYtLiked() })
                    }
                    if (spToken != null) {
                        add(Triple("spotify", "Spotify") { librarySource = "spotify"; if (spSavedTracks.isEmpty()) loadSpSaved() })
                        add(Triple("sp_playlists", "SP Плейлисты") { librarySource = "sp_playlists"; selectedSpPlaylist = null; if (spPlaylists.isEmpty()) loadSpPlaylists() })
                    }
                    add(Triple("offline", "Скачанное (${downloadedTracks.size})") { librarySource = "offline"; downloadedTracks = TrackDownloader.getDownloadedTracks(context) })
                }
                SourcePillRow(items = libPills, selectedKey = librarySource)
                Spacer(Modifier.height(12.dp))
            }

            if (tab == 0 && homeSource == "home") {
            } else if (tab == 0 && homeSource == "wave") {
                YandexTrackList(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    tracks = if (isYandexConnected) yandexWaveTracks else emptyList(),
                    covers = yandexCovers,
                    loading = waveLoading,
                    error = when {
                        !isYandexConnected -> "Войдите в Яндекс Музыку в Настройках"
                        else -> waveError
                    },
                    emptyMessage = "Волна пока пуста",
                    currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                    isPlaying = playing,
                    resolvingTrackId = resolvingTrackId,
                    onRetry = { if (isYandexConnected) loadYandexWave() },
                    downloadedIds = downloadedTracks.map { it.id }.toSet(),
                    downloadingTrackId = downloadingTrackId,
                    onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                    onDownloadClick = { downloadYandexTrack(it) },
                    onTrackClick = { playYandexList(yandexWaveTracks, it) }
                )
            } else if (tab == 0 && homeSource == "spotify_home") {
                YandexTrackList(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    tracks = spSavedTracks.map { YandexTrack(id = "sp_${it.id}", title = it.title, artist = it.artist, albumId = null, durationMs = it.durationMs, coverUrl = it.coverUrl) },
                    covers = yandexCovers,
                    loading = spotifyHomeLoading,
                    error = spotifyHomeError,
                    emptyMessage = "В Spotify пока нет любимых треков",
                    currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                    isPlaying = playing,
                    resolvingTrackId = resolvingTrackId,
                    onRetry = { loadSpotifyHome() },
                    downloadedIds = downloadedTracks.map { it.id }.toSet(),
                    downloadingTrackId = downloadingTrackId,
                    onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                    onDownloadClick = { downloadYandexTrack(it) },
                    onTrackClick = { playYandexTrack(it) }
                )
            } else if (tab == 3) {
                LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Жидкое стекло", color = TextPrimary, modifier = Modifier.weight(1f))
                        Switch(checked = Glass.on, onCheckedChange = { Glass.set(context, it) })
                    }
                }
                item {
                    var tick by remember { mutableIntStateOf(0) }
                    val stats = remember(tick) {
                        fun dirBytes(f: java.io.File?): Long = f?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
                        val lyr = dirBytes(java.io.File(context.filesDir, "lyrics_cache"))
                        val exo = dirBytes(java.io.File(context.cacheDir, "media3_audio_cache")) + dirBytes(java.io.File(context.cacheDir, "exo_cache"))
                        val dl = TrackDownloader.getDownloadedTracks(context).sumOf { it.sizeBytes }
                        Triple(lyr, exo, dl)
                    }
                    fun fmtMb(b: Long) = String.format("%.1f МБ", b / (1024f * 1024f))
                    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text("Хранилище и кэш", color = Accent, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("Потоковый кэш: ${fmtMb(stats.second)}", color = TextPrimary, fontSize = 14.sp)
                            Text("Кэш текстов (LrcLib): ${fmtMb(stats.first)}", color = TextPrimary, fontSize = 14.sp)
                            Text("Скачанные треки: ${fmtMb(stats.third)}", color = TextSecondary, fontSize = 14.sp)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { java.io.File(context.filesDir, "lyrics_cache").deleteRecursively(); tick++ }, modifier = Modifier.weight(1f)) { Text("Очистить тексты", fontSize = 12.sp) }
                                OutlinedButton(onClick = { java.io.File(context.cacheDir, "media3_audio_cache").deleteRecursively(); java.io.File(context.cacheDir, "exo_cache").deleteRecursively(); tick++ }, modifier = Modifier.weight(1f)) { Text("Очистить кэш", fontSize = 12.sp) }
                            }
                        }
                    }
                }
                    item {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Text(text = "Проигрыватель", color = Accent, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Spacer(Modifier.height(12.dp))
                                Text(text = "Фоновое воспроизведение", color = TextPrimary)
                                Spacer(Modifier.height(6.dp))
                                Text(text = if (controller != null) "Проигрыватель подключён" else "Подключение...", color = TextSecondary)
                                Spacer(Modifier.height(14.dp))
                                Button(onClick = { screen = "player" }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Открыть проигрыватель")
                                }
                            }
                        }
                    }
                    item {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Text(text = "Яндекс Музыка", color = Accent, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Spacer(Modifier.height(8.dp))
                                if (isYandexConnected) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = Color(0xFF4ADE80),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(text = "Аккаунт подключён", color = Color(0xFF4ADE80), fontWeight = FontWeight.Medium)
                                    }
                                    lastStreamDiagnostic?.let { diag ->
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = "Диагностика: $diag",
                                            color = TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    TextButton(
                                        onClick = { showManualTokenDialog = true },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Заменить токен вручную", color = Accent, fontSize = 13.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { logoutYandex() },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Выйти", color = PinkAccent)
                                    }
                                } else {
                                    Text(text = "Вход через Яндекс ID (WebView) или по токену", color = TextSecondary)
                                    Spacer(Modifier.height(12.dp))
                                    Button(
                                        onClick = { showYandexAuthDialog = true },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFFFD600),
                                            contentColor = Color.Black
                                        )
                                    ) {
                                        Text("Войти", fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    TextButton(
                                        onClick = { showManualTokenDialog = true },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Вставить токен вручную", color = Accent, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(text = "Spotify", color = Color(0xFF1DB954), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Spacer(Modifier.height(6.dp))
                            val hasDc = spStore.getSpDc() != null || spStore.isPkceAuthenticated()
                            Text(text = if (hasDc) "Вход выполнен (Личный аккаунт)" else "Гостевой режим (Публичный доступ)", color = if (hasDc) Color(0xFF4ADE80) else TextSecondary, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { showSpDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black)
                            ) { Text(if (hasDc) "Войти в другой аккаунт" else "Войти в аккаунт", fontWeight = FontWeight.Bold) }
                            if (hasDc) {
                                TextButton(onClick = {
                                    spStore.clear()
                                    spToken = spStore.getAccessToken()
                                    spSavedTracks = emptyList()
                                    spPlaylists = emptyList()
                                    spotifyHomeError = null
                                    spotifyHomeRequestId++
                                    spotifyHomeLoading = false
                                    Toast.makeText(context, "Вы вышли из аккаунта Spotify", Toast.LENGTH_SHORT).show()
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Выйти", color = PinkAccent, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    }
                    item {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(text = "YouTube Music", color = Color(0xFFFF4E45), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Spacer(Modifier.height(6.dp))
                            Text(text = if (ytCookie != null) "Аккаунт подключён (Cookie активны)" else "Поиск и чарты работают без входа", color = if (ytCookie != null) Color(0xFF4ADE80) else TextSecondary, fontSize = 13.sp)
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(onClick = { ytCookieInput = ytCookie.orEmpty(); showYtCookieDialog = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                                Text(if (ytCookie != null) "Обновить вход YT Music" else "Войти в YouTube Music", color = Accent)
                            }
                    if (ytCookie != null) {
                                TextButton(onClick = { ytCookieStore.clear(); ytCookie = null; ytLikedTracks = emptyList() }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Удалить Cookie", color = PinkAccent, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                    }
                    item {
                        Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Panel) {
                            Column(modifier = Modifier.padding(18.dp)) {
                                Text(text = "О приложении", color = Accent, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Spacer(Modifier.height(10.dp))
                                Text(text = "Muzon", color = TextPrimary, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text(text = "Треков в очереди: ${queue.size}", color = TextSecondary)
                                Text(text = "В избранном: ${favorites.size}", color = TextSecondary)
                            }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            } else if (tab == 2 && librarySource == "favorites") {
                val savedItems = remember(favorites) { savedStore.getAll() }
                if (savedItems.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Default.FavoriteBorder, contentDescription = null, tint = PinkAccent, modifier = Modifier.size(58.dp))
                        Spacer(Modifier.height(12.dp))
                        Text("В избранном пока пусто", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("Нажимайте на сердечко в плеере или списке треков — сохранится сам трек, а не только очередь.", color = TextSecondary, fontSize = 13.sp)
                    }
                } else {
                    Column(Modifier.fillMaxWidth().weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("${savedItems.size} сохранённых треков", color = TextSecondary, fontSize = 13.sp)
                            Row {
                                TextButton(onClick = { playSavedTracks(savedItems.shuffled(), 0) }) { Text("Перемешать", color = Accent, fontSize = 13.sp) }
                                Button(onClick = { playSavedTracks(savedItems, 0) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                                    Text("▶ Играть", fontSize = 13.sp)
                                }
                            }
                        }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(savedItems, key = { _, item -> item.key }) { index, item ->
                                Surface(
                                    onClick = { playSavedTracks(savedItems, index) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (index == currentIndex && item.mediaId == queue.getOrNull(currentIndex)?.mediaId) Color(0xFF392754) else Panel,
                                    shape = RoundedCornerShape(18.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(item.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Spacer(Modifier.height(3.dp))
                                            Text(item.artist, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = {
                                            savedStore.remove(item.key)
                                            favorites = savedStore.getKeys()
                                        }) {
                                            Icon(Icons.Default.Favorite, contentDescription = "Убрать из избранного", tint = PinkAccent)
                                        }
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(12.dp)) }
                        }
                    }
                }
            } else if (tab == 2 && librarySource == "offline") {
                if (downloadedTracks.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("Нет скачанных треков. Нажмите ↓ рядом с песней.", color = TextSecondary, fontSize = 14.sp)
                    }
                } else {
                    val totalMb = downloadedTracks.sumOf { it.sizeBytes } / (1024.0 * 1024.0)
                    Text(
                        text = String.format("Music/UnifiedMusic • %.1f МБ", totalMb),
                        color = TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(downloadedTracks, key = { it.id }) { dl ->
                            Surface(
                                onClick = { playDownloadedTrack(dl) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = Panel
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(dl.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${dl.artist} • %.1f МБ".format(dl.sizeBytes / (1024.0 * 1024.0)), color = TextSecondary, fontSize = 12.sp, maxLines = 1)
                                    }
                                    TextButton(onClick = {
                                        TrackDownloader.deleteTrack(context, dl)
                                        downloadedTracks = TrackDownloader.getDownloadedTracks(context)
                                    }) {
                                        Text("Удалить", color = PinkAccent, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (tab == 2 && librarySource == "playlists" && selectedPlaylist == null && isYandexConnected) {
                if (yandexLoading) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
                } else if (yandexError != null) {
                    Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(yandexError ?: "Ошибка", color = PinkAccent)
                        Button(onClick = { loadYandexPlaylists() }) { Text("Повторить") }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(yandexPlaylists.size) { idx ->
                            val pl = yandexPlaylists[idx]
                            Surface(onClick = { openYandexPlaylist(pl) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Panel) {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pl.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                        Text("Треков: ${pl.trackCount}", color = TextSecondary, fontSize = 13.sp)
                                    }
                                    Text("›", color = Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else if (tab == 2 && librarySource == "mixes") {
                val activeMix = unifiedMixes.firstOrNull { it.id == selectedMixId }
                if (activeMix == null) {
                    Column(Modifier.fillMaxWidth().weight(1f)) {
                        Button(
                            onClick = { newMixTitleInput = ""; tracksToMerge = emptyList() },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("+ Создать объединённый микс") }
                        var showImp by remember { mutableStateOf(false) }
                        var impTxt by remember { mutableStateOf("") }
                        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(mixStore.exportJson())); Toast.makeText(context, "JSON скопирован", Toast.LENGTH_SHORT).show() }, modifier = Modifier.weight(1f)) { Text("Экспорт JSON", fontSize = 12.sp) }
                            OutlinedButton(onClick = { impTxt = ""; showImp = true }, modifier = Modifier.weight(1f)) { Text("Импорт JSON", fontSize = 12.sp) }
                        }
                        if (showImp) AlertDialog(onDismissRequest = { showImp = false }, title = { Text("Импорт JSON") }, text = { OutlinedTextField(value = impTxt, onValueChange = { impTxt = it }, modifier = Modifier.fillMaxWidth().height(140.dp)) }, confirmButton = { TextButton(onClick = { val n = mixStore.importJson(impTxt); unifiedMixes = mixStore.getAll(); Toast.makeText(context, "Импортировано: $n", Toast.LENGTH_SHORT).show(); showImp = false }) { Text("Импорт") } }, dismissButton = { TextButton(onClick = { showImp = false }) { Text("Отмена") } })
                        if (unifiedMixes.isEmpty()) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Text("Нажмите «+» у любого трека или перенесите плейлист", color = TextSecondary)
                            }
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(unifiedMixes.size) { idx ->
                                    val mix = unifiedMixes[idx]
                                    Surface(onClick = { selectedMixId = mix.id }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Panel) {
                                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(mix.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                                Text("Треков: ${mix.tracks.size}", color = TextSecondary, fontSize = 13.sp)
                                            }
                                            TextButton(onClick = { mixStore.deletePlaylist(mix.id); unifiedMixes = mixStore.getAll() }) {
                                                Text("Удалить", color = PinkAccent, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selectedMixId = null }) { Text("← Все миксы (${activeMix.title})", color = Accent) }
                        Row {
                            TextButton(onClick = { coroutineScope.launch {
                                val miss = activeMix.tracks.filter { !TrackDownloader.isDownloaded(context, it.id) }
                                Toast.makeText(context, "Скачивание: ${miss.size}", Toast.LENGTH_SHORT).show()
                                for (tr in miss) { runCatching { downloadingTrackId = tr.id; val r = streamResolver.resolve(tr.title, tr.artist, tr.durationMs); TrackDownloader.downloadTrack(context, tr, r.url, yandexApi?.downloadCoverBytes(tr.coverUrl), r.mimeType); downloadedTracks = TrackDownloader.getDownloadedTracks(context) } }
                                downloadingTrackId = null; Toast.makeText(context, "Готово!", Toast.LENGTH_SHORT).show()
                            } }) { Text("⬇ Скачать всё", color = Accent, fontSize = 12.sp) }
                            TextButton(onClick = { activeMix.tracks.firstOrNull()?.let { playYandexList(activeMix.tracks, it) } }) { Text("▶ Играть", color = Accent) }
                        }
                    }
                    YandexTrackList(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        tracks = activeMix.tracks,
                        covers = yandexCovers,
                        loading = false,
                        error = null,
                        emptyMessage = "В миксе пока пусто",
                        currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                        isPlaying = playing,
                        resolvingTrackId = resolvingTrackId,
                        onRetry = {},
                        downloadedIds = downloadedTracks.map { it.id }.toSet(),
                        downloadingTrackId = downloadingTrackId,
                        onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                        onDownloadClick = { downloadYandexTrack(it) },
                        onTrackClick = { playYandexList(activeMix.tracks, it) }
                    )
                }
            } else if (tab == 2 && librarySource == "sp_playlists" && selectedSpPlaylist == null && spToken != null) {
                if (yandexLoading) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Accent) }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(spPlaylists.size) { idx ->
                            val pl = spPlaylists[idx]
                            Surface(onClick = { openSpPlaylist(pl) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = Panel) {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pl.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                        Text("Треков: ${pl.trackCount}", color = TextSecondary, fontSize = 13.sp)
                                    }
                                    Text("›", color = Color(0xFF1DB954), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else if (activeSpTracks != null) {
                if (tab == 2 && librarySource == "sp_playlists" && selectedSpPlaylist != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { selectedSpPlaylist = null }) { Text("← Все плейлисты", color = Color(0xFF1DB954)) }
                        if (spPlaylistTracks.isNotEmpty()) {
                            TextButton(onClick = {
                                newMixTitleInput = selectedSpPlaylist?.title.orEmpty()
                                tracksToMerge = spPlaylistTracks.map { YandexTrack(id="sp_${it.id}", title=it.title, artist=it.artist, albumId=null, durationMs=it.durationMs, coverUrl=it.coverUrl) }
                            }) { Text("+ В микс", color = Accent, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
                YandexTrackList(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    tracks = activeSpTracks.map { YandexTrack(id = "sp_${it.id}", title = it.title, artist = it.artist, albumId = null, durationMs = it.durationMs, coverUrl = it.coverUrl) },
                    covers = yandexCovers,
                    loading = yandexLoading,
                    error = yandexError,
                    emptyMessage = if (tab == 1 && query.trim().length < 2) "Введите запрос для Spotify" else "Треки не найдены",
                    currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                    isPlaying = playing,
                    resolvingTrackId = resolvingTrackId,
                    onRetry = {
                        when {
                            tab == 1 -> searchSpotify(query)
                            tab == 2 && librarySource == "sp_playlists" -> selectedSpPlaylist?.let { openSpPlaylist(it) }
                            else -> loadSpSaved()
                        }
                    },
                    downloadedIds = downloadedTracks.map { it.id }.toSet(),
                    downloadingTrackId = downloadingTrackId,
                    onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                    onDownloadClick = { downloadYandexTrack(it) },
                    onTrackClick = { playYandexTrack(it) }
                )
            } else if (activeYtTracks != null) {
                YandexTrackList(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    tracks = activeYtTracks.map { YandexTrack(id = "yt_${it.videoId}", title = it.title, artist = it.artist, albumId = null, durationMs = it.durationMs, coverUrl = it.coverUrl) },
                    covers = yandexCovers,
                    loading = yandexLoading,
                    error = yandexError,
                    emptyMessage = if (tab == 1 && query.trim().length < 2) "Введите запрос для YT Music" else "Треки не найдены",
                    currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                    isPlaying = playing,
                    resolvingTrackId = resolvingTrackId,
                    onRetry = {
                        when {
                            tab == 1 -> searchYtMusic(query)
                            tab == 2 -> loadYtLiked()
                            else -> loadYtExplore()
                        }
                    },
                    downloadedIds = downloadedTracks.map { it.id }.toSet(),
                    downloadingTrackId = downloadingTrackId,
                    onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                    onDownloadClick = { ytAsYa -> downloadYandexTrack(ytAsYa) },
                    onTrackClick = { ytAsYa ->
                        val orig = activeYtTracks.firstOrNull { "yt_${it.videoId}" == ytAsYa.id }
                        if (orig != null) playYtTrack(orig)
                    }
                )
            } else if (activeYandexTracks != null) {
                if (tab == 2 && librarySource == "playlists" && selectedPlaylist != null) {
                    TextButton(onClick = { selectedPlaylist = null }) { Text("← Все плейлисты (${selectedPlaylist?.title.orEmpty()})", color = Accent) }
                }
                val emptyMessage = when {
                    tab == 1 && query.trim().length < 2 -> "Введите название трека или исполнителя"
                    tab == 1 -> "В Яндекс Музыке ничего не найдено"
                    tab == 0 && homeSource == "chart" -> "Чарт пока пуст"
                    tab == 0 && homeSource == "wave" -> "Волна пока пуста"
                    else -> "В «Мне нравится» пока нет треков"
                }
                YandexTrackList(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    tracks = activeYandexTracks,
                    covers = yandexCovers,
                    loading = yandexLoading,
                    error = yandexError,
                    emptyMessage = emptyMessage,
                    currentMediaId = queue.getOrNull(currentIndex)?.mediaId,
                    isPlaying = playing,
                    resolvingTrackId = resolvingTrackId,
                    onRetry = {
                        when {
                            tab == 1 -> searchYandex(query)
                            tab == 0 && homeSource == "wave" -> loadYandexWave()
                            tab == 0 && homeSource == "chart" -> loadYandexChart()
                            tab == 2 && librarySource == "playlists" && selectedPlaylist != null -> selectedPlaylist?.let { openYandexPlaylist(it) }
                            else -> loadYandexLiked()
                        }
                    },
                    downloadedIds = downloadedTracks.map { it.id }.toSet(),
                    downloadingTrackId = downloadingTrackId,
                    onDownloadClick = { downloadYandexTrack(it) },
                    onAddToMixClick = { tracksToMerge = listOf(it) },
                    onLyricsClick = { lyricsTrackDialog = it },
                    onTrackClick = { playYandexList(activeYandexTracks, it) }
                )
            } else {
                val visibleTracks = queue.withIndex().filter { indexed ->
                    val item = indexed.value
                    val title = item.mediaMetadata.title?.toString() ?: item.mediaId
                    val artist = item.mediaMetadata.artist?.toString() ?: ""
                    when (tab) {
                        1 -> title.contains(query.trim(), ignoreCase = true) || artist.contains(query.trim(), ignoreCase = true)
                        2 -> !onlyFavorites || item.mediaId in favorites
                        else -> true
                    }
                }

                if (visibleTracks.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(imageVector = Icons.Default.LibraryMusic, contentDescription = null, tint = Accent, modifier = Modifier.size(62.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = when {
                                tab == 1 && query.isNotBlank() -> "Ничего не найдено"
                                tab == 2 && onlyFavorites -> "Нет избранных треков в очереди"
                                else -> "Добавь свою музыку"
                            },
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = { screen = "player" }, shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Открыть плеер")
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                                                    itemsIndexed(visibleTracks) { _, indexed ->
                            val index = indexed.index
                            val item = indexed.value
                            val selected = index == currentIndex
                            val title = if (selected) currentTitle else item.mediaMetadata.title?.toString() ?: item.mediaId
                            val artist = if (selected) currentArtist else item.mediaMetadata.artist?.toString() ?: "Неизвестный исполнитель"
                            val favorite = item.mediaId in favorites
                            val itemKey = item.localConfiguration?.uri?.toString() ?: item.mediaId
                            val itemArtwork = trackArtworks[itemKey]

                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable { playTrack(index) },
                                color = if (selected) Color(0xFF392754) else Panel,
                                shape = RoundedCornerShape(18.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Accent.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (itemArtwork != null) {
                                            Image(bitmap = itemArtwork, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                            if (selected && playing) {
                                                Box(
                                                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(imageVector = Icons.Default.Equalizer, contentDescription = null, tint = Accent, modifier = Modifier.size(24.dp))
                                                }
                                            }
                                        } else {
                                            Icon(
                                                imageVector = if (selected && playing) Icons.Default.Equalizer else Icons.Default.MusicNote,
                                                contentDescription = null,
                                                tint = Accent,
                                                modifier = Modifier.size(26.dp)
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(12.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(text = title, color = if (selected) Accent else TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(4.dp))
                                        Text(text = artist, color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }

                                    IconButton(onClick = { changeFavorite(item) }) {
                                        Icon(
                                            imageVector = if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                            contentDescription = "Избранное",
                                            tint = if (favorite) PinkAccent else TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(12.dp)) }
                    }
                }
            }
        }

        if (queue.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(22.dp),
                color = if (Glass.on) Color(0x33FFFFFF) else Color(0xFF27222F)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { screen = "player" }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(Color(0xFFA871FF), Color(0xFF6638B5)))),
                            contentAlignment = Alignment.Center
                        ) {
                            if (miniArtwork != null) {
                                Image(bitmap = miniArtwork, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = currentTitle, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            Text(text = currentArtist, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        IconButton(
                            onClick = { controller?.currentMediaItem?.let { changeFavorite(it) } },
                            modifier = Modifier.size(38.dp)
                        ) {
                            val isLiked = (controller?.currentMediaItem?.mediaId ?: "") in favorites
                            Icon(
                                imageVector = if (isLiked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Избранное",
                                tint = PinkAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                controller?.let { player ->
                                    if (player.playWhenReady) {
                                        player.pause()
                                    } else {
                                        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                                        player.play()
                                    }
                                }
                            }
                        ) {
                            Icon(imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Пуск или пауза", tint = Color.White, modifier = Modifier.size(32.dp))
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
                            Icon(imageVector = Icons.Default.SkipNext, contentDescription = "Следующий трек", tint = Color.White, modifier = Modifier.size(29.dp))
                        }
                    }

                    LinearProgressIndicator(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth().height(3.dp),
                        color = Accent,
                        trackColor = Color.White.copy(alpha = 0.12f)
                    )
                }
            }
        }

        NavigationBar(containerColor = BottomPanel, tonalElevation = 0.dp) {
            val titles = listOf("Главная", "Поиск", "Музыка", "Настройки")
            val icons = listOf(Icons.Default.Home, Icons.Default.Search, Icons.Default.LibraryMusic, Icons.Default.Settings)

            titles.forEachIndexed { index, title ->
                NavigationBarItem(
                    selected = tab == index,
                    onClick = { tab = index },
                    icon = { Icon(imageVector = icons[index], contentDescription = title) },
                    label = { Text(text = title, fontSize = 11.sp, maxLines = 1) },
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

@Composable
private fun ComingSoonServiceCard(
    title: String,
    description: String,
    accentColor: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Panel.copy(alpha = 0.75f)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    color = accentColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Accent.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "Скоро",
                        color = Accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(text = description, color = TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Скоро")
            }
        }
    }
}

@Composable
private fun YandexTrackList(
    modifier: Modifier = Modifier,
    tracks: List<YandexTrack>,
    covers: Map<String, ImageBitmap>,
    loading: Boolean,
    error: String?,
    emptyMessage: String,
    currentMediaId: String?,
    isPlaying: Boolean,
    resolvingTrackId: String?,
    onRetry: () -> Unit,
    downloadedIds: Set<String> = emptySet(),
    downloadingTrackId: String? = null,
    onAddToMixClick: (YandexTrack) -> Unit = {},
    onLyricsClick: (YandexTrack) -> Unit = {},
    onDownloadClick: (YandexTrack) -> Unit = {},
    onTrackClick: (YandexTrack) -> Unit
) {
    when {
        loading -> {
            Box(
                modifier = modifier,
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.height(12.dp))
                    Text("Загрузка из Яндекс Музыки…", color = TextSecondary, fontSize = 14.sp)
                }
            }
        }
        error != null -> {
            Box(
                modifier = modifier,
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp)
                ) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = PinkAccent, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(text = error, color = TextPrimary, fontSize = 14.sp)
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = onRetry, shape = RoundedCornerShape(14.dp)) {
                        Text("Повторить")
                    }
                }
            }
        }
        tracks.isEmpty() -> {
            Box(
                modifier = modifier,
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = Accent, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(text = emptyMessage, color = TextSecondary, fontSize = 15.sp)
                }
            }
        }
        else -> {
            LazyColumn(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tracks, key = { it.id }) { track ->
                    val selected = currentMediaId == "yandex:${track.id}"
                    val resolving = resolvingTrackId == track.id
                    val cover = covers[track.id]

                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = resolvingTrackId == null) {
                            onTrackClick(track)
                        },
                        color = if (selected) Color(0xFF392754) else Panel,
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Accent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (cover != null) {
                                    Image(
                                        bitmap = cover,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (selected && isPlaying) {
                                        Box(
                                            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Equalizer,
                                                contentDescription = null,
                                                tint = Accent,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                } else {
                                    Icon(
                                        imageVector = if (selected && isPlaying) Icons.Default.Equalizer else Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = Accent,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    color = if (selected) Accent else TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = track.artist,
                                    color = TextSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            TextButton(onClick = { onAddToMixClick(track) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("+", color = Accent, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        }
                        FavoriteButton(track)
                        val isDownloaded = track.id in downloadedIds
                        val isDownloading = downloadingTrackId == track.id
                        if (isDownloading) {
                            CircularProgressIndicator(
                                color = Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.padding(end = 10.dp).size(20.dp)
                            )
                        } else {
                            TextButton(
                                onClick = { if (!isDownloaded) onDownloadClick(track) },
                                contentPadding = PaddingValues(horizontal = 6.dp)
                            ) {
                                Text(
                                    text = if (isDownloaded) "✓" else "↓",
                                    color = if (isDownloaded) Color(0xFF4ADE80) else Accent,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )
                            }
                        }

                        if (resolving) {
                                CircularProgressIndicator(
                                    color = Accent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.padding(end = 8.dp).size(22.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = if (selected && isPlaying) Icons.Default.GraphicEq else Icons.Default.PlayArrow,
                                    contentDescription = "Воспроизвести",
                                    tint = if (selected) Accent else TextSecondary,
                                    modifier = Modifier.padding(end = 6.dp).size(26.dp)
                                )
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun SourcePillRow(
    items: List<Triple<String, String, () -> Unit>>,
    selectedKey: String
) {
    androidx.compose.foundation.lazy.LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) {
        items(items.size) { index ->
            val (key, label, onSelect) = items[index]
            val selected = key == selectedKey
            Surface(
                onClick = onSelect,
                shape = RoundedCornerShape(14.dp),
                color = if (selected) Accent else Panel,
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (selected) Accent else Color.White.copy(alpha = 0.08f)
                )
            ) {
                Text(
                    text = label,
                    color = if (selected) Color(0xFF140D22) else TextPrimary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}
