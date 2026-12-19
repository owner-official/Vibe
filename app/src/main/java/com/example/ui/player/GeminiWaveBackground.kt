package com.example.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.media.audiofx.Visualizer
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.player.SonoraAudioMeter
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal val ObsidianPillBg = Color(0xFF07080B)
internal val GeminiCoreWhite = Color(0xFFFFFFFF)
internal val GeminiCoreIce = Color(0xFFDDF2FF)
internal val GeminiSkyCyan = Color(0xFF66D9FF)
internal val GeminiVividBlue = Color(0xFF2979FF)
internal val GeminiCobaltHaze = Color(0xFF0F3D99)

@Language("AGSL")
private const val GEMINI_WAVE_AGSL = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iAmp;      // 0.0 -> 1.0 overall loudness
    uniform float iBass;     // 0.0 -> 1.0 low-end surge
    uniform float4 iBands;   // x=bass, y=lowMid, z=highMid, w=treble
    uniform float iBeat;     // 0.0 -> 1.0 transient kick/beat surge
    uniform float iAurora;   // 0.0 (Gemini Blue) -> 1.0 (Silky Aurora Spectrum)
    uniform float iActive;   // 0.0 (dim standby) -> 1.0 (full glow)
    uniform float iCornerPx; // Corner radius in pixels for bottom-corner wrap

    float hash(float2 p) {
        return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * (3.0 - 2.0 * f);
        return mix(
            mix(hash(i + float2(0.0, 0.0)), hash(i + float2(1.0, 0.0)), u.x),
            mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), u.x),
            u.y
        );
    }

    // Smooth polynomial max so overlapping frequency domes melt together like liquid silk
    float smax(float a, float b, float k) {
        float h = clamp(0.5 + 0.5 * (a - b) / max(k, 0.001), 0.0, 1.0);
        return mix(b, a, h) + k * h * (1.0 - h);
    }

    // Single-pass C-infinity cosine spectrum — seamless multi-hue flow with zero color seams
    float3 smoothAuroraSpectrum(float phase) {
        float tau = 6.2831853;
        float3 col = 0.56 + 0.44 * cos(tau * (phase + float3(0.00, 0.28, 0.62)));
        return mix(col, float3(0.45, 0.85, 1.0), 0.14);
    }

    float gaussianDome(float x, float center, float width) {
        float dx = (x - center) / max(width, 0.07);
        return exp(-(dx * dx));
    }

    half4 main(float2 fragCoord) {
        float2 safeRes = max(iResolution, float2(1.0));
        float2 uv = fragCoord / safeRes;

        // Android fragCoord.y = 0 is TOP; convert to bottom-anchored coordinates
        float y = 1.0 - uv.y;
        float x = uv.x;

        // Rounded bottom-corner wrap along bottom-left and bottom-right curves
        float r = clamp(iCornerPx, 2.0, min(safeRes.x, safeRes.y) * 0.49);
        float2 halfBox = safeRes * 0.5 - float2(r);
        float2 centered = fragCoord - safeRes * 0.5;
        float2 q = max(abs(centered) - halfBox, float2(0.0));
        float cornerArcFactor = 0.0;
        if (fragCoord.y > safeRes.y * 0.45) {
            float distFromOuterWall = max(0.0, r - length(q));
            float edgeBlend = smoothstep(0.0, 1.0, (abs(x - 0.5) * 2.0 - 0.56) / 0.44);
            cornerArcFactor = edgeBlend * smoothstep(r * 1.15, 0.0, distFromOuterWall);
        }
        float yWrapped = max(0.0, y - cornerArcFactor * 0.13);

        // 2-octave smooth domain-warped fluid noise (budget 4GB RAM friendly)
        float t = iTime;
        float n1 = noise(float2(x * 2.4 + t * 0.22, yWrapped * 1.9 - t * 0.17));
        float n2 = noise(float2(x * 4.1 - t * 0.26 + n1 * 0.65, yWrapped * 2.6 + t * 0.13));
        float fluidFlow = n1 * 0.64 + n2 * 0.36;
        float xWarped = x + (fluidFlow - 0.5) * 0.085;

        float amp = clamp(iAmp, 0.0, 1.0);
        float bass = clamp(max(iBass, iBands.x), 0.0, 1.0);
        float lowMid = clamp(iBands.y, 0.0, 1.0);
        float highMid = clamp(iBands.z, 0.0, 1.0);
        float treble = clamp(iBands.w, 0.0, 1.0);
        float beat = clamp(iBeat, 0.0, 1.0);
        float active = clamp(iActive, 0.0, 1.0);

        // 5 wide, creamy Gaussian spectrum lobes rising up and down with live frequency bands
        float c0 = 0.14 + 0.028 * sin(t * 0.52 + 0.4);
        float c1 = 0.32 + 0.032 * cos(t * 0.48 + 1.5);
        float c2 = 0.50 + 0.026 * sin(t * 0.62);
        float c3 = 0.68 + 0.032 * sin(t * 0.50 + 2.6);
        float c4 = 0.86 + 0.028 * cos(t * 0.55 + 3.9);

        float g0 = gaussianDome(xWarped, c0, 0.17 + 0.03 * bass);
        float g1 = gaussianDome(xWarped, c1, 0.18 + 0.03 * lowMid);
        float g2 = gaussianDome(xWarped, c2, 0.22 + 0.04 * max(bass, beat));
        float g3 = gaussianDome(xWarped, c3, 0.18 + 0.03 * highMid);
        float g4 = gaussianDome(xWarped, c4, 0.17 + 0.03 * treble);

        float centerEnergy = clamp(bass * 0.58 + lowMid * 0.24 + beat * 0.46, 0.0, 1.0);

        // Dramatic dynamic vertical range: quiet passages sit low (~0.10), beat peaks surge up (~0.84)
        float h0 = (0.09 + 0.64 * clamp(bass * 0.82 + lowMid * 0.24, 0.0, 1.0)) * g0;
        float h1 = (0.10 + 0.68 * clamp(lowMid * 0.86 + bass * 0.24, 0.0, 1.0)) * g1;
        float h2 = (0.11 + 0.75 * centerEnergy) * g2;
        float h3 = (0.10 + 0.68 * clamp(highMid * 0.88 + lowMid * 0.20, 0.0, 1.0)) * g3;
        float h4 = (0.09 + 0.64 * clamp(treble * 0.86 + highMid * 0.24, 0.0, 1.0)) * g4;

        float crestL = smax(h0, h1, 0.14);
        float crestR = smax(h3, h4, 0.14);
        float crestSides = smax(crestL, crestR, 0.15);
        float spectrumCrest = smax(h2, crestSides, 0.16);
        float modulatedCrest = spectrumCrest * mix(0.86, 1.14, fluidFlow);
        float combinedCrest = clamp((0.06 + modulatedCrest) * mix(0.40, 1.0, active), 0.04, 0.90);

        float upperFeather = smoothstep(0.99, 0.06, y);
        float mistMask = exp(-pow(max(yWrapped / max(combinedCrest * 1.48, 0.10), 0.0001), 1.35)) * upperFeather;
        float bodyMask = exp(-pow(max(yWrapped / max(combinedCrest, 0.05), 0.0001), 1.62)) * upperFeather;
        float peakHighlight = exp(-pow(max(yWrapped / max(combinedCrest * 0.86, 0.045), 0.0001), 1.85)) *
            clamp(h2 * 1.15 + crestSides * 0.85, 0.0, 1.0) * upperFeather;

        // Obsidian base -> Cobalt -> Vivid Gemini Blue -> Sky Cyan + continuous Aurora spectrum
        float3 obsidian   = float3(0.0275, 0.0314, 0.0431); // #07080B
        float3 cobaltHaze = float3(0.0588, 0.2392, 0.6000); // #0F3D99
        float3 geminiBlue = float3(0.1608, 0.4745, 1.0000); // #2979FF
        float3 skyCyan    = float3(0.4000, 0.8510, 1.0000); // #66D9FF

        float3 blueMist = mix(cobaltHaze, geminiBlue, clamp(bodyMask * 1.08, 0.0, 1.0));
        blueMist = mix(blueMist, skyCyan, clamp(peakHighlight * 0.88, 0.0, 1.0));

        float spectralPhase = xWarped * 0.78 - t * 0.14 + (fluidFlow - 0.5) * 0.14;
        float3 auroraMist = smoothAuroraSpectrum(spectralPhase);
        float3 upperAuroraBlended = mix(auroraMist, mix(geminiBlue, skyCyan, 0.45), 0.24 * smoothstep(0.28, 0.92, y));
        float3 waveColor = mix(blueMist, upperAuroraBlended, clamp(iAurora, 0.0, 1.0));

        float peakEnergy = max(max(bass, centerEnergy), max(highMid, treble));
        float intensity = mix(0.24, 0.96, active) * (0.64 + 0.42 * max(amp, peakEnergy));
        float pocketShade = mix(0.84, 1.10, smoothstep(0.16, 0.86, n2));

        float3 col = obsidian;
        col += waveColor * mistMask * 0.44 * intensity;
        col = mix(col, waveColor * pocketShade, clamp(bodyMask * 0.80 * intensity, 0.0, 0.90));
        col += mix(skyCyan, auroraMist, clamp(iAurora * 0.58, 0.0, 1.0)) * peakHighlight * 0.30 * intensity;

        // White-hot rim tracing the bottom edge and rising into live beat peaks
        float localRimReach = clamp(0.026 + combinedCrest * 0.16 + beat * 0.055 * g2, 0.02, 0.22);
        float coreHeight = localRimReach * mix(0.50, 1.0, active);
        float coreMask = exp(-pow(max(yWrapped / max(coreHeight, 0.016), 0.0001), 1.55));
        float cornerGlow = cornerArcFactor * exp(-pow(max(yWrapped / 0.22, 0.0001), 1.45)) * 0.44 * intensity;
        coreMask = clamp(coreMask + cornerGlow * 0.40, 0.0, 1.0);

        float3 iceWhite = mix(float3(0.8667, 0.9490, 1.0000), float3(1.0, 1.0, 1.0), clamp(coreMask * 1.28, 0.0, 1.0));
        col = mix(col, iceWhite, clamp(coreMask * 0.92 * intensity, 0.0, 0.96));

        float topSheen = exp(-uv.y * 28.0) * 0.04;
        col += float3(0.80, 0.88, 1.0) * topSheen;

        return half4(clamp(col, 0.0, 1.0), 1.0);
    }
