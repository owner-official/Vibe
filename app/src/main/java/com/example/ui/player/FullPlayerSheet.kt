package com.example.ui.player

import android.os.Build
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.formatMillis
import com.example.player.SonoraPlaybackEngine
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.LocalCoverPalette
import com.example.util.ArtworkUrlHelper
import com.example.viewmodel.PlaybackProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

private val FullPlayerBackdropBlurCache = android.util.LruCache<String, ImageBitmap>(6)

internal fun clearFullPlayerBackdropCache() {
    FullPlayerBackdropBlurCache.evictAll()
}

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
    progressFlow: StateFlow<PlaybackProgress>? = null,
    currentQuality: AudioQualityPreference,
    currentFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
    radioAutoplayEnabled: Boolean = true,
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
    onAudioFormatChange: (AudioFormatPreference) -> Unit = {},
    onRadioAutoplayChange: (Boolean) -> Unit = {},
    onRefreshStream: () -> Unit = {},
    onStartSleepTimer: (Int) -> Unit,
    onSleepEndOfTrack: () -> Unit,
    onCancelSleepTimer: () -> Unit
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

    BackHandler {
        onCollapse()
    }

    val auraModeEnabled = com.example.ui.theme.LocalAuraModeEnabled.current
    val deepBackdrop = if (auraModeEnabled) {
        lerp(com.example.ui.theme.ObsidianBg, coverPalette.deepBackdrop, 0.36f)
    } else {
        lerp(com.example.ui.theme.ObsidianBg, coverPalette.deepBackdrop, 0.48f)
    }
    val accentGlow = if (auraModeEnabled && coverPalette.isExtracted) {
        coverPalette.accent
    } else if (auraModeEnabled) {
        com.example.ui.theme.ElectricCyan
    } else {
        coverPalette.accent
    }
    val secondaryGlow = if (auraModeEnabled && coverPalette.isExtracted) {
        coverPalette.secondary
    } else if (auraModeEnabled) {
        Color(0xFF3B82F6)
    } else {
        coverPalette.secondary
    }
    val wavePalette = rememberMusicAdaptiveWavePalette(coverPalette = coverPalette, isDarkTheme = true)

    val perf = com.example.util.LocalPerformanceProfile.current

    // Signature Apple Music spring scale on STANDARD; crisp short tween on low-RAM
    val artScale by animateFloatAsState(
        targetValue = if (playbackState.isPlaying) 1.0f else 0.88f,
        animationSpec = if (perf.isLowRamDevice) {
            tween(durationMillis = 150)
        } else {
            spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)
        },
        label = "artwork_scale"
    )

    val likeScale by animateFloatAsState(
        targetValue = if (isLiked) 1.08f else 1.0f,
        animationSpec = if (perf.isLowRamDevice) {
            tween(durationMillis = 150)
        } else {
            spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium)
        },
        label = "like_scale"
    )

    val effectiveDurationMs = playbackState.durationMs
        .takeIf { it > 0L }
        ?: (track.durationSeconds.toLong() * 1000L)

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
        // Layer 1: In Normal Mode on STANDARD devices, use cached once-per-track software-stack-blurred album backdrop.
        // On low-RAM devices skip CPU stack blur + extra bitmap decode/layer completely and use a tinted gradient below.
        // In Aura Mode skip the blurred photo bitmap completely and render the Ocean Semicircle Horizon stage!
        if (!auraModeEnabled && !perf.isLowRamDevice) {
            val backdropFetchPx = 360
            val backdropArtModel = remember(track.artworkUrl, backdropFetchPx) {
                ArtworkUrlHelper.toCoilModel(track.artworkUrl, backdropFetchPx)
            }
            val ctx = LocalContext.current
            val blurSizePx = 64
            val blurRadius = 14
            val cacheKey = backdropArtModel?.toString()
            var blurredBackdropBitmap by remember(cacheKey, blurSizePx) {
                mutableStateOf(cacheKey?.let { FullPlayerBackdropBlurCache.get(it) })
            }
            LaunchedEffect(backdropArtModel, cacheKey, blurSizePx) {
                if (backdropArtModel == null || cacheKey == null) {
                    blurredBackdropBitmap = null
                    return@LaunchedEffect
                }
                val cached = FullPlayerBackdropBlurCache.get(cacheKey)
                if (cached != null) {
                    blurredBackdropBitmap = cached
                    return@LaunchedEffect
                }
                val generated = withContext(Dispatchers.Default) {
                    runCatching {
                        val req = ImageRequest.Builder(ctx)
                            .data(backdropArtModel)
                            .size(blurSizePx, blurSizePx)
                            .precision(coil.size.Precision.INEXACT)
                            .allowHardware(false)
                            .build()
                        val res = ctx.imageLoader.execute(req)
                        val bmp = ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                        if (bmp != null) {
                            (fastStackBlur(bmp, radius = blurRadius) ?: bmp).asImageBitmap()
                        } else null
                    }.getOrNull()
                }
                if (generated != null) {
                    FullPlayerBackdropBlurCache.put(cacheKey, generated)
                }
                blurredBackdropBitmap = generated
            }
            blurredBackdropBitmap?.let { blurredImg ->
                Image(
                    bitmap = blurredImg,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.76f)
                )
            }
        }

        // Layer 2: Cached atmospheric scrim (Normal Mode) OR live Virtual Liquid Ocean Stage (Aura Mode)
        val topRadialColor = if (auraModeEnabled) accentGlow else wavePalette.wavePrimary
        val midRadialColor = if (auraModeEnabled) secondaryGlow else wavePalette.waveSecondary
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val oceanBase = if (auraModeEnabled) {
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0xFF03050C),
                                0.38f to lerp(Color(0xFF050814), accentGlow, 0.24f),
                                0.72f to lerp(Color(0xFF050916), secondaryGlow, 0.26f),
                                1.0f to Color(0xFF03050C)
                            )
                        )
                    } else if (perf.isLowRamDevice) {
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to lerp(Color(0xFF06080E), topRadialColor, 0.28f),
                                0.42f to lerp(deepBackdrop, midRadialColor, 0.16f),
                                1.0f to Color(0xFF05060A)
                            )
                        )
                    } else null
                    val topRadial = if (!perf.isLowRamDevice || auraModeEnabled) {
                        Brush.radialGradient(
                            colors = listOf(topRadialColor.copy(alpha = if (auraModeEnabled) 0.30f else 0.22f), Color.Transparent),
                            center = Offset(size.width * 0.24f, size.height * 0.20f),
                            radius = size.width * 0.90f
                        )
                    } else {
                        Brush.radialGradient(
                            colors = listOf(topRadialColor.copy(alpha = 0.26f), Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.26f),
                            radius = size.width * 0.85f
                        )
                    }
                    val darkScrim = if (!auraModeEnabled && !perf.isLowRamDevice) {
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.24f),
                                0.45f to Color.Black.copy(alpha = 0.42f),
                                0.85f to Color.Black.copy(alpha = 0.76f),
                                1.0f to Color.Black.copy(alpha = 0.90f)
                            )
                        )
                    } else null
                    val thinArcStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f)
                    onDrawBehind {
                        if (oceanBase != null) drawRect(brush = oceanBase)
                        drawRect(brush = topRadial)
                        if (darkScrim != null) drawRect(brush = darkScrim)
                        if (auraModeEnabled) {
                            // Subtle glowing ocean crest arc cradling the hero artwork in the song's adaptive color
                            val cx = size.width * 0.5f
                            val artCenterY = size.height * 0.34f
                            val artRingR = size.width * 0.52f
                            drawArc(
                                color = accentGlow.copy(alpha = 0.26f),
                                startAngle = 195f,
                                sweepAngle = 150f,
                                useCenter = false,
                                topLeft = Offset(cx - artRingR, artCenterY - artRingR),
                                size = Size(artRingR * 2f, artRingR * 2f),
                                style = thinArcStroke
                            )
                        }
                    }
                }
        )

        if (auraModeEnabled) {
            VirtualOceanWaveStage(
                trackSeedKey = track.id,
                isPlaying = playbackState.isPlaying && !playbackState.isBuffering,
                accentColor = if (coverPalette.isExtracted) wavePalette.wavePrimary else accentGlow,
                secondaryColor = if (coverPalette.isExtracted) wavePalette.waveSecondary else midRadialColor,
                useAdaptiveTheme = coverPalette.isExtracted,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .align(Alignment.BottomCenter)
            )
        }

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

                    // Clean Editorial Audio Header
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
                                letterSpacing = 1.sp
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
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = onPlayerPrimary.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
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

                // Hero Stage: Album Cover <-> Synced Lyrics
                val maxStageHeight = if (isCompactHeight) 250.dp else 360.dp
                val stageModeKey = if (showInlineLyrics) "lyrics" else "cover_${track.id}"

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxStageHeight),
                    contentAlignment = Alignment.Center
                ) {
                    val stageContent: @Composable (String) -> Unit = { stageKey ->
                        when {
                            stageKey == "lyrics" -> {
                                InlineLyricsStageCard(
                                    lyrics = playbackState.lyrics,
                                    isLoadingLyrics = playbackState.isLoadingLyrics,
                                    progressFlow = progressFlow,
                                    fallbackPositionMs = playbackState.positionMs,
                                    onSeekTo = onSeekTo,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 360.dp)
                                        .aspectRatio(1f)
                                )
                            }
                            else -> {
                                val coverShape = remember { RoundedCornerShape(22.dp) }
                                var swipeOffsetX by remember(track.id) { mutableFloatStateOf(0f) }
                                val animatedSwipeXState = if (perf.isLowRamDevice) {
                                    null
                                } else {
                                    animateFloatAsState(
                                        targetValue = swipeOffsetX,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMedium
                                        ),
                                        label = "cover_swipe_x"
                                    )
                                }
                                val coverHaloModifier = if (perf.isLowRamDevice) {
                                    Modifier
                                } else {
                                    Modifier.drawWithCache {
                                        val haloRadius = size.minDimension * 0.65f
                                        val centerOffset = Offset(size.width * 0.5f, size.height * 0.5f)
                                        val coverHaloBrush = Brush.radialGradient(
                                            colorStops = arrayOf(
                                                0.0f to accentGlow.copy(alpha = 0.40f),
                                                0.58f to secondaryGlow.copy(alpha = 0.20f),
                                                1.0f to Color.Transparent
                                            ),
                                            center = centerOffset,
                                            radius = haloRadius
                                        )
                                        onDrawBehind {
                                            drawCircle(
                                                brush = coverHaloBrush,
                                                radius = haloRadius,
                                                center = centerOffset,
                                                alpha = if (playbackState.isPlaying) 1.0f else 0.45f
                                            )
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 360.dp)
                                        .aspectRatio(1f)
                                        .then(coverHaloModifier)
                                        .graphicsLayer {
                                            val swipeX = animatedSwipeXState?.value ?: swipeOffsetX
                                            scaleX = artScale
                                            scaleY = artScale
                                            translationX = swipeX * 0.44f
                                            if (!perf.isLowRamDevice) {
                                                rotationZ = (swipeX / 44f).coerceIn(-6f, 6f)
                                                alpha = (1f - (abs(swipeX) / 560f)).coerceIn(0.68f, 1f)
                                            }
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
                                ) {
                                    val artBorderModifier = if (perf.isLowRamDevice) {
                                        Modifier.border(
                                            width = 0.8.dp,
                                            color = Color.White.copy(alpha = 0.18f),
                                            shape = coverShape
                                        )
                                    } else {
                                        val artworkRimBrush = remember(accentGlow, secondaryGlow) {
                                            Brush.linearGradient(
                                                colors = listOf(
                                                    Color.White.copy(alpha = 0.34f),
                                                    accentGlow.copy(alpha = 0.24f),
                                                    Color.White.copy(alpha = 0.10f),
                                                    secondaryGlow.copy(alpha = 0.22f)
                                                )
                                            )
                                        }
                                        Modifier.border(
                                            width = 1.dp,
                                            brush = artworkRimBrush,
                                            shape = coverShape
                                        )
                                    }
                                    ArtworkImage(
                                        url = track.artworkUrl,
                                        contentDescription = track.title,
                                        maxDecodePx = if (perf.isLowRamDevice) 640 else 1080,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .then(artBorderModifier),
                                        shape = coverShape
                                    )
                                }
                            }
                        }
                    }

                    if (perf.isLowRamDevice) {
                        stageContent(stageModeKey)
                    } else {
                        AnimatedContent(
                            targetState = stageModeKey,
                            transitionSpec = {
                                (fadeIn(tween(240)) + scaleIn(initialScale = 0.95f, animationSpec = tween(240)))
                                    .togetherWith(fadeOut(tween(170)) + scaleOut(targetScale = 0.96f, animationSpec = tween(170)))
                                    .using(SizeTransform(clip = false))
                            },
                            label = "player_stage_switch",
                            content = { stageKey -> stageContent(stageKey) }
                        )
                    }
                }

                if (isCompactHeight) Spacer(Modifier.height(22.dp)) else Spacer(Modifier.weight(0.75f))

                // Editorial Track Metadata + Crisp Action Circles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val trackTitleContent: @Composable (Track) -> Unit = { active ->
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
                                modifier = if (!perf.isLowRamDevice) {
                                    Modifier.basicMarquee(
                                        iterations = 1,
                                        initialDelayMillis = 1500,
                                        repeatDelayMillis = 2400
                                    )
                                } else Modifier
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = active.artistName,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 16.sp,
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

                    if (perf.isLowRamDevice) {
                        Box(modifier = Modifier.weight(1f)) {
                            trackTitleContent(track)
                        }
                    } else {
                        AnimatedContent(
                            targetState = track,
                            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) },
                            modifier = Modifier.weight(1f),
                            label = "track_title_fade",
                            content = { active -> trackTitleContent(active) }
                        )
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
                            .graphicsLayer { scaleX = likeScale; scaleY = likeScale }
                            .testTag("player_like_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = stringResource(R.string.cd_like_track),
                                tint = if (isLiked) com.example.ui.theme.CoralCrimson else onPlayerPrimary.copy(alpha = 0.90f),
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
                                when {
                                    downloadProgress != null && downloadProgress <= 0.03f -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = Color.White,
                                            trackColor = Color.White.copy(alpha = 0.22f),
                                            strokeWidth = 2.4.dp
                                        )
                                    }
                                    downloadProgress != null -> {
                                        CircularProgressIndicator(
                                            progress = { downloadProgress.coerceIn(0.05f, 1f) },
                                            modifier = Modifier.size(22.dp),
                                            color = Color.White,
                                            trackColor = Color.White.copy(alpha = 0.22f),
                                            strokeWidth = 2.4.dp
                                        )
                                    }
                                    else -> {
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

                Spacer(Modifier.height(20.dp))

                // Isolated progress scrubber & timestamps leaf (260ms ticks never recompose FullPlayerOverlay)
                FullPlayerProgressSection(
                    trackId = track.id,
                    isLocal = track.isLocal,
                    isBuffering = playbackState.isBuffering,
                    isPlaying = playbackState.isPlaying,
                    currentQuality = currentQuality,
                    audioCodecBadge = playbackState.audioCodecBadge,
                    fallbackPositionMs = playbackState.positionMs,
                    fallbackBufferedMs = playbackState.bufferedPositionMs,
                    fallbackDurationMs = effectiveDurationMs,
                    progressFlow = progressFlow,
                    wavePalette = wavePalette,
                    onPlayerPrimary = onPlayerPrimary,
                    onPlayerSecondary = onPlayerSecondary,
                    onSeekTo = onSeekTo,
                    onOpenQualitySheet = { showQualitySheet = true }
                )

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
                val prevInteraction = if (perf.isLowRamDevice) null else remember { MutableInteractionSource() }
                val playInteraction = if (perf.isLowRamDevice) null else remember { MutableInteractionSource() }
                val nextInteraction = if (perf.isLowRamDevice) null else remember { MutableInteractionSource() }
                val prevModifier = if (prevInteraction == null) {
                    Modifier.size(56.dp).testTag("player_prev_button")
                } else {
                    val prevPressed by prevInteraction.collectIsPressedAsState()
                    val prevScale by animateFloatAsState(
                        targetValue = if (prevPressed) 0.86f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        label = "prev_scale"
                    )
                    Modifier
                        .size(56.dp)
                        .graphicsLayer { scaleX = prevScale; scaleY = prevScale }
                        .testTag("player_prev_button")
                }
                val playModifier = if (playInteraction == null) {
                    Modifier.size(72.dp).testTag("player_play_pause_button")
                } else {
                    val playPressed by playInteraction.collectIsPressedAsState()
                    val playScale by animateFloatAsState(
                        targetValue = if (playPressed) 0.90f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        label = "play_scale"
                    )
                    Modifier
                        .size(72.dp)
                        .graphicsLayer { scaleX = playScale; scaleY = playScale }
                        .testTag("player_play_pause_button")
                }
                val nextModifier = if (nextInteraction == null) {
                    Modifier.size(56.dp).testTag("player_next_button")
                } else {
                    val nextPressed by nextInteraction.collectIsPressedAsState()
                    val nextScale by animateFloatAsState(
                        targetValue = if (nextPressed) 0.86f else 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                        label = "next_scale"
                    )
                    Modifier
                        .size(56.dp)
                        .graphicsLayer { scaleX = nextScale; scaleY = nextScale }
                        .testTag("player_next_button")
                }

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
                        modifier = prevModifier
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
                        modifier = playModifier
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (playbackState.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = Color(0xFF0C0E14),
                                    strokeWidth = 2.8.dp
                                )
                            } else if (perf.isLowRamDevice) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    tint = Color(0xFF0C0E14),
                                    modifier = Modifier.size(40.dp)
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
                        modifier = nextModifier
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
                    val upcomingQueueCount = (playbackState.queue.size - playbackState.currentIndex - 1).coerceAtLeast(0)
                    MinimalToolAction(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        label = if (upcomingQueueCount > 0) "Queue ($upcomingQueueCount)" else "Queue",
                        active = upcomingQueueCount > 0,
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
            currentFormat = currentFormat,
            radioAutoplayEnabled = radioAutoplayEnabled,
            activeCodecBadge = playbackState.audioCodecBadge,
            onDismiss = { showQualitySheet = false },
            onSelectQuality = { q ->
                onAudioQualityChange(q)
                showQualitySheet = false
            },
            onSelectFormat = onAudioFormatChange,
            onToggleRadioAutoplay = onRadioAutoplayChange,
            onRefreshStream = onRefreshStream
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
        val sheetProgress = progressFlow?.collectAsStateWithLifecycle()?.value
        LyricsAndChaptersBottomSheet(
            lyrics = playbackState.lyrics,
            isLoadingLyrics = playbackState.isLoadingLyrics,
            chapters = playbackState.chapters,
            positionMs = sheetProgress?.positionMs ?: playbackState.positionMs,
            onSeekTo = onSeekTo,
            onDismiss = { showLyricsChaptersSheet = false }
        )
    }
}

