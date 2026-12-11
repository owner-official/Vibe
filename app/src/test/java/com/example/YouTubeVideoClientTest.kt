package com.example

import com.example.data.remote.YouTubeVideoClient
import com.example.model.TrackSource
import com.example.model.YouTubeVideoItem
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
                    "averageBitrate": 129000
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
                    "width": 1280,
                    "height": 720,
                    "averageBitrate": 1800000
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=248_vertical",
                    "mimeType": "video/webm; codecs=\"vp9\"",
                    "width": 1080,
                    "height": 1920,
                    "averageBitrate": 3200000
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
        assertEquals("YouTube VR", stream.resolvedVia)
        assertEquals(245_000L, stream.durationMs)
        assertTrue(stream.options.any { it.isHls && it.label == "Auto (HD)" })
        assertTrue(stream.options.any { !it.isHls && it.height == 1080 && it.audioUrl == stream.audioOnlyUrl })
        assertTrue(stream.options.any { !it.isHls && it.height == 720 && it.audioUrl == stream.audioOnlyUrl })
        assertTrue(stream.options.any { !it.isHls && it.height == 360 && it.audioUrl == null })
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
    fun `buildEmbeddedFallbackStream preserves videoId and clamps portrait aspect ratio`() {
        val portrait = YouTubeVideoClient.buildEmbeddedFallbackStream(
            videoId = "BddP6PYo2gs",
            durationMs = 268_000L,
            aspectRatio = 9f / 16f
        )
        assertEquals("BddP6PYo2gs", portrait.videoId)
        assertTrue(portrait.isEmbeddedFallback)
        assertEquals(268_000L, portrait.durationMs)
        assertEquals(9f / 16f, portrait.aspectRatio, 0.01f)
        assertEquals(1, portrait.options.size)
        assertEquals("https://www.youtube.com/embed/BddP6PYo2gs", portrait.options.first().videoUrl)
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
                    "averageBitrate": 129000
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=134",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401e\"",
                    "width": 640,
                    "height": 360,
                    "averageBitrate": 650000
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
        assertTrue(stream!!.options.any { !it.isHls && it.height == 360 && it.audioUrl != null })
        assertTrue(stream.options.any { !it.isHls && it.height == 360 && it.audioUrl == null && it.label == "360p MP4" })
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
}
