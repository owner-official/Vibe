package com.example.player

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Zero-permission, zero-allocation real-time PCM audio meter tapped directly from
 * ExoPlayer's AudioSink via [TeeAudioProcessor].
 *
 * Extracts both normalized overall loudness and low-pass bass energy in microseconds
 * so UI wave shaders can surge up and down from the middle in real time with the song.
 */
@OptIn(UnstableApi::class)
object SonoraAudioMeter : TeeAudioProcessor.AudioBufferSink {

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
    private var lastSampleAtMs: Long = 0L

    // Single-pole IIR low-pass state for bass isolation (~150 Hz cutoff)
    private val lpLock = Any()
    private var lpState: Float = 0f

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8_000)
        this.channelCount = channelCount.coerceAtLeast(1)
        this.pcmEncoding = encoding
        synchronized(lpLock) {
            lpState = 0f
        }
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        val remaining = buffer.remaining()
        if (remaining <= 0) return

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
        // Stride cleanly so even large buffers evaluate ~64 frames in <10 microseconds
        val stepFrames = (totalFrames / 64).coerceAtLeast(1)
        val stepBytes = stepFrames * frameBytes

        // Single-pole bass filter coefficient (~165 Hz normalized to effective decimated rate)
        val effRate = (sampleRate.toFloat() / stepFrames.toFloat()).coerceAtLeast(400f)
        val alphaBass = (1f - kotlin.math.exp(-2f * Math.PI.toFloat() * 165f / effRate)).coerceIn(0.05f, 0.75f)

        var sumSq = 0.0
        var bassSq = 0.0
        var count = 0
        var pos = buffer.position()
        val limit = buffer.limit()
        var lp = synchronized(lpLock) { lpState }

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

                lp += alphaBass * (mono - lp)
                sumSq += mono * mono
                bassSq += lp * lp
                count++
                pos += stepBytes
            }
        } finally {
            if (prevOrder != ByteOrder.LITTLE_ENDIAN) {
                buffer.order(prevOrder)
            }
        }
        synchronized(lpLock) {
            lpState = if (lp.isFinite()) lp else 0f
        }

        if (count <= 0) return

        val rms = sqrt(sumSq / count).toFloat()
        val bassRms = sqrt(bassSq / count).toFloat()

        // Musical perceptual compression (makes quiet vocals & loud drops both clearly visible)
        val normRms = (abs(rms) * 2.55f).pow(0.76f).coerceIn(0f, 1f)
        val normBass = (abs(bassRms) * 2.95f).pow(0.74f).coerceIn(0f, 1f)

        val prevRms = smoothedRms
        val rmsCoeff = if (normRms > prevRms) 0.56f else 0.22f
        smoothedRms = prevRms + (normRms - prevRms) * rmsCoeff

        val prevBass = smoothedBass
        val bassCoeff = if (normBass > prevBass) 0.62f else 0.20f
        smoothedBass = prevBass + (normBass - prevBass) * bassCoeff

        lastSampleAtMs = SystemClock.elapsedRealtime()
    }

    private fun Float.pow(exp: Float): Float = kotlin.math.exp(exp * kotlin.math.ln(this.coerceAtLeast(1e-6f)))

    fun isLiveFresh(nowMs: Long = SystemClock.elapsedRealtime()): Boolean =
        lastSampleAtMs > 0L && (nowMs - lastSampleAtMs) in 0L..420L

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

    fun reset() {
        smoothedRms = 0f
        smoothedBass = 0f
        synchronized(lpLock) {
            lpState = 0f
        }
        lastSampleAtMs = 0L
    }
}
