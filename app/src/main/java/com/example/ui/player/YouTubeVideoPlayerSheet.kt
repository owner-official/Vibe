package com.example.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.remote.NetworkModule
import com.example.data.remote.YouTubeVideoClient
import com.example.model.ResolvedVideoStream
import com.example.model.VideoQualityOption
import com.example.model.YouTubeVideoItem
import com.example.model.formatDuration
import com.example.model.formatMillis
import com.example.player.SonoraLoadErrorHandlingPolicy
import com.example.player.YouTubeChunkedDataSource
import com.example.ui.components.AnimatedSoundBars
import com.example.ui.components.ArtworkImage
import com.example.ui.theme.LocalCoverPalette
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Dual-Mode In-App YouTube Video & Audio-Only Streaming Player.
 *
 * - Fetches BOTH multi-quality Video+Audio streams AND dedicated Audio-Only streams.
 * - Lets users toggle seamlessly between **Video** and **Audio Only** at the exact current
 *   playback position without restarting, or hand the audio off to **Background Audio**
 *   (MiniPlayer + notification controls) in one tap.
 * - Uses rolling 1-minute progressive buffering (`minBufferMs = 20s`, `maxBufferMs = 60s`).
 */
@OptIn(UnstableApi::class)
@Composable
fun YouTubeVideoPlayerOverlay(
    video: YouTubeVideoItem,
    initialAudioOnly: Boolean = false,
    relatedVideos: List<YouTubeVideoItem>,
    resolveStream: suspend (String) -> ResolvedVideoStream?,
    onSelectVideo: (YouTubeVideoItem, Boolean) -> Unit,
    onPlayInBackgroundAudio: (YouTubeVideoItem, Long) -> Unit = { _, _ -> },
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val coverPalette = LocalCoverPalette.current

    var isAudioOnly by remember(video.videoId, initialAudioOnly) { mutableStateOf(initialAudioOnly) }
    var isFullscreen by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    var showQualityMenu by remember { mutableStateOf(false) }

    var resolvedStream by remember(video.videoId) { mutableStateOf<ResolvedVideoStream?>(null) }
    var selectedQualityIndex by remember(video.videoId) { mutableIntStateOf(0) }
    var triedOptionIndices by remember(video.videoId) { mutableStateOf(setOf<Int>()) }
    var audioFallbackStep by remember(video.videoId) { mutableIntStateOf(0) }
    var isResolving by remember(video.videoId) { mutableStateOf(true) }
    var errorMessage by remember(video.videoId) { mutableStateOf<String?>(null) }
    var retryNonce by remember(video.videoId) { mutableIntStateOf(0) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var bufferedMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var durationMs by remember(video.videoId) { mutableLongStateOf(video.durationSeconds * 1000L) }
    var videoAspectRatio by remember(video.videoId) { mutableFloatStateOf(16f / 9f) }

    var pendingSeekMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var lastSeekAtMs by remember(video.videoId) { mutableLongStateOf(0L) }
    var seekSnapRetried by remember(video.videoId) { mutableStateOf(false) }
    var lastGoodPlayingPosMs by remember(video.videoId) { mutableLongStateOf(0L) }

    // Double-tap seek visual feedback ("-10s" / "+10s")
    var seekFlashLabel by remember { mutableStateOf<String?>(null) }

    val activeHeadersRef = remember { AtomicReference<Map<String, String>>(emptyMap()) }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
        } else {
            onClose()
        }
    }

    LaunchedEffect(seekFlashLabel) {
        if (seekFlashLabel != null) {
            delay(650L)
            seekFlashLabel = null
        }
    }

    // Manage orientation cleanly for fullscreen mode (never force landscape in Audio Only mode)
    LaunchedEffect(isFullscreen, isAudioOnly) {
        if (isAudioOnly && isFullscreen) {
            isFullscreen = false
        }
        activity?.requestedOrientation = if (isFullscreen && !isAudioOnly) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    val videoDsFactory = remember {
        val httpClient = NetworkModule.rawHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val reqUrl = original.url.toString()
                val headers = com.example.data.remote.LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                    url = reqUrl,
                    preferredHeaders = activeHeadersRef.get()
                )
                val rb = original.newBuilder()
                var hasUa = original.header("User-Agent") != null
                headers.forEach { (k, v) ->
                    if (v.isNotBlank()) {
                        rb.header(k, v)
                        if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                    }
                }
                if (!hasUa) {
                    rb.header(
                        "User-Agent",
                        com.example.data.remote.BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT
                    )
                }
                chain.proceed(rb.build())
            }
            .build()
        val okFactory = OkHttpDataSource.Factory(httpClient)
        val chunkedFactory = YouTubeChunkedDataSource.Factory(okFactory)
        DefaultDataSource.Factory(context, chunkedFactory)
    }

    val videoMediaSourceFactory = remember(videoDsFactory) {
        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        DefaultMediaSourceFactory(videoDsFactory, extractorsFactory)
            .setLoadErrorHandlingPolicy(SonoraLoadErrorHandlingPolicy(2))
    }

    val exoPlayer = remember {
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                45_000,  // minBufferMs (sustain smooth playback well past 60s)
                150_000, // maxBufferMs (avoid pausing at 60s and letting GVS drop connections)
                1_000,   // bufferForPlaybackMs (fast playback start)
                2_200    // bufferForPlaybackAfterRebufferMs
            )
            .setBackBuffer(15_000, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(videoMediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
                    if (cur > 0L) lastGoodPlayingPosMs = cur
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> isBuffering = true
                    Player.STATE_READY -> {
                        val curExo = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val targetPos = if (pendingSeekMs > 2_000L && System.currentTimeMillis() - lastSeekAtMs <= 30_000L) {
                            pendingSeekMs
                        } else 0L
                        if (targetPos > 2_000L && curExo < 1_800L) {
                            if (!seekSnapRetried) {
                                seekSnapRetried = true
                                lastSeekAtMs = System.currentTimeMillis()
                                exoPlayer.seekTo(targetPos)
                                return
                            } else {
                                // Stream snapped to 0 on seek: cycle to a seekable option / fresh client at targetPos!
                                seekSnapRetried = false
                                val stream = resolvedStream
                                if (isAudioOnly && stream != null) {
                                    audioFallbackStep += 1
                                    return
                                }
                                val activeOpt = stream?.options?.getOrNull(selectedQualityIndex)
                                if (stream != null) {
                                    YouTubeVideoClient.markClientFailed(video.videoId, stream.resolvedVia, activeOpt?.videoUrl)
                                }
                                val updatedTried = triedOptionIndices + selectedQualityIndex
                                val nextUntried = stream?.options?.indices?.firstOrNull { idx ->
                                    idx !in updatedTried && (stream.options[idx].isDash || stream.options[idx].isHls || stream.options[idx].audioUrl == null)
                                }
                                if (nextUntried != null) {
                                    triedOptionIndices = updatedTried
                                    selectedQualityIndex = nextUntried
                                    return
                                } else {
                                    retryNonce++
                                    return
                                }
                            }
                        } else if (targetPos > 2_000L && kotlin.math.abs(curExo - targetPos) <= 6_000L) {
                            pendingSeekMs = 0L
                            seekSnapRetried = false
                        }
                        isBuffering = false
                        errorMessage = null
                        val d = exoPlayer.duration
                        if (d != C.TIME_UNSET && d > 0L) durationMs = d
                    }
                    Player.STATE_ENDED -> {
                        isBuffering = false
                        isPlaying = false
                        val d = exoPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: durationMs
                        val endedPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val resumeAt = maxOf(
                            endedPos,
                            lastGoodPlayingPosMs,
                            if (System.currentTimeMillis() - lastSeekAtMs <= 45_000L) pendingSeekMs else 0L,
                            positionMs
                        )
                        val prematureEof = d >= 60_000L && (endedPos < d - 14_000L || resumeAt < d - 14_000L)
                        val stream = resolvedStream
                        if (prematureEof && stream != null) {
                            pendingSeekMs = resumeAt.coerceIn(1_000L, (d - 2_000L).coerceAtLeast(1_000L))
                            lastSeekAtMs = System.currentTimeMillis()
                            positionMs = pendingSeekMs
                            val activeOpt = stream.options.getOrNull(selectedQualityIndex)
                            val failedUrl = if (isAudioOnly) {
                                stream.audioOnlyUrl ?: activeOpt?.audioUrl ?: activeOpt?.videoUrl
                            } else {
                                activeOpt?.videoUrl
                            }
                            YouTubeVideoClient.markClientFailed(video.videoId, stream.resolvedVia, failedUrl)
                            if (isAudioOnly) {
                                val audioCandidates = buildList {
                                    stream.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { add(it) }
                                    stream.options.mapNotNull { it.audioUrl?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }.forEach { add(it) }
                                    stream.options.filter { it.isHls }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                                    stream.options.filter { !it.isHls && it.audioUrl == null }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                                }.distinct()
                                if (audioFallbackStep + 1 < audioCandidates.size) {
                                    audioFallbackStep += 1
                                } else if (retryNonce < 3) {
                                    com.example.data.remote.BotBypassAudioResolver.evictCachedVideoAudio(video.videoId)
                                    retryNonce++
                                }
                            } else {
                                val updatedTried = triedOptionIndices + selectedQualityIndex
                                val nextUntried = stream.options.indices.firstOrNull { idx ->
                                    idx !in updatedTried && (stream.options[idx].isDash || stream.options[idx].isHls || stream.options[idx].audioUrl == null)
                                }
                                if (nextUntried != null) {
                                    triedOptionIndices = updatedTried
                                    selectedQualityIndex = nextUntried
                                } else {
                                    retryNonce++
                                }
                            }
                            return
                        }
                        showControls = true
                    }
                    else -> Unit
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspectRatio = (videoSize.width.toFloat() / videoSize.height.toFloat())
                        .coerceIn(0.6f, 2.4f)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val stream = resolvedStream
                val activeOpt = stream?.options?.getOrNull(selectedQualityIndex)
                val failedUrl = if (isAudioOnly) {
                    stream?.audioOnlyUrl ?: activeOpt?.audioUrl ?: activeOpt?.videoUrl
                } else {
                    activeOpt?.videoUrl
                }
                val failedTag = if (stream != null) {
                    YouTubeVideoClient.markClientFailed(video.videoId, stream.resolvedVia, failedUrl)
                    YouTubeVideoClient.inferClientTag(stream.resolvedVia, failedUrl)
                } else ""
                val resumeAt = maxOf(
                    exoPlayer.currentPosition.coerceAtLeast(0L),
                    lastGoodPlayingPosMs,
                    if (System.currentTimeMillis() - lastSeekAtMs <= 45_000L) pendingSeekMs else 0L,
                    positionMs
                )
                if (resumeAt > 1_500L) {
                    pendingSeekMs = resumeAt
                    lastSeekAtMs = System.currentTimeMillis()
                    positionMs = resumeAt
                }

                if (isAudioOnly && stream != null) {
                    val audioCandidates = buildList {
                        stream.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { add(it) }
                        stream.options.mapNotNull { it.audioUrl?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }.forEach { add(it) }
                        stream.options.filter { it.isHls }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                        stream.options.filter { !it.isHls && it.audioUrl == null }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                    }.distinct()
                    if (audioFallbackStep + 1 < audioCandidates.size) {
                        audioFallbackStep += 1
                        return
                    } else if (retryNonce < 3) {
                        com.example.data.remote.BotBypassAudioResolver.evictCachedVideoAudio(video.videoId)
                        retryNonce++
                        return
                    }
                } else if (!isAudioOnly && stream != null) {
                    val updatedTried = triedOptionIndices + selectedQualityIndex
                    val nextUntried = stream.options.indices.firstOrNull { idx ->
                        if (idx in updatedTried) return@firstOrNull false
                        val cand = stream.options[idx]
                        val candTag = YouTubeVideoClient.inferClientTag(stream.resolvedVia, cand.videoUrl)
                        val isMuxedFallbackAfterDash = activeOpt?.isDash == true && !cand.isDash && cand.audioUrl == null
                        val sameFailedClient = failedTag.isNotBlank() && candTag == failedTag && !cand.isHls && !isMuxedFallbackAfterDash
                        !sameFailedClient
                    }
                    if (nextUntried != null) {
                        triedOptionIndices = updatedTried
                        selectedQualityIndex = nextUntried
                        return
                    } else if (retryNonce < 3) {
                        retryNonce++
                        return
                    }
                }
                isBuffering = false
                isPlaying = false
                errorMessage = "Could not play this stream right now. Tap Retry."
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    // Resolve both Video + Audio-Only streams whenever active video or retry changes
    LaunchedEffect(video.videoId, retryNonce) {
        isResolving = true
        isBuffering = true
        errorMessage = null
        resolvedStream = null
        triedOptionIndices = emptySet()
        audioFallbackStep = 0
        exoPlayer.stop()
        exoPlayer.clearMediaItems()

        val resolved = runCatching { resolveStream(video.videoId) }.getOrNull()
        if (resolved == null || (resolved.options.isEmpty() && resolved.audioOnlyUrl.isNullOrBlank())) {
            isResolving = false
            isBuffering = false
            errorMessage = "Could not fetch video stream. Check connection and tap Retry."
        } else {
            resolvedStream = resolved
            val initialIdx = resolved.defaultOptionIndex.coerceIn(0, (resolved.options.size - 1).coerceAtLeast(0))
            selectedQualityIndex = initialIdx
            triedOptionIndices = setOf(initialIdx)
            if (resolved.durationMs > 0L) durationMs = resolved.durationMs
            isResolving = false
        }
    }

    // Load either Video+Audio OR dedicated Audio-Only stream while preserving exact timestamp!
    LaunchedEffect(resolvedStream, selectedQualityIndex, isAudioOnly, audioFallbackStep) {
        val stream = resolvedStream ?: return@LaunchedEffect
        val resumePos = maxOf(
            exoPlayer.currentPosition.coerceAtLeast(0L),
            if (System.currentTimeMillis() - lastSeekAtMs <= 45_000L) pendingSeekMs else 0L,
            positionMs,
            lastGoodPlayingPosMs
        ).coerceAtLeast(0L)
        if (resumePos > 1_500L) {
            pendingSeekMs = resumePos
            lastSeekAtMs = System.currentTimeMillis()
        }
        activeHeadersRef.set(stream.requestHeaders)
        errorMessage = null
        isBuffering = true

        // Disable video decoding completely in Audio-Only mode (saves battery & bandwidth even on HLS/muxed!)
        exoPlayer.setSeekParameters(if (isAudioOnly) SeekParameters.DEFAULT else SeekParameters.CLOSEST_SYNC)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, isAudioOnly)
            .build()

        fun buildMediaItemForUrl(url: String, forceHls: Boolean = false): MediaItem {
            val builder = MediaItem.Builder().setUri(Uri.parse(url))
            if (forceHls || YouTubeChunkedDataSource.isPassthroughUrl(url)) {
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            return builder.build()
        }

        val mediaSource = if (isAudioOnly) {
            val audioCandidates = buildList {
                stream.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { add(it) }
                stream.options.mapNotNull { it.audioUrl?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }.forEach { add(it) }
                stream.options.filter { it.isHls }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                stream.options.filter { !it.isHls && it.audioUrl == null }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
            }.distinct()
            val audioUrl = audioCandidates.getOrNull(audioFallbackStep)
                ?: stream.options.getOrNull(selectedQualityIndex)?.videoUrl
                ?: return@LaunchedEffect
            videoMediaSourceFactory.createMediaSource(buildMediaItemForUrl(audioUrl))
        } else {
            val option = stream.options.getOrNull(selectedQualityIndex) ?: return@LaunchedEffect
            val dashManifest = if (option.isDash && !option.dashManifestXml.isNullOrBlank()) {
                com.example.player.LibreTubeDashHelper.parseDashManifest(option.dashManifestXml)
            } else null
            when {
                dashManifest != null -> {
                    androidx.media3.exoplayer.dash.DashMediaSource.Factory(videoDsFactory)
                        .setLoadErrorHandlingPolicy(SonoraLoadErrorHandlingPolicy(2))
                        .createMediaSource(dashManifest)
                }
                !option.isHls && !option.audioUrl.isNullOrBlank() -> {
                    val videoSrc = videoMediaSourceFactory.createMediaSource(buildMediaItemForUrl(option.videoUrl))
                    val audioSrc = videoMediaSourceFactory.createMediaSource(buildMediaItemForUrl(option.audioUrl))
                    MergingMediaSource(true, videoSrc, audioSrc)
                }
                else -> {
                    videoMediaSourceFactory.createMediaSource(
                        buildMediaItemForUrl(option.videoUrl, forceHls = option.isHls)
                    )
                }
            }
        }

        exoPlayer.setMediaSource(mediaSource, resumePos.coerceAtLeast(0L))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    // Smooth playhead & rolling buffer poller (holds seek target while buffering + recovers stalls/trickles)
    LaunchedEffect(exoPlayer) {
        var stallSinceMs = 0L
        var totalBufSinceMs = 0L
        var lastBufMs = -1L
        var lastPosMs = -1L
        var seenSeekAtMs = 0L
        while (true) {
            val now = System.currentTimeMillis()
            if (lastSeekAtMs > seenSeekAtMs) {
                seenSeekAtMs = lastSeekAtMs
                stallSinceMs = now
                totalBufSinceMs = now
                lastBufMs = -1L
            }
            val p = exoPlayer.currentPosition.coerceAtLeast(0L)
            val holdSeek = pendingSeekMs > 0L && (now - lastSeekAtMs) <= 25_000L
            if (holdSeek && p < 1_500L && exoPlayer.playbackState != Player.STATE_READY) {
                positionMs = pendingSeekMs
            } else if (p > 0L || exoPlayer.isPlaying) {
                positionMs = p
                if (exoPlayer.isPlaying) lastGoodPlayingPosMs = p
                if (pendingSeekMs > 0L && kotlin.math.abs(p - pendingSeekMs) <= 3_500L) {
                    pendingSeekMs = 0L
                }
            }
            val b = exoPlayer.bufferedPosition.coerceAtLeast(positionMs)
            bufferedMs = b
            val d = exoPlayer.duration
            if (d != C.TIME_UNSET && d > 0L) durationMs = d

            if (exoPlayer.playbackState == Player.STATE_BUFFERING && exoPlayer.playWhenReady && !isResolving && errorMessage == null) {
                if ((now - lastSeekAtMs) < 2_500L) {
                    stallSinceMs = now
                    totalBufSinceMs = now
                    lastPosMs = positionMs
                    lastBufMs = b
                    delay(250L)
                    continue
                }
                if (totalBufSinceMs == 0L) totalBufSinceMs = now
                val activelyAdvancing = lastBufMs >= 0L && b > lastBufMs + (if (!isAudioOnly) 2_000L else 500L)
                val bufferedLeadMs = (b - positionMs).coerceAtLeast(0L)
                val capHit = !isAudioOnly &&
                    (now - totalBufSinceMs) >= 22_000L &&
                    bufferedLeadMs < 4_500L &&
                    !activelyAdvancing
                if (!capHit && (stallSinceMs == 0L || positionMs != lastPosMs || activelyAdvancing)) {
                    stallSinceMs = now
                    lastPosMs = positionMs
                    lastBufMs = b
                } else if (capHit || (now - stallSinceMs) >= (if (!isAudioOnly) 12_000L else 15_000L)) {
                    stallSinceMs = 0L
                    totalBufSinceMs = 0L
                    lastBufMs = -1L
                    val stream = resolvedStream
                    val activeOpt = stream?.options?.getOrNull(selectedQualityIndex)
                    val failedUrl = if (isAudioOnly) {
                        stream?.audioOnlyUrl ?: activeOpt?.audioUrl ?: activeOpt?.videoUrl
                    } else {
                        activeOpt?.videoUrl
                    }
                    val failedTag = if (stream != null) {
                        YouTubeVideoClient.markClientFailed(video.videoId, stream.resolvedVia, failedUrl)
                        YouTubeVideoClient.inferClientTag(stream.resolvedVia, failedUrl)
                    } else ""
                    val resumeAt = maxOf(positionMs, pendingSeekMs, lastGoodPlayingPosMs)
                    if (resumeAt > 1_500L) {
                        pendingSeekMs = resumeAt
                        lastSeekAtMs = now
                        seenSeekAtMs = now
                    }
                    if (isAudioOnly && stream != null) {
                        val audioCandidates = buildList {
                            stream.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { add(it) }
                            stream.options.mapNotNull { it.audioUrl?.takeIf { u -> u.startsWith("http", ignoreCase = true) } }.forEach { add(it) }
                            stream.options.filter { it.isHls }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                            stream.options.filter { !it.isHls && it.audioUrl == null }.map { it.videoUrl }.filter { it.startsWith("http", ignoreCase = true) }.forEach { add(it) }
                        }.distinct()
                        if (audioFallbackStep + 1 < audioCandidates.size) {
                            audioFallbackStep += 1
                        } else if (retryNonce < 3) {
                            com.example.data.remote.BotBypassAudioResolver.evictCachedVideoAudio(video.videoId)
                            retryNonce++
                        }
                    } else {
                        val updatedTried = triedOptionIndices + selectedQualityIndex
                        val nextOpt = stream?.options?.indices?.firstOrNull { idx ->
                            if (idx in updatedTried) return@firstOrNull false
                            val cand = stream.options[idx]
                            val candTag = YouTubeVideoClient.inferClientTag(stream.resolvedVia, cand.videoUrl)
                            cand.isHls || failedTag.isBlank() || candTag != failedTag
                        }
                        if (nextOpt != null) {
                            triedOptionIndices = updatedTried
                            selectedQualityIndex = nextOpt
                        } else if (retryNonce < 3) {
                            retryNonce++
                        }
                    }
                }
            } else {
                stallSinceMs = 0L
                totalBufSinceMs = 0L
                lastBufMs = -1L
            }
            delay(250L)
        }
    }

    // Auto-hide controls after 3.5s in Video mode while playing (keep controls accessible in Audio Only mode)
    LaunchedEffect(showControls, isPlaying, showQualityMenu, isAudioOnly) {
        if (!isAudioOnly && showControls && isPlaying && !showQualityMenu) {
            delay(3500L)
            showControls = false
        }
    }

    val activeOption: VideoQualityOption? = resolvedStream?.options?.getOrNull(selectedQualityIndex)
    val accentCyan = Color(0xFF00F5FF)
    val ytNeon = Color(0xFFFF2E63)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF06070B))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .testTag("youtube_video_player_overlay")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!isFullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
        ) {
            // Stage Viewport: Video Player OR Lush Audio-Only Stage (16:9 Portrait / Fullscreen Landscape)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (isFullscreen && !isAudioOnly) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.aspectRatio(16f / 9f)
                        }
                    )
                    .background(Color(0xFF05060A))
                    .pointerInput(isAudioOnly) {
                        detectTapGestures(
                            onTap = {
                                if (!isAudioOnly) showControls = !showControls
                            },
                            onDoubleTap = { offset ->
                                val isBack = offset.x < size.width / 2f
                                val delta = if (isBack) -10_000L else 10_000L
                                val base = if (pendingSeekMs > 0L && (System.currentTimeMillis() - lastSeekAtMs) <= 15_000L) {
                                    pendingSeekMs
                                } else {
                                    exoPlayer.currentPosition.coerceAtLeast(positionMs)
                                }
                                val next = (base + delta).coerceIn(0L, durationMs.coerceAtLeast(1L))
                                pendingSeekMs = next
                                lastSeekAtMs = System.currentTimeMillis()
                                seekSnapRetried = false
                                exoPlayer.seekTo(next)
                                positionMs = next
                                seekFlashLabel = if (isBack) "-10s" else "+10s"
                                showControls = true
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (!isAudioOnly) {
                    // Hardware-accelerated TextureView for crisp video rendering
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                keepScreenOn = true
                                exoPlayer.setVideoTextureView(this)
                            }
                        },
                        update = { tv ->
                            exoPlayer.setVideoTextureView(tv)
                        },
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(videoAspectRatio, matchHeightConstraintsFirst = true)
                    )
                } else {
                    // Premium Audio-Only Stage: Full-bleed blurred thumbnail + centered glowing art + live sound bars
                    AudioOnlyStageBackdrop(
                        thumbnailUrl = video.thumbnailUrl,
                        title = video.title,
                        isPlaying = isPlaying,
                        accentColor = coverPalette.accent
                    )
                }

                // Double-tap seek flash badge
                androidx.compose.animation.AnimatedVisibility(
                    visible = seekFlashLabel != null,
                    enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.82f, animationSpec = tween(140)),
                    exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.9f, animationSpec = tween(160))
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = CircleShape,
                        border = BorderStroke(1.dp, accentCyan.copy(alpha = 0.55f))
                    ) {
                        Text(
                            text = seekFlashLabel.orEmpty(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                        )
                    }
                }

                // Loading / Resolving Indicator
                if (isResolving || (isBuffering && errorMessage == null)) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f))
                            .border(0.8.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = accentCyan,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }

                // Error State Overlay with Retry
                if (errorMessage != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.82f))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { retryNonce++ },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ytNeon,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry")
                            }
                            if (!isAudioOnly) {
                                Surface(
                                    onClick = {
                                        errorMessage = null
                                        isAudioOnly = true
                                    },
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.14f),
                                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.28f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Rounded.Headphones,
                                            contentDescription = null,
                                            tint = accentCyan,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Try Audio Only", color = Color.White, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }

                // Sleek Frosted Overlay Controls (always visible in Audio-Only mode, auto-hiding in Video mode)
                androidx.compose.animation.AnimatedVisibility(
                    visible = (showControls || isAudioOnly) && errorMessage == null,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(220)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black.copy(alpha = if (isAudioOnly) 0.56f else 0.72f),
                                        0.38f to Color.Black.copy(alpha = 0.14f),
                                        0.64f to Color.Black.copy(alpha = 0.18f),
                                        1.0f to Color.Black.copy(alpha = 0.84f)
                                    )
                                )
                            )
                    ) {
                        // Top Bar: Back + Live Video/Audio Switcher + Quality Menu (in Video mode)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    if (isFullscreen) isFullscreen = false else onClose()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("video_player_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Close player",
                                    tint = Color.White
                                )
                            }

                            Spacer(Modifier.weight(1f))

                            // Live Segmented Video / Audio Only Switcher inside the player!
                            PlaybackModePillSwitch(
                                isAudioOnly = isAudioOnly,
                                onSelectAudioOnly = { targetAudioOnly ->
                                    isAudioOnly = targetAudioOnly
                                    if (targetAudioOnly) isFullscreen = false
                                }
                            )

                            val options = resolvedStream?.options.orEmpty()
                            if (!isAudioOnly && options.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Box {
                                    Surface(
                                        onClick = { showQualityMenu = true },
                                        shape = CircleShape,
                                        color = Color.Black.copy(alpha = 0.58f),
                                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.26f)),
                                        modifier = Modifier.testTag("video_quality_button")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Hd,
                                                contentDescription = "Video quality",
                                                tint = accentCyan,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                text = activeOption?.label ?: "Auto",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = Color.White
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showQualityMenu,
                                        onDismissRequest = { showQualityMenu = false }
                                    ) {
                                        options.forEachIndexed { idx, opt ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = opt.label,
                                                        fontWeight = if (idx == selectedQualityIndex) FontWeight.Bold else FontWeight.Normal,
                                                        color = if (idx == selectedQualityIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                                    )
                                                },
                                                onClick = {
                                                    selectedQualityIndex = idx
                                                    showQualityMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                        }

                        // Center Transport Controls (-10s, Play/Pause, +10s)
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalArrangement = Arrangement.spacedBy(26.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    val base = if (pendingSeekMs > 0L && (System.currentTimeMillis() - lastSeekAtMs) <= 15_000L) {
                                        pendingSeekMs
                                    } else {
                                        exoPlayer.currentPosition.coerceAtLeast(positionMs)
                                    }
                                    val next = (base - 10_000L).coerceAtLeast(0L)
                                    pendingSeekMs = next
                                    lastSeekAtMs = System.currentTimeMillis()
                                    seekSnapRetried = false
                                    exoPlayer.seekTo(next)
                                    positionMs = next
                                    seekFlashLabel = "-10s"
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Replay10,
                                    contentDescription = "Rewind 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            val playScale by animateFloatAsState(
                                targetValue = if (isPlaying) 1f else 1.07f,
                                animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
                                label = "video_play_scale"
                            )
                            Surface(
                                onClick = {
                                    if (exoPlayer.isPlaying) {
                                        exoPlayer.pause()
                                    } else {
                                        if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                            exoPlayer.seekTo(0L)
                                        }
                                        exoPlayer.play()
                                    }
                                },
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.95f),
                                contentColor = Color(0xFF0A0B10),
                                modifier = Modifier
                                    .size(56.dp)
                                    .scale(playScale)
                                    .shadow(14.dp, CircleShape, ambientColor = accentCyan, spotColor = Color.Black)
                                    .testTag("video_play_pause_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    val base = if (pendingSeekMs > 0L && (System.currentTimeMillis() - lastSeekAtMs) <= 15_000L) {
                                        pendingSeekMs
                                    } else {
                                        exoPlayer.currentPosition.coerceAtLeast(positionMs)
                                    }
                                    val next = (base + 10_000L)
                                        .coerceAtMost(durationMs.coerceAtLeast(1L))
                                    pendingSeekMs = next
                                    lastSeekAtMs = System.currentTimeMillis()
                                    seekSnapRetried = false
                                    exoPlayer.seekTo(next)
                                    positionMs = next
                                    seekFlashLabel = "+10s"
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Forward10,
                                    contentDescription = "Forward 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        // Bottom Scrub Bar + Time + Fullscreen Toggle
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            val totalFloat = durationMs.coerceAtLeast(1L).toFloat()
                            val playFrac = (positionMs.toFloat() / totalFloat).coerceIn(0f, 1f)
                            val bufFrac = (bufferedMs.toFloat() / totalFloat).coerceIn(playFrac, 1f)

                            VideoScrubberBar(
                                progress = playFrac,
                                buffered = bufFrac,
                                accentColor = if (isAudioOnly) coverPalette.accent else accentCyan,
                                onSeekFraction = { frac ->
                                    val target = (frac * totalFloat).toLong().coerceIn(0L, durationMs.coerceAtLeast(1L))
                                    pendingSeekMs = target
                                    lastSeekAtMs = System.currentTimeMillis()
                                    lastGoodPlayingPosMs = target
                                    seekSnapRetried = false
                                    positionMs = target
                                    when (exoPlayer.playbackState) {
                                        Player.STATE_IDLE -> retryNonce++
                                        Player.STATE_ENDED -> {
                                            exoPlayer.seekTo(target)
                                            exoPlayer.play()
                                        }
                                        else -> exoPlayer.seekTo(target)
                                    }
                                }
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${formatMillis(positionMs)} / ${formatMillis(durationMs)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White.copy(alpha = 0.92f)
                                )

                                if (!isAudioOnly) {
                                    IconButton(
                                        onClick = { isFullscreen = !isFullscreen },
                                        modifier = Modifier
                                            .size(40.dp)
                                            .testTag("video_fullscreen_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                            contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                } else {
                                    Text(
                                        text = resolvedStream?.audioCodecLabel?.ifBlank { "Audio Only" } ?: "Audio Only",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = accentCyan
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Portrait Mode: Metadata + Mode Actions + Background Audio Handoff + Up Next Videos
            if (!isFullscreen) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color(0xFF0A0C12)),
                    contentPadding = PaddingValues(bottom = 32.dp)
                ) {
                    item(key = "video_meta") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            // Status badges row
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (isAudioOnly) accentCyan.copy(alpha = 0.16f) else ytNeon.copy(alpha = 0.18f),
                                    border = BorderStroke(
                                        0.75.dp,
                                        if (isAudioOnly) accentCyan.copy(alpha = 0.45f) else ytNeon.copy(alpha = 0.45f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (isAudioOnly) Icons.Rounded.Headphones else Icons.Rounded.SmartDisplay,
                                            contentDescription = null,
                                            tint = if (isAudioOnly) accentCyan else Color(0xFFFF4D73),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (isAudioOnly) "AUDIO ONLY STREAM" else "VIDEO + AUDIO STREAM",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 0.8.sp
                                            ),
                                            color = Color.White
                                        )
                                    }
                                }

                                val badgeText = if (isAudioOnly) {
                                    resolvedStream?.audioCodecLabel.orEmpty()
                                } else {
                                    activeOption?.label.orEmpty()
                                }
                                if (badgeText.isNotBlank()) {
                                    Surface(
                                        shape = CircleShape,
                                        color = Color.White.copy(alpha = 0.08f),
                                        border = BorderStroke(0.6.dp, Color.White.copy(alpha = 0.16f))
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = accentCyan,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            Text(
                                text = video.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 22.sp
                                ),
                                color = Color.White,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(Modifier.height(5.dp))

                            val subtitle = buildString {
                                append(video.channelName)
                                if (video.viewCountText.isNotBlank()) append("  •  ${video.viewCountText}")
                                if (video.publishedText.isNotBlank()) append("  •  ${video.publishedText}")
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.66f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            Spacer(Modifier.height(14.dp))

                            // Prominent Quick Action Row: Switch Video/Audio + Background Audio Player Handoff
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    onClick = { isAudioOnly = !isAudioOnly },
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (isAudioOnly) {
                                        ytNeon.copy(alpha = 0.16f)
                                    } else {
                                        accentCyan.copy(alpha = 0.14f)
                                    },
                                    border = BorderStroke(
                                        0.9.dp,
                                        if (isAudioOnly) ytNeon.copy(alpha = 0.45f) else accentCyan.copy(alpha = 0.42f)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("toggle_video_audio_action")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = if (isAudioOnly) Icons.Rounded.Videocam else Icons.Rounded.Headphones,
                                            contentDescription = null,
                                            tint = if (isAudioOnly) Color(0xFFFF4D73) else accentCyan,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(7.dp))
                                        Text(
                                            text = if (isAudioOnly) "Switch to Video" else "Audio Only Mode",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }

                                Surface(
                                    onClick = {
                                        val currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                        exoPlayer.pause()
                                        onPlayInBackgroundAudio(video, currentPos)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.18f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("background_audio_button")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = Color(0xFFA78BFA),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Background Audio",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val upNext = relatedVideos.filter { it.videoId != video.videoId }
                    if (upNext.isNotEmpty()) {
                        item(key = "up_next_header") {
                            Text(
                                text = "Up Next Videos",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White.copy(alpha = 0.90f),
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)
                            )
                        }
                        items(upNext, key = { "upnext_${it.videoId}" }) { item ->
                            UpNextVideoRow(
                                video = item,
                                onWatchVideo = { onSelectVideo(item, false) },
                                onPlayAudioOnly = { onSelectVideo(item, true) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackModePillSwitch(
    isAudioOnly: Boolean,
    onSelectAudioOnly: (Boolean) -> Unit
) {
    val activeVideoBg by animateColorAsState(
        targetValue = if (!isAudioOnly) Color(0xFFFF2E63) else Color.Transparent,
        animationSpec = tween(200),
        label = "mode_video_bg"
    )
    val activeAudioBg by animateColorAsState(
        targetValue = if (isAudioOnly) Color(0xFF00C2D1) else Color.Transparent,
        animationSpec = tween(200),
        label = "mode_audio_bg"
    )

    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.62f),
        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.24f)),
        modifier = Modifier.testTag("video_audio_mode_switch")
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(activeVideoBg)
                    .clickable { onSelectAudioOnly(false) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("mode_pill_video")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = "Video mode",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Video",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (!isAudioOnly) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (!isAudioOnly) Color.White else Color.White.copy(alpha = 0.72f)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(activeAudioBg)
                    .clickable { onSelectAudioOnly(true) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("mode_pill_audio")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = "Audio only mode",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Audio",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isAudioOnly) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isAudioOnly) Color.White else Color.White.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioOnlyStageBackdrop(
    thumbnailUrl: String,
    title: String,
    isPlaying: Boolean,
    accentColor: Color
) {
    val context = LocalContext.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val bgRequest = remember(thumbnailUrl, context, perf.backdropBlurSourcePx, perf.coilCrossfadeMs) {
        ImageRequest.Builder(context)
            .data(thumbnailUrl)
            .size(perf.backdropBlurSourcePx)
            .crossfade(perf.coilCrossfadeMs)
            .allowRgb565(true)
            .build()
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // Blurred full-bleed thumbnail wash (compact decode size for zero jank)
        AsyncImage(
            model = bgRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (perf.supportsCheapBlur) {
                        Modifier.blur(28.dp)
                    } else Modifier
                )
                .alpha(if (perf.supportsCheapBlur) 0.45f else 0.28f)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.34f),
                                Color(0xCC06070B)
                            ),
                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                            radius = size.width * 0.65f
                        )
                    )
                }
        )

        // Centered miniature glowing cover art + animated sound bars
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 14.dp, bottom = 52.dp)
        ) {
            ArtworkImage(
                url = thumbnailUrl,
                contentDescription = title,
                modifier = Modifier
                    .size(54.dp)
                    .shadow(10.dp, RoundedCornerShape(12.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(12.dp)),
                shape = RoundedCornerShape(12.dp)
            )
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isPlaying) {
                        AnimatedSoundBars(
                            barColor = Color(0xFF00F5FF),
                            barWidth = 2.6.dp,
                            maxBarHeight = 14.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = Color(0xFF00F5FF),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isPlaying) "Listening in Audio Only" else "Audio Paused",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
                Text(
                    text = "Video paused to save data & battery",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.68f)
                )
            }
        }
    }
}

