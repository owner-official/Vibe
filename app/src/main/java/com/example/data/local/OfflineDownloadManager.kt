package com.example.data.local

import android.content.Context
import android.util.Log
import com.example.data.remote.NetworkModule
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

private const val DL_TAG = "OfflineDownloadMgr"

/**
 * Google Play Policy compliant offline audio download manager.
 * Saves downloaded songs and covers exclusively inside app-private storage (`filesDir`),
 * requiring ZERO storage permissions and enabling instant Airplane Mode offline playback.
 */
class OfflineDownloadManager(
    private val context: Context,
    private val dao: SonoraDao
) {
    private val audioDir: File
        get() = File(context.filesDir, "offline_audio").apply { if (!exists()) mkdirs() }

    private val artDir: File
        get() = File(context.filesDir, "offline_covers").apply { if (!exists()) mkdirs() }

    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()

    private fun safeFileName(trackId: String): String {
        val cleaned = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return if (cleaned.isBlank()) "track_${trackId.hashCode()}" else cleaned.take(64)
    }

    suspend fun downloadTrack(
        track: Track,
        resolvedStream: ResolvedAudioStream
    ): Result<DownloadedTrackEntity> = withContext(Dispatchers.IO) {
        if (_downloadProgress.value.containsKey(track.id)) {
            return@withContext Result.failure(IllegalStateException("Already downloading"))
        }
        _downloadProgress.update { it + (track.id to 0.02f) }

        val safeName = safeFileName(track.id)
        val ext = when {
            resolvedStream.audioCodecLabel.contains("MP3", ignoreCase = true) -> "mp3"
            resolvedStream.audioCodecLabel.contains("OPUS", ignoreCase = true) -> "webm"
            else -> "m4a"
        }
        val partFile = File(audioDir, "$safeName.$ext.part")
        val finalFile = File(audioDir, "$safeName.$ext")

        try {
            if (resolvedStream.audioCodecLabel.contains("HLS", ignoreCase = true) ||
                resolvedStream.url.contains(".m3u8", ignoreCase = true) ||
                resolvedStream.url.contains("/manifest/hls_playlist", ignoreCase = true)
            ) {
                throw IllegalStateException("HLS playlists cannot be saved as single audio files")
            }

            fun baseRequestBuilder(): Request.Builder {
                val rb = Request.Builder().url(resolvedStream.url)
                resolvedStream.requestHeaders.forEach { (k, v) ->
                    if (v.isNotBlank() && !k.equals("Range", ignoreCase = true)) rb.header(k, v)
                }
                if (resolvedStream.requestHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    rb.header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    )
                }
                return rb
            }

            val isGoogleVideo = resolvedStream.url.contains("googlevideo.com", ignoreCase = true)
            if (isGoogleVideo) {
                val chunkBytes = 512L * 1024L
                var offset = 0L
                var totalBytes = -1L
                var lastEmitted = 0.02f
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (totalBytes < 0L || offset < totalBytes) {
                        val rangeEnd = if (totalBytes > 0L) {
                            minOf(offset + chunkBytes - 1L, totalBytes - 1L)
                        } else {
                            offset + chunkBytes - 1L
                        }
                        val chunkReq = baseRequestBuilder()
                            .header("Range", "bytes=$offset-$rangeEnd")
                            .build()
                        var chunkCopied = 0L
                        NetworkModule.rawHttpClient.newCall(chunkReq).execute().use { response ->
                            if (!response.isSuccessful && response.code != 206) {
                                throw IllegalStateException("Download failed (HTTP ${response.code})")
                            }
                            if (totalBytes < 0L) {
                                val cr = response.header("Content-Range").orEmpty()
                                val slashIdx = cr.lastIndexOf('/')
                                val parsedTotal = if (slashIdx >= 0) cr.substring(slashIdx + 1).trim().toLongOrNull() else null
                                if (parsedTotal != null && parsedTotal > 0L) {
                                    totalBytes = parsedTotal
                                } else if (response.code == 200) {
                                    totalBytes = response.body?.contentLength() ?: -1L
                                }
                            }
                            val body = response.body ?: throw IllegalStateException("Empty audio stream")
                            body.byteStream().use { input ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    output.write(buffer, 0, read)
                                    chunkCopied += read
                                    offset += read
                                    val fraction = if (totalBytes > 0L) {
                                        (offset.toFloat() / totalBytes.toFloat()).coerceIn(0.03f, 0.96f)
                                    } else {
                                        (0.15f + (offset.toFloat() / (6f * 1024f * 1024f)).coerceAtMost(0.80f))
                                    }
                                    if (fraction - lastEmitted >= 0.04f) {
                                        lastEmitted = fraction
                                        _downloadProgress.update { it + (track.id to fraction) }
                                    }
                                }
                            }
                            if (response.code == 200) {
                                totalBytes = offset
                            }
                        }
                        if (chunkCopied <= 0L) break
                    }
                    output.flush()
                }
            } else {
                NetworkModule.rawHttpClient.newCall(baseRequestBuilder().build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${response.code})")
                    }
                    val body = response.body ?: throw IllegalStateException("Empty audio stream")
                    val totalBytes = body.contentLength()

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var copied = 0L
                            var lastEmitted = 0.02f
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                copied += read
                                val fraction = if (totalBytes > 0L) {
                                    (copied.toFloat() / totalBytes.toFloat()).coerceIn(0.03f, 0.96f)
                                } else {
                                    (0.15f + (copied.toFloat() / (6f * 1024f * 1024f)).coerceAtMost(0.80f))
                                }
                                if (fraction - lastEmitted >= 0.04f) {
                                    lastEmitted = fraction
                                    _downloadProgress.update { it + (track.id to fraction) }
                                }
                            }
                            output.flush()
                        }
                    }
                }
            }

            if (!partFile.exists() || partFile.length() < 16 * 1024L) {
                partFile.delete()
                throw IllegalStateException("Downloaded audio file was incomplete")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            // Cache cover art locally so offline songs show crisp artwork even in Airplane Mode
            val localArtPath = downloadCoverArtQuietly(track.artworkUrl, safeName)

            val entity = DownloadedTrackEntity(
                trackId = track.id,
                title = track.title,
                artistId = track.artistId,
                artistName = track.artistName,
                artistHandle = track.artistHandle,
                artworkUrl = track.artworkUrl,
                localArtworkPath = localArtPath,
                localAudioPath = finalFile.absolutePath,
                fileSizeBytes = finalFile.length(),
                durationSeconds = track.durationSeconds,
                genre = track.genre,
                playCount = track.playCount,
                source = track.source.name
            )
            dao.insertDownloadedTrack(entity)
            _downloadProgress.update { it - track.id }
            Result.success(entity)
        } catch (e: Exception) {
            Log.w(DL_TAG, "Download error for ${track.title}: ${e.message}")
            runCatching { partFile.delete() }
            _downloadProgress.update { it - track.id }
            Result.failure(e)
        }
    }

    private fun downloadCoverArtQuietly(artworkUrl: String?, safeName: String): String? {
        val url = artworkUrl?.takeIf { it.startsWith("http") } ?: return null
        return runCatching {
            val outFile = File(artDir, "$safeName.jpg")
            val req = Request.Builder().url(url).build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body?.bytes() ?: return@runCatching null
                if (bytes.size < 512) return@runCatching null
                outFile.writeBytes(bytes)
                outFile.absolutePath
            }
        }.getOrNull()
    }

    suspend fun deleteDownload(trackId: String) = withContext(Dispatchers.IO) {
        val existing = dao.getDownloadedTrackById(trackId)
        if (existing != null) {
            runCatching { File(existing.localAudioPath).delete() }
            existing.localArtworkPath?.let { path -> runCatching { File(path).delete() } }
        }
        dao.deleteDownloadedTrack(trackId)
    }

    suspend fun getVerifiedLocalFile(trackId: String): File? = withContext(Dispatchers.IO) {
        val existing = dao.getDownloadedTrackById(trackId) ?: return@withContext null
        val file = File(existing.localAudioPath)
        if (file.exists() && file.length() > 16 * 1024L) {
            file
        } else {
            dao.deleteDownloadedTrack(trackId)
            null
        }
    }
}
