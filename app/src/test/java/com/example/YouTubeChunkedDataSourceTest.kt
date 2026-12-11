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
}
