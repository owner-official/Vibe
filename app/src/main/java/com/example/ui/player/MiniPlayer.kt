package com.example.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.PlaybackState
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.LocalAuraModeEnabled
import com.example.ui.theme.LocalCoverPalette
import com.example.viewmodel.PlaybackProgress
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow

/**
 * Dual-Mode MiniPlayer Pill:
 * - **Normal Mode (Default)**: Clean floating obsidian pill using a simple crisp color palette
 *   (or dynamic cover-art tint if the user enables Dynamic Cover Theme).
 * - **Aura Mode (Toggled via top-left profile orb)**: Activates [GeminiWavePill] with a real-time
 *   audio-reactive center-rising liquid-silk wave and soft blurred upper aurora rainbow mist.
 */
@Composable
fun MiniPlayerBar(
    playbackState: PlaybackState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onClose: () -> Unit,
    audioSessionId: Int = 0,
    auraModeEnabled: Boolean = LocalAuraModeEnabled.current,
    coverAdaptiveTheme: Boolean = true,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val coverPalette = LocalCoverPalette.current
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val wavePalette = rememberMusicAdaptiveWavePalette(coverPalette = coverPalette, isDarkTheme = isDarkTheme)

    val isActivelyPlaying = playbackState.isPlaying && !playbackState.isBuffering && playbackState.errorMessage == null
    val perf = com.example.util.LocalPerformanceProfile.current

    var swipeOffsetX by remember(track.id) { mutableFloatStateOf(0f) }
    var swipeOffsetY by remember(track.id) { mutableFloatStateOf(0f) }
    val animatedOffsetX by animateFloatAsState(
        targetValue = swipeOffsetX,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "mini_drag_x"
    )
    val animatedOffsetY by animateFloatAsState(
        targetValue = swipeOffsetY,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "mini_drag_y"
    )

    val sharedPillModifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
        .then(
            if (animatedOffsetX != 0f || animatedOffsetY != 0f) {
                Modifier.graphicsLayer {
                    translationX = animatedOffsetX * 0.32f
                    translationY = animatedOffsetY * 0.28f
                }
            } else Modifier
        )
        .testTag("mini_player_bar")

    val innerContent: @Composable BoxScope.() -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(track.id) {
                    detectVerticalDragGestures(
                        onDragStart = { swipeOffsetY = 0f },
                        onDragCancel = { swipeOffsetY = 0f },
                        onDragEnd = {
                            when {
                                swipeOffsetY < -44f -> onExpand()
                                swipeOffsetY > 76f -> onClose()
                            }
                            swipeOffsetY = 0f
                        },
                        onVerticalDrag = { _, dragAmount ->
                            swipeOffsetY = (swipeOffsetY + dragAmount).coerceIn(-96f, 120f)
                        }
                    )
                }
                .pointerInput(track.id) {
                    detectHorizontalDragGestures(
                        onDragStart = { swipeOffsetX = 0f },
                        onDragCancel = { swipeOffsetX = 0f },
                        onDragEnd = {
                            when {
                                swipeOffsetX < -78f -> onSkipNext()
                                swipeOffsetX > 78f -> onSkipPrevious()
                            }
                            swipeOffsetX = 0f
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(-140f, 140f)
                        }
                    )
                }
                .clickable(onClick = onExpand)
        ) {
            val useDynamicColors = coverAdaptiveTheme && coverPalette.isExtracted
            val controlAccent = when {
                auraModeEnabled -> wavePalette.wavePrimary
                useDynamicColors -> coverPalette.accent
                else -> MaterialTheme.colorScheme.primary
            }
            val controlRim = when {
                auraModeEnabled -> wavePalette.crystalRim
                useDynamicColors -> coverPalette.secondary
                else -> Color.White.copy(alpha = 0.65f)
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 10.dp,
                            end = 6.dp,
                            top = if (auraModeEnabled) 10.dp else 10.dp,
                            bottom = if (auraModeEnabled) 10.dp else 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val artShape = RoundedCornerShape(15.dp)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .then(
                                if (!perf.isLowRamDevice) {
                                    Modifier.shadow(
                                        elevation = 10.dp,
                                        shape = artShape,
                                        ambientColor = controlAccent.copy(alpha = 0.55f),
                                        spotColor = Color.Black.copy(alpha = 0.70f)
                                    )
                                } else Modifier
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.52f),
                                        controlRim.copy(alpha = 0.48f),
                                        controlAccent.copy(alpha = 0.42f)
                                    )
                                ),
                                shape = artShape
                            )
                    ) {
                        ArtworkImage(
                            url = track.artworkUrl,
                            contentDescription = track.title,
                            modifier = Modifier.fillMaxSize(),
                            shape = artShape,
                            maxDecodePx = 192
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    AnimatedContent(
                        targetState = track,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        modifier = Modifier.weight(1f),
                        label = "mini_track_fade"
                    ) { active ->
                        Column {
                            Text(
                                text = active.title,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.15).sp,
                                    shadow = if (!perf.isLowRamDevice) {
                                        Shadow(
                                            color = Color.Black.copy(alpha = 0.45f),
                                            offset = Offset(0f, 1.5f),
                                            blurRadius = 5f
                                        )
                                    } else null
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (!perf.isLowRamDevice) {
                                    Modifier.basicMarquee(
                                        iterations = Int.MAX_VALUE,
                                        initialDelayMillis = 1600,
                                        repeatDelayMillis = 2200
                                    )
                                } else Modifier
                            )
                            Spacer(Modifier.height(2.5.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (auraModeEnabled && isActivelyPlaying) {
                                    LiquidBreathingOrb(
                                        primaryColor = wavePalette.waveSecondary,
                                        haloColor = wavePalette.wavePrimary
                                    )
                                    Spacer(Modifier.width(7.dp))
                                }
                                Text(
                                    text = when {
                                        playbackState.errorMessage != null -> "Tap to retry audio"
                                        playbackState.isBuffering -> "Buffering stream…"
                                        else -> active.artistName
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        shadow = if (!perf.isLowRamDevice) {
                                            Shadow(
                                                color = Color.Black.copy(alpha = 0.42f),
                                                offset = Offset(0f, 1.2f),
                                                blurRadius = 4f
                                            )
                                        } else null
                                    ),
                                    color = when {
                                        playbackState.errorMessage != null -> Color(0xFFFF9DB0)
                                        playbackState.isBuffering -> controlRim
                                        else -> Color.White.copy(alpha = 0.88f)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Tactile Play / Pause Button (48.dp touch target)
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_play_pause_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.24f),
                                            controlAccent.copy(alpha = 0.44f)
                                        )
                                    )
                                )
                                .border(
                                    width = 1.0.dp,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.56f),
                                            controlRim.copy(alpha = 0.36f)
                                        )
                                    ),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (playbackState.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(19.dp),
                                    strokeWidth = 2.2.dp,
                                    color = controlRim
                                )
                            } else {
                                AnimatedContent(
                                    targetState = playbackState.isPlaying,
                                    transitionSpec = {
                                        (fadeIn(tween(120)) + scaleIn(initialScale = 0.78f)) togetherWith
                                            (fadeOut(tween(100)) + scaleOut(targetScale = 0.78f))
                                    },
                                    label = "mini_play_morph"
                                ) { playing ->
                                    Icon(
                                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = stringResource(R.string.cd_play_pause),
                                        tint = Color.White,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Skip Next Button (48.dp touch target)
                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.cd_next_track),
                            tint = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                // Song progress filament shown ONLY in Normal Mode; Aura Mode keeps the bottom wave & corners 100% pure
                if (!auraModeEnabled) {
                    MiniPlayerProgressFilament(
                        progressFlow = progressFlow,
                        fallbackPositionMs = playbackState.positionMs,
                        fallbackBufferedMs = playbackState.bufferedPositionMs,
                        fallbackDurationMs = playbackState.durationMs,
                        controlAccent = controlAccent,
                        controlRim = controlRim
                    )
                }
            }
        }
    }

    if (auraModeEnabled) {
        // Rich blurred aurora rainbow mist blended smoothly with song vibe in Aura Mode;
        // GeminiWavePill tracks SonoraAudioMeter + beat fallback internally with ZERO parent recompositions!
        val targetAuroraMix = remember(coverPalette, isActivelyPlaying, coverAdaptiveTheme) {
            if (!isActivelyPlaying) {
                0.45f
            } else if (coverAdaptiveTheme && coverPalette.isExtracted) {
                0.86f
            } else {
                0.92f
            }
        }
        GeminiWavePill(
            amplitude = if (isActivelyPlaying) 0.45f else 0.04f,
            bassEnergy = if (isActivelyPlaying) 0.50f else 0.04f,
            isPlaying = isActivelyPlaying,
            auroraMix = targetAuroraMix,
            outerGlowAccent = if (coverAdaptiveTheme && coverPalette.isExtracted) wavePalette.wavePrimary else GeminiVividBlue,
            cornerRadius = 28.dp,
            useRealtimeAudioMeter = true,
            trackSeedKey = track.id,
            modifier = sharedPillModifier,
            content = innerContent
        )
    } else {
        // Normal Mode: Simple obsidian palette or clean static Dynamic cover palette when enabled
        val pillShape = RoundedCornerShape(28.dp)
        val isDynamic = coverAdaptiveTheme && coverPalette.isExtracted
        val containerBg = if (isDynamic) {
            lerp(Color(0xFF0B0F19), coverPalette.deepBackdrop, 0.56f)
        } else {
            Color(0xFF0C1018)
        }
        val accentTint = if (isDynamic) coverPalette.accent else MaterialTheme.colorScheme.primary
        val secondaryTint = if (isDynamic) coverPalette.secondary else Color(0xFF66D9FF)

        Box(
            modifier = sharedPillModifier
                .then(
                    if (!perf.isLowRamDevice) {
                        Modifier.shadow(
                            elevation = 16.dp,
                            shape = pillShape,
                            ambientColor = accentTint.copy(alpha = if (isDynamic) 0.34f else 0.18f),
                            spotColor = Color.Black.copy(alpha = 0.70f)
                        )
                    } else Modifier
                )
                .clip(pillShape)
                .background(containerBg)
                .drawBehind {
                    if (isDynamic) {
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    accentTint.copy(alpha = 0.24f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.22f, size.height * 0.50f),
                                radius = size.width * 0.58f
                            )
                        )
                        drawRect(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    secondaryTint.copy(alpha = 0.14f),
                                    Color.Transparent
                                ),
                                center = Offset(size.width * 0.85f, size.height * 0.78f),
                                radius = size.width * 0.45f
                            )
                        )
                    } else {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.06f),
                                    Color.Transparent
                                )
                            )
                        )
                    }
                }
                .border(
                    border = BorderStroke(
                        width = 1.0.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.22f),
                                accentTint.copy(alpha = if (isDynamic) 0.36f else 0.22f)
                            )
                        )
                    ),
                    shape = pillShape
                ),
            content = innerContent
        )
    }
}

