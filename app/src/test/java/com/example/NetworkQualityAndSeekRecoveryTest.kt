package com.example

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.example.data.remote.YouTubeVideoClient
import com.example.model.AudioQualityPreference
import com.example.model.PlaybackState
import com.example.model.UserPreferences
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import com.example.player.LibreTubeDashHelper
import com.example.player.YouTubeChunkedDataSource
import com.example.util.NetworkQualityMonitor
import com.example.viewmodel.SearchFilter
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.SocketTimeoutException

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkQualityAndSeekRecoveryTest {

    @Before
    fun setUp() {
        NetworkQualityMonitor.resetSamplesForTest()
    }

    @After
    fun tearDown() {
        NetworkQualityMonitor.resetSamplesForTest()
    }

    @Test
    fun userPreferencesAndPlaybackStateDefaultToAutoQuality() {
        val prefs = UserPreferences()
        assertEquals(AudioQualityPreference.AUTO, prefs.audioQuality)
        assertEquals(VideoQualityPreference.AUTO, prefs.videoQuality)

        val playback = PlaybackState()
        assertEquals(VideoQualityPreference.AUTO, playback.preferredVideoQuality)
    }

    @Test
    fun networkQualityMonitorClassifiesSlowBalancedFastAndUltraFastConnections() {
        val slowSample = NetworkQualityMonitor.classifyFromSignals(
            hasInternet = true,
            isUnmetered = false,
            isCellular = true,
            isWifiOrEthernet = false,
            osDownstreamKbps = 5_000,
            observedKbps = 180
        )
        assertEquals(NetworkQualityMonitor.SpeedTier.ULTRA_SLOW, slowSample.tier)
        assertEquals(AudioQualityPreference.LOW, slowSample.tier.recommendedAudio)
        assertEquals(240, slowSample.tier.recommendedVideoHeight)

        val slow3g = NetworkQualityMonitor.classifyFromSignals(
            hasInternet = true,
            isUnmetered = false,
            isCellular = true,
            isWifiOrEthernet = false,
            osDownstreamKbps = 400,
            observedKbps = 380
        )
        assertEquals(NetworkQualityMonitor.SpeedTier.SLOW, slow3g.tier)
        assertEquals(AudioQualityPreference.LOW, slow3g.tier.recommendedAudio)
        assertEquals(360, slow3g.tier.recommendedVideoHeight)

        val balanced = NetworkQualityMonitor.classifyFromSignals(
            hasInternet = true,
            isUnmetered = false,
            isCellular = true,
            isWifiOrEthernet = false,
            osDownstreamKbps = 1_100,
            observedKbps = 950
        )
        assertEquals(NetworkQualityMonitor.SpeedTier.MODERATE, balanced.tier)
        assertEquals(AudioQualityPreference.MEDIUM, balanced.tier.recommendedAudio)
        assertEquals(480, balanced.tier.recommendedVideoHeight)

        val fastWifi = NetworkQualityMonitor.classifyFromSignals(
            hasInternet = true,
            isUnmetered = true,
            isCellular = false,
            isWifiOrEthernet = true,
            osDownstreamKbps = 25_000,
            observedKbps = 12_000
        )
        assertEquals(NetworkQualityMonitor.SpeedTier.ULTRA_FAST, fastWifi.tier)
        assertEquals(AudioQualityPreference.VERY_HIGH, fastWifi.tier.recommendedAudio)
        assertEquals(1080, fastWifi.tier.recommendedVideoHeight)

        // Manual user selection never gets overridden by Auto
        assertEquals(
            AudioQualityPreference.HIGH,
            NetworkQualityMonitor.resolveEffectiveAudioQuality(AudioQualityPreference.HIGH, context = null)
        )
        assertEquals(
            VideoQualityPreference.P360,
            NetworkQualityMonitor.resolveEffectiveVideoQuality(VideoQualityPreference.P360, context = null)
        )
    }

    @Test
    fun chunkedDataSourceRecoversFromM4aMidStreamSocketDropAndRejectWithoutResettingToZero() {
        val totalSize = 720 * 1024
        val expected = ByteArray(totalSize) { i -> ((i * 29 + 13) and 0xFF).toByte() }
        val url = "https://rr2---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"

        // Simulate a stream that:
        // 1) Drops socket cleanly after 80 KB on Chunk 1
        // 2) Throws 403 on ?range= after 260 KB (forcing switch to RESILIENT_PROGRESSIVE)
        // 3) Drops socket cleanly once more mid-read in progressive mode after 120 KB
        val flakyUpstream = object : BaseDataSource(true) {
            private var pos = 0
            private var remaining = 0
            private var servedThisOpen = 0
            private var openCount = 0
            private var currentUri: Uri? = null
            private var respHeaders: Map<String, List<String>> = emptyMap()

            override fun open(dataSpec: DataSpec): Long {
                openCount += 1
                currentUri = dataSpec.uri
                servedThisOpen = 0
                val rangeParam = dataSpec.uri.getQueryParameter("range")
                if (rangeParam != null) {
                    val parts = rangeParam.split("-")
                    val start = parts[0].toInt()
                    val end = parts[1].toInt()
                    if (start >= 260 * 1024) {
                        throw HttpDataSource.InvalidResponseCodeException(
                            403,
                            "Chunk range blocked",
                            null,
                            emptyMap(),
                            dataSpec,
                            ByteArray(0)
                        )
                    }
                    pos = start
                    remaining = (minOf(end, expected.lastIndex) - start + 1).coerceAtLeast(0)
                    respHeaders = mapOf("Content-Length" to listOf(remaining.toString()))
                    return remaining.toLong()
                }

                pos = dataSpec.position.toInt().coerceIn(0, expected.size)
                val avail = expected.size - pos
                remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                    minOf(dataSpec.length.toInt(), avail)
                } else {
                    avail
                }
                respHeaders = if (remaining > 0) {
                    mapOf(
                        "Content-Range" to listOf("bytes $pos-${pos + remaining - 1}/${expected.size}"),
                        "Content-Length" to listOf(remaining.toString())
                    )
                } else emptyMap()
                return remaining.toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return C.RESULT_END_OF_INPUT
                // Drop chunk/socket prematurely after 80 KB on early opens or 120 KB on first progressive open
                val cap = if (openCount == 1) 80 * 1024 else if (openCount == 4) 120 * 1024 else Int.MAX_VALUE
                if (servedThisOpen >= cap) {
                    if (openCount == 4) throw IOException("Connection reset by peer at 1 min")
                    return C.RESULT_END_OF_INPUT
                }
                val chunk = minOf(length, remaining, cap - servedThisOpen, 16 * 1024)
                System.arraycopy(expected, pos, buffer, offset, chunk)
                pos += chunk
                remaining -= chunk
                servedThisOpen += chunk
                return chunk
            }

            override fun getUri(): Uri? = currentUri
            override fun getResponseHeaders(): Map<String, List<String>> = respHeaders
            override fun close() {
                currentUri = null
            }
        }

        val ds = YouTubeChunkedDataSource(flakyUpstream)
        try {
            val opened = ds.open(DataSpec(Uri.parse(url)))
            assertEquals(totalSize.toLong(), opened)

            val out = ByteArray(totalSize)
            var totalRead = 0
            val tmp = ByteArray(16 * 1024)
            while (true) {
                val n = ds.read(tmp, 0, tmp.size)
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(tmp, 0, out, totalRead, n)
                totalRead += n
            }

            assertEquals(totalSize, totalRead)
            assertArrayEquals(expected, out)
        } finally {
            ds.close()
        }
    }

    @Test
    fun chunkedDataSourceSeekBeyondFirstMinuteBufferResumesAtExactSeekOffset() {
        val totalSize = 800 * 1024
        val seekPos = 512L * 1024L
        val expected = ByteArray(totalSize) { i -> ((i * 13 + 5) and 0xFF).toByte() }
        val url = "https://rr3---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"

        val upstream = object : BaseDataSource(true) {
            private var pos = 0
            private var remaining = 0
            private var uri: Uri? = null
            private var hdrs: Map<String, List<String>> = emptyMap()

            override fun open(dataSpec: DataSpec): Long {
                uri = dataSpec.uri
                val rp = dataSpec.uri.getQueryParameter("range")
                if (rp != null) {
                    val parts = rp.split("-")
                    val s = parts[0].toInt()
                    val e = parts[1].toInt()
                    pos = s
                    remaining = (minOf(e, expected.lastIndex) - s + 1).coerceAtLeast(0)
                    hdrs = mapOf("Content-Length" to listOf(remaining.toString()))
                    return remaining.toLong()
                }
                pos = dataSpec.position.toInt().coerceIn(0, expected.size)
                remaining = (expected.size - pos).coerceAtLeast(0)
                hdrs = mapOf(
                    "Content-Range" to listOf("bytes $pos-${expected.lastIndex}/${expected.size}"),
                    "Content-Length" to listOf(remaining.toString())
                )
                return remaining.toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return C.RESULT_END_OF_INPUT
                val n = minOf(length, remaining, 16 * 1024)
                System.arraycopy(expected, pos, buffer, offset, n)
                pos += n
                remaining -= n
                return n
            }

            override fun getUri(): Uri? = uri
            override fun getResponseHeaders(): Map<String, List<String>> = hdrs
            override fun close() {
                uri = null
            }
        }

        val ds = YouTubeChunkedDataSource(upstream)
        try {
            val opened = ds.open(DataSpec(Uri.parse(url), seekPos, C.LENGTH_UNSET.toLong(), null))
            val expectedLen = totalSize - seekPos.toInt()
            assertEquals(expectedLen.toLong(), opened)

            val readBack = ByteArray(expectedLen)
            var offset = 0
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = ds.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                System.arraycopy(buf, 0, readBack, offset, n)
                offset += n
            }
            assertEquals(expectedLen, offset)
            assertArrayEquals(expected.copyOfRange(seekPos.toInt(), totalSize), readBack)
        } finally {
            ds.close()
        }
    }

    @Test
    fun parsePlayerResponseProvidesAdaptiveFallbackWhenNoMuxedOrSegmentBaseExists() {
        val json = JSONObject(
            """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "215" },
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 129000
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
                    "width": 1280,
                    "height": 720,
                    "averageBitrate": 1700000
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val stream = YouTubeVideoClient.parsePlayerResponse(
            videoId = "dQw4w9WgXcQ",
            json = json,
            resolvedVia = "YouTube VR",
            requestHeaders = emptyMap(),
            videoQuality = VideoQualityPreference.AUTO
        )

        assertNotNull(stream)
        assertTrue(stream!!.options.isNotEmpty())
        assertTrue(stream.options.any { it.height == 720 && it.audioUrl != null })
    }

    @Test
    fun autoVideoSelectorHonorsSlowNetworkHeightCap() {
        val options = listOf(
            VideoQualityOption(label = "Auto (DASH)", height = 1080, videoUrl = "https://ex/dash", audioUrl = "https://ex/a", isDash = true, dashManifestXml = "<MPD/>"),
            VideoQualityOption(label = "720p HD", height = 720, videoUrl = "https://ex/720"),
            VideoQualityOption(label = "360p", height = 360, videoUrl = "https://ex/360")
        )

        val slowIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = options,
            preference = VideoQualityPreference.AUTO,
            autoFallbackTargetHeight = 360
        )
        assertEquals(360, options[slowIdx].height)

        val fastIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = options,
            preference = VideoQualityPreference.AUTO,
            autoFallbackTargetHeight = 720
        )
        assertTrue(options[fastIdx].isDash)
    }

    @Test
    fun pureAudioSearchFiltersAndPlaybackDefaultsHaveNoVideoMode() {
        assertFalse(SearchFilter.entries.any { it.name == "VIDEOS" })
        val state = PlaybackState()
        assertFalse(state.isVideoMode)
    }

    @Test
    fun chunkedDataSourceBailsOutQuicklyOnRepeatedM4aSocketTimeout() {
        val totalSize = 512 * 1024
        val url = "https://rr2---sn.googlevideo.com/videoplayback?itag=140&mime=audio%2Fmp4&clen=$totalSize"
        var readCalls = 0
        val hangingUpstream = object : BaseDataSource(true) {
            private var currentUri: Uri? = null
            override fun open(dataSpec: DataSpec): Long {
                currentUri = dataSpec.uri
                return C.LENGTH_UNSET.toLong()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                readCalls++
                throw SocketTimeoutException("M4A CDN edge stalled")
            }

            override fun getUri(): Uri? = currentUri
            override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
            override fun close() {
                currentUri = null
            }
        }

        val ds = YouTubeChunkedDataSource(hangingUpstream)
        var caughtTimeout = false
        try {
            ds.open(DataSpec(Uri.parse(url)))
            val buf = ByteArray(4096)
            ds.read(buf, 0, buf.size)
        } catch (_: SocketTimeoutException) {
            caughtTimeout = true
        } finally {
            ds.close()
        }

        assertTrue(caughtTimeout)
        assertTrue("Expected fast bailout without endless retry loops (readCalls=$readCalls)", readCalls <= 3)
    }
}
