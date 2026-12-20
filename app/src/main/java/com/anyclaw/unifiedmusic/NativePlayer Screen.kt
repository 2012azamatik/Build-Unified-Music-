package com.anyclaw.unifiedmusic

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

@Composable
fun NativePlayerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var title by remember { mutableStateOf("Трек не выбран") }
    var url by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }

    fun load(uri: Uri, name: String) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
        title = name
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Разового разрешения достаточно для текущего запуска.
            }
            load(uri, uri.lastPathSegment ?: "Выбранный трек")
        }
    }

    DisposableEffect(player) { onDispose { player.release() } }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            playing = player.isPlaying
            delay(400)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF111219))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onBack) { Text("Назад") }
        Spacer(Modifier.height(22.dp))
        Text("Мой плеер", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("Нативное воспроизведение аудио", color = Color(0xFFAAA6B7), fontSize = 15.sp)
        Spacer(Modifier.height(22.dp))
        Surface(Modifier.fillMaxWidth().height(250.dp), RoundedCornerShape(28.dp), Color.Transparent) {
            Column(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(Color(0xFF6A4BA8), Color(0xFFB994FF), Color(0xFF4F8FA3))),
                ).padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(72.dp))
                Spacer(Modifier.height(12.dp))
                Text("Unified Music", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("MP3-плеер внутри приложения", color = Color(0xFFEDE5FF), fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Text("${time(position)} / ${time(duration)}", color = Color(0xFFAAA6B7), fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { player.seekTo((player.currentPosition - 10000L).coerceAtLeast(0L)) },
                enabled = title != "Трек не выбран",
            ) { Text("−10с") }
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = { if (player.isPlaying) player.pause() else player.play() },
                enabled = title != "Трек не выбран",
                shape = RoundedCornerShape(22.dp),
            ) {
                Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(if (playing) "Пауза" else "Пуск")
            }
            Spacer(Modifier.width(10.dp))
            OutlinedButton(
                onClick = { player.seekTo((player.currentPosition + 10000L).coerceAtMost(duration)) },
                enabled = title != "Трек не выбран" && duration > 0L,
            ) { Text("+10с") }
        }
        Spacer(Modifier.height(18.dp))
        OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.FolderOpen, null)
            Spacer(Modifier.width(8.dp))
            Text("Выбрать аудиофайл")
        }
        Spacer(Modifier.height(14.dp))
        Text("Или вставь прямую MP3-ссылку", color = Color(0xFFAAA6B7), fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("https://example.com/song.mp3") },
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { load(Uri.parse(url.trim()), "Аудио по ссылке") },
            enabled = url.trim().startsWith("http://") || url.trim().startsWith("https://"),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Воспроизвести ссылку") }
        Spacer(Modifier.height(24.dp))
    }
}

private fun time(milliseconds: Long): String {
    val seconds = (milliseconds / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}
