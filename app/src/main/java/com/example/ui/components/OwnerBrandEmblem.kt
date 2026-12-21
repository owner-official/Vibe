package com.example.ui.components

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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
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
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.MutedSilver
import com.example.ui.theme.ObsidianBg

private val LuxurySapphireRingColors = listOf(
    Color(0xFF66D9FF), // Ice Cyan
    Color(0xFF2979FF), // Gemini Sapphire
    Color(0xFFE2E8F0), // Platinum Silver
    Color(0xFF3B82F6), // Cobalt Blue
    Color(0xFF66D9FF)  // Seamless wrap
)

/**
 * Restrained circular Owner's Vibe emblem:
 * - Pre-allocated sweep Brush rotated smoothly without per-frame Brush or color-list allocations
 * - Subtle sapphire halo & single clean pulse ring in Aura Mode; hairline metallic bezel in Normal Mode
 */
@Composable
fun OwnerRgbLogoOrb(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isPlaying: Boolean = false,
    accentColor: Color = ElectricCyan,
    showWaves: Boolean = true,
    auraModeEnabled: Boolean = com.example.ui.theme.LocalAuraModeEnabled.current,
    ringWidth: Dp = 1.8.dp
) {
    val spectrum = remember(accentColor, auraModeEnabled) {
        if (auraModeEnabled) {
            LuxurySapphireRingColors
        } else {
            listOf(
                Color.White.copy(alpha = 0.45f),
                accentColor.copy(alpha = 0.55f),
                Color.White.copy(alpha = 0.45f)
            )
        }
    }

    // Remembered SweepGradient Brush — zero per-frame allocations or 60 FPS TopBar repaints
    val ringSweepBrush = remember(spectrum) { Brush.sweepGradient(colors = spectrum) }
    val topSpecularBrush = remember {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.42f), Color.Transparent)
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .drawBehind {
                val baseRadius = this.size.minDimension / 2f
                val boost = if (isPlaying) 1.0f else 0.72f

                drawCircle(
                    color = (if (auraModeEnabled) ElectricCyan else accentColor).copy(alpha = 0.14f * boost),
                    radius = baseRadius * 1.18f,
                    center = center
                )

                if (auraModeEnabled && showWaves) {
                    drawArc(
                        color = Color(0xFF38E8FF).copy(alpha = 0.42f * boost),
                        startAngle = 190f,
                        sweepAngle = 160f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(center.x - baseRadius * 1.26f, center.y - baseRadius * 1.26f),
                        size = androidx.compose.ui.geometry.Size(baseRadius * 2.52f, baseRadius * 2.52f),
                        style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = Color(0xFF0EA5E9).copy(alpha = 0.24f * boost),
                        startAngle = 15f,
                        sweepAngle = 150f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(center.x - baseRadius * 1.38f, center.y - baseRadius * 1.38f),
                        size = androidx.compose.ui.geometry.Size(baseRadius * 2.76f, baseRadius * 2.76f),
                        style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
            .drawWithContent {
                drawContent()
                val strokePx = ringWidth.toPx()
                val ringRadius = (this.size.minDimension - strokePx) / 2f
                drawCircle(
                    brush = ringSweepBrush,
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                drawArc(
                    brush = topSpecularBrush,
                    startAngle = -140f,
                    sweepAngle = 100f,
                    useCenter = false,
                    style = Stroke(width = 0.8.dp.toPx(), cap = StrokeCap.Round)
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(ringWidth * 0.55f)
                .clip(CircleShape)
                .background(ObsidianBg),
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
 * Crisp luxury brand wordmark rendered cleanly without 60 FPS per-frame Brush recompositions.
 */
@Composable
fun ShimmeringBrandText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.headlineSmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp
    ),
    accentColor: Color = ElectricCyan,
    durationMillis: Int = 2800,
    maxLines: Int = 1
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val inkBrush = remember(isDark, accentColor) {
        if (isDark) {
            Brush.horizontalGradient(
                colors = listOf(
                    IvoryText,
                    Color.White,
                    Color(0xFFD5DCE8)
                )
            )
        } else {
            Brush.horizontalGradient(
                colors = listOf(
                    Color(0xFF101218),
                    Color(0xFF283042)
                )
            )
        }
    }

    Text(
        text = text,
        style = style.copy(brush = inkBrush),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/**
 * Top bar brand identity:
 * Crisp circular Owner's Vibe Orb (toggles Aura Mode) + restrained luxury wordmark.
 */
@Composable
fun OwnerBrandTitle(
    accentColor: Color? = null,
    isPlaying: Boolean = false,
    auraModeEnabled: Boolean = com.example.ui.theme.LocalAuraModeEnabled.current,
    onToggleAuraMode: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val resolvedAccent = accentColor ?: com.example.ui.theme.LocalCoverPalette.current.accent
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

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
                    } else Modifier
                )
                .testTag("top_left_crown_logo"),
            contentAlignment = Alignment.Center
        ) {
            OwnerRgbLogoOrb(
                size = 42.dp,
                isPlaying = isPlaying,
                accentColor = resolvedAccent,
                showWaves = auraModeEnabled,
                auraModeEnabled = auraModeEnabled,
                ringWidth = if (auraModeEnabled) 2.dp else 1.2.dp
            )
        }

        Spacer(Modifier.width(10.dp))

        Column(verticalArrangement = Arrangement.Center) {
            ShimmeringBrandText(
                text = stringResource(R.string.app_name),
                accentColor = if (auraModeEnabled) ElectricCyan else resolvedAccent,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.sp
                )
            )

            Spacer(Modifier.height(1.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                val dotBaseColor = when {
                    auraModeEnabled -> ElectricCyan
                    isPlaying -> MaterialTheme.colorScheme.primary
                    else -> MutedSilver
                }
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .drawBehind {
                            drawCircle(
                                color = dotBaseColor.copy(alpha = if (auraModeEnabled || isPlaying) 0.96f else 0.72f),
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
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = when {
                        auraModeEnabled && isDark -> ElectricCyan
                        isDark -> MutedSilver
                        auraModeEnabled -> Color(0xFF0284C7)
                        else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.65f)
                    },
                    maxLines = 1
                )
            }
        }
    }
}
