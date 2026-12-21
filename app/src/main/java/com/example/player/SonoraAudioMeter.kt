package com.example.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Zero-permission, zero-allocation real-time PCM audio spectrum meter tapped directly from
 * ExoPlayer's AudioSink via [TeeAudioProcessor].
 *
 * Extracts overall loudness, 4 perceptual frequency bands (bass, low-mid, high-mid, treble),
 * and a transient beat pulse using adaptive dynamic-range compression so even loud-mastered
 * tracks surge clearly up and down in Aura Mode.
 */
@OptIn(UnstableApi::class)
object SonoraAudioMeter : TeeAudioProcessor.AudioBufferSink {

    @Volatile
    private var consumerGateActive: Boolean = false
    private val activeConsumers = AtomicInteger(0)

    /**
     * Minimum milliseconds between PCM buffer analyses. Set to 0L by default so unit tests
     * always analyze every buffer; playback engine raises this on real devices to reduce CPU load.
     */
    @Volatile
    var minSampleIntervalMs: Long = 0L

    fun setConsumerGateActive(active: Boolean) {
        consumerGateActive = active
    }

    fun acquireConsumer() {
        activeConsumers.incrementAndGet()
    }

    fun releaseConsumer() {
        while (true) {
            val cur = activeConsumers.get()
            if (cur <= 0) break
            if (activeConsumers.compareAndSet(cur, cur - 1)) break
        }
        if (activeConsumers.get() == 0) {
            reset()
        }
    }

    @Volatile
    private var sampleRateHz: Int = 44_100
    @Volatile
    private var channelCount: Int = 2
    @Volatile
    private var pcmEncoding: Int = C.ENCODING_PCM_16BIT

    @Volatile
    private var smoothedRms: Float = 0f
    @Volatile
    private var smoothedBass: Float = 0f
    @Volatile
    private var smoothedLowMid: Float = 0f
    @Volatile
    private var smoothedHighMid: Float = 0f
    @Volatile
    private var smoothedTreble: Float = 0f
    @Volatile
    private var smoothedBeat: Float = 0f
    @Volatile
    private var lastSampleAtMs: Long = 0L

    // Single-pole IIR filter states and adaptive contrast envelopes (synchronized via lpLock)
    private val lpLock = Any()
    private var lpBassState: Float = 0f
    private var lpLowMidState: Float = 0f
    private var lpHighMidState: Float = 0f

    private var cachedEffRate: Float = -1f
    private var cachedAlphaBass: Float = 0.1f
    private var cachedAlphaLowMid: Float = 0.25f
    private var cachedAlphaHighMid: Float = 0.45f

    private var envPeakRms: Float = 0.08f
    private var envFloorRms: Float = 0f
    private var envPeakBass: Float = 0.06f
    private var envPeakLowMid: Float = 0.05f
    private var envPeakHighMid: Float = 0.04f
    private var envPeakTreble: Float = 0.03f

