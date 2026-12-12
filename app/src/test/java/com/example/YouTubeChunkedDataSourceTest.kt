package com.example

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.example.data.remote.BotBypassAudioResolver
import com.example.model.ResolvedAudioStream
import com.example.player.YouTubeChunkedDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeChunkedDataSourceTest {

    private class FakeRangeYouTubeDataSource(
        private val fullPayload: ByteArray,
        private val rejectQueryRangeAfterOffset: Long
    ) : BaseDataSource(true) {

        private var activeStart = 0
        private var activeRemaining = 0
        private var currentUri: Uri? = null
        private var responseHeadersMap: Map<String, List<String>> = emptyMap()

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            currentUri = uri
            val rangeParam = uri.getQueryParameter("range")
            if (rangeParam != null) {
                val parts = rangeParam.split("-")
                val start = parts[0].toInt()
                val end = parts[1].toInt()
                if (start >= rejectQueryRangeAfterOffset) {
                    throw HttpDataSource.InvalidResponseCodeException(
                        403,
                        "Query range rejected",
                        null,
                        emptyMap(),
                        dataSpec,
                        ByteArray(0)
                    )
                }
                activeStart = start
                activeRemaining = (minOf(end, fullPayload.lastIndex) - start + 1).coerceAtLeast(0)
                responseHeadersMap = mapOf(
                    "Content-Length" to listOf(activeRemaining.toString())
                )
                return activeRemaining.toLong()
            }

            val pos = dataSpec.position.toInt().coerceIn(0, fullPayload.size)
            val len = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(dataSpec.length.toInt(), fullPayload.size - pos)
            } else {
                fullPayload.size - pos
            }
            activeStart = pos
            activeRemaining = len.coerceAtLeast(0)
            responseHeadersMap = if (len > 0) {
                mapOf(
                    "Content-Range" to listOf("bytes $pos-${pos + len - 1}/${fullPayload.size}"),
                    "Content-Length" to listOf(len.toString())
                )
            } else emptyMap()
            return activeRemaining.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (activeRemaining <= 0) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length, activeRemaining)
            System.arraycopy(fullPayload, activeStart, buffer, offset, toRead)
            activeStart += toRead
            activeRemaining -= toRead
            return toRead
        }

        override fun getUri(): Uri? = currentUri

        override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

        override fun close() {
            currentUri = null
        }
    }

    @Test
    fun chunk2QueryRange403SeamlesslyFallsBackToHttpRangeWithoutDroppingBytes() {
        val totalSize = 600 * 1024
        val expected = ByteArray(totalSize) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"

        // Chunk 1 succeeds via &range=, Chunk 2 (>= 384 KB) rejects &range= with HTTP 403 and must fall back to Range: bytes=...
        val fakeUpstream = FakeRangeYouTubeDataSource(
            fullPayload = expected,
            rejectQueryRangeAfterOffset = 300L * 1024L
        )
        val ds = YouTubeChunkedDataSource(fakeUpstream)

        try {
            val opened = ds.open(DataSpec(Uri.parse(url)))
            assertEquals(totalSize.toLong(), opened)

            val readBack = ByteArray(totalSize)
            var totalRead = 0
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = ds.read(chunk, 0, chunk.size)
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(chunk, 0, readBack, totalRead, n)
                totalRead += n
            }

            assertEquals(totalSize, totalRead)
            assertArrayEquals(expected, readBack)
        } finally {
            ds.close()
        }
    }

    @Test
    fun withRangeQueryParamReplacesExistingRangeCleanly() {
        val raw = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&range=0-100&clen=500000"
        val updated = YouTubeChunkedDataSource.withRangeQueryParam(raw, 1024L, 2047L)
        assertTrue(updated.contains("range=1024-2047"))
        assertFalse(updated.contains("range=0-100"))
        assertEquals(500000L, YouTubeChunkedDataSource.parseClenFromUri(Uri.parse(updated)))
    }

    @Test
    fun hlsStreamDetectionCoversManifestsAndPlaylists() {
        assertTrue(
            BotBypassAudioResolver.isHlsStream(
                ResolvedAudioStream(
                    url = "https://manifest.googlevideo.com/api/manifest/hls_playlist/expire/123/id/abc/source/youtube/playlist/index",
                    resolvedVia = "YT Music iOS HLS",
                    audioCodecLabel = "HLS"
                )
            )
        )
        assertFalse(
            BotBypassAudioResolver.isHlsStream(
                ResolvedAudioStream(
                    url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4",
                    resolvedVia = "YT Music VR",
                    audioCodecLabel = "M4A"
                )
            )
        )
    }

    @Test
    fun isVideoStreamUrlDetectsVideoMimeAndVideoItags() {
        assertTrue(
            YouTubeChunkedDataSource.isVideoStreamUrl(
                "https://rr1---sn.googlevideo.com/videoplayback?itag=136&mime=video%2Fmp4"
            )
        )
        assertTrue(
            YouTubeChunkedDataSource.isVideoStreamUrl(
                "https://rr1---sn.googlevideo.com/videoplayback?expire=170000&itag=248&clen=9000000"
            )
        )
        assertFalse(
            YouTubeChunkedDataSource.isVideoStreamUrl(
                "https://rr1---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4"
            )
        )
    }

    @Test
    fun dashVideoSubsegmentUnderTwoMegabytesReadsCleanlyInSingleShot() {
        val totalSize = 1600 * 1024
        val expected = ByteArray(totalSize) { idx -> (idx and 0x7F).toByte() }
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=136&mime=video%2Fmp4&clen=$totalSize"

        val fakeUpstream = FakeRangeYouTubeDataSource(
            fullPayload = expected,
            rejectQueryRangeAfterOffset = Long.MAX_VALUE
        )
        val ds = YouTubeChunkedDataSource(fakeUpstream)
        try {
            val segLen = 900L * 1024L
            val segOffset = 100L * 1024L
            val opened = ds.open(DataSpec(Uri.parse(url), segOffset, segLen, null))
            assertEquals(segLen, opened)

            val out = ByteArray(segLen.toInt())
            var readTotal = 0
            val tmp = ByteArray(32 * 1024)
            while (readTotal < segLen.toInt()) {
                val n = ds.read(tmp, 0, minOf(tmp.size, segLen.toInt() - readTotal))
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(tmp, 0, out, readTotal, n)
                readTotal += n
            }
            assertEquals(segLen.toInt(), readTotal)
            val slice = expected.copyOfRange(segOffset.toInt(), (segOffset + segLen).toInt())
            assertArrayEquals(slice, out)
        } finally {
            ds.close()
        }
    }

    @Test
    fun midStreamSeekAfterQueryRange403ReadsExactTargetSlice() {
        val totalSize = 600 * 1024
        val seekOffset = 400L * 1024L
        val expected = ByteArray(totalSize) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"

        val fakeUpstream = FakeRangeYouTubeDataSource(
            fullPayload = expected,
            rejectQueryRangeAfterOffset = 300L * 1024L
        )
        val ds = YouTubeChunkedDataSource(fakeUpstream)
        try {
            val opened = ds.open(DataSpec(Uri.parse(url), seekOffset, C.LENGTH_UNSET.toLong(), null))
            val expectedLen = totalSize - seekOffset.toInt()
            assertEquals(expectedLen.toLong(), opened)

            val out = ByteArray(expectedLen)
            var totalRead = 0
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = ds.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(buf, 0, out, totalRead, n)
                totalRead += n
            }
            assertEquals(expectedLen, totalRead)
            assertArrayEquals(expected.copyOfRange(seekOffset.toInt(), totalSize), out)
        } finally {
            ds.close()
        }
    }

    @Test
    fun stripRangeQueryParamRemovesRangeOnly() {
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=136&range=0-1048575&clen=5000000"
        val stripped = YouTubeChunkedDataSource.stripRangeQueryParam(url)
        assertFalse(stripped.contains("range="))
        assertTrue(stripped.contains("itag=136"))
        assertTrue(stripped.contains("clen=5000000"))
    }

    @Test
    fun boundedSingleShotReconnectsAfterPrematureMidSegmentEof() {
        val totalSize = 1800 * 1024
        val expected = ByteArray(totalSize) { idx -> ((idx * 19 + 11) and 0xFF).toByte() }
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=136&mime=video%2Fmp4&clen=$totalSize"

        val droppingUpstream = object : BaseDataSource(true) {
            private var activeStart = 0
            private var activeRemaining = 0
            private var readsInOpen = 0
            private var currentUri: Uri? = null
            private var headers: Map<String, List<String>> = emptyMap()

            override fun open(dataSpec: DataSpec): Long {
                currentUri = dataSpec.uri
                readsInOpen = 0
                val rangeParam = dataSpec.uri.getQueryParameter("range")
                if (rangeParam != null) {
                    val parts = rangeParam.split("-")
                    val s = parts[0].toInt()
                    val e = parts[1].toInt()
                    activeStart = s
                    activeRemaining = (minOf(e, expected.lastIndex) - s + 1).coerceAtLeast(0)
                    headers = mapOf("Content-Length" to listOf(activeRemaining.toString()))
                    return activeRemaining.toLong()
                }
                val pos = dataSpec.position.toInt().coerceIn(0, expected.size)
                val len = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    minOf(dataSpec.length.toInt(), expected.size - pos)
                } else {
                    expected.size - pos
                }
                activeStart = pos
                activeRemaining = len.coerceAtLeast(0)
                headers = mapOf(
                    "Content-Range" to listOf("bytes $pos-${pos + len - 1}/${expected.size}"),
                    "Content-Length" to listOf(len.toString())
                )
                return activeRemaining.toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (activeRemaining <= 0) return C.RESULT_END_OF_INPUT
                // Simulate premature server EOF after 3 reads on the initial connection
                readsInOpen++
                if (readsInOpen == 4 && activeStart < 700 * 1024) {
                    return C.RESULT_END_OF_INPUT
                }
                val toRead = minOf(length, minOf(activeRemaining, 64 * 1024))
                System.arraycopy(expected, activeStart, buffer, offset, toRead)
                activeStart += toRead
                activeRemaining -= toRead
                return toRead
            }

            override fun getUri(): Uri? = currentUri
            override fun getResponseHeaders(): Map<String, List<String>> = headers
            override fun close() { currentUri = null }
        }

        val ds = YouTubeChunkedDataSource(droppingUpstream)
        try {
            val segOffset = 200L * 1024L
            val segLen = 1000L * 1024L
            val opened = ds.open(DataSpec(Uri.parse(url), segOffset, segLen, null))
            assertEquals(segLen, opened)

            val out = ByteArray(segLen.toInt())
            var readTotal = 0
            val tmp = ByteArray(64 * 1024)
            while (readTotal < segLen.toInt()) {
                val n = ds.read(tmp, 0, minOf(tmp.size, segLen.toInt() - readTotal))
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(tmp, 0, out, readTotal, n)
                readTotal += n
            }
            assertEquals(segLen.toInt(), readTotal)
            assertArrayEquals(
                expected.copyOfRange(segOffset.toInt(), (segOffset + segLen).toInt()),
                out
            )
        } finally {
            ds.close()
        }
    }

    @Test
    fun isPassthroughUrlCoversSequencedAndRangeSegments() {
        assertTrue(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://rr1---sn.googlevideo.com/videoplayback?expire=123&sq=42&mime=video%2Fmp4"
            )
        )
        assertTrue(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://rr1---sn.googlevideo.com/videoplayback/range/0-65535/itag/136"
            )
        )
    }

    @Test(expected = IOException::class)
    fun seekingPastZeroRejects200OkWithoutContentRange() {
        val payload = ByteArray(1024) { 1 }
        val nonRangeServer = object : BaseDataSource(true) {
            private var uri: Uri? = null
            override fun open(dataSpec: DataSpec): Long {
                uri = dataSpec.uri
                return payload.size.toLong()
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = C.RESULT_END_OF_INPUT
            override fun getUri(): Uri? = uri
            // Intentionally NO Content-Range header (simulates HTTP 200 OK from byte 0)
            override fun getResponseHeaders(): Map<String, List<String>> = mapOf("Content-Length" to listOf("1024"))
            override fun close() { uri = null }
        }
        val ds = YouTubeChunkedDataSource(nonRangeServer)
        try {
            ds.open(
                DataSpec(
                    Uri.parse("https://cdn.example.com/media.mp4"),
                    512L,
                    C.LENGTH_UNSET.toLong(),
                    null
                )
            )
        } finally {
            ds.close()
        }
    }

    @Test
    fun dashAudioSubsegmentUpToTwoMegabytesReadsCleanlyInSingleShot() {
        val totalSize = 1200 * 1024
        val expected = ByteArray(totalSize) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }
        val url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"

        val fakeUpstream = FakeRangeYouTubeDataSource(
            fullPayload = expected,
            rejectQueryRangeAfterOffset = Long.MAX_VALUE
        )
        val ds = YouTubeChunkedDataSource(fakeUpstream)
        try {
            val segLen = 600L * 1024L
            val segOffset = 200L * 1024L
            val opened = ds.open(DataSpec(Uri.parse(url), segOffset, segLen, null))
            assertEquals(segLen, opened)

            val out = ByteArray(segLen.toInt())
            var readTotal = 0
            val tmp = ByteArray(32 * 1024)
            while (readTotal < segLen.toInt()) {
                val n = ds.read(tmp, 0, minOf(tmp.size, segLen.toInt() - readTotal))
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(tmp, 0, out, readTotal, n)
                readTotal += n
            }
            assertEquals(segLen.toInt(), readTotal)
            assertArrayEquals(expected.copyOfRange(segOffset.toInt(), (segOffset + segLen).toInt()), out)
        } finally {
            ds.close()
        }
    }
}
