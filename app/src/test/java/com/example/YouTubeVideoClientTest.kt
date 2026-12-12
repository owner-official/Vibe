package com.example

import com.example.data.remote.LibreTubeLocalExtractor
import com.example.data.remote.YouTubeVideoClient
import com.example.model.Track
import com.example.model.TrackSource
import com.example.model.YouTubeVideoItem
import com.example.model.isYouTubeVideoTrack
import com.example.player.LibreTubeDashHelper
import com.example.player.YouTubeChunkedDataSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeVideoClientTest {

    @Test
    fun `chunked data source passes through YouTube HLS manifests and segments`() {
        assertTrue(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1700000000/id/abc"
            )
        )
        assertTrue(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://example.com/live/master.m3u8?token=123"
            )
        )
        assertTrue(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://rr1---sn.googlevideo.com/videoplayback/id/abc/sq/14/file/seg.ts"
            )
        )
        assertFalse(
            YouTubeChunkedDataSource.isPassthroughUrl(
                "https://rr3---sn.googlevideo.com/videoplayback?expire=1700000000&itag=140&clen=4123456"
            )
        )
    }

    @Test
    fun `extractYtInitialDataJson extracts brace-balanced json from html`() {
        val html = """
            <html><head><script>
            var ytInitialData = {"contents":{"title":"How {Rust} Works","items":[{"id":"1"}]}};
            var other = 123;
            </script></head></html>
        """.trimIndent()

        val extracted = YouTubeVideoClient.extractYtInitialDataJson(html)
        assertNotNull(extracted)
        val parsed = JSONObject(extracted!!)
        assertEquals("How {Rust} Works", parsed.getJSONObject("contents").getString("title"))
    }

    @Test
    fun `parseYouTubeSearchJson returns general YouTube videos across renderers`() {
        val sampleJson = """
            {
              "contents": {
                "twoColumnSearchResultsRenderer": {
                  "primaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "itemSectionRenderer": {
                            "contents": [
                              {
                                "videoRenderer": {
                                  "videoId": "dQw4w9WgXcQ",
                                  "title": { "runs": [ { "text": "Android 16 Full Review & Benchmarks" } ] },
                                  "ownerText": { "runs": [ { "text": "Tech Daily" } ] },
                                  "lengthText": { "simpleText": "14:22" },
                                  "shortViewCountText": { "simpleText": "1.2M views" },
                                  "publishedTimeText": { "simpleText": "3 days ago" },
                                  "thumbnail": {
                                    "thumbnails": [
                                      { "url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", "width": 480 }
                                    ]
                                  }
                                }
                              },
                              {
                                "lockupViewModel": {
                                  "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                                  "contentId": "9bZkp7q19f0",
                                  "metadata": {
                                    "lockupMetadataViewModel": {
                                      "title": { "content": "Building a Gaming PC in 2026" },
                                      "metadata": {
                                        "contentMetadataViewModel": {
                                          "metadataRows": [
                                            { "metadataParts": [ { "text": { "content": "Hardware Lab" } } ] },
                                            { "metadataParts": [
                                              { "text": { "content": "540K views" } },
                                              { "text": { "content": "1 week ago" } }
                                            ] }
                                          ]
                                        }
                                      }
                                    }
                                  },
                                  "contentImage": {
                                    "thumbnailViewModel": {
                                      "image": {
                                        "sources": [
                                          { "url": "https://i.ytimg.com/vi/9bZkp7q19f0/maxresdefault.jpg", "width": 1280 }
                                        ]
                                      },
                                      "overlays": [
                                        {
                                          "thumbnailOverlayBadgeViewModel": {
                                            "thumbnailBadges": [
                                              { "thumbnailBadgeViewModel": { "text": "1:05:10" } }
                                            ]
                                          }
                                        }
                                      ]
                                    }
                                  }
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val items = YouTubeVideoClient.parseYouTubeSearchJson(sampleJson)
        assertEquals(2, items.size)

        assertEquals("dQw4w9WgXcQ", items[0].videoId)
        assertEquals("Android 16 Full Review & Benchmarks", items[0].title)
        assertEquals("Tech Daily", items[0].channelName)
        assertEquals(14 * 60 + 22, items[0].durationSeconds)
        assertEquals("1.2M views", items[0].viewCountText)

        assertEquals("9bZkp7q19f0", items[1].videoId)
        assertEquals("Building a Gaming PC in 2026", items[1].title)
        assertEquals("Hardware Lab", items[1].channelName)
        assertEquals(3910, items[1].durationSeconds)
        assertEquals("540K views", items[1].viewCountText)
    }

    @Test
    fun `parsePlayerResponse extracts multi-quality video options and dedicated audio-only url`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "245" },
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/test",
                "formats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360
                  }
                ],
                "adaptiveFormats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 129000,
                    "initRange": { "start": "0", "end": "700" },
                    "indexRange": { "start": "701", "end": "1400" }
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
                    "width": 1280,
                    "height": 720,
                    "averageBitrate": 1800000,
                    "initRange": { "start": "0", "end": "800" },
                    "indexRange": { "start": "801", "end": "1600" }
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=248_vertical",
                    "mimeType": "video/webm; codecs=\"vp9\"",
                    "width": 1080,
                    "height": 1920,
                    "averageBitrate": 3200000,
                    "initRange": { "start": "0", "end": "800" },
                    "indexRange": { "start": "801", "end": "1600" }
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val stream = YouTubeVideoClient.parsePlayerResponse(
            videoId = "dQw4w9WgXcQ",
            json = playerJson,
            resolvedVia = "YouTube VR",
            requestHeaders = mapOf("User-Agent" to "TestUA")
        )

        assertNotNull(stream)
        assertEquals("https://rr1---sn.googlevideo.com/videoplayback?itag=140", stream!!.audioOnlyUrl)
        assertEquals("M4A · 129k", stream.audioCodecLabel)
        assertEquals("YouTube VR DASH", stream.resolvedVia)
        assertEquals(245_000L, stream.durationMs)
        assertTrue(stream.options.any { it.isHls && it.label == "Auto (HD)" })
        assertTrue(stream.options.any { it.isDash && it.height == 1080 && it.audioUrl == stream.audioOnlyUrl })
        assertTrue(stream.options.any { it.isDash && it.height == 720 && it.audioUrl == stream.audioOnlyUrl })
        assertTrue(stream.options.any { !it.isHls && !it.isDash && it.height == 360 && it.audioUrl == null })
        assertEquals(720, stream.options[stream.defaultOptionIndex].height)
    }

    @Test
    fun `parsePlayerResponse rejects unplayable responses`() {
        val blocked = JSONObject("""{"playabilityStatus": {"status": "LOGIN_REQUIRED"}}""")
        val res = YouTubeVideoClient.parsePlayerResponse("dQw4w9WgXcQ", blocked, "YouTube VR", emptyMap())
        assertNull(res)
    }

    @Test
    fun `YouTubeVideoItem converts cleanly to background audio track`() {
        val item = YouTubeVideoItem(
            videoId = "dQw4w9WgXcQ",
            title = "SpaceX Starship Launch Explained",
            channelName = "Everyday Science",
            thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            durationSeconds = 615
        )
        val track = item.toAudioTrack()
        assertEquals("dQw4w9WgXcQ", track.id)
        assertEquals("yt://dQw4w9WgXcQ", track.streamUrl)
        assertEquals("SpaceX Starship Launch Explained", track.title)
        assertEquals("Everyday Science", track.artistName)
        assertEquals(615, track.durationSeconds)
        assertEquals(TrackSource.YOUTUBE_MUSIC, track.source)
    }

    @Test
    fun `PlaybackState defaults to Song mode with 16 by 9 aspect ratio`() {
        val state = com.example.model.PlaybackState()
        assertFalse(state.isVideoMode)
        assertFalse(state.isVideoLoading)
        assertFalse(state.isEmbeddedVideoActive)
        assertNull(state.embeddedVideoId)
        assertEquals(16f / 9f, state.videoAspectRatio, 0.001f)
        assertTrue(state.videoQualityOptions.isEmpty())
        assertEquals(0, state.selectedVideoQualityIndex)
    }

    @Test
    fun `isYouTubeVideoTrack returns true strictly for online YouTube videos and false for all music songs`() {
        val videoTrack = YouTubeVideoItem(
            videoId = "dQw4w9WgXcQ",
            title = "Video Demo",
            channelName = "Creator",
            thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            durationSeconds = 212
        ).toAudioTrack()
        assertTrue(videoTrack.isYouTubeVideoTrack())

        val ytMusicSong = Track(
            id = "dQw4w9WgXcQ",
            title = "Audio Song",
            artistId = "art_yt",
            artistName = "Artist",
            streamUrl = "yt://dQw4w9WgXcQ",
            genre = "Bollywood",
            isLocal = false,
            source = TrackSource.YOUTUBE_MUSIC
        )
        assertFalse(ytMusicSong.isYouTubeVideoTrack())

        val saavnSong = Track(
            id = "sv_12345",
            title = "Saavn Song",
            artistId = "art_sv",
            artistName = "Singer",
            streamUrl = "https://aac.saavncdn.com/test.mp4",
            genre = "Hindi",
            isLocal = false,
            source = TrackSource.SAAVN_HD
        )
        assertFalse(saavnSong.isYouTubeVideoTrack())

        val downloadedVideo = videoTrack.copy(isLocal = true, streamUrl = "file:///data/test.m4a")
        assertFalse(downloadedVideo.isYouTubeVideoTrack())

        val localFile = Track(
            id = "local_1",
            title = "Local Audio",
            artistId = "art_loc",
            artistName = "Device",
            streamUrl = "content://media/external/audio/1",
            genre = "YouTube",
            isLocal = true,
            source = TrackSource.LOCAL
        )
        assertFalse(localFile.isYouTubeVideoTrack())
    }

    @Test
    fun `inferClientHeadersForUrl matches googlevideo c client parameter accurately`() {
        val vrHeaders = LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr1---sn.googlevideo.com/videoplayback?itag=136&c=ANDROID_VR"
        )
        assertTrue(vrHeaders["User-Agent"]?.contains("youtube.vr.oculus") == true)

        val iosHeaders = LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr2---sn.googlevideo.com/videoplayback?itag=140&c=IOS"
        )
        assertTrue(iosHeaders["User-Agent"]?.contains("ios.youtube") == true)

        val tvHeaders = LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr3---sn.googlevideo.com/videoplayback?itag=18&c=TVHTML5_SIMPLY_EMBEDDED_PLAYER"
        )
        assertTrue(tvHeaders["User-Agent"]?.contains("Cobalt") == true)
        assertEquals("https://www.youtube.com", tvHeaders["Origin"])
    }

    @Test
    fun `quality capped DASH manifest restricts video representations to target resolution and strips stale range params`() {
        val videos = listOf(
            LibreTubeDashHelper.DashVideoRepresentation(
                itag = 137,
                url = "https://rr1---sn.googlevideo.com/videoplayback?itag=137",
                mimeType = "video/mp4; codecs=\"avc1.640028\"",
                codecs = "avc1.640028",
                bitrate = 3_000_000,
                width = 1920,
                height = 1080,
                fps = 30,
                initStart = 0,
                initEnd = 700,
                indexStart = 701,
                indexEnd = 1200
            ),
            LibreTubeDashHelper.DashVideoRepresentation(
                itag = 136,
                url = "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                mimeType = "video/mp4; codecs=\"avc1.4d401f\"",
                codecs = "avc1.4d401f",
                bitrate = 1_500_000,
                width = 1280,
                height = 720,
                fps = 30,
                initStart = 0,
                initEnd = 700,
                indexStart = 701,
                indexEnd = 1200
            )
        )
        val audios = listOf(
            LibreTubeDashHelper.DashAudioRepresentation(
                itag = 140,
                url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
                codecs = "mp4a.40.2",
                bitrate = 128_000,
                sampleRate = 44100,
                initStart = 0,
                initEnd = 600,
                indexStart = 601,
                indexEnd = 1000
            )
        )

        val capped720 = LibreTubeDashHelper.createQualityCappedManifestXml(210L, videos, audios, targetHeight = 720)
        assertNotNull(capped720)
        assertTrue(capped720!!.contains("height=\"720\""))
        assertFalse(capped720.contains("height=\"1080\""))

        val dirty = "https://rr1---sn.googlevideo.com/videoplayback?itag=136&range=0-1000&clen=5000000"
        val cleaned = YouTubeChunkedDataSource.stripRangeQueryParam(dirty)
        assertFalse(cleaned.contains("range="))
        assertTrue(cleaned.contains("clen=5000000"))
        val reRanged = YouTubeChunkedDataSource.withRangeQueryParam(dirty, 5000L, 9999L)
        assertTrue(reRanged.contains("range=5000-9999"))
        assertFalse(reRanged.contains("range=0-1000"))
    }

    @Test
    fun `parsePlayerResponse preserves muxed 360p MP4 option even when adaptive 360p track exists`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "210" },
              "streamingData": {
                "formats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360
                  }
                ],
                "adaptiveFormats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 129000,
                    "initRange": { "start": "0", "end": "700" },
                    "indexRange": { "start": "701", "end": "1400" }
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=134",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401e\"",
                    "width": 640,
                    "height": 360,
                    "averageBitrate": 650000,
                    "initRange": { "start": "0", "end": "800" },
                    "indexRange": { "start": "801", "end": "1500" }
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val stream = YouTubeVideoClient.parsePlayerResponse(
            videoId = "dQw4w9WgXcQ",
            json = playerJson,
            resolvedVia = "YouTube VR",
            requestHeaders = emptyMap()
        )

        assertNotNull(stream)
        assertTrue(stream!!.options.any { it.isDash && it.height == 360 && it.audioUrl != null })
        assertTrue(stream.options.any { !it.isHls && !it.isDash && it.height == 360 && it.audioUrl == null && it.label == "360p MP4" })
    }

    @Test
    fun `parsePlayerAudioCandidates returns ordered M4A, Opus, HLS, and muxed MP4 fallbacks`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "240" },
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/test.m3u8",
                "formats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "height": 360
                  }
                ],
                "adaptiveFormats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=251",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "averageBitrate": 160000
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 129000
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val candidates = com.example.data.remote.YouTubeMusicInnerTubeClient.parsePlayerAudioCandidates(
            json = playerJson,
            engineLabel = "YouTube VR",
            audioQuality = com.example.model.AudioQualityPreference.HIGH,
            audioFormat = com.example.model.AudioFormatPreference.M4A,
            preferHls = false,
            streamHeaders = mapOf("User-Agent" to "TestUA")
        )

        assertEquals(4, candidates.size)
        assertEquals("M4A", candidates[0].audioCodecLabel)
        assertTrue(candidates[0].url.contains("itag=140"))
        assertEquals("Opus", candidates[1].audioCodecLabel)
        assertTrue(candidates[1].url.contains("itag=251"))
        assertEquals("HLS", candidates[2].audioCodecLabel)
        assertTrue(candidates[3].url.contains("itag=18"))
    }

    @Test
    fun `parsePlayerResponse never emits unseekable raw fMP4 MergingMediaSource options without byte ranges`() {
        val playerJson = JSONObject(
            """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "lengthSeconds": "200" },
              "streamingData": {
                "formats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360
                  }
                ],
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
                    "averageBitrate": 1800000
                  }
                ]
              }
            }
            """.trimIndent()
        )

        val stream = YouTubeVideoClient.parsePlayerResponse(
            videoId = "dQw4w9WgXcQ",
            json = playerJson,
            resolvedVia = "YouTube VR",
            requestHeaders = emptyMap()
        )
        assertNotNull(stream)
        assertFalse(stream!!.options.any { !it.isDash && !it.isHls && it.audioUrl != null })
        assertTrue(stream.options.any { !it.isHls && !it.isDash && it.height == 360 && it.audioUrl == null })
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun `SonoraLoadErrorHandlingPolicy fast-fails HTTP 403 and 404 while retrying transient IO errors`() {
        val policy = com.example.player.SonoraLoadErrorHandlingPolicy(2)
        val dummyDataSpec = androidx.media3.datasource.DataSpec(android.net.Uri.parse("https://example.com/v.mp4"))
        val dummyLoadEvent = androidx.media3.exoplayer.source.LoadEventInfo(
            1L, dummyDataSpec, android.net.Uri.parse("https://example.com/v.mp4"), emptyMap(), 0L, 0L, 0L
        )
        val dummyMediaLoad = androidx.media3.exoplayer.source.MediaLoadData(androidx.media3.common.C.DATA_TYPE_MEDIA)

        val http403 = androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(
            403, "Forbidden", null, emptyMap(), dummyDataSpec, ByteArray(0)
        )
        val http403Delay = policy.getRetryDelayMsFor(
            androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
                dummyLoadEvent, dummyMediaLoad, http403, 1
            )
        )
        assertEquals(androidx.media3.common.C.TIME_UNSET, http403Delay)

        val transientIo = java.io.IOException("Socket reset")
        val retryDelay = policy.getRetryDelayMsFor(
            androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo(
                dummyLoadEvent, dummyMediaLoad, transientIo, 1
            )
        )
        assertTrue(retryDelay in 100L..1_500L)
    }

    @Test
    fun `inferClientTag identifies YouTube clients cleanly for failure cooldown rotation`() {
        assertEquals(
            "ANDROID_VR",
            YouTubeVideoClient.inferClientTag("YouTube VR", "https://rr1---sn.googlevideo.com/videoplayback?c=ANDROID_VR")
        )
        assertEquals(
            "TVHTML5",
            YouTubeVideoClient.inferClientTag("YouTube TVHTML5", "https://rr1---sn.googlevideo.com/videoplayback?c=TVHTML5")
        )
        assertEquals(
            "NEWPIPE",
            YouTubeVideoClient.inferClientTag("LibreTube Local (DASH)", null)
        )
        YouTubeVideoClient.markClientFailed("dQw4w9WgXcQ", "YouTube VR", null)
        YouTubeVideoClient.clearFailedClients("dQw4w9WgXcQ")
    }

    @Test
    fun `buildMidStreamProbeRange computes mid-video 32KB range for streams larger than 512KB`() {
        assertNull(YouTubeVideoClient.buildMidStreamProbeRange(256_000L))
        assertNull(YouTubeVideoClient.buildMidStreamProbeRange(512_000L))

        val mid = YouTubeVideoClient.buildMidStreamProbeRange(20_000_000L)
        assertNotNull(mid)
        assertEquals(10_000_000L, mid!!.first)
        assertEquals(10_032_767L, mid.second)

        val smaller = YouTubeVideoClient.buildMidStreamProbeRange(600_000L)
        assertNotNull(smaller)
        assertEquals(300_000L, smaller!!.first)
        assertEquals(332_767L, smaller.second)
    }

    @Test
    fun `extractHlsSegmentUrls resolves absolute and relative segment paths cleanly`() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXTINF:5.0,
            https://cdn.example.com/seg0.ts
            #EXTINF:5.0,
            seg1.ts?token=abc
            #EXTINF:5.0,
            /alt/seg2.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val segs = YouTubeVideoClient.extractHlsSegmentUrls(
            variantText = m3u8,
            variantUrl = "https://cdn.example.com/hls/variant.m3u8"
        )
        assertEquals(3, segs.size)
        assertEquals("https://cdn.example.com/seg0.ts", segs[0])
        assertEquals("https://cdn.example.com/hls/seg1.ts?token=abc", segs[1])
        assertEquals("https://cdn.example.com/alt/seg2.m4s", segs[2])
    }
}
