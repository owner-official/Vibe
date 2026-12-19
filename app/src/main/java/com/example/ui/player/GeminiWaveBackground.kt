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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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

internal val ObsidianPillBg = Color(0xFF060911)
internal val GeminiCoreWhite = Color(0xFFFFFFFF)
internal val GeminiCoreIce = Color(0xFFDDF2FF)
internal val GeminiSkyCyan = Color(0xFF66D9FF)
internal val GeminiVividBlue = Color(0xFF2979FF)
internal val GeminiCobaltHaze = Color(0xFF0F3D99)

@Language("AGSL")
private const val GEMINI_WAVE_AGSL = """
    uniform float2 iResolution;
    uniform float iTime;
    uniform float iAmp;      // 0.0 (idle) -> 1.0 (overall loudness)
    uniform float iBass;     // 0.0 (idle) -> 1.0 (center beat/kick surge)
    uniform float iAurora;   // 0.0 (Gemini Blue) -> 1.0 (Soft Blurred Rainbow Aurora)
    uniform float iActive;   // 0.0 (dim standby) -> 1.0 (full glow)
    uniform float iCornerPx; // Corner radius in pixels for true bottom-corner wrap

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

    // Infinitely smooth C-infinity cosine spectrum — ZERO piecewise stops or color edges!
    float3 smoothAuroraSpectrum(float phase) {
        float tau = 6.2831853;
        // Harmonic cosine blend tuned across Cyan -> Gemini Blue -> Violet -> Coral -> Gold -> Mint
        float3 col = 0.56 + 0.44 * cos(tau * (phase + float3(0.00, 0.28, 0.62)));
        // Lift luminance softly so colors stay atmospheric, luminous, and never muddy
        return mix(col, float3(0.45, 0.85, 1.0), 0.14);
    }

    // Fast 3-tap 2D Gaussian blur over C-infinity spectral rainbow for soft mist on low-end & flagship GPUs
    float3 blurredAuroraMist(float x, float y, float t, float flowNoise) {
        float basePhase = x * 0.68 - t * 0.11 + (flowNoise - 0.5) * 0.15;
        float spread = mix(0.08, 0.26, smoothstep(0.04, 0.84, y));
        float3 acc = smoothAuroraSpectrum(basePhase) * 0.46;
        acc += smoothAuroraSpectrum(basePhase - spread + 0.03 * y) * 0.27;
        acc += smoothAuroraSpectrum(basePhase + spread - 0.03 * y) * 0.27;
        return acc;
    }

    float gaussianDome(float x, float center, float width) {
        float dx = (x - center) / max(width, 0.08);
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
        float n2 = noise(float2(x * 4.0 - t * 0.26 + n1 * 0.65, yWrapped * 2.6 + t * 0.13));
        float fluidFlow = n1 * 0.64 + n2 * 0.36;
        float xWarped = x + (fluidFlow - 0.5) * 0.10;

        float amp = clamp(iAmp, 0.0, 1.0);
        float bass = clamp(iBass, 0.0, 1.0);
        float midBeat = clamp(max(bass, amp * 0.88), 0.0, 1.0);
        float active = clamp(iActive, 0.0, 1.0);

        // CENTER-ANCHORED SONG-REACTIVE WAVE + FLANKING SILK SHOULDERS
        // Middle dome rises and falls directly up & down from the center with real-time song beats
        float centerX = 0.50 + 0.04 * sin(t * 0.62);
        float leftX   = 0.23 + 0.08 * sin(t * 0.54 + 1.8);
        float rightX  = 0.77 + 0.08 * cos(t * 0.58 + 3.4);

        float gCenter = gaussianDome(xWarped, centerX, 0.26 + 0.05 * midBeat);
        float gLeft   = gaussianDome(xWarped, leftX,   0.25 + 0.03 * amp);
        float gRight  = gaussianDome(xWarped, rightX,  0.25 + 0.03 * amp);

        // Center surges strongly up & down from middle (up to ~84% on heavy beats); sides follow fluidly
        float centerCrest = (0.14 + mix(0.08, 0.68, midBeat) * gCenter) * mix(0.84, 1.14, fluidFlow);
        float sideCrest   = (0.10 + mix(0.05, 0.40, amp) * (0.62 * gLeft + 0.62 * gRight)) * mix(0.80, 1.16, n1);
        float combinedCrest = clamp(max(centerCrest, sideCrest * 0.88 + centerCrest * 0.24) * mix(0.50, 1.0, active), 0.05, 0.90);

        // Soft diffused vertical feathering — zero hard edges anywhere in the upper rainbow zone
        float upperFeather = smoothstep(0.99, 0.08, y);
        float mistMask = exp(-pow(max(yWrapped / max(combinedCrest * 1.55, 0.12), 0.0001), 1.32)) * upperFeather;
        float bodyMask = exp(-pow(max(yWrapped / max(combinedCrest, 0.06), 0.0001), 1.58)) * upperFeather;
        float midPeakMask = exp(-pow(max(yWrapped / max(centerCrest * 0.92, 0.05), 0.0001), 1.72)) * gCenter * upperFeather;

        // Listening Blue palette + heavily blurred upper aurora mist
        float3 obsidian   = float3(0.0235, 0.0353, 0.0667); // #060911
        float3 cobaltHaze = float3(0.0588, 0.2392, 0.6000); // #0F3D99
        float3 geminiBlue = float3(0.1608, 0.4745, 1.0000); // #2979FF
        float3 skyCyan    = float3(0.4000, 0.8510, 1.0000); // #66D9FF

        float3 blueMist = mix(cobaltHaze, geminiBlue, clamp(bodyMask * 1.05, 0.0, 1.0));
        blueMist = mix(blueMist, skyCyan, clamp(midPeakMask * 0.82, 0.0, 1.0));

        float3 auroraMist = blurredAuroraMist(xWarped, y, t, fluidFlow);
        // Subtle vertical desaturation/cobalt fusion as mist diffuses upward into obsidian sky
        float3 upperAuroraBlended = mix(auroraMist, mix(geminiBlue, skyCyan, 0.35), 0.18 * smoothstep(0.35, 0.90, y));
        float3 waveColor = mix(blueMist, upperAuroraBlended, clamp(iAurora, 0.0, 1.0));

        float intensity = mix(0.26, 1.0, active) * (0.72 + 0.38 * max(amp, midBeat));
        float pocketShade = mix(0.84, 1.08, smoothstep(0.18, 0.85, n2));

        float3 col = obsidian;
        // Soft wide blurred atmospheric halo in the upper zone (melts seamlessly, zero color edges)
        col += waveColor * mistMask * 0.48 * intensity;
        col = mix(col, waveColor * pocketShade, clamp(bodyMask * 0.78 * intensity, 0.0, 0.90));
        col += mix(skyCyan, auroraMist, clamp(iAurora * 0.65, 0.0, 1.0)) * midPeakMask * 0.28 * intensity;

        // Luminous white-hot center-surging core along bottom rim & curved corners
        float coreHeight = mix(0.035, 0.155, midBeat) * mix(0.55, 1.0, active) * mix(0.70, 1.25, gCenter);
        float coreMask = exp(-pow(max(yWrapped / max(coreHeight, 0.018), 0.0001), 1.55));
        float cornerGlow = cornerArcFactor * exp(-pow(max(yWrapped / 0.22, 0.0001), 1.45)) * 0.46 * intensity;
        coreMask = clamp(coreMask + cornerGlow * 0.42, 0.0, 1.0);

        float3 iceWhite = mix(float3(0.8667, 0.9490, 1.0000), float3(1.0, 1.0, 1.0), clamp(coreMask * 1.25, 0.0, 1.0));
        col = mix(col, iceWhite, clamp(coreMask * 0.94 * intensity, 0.0, 0.97));

        // Subtle glass rim + micro OLED dither so dark gradients have zero banding
        float topSheen = exp(-uv.y * 28.0) * 0.05;
        col += float3(0.76, 0.89, 1.0) * topSheen;
        float dither = (hash(fragCoord + fract(t) * 17.0) - 0.5) * (1.0 / 255.0);
        col += dither;

        return half4(clamp(col, 0.0, 1.0), 1.0);
    }
"""

