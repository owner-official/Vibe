package com.example.ui.player

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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

internal val DefaultSapphireDeep = Color(0xFF07080B)
internal val DefaultCobaltMid = Color(0xFF0F2654)
internal val DefaultElectricBlue = Color(0xFF2979FF)
internal val DefaultFrostCyan = Color(0xFF66D9FF)
internal val DefaultPrismViolet = Color(0xFF6E7BFF)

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
 * Computes a restrained Obsidian-calibrated wave palette derived from [coverPalette].
 * Since [coverPalette] already animates smoothly inside `rememberAnimatedCoverPalette`, this
 * function performs zero extra `animateColorAsState` allocations across the UI tree.
 */
@Composable
fun rememberMusicAdaptiveWavePalette(
    coverPalette: DynamicCoverPalette,
    isDarkTheme: Boolean = true
): MusicAdaptiveWavePalette {
    return remember(coverPalette, isDarkTheme) {
        if (coverPalette.isExtracted) {
            val accentHsl = FloatArray(3)
            ColorUtils.colorToHSL(coverPalette.accent.toArgb(), accentHsl)

            val secondaryHsl = FloatArray(3)
            ColorUtils.colorToHSL(coverPalette.secondary.toArgb(), secondaryHsl)

            val vividPrimary = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        accentHsl[0],
                        accentHsl[1].coerceIn(0.62f, 0.92f),
                        accentHsl[2].coerceIn(0.56f, 0.72f)
                    )
                )
            )
            val vividSecondary = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        secondaryHsl[0],
                        secondaryHsl[1].coerceIn(0.58f, 0.88f),
                        secondaryHsl[2].coerceIn(0.58f, 0.74f)
                    )
                )
            )
            val derivedPrism = Color(
                ColorUtils.HSLToColor(
                    floatArrayOf(
                        (accentHsl[0] + 64f) % 360f,
                        0.78f,
                        0.68f
                    )
                )
            )
            val brightCrest = lerp(Color.White, vividPrimary, 0.24f)

            val baseTarget = if (isDarkTheme) {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.06f), DefaultSapphireDeep, 0.35f)
            } else {
                lerp(darkenColor(coverPalette.deepBackdrop, targetLightness = 0.08f), DefaultSapphireDeep, 0.28f)
            }
            val midTarget = lerp(darkenColor(coverPalette.midGlow, targetLightness = 0.14f), vividPrimary, 0.22f)
            val rimTarget = lerp(Color.White, vividPrimary, 0.26f)
            val shadowTarget = lerp(vividPrimary, vividSecondary, 0.34f)

            MusicAdaptiveWavePalette(
                glassBase = baseTarget,
                glassMidGlow = midTarget,
                wavePrimary = vividPrimary,
                waveSecondary = vividSecondary,
                wavePrism = derivedPrism,
                waveBrightCrest = brightCrest,
                crystalRim = rimTarget,
                outerShadowGlow = shadowTarget
            )
        } else {
            MusicAdaptiveWavePalette(
                glassBase = DefaultSapphireDeep,
                glassMidGlow = DefaultCobaltMid,
                wavePrimary = DefaultElectricBlue,
                waveSecondary = DefaultFrostCyan,
                wavePrism = DefaultPrismViolet,
                waveBrightCrest = Color(0xFFEAF7FF),
                crystalRim = Color(0xFFD9F3FF),
                outerShadowGlow = DefaultElectricBlue
            )
        }
    }
}

private fun darkenColor(color: Color, targetLightness: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.28f, 0.64f)
    hsl[2] = targetLightness.coerceIn(0.04f, 0.20f)
    return Color(ColorUtils.HSLToColor(hsl))
}

