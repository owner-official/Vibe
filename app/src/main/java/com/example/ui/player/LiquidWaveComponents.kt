package com.example.ui.player

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.ui.theme.DynamicCoverPalette
import com.example.util.ArtworkUrlHelper
import com.example.util.LocalPerformanceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal val DefaultSapphireDeep = Color(0xFF040F2B)
internal val DefaultCobaltMid = Color(0xFF0A328B)
internal val DefaultElectricBlue = Color(0xFF288CFF)
internal val DefaultFrostCyan = Color(0xFF4BE8FF)
internal val DefaultPrismViolet = Color(0xFF9C72FF)

@Immutable
data class MusicAdaptiveWavePalette(
    val glassBase: Color,
    val glassMidGlow: Color,
    val wavePrimary: Color,
    val waveSecondary: Color,
    val wavePrism: Color,
    val waveBrightCrest: Color,
    val crystalRim: Color,
    val outerShadowGlow: Color
)

/**
 * Computes a high-contrast, music-adaptive frosted-glass palette:
 * - Smoked deep cover-tinted glass base creates dramatic dark depth
 * - High-luminance, hyper-saturated cover-derived wave hues + luminous crystal crest
 *   guarantee bold contrast against the blurred background on every album cover.
 */
@Composable
fun rememberMusicAdaptiveWavePalette(
    coverPalette: DynamicCoverPalette,
    isDarkTheme: Boolean = true
): MusicAdaptiveWavePalette {
    val rawTargets = remember(coverPalette, isDarkTheme) {
        if (coverPalette.isExtracted) {
            val accentHsl = FloatArray(3)
            ColorUtils.colorToHSL(coverPalette.accent.toArgb(), accentHsl)

            val secondaryHsl = FloatArray(3)
            ColorUtils.colorToHSL(coverPalette.secondary.toArgb(), secondaryHsl)

            // Elevate wave colors to luminous contrast range (high saturation + crisp brightness)
            // so waves pop vividly over the darker smoked frosted glass backdrop!
            val vividPrimary = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        accentHsl[0],
                        accentHsl[1].coerceIn(0.76f, 1.0f),
                        accentHsl[2].coerceIn(0.62f, 0.76f)
                    )
                )
            )
            val vividSecondary = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        secondaryHsl[0],
                        secondaryHsl[1].coerceIn(0.74f, 1.0f),
                        secondaryHsl[2].coerceIn(0.64f, 0.78f)
                    )
                )
            )
            // Harmonic prism companion (+72 deg shift) at bright neon-crystal luminance
            val derivedPrism = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        (accentHsl[0] + 72f) % 360f,
                        0.90f,
                        0.72f
                    )
                )
            )
            val brightCrest = lerp(Color.White, vividPrimary, 0.22f)

            // Keep glass substrate deeper & smokier so bright waves contrast dramatically
            val baseTarget = if (isDarkTheme) {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.08f), DefaultSapphireDeep, 0.16f)
            } else {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.10f), DefaultSapphireDeep, 0.20f)
            }
            val midTarget = lerp(darkenColor(coverPalette.midGlow, targetLightness = 0.18f), vividPrimary, 0.26f)
            val rimTarget = lerp(Color.White, vividPrimary, 0.30f)
            val shadowTarget = lerp(vividPrimary, vividSecondary, 0.34f)

            listOf(
                baseTarget,
                midTarget,
                vividPrimary,
                vividSecondary,
                derivedPrism,
                brightCrest,
                rimTarget,
                shadowTarget
            )
        } else {
            listOf(
                DefaultSapphireDeep,
                DefaultCobaltMid,
                DefaultElectricBlue,
                DefaultFrostCyan,
                DefaultPrismViolet,
                Color(0xFFE6FAFF),
                Color(0xFFD8F6FF),
                DefaultElectricBlue
            )
        }
    }

    val spec = tween<Color>(durationMillis = 680, easing = FastOutSlowInEasing)
    val glassBase by animateColorAsState(rawTargets[0], spec, label = "wave_glass_base")
    val glassMidGlow by animateColorAsState(rawTargets[1], spec, label = "wave_glass_mid")
    val wavePrimary by animateColorAsState(rawTargets[2], spec, label = "wave_primary")
    val waveSecondary by animateColorAsState(rawTargets[3], spec, label = "wave_secondary")
    val wavePrism by animateColorAsState(rawTargets[4], spec, label = "wave_prism")
    val waveBrightCrest by animateColorAsState(rawTargets[5], spec, label = "wave_bright_crest")
    val crystalRim by animateColorAsState(rawTargets[6], spec, label = "wave_rim")
    val outerShadowGlow by animateColorAsState(rawTargets[7], spec, label = "wave_shadow")

    return MusicAdaptiveWavePalette(
        glassBase = glassBase,
        glassMidGlow = glassMidGlow,
        wavePrimary = wavePrimary,
        waveSecondary = waveSecondary,
        wavePrism = wavePrism,
        waveBrightCrest = waveBrightCrest,
        crystalRim = crystalRim,
        outerShadowGlow = outerShadowGlow
    )
}

