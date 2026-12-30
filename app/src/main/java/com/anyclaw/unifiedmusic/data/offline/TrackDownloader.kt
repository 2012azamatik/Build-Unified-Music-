package com.anyclaw.unifiedmusic.data.offline

import android.content.Context
import android.os.Environment
import com.anyclaw.unifiedmusic.LyricsRepository
import com.anyclaw.unifiedmusic.data.yandex.YandexTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class DownloadedTrack(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val audioPath: String,
    val coverPath: String?,
    val sizeBytes: Long
)

object TrackDownloader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun musicDir(context: Context): File {
        // Scoped storage (Android 10+): прямая запись в публичный каталог Music
        // через File API запрещена. Используем app-specific external dir, который
        // не требует разрешений и корректно очищается при удалении приложения.
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: context.filesDir
        return File(base, "UnifiedMusic").apply { mkdirs() }
    }

    private fun metaDir(context: Context): File =
        File(context.filesDir, "offline_meta").apply { mkdirs() }

    private fun safeName(track: YandexTrack): String =
        "${track.artist}_${track.title}_${track.id}"
            .replace(Regex("[^a-zA-Zа-яА-Я0-9._-]+"), "_")
            .take(80)

    fun isDownloaded(context: Context, trackId: String): Boolean =
        metaDir(context).listFiles()?.any { it.name.endsWith("_${trackId}.json") } == true

    fun findAudioFile(context: Context, trackId: String): File? {
        val metaFile = metaDir(context).listFiles()?.firstOrNull { it.name.endsWith("_${trackId}.json") } ?: return null
        val path = runCatching { JSONObject(metaFile.readText()).optString("audioPath") }.getOrNull() ?: return null
        return File(path).takeIf { it.exists() && it.length() > 0 }
    }

    suspend fun downloadTrack(
        context: Context,
        track: YandexTrack,
        streamUrl: String,
        coverBytes: ByteArray?,
        mimeType: String? = null
    ): DownloadedTrack = withContext(Dispatchers.IO) {
        val base = safeName(track)
        val extension = mimeType?.let {
            when {
                it.contains("webm", ignoreCase = true) -> "webm"
                it.contains("opus", ignoreCase = true) -> "opus"
                it.contains("mp4a", ignoreCase = true) ||
                it.contains("m4a", ignoreCase = true) ||
                it.contains("audio/mp4", ignoreCase = true) -> "m4a"
                else -> "m4a"
            }
        } ?: "m4a"
        val audioFile = File(musicDir(context), "$base.$extension")

        val req = Request.Builder()
            .url(streamUrl)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .header("Origin", "https://youtube.com")
            .header("Referer", "https://youtube.com")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Ошибка загрузки: HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("Пустой ответ сервера")
            body.byteStream().use { input ->
                audioFile.outputStream().use { output -> input.copyTo(output) }
            }
        }

        val coverFile = if (coverBytes != null && coverBytes.isNotEmpty()) {
            File(metaDir(context), "$base.jpg").apply { writeBytes(coverBytes) }
        } else null

        runCatching { LyricsRepository.fetchLyrics(track.title, track.artist, context) }

        val json = JSONObject().apply {
            put("id", track.id)
            put("title", track.title)
            put("artist", track.artist)
            put("durationMs", track.durationMs)
            put("audioPath", audioFile.absolutePath)
            put("coverPath", coverFile?.absolutePath ?: "")
        }
        File(metaDir(context), "$base.json").writeText(json.toString())

        DownloadedTrack(
            id = track.id,
            title = track.title,
            artist = track.artist,
            durationMs = track.durationMs,
            audioPath = audioFile.absolutePath,
            coverPath = coverFile?.absolutePath,
            sizeBytes = audioFile.length()
        )
    }

    fun getDownloadedTracks(context: Context): List<DownloadedTrack> {
        val files = metaDir(context).listFiles { f -> f.extension == "json" } ?: return emptyList()
        return files.sortedByDescending { it.lastModified() }.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText())
                val audio = File(obj.getString("audioPath"))
                if (!audio.exists()) return@mapNotNull null
                val coverPath = obj.optString("coverPath").takeIf { it.isNotBlank() && File(it).exists() }
                DownloadedTrack(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    artist = obj.getString("artist"),
                    durationMs = obj.optLong("durationMs", 0L),
                    audioPath = audio.absolutePath,
                    coverPath = coverPath,
                    sizeBytes = audio.length()
                )
            }.getOrNull()
        }
    }

    fun deleteTrack(context: Context, track: DownloadedTrack) {
        runCatching { File(track.audioPath).delete() }
        track.coverPath?.let { runCatching { File(it).delete() } }
        metaDir(context).listFiles()?.filter { it.name.endsWith("_${track.id}.json") }?.forEach { it.delete() }
    }
}