@Composable
private fun FullPlayerProgressSection(
    trackId: String,
    isLocal: Boolean,
    isBuffering: Boolean,
    isPlaying: Boolean,
    currentQuality: AudioQualityPreference,
    audioCodecBadge: String,
    fallbackPositionMs: Long,
    fallbackBufferedMs: Long,
    fallbackDurationMs: Long,
    progressFlow: StateFlow<PlaybackProgress>?,
    wavePalette: MusicAdaptiveWavePalette,
    onPlayerPrimary: Color,
    onPlayerSecondary: Color,
    onSeekTo: (Long) -> Unit,
    onOpenQualitySheet: () -> Unit
) {
    val fallbackState = rememberUpdatedState(
        PlaybackProgress(fallbackPositionMs, fallbackBufferedMs, fallbackDurationMs)
    )
    val progressState: State<PlaybackProgress> = progressFlow?.collectAsStateWithLifecycle() ?: fallbackState

    val isScrubbingState = remember(trackId) { mutableStateOf(false) }
    val scrubFractionState = remember(trackId) { mutableFloatStateOf(0f) }

    SonoraAudioScrubber(
        progressState = progressState,
        fallbackDurationMs = fallbackDurationMs,
        isScrubbingState = isScrubbingState,
        scrubFractionState = scrubFractionState,
        wavePalette = wavePalette,
        onScrubStartOrMove = { f ->
            isScrubbingState.value = true
            scrubFractionState.floatValue = f
        },
        onScrubFinish = { f ->
            scrubFractionState.floatValue = f
            val effectiveDur = progressState.value.durationMs.takeIf { it > 0L } ?: fallbackDurationMs
            if (effectiveDur > 0L) {
                onSeekTo((f * effectiveDur.toFloat()).toLong())
            }
            isScrubbingState.value = false
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("player_seek_slider")
    )

    Spacer(Modifier.height(2.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiveProgressTimestampText(
            progressState = progressState,
            fallbackDurationMs = fallbackDurationMs,
            isScrubbingState = isScrubbingState,
            scrubFractionState = scrubFractionState,
            color = onPlayerSecondary
        )

        val qualityText = remember(isBuffering, isPlaying, currentQuality, audioCodecBadge, isLocal) {
            if (isBuffering && !isPlaying) {
                "BUFFERING…"
            } else {
                buildString {
                    append(currentQuality.badge)
                    val codec = audioCodecBadge.substringBefore("·").trim()
                    if (codec.isNotBlank() && !codec.equals("LOCAL", ignoreCase = true)) {
                        append(" · ")
                        append(codec)
                    } else if (isLocal) {
                        append(" · HI-RES")
                    }
                }
            }
        }
        Surface(
            onClick = onOpenQualitySheet,
            color = com.example.ui.theme.ObsidianSurfaceContainerHigh.copy(alpha = 0.80f),
            contentColor = onPlayerPrimary,
            border = BorderStroke(0.8.dp, com.example.ui.theme.ObsidianSpecularBorder),
            shape = CircleShape,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("player_quality_badge")
        ) {
            Text(
                text = qualityText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp
                ),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }

        LiveDurationText(
            progressState = progressState,
            fallbackDurationMs = fallbackDurationMs,
            color = onPlayerSecondary
        )
    }
}

@Composable
private fun LiveProgressTimestampText(
    progressState: State<PlaybackProgress>,
    fallbackDurationMs: Long,
    isScrubbingState: State<Boolean>,
    scrubFractionState: State<Float>,
    color: Color
) {
    val displaySec by remember(progressState, isScrubbingState, scrubFractionState, fallbackDurationMs) {
        derivedStateOf {
            val prog = progressState.value
            val effectiveDurationMs = prog.durationMs.takeIf { it > 0L } ?: fallbackDurationMs
            val displayPosMs = if (isScrubbingState.value) {
                (scrubFractionState.value * effectiveDurationMs.coerceAtLeast(1L).toFloat()).toLong()
            } else {
                prog.positionMs
            }
            (displayPosMs / 1000L).coerceAtLeast(0L)
        }
    }
    Text(
        text = formatMillis(displaySec * 1000L),
        style = com.example.ui.theme.NumericReadoutStyle.copy(fontSize = 12.sp),
        color = color
    )
}

@Composable
private fun LiveDurationText(
    progressState: State<PlaybackProgress>,
    fallbackDurationMs: Long,
    color: Color
) {
    val durationSec by remember(progressState, fallbackDurationMs) {
        derivedStateOf {
            val effectiveDurationMs = progressState.value.durationMs.takeIf { it > 0L } ?: fallbackDurationMs
            (effectiveDurationMs / 1000L).coerceAtLeast(0L)
        }
    }
    Text(
        text = formatMillis(durationSec * 1000L),
        style = com.example.ui.theme.NumericReadoutStyle.copy(fontSize = 12.sp),
        color = color
    )
}

/**
 * Apple Music / Tidal inspired tactile progress scrubber synced to the song's adaptive liquid wave palette:
 * - Clean frosted translucent track (`4.dp` resting -> `7.5.dp` while scrubbing)
 * - Music-adapted prism progress filament + buffered cushion rail
 * - Minimal crisp thumb that smoothly blooms on drag
 */
@Composable
private fun SonoraAudioScrubber(
    progressState: State<PlaybackProgress>,
    fallbackDurationMs: Long,
    isScrubbingState: State<Boolean>,
    scrubFractionState: State<Float>,
    wavePalette: MusicAdaptiveWavePalette,
    onScrubStartOrMove: (Float) -> Unit,
    onScrubFinish: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val isScrubbing = isScrubbingState.value
    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 7.5.dp else 4.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "scrubber_height"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isScrubbing) 8.5.dp else 5.5.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "scrubber_thumb"
    )

    val lastDragFraction = remember { mutableFloatStateOf(0f) }
    val latestOnScrubStartOrMove by rememberUpdatedState(onScrubStartOrMove)
    val latestOnScrubFinish by rememberUpdatedState(onScrubFinish)

    val progressBrush = remember(wavePalette) {
        Brush.horizontalGradient(
            colors = listOf(
                wavePalette.wavePrimary,
                wavePalette.wavePrism,
                wavePalette.waveSecondary,
                Color.White
            )
        )
    }

    Box(
        modifier = modifier
            .height(48.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val target = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                    lastDragFraction.floatValue = target
                    latestOnScrubStartOrMove(target)
                    latestOnScrubFinish(target)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val target = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                        lastDragFraction.floatValue = target
                        latestOnScrubStartOrMove(target)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val target = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.992f)
                        lastDragFraction.floatValue = target
                        latestOnScrubStartOrMove(target)
                    },
                    onDragEnd = { latestOnScrubFinish(lastDragFraction.floatValue.coerceIn(0f, 0.992f)) },
                    onDragCancel = { latestOnScrubFinish(lastDragFraction.floatValue.coerceIn(0f, 0.992f)) }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
        ) {
            val prog = progressState.value
            val durFloat = (prog.durationMs.takeIf { it > 0L } ?: fallbackDurationMs).coerceAtLeast(1L).toFloat()
            val liveFraction = (prog.positionMs.toFloat() / durFloat).coerceIn(0f, 1f)
            val bufferedFraction = (prog.bufferedPositionMs.toFloat() / durFloat).coerceIn(liveFraction, 1f)
            val scrubbingNow = isScrubbingState.value
            val activeFraction = if (scrubbingNow) scrubFractionState.value else liveFraction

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
                    color = wavePalette.crystalRim.copy(alpha = 0.34f),
                    topLeft = Offset(0f, cy - h / 2f),
                    size = Size(bufferedW, h),
                    cornerRadius = corner
                )
            }

            val activeW = (size.width * activeFraction.coerceIn(0f, 1f)).coerceIn(0f, size.width)
            if (activeW > 0f) {
                drawRoundRect(
                    brush = progressBrush,
                    topLeft = Offset(0f, cy - h / 2f),
                    size = Size(activeW, h),
                    cornerRadius = corner
                )
            }

            val r = thumbRadius.toPx()
            val thumbX = activeW.coerceIn(r, (size.width - r).coerceAtLeast(r))
            if (scrubbingNow) {
                drawCircle(
                    color = wavePalette.wavePrimary.copy(alpha = 0.34f),
                    radius = r * 1.85f,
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
            .minimumInteractiveComponentSize()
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
                fontSize = 11.sp,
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

private fun findActiveLyricIndex(lines: List<com.example.model.LyricLine>, posMs: Long): Int {
    if (lines.isEmpty()) return -1
    var lo = 0
    var hi = lines.lastIndex
    var best = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val t = lines[mid].timeMs
            ?: return lines.indexOfLast { it.timeMs != null && it.timeMs <= posMs }
        if (t <= posMs) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return best
}

@Composable
private fun InlineLyricsStageCard(
    lyrics: TrackLyrics?,
    isLoadingLyrics: Boolean,
    progressFlow: StateFlow<PlaybackProgress>?,
    fallbackPositionMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val liveProgressState = progressFlow?.collectAsStateWithLifecycle()
    val shape = remember { RoundedCornerShape(22.dp) }
    val listState = rememberLazyListState()
    val lines = lyrics?.syncedLines.orEmpty()
    val isSynced = lyrics?.isSynced == true
    val latestFallbackPos by rememberUpdatedState(fallbackPositionMs)
    val activeIdx by remember(lines, isSynced, liveProgressState) {
        derivedStateOf {
            val posMs = liveProgressState?.value?.positionMs ?: latestFallbackPos
            if (isSynced) findActiveLyricIndex(lines, posMs)
            else -1
        }
    }

    LaunchedEffect(activeIdx, perf.isLowRamDevice) {
        if (activeIdx >= 0) {
            val targetIdx = (activeIdx - 1).coerceAtLeast(0)
            runCatching {
                if (perf.isLowRamDevice) {
                    listState.scrollToItem(targetIdx)
                } else {
                    listState.animateScrollToItem(targetIdx)
                }
            }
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
