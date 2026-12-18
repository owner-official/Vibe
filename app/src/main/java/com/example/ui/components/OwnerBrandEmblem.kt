package com.example.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import kotlin.math.pow

private val RgbPrismColors = listOf(
    Color(0xFF00F5FF), // Electric Cyan
    Color(0xFF3B82F6), // Neon Sapphire
    Color(0xFFA855F7), // Cosmic Violet
    Color(0xFFFF1E8E), // Vivid Magenta
    Color(0xFFFFC933), // Solar Gold
    Color(0xFF00F5A0), // Aurora Mint
    Color(0xFF00F5FF)  // Seamless wrap
)

private val ShimmerSweepEasing = CubicBezierEasing(0.32f, 0.0f, 0.22f, 1.0f)

/**
 * Ultra-crisp circular Owner's Vibe emblem:
 * - Pure GPU-accelerated soft-feathered RGB blur waves & corona glow radiating strictly from
 *   BENEATH the circular boundary (zero muddy haze or blur bleeding onto the logo edge).
 * - Razor-sharp rotating neon RGB circular frame wrapping the artwork cleanly.
 */
@Composable
fun OwnerRgbLogoOrb(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isPlaying: Boolean = false,
    accentColor: Color = Color(0xFF00F5FF),
    showWaves: Boolean = true,
    auraModeEnabled: Boolean = com.example.ui.theme.LocalAuraModeEnabled.current,
    ringWidth: Dp = 2.0.dp
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val animateOrb = auraModeEnabled && perf.enableAmbientAnimations
    val orbTransition = if (animateOrb) rememberInfiniteTransition(label = "owner_rgb_orb") else null
    val spinState = orbTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 3200 else 5000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rgb_ring_spin"
    )
    val waveState = orbTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 2200 else 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rgb_wave_phase"
    )
    val breathState = orbTransition?.animateFloat(
        initialValue = 0.80f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isPlaying) 1100 else 2100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rgb_breath_pulse"
    )

    val spectrum = remember(accentColor, auraModeEnabled) {
        if (auraModeEnabled) {
            listOf(
                RgbPrismColors[0],
                RgbPrismColors[1],
                RgbPrismColors[2],
                accentColor,
                RgbPrismColors[3],
                RgbPrismColors[4],
                RgbPrismColors[5],
                RgbPrismColors[0]
            )
        } else {
            listOf(
                accentColor.copy(alpha = 0.78f),
                Color.White.copy(alpha = 0.48f),
                accentColor.copy(alpha = 0.78f)
            )
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .drawBehind {
                val spinDeg = spinState?.value ?: 0f
                val wavePhase = waveState?.value ?: 0.35f
                val breathPulse = breathState?.value ?: 0.90f
                val baseRadius = this.size.minDimension / 2f
                val boost = if (isPlaying) 1.0f else 0.82f

                // 1. Soft GPU-feathered RGB ambient corona glow radiating from BENEATH the circle (Aura Mode only)
                val coronaRadius = baseRadius * (1.38f + 0.08f * breathPulse)
                if (auraModeEnabled) {
                    rotate(degrees = spinDeg, pivot = center) {
                        val glowLayers = if (perf.enableAmbientAnimations) 4 else 2
                        for (layer in 0 until glowLayers) {
                            val frac = layer.toFloat() / (glowLayers - 1).coerceAtLeast(1).toFloat()
                            val r = baseRadius * (1.02f + frac * 0.24f)
                            val strokePx = baseRadius * (0.14f + frac * 0.14f)
                            val alpha = ((1f - frac).pow(1.65f) * 0.34f * breathPulse * boost).coerceIn(0f, 0.42f)
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = spectrum.map { it.copy(alpha = alpha) },
                                    center = center
                                ),
                                radius = r,
                                center = center,
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                }

                // 2. Three staggered soft-blurred RGB waves expanding smoothly out from underneath the boundary (Aura Mode only)
                if (auraModeEnabled && showWaves && perf.enableAmbientAnimations) {
                    val waveCount = 3
                    val maxSpread = baseRadius * if (isPlaying) 0.64f else 0.48f

                    for (i in 0 until waveCount) {
                        val t = (wavePhase + i.toFloat() / waveCount) % 1f
                        val waveRadius = baseRadius * 0.96f + maxSpread * t
                        val fadeIn = (t / 0.14f).coerceIn(0f, 1f)
                        val fadeOut = (1f - t).pow(2.0f)
                        val peakAlpha = (fadeIn * fadeOut * 0.56f * boost * breathPulse).coerceIn(0f, 0.65f)
                        if (peakAlpha <= 0.01f) continue

                        rotate(degrees = spinDeg + i * 120f, pivot = center) {
                            // Outer soft blurred feather
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = spectrum.map { it.copy(alpha = peakAlpha * 0.32f) },
                                    center = center
                                ),
                                radius = waveRadius,
                                center = center,
                                style = Stroke(width = (baseRadius * (0.24f + 0.08f * t)).coerceAtLeast(3.dp.toPx()))
                            )
                            // Mid soft luminous wave body
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = spectrum.map { it.copy(alpha = peakAlpha * 0.58f) },
                                    center = center
                                ),
                                radius = waveRadius,
                                center = center,
                                style = Stroke(width = (baseRadius * (0.11f + 0.04f * t)).coerceAtLeast(1.8.dp.toPx()))
                            )
                            // Bright silky crest
                            drawCircle(
                                brush = Brush.sweepGradient(
                                    colors = spectrum.map { it.copy(alpha = peakAlpha * 0.85f) },
                                    center = center
                                ),
                                radius = waveRadius,
                                center = center,
                                style = Stroke(width = 1.15.dp.toPx())
                            )
                        }
                    }
                }

                // Subtle soft radial halo accent behind the rim
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.60f to Color.Transparent,
                            0.78f to accentColor.copy(alpha = 0.22f * breathPulse * boost),
                            1.00f to Color.Transparent
                        ),
                        center = center,
                        radius = coronaRadius
                    ),
                    radius = coronaRadius,
                    center = center
                )
            }
            .drawWithContent {
                drawContent()
                val spinDeg = spinState?.value ?: 0f
                // 3. Razor-crisp rotating RGB neon circular frame right ON the outer boundary
                val strokePx = ringWidth.toPx()
                val ringRadius = (this.size.minDimension - strokePx) / 2f
                rotate(degrees = spinDeg, pivot = center) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = spectrum,
                            center = center
                        ),
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
                // Subtle glass top-edge specular arc for jewelry-grade crispness
                drawArc(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.62f),
                            Color.Transparent
                        )
                    ),
                    startAngle = -140f,
                    sweepAngle = 100f,
                    useCenter = false,
                    style = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        // Solid obsidian backing disc ensures outer RGB blur NEVER clouds the artwork edge
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(ringWidth * 0.55f)
                .clip(CircleShape)
                .background(Color(0xFF04060D)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_owner_custom_logo),
                contentDescription = "Owner's Vibe Logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.06f)
            )
        }
    }
}

