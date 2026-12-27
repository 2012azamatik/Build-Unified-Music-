package com.anyclaw.unifiedmusic.data.yandex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class YandexTrack(
    val id: String,
    val albumId: String?,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val durationMs: Long
)

data class YandexPlaylist(
    val kind: Int,
    val ownerUid: Long,
    val title: String,
    val trackCount: Int,
    val coverUrl: String?
)

data class YandexAccountStatus(
    val uid: Long,
    val login: String?,
    val hasPlus: Boolean
)

data class StreamResolution(
    val url: String,
    val isPreview: Boolean,
    val source: String,
    val diagnostic: String
)

class YandexMusicApi(token: String) {
    private val token: String = token.trim().let {
        if (it.startsWith("OAuth ", ignoreCase = true)) it.substring(6).trim() else it
    }

    @Volatile
    private var cachedUid: Long? = null

    @Volatile
    private var cachedStatus: YandexAccountStatus? = null

    suspend fun fetchAccountStatus(): YandexAccountStatus = withContext(Dispatchers.IO) {
        cachedStatus?.let { return@withContext it }

        if (token.isBlank()) {
            throw IllegalStateException(
                "$PROFILE_ERROR\nOAuth-токен пустой: заголовок Authorization не передан (token.length=0)"
            )
        }
        android.util.Log.d("YandexMusicApi", "fetchAccountStatus: token.length=${token.length}, auth=OAuth <hidden>")

        val response = try {
            get("$BASE_URL/account/status")
        } catch (e: Exception) {
            throw IllegalStateException(
                "$PROFILE_ERROR\ntoken.length=${token.length}; ${e.message ?: e.javaClass.simpleName}",
                e
            )
        }

        val root = try {
            JSONObject(response)
        } catch (e: Exception) {
            throw IllegalStateException(
                "$PROFILE_ERROR\nОшибка разбора JSON: ${e.message ?: e.javaClass.simpleName}; ответ: ${response.take(250)}",
                e
            )
        }
        val result = root.optJSONObject("result")
        val account = result?.optJSONObject("account")
        val uid = account?.optLong("uid", 0L) ?: 0L
        if (uid <= 0L) {
            val details = buildString {
                append("HTTP 200, uid отсутствует в result.account")
                append("; Authorization=OAuth <hidden>, token.length=${token.length}")
                root.optString("error").takeIf { it.isNotBlank() && it != "null" }?.let { append("; error=$it") }
                root.optString("message").takeIf { it.isNotBlank() && it != "null" }?.let { append("; message=$it") }
                append("; ответ: ${response.take(250)}")
            }
            android.util.Log.w("YandexMusicApi", "Profile uid missing: token.length=${token.length}, response=${response.take(250)}")
            throw IllegalStateException("$PROFILE_ERROR\n$details")
        }
        val login = account?.optString("login")?.takeIf { it.isNotBlank() && it != "null" }
        val hasPlus = result?.optJSONObject("plus")?.optBoolean("hasPlus", false) ?: false

        YandexAccountStatus(uid = uid, login = login, hasPlus = hasPlus).also {
            cachedUid = uid
            cachedStatus = it
        }
    }

    suspend fun fetchAccountUid(): Long = withContext(Dispatchers.IO) {
        cachedUid?.let { return@withContext it }
        val statusAttempt = runCatching { fetchAccountStatus().uid }
        val statusUid = statusAttempt.getOrNull()?.takeIf { it > 0L }
        if (statusUid != null) {
            cachedUid = statusUid
            return@withContext statusUid
        }
        val statusFailure = statusAttempt.exceptionOrNull()
        val statusReason = statusFailure?.message
            ?.removePrefix(PROFILE_ERROR)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "uid не получен"
        val feedResp = try {
            get("$BASE_URL/feed")
        } catch (e: Exception) {
            throw IllegalStateException("$PROFILE_ERROR\n/account/status: $statusReason\n/feed: ${e.message ?: e.javaClass.simpleName}", e)
        }
        val feedRoot = try {
            JSONObject(feedResp)
        } catch (e: Exception) {
            throw IllegalStateException(
                "$PROFILE_ERROR\n/account/status: $statusReason\n/feed: ошибка разбора JSON: ${e.message ?: e.javaClass.simpleName}; ответ: ${feedResp.take(250)}",
                e
            )
        }
        val feedUid = feedRoot.optJSONObject("result")?.optLong("uid", 0L) ?: 0L
        if (feedUid > 0L) {
            cachedUid = feedUid
            return@withContext feedUid
        }
        throw IllegalStateException(
            "$PROFILE_ERROR\n/account/status: $statusReason\n/feed: HTTP 200, uid отсутствует; ответ: ${feedResp.take(250)}"
        )
    }

