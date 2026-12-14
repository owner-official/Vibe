package com.example.ui.player

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.formatMillis
import com.example.model.isYouTubeVideoTrack
import com.example.player.SonoraPlaybackEngine
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.LocalCoverPalette
import com.example.util.ArtworkUrlHelper

/**
 * Flagship Full-Screen Music & Video Player (Apple Music / YouTube Music / Tidal Ultra aesthetic):
 * - Living full-bleed blurred album cover canvas with cinematic readability scrim
 * - Seamless Song | Video pill in the top bar; when in Video mode, streams live YouTube video
 *   right in place of the song artwork frame and dynamically morphs its aspect ratio to match the video
 * - Borderless hero artwork with realistic ambient shadow, Apple Music pause-scale spring,
 *   and swipe-left/right track skipping
 * - Editorial typography with smooth marquee title and crisp pure-white controls
 * - Tactile expanding-height scrubber bar with tabular timestamps and subtle quality pill
 * - Crisp pure-white circular Play/Pause hero button with deep charcoal glyph
 * - Minimal borderless utility dock at the bottom (no cluttered boxes or neon borders)
 */
@Composable
fun FullPlayerOverlay(
    playbackEngine: SonoraPlaybackEngine,
    playbackState: PlaybackState,
    currentQuality: AudioQualityPreference,
    isLiked: Boolean,
    isDownloaded: Boolean = false,
    downloadProgress: Float? = null,
    onCollapse: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: (Track) -> Unit,
    onDownloadClick: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onMoreOptions: (Track) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onRemoveQueueIndex: (Int) -> Unit,
    onClearUpcoming: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onPitchChange: (Float) -> Unit,
    onApplyEqPreset: (EqualizerPreset) -> Unit,
    onEqBandChange: (Int, Float) -> Unit,
    onAudioQualityChange: (AudioQualityPreference) -> Unit,
    onStartSleepTimer: (Int) -> Unit,
    onSleepEndOfTrack: () -> Unit,
    onCancelSleepTimer: () -> Unit,
    onToggleVideoMode: (Boolean) -> Unit = {},
    onSelectVideoQuality: (Int) -> Unit = {}
) {
    val track = playbackState.currentTrack ?: return
    val coverPalette = LocalCoverPalette.current

    var showQueueSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    var showLyricsChaptersSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showInlineLyrics by remember { mutableStateOf(false) }
    var isVideoFullscreen by remember { mutableStateOf(false) }

    LaunchedEffect(playbackState.isVideoMode) {
        if (!playbackState.isVideoMode) {
            isVideoFullscreen = false
        }
    }

    BackHandler {
        if (isVideoFullscreen) {
            isVideoFullscreen = false
        } else {
            onCollapse()
        }
    }

    val deepBackdrop = lerp(Color(0xFF0B0C12), coverPalette.deepBackdrop, 0.72f)
    val accentGlow = coverPalette.accent
    val secondaryGlow = coverPalette.secondary

    val perf = com.example.util.LocalPerformanceProfile.current
    // Subtle organic ambient breathing ONLY while actively playing on capable hardware
    val effectivePulse = if (playbackState.isPlaying && perf.enableAmbientAnimations) {
        val ambientTransition = rememberInfiniteTransition(label = "ambient_aura")
        val auraPulse by ambientTransition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(4200, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "aura_pulse"
        )
        auraPulse
    } else {
        0.95f
    }

    // Signature Apple Music spring scale: artwork breathes out when playing, settles softly when paused
    val artScale by animateFloatAsState(
        targetValue = if (playbackState.isPlaying) 1.0f else 0.88f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "artwork_scale"
    )

    val likeScale by animateFloatAsState(
        targetValue = if (isLiked) 1.08f else 1.0f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium),
        label = "like_scale"
    )

    var isScrubbing by remember(track.id) { mutableStateOf(false) }
    var scrubFraction by remember(track.id) { mutableFloatStateOf(0f) }
    val effectiveDurationMs = playbackState.durationMs
        .takeIf { it > 0L }
        ?: (track.durationSeconds.toLong() * 1000L)
    val durationFloat = effectiveDurationMs.coerceAtLeast(1L).toFloat()
    val liveFraction = (playbackState.positionMs.toFloat() / durationFloat).coerceIn(0f, 1f)
    val bufferedFraction = (playbackState.bufferedPositionMs.toFloat() / durationFloat).coerceIn(liveFraction, 1f)
    val activeFraction = if (isScrubbing) scrubFraction else liveFraction
    val displayPosMs = if (isScrubbing) (scrubFraction * durationFloat).toLong() else playbackState.positionMs

    val onPlayerPrimary = Color.White
    val onPlayerSecondary = Color.White.copy(alpha = 0.70f)
    val onPlayerTertiary = Color.White.copy(alpha = 0.46f)

    val rootInteractionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(deepBackdrop)
            .clickable(
                interactionSource = rootInteractionSource,
                indication = null,
                onClick = {}
            )
            .testTag("full_player_screen")
    ) {
        // Layer 1: Full-Bleed Blurred Album Cover Backdrop (decode at compact blur resolution to save ~95% GPU/RAM!)
        val backdropArtModel = remember(track.artworkUrl) { ArtworkUrlHelper.toCoilModel(track.artworkUrl) }
        if (backdropArtModel != null) {
            val ctx = LocalContext.current
            val backdropReq = remember(backdropArtModel, ctx, perf.backdropBlurSourcePx, perf.coilCrossfadeMs) {
                ImageRequest.Builder(ctx)
                    .data(backdropArtModel)
                    .size(perf.backdropBlurSourcePx)
                    .crossfade(if (perf.isLowRamDevice) 0 else 280)
                    .allowRgb565(true)
                    .build()
            }
            AsyncImage(
                model = backdropReq,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.45f)
                    .then(
                        if (perf.supportsCheapBlur) {
                            Modifier.blur(96.dp)
                        } else {
                            Modifier
                        }
                    )
                    .alpha(if (perf.supportsCheapBlur) 0.72f else 0.24f)
            )
        }

        // Layer 2: Cinematic Velvet Readability Scrim + Subtle Cover Color Depth
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentGlow.copy(alpha = 0.28f * effectivePulse),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.24f, size.height * 0.22f),
                            radius = size.width * 0.95f
                        )
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                secondaryGlow.copy(alpha = 0.20f * effectivePulse),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.84f, size.height * 0.56f),
                            radius = size.width * 0.85f
                        )
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.28f),
                                0.45f to Color.Black.copy(alpha = 0.44f),
                                0.82f to Color.Black.copy(alpha = 0.74f),
                                1.0f to Color.Black.copy(alpha = 0.88f)
                            )
                        )
                    )
                }
        )

        // Foreground Responsive Player Layout
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            val isCompactHeight = maxHeight < 640.dp
            val scrollModifier = if (isCompactHeight) {
                Modifier.verticalScroll(rememberScrollState())
            } else {
                Modifier
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 520.dp)
                    .align(Alignment.TopCenter)
                    .then(scrollModifier)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Swipe-down grabber handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            var totalDrag = 0f
                            detectVerticalDragGestures(
                                onDragStart = { totalDrag = 0f },
                                onDragCancel = { totalDrag = 0f },
                                onDragEnd = {
                                    if (totalDrag > 72f) onCollapse()
                                    totalDrag = 0f
                                },
                                onVerticalDrag = { _, dragAmount ->
                                    if (dragAmount > 0f) totalDrag += dragAmount
                                }
                            )
                        }
                        .padding(top = 8.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.30f))
                    )
                }

                // Refined Borderless Top Bar: Minimize + Minimal Song/Lyrics Pill + More
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onCollapse,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_minimize_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.cd_minimize_player),
                            tint = onPlayerPrimary.copy(alpha = 0.90f),
                            modifier = Modifier.size(30.dp)
                        )
                    }

                    // Sleek Song | Video Toggle Pill (strictly for YouTube videos only!) or clean header for songs/local files
                    if (track.isYouTubeVideoTrack()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            SongVideoModeTogglePill(
                                isVideoMode = playbackState.isVideoMode,
                                isVideoLoading = playbackState.isVideoLoading,
                                accentColor = accentGlow,
                                onSelectVideoMode = { wantVideo ->
                                    if (wantVideo) showInlineLyrics = false
                                    onToggleVideoMode(wantVideo)
                                }
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                        ) {
                            val headerOverline = when {
                                showInlineLyrics -> "LYRICS"
                                playbackState.repeatMode == RepeatMode.ALL -> "REPEATING PLAYLIST"
                                playbackState.repeatMode == RepeatMode.ONE -> "REPEATING TRACK"
                                else -> "NOW PLAYING"
                            }
                            Text(
                                text = headerOverline,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.4.sp
                                ),
                                color = if (playbackState.repeatMode != RepeatMode.OFF && !showInlineLyrics) {
                                    accentGlow.copy(alpha = 0.92f)
                                } else {
                                    onPlayerTertiary
                                },
                                maxLines = 1
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = playbackState.playbackSourceLabel.ifBlank { "Owner's Vibe" },
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = onPlayerPrimary.copy(alpha = 0.88f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = { onMoreOptions(track) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.cd_more_options),
                            tint = onPlayerPrimary.copy(alpha = 0.90f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                if (isCompactHeight) Spacer(Modifier.height(14.dp)) else Spacer(Modifier.weight(0.55f))

                // Hero Stage: Album Cover <-> Live Video (dynamic aspect ratio!) <-> Synced Lyrics
                val targetStageAspectRatio = when {
                    showInlineLyrics -> 1f
                    playbackState.isVideoMode -> playbackState.videoAspectRatio.coerceIn(0.58f, 2.25f)
                    else -> 1f
                }
                val animatedStageRatio by animateFloatAsState(
                    targetValue = targetStageAspectRatio,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    label = "hero_stage_aspect_ratio"
                )
                val maxStageHeight = if (isCompactHeight) 250.dp else 360.dp
                val stageModeKey = when {
                    showInlineLyrics -> "lyrics"
                    playbackState.isVideoMode -> "video"
                    else -> "cover_${track.id}"
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxStageHeight),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = stageModeKey,
                        transitionSpec = {
                            (fadeIn(tween(240)) + scaleIn(initialScale = 0.95f, animationSpec = tween(240)))
                                .togetherWith(fadeOut(tween(170)) + scaleOut(targetScale = 0.96f, animationSpec = tween(170)))
                                .using(SizeTransform(clip = false))
                        },
                        label = "player_stage_switch"
                    ) { stageKey ->
                        when {
                            stageKey == "lyrics" -> {
                                InlineLyricsStageCard(
                                    lyrics = playbackState.lyrics,
                                    isLoadingLyrics = playbackState.isLoadingLyrics,
                                    positionMs = playbackState.positionMs,
                                    onSeekTo = onSeekTo,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 360.dp)
                                        .aspectRatio(1f)
                                )
                            }
                            stageKey == "video" && !isVideoFullscreen -> {
                                val videoShape = RoundedCornerShape(20.dp)
                                val isPortraitVideo = animatedStageRatio < 1f
                                Box(
                                    modifier = Modifier
                                        .then(
                                            if (isPortraitVideo) {
                                                Modifier
                                                    .heightIn(max = maxStageHeight)
                                                    .aspectRatio(animatedStageRatio, matchHeightConstraintsFirst = true)
                                            } else {
                                                Modifier
                                                    .fillMaxWidth()
                                                    .widthIn(max = 440.dp)
                                                    .aspectRatio(animatedStageRatio, matchHeightConstraintsFirst = false)
                                            }
                                        )
                                        .drawBehind {
                                            val haloRadius = size.maxDimension * (0.60f + 0.05f * (effectivePulse - 0.92f) / 0.16f)
                                            drawCircle(
                                                brush = Brush.radialGradient(
                                                    colorStops = arrayOf(
                                                        0.0f to accentGlow.copy(alpha = if (playbackState.isPlaying) 0.36f else 0.16f),
                                                        0.62f to secondaryGlow.copy(alpha = if (playbackState.isPlaying) 0.16f else 0.06f),
                                                        1.0f to Color.Transparent
                                                    ),
                                                    center = center,
                                                    radius = haloRadius
                                                ),
                                                radius = haloRadius,
                                                center = center
                                            )
                                        }
                                        .shadow(
                                            elevation = 28.dp,
                                            shape = videoShape,
                                            ambientColor = accentGlow.copy(alpha = 0.44f),
                                            spotColor = Color.Black.copy(alpha = 0.88f),
                                            clip = false
                                        )
                                ) {
                                    InPlayerVideoStage(
                                        playbackEngine = playbackEngine,
                                        playbackState = playbackState,
                                        artworkUrl = track.artworkUrl,
                                        shape = videoShape,
                                        onSeekRelative = onSeekRelative,
                                        onSelectQuality = onSelectVideoQuality,
                                        onEnterFullscreen = { isVideoFullscreen = true },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                            else -> {
                                val coverShape = RoundedCornerShape(22.dp)
                                var swipeOffsetX by remember(track.id) { mutableFloatStateOf(0f) }
                                val animatedSwipeX by animateFloatAsState(
                                    targetValue = swipeOffsetX,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    label = "cover_swipe_x"
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 360.dp)
                                        .aspectRatio(1f)
                                        .drawBehind {
                                            // Silky breathing cover-matched ambient aura radiating softly behind the cover
                                            val haloRadius = size.minDimension * (0.64f + 0.06f * (effectivePulse - 0.92f) / 0.16f)
                                            drawCircle(
                                                brush = Brush.radialGradient(
                                                    colorStops = arrayOf(
                                                        0.0f to accentGlow.copy(alpha = if (playbackState.isPlaying) 0.42f else 0.18f),
                                                        0.58f to secondaryGlow.copy(alpha = if (playbackState.isPlaying) 0.22f else 0.08f),
                                                        1.0f to Color.Transparent
                                                    ),
                                                    center = center,
                                                    radius = haloRadius
                                                ),
                                                radius = haloRadius,
                                                center = center
                                            )
                                        }
                                        .graphicsLayer {
                                            scaleX = artScale
                                            scaleY = artScale
                                            translationX = animatedSwipeX * 0.44f
                                            rotationZ = (animatedSwipeX / 44f).coerceIn(-6f, 6f)
                                            alpha = (1f - (abs(animatedSwipeX) / 560f)).coerceIn(0.68f, 1f)
                                        }
                                        .pointerInput(track.id) {
                                            detectHorizontalDragGestures(
                                                onDragStart = { swipeOffsetX = 0f },
                                                onDragCancel = { swipeOffsetX = 0f },
                                                onDragEnd = {
                                                    when {
                                                        swipeOffsetX < -130f -> onSkipNext()
                                                        swipeOffsetX > 130f -> onSkipPrevious()
                                                    }
                                                    swipeOffsetX = 0f
                                                },
                                                onHorizontalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    swipeOffsetX = (swipeOffsetX + dragAmount).coerceIn(-260f, 260f)
                                                }
                                            )
                                        }
                                        .shadow(
                                            elevation = 32.dp,
                                            shape = coverShape,
                                            ambientColor = accentGlow.copy(alpha = 0.48f),
                                            spotColor = Color.Black.copy(alpha = 0.88f),
                                            clip = false
                                        )
                                ) {
                                    ArtworkImage(
                                        url = track.artworkUrl,
                                        contentDescription = track.title,
                                        modifier = Modifier.fillMaxSize(),
                                        shape = coverShape
                                    )
                                }
                            }
                        }
                    }
                }

                if (isCompactHeight) Spacer(Modifier.height(22.dp)) else Spacer(Modifier.weight(0.75f))

                // Editorial Track Metadata + Crisp Action Circles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedContent(
                        targetState = track,
                        transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) },
                        modifier = Modifier.weight(1f),
                        label = "track_title_fade"
                    ) { active ->
                        Column {
                            Text(
                                text = active.title,
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.35).sp
                                ),
                                color = onPlayerPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    initialDelayMillis = 1500,
                                    repeatDelayMillis = 2400
                                )
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = active.artistName,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = onPlayerSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    if (!active.isLocal && active.artistId.isNotBlank()) {
                                        onCollapse()
                                        onOpenArtist(active)
                                    }
                                }
                            )
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    Surface(
                        onClick = { onToggleLike(track) },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.11f),
                        contentColor = onPlayerPrimary,
                        border = BorderStroke(0.65.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .size(48.dp)
                            .scale(likeScale)
                            .testTag("player_like_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = stringResource(R.string.cd_like_track),
                                tint = if (isLiked) Color(0xFFFF4D6D) else onPlayerPrimary.copy(alpha = 0.90f),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    if (!track.isLocal) {
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            onClick = { onDownloadClick(track) },
                            shape = CircleShape,
                            color = if (isDownloaded) {
                                Color(0xFF2ED573).copy(alpha = 0.20f)
                            } else {
                                Color.White.copy(alpha = 0.11f)
                            },
                            contentColor = onPlayerPrimary,
                            border = BorderStroke(
                                0.65.dp,
                                if (isDownloaded) Color(0xFF2ED573).copy(alpha = 0.40f) else Color.White.copy(alpha = 0.14f)
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("player_download_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (downloadProgress != null) {
                                    CircularProgressIndicator(
                                        progress = { downloadProgress.coerceIn(0.05f, 1f) },
                                        modifier = Modifier.size(22.dp),
                                        color = Color.White,
                                        trackColor = Color.White.copy(alpha = 0.22f),
                                        strokeWidth = 2.4.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                        contentDescription = if (isDownloaded) "Downloaded offline" else "Download for offline",
                                        tint = if (isDownloaded) Color(0xFF2ED573) else onPlayerPrimary.copy(alpha = 0.90f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Surface(
                        onClick = { onAddToPlaylist(track) },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.11f),
                        contentColor = onPlayerPrimary,
                        border = BorderStroke(0.65.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("player_add_playlist_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                contentDescription = "Add to playlist",
                                tint = onPlayerPrimary.copy(alpha = 0.90f),
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                if (playbackState.errorMessage != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFF471520).copy(alpha = 0.85f),
                        contentColor = Color(0xFFFFD8DF),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = playbackState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFD8DF),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                // Precision Expanding Audio Scrubber with live buffered-ahead rail
                SonoraAudioScrubber(
                    fraction = activeFraction,
                    bufferedFraction = bufferedFraction,
                    isScrubbing = isScrubbing,
                    onScrubStartOrMove = { f ->
                        isScrubbing = true
                        scrubFraction = f
                    },
                    onScrubFinish = { f ->
                        scrubFraction = f
                        if (effectiveDurationMs > 0L) {
                            onSeekTo((f * effectiveDurationMs.toFloat()).toLong())
                        }
                        isScrubbing = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("player_seek_slider")
                )

                Spacer(Modifier.height(2.dp))

                // Tabular Timestamps & Clean Quality Chip (Never displays streaming API/source!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = formatMillis(displayPosMs),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        ),
                        color = onPlayerSecondary
                    )

                    val qualityText = if (playbackState.isBuffering && !playbackState.isPlaying) {
                        "BUFFERING…"
                    } else {
                        buildString {
                            append(currentQuality.badge)
                            val codec = playbackState.audioCodecBadge.substringBefore("·").trim()
                            if (codec.isNotBlank() && !codec.equals("LOCAL", ignoreCase = true)) {
                                append(" · ")
                                append(codec)
                            } else if (track.isLocal) {
                                append(" · HI-RES")
                            }
                        }
                    }
                    Surface(
                        onClick = { showQualitySheet = true },
                        color = Color.White.copy(alpha = 0.11f),
                        contentColor = onPlayerPrimary,
                        border = BorderStroke(0.65.dp, Color.White.copy(alpha = 0.15f)),
                        shape = CircleShape,
                        modifier = Modifier.testTag("player_quality_badge")
                    ) {
                        Text(
                            text = qualityText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.6.sp
                            ),
                            color = Color.White.copy(alpha = 0.90f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.5.dp)
                        )
                    }

                    Text(
                        text = formatMillis(effectiveDurationMs),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum"
                        ),
                        color = onPlayerSecondary
                    )
                }

                if (playbackState.sponsorSegments.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.64f),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "SponsorBlock active (${playbackState.sponsorSegments.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.64f)
                        )
                    }
                }

                Spacer(Modifier.height(26.dp))

                // Iconic Flagship Transport Row: Shuffle · Prev · Pure White Play/Pause · Next · Repeat
                val prevInteraction = remember { MutableInteractionSource() }
                val prevPressed by prevInteraction.collectIsPressedAsState()
                val prevScale by animateFloatAsState(
                    targetValue = if (prevPressed) 0.86f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "prev_scale"
                )
                val playInteraction = remember { MutableInteractionSource() }
                val playPressed by playInteraction.collectIsPressedAsState()
                val playScale by animateFloatAsState(
                    targetValue = if (playPressed) 0.90f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "play_scale"
                )
                val nextInteraction = remember { MutableInteractionSource() }
                val nextPressed by nextInteraction.collectIsPressedAsState()
                val nextScale by animateFloatAsState(
                    targetValue = if (nextPressed) 0.86f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    label = "next_scale"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TransportToggleIcon(
                        icon = Icons.Rounded.Shuffle,
                        contentDescription = stringResource(R.string.cd_shuffle),
                        active = playbackState.shuffleEnabled,
                        onClick = onToggleShuffle,
                        testTag = "player_shuffle_button"
                    )

                    IconButton(
                        onClick = onSkipPrevious,
                        interactionSource = prevInteraction,
                        modifier = Modifier
                            .size(56.dp)
                            .scale(prevScale)
                            .testTag("player_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = stringResource(R.string.cd_previous_track),
                            tint = onPlayerPrimary,
                            modifier = Modifier.size(40.dp)
                        )
                    }

                    // Pure Crisp White Circular Play / Pause Hero Button
                    Surface(
                        onClick = onTogglePlayPause,
                        interactionSource = playInteraction,
                        shape = CircleShape,
                        color = Color.White,
                        contentColor = Color(0xFF0C0E14),
                        modifier = Modifier
                            .size(72.dp)
                            .scale(playScale)
                            .shadow(
                                elevation = 18.dp,
                                shape = CircleShape,
                                ambientColor = accentGlow.copy(alpha = 0.45f),
                                spotColor = Color.Black.copy(alpha = 0.65f)
                            )
                            .testTag("player_play_pause_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (playbackState.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = Color(0xFF0C0E14),
                                    strokeWidth = 2.8.dp
                                )
                            } else {
                                AnimatedContent(
                                    targetState = playbackState.isPlaying,
                                    transitionSpec = {
                                        (fadeIn(tween(140)) + scaleIn(initialScale = 0.76f)) togetherWith
                                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.76f))
                                    },
                                    label = "play_pause_morph"
                                ) { playing ->
                                    Icon(
                                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = stringResource(R.string.cd_play_pause),
                                        tint = Color(0xFF0C0E14),
                                        modifier = Modifier.size(40.dp)
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = onSkipNext,
                        interactionSource = nextInteraction,
                        modifier = Modifier
                            .size(56.dp)
                            .scale(nextScale)
                            .testTag("player_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.cd_next_track),
                            tint = onPlayerPrimary,
                            modifier = Modifier.size(40.dp)
                        )
                    }

                    val repeatIcon = if (playbackState.repeatMode == RepeatMode.ONE) {
                        Icons.Rounded.RepeatOne
                    } else {
                        Icons.Rounded.Repeat
                    }
                    TransportToggleIcon(
                        icon = repeatIcon,
                        contentDescription = stringResource(R.string.cd_repeat),
                        active = playbackState.repeatMode != RepeatMode.OFF,
                        onClick = onCycleRepeat,
                        testTag = "player_repeat_button"
                    )
                }

                if (isCompactHeight) Spacer(Modifier.height(22.dp)) else Spacer(Modifier.weight(0.65f))

                // Clean Minimal Borderless Bottom Utility Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MinimalToolAction(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        label = "Queue",
                        active = false,
                        onClick = { showQueueSheet = true },
                        testTag = "tool_queue"
                    )
                    MinimalToolAction(
                        icon = Icons.Rounded.Lyrics,
                        label = if (showInlineLyrics) "Cover" else "Lyrics",
                        active = showInlineLyrics,
                        onClick = { showInlineLyrics = !showInlineLyrics },
                        testTag = "tool_lyrics"
                    )
                    MinimalToolAction(
                        icon = Icons.Rounded.Speed,
                        label = if (playbackState.playbackSpeed != 1.0f) {
                            String.format("%.2gx", playbackState.playbackSpeed)
                        } else {
                            "Speed"
                        },
                        active = playbackState.playbackSpeed != 1.0f || playbackState.playbackPitch != 1.0f,
                        onClick = { showSpeedSheet = true },
                        testTag = "tool_speed"
                    )
                    val sleepActive = playbackState.sleepTimerRemainingMs > 0L || playbackState.sleepTimerEndOfTrack
                    val sleepLabel = when {
                        playbackState.sleepTimerEndOfTrack -> "End"
                        playbackState.sleepTimerRemainingMs > 0L -> formatMillis(playbackState.sleepTimerRemainingMs)
                        else -> "Sleep"
                    }
                    MinimalToolAction(
                        icon = Icons.Rounded.Bedtime,
                        label = sleepLabel,
                        active = sleepActive,
                        onClick = { showSleepSheet = true },
                        testTag = "tool_sleep"
                    )
                    MinimalToolAction(
                        icon = Icons.Rounded.GraphicEq,
                        label = if (playbackState.eqPreset == EqualizerPreset.FLAT) "EQ" else playbackState.eqPreset.label.take(6),
                        active = playbackState.eqPreset != EqualizerPreset.FLAT,
                        onClick = { showEqSheet = true },
                        testTag = "tool_eq"
                    )
                }
            }
        }

        if (isVideoFullscreen && playbackState.isVideoMode && track.isYouTubeVideoTrack()) {
            InPlayerFullscreenVideoOverlay(
                playbackEngine = playbackEngine,
                playbackState = playbackState,
                onTogglePlayPause = onTogglePlayPause,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
                onSeekTo = onSeekTo,
                onSeekRelative = onSeekRelative,
                onSelectQuality = onSelectVideoQuality,
                onExitFullscreen = { isVideoFullscreen = false }
            )
        }
    }

    if (showQueueSheet) {
        QueueBottomSheet(
            queue = playbackState.queue,
            currentIndex = playbackState.currentIndex,
            onDismiss = { showQueueSheet = false },
            onSelectIndex = onSelectQueueIndex,
            onRemoveIndex = onRemoveQueueIndex,
            onClearUpcoming = onClearUpcoming
        )
    }

    if (showSpeedSheet) {
        SpeedPitchBottomSheet(
            speed = playbackState.playbackSpeed,
            pitch = playbackState.playbackPitch,
            onDismiss = { showSpeedSheet = false },
            onSpeedChange = onSpeedChange,
            onPitchChange = onPitchChange
        )
    }

    if (showSleepSheet) {
        SleepTimerBottomSheet(
            remainingMs = playbackState.sleepTimerRemainingMs,
            endOfTrack = playbackState.sleepTimerEndOfTrack,
            onDismiss = { showSleepSheet = false },
            onStartMinutes = onStartSleepTimer,
            onEndOfTrack = onSleepEndOfTrack,
            onCancel = onCancelSleepTimer
        )
    }

    if (showQualitySheet) {
        QuickQualityBottomSheet(
            currentQuality = currentQuality,
            onDismiss = { showQualitySheet = false },
            onSelectQuality = { q ->
                onAudioQualityChange(q)
                showQualitySheet = false
            }
        )
    }

    if (showEqSheet) {
        EqualizerBottomSheet(
            selectedPreset = playbackState.eqPreset,
            bandValues = playbackState.eqBands,
            onDismiss = { showEqSheet = false },
            onSelectPreset = onApplyEqPreset,
            onBandChange = onEqBandChange
        )
    }

    if (showLyricsChaptersSheet) {
        LyricsAndChaptersBottomSheet(
            lyrics = playbackState.lyrics,
            isLoadingLyrics = playbackState.isLoadingLyrics,
            chapters = playbackState.chapters,
            positionMs = playbackState.positionMs,
            onSeekTo = onSeekTo,
            onDismiss = { showLyricsChaptersSheet = false }
        )
    }
}

