package com.example

import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.LibreTubeLocalExtractor
import com.example.data.remote.YouTubeMusicInnerTubeClient
import com.example.data.remote.YouTubeVideoClient
import com.example.model.ResolvedAudioStream
import com.example.model.ResolvedVideoStream
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import com.example.player.NotificationDismissTracker
import com.example.player.SonoraAdaptiveLoadControl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackEngineEnhancementsTest {

    @Before
    fun setUp() {
        BotBypassAudioResolver.resetHybridEngineStats()
        YouTubeMusicInnerTubeClient.resetAudioClientCooldowns()
        YouTubeVideoClient.resetPreferredVideoClient()
    }

    @After
    fun tearDown() {
        BotBypassAudioResolver.resetHybridEngineStats()
        YouTubeMusicInnerTubeClient.resetAudioClientCooldowns()
        YouTubeVideoClient.resetPreferredVideoClient()
    }

    @Test
    fun stickyHybridAudioEngine_startsWithInnerTubeM4a_promotesWinner_andAutoSwitchesOnFailure() {
        assertEquals(
            BotBypassAudioResolver.HybridAudioEngine.INNERTUBE_M4A,
            BotBypassAudioResolver.getPreferredHybridEngine()
        )

        val saavnStream = ResolvedAudioStream(
            url = "https://aac.saavncdn.com/test_320.mp4",
            resolvedVia = "Direct",
            audioCodecLabel = "AAC",
            bitrateKbps = 320
        )
        assertEquals(
            BotBypassAudioResolver.HybridAudioEngine.SAAVN_AAC,
            BotBypassAudioResolver.classifyHybridEngine(saavnStream)
        )

        // When Saavn AAC succeeds, it becomes the sticky hybrid engine for subsequent songs
        BotBypassAudioResolver.reportPlaybackSuccess(saavnStream)
        assertEquals(
            BotBypassAudioResolver.HybridAudioEngine.SAAVN_AAC,
            BotBypassAudioResolver.getPreferredHybridEngine()
        )

        // When Saavn AAC fails on a song, sticky router immediately switches away to a healthier M4A engine
        BotBypassAudioResolver.reportPlaybackFailure(saavnStream)
        assertTrue(
            BotBypassAudioResolver.getPreferredHybridEngine() != BotBypassAudioResolver.HybridAudioEngine.SAAVN_AAC
        )

        // When LibreTube M4A succeeds, it stays sticky for subsequent songs
        val libreTubeStream = ResolvedAudioStream(
            url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
            resolvedVia = "LibreTube Direct",
            audioCodecLabel = "M4A",
            bitrateKbps = 128
        )
        BotBypassAudioResolver.reportPlaybackSuccess(libreTubeStream)
        assertEquals(
            BotBypassAudioResolver.HybridAudioEngine.LIBRETUBE_M4A,
            BotBypassAudioResolver.getPreferredHybridEngine()
        )
    }

    @Test
    fun innerTubeStickyClient_promotesWorkingClient_andClearsOnFailure() {
        assertNull(YouTubeMusicInnerTubeClient.getPreferredInnerTubeClientKey())

        YouTubeMusicInnerTubeClient.recordAudioClientSuccess("ANDROID_VR:1.65.10")
        assertEquals("ANDROID_VR:1.65.10", YouTubeMusicInnerTubeClient.getPreferredInnerTubeClientKey())

        YouTubeMusicInnerTubeClient.recordAudioClientFailure("ANDROID_VR:1.65.10")
        assertNull(YouTubeMusicInnerTubeClient.getPreferredInnerTubeClientKey())
    }

    @Test
    fun rollingOneMinuteAudioBuffer_fetches60s_pausesUntil30sCrosses_thenRefillsTo60s() {
        // Start of song: 0s buffered -> must load
        var loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(0L, currentlyLoading = true)
        assertTrue(loading)

        // Mid initial fetch: 45s buffered -> keep loading until 60s (1 minute)
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(45_000_000L, currentlyLoading = loading)
        assertTrue(loading)

        // Reached 60s (1 minute) -> STOP network fetching
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(60_000_000L, currentlyLoading = loading)
        assertFalse(loading)

        // 15 seconds played -> 45s buffered ahead -> STILL stopped (no wasted fetching!)
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(45_000_000L, currentlyLoading = loading)
        assertFalse(loading)

        // 29 seconds played -> 31s buffered ahead -> STILL stopped
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(31_000_000L, currentlyLoading = loading)
        assertFalse(loading)

        // 30 seconds crossed -> 29.5s buffered ahead (< 30s) -> RESUME fetching next 1-min window!
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(29_500_000L, currentlyLoading = loading)
        assertTrue(loading)

        // Refilling through 48s ahead -> keep fetching until 60s ahead again
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(48_000_000L, currentlyLoading = loading)
        assertTrue(loading)

        // Reached 60s ahead again -> STOP fetching until next 30s crosses
        loading = SonoraAdaptiveLoadControl.evaluateRollingAudioLoading(60_000_000L, currentlyLoading = loading)
        assertFalse(loading)
    }

    @Test
    fun notificationDismissTracker_firstDismissKeepsPlaying_secondDismissClosesSong() {
        val tracker = NotificationDismissTracker(doubleDismissWindowMs = 30_000L)

        // 1st notification swipe/close -> keep music playing & re-post notification
        assertEquals(
            NotificationDismissTracker.Outcome.KEEP_PLAYING_AND_REPOST,
            tracker.onNotificationDismissed(nowMs = 1_000L)
        )
        assertEquals(1, tracker.currentDismissCount())

        // 2nd notification swipe/close within window -> stop song & close
        assertEquals(
            NotificationDismissTracker.Outcome.STOP_SONG_AND_CLOSE,
            tracker.onNotificationDismissed(nowMs = 6_000L)
        )
        assertEquals(0, tracker.currentDismissCount())

        // After reset (e.g. new track starts), 1st dismiss again keeps playing
        tracker.onNotificationDismissed(nowMs = 10_000L)
        tracker.reset()
        assertEquals(
            NotificationDismissTracker.Outcome.KEEP_PLAYING_AND_REPOST,
            tracker.onNotificationDismissed(nowMs = 12_000L)
        )

        // After window expires (>30s), count resets cleanly
        assertEquals(
            NotificationDismissTracker.Outcome.KEEP_PLAYING_AND_REPOST,
            tracker.onNotificationDismissed(nowMs = 50_000L)
        )
    }

    @Test
    fun youTubeVideoClient_promotesStickyWorkingClient_andDemotesOnFailure() {
        val iosStream = ResolvedVideoStream(
            videoId = "dQw4w9WgXcQ",
            options = listOf(
                VideoQualityOption(
                    label = "720p HD",
                    height = 720,
                    videoUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/test.m3u8",
                    isHls = true
                )
            ),
            defaultOptionIndex = 0,
            resolvedVia = "YouTube iOS"
        )
        val baseScore = YouTubeVideoClient.scoreCandidateStream(iosStream, VideoQualityPreference.P720)

        YouTubeVideoClient.markClientSucceeded("YouTube iOS", iosStream.options.first().videoUrl)
        assertEquals("IOS", YouTubeVideoClient.getPreferredVideoClientTag())
        val boostedScore = YouTubeVideoClient.scoreCandidateStream(iosStream, VideoQualityPreference.P720)
        assertTrue(boostedScore > baseScore)

        YouTubeVideoClient.markClientFailed("dQw4w9WgXcQ", "YouTube iOS", iosStream.options.first().videoUrl)
        assertNull(YouTubeVideoClient.getPreferredVideoClientTag())
    }

    @Test
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun sonoraAdaptiveLoadControl_delegatesAllLoadControlMethods_andBuildsExoPlayerCleanly() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val loadControl = SonoraAdaptiveLoadControl(
            isVideoModeProvider = { false },
            videoMinBufferMs = 30_000,
            videoMaxBufferMs = 95_000,
            backBufferMs = 10_000
        )

        val playerId = androidx.media3.exoplayer.analytics.PlayerId.UNSET
        loadControl.onPrepared(playerId)
        assertEquals(10_000_000L, loadControl.getBackBufferDurationUs(playerId))
        assertFalse(loadControl.retainBackBufferFromKeyframe(playerId))

        val player = androidx.media3.exoplayer.ExoPlayer.Builder(context)
            .setLoadControl(loadControl)
            .build()
        try {
            assertEquals(androidx.media3.common.Player.STATE_IDLE, player.playbackState)
        } finally {
            player.release()
        }
    }

    @Test
    fun libreTubeLocalExtractor_infersExactCdnHeadersForClientTags() {
        val vrHeaders = com.example.data.remote.LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr1---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&clen=4200000"
        )
        assertTrue(vrHeaders["User-Agent"].orEmpty().contains("youtube.vr.oculus"))
        assertFalse(vrHeaders["User-Agent"].orEmpty().contains("Chrome/"))

        val iosHeaders = com.example.data.remote.LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr2---sn.googlevideo.com/videoplayback?itag=140&c=IOS&clen=4200000"
        )
        assertTrue(iosHeaders["User-Agent"].orEmpty().contains("com.google.ios.youtube"))

        val tvHeaders = com.example.data.remote.LibreTubeLocalExtractor.inferClientHeadersForUrl(
            "https://rr3---sn.googlevideo.com/videoplayback?itag=140&c=TVHTML5&clen=4200000"
        )
        assertTrue(tvHeaders["User-Agent"].orEmpty().contains("Cobalt"))
    }

    @Test
    fun innerTubeMobileVisitorData_returnsMobileTokenAndNeverLeaksWebToken() {
        val now = System.currentTimeMillis()
        YouTubeMusicInnerTubeClient.setCachedSessionsForTest(
            webVisitorData = "WEB_VISITOR_TOKEN_DO_NOT_LEAK",
            mobileVisitorData = "MOBILE_VR_TOKEN_OK",
            bootstrappedAtMs = now
        )
        assertEquals("MOBILE_VR_TOKEN_OK", YouTubeMusicInnerTubeClient.getOrFetchMobileVisitorData())

        // Reset after test
        YouTubeMusicInnerTubeClient.setCachedSessionsForTest(null, null, 0L)
    }

    @Test
    fun innerTubeAudioParser_prioritizesM4aForAutoAndHlsWhenPreferHls() {
        val json = org.json.JSONObject(
            """
            {
              "videoDetails": { "lengthSeconds": "210" },
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/test.m3u8",
                "adaptiveFormats": [
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=251&c=ANDROID_VR",
                    "mimeType": "audio/webm; codecs=\"opus\"",
                    "averageBitrate": 160000,
                    "approxDurationMs": "210000"
                  },
                  {
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "averageBitrate": 129000,
                    "approxDurationMs": "210000"
                  }
                ]
              }
            }
            """.trimIndent()
        )
        val autoList = YouTubeMusicInnerTubeClient.parsePlayerAudioCandidates(
            json = json,
            engineLabel = "YT Music VR",
            audioQuality = com.example.model.AudioQualityPreference.HIGH,
            audioFormat = com.example.model.AudioFormatPreference.AUTO,
            preferHls = false,
            streamHeaders = mapOf("User-Agent" to "VR")
        )
        assertTrue(autoList.size >= 3)
        assertEquals("M4A", autoList[0].audioCodecLabel)
        assertEquals("Opus", autoList[1].audioCodecLabel)
        assertEquals("HLS", autoList[2].audioCodecLabel)

        val hlsFirst = YouTubeMusicInnerTubeClient.parsePlayerAudioCandidates(
            json = json,
            engineLabel = "YT Music iOS",
            audioQuality = com.example.model.AudioQualityPreference.HIGH,
            audioFormat = com.example.model.AudioFormatPreference.AUTO,
            preferHls = true,
            streamHeaders = mapOf("User-Agent" to "IOS")
        )
        assertEquals("HLS", hlsFirst[0].audioCodecLabel)
    }

    @Test
    fun botBypassSoftFallback_prefersFullLengthM4aOverHlsAndOpus_andSkipsTruncated() {
        val truncatedM4a = ResolvedAudioStream(
            url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR&trunc=1",
            resolvedVia = "YT Music VR",
            audioCodecLabel = "M4A",
            bitrateKbps = 128,
            durationMs = 60_000L
        )
        val fullOpus = ResolvedAudioStream(
            url = "https://rr1---sn.googlevideo.com/videoplayback?itag=251&c=ANDROID_VR",
            resolvedVia = "YT Music VR",
            audioCodecLabel = "Opus",
            bitrateKbps = 160,
            durationMs = 240_000L
        )
        val fullHls = ResolvedAudioStream(
            url = "https://manifest.googlevideo.com/api/manifest/hls_variant/test.m3u8",
            resolvedVia = "YT Music iOS HLS",
            audioCodecLabel = "HLS",
            bitrateKbps = 128,
            durationMs = 240_000L
        )
        val fullM4a = ResolvedAudioStream(
            url = "https://rr2---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR",
            resolvedVia = "YT Music VR",
            audioCodecLabel = "M4A",
            bitrateKbps = 128,
            durationMs = 240_000L
        )

        val chosenAuto = BotBypassAudioResolver.selectBestUnprobedAudioFallback(
            candidates = listOf(truncatedM4a, fullOpus, fullHls, fullM4a),
            audioFormat = com.example.model.AudioFormatPreference.AUTO,
            expectedDurationSeconds = 240
        )
        assertEquals(fullM4a.url, chosenAuto?.url)

        val chosenNoM4a = BotBypassAudioResolver.selectBestUnprobedAudioFallback(
            candidates = listOf(truncatedM4a, fullOpus, fullHls),
            audioFormat = com.example.model.AudioFormatPreference.AUTO,
            expectedDurationSeconds = 240
        )
        assertEquals(fullHls.url, chosenNoM4a?.url)

        val chosenOpusPref = BotBypassAudioResolver.selectBestUnprobedAudioFallback(
            candidates = listOf(truncatedM4a, fullOpus, fullHls, fullM4a),
            audioFormat = com.example.model.AudioFormatPreference.OPUS,
            expectedDurationSeconds = 240
        )
        assertEquals(fullOpus.url, chosenOpusPref?.url)
    }

    @Test
    fun libreTubeExtractor_detectsPathEncodedClientTagsAndFixesMismatchedHlsHeaders() {
        val iosHlsUrl =
            "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1760000000/c/IOS/file/index.m3u8"
        val vrHlsUrl =
            "https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1760000000/c/ANDROID_VR/file/index.m3u8"

        assertEquals("IOS", LibreTubeLocalExtractor.extractClientTagFromUrl(iosHlsUrl))
        assertTrue(LibreTubeLocalExtractor.hasClientTagInUrl(iosHlsUrl))
        assertEquals("ANDROID_VR", LibreTubeLocalExtractor.extractClientTagFromUrl(vrHlsUrl))
        assertEquals("IOS", YouTubeVideoClient.inferClientTag(resolvedVia = "", streamUrl = iosHlsUrl))
        assertEquals("TVHTML5_SIMPLY", YouTubeVideoClient.inferClientTag(resolvedVia = "YouTube TV Simply"))
        assertEquals("VISIONOS", YouTubeVideoClient.inferClientTag(resolvedVia = "YouTube VisionOS"))

        // Mismatched Chrome UA + YouTube Origin on an iOS HLS URL MUST be replaced with iOS client headers
        val mismatchedChrome = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131.0.0.0",
            "Origin" to "https://www.youtube.com",
            "Referer" to "https://www.youtube.com/"
        )
        val correctedIos = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(iosHlsUrl, mismatchedChrome)
        assertTrue(correctedIos["User-Agent"]?.contains("com.google.ios.youtube") == true)
        assertFalse(correctedIos.containsKey("Origin"))

        // Exact matching ANDROID_VR 1.65.10 UA MUST be preserved rather than overwritten
        val exactVr165 = mapOf(
            "User-Agent" to "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        )
        val preservedVr = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(vrHlsUrl, exactVr165)
        assertEquals(exactVr165["User-Agent"], preservedVr["User-Agent"])

        // Default ANDROID_VR header uses Android 12L matching SDK 32
        val inferredVr = LibreTubeLocalExtractor.inferClientHeadersForUrl(vrHlsUrl)
        assertTrue(inferredVr["User-Agent"]?.contains("Android 12L") == true)
    }

    @Test
    fun libreTubeExtractor_parsesSignatureCipherQueryParameters() {
        val cipher =
            "s=AbCdEf123%3D&sp=sig&url=https%3A%2F%2Frr1---sn.googlevideo.com%2Fvideoplayback%3Fitag%3D140%26n%3Dxyz123"
        val parsed = LibreTubeLocalExtractor.parseQueryParams(cipher)
        assertEquals("AbCdEf123=", parsed["s"])
        assertEquals("sig", parsed["sp"])
        assertEquals(
            "https://rr1---sn.googlevideo.com/videoplayback?itag=140&n=xyz123",
            parsed["url"]
        )
    }

    @Test
    fun botBypassResolver_evictsCachedTrackStreamOnPlaybackFailure() {
        val videoId = "dQw4w9WgXcQ"
        val trackId = "yt_$videoId"
        val stream = ResolvedAudioStream(
            url = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR",
            resolvedVia = "YT Music VR",
            audioCodecLabel = "M4A",
            bitrateKbps = 128
        )
        BotBypassAudioResolver.cacheVerifiedVideoAudio(videoId, stream)
        assertNotNull(BotBypassAudioResolver.getCachedVerifiedVideoAudio(videoId))

        BotBypassAudioResolver.evictCachedTrackStream(trackId, videoId)
        assertNull(BotBypassAudioResolver.getCachedVerifiedVideoAudio(videoId))
    }

    @Test
    fun decideAutoAdvanceAction_handlesSingleTrackRadioContinuationAndBackgroundModes() {
        val track1 = com.example.model.Track(
            id = "yt_abc12345678",
            title = "Midnight City",
            artistId = "a1",
            artistName = "M83",
            streamUrl = "yt://abc12345678",
            durationSeconds = 243,
            source = com.example.model.TrackSource.YOUTUBE_MUSIC
        )
        val track2 = track1.copy(id = "yt_def12345678", title = "Outro")

        // Single track finishes with radioAutoplay + autoplayNext enabled -> must fetch & play next radio track!
        val singleEndState = com.example.model.PlaybackState(
            currentTrack = track1,
            queue = listOf(track1),
            currentIndex = 0,
            repeatMode = com.example.model.RepeatMode.OFF
        )
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.FETCH_RADIO_AND_NEXT,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState,
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // Multi-track queue at index 0 -> advances directly to index 1
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.PLAY_NEXT_INDEX,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState.copy(queue = listOf(track1, track2), currentIndex = 0),
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // End of multi-track queue with radio enabled -> fetches radio continuation
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.FETCH_RADIO_AND_NEXT,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState.copy(currentTrack = track2, queue = listOf(track1, track2), currentIndex = 1),
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // RepeatMode.ONE -> restarts current track
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.RESTART_CURRENT,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState.copy(repeatMode = com.example.model.RepeatMode.ONE),
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // RepeatMode.ALL -> wraps/advances queue
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.PLAY_NEXT_INDEX,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState.copy(repeatMode = com.example.model.RepeatMode.ALL),
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // Sleep timer end of track -> pauses cleanly
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.SLEEP_PAUSE,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState.copy(sleepTimerEndOfTrack = true),
                autoplayNext = true,
                radioAutoplayEnabled = true
            )
        )

        // Autoplay disabled -> stops at end
        assertEquals(
            com.example.player.SonoraPlaybackEngine.AutoAdvanceDecision.STOP_AT_END,
            com.example.player.SonoraPlaybackEngine.decideAutoAdvanceAction(
                state = singleEndState,
                autoplayNext = false,
                radioAutoplayEnabled = true
            )
        )
    }

    @Test
    fun botBypassResolver_findFastCachedDownloadCandidate_excludesHlsAndUsesVerifiedCache() {
        val videoId = "xyz98765432"
        val track = com.example.model.Track(
            id = "yt_$videoId",
            title = "Cached Song",
            artistId = "art1",
            artistName = "Artist",
            streamUrl = "yt://$videoId",
            durationSeconds = 200,
            source = com.example.model.TrackSource.YOUTUBE_MUSIC
        )

        val directM4a = ResolvedAudioStream(
            url = "https://rr4---sn.googlevideo.com/videoplayback?itag=140&c=ANDROID_VR",
            resolvedVia = "YT Music VR",
            audioCodecLabel = "M4A",
            bitrateKbps = 128,
            durationMs = 200_000L
        )
        BotBypassAudioResolver.cacheVerifiedVideoAudio(videoId, directM4a)

        val fastCandidates = BotBypassAudioResolver.findFastCachedDownloadCandidate(
            track = track,
            audioFormat = com.example.model.AudioFormatPreference.AUTO
        )
        assertEquals(1, fastCandidates.size)
        assertEquals(directM4a.url, fastCandidates.first().url)

        BotBypassAudioResolver.evictCachedTrackStream(track.id, videoId)
    }

    @Test
    fun offlineDownloadManager_downloadTrackResilient_emitsImmediateProgressAndCleansUp() = kotlinx.coroutines.runBlocking {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.local.SonoraDatabase::class.java
        ).allowMainThreadQueries().build()

        try {
            val manager = com.example.data.local.OfflineDownloadManager(context, db.sonoraDao())
            val track = com.example.model.Track(
                id = "dl_test_1",
                title = "Instant Feedback Track",
                artistId = "a1",
                artistName = "Artist",
                streamUrl = "yt://abc12345678",
                durationSeconds = 180,
                source = com.example.model.TrackSource.YOUTUBE_MUSIC
            )

            var observedProgressDuringResolve: Float? = null
            val result = manager.downloadTrackResilient(
                track = track,
                resolveCandidates = {
                    observedProgressDuringResolve = manager.downloadProgress.value[track.id]
                    emptyList()
                },
                resolveFallbackCandidates = { emptyList() }
            )

            assertEquals(0.01f, observedProgressDuringResolve)
            assertTrue(result.isFailure)
            assertFalse(manager.downloadProgress.value.containsKey(track.id))
        } finally {
            db.close()
        }
    }

    @Test
    fun userPreferences_defaultsToNormalMode_withAuraModeDisabled() {
        val prefs = com.example.model.UserPreferences()
        assertFalse(prefs.auraModeEnabled)
        assertTrue(prefs.coverAdaptiveTheme)
    }

    @Test
    fun sonoraAudioMeter_computesRealtimeAmplitudeAndBassFromPcmBuffers() {
        com.example.player.SonoraAudioMeter.reset()
        assertFalse(com.example.player.SonoraAudioMeter.isLiveFresh())

        com.example.player.SonoraAudioMeter.flush(
            sampleRateHz = 44_100,
            channelCount = 2,
            encoding = androidx.media3.common.C.ENCODING_PCM_16BIT
        )

        // Feed a loud 100 Hz bass sine wave in stereo 16-bit PCM
        val frames = 1024
        val buf = java.nio.ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val sample = (kotlin.math.sin(2.0 * kotlin.math.PI * 100.0 * i / 44_100.0) * 24_000.0).toInt().toShort()
            buf.putShort(sample)
            buf.putShort(sample)
        }
        buf.flip()
        com.example.player.SonoraAudioMeter.handleBuffer(buf)

        assertTrue(com.example.player.SonoraAudioMeter.isLiveFresh())
        val amp = com.example.player.SonoraAudioMeter.currentAmplitude(isPlaying = true)
        val bass = com.example.player.SonoraAudioMeter.currentBassEnergy(isPlaying = true)
        assertTrue("Expected positive amplitude, got $amp", amp > 0.25f)
        assertTrue("Expected positive bass energy, got $bass", bass > 0.15f)
        assertEquals(0f, com.example.player.SonoraAudioMeter.currentAmplitude(isPlaying = false), 0.0001f)

        com.example.player.SonoraAudioMeter.reset()
        assertEquals(-1f, com.example.player.SonoraAudioMeter.currentAmplitude(isPlaying = true), 0.0001f)
    }

    @Test
    fun sonoraAudioMeter_separatesBassAndTrebleBands_andDropsOnQuietPassages() {
        com.example.player.SonoraAudioMeter.reset()
        com.example.player.SonoraAudioMeter.flush(
            sampleRateHz = 44_100,
            channelCount = 2,
            encoding = androidx.media3.common.C.ENCODING_PCM_16BIT
        )

        val frames = 1024
        val bassBuf = java.nio.ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val sample = (kotlin.math.sin(2.0 * kotlin.math.PI * 95.0 * i / 44_100.0) * 22_000.0).toInt().toShort()
            bassBuf.putShort(sample)
            bassBuf.putShort(sample)
        }
        bassBuf.flip()
        com.example.player.SonoraAudioMeter.handleBuffer(bassBuf)

        val bassSnapshot = FloatArray(6)
        assertTrue(com.example.player.SonoraAudioMeter.readSpectrumInto(isPlaying = true, bassSnapshot))
        assertTrue(
            "Expected 95 Hz bass (${bassSnapshot[1]}) > treble (${bassSnapshot[4]})",
            bassSnapshot[1] > bassSnapshot[4] * 1.4f
        )

        // Quiet passage right after peak should noticeably reduce amplitude (up-and-down bounce)
        repeat(6) {
            val quietBuf = java.nio.ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val sample = (kotlin.math.sin(2.0 * kotlin.math.PI * 95.0 * i / 44_100.0) * 1_400.0).toInt().toShort()
                quietBuf.putShort(sample)
                quietBuf.putShort(sample)
            }
            quietBuf.flip()
            com.example.player.SonoraAudioMeter.handleBuffer(quietBuf)
        }
        val quietAmp = com.example.player.SonoraAudioMeter.currentAmplitude(isPlaying = true)
        assertTrue(
            "Expected quiet passage amplitude ($quietAmp) < peak (${bassSnapshot[0]})",
            quietAmp < bassSnapshot[0] * 0.7f
        )

        // Reset and feed a crisp 5 kHz treble sine wave
        com.example.player.SonoraAudioMeter.reset()
        com.example.player.SonoraAudioMeter.flush(
            sampleRateHz = 44_100,
            channelCount = 2,
            encoding = androidx.media3.common.C.ENCODING_PCM_16BIT
        )
        val trebleBuf = java.nio.ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val sample = (kotlin.math.sin(2.0 * kotlin.math.PI * 5_000.0 * i / 44_100.0) * 20_000.0).toInt().toShort()
            trebleBuf.putShort(sample)
            trebleBuf.putShort(sample)
        }
        trebleBuf.flip()
        com.example.player.SonoraAudioMeter.handleBuffer(trebleBuf)

        val trebleSnapshot = FloatArray(6)
        assertTrue(com.example.player.SonoraAudioMeter.readSpectrumInto(isPlaying = true, trebleSnapshot))
        assertTrue(
            "Expected 5 kHz treble (${trebleSnapshot[4]}) > bass (${trebleSnapshot[1]})",
            trebleSnapshot[4] > trebleSnapshot[1] * 1.5f
        )
        assertFalse(com.example.player.SonoraAudioMeter.readSpectrumInto(isPlaying = false, trebleSnapshot))
    }

    @Test
    fun botBypassAudioResolver_evictCachedTrackStream_clearsDownloadFastCache() {
        val track = com.example.model.Track(
            id = "cache_evict_track_1",
            title = "Cache Evict Track",
            artistId = "a1",
            artistName = "Artist",
            streamUrl = "yt://evict123456",
            durationSeconds = 180,
            source = com.example.model.TrackSource.YOUTUBE_MUSIC
        )
        val stream = com.example.model.ResolvedAudioStream(
            url = "https://example.com/audio.m4a",
            resolvedVia = "TestEngine",
            audioCodecLabel = "M4A"
        )
        com.example.data.remote.BotBypassAudioResolver.putResolvedStreamCache(
            key = "v2|${track.id}|HIGH|AUTO",
            stream = stream
        )
        assertTrue(
            com.example.data.remote.BotBypassAudioResolver.findFastCachedDownloadCandidate(track).isNotEmpty()
        )

        com.example.data.remote.BotBypassAudioResolver.evictCachedTrackStream(track.id, "evict123456")
        assertTrue(
            com.example.data.remote.BotBypassAudioResolver.findFastCachedDownloadCandidate(track).isEmpty()
        )
    }

    @Test
    fun audioOffloadPolicy_disablesOffloadForSpeedPitchAndEq() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val engine = com.example.player.SonoraPlaybackEngine.getInstance(context)

        val neutralState = com.example.model.PlaybackState()
        assertFalse(engine.shouldDisableAudioOffload(neutralState))

        val fastSpeedState = neutralState.copy(playbackSpeed = 1.25f)
        assertTrue(engine.shouldDisableAudioOffload(fastSpeedState))

        val pitchedState = neutralState.copy(playbackPitch = 0.85f)
        assertTrue(engine.shouldDisableAudioOffload(pitchedState))

        val eqState = neutralState.copy(eqPreset = com.example.model.EqualizerPreset.BASS_BOOST)
        assertTrue(engine.shouldDisableAudioOffload(eqState))
    }
}



