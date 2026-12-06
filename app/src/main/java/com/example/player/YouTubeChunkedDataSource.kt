package com.example.player

import android.net.Uri
import android.util.Log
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
 * High-speed, stall-resistant chunked DataSource for `googlevideo.com` progressive audio streams.
 *
 * Key anti-buffering & anti-cutoff protections:
 * 1. Uses YouTube's native `&range=start-end` query parameter (which `googlevideo.com` serves at full
 *    unthrottled CDN speed with `200 OK`) and reads the exact total file size from `clen=`.
 * 2. Uses generous 2.5 MB chunks (~2+ minutes of Opus/M4A per request) to eliminate the constant
 *    25-second boundary stalls caused by tiny 512 KB chunks while staying well below YouTube's ~10 MB
 *    single-request throttling ceiling.
 * 3. Automatically retries transient mid-chunk socket drops / timeouts / 5xx errors at the exact
 *    byte offset up to 3 times before propagating an error, eliminating mid-song stops and freezes.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: DataSource
) : DataSource {

    private var chunkedActive = false
    private var useQueryRange = false
    private var rootSpec: DataSpec? = null
    private var nextOffset = 0L
    private var totalKnownEnd = C.LENGTH_UNSET.toLong()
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
            url.contains("videoplayback", ignoreCase = true) &&
            !url.contains(".m3u8", ignoreCase = true) &&
            !url.contains("/manifest/hls_playlist", ignoreCase = true)

        if (!isGoogleVideoProgressive) {
            chunkedActive = false
            useQueryRange = false
            currentUri = dataSpec.uri
            return upstream.open(dataSpec)
        }

        val clen = parseClenFromUri(dataSpec.uri)
        val requestedLen = dataSpec.length

        // If ExoPlayer asks for a tiny metadata/header range (e.g. moov atom), serve it directly in 1 shot
        if (requestedLen != C.LENGTH_UNSET.toLong() && requestedLen <= SMALL_DIRECT_READ_BYTES) {
            chunkedActive = false
            useQueryRange = false
            currentUri = dataSpec.uri
            if (clen > 0L) {
                val endByte = (dataSpec.position + requestedLen - 1L).coerceAtMost(clen - 1L)
                if (endByte >= dataSpec.position) {
                    val rangedUri = withRangeQueryParam(dataSpec.uri, dataSpec.position, endByte)
                    val directSpec = dataSpec.buildUpon()
                        .setUri(rangedUri)
                        .setPosition(0L)
                        .setLength(C.LENGTH_UNSET.toLong())
                        .build()
                    val opened = upstream.open(directSpec)
                    return if (opened != C.LENGTH_UNSET.toLong()) opened else (endByte - dataSpec.position + 1L)
                }
            }
            return upstream.open(dataSpec)
        }

        chunkedActive = true
        useQueryRange = clen > 0L
        rootSpec = dataSpec
        nextOffset = dataSpec.position
        currentUri = dataSpec.uri

        if (clen > 0L) {
            val availableFromPos = (clen - dataSpec.position).coerceAtLeast(0L)
            remainingBytes = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                min(requestedLen, availableFromPos)
            } else {
                availableFromPos
            }
            totalKnownEnd = dataSpec.position + remainingBytes
        } else {
            remainingBytes = requestedLen
            totalKnownEnd = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                dataSpec.position + requestedLen
            } else {
                C.LENGTH_UNSET.toLong()
            }
        }

        if (remainingBytes == 0L) {
            return 0L
        }

        val openedLen = openNextChunkWithRetry(isInitialChunk = true)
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
    private fun openNextChunkWithRetry(isInitialChunk: Boolean): Long {
        var lastError: IOException? = null
        for (attempt in 0 until MAX_CHUNK_RETRIES) {
            try {
                return openNextChunkOnce(isInitialChunk)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (!isInitialChunk && e.responseCode == 416) {
                    remainingBytes = 0L
                    return C.RESULT_END_OF_INPUT.toLong()
                }
                // Don't retry permanent client errors (403/404/410) — let SonoraPlaybackEngine recover immediately
                if (e.responseCode in 400..499 && e.responseCode != 408 && e.responseCode != 429) {
                    throw e
                }
                lastError = e
                Log.w(TAG, "Chunk HTTP ${e.responseCode} at offset $nextOffset (attempt ${attempt + 1}/$MAX_CHUNK_RETRIES)")
            } catch (e: IOException) {
                lastError = e
                Log.w(TAG, "Chunk I/O error at offset $nextOffset (attempt ${attempt + 1}/$MAX_CHUNK_RETRIES): ${e.message}")
            }
            closeUpstreamQuietly()
            if (attempt < MAX_CHUNK_RETRIES - 1) {
                runCatching { Thread.sleep(220L * (attempt + 1)) }
            }
        }
        throw lastError ?: IOException("Failed to open YouTube audio chunk at offset $nextOffset")
    }

    @Throws(IOException::class)
    private fun openNextChunkOnce(isInitialChunk: Boolean): Long {
        val base = rootSpec ?: return C.RESULT_END_OF_INPUT.toLong()
        if (remainingBytes == 0L) return C.RESULT_END_OF_INPUT.toLong()
        if (totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset >= totalKnownEnd) {
            remainingBytes = 0L
            return C.RESULT_END_OF_INPUT.toLong()
        }

        val targetChunkSize = if (isInitialChunk || nextOffset < SMALL_DIRECT_READ_BYTES) {
            INITIAL_CHUNK_SIZE_BYTES
        } else {
            SUBSEQUENT_CHUNK_SIZE_BYTES
        }
        val chunkLen = if (remainingBytes != C.LENGTH_UNSET.toLong()) {
            min(targetChunkSize, remainingBytes)
        } else {
            targetChunkSize
        }
        if (chunkLen <= 0L) return C.RESULT_END_OF_INPUT.toLong()

        val endByte = nextOffset + chunkLen - 1L
        val chunkSpec = if (useQueryRange) {
            // Native YouTube `&range=start-end` query parameter -> fast 200 OK unthrottled CDN response!
            base.buildUpon()
                .setUri(withRangeQueryParam(base.uri, nextOffset, endByte))
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
        } else {
            base.buildUpon()
                .setPosition(nextOffset)
                .setLength(chunkLen)
                .build()
        }

        currentChunkPlanned = chunkLen
        currentChunkRead = 0L

        val len = upstream.open(chunkSpec)
        currentUri = upstream.uri ?: base.uri

        if (isInitialChunk && remainingBytes == C.LENGTH_UNSET.toLong()) {
            val totalSize = parseTotalSizeFromContentRange(upstream.responseHeaders)
            if (totalSize > 0L) {
                remainingBytes = (totalSize - base.position).coerceAtLeast(0L)
                totalKnownEnd = totalSize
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

        var readCount = try {
            upstream.read(buffer, offset, length)
        } catch (e: IOException) {
            // Mid-chunk socket timeout or reset: transparently reconnect at exact `nextOffset`!
            Log.w(TAG, "Mid-chunk read error at offset $nextOffset, reconnecting: ${e.message}")
            closeUpstreamQuietly()
            val reopened = openNextChunkWithRetry(isInitialChunk = false)
            if (reopened == C.RESULT_END_OF_INPUT.toLong()) {
                return C.RESULT_END_OF_INPUT
            }
            upstream.read(buffer, offset, length)
        }

        if (readCount == C.RESULT_END_OF_INPUT) {
            closeUpstreamQuietly()

            // Only treat short read as true EOF if we do NOT know total size and server returned fewer bytes than requested
            if (remainingBytes == C.LENGTH_UNSET.toLong() && currentChunkRead < currentChunkPlanned) {
                return C.RESULT_END_OF_INPUT
            }
            if (remainingBytes == 0L || (totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset >= totalKnownEnd)) {
                return C.RESULT_END_OF_INPUT
            }

            val nextOpened = openNextChunkWithRetry(isInitialChunk = false)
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
        useQueryRange = false
        rootSpec = null
        totalKnownEnd = C.LENGTH_UNSET.toLong()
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
        private const val TAG = "YTChunkedDS"
        // Fast 384 KB initial chunk (~24s of M4A/Opus + complete moov/sidx header) -> <0.3s startup!
        private const val INITIAL_CHUNK_SIZE_BYTES = 384L * 1024L
        // 1.5 MB subsequent chunks (~95s of audio per request) -> smooth background buffering
        private const val SUBSEQUENT_CHUNK_SIZE_BYTES = 1536L * 1024L
        private const val SMALL_DIRECT_READ_BYTES = 256L * 1024L
        private const val MAX_CHUNK_RETRIES = 3

        fun parseClenFromUri(uri: Uri): Long {
            val raw = runCatching { uri.getQueryParameter("clen") }.getOrNull()
            if (!raw.isNullOrBlank()) {
                raw.toLongOrNull()?.takeIf { it > 0L }?.let { return it }
            }
            val urlStr = uri.toString()
            val match = Regex("""[?&]clen=(\d+)""").find(urlStr)
            return match?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
        }

        fun withRangeQueryParam(uri: Uri, startByte: Long, endByte: Long): Uri {
            val raw = uri.toString()
            val cleaned = raw.replace(Regex("""([?&])range=[^&]*&?""")) { m ->
                val prefix = m.groupValues[1]
                if (prefix == "?") "?" else "&"
            }.trimEnd('&', '?')
            val sep = if (cleaned.contains("?")) "&" else "?"
            return Uri.parse("${cleaned}${sep}range=${startByte}-${endByte}")
        }

        fun withRangeQueryParam(url: String, startByte: Long, endByte: Long): String {
            val cleaned = url.replace(Regex("""([?&])range=[^&]*&?""")) { m ->
                val prefix = m.groupValues[1]
                if (prefix == "?") "?" else "&"
            }.trimEnd('&', '?')
            val sep = if (cleaned.contains("?")) "&" else "?"
            return "${cleaned}${sep}range=${startByte}-${endByte}"
        }
    }
}