/**
 * Renders the multi-layered Gaussian-blurred bottom aura shadow into a tiny offscreen bitmap ONCE
 * per track/theme change instead of running 5 expensive BlurMaskFilter passes every animation frame.
 */
private fun bakeBlurredAuraHaloBitmap(
    primaryHalo: Color,
    secondaryHalo: Color,
    auroraAmount: Float
): ImageBitmap {
    val w = 220
    val h = 88
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bmp)

    val widePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        maskFilter = BlurMaskFilter(16f, BlurMaskFilter.Blur.NORMAL)
    }
    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        maskFilter = BlurMaskFilter(9f, BlurMaskFilter.Blur.NORMAL)
    }

    // 1. Wide obsidian grounding shadow beneath the bottom pill
    widePaint.color = Color(0xFF02040A).copy(alpha = 0.80f).toArgb()
    canvas.drawRoundRect(22f, 20f, w - 22f, h - 18f, 24f, 24f, widePaint)

    // 2. Wide Gemini bloom hugging the bottom & curved lower corners
    widePaint.color = primaryHalo.copy(alpha = 0.56f).toArgb()
    canvas.drawRoundRect(16f, 24f, w - 16f, h - 15f, 26f, 26f, widePaint)

    // 3. Softly blurred left cyan-emerald puddle
    widePaint.color = Color(0xFF38E8FF).copy(alpha = 0.42f).toArgb()
    canvas.drawOval(18f, 28f, w * 0.56f, h - 14f, widePaint)

    // 4. Softly blurred right violet/coral aurora puddle
    val rightColor = lerp(secondaryHalo, Color(0xFFFF4D6D), auroraAmount.coerceIn(0f, 1f) * 0.45f)
    widePaint.color = rightColor.copy(alpha = 0.40f).toArgb()
    canvas.drawOval(w * 0.44f, 28f, w - 18f, h - 14f, widePaint)

    // 5. Focused cyan center glow tucked directly under the bottom rim
    rimPaint.color = GeminiSkyCyan.copy(alpha = 0.50f).toArgb()
    canvas.drawOval(w * 0.24f, 36f, w * 0.76f, h - 20f, rimPaint)

    return bmp.asImageBitmap()
}

