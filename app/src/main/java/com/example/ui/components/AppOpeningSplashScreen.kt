package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

private val SplashStarSpecs = listOf(
    Triple(0.11f, 0.14f, 2.2f),
    Triple(0.24f, 0.08f, 1.5f),
    Triple(0.84f, 0.12f, 2.5f),
    Triple(0.72f, 0.21f, 1.4f),
    Triple(0.16f, 0.34f, 1.8f),
    Triple(0.89f, 0.31f, 2.0f),
    Triple(0.08f, 0.54f, 1.6f),
    Triple(0.92f, 0.56f, 2.1f),
    Triple(0.21f, 0.72f, 1.9f),
    Triple(0.79f, 0.74f, 1.6f),
    Triple(0.13f, 0.86f, 2.2f),
    Triple(0.86f, 0.88f, 1.8f),
    Triple(0.46f, 0.16f, 1.4f),
    Triple(0.58f, 0.82f, 1.5f),
    Triple(0.35f, 0.27f, 1.3f),
    Triple(0.66f, 0.65f, 1.7f)
)

private val RoyalHaloSpectrum = listOf(
    Color(0xFF00F0FF), // Crystal Cyan
    Color(0xFF3B82F6), // Royal Sapphire
    Color(0xFF8B5CF6), // Nebula Violet
    Color(0xFFE0ECFF), // Platinum Silver Highlight
    Color(0xFF2563EB), // Deep Cobalt
    Color(0xFF00F0FF)  // Seamless wrap
)

/**
 * Flagship Cinematic Opening Screen for Owner's Vibe:
 * - Royal sapphire cosmic nebula canvas with gently twinkling stardust & volumetric light blooms
 * - Centered hero Crown + Music Note main app logo inside a glowing rotating crystal halo
 *   with expanding sonic shockwaves underneath the circular boundary
 * - Choreographed spring entrance for the shimmering "Owner's Vibe" wordmark, tagline pill,
 *   and live 5-bar sonic wave pulse before smoothly transitioning into the app.
 */
