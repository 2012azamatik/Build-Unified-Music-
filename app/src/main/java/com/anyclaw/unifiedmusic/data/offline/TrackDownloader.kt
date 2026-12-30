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
        val publicMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        val target = File(publicMusic, "UnifiedMusic")
        return if (target.exists() || target.mkdirs()) target
        else File(context.filesDir, "UnifiedMusic").apply { mkdirs() }
    }

    private fun metaDir(context: Context): File =
        File(context.filesDir, "offline_meta").apply { mkdirs() }

    private fun safeName(track: YandexTrack): String {
        val artistTitle = "${track.artist}_${track.title}"
            .replace(Regex("[^a-zA-Zа-яА-Я0-9._-]+"), "_")
            .take(80)
        return "${artistTitle}_${track.id}"
    }

    private fun findMetaFile(context: Context, trackId: String): File? {
        val files = metaDir(context).listFiles { f -> f.extension == "json" } ?: return null
        for (file in files) {
            val id = runCatching { JSONObject(file.readText()).optString("id") }.getOrNull()
            if (id == trackId) return file
        }
        return metaDir(context).listFiles()?.firstOrNull { it.name.endsWith("_${trackId}.json") }
    }

    fun isDownloaded(context: Context, trackId: String): Boolean =
        findMetaFile(context, trackId) != null

    fun findAudioFile(context: Context, trackId: String): File? {
        val metaFile = findMetaFile(context, trackId) ?: return null
        val path = runCatching { JSONObject(metaFile.readText()).optString("audioPath") }.getOrNull() ?: return null
        return File(path).takeIf { it.exists() && it.length() > 0 }
    }

    suspend fun downloadTrack(
        context: Context,
        track: YandexTrack,
        streamUrl: String,
        coverBytes: ByteArray?
    ): DownloadedTrack = withContext(Dispatchers.IO) {
        val base = safeName(track)
        val audioFile = File(musicDir(context), "$base.m4a")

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
        findMetaFile(context, track.id)?.delete()
        metaDir(context).listFiles()?.filter { it.name.endsWith("_${track.id}.json") }?.forEach { it.delete() }
    }
}