/**
 * Apple Music / Tidal inspired tactile progress scrubber:
 * - Clean frosted translucent track (`4.dp` resting -> `7.5.dp` while scrubbing)
 * - Pure luminous white elapsed progress bar
 * - Minimal crisp thumb that smoothly blooms on drag
 */
@Composable
private fun SonoraAudioScrubber(
    fraction: Float,
    bufferedFraction: Float = 0f,
    isScrubbing: Boolean,
    onScrubStartOrMove: (Float) -> Unit,
    onScrubFinish: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 7.5.dp else 4.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "scrubber_height"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isScrubbing) 8.dp else 5.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "scrubber_thumb"
    )

    var lastDragFraction by remember { mutableFloatStateOf(fraction) }
    val latestOnScrubStartOrMove by rememberUpdatedState(onScrubStartOrMove)
    val latestOnScrubFinish by rememberUpdatedState(onScrubFinish)

    Box(
        modifier = modifier
            .height(32.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val target = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                    lastDragFraction = target
                    latestOnScrubStartOrMove(target)
                    latestOnScrubFinish(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val target = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                        lastDragFraction = target
                        latestOnScrubStartOrMove(target)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val target = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                        lastDragFraction = target
                        latestOnScrubStartOrMove(target)
                    },
                    onDragEnd = { latestOnScrubFinish(lastDragFraction.coerceIn(0f, 0.992f)) },
                    onDragCancel = { latestOnScrubFinish(lastDragFraction.coerceIn(0f, 0.992f)) }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
        ) {
            val h = trackHeight.toPx()
            val cy = size.height / 2f
            val corner = CornerRadius(h / 2f, h / 2f)

            // Frosted remaining rail
            drawRoundRect(
                color = Color.White.copy(alpha = 0.20f),
                topLeft = Offset(0f, cy - h / 2f),
                size = Size(size.width, h),
                cornerRadius = corner
            )

            // Buffered-ahead rail showing pre-cached audio cushion
            val bufferedW = (size.width * bufferedFraction.coerceIn(0f, 1f)).coerceIn(0f, size.width)
            if (bufferedW > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.36f),
                    topLeft = Offset(0f, cy - h / 2f),
                    size = Size(bufferedW, h),
                    cornerRadius = corner
                )
            }

            val activeW = (size.width * fraction.coerceIn(0f, 1f)).coerceIn(0f, size.width)
            if (activeW > 0f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.96f),
                    topLeft = Offset(0f, cy - h / 2f),
                    size = Size(activeW, h),
                    cornerRadius = corner
                )
            }

            val r = thumbRadius.toPx()
            val thumbX = activeW.coerceIn(r, (size.width - r).coerceAtLeast(r))
            if (isScrubbing) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.24f),
                    radius = r * 1.75f,
                    center = Offset(thumbX, cy)
                )
            }
            drawCircle(
                color = Color.White,
                radius = r,
                center = Offset(thumbX, cy)
            )
        }
    }
}