private fun darkenColor(color: Color, targetLightness: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.32f, 0.70f)
    hsl[2] = targetLightness.coerceIn(0.05f, 0.24f)
    return Color(ColorUtils.HSLToColor(hsl))
}

/**
 * Multi-layered heavy-blurred frosted glass & high-contrast slow-motion 3D liquid wave backdrop.
 *
 * Layer architecture:
 * 1. Smoked dark glass substrate so glowing waves pop with unmistakable contrast
 * 2. Genuine StackBlurred album cover art + GPU RenderEffect heavy blur on Android 12+
 * 3. Darkened frosted quartz diffusion wash that preserves album color pockets while suppressing muddiness
 * 4. Heavy-blurred luminous volumetric liquid glow & drifting caustic spheres
 * 5. Twin intertwined translucent Cubic Bézier liquid ribbons with glowing bright-white/theme specular crests
 */
@Composable
fun LiquidFrostedGlassBackdrop(
    artworkUrl: String?,
    wavePalette: MusicAdaptiveWavePalette,
    trackId: String,
    isActivelyPlaying: Boolean,
    playbackSpeed: Float = 1f,
    eqBands: List<Float> = emptyList(),
    showLiquidWave: Boolean = true,
    blurArtRadius: Dp = 64.dp,
    blurWaveRadius: Dp = 26.dp,
    modifier: Modifier = Modifier
) {
    val perf = LocalPerformanceProfile.current
    val context = LocalContext.current
    val canUseRenderEffectBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    var blurredArtBitmap by remember(artworkUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(artworkUrl) {
        if (artworkUrl.isNullOrBlank()) {
            blurredArtBitmap = null
            return@LaunchedEffect
        }
        blurredArtBitmap = withContext(Dispatchers.Default) {
            runCatching {
                val coilModel = ArtworkUrlHelper.toCoilModel(artworkUrl) ?: artworkUrl
                val req = ImageRequest.Builder(context)
                    .data(coilModel)
                    .size(72, 72)
                    .allowHardware(false)
                    .build()
                val res = context.imageLoader.execute(req)
                val bmp = ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                if (bmp != null) fastStackBlur(bmp, radius = 15)?.asImageBitmap() else null
            }.getOrNull()
        }
    }

    val waveEnergy by animateFloatAsState(
        targetValue = if (isActivelyPlaying) 1f else 0.16f,
        animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
        label = "liquid_wave_energy"
    )

    val trackSeed = remember(trackId) {
        val h = trackId.hashCode()
        floatArrayOf(
            ((abs(h) % 360) / 180f) * PI.toFloat(),
            0.84f + ((abs(h / 11) % 100) / 100f) * 0.30f,
            0.85f + ((abs(h / 23) % 100) / 100f) * 0.32f
        )
    }

    val eqBassWeight = remember(eqBands) {
        if (eqBands.size >= 2) {
            (1f + ((eqBands[0] + eqBands[1]) * 0.5f) * 0.055f).coerceIn(0.82f, 1.40f)
        } else 1f
    }
    val eqTrebleWeight = remember(eqBands) {
        if (eqBands.size >= 4) {
            (1f + ((eqBands[3] + eqBands.last()) * 0.5f) * 0.045f).coerceIn(0.84f, 1.32f)
        } else 1f
    }

    // Serene slow-motion fluid cadence
    val speedFactor = playbackSpeed.coerceIn(0.80f, 1.40f)
    val baseDurationMs = (8200f / speedFactor).toInt().coerceIn(5600, 10800)
    val surgeDurationMs = (6000f / speedFactor).toInt().coerceIn(4000, 8000)

    val phase = if (showLiquidWave && isActivelyPlaying) {
        val inf = rememberInfiniteTransition(label = "liquid_wave_slow_flow")
        val p by inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = baseDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "phase"
        )
        p
    } else {
        trackSeed[0]
    }

    val verticalSurge = if (showLiquidWave && isActivelyPlaying) {
        val inf = rememberInfiniteTransition(label = "liquid_wave_slow_surge")
        val s by inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = surgeDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "surge"
        )
        s
    } else {
        0.65f
    }

    Box(modifier = modifier) {
        // Layer 1: Deep Smoked Glass Substrate (creates high-contrast dark stage behind bright waves)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            wavePalette.glassBase,
                            lerp(wavePalette.glassBase, wavePalette.glassMidGlow, 0.38f),
                            lerp(wavePalette.glassBase, Color.Black, 0.32f)
                        )
                    )
                )
        )

        // Layer 2: Genuine Heavy-Blurred Album Cover Refraction (dimmed smoothly to frame luminous waves)
        val artBmp = blurredArtBitmap
        if (artBmp != null) {
            Image(
                bitmap = artBmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.90f)
                    .then(
                        if (canUseRenderEffectBlur) {
                            Modifier.blur(radius = blurArtRadius, edgeTreatment = BlurredEdgeTreatment.Rectangle)
                        } else {
                            Modifier
                        }
                    )
                    .alpha(0.56f)
            )
        }

        // Layer 3: Smoked Frosted Contrast Scrim (separates background depth from the bright foreground wave!)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.08f),
                            0.20f to wavePalette.glassBase.copy(alpha = 0.52f),
                            0.62f to wavePalette.glassBase.copy(alpha = 0.68f),
                            1.0f to Color.Black.copy(alpha = 0.72f)
                        )
                    )
                )
        )

        // Layer 4: Heavy-Blurred High-Contrast Volumetric Wave Aura & Caustic Orbs
        if (showLiquidWave) {
            val volumetricModifier = if (canUseRenderEffectBlur && !perf.isLowRamDevice) {
                Modifier
                    .fillMaxSize()
                    .blur(radius = blurWaveRadius, edgeTreatment = BlurredEdgeTreatment.Rectangle)
            } else if (canUseRenderEffectBlur) {
                Modifier
                    .fillMaxSize()
                    .blur(radius = 18.dp, edgeTreatment = BlurredEdgeTreatment.Rectangle)
            } else {
                Modifier.fillMaxSize()
            }

            Canvas(modifier = volumetricModifier) {
                val w = size.width
                val h = size.height
                val amp = waveEnergy * eqBassWeight

                // Glowing caustic aura orbs traveling smoothly beneath the wave crests
                val orb1X = w * (0.30f + 0.16f * cos(phase * 0.78f + trackSeed[0]))
                val orb1Y = h * (0.64f - 0.18f * sin(verticalSurge + trackSeed[1]) * amp)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.74f * (0.45f + 0.55f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.24f),
                            Color.Transparent
                        ),
                        center = Offset(orb1X, orb1Y),
                        radius = h * 1.45f
                    ),
                    center = Offset(orb1X, orb1Y),
                    radius = h * 1.45f
                )

                val orb2X = w * (0.72f - 0.15f * sin(phase * 0.88f + trackSeed[1]))
                val orb2Y = h * (0.58f + 0.16f * cos(verticalSurge * 0.95f) * amp)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            wavePalette.waveSecondary.copy(alpha = 0.68f * (0.42f + 0.58f * waveEnergy)),
                            wavePalette.wavePrism.copy(alpha = 0.22f),
                            Color.Transparent
                        ),
                        center = Offset(orb2X, orb2Y),
                        radius = h * 1.38f
                    ),
                    center = Offset(orb2X, orb2Y),
                    radius = h * 1.38f
                )

                // Soft glowing under-wave volume (high contrast gradient against dark smoked glass)
                val deepFluidPath = buildSmoothLiquidWavePath(
                    width = w,
                    height = h,
                    baselineFraction = 0.58f,
                    amplitudePx = h * 0.27f * amp * trackSeed[2],
                    phase = phase + trackSeed[0],
                    surgePhase = verticalSurge,
                    primaryCycles = 1.25f * trackSeed[1],
                    secondaryCycles = 2.15f * eqTrebleWeight,
                    closeToBottom = true
                )
                drawPath(
                    path = deepFluidPath,
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.wavePrimary.copy(alpha = 0.64f),
                            0.35f to wavePalette.wavePrism.copy(alpha = 0.68f),
                            0.70f to wavePalette.waveSecondary.copy(alpha = 0.64f),
                            1.0f to wavePalette.wavePrimary.copy(alpha = 0.60f)
                        )
                    )
                )

                if (!canUseRenderEffectBlur) {
                    val featherRibbon = buildSmoothLiquidWavePath(
                        width = w,
                        height = h,
                        baselineFraction = 0.62f,
                        amplitudePx = h * 0.22f * waveEnergy,
                        phase = -phase * 0.85f + trackSeed[0] * 0.6f,
                        surgePhase = verticalSurge * 0.9f,
                        primaryCycles = 1.50f,
                        secondaryCycles = 2.4f,
                        closeToBottom = false
                    )
                    drawPath(
                        path = featherRibbon,
                        brush = Brush.horizontalGradient(
                            listOf(
                                wavePalette.wavePrimary.copy(alpha = 0.34f),
                                wavePalette.wavePrism.copy(alpha = 0.38f),
                                wavePalette.waveSecondary.copy(alpha = 0.34f)
                            )
                        ),
                        style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Layer 5: Crisp Intertwined Translucent 3D Liquid Waves with Incandescent Contrast Crests
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // Frosted glass upper specular catchlight lip
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.22f),
                            0.14f to Color.White.copy(alpha = 0.06f),
                            0.42f to Color.Transparent
                        )
                    )
                )

                // Back Intertwined Ribbon (vivid translucent theme tint glowing softly behind primary crest)
                val backWaveFill = buildSmoothLiquidWavePath(
                    width = w,
                    height = h,
                    baselineFraction = 0.60f,
                    amplitudePx = h * 0.23f * waveEnergy * eqBassWeight,
                    phase = phase * 0.92f + trackSeed[0] + 1.0f,
                    surgePhase = verticalSurge * 0.86f,
                    primaryCycles = 1.25f * trackSeed[1],
                    secondaryCycles = 2.1f,
                    closeToBottom = true
                )
                val backWaveStroke = buildSmoothLiquidWavePath(
                    width = w,
                    height = h,
                    baselineFraction = 0.60f,
                    amplitudePx = h * 0.23f * waveEnergy * eqBassWeight,
                    phase = phase * 0.92f + trackSeed[0] + 1.0f,
                    surgePhase = verticalSurge * 0.86f,
                    primaryCycles = 1.25f * trackSeed[1],
                    secondaryCycles = 2.1f,
                    closeToBottom = false
                )
                drawPath(
                    path = backWaveFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            wavePalette.wavePrism.copy(alpha = 0.28f * (0.45f + 0.55f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.14f),
                            Color.Transparent
                        )
                    )
                )
                drawPath(
                    path = backWaveStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.58f),
                            wavePalette.wavePrism.copy(alpha = 0.68f),
                            wavePalette.waveSecondary.copy(alpha = 0.62f),
                            wavePalette.wavePrimary.copy(alpha = 0.56f)
                        )
                    ),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                )

                // Front Hero Liquid Wave (deep translucent fill + outer neon halo + bright crisp meniscus crest!)
                val heroWaveStroke = buildSmoothLiquidWavePath(
                    width = w,
                    height = h,
                    baselineFraction = 0.67f,
                    amplitudePx = h * 0.20f * waveEnergy * eqTrebleWeight,
                    phase = -phase * 0.82f + trackSeed[0] * 0.7f,
                    surgePhase = verticalSurge * 0.94f,
                    primaryCycles = 1.55f * trackSeed[1],
                    secondaryCycles = 2.55f,
                    closeToBottom = false
                )
                val heroWaveFill = buildSmoothLiquidWavePath(
                    width = w,
                    height = h,
                    baselineFraction = 0.67f,
                    amplitudePx = h * 0.20f * waveEnergy * eqTrebleWeight,
                    phase = -phase * 0.82f + trackSeed[0] * 0.7f,
                    surgePhase = verticalSurge * 0.94f,
                    primaryCycles = 1.55f * trackSeed[1],
                    secondaryCycles = 2.55f,
                    closeToBottom = true
                )

                drawPath(
                    path = heroWaveFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            wavePalette.waveSecondary.copy(alpha = 0.34f * (0.45f + 0.55f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.20f),
                            Color.Transparent
                        )
                    )
                )

                // Wide luminous halo embracing the crest so it contrasts vividly against the smoked glass
                drawPath(
                    path = heroWaveStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.40f),
                            wavePalette.crystalRim.copy(alpha = 0.46f),
                            wavePalette.waveSecondary.copy(alpha = 0.44f),
                            wavePalette.wavePrism.copy(alpha = 0.40f)
                        )
                    ),
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                )

                // Razor-smooth incandescent crest catching light across the dark frosted background
                drawPath(
                    path = heroWaveStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.85f),
                            wavePalette.waveBrightCrest.copy(alpha = 0.94f),
                            wavePalette.waveSecondary.copy(alpha = 0.92f),
                            wavePalette.wavePrism.copy(alpha = 0.88f),
                            wavePalette.waveBrightCrest.copy(alpha = 0.86f)
                        )
                    ),
                    style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)
                )

                // Left-side subtle readability cushion so track title & artist always stay crystal clear
                drawRect(
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.glassBase.copy(alpha = 0.34f),
                            0.55f to wavePalette.glassBase.copy(alpha = 0.14f),
                            1.0f to Color.Transparent
                        )
                    )
                )
            }
        } else {
            // Subtle frosted top specular sheen for non-wave glass surfaces (Floating Nav Dock)
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.20f),
                            0.30f to Color.White.copy(alpha = 0.04f),
                            1.0f to Color.Transparent
                        )
                    )
                )
            }
        }
    }
}

