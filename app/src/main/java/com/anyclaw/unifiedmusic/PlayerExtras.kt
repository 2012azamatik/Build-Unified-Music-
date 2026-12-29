package com.anyclaw.unifiedmusic

import android.content.Context
import android.media.audiofx.Equalizer
import androidx.compose.ui.platform.LocalContext
import java.io.File
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object LyricsRepository {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun fetchLyrics(title: String, artist: String, context: Context? = null): String = withContext(Dispatchers.IO) {
        val cacheFile = context?.let { ctx ->
            val dir = File(ctx.filesDir, "lyrics_cache").apply { mkdirs() }
            val safe = "${artist.trim()}_${title.trim()}".lowercase().replace(Regex("[^a-zа-я0-9]+"), "_").take(80)
            File(dir, "$safe.txt")
        }
        if (cacheFile != null && cacheFile.exists() && cacheFile.length() > 0) {
            return@withContext cacheFile.readText(Charsets.UTF_8)
        }
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) return@withContext "Нет названия трека."

        val exactUrl = Uri.Builder().scheme("https").authority("lrclib.net")
            .appendPath("api").appendPath("get")
            .appendQueryParameter("track_name", cleanTitle)
            .appendQueryParameter("artist_name", cleanArtist)
            .build().toString()

        queryUrl(exactUrl)?.let {
            runCatching { extractText(JSONObject(it)) }.getOrNull()
        }?.let { if (it.isNotBlank()) { cacheFile?.writeText(it, Charsets.UTF_8); return@withContext it } }

        val q = if (cleanArtist.isNotEmpty()) "$cleanArtist $cleanTitle" else cleanTitle
        val searchUrl = Uri.Builder().scheme("https").authority("lrclib.net")
            .appendPath("api").appendPath("search")
            .appendQueryParameter("q", q).build().toString()

        val raw = queryUrl(searchUrl) ?: return@withContext "Текст не найден."
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return@withContext "Текст не найден."
        for (i in 0 until arr.length()) {
            val text = arr.optJSONObject(i)?.let { extractText(it) }
            if (!text.isNullOrBlank()) { cacheFile?.writeText(text, Charsets.UTF_8); return@withContext text }
        }
        "Текст песни не найден."
    }

    private fun queryUrl(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "UnifiedMusic/1.0").build()
        client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun extractText(obj: JSONObject): String? {
        val plain = obj.optString("plainLyrics").trim()
        if (plain.isNotEmpty() && plain != "null") return plain
        val synced = obj.optString("syncedLyrics").trim()
        if (synced.isNotEmpty() && synced != "null") {
            return synced.replace(Regex("\\[\\d{2}:\\d{2}\\.\\d{2,3}\\]\\s*"), "")
        }
        return null
    }
}

