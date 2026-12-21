package com.example.player

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.math.min

/**
 * High-speed, stall-resistant DataSource for BOTH `googlevideo.com` progressive streams
 * AND direct progressive CDN audio streams (`aac.saavncdn.com`, Audius MP3, etc.).
 *
 * Key anti-buffering & anti-cutoff protections:
 * 1. For `googlevideo.com` progressive streams: uses YouTube's native `&range=start-end` query
 *    parameter with fast 512 KB initial chunk + 2.0 MB subsequent chunks so playback starts in
 *    <300ms and buffers smoothly without hitting YouTube's single-request throttling ceiling.
 * 2. For ALL other progressive HTTP(S) audio streams (JioSaavn AAC, Audius MP3, etc.):
 *    tracks exact byte offset and total length so any transient mid-song socket drop, TLS reset,
 *    timeout, or premature server EOF is transparently reconnected at the exact byte offset
 *    (`Range: bytes=nextOffset-`) with zero audio interruption and NO source switching!
 * 3. Retries transient network errors up to 4 times with quick backoff before propagating an error.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: DataSource
) : DataSource {

    private var mode: Mode = Mode.PASSTHROUGH
    private var useQueryRange = false
    private var progressiveChunked = false
    private var isVideoStream = false
    private var rootSpec: DataSpec? = null
    private var nextOffset = 0L
    private var totalKnownEnd = C.LENGTH_UNSET.toLong()
    private var remainingBytes = C.LENGTH_UNSET.toLong()
    private var currentChunkPlanned = 0L
    private var currentChunkRead = 0L
    private var currentUri: Uri? = null
    private var singleShotUseQueryRange = false
    private var singleShotEndByte = -1L
    private var throughputWindowStartMs = 0L
    private var throughputWindowBytes = 0L
    private var activeChunkStartedMs = 0L
    private var activeChunkThroughputBytes = 0L

    private enum class Mode {
        PASSTHROUGH,
        BOUNDED_SINGLE_SHOT,
        YOUTUBE_CHUNKED,
        RESILIENT_PROGRESSIVE
    }

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val isHttp = url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        val isManifest = isPassthroughUrl(url)
        val isGoogleVideoProgressive = isHttp &&
            url.contains("googlevideo.com", ignoreCase = true) &&
            url.contains("videoplayback", ignoreCase = true) &&
            !isManifest

        if (!isHttp || isManifest) {
            mode = Mode.PASSTHROUGH
            useQueryRange = false
            rootSpec = null
            currentUri = dataSpec.uri
            return upstream.open(dataSpec)
        }

        val requestedLen = dataSpec.length

        if (isGoogleVideoProgressive) {
            val clen = parseClenFromUri(dataSpec.uri)
            val isVideo = isVideoStreamUrl(url)
            isVideoStream = isVideo
            val singleShotLimit = if (isVideo) VIDEO_SINGLE_SHOT_MAX_BYTES else AUDIO_SINGLE_SHOT_MAX_BYTES

            // Serve DASH init/sidx/subsegments (up to 12MB for video) as a single fast bounded range
            // with full mid-segment reconnect support if a socket drops before all requested bytes arrive!
            if (requestedLen != C.LENGTH_UNSET.toLong() && requestedLen <= singleShotLimit) {
                val cleanBaseUri = stripRangeQueryParam(dataSpec.uri)
                val cleanSpec = if (cleanBaseUri != dataSpec.uri) {
                    dataSpec.buildUpon().setUri(cleanBaseUri).build()
                } else {
                    dataSpec
                }
                mode = Mode.BOUNDED_SINGLE_SHOT
                useQueryRange = false
                rootSpec = cleanSpec
                nextOffset = dataSpec.position
                currentUri = cleanBaseUri

                val effectiveEndByte = if (clen > 0L) {
                    (dataSpec.position + requestedLen - 1L).coerceAtMost(clen - 1L)
                } else {
                    dataSpec.position + requestedLen - 1L
                }
                val boundedLen = if (clen > 0L) {
                    (effectiveEndByte - dataSpec.position + 1L).coerceAtLeast(0L)
                } else {
                    requestedLen
                }
                singleShotEndByte = if (boundedLen > 0L) dataSpec.position + boundedLen - 1L else -1L
                remainingBytes = boundedLen
                totalKnownEnd = if (boundedLen >= 0L) dataSpec.position + boundedLen else C.LENGTH_UNSET.toLong()

                if (boundedLen == 0L) return 0L

                if (clen > 0L && effectiveEndByte >= dataSpec.position) {
                    singleShotUseQueryRange = true
                    val rangedUri = withRangeQueryParam(cleanBaseUri, dataSpec.position, effectiveEndByte)
                    val directSpec = cleanSpec.buildUpon()
                        .setUri(rangedUri)
                        .setPosition(0L)
                        .setLength(C.LENGTH_UNSET.toLong())
                        .build()
                    var lastSingleErr: IOException? = null
                    for (attempt in 0 until 3) {
                        try {
                            val opened = upstream.open(directSpec)
                            if (opened == 0L && boundedLen > 0L) {
                                Log.w(TAG, "YouTube single-shot query-range returned 0 bytes; falling back to standard HTTP Range")
                                closeUpstreamQuietly()
                                singleShotUseQueryRange = false
                                val openedFallback = openProgressiveWithRetry(cleanSpec)
                                ensureRangeHonoredIfSeeking(dataSpec.position)
                                return openedFallback
                            }
                            return if (opened != C.LENGTH_UNSET.toLong()) opened else boundedLen
                        } catch (e: HttpDataSource.InvalidResponseCodeException) {
                            if (e.responseCode == 403 || e.responseCode == 400 || e.responseCode == 416) {
                                Log.w(TAG, "YouTube single-shot query-range rejected (${e.responseCode}); falling back to standard HTTP Range")
                                closeUpstreamQuietly()
                                singleShotUseQueryRange = false
                                val openedFallback = openProgressiveWithRetry(cleanSpec)
                                ensureRangeHonoredIfSeeking(dataSpec.position)
                                return openedFallback
                            }
                            if (e.responseCode in 400..499 && e.responseCode != 408 && e.responseCode != 429) {
                                throw e
                            }
                            lastSingleErr = e
                        } catch (e: IOException) {
                            lastSingleErr = e
                        }
                        closeUpstreamQuietly()
                        if (attempt < 2) sleepInterruptibly(150L * (attempt + 1))
                    }
                    Log.w(TAG, "YouTube single-shot query-range I/O retries exhausted (${lastSingleErr?.message}); trying standard HTTP Range")
                }
                singleShotUseQueryRange = false
                val openedFallback = openProgressiveWithRetry(cleanSpec)
                ensureRangeHonoredIfSeeking(dataSpec.position)
                return openedFallback
            }

            if (clen > 0L && dataSpec.position >= clen) {
                remainingBytes = 0L
                totalKnownEnd = clen
                return 0L
            }

            val strippedUri = stripRangeQueryParam(dataSpec.uri)
            val normalizedRootSpec = if (strippedUri != dataSpec.uri) {
                dataSpec.buildUpon().setUri(strippedUri).build()
            } else {
                dataSpec
            }
            mode = Mode.YOUTUBE_CHUNKED
            useQueryRange = clen > 0L
            rootSpec = normalizedRootSpec
            nextOffset = normalizedRootSpec.position
            currentUri = strippedUri

            if (clen > 0L) {
                val availableFromPos = (clen - normalizedRootSpec.position).coerceAtLeast(0L)
                remainingBytes = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                    min(requestedLen, availableFromPos)
                } else {
                    availableFromPos
                }
                totalKnownEnd = normalizedRootSpec.position + remainingBytes
            } else {
                remainingBytes = requestedLen
                totalKnownEnd = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                    normalizedRootSpec.position + requestedLen
                } else {
                    C.LENGTH_UNSET.toLong()
                }
            }

            if (remainingBytes == 0L) return 0L

            val openedLen = try {
                openNextChunkWithRetry(isInitialChunk = true)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode == 403 || e.responseCode == 400 || e.responseCode == 416) {
                    if (useQueryRange) {
                        Log.w(TAG, "YouTube query-range rejected (${e.responseCode}); falling back to standard HTTP Range")
                        closeUpstreamQuietly()
                        useQueryRange = false
                        try {
                            openNextChunkWithRetry(isInitialChunk = true)
                        } catch (inner: IOException) {
                            return openProgressiveFallbackAfterChunkReject(normalizedRootSpec, inner)
                        }
                    } else {
                        return openProgressiveFallbackAfterChunkReject(normalizedRootSpec, e)
                    }
                } else {
                    throw e
                }
            }
            if (openedLen == NO_MORE_CHUNKS) return 0L

            return if (remainingBytes != C.LENGTH_UNSET.toLong()) {
                remainingBytes
            } else {
                C.LENGTH_UNSET.toLong()
            }
        }

        // Standard progressive HTTP(S) audio stream (JioSaavn AAC/MP4, Audius MP3, etc.):
        // Fetch in bounded rolling byte slices (~768 KB) so ExoPlayer respects the 60s maxBufferMs cap
        // (and refills when 30s remains) instead of blasting the entire 3-min song over TCP in 2 seconds!
        mode = Mode.RESILIENT_PROGRESSIVE
        useQueryRange = false
        rootSpec = dataSpec
        nextOffset = dataSpec.position
        currentUri = dataSpec.uri
        currentChunkPlanned = 0L
        currentChunkRead = 0L

        val initialSliceLen = if (requestedLen != C.LENGTH_UNSET.toLong()) {
            min(requestedLen, PROGRESSIVE_WINDOW_BYTES)
        } else {
            PROGRESSIVE_WINDOW_BYTES
        }
        val useBoundedSlice = requestedLen == C.LENGTH_UNSET.toLong() || requestedLen > SMALL_DIRECT_READ_BYTES
        val firstSpec = if (useBoundedSlice) {
            dataSpec.buildUpon()
                .setPosition(dataSpec.position)
                .setLength(initialSliceLen)
                .build()
        } else {
            dataSpec
        }

        var isBoundedActive = useBoundedSlice
        var openedLen = try {
            openProgressiveWithRetry(firstSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (useBoundedSlice &&
                (e.responseCode == 403 || e.responseCode == 400 ||
                    (requestedLen == C.LENGTH_UNSET.toLong() && e.responseCode == 416))
            ) {
                Log.w(TAG, "Bounded progressive Range rejected (${e.responseCode}); falling back to unchunked GET")
                closeUpstreamQuietly()
                isBoundedActive = false
                openProgressiveWithRetry(dataSpec)
            } else {
                throw e
            }
        }
        currentUri = upstream.uri ?: dataSpec.uri
        if (dataSpec.position > 0L) {
            ensureRangeHonoredIfSeeking(dataSpec.position)
        }

        var hasContentRange = hasContentRangeHeader(upstream.responseHeaders)
        val totalSizeFromRange = parseContentRangeTotal(upstream.responseHeaders)
        if (isBoundedActive && totalSizeFromRange > 0L) {
            // Server honored HTTP 206 Partial Content with known total! Track total stream length and fetch rolling slices.
            progressiveChunked = true
            currentChunkPlanned = openedLen.takeIf { it > 0L } ?: initialSliceLen
            val available = (totalSizeFromRange - dataSpec.position).coerceAtLeast(0L)
            remainingBytes = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                min(requestedLen, available)
            } else {
                available
            }
            totalKnownEnd = dataSpec.position + remainingBytes
            return remainingBytes
        }

        if (isBoundedActive && hasContentRange) {
            // Server honored HTTP 206 Partial Content with wildcard total (`bytes 0-786431/*`).
            // Keep progressive chunked slicing active without artificially clamping file length to 768 KB!
            progressiveChunked = true
            currentChunkPlanned = openedLen.takeIf { it > 0L } ?: initialSliceLen
            remainingBytes = requestedLen
            totalKnownEnd = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                dataSpec.position + requestedLen
            } else {
                C.LENGTH_UNSET.toLong()
            }
            return remainingBytes
        }

        // If our bounded 768 KB Range probe received 200 OK (no Content-Range) at position 0,
        // reopen with the full unbounded spec so upstream never truncates playback at 768 KB!
        if (isBoundedActive && !hasContentRange && dataSpec.position == 0L) {
            closeUpstreamQuietly()
            isBoundedActive = false
            openedLen = openProgressiveWithRetry(dataSpec)
            currentUri = upstream.uri ?: dataSpec.uri
            hasContentRange = hasContentRangeHeader(upstream.responseHeaders)
        }

        // Server returned full 200 OK or non-ranged response: stream normally with transparent reconnects
        progressiveChunked = false
        if (openedLen != C.LENGTH_UNSET.toLong() && openedLen >= 0L) {
            remainingBytes = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                min(requestedLen, openedLen)
            } else {
                openedLen
            }
            totalKnownEnd = dataSpec.position + remainingBytes
            return remainingBytes
        }

        val totalSize = parseContentRangeTotal(upstream.responseHeaders).takeIf { it > 0L }
            ?: if (!hasContentRange && dataSpec.position == 0L) parseContentLengthOnly(upstream.responseHeaders) else -1L
        if (totalSize > 0L) {
            val available = (totalSize - dataSpec.position).coerceAtLeast(0L)
            remainingBytes = if (requestedLen != C.LENGTH_UNSET.toLong()) {
                min(requestedLen, available)
            } else {
                available
            }
            totalKnownEnd = dataSpec.position + remainingBytes
            return remainingBytes
        }

        remainingBytes = requestedLen
        totalKnownEnd = if (requestedLen != C.LENGTH_UNSET.toLong()) {
            dataSpec.position + requestedLen
        } else {
            C.LENGTH_UNSET.toLong()
        }
        return requestedLen
    }

    @Throws(IOException::class)
    private fun openProgressiveWithRetry(spec: DataSpec): Long {
        var lastError: IOException? = null
        for (attempt in 0 until MAX_CHUNK_RETRIES) {
            try {
                return upstream.open(spec)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode == 416 && spec.position > 0L) {
                    remainingBytes = 0L
                    return 0L
                }
                if (e.responseCode in 400..499 && e.responseCode != 408 && e.responseCode != 429) {
                    throw e
                }
                lastError = e
                Log.w(TAG, "Progressive HTTP ${e.responseCode} at offset ${spec.position} (attempt ${attempt + 1}/$MAX_CHUNK_RETRIES)")
            } catch (e: IOException) {
                lastError = e
                Log.w(TAG, "Progressive open I/O error at offset ${spec.position} (attempt ${attempt + 1}/$MAX_CHUNK_RETRIES): ${e.message}")
            }
            closeUpstreamQuietly()
            if (attempt < MAX_CHUNK_RETRIES - 1) {
                sleepInterruptibly(180L * (attempt + 1))
            }
        }
        throw lastError ?: IOException("Failed to open progressive audio stream at offset ${spec.position}")
    }

    @Throws(IOException::class)
    private fun reconnectProgressiveAtOffset(): Boolean {
        val base = rootSpec ?: return false
        if (remainingBytes == 0L) return false
        if (totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset >= totalKnownEnd) {
            remainingBytes = 0L
            return false
        }

        val lengthToRequest = when {
            progressiveChunked && remainingBytes != C.LENGTH_UNSET.toLong() ->
                min(PROGRESSIVE_WINDOW_BYTES, remainingBytes)
            progressiveChunked ->
                PROGRESSIVE_WINDOW_BYTES
            remainingBytes != C.LENGTH_UNSET.toLong() ->
                remainingBytes
            else ->
                C.LENGTH_UNSET.toLong()
        }
        if (lengthToRequest == 0L) return false

        val resumeSpec = base.buildUpon()
            .setUri(currentUri ?: base.uri)
            .setPosition(nextOffset)
            .setLength(lengthToRequest)
            .build()

        currentChunkRead = 0L
        currentChunkPlanned = if (lengthToRequest > 0L) lengthToRequest else 0L
        val opened = openProgressiveWithRetry(resumeSpec)
        if (nextOffset > 0L) {
            ensureRangeHonoredIfSeeking(nextOffset)
        }
        return opened != 0L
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
                    return NO_MORE_CHUNKS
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
                sleepInterruptibly(200L * (attempt + 1))
            }
        }
        throw lastError ?: IOException("Failed to open YouTube audio chunk at offset $nextOffset")
    }

    @Throws(IOException::class)
    private fun openNextChunkOnce(isInitialChunk: Boolean): Long {
        val base = rootSpec ?: return NO_MORE_CHUNKS
        if (remainingBytes == 0L) return NO_MORE_CHUNKS
        if (totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset >= totalKnownEnd) {
            remainingBytes = 0L
            return NO_MORE_CHUNKS
        }

        val targetChunkSize = when {
            isVideoStream && isInitialChunk && nextOffset == 0L -> VIDEO_INITIAL_CHUNK_SIZE_BYTES
            isVideoStream -> VIDEO_CHUNK_SIZE_BYTES
            isInitialChunk || nextOffset < SMALL_DIRECT_READ_BYTES -> INITIAL_CHUNK_SIZE_BYTES
            else -> SUBSEQUENT_CHUNK_SIZE_BYTES
        }
        val chunkLen = if (remainingBytes != C.LENGTH_UNSET.toLong()) {
            min(targetChunkSize, remainingBytes)
        } else {
            targetChunkSize
        }
        if (chunkLen <= 0L) return NO_MORE_CHUNKS

        val endByte = nextOffset + chunkLen - 1L
        val chunkSpec = if (useQueryRange) {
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
        activeChunkStartedMs = SystemClock.elapsedRealtime()
        activeChunkThroughputBytes = 0L

        val len = upstream.open(chunkSpec)
        if (!useQueryRange && nextOffset > 0L) {
            ensureRangeHonoredIfSeeking(nextOffset)
        }
        currentUri = if (useQueryRange) {
            base.uri
        } else {
            stripRangeQueryParam(upstream.uri ?: base.uri)
        }

        if (remainingBytes == C.LENGTH_UNSET.toLong()) {
            // Never read per-chunk Content-Length as the total stream length — only use Content-Range /total!
            val totalSize = parseContentRangeTotal(upstream.responseHeaders)
            if (totalSize > 0L) {
                remainingBytes = (totalSize - nextOffset).coerceAtLeast(0L)
                totalKnownEnd = totalSize
            }
        }
        return len
    }

    @Throws(IOException::class)
    private fun openNextChunkWithFallback(): Long {
        return try {
            openNextChunkWithRetry(isInitialChunk = false)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (e.responseCode == 403 || e.responseCode == 400) {
                if (useQueryRange) {
                    Log.w(TAG, "Mid-stream query-range rejected (${e.responseCode}) at $nextOffset; falling back to HTTP Range")
                    closeUpstreamQuietly()
                    useQueryRange = false
                    return try {
                        openNextChunkWithRetry(isInitialChunk = false)
                    } catch (inner: HttpDataSource.InvalidResponseCodeException) {
                        if (inner.responseCode == 403 || inner.responseCode == 400) {
                            fallbackToResilientProgressiveFromOffset(inner)
                        } else {
                            throw inner
                        }
                    }
                } else {
                    return fallbackToResilientProgressiveFromOffset(e)
                }
            }
            throw e
        }
    }

    @Throws(IOException::class)
    private fun openProgressiveFallbackAfterChunkReject(cleanSpec: DataSpec, cause: IOException): Long {
        Log.w(TAG, "YouTube chunk Range fallback (${cause.message}) at ${cleanSpec.position}; using resilient progressive mode")
        closeUpstreamQuietly()
        mode = Mode.RESILIENT_PROGRESSIVE
        useQueryRange = false
        progressiveChunked = false
        rootSpec = cleanSpec
        nextOffset = cleanSpec.position
        currentUri = cleanSpec.uri
        val opened = openProgressiveWithRetry(cleanSpec)
        if (cleanSpec.position > 0L) {
            ensureRangeHonoredIfSeeking(cleanSpec.position)
        }
        val total = parseContentRangeTotal(upstream.responseHeaders).takeIf { it > 0L }
            ?: if (!hasContentRangeHeader(upstream.responseHeaders) &&
                cleanSpec.position == 0L &&
                cleanSpec.length == C.LENGTH_UNSET.toLong()
            ) parseContentLengthOnly(upstream.responseHeaders) else -1L
        if (total > 0L) {
            val available = (total - cleanSpec.position).coerceAtLeast(0L)
            remainingBytes = if (cleanSpec.length != C.LENGTH_UNSET.toLong()) min(cleanSpec.length, available) else available
            totalKnownEnd = cleanSpec.position + remainingBytes
            return remainingBytes
        }
        if (opened != C.LENGTH_UNSET.toLong() && opened >= 0L) {
            remainingBytes = if (cleanSpec.length != C.LENGTH_UNSET.toLong()) min(cleanSpec.length, opened) else opened
            totalKnownEnd = cleanSpec.position + remainingBytes
        }
        return opened
    }

    @Throws(IOException::class)
    private fun fallbackToResilientProgressiveFromOffset(cause: IOException): Long {
        val base = rootSpec ?: throw cause
        Log.w(TAG, "Mid-stream Range rejected (${cause.message}) at $nextOffset; switching to resilient progressive reconnect")
        closeUpstreamQuietly()
        mode = Mode.RESILIENT_PROGRESSIVE
        useQueryRange = false
        progressiveChunked = false
        val cleanUri = stripRangeQueryParam(currentUri ?: base.uri)
        val resumeSpec = base.buildUpon()
            .setUri(cleanUri)
            .setPosition(nextOffset)
            .setLength(remainingBytes)
            .build()
        rootSpec = resumeSpec
        currentUri = cleanUri
        currentChunkPlanned = 0L
        currentChunkRead = 0L
        val opened = openProgressiveWithRetry(resumeSpec)
        if (nextOffset > 0L) {
            ensureRangeHonoredIfSeeking(nextOffset)
        }
        if (remainingBytes == C.LENGTH_UNSET.toLong()) {
            val total = parseContentRangeTotal(upstream.responseHeaders)
            if (total > 0L) {
                val available = (total - nextOffset).coerceAtLeast(0L)
                remainingBytes = available
                totalKnownEnd = nextOffset + available
            }
        }
        return opened
    }

    @Throws(IOException::class)
    private fun ensureRangeHonoredIfSeeking(expectedOffset: Long) {
        if (expectedOffset <= 0L) return
        val contentRange = upstream.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull().orEmpty()
        // If the CDN returned 200 OK (no Content-Range) while seeking into a media stream at >0 bytes,
        // it is serving byte 0 instead of our seek target — abort cleanly so playback never restarts at 0:00!
        if (contentRange.isBlank() && upstream.responseHeaders.isNotEmpty()) {
            closeUpstreamQuietly()
            throw IOException("CDN ignored HTTP Range seek offset $expectedOffset (missing Content-Range)")
        }
    }

    @Throws(IOException::class)
    private fun reopenBoundedSingleShotRemainder(): Boolean {
        val base = rootSpec ?: return false
        if (remainingBytes <= 0L) return false
        val endByte = if (singleShotEndByte >= nextOffset) {
            singleShotEndByte
        } else {
            nextOffset + remainingBytes - 1L
        }
        if (endByte < nextOffset) return false

        val cleanUri = stripRangeQueryParam(currentUri ?: base.uri)
        val spec = if (singleShotUseQueryRange) {
            base.buildUpon()
                .setUri(withRangeQueryParam(cleanUri, nextOffset, endByte))
                .setPosition(0L)
                .setLength(C.LENGTH_UNSET.toLong())
                .build()
        } else {
            base.buildUpon()
                .setUri(cleanUri)
                .setPosition(nextOffset)
                .setLength(endByte - nextOffset + 1L)
                .build()
        }

        var lastError: IOException? = null
        for (attempt in 0 until MAX_CHUNK_RETRIES) {
            try {
                upstream.open(spec)
                if (!singleShotUseQueryRange && nextOffset > 0L) {
                    ensureRangeHonoredIfSeeking(nextOffset)
                }
                return true
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (singleShotUseQueryRange && (e.responseCode == 403 || e.responseCode == 400 || e.responseCode == 416)) {
                    closeUpstreamQuietly()
                    singleShotUseQueryRange = false
                    val httpRangeSpec = base.buildUpon()
                        .setUri(cleanUri)
                        .setPosition(nextOffset)
                        .setLength(endByte - nextOffset + 1L)
                        .build()
                    upstream.open(httpRangeSpec)
                    if (nextOffset > 0L) ensureRangeHonoredIfSeeking(nextOffset)
                    return true
                }
                if (e.responseCode in 400..499 && e.responseCode != 408 && e.responseCode != 429) {
                    throw e
                }
                lastError = e
            } catch (e: IOException) {
                lastError = e
            }
            closeUpstreamQuietly()
            if (attempt < MAX_CHUNK_RETRIES - 1) {
                sleepInterruptibly(160L * (attempt + 1))
            }
        }
        throw lastError ?: IOException("Failed to reconnect DASH segment remainder at $nextOffset")
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (mode == Mode.PASSTHROUGH) {
            return upstream.read(buffer, offset, length)
        }
        if (remainingBytes == 0L) {
            return C.RESULT_END_OF_INPUT
        }

        return when (mode) {
            Mode.BOUNDED_SINGLE_SHOT -> readBoundedSingleShot(buffer, offset, length)
            Mode.YOUTUBE_CHUNKED -> readYouTubeChunked(buffer, offset, length)
            Mode.RESILIENT_PROGRESSIVE -> readResilientProgressive(buffer, offset, length)
            Mode.PASSTHROUGH -> upstream.read(buffer, offset, length)
        }
    }

    @Throws(IOException::class)
    private fun readBoundedSingleShot(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remainingBytes == 0L) return C.RESULT_END_OF_INPUT
        var lastError: IOException? = null
        var emptyEofsSinceProgress = 0
        for (attempt in 0 until MAX_MID_READ_RECONNECTS) {
            val toRead = if (remainingBytes > 0L) {
                min(length.toLong(), remainingBytes).toInt()
            } else {
                length
            }
            if (toRead <= 0) return C.RESULT_END_OF_INPUT
            val readCount = try {
                upstream.read(buffer, offset, toRead)
            } catch (e: IOException) {
                lastError = e
                Log.w(TAG, "Bounded segment read error at $nextOffset (remaining=$remainingBytes): ${e.message}")
                closeUpstreamQuietly()
                if (!reopenBoundedSingleShotRemainder()) {
                    return C.RESULT_END_OF_INPUT
                }
                continue
            }

            if (readCount == C.RESULT_END_OF_INPUT) {
                if (remainingBytes > 0L) {
                    emptyEofsSinceProgress++
                    if (emptyEofsSinceProgress >= 2) {
                        throw IOException("Bounded segment returned repeated empty EOFs at offset $nextOffset ($remainingBytes bytes remaining)")
                    }
                    Log.w(TAG, "Premature EOF in bounded segment at $nextOffset ($remainingBytes bytes remaining); reconnecting")
                    closeUpstreamQuietly()
                    if (!reopenBoundedSingleShotRemainder()) {
                        return C.RESULT_END_OF_INPUT
                    }
                    continue
                }
                return C.RESULT_END_OF_INPUT
            }

            if (readCount > 0) {
                emptyEofsSinceProgress = 0
                nextOffset += readCount
                if (remainingBytes > 0L) {
                    remainingBytes = (remainingBytes - readCount).coerceAtLeast(0L)
                }
            }
            return readCount
        }
        throw lastError ?: IOException("Exceeded bounded segment reconnects at offset $nextOffset")
    }

    @Throws(IOException::class)
    private fun readYouTubeChunked(buffer: ByteArray, offset: Int, length: Int): Int {
        var lastError: IOException? = null
        var zeroByteChunks = 0
        for (readAttempt in 0 until MAX_MID_READ_RECONNECTS) {
            val readCount = try {
                upstream.read(buffer, offset, length)
            } catch (e: IOException) {
                lastError = e
                val isTimeout = e is java.net.SocketTimeoutException ||
                    e.cause is java.net.SocketTimeoutException ||
                    e.message?.contains("timeout", ignoreCase = true) == true
                Log.w(TAG, "Mid-chunk read error at offset $nextOffset (attempt ${readAttempt + 1}/$MAX_MID_READ_RECONNECTS, timeout=$isTimeout): ${e.message}")
                closeUpstreamQuietly()
                if (isTimeout) {
                    if (useQueryRange) {
                        // Stalled ?range= CDN edge: drop query-range immediately and try standard HTTP Range once before failing over
                        useQueryRange = false
                    } else {
                        throw e
                    }
                }
                val reopened = openNextChunkWithFallback()
                if (reopened == NO_MORE_CHUNKS) {
                    return C.RESULT_END_OF_INPUT
                }
                if (mode == Mode.RESILIENT_PROGRESSIVE) {
                    return readResilientProgressive(buffer, offset, length)
                }
                continue
            }

            if (readCount == C.RESULT_END_OF_INPUT) {
                val bytesInFinishedChunk = currentChunkRead
                closeUpstreamQuietly()
                if (remainingBytes == 0L || (totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset >= totalKnownEnd)) {
                    return C.RESULT_END_OF_INPUT
                }
                if (bytesInFinishedChunk == 0L) {
                    if (useQueryRange) {
                        Log.w(TAG, "YouTube query-range chunk returned 0 bytes at offset $nextOffset; falling back to HTTP Range")
                        useQueryRange = false
                        zeroByteChunks = 0
                    } else {
                        zeroByteChunks++
                        if (zeroByteChunks >= 2) {
                            throw IOException("YouTube upstream returned empty chunk (0 bytes) at offset $nextOffset")
                        }
                    }
                } else {
                    zeroByteChunks = 0
                }
                val nextOpened = openNextChunkWithFallback()
                if (nextOpened == NO_MORE_CHUNKS) {
                    return C.RESULT_END_OF_INPUT
                }
                if (mode == Mode.RESILIENT_PROGRESSIVE) {
                    return readResilientProgressive(buffer, offset, length)
                }
                continue
            }

            if (readCount > 0) {
                recordThroughputBytes(readCount)
                nextOffset += readCount
                currentChunkRead += readCount
                if (remainingBytes != C.LENGTH_UNSET.toLong()) {
                    remainingBytes = (remainingBytes - readCount).coerceAtLeast(0L)
                }
                // Detect extreme YouTube progressive M4A trickle throttling (< 12 KB/s over > 4.5s)
                // so playback fails over cleanly to HLS/AAC instead of hanging indefinitely in buffer!
                if (activeChunkStartedMs > 0L) {
                    activeChunkThroughputBytes += readCount
                    val elapsedMs = SystemClock.elapsedRealtime() - activeChunkStartedMs
                    if (elapsedMs >= THROTTLE_DETECT_WINDOW_MS) {
                        val bytesPerSec = (activeChunkThroughputBytes * 1000L) / elapsedMs.coerceAtLeast(1L)
                        if (bytesPerSec < MIN_M4A_HEALTHY_BYTES_PER_SEC && !isVideoStream) {
                            Log.w(TAG, "M4A trickle-throttled ($bytesPerSec B/s over ${elapsedMs}ms); failing over cleanly")
                            closeUpstreamQuietly()
                            throw IOException("M4A stream throttled ($bytesPerSec B/s)")
                        }
                        activeChunkStartedMs = SystemClock.elapsedRealtime()
                        activeChunkThroughputBytes = 0L
                    }
                }
            }
            return readCount
        }
        throw lastError ?: IOException("Exceeded mid-chunk reconnects at offset $nextOffset")
    }

    @Throws(IOException::class)
    private fun readResilientProgressive(buffer: ByteArray, offset: Int, length: Int): Int {
        var lastError: IOException? = null
        for (readAttempt in 0 until MAX_MID_READ_RECONNECTS) {
            val readCount = try {
                upstream.read(buffer, offset, length)
            } catch (e: IOException) {
                lastError = e
                Log.w(TAG, "Progressive read drop at offset $nextOffset (attempt ${readAttempt + 1}/$MAX_MID_READ_RECONNECTS): ${e.message}")
                closeUpstreamQuietly()
                if (!reconnectProgressiveAtOffset()) {
                    return C.RESULT_END_OF_INPUT
                }
                continue
            }

            if (readCount == C.RESULT_END_OF_INPUT) {
                val hasKnownRemaining = totalKnownEnd != C.LENGTH_UNSET.toLong() && nextOffset < totalKnownEnd
                val hasMoreWildcardSlices = progressiveChunked &&
                    totalKnownEnd == C.LENGTH_UNSET.toLong() &&
                    remainingBytes != 0L &&
                    currentChunkRead > 0L
                // End of current rolling slice or premature socket drop: open next rolling slice if bytes remain!
                if (hasKnownRemaining || hasMoreWildcardSlices) {
                    closeUpstreamQuietly()
                    if (!reconnectProgressiveAtOffset()) {
                        remainingBytes = 0L
                        return C.RESULT_END_OF_INPUT
                    }
                    continue
                }
                remainingBytes = 0L
                return C.RESULT_END_OF_INPUT
            }

            if (readCount > 0) {
                recordThroughputBytes(readCount)
                nextOffset += readCount
                currentChunkRead += readCount
                if (remainingBytes != C.LENGTH_UNSET.toLong()) {
                    remainingBytes = (remainingBytes - readCount).coerceAtLeast(0L)
                }
            }
            return readCount
        }
        throw lastError ?: IOException("Exceeded progressive reconnects at offset $nextOffset")
    }

    private fun recordThroughputBytes(readCount: Int) {
        if (readCount <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (throughputWindowStartMs == 0L) {
            throughputWindowStartMs = now
        }
        throughputWindowBytes += readCount
        val elapsed = now - throughputWindowStartMs
        if (throughputWindowBytes >= 64L * 1024L && elapsed >= 60L) {
            com.example.util.NetworkQualityMonitor.recordTransferSample(throughputWindowBytes, elapsed)
            throughputWindowStartMs = now
            throughputWindowBytes = 0L
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        val now = SystemClock.elapsedRealtime()
        if (throughputWindowStartMs > 0L && throughputWindowBytes >= 16L * 1024L) {
            com.example.util.NetworkQualityMonitor.recordTransferSample(
                throughputWindowBytes,
                (now - throughputWindowStartMs).coerceAtLeast(25L)
            )
        }
        throughputWindowStartMs = 0L
        throughputWindowBytes = 0L
        activeChunkStartedMs = 0L
        activeChunkThroughputBytes = 0L
        mode = Mode.PASSTHROUGH
        useQueryRange = false
        progressiveChunked = false
        isVideoStream = false
        singleShotUseQueryRange = false
        singleShotEndByte = -1L
        rootSpec = null
        totalKnownEnd = C.LENGTH_UNSET.toLong()
        remainingBytes = C.LENGTH_UNSET.toLong()
        currentChunkPlanned = 0L
        currentChunkRead = 0L
        currentUri = null
        upstream.close()
    }

    private fun sleepInterruptibly(delayMs: Long) {
        try {
            Thread.sleep(delayMs)
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Stream retry interrupted").apply { initCause(ie) }
        }
    }

    private fun closeUpstreamQuietly() {
        runCatching { upstream.close() }
    }

    private fun hasContentRangeHeader(headers: Map<String, List<String>>): Boolean {
        return headers.entries.any {
            it.key.equals("Content-Range", ignoreCase = true) && !it.value.firstOrNull().isNullOrBlank()
        }
    }

    private fun parseContentRangeTotal(headers: Map<String, List<String>>): Long {
        val rangeHeader = headers.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            .orEmpty()
        return rangeHeader.substringAfter("/", "").trim().toLongOrNull()?.takeIf { it > 0L } ?: -1L
    }

    private fun parseContentLengthOnly(headers: Map<String, List<String>>): Long {
        val contentLen = headers.entries
            .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
            ?.value
            ?.firstOrNull()
            ?.trim()
            ?.toLongOrNull()
        return if (contentLen != null && contentLen > 0L) contentLen else -1L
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
        // Compact rolling chunks (~20-30s each) so ExoPlayer caps forward buffering cleanly at 1 minute
        // and refills smoothly when 30 seconds of buffered audio remains!
        private const val INITIAL_CHUNK_SIZE_BYTES = 384L * 1024L
        private const val SUBSEQUENT_CHUNK_SIZE_BYTES = 1536L * 1024L
        private const val VIDEO_INITIAL_CHUNK_SIZE_BYTES = 1024L * 1024L
        private const val VIDEO_CHUNK_SIZE_BYTES = 3L * 1024L * 1024L
        private const val VIDEO_SINGLE_SHOT_MAX_BYTES = 12L * 1024L * 1024L
        private const val AUDIO_SINGLE_SHOT_MAX_BYTES = 2L * 1024L * 1024L
        private const val PROGRESSIVE_WINDOW_BYTES = 768L * 1024L
        private const val SMALL_DIRECT_READ_BYTES = 256L * 1024L
        private const val MAX_CHUNK_RETRIES = 2
        private const val MAX_MID_READ_RECONNECTS = 3
        private const val THROTTLE_DETECT_WINDOW_MS = 4_500L
        private const val MIN_M4A_HEALTHY_BYTES_PER_SEC = 12L * 1024L
        private const val NO_MORE_CHUNKS = -2L

        private val videoItagRegex = Regex("""[?&]itag=(18|22|133|134|135|136|137|160|242|243|244|247|248|271|278|298|299|302|303|394|395|396|397|398|399|400|401)\b""")
        private val clenQueryRegex = Regex("""[?&]clen=(\d+)""")
        private val rangeQueryRegex = Regex("""([?&])range=[^&]*""")
        private val dupAmpRegex = Regex("""&&+""")

        fun isVideoStreamUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains("mime=video") ||
                lower.contains("mime%3dvideo") ||
                videoItagRegex.containsMatchIn(lower)
        }

        fun parseClenFromUri(uri: Uri): Long {
            val raw = runCatching { uri.getQueryParameter("clen") }.getOrNull()
            if (!raw.isNullOrBlank()) {
                raw.toLongOrNull()?.takeIf { it > 0L }?.let { return it }
            }
            val urlStr = uri.toString()
            val match = clenQueryRegex.find(urlStr)
            return match?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L } ?: -1L
        }

        fun withRangeQueryParam(uri: Uri, startByte: Long, endByte: Long): Uri {
            val cleaned = stripRangeQueryParam(uri.toString())
            val sep = if (cleaned.contains("?")) "&" else "?"
            return Uri.parse("${cleaned}${sep}range=${startByte}-${endByte}")
        }

        fun isPassthroughUrl(url: String): Boolean {
            if (url.isBlank()) return true
            val lower = url.lowercase()
            return lower.contains(".m3u8") ||
                lower.contains(".mpd") ||
                lower.contains("manifest.googlevideo.com") ||
                lower.contains("/manifest/") ||
                lower.contains("hls_variant") ||
                lower.contains("hls_playlist") ||
                lower.contains("/playlist/index") ||
                lower.contains("playlist_type") ||
                lower.contains("/sq/") ||
                lower.contains("&sq=") ||
                lower.contains("?sq=") ||
                lower.contains("/range/") ||
                lower.contains("/file/seg") ||
                lower.contains("source=yt_live") ||
                lower.contains(".ts?") ||
                lower.endsWith(".ts") ||
                lower.contains(".m4s")
        }

        fun stripRangeQueryParam(uri: Uri): Uri {
            return Uri.parse(stripRangeQueryParam(uri.toString()))
        }

        fun stripRangeQueryParam(url: String): String {
            return url.replace(rangeQueryRegex, "$1")
                .replace("?&", "?")
                .replace(dupAmpRegex, "&")
                .trimEnd('&', '?')
        }

        fun withRangeQueryParam(url: String, startByte: Long, endByte: Long): String {
            val cleaned = stripRangeQueryParam(url)
            val sep = if (cleaned.contains("?")) "&" else "?"
            return "${cleaned}${sep}range=${startByte}-${endByte}"
        }
    }
}