@Composable
private fun VideoScrubberBar(
    progress: Float,
    buffered: Float,
    accentColor: Color,
    onSeekFraction: (Float) -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(progress) }
    val latestOnSeekFraction by rememberUpdatedState(onSeekFraction)
    val displayProgress = if (dragging) dragFraction else progress

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestOnSeekFraction(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragging = false
                        latestOnSeekFraction(dragFraction)
                    },
                    onDragCancel = {
                        dragging = false
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.24f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(buffered.coerceIn(0f, 1f))
                .height(3.5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.50f))
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(displayProgress.coerceIn(0f, 1f))
                .height(3.5.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
    }
}

@Composable
private fun UpNextVideoRow(
    video: YouTubeVideoItem,
    onWatchVideo: () -> Unit,
    onPlayAudioOnly: () -> Unit
) {
    Surface(
        onClick = onWatchVideo,
        color = Color.White.copy(alpha = 0.045f),
        shape = RoundedCornerShape(15.dp),
        border = BorderStroke(0.65.dp, Color.White.copy(alpha = 0.09f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black)
            ) {
                ArtworkImage(
                    url = video.thumbnailUrl,
                    contentDescription = video.title,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(10.dp)
                )
                if (video.durationSeconds > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                    ) {
                        Text(
                            text = formatDuration(video.durationSeconds),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = buildString {
                        append(video.channelName)
                        if (video.viewCountText.isNotBlank()) append(" · ${video.viewCountText}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onPlayAudioOnly,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = "Listen audio only",
                    tint = Color(0xFF00F5FF),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