/**
 * Luxury crystalline shimmering text effect:
 * Measures the real width of the text and sweeps a luminous diagonal iridescent + diamond-white
 * specular beam smoothly across every glyph with a natural breathing pause between passes.
 */
@Composable
fun ShimmeringBrandText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.headlineSmall.copy(
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.4).sp
    ),
    accentColor: Color = Color(0xFF00E5FF),
    durationMillis: Int = 2800,
    maxLines: Int = 1
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val perf = com.example.util.LocalPerformanceProfile.current
    var measuredWidthPx by remember { mutableFloatStateOf(380f) }

    val sweepFraction = if (perf.enableAmbientAnimations) {
        val transition = rememberInfiniteTransition(label = "brand_text_shimmer")
        // 0.0 -> 0.72 performs the silky shimmer glide; 0.72 -> 1.0 rests briefly for refined luxury pacing
        val rawPhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = durationMillis, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer_cycle"
        )
        if (rawPhase <= 0.74f) {
            ShimmerSweepEasing.transform((rawPhase / 0.74f).coerceIn(0f, 1f))
        } else {
            1.15f // off-edge rest phase
        }
    } else {
        0.48f
    }

    val baseInk = if (isDark) Color(0xFFDDE7FF) else Color(0xFF14182B)
    val baseTint = if (isDark) Color(0xFFF5F8FF) else Color(0xFF283052)
    val prismCyan = if (isDark) Color(0xFF4CF7FF) else Color(0xFF0284C7)
    val diamondCore = Color.White
    val prismPink = if (isDark) Color(0xFFFF72D2) else Color(0xFFDB2777)
    val prismGold = if (isDark) Color(0xFFFFE57F) else Color(0xFFD97706)

    val w = measuredWidthPx.coerceAtLeast(180f)
    val bandWidth = (w * 0.56f).coerceIn(130f, 300f)
    val startX = -bandWidth + sweepFraction * (w + bandWidth * 1.45f)
    val endX = startX + bandWidth

    val shimmerBrush = Brush.linearGradient(
        colorStops = arrayOf(
            0.00f to baseInk,
            0.16f to baseTint,
            0.34f to prismCyan,
            0.48f to diamondCore,
            0.55f to diamondCore,
            0.70f to prismPink,
            0.84f to prismGold,
            1.00f to baseInk
        ),
        start = Offset(startX, 0f),
        end = Offset(endX, 64f)
    )

    val glowAlpha = if (isDark) 0.36f else 0.12f

    Text(
        text = text,
        style = style.copy(
            brush = shimmerBrush,
            shadow = Shadow(
                color = accentColor.copy(alpha = glowAlpha),
                offset = Offset(0f, 1.5f),
                blurRadius = 12f
            )
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.onSizeChanged { sz ->
            if (sz.width > 0) measuredWidthPx = sz.width.toFloat()
        }
    )
}

