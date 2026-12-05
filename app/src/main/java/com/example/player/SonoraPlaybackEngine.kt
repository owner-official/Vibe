package com.example.player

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
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.data.remote.NetworkModule
import java.util.concurrent.atomic.AtomicReference
import com.example.model.EqualizerPreset
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.ResolvedAudioStream
import com.example.model.SponsorSegment
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class SonoraPlaybackEngine private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    var onTrackStarted: ((Track) -> Unit)? = null
    var onStreamFallbackNotice: ((String) -> Unit)? = null
    var streamUrlResolver: (suspend (Track, Int) -> ResolvedAudioStream)? = null
    var sponsorBlockResolver: (suspend (Track) -> List<SponsorSegment>)? = null
    var lyricsResolver: (suspend (Track) -> TrackLyrics?)? = null
    var relatedTracksResolver: (suspend (Track) -> List<Track>)? = null

    private var equalizer: Equalizer? = null
    private var sleepTimerJob: Job? = null
    private var playJob: Job? = null
    private var auxJob: Job? = null
    private var radioAppendJob: Job? = null
    private var autoplayNext: Boolean = true
    private var sponsorBlockEnabled: Boolean = true
    private var radioAutoplayEnabled: Boolean = true
    private var originalQueue: List<Track> = emptyList()
    private var currentAttemptStage: Int = 0
    private val skippedSegmentUuids = mutableSetOf<String>()
    private val activeStreamHeaders = AtomicReference<Map<String, String>>(emptyMap())

    val exoPlayer: ExoPlayer by lazy {
        val mediaHttpClient = NetworkModule.rawHttpClient.newBuilder()
            .addInterceptor { chain ->
                val original = chain.request()
                val headers = activeStreamHeaders.get()
                if (headers.isEmpty()) {
                    chain.proceed(original)
                } else {
                    val builder = original.newBuilder()
                    headers.forEach { (k, v) ->
                        if (v.isNotBlank()) builder.header(k, v)
                    }
                    chain.proceed(builder.build())
                }
            }
            .build()

        val okHttpFactory = OkHttpDataSource.Factory(mediaHttpClient)
        val dataSourceFactory = DefaultDataSource.Factory(appContext, okHttpFactory)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                15_000, // minBufferMs
                60_000, // maxBufferMs (reduces rapid range hits on googlevideo.com)
                1_500,  // bufferForPlaybackMs
                3_000   // bufferForPlaybackAfterRebufferMs
            )
            .build()

        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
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
                    _state.update { it.copy(isBuffering = true, errorMessage = null) }
                }
                Player.STATE_READY -> {
                    val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: ((_state.value.currentTrack?.durationSeconds ?: 0) * 1000L)
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            durationMs = dur,
                            errorMessage = null
                        )
                    }
                    ensureEqualizerAttached()
                }
                Player.STATE_ENDED -> {
                    _state.update { it.copy(isBuffering = false, isPlaying = false) }
                    if (_state.value.sleepTimerEndOfTrack) {
                        cancelSleepTimer()
                        exoPlayer.pause()
                    } else if (_state.value.repeatMode == RepeatMode.ONE) {
                        exoPlayer.seekTo(0L)
                        exoPlayer.play()
                    } else if (autoplayNext) {
                        skipNext(fromAutoAdvance = true)
                    }
                }
                Player.STATE_IDLE -> {
                    _state.update { it.copy(isBuffering = false) }
                }
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachEqualizer(audioSessionId)
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w("SonoraPlayer", "Playback error (stage $currentAttemptStage): ${error.errorCodeName} - ${error.message}", error)
            val current = _state.value.currentTrack
            val activeIdx = _state.value.currentIndex
            if (current != null &&
                current.source != TrackSource.LOCAL &&
                currentAttemptStage < 2 &&
                activeIdx in _state.value.queue.indices
            ) {
                val savedPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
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
                if (track != null && (exoPlayer.isPlaying || curState.isBuffering)) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                        ?: (track.durationSeconds * 1000L)
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }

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
                }
                delay(350L)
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

    fun playQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourceLabel: String = "Queue",
        shuffle: Boolean = false
    ) {
        if (tracks.isEmpty()) return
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
                errorMessage = null
            )
        }
        loadAndPlayIndex(activeIndex)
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
        _state.update { it.copy(queue = cur.queue + track) }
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
                exoPlayer.pause()
                exoPlayer.seekTo(0L)
                _state.update { it.copy(isPlaying = false, positionMs = 0L) }
            }
        }
    }

    fun skipPrevious() {
        val cur = _state.value
        if (cur.queue.isEmpty()) return
        if (exoPlayer.currentPosition > 3_500L) {
            exoPlayer.seekTo(0L)
            _state.update { it.copy(positionMs = 0L) }
            return
        }
        val prevIndex = if (cur.currentIndex > 0) cur.currentIndex - 1 else cur.queue.lastIndex
        _state.update { it.copy(currentIndex = prevIndex, errorMessage = null) }
        loadAndPlayIndex(prevIndex)
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        exoPlayer.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    fun seekRelative(deltaMs: Long) {
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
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
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.update { it.copy(repeatMode = next) }
    }

    fun setPlaybackParameters(speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.5f, 2.0f)
        val p = pitch.coerceIn(0.5f, 2.0f)
        exoPlayer.playbackParameters = PlaybackParameters(s, p)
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
                exoPlayer.pause()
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

    fun stopAndClear() {
        playJob?.cancel()
        cancelSleepTimer()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        _state.update {
            PlaybackState(
                playbackSpeed = it.playbackSpeed,
                playbackPitch = it.playbackPitch,
                eqPreset = it.eqPreset,
                eqBands = it.eqBands
            )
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
        _state.update { cur ->
            val existingIds = cur.queue.map { it.id }.toSet()
            val fresh = candidates.filter { it.id !in existingIds }.take(10)
            if (fresh.isEmpty()) cur else cur.copy(queue = cur.queue + fresh)
        }
    }

    private fun loadAndPlayIndex(
        index: Int,
        attemptStage: Int = 0,
        resumePositionMs: Long = 0L
    ) {
        val track = _state.value.queue.getOrNull(index) ?: return
        val isRecovery = attemptStage > 0
        playJob?.cancel()
        if (!isRecovery) {
            auxJob?.cancel()
            currentAttemptStage = 0
            skippedSegmentUuids.clear()
        }
        _state.update {
            it.copy(
                currentTrack = track,
                currentIndex = index,
                isBuffering = true,
                positionMs = if (isRecovery) resumePositionMs else 0L,
                durationMs = if (isRecovery && it.durationMs > 0L) it.durationMs else track.durationSeconds * 1000L,
                activeStreamEngine = "",
                audioCodecBadge = if (isRecovery) it.audioCodecBadge else "",
                sponsorSegments = if (isRecovery) it.sponsorSegments else emptyList(),
                chapters = if (isRecovery) it.chapters else emptyList(),
                lyrics = if (isRecovery) it.lyrics else null,
                isLoadingLyrics = !isRecovery,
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
            val resolved = runCatching {
                streamUrlResolver?.invoke(track, attemptStage)
                    ?: ResolvedAudioStream(url = track.streamUrl, resolvedVia = "Direct")
            }.getOrElse { err ->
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

            // Bind exact per-stream HTTP headers (matched User-Agent + X-Goog-Visitor-Id) before ExoPlayer connects
            activeStreamHeaders.set(resolved.requestHeaders)

            val codecBadge = buildString {
                if (resolved.audioCodecLabel.isNotBlank()) append(resolved.audioCodecLabel)
                if (resolved.bitrateKbps > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${resolved.bitrateKbps}kbps")
                }
            }

            _state.update { cur ->
                val bestDur = when {
                    resolved.durationMs > 0L -> resolved.durationMs
                    cur.durationMs > 0L -> cur.durationMs
                    else -> track.durationSeconds * 1000L
                }
                cur.copy(
                    activeStreamEngine = "",
                    audioCodecBadge = codecBadge,
                    durationMs = bestDur,
                    chapters = if (resolved.chapters.isNotEmpty()) resolved.chapters else cur.chapters
                )
            }

            // Auto-Radio: keep queue populated when near the end of PlayingQueue
            if (radioAutoplayEnabled && _state.value.currentIndex >= _state.value.queue.lastIndex) {
                if (resolved.relatedTracks.isNotEmpty()) {
                    appendRelatedToQueueIfMissing(resolved.relatedTracks)
                } else if (!isRecovery) {
                    radioAppendJob?.cancel()
                    radioAppendJob = scope.launch {
                        val fetched = runCatching { relatedTracksResolver?.invoke(track) }.getOrNull().orEmpty()
                        appendRelatedToQueueIfMissing(fetched)
                    }
                }
            }

            ensureMediaSessionConnected()

            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setDisplayTitle(track.title)
                .setArtist(track.artistName)
                .setAlbumTitle(track.genre.ifBlank { "Sonora" })
                .apply {
                    track.artworkUrl?.takeIf { it.startsWith("http") }?.let { setArtworkUri(Uri.parse(it)) }
                }
                .build()

            val mediaItem = MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(Uri.parse(resolved.url))
                .setMediaMetadata(metadata)
                .build()

            exoPlayer.stop()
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

    private var controllerFuture: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null

    private fun ensureMediaSessionConnected() {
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
            appContext.startService(Intent(appContext, SonoraPlaybackService::class.java))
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
        @Volatile
        private var INSTANCE: SonoraPlaybackEngine? = null

        fun getInstance(context: Context): SonoraPlaybackEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: SonoraPlaybackEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
