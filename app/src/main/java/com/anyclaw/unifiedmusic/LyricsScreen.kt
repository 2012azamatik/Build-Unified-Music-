package com.anyclaw.unifiedmusic

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class LyricLine(val timeMs: Long?, val text: String)

data class LyricsContent(
    val lines: List<LyricLine>,
    val hasTimestamps: Boolean
)

object SyncedLyricsRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun load(title: String, artist: String, context: Context): LyricsContent =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.trim()
            val cleanArtist = artist.trim()
            if (cleanTitle.isBlank()) return@withContext LyricsContent(emptyList(), false)

            val cacheKey = md5("${cleanArtist.lowercase()}|${cleanTitle.lowercase()}")
            val cacheDir = File(context.filesDir, "lyrics_json_cache").apply { mkdirs() }
            val cacheFile = File(cacheDir, "$cacheKey.json")

            val cachedJson = runCatching {
                if (cacheFile.exists()) parseBestJson(JSONObject(cacheFile.readText(Charsets.UTF_8))) else null
            }.getOrNull()
            if (cachedJson != null && cachedJson.lines.isNotEmpty()) return@withContext cachedJson

            val exactUrl = "https://lrclib.net/api/get?track_name=" +
                java.net.URLEncoder.encode(cleanTitle, "UTF-8") +
                "&artist_name=" + java.net.URLEncoder.encode(cleanArtist, "UTF-8")
            val exactBody = get(exactUrl)
            if (exactBody != null) {
                runCatching {
                    cacheFile.writeText(exactBody, Charsets.UTF_8)
                }
                val parsed = runCatching { parseBestJson(JSONObject(exactBody)) }.getOrNull()
                if (parsed != null && parsed.lines.isNotEmpty()) return@withContext parsed
            }

            val query = if (cleanArtist.isNotBlank()) "$cleanArtist $cleanTitle" else cleanTitle
            val searchUrl = "https://lrclib.net/api/search?q=" + java.net.URLEncoder.encode(query, "UTF-8")
            val searchBody = get(searchUrl) ?: return@withContext LyricsContent(emptyList(), false)
            val arr = runCatching { org.json.JSONArray(searchBody) }.getOrNull()
                ?: return@withContext LyricsContent(emptyList(), false)

            val candidates = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            val chosen = candidates.firstOrNull { it.optString("syncedLyrics").let { s -> s.isNotBlank() && s != "null" } }
                ?: candidates.firstOrNull { it.optString("plainLyrics").let { s -> s.isNotBlank() && s != "null" } }

            if (chosen != null) {
                runCatching { cacheFile.writeText(chosen.toString(), Charsets.UTF_8) }
                return@withContext parseBestJson(chosen)
            }
            LyricsContent(emptyList(), false)
        }

    private fun parseBestJson(obj: JSONObject): LyricsContent {
        val synced = obj.optString("syncedLyrics", "").takeIf { it.isNotBlank() && it != "null" }
        if (synced != null) {
            val parsed = parseLrc(synced)
            if (parsed.isNotEmpty()) return LyricsContent(parsed.sortedBy { it.timeMs }, true)
        }
        val plain = obj.optString("plainLyrics", "").takeIf { it.isNotBlank() && it != "null" } ?: return LyricsContent(emptyList(), false)
        val lines = plain.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { LyricLine(null, it) }
        return LyricsContent(lines, false)
    }

    private fun parseLrc(raw: String): List<LyricLine> {
        val tagRegex = Regex("^\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")
        val result = mutableListOf<LyricLine>()
        raw.lines().forEach { original ->
            var rest = original.trim()
            val times = mutableListOf<Long>()
            while (true) {
                val match = tagRegex.find(rest) ?: break
                val min = match.groupValues[1].toLongOrNull() ?: 0L
                val sec = match.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = match.groupValues.getOrNull(3).orEmpty()
                val fracMs = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> (fracRaw.toLongOrNull() ?: 0L).coerceAtMost(999L)
                }
                times += ((min * 60L + sec) * 1000L + fracMs).coerceAtLeast(0L)
                rest = rest.removePrefix(match.value).trim()
            }
            if (rest.isNotBlank()) times.forEach { t -> result.add(LyricLine(t, rest)) }
        }
        return result
    }

    private fun get(url: String): String? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", "Muzon-Android/1.0").build()
        client.newCall(request).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun md5(value: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    }
}