@Composable
private fun TransportToggleIcon(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .testTag(testTag)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) Color.White else Color.White.copy(alpha = 0.48f),
                modifier = Modifier.size(23.dp)
            )
            Spacer(Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(if (active) Color.White else Color.Transparent)
            )
        }
    }
}

@Composable
private fun MinimalToolAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (active) Color.White else Color.White.copy(alpha = 0.66f)
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = tint,
            maxLines = 1
        )
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .size(3.5.dp)
                .clip(CircleShape)
                .background(if (active) Color.White else Color.Transparent)
        )
    }
}

@Composable
private fun InlineLyricsStageCard(
    lyrics: TrackLyrics?,
    isLoadingLyrics: Boolean,
    positionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(22.dp)
    val listState = rememberLazyListState()
    val lines = lyrics?.syncedLines.orEmpty()
    val activeIdx = remember(lines, positionMs, lyrics?.isSynced) {
        if (lyrics?.isSynced == true) lines.indexOfLast { it.timeMs != null && it.timeMs <= positionMs }
        else -1
    }

    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) {
            runCatching { listState.animateScrollToItem((activeIdx - 1).coerceAtLeast(0)) }
        }
    }

    Surface(
        shape = shape,
        color = Color.Black.copy(alpha = 0.24f),
        contentColor = Color.White,
        modifier = modifier
    ) {
        when {
            isLoadingLyrics -> {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.4.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Syncing live lyrics…",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }
                }
            }
            lines.isEmpty() -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.Lyrics,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "No synced lyrics found for this track yet",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(lines, key = { i, l -> "inlyr_${i}_${l.timeMs}" }) { idx, line ->
                        val isActive = idx == activeIdx
                        Text(
                            text = line.text,
                            style = if (isActive) {
                                MaterialTheme.typography.headlineSmall.copy(
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            },
                            color = if (isActive) {
                                Color.White
                            } else {
                                Color.White.copy(alpha = 0.36f)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = line.timeMs != null) {
                                    line.timeMs?.let(onSeekTo)
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