    private var prevNormRms: Float = 0f
    private var prevNormBass: Float = 0f

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8_000)
        this.channelCount = channelCount.coerceAtLeast(1)
        this.pcmEncoding = encoding
        synchronized(lpLock) {
            lpBassState = 0f
            lpLowMidState = 0f
            lpHighMidState = 0f
            cachedEffRate = -1f
            envPeakRms = 0.08f
            envFloorRms = 0f
            envPeakBass = 0.06f
            envPeakLowMid = 0.05f
            envPeakHighMid = 0.04f
            envPeakTreble = 0.03f
            prevNormRms = 0f
            prevNormBass = 0f
        }
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        // Zero-cost early return when no visualizer UI (Aura Mode wave) is actively observing
        if (consumerGateActive && activeConsumers.get() <= 0) return

        val remaining = buffer.remaining()
        if (remaining <= 0) return

        val minInterval = minSampleIntervalMs
        if (minInterval > 0L) {
            val now = SystemClock.elapsedRealtime()
            val last = lastSampleAtMs
            if (last > 0L && (now - last) in 0L until minInterval) return
        }

        val ch = channelCount.coerceAtLeast(1)
        val encoding = pcmEncoding
        val sampleRate = sampleRateHz.coerceAtLeast(8_000)
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_FLOAT -> 4
            C.ENCODING_PCM_32BIT -> 4
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_8BIT -> 1
            else -> 2 // C.ENCODING_PCM_16BIT / default
        }
        val frameBytes = bytesPerSample * ch
        if (remaining < frameBytes) return

        val totalFrames = remaining / frameBytes
        // Evaluate up to ~192 frames for crisp 4-band separation with minimal Cortex-A55 CPU overhead
        val stepFrames = if (totalFrames <= 256) 1 else (totalFrames / 192).coerceAtLeast(1)
        val stepBytes = stepFrames * frameBytes

        val effRate = (sampleRate.toFloat() / stepFrames.toFloat()).coerceAtLeast(800f)
        val alphaBass: Float
        val alphaLowMid: Float
        val alphaHighMid: Float
        if (effRate == cachedEffRate) {
            alphaBass = cachedAlphaBass
            alphaLowMid = cachedAlphaLowMid
            alphaHighMid = cachedAlphaHighMid
        } else {
            val fBass = 175f.coerceAtMost(effRate * 0.16f)
            val fLowMid = 680f.coerceAtMost(effRate * 0.28f)
            val fHighMid = 2_100f.coerceAtMost(effRate * 0.42f)
            alphaBass = (1f - exp(-2f * PI.toFloat() * fBass / effRate)).coerceIn(0.03f, 0.72f)
            alphaLowMid = (1f - exp(-2f * PI.toFloat() * fLowMid / effRate)).coerceIn(0.08f, 0.85f)
            alphaHighMid = (1f - exp(-2f * PI.toFloat() * fHighMid / effRate)).coerceIn(0.18f, 0.94f)
            cachedEffRate = effRate
            cachedAlphaBass = alphaBass
            cachedAlphaLowMid = alphaLowMid
            cachedAlphaHighMid = alphaHighMid
        }

        var sumSq = 0.0
        var bassSq = 0.0
        var lowMidSq = 0.0
        var highMidSq = 0.0
        var trebleSq = 0.0
        var count = 0
        var pos = buffer.position()
        val limit = buffer.limit()

        var lp1: Float
        var lp2: Float
        var lp3: Float
        synchronized(lpLock) {
            lp1 = lpBassState
            lp2 = lpLowMidState
            lp3 = lpHighMidState
        }

        val prevOrder = buffer.order()
        if (prevOrder != ByteOrder.LITTLE_ENDIAN) {
            buffer.order(ByteOrder.LITTLE_ENDIAN)
        }
        try {
            while (pos + bytesPerSample <= limit) {
                val mono = when (encoding) {
                    C.ENCODING_PCM_FLOAT -> {
                        val raw = buffer.getFloat(pos)
                        if (raw.isFinite()) raw.coerceIn(-1f, 1f) else 0f
                    }
                    C.ENCODING_PCM_32BIT -> (buffer.getInt(pos) / 2_147_483_648f).coerceIn(-1f, 1f)
                    C.ENCODING_PCM_24BIT -> {
                        val b0 = buffer.get(pos).toInt() and 0xFF
                        val b1 = buffer.get(pos + 1).toInt() and 0xFF
                        val b2 = buffer.get(pos + 2).toInt() // signed high byte
                        val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                        (sample24 / 8_388_608f).coerceIn(-1f, 1f)
                    }
                    C.ENCODING_PCM_8BIT -> (((buffer.get(pos).toInt() and 0xFF) - 128) / 128f).coerceIn(-1f, 1f)
                    else -> (buffer.getShort(pos) / 32_768f).coerceIn(-1f, 1f)
                }

                lp1 += alphaBass * (mono - lp1)
                lp2 += alphaLowMid * (mono - lp2)
                lp3 += alphaHighMid * (mono - lp3)

                val lowMidSample = lp2 - lp1
                val highMidSample = lp3 - lp2
                val trebleSample = mono - lp3

                sumSq += mono * mono
                bassSq += lp1 * lp1
                lowMidSq += lowMidSample * lowMidSample
                highMidSq += highMidSample * highMidSample
                trebleSq += trebleSample * trebleSample
                count++
                pos += stepBytes
            }
        } finally {
            if (prevOrder != ByteOrder.LITTLE_ENDIAN) {
                buffer.order(prevOrder)
            }
        }

        if (count <= 0) return

        val rawRms = sqrt(sumSq / count).toFloat()
        val rawBass = sqrt(bassSq / count).toFloat()
        val rawLowMid = sqrt(lowMidSq / count).toFloat()
        val rawHighMid = sqrt(highMidSq / count).toFloat()
        val rawTreble = sqrt(trebleSq / count).toFloat()

        val normRms: Float
        val normBass: Float
        val normLowMid: Float
        val normHighMid: Float
        val normTreble: Float
        val beatTarget: Float

        synchronized(lpLock) {
            lpBassState = if (lp1.isFinite()) lp1 else 0f
            lpLowMidState = if (lp2.isFinite()) lp2 else 0f
            lpHighMidState = if (lp3.isFinite()) lp3 else 0f

            // Adaptive peak + floor tracking keeps compressed songs pumping clearly up and down
            envPeakRms = if (rawRms > envPeakRms) {
                envPeakRms + (rawRms - envPeakRms) * 0.36f
            } else {
                (envPeakRms + (rawRms - envPeakRms) * 0.024f).coerceAtLeast(0.06f)
            }
            envFloorRms = if (rawRms < envFloorRms) {
                envFloorRms + (rawRms - envFloorRms) * 0.20f
            } else {
                (envFloorRms + (rawRms - envFloorRms) * 0.015f).coerceAtMost(envPeakRms * 0.68f)
            }

            envPeakBass = updateBandPeak(envPeakBass, rawBass, 0.045f)
            envPeakLowMid = updateBandPeak(envPeakLowMid, rawLowMid, 0.038f)
            envPeakHighMid = updateBandPeak(envPeakHighMid, rawHighMid, 0.030f)
            envPeakTreble = updateBandPeak(envPeakTreble, rawTreble, 0.022f)

            normRms = computeDynamicLevel(rawRms, envFloorRms * 0.55f, envPeakRms, absGain = 2.35f)
            normBass = computeDynamicLevel(rawBass, envFloorRms * 0.25f, envPeakBass, absGain = 2.75f)
            normLowMid = computeDynamicLevel(rawLowMid, envFloorRms * 0.20f, envPeakLowMid, absGain = 3.10f)
            normHighMid = computeDynamicLevel(rawHighMid, envFloorRms * 0.14f, envPeakHighMid, absGain = 3.65f)
            normTreble = computeDynamicLevel(rawTreble, envFloorRms * 0.10f, envPeakTreble, absGain = 4.20f)

            val bassRise = (normBass - prevNormBass).coerceAtLeast(0f)
            val rmsRise = (normRms - prevNormRms).coerceAtLeast(0f)
            beatTarget = ((bassRise * 2.4f + rmsRise * 1.6f) + normBass * 0.32f).coerceIn(0f, 1f)
            prevNormBass = normBass
            prevNormRms = normRms
        }

        val prevRms = smoothedRms
        smoothedRms = prevRms + (normRms - prevRms) * (if (normRms > prevRms) 0.58f else 0.22f)

        val prevBass = smoothedBass
        smoothedBass = prevBass + (normBass - prevBass) * (if (normBass > prevBass) 0.66f else 0.20f)

        val prevLowMid = smoothedLowMid
        smoothedLowMid = prevLowMid + (normLowMid - prevLowMid) * (if (normLowMid > prevLowMid) 0.62f else 0.22f)

        val prevHighMid = smoothedHighMid
        smoothedHighMid = prevHighMid + (normHighMid - prevHighMid) * (if (normHighMid > prevHighMid) 0.60f else 0.24f)

        val prevTreble = smoothedTreble
        smoothedTreble = prevTreble + (normTreble - prevTreble) * (if (normTreble > prevTreble) 0.62f else 0.26f)

        val prevBeat = smoothedBeat
        smoothedBeat = if (beatTarget > prevBeat) {
            prevBeat + (beatTarget - prevBeat) * 0.78f
        } else {
            prevBeat * 0.80f
        }.coerceIn(0f, 1f)

        lastSampleAtMs = SystemClock.elapsedRealtime()
    }

    private fun updateBandPeak(current: Float, sample: Float, floorMin: Float): Float =
        if (sample > current) {
            current + (sample - current) * 0.38f
        } else {
            (current + (sample - current) * 0.025f).coerceAtLeast(floorMin)
        }

    private fun computeDynamicLevel(raw: Float, floor: Float, peak: Float, absGain: Float): Float {
        if (raw <= 0.002f) return 0f
        val absLevel = (abs(raw) * absGain).pow(0.84f).coerceIn(0f, 1f)
        val span = max(peak - floor, 0.04f)
        val relLevel = ((raw - floor) / span).coerceIn(0f, 1f).pow(1.22f)
        val gate = (absLevel * 1.45f).coerceIn(0f, 1f)
        return ((absLevel * 0.40f + relLevel * 0.65f) * gate).coerceIn(0f, 1f)
    }

    private fun Float.pow(exp: Float): Float = exp(exp * ln(this.coerceAtLeast(1e-6f)))

    fun isLiveFresh(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        lastSampleAtMs > 0L && (nowMs - lastSampleAtMs) in 0L..750L

    fun currentAmplitude(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedRms.coerceIn(0f, 1f)
    }

    fun currentBassEnergy(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedBass.coerceIn(0f, 1f)
    }

    fun currentLowMidEnergy(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedLowMid.coerceIn(0f, 1f)
    }

    fun currentHighMidEnergy(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedHighMid.coerceIn(0f, 1f)
    }

    fun currentTrebleEnergy(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedTreble.coerceIn(0f, 1f)
    }

    fun currentBeatPulse(isPlaying: Boolean): Float {
        if (!isPlaying) return 0f
        if (!isLiveFresh()) return -1f
        return smoothedBeat.coerceIn(0f, 1f)
    }

    /**
     * Zero-allocation snapshot into a caller-owned `FloatArray` (size >= 6):
     * `[amp, bass, lowMid, highMid, treble, beat]`. Returns `false` if PCM isn't active/fresh.
     */
    fun readSpectrumInto(isPlaying: Boolean, out: FloatArray): Boolean {
        if (!isPlaying || out.size < 6 || !isLiveFresh()) return false
        out[0] = smoothedRms.coerceIn(0f, 1f)
        out[1] = smoothedBass.coerceIn(0f, 1f)
        out[2] = smoothedLowMid.coerceIn(0f, 1f)
        out[3] = smoothedHighMid.coerceIn(0f, 1f)
        out[4] = smoothedTreble.coerceIn(0f, 1f)
        out[5] = smoothedBeat.coerceIn(0f, 1f)
        return true
    }

    fun reset() {
        smoothedRms = 0f
        smoothedBass = 0f
        smoothedLowMid = 0f
        smoothedHighMid = 0f
        smoothedTreble = 0f
        smoothedBeat = 0f
        synchronized(lpLock) {
            lpBassState = 0f
            lpLowMidState = 0f
            lpHighMidState = 0f
            envPeakRms = 0.08f
            envFloorRms = 0f
            envPeakBass = 0.06f
            envPeakLowMid = 0.05f
            envPeakHighMid = 0.04f
            envPeakTreble = 0.03f
            prevNormRms = 0f
            prevNormBass = 0f
        }
        lastSampleAtMs = 0L
    }
}