    suspend fun searchTracks(query: String, page: Int = 0): List<YandexTrack> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()

            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val response = get("$BASE_URL/search?text=$encoded&type=track&page=$page&nocorrect=false")
            val results = JSONObject(response)
                .optJSONObject("result")
                ?.optJSONObject("tracks")
                ?.optJSONArray("results")
                ?: return@withContext emptyList()

            buildList {
                for (i in 0 until results.length()) {
                    val obj = results.optJSONObject(i) ?: continue
                    parseTrack(obj)?.let(::add)
                }
            }
        }

    suspend fun fetchLikedTracks(limit: Int = 50): List<YandexTrack> =
        withContext(Dispatchers.IO) {
            val uid = fetchAccountUid()
            val response = get("$BASE_URL/users/$uid/likes/tracks")
            val tracksArray = JSONObject(response)
                .optJSONObject("result")
                ?.optJSONObject("library")
                ?.optJSONArray("tracks")
                ?: return@withContext emptyList()

            val ids = buildList {
                val count = minOf(tracksArray.length(), limit)
                for (i in 0 until count) {
                    val obj = tracksArray.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val albumId = obj.optString("albumId").takeIf { it.isNotBlank() && it != "null" }
                    add(if (albumId != null) "$id:$albumId" else id)
                }
            }

            if (ids.isEmpty()) return@withContext emptyList()

            val body = "track-ids=" + URLEncoder.encode(ids.joinToString(","), "UTF-8")
            val detailsResponse = postForm("$BASE_URL/tracks", body)
            val detailsArray = JSONObject(detailsResponse)
                .optJSONArray("result")
                ?: return@withContext emptyList()

            buildList {
                for (i in 0 until detailsArray.length()) {
                    val obj = detailsArray.optJSONObject(i) ?: continue
                    parseTrack(obj)?.let(::add)
                }
            }
        }

    suspend fun fetchChartTracks(limit: Int = 30): List<YandexTrack> =
        withContext(Dispatchers.IO) {
            val response = try {
                get("$BASE_URL/landing3/chart/kz")
            } catch (_: Exception) {
                get("$BASE_URL/landing3/chart/world")
            }

            val items = JSONObject(response)
                .optJSONObject("result")
                ?.optJSONObject("chart")
                ?.optJSONArray("tracks")
                ?: return@withContext emptyList()

            buildList {
                val count = minOf(items.length(), limit)
                for (i in 0 until count) {
                    val trackObj = items.optJSONObject(i)?.optJSONObject("track") ?: continue
                    parseTrack(trackObj)?.let(::add)
                }
            }
        }

    var waveSetting: String? = null
    private var waveSessionId: String? = null

    suspend fun fetchMyWaveTracks(queueLastTrackId: String? = null): List<YandexTrack> =
        withContext(Dispatchers.IO) {
            if (token.isBlank()) {
                throw IllegalStateException(
                    "Ошибка Моей волны: OAuth-токен пустой, войдите в Яндекс Музыку заново в Настройках (token.length=0)"
                )
            }
            val cleanId = queueLastTrackId?.substringAfter(":")?.substringBefore(":")?.takeIf { it.isNotBlank() }
            val qParam = if (cleanId != null) "&queue=${URLEncoder.encode(cleanId, "UTF-8")}" else ""
            android.util.Log.d(
                "YandexMusicApi",
                "fetchMyWaveTracks: token.length=${token.length}, append=${cleanId != null}, setting=${waveSetting ?: "none"}"
            )
            val errors = mutableListOf<String>()

            // 1. Догрузка следующей порции в уже открытой персональной сессии
            val sid = waveSessionId
            if (cleanId != null && !sid.isNullOrBlank()) {
                try {
                    val res = postWaveJson(
                        "$BASE_URL/rotor/session/$sid/tracks",
                        JSONObject().put("queue", org.json.JSONArray().put(cleanId))
                    )
                    parseWaveSequence(res).takeIf { it.isNotEmpty() }?.let { return@withContext it }
                    errors += "rotor/session/$sid/tracks: пустая последовательность"
                } catch (e: Exception) {
                    errors += "rotor/session/$sid/tracks: ${e.message ?: e.javaClass.simpleName}"
                }
            }

            // 2. Новая персональная сессия «Моей волны» (при старте, а не при догрузке)
            if (cleanId == null) {
                waveSessionId = null
                try {
                    val seeds = org.json.JSONArray().put("user:onyourwave")
                    waveSetting?.takeIf { it.isNotBlank() }?.let { seeds.put(it) }
                    val res = postWaveJson(
                        "$BASE_URL/rotor/session/new",
                        JSONObject().put("seeds", seeds).put("includeTracksInResponse", true)
                    )
                    res.optString("radioSessionId").takeIf { it.isNotBlank() }?.let { waveSessionId = it }
                    parseWaveSequence(res).takeIf { it.isNotEmpty() }?.let { return@withContext it }
                    errors += "rotor/session/new: пустая последовательность"
                } catch (e: Exception) {
                    errors += "rotor/session/new: ${e.message ?: e.javaClass.simpleName}"
                }
            }

            // 3. Прямой запрос к персональной станции user:onyourwave
            try {
                val body = getWave("$BASE_URL/rotor/station/user:onyourwave/tracks?settings2=true$qParam")
                val res = JSONObject(body).optJSONObject("result") ?: JSONObject()
                parseWaveSequence(res).takeIf { it.isNotEmpty() }?.let { return@withContext it }
                errors += "rotor/station/user:onyourwave/tracks: пустая последовательность"
            } catch (e: Exception) {
                errors += "rotor/station/user:onyourwave/tracks: ${e.message ?: e.javaClass.simpleName}"
            }

            // Никаких подмен на чарт/плейлисты: показываем реальную причину ошибки
            throw IllegalStateException(
                "Не удалось загрузить персональную Мою волну (token.length=${token.length}).\n" +
                    errors.joinToString("\n")
            )
        }

    private fun postWaveJson(urlString: String, body: JSONObject): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 20_000; readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        return JSONObject(readResponse(conn)).getJSONObject("result")
    }

    private fun getWave(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 20_000; readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        return readResponse(conn)
    }

    private fun parseWaveSequence(result: JSONObject): List<YandexTrack> {
        val seq = result.optJSONArray("sequence") ?: return emptyList()
        return (0 until seq.length()).mapNotNull { i -> seq.optJSONObject(i)?.optJSONObject("track")?.let { parseTrack(it) } }
    }

    private fun postJson(urlString: String, body: JSONObject): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 20_000; readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        return JSONObject(readResponse(conn)).getJSONObject("result")
    }

    suspend fun fetchSimilar(trackId: String): List<YandexTrack> = withContext(Dispatchers.IO) {
        val json = JSONObject(getWithClientHeader("$BASE_URL/tracks/$trackId/similar"))
        val items = json.optJSONObject("result")?.optJSONArray("similarTracks")
        (0 until (items?.length() ?: 0)).mapNotNull { i -> items?.optJSONObject(i)?.let { parseTrack(it) } }
    }

    private fun getWithClientHeader(urlString: String): String {
        val conn = (java.net.URL(urlString).openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("Accept", "application/json")
        }
        return readResponse(conn)
    }

    suspend fun fetchUserPlaylists(): List<YandexPlaylist> =
        withContext(Dispatchers.IO) {
            val uid = fetchAccountUid()
            val response = get("$BASE_URL/users/$uid/playlists/list")
            val array = JSONObject(response)
                .optJSONArray("result")
                ?: return@withContext emptyList()

            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val kind = obj.optInt("kind", -1)
                    if (kind < 0) continue
                    val title = obj.optString("title").takeIf { it.isNotBlank() } ?: continue
                    val ownerUid = obj.optJSONObject("owner")?.optLong("uid", uid) ?: uid
                    val trackCount = obj.optInt("trackCount", 0)
                    val rawCover = obj.optJSONObject("cover")?.optString("uri")
                        ?.takeIf { it.isNotBlank() && it != "null" }
                        ?: obj.optString("ogImage").takeIf { it.isNotBlank() && it != "null" }
                    val coverUrl = rawCover?.let {
                        val clean = it.replace("%%", "200x200")
                        if (clean.startsWith("http")) clean else "https://$clean"
                    }
                    add(
                        YandexPlaylist(
                            kind = kind,
                            ownerUid = ownerUid,
                            title = title,
                            trackCount = trackCount,
                            coverUrl = coverUrl
                        )
                    )
                }
            }
        }

    suspend fun fetchPlaylistTracks(kind: Int, ownerUid: Long? = null): List<YandexTrack> =
        withContext(Dispatchers.IO) {
            val uid = ownerUid ?: fetchAccountUid()
            val response = get("$BASE_URL/users/$uid/playlists/$kind")
            val tracksArray = JSONObject(response)
                .optJSONObject("result")
                ?.optJSONArray("tracks")
                ?: return@withContext emptyList()

            buildList {
                for (i in 0 until tracksArray.length()) {
                    val itemObj = tracksArray.optJSONObject(i) ?: continue
                    val trackObj = itemObj.optJSONObject("track") ?: itemObj
                    parseTrack(trackObj)?.let(::add)
                }
            }
        }

    suspend fun getStreamUrl(trackId: String): String = resolveStream(trackId).url

    suspend fun resolveStream(trackId: String): StreamResolution = withContext(Dispatchers.IO) {
        val status = runCatching { fetchAccountStatus() }.getOrNull()
        val plusTag = status?.let { "plus=${it.hasPlus}" } ?: "plus=?"

        // 1. Primary: GET /tracks/{id}/download-info — strictly prefer non-preview mp3 with max bitrate
        val downloadInfoAttempt = runCatching {
            tryDownloadInfoStream(trackId, plusTag)
        }
        val primary = downloadInfoAttempt.getOrNull()
        if (primary != null && !primary.isPreview) {
            return@withContext primary
        }

        // 2. Emergency fallback: signed /get-file-info (try Desktop then Android client header)
        var fileInfoErr = "none"
        for (clientHeader in listOf(FILE_INFO_CLIENT_HEADER, CLIENT_HEADER)) {
            val attempt = runCatching { tryGetFileInfoStreamUrl(trackId, clientHeader) }
            val url = attempt.getOrNull()
            if (!url.isNullOrBlank()) {
                val primaryNote = primary?.diagnostic ?: downloadInfoAttempt.exceptionOrNull()?.message ?: "none"
                return@withContext StreamResolution(
                    url = url,
                    isPreview = false,
                    source = "get-file-info",
                    diagnostic = "get-file-info fallback ok ($plusTag, di=$primaryNote)"
                )
            }
            fileInfoErr = attempt.exceptionOrNull()?.message ?: "empty"
        }

        // If download-info returned a preview stream and /get-file-info also failed, return the preview
        if (primary != null) {
            val diag = "${primary.diagnostic}, gfi=$fileInfoErr"
            android.util.Log.w("YandexMusicApi", "Track $trackId preview-only: $diag")
            return@withContext primary.copy(diagnostic = diag)
        }

        throw downloadInfoAttempt.exceptionOrNull()
            ?: IllegalStateException("Нет доступного аудиопотока для этого трека (gfi=$fileInfoErr)")
    }

    private fun tryDownloadInfoStream(trackId: String, plusTag: String): StreamResolution {
        val infoResponse = get("$BASE_URL/tracks/$trackId/download-info")
        val resultArray = JSONObject(infoResponse)
            .optJSONArray("result")
            ?: throw IllegalStateException("Нет доступного аудиопотока для этого трека")

        var bestUrl: String? = null
        var bestScore = -1
        var bestIsPreview = true
        var bestBitrate = 0
        var previewCount = 0
        var fullCount = 0

        for (i in 0 until resultArray.length()) {
            val item = resultArray.optJSONObject(i) ?: continue
            val codec = item.optString("codec")
            val bitrate = item.optInt("bitrateInKbps", 0)
            val isPreview = item.optBoolean("preview", false)
            if (isPreview) previewCount++ else fullCount++
            val downloadInfoUrl = item.optString("downloadInfoUrl")
                .takeIf { it.isNotBlank() && it != "null" }
                ?: continue

            // Strongly prefer full track (!preview) > mp3 > highest bitrate
            var score = bitrate
            if (codec.equals("mp3", ignoreCase = true)) score += 10_000
            if (!isPreview) score += 1_000_000

            if (score > bestScore) {
                bestScore = score
                bestUrl = downloadInfoUrl
                bestIsPreview = isPreview
                bestBitrate = bitrate
            }
        }

        val infoUrl = bestUrl
            ?: throw IllegalStateException("Яндекс Музыка не вернула ссылку на поток")

        val rawPayload = getRaw(infoUrl)
        val fields = parseDownloadInfo(rawPayload)

        val host = fields["host"] ?: throw IllegalStateException("В ответе отсутствует host")
        val path = fields["path"] ?: throw IllegalStateException("В ответе отсутствует path")
        val ts = fields["ts"] ?: throw IllegalStateException("В ответе отсутствует ts")
        val s = fields["s"] ?: throw IllegalStateException("В ответе отсутствует подпись s")

        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val sign = md5(SIGN_SALT + normalizedPath.removePrefix("/") + s)
        val finalUrl = "https://$host/get-mp3/$sign/$ts$normalizedPath"

        val diag = "download-info=$bestBitrate kbps, full=$fullCount, preview=$previewCount, $plusTag"
        return StreamResolution(
            url = finalUrl,
            isPreview = bestIsPreview,
            source = "download-info",
            diagnostic = diag
        )
    }

    private fun tryGetFileInfoStreamUrl(trackId: String, clientHeader: String): String? {
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val quality = "hq"
        val codecs = "mp3,aac,he-aac"
        val transports = "raw"
        val dataToSign = "$ts$trackId$quality${codecs.replace(",", "")}$transports"
        val sign = hmacSha256Base64NoPad(FILE_INFO_SECRET, dataToSign)

        val encodedSign = URLEncoder.encode(sign, "UTF-8")
        val encodedCodecs = URLEncoder.encode(codecs, "UTF-8")
        val url = "$BASE_URL/get-file-info?ts=$ts&trackId=$trackId&quality=$quality" +
            "&codecs=$encodedCodecs&transports=$transports&sign=$encodedSign"

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", "ru")
            setRequestProperty("X-Yandex-Music-Client", clientHeader)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        val response = readResponse(conn)
        val downloadInfo = JSONObject(response).optJSONObject("result")?.optJSONObject("downloadInfo")
            ?: return null

        val directUrl = downloadInfo.optString("url").takeIf { it.isNotBlank() && it != "null" }
        if (directUrl != null) return directUrl

        val urls = downloadInfo.optJSONArray("urls")
        if (urls != null && urls.length() > 0) {
            val first = urls.optString(0)
            if (first.isNotBlank() && first != "null") return first
        }
        return null
    }

    private fun hmacSha256Base64NoPad(secret: String, data: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        val keySpec = javax.crypto.spec.SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        val raw = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
    }

    suspend fun downloadCoverBytes(url: String?): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank()) return@withContext null
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { it.readBytes() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun parseTrack(obj: JSONObject): YandexTrack? {
        val id = obj.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: return null
        val available = obj.optBoolean("available", true)
        if (!available) return null

        val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null

        val artistsArray = obj.optJSONArray("artists")
        val artist = buildString {
            if (artistsArray != null) {
                for (i in 0 until artistsArray.length()) {
                    val name = artistsArray.optJSONObject(i)?.optString("name").orEmpty()
                    if (name.isNotBlank()) {
                        if (isNotEmpty()) append(", ")
                        append(name)
                    }
                }
            }
        }.ifBlank { "Неизвестный исполнитель" }

        val albumsArray = obj.optJSONArray("albums")
        val firstAlbum = albumsArray?.optJSONObject(0)
        val albumId = firstAlbum?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }

        val coverTemplate = obj.optString("coverUri")
            .takeIf { it.isNotBlank() && it != "null" }
            ?: firstAlbum?.optString("coverUri")?.takeIf { it.isNotBlank() && it != "null" }

        val coverUrl = coverTemplate?.let {
            val resolved = it.replace("%%", "400x400")
            if (resolved.startsWith("http")) resolved else "https://$resolved"
        }

        val durationMs = obj.optLong("durationMs", 0L)

        return YandexTrack(
            id = id,
            albumId = albumId,
            title = title,
            artist = artist,
            coverUrl = coverUrl,
            durationMs = durationMs
        )
    }

    private fun parseDownloadInfo(payload: String): Map<String, String> {
        val trimmed = payload.trim()
        if (trimmed.startsWith("{")) {
            return parseDownloadInfoJson(trimmed)
        }
        return runCatching { parseDownloadInfoXml(trimmed) }
            .getOrElse { xmlError ->
                runCatching { parseDownloadInfoJson(trimmed) }
                    .getOrElse { throw xmlError }
            }
    }

    private fun parseDownloadInfoJson(json: String): Map<String, String> {
        val root = JSONObject(json)
        val obj = root.optJSONObject("result") ?: root
        val values = mutableMapOf<String, String>()
        for (key in listOf("host", "path", "ts", "s")) {
            val value = obj.optString(key)
            if (value.isNotBlank() && value != "null") {
                values[key] = value
            }
        }
        return values
    }

    private fun parseDownloadInfoXml(xml: String): Map<String, String> {
        val values = mutableMapOf<String, String>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var currentTag: String? = null
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> currentTag = parser.name
                XmlPullParser.TEXT -> {
                    val tag = currentTag
                    val text = parser.text?.trim().orEmpty()
                    if (tag != null && text.isNotEmpty()) {
                        values[tag] = text
                    }
                }
                XmlPullParser.END_TAG -> currentTag = null
            }
            eventType = parser.next()
        }
        return values
    }

    private fun get(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", "ru")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        return readResponse(conn)
    }

    private fun getRaw(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/xml, application/json, */*")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
        }
        return readResponse(conn)
    }

    private fun postForm(urlString: String, body: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "OAuth $token")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Language", "ru")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("X-Yandex-Music-Client", CLIENT_HEADER)
            setRequestProperty("X-Yandex-Music-Device", DEVICE_HEADER)
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val json = runCatching { JSONObject(text) }.getOrNull()
                val errDetail = json?.let { body ->
                    body.optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() && it != "null" }
                        ?: body.optString("message").takeIf { it.isNotBlank() && it != "null" }
                        ?: body.optString("error_description").takeIf { it.isNotBlank() && it != "null" }
                        ?: body.optString("error").takeIf { it.isNotBlank() && it != "null" }
                } ?: text.trim().takeIf { it.isNotEmpty() }?.take(200)
                val base = when (code) {
                    401 -> "Токен Яндекс ID недействителен или истёк. Войдите заново. (HTTP 401)"
                    403 -> "Доступ запрещён (возможно, нужна подписка Яндекс Плюс). (HTTP 403)"
                    404 -> "Трек или раздел не найден. (HTTP 404)"
                    else -> "Ошибка Яндекс Музыки (HTTP $code)"
                }
                throw IllegalStateException(
                    if (errDetail.isNullOrBlank()) base else "$base: $errDetail"
                )
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun md5(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val BASE_URL = "https://api.music.yandex.net"
        private const val PROFILE_ERROR = "Не удалось получить профиль Яндекс Музыки"
        private const val CLIENT_HEADER = "YandexMusicAndroid/24023621"
        private const val USER_AGENT =
            "Yandex-Music-Android/24023621 (Samsung SM-S918B; Android 14; ru)"
        private const val DEVICE_HEADER =
            "os=Android; os_version=14; manufacturer=Samsung; model=SM-S918B; clid=0; device_id=unifiedmusic_android; uuid=0123456789abcdef0123456789abcdef"
        private const val FILE_INFO_CLIENT_HEADER = "YandexMusicDesktopAppWindows/5.13.2"
        private const val FILE_INFO_SECRET = "kzqU4XhfCaY6B6JTHODeq5"
        private const val SIGN_SALT = "XGRlBW9FXlekgbPrRHuSiA"
    }
}
