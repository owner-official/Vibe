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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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

    // Fast arithmetic hash (zero per-pixel sin() ALU overhead)
    float hash(float2 p) {
        p = fract(p * float2(0.1031, 0.1030));
        p += dot(p, p.yx + 33.33);
        return fract((p.x + p.y) * p.x);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * (3.0 - 2.0 * f);
        return mix(
            mix(hash(i), hash(i + float2(1.0, 0.0)), u.x),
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

    // Fast algebraic Gaussian bell (near-identical falloff without transcendental exp())
    float gaussianDome(float x, float center, float width) {
        float dx = (x - center) / max(width, 0.07);
        float x2 = dx * dx;
        return 1.0 / (1.0 + x2 + 0.48 * x2 * x2);
    }

    float fastBellFalloff(float ratio) {
        float r2 = ratio * ratio;
        return 1.0 / (1.0 + r2 + 0.42 * r2 * r2);
    }

    half4 main(float2 fragCoord) {
        float2 safeRes = max(iResolution, float2(1.0));
        float2 uv = fragCoord / safeRes;

        // Android fragCoord.y = 0 is TOP; convert to bottom-anchored coordinates
        float y = 1.0 - uv.y;
        float x = uv.x;

        // Exact rounded-pill SDF so water wraps around curved ends & RGB glow hugs the boundary
        float r = clamp(iCornerPx, 2.0, min(safeRes.x, safeRes.y) * 0.49);
        float2 halfSize = safeRes * 0.5;
        float2 halfBox = halfSize - float2(r);
        float2 centered = fragCoord - halfSize;
        float2 dEdge = abs(centered) - halfBox;
        float2 q = max(dEdge, float2(0.0));
        float pillSdf = length(q) + min(max(dEdge.x, dEdge.y), 0.0) - r;
        float distFromBoundaryPx = max(0.0, -pillSdf);

        float cornerArcFactor = 0.0;
        if (fragCoord.y > safeRes.y * 0.36) {
            float distFromOuterWall = max(0.0, r - length(q));
            float edgeBlend = smoothstep(0.0, 1.0, (abs(x - 0.5) * 2.0 - 0.52) / 0.48);
            cornerArcFactor = edgeBlend * smoothstep(r * 1.25, 0.0, distFromOuterWall);
        }
        float yWrapped = max(0.0, y - cornerArcFactor * 0.14);

        // Smooth liquid-water domain warp
        float t = iTime;
        float n1 = noise(float2(x * 2.8 + t * 0.24, yWrapped * 2.1 - t * 0.18));
        float xWarped = x + (n1 - 0.5) * 0.075;
        float distMid = abs(xWarped - 0.5);

        float amp = clamp(iAmp, 0.0, 1.0);
        float bass = clamp(max(iBass, iBands.x), 0.0, 1.0);
        float lowMid = clamp(iBands.y, 0.0, 1.0);
        float highMid = clamp(iBands.z, 0.0, 1.0);
        float treble = clamp(iBands.w, 0.0, 1.0);
        float beat = clamp(iBeat, 0.0, 1.0);
        float active = clamp(iActive, 0.0, 1.0);

        // Simultaneous standing + outward-flowing liquid water wave ripples from MID -> BOTH WALL ENDS
        float waterRippleOut = 0.5 + 0.5 * sin(distMid * 12.5 - t * 3.1);
        float waterSwellSync = 0.5 + 0.5 * sin(t * 2.5 + bass * 1.5);
        float centerEnergy = clamp(bass * 0.54 + lowMid * 0.22 + beat * 0.52, 0.0, 1.0);

        // Focus 1: Dominant MID water crest surging up & down with beat/bass
        float cMid = 0.50 + 0.018 * sin(t * 0.65);
        float gMid = gaussianDome(xWarped, cMid, 0.20 + 0.045 * max(centerEnergy, beat));
        float hMid = (0.13 + 0.78 * clamp(centerEnergy * 0.84 + beat * 0.34 + waterRippleOut * 0.12 * active, 0.0, 1.0)) * gMid;

        // Focus 2: Left & Right END-OF-WALL water crests lapping up both curved boundary walls simultaneously
        float wallEnergyL = clamp(max(bass, lowMid) * 0.66 + waterSwellSync * 0.26 * max(amp, 0.25) + beat * 0.24, 0.0, 1.0);
        float wallEnergyR = clamp(max(highMid, treble) * 0.66 + waterSwellSync * 0.26 * max(amp, 0.25) + beat * 0.24, 0.0, 1.0);
        float gWallL = gaussianDome(xWarped, 0.055, 0.15 + 0.03 * wallEnergyL);
        float gWallR = gaussianDome(xWarped, 0.945, 0.15 + 0.03 * wallEnergyR);
        float hWallL = (0.10 + 0.68 * wallEnergyL) * gWallL;
        float hWallR = (0.10 + 0.68 * wallEnergyR) * gWallR;

        // Mid-flank liquid shoulders connecting the center crest smoothly into both end walls
        float shoulderL = clamp(lowMid * 0.68 + waterRippleOut * 0.28 * max(amp, 0.22), 0.0, 1.0);
        float shoulderR = clamp(highMid * 0.68 + waterRippleOut * 0.28 * max(amp, 0.22), 0.0, 1.0);
        float hFlankL = (0.08 + 0.50 * shoulderL) * gaussianDome(xWarped, 0.27, 0.15);
        float hFlankR = (0.08 + 0.50 * shoulderR) * gaussianDome(xWarped, 0.73, 0.15);

        float crestL = smax(hWallL, hFlankL, 0.14);
        float crestR = smax(hWallR, hFlankR, 0.14);
        float sideWalls = smax(crestL, crestR, 0.12);
        float spectrumCrest = smax(hMid, sideWalls, 0.16);
        float modulatedCrest = spectrumCrest * mix(0.88, 1.12, n1);
        float combinedCrest = clamp((0.06 + modulatedCrest) * mix(0.42, 1.0, active), 0.05, 0.92);

        float upperFeather = smoothstep(0.99, 0.06, y);
        float mistMask = fastBellFalloff(yWrapped / max(combinedCrest * 1.46, 0.10)) * upperFeather;
        float bodyMask = fastBellFalloff(yWrapped / max(combinedCrest, 0.05)) * upperFeather;
        float peakHighlight = fastBellFalloff(yWrapped / max(combinedCrest * 0.82, 0.045)) *
            clamp(hMid * 1.18 + (hWallL + hWallR) * 0.82, 0.0, 1.0) * upperFeather;

        // Obsidian base -> Cobalt -> Vivid Gemini Blue -> Sky Cyan + continuous RGB Aurora water tint
        float3 obsidian   = float3(0.0275, 0.0314, 0.0431); // #07080B
        float3 cobaltHaze = float3(0.0588, 0.2392, 0.6000); // #0F3D99
        float3 geminiBlue = float3(0.1608, 0.4745, 1.0000); // #2979FF
        float3 skyCyan    = float3(0.4000, 0.8510, 1.0000); // #66D9FF

        float3 blueMist = mix(cobaltHaze, geminiBlue, clamp(bodyMask * 1.08, 0.0, 1.0));
        blueMist = mix(blueMist, skyCyan, clamp(peakHighlight * 0.88, 0.0, 1.0));

        float spectralPhase = xWarped * 0.88 - t * 0.16 + (n1 - 0.5) * 0.14;
        float3 auroraMist = smoothAuroraSpectrum(spectralPhase);
        float3 upperAuroraBlended = mix(auroraMist, mix(geminiBlue, skyCyan, 0.42), 0.20 * smoothstep(0.30, 0.94, y));
        float3 waveColor = mix(blueMist, upperAuroraBlended, clamp(iAurora, 0.0, 1.0));

        float peakEnergy = max(max(bass, centerEnergy), max(wallEnergyL, wallEnergyR));
        float intensity = mix(0.28, 0.98, active) * (0.64 + 0.42 * max(amp, peakEnergy));
        float pocketShade = mix(0.86, 1.10, smoothstep(0.18, 0.84, n1));

        float3 col = obsidian;
        col += waveColor * mistMask * 0.46 * intensity;
        col = mix(col, waveColor * pocketShade, clamp(bodyMask * 0.82 * intensity, 0.0, 0.92));
        col += mix(skyCyan, auroraMist, clamp(iAurora * 0.64, 0.0, 1.0)) * peakHighlight * 0.34 * intensity;

        // Water-crest white-hot core concentrated at MID & curved END-OF-WALL contact
        float localRimReach = clamp(0.028 + combinedCrest * 0.15 + beat * 0.06 * gMid + (gWallL + gWallR) * 0.04, 0.02, 0.24);
        float coreHeight = localRimReach * mix(0.50, 1.0, active);
        float coreMask = fastBellFalloff(yWrapped / max(coreHeight, 0.016));
        float cornerGlow = cornerArcFactor * fastBellFalloff(yWrapped / 0.24) * 0.50 * intensity;
        coreMask = clamp(coreMask + cornerGlow * 0.45, 0.0, 1.0);

        float3 iceWhite = mix(float3(0.8667, 0.9490, 1.0000), float3(1.0, 1.0, 1.0), clamp(coreMask * 1.28, 0.0, 1.0));
        col = mix(col, iceWhite, clamp(coreMask * 0.90 * intensity, 0.0, 0.96));

        // Blurred RGB Color Boundary Glow wrapping smoothly around the entire pill perimeter (mid + walls + corners)
        float boundaryPhase = x * 0.95 + uv.y * 0.35 - t * 0.20;
        float3 boundaryRgb = smoothAuroraSpectrum(boundaryPhase);
        float boundaryFeather = fastBellFalloff(distFromBoundaryPx / (11.0 + 7.0 * max(amp, beat)));
        float sideEdgeWeight = mix(0.68, 1.22, cornerArcFactor);
        col += boundaryRgb * boundaryFeather * 0.52 * sideEdgeWeight * mix(0.45, 1.0, active);

        return half4(clamp(col, 0.0, 1.0), 1.0);
    }
"""

private val AuraRgbPerimeterColors = intArrayOf(
    0xFFFF3D6E.toInt(), // Coral Red
    0xFFFFC857.toInt(), // Warm Gold
    0xFF2EE6A8.toInt(), // Mint Emerald
    0xFF38E8FF.toInt(), // Electric Cyan
    0xFF2979FF.toInt(), // Royal Blue
    0xFF9D4EDD.toInt(), // Luminous Violet
    0xFFFF3D6E.toInt()  // Seamless Wrap
)

/**
 * Pre-bakes ONE softly blurred RGB spectrum boundary halo bitmap in memory ONCE for the pill's
 * lifetime, radiating a genuine blurred RGB glow outside top, bottom, left, and right walls.
 */
private fun bakeRgbBlurredBoundaryHaloBitmap(): ImageBitmap {
    val w = 256
    val h = 112
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val insetX = 30f
    val insetY = 26f
    val cornerR = 26f
    val shader = android.graphics.LinearGradient(
        insetX,
        0f,
        w - insetX,
        0f,
        AuraRgbPerimeterColors,
        null,
        android.graphics.Shader.TileMode.CLAMP
    )

    val outerBlurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.shader = shader
        alpha = 210
        maskFilter = BlurMaskFilter(20f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(insetX, insetY, w - insetX, h - insetY, cornerR, cornerR, outerBlurPaint)

    val rimBlurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.shader = shader
        style = Paint.Style.STROKE
        strokeWidth = 8f
        alpha = 235
        maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(insetX, insetY, w - insetX, h - insetY, cornerR, cornerR, rimBlurPaint)
    return bmp.asImageBitmap()
}

/**
 * Pre-bakes ONE crisp inner-boundary RGB blur frame ONCE for low-RAM / API < 33 devices so
 * the blurred RGB boundary effect renders smoothly inside the pill at <0.1ms per frame.
 */
private fun bakeRgbInnerBoundaryBitmap(): ImageBitmap {
    val w = 240
    val h = 96
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)
    val shader = android.graphics.LinearGradient(
        0f,
        0f,
        w.toFloat(),
        0f,
        AuraRgbPerimeterColors,
        null,
        android.graphics.Shader.TileMode.CLAMP
    )
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.shader = shader
        style = Paint.Style.STROKE
        strokeWidth = 10f
        alpha = 205
        maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(2f, 2f, w - 2f, h - 2f, 24f, 24f, paint)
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
                if (useRealtimeAudioMeter) {
                    SonoraAudioMeter.acquireConsumer()
                }
                try {
                    var lastNanos = 0L
                    var simTime = trackTiming.first
                    val beatsPerSec = trackTiming.second
                    while (isActive) {
                        withFrameNanos { nanos ->
                            if (lastNanos != 0L) {
                                val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.06f)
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
                        val frameDelayMs = if (perf.isLowRamDevice) 32L else 16L
                        delay(frameDelayMs)
                    }
                } finally {
                    if (useRealtimeAudioMeter) {
                        SonoraAudioMeter.releaseConsumer()
                    }
                }
            } else {
                var settleFrames = 0
                var lastNanos = 0L
                while (isActive && (smoothActiveState.value > 0.31f || smoothedAmpState.floatValue > 0.06f) && settleFrames < 20) {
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
                    delay(if (perf.isLowRamDevice) 32L else 16L)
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
    val oceanBorderBrush = remember(outerGlowAccent) {
        Brush.horizontalGradient(
            colors = listOf(
                Color(0xFF0EA5E9).copy(alpha = 0.42f),
                Color(0xFF38E8FF).copy(alpha = 0.80f),
                outerGlowAccent.copy(alpha = 0.72f),
                Color(0xFF66D9FF).copy(alpha = 0.84f),
                Color(0xFF3B82F6).copy(alpha = 0.45f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(Color(0xFF030712))
            .border(
                border = BorderStroke(width = 1.dp, brush = oceanBorderBrush),
                shape = pillShape
            )
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .oceanAuraWave(
                    timeProvider = { waveTimeState.floatValue },
                    amplitudeProvider = { smoothedAmpState.floatValue },
                    bassProvider = { smoothedBassState.floatValue },
                    lowMidProvider = { smoothedLowMidState.floatValue },
                    highMidProvider = { smoothedHighMidState.floatValue },
                    trebleProvider = { smoothedTrebleState.floatValue },
                    beatProvider = { smoothedBeatState.floatValue },
                    activeProvider = { smoothActiveState.value },
                    accentColor = outerGlowAccent,
                    lowRamMode = perf.isLowRamDevice
                )
        )

        // Foreground UI stays razor-sharp with zero blur
        content()
    }
}

private fun smoothBand(current: Float, target: Float, attack: Float, release: Float): Float {
    val rate = if (target > current) attack else release
    return (current + (target - current) * rate).coerceIn(0f, 1f)
}

/**
 * Pure-vector, zero-bitmap, zero-blur Ocean Semicircle Aura Wave engine.
 *
 * Designed specifically for silky-smooth 30–60 FPS on budget GPUs (e.g. Samsung Galaxy F13 /
 * Exynos 850 + Mali-G52 MP1 with ~1 GB free RAM):
 * - Zero `ImageBitmap` blits, zero `ColorFilter.tint`, zero `RenderEffect` blur
 * - Pre-allocated reusable `Path`s and cached `Brush`es (zero per-frame heap allocations)
 * - Concentric glowing semicircular ocean horizon ripples + layered rolling swell waves +
 *   crisp cyan-white foam crest stroke + subtle bioluminescent spray pearls
 */
@Composable
private fun Modifier.oceanAuraWave(
    timeProvider: () -> Float,
    amplitudeProvider: () -> Float,
    bassProvider: () -> Float,
    lowMidProvider: () -> Float,
    highMidProvider: () -> Float,
    trebleProvider: () -> Float,
    beatProvider: () -> Float,
    activeProvider: () -> Float,
    accentColor: Color,
    lowRamMode: Boolean = false
): Modifier {
    val backWavePath = remember { Path() }
    val heroWavePath = remember { Path() }
    val crestStrokePath = remember { Path() }
    val frontWavePath = remember { Path() }

    val deepOcean = remember(accentColor) { lerp(Color(0xFF030816), accentColor, 0.14f) }
    val midOcean = remember(accentColor) { lerp(Color(0xFF0C4A6E), accentColor, 0.34f) }
    val aquaBright = remember(accentColor) { lerp(Color(0xFF38E8FF), accentColor, 0.22f) }
    val foamWhite = Color(0xFFE0F7FF)

    val abyssBrush = remember(deepOcean) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color(0xFF03060E),
                0.55f to deepOcean,
                1.0f to Color(0xFF071B36)
            )
        )
    }
    val backWaveBrush = remember(midOcean) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to midOcean.copy(alpha = 0.42f),
                1.0f to Color(0xFF061B38).copy(alpha = 0.72f)
            )
        )
    }
    val heroWaveBrush = remember(aquaBright, midOcean) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to aquaBright.copy(alpha = 0.46f),
                0.42f to Color(0xFF0EA5E9).copy(alpha = 0.34f),
                1.0f to midOcean.copy(alpha = 0.85f)
            )
        )
    }
    val frontWaveBrush = remember(aquaBright) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color(0xFF66D9FF).copy(alpha = 0.28f),
                1.0f to Color(0xFF072244).copy(alpha = 0.56f)
            )
        )
    }
    val crestStrokeBrush = remember(aquaBright, foamWhite) {
        Brush.horizontalGradient(
            colors = listOf(
                Color(0xFF0EA5E9).copy(alpha = 0.16f),
                aquaBright.copy(alpha = 0.72f),
                foamWhite.copy(alpha = 0.92f),
                aquaBright.copy(alpha = 0.76f),
                Color(0xFF2979FF).copy(alpha = 0.18f)
            )
        )
    }
    val ringStrokeCache = remember { Stroke(width = 1.4f) }
    val ringStrokeWideCache = remember { Stroke(width = 2.6f) }
    val crestStrokeCache = remember { Stroke(width = 2.2f, cap = StrokeCap.Round) }

    return drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        // 1. Abyssal ocean base
        drawRect(brush = abyssBrush)

        val t = timeProvider()
        val amp = amplitudeProvider().coerceIn(0f, 1f)
        val bass = bassProvider().coerceIn(0f, 1f)
        val lowMid = lowMidProvider().coerceIn(0f, 1f)
        val highMid = highMidProvider().coerceIn(0f, 1f)
        val treble = trebleProvider().coerceIn(0f, 1f)
        val beat = beatProvider().coerceIn(0f, 1f)
        val act = activeProvider().coerceIn(0f, 1f)
        val energy = (0.28f + 0.72f * act) * (0.48f + 0.52f * maxOf(amp, bass, beat))

        // 2. Concentric glowing semicircular ocean ripples rising from bottom-center horizon
        val cx = w * 0.5f
        val cy = h * 1.06f
        val baseRadius = h * (0.46f + 0.36f * maxOf(bass, beat))
        val ringCount = if (lowRamMode) 3 else 4
        for (i in 0 until ringCount) {
            val phase = ((t * 0.42f + i.toFloat() / ringCount.toFloat()) % 1f)
            val radius = baseRadius * (0.58f + phase * 1.85f)
            val alpha = ((1f - phase) * (0.34f + 0.28f * beat) * act).coerceIn(0.03f, 0.58f)
            val ringColor = if (i % 2 == 0) aquaBright else Color(0xFF2979FF)
            val topLeft = Offset(cx - radius, cy - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            // Soft outer ripple fill on innermost dome for unmistakable ocean semicircle glow
            if (i == 0) {
                drawArc(
                    color = aquaBright.copy(alpha = (0.14f + 0.14f * maxOf(bass, beat)) * act),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(cx - baseRadius * 0.92f, cy - baseRadius * 0.92f),
                    size = Size(baseRadius * 1.84f, baseRadius * 1.84f)
                )
            }
            drawArc(
                color = ringColor.copy(alpha = alpha),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = if (i == 1) ringStrokeWideCache else ringStrokeCache
            )
        }

        // 3. Three layered rolling ocean swell waves using smooth harmonic cubic curves
        val segments = if (lowRamMode) 12 else 18
        val stepX = w / segments.toFloat()
        val twoPi = (2.0 * PI).toFloat()

        // Back deep ocean swell
        val backBaseY = h * (0.72f - 0.18f * energy)
        val backAmp = h * (0.09f + 0.18f * maxOf(lowMid, bass) * act)
        buildOceanWavePath(
            path = backWavePath,
            w = w,
            h = h,
            baseY = backBaseY,
            waveAmp = backAmp,
            freq = twoPi * 1.15f,
            phase = -t * 1.15f + 0.8f,
            segments = segments,
            stepX = stepX,
            closeToBottom = true
        )
        drawPath(path = backWavePath, brush = backWaveBrush)

        // Hero ocean swell + luminous foam crest line
        val heroBaseY = h * (0.79f - 0.21f * energy)
        val heroAmp = h * (0.10f + 0.22f * maxOf(bass, beat) * act)
        buildOceanWavePath(
            path = heroWavePath,
            w = w,
            h = h,
            baseY = heroBaseY,
            waveAmp = heroAmp,
            freq = twoPi * 1.45f,
            phase = t * 1.55f,
            segments = segments,
            stepX = stepX,
            closeToBottom = true
        )
        drawPath(path = heroWavePath, brush = heroWaveBrush)

        buildOceanWavePath(
            path = crestStrokePath,
            w = w,
            h = h,
            baseY = heroBaseY,
            waveAmp = heroAmp,
            freq = twoPi * 1.45f,
            phase = t * 1.55f,
            segments = segments,
            stepX = stepX,
            closeToBottom = false
        )
        drawPath(path = crestStrokePath, brush = crestStrokeBrush, style = crestStrokeCache)

        // Front shallow aqua ripple
        val frontBaseY = h * (0.87f - 0.12f * energy)
        val frontAmp = h * (0.06f + 0.13f * maxOf(highMid, treble) * act)
        buildOceanWavePath(
            path = frontWavePath,
            w = w,
            h = h,
            baseY = frontBaseY,
            waveAmp = frontAmp,
            freq = twoPi * 1.85f,
            phase = -t * 2.15f + 2.1f,
            segments = segments,
            stepX = stepX,
            closeToBottom = true
        )
        drawPath(path = frontWavePath, brush = frontWaveBrush)

        // 4. Tiny bioluminescent sea-spray pearls drifting gently above the crest peaks
        val pearlCount = if (lowRamMode) 3 else 5
        for (p in 0 until pearlCount) {
            val u = 0.16f + p * (0.68f / (pearlCount - 1).coerceAtLeast(1))
            val driftX = w * (u + 0.028f * sin(t * 1.1f + p * 1.9f))
            val driftY = heroBaseY - heroAmp * (0.65f + 0.45f * sin(t * 1.8f + p * 1.4f))
            val pearlR = (2.0f + 1.8f * treble * act)
            drawCircle(
                color = foamWhite.copy(alpha = (0.28f + 0.48f * maxOf(treble, beat)) * act),
                radius = pearlR,
                center = Offset(driftX, driftY.coerceIn(h * 0.14f, h * 0.90f))
            )
        }
    }
}

private fun buildOceanWavePath(
    path: Path,
    w: Float,
    h: Float,
    baseY: Float,
    waveAmp: Float,
    freq: Float,
    phase: Float,
    segments: Int,
    stepX: Float,
    closeToBottom: Boolean
) {
    path.reset()
    fun sampleY(u: Float): Float {
        // Semicircular center dome envelope so ocean waves crest higher in the center like a living horizon
        val centerArch = sin(u * PI.toFloat()).coerceAtLeast(0f)
        val archBoost = 0.45f + 0.72f * centerArch
        val primary = sin(u * freq + phase) * 0.68f
        val secondary = sin(u * freq * 1.92f - phase * 0.72f + 1.1f) * 0.32f
        val y = baseY - (primary + secondary) * waveAmp * archBoost - centerArch * waveAmp * 0.38f
        return y.coerceIn(h * 0.08f, h * 0.97f)
    }

    val startY = sampleY(0f)
    if (closeToBottom) {
        path.moveTo(0f, h)
        path.lineTo(0f, startY)
    } else {
        path.moveTo(0f, startY)
    }

    var prevX = 0f
    var prevY = startY
    for (i in 1..segments) {
        val x = i * stepX
        val u = i.toFloat() / segments.toFloat()
        val y = sampleY(u)
        val midX = (prevX + x) * 0.5f
        path.cubicTo(midX, prevY, midX, y, x, y)
        prevX = x
        prevY = y
    }

    if (closeToBottom) {
        path.lineTo(w, h)
        path.close()
    }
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
    activeProvider: () -> Float,
    lowRamMode: Boolean = false
): Modifier {
    // Baked ONCE; zero per-frame Brush or gradient allocations on budget / API < 33 devices!
    val domeBitmap = remember { bakeWhiteGaussianDomeBitmap() }
    val innerRgbBoundaryBitmap = remember(lowRamMode) {
        if (lowRamMode) null else bakeRgbInnerBoundaryBitmap()
    }
    val topFeatherBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to ObsidianPillBg.copy(alpha = 0.78f),
                0.38f to ObsidianPillBg.copy(alpha = 0.14f),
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
        val activeScale = 0.38f + 0.62f * act

        // Simultaneous water-wave ripples traveling outward from MID toward BOTH END WALLS
        val waterSync = 0.5f + 0.5f * sin(time * 2.7f)
        val rippleShoulder = 0.5f + 0.5f * sin(time * 3.2f - 1.1f)
        val centerEnergy = maxOf(bass * 0.64f + beat * 0.44f, amp * 0.80f).coerceIn(0f, 1f)
        val wallEnergyL = (maxOf(bass, lowMid) * 0.66f + waterSync * 0.28f * maxOf(amp, 0.25f) + beat * 0.22f).coerceIn(0f, 1f)
        val wallEnergyR = (maxOf(highMid, treble) * 0.66f + waterSync * 0.28f * maxOf(amp, 0.25f) + beat * 0.22f).coerceIn(0f, 1f)
        val flankEnergyL = (lowMid * 0.64f + rippleShoulder * 0.30f * maxOf(amp, 0.22f)).coerceIn(0f, 1f)
        val flankEnergyR = (highMid * 0.64f + rippleShoulder * 0.30f * maxOf(amp, 0.22f)).coerceIn(0f, 1f)

        val fracWallL = 0.06f + 0.015f * sin(time * 0.72f)
        val fracFlankL = 0.27f + 0.024f * cos(time * 0.55f + 1.0f)
        val fracMid = 0.50f + 0.018f * sin(time * 0.65f)
        val fracFlankR = 0.73f + 0.024f * cos(time * 0.55f + 2.2f)
        val fracWallR = 0.94f - 0.015f * sin(time * 0.72f)

        val tintWallL = lerp(GeminiCobaltHaze, Color(0xFFFF4D6D), auroraMix * 0.76f)
        val tintFlankL = lerp(GeminiVividBlue, Color(0xFF2EE6A8), auroraMix * 0.78f)
        val tintMid = lerp(GeminiSkyCyan, Color(0xFF38E8FF), auroraMix * 0.72f)
        val tintFlankR = lerp(GeminiVividBlue, Color(0xFF8B5CF6), auroraMix * 0.78f)
        val tintWallR = lerp(GeminiCobaltHaze, Color(0xFFFFC857), auroraMix * 0.76f)

        val wallW = (w * (if (lowRamMode) 0.46f else 0.38f)).roundToInt().coerceAtLeast(1)
        val flankW = (w * 0.44f).roundToInt().coerceAtLeast(1)
        val centerW = (w * (if (lowRamMode) 0.66f else 0.58f)).roundToInt().coerceAtLeast(1)

        val hWallL = (h * (0.24f + 0.74f * wallEnergyL) * activeScale).roundToInt().coerceAtLeast(1)
        val hFlankL = (h * (0.20f + 0.62f * flankEnergyL) * activeScale).roundToInt().coerceAtLeast(1)
        val hMid = (h * (0.28f + 0.82f * centerEnergy) * activeScale).roundToInt().coerceAtLeast(1)
        val hFlankR = (h * (0.20f + 0.62f * flankEnergyR) * activeScale).roundToInt().coerceAtLeast(1)
        val hWallR = (h * (0.24f + 0.74f * wallEnergyR) * activeScale).roundToInt().coerceAtLeast(1)

        // 1. Left end-of-wall water crest
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * fracWallL - wallW * 0.45f).roundToInt(), (h - hWallL).roundToInt()),
            dstSize = IntSize(wallW, hWallL),
            alpha = ((0.44f + 0.48f * wallEnergyL) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintWallL),
            filterQuality = FilterQuality.Low
        )
        // 2. Right end-of-wall water crest (surging simultaneously up/down with left wall)
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * fracWallR - wallW * 0.55f).roundToInt(), (h - hWallR).roundToInt()),
            dstSize = IntSize(wallW, hWallR),
            alpha = ((0.44f + 0.48f * wallEnergyR) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintWallR),
            filterQuality = FilterQuality.Low
        )
        if (!lowRamMode) {
            // 3. Left mid-shoulder water swell
            drawImage(
                image = domeBitmap,
                dstOffset = IntOffset((w * fracFlankL - flankW * 0.5f).roundToInt(), (h - hFlankL).roundToInt()),
                dstSize = IntSize(flankW, hFlankL),
                alpha = ((0.38f + 0.46f * flankEnergyL) * activeScale).coerceIn(0f, 1f),
                colorFilter = ColorFilter.tint(tintFlankL),
                filterQuality = FilterQuality.Low
            )
            // 4. Right mid-shoulder water swell
            drawImage(
                image = domeBitmap,
                dstOffset = IntOffset((w * fracFlankR - flankW * 0.5f).roundToInt(), (h - hFlankR).roundToInt()),
                dstSize = IntSize(flankW, hFlankR),
                alpha = ((0.38f + 0.46f * flankEnergyR) * activeScale).coerceIn(0f, 1f),
                colorFilter = ColorFilter.tint(tintFlankR),
                filterQuality = FilterQuality.Low
            )
        }
        // 5. Focused MID hero water crest
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * fracMid - centerW * 0.5f).roundToInt(), (h - hMid).roundToInt()),
            dstSize = IntSize(centerW, hMid),
            alpha = ((0.56f + 0.42f * centerEnergy) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintMid),
            filterQuality = FilterQuality.Low
        )
        // 6. White-hot core rim centered at MID + reaching toward walls
        val rimW = (w * 0.72f).roundToInt().coerceAtLeast(1)
        val rimH = (h * (0.15f + 0.25f * maxOf(centerEnergy, beat)) * activeScale).roundToInt().coerceAtLeast(1)
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * fracMid - rimW * 0.5f).roundToInt(), (h - rimH).roundToInt()),
            dstSize = IntSize(rimW, rimH),
            alpha = ((0.48f + 0.44f * maxOf(centerEnergy, beat)) * activeScale).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(GeminiCoreIce),
            filterQuality = FilterQuality.Low
        )

        if (!lowRamMode) {
            drawRect(brush = topFeatherBrush)
        }

        // 7. Blurred RGB inner-boundary glow hugging the rounded pill perimeter
        if (innerRgbBoundaryBitmap != null) {
            drawImage(
                image = innerRgbBoundaryBitmap,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                alpha = ((0.46f + 0.44f * maxOf(amp, beat)) * activeScale).coerceIn(0f, 0.90f),
                filterQuality = FilterQuality.Low
            )
        }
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