/**
 * Top bar brand identity:
 * Crisp circular RGB Logo Orb (blurred RGB waves glowing purely beneath the sharp circular boundary)
 * paired with luxury shimmering "Owner's Vibe" typography.
 */
@Composable
fun OwnerBrandTitle(
    accentColor: Color,
    isPlaying: Boolean = false,
    auraModeEnabled: Boolean = com.example.ui.theme.LocalAuraModeEnabled.current,
    onToggleAuraMode: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val perf = com.example.util.LocalPerformanceProfile.current
    val livePulseState = if ((isPlaying || auraModeEnabled) && perf.enableAmbientAnimations) {
        val transition = rememberInfiniteTransition(label = "brand_sub_pulse")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1300, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_dot_pulse"
        )
    } else {
        null
    }

    Row(
        modifier = modifier.padding(start = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .then(
                    if (onToggleAuraMode != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = false, radius = 26.dp),
                            onClickLabel = if (auraModeEnabled) "Deactivate Aura Mode" else "Activate Aura Mode",
                            onClick = onToggleAuraMode
                        )
                    } else {
                        Modifier
                    }
                )
                .testTag("top_left_crown_logo"),
            contentAlignment = Alignment.Center
        ) {
            OwnerRgbLogoOrb(
                size = 42.dp,
                isPlaying = isPlaying,
                accentColor = accentColor,
                showWaves = auraModeEnabled,
                auraModeEnabled = auraModeEnabled,
                ringWidth = if (auraModeEnabled) 2.2.dp else 1.5.dp
            )
        }

        Spacer(Modifier.width(10.dp))

        Column(verticalArrangement = Arrangement.Center) {
            ShimmeringBrandText(
                text = stringResource(R.string.app_name),
                accentColor = if (auraModeEnabled) Color(0xFF38E8FF) else accentColor,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 22.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.45).sp
                )
            )

            Spacer(Modifier.height(1.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                val dotBaseColor = when {
                    auraModeEnabled -> Color(0xFF38E8FF)
                    isPlaying -> Color(0xFF00F5FF)
                    else -> accentColor.copy(alpha = 0.72f)
                }
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .drawBehind {
                            val pulse = livePulseState?.value ?: 0.92f
                            drawCircle(
                                color = dotBaseColor.copy(alpha = if (auraModeEnabled || isPlaying) pulse else 0.72f),
                                radius = size.minDimension / 2f
                            )
                        }
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = when {
                        auraModeEnabled && isPlaying -> "AURA MODE · LIVE"
                        auraModeEnabled -> "AURA MODE"
                        isPlaying -> "NOW VIBING · HI-RES"
                        else -> "HI-RES AUDIO"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.5.sp,
                        letterSpacing = 1.45.sp,
                        fontWeight = if (auraModeEnabled) FontWeight.Bold else FontWeight.SemiBold
                    ),
                    color = when {
                        auraModeEnabled && isDark -> Color(0xFF8BEFFF)
                        isDark -> Color.White.copy(alpha = 0.70f)
                        auraModeEnabled -> Color(0xFF0284C7)
                        else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
                    },
                    maxLines = 1
                )
            }
        }
    }
}
