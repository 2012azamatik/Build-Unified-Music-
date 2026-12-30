package com.anyclaw.unifiedmusic.data.stream

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private fun JSONObject.optNonNullString(name: String): String? =
    optString(name).takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

data class ResolvedAudioStream(
    val url: String,
    val videoId: String,
    val mimeType: String,
    val bitrateKbps: Int,
    val matchedTitle: String?,
    val matchedArtist: String?,
    val clientName: String,
    val durationMs: Long = 0L
) {
    val diagnostic: String
        get() {
            val codecLabel = when {
                mimeType.contains("opus", ignoreCase = true) -> "opus"
                mimeType.contains("mp4a", ignoreCase = true) ||
                    mimeType.contains("m4a", ignoreCase = true) ||
                    mimeType.contains("audio/mp4", ignoreCase = true) -> "aac"
                mimeType.contains("webm", ignoreCase = true) -> "webm"
                else -> mimeType.substringBefore(';').substringAfter('/')
            }
            return if (bitrateKbps > 0) {
                "$clientName • $codecLabel ${bitrateKbps} kbps"
            } else {
                "$clientName • $codecLabel"
            }
        }
}

class YouTubeStreamResolver(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    context: Context? = null
) {
    private data class SearchCandidate(
        val videoId: String,
        val url: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val score: Int
    )

    private data class CachedStream(
        val stream: ResolvedAudioStream,
        val expiresAtMs: Long
    )

    private data class AudioFormatChoice(
        val url: String,
        val mimeType: String,
        val bitrateKbps: Int,
        val score: Int
    )

    private val searchCache = ConcurrentHashMap<String, SearchCandidate>()
    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val preferences = context?.applicationContext
        ?.getSharedPreferences(INSTANCES_PREFS_NAME, Context.MODE_PRIVATE)
    private val instancesLock = Any()

    @Volatile
    private var instancesLoaded = false

    @Volatile
    private var instancesRefreshAtMs = 0L

    @Volatile
    private var activeInstances: List<String> = INVIDIOUS_API_INSTANCES

    // Короткий таймаут на скачивание списка инстансов из Gist.
    private val instancesHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(INSTANCES_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(INSTANCES_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(INSTANCES_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(INSTANCES_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    // Короткий таймаут на один инстанс, чтобы перебор не затягивал резолв трека.
    private val invidiousHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(INVIDIOUS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(INVIDIOUS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(INVIDIOUS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(INVIDIOUS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    suspend fun resolve(
        title: String,
        artist: String,
        expectedDurationMs: Long = 0L,
        forceRefresh: Boolean = false
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized(httpClient)

        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) {
            throw IllegalArgumentException("Не указано название трека")
        }

        val cacheKey = "${normalize(cleanArtist)}|${normalize(cleanTitle)}"
        val failedVideoIds = mutableSetOf<String>()
        val cachedCandidate = searchCache[cacheKey]
        if (cachedCandidate != null) {
            if (forceRefresh) {
                streamCache.remove(cachedCandidate.videoId)
            } else {
                getCachedStream(cachedCandidate.videoId)?.let { return@withContext it }
            }
            runCatching {
                return@withContext resolveCandidate(cachedCandidate)
            }.onFailure {
                Log.w(TAG, "Cached candidate ${cachedCandidate.videoId} failed: ${it.message}")
                searchCache.remove(cacheKey)
                failedVideoIds += cachedCandidate.videoId
            }
        }

        val query = if (
            cleanArtist.isNotEmpty() &&
            !cleanArtist.equals("Неизвестный исполнитель", ignoreCase = true)
        ) {
            "$cleanArtist - $cleanTitle"
        } else {
            cleanTitle
        }

        val candidates = searchTracks(query, cleanTitle, cleanArtist, expectedDurationMs)
        if (candidates.isEmpty()) {
            throw IllegalStateException("Трек «$cleanTitle» не найден в YouTube Music")
        }

        val errors = mutableListOf<String>()
        for (candidate in candidates.take(MAX_CANDIDATE_ATTEMPTS)) {
            if (!failedVideoIds.add(candidate.videoId)) continue
            if (forceRefresh) {
                streamCache.remove(candidate.videoId)
            } else {
                getCachedStream(candidate.videoId)?.let { return@withContext it }
            }
            val result = runCatching { resolveCandidate(candidate) }
            val stream = result.getOrNull()
            if (stream != null) {
                putSearchCache(cacheKey, candidate)
                return@withContext stream
            }
            val reason = result.exceptionOrNull()?.message ?: "unknown error"
            Log.w(TAG, "Candidate ${candidate.videoId} failed: $reason")
            errors += reason
        }

        throw IllegalStateException(
            errors.joinToString(" | ").ifBlank { "Не удалось получить аудиопоток" }
        )
    }

    suspend fun resolveByVideoId(videoId: String): ResolvedAudioStream = withContext(Dispatchers.IO) {
        ensureNewPipeInitialized(httpClient)

        val cleanId = videoId.trim()
        if (cleanId.isEmpty() || !YOUTUBE_ID_REGEX.matches(cleanId)) {
            throw IllegalArgumentException("Некорректный videoId")
        }
        getCachedStream(cleanId)?.let { return@withContext it }

        val candidate = SearchCandidate(
            videoId = cleanId,
            url = "https://www.youtube.com/watch?v=$cleanId",
            title = "",
            artist = "",
            durationMs = 0L,
            score = 0
        )
        resolveCandidate(candidate)
    }

    private fun resolveCandidate(candidate: SearchCandidate): ResolvedAudioStream {
        val errors = mutableListOf<String>()

        // 1. Primary: NewPipeExtractor v0.27.2 (direct client extraction)
        val npAttempt = runCatching {
            extractWithNewPipe(candidate)
        }
        val npStream = npAttempt.getOrNull()
        if (npStream != null) {
            Log.i(TAG, "Resolved ${candidate.videoId} via NewPipe (${npStream.diagnostic})")
            putStreamCache(candidate.videoId, npStream)
            return npStream
        }
        val npError = npAttempt.exceptionOrNull()?.message ?: "пустой ответ"
        Log.w(TAG, "NewPipeExtractor failed for ${candidate.videoId}: $npError")
        errors += "NewPipe: $npError"

        // 2. Fallback 1: Piped API instances (handles YouTube PoToken server-side)
        val pipedStream = fetchStreamViaPiped(candidate, errors)
        if (pipedStream != null) {
            Log.i(TAG, "Resolved ${candidate.videoId} via Piped (${pipedStream.diagnostic})")
            putStreamCache(candidate.videoId, pipedStream)
            return pipedStream
        }

        // 3. Fallback 2: public Invidious API instances
        val invidiousStream = fetchStreamViaInvidious(candidate, errors)
        if (invidiousStream != null) {
            Log.i(TAG, "Resolved ${candidate.videoId} via Invidious (${invidiousStream.diagnostic})")
            putStreamCache(candidate.videoId, invidiousStream)
            return invidiousStream
        }

        throw IllegalStateException(
            errors.joinToString(" | ").ifBlank { "Не удалось получить аудиопоток" }
        )
    }

    private fun searchTracks(
        query: String,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): List<SearchCandidate> {
        val musicSongs = executeSearch(
            query = query,
            contentFilters = listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
            targetTitle = targetTitle,
            targetArtist = targetArtist,
            expectedDurationMs = expectedDurationMs
        )
        if (musicSongs.isNotEmpty()) {
            return musicSongs
        }

        // Fallback to general YouTube search if MUSIC_SONGS returned nothing
        return executeSearch(
            query = query,
            contentFilters = emptyList(),
            targetTitle = targetTitle,
            targetArtist = targetArtist,
            expectedDurationMs = expectedDurationMs
        )
    }

    private fun executeSearch(
        query: String,
        contentFilters: List<String>,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): List<SearchCandidate> {
        return runCatching {
            val queryHandler = ServiceList.YouTube.searchQHFactory.fromQuery(
                query,
                contentFilters,
                ""
            )
            val searchInfo = SearchInfo.getInfo(ServiceList.YouTube, queryHandler)
            val seenIds = mutableSetOf<String>()

            searchInfo.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { item ->
                    val watchUrl = item.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val videoId = extractVideoId(watchUrl) ?: return@mapNotNull null
                    if (!seenIds.add(videoId)) return@mapNotNull null

                    val title = item.name?.trim().orEmpty()
                    if (title.isEmpty()) return@mapNotNull null

                    val artist = item.uploaderName?.trim().orEmpty()
                    val durationMs = if (item.duration > 0L) item.duration * 1000L else 0L
                    val score = scoreCandidate(
                        candidateTitle = title,
                        candidateArtist = artist,
                        candidateDurationMs = durationMs,
                        targetTitle = targetTitle,
                        targetArtist = targetArtist,
                        expectedDurationMs = expectedDurationMs
                    )

                    SearchCandidate(
                        videoId = videoId,
                        url = "https://www.youtube.com/watch?v=$videoId",
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        score = score
                    )
                }
                .sortedByDescending { it.score }
        }.onFailure { err ->
            val filterLabel = if (contentFilters.isEmpty()) "all" else contentFilters.joinToString(",")
            Log.w(TAG, "Search failed (filter=$filterLabel, query='$query'): ${err.message}")
        }.getOrDefault(emptyList())
    }

    private fun extractWithNewPipe(candidate: SearchCandidate): ResolvedAudioStream {
        val watchUrl = candidate.url.ifBlank { "https://www.youtube.com/watch?v=${candidate.videoId}" }
        val streamInfo = StreamInfo.getInfo(watchUrl)
        val audioStreams = streamInfo.audioStreams
        if (audioStreams.isNullOrEmpty()) {
            val details = streamInfo.errors
                .joinToString("; ") { it.message ?: it.javaClass.simpleName }
            throw IllegalStateException(
                if (details.isBlank()) "нет audioStreams" else "нет audioStreams: $details"
            )
        }

        val bestAudio = selectBestNewPipeAudioStream(audioStreams)
            ?: throw IllegalStateException("нет подходящего аудиопотока")

        val durationMs = if (streamInfo.duration > 0L) {
            streamInfo.duration * 1000L
        } else {
            candidate.durationMs
        }
        val matchedTitle = candidate.title.takeIf { it.isNotBlank() }
            ?: streamInfo.name?.takeIf { it.isNotBlank() }
        val matchedArtist = candidate.artist.takeIf { it.isNotBlank() }
            ?: streamInfo.uploaderName?.takeIf { it.isNotBlank() }

        return ResolvedAudioStream(
            url = bestAudio.url,
            videoId = candidate.videoId,
            mimeType = bestAudio.mimeType,
            bitrateKbps = bestAudio.bitrateKbps,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            clientName = "newpipe",
            durationMs = durationMs
        )
    }

    private fun selectBestNewPipeAudioStream(streams: List<AudioStream>): AudioFormatChoice? {
        val candidates = mutableListOf<AudioFormatChoice>()
        for (stream in streams) {
            val streamUrl = stream.content.takeIf { it.isNotBlank() } ?: continue
            if (!stream.isUrl) continue

            val mimeType = stream.format?.mimeType?.takeIf { it.isNotBlank() }
                ?: stream.format?.suffix?.let { "audio/$it" }
                ?: "audio/mp4"
            val lowerMime = mimeType.lowercase(Locale.ROOT)
            val codec = stream.codec.orEmpty().lowercase(Locale.ROOT)

            val bitrateKbps = when {
                stream.averageBitrate > 0 -> stream.averageBitrate
                stream.bitrate > 0 -> stream.bitrate / 1000
                else -> 0
            }

            val isProgressive = stream.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
            val isOpus = lowerMime.contains("opus") || codec.contains("opus") || lowerMime.contains("webm")
            val isAac = lowerMime.contains("mp4a") || lowerMime.contains("m4a") ||
                lowerMime.contains("mp4") || codec.contains("mp4a")

            var score = bitrateKbps.coerceAtMost(320)
            if (isProgressive) score += 100
            when {
                isOpus -> score += 1000
                isAac -> score += 900
                else -> score += 300
            }

            candidates += AudioFormatChoice(
                url = streamUrl,
                mimeType = mimeType,
                bitrateKbps = bitrateKbps,
                score = score
            )
        }
        val best = candidates.maxByOrNull { it.score } ?: return null
        return candidates.firstOrNull { it.mimeType.lowercase(Locale.ROOT) == best.mimeType.lowercase(Locale.ROOT) } ?: best
    }

    private fun getInvidiousInstances(): List<String> {
        val now = System.currentTimeMillis()
        if (instancesLoaded && now < instancesRefreshAtMs) return activeInstances
        synchronized(instancesLock) {
            val lockedNow = System.currentTimeMillis()
            if (instancesLoaded && lockedNow < instancesRefreshAtMs) return activeInstances

            val downloaded = runCatching { downloadInstancesFromGist() }
                .onFailure {
                    Log.w(TAG, "Не удалось загрузить список Invidious из Gist: ${it.message}")
                }
                .getOrDefault(emptyList())

            instancesRefreshAtMs = when {
                downloaded.isNotEmpty() -> {
                    saveInstancesToCache(downloaded)
                    Log.i(TAG, "Загружено ${downloaded.size} инстансов Invidious из Gist")
                    activeInstances = downloaded
                    lockedNow + INSTANCES_REFRESH_MS
                }
                else -> {
                    val cached = loadCachedInstances()
                    if (cached.isNotEmpty()) {
                        Log.i(TAG, "Используем сохранённый список Invidious (${cached.size})")
                        activeInstances = cached
                    } else {
                        Log.i(TAG, "Используем резервный список Invidious (${INVIDIOUS_API_INSTANCES.size})")
                        activeInstances = normalizeInstances(JSONArray(INVIDIOUS_API_INSTANCES))
                    }
                    lockedNow + INSTANCES_RETRY_MS
                }
            }
            instancesLoaded = true
            return activeInstances
        }
    }

    private fun demoteInvidiousInstance(failedUrl: String) {
        synchronized(instancesLock) {
            if (activeInstances.size <= 1) return
            val index = activeInstances.indexOf(failedUrl)
            if (index >= 0 && index < activeInstances.lastIndex) {
                val updated = activeInstances.toMutableList()
                updated.removeAt(index)
                updated.add(failedUrl)
                activeInstances = updated
            }
        }
    }

    private fun downloadInstancesFromGist(): List<String> {
        val request = Request.Builder()
            .url(INVIDIOUS_INSTANCES_URL)
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val raw = instancesHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            response.body?.string().orEmpty()
        }
        if (raw.isBlank()) {
            throw IllegalStateException("пустой ответ")
        }

        val root = JSONObject(raw)
        val jsonObj = if (root.has("files")) {
            val content = root.getJSONObject("files")
                .getJSONObject("instances.json")
                .getString("content")
            JSONObject(content)
        } else {
            root
        }
        val array = jsonObj.optJSONArray("invidious")
            ?: throw IllegalStateException("нет поля invidious")
        return normalizeInstances(array)
    }

    private fun loadCachedInstances(): List<String> {
        val stored = preferences?.getString(INSTANCES_CACHE_KEY, null) ?: return emptyList()
        return runCatching { normalizeInstances(JSONArray(stored)) }
            .onFailure { Log.w(TAG, "Не удалось прочитать кэш инстансов Invidious: ${it.message}") }
            .getOrDefault(emptyList())
    }

    private fun saveInstancesToCache(instances: List<String>) {
        val prefs = preferences ?: return
        runCatching {
            prefs.edit()
                .putString(INSTANCES_CACHE_KEY, JSONArray(instances).toString())
                .apply()
        }.onFailure { Log.w(TAG, "Не удалось сохранить кэш инстансов Invidious: ${it.message}") }
    }

    private fun normalizeInstances(array: JSONArray): List<String> {
        val result = LinkedHashSet<String>()
        for (i in 0 until array.length()) {
            val raw = array.optString(i).trim().trimEnd('/')
            if (raw.isEmpty()) continue
            var url = when {
                raw.startsWith("https://", ignoreCase = true) ||
                    raw.startsWith("http://", ignoreCase = true) -> raw
                else -> "https://$raw"
            }
            url = url
                .replace("://nadeko.net", "://inv.nadeko.net", ignoreCase = true)
                .replace("://nerdvpn.de", "://invidious.nerdvpn.de", ignoreCase = true)
                .replace("://f5.si", "://invidious.f5.si", ignoreCase = true)
                .replace("://jing.rocks", "://invidious.jing.rocks", ignoreCase = true)
            if (url.contains("yewtu.be", ignoreCase = true)) continue
            result += url
        }
        return result.toList()
    }


    private fun fetchStreamViaPiped(
        candidate: SearchCandidate,
        errors: MutableList<String>
    ): ResolvedAudioStream? {
        for (baseUrl in PIPED_API_INSTANCES) {
            val host = baseUrl.removePrefix("https://").substringBefore('/')
            val attempt = runCatching {
                val request = Request.Builder()
                    .url("$baseUrl/streams/${candidate.videoId}")
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .header("Accept", "application/json")
                    .build()

                val raw = invidiousHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("PIPED($host): HTTP ${response.code}")
                    }
                    response.body?.string().orEmpty()
                }
                if (raw.isBlank()) {
                    throw IllegalStateException("PIPED($host): пустой ответ")
                }

                val root = JSONObject(raw)
                val audioStreams = root.optJSONArray("audioStreams")
                    ?: throw IllegalStateException("PIPED($host): нет audioStreams")

                var best: AudioFormatChoice? = null
                for (i in 0 until audioStreams.length()) {
                    val item = audioStreams.optJSONObject(i) ?: continue
                    val rawStreamUrl = item.optNonNullString("proxyUrl")
                        ?: item.optNonNullString("url")
                        ?: continue
                    val streamUrl = resolveUrl(baseUrl, rawStreamUrl)
                    val mimeType = item.optNonNullString("mimeType") ?: "audio/mp4"
                    val bitrateBps = item.optInt("bitrate", 0)
                    val bitrateKbps = if (bitrateBps > 0) bitrateBps / 1000 else 0
                    val lowerMime = mimeType.lowercase(Locale.ROOT)
                    var score = bitrateKbps.coerceAtMost(320)
                    if (lowerMime.contains("opus") || lowerMime.contains("webm")) score += 1000
                    else if (lowerMime.contains("mp4") || lowerMime.contains("m4a")) score += 900
                    if (best == null || score > best.score) {
                        best = AudioFormatChoice(streamUrl, mimeType, bitrateKbps, score)
                    }
                }
                val chosen = best ?: throw IllegalStateException("PIPED($host): нет подходящего аудио")
                val durationSec = root.optLong("duration", 0L)
                val durationMs = if (durationSec > 0L) durationSec * 1000L else candidate.durationMs
                ResolvedAudioStream(
                    url = chosen.url,
                    videoId = candidate.videoId,
                    mimeType = chosen.mimeType,
                    bitrateKbps = chosen.bitrateKbps,
                    matchedTitle = candidate.title.takeIf { it.isNotBlank() } ?: root.optNonNullString("title"),
                    matchedArtist = candidate.artist.takeIf { it.isNotBlank() } ?: root.optNonNullString("uploader"),
                    clientName = "piped:$host",
                    durationMs = durationMs
                )
            }
            val stream = attempt.getOrNull()
            if (stream != null) return stream
            errors += (attempt.exceptionOrNull()?.message ?: "PIPED($host): ошибка")
        }
        return null
    }

    private fun fetchStreamViaInvidious(
        candidate: SearchCandidate,
        errors: MutableList<String>
    ): ResolvedAudioStream? {
        for (baseUrl in getInvidiousInstances().take(MAX_INVIDIOUS_ATTEMPTS)) {
            val host = baseUrl.removePrefix("https://").substringBefore('/')
            val attempt = runCatching {
                val request = Request.Builder()
                    .url("$baseUrl/api/v1/videos/${candidate.videoId}?local=true")
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .build()

                val raw = invidiousHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("INVIDIOUS($host): HTTP ${response.code}")
                    }
                    response.body?.string().orEmpty()
                }
                if (raw.isBlank()) {
                    throw IllegalStateException("INVIDIOUS($host): пустой ответ")
                }

                val root = JSONObject(raw)
                val adaptiveFormats = root.optJSONArray("adaptiveFormats")
                val formatStreams = root.optJSONArray("formatStreams")

                val best = adaptiveFormats?.let { selectBestInvidiousAudioStream(it, baseUrl) }
                    ?: formatStreams?.let {
                        selectBestInvidiousAudioStream(it, baseUrl, allowVideo = true)
                    }
                    ?: throw IllegalStateException("INVIDIOUS($host): нет подходящего аудиопотока")

                val durationSec = root.optLong("lengthSeconds", 0L)
                val durationMs = if (durationSec > 0L) durationSec * 1000L else candidate.durationMs
                val matchedTitle = candidate.title.takeIf { it.isNotBlank() }
                    ?: root.optNonNullString("title")
                val matchedArtist = candidate.artist.takeIf { it.isNotBlank() }
                    ?: root.optNonNullString("author")

                ResolvedAudioStream(
                    url = best.url,
                    videoId = candidate.videoId,
                    mimeType = best.mimeType,
                    bitrateKbps = best.bitrateKbps,
                    matchedTitle = matchedTitle,
                    matchedArtist = matchedArtist,
                    clientName = "invidious",
                    durationMs = durationMs
                )
            }
            val stream = attempt.getOrNull()
            if (stream != null) {
                return stream
            }
            val reason = attempt.exceptionOrNull()?.message ?: "INVIDIOUS($host): unknown error"
            Log.w(TAG, "Invidious fallback failed for ${candidate.videoId}: $reason")
            demoteInvidiousInstance(baseUrl)
            errors += reason
        }
        return null
    }

    private fun selectBestInvidiousAudioStream(
        formats: JSONArray,
        baseUrl: String,
        allowVideo: Boolean = false
    ): AudioFormatChoice? {
        val candidates = mutableListOf<AudioFormatChoice>()
        for (i in 0 until formats.length()) {
            val obj = formats.optJSONObject(i) ?: continue
            val type = obj.optNonNullString("type") ?: continue
            val isAudio = type.contains("audio/", ignoreCase = true)
            val isMuxedVideo = allowVideo && type.contains("video/", ignoreCase = true)
            if (!isAudio && !isMuxedVideo) continue

            val directUrl = obj.optNonNullString("url")?.let { resolveUrl(baseUrl, it) } ?: continue
            val bitrateBps = obj.optString("bitrate").toLongOrNull() ?: obj.optLong("bitrate", 0L)
            val bitrateKbps = if (bitrateBps > 0L) (bitrateBps / 1000L).toInt() else 0

            candidates += AudioFormatChoice(
                url = directUrl,
                mimeType = type,
                bitrateKbps = bitrateKbps,
                score = bitrateKbps
            )
        }
        val best = candidates.maxByOrNull { it.score } ?: return null
        return candidates.firstOrNull { it.mimeType.lowercase(Locale.ROOT) == best.mimeType.lowercase(Locale.ROOT) } ?: best
    }

    private fun scoreCandidate(
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationMs: Long,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): Int {
        val normCandTitle = normalize(candidateTitle)
        val normTargetTitle = normalize(targetTitle)
        val normCandArtist = normalize(candidateArtist)
        val normTargetArtist = normalize(targetArtist)

        var score = 0

        if (normCandTitle == normTargetTitle && normTargetTitle.isNotEmpty()) {
            score += 120
        } else if (normTargetTitle.isNotEmpty() && normCandTitle.contains(normTargetTitle)) {
            score += 75
        } else if (normCandTitle.isNotEmpty() && normTargetTitle.contains(normCandTitle)) {
            score += 45
        }

        val targetTitleTokens = tokenize(normTargetTitle)
        val candTitleTokens = tokenize(normCandTitle)
        if (targetTitleTokens.isNotEmpty()) {
            val overlap = targetTitleTokens.count { it in candTitleTokens }
            score += (overlap * 50) / targetTitleTokens.size
        }

        if (normTargetArtist.isNotEmpty() && !normTargetArtist.contains("неизвестный исполнитель")) {
            val artistTokens = tokenize(normTargetArtist)
            val candAllText = "$normCandArtist $normCandTitle"
            val matchedArtistTokens = artistTokens.count { token ->
                token.length >= 2 && candAllText.contains(token)
            }
            if (artistTokens.isNotEmpty()) {
                score += (matchedArtistTokens * 70) / artistTokens.size
            }
        }

        for (keyword in UNWANTED_VARIANT_KEYWORDS) {
            val candHas = containsWord(normCandTitle, keyword)
            val targetHas = containsWord(normTargetTitle, keyword)
            if (candHas && !targetHas) {
                score -= 55
            }
        }

        if (expectedDurationMs > 0L && candidateDurationMs > 0L) {
            val diffSec = abs(candidateDurationMs - expectedDurationMs) / 1000L
            score += when {
                diffSec <= 3L -> 60
                diffSec <= 10L -> 35
                diffSec <= 20L -> 10
                diffSec > 45L -> -45
                else -> -15
            }
        }

        return score
    }

    private fun extractVideoId(url: String): String? {
        WATCH_V_REGEX.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        SHORT_URL_REGEX.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun normalize(input: String): String {
        return input
            .lowercase(Locale.ROOT)
            .replace(BRACKETS_FEAT_REGEX, " ")
            .replace(NON_ALNUM_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun tokenize(normalized: String): Set<String> {
        return normalized.split(" ").filter { it.isNotBlank() }.toSet()
    }

    private fun containsWord(normalizedText: String, keyword: String): Boolean {
        if (normalizedText.isEmpty()) return false
        return " $normalizedText ".contains(" $keyword ")
    }

    private fun resolveUrl(baseUrl: String, rawUrl: String): String {
        return when {
            rawUrl.startsWith("http://", ignoreCase = true) ||
                rawUrl.startsWith("https://", ignoreCase = true) -> rawUrl
            rawUrl.startsWith("//") -> "https:$rawUrl"
            rawUrl.startsWith("/") -> baseUrl.trimEnd('/') + rawUrl
            else -> rawUrl
        }
    }

    private fun getCachedStream(videoId: String): ResolvedAudioStream? {
        val cached = streamCache[videoId] ?: return null
        if (System.currentTimeMillis() >= cached.expiresAtMs) {
            streamCache.remove(videoId)
            return null
        }
        return cached.stream
    }

    private fun putStreamCache(videoId: String, stream: ResolvedAudioStream) {
        if (streamCache.size >= MAX_STREAM_CACHE_SIZE) {
            val firstKey = streamCache.keys.firstOrNull()
            if (firstKey != null) streamCache.remove(firstKey)
        }
        val expireSec = EXPIRE_PARAM_REGEX.find(stream.url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val expiresAtMs = if (expireSec != null && expireSec > 0L) {
            (expireSec * 1000L) - EXPIRY_SAFETY_MARGIN_MS
        } else {
            System.currentTimeMillis() + DEFAULT_CACHE_TTL_MS
        }
        if (expiresAtMs > System.currentTimeMillis()) {
            streamCache[videoId] = CachedStream(stream, expiresAtMs)
        }
    }

    private fun putSearchCache(key: String, candidate: SearchCandidate) {
        if (searchCache.size >= MAX_SEARCH_CACHE_SIZE) {
            val firstKey = searchCache.keys.firstOrNull()
            if (firstKey != null) searchCache.remove(firstKey)
        }
        searchCache[key] = candidate
    }

    private class OkHttpDownloader(
        private val client: OkHttpClient
    ) : Downloader() {
        override fun execute(request: NpRequest): NpResponse {
            val httpMethod = request.httpMethod()
            val url = request.url()
            val headers = request.headers()
            val dataToSend = request.dataToSend()

            val requestBody = when {
                httpMethod.equals("GET", ignoreCase = true) ||
                    httpMethod.equals("HEAD", ignoreCase = true) -> null
                dataToSend != null -> dataToSend.toRequestBody(null)
                else -> ByteArray(0).toRequestBody(null)
            }
            val requestBuilder = Request.Builder()
                .method(httpMethod, requestBody)
                .url(url)
                .header("Cookie", CONSENT_COOKIE)
                .header("Accept-Language", ACCEPT_LANGUAGE)

            var cookieMerged = false
            for ((headerName, headerValues) in headers) {
                if (headerName.equals("Cookie", ignoreCase = true) && headerValues.isNotEmpty()) {
                    val combined = headerValues.joinToString("; ")
                    val withConsent = if (combined.contains("SOCS=")) combined else "$CONSENT_COOKIE $combined"
                    requestBuilder.header("Cookie", withConsent)
                    cookieMerged = true
                    continue
                }
                if (headerValues.size > 1) {
                    requestBuilder.removeHeader(headerName)
                    for (value in headerValues) {
                        requestBuilder.addHeader(headerName, value)
                    }
                } else if (headerValues.size == 1) {
                    requestBuilder.header(headerName, headerValues[0])
                }
            }
            if (!cookieMerged) {
                requestBuilder.header("Cookie", CONSENT_COOKIE)
            }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                requestBuilder.header("User-Agent", DESKTOP_USER_AGENT)
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                if (response.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", url)
                }
                val body = response.body?.string()
                val latestUrl = response.request.url.toString()
                return NpResponse(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    body,
                    latestUrl
                )
            }
        }
    }

    companion object {
        private const val TAG = "YouTubeStreamResolver"
        private const val MAX_CANDIDATE_ATTEMPTS = 3
        private const val MAX_SEARCH_CACHE_SIZE = 200
        private const val MAX_STREAM_CACHE_SIZE = 100
        private const val DEFAULT_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val EXPIRY_SAFETY_MARGIN_MS = 5 * 60 * 1000L

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        private const val CONSENT_COOKIE = "SOCS=CAISEwgDEgk2OTQ0MDU2NDcaAmVuIAEaBgiA_L22Bg;"
        private const val ACCEPT_LANGUAGE = "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7"

        private val WATCH_V_REGEX = Regex("[?&]v=([A-Za-z0-9_-]{6,})")
        private val SHORT_URL_REGEX = Regex("youtu\\.be/([A-Za-z0-9_-]{6,})")
        private val YOUTUBE_ID_REGEX = Regex("[A-Za-z0-9_-]{6,20}")
        private val EXPIRE_PARAM_REGEX = Regex("[?&]expire=(\\d+)")
        private val BRACKETS_FEAT_REGEX = Regex("""\((?:feat|ft)\.?\s+[^)]*\)""", RegexOption.IGNORE_CASE)
        private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]+""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        private val UNWANTED_VARIANT_KEYWORDS = listOf(
            "karaoke", "караоке",
            "cover", "кавер",
            "instrumental", "минус",
            "slowed", "reverb", "nightcore", "8d",
            "remix", "ремикс",
            "live", "концерт",
            "acoustic", "акустика",
            "speed up", "sped up"
        )

        private const val INVIDIOUS_INSTANCES_URL =
            "https://api.github.com/gists/a427c43362ba1e4e592df3adfc4ae188"
        private const val INSTANCES_PREFS_NAME = "invidious_instances_cache"
        private const val INSTANCES_CACHE_KEY = "invidious_instances"
        private const val INSTANCES_TIMEOUT_SEC = 3L
        private const val INVIDIOUS_TIMEOUT_SEC = 4L
        private const val MAX_INVIDIOUS_ATTEMPTS = 6
        private const val INSTANCES_REFRESH_MS = 6 * 60 * 60 * 1000L
        private const val INSTANCES_RETRY_MS = 5 * 60 * 1000L

        private val PIPED_API_INSTANCES = listOf(
            "https://api.piped.private.coffee",
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://pipedapi.ducks.party",
            "https://pipedapi.leptons.xyz",
            "https://pipedapi.drgns.space"
        )

        private val INVIDIOUS_API_INSTANCES = listOf(
            "https://inv.nadeko.net",
            "https://invidious.nerdvpn.de",
            "https://invidious.f5.si",
            "https://invidious.jing.rocks",
            "https://invidious.privacyredirect.com"
        )

        private val initLock = Any()

        @Volatile
        private var initialized = false

        private fun ensureNewPipeInitialized(client: OkHttpClient) {
            if (initialized) return
            synchronized(initLock) {
                if (initialized) return
                NewPipe.init(OkHttpDownloader(client), Localization("ru", "RU"))
                initialized = true
                Log.i(TAG, "NewPipeExtractor initialized")
            }
        }

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }
}
