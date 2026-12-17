package com.example.ui.player

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal val DefaultSapphireDeep = Color(0xFF040E28)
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
 * - Smoked deep cover-tinted glass base creates dramatic depth
 * - Luminous high-saturation cover-derived wave hues + Fresnel crest highlight
 *   ensure bold contrast and optical realism on every song's album art.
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
            val derivedPrism = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        (accentHsl[0] + 72f) % 360f,
                        0.90f,
                        0.72f
                    )
                )
            )
            val brightCrest = lerp(Color.White, vividPrimary, 0.20f)

            val baseTarget = if (isDarkTheme) {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.08f), DefaultSapphireDeep, 0.14f)
            } else {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.10f), DefaultSapphireDeep, 0.18f)
            }
            val midTarget = lerp(darkenColor(coverPalette.midGlow, targetLightness = 0.18f), vividPrimary, 0.26f)
            val rimTarget = lerp(Color.White, vividPrimary, 0.28f)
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
 * Seamless Photorealistic Liquid Frosted Glass & Gerstner Trochoidal Fluid Simulation.
 *
 * Key optical realism upgrades:
 * - Zero-seam monotonic clock (`withFrameNanos`) so waves never jump or snap on loop boundaries
 * - Multi-octave Trochoidal / Gerstner liquid physics (incommensurate golden-ratio frequencies
 *   so liquid crests naturally sharpen, collide, swell, and settle like real fluid)
 * - Heavy-blurred smoked album-cover glass substrate (StackBlur + GPU RenderEffect on S+)
 * - Subsurface light scattering + 3 parallax liquid depth planes + slope-lit Fresnel highlights
 * - Drifting translucent micro-caustic light pearls inside the blurred liquid volume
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
                if (bmp != null) fastStackBlur(bmp, radius = 16)?.asImageBitmap() else null
            }.getOrNull()
        }
    }

    val waveEnergy by animateFloatAsState(
        targetValue = if (isActivelyPlaying) 1f else 0.16f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "liquid_wave_energy"
    )

    val trackSeed = remember(trackId) {
        val h = trackId.hashCode()
        floatArrayOf(
            ((abs(h) % 360) / 180f) * PI.toFloat(),
            0.88f + ((abs(h / 11) % 100) / 100f) * 0.24f,
            0.86f + ((abs(h / 23) % 100) / 100f) * 0.28f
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

    // Continuous monotonic fluid clock (zero loop seams, zero backward snaps, smooth freeze on pause)
    val speedFactor = playbackSpeed.coerceIn(0.80f, 1.35f)
    var simTimeSec by remember(trackId) { mutableFloatStateOf(trackSeed[0]) }
    LaunchedEffect(showLiquidWave, isActivelyPlaying, speedFactor) {
        if (!showLiquidWave) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (isActive && (isActivelyPlaying || waveEnergy > 0.18f)) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.045f)
                    val activeRate = if (isActivelyPlaying) 0.92f * speedFactor else 0.20f
                    simTimeSec += dtSec * activeRate
                }
                lastFrameNanos = frameNanos
            }
            if (!isActivelyPlaying && waveEnergy <= 0.18f) break
        }
    }

    val splineNodes = if (perf.isLowRamDevice) 22 else 34

    Box(modifier = modifier) {
        // Layer 1: Deep Smoked Glass Substrate
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            wavePalette.glassBase,
                            lerp(wavePalette.glassBase, wavePalette.glassMidGlow, 0.36f),
                            lerp(wavePalette.glassBase, Color.Black, 0.36f)
                        )
                    )
                )
        )

        // Layer 2: Genuine Heavy-Blurred Album Cover Refraction (StackBlur + GPU RenderEffect)
        val artBmp = blurredArtBitmap
        if (artBmp != null) {
            Image(
                bitmap = artBmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.92f)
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

        // Layer 3: Smoked Frosted Contrast Scrim (maintains dramatic dark depth behind luminous waves)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.08f),
                            0.20f to wavePalette.glassBase.copy(alpha = 0.54f),
                            0.64f to wavePalette.glassBase.copy(alpha = 0.70f),
                            1.0f to Color.Black.copy(alpha = 0.76f)
                        )
                    )
                )
        )

        // Layer 4: Heavy-Blurred Subsurface Liquid Volume, Caustic Glow & Micro-Pearls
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
                val t = simTimeSec

                // Incommensurate Lissajous drifting caustic light pockets beneath the frosted lens
                val orb1X = w * (0.28f + 0.18f * cos(t * 0.43f + trackSeed[0]))
                val orb1Y = h * (0.62f - 0.20f * sin(t * 0.61f + trackSeed[1]) * amp)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.78f * (0.42f + 0.58f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.24f),
                            Color.Transparent
                        ),
                        center = Offset(orb1X, orb1Y),
                        radius = h * 1.48f
                    ),
                    center = Offset(orb1X, orb1Y),
                    radius = h * 1.48f
                )

                val orb2X = w * (0.68f + 0.16f * sin(t * 0.37f + 1.4f))
                val orb2Y = h * (0.58f + 0.18f * cos(t * 0.53f + trackSeed[2]) * amp)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            wavePalette.waveSecondary.copy(alpha = 0.72f * (0.40f + 0.60f * waveEnergy)),
                            wavePalette.wavePrism.copy(alpha = 0.24f),
                            Color.Transparent
                        ),
                        center = Offset(orb2X, orb2Y),
                        radius = h * 1.42f
                    ),
                    center = Offset(orb2X, orb2Y),
                    radius = h * 1.42f
                )

                // Deep Volumetric Blurred Gerstner Tide
                val deepVolumePath = buildGerstnerLiquidPath(
                    width = w,
                    height = h,
                    baselineFraction = 0.57f,
                    amplitudePx = h * 0.26f * amp * trackSeed[2],
                    timeSec = t,
                    seedOffset = trackSeed[0],
                    speedScale = 0.85f * trackSeed[1],
                    trochoidSteepness = 0.42f,
                    nodeCount = splineNodes,
                    closeToBottom = true
                )
                drawPath(
                    path = deepVolumePath,
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.wavePrimary.copy(alpha = 0.66f),
                            0.35f to wavePalette.wavePrism.copy(alpha = 0.70f),
                            0.70f to wavePalette.waveSecondary.copy(alpha = 0.66f),
                            1.0f to wavePalette.wavePrimary.copy(alpha = 0.60f)
                        )
                    )
                )

                // Soft underwater refractive light pearls suspended inside the blurred fluid
                if (!perf.isLowRamDevice) {
                    for (p in 0 until 4) {
                        val px = w * (0.18f + 0.21f * p + 0.06f * sin(t * (0.31f + p * 0.09f) + p * 1.7f))
                        val py = h * (0.56f + 0.16f * cos(t * (0.47f + p * 0.11f) + p * 2.1f) * amp)
                        val pr = h * (0.12f + 0.04f * sin(t * 0.5f + p))
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    wavePalette.waveBrightCrest.copy(alpha = 0.36f * waveEnergy),
                                    Color.Transparent
                                ),
                                center = Offset(px, py),
                                radius = pr
                            ),
                            center = Offset(px, py),
                            radius = pr
                        )
                    }
                }

                if (!canUseRenderEffectBlur) {
                    val fallbackGlow = buildGerstnerLiquidPath(
                        width = w,
                        height = h,
                        baselineFraction = 0.62f,
                        amplitudePx = h * 0.22f * waveEnergy,
                        timeSec = t + 1.3f,
                        seedOffset = trackSeed[0] + 0.9f,
                        speedScale = -0.78f,
                        trochoidSteepness = 0.38f,
                        nodeCount = splineNodes,
                        closeToBottom = false
                    )
                    drawPath(
                        path = fallbackGlow,
                        brush = Brush.horizontalGradient(
                            listOf(
                                wavePalette.wavePrimary.copy(alpha = 0.38f),
                                wavePalette.wavePrism.copy(alpha = 0.42f),
                                wavePalette.waveSecondary.copy(alpha = 0.38f)
                            )
                        ),
                        style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Layer 5: Parallax Translucent Fluid Depth Planes + Subsurface Scattering & Fresnel Crests
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val t = simTimeSec

                // Top-surface frosted glass curved bevel reflection
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.22f),
                            0.14f to Color.White.copy(alpha = 0.05f),
                            0.40f to Color.Transparent
                        )
                    )
                )

                // Parallax Plane 1: Far Slow Swell (gives foreground/background liquid separation)
                val farFluidFill = buildGerstnerLiquidPath(
                    width = w,
                    height = h,
                    baselineFraction = 0.54f,
                    amplitudePx = h * 0.22f * waveEnergy * eqBassWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 2.1f,
                    speedScale = 0.62f * trackSeed[1],
                    trochoidSteepness = 0.35f,
                    nodeCount = splineNodes,
                    closeToBottom = true
                )
                val farFluidStroke = buildGerstnerLiquidPath(
                    width = w,
                    height = h,
                    baselineFraction = 0.54f,
                    amplitudePx = h * 0.22f * waveEnergy * eqBassWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 2.1f,
                    speedScale = 0.62f * trackSeed[1],
                    trochoidSteepness = 0.35f,
                    nodeCount = splineNodes,
                    closeToBottom = false
                )
                drawPath(
                    path = farFluidFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            wavePalette.wavePrism.copy(alpha = 0.26f * (0.45f + 0.55f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.12f),
                            Color.Transparent
                        )
                    )
                )
                drawPath(
                    path = farFluidStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.44f),
                            wavePalette.wavePrism.copy(alpha = 0.58f),
                            wavePalette.waveSecondary.copy(alpha = 0.48f)
                        )
                    ),
                    style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
                )

                // Parallax Plane 2: Hero Subsurface-Scattered Viscous Liquid Body + Fresnel Meniscus
                val heroPoints = computeGerstnerPoints(
                    width = w,
                    height = h,
                    baselineFraction = 0.65f,
                    amplitudePx = h * 0.21f * waveEnergy * eqTrebleWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 0.45f,
                    speedScale = -0.78f * trackSeed[1],
                    trochoidSteepness = 0.46f,
                    nodeCount = splineNodes
                )
                val heroStroke = splineFromPoints(heroPoints, height = h, closeToBottom = false)
                val heroFill = splineFromPoints(heroPoints, height = h, closeToBottom = true)

                // Subsurface light-scattering body fill (bright beneath the crest, fading into smoked glass)
                drawPath(
                    path = heroFill,
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.waveBrightCrest.copy(alpha = 0.36f * (0.45f + 0.55f * waveEnergy)),
                            0.35f to wavePalette.waveSecondary.copy(alpha = 0.32f * (0.45f + 0.55f * waveEnergy)),
                            0.72f to wavePalette.wavePrimary.copy(alpha = 0.18f),
                            1.0f to Color.Transparent
                        )
                    )
                )

                // Outer diffused luminous refraction halo
                drawPath(
                    path = heroStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.38f),
                            wavePalette.crystalRim.copy(alpha = 0.48f),
                            wavePalette.waveSecondary.copy(alpha = 0.46f),
                            wavePalette.wavePrism.copy(alpha = 0.42f)
                        )
                    ),
                    style = Stroke(width = 7.5.dp.toPx(), cap = StrokeCap.Round)
                )

                // High-contrast incandescent Fresnel crest catching overhead glass light
                drawPath(
                    path = heroStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.84f),
                            wavePalette.waveBrightCrest.copy(alpha = 0.96f),
                            wavePalette.waveSecondary.copy(alpha = 0.92f),
                            wavePalette.wavePrism.copy(alpha = 0.88f),
                            wavePalette.waveBrightCrest.copy(alpha = 0.86f)
                        )
                    ),
                    style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)
                )

                // Specular crest glint droplets riding gently on the local wave peaks
                val peakThreshold = h * 0.58f
                for (i in 2 until heroPoints.lastIndex - 1 step 5) {
                    val pt = heroPoints[i]
                    if (pt.y < peakThreshold) {
                        val peakBoost = ((peakThreshold - pt.y) / (h * 0.25f)).coerceIn(0f, 1f) * waveEnergy
                        if (peakBoost > 0.12f) {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.42f * peakBoost),
                                        wavePalette.waveSecondary.copy(alpha = 0.18f * peakBoost),
                                        Color.Transparent
                                    ),
                                    center = pt,
                                    radius = 12.dp.toPx()
                                ),
                                center = pt,
                                radius = 12.dp.toPx()
                            )
                        }
                    }
                }

                // Parallax Plane 3: Subtle Foreground Micro-Ripple Veil
                val foreStroke = buildGerstnerLiquidPath(
                    width = w,
                    height = h,
                    baselineFraction = 0.74f,
                    amplitudePx = h * 0.13f * waveEnergy * eqTrebleWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 3.6f,
                    speedScale = 0.54f,
                    trochoidSteepness = 0.30f,
                    nodeCount = splineNodes,
                    closeToBottom = false
                )
                drawPath(
                    path = foreStroke,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            wavePalette.crystalRim.copy(alpha = 0.46f),
                            Color.White.copy(alpha = 0.54f),
                            wavePalette.waveSecondary.copy(alpha = 0.48f),
                            Color.Transparent
                        )
                    ),
                    style = Stroke(width = 1.05.dp.toPx(), cap = StrokeCap.Round)
                )

                // Left-side subtle readability cushion so song title & artist always stay crystal sharp
                drawRect(
                    brush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.glassBase.copy(alpha = 0.38f),
                            0.55f to wavePalette.glassBase.copy(alpha = 0.15f),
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
 * Computes trochoidal Gerstner wave vertices using 4 incommensurate interfering frequencies
 * (golden-ratio & square-root ratios) so crests sharpen naturally, troughs widen organically,
 * and the liquid motion never repeats mechanically.
 */
private fun computeGerstnerPoints(
    width: Float,
    height: Float,
    baselineFraction: Float,
    amplitudePx: Float,
    timeSec: Float,
    seedOffset: Float,
    speedScale: Float,
    trochoidSteepness: Float,
    nodeCount: Int
): List<Offset> {
    val points = ArrayList<Offset>(nodeCount + 1)
    val baseY = height * baselineFraction
    val twoPi = (2.0 * PI).toFloat()
    val t = timeSec * speedScale

    for (i in 0..nodeCount) {
        val u = i.toFloat() / nodeCount.toFloat()
        // 4 non-harmonic interfering fluid modes
        val p1 = u * twoPi * 1.18f + t * 1.05f + seedOffset
        val p2 = u * twoPi * 1.91f - t * 0.73f + seedOffset * 1.41f
        val p3 = u * twoPi * 3.09f + t * 1.37f + seedOffset * 0.62f
        val slosh = u * 2.718f - t * 0.51f + seedOffset * 0.85f

        // Trochoidal horizontal bunching sharpens wave peaks & rounds troughs realistically
        val horizShift = (cos(p1) * 0.52f + cos(p2) * 0.30f) * amplitudePx * trochoidSteepness
        val x = (width * u + horizShift).coerceIn(0f, width)

        // Asymmetric wave shaping: slightly sharper upward crests, broad relaxed valleys
        val rawHeight = sin(p1) * 0.46f + sin(p2) * 0.27f + sin(p3) * 0.12f + sin(slosh) * 0.15f
        val shaped = if (rawHeight >= 0f) {
            rawHeight.pow(0.88f)
        } else {
            -((-rawHeight).pow(1.12f))
        }
        val y = (baseY - shaped * amplitudePx).coerceIn(height * 0.08f, height * 0.94f)
        points.add(Offset(x, y))
    }
    // Pin first and last points strictly to container edges so filled paths close seamlessly
    if (points.isNotEmpty()) {
        points[0] = Offset(0f, points[0].y)
        val last = points.lastIndex
        points[last] = Offset(width, points[last].y)
    }
    return points
}

private fun splineFromPoints(
    points: List<Offset>,
    height: Float,
    closeToBottom: Boolean
): Path {
    return Path().apply {
        if (points.isEmpty()) return@apply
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
            lineTo(points.last().x, height)
            close()
        }
    }
}

private fun DrawScope.buildGerstnerLiquidPath(
    width: Float,
    height: Float,
    baselineFraction: Float,
    amplitudePx: Float,
    timeSec: Float,
    seedOffset: Float,
    speedScale: Float,
    trochoidSteepness: Float,
    nodeCount: Int,
    closeToBottom: Boolean
): Path {
    val pts = computeGerstnerPoints(
        width = width,
        height = height,
        baselineFraction = baselineFraction,
        amplitudePx = amplitudePx,
        timeSec = timeSec,
        seedOffset = seedOffset,
        speedScale = speedScale,
        trochoidSteepness = trochoidSteepness,
        nodeCount = nodeCount
    )
    return splineFromPoints(pts, height = height, closeToBottom = closeToBottom)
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
