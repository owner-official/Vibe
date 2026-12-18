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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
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
import com.example.ui.theme.LocalCoverPalette

/**
 * Gemini Live Liquid-Silk MiniPlayer:
 * - Obsidian `#060911` floating pill (`28.dp` corners) with soft outer ambient halo bleeding gently onto the screen
 * - Native Android 13+ AGSL `RuntimeShader` (and `BlurMaskFilter` Canvas fallback on API < 33)
 * - 3 wide, noise-warped creamy Gaussian domes surging strictly from the bottom rim & curved corners
 * - Adapts seamlessly between Listening Blue (`#66D9FF` → `#2979FF`) and traveling Aurora shimmer based on song palette
 * - Foreground artwork, text, 48.dp playback controls, and progress filament stay razor-sharp with zero blur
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
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val coverPalette = LocalCoverPalette.current
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val wavePalette = rememberMusicAdaptiveWavePalette(coverPalette = coverPalette, isDarkTheme = isDarkTheme)

    val isActivelyPlaying = playbackState.isPlaying && !playbackState.isBuffering && playbackState.errorMessage == null
    val amplitude = rememberAudioAmplitude(
        isPlaying = isActivelyPlaying,
        audioSessionId = audioSessionId,
        eqBands = playbackState.eqBands,
        trackSeedKey = track.id
    )

    // Keep signature Gemini Listening Blue dominant, while letting vibrant non-blue cover art
    // bloom smoothly into the traveling multicolor Aurora spectrum on peaks
    val targetAuroraMix = remember(coverPalette, isActivelyPlaying) {
        if (!isActivelyPlaying) {
            0.08f
        } else if (coverPalette.isExtracted) {
            val hsl = FloatArray(3)
            androidx.core.graphics.ColorUtils.colorToHSL(
                android.graphics.Color.rgb(
                    (coverPalette.accent.red * 255f).toInt(),
                    (coverPalette.accent.green * 255f).toInt(),
                    (coverPalette.accent.blue * 255f).toInt()
                ),
                hsl
            )
            val hue = hsl[0]
            val isBlueRange = hue in 185f..255f
            if (isBlueRange) 0.16f else (0.42f + hsl[1] * 0.28f).coerceIn(0.35f, 0.72f)
        } else {
            0.14f
        }
    }

    val rawProgress = if (playbackState.durationMs > 0L) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val rawBuffered = if (playbackState.durationMs > 0L) {
        (playbackState.bufferedPositionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(rawProgress, 1f)
    } else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = tween(durationMillis = 260, easing = LinearEasing),
        label = "mini_progress"
    )
    val animatedBuffered by animateFloatAsState(
        targetValue = rawBuffered,
        animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        label = "mini_buffered"
    )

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

    GeminiWavePill(
        amplitude = amplitude,
        isPlaying = isActivelyPlaying,
        auroraMix = targetAuroraMix,
        outerGlowAccent = if (coverPalette.isExtracted) wavePalette.wavePrimary else GeminiVividBlue,
        cornerRadius = 28.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .graphicsLayer {
                translationX = animatedOffsetX * 0.32f
                translationY = animatedOffsetY * 0.28f
            }
            .testTag("mini_player_bar")
    ) {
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
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Crystalline Rounded-Square Album Art with Music-Adapted Glass Bevel
                    val artShape = RoundedCornerShape(15.dp)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .shadow(
                                elevation = 12.dp,
                                shape = artShape,
                                ambientColor = wavePalette.outerShadowGlow.copy(alpha = 0.72f),
                                spotColor = Color.Black.copy(alpha = 0.70f)
                            )
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.58f),
                                        wavePalette.crystalRim.copy(alpha = 0.52f),
                                        wavePalette.waveSecondary.copy(alpha = 0.45f)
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

                    // Two-Line Track Metadata + Subtle Theme-Synced Breathing Audio Orb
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
                                    shadow = Shadow(
                                        color = Color.Black.copy(alpha = 0.45f),
                                        offset = Offset(0f, 1.5f),
                                        blurRadius = 5f
                                    )
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    initialDelayMillis = 1600,
                                    repeatDelayMillis = 2200
                                )
                            )
                            Spacer(Modifier.height(2.5.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isActivelyPlaying) {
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
                                        shadow = Shadow(
                                            color = Color.Black.copy(alpha = 0.42f),
                                            offset = Offset(0f, 1.2f),
                                            blurRadius = 4f
                                        )
                                    ),
                                    color = when {
                                        playbackState.errorMessage != null -> Color(0xFFFF9DB0)
                                        playbackState.isBuffering -> wavePalette.crystalRim
                                        else -> Color.White.copy(alpha = 0.88f)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Tactile Crystal Play / Pause Button (48.dp touch target)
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
                                            Color.White.copy(alpha = 0.30f),
                                            wavePalette.wavePrimary.copy(alpha = 0.48f)
                                        )
                                    )
                                )
                                .border(
                                    width = 1.0.dp,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.62f),
                                            wavePalette.crystalRim.copy(alpha = 0.36f)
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
                                    color = wavePalette.crystalRim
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

                // Liquid Music-Theme Prism Progress Filament
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                ) {
                    val h = size.height
                    drawRect(
                        color = Color.White.copy(alpha = 0.14f),
                        topLeft = Offset.Zero,
                        size = size
                    )
                    val bufferedW = (size.width * animatedBuffered).coerceIn(0f, size.width)
                    if (bufferedW > 0f) {
                        drawRoundRect(
                            color = wavePalette.crystalRim.copy(alpha = 0.34f),
                            topLeft = Offset.Zero,
                            size = Size(bufferedW, h),
                            cornerRadius = CornerRadius(h / 2f, h / 2f)
                        )
                    }
                    val fillW = (size.width * animatedProgress).coerceIn(0f, size.width)
                    if (fillW > 0f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    wavePalette.wavePrimary,
                                    wavePalette.wavePrism,
                                    wavePalette.waveSecondary,
                                    wavePalette.waveBrightCrest
                                )
                            ),
                            topLeft = Offset.Zero,
                            size = Size(fillW, h),
                            cornerRadius = CornerRadius(h / 2f, h / 2f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Soft glowing radial orb next to the artist name while playing (replaces boxy mini bars).
 */
@Composable
private fun LiquidBreathingOrb(
    primaryColor: Color,
    haloColor: Color
) {
    val inf = rememberInfiniteTransition(label = "liquid_live_orb")
    val pulse by inf.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )
    Canvas(modifier = Modifier.size(10.dp)) {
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
