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
    }
}
