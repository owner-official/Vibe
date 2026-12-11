package com.example.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import com.example.R
import com.example.model.PlaybackState
import com.example.model.VideoQualityOption
import com.example.model.formatMillis
import com.example.player.SonoraPlaybackEngine
import com.example.ui.components.ArtworkImage
import kotlinx.coroutines.delay

/**
 * Sleek frosted glass segmented pill inside the Full Player top bar allowing one-tap
 * switching between Song (audio cover art) and Video (live YouTube stream inside the art frame).
 */
@Composable
internal fun SongVideoModeTogglePill(
    isVideoMode: Boolean,
    isVideoLoading: Boolean,
    accentColor: Color,
    onSelectVideoMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.34f),
        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.16f)),
        modifier = modifier.testTag("player_song_video_toggle")
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ModeSegmentPill(
                label = stringResource(R.string.player_mode_song),
                icon = Icons.Rounded.MusicNote,
                selected = !isVideoMode,
                isLoading = false,
                activeColor = Color.White,
                activeContentColor = Color(0xFF0C0E14),
                onClick = { onSelectVideoMode(false) },
                testTag = "player_mode_song_button"
            )
            ModeSegmentPill(
                label = stringResource(R.string.player_mode_video),
                icon = Icons.Rounded.Videocam,
                selected = isVideoMode,
                isLoading = isVideoMode && isVideoLoading,
                activeColor = accentColor.copy(alpha = 0.94f),
                activeContentColor = Color.White,
                onClick = { onSelectVideoMode(true) },
                testTag = "player_mode_video_button"
            )
        }
    }
}

@Composable
private fun ModeSegmentPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    isLoading: Boolean,
    activeColor: Color,
    activeContentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    val bg by animateColorAsState(
        targetValue = if (selected) activeColor else Color.Transparent,
        animationSpec = tween(220),
        label = "mode_pill_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) activeContentColor else Color.White.copy(alpha = 0.78f),
        animationSpec = tween(220),
        label = "mode_pill_fg"
    )
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (isLoading) {
            CircularProgressIndicator(
                color = fg,
                strokeWidth = 1.8.dp,
                modifier = Modifier.size(13.dp)
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = fg,
            maxLines = 1
        )
    }
}