/**
 * Seamless Liquid Frosted Glass & Gerstner Trochoidal Fluid Simulation.
 * Pre-allocates reusable Path and point buffers and gates frame ticks to Lifecycle.State.RESUMED.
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val canUseRenderEffectBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !perf.isLowRamDevice

    var blurredArtBitmap by remember(artworkUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(artworkUrl, perf.isLowRamDevice) {
        if (perf.isLowRamDevice || artworkUrl.isNullOrBlank()) {
            blurredArtBitmap = null
            return@LaunchedEffect
        }
        blurredArtBitmap = withContext(Dispatchers.Default) {
            runCatching {
                val coilModel = ArtworkUrlHelper.toCoilModel(artworkUrl) ?: artworkUrl
                val req = ImageRequest.Builder(context)
                    .data(coilModel)
                    .size(72, 72)
                    .precision(coil.size.Precision.INEXACT)
                    .allowHardware(false)
                    .build()
                val res = context.imageLoader.execute(req)
                val bmp = ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                if (bmp != null) fastStackBlur(bmp, radius = 16)?.asImageBitmap() else null
            }.getOrNull()
        }
    }

    val waveEnergyState = animateFloatAsState(
        targetValue = if (isActivelyPlaying) 1f else 0.16f,
        animationSpec = tween(durationMillis = if (perf.enableAmbientAnimations) 700 else 180, easing = FastOutSlowInEasing),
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

    val speedFactor = playbackSpeed.coerceIn(0.80f, 1.35f)
    val simTimeSecState = remember(trackId) { mutableFloatStateOf(trackSeed[0]) }
    LaunchedEffect(showLiquidWave, isActivelyPlaying, speedFactor, perf.enableAmbientAnimations, lifecycleOwner) {
        if (!showLiquidWave || !perf.enableAmbientAnimations) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastFrameNanos = 0L
            while (isActive && (isActivelyPlaying || waveEnergyState.value > 0.18f)) {
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos != 0L) {
                        val dtSec = ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.045f)
                        val activeRate = if (isActivelyPlaying) 0.92f * speedFactor else 0.20f
                        simTimeSecState.floatValue += dtSec * activeRate
                    }
                    lastFrameNanos = frameNanos
                }
            }
        }
    }

    val splineNodes = if (perf.isLowRamDevice) 20 else 30
    // Pre-allocated scratch buffers so Canvas passes do zero per-frame allocations
    val deepVolumePath = remember { Path() }
    val fallbackGlowPath = remember { Path() }
    val farFluidFillPath = remember { Path() }
    val farFluidStrokePath = remember { Path() }
    val heroFillPath = remember { Path() }
    val heroStrokePath = remember { Path() }
    val foreStrokePath = remember { Path() }
    val scratchPoints = remember(splineNodes) { ArrayList<Offset>(splineNodes + 1) }

    Box(modifier = modifier) {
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
                val waveEnergy = waveEnergyState.value
                val amp = waveEnergy * eqBassWeight
                val t = simTimeSecState.floatValue

                val orb1X = w * (0.28f + 0.18f * cos(t * 0.43f + trackSeed[0]))
                val orb1Y = h * (0.62f - 0.20f * sin(t * 0.61f + trackSeed[1]) * amp)
                drawCircle(
                    color = wavePalette.wavePrimary.copy(alpha = 0.42f * (0.42f + 0.58f * waveEnergy)),
                    center = Offset(orb1X, orb1Y),
                    radius = h * 1.12f
                )

                val orb2X = w * (0.68f + 0.16f * sin(t * 0.37f + 1.4f))
                val orb2Y = h * (0.58f + 0.18f * cos(t * 0.53f + trackSeed[2]) * amp)
                drawCircle(
                    color = wavePalette.waveSecondary.copy(alpha = 0.38f * (0.40f + 0.60f * waveEnergy)),
                    center = Offset(orb2X, orb2Y),
                    radius = h * 1.05f
                )

                computeGerstnerPointsInto(
                    out = scratchPoints,
                    width = w,
                    height = h,
                    baselineFraction = 0.57f,
                    amplitudePx = h * 0.26f * amp * trackSeed[2],
                    timeSec = t,
                    seedOffset = trackSeed[0],
                    speedScale = 0.85f * trackSeed[1],
                    trochoidSteepness = 0.42f,
                    nodeCount = splineNodes
                )
                fillSplinePath(deepVolumePath, scratchPoints, height = h, closeToBottom = true)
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

                if (!canUseRenderEffectBlur) {
                    computeGerstnerPointsInto(
                        out = scratchPoints,
                        width = w,
                        height = h,
                        baselineFraction = 0.62f,
                        amplitudePx = h * 0.22f * waveEnergy,
                        timeSec = t + 1.3f,
                        seedOffset = trackSeed[0] + 0.9f,
                        speedScale = -0.78f,
                        trochoidSteepness = 0.38f,
                        nodeCount = splineNodes
                    )
                    fillSplinePath(fallbackGlowPath, scratchPoints, height = h, closeToBottom = false)
                    drawPath(
                        path = fallbackGlowPath,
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

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val waveEnergy = waveEnergyState.value
                val t = simTimeSecState.floatValue

                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.20f),
                            0.14f to Color.White.copy(alpha = 0.04f),
                            0.40f to Color.Transparent
                        )
                    )
                )

                computeGerstnerPointsInto(
                    out = scratchPoints,
                    width = w,
                    height = h,
                    baselineFraction = 0.54f,
                    amplitudePx = h * 0.22f * waveEnergy * eqBassWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 2.1f,
                    speedScale = 0.62f * trackSeed[1],
                    trochoidSteepness = 0.35f,
                    nodeCount = splineNodes
                )
                fillSplinePath(farFluidFillPath, scratchPoints, height = h, closeToBottom = true)
                fillSplinePath(farFluidStrokePath, scratchPoints, height = h, closeToBottom = false)
                drawPath(
                    path = farFluidFillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            wavePalette.wavePrism.copy(alpha = 0.26f * (0.45f + 0.55f * waveEnergy)),
                            wavePalette.wavePrimary.copy(alpha = 0.12f),
                            Color.Transparent
                        )
                    )
                )
                drawPath(
                    path = farFluidStrokePath,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            wavePalette.wavePrimary.copy(alpha = 0.44f),
                            wavePalette.wavePrism.copy(alpha = 0.58f),
                            wavePalette.waveSecondary.copy(alpha = 0.48f)
                        )
                    ),
                    style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
                )

                computeGerstnerPointsInto(
                    out = scratchPoints,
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
                fillSplinePath(heroStrokePath, scratchPoints, height = h, closeToBottom = false)
                fillSplinePath(heroFillPath, scratchPoints, height = h, closeToBottom = true)

                drawPath(
                    path = heroFillPath,
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to wavePalette.waveBrightCrest.copy(alpha = 0.36f * (0.45f + 0.55f * waveEnergy)),
                            0.35f to wavePalette.waveSecondary.copy(alpha = 0.32f * (0.45f + 0.55f * waveEnergy)),
                            0.72f to wavePalette.wavePrimary.copy(alpha = 0.18f),
                            1.0f to Color.Transparent
                        )
                    )
                )
                drawPath(
                    path = heroStrokePath,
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

                computeGerstnerPointsInto(
                    out = scratchPoints,
                    width = w,
                    height = h,
                    baselineFraction = 0.74f,
                    amplitudePx = h * 0.13f * waveEnergy * eqTrebleWeight,
                    timeSec = t,
                    seedOffset = trackSeed[0] + 3.6f,
                    speedScale = 0.54f,
                    trochoidSteepness = 0.30f,
                    nodeCount = splineNodes
                )
                fillSplinePath(foreStrokePath, scratchPoints, height = h, closeToBottom = false)
                drawPath(
                    path = foreStrokePath,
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
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.16f),
                            0.30f to Color.White.copy(alpha = 0.03f),
                            1.0f to Color.Transparent
                        )
                    )
                )
            }
        }
    }
}

private fun computeGerstnerPointsInto(
    out: MutableList<Offset>,
    width: Float,
    height: Float,
    baselineFraction: Float,
    amplitudePx: Float,
    timeSec: Float,
    seedOffset: Float,
    speedScale: Float,
    trochoidSteepness: Float,
    nodeCount: Int
) {
    out.clear()
    val baseY = height * baselineFraction
    val twoPi = (2.0 * PI).toFloat()
    val t = timeSec * speedScale

    for (i in 0..nodeCount) {
        val u = i.toFloat() / nodeCount.toFloat()
        val p1 = u * twoPi * 1.18f + t * 1.05f + seedOffset
        val p2 = u * twoPi * 1.91f - t * 0.73f + seedOffset * 1.41f
        val p3 = u * twoPi * 3.09f + t * 1.37f + seedOffset * 0.62f
        val slosh = u * 2.718f - t * 0.51f + seedOffset * 0.85f

        val horizShift = (cos(p1) * 0.52f + cos(p2) * 0.30f) * amplitudePx * trochoidSteepness
        val x = (width * u + horizShift).coerceIn(0f, width)

        val rawHeight = sin(p1) * 0.46f + sin(p2) * 0.27f + sin(p3) * 0.12f + sin(slosh) * 0.15f
        val shaped = if (rawHeight >= 0f) {
            rawHeight.pow(0.88f)
        } else {
            -((-rawHeight).pow(1.12f))
        }
        val y = (baseY - shaped * amplitudePx).coerceIn(height * 0.08f, height * 0.94f)
        out.add(Offset(x, y))
    }
    if (out.isNotEmpty()) {
        out[0] = Offset(0f, out[0].y)
        val last = out.lastIndex
        out[last] = Offset(width, out[last].y)
    }
}

private fun fillSplinePath(
    path: Path,
    points: List<Offset>,
    height: Float,
    closeToBottom: Boolean
) {
    path.reset()
    if (points.isEmpty()) return
    if (closeToBottom) {
        path.moveTo(0f, height)
        path.lineTo(points.first().x, points.first().y)
    } else {
        path.moveTo(points.first().x, points.first().y)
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
        path.cubicTo(c1x, c1y, c2x, c2y, p2.x, p2.y)
    }

    if (closeToBottom) {
        path.lineTo(points.last().x, height)
        path.close()
    }
}

internal fun fastStackBlur(source: Bitmap, radius: Int): Bitmap? {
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
