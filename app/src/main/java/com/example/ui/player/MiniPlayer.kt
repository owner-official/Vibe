package com.example.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.PlaybackState
import com.example.ui.components.AnimatedSoundBars
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.LocalCoverPalette

/**
 * Flagship Floating MiniPlayer Bar (Apple Music / Dynamix inspired):
 * - Clean frosted dark surface subtly infused with the active album cover palette
 * - Razor-thin top-lit specular glass hairline border (no garish neon borders)
 * - Unobstructed, crisp rounded album artwork with realistic ambient shadow
 * - Spacious high-contrast white transport controls + swipe gestures (up to expand,
 *   left/right to skip tracks, down to dismiss)
 * - Ultra-sleek edge-integrated bottom progress hairline
 */
@Composable
fun MiniPlayerBar(
    playbackState: PlaybackState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = playbackState.currentTrack ?: return
    val coverPalette = LocalCoverPalette.current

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

    val cardShape = RoundedCornerShape(20.dp)
    val baseGlassColor = lerp(Color(0xFF171921), coverPalette.deepBackdrop, 0.56f).copy(alpha = 0.95f)
    val accentWash = coverPalette.accent
    val progressFill = lerp(Color.White, coverPalette.accent, 0.25f)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .graphicsLayer {
                translationX = animatedOffsetX * 0.32f
                translationY = animatedOffsetY * 0.28f
            }
            .shadow(
                elevation = 18.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.52f),
                spotColor = Color.Black.copy(alpha = 0.68f)
            )
            .clip(cardShape)
            .border(
                width = 0.85.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.24f),
                        accentWash.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.05f)
                    )
                ),
                shape = cardShape
            )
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
            .testTag("mini_player_bar"),
        shape = cardShape,
        color = baseGlassColor,
        contentColor = Color.White,
        tonalElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    // Soft organic cover-art ambient light bleeding behind the album cover
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentWash.copy(alpha = 0.24f),
                                Color.Transparent
                            ),
                            center = Offset(size.height * 0.65f, size.height * 0.5f),
                            radius = size.width * 0.55f
                        )
                    )
                }
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Crisp, Unobstructed Rounded-Square Album Art
                    val artShape = RoundedCornerShape(11.dp)
                    ArtworkImage(
                        url = track.artworkUrl,
                        contentDescription = track.title,
                        modifier = Modifier
                            .size(46.dp)
                            .shadow(
                                elevation = 8.dp,
                                shape = artShape,
                                ambientColor = Color.Black.copy(alpha = 0.5f),
                                spotColor = Color.Black.copy(alpha = 0.6f)
                            )
                            .border(0.5.dp, Color.White.copy(alpha = 0.14f), artShape),
                        shape = artShape
                    )

                    Spacer(Modifier.width(12.dp))

                    // Editorial Two-Line Metadata (Never displays streaming API/source!)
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
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.15).sp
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
                            Spacer(Modifier.height(2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (playbackState.isPlaying && !playbackState.isBuffering && playbackState.errorMessage == null) {
                                    AnimatedSoundBars(
                                        barColor = progressFill,
                                        barWidth = 2.2.dp,
                                        maxBarHeight = 10.dp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = when {
                                        playbackState.errorMessage != null -> "Tap to retry playback"
                                        playbackState.isBuffering -> "Loading audio…"
                                        else -> active.artistName
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Normal
                                    ),
                                    color = if (playbackState.errorMessage != null) {
                                        Color(0xFFFF8A9B)
                                    } else {
                                        Color.White.copy(alpha = 0.68f)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Crisp Borderless Play / Pause Button (48dp touch target)
                    IconButton(
                        onClick = onTogglePlayPause,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_play_pause_button")
                    ) {
                        if (playbackState.isBuffering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.2.dp,
                                color = Color.White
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
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                    }

                    // Crisp Borderless Skip Next Button (48dp touch target)
                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.cd_next_track),
                            tint = Color.White.copy(alpha = 0.90f),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                // Hairline Edge-Integrated Progress Line with Buffered Cushion
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.4.dp)
                ) {
                    val h = size.height
                    drawRect(
                        color = Color.White.copy(alpha = 0.12f),
                        topLeft = Offset.Zero,
                        size = size
                    )
                    val bufferedW = (size.width * animatedBuffered).coerceIn(0f, size.width)
                    if (bufferedW > 0f) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.28f),
                            topLeft = Offset.Zero,
                            size = Size(bufferedW, h),
                            cornerRadius = CornerRadius(h / 2f, h / 2f)
                        )
                    }
                    val fillW = (size.width * animatedProgress).coerceIn(0f, size.width)
                    if (fillW > 0f) {
                        drawRoundRect(
                            color = progressFill,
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
