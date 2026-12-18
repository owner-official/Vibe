package com.example.ui.player

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BlurMaskFilter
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
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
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
    uniform float iAmp;      // 0.0 (idle) -> 1.0 (peak surge)
    uniform float iAurora;   // 0.0 (Gemini Blue) -> 1.0 (Multicolor Aurora)
    uniform float iActive;   // 0.0 (dim standby) -> 1.0 (full glow)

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

    // Traveling Google Multicolor Aurora palette (Gold -> Mint -> Cyan -> Blue -> Violet -> Coral)
    float3 auroraPalette(float x, float t) {
        float p = fract(x * 0.85 - t * 0.16);
        float3 cGold   = float3(1.00, 0.88, 0.40);
        float3 cMint   = float3(0.18, 0.90, 0.66);
        float3 cCyan   = float3(0.22, 0.91, 1.00);
        float3 cBlue   = float3(0.23, 0.51, 0.96);
        float3 cViolet = float3(0.55, 0.36, 0.96);
        float3 cCoral  = float3(1.00, 0.30, 0.43);

        if (p < 0.20) return mix(cGold, cMint, p / 0.20);
        if (p < 0.40) return mix(cMint, cCyan, (p - 0.20) / 0.20);
        if (p < 0.60) return mix(cCyan, cBlue, (p - 0.40) / 0.20);
        if (p < 0.80) return mix(cBlue, cViolet, (p - 0.60) / 0.20);
        return mix(cViolet, cCoral, (p - 0.80) / 0.20);
    }

    half4 main(float2 fragCoord) {
        float2 safeRes = max(iResolution, float2(1.0));
        float2 uv = fragCoord / safeRes;

        // Android fragCoord.y = 0 is TOP, so invert for bottom-anchored wave
        float y = 1.0 - uv.y;
        float x = uv.x;

        // Subtle corner wrap lift along curved bottom-left and bottom-right edges
        float edgeDist = abs(x - 0.5) * 2.0;
        float cornerLift = pow(clamp((edgeDist - 0.66) / 0.34, 0.0, 1.0), 2.0) * 0.17;
        float yWrapped = max(0.0, y - cornerLift);

        // Domain-warped 2-octave smooth value noise for silky dark-cobalt pockets
        float t = iTime;
        float n1 = noise(float2(x * 3.1 + t * 0.28, yWrapped * 2.3 - t * 0.20));
        float n2 = noise(float2(x * 5.2 - t * 0.34 + n1 * 0.65, yWrapped * 3.2 + t * 0.15));
        float fluidWarp = n1 * 0.65 + n2 * 0.35;
        float silkPocket = mix(0.76, 1.15, fluidWarp);

        // 3 wide, creamy, overlapping Gaussian domes (zero sharp spikes or equalizer bars)
        float c1 = 0.20 + 0.09 * sin(t * 0.78);
        float c2 = 0.52 + 0.11 * sin(t * 0.61 + 2.05);
        float c3 = 0.82 + 0.09 * cos(t * 0.72 + 4.10);

        float dx1 = (x - c1) / 0.26;
        float dx2 = (x - c2) / 0.31;
        float dx3 = (x - c3) / 0.26;
        float d1 = exp(-(dx1 * dx1));
        float d2 = exp(-(dx2 * dx2));
        float d3 = exp(-(dx3 * dx3));
        float domeBlend = clamp(0.46 * d2 + 0.34 * d1 + 0.34 * d3, 0.0, 1.15);

        // Surge smoothly to ~55-65% pill height on strong beats, dim cleanly in standby
        float ampClamped = clamp(iAmp, 0.0, 1.0);
        float active = clamp(iActive, 0.0, 1.0);
        float crestHeight = (0.14 + mix(0.06, 0.48, ampClamped) * domeBlend) * silkPocket * mix(0.54, 1.0, active);
        crestHeight = clamp(crestHeight, 0.06, 0.72);

        // Feather smoothly into the #060911 upper half
        float bodyMask = exp(-pow(max(yWrapped / max(crestHeight, 0.05), 0.0001), 1.85));
        float haloMask = exp(-pow(max(yWrapped / max(crestHeight * 1.48, 0.09), 0.0001), 1.55));
        float topFeather = smoothstep(0.92, 0.26, y);
        bodyMask *= topFeather;
        haloMask *= topFeather;

        // Swirl dark cobalt pockets softly inside the wave volume
        float pocketShade = mix(0.72, 1.06, smoothstep(0.22, 0.82, n2));

        // Exact Listening / Music Blue palette
        float3 cobaltHaze = float3(0.0588, 0.2392, 0.6000); // #0F3D99
        float3 geminiBlue = float3(0.1608, 0.4745, 1.0000); // #2979FF
        float3 skyCyan    = float3(0.4000, 0.8510, 1.0000); // #66D9FF
        float3 blueSpec   = mix(cobaltHaze, geminiBlue, clamp(bodyMask * 1.15, 0.0, 1.0));
        blueSpec = mix(blueSpec, skyCyan, clamp(pow(max(bodyMask, 0.0001), 1.65) * 0.90 + 0.14 * domeBlend, 0.0, 1.0));

        // Smooth blend with traveling Multicolor Aurora mode
        float3 auroraSpec = auroraPalette(x + n1 * 0.10, t);
        float3 waveColor = mix(blueSpec, auroraSpec, clamp(iAurora, 0.0, 1.0));

        // Deep obsidian base #060911
        float3 obsidian = float3(0.0235, 0.0353, 0.0667);
        float glowStrength = mix(0.32, 1.0, active) * (0.72 + 0.35 * ampClamped);

        float3 col = obsidian;
        col += cobaltHaze * haloMask * 0.42 * glowStrength;
        col = mix(col, waveColor * pocketShade, clamp(bodyMask * 0.88 * glowStrength, 0.0, 0.96));

        // Incandescent white-hot core rim clinging tightly to bottom edge and surging on peaks
        float coreThickness = mix(0.045, 0.145, ampClamped) * mix(0.55, 1.0, active);
        float coreMask = exp(-pow(max(yWrapped / max(coreThickness, 0.02), 0.0001), 1.65)) * mix(0.55, 1.0, domeBlend);
        float3 iceWhite = mix(float3(0.8667, 0.9490, 1.0000), float3(1.0, 1.0, 1.0), clamp(coreMask * 1.25, 0.0, 1.0));
        col = mix(col, iceWhite, clamp(coreMask * 0.94 * glowStrength, 0.0, 0.97));

        // Subtle crisp obsidian top rim sheen for tactile pill glass depth
        float topSheen = exp(-uv.y * 26.0) * 0.055;
        col += float3(0.75, 0.88, 1.0) * topSheen;

        return half4(clamp(col, 0.0, 1.0), 1.0);
    }