@Composable
fun PlayerExtrasOverlay(player: Player?) {
    val context = LocalContext.current
    var showLyrics by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var showTimer by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            tick++
        }
    }

    val remainingSec = remember(tick) { PlayerSettings.getSleepRemainingSeconds(context) }
    val sleepTrackMode = remember(tick) { PlayerSettings.getSleepTrackMediaId(context) != null }
    val timerActive = remainingSec > 0 || sleepTrackMode

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xCC211D2D)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = { showLyrics = true }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Lyrics, "Текст", tint = Color(0xFFC29AFF), modifier = Modifier.size(21.dp))
            }
            IconButton(onClick = { showEq = true }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Default.Equalizer, "Эквалайзер", tint = Color(0xFFC29AFF), modifier = Modifier.size(21.dp))
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { showTimer = true }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Bedtime,
                    "Таймер сна",
                    tint = if (timerActive) Color(0xFFFF85AD) else Color(0xFFC29AFF),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        sleepTrackMode -> "До конца трека"
                        remainingSec > 0 -> String.format("%d:%02d", remainingSec / 60, remainingSec % 60)
                        else -> "Таймер"
                    },
                    color = if (timerActive) Color(0xFFFF85AD) else Color(0xFFC29AFF),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    if (showLyrics) {
        val meta = player?.currentMediaItem?.mediaMetadata
        val title = meta?.title?.toString().orEmpty()
        val artist = meta?.artist?.toString().orEmpty()
        var text by remember(title, artist) { mutableStateOf<String?>(null) }
        LaunchedEffect(title, artist) { text = LyricsRepository.fetchLyrics(title, artist, context) }
        AlertDialog(
            onDismissRequest = { showLyrics = false },
            title = { Text(title.ifBlank { "Текст песни" }, maxLines = 2) },
            text = {
                if (text == null) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        Text(text.orEmpty(), fontSize = 15.sp, lineHeight = 23.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLyrics = false }) { Text("Закрыть") } }
        )
    }

    if (showEq) {
        val prefs = remember { context.getSharedPreferences("muzon_eq", android.content.Context.MODE_PRIVATE) }
        val equalizer = remember { runCatching { Equalizer(0, 0) }.getOrNull() }
        DisposableEffect(equalizer) {
            onDispose { runCatching { equalizer?.release() } }
        }
        var eqEnabled by remember { mutableStateOf(prefs.getBoolean("enabled", true)) }
        var selected by remember { mutableIntStateOf(prefs.getInt("preset", 0)) }
        val presets = remember(equalizer) {
            runCatching {
                equalizer?.let { eq -> (0 until eq.numberOfPresets).map { eq.getPresetName(it.toShort()) } }
            }.getOrNull().orEmpty()
        }
        LaunchedEffect(equalizer) {
            runCatching {
                equalizer?.let { eq ->
                    eq.enabled = eqEnabled
                    if (presets.isNotEmpty() && selected in presets.indices) eq.usePreset(selected.toShort())
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showEq = false },
            title = { Text("Эквалайзер") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Включить системный эквалайзер")
                        Switch(checked = eqEnabled, onCheckedChange = { checked ->
                            eqEnabled = checked
                            prefs.edit().putBoolean("enabled", checked).apply()
                            runCatching { equalizer?.enabled = checked }
                        })
                    }
                    if (presets.isEmpty()) {
                        Text("Системный эквалайзер недоступен на этом устройстве.", fontSize = 13.sp, color = Color.Gray)
                    } else {
                        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            presets.forEachIndexed { idx, name ->
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        selected = idx
                                        prefs.edit().putInt("preset", idx).apply()
                                        runCatching {
                                            equalizer?.let { eq ->
                                                eq.enabled = eqEnabled
                                                eq.usePreset(idx.toShort())
                                            }
                                        }
                                    }.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(selected = selected == idx, onClick = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(name)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showEq = false }) { Text("Готово") } }
        )
    }

    if (showTimer) {
        val opts = listOf(0 to "Выключить таймер", 15 to "15 минут", 30 to "30 минут", 45 to "45 минут", 60 to "1 час", 90 to "1,5 часа", 120 to "2 часа")
        AlertDialog(
            onDismissRequest = { showTimer = false },
            title = { Text("Таймер сна") },
            text = {
                Column {
                    Text("Таймер работает в фоновом сервисе — можно закрыть плеер и экран.", fontSize = 12.sp, color = Color.Gray)
                    Spacer(Modifier.height(8.dp))
                    opts.forEach { (m, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                PlayerSettings.setSleepMinutes(context, m)
                                tick++
                                showTimer = false
                            }.padding(vertical = 10.dp)
                        ) { Text(label, fontSize = 15.sp) }
                    }
                    if (player?.currentMediaItem != null) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                PlayerSettings.setSleepAfterCurrentTrack(context, player.currentMediaItem?.mediaId.orEmpty())
                                tick++
                                showTimer = false
                            }.padding(vertical = 10.dp)
                        ) { Text("До конца текущего трека", fontSize = 15.sp, color = Color(0xFFC29AFF)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTimer = false }) { Text("Закрыть") } }
        )
    }
}