@Composable
fun AppOpeningSplashScreen(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val splashHoldMs = if (perf.isLowRamDevice) 950L else 1750L
    val progressAnimMs = if (perf.isLowRamDevice) 850 else 1600

    val logoScale = remember { Animatable(0.86f) }
    val logoAlpha = remember { Animatable(1f) }
    val titleAlpha = remember { Animatable(0f) }
    val titleOffsetY = remember { Animatable(24f) }
    val footerAlpha = remember { Animatable(0f) }
    val progressFrac = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            logoScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        launch {
            delay(if (perf.isLowRamDevice) 120L else 240L)
            launch { titleAlpha.animateTo(1f, tween(if (perf.isLowRamDevice) 320 else 480, easing = FastOutSlowInEasing)) }
            launch {
                titleOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(if (perf.isLowRamDevice) 340 else 520, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
                )
            }
        }
        launch {
            delay(if (perf.isLowRamDevice) 240L else 440L)
            footerAlpha.animateTo(1f, tween(if (perf.isLowRamDevice) 280 else 420, easing = FastOutSlowInEasing))
        }
        launch {
            progressFrac.animateTo(1f, tween(progressAnimMs, easing = FastOutSlowInEasing))
        }
        delay(splashHoldMs)
        onFinished()
    }

    val infinite = if (perf.enableAmbientAnimations) {
        rememberInfiniteTransition(label = "opening_splash_anim")
    } else null
    val haloRotationState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_halo_spin"
    )
    val wavePhaseState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_wave_phase"
    )
    val twinklePhaseState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_twinkle"
    )
    val barPhaseState = infinite?.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "splash_eq_bars"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF040B24),
                        0.42f to Color(0xFF071642),
                        0.72f to Color(0xFF061133),
                        1.0f to Color(0xFF020512)
                    )
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinished
            )
            .testTag("app_opening_splash_screen")
    ) {
        // Layer 1: Cosmic Volumetric Blooms + Twinkling Royal Starfield
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF1D4ED8).copy(alpha = 0.36f),
                        Color(0xFF0C225E).copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.42f),
                    radius = size.minDimension * 0.78f
                ),
                radius = size.minDimension * 0.78f,
                center = Offset(size.width * 0.5f, size.height * 0.42f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF7C3AED).copy(alpha = 0.22f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.82f, size.height * 0.26f),
                    radius = size.minDimension * 0.55f
                ),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width * 0.82f, size.height * 0.26f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF00E5FF).copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.18f, size.height * 0.64f),
                    radius = size.minDimension * 0.52f
                ),
                radius = size.minDimension * 0.52f,
                center = Offset(size.width * 0.18f, size.height * 0.64f)
            )

            val twinklePhase = twinklePhaseState?.value ?: 0.7f
            SplashStarSpecs.forEachIndexed { idx, (fx, fy, radiusDp) ->
                val pulse = 0.35f + 0.65f * ((sin(twinklePhase + idx * 1.15f) + 1f) / 2f)
                val px = size.width * fx
                val py = size.height * fy
                val r = radiusDp.dp.toPx() * (0.85f + 0.3f * pulse)
                drawCircle(
                    color = Color(0xFFDCEBFF).copy(alpha = 0.75f * pulse),
                    radius = r,
                    center = Offset(px, py)
                )
                drawCircle(
                    color = Color(0xFF60A5FA).copy(alpha = 0.26f * pulse),
                    radius = r * 2.8f,
                    center = Offset(px, py)
                )
            }
        }

        // Layer 2: Centered Hero Emblem + Shimmering Wordmark
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.weight(1.1f))

            // Hero Main Logo Orb with Crystal Halo & Outward Sonic Waves
            Box(
                modifier = Modifier
                    .size(168.dp)
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                        alpha = logoAlpha.value
                    }
                    .drawBehind {
                        val baseR = size.minDimension / 2f

                        // Volumetric sapphire-cyan glow behind logo
                        drawCircle(
                            brush = Brush.radialGradient(
                                colorStops = arrayOf(
                                    0.0f to Color(0xFF38BDF8).copy(alpha = 0.44f),
                                    0.58f to Color(0xFF2563EB).copy(alpha = 0.24f),
                                    1.0f to Color.Transparent
                                ),
                                center = center,
                                radius = baseR * 1.65f
                            ),
                            radius = baseR * 1.65f,
                            center = center
                        )

                        // Three staggered soft sonic pulse rings radiating out from beneath the logo rim
                        val haloRotation = haloRotationState?.value ?: 24f
                        val wavePhase = wavePhaseState?.value ?: 0.25f
                        for (i in 0 until (if (perf.isLowRamDevice) 2 else 3)) {
                            val t = (wavePhase + i / 3f) % 1f
                            val waveR = baseR * 0.98f + baseR * 0.68f * t
                            val fadeIn = (t / 0.14f).coerceIn(0f, 1f)
                            val fadeOut = (1f - t).pow(2.1f)
                            val alpha = (fadeIn * fadeOut * 0.62f).coerceIn(0f, 0.7f)
                            if (alpha <= 0.01f) continue
                            rotate(degrees = haloRotation + i * 110f, pivot = center) {
                                drawCircle(
                                    brush = Brush.sweepGradient(
                                        colors = RoyalHaloSpectrum.map { it.copy(alpha = alpha * 0.42f) },
                                        center = center
                                    ),
                                    radius = waveR,
                                    center = center,
                                    style = Stroke(width = (10.dp.toPx() * (1f - 0.4f * t)))
                                )
                                drawCircle(
                                    brush = Brush.sweepGradient(
                                        colors = RoyalHaloSpectrum.map { it.copy(alpha = alpha) },
                                        center = center
                                    ),
                                    radius = waveR,
                                    center = center,
                                    style = Stroke(width = 1.6.dp.toPx())
                                )
                            }
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        val ringStroke = 3.2.dp.toPx()
                        val ringRadius = (size.minDimension - ringStroke) / 2f
                        val haloRotation = haloRotationState?.value ?: 24f
                        rotate(degrees = haloRotation, pivot = center) {
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = RoyalHaloSpectrum,
                                    center = center
                                ),
                                radius = ringRadius,
                                center = center,
                                style = Stroke(width = ringStroke, cap = StrokeCap.Round)
                            )
                        }
                        // Crisp silver-glass specular highlight along upper arc
                        drawArc(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.78f), Color.Transparent)
                            ),
                            startAngle = -145f,
                            sweepAngle = 110f,
                            useCenter = false,
                            style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round)
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(3.dp)
                        .then(
                            if (!perf.isLowRamDevice) {
                                Modifier.shadow(
                                    elevation = 28.dp,
                                    shape = CircleShape,
                                    ambientColor = Color(0xFF38BDF8),
                                    spotColor = Color.Black
                                )
                            } else Modifier
                        )
                        .clip(CircleShape)
                        .background(Color(0xFF04060D)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_owner_custom_logo),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .scale(1.06f)
                    )
                }
            }

            Spacer(Modifier.height(34.dp))

            // Choreographed Shimmering Title + Luminous Accent Hairline + Tagline Pill
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = titleAlpha.value
                    translationY = titleOffsetY.value
                }
            ) {
                ShimmeringBrandText(
                    text = stringResource(R.string.app_name),
                    accentColor = Color(0xFF38BDF8),
                    durationMillis = 2200,
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.6).sp
                    )
                )

                Spacer(Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color(0xFF38BDF8),
                                    Color(0xFFE0ECFF),
                                    Color(0xFF8B5CF6),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Spacer(Modifier.height(14.dp))

                Surface(
                    shape = CircleShape,
                    color = Color(0xFF0E2460).copy(alpha = 0.56f),
                    border = BorderStroke(
                        0.8.dp,
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF38BDF8).copy(alpha = 0.55f),
                                Color(0xFFA78BFA).copy(alpha = 0.45f)
                            )
                        )
                    )
                ) {
                    Text(
                        text = stringResource(R.string.splash_tagline),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.8.sp
                        ),
                        color = Color(0xFFE2EEFF),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                    )
                }
            }

            Spacer(Modifier.weight(1.25f))

            // Footer: Live 5-bar Sonic Wave + Silky Progress Beam
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 28.dp)
                    .alpha(footerAlpha.value)
            ) {
                Canvas(
                    modifier = Modifier
                        .width(56.dp)
                        .height(22.dp)
                ) {
                    val barCount = 5
                    val gap = 6.dp.toPx()
                    val barW = (size.width - gap * (barCount - 1)) / barCount
                    val colors = listOf(
                        Color(0xFF00F0FF),
                        Color(0xFF38BDF8),
                        Color(0xFFE0ECFF),
                        Color(0xFF818CF8),
                        Color(0xFFA855F7)
                    )
                    val barPhase = barPhaseState?.value ?: 1.1f
                    for (i in 0 until barCount) {
                        val hFrac = 0.28f + 0.72f * ((sin(barPhase + i * 0.9f) + 1f) / 2f)
                        val barH = (size.height * hFrac).coerceAtLeast(4.dp.toPx())
                        val x = i * (barW + gap)
                        val y = (size.height - barH) / 2f
                        drawRoundRect(
                            color = colors[i],
                            topLeft = Offset(x, y),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .width(154.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFrac.value.coerceIn(0.04f, 1f))
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xFF00F0FF),
                                        Color(0xFF60A5FA),
                                        Color(0xFFC084FC)
                                    )
                                )
                            )
                    )
                }
            }
        }
    }
}
