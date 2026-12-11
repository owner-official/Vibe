package com.example.player

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.example.data.remote.NetworkModule
import java.util.concurrent.atomic.AtomicReference
import com.example.model.EqualizerPreset
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.ResolvedAudioStream
import com.example.model.ResolvedVideoStream
import com.example.model.SponsorSegment
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.TrackSource
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class SonoraPlaybackEngine private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _appCloseEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val appCloseEvents: SharedFlow<Unit> = _appCloseEvents.asSharedFlow()

    sealed interface EmbeddedVideoCommand {
        data object Play : EmbeddedVideoCommand
        data object Pause : EmbeddedVideoCommand
        data class SeekTo(val positionMs: Long) : EmbeddedVideoCommand
        data class SetSpeed(val speed: Float) : EmbeddedVideoCommand
        data class SetQuality(val youtubeQuality: String) : EmbeddedVideoCommand
    }

    private val _embeddedVideoCommands = MutableSharedFlow<EmbeddedVideoCommand>(extraBufferCapacity = 16)
    val embeddedVideoCommands: SharedFlow<EmbeddedVideoCommand> = _embeddedVideoCommands.asSharedFlow()

    @Volatile
    var isClosedByUser: Boolean = false
        private set

    fun clearClosedState() {
        isClosedByUser = false
    }

    var onTrackStarted: ((Track) -> Unit)? = null
    var onStreamFallbackNotice: ((String) -> Unit)? = null
    var streamUrlResolver: (suspend (Track, Int) -> ResolvedAudioStream)? = null
    var videoStreamResolver: (suspend (Track) -> ResolvedVideoStream?)? = null
    var sponsorBlockResolver: (suspend (Track) -> List<SponsorSegment>)? = null
    var lyricsResolver: (suspend (Track) -> TrackLyrics?)? = null
    var relatedTracksResolver: (suspend (Track) -> List<Track>)? = null

    private var equalizer: Equalizer? = null
    private var sleepTimerJob: Job? = null
    private var playJob: Job? = null
    private var videoSwitchJob: Job? = null
    private var auxJob: Job? = null
    private var radioAppendJob: Job? = null
    private var autoplayNext: Boolean = true
    private var sponsorBlockEnabled: Boolean = true
    private var radioAutoplayEnabled: Boolean = true
    private var preferredVideoQuality: VideoQualityPreference = VideoQualityPreference.P720
    private var originalQueue: List<Track> = emptyList()
    private val radioAppendedTrackIds = mutableSetOf<String>()
    private var currentAttemptStage: Int = 0
    private var currentResolvedStream: ResolvedAudioStream? = null
    private var currentResolvedVideo: ResolvedVideoStream? = null
    private var currentVideoTrackId: String? = null
    private var isPlayerLoadedWithVideoSource: Boolean = false
    private val triedVideoOptionIndices = mutableSetOf<Int>()
    private var sameStreamRetryCount: Int = 0
    private var bufferingStartedAtMs: Long = 0L
    private var lastStallCheckPositionMs: Long = -1L
    private var lastStallCheckBufferedMs: Long = -1L
    @Volatile
    private var lastSeekTargetMs: Long = 0L
    @Volatile
    private var lastSeekTimestampMs: Long = 0L
    private val skippedSegmentUuids = mutableSetOf<String>()
    private val activeStreamHeaders = AtomicReference<Map<String, String>>(emptyMap())

    private fun resolveRecoveryPositionMs(playerPosMs: Long, statePosMs: Long): Long {
        val recentSeek = if (System.currentTimeMillis() - lastSeekTimestampMs <= 20_000L && lastSeekTargetMs > 1_500L) {
            lastSeekTargetMs
        } else {
            0L
        }
        return maxOf(playerPosMs.coerceAtLeast(0L), statePosMs.coerceAtLeast(0L), recentSeek)
    }

    private val baseDataSourceFactory: DefaultDataSource.Factory by lazy {
        val mediaHttpClient = NetworkModule.rawHttpClient.newBuilder()
            .addInterceptor { chain ->
                val original = chain.request()
                val headers = activeStreamHeaders.get()
                val builder = original.newBuilder()
                var hasUa = original.header("User-Agent") != null
                headers.forEach { (k, v) ->
                    if (v.isNotBlank()) {
                        builder.header(k, v)
                        if (k.equals("User-Agent", ignoreCase = true)) {
                            hasUa = true
                        }
                    }
                }
                if (!hasUa) {
                    builder.header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
                    )
                }
                chain.proceed(builder.build())
            }
            .build()

        val okHttpFactory = OkHttpDataSource.Factory(mediaHttpClient)
        val chunkedHttpFactory = YouTubeChunkedDataSource.Factory(okHttpFactory)
        DefaultDataSource.Factory(appContext, chunkedHttpFactory)
    }

    private val mediaSourceFactory: DefaultMediaSourceFactory by lazy {
        DefaultMediaSourceFactory(baseDataSourceFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
    }

    val exoPlayer: ExoPlayer by lazy {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Rolling 1-minute progressive buffer:
        // Loads ~60 seconds ahead and pauses network fetching; after ~30 seconds of playback
        // (when buffered audio ahead drops to 30s), smoothly loads the next ~1-minute window.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                30_000, // minBufferMs (triggers next window when 30s remains buffered)
                60_000, // maxBufferMs (caps forward buffer at ~1 minute instead of full 3-min song)
                650,    // bufferForPlaybackMs (instant startup)
                1_800   // bufferForPlaybackAfterRebufferMs (smooth rebuffer cushion)
            )
            .setBackBuffer(15_000, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                addListener(playerListener)
            }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                ensureEqualizerAttached()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> {
                    if (bufferingStartedAtMs == 0L) {
                        bufferingStartedAtMs = System.currentTimeMillis()
                        lastStallCheckPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        lastStallCheckBufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
                    }
                    _state.update { it.copy(isBuffering = true, errorMessage = null) }
                }
                Player.STATE_READY -> {
                    bufferingStartedAtMs = 0L
                    lastStallCheckPositionMs = -1L
                    lastStallCheckBufferedMs = -1L
                    val currentTrack = _state.value.currentTrack
                    val expectedDurMs = (currentTrack?.durationSeconds ?: 0) * 1000L
                    val playerDur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L

                    // Guard against truncated ~1:31 audio streams when the full song is significantly longer
                    val activeMediaId = exoPlayer.currentMediaItem?.mediaId
                    if (currentTrack != null &&
                        activeMediaId == currentTrack.id &&
                        !_state.value.isVideoMode &&
                        !currentTrack.isLocal &&
                        currentTrack.source != TrackSource.LOCAL &&
                        expectedDurMs >= 130_000L &&
                        playerDur in 1_000L..105_000L &&
                        playerDur < (expectedDurMs * 68L / 100L) &&
                        currentAttemptStage < MAX_RECOVERY_STAGE
                    ) {
                        val activeIdx = _state.value.currentIndex
                        if (activeIdx in _state.value.queue.indices) {
                            val nextStage = currentAttemptStage + 1
                            currentAttemptStage = nextStage
                            Log.w("SonoraPlayer", "Detected truncated ${playerDur / 1000}s stream for '${currentTrack.title}' (expected ${expectedDurMs / 1000}s); switching to stage $nextStage")
                            loadAndPlayIndex(
                                index = activeIdx,
                                attemptStage = nextStage,
                                resumePositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                            )
                            return
                        }
                    }

                    val dur = playerDur.takeIf { it > 0L } ?: expectedDurMs
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            durationMs = dur,
                            bufferedPositionMs = exoPlayer.bufferedPosition.coerceAtLeast(0L),
                            errorMessage = null
                        )
                    }
                    ensureEqualizerAttached()
                }
                Player.STATE_ENDED -> {
                    bufferingStartedAtMs = 0L
                    val cur = _state.value
                    val activeTrack = cur.currentTrack
                    val activeMediaId = exoPlayer.currentMediaItem?.mediaId
                    if (activeTrack == null || (activeMediaId != null && activeMediaId != activeTrack.id)) {
                        return
                    }
                    val actualDurMs = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: cur.durationMs.takeIf { it > 0L }
                        ?: (activeTrack.durationSeconds * 1000L)
                    val endedPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)

                    // Guard against genuine premature mid-song EOF (audio-only mode)
                    if (!cur.isVideoMode &&
                        !activeTrack.isLocal &&
                        activeTrack.source != TrackSource.LOCAL &&
                        actualDurMs >= 90_000L &&
                        endedPosMs in 10_000L..(actualDurMs - 18_000L) &&
                        currentAttemptStage < MAX_RECOVERY_STAGE &&
                        cur.currentIndex in cur.queue.indices
                    ) {
                        val nextStage = currentAttemptStage + 1
                        currentAttemptStage = nextStage
                        Log.w("SonoraPlayer", "Premature EOF at ${endedPosMs / 1000}s for '${activeTrack.title}' (actual ${actualDurMs / 1000}s); recovering via stage $nextStage")
                        loadAndPlayIndex(
                            index = cur.currentIndex,
                            attemptStage = nextStage,
                            resumePositionMs = endedPosMs
                        )
                        return
                    }

                    _state.update { it.copy(isBuffering = false, isPlaying = false) }
                    when {
                        cur.sleepTimerEndOfTrack -> {
                            cancelSleepTimer()
                            exoPlayer.pause()
                        }
                        cur.repeatMode == RepeatMode.ONE -> {
                            exoPlayer.seekTo(0L)
                            exoPlayer.play()
                        }
                        cur.repeatMode == RepeatMode.ALL -> {
                            skipNext(fromAutoAdvance = true)
                        }
                        autoplayNext -> {
                            skipNext(fromAutoAdvance = true)
                        }
                    }
                }
                Player.STATE_IDLE -> {
                    bufferingStartedAtMs = 0L
                    _state.update { it.copy(isBuffering = false) }
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachEqualizer(audioSessionId)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                val pixelRatio = if (videoSize.pixelWidthHeightRatio > 0f) {
                    videoSize.pixelWidthHeightRatio
                } else {
                    1f
                }
                val ratio = (videoSize.width.toFloat() * pixelRatio) / videoSize.height.toFloat()
                if (ratio.isFinite() && ratio > 0.25f) {
                    _state.update {
                        it.copy(videoAspectRatio = ratio.coerceIn(0.50f, 2.35f))
                    }
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            bufferingStartedAtMs = 0L
            Log.w("SonoraPlayer", "Playback error (stage $currentAttemptStage, video=${_state.value.isVideoMode}): ${error.errorCodeName} - ${error.message}", error)
            val current = _state.value.currentTrack
            val activeIdx = _state.value.currentIndex
            val activeMediaId = exoPlayer.currentMediaItem?.mediaId
            if (current != null &&
                activeMediaId != null &&
                activeMediaId != current.id
            ) {
                // Ignore stale ExoPlayer error from a previously replaced track
                return
            }
            if (current != null &&
                !current.isLocal &&
                current.source != TrackSource.LOCAL &&
                activeIdx in _state.value.queue.indices
            ) {
                val savedPosMs = resolveRecoveryPositionMs(exoPlayer.currentPosition, _state.value.positionMs)

                // If currently in Video mode, try alternate quality options first, then cleanly fall back to Audio mode!
                if (_state.value.isVideoMode) {
                    val resolvedVideo = currentResolvedVideo
                    if (resolvedVideo != null && currentVideoTrackId == current.id) {
                        val nextOptionIdx = resolvedVideo.options.indices.firstOrNull { idx ->
                            idx !in triedVideoOptionIndices
                        }
                        if (nextOptionIdx != null) {
                            triedVideoOptionIndices.add(nextOptionIdx)
                            Log.i("SonoraPlayer", "Video option failed; trying quality index $nextOptionIdx for '${current.title}'")
                            _state.update {
                                it.copy(
                                    selectedVideoQualityIndex = nextOptionIdx,
                                    isBuffering = true,
                                    videoErrorMessage = null,
                                    errorMessage = null
                                )
                            }
                            prepareVideoOption(
                                track = current,
                                resolved = resolvedVideo,
                                optionIndex = nextOptionIdx,
                                resumePositionMs = savedPosMs,
                                autoPlay = true
                            )
                            return
                        }
                    }

                    // All native ExoPlayer video options failed — seamlessly promote to Official Embedded YouTube Player!
                    val fallbackVid = resolvedVideo?.videoId?.takeIf { it.length == 11 }
                    if (fallbackVid != null) {
                        Log.i("SonoraPlayer", "Native video CDN failed for '${current.title}'; switching seamlessly to Embedded YouTube Player")
                        val embedded = com.example.data.remote.YouTubeVideoClient.buildEmbeddedFallbackStream(
                            videoId = fallbackVid,
                            durationMs = resolvedVideo.durationMs.takeIf { it > 0L } ?: _state.value.durationMs,
                            aspectRatio = resolvedVideo.aspectRatio,
                            videoQuality = preferredVideoQuality
                        )
                        currentResolvedVideo = embedded
                        currentVideoTrackId = current.id
                        prepareVideoOption(
                            track = current,
                            resolved = embedded,
                            optionIndex = 0,
                            resumePositionMs = savedPosMs,
                            autoPlay = true
                        )
                        return
                    }

                    // No valid YouTube videoId — switch smoothly to Audio mode instead of stopping playback!
                    Log.w("SonoraPlayer", "All video streams failed for '${current.title}'; falling back to audio mode")
                    isPlayerLoadedWithVideoSource = false
                    _state.update {
                        it.copy(
                            isVideoMode = false,
                            isVideoLoading = false,
                            isEmbeddedVideoActive = false,
                            embeddedVideoId = null,
                            videoErrorMessage = "Video stream unavailable — switched to audio",
                            errorMessage = null
                        )
                    }
                    onStreamFallbackNotice?.invoke("Video stream unavailable — playing audio")
                    loadAndPlayIndex(
                        index = activeIdx,
                        attemptStage = 0,
                        resumePositionMs = savedPosMs
                    )
                    return
                }

                // First try seamlessly resuming the SAME stream URL at savedPosMs on a mid-song drop
                // before ever switching audio sources!
                val activeStream = currentResolvedStream
                if (savedPosMs > 3_000L && sameStreamRetryCount < 1 && activeStream != null) {
                    sameStreamRetryCount += 1
                    Log.i("SonoraPlayer", "Retrying same stream for '${current.title}' at ${savedPosMs}ms before switching sources")
                    playJob?.cancel()
                    playJob = scope.launch {
                        delay(350L)
                        if (isClosedByUser || _state.value.currentTrack?.id != current.id) return@launch
                        activeStreamHeaders.set(activeStream.requestHeaders)
                        val mediaItem = buildMediaItem(current, activeStream)
                        exoPlayer.setMediaItem(mediaItem)
                        exoPlayer.seekTo(savedPosMs)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                    return
                }

                if (currentAttemptStage < MAX_RECOVERY_STAGE) {
                    val nextStage = currentAttemptStage + 1
                    currentAttemptStage = nextStage
                    Log.i("SonoraPlayer", "Recovering '${current.title}' via stage $nextStage at ${savedPosMs}ms")
                    loadAndPlayIndex(
                        index = activeIdx,
                        attemptStage = nextStage,
                        resumePositionMs = savedPosMs
                    )
                    return
                }
            }
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "Audio stream interrupted (${error.errorCodeName}). Tap Play to retry or skip."
                )
            }
        }
    }

    init {
        startPositionTicker()
    }

    private fun startPositionTicker() {
        scope.launch {
            while (isActive) {
                val curState = _state.value
                val track = curState.currentTrack
                if (curState.isEmbeddedVideoActive) {
                    delay(400L)
                    continue
                }
                if (track != null && (exoPlayer.isPlaying || curState.isBuffering)) {
                    val rawPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val recentlySought = (System.currentTimeMillis() - lastSeekTimestampMs) <= 1_800L && lastSeekTargetMs > 1_500L
                    val pos = if (recentlySought && exoPlayer.playbackState == Player.STATE_BUFFERING && rawPos < 1_200L) {
                        lastSeekTargetMs
                    } else {
                        rawPos
                    }
                    val bufferedPos = exoPlayer.bufferedPosition.coerceAtLeast(pos)
                    val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: (track.durationSeconds * 1000L)
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            bufferedPositionMs = bufferedPos,
                            durationMs = dur
                        )
                    }

                    // Smart Buffer-Aware Stall Watchdog:
                    // NEVER kills a stream mid-song while bytes are actively downloading (`bufferedPos` advancing)!
                    // Only recovers when completely frozen with zero buffered progress past generous thresholds.
                    if (exoPlayer.playbackState == Player.STATE_BUFFERING &&
                        exoPlayer.playWhenReady &&
                        !track.isLocal &&
                        track.source != TrackSource.LOCAL &&
                        playJob?.isActive != true &&
                        videoSwitchJob?.isActive != true
                    ) {
                        val now = System.currentTimeMillis()
                        val stallThresholdMs = if (pos <= 1_500L) {
                            INITIAL_STARTUP_STALL_TIMEOUT_MS
                        } else {
                            BUFFERING_STALL_TIMEOUT_MS
                        }
                        val isActivelyDownloading = lastStallCheckBufferedMs >= 0L &&
                            bufferedPos > lastStallCheckBufferedMs + 500L
                        if (bufferingStartedAtMs == 0L || pos != lastStallCheckPositionMs || isActivelyDownloading) {
                            bufferingStartedAtMs = now
                            lastStallCheckPositionMs = pos
                            lastStallCheckBufferedMs = bufferedPos
                        } else if (now - bufferingStartedAtMs >= stallThresholdMs &&
                            curState.currentIndex in curState.queue.indices
                        ) {
                            bufferingStartedAtMs = 0L
                            lastStallCheckBufferedMs = -1L

                            // In Video mode, NEVER kick the user back to Audio mode on a stall!
                            // Step to the next untried quality option or Embedded YouTube fallback instead.
                            if (curState.isVideoMode) {
                                val resolvedVideo = currentResolvedVideo
                                if (resolvedVideo != null && currentVideoTrackId == track.id) {
                                    val nextOptIdx = resolvedVideo.options.indices.firstOrNull { it !in triedVideoOptionIndices }
                                    if (nextOptIdx != null) {
                                        triedVideoOptionIndices.add(nextOptIdx)
                                        Log.w("SonoraPlayer", "Video stall at ${pos / 1000}s; switching to option $nextOptIdx for '${track.title}'")
                                        _state.update { it.copy(selectedVideoQualityIndex = nextOptIdx, isBuffering = true) }
                                        prepareVideoOption(
                                            track = track,
                                            resolved = resolvedVideo,
                                            optionIndex = nextOptIdx,
                                            resumePositionMs = pos,
                                            autoPlay = true
                                        )
                                    } else if (resolvedVideo.videoId.length == 11 && !resolvedVideo.isEmbeddedFallback) {
                                        Log.w("SonoraPlayer", "Native video stalled across all options; promoting '${track.title}' to Embedded Player")
                                        val embedded = com.example.data.remote.YouTubeVideoClient.buildEmbeddedFallbackStream(
                                            videoId = resolvedVideo.videoId,
                                            durationMs = resolvedVideo.durationMs.takeIf { it > 0L } ?: curState.durationMs,
                                            aspectRatio = resolvedVideo.aspectRatio,
                                            videoQuality = preferredVideoQuality
                                        )
                                        currentResolvedVideo = embedded
                                        currentVideoTrackId = track.id
                                        prepareVideoOption(
                                            track = track,
                                            resolved = embedded,
                                            optionIndex = 0,
                                            resumePositionMs = pos,
                                            autoPlay = true
                                        )
                                    }
                                }
                            } else if (currentAttemptStage < MAX_RECOVERY_STAGE) {
                                val nextStage = currentAttemptStage + 1
                                currentAttemptStage = nextStage
                                Log.w("SonoraPlayer", "True stall (>${stallThresholdMs}ms with 0 buffer progress) at ${pos / 1000}s for '${track.title}'; recovering via stage $nextStage")
                                loadAndPlayIndex(
                                    index = curState.currentIndex,
                                    attemptStage = nextStage,
                                    resumePositionMs = pos
                                )
                            }
                        }
                    } else {
                        bufferingStartedAtMs = 0L
                        lastStallCheckBufferedMs = -1L
                    }

                    // LibreTube SponsorBlock live auto-skip
                    if (sponsorBlockEnabled && exoPlayer.isPlaying && curState.sponsorSegments.isNotEmpty()) {
                        val hit = curState.sponsorSegments.firstOrNull { seg ->
                            !skippedSegmentUuids.contains(seg.uuid) &&
                                pos >= seg.startMs &&
                                pos < seg.endMs - 400L
                        }
                        if (hit != null) {
                            skippedSegmentUuids.add(hit.uuid)
                            val targetMs = if (dur > 0L && hit.endMs >= dur - 800L) dur else hit.endMs
                            exoPlayer.seekTo(targetMs)
                            _state.update { it.copy(positionMs = targetMs) }
                            onStreamFallbackNotice?.invoke("SponsorBlock skipped ${hit.displayLabel}")
                        }
                    }
                    delay(260L)
                } else {
                    delay(550L)
                }
            }
        }
    }

    fun setAutoplayNext(enabled: Boolean) {
        autoplayNext = enabled
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        sponsorBlockEnabled = enabled
    }

    fun setRadioAutoplayEnabled(enabled: Boolean) {
        radioAutoplayEnabled = enabled
    }

    /**
     * Applies the user's Settings -> Video Stream Quality preference to both Media3 ExoPlayer
     * track selection constraints (for LibreTube DASH/HLS ABR) AND the active video option!
     */
    fun setVideoQualityPreference(quality: VideoQualityPreference) {
        val changed = preferredVideoQuality != quality
        preferredVideoQuality = quality
        _state.update { it.copy(preferredVideoQuality = quality) }

        applyVideoQualityTrackConstraints(quality, videoDisabled = !_state.value.isVideoMode)

        if (!changed) return
        val cur = _state.value
        if (!cur.isVideoMode) return

        if (cur.isEmbeddedVideoActive) {
            _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.SetQuality(quality.youtubeEmbedQuality))
            return
        }

        val resolved = currentResolvedVideo ?: return
        val track = cur.currentTrack ?: return
        if (currentVideoTrackId != track.id || resolved.options.isEmpty()) return

        val desiredIdx = LibreTubeDashHelper.selectOptionIndexForQuality(resolved.options, quality)
        if (desiredIdx != cur.selectedVideoQualityIndex) {
            selectVideoQuality(desiredIdx)
        }
    }

    private fun applyVideoQualityTrackConstraints(
        quality: VideoQualityPreference,
        videoDisabled: Boolean
    ) {
        runCatching {
            val builder = exoPlayer.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, videoDisabled)
            if (quality == VideoQualityPreference.AUTO) {
                builder.clearVideoSizeConstraints()
            } else {
                // Allow both 16:9 landscape and 9:16 portrait videos up to the selected resolution tier
                val maxLongSide = (quality.maxHeight * 16) / 9 + 64
                builder.setMaxVideoSize(maxLongSide, quality.maxHeight)
            }
            exoPlayer.trackSelectionParameters = builder.build()
        }
    }

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceLabel: String = "Queue",
        shuffle: Boolean = false,
        startInVideoMode: Boolean = false
    ) {
        if (tracks.isEmpty()) return
        isClosedByUser = false
        videoSwitchJob?.cancel()
        radioAppendJob?.cancel()
        radioAppendedTrackIds.clear()
        originalQueue = tracks
        val safeStart = startIndex.coerceIn(0, tracks.lastIndex)
        val queueToUse = if (shuffle) {
            val first = tracks[safeStart]
            val rest = tracks.filterIndexed { idx, _ -> idx != safeStart }.shuffled()
            listOf(first) + rest
        } else {
            tracks
        }
        val activeIndex = if (shuffle) 0 else safeStart
        _state.update {
            it.copy(
                queue = queueToUse,
                currentIndex = activeIndex,
                shuffleEnabled = shuffle,
                playbackSourceLabel = sourceLabel,
                isVideoMode = startInVideoMode && !queueToUse[activeIndex].isLocal,
                isVideoLoading = startInVideoMode && !queueToUse[activeIndex].isLocal,
                videoQualityOptions = emptyList(),
                selectedVideoQualityIndex = 0,
                videoErrorMessage = null,
                errorMessage = null
            )
        }
        loadAndPlayIndex(activeIndex)
    }

    fun playVideoQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceLabel: String = "Videos"
    ) {
        playQueue(
            tracks = tracks,
            startIndex = startIndex,
            sourceLabel = sourceLabel,
            shuffle = false,
            startInVideoMode = true
        )
    }

    /**
     * Switches the currently playing song seamlessly between Song (audio-only) and Video mode
     * inside the main player frame while preserving exact playback position.
     */
    fun setVideoMode(enabled: Boolean) {
        val cur = _state.value
        val track = cur.currentTrack ?: return
        if (track.isLocal) {
            if (enabled) onStreamFallbackNotice?.invoke("Video mode is unavailable for local audio files")
            return
        }
        if (cur.isVideoMode == enabled && (!enabled || ((isPlayerLoadedWithVideoSource || cur.isEmbeddedVideoActive) && !cur.isVideoLoading))) {
            return
        }

        videoSwitchJob?.cancel()
        val wasEmbedded = cur.isEmbeddedVideoActive
        val resumePos = if (wasEmbedded) cur.positionMs else exoPlayer.currentPosition.coerceAtLeast(cur.positionMs)
        val shouldPlay = if (wasEmbedded) cur.isPlaying else (exoPlayer.playWhenReady || cur.isPlaying || exoPlayer.playbackState == Player.STATE_BUFFERING)

        if (!enabled) {
            val resolvedVid = currentResolvedVideo
            if (resolvedVid != null) {
                com.example.data.remote.BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(resolvedVid)
                if (currentResolvedStream == null && !resolvedVid.isEmbeddedFallback &&
                    !resolvedVid.audioOnlyUrl.isNullOrBlank() &&
                    resolvedVid.audioOnlyUrl.startsWith("http", ignoreCase = true)
                ) {
                    currentResolvedStream = ResolvedAudioStream(
                        url = resolvedVid.audioOnlyUrl,
                        resolvedVia = resolvedVid.resolvedVia.ifBlank { "Video Audio" },
                        audioCodecLabel = resolvedVid.audioCodecLabel.ifBlank { "M4A" },
                        requestHeaders = resolvedVid.requestHeaders,
                        durationMs = resolvedVid.durationMs
                    )
                }
            }
            val restoredAudioBadge = currentResolvedStream?.let { s ->
                buildString {
                    if (s.audioCodecLabel.isNotBlank()) append(s.audioCodecLabel)
                    if (s.bitrateKbps > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("${s.bitrateKbps}kbps")
                    }
                }
            } ?: resolvedVid?.audioCodecLabel?.ifBlank { "Audio" } ?: ""
            _state.update {
                it.copy(
                    isVideoMode = false,
                    isVideoLoading = false,
                    isEmbeddedVideoActive = false,
                    embeddedVideoId = null,
                    audioCodecBadge = if (wasEmbedded) it.audioCodecBadge else restoredAudioBadge,
                    videoErrorMessage = null
                )
            }
            // Disable video track decoding immediately so audio keeps playing at the exact millisecond with zero stutter!
            runCatching {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
            }
            if (wasEmbedded || exoPlayer.playbackState == Player.STATE_IDLE || cur.errorMessage != null) {
                loadAndPlayIndex(
                    index = cur.currentIndex.coerceAtLeast(0),
                    attemptStage = 0,
                    resumePositionMs = resumePos
                )
            }
            return
        }

        // Switching TO Video mode
        val cachedVideo = currentResolvedVideo
        if (cachedVideo != null && currentVideoTrackId == track.id && cachedVideo.options.isNotEmpty()) {
            val safeIdx = cur.selectedVideoQualityIndex.coerceIn(0, cachedVideo.options.lastIndex)
            if (cachedVideo.isEmbeddedFallback) {
                prepareVideoOption(
                    track = track,
                    resolved = cachedVideo,
                    optionIndex = 0,
                    resumePositionMs = resumePos,
                    autoPlay = shouldPlay
                )
                return
            }
            _state.update {
                it.copy(
                    isVideoMode = true,
                    isVideoLoading = false,
                    isEmbeddedVideoActive = false,
                    embeddedVideoId = null,
                    videoAspectRatio = cachedVideo.aspectRatio,
                    videoQualityOptions = cachedVideo.options,
                    videoErrorMessage = null
                )
            }
            runCatching {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                    .build()
            }
            if (!isPlayerLoadedWithVideoSource) {
                triedVideoOptionIndices.clear()
                triedVideoOptionIndices.add(safeIdx)
                prepareVideoOption(
                    track = track,
                    resolved = cachedVideo,
                    optionIndex = safeIdx,
                    resumePositionMs = resumePos,
                    autoPlay = shouldPlay
                )
            }
            return
        }

        _state.update {
            it.copy(
                isVideoMode = true,
                isVideoLoading = true,
                isEmbeddedVideoActive = false,
                embeddedVideoId = null,
                videoErrorMessage = null
            )
        }

        videoSwitchJob = scope.launch {
            val resolved = runCatching { videoStreamResolver?.invoke(track) }.getOrNull()
            if (isClosedByUser || _state.value.currentTrack?.id != track.id || !_state.value.isVideoMode) {
                return@launch
            }
            if (resolved == null || resolved.options.isEmpty()) {
                _state.update {
                    it.copy(
                        isVideoMode = false,
                        isVideoLoading = false,
                        isEmbeddedVideoActive = false,
                        embeddedVideoId = null,
                        videoErrorMessage = "No video available for this track"
                    )
                }
                onStreamFallbackNotice?.invoke("Video unavailable for this song — continuing audio")
                return@launch
            }

            currentResolvedVideo = resolved
            currentVideoTrackId = track.id
            val startOpt = resolved.defaultOptionIndex.coerceIn(0, resolved.options.lastIndex)
            triedVideoOptionIndices.clear()
            triedVideoOptionIndices.add(startOpt)

            val livePos = exoPlayer.currentPosition.coerceAtLeast(resumePos)
            val livePlay = exoPlayer.playWhenReady || _state.value.isPlaying || shouldPlay

            _state.update {
                it.copy(
                    isVideoMode = true,
                    isVideoLoading = false,
                    videoAspectRatio = resolved.aspectRatio,
                    videoQualityOptions = resolved.options,
                    selectedVideoQualityIndex = startOpt,
                    videoErrorMessage = null,
                    errorMessage = null
                )
            }
            prepareVideoOption(
                track = track,
                resolved = resolved,
                optionIndex = startOpt,
                resumePositionMs = livePos,
                autoPlay = livePlay
            )
        }
    }

    fun selectVideoQuality(optionIndex: Int) {
        val cur = _state.value
        val track = cur.currentTrack ?: return
        val resolved = currentResolvedVideo ?: return
        if (resolved.isEmbeddedFallback) return
        if (optionIndex !in resolved.options.indices) return
        if (optionIndex == cur.selectedVideoQualityIndex && isPlayerLoadedWithVideoSource) return

        val resumePos = exoPlayer.currentPosition.coerceAtLeast(cur.positionMs)
        val shouldPlay = exoPlayer.playWhenReady || cur.isPlaying
        triedVideoOptionIndices.add(optionIndex)
        _state.update {
            it.copy(
                selectedVideoQualityIndex = optionIndex,
                isBuffering = true,
                videoErrorMessage = null
            )
        }
        prepareVideoOption(
            track = track,
            resolved = resolved,
            optionIndex = optionIndex,
            resumePositionMs = resumePos,
            autoPlay = shouldPlay
        )
    }

    /**
     * Called by the Official Embedded YouTube WebView Engine to keep playback state,
     * scrubber progress, aspect ratio, and auto-advance 100% synchronized.
     */
    fun onEmbeddedVideoProgress(
        videoId: String,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        isBuffering: Boolean
    ) {
        val cur = _state.value
        if (!cur.isEmbeddedVideoActive || cur.embeddedVideoId != videoId) return
        val recentlySought = (System.currentTimeMillis() - lastSeekTimestampMs) <= 2_400L && lastSeekTargetMs > 2_500L
        val effectivePos = if (recentlySought && positionMs < 1_500L) {
            lastSeekTargetMs
        } else {
            positionMs.coerceAtLeast(0L)
        }
        val bestDur = when {
            durationMs > 1_000L -> durationMs
            cur.durationMs > 0L -> cur.durationMs
            else -> (cur.currentTrack?.durationSeconds ?: 0) * 1000L
        }
        _state.update {
            it.copy(
                positionMs = effectivePos,
                bufferedPositionMs = effectivePos,
                durationMs = bestDur,
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                isVideoLoading = false,
                errorMessage = null,
                videoErrorMessage = null
            )
        }
    }

    fun onEmbeddedVideoAspectRatio(videoId: String, ratio: Float) {
        val cur = _state.value
        if (!cur.isEmbeddedVideoActive || cur.embeddedVideoId != videoId) return
        if (ratio.isFinite() && ratio > 0.25f) {
            _state.update { it.copy(videoAspectRatio = ratio.coerceIn(0.50f, 2.35f)) }
        }
    }

    fun onEmbeddedVideoEnded(videoId: String) {
        val cur = _state.value
        if (!cur.isEmbeddedVideoActive || cur.embeddedVideoId != videoId) return
        _state.update { it.copy(isPlaying = false, isBuffering = false) }
        when {
            cur.sleepTimerEndOfTrack -> {
                cancelSleepTimer()
                _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Pause)
            }
            cur.repeatMode == RepeatMode.ONE -> {
                _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.SeekTo(0L))
                _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Play)
            }
            cur.repeatMode == RepeatMode.ALL -> {
                skipNext(fromAutoAdvance = true)
            }
            autoplayNext -> {
                skipNext(fromAutoAdvance = true)
            }
        }
    }

    private fun prepareVideoOption(
        track: Track,
        resolved: ResolvedVideoStream,
        optionIndex: Int,
        resumePositionMs: Long,
        autoPlay: Boolean
    ) {
        if (resolved.isEmbeddedFallback) {
            // Stop ExoPlayer audio cleanly so the Embedded YouTube WebView owns both video & audio with zero echo!
            runCatching {
                exoPlayer.playWhenReady = false
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
            bufferingStartedAtMs = 0L
            lastStallCheckPositionMs = -1L
            lastStallCheckBufferedMs = -1L
            isPlayerLoadedWithVideoSource = false
            _state.update { cur ->
                val bestDur = when {
                    resolved.durationMs > 0L -> resolved.durationMs
                    cur.durationMs > 0L -> cur.durationMs
                    else -> track.durationSeconds * 1000L
                }
                cur.copy(
                    isVideoMode = true,
                    isVideoLoading = false,
                    isEmbeddedVideoActive = true,
                    embeddedVideoId = resolved.videoId,
                    videoAspectRatio = resolved.aspectRatio.coerceIn(0.50f, 2.35f),
                    videoQualityOptions = resolved.options,
                    selectedVideoQualityIndex = 0,
                    positionMs = resumePositionMs.coerceAtLeast(0L),
                    durationMs = bestDur,
                    isPlaying = autoPlay,
                    isBuffering = true,
                    audioCodecBadge = "YouTube HD",
                    videoErrorMessage = null,
                    errorMessage = null
                )
            }
            return
        }

        val option = resolved.options.getOrNull(optionIndex) ?: return
        com.example.data.remote.BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(resolved)
        ensureMediaSessionConnected()

        exoPlayer.stop()
        bufferingStartedAtMs = 0L
        lastStallCheckPositionMs = -1L
        lastStallCheckBufferedMs = -1L
        isPlayerLoadedWithVideoSource = true
        activeStreamHeaders.set(resolved.requestHeaders)

        applyVideoQualityTrackConstraints(preferredVideoQuality, videoDisabled = false)

        val metadata = buildMediaMetadata(track)
        val dashXml = option.dashManifestXml
        val dashManifest = if (option.isDash && !dashXml.isNullOrBlank()) {
            LibreTubeDashHelper.parseDashManifest(dashXml)
        } else {
            null
        }

        val startPos = resumePositionMs.coerceAtLeast(0L)
        if (dashManifest != null) {
            // LibreTube-style native MPEG-DASH MediaSource with in-memory synthesized MPD!
            val dashSource = DashMediaSource.Factory(baseDataSourceFactory)
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
                .createMediaSource(dashManifest)
            exoPlayer.setMediaSource(dashSource, startPos)
        } else {
            val videoItemBuilder = MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(Uri.parse(option.videoUrl))
                .setMediaMetadata(metadata)
            if (option.isHls) {
                videoItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            val videoItem = videoItemBuilder.build()

            if (!option.audioUrl.isNullOrBlank()) {
                val videoSource = mediaSourceFactory.createMediaSource(videoItem)
                val audioSource = mediaSourceFactory.createMediaSource(
                    MediaItem.Builder().setUri(Uri.parse(option.audioUrl)).build()
                )
                exoPlayer.setMediaSource(MergingMediaSource(true, videoSource, audioSource), startPos)
            } else {
                exoPlayer.setMediaItem(videoItem, startPos)
            }
        }

        exoPlayer.playbackParameters = PlaybackParameters(
            _state.value.playbackSpeed,
            _state.value.playbackPitch
        )
        exoPlayer.prepare()
        exoPlayer.playWhenReady = autoPlay

        _state.update { cur ->
            val bestDur = when {
                resolved.durationMs > 0L -> resolved.durationMs
                cur.durationMs > 0L -> cur.durationMs
                else -> track.durationSeconds * 1000L
            }
            cur.copy(
                positionMs = startPos,
                bufferedPositionMs = startPos,
                durationMs = bestDur,
                audioCodecBadge = option.label,
                isVideoLoading = false,
                isEmbeddedVideoActive = false,
                embeddedVideoId = null,
                videoAspectRatio = resolved.aspectRatio.coerceIn(0.42f, 2.50f),
                errorMessage = null
            )
        }
    }

    fun playSingleTrack(track: Track, sourceLabel: String = "Now Playing") {
        val currentQueue = _state.value.queue
        val existingIdx = currentQueue.indexOfFirst { it.id == track.id }
        if (existingIdx >= 0) {
            skipToIndex(existingIdx)
        } else {
            playQueue(listOf(track), 0, sourceLabel)
        }
    }

    fun playNext(track: Track) {
        val cur = _state.value
        if (cur.queue.isEmpty() || cur.currentIndex < 0) {
            playSingleTrack(track)
            return
        }
        val mutable = cur.queue.toMutableList()
        val insertAt = (cur.currentIndex + 1).coerceAtMost(mutable.size)
        mutable.add(insertAt, track)
        _state.update { it.copy(queue = mutable) }
    }

    fun addToQueue(track: Track) {
        val cur = _state.value
        if (cur.queue.isEmpty() || cur.currentIndex < 0) {
            playSingleTrack(track)
            return
        }
        radioAppendedTrackIds.remove(track.id)
        originalQueue = originalQueue + track
        _state.update { it.copy(queue = cur.queue + track) }
    }

    /**
     * If the user adds a song to a local playlist while that same playlist is currently playing,
     * include the new track directly in the active playlist loop (without triggering radio fetch).
     */
    fun appendTrackIfPlayingSource(playlistName: String, track: Track) {
        val cur = _state.value
        if (cur.queue.isEmpty() || !cur.playbackSourceLabel.equals(playlistName, ignoreCase = true)) return
        if (cur.queue.any { it.id == track.id }) return
        radioAppendedTrackIds.remove(track.id)
        originalQueue = originalQueue + track
        _state.update { it.copy(queue = it.queue + track) }
    }

    fun removeFromQueue(index: Int) {
        val cur = _state.value
        if (index !in cur.queue.indices) return
        val mutable = cur.queue.toMutableList()
        mutable.removeAt(index)
        if (mutable.isEmpty()) {
            stopAndClear()
            return
        }
        val newIndex = when {
            index < cur.currentIndex -> cur.currentIndex - 1
            index == cur.currentIndex -> {
                val clamped = cur.currentIndex.coerceAtMost(mutable.lastIndex)
                _state.update { it.copy(queue = mutable, currentIndex = clamped) }
                loadAndPlayIndex(clamped)
                return
            }
            else -> cur.currentIndex
        }
        _state.update { it.copy(queue = mutable, currentIndex = newIndex) }
    }

    fun clearUpcomingQueue() {
        val cur = _state.value
        val active = cur.currentTrack ?: return
        _state.update { it.copy(queue = listOf(active), currentIndex = 0) }
    }

    fun skipToIndex(index: Int) {
        val cur = _state.value
        if (index !in cur.queue.indices) return
        _state.update { it.copy(currentIndex = index, errorMessage = null) }
        loadAndPlayIndex(index)
    }

    fun togglePlayPause() {
        val cur = _state.value
        if (cur.currentTrack == null) return
        if (cur.isEmbeddedVideoActive) {
            if (cur.isPlaying) {
                _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Pause)
                _state.update { it.copy(isPlaying = false) }
            } else {
                _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Play)
                _state.update { it.copy(isPlaying = true) }
            }
            return
        }
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.playbackState == Player.STATE_IDLE || cur.errorMessage != null) {
                loadAndPlayIndex(cur.currentIndex.coerceAtLeast(0))
            } else {
                if (exoPlayer.playbackState == Player.STATE_ENDED) {
                    exoPlayer.seekTo(0L)
                }
                exoPlayer.play()
            }
        }
    }

    fun pause() {
        if (_state.value.isEmbeddedVideoActive) {
            _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Pause)
            _state.update { it.copy(isPlaying = false) }
            return
        }
        if (exoPlayer.isPlaying || exoPlayer.playWhenReady) {
            exoPlayer.pause()
        }
    }

    fun skipNext(fromAutoAdvance: Boolean = false) {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val nextIndex = cur.currentIndex + 1
        when {
            nextIndex in cur.queue.indices -> {
                _state.update { it.copy(currentIndex = nextIndex, errorMessage = null) }
                loadAndPlayIndex(nextIndex)
            }
            cur.repeatMode == RepeatMode.ALL || !fromAutoAdvance -> {
                _state.update { it.copy(currentIndex = 0, errorMessage = null) }
                loadAndPlayIndex(0)
            }
            else -> {
                if (cur.isEmbeddedVideoActive) {
                    _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.Pause)
                    _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.SeekTo(0L))
                } else {
                    exoPlayer.pause()
                    exoPlayer.seekTo(0L)
                }
                _state.update { it.copy(isPlaying = false, positionMs = 0L) }
            }
        }
    }

    fun skipPrevious() {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val activePos = if (cur.isEmbeddedVideoActive) cur.positionMs else exoPlayer.currentPosition
        if (activePos > 3_500L) {
            seekTo(0L)
            return
        }
        val prevIndex = if (cur.currentIndex > 0) cur.currentIndex - 1 else cur.queue.lastIndex
        _state.update { it.copy(currentIndex = prevIndex, errorMessage = null) }
        loadAndPlayIndex(prevIndex)
    }

    fun seekTo(positionMs: Long) {
        val cur = _state.value
        val dur = cur.durationMs.takeIf { it > 0L }
            ?: ((cur.currentTrack?.durationSeconds ?: 0).toLong() * 1000L)
        val maxSeek = if (dur > 4_000L) (dur - 1_200L).coerceAtLeast(0L) else dur.coerceAtLeast(0L)
        val clamped = if (maxSeek > 0L) positionMs.coerceIn(0L, maxSeek) else positionMs.coerceAtLeast(0L)
        lastSeekTargetMs = clamped
        lastSeekTimestampMs = System.currentTimeMillis()
        bufferingStartedAtMs = 0L
        if (cur.isEmbeddedVideoActive) {
            _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.SeekTo(clamped))
        } else {
            exoPlayer.seekTo(clamped)
        }
        _state.update { it.copy(positionMs = clamped) }
    }

    fun seekRelative(deltaMs: Long) {
        val cur = _state.value
        val basePos = if (cur.isEmbeddedVideoActive) cur.positionMs else exoPlayer.currentPosition
        val target = (basePos + deltaMs).coerceIn(0L, cur.durationMs.coerceAtLeast(0L))
        seekTo(target)
    }

    fun toggleShuffle() {
        val cur = _state.value
        val newShuffle = !cur.shuffleEnabled
        val currentTrack = cur.currentTrack
        if (cur.queue.size <= 1 || currentTrack == null) {
            _state.update { it.copy(shuffleEnabled = newShuffle) }
            return
        }
        val newQueue = if (newShuffle) {
            val rest = cur.queue.filterIndexed { idx, _ -> idx != cur.currentIndex }.shuffled()
            listOf(currentTrack) + rest
        } else {
            originalQueue.ifEmpty { cur.queue }
        }
        val newIndex = newQueue.indexOfFirst { it.id == currentTrack.id }.coerceAtLeast(0)
        _state.update {
            it.copy(
                shuffleEnabled = newShuffle,
                queue = newQueue,
                currentIndex = newIndex
            )
        }
    }

    fun cycleRepeatMode() {
        val cur = _state.value
        val next = when (cur.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        if (next == RepeatMode.ALL || next == RepeatMode.ONE) {
            // Cancel any in-flight upcoming radio fetch and strip previously auto-appended radio tracks
            // so Repeat All strictly loops ONLY the user's playlist/queue tracks.
            radioAppendJob?.cancel()
            if (radioAppendedTrackIds.isNotEmpty()) {
                val activeTrackId = cur.currentTrack?.id
                val cleanedQueue = cur.queue.filter { t ->
                    t.id !in radioAppendedTrackIds || t.id == activeTrackId
                }.ifEmpty { cur.queue }
                radioAppendedTrackIds.clear()
                val newIdx = cleanedQueue.indexOfFirst { it.id == activeTrackId }
                    .takeIf { it >= 0 } ?: cur.currentIndex.coerceIn(0, cleanedQueue.lastIndex.coerceAtLeast(0))
                _state.update {
                    it.copy(
                        repeatMode = next,
                        queue = cleanedQueue,
                        currentIndex = newIdx
                    )
                }
                return
            }
        }
        _state.update { it.copy(repeatMode = next) }
    }

    fun setPlaybackParameters(speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.5f, 2.0f)
        val p = pitch.coerceIn(0.5f, 2.0f)
        exoPlayer.playbackParameters = PlaybackParameters(s, p)
        if (_state.value.isEmbeddedVideoActive) {
            _embeddedVideoCommands.tryEmit(EmbeddedVideoCommand.SetSpeed(s))
        }
        _state.update { it.copy(playbackSpeed = s, playbackPitch = p) }
    }

    fun applyEqualizerPreset(preset: EqualizerPreset) {
        _state.update { it.copy(eqPreset = preset, eqBands = preset.bandGainsDb) }
        applyBandLevelsToAudioFx(preset.bandGainsDb)
    }

    fun setEqualizerBand(bandIndex: Int, gainDb: Float) {
        val currentBands = _state.value.eqBands.toMutableList()
        if (bandIndex !in currentBands.indices) return
        currentBands[bandIndex] = gainDb.coerceIn(-10f, 10f)
        _state.update { it.copy(eqBands = currentBands) }
        applyBandLevelsToAudioFx(currentBands)
    }

    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        val totalMs = minutes * 60_000L
        _state.update { it.copy(sleepTimerRemainingMs = totalMs, sleepTimerEndOfTrack = false) }
        sleepTimerJob = scope.launch {
            var remaining = totalMs
            while (remaining > 0L && isActive) {
                delay(1_000L)
                remaining = (remaining - 1_000L).coerceAtLeast(0L)
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            if (isActive) {
                pause()
                _state.update { it.copy(sleepTimerRemainingMs = 0L, isPlaying = false) }
            }
        }
    }

    fun setSleepTimerEndOfTrack() {
        cancelSleepTimer()
        _state.update { it.copy(sleepTimerEndOfTrack = true, sleepTimerRemainingMs = 0L) }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _state.update { it.copy(sleepTimerRemainingMs = 0L, sleepTimerEndOfTrack = false) }
    }

    fun stopAndClear(stopService: Boolean = true) {
        playJob?.cancel()
        playJob = null
        videoSwitchJob?.cancel()
        videoSwitchJob = null
        auxJob?.cancel()
        auxJob = null
        radioAppendJob?.cancel()
        radioAppendJob = null
        cancelSleepTimer()
        bufferingStartedAtMs = 0L
        lastStallCheckPositionMs = -1L
        lastStallCheckBufferedMs = -1L
        lastSeekTargetMs = 0L
        lastSeekTimestampMs = 0L
        currentResolvedStream = null
        currentResolvedVideo = null
        currentVideoTrackId = null
        isPlayerLoadedWithVideoSource = false
        triedVideoOptionIndices.clear()
        sameStreamRetryCount = 0
        activeStreamHeaders.set(emptyMap())
        runCatching {
            exoPlayer.playWhenReady = false
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
        }
        _state.update {
            PlaybackState(
                playbackSpeed = it.playbackSpeed,
                playbackPitch = it.playbackPitch,
                eqPreset = it.eqPreset,
                eqBands = it.eqBands,
                preferredVideoQuality = it.preferredVideoQuality
            )
        }
        releaseMediaController()
        if (stopService) {
            stopPlaybackServiceAndNotification()
        }
    }

    /**
     * Permanently stops playback, tears down the foreground MediaSessionService + notification,
     * and notifies MainActivity to close the app so the notification cannot return.
     */
    fun shutdownAndCloseApp() {
        isClosedByUser = true
        stopAndClear(stopService = true)
        _appCloseEvents.tryEmit(Unit)
    }

    private fun releaseMediaController() {
        val existing = controllerFuture
        controllerFuture = null
        if (existing != null) {
            runCatching {
                androidx.media3.session.MediaController.releaseFuture(existing)
            }
        }
    }

    private fun stopPlaybackServiceAndNotification() {
        runCatching {
            appContext.stopService(Intent(appContext, SonoraPlaybackService::class.java))
        }
        runCatching {
            val nm = appContext.getSystemService(NotificationManager::class.java)
            nm?.cancel(SonoraPlaybackService.NOTIFICATION_ID)
        }
    }

    fun startRadioFromTrack(seedTrack: Track, initialRelated: List<Track> = emptyList()) {
        val radioList = (listOf(seedTrack) + initialRelated.filter { it.id != seedTrack.id }).distinctBy { it.id }
        playQueue(radioList, 0, "Radio · ${seedTrack.title}", shuffle = false)
        if (initialRelated.isEmpty()) {
            radioAppendJob?.cancel()
            radioAppendJob = scope.launch {
                val fetched = runCatching { relatedTracksResolver?.invoke(seedTrack) }.getOrNull().orEmpty()
                if (fetched.isNotEmpty()) {
                    appendRelatedToQueueIfMissing(fetched)
                }
            }
        }
    }

    private fun appendRelatedToQueueIfMissing(candidates: List<Track>) {
        if (candidates.isEmpty()) return
        // Strict guard: NEVER inject external upcoming tracks when Repeat All or Repeat One is active
        if (_state.value.repeatMode != RepeatMode.OFF) return
        _state.update { cur ->
            if (cur.repeatMode != RepeatMode.OFF) return@update cur
            val existingIds = cur.queue.map { it.id }.toSet()
            val fresh = candidates.filter { it.id !in existingIds }.take(10)
            if (fresh.isEmpty()) {
                cur
            } else {
                fresh.forEach { radioAppendedTrackIds.add(it.id) }
                cur.copy(queue = cur.queue + fresh)
            }
        }
    }

    private fun loadAndPlayIndex(
        index: Int,
        attemptStage: Int = 0,
        resumePositionMs: Long = 0L
    ) {
        if (isClosedByUser) return
        val track = _state.value.queue.getOrNull(index) ?: return
        val isRecovery = attemptStage > 0
        val wantsVideoMode = _state.value.isVideoMode && !track.isLocal && !isRecovery
        playJob?.cancel()
        videoSwitchJob?.cancel()
        if (!isRecovery) {
            auxJob?.cancel()
            currentAttemptStage = 0
            lastSeekTargetMs = 0L
            lastSeekTimestampMs = 0L
            currentResolvedStream = null
            currentResolvedVideo = null
            currentVideoTrackId = null
            isPlayerLoadedWithVideoSource = false
            triedVideoOptionIndices.clear()
            sameStreamRetryCount = 0
            skippedSegmentUuids.clear()
            // Immediately silence any previous track before resolving the newly selected track
            runCatching {
                exoPlayer.playWhenReady = false
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
        }
        _state.update {
            it.copy(
                currentTrack = track,
                currentIndex = index,
                isPlaying = false,
                isBuffering = true,
                positionMs = if (isRecovery) resumePositionMs else 0L,
                bufferedPositionMs = if (isRecovery) resumePositionMs else 0L,
                durationMs = if (isRecovery && it.durationMs > 0L) it.durationMs else track.durationSeconds * 1000L,
                activeStreamEngine = "",
                audioCodecBadge = if (isRecovery) it.audioCodecBadge else "",
                sponsorSegments = if (isRecovery) it.sponsorSegments else emptyList(),
                chapters = if (isRecovery) it.chapters else emptyList(),
                lyrics = if (isRecovery) it.lyrics else null,
                isLoadingLyrics = !isRecovery,
                isVideoMode = wantsVideoMode,
                isVideoLoading = wantsVideoMode,
                isEmbeddedVideoActive = false,
                embeddedVideoId = null,
                videoAspectRatio = if (isRecovery) it.videoAspectRatio else 16f / 9f,
                videoQualityOptions = if (isRecovery) it.videoQualityOptions else emptyList(),
                selectedVideoQualityIndex = if (isRecovery) it.selectedVideoQualityIndex else 0,
                videoErrorMessage = null,
                errorMessage = null
            )
        }
        if (!isRecovery) {
            onTrackStarted?.invoke(track)
            // Fetch LibreTube SponsorBlock segments & LRCLIB lyrics concurrently
            auxJob = scope.launch {
                val segments = if (sponsorBlockEnabled) {
                    runCatching { sponsorBlockResolver?.invoke(track) }.getOrNull().orEmpty()
                } else emptyList()
                val lyrics = runCatching { lyricsResolver?.invoke(track) }.getOrNull()
                _state.update { cur ->
                    if (cur.currentTrack?.id == track.id) {
                        cur.copy(
                            sponsorSegments = segments,
                            lyrics = lyrics,
                            isLoadingLyrics = false
                        )
                    } else cur
                }
            }
        }

        playJob = scope.launch {
            // Direct Video Mode start (e.g. user tapped a video in Search or skipped while in Video mode)
            if (wantsVideoMode) {
                val resolvedVideo = runCatching { videoStreamResolver?.invoke(track) }.getOrNull()
                if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch
                if (resolvedVideo != null && resolvedVideo.options.isNotEmpty()) {
                    currentResolvedVideo = resolvedVideo
                    currentVideoTrackId = track.id
                    val startOpt = resolvedVideo.defaultOptionIndex.coerceIn(0, resolvedVideo.options.lastIndex)
                    triedVideoOptionIndices.clear()
                    triedVideoOptionIndices.add(startOpt)
                    _state.update {
                        it.copy(
                            isVideoMode = true,
                            isVideoLoading = false,
                            videoQualityOptions = resolvedVideo.options,
                            selectedVideoQualityIndex = startOpt,
                            videoErrorMessage = null,
                            errorMessage = null
                        )
                    }
                    prepareVideoOption(
                        track = track,
                        resolved = resolvedVideo,
                        optionIndex = startOpt,
                        resumePositionMs = resumePositionMs,
                        autoPlay = true
                    )
                    return@launch
                } else {
                    // Gracefully fall back to audio resolution so playback always works!
                    _state.update {
                        it.copy(
                            isVideoMode = false,
                            isVideoLoading = false,
                            videoErrorMessage = "Video unavailable — playing audio"
                        )
                    }
                    onStreamFallbackNotice?.invoke("Video unavailable — playing audio")
                }
            }

            val resolved = runCatching {
                streamUrlResolver?.invoke(track, attemptStage)
                    ?: ResolvedAudioStream(url = track.streamUrl, resolvedVia = "Direct")
            }.getOrElse { err ->
                if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch
                val cleanErr = err.message
                    ?.takeUnless { it.contains("not a bot", ignoreCase = true) || it.contains("Sign in", ignoreCase = true) }
                    ?: "Stream temporarily unavailable. Tap Play to retry."
                _state.update {
                    it.copy(
                        isBuffering = false,
                        isPlaying = false,
                        activeStreamEngine = "",
                        isLoadingLyrics = false,
                        errorMessage = cleanErr
                    )
                }
                return@launch
            }

            if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch

            // Stop any previous stream BEFORE swapping HTTP headers so old requests never inherit new headers
            exoPlayer.stop()
            isPlayerLoadedWithVideoSource = false
            bufferingStartedAtMs = 0L
            lastStallCheckPositionMs = -1L
            lastStallCheckBufferedMs = -1L
            currentResolvedStream = resolved
            sameStreamRetryCount = 0
            activeStreamHeaders.set(resolved.requestHeaders)

            runCatching {
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
            }

            val codecBadge = buildString {
                if (resolved.audioCodecLabel.isNotBlank()) append(resolved.audioCodecLabel)
                if (resolved.bitrateKbps > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${resolved.bitrateKbps}kbps")
                }
            }

            val activeTrackForPlayback = if (!resolved.localArtworkUri.isNullOrBlank()) {
                track.copy(artworkUrl = resolved.localArtworkUri)
            } else {
                track
            }

            _state.update { cur ->
                val bestDur = when {
                    resolved.durationMs > 0L -> resolved.durationMs
                    cur.durationMs > 0L -> cur.durationMs
                    else -> track.durationSeconds * 1000L
                }
                val updatedQueue = if (!resolved.localArtworkUri.isNullOrBlank() && index in cur.queue.indices) {
                    cur.queue.toMutableList().apply {
                        this[index] = this[index].copy(artworkUrl = resolved.localArtworkUri)
                    }
                } else {
                    cur.queue
                }
                cur.copy(
                    currentTrack = if (cur.currentTrack?.id == track.id) activeTrackForPlayback else cur.currentTrack,
                    queue = updatedQueue,
                    activeStreamEngine = "",
                    audioCodecBadge = codecBadge,
                    durationMs = bestDur,
                    chapters = if (resolved.chapters.isNotEmpty()) resolved.chapters else cur.chapters
                )
            }

            // Auto-Radio: ONLY populate upcoming related tracks when Repeat mode is OFF.
            val stateSnapshot = _state.value
            if (radioAutoplayEnabled &&
                stateSnapshot.repeatMode == RepeatMode.OFF &&
                stateSnapshot.currentIndex >= stateSnapshot.queue.lastIndex
            ) {
                if (resolved.relatedTracks.isNotEmpty()) {
                    appendRelatedToQueueIfMissing(resolved.relatedTracks)
                } else if (!isRecovery) {
                    radioAppendJob?.cancel()
                    radioAppendJob = scope.launch {
                        val fetched = runCatching { relatedTracksResolver?.invoke(track) }.getOrNull().orEmpty()
                        if (!isClosedByUser && _state.value.repeatMode == RepeatMode.OFF) {
                            appendRelatedToQueueIfMissing(fetched)
                        }
                    }
                }
            }

            ensureMediaSessionConnected()

            val mediaItem = buildMediaItem(activeTrackForPlayback, resolved)

            exoPlayer.setMediaItem(mediaItem)
            if (resumePositionMs > 2_000L) {
                exoPlayer.seekTo(resumePositionMs)
            }
            exoPlayer.playbackParameters = PlaybackParameters(
                _state.value.playbackSpeed,
                _state.value.playbackPitch
            )
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
    }

    private fun buildMediaMetadata(track: Track): MediaMetadata {
        val artistLine = if (track.artistName.isNotBlank()) {
            "${track.artistName} • Streaming from Owner Vibe"
        } else {
            "Streaming from Owner Vibe"
        }
        return MediaMetadata.Builder()
            .setTitle(track.title)
            .setDisplayTitle(track.title)
            .setArtist(artistLine)
            .setSubtitle("Streaming from Owner Vibe")
            .setAlbumTitle("Streaming from Owner Vibe")
            .setStation("Streaming from Owner Vibe")
            .apply {
                track.artworkUrl
                    ?.trim()
                    ?.takeIf {
                        it.startsWith("http", ignoreCase = true) ||
                            it.startsWith("file://", ignoreCase = true) ||
                            it.startsWith("content://", ignoreCase = true)
                    }
                    ?.let { setArtworkUri(Uri.parse(it)) }
            }
            .build()
    }

    private fun buildMediaItem(track: Track, stream: ResolvedAudioStream): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(Uri.parse(stream.url))
            .setMediaMetadata(buildMediaMetadata(track))

        val lowerUrl = stream.url.lowercase()
        when {
            com.example.data.remote.BotBypassAudioResolver.isHlsStream(stream) -> {
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            lowerUrl.contains(".mpd") || stream.audioCodecLabel.contains("DASH", ignoreCase = true) -> {
                builder.setMimeType(MimeTypes.APPLICATION_MPD)
            }
        }
        return builder.build()
    }

    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null

    private fun ensureMediaSessionConnected() {
        if (isClosedByUser) return
        runCatching {
            val existing = controllerFuture
            if (existing == null || existing.isCancelled) {
                val token = androidx.media3.session.SessionToken(
                    appContext,
                    android.content.ComponentName(appContext, SonoraPlaybackService::class.java)
                )
                controllerFuture = androidx.media3.session.MediaController.Builder(appContext, token).buildAsync()
            }
        }
        runCatching {
            val serviceIntent = Intent(appContext, SonoraPlaybackService::class.java)
            androidx.core.content.ContextCompat.startForegroundService(appContext, serviceIntent)
        }.onFailure {
            runCatching {
                appContext.startService(Intent(appContext, SonoraPlaybackService::class.java))
            }
        }
    }

    private fun ensureEqualizerAttached() {
        val sessionId = exoPlayer.audioSessionId
        if (equalizer == null && sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            attachEqualizer(sessionId)
        }
    }

    private fun attachEqualizer(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        runCatching {
            equalizer?.release()
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = true
            }
            applyBandLevelsToAudioFx(_state.value.eqBands)
        }
    }

    private fun applyBandLevelsToAudioFx(gainsDb: List<Float>) {
        val eq = equalizer ?: return
        runCatching {
            val numBands = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (band in 0 until numBands) {
                val mappedIndex = ((band.toFloat() / numBands) * gainsDb.size)
                    .toInt()
                    .coerceIn(0, gainsDb.lastIndex)
                val millibels = (gainsDb[mappedIndex] * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(band.toShort(), millibels.toShort())
            }
        }
    }

    companion object {
        private const val MAX_RECOVERY_STAGE = 3
        private const val INITIAL_STARTUP_STALL_TIMEOUT_MS = 10_000L
        private const val BUFFERING_STALL_TIMEOUT_MS = 18_000L

        @Volatile
        private var INSTANCE: SonoraPlaybackEngine? = null

        fun getInstance(context: Context): SonoraPlaybackEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SonoraPlaybackEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