@Composable
fun LyricsScreen(player: Player?, onClose: () -> Unit) {
    val context = LocalContext.current
    var title by remember { mutableStateOf("") }
    var artist by remember { mutableStateOf("") }
    var trackKey by remember { mutableStateOf("") }
    var positionMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var content by remember { mutableStateOf<LyricsContent?>(null) }
    var follow by remember { mutableStateOf(true) }

    val listState = rememberLazyListState()

    LaunchedEffect(player) {
        while (true) {
            if (player != null) {
                val item = player.currentMediaItem
                val newTitle = item?.mediaMetadata?.title?.toString().orEmpty()
                val newArtist = item?.mediaMetadata?.artist?.toString().orEmpty()
                if (newTitle != title || newArtist != artist) {
                    title = newTitle
                    artist = newArtist
                    trackKey = "${item?.mediaId ?: ""}|$newTitle|$newArtist"
                    follow = true
                }
                positionMs = player.currentPosition.coerceAtLeast(0L)
                isPlaying = player.isPlaying
            }
            delay(250L)
        }
    }

    LaunchedEffect(trackKey) {
        loading = true
        content = null
        if (title.isNotBlank()) {
            content = SyncedLyricsRepository.load(title, artist, context)
        }
        loading = false
    }

    val lyrics = content
    val activeIndex = remember(lyrics, positionMs) {
        if (lyrics?.hasTimestamps == true) {
            lyrics.lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= positionMs }
        } else -1
    }

    LaunchedEffect(activeIndex, follow, lyrics) {
        if (follow && lyrics?.hasTimestamps == true && activeIndex >= 0) {
            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFF3B265E), Color(0xFF1B142A), Color(0xFF0D0B13))))
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Свернуть текст", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(title.ifBlank { "Текст песни" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(artist.ifBlank { "Muzon" }, color = Color(0xFFCFC6DF), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (lyrics?.hasTimestamps == true) {
                        TextButton(onClick = { follow = !follow }) {
                            Text(if (follow) "Авто" else "Вручную", color = if (follow) Color(0xFFC29AFF) else Color(0xFF9E95B5), fontSize = 12.sp)
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(color = Color(0xFFC29AFF))
                            Spacer(Modifier.height(14.dp))
                            Text("Ищем текст песни…", color = Color(0xFFCFC6DF))
                        }
                        lyrics == null || lyrics.lines.isEmpty() -> Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(Icons.Default.Lyrics, contentDescription = null, tint = Color(0xFFC29AFF), modifier = Modifier.size(54.dp))
                            Spacer(Modifier.height(14.dp))
                            Text("Текст для этой песни не найден", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            Spacer(Modifier.height(6.dp))
                            Text("Кэш сохраняет только найденные тексты — попробуем найти снова при следующем открытии", color = Color(0xFFCFC6DF), fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                        else -> LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(if (lyrics.hasTimestamps) 6.dp else 10.dp)
                        ) {
                            itemsIndexed(lyrics.lines) { index, line ->
                                val active = lyrics.hasTimestamps && index == activeIndex
                                val passed = lyrics.hasTimestamps && line.timeMs != null && line.timeMs <= positionMs
                                Text(
                                    text = line.text,
                                    color = when {
                                        active -> Color.White
                                        passed -> Color(0xDDE8E0F5)
                                        else -> Color(0x88CFC6DF)
                                    },
                                    fontSize = when {
                                        active -> 25.sp
                                        lyrics.hasTimestamps -> 20.sp
                                        else -> 22.sp
                                    },
                                    lineHeight = when {
                                        active -> 33.sp
                                        else -> 29.sp
                                    },
                                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (active) Color(0x33C29AFF) else Color.Transparent)
                                        .clickable(enabled = line.timeMs != null) {
                                            line.timeMs?.let { time ->
                                                player?.seekTo(time)
                                                positionMs = time
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = if (active) 12.dp else 8.dp)
                                )
                            }
                            item {
                                Spacer(Modifier.height(60.dp))
                                Text(
                                    text = if (lyrics.hasTimestamps) "Нажми на строку, чтобы перейти к этому месту" else "Синхронные таймкоды для этой песни не найдены — прокручивай текст вручную",
                                    color = Color(0x88CFC6DF),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { player?.let { if (it.hasPreviousMediaItem()) it.seekToPrevious() else it.seekTo(0L) } }, enabled = player != null) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Предыдущий", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Spacer(Modifier.width(22.dp))
                    Surface(
                        modifier = Modifier.size(64.dp),
                        shape = CircleShape,
                        color = Color(0xFFC29AFF)
                    ) {
                        IconButton(
                            onClick = {
                                val p = player ?: return@IconButton
                                if (p.isPlaying || p.playWhenReady) p.pause() else p.play()
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (isPlaying) "Пауза" else "Играть", tint = Color(0xFF1E1230), modifier = Modifier.size(36.dp))
                        }
                    }
                    Spacer(Modifier.width(22.dp))
                    IconButton(onClick = { player?.seekToNextMediaItem() }, enabled = player?.hasNextMediaItem() == true) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Следующий", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                }
            }
        }
    }
}