/**
 * Fast StackBlur on a compact cover-art bitmap (64-72px) so heavy frosted blur
 * looks creamy and realistic across all Android API levels.
 */
private fun fastStackBlur(source: Bitmap, radius: Int): Bitmap? {
    if (radius < 1) return null
    val w = source.width
    val h = source.height
    if (w <= 2 || h <= 2) return null

    val pix = IntArray(w * h)
    source.getPixels(pix, 0, w, 0, 0, w, h)

    val wm = w - 1
    val hm = h - 1
    val wh = w * h
    val div = radius + radius + 1

    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(maxOf(w, h))

    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum)
    for (i in dv.indices) {
        dv[i] = i / divsum
    }

    var yi = 0
    var yw = 0
    val stack = Array(div) { IntArray(3) }
    val r1 = radius + 1

    for (y in 0 until h) {
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0

        for (i in -radius..radius) {
            val p = pix[yi + i.coerceIn(0, wm)]
            val sir = stack[i + radius]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            val rbs = r1 - abs(i)
            rsum += sir[0] * rbs
            gsum += sir[1] * rbs
            bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
        }
        var stackpointer = radius
        for (x in 0 until w) {
            r[yi] = dv[rsum]
            g[yi] = dv[gsum]
            b[yi] = dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (y == 0) {
                vmin[x] = minOf(x + radius + 1, wm)
            }
            val p = pix[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sir2 = stack[stackpointer % div]
            routsum += sir2[0]
            goutsum += sir2[1]
            boutsum += sir2[2]
            rinsum -= sir2[0]
            ginsum -= sir2[1]
            binsum -= sir2[2]
            yi++
        }
        yw += w
    }

    for (x in 0 until w) {
        var rsum = 0
        var gsum = 0
        var bsum = 0
        var rinsum = 0
        var ginsum = 0
        var binsum = 0
        var routsum = 0
        var goutsum = 0
        var boutsum = 0
        var yp = -radius * w
        for (i in -radius..radius) {
            val yi2 = maxOf(0, yp) + x
            val sir = stack[i + radius]
            sir[0] = r[yi2]
            sir[1] = g[yi2]
            sir[2] = b[yi2]
            val rbs = r1 - abs(i)
            rsum += r[yi2] * rbs
            gsum += g[yi2] * rbs
            bsum += b[yi2] * rbs
            if (i > 0) {
                rinsum += sir[0]
                ginsum += sir[1]
                binsum += sir[2]
            } else {
                routsum += sir[0]
                goutsum += sir[1]
                boutsum += sir[2]
            }
            if (i < hm) {
                yp += w
            }
        }
        var yi2 = x
        var stackpointer = radius
        for (y in 0 until h) {
            pix[yi2] = (0xff000000.toInt()) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum
            gsum -= goutsum
            bsum -= boutsum
            val stackstart = stackpointer - radius + div
            val sir = stack[stackstart % div]
            routsum -= sir[0]
            goutsum -= sir[1]
            boutsum -= sir[2]
            if (x == 0) {
                vmin[y] = minOf(y + r1, hm) * w
            }
            val p = x + vmin[y]
            sir[0] = r[p]
            sir[1] = g[p]
            sir[2] = b[p]
            rinsum += sir[0]
            ginsum += sir[1]
            binsum += sir[2]
            rsum += rinsum
            gsum += ginsum
            bsum += binsum
            stackpointer = (stackpointer + 1) % div
            val sir2 = stack[stackpointer]
            routsum += sir2[0]
            goutsum += sir2[1]
            boutsum += sir2[2]
            rinsum -= sir2[0]
            ginsum -= sir2[1]
            binsum -= sir2[2]
            yi2 += w
        }
    }

    return Bitmap.createBitmap(pix, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * Generates an organic C1-continuous Catmull-Rom -> Cubic Bézier (`cubicTo`) fluid wave path.
 */
private fun DrawScope.buildSmoothLiquidWavePath(
    width: Float,
    height: Float,
    baselineFraction: Float,
    amplitudePx: Float,
    phase: Float,
    surgePhase: Float,
    primaryCycles: Float,
    secondaryCycles: Float,
    closeToBottom: Boolean
): Path {
    val pointCount = 18
    val points = ArrayList<Offset>(pointCount + 1)
    val baseCenterY = height * baselineFraction
    val twoPi = (2.0 * PI).toFloat()

    for (i in 0..pointCount) {
        val normX = i.toFloat() / pointCount.toFloat()
        val x = width * normX
        val mainSwell = sin(normX * twoPi * primaryCycles + phase)
        val crossRipple = cos(normX * twoPi * secondaryCycles - phase * 1.12f)
        val verticalEnvelope = sin(surgePhase + normX * 1.85f)
        val offsetY = (mainSwell * 0.56f + verticalEnvelope * 0.30f + crossRipple * 0.14f) * amplitudePx
        val y = (baseCenterY - offsetY).coerceIn(height * 0.08f, height * 0.94f)
        points.add(Offset(x, y))
    }

    return Path().apply {
        if (closeToBottom) {
            moveTo(0f, height)
            lineTo(points.first().x, points.first().y)
        } else {
            moveTo(points.first().x, points.first().y)
        }

        for (i in 0 until points.lastIndex) {
            val p0 = points[(i - 1).coerceAtLeast(0)]
            val p1 = points[i]
            val p2 = points[i + 1]
            val p3 = points[(i + 2).coerceAtMost(points.lastIndex)]

            val c1x = p1.x + (p2.x - p0.x) / 6f
            val c1y = p1.y + (p2.y - p0.y) / 6f
            val c2x = p2.x - (p3.x - p1.x) / 6f
            val c2y = p2.y - (p3.y - p1.y) / 6f
            cubicTo(c1x, c1y, c2x, c2y, p2.x, p2.y)
        }

        if (closeToBottom) {
            lineTo(width, height)
            close()
        }
    }
}
