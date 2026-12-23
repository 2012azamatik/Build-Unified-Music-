package com.anyclaw.unifiedmusic.data.stream

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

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
                mimeType.contains("mp4a", ignoreCase = true) || mimeType.contains("audio/mp4", ignoreCase = true) -> "aac"
                mimeType.contains("webm", ignoreCase = true) -> "webm"
                else -> mimeType.substringBefore(';').substringAfter('/')
            }
            return if (bitrateKbps > 0) {
                "ytmusic • $codecLabel ${bitrateKbps} kbps • $clientName"
            } else {
                "ytmusic • $codecLabel • $clientName"
            }
        }
}

class YouTubeStreamResolver(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private data class SearchCandidate(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val score: Int
    )

    private data class CachedStream(
        val stream: ResolvedAudioStream,
        val expiresAtMs: Long
    )

    private data class ClientProfile(
        val name: String,
        val version: String,
        val clientIdHeader: String,
        val endpointUrl: String,
        val userAgent: String,
        val hl: String = "ru",
        val gl: String = "RU",
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
        val thirdPartyEmbedUrl: String? = null,
        val useVideoEmbedUrl: Boolean = false,
        val includePlaybackContext: Boolean = false
    )

    private val searchCache = ConcurrentHashMap<String, SearchCandidate>()
    private val streamCache = ConcurrentHashMap<String, CachedStream>()

    @Volatile
    private var cachedSignatureTimestamp: Int? = null

    @Volatile
    private var cachedSignatureTimestampExpiresAtMs: Long = 0L

    suspend fun resolve(
        title: String,
        artist: String,
        expectedDurationMs: Long = 0L
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) {
            throw IllegalArgumentException("Не указано название трека")
        }

        val cacheKey = normalize("$cleanArtist|$cleanTitle")
        val cachedCandidate = searchCache[cacheKey]
        if (cachedCandidate != null) {
            getCachedStream(cachedCandidate.videoId)?.let { return@withContext it }
            runCatching {
                val stream = fetchStreamForVideoId(
                    videoId = cachedCandidate.videoId,
                    matchedTitle = cachedCandidate.title,
                    matchedArtist = cachedCandidate.artist,
                    fallbackDurationMs = cachedCandidate.durationMs
                )
                return@withContext stream
            }.onFailure {
                searchCache.remove(cacheKey)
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

        var lastError: Throwable? = null
        for (candidate in candidates.take(MAX_CANDIDATE_ATTEMPTS)) {
            getCachedStream(candidate.videoId)?.let { return@withContext it }
            val result = runCatching {
                fetchStreamForVideoId(
                    videoId = candidate.videoId,
                    matchedTitle = candidate.title,
                    matchedArtist = candidate.artist,
                    fallbackDurationMs = candidate.durationMs
                )
            }
            val stream = result.getOrNull()
            if (stream != null) {
                putSearchCache(cacheKey, candidate)
                return@withContext stream
            }
            lastError = result.exceptionOrNull()
        }

        throw IllegalStateException(
            lastError?.message ?: "Не удалось получить аудиопоток из YouTube Music"
        )
    }

    suspend fun resolveByVideoId(videoId: String): ResolvedAudioStream = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) {
            throw IllegalArgumentException("Не указан videoId")
        }
        getCachedStream(cleanId)?.let { return@withContext it }
        fetchStreamForVideoId(
            videoId = cleanId,
            matchedTitle = null,
            matchedArtist = null,
            fallbackDurationMs = 0L
        )
    }

    private fun searchTracks(
        query: String,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): List<SearchCandidate> {
        // First try the Songs-only filter on YouTube Music
        val filtered = executeSearch(query, SONGS_FILTER_PARAMS, targetTitle, targetArtist, expectedDurationMs)
        if (filtered.isNotEmpty()) {
            return filtered
        }
        // Fallback to unfiltered search if songs filter returned nothing
        return executeSearch(query, null, targetTitle, targetArtist, expectedDurationMs)
    }

    private fun executeSearch(
        query: String,
        params: String?,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): List<SearchCandidate> {
        val payload = JSONObject().apply {
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "WEB_REMIX")
                        put("clientVersion", WEB_REMIX_VERSION)
                        put("hl", "ru")
                        put("gl", "KZ")
                    }
                )
            )
            put("query", query)
            if (params != null) {
                put("params", params)
            }
        }

        val request = Request.Builder()
            .url(YTM_SEARCH_URL)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", DESKTOP_USER_AGENT)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()

        val raw = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Ошибка поиска YouTube Music (HTTP ${response.code})")
            }
            response.body?.string().orEmpty()
        }

        val root = JSONObject(raw)
        val sections = root
            .optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?: return emptyList()

        val candidates = mutableListOf<SearchCandidate>()
        val seenIds = mutableSetOf<String>()

        for (i in 0 until sections.length()) {
            val section = sections.optJSONObject(i) ?: continue

            // Top result card (if present)
            section.optJSONObject("musicCardShelfRenderer")?.let { card ->
                parseCardCandidate(card, targetTitle, targetArtist, expectedDurationMs)?.let { candidate ->
                    if (seenIds.add(candidate.videoId)) {
                        candidates += candidate
                    }
                }
            }

            // Standard list shelf
            val items = section.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val renderer = items.optJSONObject(j)
                    ?.optJSONObject("musicResponsiveListItemRenderer")
                    ?: continue
                parseListItemCandidate(renderer, targetTitle, targetArtist, expectedDurationMs)?.let { candidate ->
                    if (seenIds.add(candidate.videoId)) {
                        candidates += candidate
                    }
                }
            }
        }

        return candidates.sortedByDescending { it.score }
    }

    private fun parseCardCandidate(
        card: JSONObject,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): SearchCandidate? {
        val videoId = card.optJSONObject("title")
            ?.optJSONArray("runs")
            ?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: return null

        val title = joinRunsText(card.optJSONObject("title")?.optJSONArray("runs"))
        if (title.isBlank()) return null

        val subtitleText = joinRunsText(card.optJSONObject("subtitle")?.optJSONArray("runs"))
        val durationMs = extractDurationMs(subtitleText)
        val score = scoreCandidate(title, subtitleText, durationMs, targetTitle, targetArtist, expectedDurationMs)

        return SearchCandidate(
            videoId = videoId,
            title = title,
            artist = extractArtistFromSubtitle(subtitleText),
            durationMs = durationMs,
            score = score
        )
    }

    private fun parseListItemCandidate(
        renderer: JSONObject,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): SearchCandidate? {
        val videoId = renderer.optJSONObject("playlistItemData")
            ?.optString("videoId")
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?: renderer.optJSONObject("overlay")
                ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")
                ?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotBlank() && it != "null" }
            ?: renderer.optJSONArray("flexColumns")
                ?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
                ?.optJSONObject(0)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.isNotBlank() && it != "null" }
            ?: return null

        val flexColumns = renderer.optJSONArray("flexColumns") ?: return null
        val titleRuns = flexColumns.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
        val title = joinRunsText(titleRuns)
        if (title.isBlank()) return null

        val subtitleRuns = flexColumns.optJSONObject(1)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.optJSONArray("runs")
        val subtitle = joinRunsText(subtitleRuns)
        val durationMs = extractDurationMs(subtitle)
        val artist = extractArtistFromSubtitle(subtitle)

        val score = scoreCandidate(title, subtitle, durationMs, targetTitle, targetArtist, expectedDurationMs)
        return SearchCandidate(
            videoId = videoId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            score = score
        )
    }

    private fun fetchStreamForVideoId(
        videoId: String,
        matchedTitle: String?,
        matchedArtist: String?,
        fallbackDurationMs: Long
    ): ResolvedAudioStream {
        var signatureTimestamp: Int? = null
        var stsLoaded = false
        val errors = mutableListOf<String>()

        for (profile in PLAYER_CLIENTS) {
            if (profile.includePlaybackContext && !stsLoaded) {
                signatureTimestamp = getOrFetchSignatureTimestamp(videoId)
                stsLoaded = true
            }

            val attempt = runCatching {
                requestPlayerStream(
                    profile = profile,
                    videoId = videoId,
                    signatureTimestamp = if (profile.includePlaybackContext) signatureTimestamp else null,
                    matchedTitle = matchedTitle,
                    matchedArtist = matchedArtist,
                    fallbackDurationMs = fallbackDurationMs
                )
            }
            val stream = attempt.getOrNull()
            if (stream != null) {
                Log.i(TAG, "Resolved $videoId via ${profile.name} (${stream.diagnostic})")
                putStreamCache(videoId, stream)
                return stream
            }
            val reason = attempt.exceptionOrNull()?.message ?: "unknown error"
            Log.w(TAG, "Player profile ${profile.name} failed for $videoId: $reason")
            errors += reason
        }

        // Emergency fallback via public Piped API instances
        val pipedAttempt = fetchStreamViaPiped(
            videoId = videoId,
            matchedTitle = matchedTitle,
            matchedArtist = matchedArtist,
            fallbackDurationMs = fallbackDurationMs,
            errors = errors
        )
        if (pipedAttempt != null) {
            Log.i(TAG, "Resolved $videoId via Piped (${pipedAttempt.diagnostic})")
            putStreamCache(videoId, pipedAttempt)
            return pipedAttempt
        }

        val combinedError = if (errors.isNotEmpty()) {
            errors.joinToString(" | ")
        } else {
            "YouTube Music не вернул прямой аудиопоток"
        }
        throw IllegalStateException(combinedError)
    }

    private fun fetchStreamViaPiped(
        videoId: String,
        matchedTitle: String?,
        matchedArtist: String?,
        fallbackDurationMs: Long,
        errors: MutableList<String>
    ): ResolvedAudioStream? {
        for (baseUrl in PIPED_API_INSTANCES) {
            val host = baseUrl.removePrefix("https://").substringBefore('/')
            val attempt = runCatching {
                val request = Request.Builder()
                    .url("$baseUrl/streams/$videoId")
                    .header("User-Agent", DESKTOP_USER_AGENT)
                    .header("Accept", "application/json")
                    .build()

                val raw = httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("PIPED($host): HTTP ${response.code}")
                    }
                    response.body?.string().orEmpty()
                }

                val root = JSONObject(raw)
                val audioStreams = root.optJSONArray("audioStreams")
                    ?: throw IllegalStateException("PIPED($host): нет audioStreams")

                val best = selectBestPipedAudioStream(audioStreams)
                    ?: throw IllegalStateException("PIPED($host): пустой audioStreams")

                val durationSec = root.optLong("duration", 0L)
                val durationMs = if (durationSec > 0L) durationSec * 1000L else fallbackDurationMs
                val resolvedTitle = matchedTitle?.takeIf { it.isNotBlank() }
                    ?: root.optString("title").takeIf { it.isNotBlank() }
                val resolvedArtist = matchedArtist?.takeIf { it.isNotBlank() }
                    ?: root.optString("uploader").takeIf { it.isNotBlank() }

                ResolvedAudioStream(
                    url = best.url,
                    videoId = videoId,
                    mimeType = best.mimeType,
                    bitrateKbps = best.bitrateKbps,
                    matchedTitle = resolvedTitle,
                    matchedArtist = resolvedArtist,
                    clientName = "PIPED",
                    durationMs = durationMs
                )
            }
            val stream = attempt.getOrNull()
            if (stream != null) {
                return stream
            }
            val reason = attempt.exceptionOrNull()?.message ?: "PIPED($host): unknown error"
            Log.w(TAG, "Piped fallback failed for $videoId: $reason")
            errors += reason
        }
        return null
    }

    private fun selectBestPipedAudioStream(streams: JSONArray): AudioFormatChoice? {
        var best: AudioFormatChoice? = null
        for (i in 0 until streams.length()) {
            val obj = streams.optJSONObject(i) ?: continue
            val directUrl = obj.optString("url").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() }
                ?: obj.optString("format").takeIf { it.isNotBlank() }
                ?: "audio/mp4"
            val lowerMime = mimeType.lowercase(Locale.ROOT)
            val codec = obj.optString("codec").lowercase(Locale.ROOT)
            val bitrateBps = obj.optInt("bitrate", 0)
            val bitrateKbps = if (bitrateBps > 0) bitrateBps / 1000 else 0

            val isOpus = lowerMime.contains("opus") || codec.contains("opus") || lowerMime.contains("webm")
            val isAac = lowerMime.contains("mp4a") || lowerMime.contains("m4a") || lowerMime.contains("mp4") || codec.contains("mp4a")

            var score = bitrateKbps.coerceAtMost(320)
            when {
                isOpus -> score += 1000
                isAac -> score += 900
                else -> score += 300
            }

            if (best == null || score > best.score) {
                best = AudioFormatChoice(
                    url = directUrl,
                    mimeType = mimeType,
                    bitrateKbps = bitrateKbps,
                    score = score
                )
            }
        }
        return best
    }

    private fun getOrFetchSignatureTimestamp(videoId: String): Int? {
        val now = System.currentTimeMillis()
        val cached = cachedSignatureTimestamp
        if (cached != null && now < cachedSignatureTimestampExpiresAtMs) {
            return cached
        }

        val fetched = runCatching {
            val embedRequest = Request.Builder()
                .url("https://www.youtube.com/embed/$videoId")
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()
            val embedHtml = httpClient.newCall(embedRequest).execute().use { response ->
                if (!response.isSuccessful) return@use ""
                response.body?.string().orEmpty()
            }

            // Direct sts inside embed HTML (if present)
            STS_INLINE_REGEX.find(embedHtml)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return@runCatching it }

            // Otherwise extract player JS URL and read signatureTimestamp from it
            val jsPath = PLAYER_JS_URL_REGEX.find(embedHtml)?.groupValues?.getOrNull(1) ?: return@runCatching null
            val jsUrl = if (jsPath.startsWith("http")) jsPath else "https://www.youtube.com$jsPath"
            val jsRequest = Request.Builder()
                .url(jsUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .build()
            val jsBody = httpClient.newCall(jsRequest).execute().use { response ->
                if (!response.isSuccessful) return@use ""
                response.body?.string().orEmpty()
            }
            STS_JS_REGEX.find(jsBody)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.onFailure { err ->
            Log.w(TAG, "Failed to fetch signatureTimestamp: ${err.message}")
        }.getOrNull()

        if (fetched != null && fetched > 0) {
            cachedSignatureTimestamp = fetched
            cachedSignatureTimestampExpiresAtMs = now + STS_CACHE_TTL_MS
            Log.i(TAG, "Cached signatureTimestamp=$fetched")
            return fetched
        }

        return cached
    }

    private fun requestPlayerStream(
        profile: ClientProfile,
        videoId: String,
        signatureTimestamp: Int?,
        matchedTitle: String?,
        matchedArtist: String?,
        fallbackDurationMs: Long
    ): ResolvedAudioStream {
        val clientJson = JSONObject().apply {
            put("clientName", profile.name)
            put("clientVersion", profile.version)
            put("hl", profile.hl)
            put("gl", profile.gl)
            profile.deviceMake?.let { put("deviceMake", it) }
            profile.deviceModel?.let { put("deviceModel", it) }
            profile.osName?.let { put("osName", it) }
            profile.osVersion?.let { put("osVersion", it) }
            profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
        }

        val resolvedEmbedUrl = when {
            profile.useVideoEmbedUrl -> "https://www.youtube.com/watch?v=$videoId"
            profile.thirdPartyEmbedUrl != null -> profile.thirdPartyEmbedUrl
            else -> null
        }

        val contextJson = JSONObject().apply {
            put("client", clientJson)
            resolvedEmbedUrl?.let { embedUrl ->
                put("thirdParty", JSONObject().put("embedUrl", embedUrl))
            }
        }

        val payload = JSONObject().apply {
            put("context", contextJson)
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (profile.includePlaybackContext) {
                val contentPlaybackContext = JSONObject().apply {
                    put("html5Preference", "HTML5_PREF_WANTS")
                    if (signatureTimestamp != null && signatureTimestamp > 0) {
                        put("signatureTimestamp", signatureTimestamp)
                    }
                }
                put(
                    "playbackContext",
                    JSONObject().put("contentPlaybackContext", contentPlaybackContext)
                )
            }
        }

        val requestBuilder = Request.Builder()
            .url(profile.endpointUrl)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientIdHeader)
            .header("X-YouTube-Client-Version", profile.version)
            .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")

        if (resolvedEmbedUrl != null) {
            requestBuilder
                .header("Origin", "https://www.youtube.com")
                .header("Referer", resolvedEmbedUrl)
        } else if (profile.endpointUrl.contains("music.youtube.com")) {
            requestBuilder
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
        }

        val raw = httpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("${profile.name}: HTTP ${response.code}")
            }
            response.body?.string().orEmpty()
        }

        val root = JSONObject(raw)
        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status").orEmpty()
        if (!status.equals("OK", ignoreCase = true)) {
            val reason = playability?.optString("reason")
                ?.takeIf { it.isNotBlank() }
                ?: playability?.optJSONArray("messages")?.optString(0)?.takeIf { it.isNotBlank() }
                ?: status.ifBlank { "UNPLAYABLE" }
            Log.w(TAG, "${profile.name} playabilityStatus=$status reason=$reason")
            throw IllegalStateException("${profile.name}: [$status] $reason")
        }

        val streamingData = root.optJSONObject("streamingData")
            ?: throw IllegalStateException("${profile.name}: нет streamingData")

        val videoDetails = root.optJSONObject("videoDetails")
        val durationSec = videoDetails?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
        val durationMs = if (durationSec > 0L) durationSec * 1000L else fallbackDurationMs
        val resolvedTitle = matchedTitle?.takeIf { it.isNotBlank() }
            ?: videoDetails?.optString("title")?.takeIf { it.isNotBlank() }
        val resolvedArtist = matchedArtist?.takeIf { it.isNotBlank() }
            ?: videoDetails?.optString("author")?.takeIf { it.isNotBlank() }

        val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats")
        val regularFormats = streamingData.optJSONArray("formats")
        val bestAudio = selectBestAudioFormat(adaptiveFormats)
            ?: selectBestAudioFormat(regularFormats)

        if (bestAudio == null) {
            val cipherCount = countCipherOnlyAudioFormats(adaptiveFormats) + countCipherOnlyAudioFormats(regularFormats)
            val detail = if (cipherCount > 0) {
                "только signatureCipher ($cipherCount аудио)"
            } else {
                "нет прямой ссылки на аудиопоток"
            }
            throw IllegalStateException("${profile.name}: $detail")
        }

        return ResolvedAudioStream(
            url = bestAudio.url,
            videoId = videoId,
            mimeType = bestAudio.mimeType,
            bitrateKbps = bestAudio.bitrateKbps,
            matchedTitle = resolvedTitle,
            matchedArtist = resolvedArtist,
            clientName = profile.name,
            durationMs = durationMs
        )
    }

    private fun countCipherOnlyAudioFormats(formats: JSONArray?): Int {
        if (formats == null) return 0
        var count = 0
        for (i in 0 until formats.length()) {
            val obj = formats.optJSONObject(i) ?: continue
            val mimeType = obj.optString("mimeType").lowercase(Locale.ROOT)
            if (!mimeType.startsWith("audio/")) continue
            val hasDirectUrl = obj.optString("url").let { it.isNotBlank() && it != "null" }
            val hasCipher = obj.has("signatureCipher") || obj.has("cipher")
            if (!hasDirectUrl && hasCipher) count++
        }
        return count
    }

    private data class AudioFormatChoice(
        val url: String,
        val mimeType: String,
        val bitrateKbps: Int,
        val score: Int
    )

    private fun selectBestAudioFormat(formats: JSONArray?): AudioFormatChoice? {
        if (formats == null) return null

        var best: AudioFormatChoice? = null
        for (i in 0 until formats.length()) {
            val obj = formats.optJSONObject(i) ?: continue
            val directUrl = obj.optString("url").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() } ?: continue
            val lowerMime = mimeType.lowercase(Locale.ROOT)

            val isWebmAudio = lowerMime.startsWith("audio/webm")
            val isMp4Audio = lowerMime.startsWith("audio/mp4")
            val isOtherAudio = lowerMime.startsWith("audio/")

            if (!isWebmAudio && !isMp4Audio && !isOtherAudio) continue

            val bitrateBps = obj.optInt("averageBitrate", 0)
                .takeIf { it > 0 }
                ?: obj.optInt("bitrate", 0)
            val bitrateKbps = if (bitrateBps > 0) bitrateBps / 1000 else 0

            val isOpus = lowerMime.contains("opus")
            val isAac = lowerMime.contains("mp4a")

            var score = bitrateKbps.coerceAtMost(320)
            when {
                isWebmAudio && isOpus -> score += 1000
                isMp4Audio && isAac -> score += 900
                isWebmAudio -> score += 700
                isMp4Audio -> score += 650
                else -> score += 300
            }

            if (best == null || score > best.score) {
                best = AudioFormatChoice(
                    url = directUrl,
                    mimeType = mimeType,
                    bitrateKbps = bitrateKbps,
                    score = score
                )
            }
        }
        return best
    }

    private fun scoreCandidate(
        candidateTitle: String,
        candidateSubtitle: String,
        candidateDurationMs: Long,
        targetTitle: String,
        targetArtist: String,
        expectedDurationMs: Long
    ): Int {
        val normCandTitle = normalize(candidateTitle)
        val normTargetTitle = normalize(targetTitle)
        val normCandSubtitle = normalize(candidateSubtitle)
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
            val candAllText = "$normCandSubtitle $normCandTitle"
            val matchedArtistTokens = artistTokens.count { token ->
                token.length >= 2 && candAllText.contains(token)
            }
            if (artistTokens.isNotEmpty()) {
                score += (matchedArtistTokens * 70) / artistTokens.size
            }
        }

        // Penalize alternate versions unless requested in the original title
        for (keyword in UNWANTED_VARIANT_KEYWORDS) {
            val candHas = normCandTitle.contains(keyword)
            val targetHas = normTargetTitle.contains(keyword)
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

    private fun joinRunsText(runs: JSONArray?): String {
        if (runs == null) return ""
        return buildString {
            for (i in 0 until runs.length()) {
                val part = runs.optJSONObject(i)?.optString("text").orEmpty()
                append(part)
            }
        }.trim()
    }

    private fun extractArtistFromSubtitle(subtitle: String): String {
        val parts = subtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val filtered = parts.filterNot { part ->
            DURATION_REGEX.matches(part) ||
                part.equals("Песня", ignoreCase = true) ||
                part.equals("Song", ignoreCase = true) ||
                part.equals("Видео", ignoreCase = true) ||
                part.equals("Video", ignoreCase = true)
        }
        return filtered.firstOrNull().orEmpty()
    }

    private fun extractDurationMs(text: String): Long {
        val match = DURATION_REGEX.find(text) ?: return 0L
        val parts = match.value.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
            else -> 0L
        }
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

    companion object {
        private const val TAG = "YouTubeStreamResolver"
        private const val YTM_SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
        private const val WEB_REMIX_VERSION = "1.20241118.01.00"
        private const val SONGS_FILTER_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
        private const val MAX_CANDIDATE_ATTEMPTS = 3
        private const val MAX_SEARCH_CACHE_SIZE = 200
        private const val MAX_STREAM_CACHE_SIZE = 100
        private const val DEFAULT_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val EXPIRY_SAFETY_MARGIN_MS = 5 * 60 * 1000L
        private const val STS_CACHE_TTL_MS = 6 * 60 * 60 * 1000L

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val DURATION_REGEX = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")
        private val EXPIRE_PARAM_REGEX = Regex("""[?&]expire=(\d+)""")
        private val STS_INLINE_REGEX = Regex("\"STS\"\\s*:\\s*(\\d+)")
        private val PLAYER_JS_URL_REGEX = Regex("\"jsUrl\"\\s*:\\s*\"([^\"]+/base\\.js)\"")
        private val STS_JS_REGEX = Regex("signatureTimestamp\\s*[:=]\\s*(\\d+)")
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

        private val PLAYER_CLIENTS = listOf(
            ClientProfile(
                name = "ANDROID_TESTSUITE",
                version = "1.9",
                clientIdHeader = "30",
                endpointUrl = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                userAgent = "GooglePlayServices/24.26.32",
                hl = "ru",
                gl = "RU",
                osName = "Android",
                osVersion = "12",
                androidSdkVersion = 31,
                includePlaybackContext = false
            ),
            ClientProfile(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                version = "2.0",
                clientIdHeader = "85",
                endpointUrl = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                hl = "ru",
                gl = "RU",
                useVideoEmbedUrl = true,
                includePlaybackContext = true
            ),
            ClientProfile(
                name = "IOS",
                version = "19.29.1",
                clientIdHeader = "5",
                endpointUrl = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                userAgent = "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X; ru_RU)",
                hl = "ru",
                gl = "RU",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                includePlaybackContext = false
            ),
            ClientProfile(
                name = "ANDROID_MUSIC",
                version = "7.27.52",
                clientIdHeader = "21",
                endpointUrl = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
                userAgent = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 14) gzip",
                hl = "ru",
                gl = "RU",
                osName = "Android",
                osVersion = "14",
                androidSdkVersion = 34,
                includePlaybackContext = false
            )
        )

        private val PIPED_API_INSTANCES = listOf(
            "https://pipedapi.kavin.rocks",
            "https://api.piped.private.coffee",
            "https://pipedapi.adminforge.de"
        )

        private fun defaultHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
        }
    }
}