/**
 * Embedded video surface displayed RIGHT IN PLACE of the song artwork frame in FullPlayerOverlay.
 * Dynamically adapts to the video's native aspect ratio (16:9 widescreen, 4:3, 1:1, or vertical portrait),
 * supports double-tap ±10s seeking, quality selection, and seamless fullscreen expansion.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun InPlayerVideoStage(
    playbackEngine: SonoraPlaybackEngine,
    playbackState: PlaybackState,
    artworkUrl: String?,
    shape: Shape,
    onSeekRelative: (Long) -> Unit,
    onSelectQuality: (Int) -> Unit,
    onEnterFullscreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    val exoPlayer = playbackEngine.exoPlayer
    var showHud by remember { mutableStateOf(true) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var seekFlashLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(showHud, playbackState.isPlaying, showQualityMenu) {
        if (showHud && playbackState.isPlaying && !showQualityMenu) {
            delay(3_200L)
            showHud = false
        }
    }

    LaunchedEffect(seekFlashLabel) {
        if (seekFlashLabel != null) {
            delay(650L)
            seekFlashLabel = null
        }
    }

    var attachedTextureView by remember { mutableStateOf<TextureView?>(null) }
    DisposableEffect(exoPlayer, playbackState.isEmbeddedVideoActive) {
        onDispose {
            attachedTextureView?.let { tv ->
                runCatching { exoPlayer.clearVideoTextureView(tv) }
            }
            attachedTextureView = null
        }
    }

    val embeddedVid = playbackState.embeddedVideoId
    val useEmbedded = playbackState.isEmbeddedVideoActive && !embeddedVid.isNullOrBlank()

    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.Black)
            .pointerInput(playbackState.currentTrack?.id) {
                detectTapGestures(
                    onTap = { showHud = !showHud },
                    onDoubleTap = { offset ->
                        val forward = offset.x > size.width / 2f
                        onSeekRelative(if (forward) 10_000L else -10_000L)
                        seekFlashLabel = if (forward) "+10s" else "-10s"
                    }
                )
            }
            .testTag("in_player_video_stage"),
        contentAlignment = Alignment.Center
    ) {
        if (useEmbedded) {
            EmbeddedYouTubeWebPlayer(
                videoId = embeddedVid,
                startPositionMs = playbackState.positionMs,
                playbackSpeed = playbackState.playbackSpeed,
                preferredQuality = playbackState.preferredVideoQuality.youtubeEmbedQuality,
                commands = playbackEngine.embeddedVideoCommands,
                onProgress = playbackEngine::onEmbeddedVideoProgress,
                onAspectRatio = playbackEngine::onEmbeddedVideoAspectRatio,
                onEnded = playbackEngine::onEmbeddedVideoEnded,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Hardware-accelerated TextureView bound cleanly to the shared ExoPlayer
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        keepScreenOn = true
                        exoPlayer.setVideoTextureView(this)
                        attachedTextureView = this
                    }
                },
                update = { tv ->
                    tv.keepScreenOn = playbackState.isPlaying
                    if (attachedTextureView !== tv) {
                        exoPlayer.setVideoTextureView(tv)
                        attachedTextureView = tv
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Show blurred thumbnail + spinner while resolving initial video stream
        if (playbackState.isVideoLoading) {
            ArtworkImage(
                url = artworkUrl,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(0.38f),
                shape = shape
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.6.dp,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Loading video stream…",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.90f)
                )
            }
        } else if (playbackState.isBuffering) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Double-tap ±10s seek indicator badge
        AnimatedVisibility(
            visible = seekFlashLabel != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240))
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = CircleShape
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (seekFlashLabel == "+10s") Icons.Rounded.Forward10 else Icons.Rounded.Replay10,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = seekFlashLabel.orEmpty(),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
            }
        }

        // Tap-to-reveal minimal HUD: Quality selector + Fullscreen expand button
        AnimatedVisibility(
            visible = showHud && !playbackState.isVideoLoading,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Soft bottom vignette for crisp button contrast
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(64.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.70f))
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val options = playbackState.videoQualityOptions
                    val activeOpt = options.getOrNull(playbackState.selectedVideoQualityIndex)
                    if (!useEmbedded && options.isNotEmpty() && activeOpt != null) {
                        Box {
                            Surface(
                                onClick = { showQualityMenu = true },
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.60f),
                                border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.24f)),
                                modifier = Modifier.testTag("video_quality_pill")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.HighQuality,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = activeOpt.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showQualityMenu,
                                onDismissRequest = { showQualityMenu = false }
                            ) {
                                options.forEachIndexed { idx, opt ->
                                    val isChosen = idx == playbackState.selectedVideoQualityIndex
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (isChosen) "✓ ${opt.label}" else opt.label,
                                                fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            showQualityMenu = false
                                            onSelectQuality(idx)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        onClick = onEnterFullscreen,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.60f),
                        border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.24f)),
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("video_fullscreen_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = stringResource(R.string.cd_toggle_fullscreen),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Seamless landscape fullscreen video viewer sharing the EXACT same ExoPlayer instance
 * with zero rebuffering when entering or exiting fullscreen.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun InPlayerFullscreenVideoOverlay(
    playbackEngine: SonoraPlaybackEngine,
    playbackState: PlaybackState,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSelectQuality: (Int) -> Unit,
    onExitFullscreen: () -> Unit
) {
    BackHandler(onBack = onExitFullscreen)

    val exoPlayer = playbackEngine.exoPlayer
    val context = LocalContext.current
    val activity = remember(context) { context.findOwnerActivity() }

    DisposableEffect(activity) {
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity?.requestedOrientation = prevOrientation
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    var showControls by remember { mutableStateOf(true) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(showControls, playbackState.isPlaying, showQualityMenu) {
        if (showControls && playbackState.isPlaying && !showQualityMenu) {
            delay(3_500L)
            showControls = false
        }
    }

    var attachedTv by remember { mutableStateOf<TextureView?>(null) }
    DisposableEffect(exoPlayer, playbackState.isEmbeddedVideoActive) {
        onDispose {
            attachedTv?.let { tv -> runCatching { exoPlayer.clearVideoTextureView(tv) } }
            attachedTv = null
        }
    }

    val durationMs = (playbackState.durationMs.takeIf { it > 0L }
        ?: ((playbackState.currentTrack?.durationSeconds ?: 0).toLong() * 1000L))
        .coerceAtLeast(1L)
    val sliderPos = if (isScrubbing) scrubMs else playbackState.positionMs.toFloat().coerceIn(0f, durationMs.toFloat())
    val aspectRatio = playbackState.videoAspectRatio.coerceIn(0.50f, 2.35f)
    val embeddedVid = playbackState.embeddedVideoId
    val useEmbedded = playbackState.isEmbeddedVideoActive && !embeddedVid.isNullOrBlank()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { offset ->
                        val forward = offset.x > size.width / 2f
                        onSeekRelative(if (forward) 10_000L else -10_000L)
                    }
                )
            }
            .testTag("fullscreen_video_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(aspectRatio, matchHeightConstraintsFirst = true)
                .fillMaxSize()
        ) {
            if (useEmbedded) {
                EmbeddedYouTubeWebPlayer(
                    videoId = embeddedVid,
                    startPositionMs = playbackState.positionMs,
                    playbackSpeed = playbackState.playbackSpeed,
                    preferredQuality = playbackState.preferredVideoQuality.youtubeEmbedQuality,
                    commands = playbackEngine.embeddedVideoCommands,
                    onProgress = playbackEngine::onEmbeddedVideoProgress,
                    onAspectRatio = playbackEngine::onEmbeddedVideoAspectRatio,
                    onEnded = playbackEngine::onEmbeddedVideoEnded,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            keepScreenOn = true
                            exoPlayer.setVideoTextureView(this)
                            attachedTv = this
                        }
                    },
                    update = { tv ->
                        tv.keepScreenOn = playbackState.isPlaying
                        if (attachedTv !== tv) {
                            exoPlayer.setVideoTextureView(tv)
                            attachedTv = tv
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                // Top bar: Title + Quality + Exit Fullscreen
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playbackState.currentTrack?.title.orEmpty(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = playbackState.currentTrack?.artistName.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val options: List<VideoQualityOption> = playbackState.videoQualityOptions
                    val activeOpt = options.getOrNull(playbackState.selectedVideoQualityIndex)
                    if (!useEmbedded && options.isNotEmpty() && activeOpt != null) {
                        Box {
                            Surface(
                                onClick = { showQualityMenu = true },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = activeOpt.label,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = showQualityMenu,
                                onDismissRequest = { showQualityMenu = false }
                            ) {
                                options.forEachIndexed { idx, opt ->
                                    val chosen = idx == playbackState.selectedVideoQualityIndex
                                    DropdownMenuItem(
                                        text = { Text(if (chosen) "✓ ${opt.label}" else opt.label) },
                                        onClick = {
                                            showQualityMenu = false
                                            onSelectQuality(idx)
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                    }

                    IconButton(
                        onClick = onExitFullscreen,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("exit_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FullscreenExit,
                            contentDescription = stringResource(R.string.cd_toggle_fullscreen),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                // Center playback transport
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(26.dp)
                ) {
                    IconButton(onClick = onSkipPrevious, modifier = Modifier.size(52.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = stringResource(R.string.cd_previous_track),
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (playbackState.isBuffering) {
                                CircularProgressIndicator(
                                    color = Color(0xFF0C0E14),
                                    strokeWidth = 2.6.dp,
                                    modifier = Modifier.size(26.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    tint = Color(0xFF0C0E14),
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = onSkipNext, modifier = Modifier.size(52.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.cd_next_track),
                            tint = Color.White,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                // Bottom scrubber
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    Slider(
                        value = sliderPos,
                        onValueChange = {
                            isScrubbing = true
                            scrubMs = it
                        },
                        onValueChangeFinished = {
                            onSeekTo(scrubMs.toLong())
                            isScrubbing = false
                        },
                        valueRange = 0f..durationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatMillis(sliderPos.toLong()),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Text(
                            text = formatMillis(durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

private fun Context.findOwnerActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
