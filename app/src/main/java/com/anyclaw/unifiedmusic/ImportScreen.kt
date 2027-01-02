package com.anyclaw.unifiedmusic

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.anyclaw.unifiedmusic.data.import.ImportedTrack
import com.anyclaw.unifiedmusic.data.import.LocalMusicImporter
import com.anyclaw.unifiedmusic.data.import.PlaylistFileParser
import com.anyclaw.unifiedmusic.data.player.SavedTrack
import com.anyclaw.unifiedmusic.data.player.SavedTrackStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tracks by remember { mutableStateOf<List<ImportedTrack>>(emptyList()) }
    var status by remember { mutableStateOf("Выберите файлы или плейлист для импорта") }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveResult by remember { mutableStateOf("") }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            val (imported, errors) = withContext(Dispatchers.IO) { LocalMusicImporter.importUris(context, uris) }
            tracks = imported
            status = "Импортировано: ${imported.size}, ошибок: ${errors.size}"
            loading = false
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            loading = true
            val imported = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val name = uri.lastPathSegment ?: "playlist"
                    when {
                        name.endsWith(".m3u", true) || name.endsWith(".m3u8", true) ->
                            PlaylistFileParser.parseM3u(stream, name.substringBeforeLast('.'))
                        name.endsWith(".csv", true) -> PlaylistFileParser.parseCsv(stream, name.substringBeforeLast('.'))
                        name.endsWith(".json", true) -> PlaylistFileParser.parseJson(stream, name.substringBeforeLast('.'))
                        else -> null
                    }
                }
            }
            if (imported != null) {
                tracks = imported.tracks
                status = "Плейлист «${imported.name}»: ${imported.tracks.size} треков"
            } else {
                status = "Не удалось распознать файл"
            }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Импорт музыки", style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onBack) { Text("Назад") }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                Text("Аудиофайлы")
            }
            Button(onClick = { filePicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                Text("Плейлист (M3U/CSV/JSON)")
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(status)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (tracks.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    scope.launch {
                        saving = true
                        val result = withContext(Dispatchers.IO) {
                            val store = SavedTrackStore(context)
                            val existing = store.getAll().map { it.key }.toSet() +
                                store.getAll().map { it.mediaId }.toSet()
                            var added = 0
                            var skipped = 0
                            val errors = mutableListOf<String>()
                            for (t in tracks) {
                                val uri = t.sourceUri
                                if (uri.isNullOrBlank()) { skipped++; errors += "${t.title}: нет URI"; continue }
                                if (existing.contains(uri)) { skipped++; continue }
                                val saved = SavedTrack(
                                    key = uri,
                                    mediaId = uri,
                                    title = t.title,
                                    artist = t.artist,
                                    uri = uri,
                                    artworkUrl = t.artworkUri,
                                    durationMs = t.durationMs ?: 0L
                                )
                                val ok = store.toggleTrack(saved)
                                if (ok) added++ else skipped++
                            }
                            "Сохранено: $added, пропущено: $skipped" +
                                (if (errors.isNotEmpty()) "\nОшибки: ${errors.joinToString("; ")}" else "")
                        }
                        saveResult = result
                        saving = false
                    }
                },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (saving) "Сохранение…" else "Сохранить в библиотеку")
            }
        }
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (saveResult.isNotBlank()) Text(saveResult)
        Spacer(Modifier.height(8.dp))
        LazyColumn {
            items(tracks) { t ->
                ListItem(
                    headlineContent = { Text(t.title) },
                    supportingContent = { Text("${t.artist}${t.album?.let { " • $it" } ?: ""}") }
                )
            }
        }
    }
}