"""

/**
 * Floating "Gemini Live" liquid-silk bottom wave pill container:
 * - Obsidian `#060911` container with `28.dp–32.dp` rounded corners
 * - Soft outer color-matched halo bleeding subtly outside the bottom and side edges
 * - Android 13+ (API 33+): zero-allocation AGSL `RuntimeShader` rendering 3 creamy noise-warped Gaussian domes
 * - Android 12 & below (API < 33): smooth Compose `Canvas` + `BlurMaskFilter` fallback
 * - Crisp, unblurred foreground UI overlay slot
 */
@Composable
fun GeminiWavePill(
    amplitude: Float,
    isPlaying: Boolean,
    auroraMix: Float = 0f,
    outerGlowAccent: Color = GeminiVividBlue,
    cornerRadius: Dp = 28.dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    // Exponential attack/release smoothing so beats surge rapidly and release silkily
    var smoothedAmp by remember { mutableFloatStateOf(0.05f) }
    val targetAmp = if (isPlaying) amplitude.coerceIn(0f, 1f) else 0.05f
    LaunchedEffect(targetAmp, isPlaying) {
        while (isActive) {
            val diff = targetAmp - smoothedAmp
            val rate = if (diff > 0f) 0.34f else 0.14f
            smoothedAmp += diff * rate
            if (abs(targetAmp - smoothedAmp) < 0.004f) {
                smoothedAmp = targetAmp
                break
            }
            delay(16L)
        }
    }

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

    // Monotonic fluid clock; pauses cleanly once settled in standby to save battery & avoid frame churn
    var waveTime by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            var lastNanos = 0L
            while (isActive) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                        waveTime += dt * (0.95f + 0.55f * smoothedAmp)
                    }
                    lastNanos = nanos
                }
            }
        } else {
            // Brief gentle deceleration settle after pausing, then freeze clock cleanly
            var settleFrames = 0
            var lastNanos = 0L
            while (isActive && (smoothActive > 0.33f || settleFrames < 24)) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                        waveTime += dt * 0.25f
                    }
                    lastNanos = nanos
                }
                settleFrames++
            }
        }
    }

    val pillShape = RoundedCornerShape(cornerRadius)
    val blendedHalo by animateColorAsState(
        targetValue = lerp(
            lerp(GeminiVividBlue, outerGlowAccent, 0.38f),
            GeminiSkyCyan,
            0.22f + 0.25f * smoothAurora
        ),
        animationSpec = tween(480),
        label = "gemini_outer_halo"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // Soft color-matched outer ambient glow bleeding slightly outside bottom & sides
                val glowStrength = (0.28f + 0.44f * smoothedAmp) * (0.35f + 0.65f * smoothActive)
                val bottomBleed = size.height * 0.38f
                val sideBleed = 18.dp.toPx()

                drawRoundRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            blendedHalo.copy(alpha = 0.46f * glowStrength),
                            GeminiCobaltHaze.copy(alpha = 0.26f * glowStrength),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.50f, size.height * 0.88f),
                        radius = size.width * 0.64f
                    ),
                    topLeft = Offset(-sideBleed, size.height * 0.22f),
                    size = Size(size.width + sideBleed * 2f, size.height * 0.78f + bottomBleed),
                    cornerRadius = CornerRadius(cornerRadius.toPx() + 14.dp.toPx())
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            GeminiSkyCyan.copy(alpha = 0.34f * glowStrength),
                            blendedHalo.copy(alpha = 0.14f * glowStrength),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.22f, size.height * 0.96f),
                        radius = size.width * 0.34f
                    ),
                    center = Offset(size.width * 0.22f, size.height * 0.96f),
                    radius = size.width * 0.34f
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            blendedHalo.copy(alpha = 0.32f * glowStrength),
                            GeminiCobaltHaze.copy(alpha = 0.12f * glowStrength),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.78f, size.height * 0.96f),
                        radius = size.width * 0.34f
                    ),
                    center = Offset(size.width * 0.78f, size.height * 0.96f),
                    radius = size.width * 0.34f
                )
            }
            .shadow(
                elevation = 22.dp,
                shape = pillShape,
                ambientColor = blendedHalo.copy(alpha = 0.62f),
                spotColor = GeminiVividBlue.copy(alpha = 0.68f),
                clip = false
            )
            .clip(pillShape)
            .background(ObsidianPillBg)
            .border(
                border = BorderStroke(
                    width = 1.05.dp,
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.20f),
                            0.35f to GeminiSkyCyan.copy(alpha = 0.18f),
                            0.75f to blendedHalo.copy(alpha = 0.36f),
                            1.0f to GeminiCoreIce.copy(alpha = 0.56f * (0.4f + 0.6f * smoothActive))
                        )
                    )
                ),
                shape = pillShape
            )
    ) {
        // Wave backdrop strictly inside pill bounds
        val waveModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Modifier
                .matchParentSize()
                .agslGeminiWave(
                    time = waveTime,
                    amplitude = smoothedAmp,
                    auroraMix = smoothAurora,
                    active = smoothActive
                )
        } else {
            Modifier
                .matchParentSize()
                .legacyCanvasGeminiWave(
                    time = waveTime,
                    amplitude = smoothedAmp,
                    auroraMix = smoothAurora,
                    active = smoothActive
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
    time: Float,
    amplitude: Float,
    auroraMix: Float,
    active: Float
): Modifier {
    val shader = remember { RuntimeShader(GEMINI_WAVE_AGSL) }
    val paint = remember { Paint().apply { isAntiAlias = true } }

    return drawBehind {
        if (size.width <= 1f || size.height <= 1f) return@drawBehind
        shader.setFloatUniform("iResolution", size.width, size.height)
        shader.setFloatUniform("iTime", time)
        shader.setFloatUniform("iAmp", amplitude.coerceIn(0f, 1f))
        shader.setFloatUniform("iAurora", auroraMix.coerceIn(0f, 1f))
        shader.setFloatUniform("iActive", active.coerceIn(0f, 1f))
        paint.shader = shader

        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        }
    }
}

@Composable
private fun Modifier.legacyCanvasGeminiWave(
    time: Float,
    amplitude: Float,
    auroraMix: Float,
    active: Float
): Modifier {
    val blurPaint = remember {
        Paint().apply {
            isAntiAlias = true
            maskFilter = BlurMaskFilter(44f, BlurMaskFilter.Blur.NORMAL)
        }
    }

    return drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@drawBehind

        drawRect(color = ObsidianPillBg)

        val amp = amplitude.coerceIn(0f, 1f)
        val act = active.coerceIn(0f, 1f)
        val surge = (0.28f + 0.52f * amp) * (0.35f + 0.65f * act)

        val c1X = w * (0.20f + 0.08f * sin(time * 0.78f))
        val c2X = w * (0.52f + 0.10f * sin(time * 0.61f + 2.05f))
        val c3X = w * (0.82f + 0.08f * cos(time * 0.72f + 4.10f))

        val tint1 = lerp(GeminiVividBlue, Color(0xFF2EE6A8), auroraMix * 0.65f)
        val tint2 = lerp(GeminiSkyCyan, Color(0xFF38E8FF), auroraMix * 0.65f)
        val tint3 = lerp(GeminiCobaltHaze, Color(0xFF8B5CF6), auroraMix * 0.75f)

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val domeRadius = h * (0.65f + 0.45f * surge)

            blurPaint.color = tint1.copy(alpha = 0.58f * surge).toArgb()
            native.drawOval(
                c1X - w * 0.24f, h - domeRadius,
                c1X + w * 0.24f, h + domeRadius * 0.45f,
                blurPaint
            )

            blurPaint.color = tint2.copy(alpha = 0.72f * surge).toArgb()
            native.drawOval(
                c2X - w * 0.30f, h - domeRadius * 1.15f,
                c2X + w * 0.30f, h + domeRadius * 0.42f,
                blurPaint
            )

            blurPaint.color = tint3.copy(alpha = 0.62f * surge).toArgb()
            native.drawOval(
                c3X - w * 0.24f, h - domeRadius,
                c3X + w * 0.24f, h + domeRadius * 0.45f,
                blurPaint
            )

            blurPaint.color = GeminiCoreWhite.copy(alpha = 0.88f * surge).toArgb()
            native.drawOval(
                w * 0.06f, h - h * (0.14f + 0.14f * amp),
                w * 0.94f, h + h * 0.18f,
                blurPaint
            )
        }

        // Smooth top feather scrim so upper half keeps deep obsidian readability
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to ObsidianPillBg.copy(alpha = 0.85f),
                    0.46f to ObsidianPillBg.copy(alpha = 0.28f),
                    1.0f to Color.Transparent
                )
            )
        )
    }
}

/**
 * Helper hook feeding real-time audio amplitude (`0f..1f`) into `GeminiWavePill`:
 * - Uses native Android [Visualizer] waveform energy ONLY if `RECORD_AUDIO` permission is already
 *   granted at runtime (Play-Policy compliant — zero new permission prompts or manifest entries).
 * - Automatically falls back to a multi-harmonic rhythmic beat envelope weighted by active EQ bands
 *   when `Visualizer` isn't available or permission isn't granted.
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
            (1f + bass * 0.04f).coerceIn(0.82f, 1.28f)
        } else 1f
    }

    val seedPhase = remember(trackSeedKey) {
        ((abs(trackSeedKey.hashCode()) % 360) / 180f) * PI.toFloat()
    }

    var simAmp by remember { mutableFloatStateOf(0.05f) }
    val useVisualizer = isPlaying && hasRecordAudioPermission && audioSessionId > 0
    LaunchedEffect(isPlaying, useVisualizer, eqEnergyBias, seedPhase) {
        if (!isPlaying || useVisualizer) {
            simAmp = 0.05f
            return@LaunchedEffect
        }
        var simTime = seedPhase
        var lastNanos = 0L
        while (isActive) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.04f)
                    simTime += dt
                    val beat1 = 0.5f + 0.5f * sin(simTime * 3.4f)
                    val beat2 = 0.5f + 0.5f * cos(simTime * 2.15f + 0.8f)
                    val kick = beat1.pow(1.7f) * 0.55f + beat2 * 0.30f
                    val swell = 0.15f * (0.5f + 0.5f * sin(simTime * 0.92f))
                    simAmp = ((0.22f + kick + swell) * eqEnergyBias).coerceIn(0.18f, 0.96f)
                }
                lastNanos = nanos
            }
        }
    }

    return if (!isPlaying) {
        0.04f
    } else if (liveVisualizerAmp >= 0f) {
        liveVisualizerAmp
    } else {
        simAmp
    }
}
