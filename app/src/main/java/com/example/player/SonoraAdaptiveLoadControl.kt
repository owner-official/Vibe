package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * Adaptive LoadControl for Owner's Vibe:
 *
 * - **Audio Mode (ALL songs — M4A, Saavn 320K AAC, Opus, HLS, Audius)**:
 *   Strictly enforces a 1-minute rolling fetch window:
 *   1. Fetches 1 minute (60s) of audio ahead on start.
 *   2. Stops network fetching completely while buffered ahead remains >= 30s.
 *   3. Once 30 seconds of playback crosses (buffered ahead drops < 30s), resumes fetching
 *      the next 1-minute window (back up to 60s ahead) and repeats seamlessly!
 *
 * - **Video Mode (YouTube Video playback)**:
 *   Uses continuous anti-cutoff buffering (`videoMinBufferMs..videoMaxBufferMs`) so native
 *   video playback never stalls at the 1-minute mark.
 *
 * Explicitly delegates every Media3 `LoadControl` method (including Java default methods) to
 * `DefaultLoadControl` so Kotlin delegation never skips default interface overrides.
 */
@OptIn(UnstableApi::class)
class SonoraAdaptiveLoadControl private constructor(
    private val isVideoModeProvider: () -> Boolean,
    private val delegate: DefaultLoadControl
) : LoadControl {

    constructor(
        isVideoModeProvider: () -> Boolean,
        videoMinBufferMs: Int,
        videoMaxBufferMs: Int,
        backBufferMs: Int
    ) : this(
        isVideoModeProvider = isVideoModeProvider,
        delegate = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                videoMinBufferMs,
                videoMaxBufferMs,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            )
            .setBackBuffer(backBufferMs, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    )

    @Volatile
    private var isAudioWindowLoading: Boolean = true

    override fun onPrepared(playerId: PlayerId) {
        isAudioWindowLoading = true
        delegate.onPrepared(playerId)
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>
    ) {
        delegate.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    override fun onStopped(playerId: PlayerId) {
        isAudioWindowLoading = true
        delegate.onStopped(playerId)
    }

    override fun onReleased(playerId: PlayerId) {
        isAudioWindowLoading = true
        delegate.onReleased(playerId)
    }

    override fun getAllocator(playerId: PlayerId): Allocator {
        return delegate.getAllocator(playerId)
    }

    override fun getBackBufferDurationUs(playerId: PlayerId): Long {
        return delegate.getBackBufferDurationUs(playerId)
    }

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean {
        return delegate.retainBackBufferFromKeyframe(playerId)
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (isVideoModeProvider()) {
            return delegate.shouldContinueLoading(parameters)
        }
        val nextLoading = evaluateRollingAudioLoading(
            bufferedDurationUs = parameters.bufferedDurationUs,
            currentlyLoading = isAudioWindowLoading
        )
        isAudioWindowLoading = nextLoading
        return nextLoading
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        return delegate.shouldStartPlayback(parameters)
    }

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long
    ): Boolean {
        return delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)
    }

    companion object {
        const val AUDIO_MIN_BUFFER_MS = 30_000
        const val AUDIO_MAX_BUFFER_MS = 60_000
        const val AUDIO_MIN_BUFFER_US = AUDIO_MIN_BUFFER_MS * 1_000L
        const val AUDIO_MAX_BUFFER_US = AUDIO_MAX_BUFFER_MS * 1_000L
        private const val BUFFER_FOR_PLAYBACK_MS = 650
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500

        /**
         * Pure state transition for the 1-minute rolling audio fetch window:
         * - Loads until buffered ahead reaches 60 seconds (1 minute).
         * - Stops loading while buffered ahead is between 30s and 60s.
         * - Resumes loading as soon as 30s crosses (buffered ahead < 30s), refilling back to 60s.
         */
        fun evaluateRollingAudioLoading(
            bufferedDurationUs: Long,
            currentlyLoading: Boolean
        ): Boolean {
            return when {
                bufferedDurationUs < AUDIO_MIN_BUFFER_US -> true
                bufferedDurationUs >= AUDIO_MAX_BUFFER_US -> false
                else -> currentlyLoading
            }
        }
    }
}
