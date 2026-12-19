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
import androidx.compose.ui.graphics.toArgb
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
    uniform float iAmp;      // 0.0 (idle) -> 1.0 (overall loudness)
    uniform float iBass;     // 0.0 (idle) -> 1.0 (center beat/kick surge)
    uniform float iAurora;   // 0.0 (Gemini Blue) -> 1.0 (Subtle Aurora Prism)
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

    // Single-pass C-infinity cosine spectrum — smooth mist without multi-tap overhead
    float3 smoothAuroraSpectrum(float phase) {
        float tau = 6.2831853;
        float3 col = 0.56 + 0.44 * cos(tau * (phase + float3(0.00, 0.28, 0.62)));
        return mix(col, float3(0.45, 0.85, 1.0), 0.16);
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

        // Center-anchored song-reactive dome + flanking liquid-silk shoulders
        float centerX = 0.50 + 0.04 * sin(t * 0.62);
        float leftX   = 0.23 + 0.08 * sin(t * 0.54 + 1.8);
        float rightX  = 0.77 + 0.08 * cos(t * 0.58 + 3.4);

        float gCenter = gaussianDome(xWarped, centerX, 0.26 + 0.05 * midBeat);
        float gLeft   = gaussianDome(xWarped, leftX,   0.25 + 0.03 * amp);
        float gRight  = gaussianDome(xWarped, rightX,  0.25 + 0.03 * amp);

        float centerCrest = (0.14 + mix(0.08, 0.64, midBeat) * gCenter) * mix(0.84, 1.14, fluidFlow);
        float sideCrest   = (0.10 + mix(0.05, 0.38, amp) * (0.62 * gLeft + 0.62 * gRight)) * mix(0.80, 1.16, n1);
        float combinedCrest = clamp(max(centerCrest, sideCrest * 0.88 + centerCrest * 0.24) * mix(0.50, 1.0, active), 0.05, 0.86);

        float upperFeather = smoothstep(0.99, 0.08, y);
        float mistMask = exp(-pow(max(yWrapped / max(combinedCrest * 1.55, 0.12), 0.0001), 1.32)) * upperFeather;
        float bodyMask = exp(-pow(max(yWrapped / max(combinedCrest, 0.06), 0.0001), 1.58)) * upperFeather;
        float midPeakMask = exp(-pow(max(yWrapped / max(centerCrest * 0.92, 0.05), 0.0001), 1.72)) * gCenter * upperFeather;

        // Restrained Obsidian Luxury Listening Blue + single-pass smooth spectral mist
        float3 obsidian   = float3(0.0275, 0.0314, 0.0431); // #07080B
        float3 cobaltHaze = float3(0.0588, 0.2392, 0.6000); // #0F3D99
        float3 geminiBlue = float3(0.1608, 0.4745, 1.0000); // #2979FF
        float3 skyCyan    = float3(0.4000, 0.8510, 1.0000); // #66D9FF

        float3 blueMist = mix(cobaltHaze, geminiBlue, clamp(bodyMask * 1.05, 0.0, 1.0));
        blueMist = mix(blueMist, skyCyan, clamp(midPeakMask * 0.82, 0.0, 1.0));

        float spectralPhase = xWarped * 0.65 - t * 0.11 + (fluidFlow - 0.5) * 0.12;
        float3 auroraMist = smoothAuroraSpectrum(spectralPhase);
        float3 upperAuroraBlended = mix(auroraMist, mix(geminiBlue, skyCyan, 0.40), 0.26 * smoothstep(0.30, 0.90, y));
        float3 waveColor = mix(blueMist, upperAuroraBlended, clamp(iAurora, 0.0, 1.0));

        float intensity = mix(0.24, 0.94, active) * (0.70 + 0.36 * max(amp, midBeat));
        float pocketShade = mix(0.84, 1.08, smoothstep(0.18, 0.85, n2));

        float3 col = obsidian;
        col += waveColor * mistMask * 0.44 * intensity;
        col = mix(col, waveColor * pocketShade, clamp(bodyMask * 0.76 * intensity, 0.0, 0.88));
        col += mix(skyCyan, auroraMist, clamp(iAurora * 0.55, 0.0, 1.0)) * midPeakMask * 0.25 * intensity;

        // Crisp luminous rim clinging cleanly to the bottom curve
        float coreHeight = mix(0.032, 0.145, midBeat) * mix(0.55, 1.0, active) * mix(0.70, 1.22, gCenter);
        float coreMask = exp(-pow(max(yWrapped / max(coreHeight, 0.018), 0.0001), 1.55));
        float cornerGlow = cornerArcFactor * exp(-pow(max(yWrapped / 0.22, 0.0001), 1.45)) * 0.44 * intensity;
        coreMask = clamp(coreMask + cornerGlow * 0.40, 0.0, 1.0);

        float3 iceWhite = mix(float3(0.8667, 0.9490, 1.0000), float3(1.0, 1.0, 1.0), clamp(coreMask * 1.25, 0.0, 1.0));
        col = mix(col, iceWhite, clamp(coreMask * 0.90 * intensity, 0.0, 0.95));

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
 * animation frame only issues 3 tinted drawImage() blits with ZERO per-frame Brush allocations.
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
 * - Android 13+ (API 33+): single-pass AGSL `RuntimeShader`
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

    LaunchedEffect(isPlaying, paused, useRealtimeAudioMeter, perf.isLowRamDevice, trackTiming, lifecycleOwner) {
        if (paused) {
            smoothedAmpState.floatValue = 0.05f
            smoothedBassState.floatValue = 0.05f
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

                            val curA = smoothedAmpState.floatValue
                            val curB = smoothedBassState.floatValue
                            val rateA = if (targetA > curA) 0.46f else 0.16f
                            val rateB = if (targetB > curB) 0.52f else 0.18f
                            val nextA = curA + (targetA - curA) * rateA
                            val nextB = curB + (targetB - curB) * rateB
                            smoothedAmpState.floatValue = nextA
                            smoothedBassState.floatValue = nextB
                            waveTimeState.floatValue += dt * (1.02f + 0.68f * nextA)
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
                            waveTimeState.floatValue += dt * 0.22f
                        }
                        lastNanos = nanos
                    }
                    settleFrames++
                    if (perf.isLowRamDevice) delay(20L)
                }
                smoothedAmpState.floatValue = 0.05f
                smoothedBassState.floatValue = 0.05f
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
                val surge = maxOf(smoothedAmpState.floatValue, smoothedBassState.floatValue)
                val act = smoothActiveState.value
                val glowAlpha = ((0.38f + 0.40f * surge) * (0.40f + 0.60f * act)).coerceIn(0f, 0.85f)
                val sidePad = 18.dp.toPx()
                val topPad = 6.dp.toPx()
                val bottomDrop = 18.dp.toPx() + 5.dp.toPx() * surge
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
                    auroraProvider = { smoothAuroraState.value },
                    activeProvider = { smoothActiveState.value }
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
    // Baked ONCE; zero per-frame Brush or gradient allocations on API < 33!
    val domeBitmap = remember { bakeWhiteGaussianDomeBitmap() }
    val topFeatherBrush = remember {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to ObsidianPillBg.copy(alpha = 0.84f),
                0.48f to ObsidianPillBg.copy(alpha = 0.22f),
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
        val b = maxOf(bassProvider().coerceIn(0f, 1f), amp * 0.85f)
        val auroraMix = auroraProvider().coerceIn(0f, 1f)
        val act = activeProvider().coerceIn(0f, 1f)
        val surge = (0.34f + 0.60f * maxOf(amp, b)) * (0.36f + 0.64f * act)

        val centerFrac = 0.50f + 0.04f * sin(time * 0.62f)
        val leftFrac = 0.24f + 0.07f * sin(time * 0.54f + 1.8f)
        val rightFrac = 0.76f + 0.07f * cos(time * 0.58f + 3.4f)

        val tintLeft = lerp(GeminiVividBlue, Color(0xFF2EE6A8), auroraMix * 0.72f)
        val tintCenter = lerp(GeminiSkyCyan, Color(0xFF38E8FF), auroraMix * 0.65f)
        val tintRight = lerp(GeminiCobaltHaze, Color(0xFF8B5CF6), auroraMix * 0.74f)

        val sideW = (w * 0.64f).roundToInt().coerceAtLeast(1)
        val sideH = (h * (0.72f + 0.36f * amp)).roundToInt().coerceAtLeast(1)
        val centerW = (w * 0.72f).roundToInt().coerceAtLeast(1)
        val centerH = (h * (0.82f + 0.44f * b)).roundToInt().coerceAtLeast(1)

        // 1. Left dome pass
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * leftFrac - sideW * 0.5f).roundToInt(), (h - sideH).roundToInt()),
            dstSize = IntSize(sideW, sideH),
            alpha = (0.56f * surge).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintLeft),
            filterQuality = FilterQuality.Low
        )
        // 2. Right dome pass
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * rightFrac - sideW * 0.5f).roundToInt(), (h - sideH).roundToInt()),
            dstSize = IntSize(sideW, sideH),
            alpha = (0.54f * surge).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintRight),
            filterQuality = FilterQuality.Low
        )
        // 3. Center surge pass
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * centerFrac - centerW * 0.5f).roundToInt(), (h - centerH).roundToInt()),
            dstSize = IntSize(centerW, centerH),
            alpha = (0.76f * surge).coerceIn(0f, 1f),
            colorFilter = ColorFilter.tint(tintCenter),
            filterQuality = FilterQuality.Low
        )
        // 4. White-hot core rim along bottom edge
        val rimW = (w * 0.68f).roundToInt().coerceAtLeast(1)
        val rimH = (h * (0.28f + 0.16f * b)).roundToInt().coerceAtLeast(1)
        drawImage(
            image = domeBitmap,
            dstOffset = IntOffset((w * centerFrac - rimW * 0.5f).roundToInt(), (h - rimH).roundToInt()),
            dstSize = IntSize(rimW, rimH),
            alpha = (0.78f * surge).coerceIn(0f, 1f),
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
