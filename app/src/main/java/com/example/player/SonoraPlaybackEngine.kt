package com.example.player

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.LibreTubeLocalExtractor
import com.example.data.remote.NetworkModule
import com.example.util.NetworkQualityMonitor
import java.util.concurrent.TimeUnit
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
import com.example.model.isYouTubeVideoTrack
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class SonoraPlaybackEngine private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _progressState = MutableStateFlow(com.example.viewmodel.PlaybackProgress())
    val progressFlow: StateFlow<com.example.viewmodel.PlaybackProgress> = _progressState.asStateFlow()

    private val perfProfile by lazy {
        com.example.util.DevicePerformanceProfile.detect(appContext)
    }

    private val _appCloseEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val appCloseEvents: SharedFlow<Unit> = _appCloseEvents.asSharedFlow()

    @Volatile
    var isClosedByUser: Boolean = false
        private set

    @Volatile
    var isTransitioningTrack: Boolean = false
        private set

    @Volatile
    private var isLoadingTrackSetup: Boolean = false

    fun clearClosedState() {
        isClosedByUser = false
    }

    // Application-scoped fallback data layer so background auto-next continues even if
    // MainActivity / MainViewModel is destroyed or backgrounded past WhileSubscribed(5000).
    private val engineDatabase by lazy { com.example.data.local.SonoraDatabase.getInstance(appContext) }
    private val engineRepository by lazy {
        com.example.data.MusicRepository(
            context = appContext,
            dao = engineDatabase.sonoraDao(),
            audiusApi = NetworkModule.audiusApi,
            pipedApi = NetworkModule.pipedApi
        )
    }
    private val enginePreferencesRepo by lazy { com.example.data.local.PreferencesRepository(appContext) }

    private val transitionWakeLock: PowerManager.WakeLock? by lazy {
        runCatching {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OwnersVibe::TrackTransitionLock")?.apply {
                setReferenceCounted(false)
            }
        }.getOrNull()
    }

    private fun acquireTransitionLocks() {
        isTransitioningTrack = true
        runCatching { transitionWakeLock?.acquire(18_000L) }
    }

    private fun releaseTransitionLocks() {
        isTransitioningTrack = false
        runCatching {
            if (transitionWakeLock?.isHeld == true) {
                transitionWakeLock?.release()
            }
        }
    }

    @Volatile
    private var callbackOwner: Any? = null

    fun registerCallbacks(
        owner: Any,
        onTrackStarted: ((Track) -> Unit)?,
        streamUrlResolver: (suspend (Track, Int) -> ResolvedAudioStream)?,
        streamPrefetcher: ((Track) -> Unit)?,
        sponsorBlockResolver: (suspend (Track) -> List<SponsorSegment>)?,
        lyricsResolver: (suspend (Track) -> TrackLyrics?)?,
        relatedTracksResolver: (suspend (Track) -> List<Track>)?,
        onStreamFallbackNotice: ((String) -> Unit)?
    ) {
        callbackOwner = owner
        this.onTrackStarted = onTrackStarted
        this.streamUrlResolver = streamUrlResolver
        this.streamPrefetcher = streamPrefetcher
        this.sponsorBlockResolver = sponsorBlockResolver
        this.lyricsResolver = lyricsResolver
        this.relatedTracksResolver = relatedTracksResolver
        this.onStreamFallbackNotice = onStreamFallbackNotice
    }

    fun clearCallbacksIfOwner(owner: Any) {
        if (callbackOwner === owner) {
            callbackOwner = null
            onTrackStarted = null
            streamUrlResolver = null
            streamPrefetcher = null
            sponsorBlockResolver = null
            lyricsResolver = null
            relatedTracksResolver = null
            onStreamFallbackNotice = null
        }
    }

    private suspend inline fun <T> runSuspendCatching(crossinline block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    var onTrackStarted: ((Track) -> Unit)? = null
    var onStreamFallbackNotice: ((String) -> Unit)? = null
    var streamUrlResolver: (suspend (Track, Int) -> ResolvedAudioStream)? = null
    var streamPrefetcher: ((Track) -> Unit)? = null
    var videoStreamResolver: (suspend (Track) -> ResolvedVideoStream?)? = null
    var sponsorBlockResolver: (suspend (Track) -> List<SponsorSegment>)? = null
    var lyricsResolver: (suspend (Track) -> TrackLyrics?)? = null
    var relatedTracksResolver: (suspend (Track) -> List<Track>)? = null

    private var lastPrefetchedForTrackId: String? = null
    private var lastEndWarmupForTrackId: String? = null

    private var equalizer: Equalizer? = null
    private var sleepTimerJob: Job? = null
    private var playJob: Job? = null
    private var videoSwitchJob: Job? = null
    private var auxJob: Job? = null
    private var radioAppendJob: Job? = null
    private var radioAdvanceJob: Job? = null
    private var autoplayNext: Boolean = true
    private var sponsorBlockEnabled: Boolean = true
    private var radioAutoplayEnabled: Boolean = true
    private var preferredVideoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    private var originalQueue: List<Track> = emptyList()
    private val radioAppendedTrackIds = mutableSetOf<String>()
    private var currentAttemptStage: Int = 0
    private var currentResolvedStream: ResolvedAudioStream? = null
    private var currentResolvedVideo: ResolvedVideoStream? = null
    private var currentVideoTrackId: String? = null
    private var isPlayerLoadedWithVideoSource: Boolean = false
    private val triedVideoOptionIndices = mutableSetOf<Int>()
    private val failedVideoUrls = mutableSetOf<String>()
    private var videoFreshReExtractCount: Int = 0
    private var pendingVideoSeekMs: Long = 0L
    private var pendingAudioSeekMs: Long = 0L
    private var sameStreamRetryCount: Int = 0
    private var bufferingStartedAtMs: Long = 0L
    private var totalVideoBufferingStartedAtMs: Long = 0L
    private var lastStallCheckPositionMs: Long = -1L
    private var lastStallCheckBufferedMs: Long = -1L
    @Volatile
    private var lastSeekTargetMs: Long = 0L
    @Volatile
    private var lastSeekTimestampMs: Long = 0L
    @Volatile
    private var lastGoodPlayingPositionMs: Long = 0L
    @Volatile
    private var seekSnapRetried: Boolean = false
    @Volatile
    private var isExoPlayerInitialized: Boolean = false
    val isPlayerInitialized: Boolean
        get() = isExoPlayerInitialized
    private val skippedSegmentUuids = mutableSetOf<String>()
    private val activeStreamHeaders = AtomicReference<Map<String, String>>(emptyMap())

    private fun resolveRecoveryPositionMs(playerPosMs: Long, statePosMs: Long): Long {
        val recentSeek = if (SystemClock.elapsedRealtime() - lastSeekTimestampMs <= 45_000L && lastSeekTargetMs > 1_500L) {
            lastSeekTargetMs
        } else {
            0L
        }
        return maxOf(
            playerPosMs.coerceAtLeast(0L),
            statePosMs.coerceAtLeast(0L),
            lastGoodPlayingPositionMs.coerceAtLeast(0L),
            recentSeek
        )
    }

    private val baseDataSourceFactory: DefaultDataSource.Factory by lazy {
        val mediaHttpClient = NetworkModule.rawHttpClient.newBuilder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val original = chain.request()
                val reqUrl = original.url.toString()
                val headers = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                    url = reqUrl,
                    preferredHeaders = activeStreamHeaders.get()
                )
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
                        BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT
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
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        DefaultMediaSourceFactory(baseDataSourceFactory, extractorsFactory)
            .setLoadErrorHandlingPolicy(SonoraLoadErrorHandlingPolicy(2))
    }

    val exoPlayer: ExoPlayer by lazy {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // Adaptive rolling LoadControl:
        // - Audio Mode (ALL songs): exact 1-min fetch (60s cap), pauses until 30s crosses (<30s left),
        //   then refills the next 1-minute window!
        // - Video Mode: continuous anti-cutoff buffering (30s..95s low-RAM / 45s..150s standard).
        val perf = perfProfile
        com.example.data.remote.BotBypassAudioResolver.preferLowCpuResolution = perf.isLowRamDevice
        val loadControl = SonoraAdaptiveLoadControl(
            isVideoModeProvider = { _state.value.isVideoMode || isPlayerLoadedWithVideoSource },
            videoMinBufferMs = perf.exoMinBufferMs,
            videoMaxBufferMs = perf.exoMaxBufferMs,
            backBufferMs = perf.exoBackBufferMs,
            maxAudioAllocatorBytes = if (perf.isLowRamDevice) 6 * 1024 * 1024 else 12 * 1024 * 1024
        )

        // Pure native ExoPlayer audio pipeline — ZERO TeeAudioProcessor PCM interception!
        // Removes software audio-thread buffer processing & enables native audio offload on Exynos/Mali phones.
        val renderersFactory = DefaultRenderersFactory(appContext)
            .setEnableDecoderFallback(true)

        val cur = _state.value
        ExoPlayer.Builder(appContext, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                if (cur.playbackSpeed != 1.0f || cur.playbackPitch != 1.0f) {
                    playbackParameters = PlaybackParameters(cur.playbackSpeed, cur.playbackPitch)
                }
                applyAudioOffloadPolicy(this)
                addListener(playerListener)
                isExoPlayerInitialized = true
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
                    val now = SystemClock.elapsedRealtime()
                    if (bufferingStartedAtMs == 0L) {
                        bufferingStartedAtMs = now
                        lastStallCheckPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        lastStallCheckBufferedMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
                    }
                    if (totalVideoBufferingStartedAtMs == 0L) {
                        totalVideoBufferingStartedAtMs = now
                    }
                    _state.update { it.copy(isBuffering = true, errorMessage = null) }
                }
                Player.STATE_READY -> {
                    releaseTransitionLocks()
                    bufferingStartedAtMs = 0L
                    totalVideoBufferingStartedAtMs = 0L
                    lastStallCheckPositionMs = -1L
                    lastStallCheckBufferedMs = -1L
                    val currentTrack = _state.value.currentTrack
                    val expectedDurMs = (currentTrack?.durationSeconds ?: 0) * 1000L
                    val playerDur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L

                    // If a seek or mid-stream resume snapped back to ~0 (by an unseekable SeekMap or server reset),
                    // re-seek once; if it STILL snaps to ~0, immediately switch to a seekable source at targetPos!
                    val curExoPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val sinceSeekMs = SystemClock.elapsedRealtime() - lastSeekTimestampMs
                    val targetPos = when {
                        isPlayerLoadedWithVideoSource && pendingVideoSeekMs > 2_000L -> pendingVideoSeekMs
                        !isPlayerLoadedWithVideoSource && pendingAudioSeekMs > 2_000L -> pendingAudioSeekMs
                        lastSeekTargetMs > 3_500L && sinceSeekMs <= 14_000L -> lastSeekTargetMs
                        else -> 0L
                    }
                    pendingVideoSeekMs = 0L
                    pendingAudioSeekMs = 0L
                    if (targetPos > 2_000L && curExoPos < 1_800L) {
                        if (!seekSnapRetried) {
                            seekSnapRetried = true
                            lastSeekTimestampMs = SystemClock.elapsedRealtime()
                            if (isPlayerLoadedWithVideoSource) {
                                pendingVideoSeekMs = targetPos
                            } else {
                                pendingAudioSeekMs = targetPos
                            }
                            exoPlayer.seekTo(targetPos)
                            return
                        } else if (currentTrack != null && _state.value.currentIndex in _state.value.queue.indices) {
                            seekSnapRetried = false
                            if (isPlayerLoadedWithVideoSource && _state.value.isVideoMode) {
                                recoverNativeVideoPlayback(
                                    track = currentTrack,
                                    activeIdx = _state.value.currentIndex,
                                    savedPosMs = targetPos,
                                    reason = "unseekable snap-to-zero at ${targetPos / 1000}s"
                                )
                                return
                            } else if (!isPlayerLoadedWithVideoSource &&
                                !currentTrack.isLocal &&
                                currentTrack.source != TrackSource.LOCAL &&
                                currentAttemptStage < MAX_RECOVERY_STAGE
                            ) {
                                currentResolvedStream?.let { BotBypassAudioResolver.reportPlaybackFailure(it) }
                                BotBypassAudioResolver.evictCachedTrackStream(
                                    trackId = currentTrack.id,
                                    videoId = BotBypassAudioResolver.extractVideoId(currentTrack)
                                )
                                com.example.data.local.AppCacheManager.evictResolvedStreamsForTrack(currentTrack.id)
                                val nextStage = currentAttemptStage + 1
                                currentAttemptStage = nextStage
                                Log.w("SonoraPlayer", "Audio seek snapped to ${curExoPos}ms instead of ${targetPos}ms; switching via stage $nextStage")
                                loadAndPlayIndex(
                                    index = _state.value.currentIndex,
                                    attemptStage = nextStage,
                                    resumePositionMs = targetPos
                                )
                                return
                            }
                        }
                    } else if (targetPos > 2_000L && kotlin.math.abs(curExoPos - targetPos) <= 6_000L) {
                        seekSnapRetried = false
                    }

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
                    // Promote working audio/video API in the sticky hybrid router once stream is cleanly ready!
                    if (isPlayerLoadedWithVideoSource) {
                        val rv = currentResolvedVideo
                        val activeOpt = rv?.options?.getOrNull(_state.value.selectedVideoQualityIndex)
                        if (rv != null) {
                            com.example.data.remote.YouTubeVideoClient.markClientSucceeded(
                                resolvedVia = rv.resolvedVia,
                                streamUrl = activeOpt?.videoUrl
                            )
                        }
                    } else {
                        currentResolvedStream?.let { resolved ->
                            BotBypassAudioResolver.reportPlaybackSuccess(resolved)
                        }
                    }
                    val readyBufPos = exoPlayer.bufferedPosition.coerceAtLeast(0L)
                    _progressState.value = com.example.viewmodel.PlaybackProgress(
                        positionMs = curExoPos,
                        bufferedPositionMs = readyBufPos,
                        durationMs = dur
                    )
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            durationMs = dur,
                            bufferedPositionMs = readyBufPos,
                            errorMessage = null
                        )
                    }
                    // Silently warm the next track's stream URL once the current track is ready.
                    // On low-RAM devices skip eager startup prefetch to avoid CPU/JSON spikes right
                    // as playback starts; the near-end warmup (~22s before end) still preloads smoothly.
                    val curSnap = _state.value
                    val curTrack = curSnap.currentTrack
                    if (!perfProfile.isLowRamDevice && curTrack != null && curTrack.id != lastPrefetchedForTrackId) {
                        val nextTrack = curSnap.queue.getOrNull(curSnap.currentIndex + 1)
                        if (nextTrack != null && !nextTrack.isLocal) {
                            lastPrefetchedForTrackId = curTrack.id
                            warmTrackStreamInBackground(nextTrack)
                        }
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

                    // Guard against genuine premature mid-stream EOF in BOTH Audio and Video mode
                    val recoveryPos = resolveRecoveryPositionMs(endedPosMs, cur.positionMs)
                    val isPrematureMidStreamEof = !activeTrack.isLocal &&
                        activeTrack.source != TrackSource.LOCAL &&
                        actualDurMs >= 60_000L &&
                        cur.currentIndex in cur.queue.indices &&
                        (endedPosMs < actualDurMs - 14_000L || recoveryPos < actualDurMs - 14_000L)

                    if (isPrematureMidStreamEof && cur.isVideoMode) {
                        val safeResumeMs = recoveryPos.coerceIn(1_000L, (actualDurMs - 2_000L).coerceAtLeast(1_000L))
                        Log.w("SonoraPlayer", "Premature Video EOF at ${endedPosMs / 1000}s (resume=${safeResumeMs / 1000}s / ${actualDurMs / 1000}s); recovering stream")
                        recoverNativeVideoPlayback(
                            track = activeTrack,
                            activeIdx = cur.currentIndex,
                            savedPosMs = safeResumeMs,
                            reason = "premature EOF at ${safeResumeMs / 1000}s"
                        )
                        return
                    }

                    if (isPrematureMidStreamEof &&
                        !cur.isVideoMode &&
                        recoveryPos >= 8_000L &&
                        currentAttemptStage < MAX_RECOVERY_STAGE
                    ) {
                        val safeResumeMs = recoveryPos.coerceIn(1_000L, (actualDurMs - 2_000L).coerceAtLeast(1_000L))
                        currentResolvedStream?.let { BotBypassAudioResolver.reportPlaybackFailure(it) }
                        BotBypassAudioResolver.evictCachedTrackStream(
                            trackId = activeTrack.id,
                            videoId = BotBypassAudioResolver.extractVideoId(activeTrack)
                        )
                        com.example.data.local.AppCacheManager.evictResolvedStreamsForTrack(activeTrack.id)
                        val nextStage = currentAttemptStage + 1
                        currentAttemptStage = nextStage
                        Log.w("SonoraPlayer", "Premature Audio EOF at ${endedPosMs / 1000}s (resume=${safeResumeMs / 1000}s / ${actualDurMs / 1000}s) for '${activeTrack.title}'; recovering via stage $nextStage")
                        loadAndPlayIndex(
                            index = cur.currentIndex,
                            attemptStage = nextStage,
                            resumePositionMs = safeResumeMs
                        )
                        return
                    }

                    when (decideAutoAdvanceAction(cur, autoplayNext, radioAutoplayEnabled)) {
                        AutoAdvanceDecision.SLEEP_PAUSE -> {
                            releaseTransitionLocks()
                            _state.update { it.copy(isBuffering = false, isPlaying = false) }
                            cancelSleepTimer()
                            exoPlayer.pause()
                        }
                        AutoAdvanceDecision.RESTART_CURRENT -> {
                            releaseTransitionLocks()
                            exoPlayer.seekTo(0L)
                            exoPlayer.play()
                        }
                        AutoAdvanceDecision.PLAY_NEXT_INDEX -> {
                            acquireTransitionLocks()
                            _state.update { it.copy(isBuffering = true, isPlaying = false) }
                            skipNext(fromAutoAdvance = true)
                        }
                        AutoAdvanceDecision.FETCH_RADIO_AND_NEXT -> {
                            acquireTransitionLocks()
                            _state.update { it.copy(isBuffering = true, isPlaying = false) }
                            advanceWithOnDemandRadio(activeTrack)
                        }
                        AutoAdvanceDecision.STOP_AT_END -> {
                            releaseTransitionLocks()
                            _state.update { it.copy(isBuffering = false, isPlaying = false) }
                            exoPlayer.pause()
                        }
                    }
                }
                Player.STATE_IDLE -> {
                    bufferingStartedAtMs = 0L
                    totalVideoBufferingStartedAtMs = 0L
                    if (!isLoadingTrackSetup && playJob?.isActive != true && radioAdvanceJob?.isActive != true) {
                        releaseTransitionLocks()
                        _state.update { it.copy(isBuffering = false) }
                    }
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0 && _state.value.audioSessionId != audioSessionId) {
                _state.update { it.copy(audioSessionId = audioSessionId) }
            }
            if (hasActiveEqualizerAdjustments()) {
                attachEqualizer(audioSessionId)
            }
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

                // If currently in Video mode, try untried pure native options, then fresh native re-extract (NO YouTube iframe/ads!), then Audio fallback
                if (_state.value.isVideoMode) {
                    recoverNativeVideoPlayback(
                        track = current,
                        activeIdx = activeIdx,
                        savedPosMs = savedPosMs,
                        reason = error.errorCodeName
                    )
                    return
                }

                // First try seamlessly resuming the SAME stream URL at savedPosMs on a transient mid-song drop
                // before switching audio sources (skip pointless retry on HTTP 403/404/410 auth/expiry errors).
                val activeStream = currentResolvedStream
                val httpErrCode = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()?.responseCode
                val errMsgLower = generateSequence<Throwable>(error) { it.cause }
                    .mapNotNull { it.message?.lowercase() }
                    .joinToString(" ")
                val isNonRetryableHttp = httpErrCode in listOf(400, 401, 403, 404, 410)
                val isProgressiveM4aStall = activeStream != null &&
                    !com.example.data.remote.BotBypassAudioResolver.isHlsStream(activeStream) &&
                    (activeStream.audioCodecLabel.contains("M4A", ignoreCase = true) ||
                        errMsgLower.contains("throttl") ||
                        errMsgLower.contains("timeout") ||
                        errMsgLower.contains("empty chunk"))
                if (!isNonRetryableHttp &&
                    !isProgressiveM4aStall &&
                    savedPosMs > 3_000L &&
                    sameStreamRetryCount < 1 &&
                    activeStream != null
                ) {
                    sameStreamRetryCount += 1
                    Log.i("SonoraPlayer", "Retrying same stream for '${current.title}' at ${savedPosMs}ms before switching sources")
                    playJob?.cancel()
                    playJob = scope.launch {
                        delay(350L)
                        if (isClosedByUser || _state.value.currentTrack?.id != current.id) return@launch
                        activeStreamHeaders.set(activeStream.requestHeaders)
                        val mediaItem = buildMediaItem(current, activeStream)
                        pendingAudioSeekMs = savedPosMs
                        lastSeekTargetMs = savedPosMs
                        lastSeekTimestampMs = SystemClock.elapsedRealtime()
                        lastGoodPlayingPositionMs = savedPosMs
                        seekSnapRetried = false
                        exoPlayer.setMediaItem(mediaItem, savedPosMs)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                    }
                    return
                }

                if (currentAttemptStage < MAX_RECOVERY_STAGE) {
                    // Demote the failed audio engine and evict stale cached URLs so the next attempt
                    // and future songs automatically switch to a healthier API!
                    activeStream?.let { BotBypassAudioResolver.reportPlaybackFailure(it) }
                    BotBypassAudioResolver.evictCachedTrackStream(
                        trackId = current.id,
                        videoId = BotBypassAudioResolver.extractVideoId(current)
                    )
                    com.example.data.local.AppCacheManager.evictResolvedStreamsForTrack(current.id)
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
            releaseTransitionLocks()
            _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    errorMessage = "Audio stream interrupted (${error.errorCodeName}). Tap Play to retry or skip."
                )
            }
        }
    }

    private fun recoverNativeVideoPlayback(
        track: Track,
        activeIdx: Int,
        savedPosMs: Long,
        reason: String
    ) {
        val resolvedVideo = currentResolvedVideo
        val curOptIdx = _state.value.selectedVideoQualityIndex
        val failedOpt = resolvedVideo?.options?.getOrNull(curOptIdx)
        var failedClientTag = ""
        if (failedOpt != null) {
            failedVideoUrls.add(failedOpt.videoUrl)
            if (!failedOpt.audioUrl.isNullOrBlank()) {
                failedVideoUrls.add(failedOpt.audioUrl)
            }
            val vidId = resolvedVideo.videoId.takeIf { it.length == 11 }
                ?: track.streamUrl.removePrefix("yt://").takeIf { it.length == 11 }
                ?: track.id.takeIf { it.length == 11 }
                ?: ""
            failedClientTag = com.example.data.remote.YouTubeVideoClient.inferClientTag(
                resolvedVideo.resolvedVia,
                failedOpt.videoUrl
            )
            if (vidId.length == 11) {
                com.example.data.remote.YouTubeVideoClient.markClientFailed(
                    videoId = vidId,
                    resolvedVia = resolvedVideo.resolvedVia,
                    streamUrl = failedOpt.videoUrl
                )
            }
        }

        if (resolvedVideo != null && currentVideoTrackId == track.id) {
            // Try an untried option from a different client, HLS playlist, OR a direct muxed MP4
            // (when a DASH MPD manifest failed) before spending time on a full re-extraction!
            val nextOptionIdx = resolvedVideo.options.indices.firstOrNull { idx ->
                if (idx in triedVideoOptionIndices) return@firstOrNull false
                val opt = resolvedVideo.options[idx]
                if (opt.videoUrl in failedVideoUrls) return@firstOrNull false
                if (!opt.audioUrl.isNullOrBlank() && opt.audioUrl in failedVideoUrls) return@firstOrNull false
                val optTag = com.example.data.remote.YouTubeVideoClient.inferClientTag(resolvedVideo.resolvedVia, opt.videoUrl)
                val isMuxedFallbackAfterDash = failedOpt?.isDash == true && !opt.isDash && opt.audioUrl == null
                val sameFailedClient = failedClientTag.isNotBlank() && optTag == failedClientTag && !opt.isHls && !isMuxedFallbackAfterDash
                !sameFailedClient
            }

            if (nextOptionIdx != null) {
                triedVideoOptionIndices.add(nextOptionIdx)
                Log.i("SonoraPlayer", "Native video $reason; trying option $nextOptionIdx for '${track.title}' at ${savedPosMs}ms")
                _state.update {
                    it.copy(
                        selectedVideoQualityIndex = nextOptionIdx,
                        isBuffering = true,
                        videoErrorMessage = null,
                        errorMessage = null
                    )
                }
                prepareVideoOption(
                    track = track,
                    resolved = resolvedVideo,
                    optionIndex = nextOptionIdx,
                    resumePositionMs = savedPosMs,
                    autoPlay = true
                )
                return
            }
        }

        // Fresh LibreTube / InnerTube / Proxy re-extraction rotating away from failed client at exact savedPosMs!
        if (videoFreshReExtractCount < 4 && videoSwitchJob?.isActive != true) {
            videoFreshReExtractCount += 1
            val attemptNo = videoFreshReExtractCount
            val videoIdToEvict = resolvedVideo?.videoId?.takeIf { it.length == 11 }
                ?: track.streamUrl.removePrefix("yt://").takeIf { it.length == 11 }
                ?: track.id.takeIf { it.length == 11 }
            if (videoIdToEvict != null) {
                BotBypassAudioResolver.evictCachedVideoAudio(videoIdToEvict)
                if (resolvedVideo != null) {
                    com.example.data.remote.YouTubeVideoClient.markClientFailed(
                        videoId = videoIdToEvict,
                        resolvedVia = resolvedVideo.resolvedVia,
                        streamUrl = failedOpt?.videoUrl
                    )
                }
            }
            Log.i("SonoraPlayer", "Re-extracting fresh resilient video stream #$attemptNo for '${track.title}' at ${savedPosMs}ms")
            _state.update {
                it.copy(
                    isVideoLoading = true,
                    isBuffering = true,
                    videoErrorMessage = null,
                    errorMessage = null
                )
            }
            videoSwitchJob = scope.launch {
                val fresh = runSuspendCatching { videoStreamResolver?.invoke(track) }.getOrNull()
                if (isClosedByUser || _state.value.currentTrack?.id != track.id || !_state.value.isVideoMode) {
                    return@launch
                }
                if (fresh != null && fresh.options.isNotEmpty()) {
                    currentResolvedVideo = fresh
                    currentVideoTrackId = track.id
                    failedVideoUrls.clear()
                    triedVideoOptionIndices.clear()
                    val startOpt = fresh.defaultOptionIndex.coerceIn(0, fresh.options.lastIndex)
                    triedVideoOptionIndices.add(startOpt)
                    _state.update {
                        it.copy(
                            isVideoMode = true,
                            isVideoLoading = false,
                            videoAspectRatio = fresh.aspectRatio,
                            videoQualityOptions = fresh.options,
                            selectedVideoQualityIndex = startOpt,
                            videoErrorMessage = null,
                            errorMessage = null
                        )
                    }
                    prepareVideoOption(
                        track = track,
                        resolved = fresh,
                        optionIndex = startOpt,
                        resumePositionMs = savedPosMs,
                        autoPlay = true
                    )
                } else {
                    fallbackVideoToAudioMode(activeIdx, savedPosMs)
                }
            }
            return
        }

        fallbackVideoToAudioMode(activeIdx, savedPosMs)
    }

    private fun fallbackVideoToAudioMode(activeIdx: Int, savedPosMs: Long) {
        Log.w("SonoraPlayer", "All pure native video options exhausted; continuing in Audio mode at ${savedPosMs}ms")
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
        onStreamFallbackNotice?.invoke("Video stream unavailable — continuing audio")
        if (activeIdx in _state.value.queue.indices) {
            loadAndPlayIndex(
                index = activeIdx,
                attemptStage = 0,
                resumePositionMs = savedPosMs
            )
        }
    }

    init {
        startPositionTicker()
    }

    private fun startPositionTicker() {
        scope.launch {
            while (isActive) {
                var curState = _state.value
                var track = curState.currentTrack
                if (track == null || !isExoPlayerInitialized || (!exoPlayer.isPlaying && !curState.isBuffering)) {
                    // Zero idle wakeups when paused/stopped — resume reactively on playback change
                    _state.first { s -> s.currentTrack != null && (s.isPlaying || s.isBuffering) }
                    curState = _state.value
                    track = curState.currentTrack
                }
                if (track != null && isExoPlayerInitialized && (exoPlayer.isPlaying || curState.isBuffering)) {
                    val rawPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val sinceSeekMs = SystemClock.elapsedRealtime() - lastSeekTimestampMs
                    val holdSeekPos = sinceSeekMs <= 25_000L && lastSeekTargetMs > 1_500L && (
                        exoPlayer.playbackState == Player.STATE_BUFFERING ||
                            curState.isVideoLoading ||
                            (sinceSeekMs <= 4_500L && kotlin.math.abs(rawPos - lastSeekTargetMs) > 4_000L)
                        )
                    val pos = if (holdSeekPos) lastSeekTargetMs else rawPos
                    if (!holdSeekPos && exoPlayer.isPlaying && exoPlayer.playbackState == Player.STATE_READY && rawPos > 1_500L) {
                        lastGoodPlayingPositionMs = rawPos
                    }
                    val bufferedPos = exoPlayer.bufferedPosition.coerceAtLeast(pos)
                    val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: (track.durationSeconds * 1000L)
                    val hasProgressObserver = _progressState.subscriptionCount.value > 0
                    if (hasProgressObserver) {
                        val prevProg = _progressState.value
                        if (prevProg.positionMs != pos || prevProg.bufferedPositionMs != bufferedPos || prevProg.durationMs != dur) {
                            _progressState.value = com.example.viewmodel.PlaybackProgress(
                                positionMs = pos,
                                bufferedPositionMs = bufferedPos,
                                durationMs = dur
                            )
                        }
                    }
                    if (curState.durationMs != dur) {
                        _state.update {
                            if (it.durationMs == dur) it else it.copy(durationMs = dur)
                        }
                    }

                    // Smart Buffer-Aware Stall & Trickle-Throttle Watchdog:
                    // Detects stalled OR throttled (<15 KB/s trickle) reads cleanly and recovers at saved position.
                    if (exoPlayer.playbackState == Player.STATE_BUFFERING &&
                        exoPlayer.playWhenReady &&
                        !track.isLocal &&
                        track.source != TrackSource.LOCAL &&
                        playJob?.isActive != true &&
                        videoSwitchJob?.isActive != true
                    ) {
                        val now = SystemClock.elapsedRealtime()
                        if (sinceSeekMs < 2_500L) {
                            bufferingStartedAtMs = now
                            totalVideoBufferingStartedAtMs = now
                            lastStallCheckPositionMs = pos
                            lastStallCheckBufferedMs = bufferedPos
                            delay(260L)
                            continue
                        }
                        if (totalVideoBufferingStartedAtMs == 0L) {
                            totalVideoBufferingStartedAtMs = now
                        }
                        val stallThresholdMs = if (curState.isVideoMode) {
                            if (pos <= 1_500L) INITIAL_STARTUP_STALL_TIMEOUT_MS else VIDEO_BUFFERING_STALL_TIMEOUT_MS
                        } else {
                            if (pos <= 1_500L) INITIAL_STARTUP_STALL_TIMEOUT_MS else BUFFERING_STALL_TIMEOUT_MS
                        }
                        val minBufferAdvanceMs = 1_800L
                        val isActivelyDownloading = lastStallCheckBufferedMs >= 0L &&
                            bufferedPos > lastStallCheckBufferedMs + minBufferAdvanceMs
                        val bufferedLeadMs = (bufferedPos - pos).coerceAtLeast(0L)
                        val continuousCapMs = if (curState.isVideoMode) {
                            VIDEO_CONTINUOUS_BUFFERING_CAP_MS
                        } else {
                            AUDIO_CONTINUOUS_BUFFERING_CAP_MS
                        }
                        val continuousCapHit = totalVideoBufferingStartedAtMs > 0L &&
                            (now - totalVideoBufferingStartedAtMs) >= continuousCapMs &&
                            bufferedLeadMs < 4_500L &&
                            !isActivelyDownloading

                        if (!continuousCapHit && (bufferingStartedAtMs == 0L || pos != lastStallCheckPositionMs || isActivelyDownloading)) {
                            bufferingStartedAtMs = now
                            lastStallCheckPositionMs = pos
                            lastStallCheckBufferedMs = bufferedPos
                        } else if ((continuousCapHit || (now - bufferingStartedAtMs) >= stallThresholdMs) &&
                            curState.currentIndex in curState.queue.indices
                        ) {
                            bufferingStartedAtMs = 0L
                            totalVideoBufferingStartedAtMs = 0L
                            lastStallCheckBufferedMs = -1L

                            if (curState.isVideoMode) {
                                val recoveryPos = resolveRecoveryPositionMs(rawPos, pos)
                                val stallType = if (continuousCapHit) "trickle throttle" else "stall"
                                recoverNativeVideoPlayback(
                                    track = track,
                                    activeIdx = curState.currentIndex,
                                    savedPosMs = recoveryPos,
                                    reason = "$stallType at ${recoveryPos / 1000}s"
                                )
                            } else if (currentAttemptStage < MAX_RECOVERY_STAGE) {
                                val recoveryPos = resolveRecoveryPositionMs(rawPos, pos)
                                val stallType = if (continuousCapHit) "trickle throttle" else "stall"
                                currentResolvedStream?.let { BotBypassAudioResolver.reportPlaybackFailure(it) }
                                BotBypassAudioResolver.evictCachedTrackStream(
                                    trackId = track.id,
                                    videoId = BotBypassAudioResolver.extractVideoId(track)
                                )
                                com.example.data.local.AppCacheManager.evictResolvedStreamsForTrack(track.id)
                                val nextStage = currentAttemptStage + 1
                                currentAttemptStage = nextStage
                                Log.w("SonoraPlayer", "Audio $stallType at ${recoveryPos / 1000}s for '${track.title}'; upgrading via stage $nextStage")
                                loadAndPlayIndex(
                                    index = curState.currentIndex,
                                    attemptStage = nextStage,
                                    resumePositionMs = recoveryPos
                                )
                            }
                        }
                    } else {
                        bufferingStartedAtMs = 0L
                        totalVideoBufferingStartedAtMs = 0L
                        lastStallCheckBufferedMs = -1L
                    }

                    // Near-end stream warmup (~22s before track end) so background auto-next starts instantly
                    // without network latency or expired signed URLs even on 10+ minute tracks.
                    if (exoPlayer.isPlaying && pos > 2_000L && dur > 0L && (dur - pos) in 1_000L..22_000L) {
                        val nextTrack = curState.queue.getOrNull(curState.currentIndex + 1)
                        if (nextTrack != null && !nextTrack.isLocal && lastEndWarmupForTrackId != nextTrack.id) {
                            lastEndWarmupForTrackId = nextTrack.id
                            warmTrackStreamInBackground(nextTrack)
                        } else if (nextTrack == null &&
                            radioAutoplayEnabled &&
                            curState.repeatMode == RepeatMode.OFF &&
                            radioAppendJob?.isActive != true &&
                            lastEndWarmupForTrackId != "radio_${track.id}"
                        ) {
                            lastEndWarmupForTrackId = "radio_${track.id}"
                            radioAppendJob = scope.launch {
                                val fetched = runSuspendCatching { resolveRelatedRadioTracksSafe(track) }.getOrNull().orEmpty()
                                if (!isClosedByUser && _state.value.repeatMode == RepeatMode.OFF) {
                                    appendRelatedToQueueIfMissing(fetched)
                                }
                            }
                        }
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
                            if (hasProgressObserver) {
                                _progressState.value = _progressState.value.copy(positionMs = targetMs, durationMs = dur)
                            }
                            onStreamFallbackNotice?.invoke("SponsorBlock skipped ${hit.displayLabel}")
                        }
                    }

                    val tickDelayMs = when {
                        exoPlayer.playbackState == Player.STATE_BUFFERING -> if (perfProfile.isLowRamDevice) 550L else 350L
                        !hasProgressObserver -> {
                            val maxSleep = perfProfile.backgroundTickerMaxMs
                            val toWarmupMs = if (dur > 22_000L && pos < dur - 22_000L) {
                                (dur - 22_000L) - pos
                            } else {
                                maxSleep
                            }
                            val toNextSponsorMs = if (sponsorBlockEnabled && curState.sponsorSegments.isNotEmpty()) {
                                curState.sponsorSegments
                                    .asSequence()
                                    .filter { !skippedSegmentUuids.contains(it.uuid) && it.startMs > pos }
                                    .minOfOrNull { it.startMs - pos }
                                    ?: maxSleep
                            } else {
                                maxSleep
                            }
                            minOf(maxSleep, toWarmupMs, toNextSponsorMs).coerceIn(300L, maxSleep)
                        }
                        else -> perfProfile.playerProgressTickMs
                    }
                    delay(tickDelayMs)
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

        val resolved = currentResolvedVideo ?: return
        val track = cur.currentTrack ?: return
        if (currentVideoTrackId != track.id || resolved.options.isEmpty()) return

        val desiredIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = resolved.options,
            preference = quality,
            autoFallbackTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
        )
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
                val autoCap = NetworkQualityMonitor.resolveAutoVideoCapHeight()
                if (autoCap <= 480) {
                    val maxDim = (autoCap * 16) / 9 + 64
                    builder.setMaxVideoSize(maxDim, maxDim)
                } else {
                    builder.clearVideoSizeConstraints()
                }
            } else {
                // Allow both 16:9 landscape and 9:16 portrait videos up to the selected resolution tier
                val maxDim = (quality.maxHeight * 16) / 9 + 64
                builder.setMaxVideoSize(maxDim, maxDim)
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
        val initialVideoRequested = startInVideoMode && queueToUse[activeIndex].isYouTubeVideoTrack()
        _state.update {
            it.copy(
                queue = queueToUse,
                currentIndex = activeIndex,
                shuffleEnabled = shuffle,
                playbackSourceLabel = sourceLabel,
                isVideoMode = initialVideoRequested,
                isVideoLoading = initialVideoRequested,
                isEmbeddedVideoActive = false,
                embeddedVideoId = null,
                videoQualityOptions = emptyList(),
                selectedVideoQualityIndex = 0,
                videoErrorMessage = null,
                errorMessage = null
            )
        }
        loadAndPlayIndex(activeIndex, startInVideoMode = initialVideoRequested)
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
     * Switches the currently playing YouTube video seamlessly between Song (audio-only) and Video mode
     * inside the main player frame while preserving exact playback position.
     */
    fun setVideoMode(enabled: Boolean) {
        val cur = _state.value
        val track = cur.currentTrack ?: return
        if (!track.isYouTubeVideoTrack()) {
            if (enabled) onStreamFallbackNotice?.invoke("Video mode is only available for YouTube videos")
            return
        }
        if (cur.isVideoMode == enabled && (!enabled || (isPlayerLoadedWithVideoSource && !cur.isVideoLoading))) {
            return
        }

        videoSwitchJob?.cancel()
        val resumePos = exoPlayer.currentPosition.coerceAtLeast(cur.positionMs)
        val shouldPlay = exoPlayer.playWhenReady || cur.isPlaying || exoPlayer.playbackState == Player.STATE_BUFFERING

        if (!enabled) {
            val resolvedVid = currentResolvedVideo
            if (resolvedVid != null) {
                BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(resolvedVid)
                if (currentResolvedStream == null &&
                    !resolvedVid.audioOnlyUrl.isNullOrBlank() &&
                    resolvedVid.audioOnlyUrl.startsWith("http", ignoreCase = true)
                ) {
                    currentResolvedStream = ResolvedAudioStream(
                        url = resolvedVid.audioOnlyUrl,
                        resolvedVia = resolvedVid.resolvedVia.ifBlank { "Video Audio" },
                        audioCodecLabel = resolvedVid.audioCodecLabel.ifBlank { "M4A" },
                        requestHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                            url = resolvedVid.audioOnlyUrl,
                            preferredHeaders = resolvedVid.requestHeaders
                        ),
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
                    audioCodecBadge = restoredAudioBadge,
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
            if (exoPlayer.playbackState == Player.STATE_IDLE || cur.errorMessage != null) {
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
        if (cachedVideo != null && currentVideoTrackId == track.id && cachedVideo.options.isNotEmpty() && !cachedVideo.isEmbeddedFallback) {
            val safeIdx = cur.selectedVideoQualityIndex.coerceIn(0, cachedVideo.options.lastIndex)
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
            val resolved = runSuspendCatching { videoStreamResolver?.invoke(track) }.getOrNull()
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
        if (optionIndex !in resolved.options.indices) return
        if (optionIndex == cur.selectedVideoQualityIndex && isPlayerLoadedWithVideoSource) return

        val resumePos = resolveRecoveryPositionMs(exoPlayer.currentPosition, cur.positionMs)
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

    private fun prepareVideoOption(
        track: Track,
        resolved: ResolvedVideoStream,
        optionIndex: Int,
        resumePositionMs: Long,
        autoPlay: Boolean
    ) {
        val option = resolved.options.getOrNull(optionIndex) ?: return
        BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(resolved)
        ensureMediaSessionConnected()

        exoPlayer.stop()
        bufferingStartedAtMs = 0L
        totalVideoBufferingStartedAtMs = 0L
        lastStallCheckPositionMs = -1L
        lastStallCheckBufferedMs = -1L
        isPlayerLoadedWithVideoSource = true
        activeStreamHeaders.set(resolved.requestHeaders)

        exoPlayer.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        applyVideoQualityTrackConstraints(preferredVideoQuality, videoDisabled = false)

        val metadata = buildMediaMetadata(track)
        val dashXml = option.dashManifestXml
        val dashManifest = if (option.isDash && !dashXml.isNullOrBlank()) {
            LibreTubeDashHelper.parseDashManifest(dashXml)
        } else {
            null
        }

        val startPos = resumePositionMs.coerceAtLeast(0L)
        pendingVideoSeekMs = startPos
        seekSnapRetried = false
        if (startPos > 1_500L) {
            lastSeekTargetMs = startPos
            lastSeekTimestampMs = SystemClock.elapsedRealtime()
            lastGoodPlayingPositionMs = startPos
        }
        if (dashManifest != null) {
            // LibreTube-style native MPEG-DASH MediaSource with in-memory synthesized MPD!
            val dashSource = DashMediaSource.Factory(baseDataSourceFactory)
                .setLoadErrorHandlingPolicy(SonoraLoadErrorHandlingPolicy(2))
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

        val desiredVideoParams = PlaybackParameters(
            _state.value.playbackSpeed,
            _state.value.playbackPitch
        )
        if (exoPlayer.playbackParameters != desiredVideoParams) {
            exoPlayer.playbackParameters = desiredVideoParams
        }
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
        originalQueue = if (!cur.shuffleEnabled) {
            mutable.toList()
        } else {
            val activeId = cur.currentTrack?.id
            val orig = originalQueue.toMutableList()
            val origActiveIdx = if (activeId != null) orig.indexOfFirst { it.id == activeId } else -1
            if (origActiveIdx >= 0) {
                orig.add((origActiveIdx + 1).coerceAtMost(orig.size), track)
            } else {
                orig.add(track)
            }
            orig
        }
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
        val removed = mutable.removeAt(index)
        originalQueue = originalQueue.toMutableList().apply {
            val origIdx = indexOfFirst { it.id == removed.id }
            if (origIdx >= 0) removeAt(origIdx)
        }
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
        originalQueue = listOf(active)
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
            autoplayNext && radioAutoplayEnabled && cur.currentTrack != null -> {
                advanceWithOnDemandRadio(cur.currentTrack)
            }
            else -> {
                releaseTransitionLocks()
                exoPlayer.pause()
                exoPlayer.seekTo(0L)
                _state.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L) }
            }
        }
    }

    private fun advanceWithOnDemandRadio(seedTrack: Track) {
        if (isClosedByUser) return
        acquireTransitionLocks()
        radioAdvanceJob?.cancel()
        radioAdvanceJob = scope.launch {
            val existingNext = _state.value.currentIndex + 1
            if (existingNext in _state.value.queue.indices) {
                _state.update { it.copy(currentIndex = existingNext, errorMessage = null) }
                loadAndPlayIndex(existingNext)
                return@launch
            }
            val fetched = runSuspendCatching { resolveRelatedRadioTracksSafe(seedTrack) }.getOrNull().orEmpty()
            if (isClosedByUser) {
                releaseTransitionLocks()
                return@launch
            }
            if (fetched.isNotEmpty()) {
                appendRelatedToQueueIfMissing(fetched)
            }
            val updated = _state.value
            val targetIdx = updated.currentIndex + 1
            if (targetIdx in updated.queue.indices) {
                _state.update { it.copy(currentIndex = targetIdx, errorMessage = null) }
                loadAndPlayIndex(targetIdx)
            } else {
                releaseTransitionLocks()
                exoPlayer.pause()
                exoPlayer.seekTo(0L)
                _state.update { it.copy(isPlaying = false, isBuffering = false, positionMs = 0L) }
            }
        }
    }

    fun skipPrevious() {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        val activePos = exoPlayer.currentPosition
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
        lastSeekTimestampMs = SystemClock.elapsedRealtime()
        lastGoodPlayingPositionMs = clamped
        pendingVideoSeekMs = if (isPlayerLoadedWithVideoSource) clamped else 0L
        pendingAudioSeekMs = if (!isPlayerLoadedWithVideoSource) clamped else 0L
        seekSnapRetried = false
        bufferingStartedAtMs = 0L
        totalVideoBufferingStartedAtMs = 0L
        lastStallCheckBufferedMs = -1L
        val unbufferedJump = clamped > exoPlayer.bufferedPosition || exoPlayer.playbackState == Player.STATE_ENDED
        _progressState.value = com.example.viewmodel.PlaybackProgress(
            positionMs = clamped,
            bufferedPositionMs = exoPlayer.bufferedPosition.coerceAtLeast(clamped),
            durationMs = dur
        )
        _state.update {
            it.copy(
                positionMs = clamped,
                errorMessage = null,
                videoErrorMessage = null,
                isBuffering = it.isBuffering || unbufferedJump
            )
        }

        val activeTrack = cur.currentTrack
        when (exoPlayer.playbackState) {
            Player.STATE_IDLE -> {
                if (activeTrack != null && cur.currentIndex in cur.queue.indices) {
                    if (cur.isVideoMode) {
                        recoverNativeVideoPlayback(
                            track = activeTrack,
                            activeIdx = cur.currentIndex,
                            savedPosMs = clamped,
                            reason = "seek while idle at ${clamped / 1000}s"
                        )
                    } else {
                        loadAndPlayIndex(
                            index = cur.currentIndex,
                            attemptStage = currentAttemptStage,
                            resumePositionMs = clamped
                        )
                    }
                }
            }
            Player.STATE_ENDED -> {
                exoPlayer.seekTo(clamped)
                exoPlayer.play()
            }
            else -> {
                exoPlayer.seekTo(clamped)
            }
        }
    }

    fun seekRelative(deltaMs: Long) {
        val cur = _state.value
        val basePos = if ((SystemClock.elapsedRealtime() - lastSeekTimestampMs) <= 4_500L && lastSeekTargetMs > 0L) {
            lastSeekTargetMs
        } else {
            exoPlayer.currentPosition
        }
        val target = if (cur.durationMs > 0L) {
            (basePos + deltaMs).coerceIn(0L, cur.durationMs)
        } else {
            (basePos + deltaMs).coerceAtLeast(0L)
        }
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
        val cur = _state.value
        if (cur.playbackSpeed == s && cur.playbackPitch == p) return
        _state.update { it.copy(playbackSpeed = s, playbackPitch = p) }
        if (isExoPlayerInitialized) {
            applyAudioOffloadPolicy(exoPlayer)
            exoPlayer.playbackParameters = PlaybackParameters(s, p)
        }
    }

    fun applyEqualizerPreset(preset: EqualizerPreset) {
        val cur = _state.value
        if (cur.eqPreset == preset && cur.eqBands == preset.bandGainsDb) return
        _state.update { it.copy(eqPreset = preset, eqBands = preset.bandGainsDb) }
        if (hasActiveEqualizerAdjustments(_state.value)) {
            if (isExoPlayerInitialized) applyAudioOffloadPolicy(exoPlayer)
            ensureEqualizerAttached()
            applyBandLevelsToAudioFx(preset.bandGainsDb)
        } else {
            releaseEqualizerIfIdle()
            if (isExoPlayerInitialized) applyAudioOffloadPolicy(exoPlayer)
        }
    }

    fun setEqualizerBand(bandIndex: Int, gainDb: Float) {
        val currentBands = _state.value.eqBands.toMutableList()
        if (bandIndex !in currentBands.indices) return
        currentBands[bandIndex] = gainDb.coerceIn(-10f, 10f)
        _state.update { it.copy(eqBands = currentBands) }
        if (hasActiveEqualizerAdjustments(_state.value)) {
            if (isExoPlayerInitialized) applyAudioOffloadPolicy(exoPlayer)
            ensureEqualizerAttached()
            applyBandLevelsToAudioFx(currentBands)
        } else {
            releaseEqualizerIfIdle()
            if (isExoPlayerInitialized) applyAudioOffloadPolicy(exoPlayer)
        }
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
        isLoadingTrackSetup = false
        playJob?.cancel()
        playJob = null
        videoSwitchJob?.cancel()
        videoSwitchJob = null
        auxJob?.cancel()
        auxJob = null
        radioAppendJob?.cancel()
        radioAppendJob = null
        radioAdvanceJob?.cancel()
        radioAdvanceJob = null
        releaseTransitionLocks()
        cancelSleepTimer()
        bufferingStartedAtMs = 0L
        totalVideoBufferingStartedAtMs = 0L
        lastStallCheckPositionMs = -1L
        lastStallCheckBufferedMs = -1L
        lastSeekTargetMs = 0L
        lastSeekTimestampMs = 0L
        lastGoodPlayingPositionMs = 0L
        seekSnapRetried = false
        currentResolvedStream = null
        currentResolvedVideo = null
        currentVideoTrackId = null
        isPlayerLoadedWithVideoSource = false
        triedVideoOptionIndices.clear()
        failedVideoUrls.clear()
        videoFreshReExtractCount = 0
        pendingVideoSeekMs = 0L
        pendingAudioSeekMs = 0L
        sameStreamRetryCount = 0
        lastPrefetchedForTrackId = null
        lastEndWarmupForTrackId = null
        originalQueue = emptyList()
        radioAppendedTrackIds.clear()
        activeStreamHeaders.set(emptyMap())
        runCatching { equalizer?.release() }
        equalizer = null
        if (isExoPlayerInitialized) {
            runCatching {
                exoPlayer.playWhenReady = false
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
        }
        _progressState.value = com.example.viewmodel.PlaybackProgress()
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
        mediaServiceStarted = false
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
        mediaServiceStarted = false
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
                val fetched = runSuspendCatching { relatedTracksResolver?.invoke(seedTrack) }.getOrNull().orEmpty()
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

    fun refreshCurrentStream() {
        val cur = _state.value
        if (cur.currentTrack == null) return
        val resumePos = resolveRecoveryPositionMs(exoPlayer.currentPosition, cur.positionMs)
        val nextStage = (currentAttemptStage + 1).coerceIn(1, MAX_RECOVERY_STAGE)
        loadAndPlayIndex(
            index = cur.currentIndex,
            attemptStage = nextStage,
            resumePositionMs = resumePos
        )
    }

    private fun loadAndPlayIndex(
        index: Int,
        attemptStage: Int = 0,
        resumePositionMs: Long = 0L,
        startInVideoMode: Boolean = false
    ) {
        if (isClosedByUser) return
        val track = _state.value.queue.getOrNull(index) ?: return
        val isRecovery = attemptStage > 0
        val wantsVideoMode = startInVideoMode && !isRecovery && track.isYouTubeVideoTrack()
        isLoadingTrackSetup = true
        try {
            acquireTransitionLocks()
            playJob?.cancel()
            videoSwitchJob?.cancel()
            if (!isRecovery) {
                auxJob?.cancel()
                currentAttemptStage = 0
                lastSeekTargetMs = 0L
                lastSeekTimestampMs = 0L
                lastGoodPlayingPositionMs = 0L
                seekSnapRetried = false
                currentResolvedStream = null
                currentResolvedVideo = null
                currentVideoTrackId = null
                isPlayerLoadedWithVideoSource = false
                triedVideoOptionIndices.clear()
                failedVideoUrls.clear()
                videoFreshReExtractCount = 0
                pendingVideoSeekMs = 0L
                pendingAudioSeekMs = 0L
                sameStreamRetryCount = 0
                skippedSegmentUuids.clear()
                lastEndWarmupForTrackId = null
                com.example.data.remote.YouTubeVideoClient.clearFailedClients(
                    BotBypassAudioResolver.extractVideoId(track)
                )
                // Keep playWhenReady = true across transitions so MediaSessionService retains foreground
                // priority and WakeLock continuity when auto-advancing with screen off.
                runCatching {
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    exoPlayer.playWhenReady = true
                }
            }
        _progressState.value = com.example.viewmodel.PlaybackProgress(
            positionMs = if (isRecovery) resumePositionMs else 0L,
            bufferedPositionMs = if (isRecovery) resumePositionMs else 0L,
            durationMs = if (isRecovery && _state.value.durationMs > 0L) _state.value.durationMs else track.durationSeconds * 1000L
        )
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
            // Wait until playback actually starts streaming cleanly (never compete with resolution/buffering
            // or log failed tracks into Room listen history), then stagger SponsorBlock & Lyrics lightly.
            auxJob = scope.launch {
                val ready = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                    _state.first { s ->
                        s.currentTrack?.id != track.id || (s.isPlaying && !s.isBuffering) || s.errorMessage != null
                    }
                }
                if (ready == null || isClosedByUser || _state.value.currentTrack?.id != track.id || _state.value.errorMessage != null) {
                    if (!isClosedByUser && _state.value.currentTrack?.id == track.id) {
                        _state.update { cur ->
                            if (cur.currentTrack?.id == track.id && cur.isLoadingLyrics) {
                                cur.copy(isLoadingLyrics = false)
                            } else cur
                        }
                    }
                    return@launch
                }
                val settleDelayMs = if (perfProfile.isLowRamDevice) 1_800L else 600L
                delay(settleDelayMs)
                if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch
                onTrackStarted?.invoke(track) ?: run {
                    scope.launch(Dispatchers.IO) {
                        val pauseHistory = runSuspendCatching { enginePreferencesRepo.preferencesFlow.first().pauseListenHistory }.getOrDefault(false)
                        runSuspendCatching { engineRepository.recordListenHistory(track, pauseHistory) }
                    }
                }
                if (perfProfile.isLowRamDevice) {
                    delay(1_200L)
                    if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch
                }
                val segments = if (sponsorBlockEnabled) {
                    runSuspendCatching {
                        sponsorBlockResolver?.invoke(track) ?: engineRepository.fetchSponsorBlockSegments(track)
                    }.getOrNull().orEmpty()
                } else emptyList()
                val lyrics = runSuspendCatching {
                    lyricsResolver?.invoke(track) ?: engineRepository.fetchTrackLyrics(track)
                }.getOrNull()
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
                val resolvedVideo = runSuspendCatching { videoStreamResolver?.invoke(track) }.getOrNull()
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

            val resolved = runSuspendCatching {
                resolveTrackStreamSafe(track, attemptStage)
            }.getOrElse { err ->
                if (isClosedByUser || _state.value.currentTrack?.id != track.id) {
                    releaseTransitionLocks()
                    return@launch
                }
                releaseTransitionLocks()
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

            if (isClosedByUser || _state.value.currentTrack?.id != track.id) {
                releaseTransitionLocks()
                return@launch
            }

            // Stop any active previous stream BEFORE swapping HTTP headers so old requests never inherit new headers
            if (exoPlayer.playbackState != Player.STATE_IDLE) {
                exoPlayer.stop()
            }
            isPlayerLoadedWithVideoSource = false
            bufferingStartedAtMs = 0L
            totalVideoBufferingStartedAtMs = 0L
            lastStallCheckPositionMs = -1L
            lastStallCheckBufferedMs = -1L
            currentResolvedStream = resolved
            sameStreamRetryCount = 0
            activeStreamHeaders.set(resolved.requestHeaders)

            exoPlayer.setSeekParameters(SeekParameters.DEFAULT)
            runCatching {
                val curParams = exoPlayer.trackSelectionParameters
                if (!curParams.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)) {
                    exoPlayer.trackSelectionParameters = curParams
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .build()
                }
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
                } else if (!isRecovery && !perfProfile.isLowRamDevice) {
                    radioAppendJob?.cancel()
                    radioAppendJob = scope.launch {
                        delay(2_200L)
                        if (isClosedByUser || _state.value.currentTrack?.id != track.id) return@launch
                        val fetched = runSuspendCatching { resolveRelatedRadioTracksSafe(track) }.getOrNull().orEmpty()
                        if (!isClosedByUser && _state.value.repeatMode == RepeatMode.OFF) {
                            appendRelatedToQueueIfMissing(fetched)
                        }
                    }
                }
            }

            ensureMediaSessionConnected()

            val mediaItem = buildMediaItem(activeTrackForPlayback, resolved)
            val startPosMs = resumePositionMs.coerceAtLeast(0L)
            if (startPosMs > 2_000L) {
                pendingAudioSeekMs = startPosMs
                lastSeekTargetMs = startPosMs
                lastSeekTimestampMs = SystemClock.elapsedRealtime()
                lastGoodPlayingPositionMs = startPosMs
                seekSnapRetried = false
            } else {
                pendingAudioSeekMs = 0L
            }
            exoPlayer.setMediaItem(mediaItem, startPosMs)
            val desiredAudioParams = PlaybackParameters(
                _state.value.playbackSpeed,
                _state.value.playbackPitch
            )
            if (exoPlayer.playbackParameters != desiredAudioParams) {
                exoPlayer.playbackParameters = desiredAudioParams
            }
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }
        } finally {
            isLoadingTrackSetup = false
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

    @Volatile
    private var mediaServiceStarted: Boolean = false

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
        if (!mediaServiceStarted) {
            runCatching {
                val serviceIntent = Intent(appContext, SonoraPlaybackService::class.java)
                androidx.core.content.ContextCompat.startForegroundService(appContext, serviceIntent)
                mediaServiceStarted = true
            }.onFailure { err ->
                Log.d("SonoraPlayer", "Deferred foreground start while backgrounded (MediaController keeps service bound): ${err.message}")
            }
        }
    }

    private fun hasActiveEqualizerAdjustments(state: PlaybackState = _state.value): Boolean {
        return state.eqPreset != EqualizerPreset.FLAT ||
            state.eqBands.any { kotlin.math.abs(it) >= 0.05f }
    }

    internal fun shouldDisableAudioOffload(state: PlaybackState = _state.value): Boolean {
        return hasActiveEqualizerAdjustments(state) ||
            kotlin.math.abs(state.playbackSpeed - 1.0f) >= 0.02f ||
            kotlin.math.abs(state.playbackPitch - 1.0f) >= 0.02f
    }

    private fun applyAudioOffloadPolicy(player: ExoPlayer) {
        val offloadMode = if (shouldDisableAudioOffload()) {
            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        } else {
            androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        }
        runCatching {
            val cur = player.trackSelectionParameters
            if (cur.audioOffloadPreferences.audioOffloadMode != offloadMode) {
                val offloadPrefs = androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(offloadMode)
                    .setIsGaplessSupportRequired(false)
                    .setIsSpeedChangeSupportRequired(false)
                    .build()
                player.trackSelectionParameters = cur.buildUpon()
                    .setAudioOffloadPreferences(offloadPrefs)
                    .build()
            }
        }
    }

    private fun releaseEqualizerIfIdle() {
        runCatching {
            equalizer?.enabled = false
            equalizer?.release()
        }
        equalizer = null
    }

    private fun ensureEqualizerAttached() {
        val sessionId = exoPlayer.audioSessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0 && _state.value.audioSessionId != sessionId) {
            _state.update { it.copy(audioSessionId = sessionId) }
        }
        if (!hasActiveEqualizerAdjustments()) {
            return
        }
        if (equalizer == null && sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            attachEqualizer(sessionId)
        }
    }

    private fun attachEqualizer(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        if (_state.value.audioSessionId != audioSessionId) {
            _state.update { it.copy(audioSessionId = audioSessionId) }
        }
        if (!hasActiveEqualizerAdjustments()) return
        runCatching {
            equalizer?.release()
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = true
            }
            applyBandLevelsToAudioFx(_state.value.eqBands)
        }
    }

    private fun applyBandLevelsToAudioFx(gainsDb: List<Float>) {
        if (gainsDb.isEmpty()) return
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

    private suspend fun resolveTrackStreamSafe(track: Track, attemptStage: Int): ResolvedAudioStream {
        streamUrlResolver?.let { return it(track, attemptStage) }
        val prefs = runSuspendCatching { enginePreferencesRepo.preferencesFlow.first() }
            .getOrDefault(com.example.model.UserPreferences())
        return engineRepository.resolvePlayableStreamUrl(
            track = track,
            pipedBaseUrl = prefs.pipedInstanceUrl,
            audioQuality = prefs.audioQuality,
            audioFormat = prefs.audioFormat,
            proxyPipedStreams = prefs.proxyPipedStreams,
            attemptStage = attemptStage
        )
    }

    private suspend fun resolveRelatedRadioTracksSafe(track: Track): List<Track> {
        relatedTracksResolver?.let { return it(track) }
        val prefs = runSuspendCatching { enginePreferencesRepo.preferencesFlow.first() }
            .getOrDefault(com.example.model.UserPreferences())
        return engineRepository.fetchRelatedRadioTracks(track, prefs.pipedInstanceUrl)
    }

    private fun warmTrackStreamInBackground(nextTrack: Track) {
        val externalPrefetch = streamPrefetcher
        if (externalPrefetch != null) {
            externalPrefetch(nextTrack)
            return
        }
        scope.launch(Dispatchers.IO) {
            val prefs = runSuspendCatching { enginePreferencesRepo.preferencesFlow.first() }
                .getOrDefault(com.example.model.UserPreferences())
            engineRepository.prefetchTrackStream(
                track = nextTrack,
                pipedBaseUrl = prefs.pipedInstanceUrl,
                audioQuality = prefs.audioQuality,
                audioFormat = prefs.audioFormat,
                proxyPipedStreams = prefs.proxyPipedStreams,
                isDownloaded = false,
                allowHeavyFallback = !perfProfile.isLowRamDevice
            )
        }
    }

    internal enum class AutoAdvanceDecision {
        SLEEP_PAUSE,
        RESTART_CURRENT,
        PLAY_NEXT_INDEX,
        FETCH_RADIO_AND_NEXT,
        STOP_AT_END
    }

    companion object {
        private const val MAX_RECOVERY_STAGE = 3
        private const val INITIAL_STARTUP_STALL_TIMEOUT_MS = 7_500L
        private const val VIDEO_BUFFERING_STALL_TIMEOUT_MS = 12_000L
        private const val VIDEO_CONTINUOUS_BUFFERING_CAP_MS = 20_000L
        private const val AUDIO_CONTINUOUS_BUFFERING_CAP_MS = 15_000L
        private const val BUFFERING_STALL_TIMEOUT_MS = 10_000L

        internal fun decideAutoAdvanceAction(
            state: PlaybackState,
            autoplayNext: Boolean,
            radioAutoplayEnabled: Boolean
        ): AutoAdvanceDecision {
            return when {
                state.sleepTimerEndOfTrack -> AutoAdvanceDecision.SLEEP_PAUSE
                state.repeatMode == RepeatMode.ONE -> AutoAdvanceDecision.RESTART_CURRENT
                state.repeatMode == RepeatMode.ALL -> AutoAdvanceDecision.PLAY_NEXT_INDEX
                !autoplayNext -> AutoAdvanceDecision.STOP_AT_END
                (state.currentIndex + 1) in state.queue.indices -> AutoAdvanceDecision.PLAY_NEXT_INDEX
                radioAutoplayEnabled && state.currentTrack != null -> AutoAdvanceDecision.FETCH_RADIO_AND_NEXT
                else -> AutoAdvanceDecision.STOP_AT_END
            }
        }

        @Volatile
        private var INSTANCE: SonoraPlaybackEngine? = null

        fun getInstance(context: Context): SonoraPlaybackEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SonoraPlaybackEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
