package com.example

import android.os.Build
import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.YouTubeMusicInnerTubeClient
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackSource
import com.example.util.DevicePerformanceProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppOptimizationTest {

    @Test
    fun devicePerformanceProfile_classifiesLowRamAndBudgetDevices() {
        val lowRam2Gb = DevicePerformanceProfile.classify(
            isSystemLowRam = false,
            totalRamBytes = 2L * 1024L * 1024L * 1024L,
            memoryClassMb = 128,
            cpuCores = 4,
            sdkInt = Build.VERSION_CODES.S
        )
        assertTrue(lowRam2Gb.isLowRamDevice)
        assertTrue(lowRam2Gb.allowRgb565)
        assertFalse(lowRam2Gb.supportsCheapBlur)
        assertFalse(lowRam2Gb.enableAmbientAnimations)
        assertTrue(lowRam2Gb.exoMaxBufferMs >= 90_000) // still buffers continuously past 1 minute

        val galaxyF13_4Gb = DevicePerformanceProfile.classify(
            isSystemLowRam = false,
            totalRamBytes = 4L * 1024L * 1024L * 1024L,
            memoryClassMb = 256,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertTrue(galaxyF13_4Gb.isLowRamDevice)
        assertTrue(galaxyF13_4Gb.allowRgb565)
        assertFalse(galaxyF13_4Gb.supportsCheapBlur)
        assertFalse(galaxyF13_4Gb.enableAmbientAnimations)

        val galaxyF13_6Gb = DevicePerformanceProfile.classify(
            isSystemLowRam = false,
            totalRamBytes = 5600L * 1024L * 1024L,
            memoryClassMb = 256,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertTrue(galaxyF13_6Gb.isLowRamDevice)
        assertTrue(galaxyF13_6Gb.allowRgb565)

        val budget6Gb = DevicePerformanceProfile.classify(
            isSystemLowRam = false,
            totalRamBytes = 6000L * 1024L * 1024L,
            memoryClassMb = 256,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertTrue(budget6Gb.isLowRamDevice)
        assertTrue(budget6Gb.maxImageParallelism < 4)
        assertTrue(budget6Gb.playerProgressTickMs >= 500L)
        assertTrue(budget6Gb.backgroundTickerMaxMs >= 4_500L)
        assertTrue(budget6Gb.recommendationSeedLimit == 1)

        val flagship8Gb = DevicePerformanceProfile.classify(
            isSystemLowRam = false,
            totalRamBytes = 8L * 1024L * 1024L * 1024L,
            memoryClassMb = 384,
            cpuCores = 8,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        )
        assertFalse(flagship8Gb.isLowRamDevice)
        assertFalse(flagship8Gb.allowRgb565)
        assertTrue(flagship8Gb.supportsCheapBlur)
        assertTrue(flagship8Gb.enableAmbientAnimations)
        assertTrue(flagship8Gb.maxImageParallelism == 4)
        assertTrue(flagship8Gb.recommendationSeedLimit == 3)
    }

    @Test
    fun artworkUrlHelper_midResTierAvoidsDownloading1080pForLowRamPlayer() {
        val helper = com.example.util.ArtworkUrlHelper
        assertTrue(helper.upgrade("https://i.ytimg.com/vi/abc12345678/hqdefault.jpg", targetMaxPx = 640).orEmpty().contains("sddefault.jpg"))
        assertTrue(helper.upgrade("https://i.ytimg.com/vi/abc12345678/hqdefault.jpg", targetMaxPx = 1080).orEmpty().contains("maxresdefault.jpg"))
        assertTrue(helper.upgrade("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj", targetMaxPx = 640).orEmpty().contains("w600-h600"))
        assertTrue(helper.upgrade("https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg", targetMaxPx = 640).orEmpty().contains("600x600bb."))
        assertTrue(helper.upgrade("https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg").orEmpty().contains("800x800bb."))
        assertTrue(helper.upgrade("https://e-cdns-images.dzcdn.net/images/cover/abc/1000x1000-000000-80-0-0.jpg", targetMaxPx = 640).orEmpty().contains("/500x500-"))
    }

    @Test
    fun innerTubeAudioClientCooldown_skipsRepeatedlyBlockedClientAndRecoversOnSuccess() {
        YouTubeMusicInnerTubeClient.resetAudioClientCooldowns()
        val key = "TEST_CLIENT:1.0"
        assertFalse(YouTubeMusicInnerTubeClient.isAudioClientCooledDown(key))

        // First failure does not cool down yet
        YouTubeMusicInnerTubeClient.recordAudioClientFailure(key)
        assertFalse(YouTubeMusicInnerTubeClient.isAudioClientCooledDown(key))

        // Second consecutive failure cools down the client
        YouTubeMusicInnerTubeClient.recordAudioClientFailure(key)
        assertTrue(YouTubeMusicInnerTubeClient.isAudioClientCooledDown(key))

        // Recording a success clears the cooldown immediately
        YouTubeMusicInnerTubeClient.recordAudioClientSuccess(key)
        assertFalse(YouTubeMusicInnerTubeClient.isAudioClientCooledDown(key))
    }

    @Test
    fun botBypassCache_tracksCachedStreamsAndInstantDirectTracks() {
        val saavnTrack = Track(
            id = "sv_opt_test",
            title = "Direct Studio Track",
            artistId = "art_1",
            artistName = "Artist",
            streamUrl = "https://aac.saavncdn.com/test_320.mp4",
            durationSeconds = 210,
            source = TrackSource.SAAVN_HD
        )
        assertTrue(BotBypassAudioResolver.isStreamCached(saavnTrack))

        val ytTrack = Track(
            id = "dQw4w9WgXcQ",
            title = "YouTube Track",
            artistId = "art_2",
            artistName = "Artist",
            streamUrl = "yt://dQw4w9WgXcQ",
            durationSeconds = 212,
            source = TrackSource.YOUTUBE_MUSIC
        )
        val cacheKey = "v2|${ytTrack.id}|${AudioQualityPreference.HIGH.name}|${AudioFormatPreference.AUTO.name}"
        BotBypassAudioResolver.putResolvedStreamCache(
            cacheKey,
            ResolvedAudioStream(
                url = "https://rr1---sn-test.googlevideo.com/videoplayback?itag=140",
                resolvedVia = "YT Music VR",
                audioCodecLabel = "M4A",
                bitrateKbps = 128,
                durationMs = 212_000L
            )
        )
        assertTrue(
            BotBypassAudioResolver.isStreamCached(
                ytTrack,
                AudioQualityPreference.HIGH,
                AudioFormatPreference.AUTO
            )
        )

        BotBypassAudioResolver.clearAllCachedStreams()
        assertFalse(
            BotBypassAudioResolver.isStreamCached(
                ytTrack,
                AudioQualityPreference.HIGH,
                AudioFormatPreference.AUTO
            )
        )
    }

    @Test
    fun soundCloudApiClient_parsesFullTracksAndFiltersGoPlusSnippets() {
        val fullJson = org.json.JSONObject(
            """
            {
              "id": 987654321,
              "title": "Midnight Breeze (Original Mix)",
              "duration": 215000,
              "genre": "Electronic",
              "policy": "ALLOW",
              "streamable": true,
              "artwork_url": "https://i1.sndcdn.com/artworks-abc-large.jpg",
              "playback_count": 42000,
              "likes_count": 1500,
              "track_authorization": "auth_token_123",
              "user": {
                "id": 112233,
                "username": "Luna Beats",
                "permalink": "lunabeats"
              },
              "media": {
                "transcodings": [
                  {
                    "url": "https://api-v2.soundcloud.com/media/soundcloud:tracks:987654321/stream/progressive",
                    "preset": "mp3_0_1",
                    "snipped": false,
                    "quality": "sq",
                    "format": { "protocol": "progressive", "mime_type": "audio/mpeg" }
                  }
                ]
              }
            }
            """.trimIndent()
        )
        val parsed = com.example.data.remote.SoundCloudApiClient.parseTrackJsonForTest(fullJson)
        assertTrue(parsed != null)
        assertTrue(parsed!!.id == "sc_987654321")
        assertTrue(parsed.source == TrackSource.SOUNDCLOUD)
        assertTrue(parsed.streamUrl == "sc://987654321")
        assertTrue(parsed.artworkUrl == "https://i1.sndcdn.com/artworks-abc-t500x500.jpg")
        assertTrue(BotBypassAudioResolver.extractVideoId(parsed).isEmpty())
        assertTrue(com.example.data.remote.SoundCloudApiClient.extractTrackId(parsed) == "987654321")

        val snippedJson = org.json.JSONObject(
            """
            {
              "id": 555666777,
              "title": "Go+ 30s Preview",
              "duration": 210000,
              "policy": "SNIP",
              "streamable": true,
              "media": {
                "transcodings": [
                  {
                    "url": "https://api-v2.soundcloud.com/media/soundcloud:tracks:555666777/stream/hls",
                    "preset": "mp3_0_0",
                    "snipped": true,
                    "quality": "sq",
                    "format": { "protocol": "hls", "mime_type": "audio/mpeg" }
                  }
                ]
              }
            }
            """.trimIndent()
        )
        val rejected = com.example.data.remote.SoundCloudApiClient.parseTrackJsonForTest(snippedJson)
        assertTrue(rejected == null)
    }
}
