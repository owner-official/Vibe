package com.example

import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import com.example.player.LibreTubeDashHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibreTubeDashHelperTest {

    private fun sampleVideo(
        itag: Int = 136,
        height: Int = 720,
        width: Int = 1280,
        mime: String = "video/mp4",
        codecs: String = "avc1.4d401f",
        url: String = "https://rr1---sn.googlevideo.com/videoplayback?id=abc&itag=$itag&ei=123",
        initStart: Long = 0L,
        initEnd: Long = 740L,
        indexStart: Long = 741L,
        indexEnd: Long = 1600L
    ) = LibreTubeDashHelper.DashVideoRepresentation(
        itag = itag,
        url = url,
        mimeType = mime,
        codecs = codecs,
        bitrate = height * 2500,
        width = width,
        height = height,
        fps = 30,
        initStart = initStart,
        initEnd = initEnd,
        indexStart = indexStart,
        indexEnd = indexEnd
    )

    private fun sampleAudio(
        itag: Int = 140,
        mime: String = "audio/mp4",
        codecs: String = "mp4a.40.2",
        url: String = "https://rr1---sn.googlevideo.com/videoplayback?id=abc&itag=$itag&mime=audio",
        initStart: Long = 0L,
        initEnd: Long = 631L,
        indexStart: Long = 632L,
        indexEnd: Long = 1120L
    ) = LibreTubeDashHelper.DashAudioRepresentation(
        itag = itag,
        url = url,
        mimeType = mime,
        codecs = codecs,
        bitrate = 128_000,
        sampleRate = 44100,
        initStart = initStart,
        initEnd = initEnd,
        indexStart = indexStart,
        indexEnd = indexEnd
    )

    @Test
    fun createManifestXmlGeneratesValidMpdWithEscapedUrlsAndMp4Priority() {
        val mpd = LibreTubeDashHelper.createManifestXml(
            durationSeconds = 215L,
            videoStreams = listOf(
                sampleVideo(itag = 247, height = 720, width = 1280, mime = "video/webm", codecs = "vp9"),
                sampleVideo(itag = 137, height = 1080, width = 1920, mime = "video/mp4", codecs = "avc1.640028"),
                sampleVideo(itag = 136, height = 720, width = 1280, mime = "video/mp4", codecs = "avc1.4d401f")
            ),
            audioStreams = listOf(
                sampleAudio(itag = 251, mime = "audio/webm", codecs = "opus"),
                sampleAudio(itag = 140, mime = "audio/mp4", codecs = "mp4a.40.2")
            )
        )

        assertNotNull("Expected valid MPD XML", mpd)
        val xml = mpd!!
        assertTrue(xml.contains("<MPD "))
        assertTrue(xml.contains("""mediaPresentationDuration="PT215S""""))
        assertTrue(xml.contains("""<SegmentBase indexRange="741-1600">"""))
        assertTrue(xml.contains("""<Initialization range="0-740"/>"""))
        assertTrue(xml.contains("&amp;itag=137&amp;ei=123"))
        assertTrue(
            "Expected video/mp4 AdaptationSet before video/webm",
            xml.indexOf("""mimeType="video/mp4"""") < xml.indexOf("""mimeType="video/webm"""")
        )
        assertTrue(
            "Expected audio/mp4 AdaptationSet before audio/webm",
            xml.indexOf("""mimeType="audio/mp4"""") < xml.indexOf("""mimeType="audio/webm"""")
        )
    }

    @Test
    fun createManifestXmlReturnsNullWhenSegmentRangesInvalid() {
        val badVideo = sampleVideo(initStart = 0L, initEnd = 0L, indexStart = 0L, indexEnd = 0L)
        val mpd = LibreTubeDashHelper.createManifestXml(
            durationSeconds = 180L,
            videoStreams = listOf(badVideo),
            audioStreams = listOf(sampleAudio())
        )
        assertNull("Invalid segment ranges must return null MPD", mpd)
    }

    @Test
    fun selectOptionIndexRespectsAllVideoQualitySettings() {
        val options = listOf(
            VideoQualityOption(label = "Auto (DASH)", height = 1080, videoUrl = "dash://abc", isDash = true, dashManifestXml = "<MPD/>"),
            VideoQualityOption(label = "Auto (HD)", height = 720, videoUrl = "https://example.com/live.m3u8", isHls = true),
            VideoQualityOption(label = "1080p HD", height = 1080, videoUrl = "https://v/1080", audioUrl = "https://a/140"),
            VideoQualityOption(label = "720p HD", height = 720, videoUrl = "https://v/720", audioUrl = "https://a/140"),
            VideoQualityOption(label = "480p", height = 480, videoUrl = "https://v/480", audioUrl = "https://a/140"),
            VideoQualityOption(label = "360p", height = 360, videoUrl = "https://v/360"),
            VideoQualityOption(label = "240p", height = 240, videoUrl = "https://v/240", audioUrl = "https://a/140"),
            VideoQualityOption(label = "144p", height = 144, videoUrl = "https://v/144", audioUrl = "https://a/140")
        )

        assertEquals(0, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.AUTO))
        assertEquals(2, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P1080))
        assertEquals(3, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P720))
        assertEquals(4, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P480))
        assertEquals(5, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P360))
        assertEquals(6, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P240))
        assertEquals(7, LibreTubeDashHelper.selectOptionIndexForQuality(options, VideoQualityPreference.P144))
    }

    @Test
    fun selectOptionIndexFallsBackToClosestLowerOrDashWhenExactMissing() {
        val optionsWithout1080 = listOf(
            VideoQualityOption(label = "Auto (DASH)", height = 720, videoUrl = "dash://abc", isDash = true, dashManifestXml = "<MPD/>"),
            VideoQualityOption(label = "720p HD", height = 720, videoUrl = "https://v/720"),
            VideoQualityOption(label = "360p", height = 360, videoUrl = "https://v/360")
        )
        // P1080 -> closest <= 1080 is 720p (index 1)
        assertEquals(1, LibreTubeDashHelper.selectOptionIndexForQuality(optionsWithout1080, VideoQualityPreference.P1080))
        // P480 -> closest <= 480 is 360p (index 2)
        assertEquals(2, LibreTubeDashHelper.selectOptionIndexForQuality(optionsWithout1080, VideoQualityPreference.P480))
        // P144 -> no discrete <= 144, falls back to Adaptive DASH (index 0) so ExoPlayer caps max height
        assertEquals(0, LibreTubeDashHelper.selectOptionIndexForQuality(optionsWithout1080, VideoQualityPreference.P144))
    }
}