"""

/**
 * Bakes ONE monochrome white Gaussian-blurred halo bitmap in memory for the lifetime of the pill,
 * then tints it dynamically on draw via ColorFilter.tint(...) — zero bitmap reallocations across track changes.
 */
private fun bakeMonochromeBlurredHaloBitmap(): ImageBitmap {
    val w = 192
    val h = 76
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(16f, 20f, w - 16f, h - 14f, 24f, 24f, paint)
    return bmp.asImageBitmap()
}

/**
 * Pre-bakes ONE static 160x80 white Gaussian dome bitmap ONCE for API < 33 fallback so each
 * animation frame only issues tinted drawImage() blits with ZERO per-frame Brush allocations.
 */
private fun bakeWhiteGaussianDomeBitmap(): ImageBitmap {
    val w = 160
    val h = 80
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(w * h)
    val cx = w * 0.5f
    val rx = w * 0.34f
    val ry = h * 0.78f
    for (y in 0 until h) {
        val dy = ((h - 1 - y) / ry).coerceAtLeast(0f)
        val vy = exp(-(dy * dy) * 1.45f)
        val rowOffset = y * w
        for (x in 0 until w) {
            val dx = (x - cx) / rx
            val vx = exp(-(dx * dx))
            val alpha = (vx * vy * 255f).roundToInt().coerceIn(0, 255)
            pixels[rowOffset + x] = (alpha shl 24) or 0x00FFFFFF
        }
    }
    bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    return bmp.asImageBitmap()
}

/**
 * Floating "Gemini Live / Aura Mode" liquid-silk bottom wave pill container:
 * - Obsidian `#07080B` luxury container with `28.dp` rounded corners & `0.8.dp` specular border
 * - Zero per-frame composable recompositions: animated state is read strictly inside `drawBehind`
 * - Pauses frame loop automatically when `!isPlaying` (after settle), covered (`paused`), or app lifecycle < RESUMED
 * - Android 13+ (API 33+): single-pass AGSL `RuntimeShader` with 5-lobe live frequency spectrum
 * - Android 12 & below (API < 33): static pre-baked white Gaussian dome `ImageBitmap` composited via `ColorFilter.tint`
 */
@Composable
fun GeminiWavePill(
    amplitude: Float,
    bassEnergy: Float = amplitude,
    isPlaying: Boolean,
    auroraMix: Float = 0.72f,
    outerGlowAccent: Color = GeminiVividBlue,
    cornerRadius: Dp = 28.dp,
    useRealtimeAudioMeter: Boolean = true,
    trackSeedKey: String = "",
    paused: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val smoothedAmpState = remember { mutableFloatStateOf(0.05f) }
    val smoothedBassState = remember { mutableFloatStateOf(0.05f) }
    val smoothedLowMidState = remember { mutableFloatStateOf(0.05f) }
    val smoothedHighMidState = remember { mutableFloatStateOf(0.05f) }
    val smoothedTrebleState = remember { mutableFloatStateOf(0.05f) }
    val smoothedBeatState = remember { mutableFloatStateOf(0.04f) }
    val waveTimeState = remember { mutableFloatStateOf(0f) }

    val smoothActiveState = animateFloatAsState(
        targetValue = if (isPlaying && !paused) 1f else 0.28f,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "gemini_wave_active"
    )
    val smoothAuroraState = animateFloatAsState(
        targetValue = auroraMix.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 220f),
        label = "gemini_wave_aurora"
    )

    val trackTiming = remember(trackSeedKey) {
        val h = abs(trackSeedKey.hashCode())
        val phase = ((h % 360) / 180f) * PI.toFloat()
        val beatsPerSec = 1.53f + ((h / 17) % 100) / 100f * 0.57f
        phase to beatsPerSec
    }

    val perf = com.example.util.LocalPerformanceProfile.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Pre-allocated scratch buffer for zero-allocation PCM spectrum snapshots
    val spectrumScratch = remember { FloatArray(6) }

    LaunchedEffect(isPlaying, paused, useRealtimeAudioMeter, perf.isLowRamDevice, trackTiming, lifecycleOwner) {
        if (paused) {
            smoothedAmpState.floatValue = 0.05f
            smoothedBassState.floatValue = 0.05f
            smoothedLowMidState.floatValue = 0.05f
            smoothedHighMidState.floatValue = 0.05f
            smoothedTrebleState.floatValue = 0.05f
            smoothedBeatState.floatValue = 0.04f
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (isPlaying) {
                var lastNanos = 0L
                var simTime = trackTiming.first
                val beatsPerSec = trackTiming.second
                while (isActive) {
                    withFrameNanos { nanos ->
                        if (lastNanos != 0L) {
                            val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                            val hasLivePcm = useRealtimeAudioMeter &&
                                SonoraAudioMeter.readSpectrumInto(true, spectrumScratch)

                            val targetAmp: Float
                            val targetBass: Float
                            val targetLowMid: Float
                            val targetHighMid: Float
                            val targetTreble: Float
                            val targetBeat: Float

                            if (hasLivePcm) {
                                targetAmp = spectrumScratch[0]
                                targetBass = spectrumScratch[1]
                                targetLowMid = spectrumScratch[2]
                                targetHighMid = spectrumScratch[3]
                                targetTreble = spectrumScratch[4]
                                targetBeat = spectrumScratch[5]
                            } else if (amplitude > 0.08f && !useRealtimeAudioMeter) {
                                val a = amplitude.coerceIn(0f, 1f)
                                val b = bassEnergy.coerceIn(0f, 1f)
                                targetAmp = a
                                targetBass = b
                                targetLowMid = (a * 0.92f).coerceIn(0f, 1f)
                                targetHighMid = (a * 0.84f).coerceIn(0f, 1f)
                                targetTreble = (a * 0.72f).coerceIn(0f, 1f)
                                targetBeat = b
                            } else {
                                simTime += dt
                                val beatPhase = (simTime * beatsPerSec) % 1f
                                val attack = (beatPhase / 0.14f).coerceIn(0f, 1f)
                                val kick = attack * exp(-beatPhase * 4.0f)
                                val halfBeat = 0.5f + 0.5f * cos(simTime * beatsPerSec * PI.toFloat() + 0.4f)
                                val vocalWave = 0.5f + 0.5f * sin(simTime * 2.1f + trackTiming.first)
                                val hatPulse = 0.5f + 0.5f * sin(simTime * beatsPerSec * 2f * PI.toFloat() + 1.1f)
                                val swell = 0.5f + 0.5f * sin(simTime * 0.58f + trackTiming.first)

                                targetBass = (0.14f + kick * 0.68f + swell * 0.14f).coerceIn(0.10f, 0.96f)
                                targetLowMid = (0.16f + halfBeat.pow(1.4f) * 0.52f + swell * 0.24f).coerceIn(0.12f, 0.92f)
                                targetHighMid = (0.15f + vocalWave.pow(1.3f) * 0.54f + kick * 0.22f).coerceIn(0.10f, 0.90f)
                                targetTreble = (0.12f + hatPulse.pow(1.8f) * 0.56f + swell * 0.20f).coerceIn(0.08f, 0.88f)
                                targetBeat = (kick * 0.85f).coerceIn(0.05f, 0.95f)
                                targetAmp = ((targetBass + targetLowMid + targetHighMid + targetTreble) * 0.25f)
                                    .coerceIn(0.12f, 0.94f)
                            }

                            val nextAmp = smoothBand(smoothedAmpState.floatValue, targetAmp, 0.50f, 0.17f)
                            val nextBass = smoothBand(smoothedBassState.floatValue, targetBass, 0.62f, 0.19f)
                            val nextLowMid = smoothBand(smoothedLowMidState.floatValue, targetLowMid, 0.56f, 0.20f)
                            val nextHighMid = smoothBand(smoothedHighMidState.floatValue, targetHighMid, 0.54f, 0.21f)
                            val nextTreble = smoothBand(smoothedTrebleState.floatValue, targetTreble, 0.58f, 0.23f)
                            val nextBeat = smoothBand(smoothedBeatState.floatValue, targetBeat, 0.68f, 0.16f)

                            smoothedAmpState.floatValue = nextAmp
                            smoothedBassState.floatValue = nextBass
                            smoothedLowMidState.floatValue = nextLowMid
                            smoothedHighMidState.floatValue = nextHighMid
                            smoothedTrebleState.floatValue = nextTreble
                            smoothedBeatState.floatValue = nextBeat
                            waveTimeState.floatValue += dt * (1.02f + 0.72f * maxOf(nextAmp, nextBeat))
                        }
                        lastNanos = nanos
                    }
                    if (perf.isLowRamDevice) delay(20L)
                }
            } else {
                var settleFrames = 0
                var lastNanos = 0L
                while (isActive && (smoothActiveState.value > 0.31f || smoothedAmpState.floatValue > 0.06f) && settleFrames < 24) {
                    withFrameNanos { nanos ->
                        if (lastNanos != 0L) {
                            val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                            smoothedAmpState.floatValue += (0.05f - smoothedAmpState.floatValue) * 0.18f
                            smoothedBassState.floatValue += (0.05f - smoothedBassState.floatValue) * 0.18f
                            smoothedLowMidState.floatValue += (0.05f - smoothedLowMidState.floatValue) * 0.18f
                            smoothedHighMidState.floatValue += (0.05f - smoothedHighMidState.floatValue) * 0.18f
                            smoothedTrebleState.floatValue += (0.05f - smoothedTrebleState.floatValue) * 0.18f
                            smoothedBeatState.floatValue += (0.04f - smoothedBeatState.floatValue) * 0.18f
                            waveTimeState.floatValue += dt * 0.22f
                        }
                        lastNanos = nanos
                    }
                    settleFrames++
                    if (perf.isLowRamDevice) delay(20L)
                }
                smoothedAmpState.floatValue = 0.05f
                smoothedBassState.floatValue = 0.05f
                smoothedLowMidState.floatValue = 0.05f
                smoothedHighMidState.floatValue = 0.05f
                smoothedTrebleState.floatValue = 0.05f
                smoothedBeatState.floatValue = 0.04f
            }
        }
    }

    val pillShape = RoundedCornerShape(cornerRadius)
    val haloColorState = animateColorAsState(
        targetValue = lerp(
            lerp(GeminiVividBlue, outerGlowAccent, 0.38f),
            GeminiSkyCyan,
            0.22f + 0.18f * auroraMix.coerceIn(0f, 1f)
        ),
        animationSpec = tween(420),
        label = "gemini_outer_halo"
    )

    // Baked ONCE per composition, zero re-bakes on song/color changes!
    val monochromeHaloBitmap = remember { bakeMonochromeBlurredHaloBitmap() }
    val staticBorderBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = 0.16f),
                0.45f to Color.White.copy(alpha = 0.07f),
                1.0f to GeminiCoreIce.copy(alpha = 0.28f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // Read animated states strictly inside drawBehind -> 0 composable recompositions!
                val surge = maxOf(smoothedAmpState.floatValue, smoothedBassState.floatValue, smoothedBeatState.floatValue)
                val act = smoothActiveState.value
                val glowAlpha = ((0.36f + 0.44f * surge) * (0.40f + 0.60f * act)).coerceIn(0f, 0.88f)
                val sidePad = 18.dp.toPx()
                val topPad = 6.dp.toPx()
                val bottomDrop = 16.dp.toPx() + 7.dp.toPx() * surge
                val wPx = (size.width + sidePad * 2f).roundToInt().coerceAtLeast(1)
                val hPx = (size.height * 0.70f + topPad + bottomDrop).roundToInt().coerceAtLeast(1)
                val topOffset = (size.height * 0.30f - topPad).roundToInt()

                drawImage(
                    image = monochromeHaloBitmap,
                    dstOffset = IntOffset(-sidePad.roundToInt(), topOffset),
                    dstSize = IntSize(wPx, hPx),
                    alpha = glowAlpha,
                    colorFilter = ColorFilter.tint(haloColorState.value),
                    filterQuality = FilterQuality.Low
                )
            }
            .clip(pillShape)
            .background(ObsidianPillBg)
            .border(
                border = BorderStroke(width = 0.8.dp, brush = staticBorderBrush),
                shape = pillShape
            )
    ) {
        val waveModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Modifier
                .matchParentSize()
                .agslGeminiWave(
                    timeProvider = { waveTimeState.floatValue },
                    amplitudeProvider = { smoothedAmpState.floatValue },
                    bassProvider = { smoothedBassState.floatValue },
                    lowMidProvider = { smoothedLowMidState.floatValue },
                    highMidProvider = { smoothedHighMidState.floatValue },
                    trebleProvider = { smoothedTrebleState.floatValue },
                    beatProvider = { smoothedBeatState.floatValue },
                    auroraProvider = { smoothAuroraState.value },
                    activeProvider = { smoothActiveState.value },
                    cornerRadius = cornerRadius
                )
        } else {
            Modifier
                .matchParentSize()
                .legacyCanvasGeminiWave(
                    timeProvider = { waveTimeState.floatValue },
                    amplitudeProvider = { smoothedAmpState.floatValue },
                    bassProvider = { smoothedBassState.floatValue },
                    lowMidProvider = { smoothedLowMidState.floatValue },
                    highMidProvider = { smoothedHighMidState.floatValue },
                    trebleProvider = { smoothedTrebleState.floatValue },
                    beatProvider = { smoothedBeatState.floatValue },
                    auroraProvider = { smoothAuroraState.value },
                    activeProvider = { smoothActiveState.value }
                )
        }

        Box(modifier = waveModifier)

        // Foreground UI stays razor-sharp with zero blur
        content()
    }
}

private fun smoothBand(current: Float, target: Float, attack: Float, release: Float): Float {
    val rate = if (target > current) attack else release
    return (current + (target - current) * rate).coerceIn(0f, 1f)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.agslGeminiWave(
    timeProvider: () -> Float,
    amplitudeProvider: () -> Float,
    bassProvider: () -> Float,
    lowMidProvider: () -> Float,
    highMidProvider: () -> Float,
    trebleProvider: () -> Float,
    beatProvider: () -> Float,
    auroraProvider: () -> Float,
    activeProvider: () -> Float,
    cornerRadius: Dp
): Modifier {
    val shader = remember { RuntimeShader(GEMINI_WAVE_AGSL) }
    val paint = remember { Paint().apply { isAntiAlias = true } }

    return drawBehind {
        if (size.width <= 1f || size.height <= 1f) return@drawBehind
        val bass = bassProvider().coerceIn(0f, 1f)
        val lowMid = lowMidProvider().coerceIn(0f, 1f)
        val highMid = highMidProvider().coerceIn(0f, 1f)
        val treble = trebleProvider().coerceIn(0f, 1f)

        shader.setFloatUniform("iResolution", size.width, size.height)
        shader.setFloatUniform("iTime", timeProvider())
        shader.setFloatUniform("iAmp", amplitudeProvider().coerceIn(0f, 1f))
        shader.setFloatUniform("iBass", bass)
        shader.setFloatUniform("iBands", bass, lowMid, highMid, treble)
        shader.setFloatUniform("iBeat", beatProvider().coerceIn(0f, 1f))
        shader.setFloatUniform("iAurora", auroraProvider().coerceIn(0f, 1f))
        shader.setFloatUniform("iActive", activeProvider().coerceIn(0f, 1f))
        shader.setFloatUniform("iCornerPx", cornerRadius.toPx())
        paint.shader = shader

        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        }
    }
}

@Composable
private fun Modifier.legacyCanvasGeminiWave(
    timeProvider: () -> Float,
    amplitudeProvider: () -> Float,
    bassProvider: () -> Float,
    lowMidProvider: () -> Float,
    highMidProvider: () -> Float,
    trebleProvider: () -> Float,
    beatProvider: () -> Float,
    auroraProvider: () -> Float,
    activeProvider: () -> Float
): Modifier {
    // Baked ONCE; zero per-frame Brush or gradient allocations on API < 33!
    val domeBitmap = remember { bakeWhiteGaussianDomeBitmap() }
    val topFeatherBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to ObsidianPillBg.copy(alpha = 0.86f),
                0.42f to ObsidianPillBg.copy(alpha = 0.18f),
                1.0f to Color.Transparent
            )
        )
    }

    return drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        drawRect(color = ObsidianPillBg)

        val time = timeProvider()
        val amp = amplitudeProvider().coerceIn(0f, 1f)
        val bass = bassProvider().coerceIn(0f, 1f)
        val lowMid = lowMidProvider().coerceIn(0f, 1f)
        val highMid = highMidProvider().coerceIn(0f, 1f)
        val treble = trebleProvider().coerceIn(0f, 1f)
        val beat = beatProvider().coerceIn(0f, 1f)
        val auroraMix = auroraProvider().coerceIn(0f, 1f)
        val act = activeProvider().coerceIn(0f, 1f)
        val activeScale = 0.34f + 0.66f * act

        val centerEnergy = maxOf(bass * 0.72f + beat * 0.40f, amp * 0.78f).coerceIn(0f, 1f)

        // 5 horizontally spread frequency domes with distinct up-and-down excursion (0.22x .. 0.96x)
        val frac0 = 0.15f + 0.03f * sin(time * 0.52f + 0.4f)
        val frac1 = 0.33f + 0.035f * cos(time * 0.48f + 1.5f)
        val frac2 = 0.50f + 0.028f * sin(time * 0.62f)
        val frac3 = 0.67f + 0.035f * sin(time * 0.50f + 2.6f)
        val frac4 = 0.85f + 0.03f * cos(time * 0.55f + 3.9f)

        val tintBass = lerp(GeminiCobaltHaze, Color(0xFFFFB84D), auroraMix * 0.62f)
        val tintLowMid = lerp(GeminiVividBlue, Color(0xFF2EE6A8), auroraMix * 0.74f)
        val tintCenter = lerp(GeminiSkyCyan, Color(0xFF38E8FF), auroraMix * 0.66f)
        val tintHighMid = lerp(GeminiVividBlue, Color(0xFF8B5CF6), auroraMix * 0.74f)
        val tintTreble = lerp(GeminiCobaltHaze, Color(0xFFFF4D6D), auroraMix * 0.64f)

        val sideW = (w * 0.42f).roundToInt().coerceAtLeast(1)
        val midW = (w * 0.46f).roundToInt().coerceAtLeast(1)
        val centerW = (w * 0.56f).roundToInt().coerceAtLeast(1)

        val h0 = (h * (0.22f + 0.72f * bass) * activeScale).roundToInt().coerceAtLeast(1)
        val h1 = (h * (0.24f + 0.74f * lowMid) * activeScale).roundToInt().coerceAtLeast(1)
        val h2 = (h * (0.26f + 0.78f * centerEnergy) * activeScale).roundToInt().coerceAtLeast(1)
        val h3 = (h * (0.24f + 0.74f * highMid) * activeScale).roundToInt().coerceAtLeast(1)
        val h4 = (h * (0.22f + 0.72f * treble) * activeScale).roundToInt().coerceAtLeast(1)

        // 1. Far-left bass dome
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac0 - sideW * 0.5f).roundToInt(), (h - h0).roundToInt()),
            dstSize = IntSize(sideW, h0),
            alpha = ((0.38f + 0.46f * bass) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintBass),
            filterQuality = FilterQuality.Low
        )
        // 2. Far-right treble dome
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac4 - sideW * 0.5f).roundToInt(), (h - h4).roundToInt()),
            dstSize = IntSize(sideW, h4),
            alpha = ((0.38f + 0.46f * treble) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintTreble),
            filterQuality = FilterQuality.Low
        )
        // 3. Inner-left low-mid dome
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac1 - midW * 0.5f).roundToInt(), (h - h1).roundToInt()),
            dstSize = IntSize(midW, h1),
            alpha = ((0.44f + 0.48f * lowMid) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintLowMid),
            filterQuality = FilterQuality.Low
        )
        // 4. Inner-right high-mid dome
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac3 - midW * 0.5f).roundToInt(), (h - h3).roundToInt()),
            dstSize = IntSize(midW, h3),
            alpha = ((0.44f + 0.48f * highMid) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintHighMid),
            filterQuality = FilterQuality.Low
        )
        // 5. Center beat/bass core dome
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac2 - centerW * 0.5f).roundToInt(), (h - h2).roundToInt()),
            dstSize = IntSize(centerW, h2),
            alpha = ((0.52f + 0.44f * centerEnergy) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintCenter),
            filterQuality = FilterQuality.Low
        )
        // 6. White-hot core rim along bottom edge pulsing with beat
        val rimW = (w * 0.66f).roundToInt().coerceAtLeast(1)
        val rimH = (h * (0.14f + 0.24f * maxOf(centerEnergy, beat)) * activeScale).roundToInt().coerceAtLeast(1)
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * frac2 - rimW * 0.5f).roundToInt(), (h - rimH).roundToInt()),
            dstSize = IntSize(rimW, rimH),
            alpha = ((0.48f + 0.44f * maxOf(centerEnergy, beat)) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(GeminiCoreIce),
            filterQuality = FilterQuality.Low
        )

        drawRect(brush = topFeatherBrush)
    }
}

/**
 * Helper hook feeding real-time audio amplitude (`0f..1f`) into `GeminiWavePill`:
 * 1. Primary: Real-time ExoPlayer PCM loudness from [SonoraAudioMeter] (zero permissions, 60 FPS).
 * 2. Secondary: Native Android [Visualizer] waveform RMS if `RECORD_AUDIO` permission is already granted.
 * 3. Fallback: Deterministic track-tempo kick + phrase envelope weighted by active EQ bands.
 */
@Composable
fun rememberAudioAmplitude(
    isPlaying: Boolean,
    audioSessionId: Int = 0,
    eqBands: List<Float> = emptyList(),
    trackSeedKey: String = ""
): Float {
    val context = LocalContext.current
    var liveVisualizerAmp by remember { mutableFloatStateOf(-1f) }
    var meterAmp by remember { mutableFloatStateOf(-1f) }

    val hasRecordAudioPermission = remember(context) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    DisposableEffect(isPlaying, audioSessionId, hasRecordAudioPermission) {
        if (!isPlaying || !hasRecordAudioPermission || audioSessionId <= 0) {
            liveVisualizerAmp = -1f
            onDispose {}
        } else {
            val visualizer = runCatching {
                Visualizer(audioSessionId).apply {
                    captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
                    setDataCaptureListener(
                        object : Visualizer.OnDataCaptureListener {
                            override fun onWaveFormDataCapture(
                                visualizer: Visualizer?,
                                waveform: ByteArray?,
                                samplingRate: Int
                            ) {
                                if (waveform == null || waveform.isEmpty()) return
                                var sumSq = 0.0
                                for (b in waveform) {
                                    val centered = (b.toInt() and 0xFF) - 128
                                    sumSq += centered * centered
                                }
                                val rms = sqrt(sumSq / waveform.size) / 96.0
                                liveVisualizerAmp = rms.toFloat().coerceIn(0f, 1f)
                            }

                            override fun onFftDataCapture(
                                visualizer: Visualizer?,
                                fft: ByteArray?,
                                samplingRate: Int
                            ) = Unit
                        },
                        Visualizer.getMaxCaptureRate() / 2,
                        true,
                        false
                    )
                    enabled = true
                }
            }.getOrNull()

            onDispose {
                liveVisualizerAmp = -1f
                runCatching {
                    visualizer?.enabled = false
                    visualizer?.release()
                }
            }
        }
    }

    val eqEnergyBias = remember(eqBands) {
        if (eqBands.size >= 2) {
            val bass = (eqBands[0] + eqBands[1]) * 0.5f
            (1f + bass * 0.045f).coerceIn(0.84f, 1.32f)
        } else 1f
    }

    val trackTiming = remember(trackSeedKey) {
        val h = abs(trackSeedKey.hashCode())
        val phase = ((h % 360) / 180f) * PI.toFloat()
        val beatsPerSec = 1.53f + ((h / 17) % 100) / 100f * 0.57f
        phase to beatsPerSec
    }

    var simAmp by remember { mutableFloatStateOf(0.05f) }
    val useVisualizer = isPlaying && hasRecordAudioPermission && audioSessionId > 0
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(isPlaying, useVisualizer, eqEnergyBias, trackTiming, lifecycleOwner) {
        if (!isPlaying) {
            simAmp = 0.05f
            meterAmp = -1f
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val (seedPhase, beatsPerSec) = trackTiming
            var simTime = seedPhase
            var lastNanos = 0L
            while (isActive) {
                val livePcm = SonoraAudioMeter.currentAmplitude(true)
                if (livePcm >= 0f) {
                    if (meterAmp < 0f) meterAmp = 0.5f
                    delay(180L)
                    lastNanos = 0L
                    continue
                }
                if (meterAmp >= 0f) meterAmp = -1f
                if (useVisualizer) {
                    delay(180L)
                    lastNanos = 0L
                    continue
                }
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                        simTime += dt

                        val beatPhase = (simTime * beatsPerSec) % 1f
                        val roundedAttack = (beatPhase / 0.14f).coerceIn(0f, 1f)
                        val decay = exp(-beatPhase * 4.1f)
                        val kickEnv = roundedAttack * decay

                        val halfBeat = 0.5f + 0.5f * cos(simTime * beatsPerSec * PI.toFloat() + 0.5f)
                        val phraseSwell = 0.5f + 0.5f * sin(simTime * 0.58f + seedPhase)
                        val groove = kickEnv * 0.52f + halfBeat.pow(1.6f) * 0.24f + phraseSwell * 0.22f

                        simAmp = ((0.18f + groove) * eqEnergyBias).coerceIn(0.16f, 0.98f)
                    }
                    lastNanos = nanos
                }
                delay(32L)
            }
        }
    }

    return when {
        !isPlaying -> 0.04f
        meterAmp >= 0f -> meterAmp
        liveVisualizerAmp >= 0f -> liveVisualizerAmp
        else -> simAmp
    }
}
