package com.anyclaw.unifiedmusic

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import org.json.JSONObject

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val failedItemIds = mutableSetOf<String>()
    private var errorWindowStartedAt = 0L
    private var errorCountInWindow = 0

    private val tickerRunnable = object : Runnable {
        override fun run() {
            checkSleepTimer()
            mainHandler.postDelayed(this, 5000L)
        }
    }

    private val saveRunnable = object : Runnable {
        override fun run() {
            savePlaybackState()
            if (session?.player?.isPlaying == true) {
                mainHandler.postDelayed(this, 5000L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
            .setAllowCrossProtocolRedirects(true)

        val resolvingDataSourceFactory = ResolvingDataSource.Factory(httpDataSourceFactory) { dataSpec: DataSpec ->
            val uri = dataSpec.uri
            val scheme = uri.scheme

            val resolvedUriStr = if (scheme == "unresolved") {
                val idSegment = uri.lastPathSegment
                val identifier = if (!idSegment.isNullOrBlank()) {
                    runCatching { java.net.URLDecoder.decode(idSegment, "UTF-8") }.getOrNull() ?: idSegment
                } else {
                    ""
                }

                val title = uri.getQueryParameter("title").orEmpty()
                val artist = uri.getQueryParameter("artist").orEmpty()
                val durationMs = uri.getQueryParameter("durationMs")?.toLongOrNull()?.let { it } ?: 0L

                var resolvedUrl: String? = null
                val exception = runCatching {
                    kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                        val resolver = com.anyclaw.unifiedmusic.data.stream.YouTubeStreamResolver(context = this@PlaybackService)
                        val stream = if (identifier.startsWith("ytmusic:")) {
                            val videoId = identifier.removePrefix("ytmusic:")
                            resolver.resolveByVideoId(videoId)
                        } else {
                            resolver.resolve(title = title.ifBlank { identifier }, artist = artist, expectedDurationMs = durationMs)
                        }
                        resolvedUrl = stream.url
                    }
                }.exceptionOrNull()

                if (resolvedUrl.isNullOrBlank()) {
                    throw java.io.IOException("Failed to resolve stream for uri: $uri", exception)
                }
                resolvedUrl!!
            } else {
                uri.toString()
            }

            val finalUri = Uri.parse(resolvedUriStr)
            val updatedDataSpec = dataSpec.buildUpon().setUri(finalUri).build()

            val finalUrlStr = finalUri.toString()
            val isMobileClient = finalUrlStr.contains("c=ANDROID", ignoreCase = true) ||
                finalUrlStr.contains("c=IOS", ignoreCase = true) ||
                finalUrlStr.contains("c=TVHTML5", ignoreCase = true)
            val isYt = finalUrlStr.contains("googlevideo.com", ignoreCase = true) || finalUrlStr.contains("youtube.com", ignoreCase = true)
            when {
                isMobileClient -> updatedDataSpec.buildUpon().setHttpRequestHeaders(
                    mapOf("User-Agent" to "com.google.android.youtube/19.29.37 (Linux; U; Android 14; en_US) gzip")
                ).build()
                isYt -> updatedDataSpec.buildUpon().setHttpRequestHeaders(
                    mapOf("Origin" to "https://youtube.com", "Referer" to "https://youtube.com")
                ).build()
                else -> updatedDataSpec
            }
        }

        // CacheDataSource стоит перед ResolvingDataSource и берёт ключ кеша из исходного URI.
        // Чтобы под одним ключом (CacheKey) не смешивались куски разных потоков или чтобы CacheDataSource корректно кэшировал по исходному уникальному плейсхолдеру,
        // передаем CacheDataSource-фабрике upstreamFactory с ResolvingDataSource внутри.
        // Экзоплеер CacheDataSource использует uri из dataSpec как ключ кеша (cacheKey), если он не переопределен.
        // Плейсхолдер `unresolved://track/<mediaId в URL-кодировке>` гарантирует уникальный ключ для каждого трека.
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(PlaybackCacheHolder.get(this))
            .setUpstreamDataSourceFactory(resolvingDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(cacheDataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        restorePlaybackState(player)
        player.setPlaybackSpeed(PlayerSettings.getPlaybackSpeed(this))

        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                savePlaybackState()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val sleepTrackId = PlayerSettings.getSleepTrackMediaId(this@PlaybackService)
                if (!sleepTrackId.isNullOrBlank() && mediaItem != null && mediaItem.mediaId != sleepTrackId) {
                    player.pause()
                    PlayerSettings.clearSleep(this@PlaybackService)
                }
                savePlaybackState()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && PlayerSettings.getSleepTrackMediaId(this@PlaybackService) != null) {
                    PlayerSettings.clearSleep(this@PlaybackService)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlaybackError(player)
                savePlaybackState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    player.currentMediaItem?.mediaId?.let { failedItemIds.remove(it) }
                }
                savePlaybackState()
                mainHandler.removeCallbacks(saveRunnable)
                if (isPlaying) {
                    mainHandler.postDelayed(saveRunnable, 5000L)
                }
            }
        })

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        session = MediaSession.Builder(this, player)
            .setSessionActivity(pendingIntent)
            .build()
        mainHandler.postDelayed(tickerRunnable, 5000L)
    }

    private fun checkSleepTimer() {
        val until = PlayerSettings.getSleepUntilMs(this)
        if (until > 0L && System.currentTimeMillis() >= until) {
            session?.player?.pause()
            PlayerSettings.clearSleep(this)
            savePlaybackState()
        }
    }

    private fun handlePlaybackError(player: ExoPlayer) {
        if (!PlayerSettings.isAutoSkipEnabled(this)) return
        val now = System.currentTimeMillis()
        if (now - errorWindowStartedAt > 30_000L) {
            errorWindowStartedAt = now
            errorCountInWindow = 0
        }
        errorCountInWindow++
        player.currentMediaItem?.mediaId?.let { failedItemIds.add(it) }
        val count = player.mediaItemCount
        if (errorCountInWindow > 5 || count <= 1) return

        val startIndex = player.currentMediaItemIndex.coerceAtLeast(0)
        for (step in 1..count) {
            val candidateIndex = (startIndex + step) % count
            if (candidateIndex == startIndex) continue
            val candidate = player.getMediaItemAt(candidateIndex)
            if (candidate.mediaId !in failedItemIds) {
                mainHandler.post {
                    runCatching {
                        player.seekToDefaultPosition(candidateIndex)
                        player.prepare()
                        player.play()
                    }
                }
                return
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return session
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        savePlaybackState()
        val player = session?.player
        if (
            player == null ||
            !player.playWhenReady ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_IDLE ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.removeCallbacks(tickerRunnable)
        savePlaybackState()
        session?.run {
            player.release()
            release()
            session = null
        }
        super.onDestroy()
    }

    private fun savePlaybackState() {
        val player = session?.player ?: return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        if (player.mediaItemCount == 0) {
            prefs.edit().remove(KEY_STATE).apply()
            return
        }

        val itemsArray = JSONArray()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val uri = item.localConfiguration?.uri?.toString() ?: continue
            val mediaId = item.mediaId
            
            // Сохраняем полные метаданные каждого трека (title, artist, duration, source/id),
            // даже если его текущий streamUrl временный (googlevideo.com).
            // Если это YouTube-трек, сохраняем специальный маркер-плейсхолдер или исходный URI/запрос,
            // чтобы при восстановлении не подменять URI на невалидный HTML, а оставлять маркер/исходный URI.
            val title = item.mediaMetadata.title?.toString()
            val artist = item.mediaMetadata.artist?.toString()
            val durationMs = item.mediaMetadata.extras?.getLong("durationMs", 0L) ?: 0L

            val isYt = uri.contains("googlevideo.com", ignoreCase = true) || uri.contains("youtube.com/watch?", ignoreCase = true) || mediaId.startsWith("ytmusic:")
            val storedUri = if (isYt) {
                val identifier = if (mediaId.startsWith("ytmusic:")) {
                    mediaId
                } else {
                    val videoId = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(uri)?.groupValues?.getOrNull(1)
                    videoId?.takeIf { it.isNotBlank() } ?: mediaId.takeIf { it.isNotBlank() } ?: uri
                }
                val encodedId = java.net.URLEncoder.encode(identifier, "UTF-8")
                Uri.Builder()
                    .scheme("unresolved")
                    .authority("track")
                    .appendPath(encodedId)
                    .appendQueryParameter("title", title ?: "")
                    .appendQueryParameter("artist", artist ?: "")
                    .appendQueryParameter("durationMs", durationMs.toString())
                    .build()
                    .toString()
            } else {
                uri
            }

            val obj = JSONObject().apply {
                put("uri", storedUri)
                put("mediaId", mediaId)
                title?.let { put("title", it) }
                artist?.let { put("artist", it) }
                if (durationMs > 0L) put("durationMs", durationMs)
                item.mediaMetadata.artworkUri?.toString()?.let { put("artworkUri", it) }
            }
            itemsArray.put(obj)
        }

        val root = JSONObject().apply {
            put("index", player.currentMediaItemIndex)
            put("position", player.currentPosition.coerceAtLeast(0L))
            put("repeatMode", player.repeatMode)
            put("shuffle", player.shuffleModeEnabled)
            put("items", itemsArray)
        }

        prefs.edit().putString(KEY_STATE, root.toString()).apply()
    }

    private fun restorePlaybackState(player: Player) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_STATE, null) ?: return

        runCatching {
            val root = JSONObject(raw)
            val itemsArray = root.optJSONArray("items") ?: return
            if (raw.contains("nyan.mp3")) {
                prefs.edit().remove(KEY_STATE).apply()
                return
            }
            val items = mutableListOf<MediaItem>()

            for (i in 0 until itemsArray.length()) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val uriString = obj.optString("uri")
                if (uriString.isBlank()) continue

                val mediaId = obj.optString("mediaId", "")
                val title = obj.optString("title", "").takeIf { it.isNotBlank() }
                val artist = obj.optString("artist", "").takeIf { it.isNotBlank() }
                val durationMs = obj.optLong("durationMs", 0L)
                val artworkUri = obj.optString("artworkUri", "").takeIf { it.isNotBlank() }

                val metadataBuilder = MediaMetadata.Builder()
                if (title != null) metadataBuilder.setTitle(title)
                if (artist != null) metadataBuilder.setArtist(artist)
                if (artworkUri != null) metadataBuilder.setArtworkUri(Uri.parse(artworkUri))
                
                val extras = android.os.Bundle().apply {
                    if (durationMs > 0L) putLong("durationMs", durationMs)
                }
                metadataBuilder.setExtras(extras)

                // При восстановлении очереди оставляем такие треки в очереди со специальным маркером/плейсхолдером URI:
                // `unresolved://track/<mediaId в URL-кодировке>`
                val finalUri = if (uriString.contains("googlevideo.com") || uriString.contains("youtube.com/watch")) {
                    val identifier = if (mediaId.startsWith("ytmusic:")) {
                        mediaId
                    } else {
                        val vId = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(uriString)?.groupValues?.getOrNull(1)
                        vId?.takeIf { it.isNotBlank() } ?: mediaId.takeIf { it.isNotBlank() } ?: uriString
                    }
                    val encodedId = java.net.URLEncoder.encode(identifier, "UTF-8")
                    Uri.Builder()
                        .scheme("unresolved")
                        .authority("track")
                        .appendPath(encodedId)
                        .appendQueryParameter("title", title ?: "")
                        .appendQueryParameter("artist", artist ?: "")
                        .appendQueryParameter("durationMs", durationMs.toString())
                        .build()
                        .toString()
                } else if (uriString.startsWith("unresolved://")) {
                    uriString
                } else {
                    uriString
                }

                items += MediaItem.Builder()
                    .setUri(Uri.parse(finalUri))
                    .setMediaId(mediaId)
                    .setMediaMetadata(metadataBuilder.build())
                    .build()
            }

            if (items.isEmpty()) return

            val index = root.optInt("index", 0).coerceIn(0, items.lastIndex)
            val position = root.optLong("position", 0L).coerceAtLeast(0L)

            player.repeatMode = root.optInt("repeatMode", Player.REPEAT_MODE_OFF).let { mode ->
                if (mode in 0..2) mode else Player.REPEAT_MODE_OFF
            }
            player.shuffleModeEnabled = root.optBoolean("shuffle", false)
            player.playWhenReady = false
            player.setMediaItems(items, index, position)
            player.prepare()
        }
    }

    companion object {
        private const val PREFS_NAME = "unified_music_playback"
        private const val KEY_STATE = "saved_queue_state"
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private object PlaybackCacheHolder {
    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache {
        return cache ?: synchronized(this) {
            cache ?: run {
                val appContext = context.applicationContext
                val cacheDir = File(appContext.cacheDir, "media3_audio_cache")
                val evictor = LeastRecentlyUsedCacheEvictor(400L * 1024L * 1024L)
                val dbProvider = StandaloneDatabaseProvider(appContext)
                SimpleCache(cacheDir, evictor, dbProvider).also { cache = it }
            }
        }
    }
}
