package com.example.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.PlaybackState
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.IvoryText
import com.example.ui.theme.LocalAuraModeEnabled
import com.example.ui.theme.LocalCoverPalette
import com.example.ui.theme.MutedSilver
import com.example.ui.theme.ObsidianSpecularBorder
import com.example.ui.theme.ObsidianSurfaceContainerLow
import com.example.viewmodel.MiniPlayerUiState
import com.example.viewmodel.PlaybackProgress
import kotlinx.coroutines.flow.StateFlow

/**
 * Dual-Mode Flagship Obsidian Luxury MiniPlayer Pill:
 * - **Normal Mode (Default)**: Deep `#111318` Obsidian pill with `0.8.dp` hairline specular border
 *   and isolated `2.dp` playback progress filament.
 * - **Aura Mode (Toggled via top-left profile orb)**: Activates [GeminiWavePill] with 60 FPS
 *   real-time audio-reactive liquid-silk wave and soft blurred halo.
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
    isWavePaused: Boolean = false,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    modifier: Modifier = Modifier
) {
    val uiState = remember(
        playbackState.currentTrack,
        playbackState.isPlaying,
        playbackState.isBuffering,
        playbackState.errorMessage,
        playbackState.audioSessionId,
        audioSessionId
    ) {
        MiniPlayerUiState(
            currentTrack = playbackState.currentTrack,
            isPlaying = playbackState.isPlaying,
            isBuffering = playbackState.isBuffering,
            errorMessage = playbackState.errorMessage,
            audioSessionId = if (audioSessionId != 0) audioSessionId else playbackState.audioSessionId,
            fallbackPositionMs = playbackState.positionMs,
            fallbackBufferedMs = playbackState.bufferedPositionMs,
            fallbackDurationMs = playbackState.durationMs
        )
    }
    MiniPlayerBar(
        uiState = uiState,
        onExpand = onExpand,
        onTogglePlayPause = onTogglePlayPause,
        onSkipNext = onSkipNext,
        onSkipPrevious = onSkipPrevious,
        onClose = onClose,
        auraModeEnabled = auraModeEnabled,
        coverAdaptiveTheme = coverAdaptiveTheme,
        isWavePaused = isWavePaused,
        progressFlow = progressFlow,
        modifier = modifier
    )
}

@Composable
fun MiniPlayerBar(
    uiState: MiniPlayerUiState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onClose: () -> Unit,
    auraModeEnabled: Boolean = LocalAuraModeEnabled.current,
    coverAdaptiveTheme: Boolean = true,
    isWavePaused: Boolean = false,
    progressFlow: StateFlow<PlaybackProgress>? = null,
    modifier: Modifier = Modifier
) {
    val track = uiState.currentTrack ?: return
    val coverPalette = LocalCoverPalette.current
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val wavePalette = if (auraModeEnabled) {
        rememberMusicAdaptiveWavePalette(coverPalette = coverPalette, isDarkTheme = isDarkTheme)
    } else null

    val isActivelyPlaying = uiState.isPlaying && !uiState.isBuffering && uiState.errorMessage == null
    val perf = com.example.util.LocalPerformanceProfile.current

    val currentOnExpand by rememberUpdatedState(onExpand)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnSkipNext by rememberUpdatedState(onSkipNext)
    val currentOnSkipPrevious by rememberUpdatedState(onSkipPrevious)

    var swipeOffsetX by remember(track.id) { mutableFloatStateOf(0f) }
    var swipeOffsetY by remember(track.id) { mutableFloatStateOf(0f) }
    val animatedOffsetXState = animateFloatAsState(
        targetValue = swipeOffsetX,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "mini_drag_x"
    )
    val animatedOffsetYState = animateFloatAsState(
        targetValue = swipeOffsetY,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "mini_drag_y"
    )

    val sharedPillModifier = modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp)
        .graphicsLayer {
            translationX = animatedOffsetXState.value * 0.32f
            translationY = animatedOffsetYState.value * 0.28f
        }
        .testTag("mini_player_bar")

    val innerContent: @Composable BoxScope.() -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { swipeOffsetY = 0f },
                        onDragCancel = { swipeOffsetY = 0f },
                        onDragEnd = {
                            when {
                                swipeOffsetY < -44f -> currentOnExpand()
                                swipeOffsetY > 76f -> currentOnClose()
                            }
                            swipeOffsetY = 0f
                        },
                        onVerticalDrag = { _, dragAmount ->
                            swipeOffsetY = (swipeOffsetY + dragAmount).coerceIn(-96f, 120f)
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { swipeOffsetX = 0f },
                        onDragCancel = { swipeOffsetX = 0f },
                        onDragEnd = {
                            when {
                                swipeOffsetX < -78f -> currentOnSkipNext()
                                swipeOffsetX > 78f -> currentOnSkipPrevious()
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
                auraModeEnabled && wavePalette != null -> wavePalette.wavePrimary
                useDynamicColors -> coverPalette.accent
                else -> MaterialTheme.colorScheme.primary
            }
            val controlRim = when {
                auraModeEnabled && wavePalette != null -> wavePalette.crystalRim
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
                            top = 10.dp,
                            bottom = if (auraModeEnabled) 10.dp else 8.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val artShape = RoundedCornerShape(14.dp)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .border(
                                width = 0.8.dp,
                                color = ObsidianSpecularBorder,
                                shape = artShape
                            )
                    ) {
                        ArtworkImage(
                            url = track.artworkUrl,
                            contentDescription = track.title,
                            modifier = Modifier.fillMaxSize(),
                            shape = artShape,
                            maxDecodePx = perf.artworkThumbnailMaxPx.coerceAtMost(192)
                        )
                    }

                    Spacer(Modifier.width(12.dp))

                    val trackInfoBlock: @Composable (com.example.model.Track) -> Unit = { active ->
                        Column {
                            Text(
                                text = active.title,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.sp
                                ),
                                color = IvoryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (!perf.isLowRamDevice && uiState.isPlaying) {
                                    Modifier.basicMarquee(
                                        iterations = 1,
                                        initialDelayMillis = 1600,
                                        repeatDelayMillis = 2200
                                    )
                                } else Modifier
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (auraModeEnabled && isActivelyPlaying && wavePalette != null) {
                                    LiquidBreathingOrb(
                                        primaryColor = wavePalette.waveSecondary,
                                        haloColor = wavePalette.wavePrimary
                                    )
                                    Spacer(Modifier.width(7.dp))
                                }
                                Text(
                                    text = when {
                                        uiState.errorMessage != null -> "Tap to retry audio"
                                        uiState.isBuffering -> "Buffering stream…"
                                        else -> active.artistName
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    color = when {
                                        uiState.errorMessage != null -> Color(0xFFFF9DB0)
                                        uiState.isBuffering -> controlRim
                                        else -> MutedSilver
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (perf.isLowRamDevice) {
                        Box(modifier = Modifier.weight(1f)) {
                            trackInfoBlock(track)
                        }
                    } else {
                        AnimatedContent(
                            targetState = track,
                            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                            modifier = Modifier.weight(1f),
                            label = "mini_track_fade"
                        ) { active ->
                            trackInfoBlock(active)
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Tactile Play / Pause Button (48.dp touch target, GPU-only spring bounce)
                    val miniPlayInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val miniPlayPressed by miniPlayInteraction.collectIsPressedAsState()
                    val miniPlayScale by animateFloatAsState(
                        targetValue = if (miniPlayPressed) 0.86f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "mini_play_press"
                    )
                    IconButton(
                        onClick = onTogglePlayPause,
                        interactionSource = miniPlayInteraction,
                        modifier = Modifier
                            .size(48.dp)
                            .graphicsLayer {
                                scaleX = miniPlayScale
                                scaleY = miniPlayScale
                            }
                            .testTag("mini_play_pause_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(
                                    width = 0.8.dp,
                                    color = ObsidianSpecularBorder,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (uiState.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = controlRim
                                )
                            } else {
                                AnimatedContent(
                                    targetState = uiState.isPlaying,
                                    transitionSpec = {
                                        (fadeIn(tween(120)) + scaleIn(initialScale = 0.82f)) togetherWith
                                            (fadeOut(tween(100)) + scaleOut(targetScale = 0.82f))
                                    },
                                    label = "mini_play_morph"
                                ) { playing ->
                                    Icon(
                                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = stringResource(R.string.cd_play_pause),
                                        tint = IvoryText,
                                        modifier = Modifier.size(22.dp)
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
                            tint = IvoryText.copy(alpha = 0.90f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Song progress filament shown ONLY in Normal Mode; Aura Mode keeps the bottom wave pure
                if (!auraModeEnabled) {
                    MiniPlayerProgressFilament(
                        progressFlow = progressFlow,
                        fallbackPositionMs = uiState.fallbackPositionMs,
                        fallbackBufferedMs = uiState.fallbackBufferedMs,
                        fallbackDurationMs = uiState.fallbackDurationMs,
                        controlAccent = controlAccent,
                        controlRim = controlRim
                    )
                }
            }
        }
    }

    if (auraModeEnabled) {
        val targetAuroraMix = remember(coverPalette, isActivelyPlaying, coverAdaptiveTheme) {
            if (!isActivelyPlaying) {
                0.38f
            } else if (coverAdaptiveTheme && coverPalette.isExtracted) {
                0.76f
            } else {
                0.82f
            }
        }
        GeminiWavePill(
            amplitude = if (isActivelyPlaying) 0.45f else 0.04f,
            bassEnergy = if (isActivelyPlaying) 0.50f else 0.04f,
            isPlaying = isActivelyPlaying,
            auroraMix = targetAuroraMix,
            outerGlowAccent = if (coverAdaptiveTheme && coverPalette.isExtracted && wavePalette != null) {
                wavePalette.wavePrimary
            } else GeminiVividBlue,
            cornerRadius = 28.dp,
            useRealtimeAudioMeter = false,
            trackSeedKey = track.id,
            paused = isWavePaused,
            modifier = sharedPillModifier,
            content = innerContent
        )
    } else {
        // Normal Mode: Restrained Obsidian luxury pill with cover accent whisper & crisp visionOS-style specular rim
        val pillShape = remember { RoundedCornerShape(28.dp) }
        val isDynamic = coverAdaptiveTheme && coverPalette.isExtracted
        val containerBg = if (isDynamic) {
            lerp(ObsidianSurfaceContainerLow, coverPalette.deepBackdrop, 0.12f)
        } else {
            ObsidianSurfaceContainerLow
        }
        val accentTint = if (isDynamic) coverPalette.accent else MaterialTheme.colorScheme.primary
        val rimBrush = remember(isDynamic, accentTint) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.24f),
                    if (isDynamic) accentTint.copy(alpha = 0.20f) else ObsidianSpecularBorder,
                    Color.White.copy(alpha = 0.06f)
                )
            )
        }

        Box(
            modifier = sharedPillModifier
                .clip(pillShape)
                .background(containerBg)
                .drawWithCache {
                    val topGlossBrush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.10f),
                            0.30f to Color.White.copy(alpha = 0.025f),
                            0.80f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.18f)
                        )
                    )
                    val dynamicRadialBrush = if (isDynamic) {
                        Brush.radialGradient(
                            colors = listOf(
                                accentTint.copy(alpha = 0.18f),
                                accentTint.copy(alpha = 0.05f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.14f, size.height * 0.50f),
                            radius = size.width * 0.58f
                        )
                    } else null
                    val rightAccentWhisper = if (isDynamic) {
                        Brush.radialGradient(
                            colors = listOf(
                                coverPalette.secondary.copy(alpha = 0.11f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.90f, size.height * 0.50f),
                            radius = size.width * 0.36f
                        )
                    } else null
                    onDrawBehind {
                        drawRect(brush = topGlossBrush)
                        if (dynamicRadialBrush != null) {
                            drawRect(brush = dynamicRadialBrush)
                        }
                        if (rightAccentWhisper != null) {
                            drawRect(brush = rightAccentWhisper)
                        }
                    }
                }
                .border(
                    border = BorderStroke(
                        width = 0.85.dp,
                        brush = rimBrush
                    ),
                    shape = pillShape
                ),
            content = innerContent
        )
    }
}

@Composable
private fun LiquidBreathingOrb(
    primaryColor: Color,
    haloColor: Color
) {
    Canvas(modifier = Modifier.size(10.dp)) {
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(
            color = haloColor.copy(alpha = 0.28f),
            center = c,
            radius = size.minDimension * 0.52f
        )
        drawCircle(
            color = primaryColor,
            center = c,
            radius = 2.6.dp.toPx()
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
    // Collected as a State handle and read strictly inside Canvas draw phase -> zero recompositions!
    val liveProgressState = progressFlow?.collectAsStateWithLifecycle()

    val fillBrush = remember(controlAccent) {
        Brush.horizontalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.85f),
                controlAccent
            )
        )
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 26.dp, end = 26.dp, bottom = 3.dp)
            .height(2.dp)
    ) {
        val liveProgress = liveProgressState?.value
            ?: PlaybackProgress(fallbackPositionMs, fallbackBufferedMs, fallbackDurationMs)
        val rawProgress = if (liveProgress.durationMs > 0L) {
            (liveProgress.positionMs.toFloat() / liveProgress.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        val rawBuffered = if (liveProgress.durationMs > 0L) {
            (liveProgress.bufferedPositionMs.toFloat() / liveProgress.durationMs.toFloat()).coerceIn(rawProgress, 1f)
        } else 0f

        val h = size.height
        val radius = CornerRadius(h / 2f, h / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = 0.10f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = radius
        )
        val bufferedW = (size.width * rawBuffered).coerceIn(0f, size.width)
        if (bufferedW > 0f) {
            drawRoundRect(
                color = controlRim.copy(alpha = 0.28f),
                topLeft = Offset.Zero,
                size = Size(bufferedW, h),
                cornerRadius = radius
            )
        }
        val fillW = (size.width * rawProgress).coerceIn(0f, size.width)
        if (fillW > 0f) {
            drawRoundRect(
                brush = fillBrush,
                topLeft = Offset.Zero,
                size = Size(fillW, h),
                cornerRadius = radius
            )
            val headCenter = Offset(fillW.coerceIn(h, size.width - h), h / 2f)
            drawCircle(
                color = controlAccent.copy(alpha = 0.45f),
                radius = h * 1.9f,
                center = headCenter
            )
            drawCircle(
                color = Color.White,
                radius = h * 0.9f,
                center = headCenter
            )
        }
    }
}