/**
 * Soft glowing radial orb next to the artist name while playing in Aura Mode.
 */
@Composable
private fun LiquidBreathingOrb(
    primaryColor: Color,
    haloColor: Color
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val pulseState = if (perf.enableAmbientAnimations) {
        val inf = rememberInfiniteTransition(label = "liquid_live_orb")
        inf.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orb_pulse"
        )
    } else {
        null
    }
    Canvas(modifier = Modifier.size(10.dp)) {
        val pulse = pulseState?.value ?: 0.85f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    haloColor.copy(alpha = 0.55f * pulse),
                    Color.Transparent
                ),
                center = c,
                radius = size.minDimension * 0.58f
            ),
            center = c,
            radius = size.minDimension * 0.58f
        )
        drawCircle(
            color = primaryColor,
            center = c,
            radius = 2.6.dp.toPx() * (0.85f + 0.15f * pulse)
        )
    }
}

@Composable
private fun MiniPlayerProgressFilament(
    progressFlow: StateFlow<PlaybackProgress>?,
    fallbackPositionMs: Long,
    fallbackBufferedMs: Long,
    fallbackDurationMs: Long,
    controlAccent: Color,
    controlRim: Color
) {
    val liveProgress = if (progressFlow != null) {
        progressFlow.collectAsStateWithLifecycle().value
    } else {
        PlaybackProgress(fallbackPositionMs, fallbackBufferedMs, fallbackDurationMs)
    }
    val rawProgress = if (liveProgress.durationMs > 0L) {
        (liveProgress.positionMs.toFloat() / liveProgress.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val rawBuffered = if (liveProgress.durationMs > 0L) {
        (liveProgress.bufferedPositionMs.toFloat() / liveProgress.durationMs.toFloat()).coerceIn(rawProgress, 1f)
    } else 0f

    val perf = com.example.util.LocalPerformanceProfile.current
    val progressFrac = if (perf.isLowRamDevice) {
        rawProgress
    } else {
        animateFloatAsState(
            targetValue = rawProgress,
            animationSpec = tween(durationMillis = 260, easing = LinearEasing),
            label = "mini_progress"
        ).value
    }
    val bufferedFrac = if (perf.isLowRamDevice) {
        rawBuffered
    } else {
        animateFloatAsState(
            targetValue = rawBuffered,
            animationSpec = tween(durationMillis = 320, easing = LinearEasing),
            label = "mini_buffered"
        ).value
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 26.dp, end = 26.dp, bottom = 3.dp)
            .height(2.dp)
    ) {
        val h = size.height
        val radius = CornerRadius(h / 2f, h / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.10f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius
        )
        val bufferedW = (size.width * bufferedFrac).coerceIn(0f, size.width)
        if (bufferedW > 0f) {
            drawRoundRect(
                color = controlRim.copy(alpha = 0.30f),
                topLeft = Offset.Zero,
                size = Size(bufferedW, h),
                cornerRadius = radius
            )
        }
        val fillW = (size.width * progressFrac).coerceIn(0f, size.width)
        if (fillW > 0f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        controlAccent
                    )
                ),
                topLeft = Offset.Zero,
                size = Size(fillW, h),
                cornerRadius = radius
            )
        }
    }
}