/**
 * Floating "Gemini Live / Aura Mode" liquid-silk bottom wave pill container:
 * - Obsidian `#060911` container with `28.dp` rounded corners
 * - Real-time center-rising wave surging up and down from the middle with song beats & bass
 * - Multi-tap blurred upper rainbow mist with zero harsh edges between colors
 * - Pre-baked Gaussian blurred outer shadow halo (zero per-frame BlurMaskFilter passes!)
 * - Android 13+ (API 33+): zero-allocation AGSL `RuntimeShader`
 * - Android 12 & below (API < 33): pure GPU radial-gradient `Canvas` fallback
 * - Crisp, unblurred foreground UI overlay slot
 */
@Composable
fun GeminiWavePill(
    amplitude: Float,
    bassEnergy: Float = amplitude,
    isPlaying: Boolean,
    auroraMix: Float = 0.92f,
    outerGlowAccent: Color = GeminiVividBlue,
    cornerRadius: Dp = 28.dp,
    useRealtimeAudioMeter: Boolean = true,
    trackSeedKey: String = "",
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // Smoothed real-time levels driven directly from SonoraAudioMeter or deterministic beat fallback
    // inside LaunchedEffect — never triggering parent recompositions!
    var smoothedAmp by remember { mutableFloatStateOf(0.05f) }
    var smoothedBass by remember { mutableFloatStateOf(0.05f) }

    val smoothActive by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.30f,
        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
        label = "gemini_wave_active"
    )
    val smoothAurora by animateFloatAsState(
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
    // Monotonic fluid clock + real-time audio envelope tracking (cleanly paced to keep list scrolls silky)
    var waveTime by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying, useRealtimeAudioMeter, perf.isLowRamDevice, trackTiming) {
        if (isPlaying) {
            var lastNanos = 0L
            var simTime = trackTiming.first
            val beatsPerSec = trackTiming.second
            while (isActive) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        val livePcmAmp = if (useRealtimeAudioMeter) SonoraAudioMeter.currentAmplitude(true) else -1f
                        val livePcmBass = if (useRealtimeAudioMeter) SonoraAudioMeter.currentBassEnergy(true) else -1f

                        val targetA: Float
                        val targetB: Float
                        if (livePcmAmp >= 0f) {
                            targetA = livePcmAmp
                            targetB = if (livePcmBass >= 0f) livePcmBass else livePcmAmp
                        } else if (amplitude > 0.08f && !useRealtimeAudioMeter) {
                            targetA = amplitude.coerceIn(0f, 1f)
                            targetB = bassEnergy.coerceIn(0f, 1f)
                        } else {
                            // Self-contained beat fallback when PCM hasn't warmed up yet (0 parent recomposition!)
                            simTime += dt
                            val beatPhase = (simTime * beatsPerSec) % 1f
                            val attack = (beatPhase / 0.14f).coerceIn(0f, 1f)
                            val kick = attack * exp(-beatPhase * 4.0f)
                            val halfBeat = 0.5f + 0.5f * cos(simTime * beatsPerSec * PI.toFloat() + 0.4f)
                            val swell = 0.5f + 0.5f * sin(simTime * 0.58f + trackTiming.first)
                            val simLevel = (0.20f + kick * 0.52f + halfBeat.pow(1.6f) * 0.22f + swell * 0.20f)
                                .coerceIn(0.16f, 0.96f)
                            targetA = simLevel
                            targetB = (simLevel * 1.08f).coerceIn(0.18f, 1f)
                        }

                        val rateA = if (targetA > smoothedAmp) 0.46f else 0.16f
                        val rateB = if (targetB > smoothedBass) 0.52f else 0.18f
                        smoothedAmp += (targetA - smoothedAmp) * rateA
                        smoothedBass += (targetB - smoothedBass) * rateB

                        waveTime += dt * (1.02f + 0.68f * smoothedAmp)
                    }
                    lastNanos = nanos
                }
                if (perf.isLowRamDevice) delay(20L)
            }
        } else {
            var settleFrames = 0
            var lastNanos = 0L
            while (isActive && (smoothActive > 0.33f || smoothedAmp > 0.06f || settleFrames < 20)) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                        smoothedAmp += (0.05f - smoothedAmp) * 0.16f
                        smoothedBass += (0.05f - smoothedBass) * 0.16f
                        waveTime += dt * 0.24f
                    }
                    lastNanos = nanos
                }
                settleFrames++
                if (perf.isLowRamDevice) delay(20L)
            }
            smoothedAmp = 0.05f
            smoothedBass = 0.05f
        }
    }

    val pillShape = RoundedCornerShape(cornerRadius)
    val blendedHalo by animateColorAsState(
        targetValue = lerp(
            lerp(GeminiVividBlue, outerGlowAccent, 0.42f),
            GeminiSkyCyan,
            0.26f + 0.24f * smoothAurora
        ),
        animationSpec = tween(480),
        label = "gemini_outer_halo"
    )
    val auroraSecondaryGlow by animateColorAsState(
        targetValue = lerp(GeminiCobaltHaze, Color(0xFF8B5CF6), smoothAurora * 0.70f),
        animationSpec = tween(520),
        label = "gemini_outer_halo_secondary"
    )

    // Pre-bake blurred Gaussian shadow halo into a lightweight 220x88 ImageBitmap only when
    // colors settle (quantized to prevent re-baking on intermediate frames).
    val quantizedHaloColor = remember(blendedHalo) {
        Color(
            red = (blendedHalo.red * 16f).roundToInt() / 16f,
            green = (blendedHalo.green * 16f).roundToInt() / 16f,
            blue = (blendedHalo.blue * 16f).roundToInt() / 16f,
            alpha = 1f
        )
    }
    val quantizedSecondaryColor = remember(auroraSecondaryGlow) {
        Color(
            red = (auroraSecondaryGlow.red * 16f).roundToInt() / 16f,
            green = (auroraSecondaryGlow.green * 16f).roundToInt() / 16f,
            blue = (auroraSecondaryGlow.blue * 16f).roundToInt() / 16f,
            alpha = 1f
        )
    }
    val quantizedAurora = ((smoothAurora * 4f).roundToInt() / 4f).coerceIn(0f, 1f)
    val cachedHaloBitmap = remember(quantizedHaloColor, quantizedSecondaryColor, quantizedAurora) {
        bakeBlurredAuraHaloBitmap(
            primaryHalo = quantizedHaloColor,
            secondaryHalo = quantizedSecondaryColor,
            auroraAmount = quantizedAurora
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // Draw cached Gaussian-blurred shadow & aura glow behind the bottom pill in a single GPU blit
                val surge = maxOf(smoothedAmp, smoothedBass)
                val glowAlpha = ((0.52f + 0.44f * surge) * (0.45f + 0.55f * smoothActive)).coerceIn(0f, 1f)
                val sidePad = 20.dp.toPx()
                val topPad = 8.dp.toPx()
                val bottomDrop = 22.dp.toPx() + 6.dp.toPx() * surge
                val wPx = (size.width + sidePad * 2f).roundToInt().coerceAtLeast(1)
                val hPx = (size.height * 0.72f + topPad + bottomDrop).roundToInt().coerceAtLeast(1)
                val topOffset = (size.height * 0.28f - topPad).roundToInt()

                drawImage(
                    image = cachedHaloBitmap,
                    dstOffset = IntOffset(-sidePad.roundToInt(), topOffset),
                    dstSize = IntSize(wPx, hPx),
                    alpha = glowAlpha,
                    filterQuality = FilterQuality.Low
                )
            }
            .then(
                if (!perf.isLowRamDevice) {
                    Modifier.shadow(
                        elevation = 14.dp,
                        shape = pillShape,
                        ambientColor = blendedHalo.copy(alpha = 0.44f),
                        spotColor = Color.Black.copy(alpha = 0.68f),
                        clip = false
                    )
                } else {
                    Modifier
                }
            )
            .clip(pillShape)
            .background(ObsidianPillBg)
            .border(
                border = BorderStroke(
                    width = 1.0.dp,
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.19f),
                            0.38f to GeminiSkyCyan.copy(alpha = 0.20f),
                            0.78f to blendedHalo.copy(alpha = 0.38f),
                            1.0f to GeminiCoreIce.copy(alpha = 0.62f * (0.4f + 0.6f * smoothActive))
                        )
                    )
                ),
                shape = pillShape
            )
    ) {
        val waveModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Modifier
                .matchParentSize()
                .agslGeminiWave(
                    timeProvider = { waveTime },
                    amplitudeProvider = { smoothedAmp },
                    bassProvider = { smoothedBass },
                    auroraProvider = { smoothAurora },
                    activeProvider = { smoothActive },
                    cornerRadius = cornerRadius
                )
        } else {
            Modifier
                .matchParentSize()
                .legacyCanvasGeminiWave(
                    timeProvider = { waveTime },
                    amplitudeProvider = { smoothedAmp },
                    bassProvider = { smoothedBass },
                    auroraProvider = { smoothAurora },
                    activeProvider = { smoothActive }
                )
        }

        Box(modifier = waveModifier)

        // Foreground UI stays razor-sharp with zero blur
        content()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.agslGeminiWave(
    timeProvider: () -> Float,
    amplitudeProvider: () -> Float,
    bassProvider: () -> Float,
    auroraProvider: () -> Float,
    activeProvider: () -> Float,
    cornerRadius: Dp
): Modifier {
    val shader = remember { RuntimeShader(GEMINI_WAVE_AGSL) }
    val paint = remember { Paint().apply { isAntiAlias = true } }

    return drawBehind {
        if (size.width <= 1f || size.height <= 1f) return@drawBehind
        shader.setFloatUniform("iResolution", size.width, size.height)
        shader.setFloatUniform("iTime", timeProvider())
        shader.setFloatUniform("iAmp", amplitudeProvider().coerceIn(0f, 1f))
        shader.setFloatUniform("iBass", bassProvider().coerceIn(0f, 1f))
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
    auroraProvider: () -> Float,
    activeProvider: () -> Float
): Modifier {
    return drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        drawRect(color = ObsidianPillBg)

        val time = timeProvider()
        val amp = amplitudeProvider().coerceIn(0f, 1f)
        val b = maxOf(bassProvider().coerceIn(0f, 1f), amp * 0.85f)
        val auroraMix = auroraProvider().coerceIn(0f, 1f)
        val act = activeProvider().coerceIn(0f, 1f)
        val surge = (0.34f + 0.60f * maxOf(amp, b)) * (0.36f + 0.64f * act)

        val centerX = w * (0.50f + 0.04f * sin(time * 0.62f))
        val leftX = w * (0.24f + 0.07f * sin(time * 0.54f + 1.8f))
        val rightX = w * (0.76f + 0.07f * cos(time * 0.58f + 3.4f))

        val tintLeft = lerp(GeminiVividBlue, Color(0xFF2EE6A8), auroraMix * 0.80f)
        val tintCenter = lerp(GeminiSkyCyan, Color(0xFF38E8FF), auroraMix * 0.72f)
        val tintRight = lerp(GeminiCobaltHaze, Color(0xFF8B5CF6), auroraMix * 0.82f)

        val sideHeight = h * (0.62f + 0.44f * amp)
        val centerHeight = h * (0.70f + 0.66f * b)

        // Pure GPU radial Gaussian domes (zero software BlurMaskFilter per frame!)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    tintLeft.copy(alpha = 0.58f * surge),
                    tintLeft.copy(alpha = 0.22f * surge),
                    Color.Transparent
                ),
                center = Offset(leftX, h * 0.94f),
                radius = maxOf(w * 0.34f, sideHeight)
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    tintRight.copy(alpha = 0.56f * surge),
                    tintRight.copy(alpha = 0.20f * surge),
                    Color.Transparent
                ),
                center = Offset(rightX, h * 0.94f),
                radius = maxOf(w * 0.34f, sideHeight)
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    tintCenter.copy(alpha = 0.76f * surge),
                    tintCenter.copy(alpha = 0.30f * surge),
                    Color.Transparent
                ),
                center = Offset(centerX, h * 0.96f),
                radius = maxOf(w * 0.38f, centerHeight)
            )
        )
        // White-hot rim along bottom
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    GeminiCoreWhite.copy(alpha = 0.82f * surge),
                    GeminiCoreIce.copy(alpha = 0.44f * surge),
                    Color.Transparent
                ),
                center = Offset(centerX, h * 1.02f),
                radius = w * 0.44f
            )
        )
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to ObsidianPillBg.copy(alpha = 0.82f),
                    0.46f to ObsidianPillBg.copy(alpha = 0.20f),
                    1.0f to Color.Transparent
                )
            )
        )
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
    LaunchedEffect(isPlaying, useVisualizer, eqEnergyBias, trackTiming) {
        if (!isPlaying) {
            simAmp = 0.05f
            meterAmp = -1f
            return@LaunchedEffect
        }
        val (seedPhase, beatsPerSec) = trackTiming
        var simTime = seedPhase
        var lastNanos = 0L
        while (isActive) {
            val livePcm = SonoraAudioMeter.currentAmplitude(true)
            if (livePcm >= 0f) {
                // GeminiWavePill reads SonoraAudioMeter directly at 60 FPS inside its draw loop;
                // hold a light steady value here so parent composables don't recompose 60x/sec.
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
        }
    }

    return when {
        !isPlaying -> 0.04f
        meterAmp >= 0f -> meterAmp
        liveVisualizerAmp >= 0f -> liveVisualizerAmp
        else -> simAmp
    }
}
