package com.example.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import kotlin.math.min

/**
 * Transparent 512 KB byte-range chunking DataSource for `googlevideo.com` progressive streams.
 *
 * YouTube's `googlevideo.com/videoplayback` servers frequently throttle or cut off single
 * open-ended HTTP GET connections around ~1:00–1:31. Fetching the audio in 512 KB ranged chunks
 * (while reporting the true total `Content-Range` size to ExoPlayer) eliminates the 1:31 cutoff
 * and keeps seeking instantaneous.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: DataSource
) : DataSource {

    private var chunkedActive = false
    private var rootSpec: DataSpec? = null
    private var nextOffset = 0L
    private var remainingBytes = C.LENGTH_UNSET.toLong()
    private var currentChunkPlanned = 0L
    private var currentChunkRead = 0L
    private var currentUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val isGoogleVideoProgressive = url.contains("googlevideo.com", ignoreCase = true) &&
            !url.contains(".m3u8", ignoreCase = true)

        if (!isGoogleVideoProgressive || (dataSpec.length != C.LENGTH_UNSET.toLong() && dataSpec.length <= CHUNK_SIZE_BYTES)) {
            chunkedActive = false
            currentUri = dataSpec.uri
            return upstream.open(dataSpec)
        }

        chunkedActive = true
        rootSpec = dataSpec
        nextOffset = dataSpec.position
        remainingBytes = dataSpec.length
        currentUri = dataSpec.uri

        val openedLen = openNextChunk(isInitialChunk = true)
        if (openedLen == C.RESULT_END_OF_INPUT.toLong()) {
            return 0L
        }

        return if (remainingBytes != C.LENGTH_UNSET.toLong()) {
            remainingBytes
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    @Throws(IOException::class)
    private fun openNextChunk(isInitialChunk: Boolean): Long {
        val base = rootSpec ?: return C.RESULT_END_OF_INPUT.toLong()
        if (remainingBytes == 0L) return C.RESULT_END_OF_INPUT.toLong()

        val chunkLen = if (remainingBytes != C.LENGTH_UNSET.toLong()) {
            min(CHUNK_SIZE_BYTES, remainingBytes)
        } else {
            CHUNK_SIZE_BYTES
        }
        if (chunkLen <= 0L) return C.RESULT_END_OF_INPUT.toLong()

        val chunkSpec = base.buildUpon()
            .setPosition(nextOffset)
            .setLength(chunkLen)
            .build()

        currentChunkPlanned = chunkLen
        currentChunkRead = 0L

        val len = try {
            upstream.open(chunkSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (!isInitialChunk && e.responseCode == 416) {
                return C.RESULT_END_OF_INPUT.toLong()
            }
            throw e
        }

        currentUri = upstream.uri ?: base.uri

        if (isInitialChunk && remainingBytes == C.LENGTH_UNSET.toLong()) {
            val totalSize = parseTotalSizeFromContentRange(upstream.responseHeaders)
            if (totalSize > 0L) {
                remainingBytes = (totalSize - base.position).coerceAtLeast(0L)
            }
        }
        return len
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!chunkedActive) {
            return upstream.read(buffer, offset, length)
        }
        if (remainingBytes == 0L) {
            return C.RESULT_END_OF_INPUT
        }

        var readCount = upstream.read(buffer, offset, length)
        if (readCount == C.RESULT_END_OF_INPUT) {
            closeUpstreamQuietly()
            // If server returned fewer bytes than the chunk we requested, we reached true EOF
            if (currentChunkRead < currentChunkPlanned && remainingBytes == C.LENGTH_UNSET.toLong()) {
                return C.RESULT_END_OF_INPUT
            }
            if (remainingBytes == 0L) {
                return C.RESULT_END_OF_INPUT
            }
            val nextOpened = openNextChunk(isInitialChunk = false)
            if (nextOpened == C.RESULT_END_OF_INPUT.toLong()) {
                return C.RESULT_END_OF_INPUT
            }
            readCount = upstream.read(buffer, offset, length)
        }

        if (readCount > 0) {
            nextOffset += readCount
            currentChunkRead += readCount
            if (remainingBytes != C.LENGTH_UNSET.toLong()) {
                remainingBytes = (remainingBytes - readCount).coerceAtLeast(0L)
            }
        }
        return readCount
    }

    override fun getUri(): Uri? = upstream.uri ?: currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        chunkedActive = false
        rootSpec = null
        remainingBytes = C.LENGTH_UNSET.toLong()
        currentChunkPlanned = 0L
        currentChunkRead = 0L
        currentUri = null
        upstream.close()
    }

    private fun closeUpstreamQuietly() {
        runCatching { upstream.close() }
    }

    private fun parseTotalSizeFromContentRange(headers: Map<String, List<String>>): Long {
        val rangeHeader = headers.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            .orEmpty()
        val total = rangeHeader.substringAfter("/", "").trim().toLongOrNull()
        if (total != null && total > 0L) return total
        return -1L
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return YouTubeChunkedDataSource(upstreamFactory.createDataSource())
        }
    }

    companion object {
        private const val CHUNK_SIZE_BYTES = 512L * 1024L
    }
}
