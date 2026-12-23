package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.LocalPlaylistWithCount
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.formatCompactCount
import com.example.model.formatDuration
import com.example.ui.theme.NumericReadoutStyle
import com.example.ui.theme.ObsidianHairlineBorder
import com.example.ui.theme.ObsidianSpecularBorder
import com.example.ui.theme.ObsidianSurfaceContainerHigh
import com.example.ui.theme.ObsidianSurfaceContainerLow
import com.example.util.ArtworkUrlHelper

@Composable
fun ArtworkImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    fallbackDrawable: Int = R.drawable.img_default_album_art,
    maxDecodePx: Int? = null
) {
    val context = LocalContext.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val decodePx = maxDecodePx ?: perf.artworkThumbnailMaxPx
    val upgradedUrl = remember(url, decodePx) { ArtworkUrlHelper.upgrade(url, decodePx) }
    var activeUrl by remember(upgradedUrl) { mutableStateOf(upgradedUrl) }
    val coilModel = remember(activeUrl, decodePx) { ArtworkUrlHelper.toCoilModel(activeUrl, decodePx) }
    val isLocalFile = remember(activeUrl) { ArtworkUrlHelper.isLocalUri(activeUrl) }

    if (coilModel == null) {
        Image(
            painter = painterResource(id = fallbackDrawable),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape)
        )
    } else {
        val request = remember(coilModel, isLocalFile, context, decodePx, perf.coilCrossfadeMs, perf.allowRgb565) {
            ImageRequest.Builder(context)
                .data(coilModel)
                .size(decodePx)
                .precision(coil.size.Precision.INEXACT)
                .crossfade(if (isLocalFile) 0 else perf.coilCrossfadeMs)
                .allowHardware(true)
                .allowRgb565(perf.allowRgb565)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            placeholder = painterResource(id = fallbackDrawable),
            error = painterResource(id = fallbackDrawable),
            onError = {
                val next = ArtworkUrlHelper.nextFallback(activeUrl, url)
                if (!next.isNullOrBlank() && next != activeUrl) {
                    activeUrl = next
                }
            },
            contentScale = ContentScale.Crop,
            filterQuality = if (perf.isLowRamDevice) FilterQuality.Low else FilterQuality.Medium,
            modifier = modifier.clip(shape)
        )
    }
}

/**
 * Clean, single-outline capsule chip with uniform geometry across short & long labels
 * (no double-border minimumInteractiveComponentSize mismatch) and tactile spring press scale.
 */
@Composable
fun SonoraPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 58.dp,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    selectedContainerColor: Color = MaterialTheme.colorScheme.primary,
    selectedContentColor: Color = MaterialTheme.colorScheme.onPrimary,
    unselectedContainerColor: Color = ObsidianSurfaceContainerLow,
    unselectedContentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
    val effectiveSelectedBg = if (auraMode) ObsidianSurfaceContainerHigh else selectedContainerColor
    val effectiveSelectedContent = if (auraMode) MaterialTheme.colorScheme.primary else selectedContentColor
    val bgColor = if (selected) effectiveSelectedBg else unselectedContainerColor
    val textColor = if (selected) effectiveSelectedContent else unselectedContentColor
    val borderColor = when {
        selected && auraMode -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        selected -> Color.Transparent
        else -> ObsidianHairlineBorder
    }

    val pillShape = RoundedCornerShape(50)
    Surface(
        onClick = onClick,
        shape = pillShape,
        color = bgColor,
        contentColor = textColor,
        border = BorderStroke(
            width = 0.8.dp,
            color = borderColor
        ),
        modifier = modifier.defaultMinSize(minWidth = minWidth, minHeight = 36.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = if (leadingIcon != null) 13.dp else 16.dp, vertical = 8.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (selected) textColor else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AnimatedSoundBars(
    modifier: Modifier = Modifier,
    barColor: Color = MaterialTheme.colorScheme.primary,
    barWidth: Dp = 3.dp,
    maxBarHeight: Dp = 18.dp,
    animated: Boolean = false
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val transition = if (animated && perf.enableAmbientAnimations) rememberInfiniteTransition(label = "sound_bars") else null
    val bar1State = transition?.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar1"
    )
    val bar2State = transition?.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar2"
    )
    val bar3State = transition?.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar3"
    )

    val gap = 2.5.dp
    val totalWidth = barWidth * 3 + gap * 2
    Canvas(modifier = modifier.width(totalWidth).height(maxBarHeight)) {
        val bw = barWidth.toPx()
        val gapPx = gap.toPx()
        val radius = CornerRadius(bw / 2f, bw / 2f)
        val f1 = bar1State?.value ?: 0.56f
        val f2 = bar2State?.value ?: 0.92f
        val f3 = bar3State?.value ?: 0.44f

        val h1 = size.height * f1
        val h2 = size.height * f2
        val h3 = size.height * f3

        drawRoundRect(
            color = barColor,
            topLeft = Offset(0f, size.height - h1),
            size = Size(bw, h1),
            cornerRadius = radius
        )
        drawRoundRect(
            color = barColor,
            topLeft = Offset(bw + gapPx, size.height - h2),
            size = Size(bw, h2),
            cornerRadius = radius
        )
        drawRoundRect(
            color = barColor,
            topLeft = Offset((bw + gapPx) * 2f, size.height - h3),
            size = Size(bw, h3),
            cornerRadius = radius
        )
    }
}

private val TrackRowShape = RoundedCornerShape(16.dp)
private val TrackArtShape = RoundedCornerShape(12.dp)
private val CardShape18 = RoundedCornerShape(18.dp)
private val RankBadgeShape = RoundedCornerShape(8.dp)
private val DurationBadgeShape = RoundedCornerShape(6.dp)

@Composable
fun TrackListRow(
    track: Track,
    isCurrentTrack: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDownloaded: Boolean = false,
    rank: Int? = null,
    onRemoveClick: (() -> Unit)? = null
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val interactionSource = remember { MutableInteractionSource() }
    val titleColor = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val primaryColor = MaterialTheme.colorScheme.primary
    val rowBgModifier = if (isCurrentTrack) {
        if (perf.isLowRamDevice) {
            Modifier
                .background(ObsidianSurfaceContainerLow)
                .border(
                    width = 0.8.dp,
                    color = primaryColor.copy(alpha = 0.45f),
                    shape = TrackRowShape
                )
        } else {
            Modifier
                .background(ObsidianSurfaceContainerLow)
                .drawWithCache {
                    val activeWash = Brush.horizontalGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = 0.14f),
                            primaryColor.copy(alpha = 0.04f),
                            Color.Transparent
                        )
                    )
                    onDrawBehind { drawRect(activeWash) }
                }
                .border(
                    width = 0.8.dp,
                    color = primaryColor.copy(alpha = 0.45f),
                    shape = TrackRowShape
                )
        }
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(TrackRowShape)
            .then(rowBgModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("track_row_${track.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isCurrentTrack && rank == null) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(26.dp)
                    .clip(CircleShape)
                    .background(primaryColor)
            )
            Spacer(Modifier.width(8.dp))
        }
        if (rank != null) {
            val rankColor = when (rank) {
                1 -> Color(0xFFF6C453)
                2 -> Color(0xFFCBD5E1)
                3 -> Color(0xFFE08E5A)
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            if (rank <= 3) {
                Surface(
                    color = rankColor.copy(alpha = 0.14f),
                    shape = RankBadgeShape,
                    border = BorderStroke(0.8.dp, rankColor.copy(alpha = 0.38f)),
                    modifier = Modifier.size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = rank.toString(),
                            style = NumericReadoutStyle.copy(fontWeight = FontWeight.Bold),
                            color = rankColor
                        )
                    }
                }
            } else {
                Text(
                    text = rank.toString(),
                    style = NumericReadoutStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = rankColor.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(28.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
        }

        Box(modifier = Modifier.size(54.dp)) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = stringResource(R.string.cd_album_art),
                maxDecodePx = perf.artworkThumbnailMaxPx.coerceAtMost(192),
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = if (isCurrentTrack) 1.dp else 0.8.dp,
                        color = if (isCurrentTrack) primaryColor else ObsidianHairlineBorder,
                        shape = TrackArtShape
                    ),
                shape = TrackArtShape
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(TrackArtShape)
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedSoundBars(
                        barColor = primaryColor,
                        barWidth = 3.dp,
                        maxBarHeight = 18.dp
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold
                ),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.artistName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (track.durationSeconds > 0) {
                    Text(
                        text = " · ${formatDuration(track.durationSeconds)}",
                        style = NumericReadoutStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
                        maxLines = 1
                    )
                } else if (track.playCount > 0L) {
                    Text(
                        text = " · ${formatCompactCount(track.playCount)}",
                        style = NumericReadoutStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1
                    )
                } else if (track.isLocal) {
                    Text(
                        text = " · Local",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1
                    )
                }
            }
        }

        if (isDownloaded) {
            Icon(
                imageVector = Icons.Filled.DownloadDone,
                contentDescription = "Downloaded offline",
                tint = Color(0xFF2ED573),
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp)
            )
        }

        if (isLiked) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = primaryColor,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp)
            )
        }

        if (onRemoveClick != null) {
            IconButton(
                onClick = onRemoveClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("track_remove_${track.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        IconButton(
            onClick = onMoreClick,
            modifier = Modifier
                .size(48.dp)
                .testTag("track_more_${track.id}")
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun CompactTrackCard(
    track: Track,
    isCurrentTrack: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    cardWidth: Dp = 156.dp
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val primaryColor = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        shape = CardShape18,
        color = if (isCurrentTrack) ObsidianSurfaceContainerHigh else ObsidianSurfaceContainerLow,
        border = BorderStroke(
            width = 0.8.dp,
            color = if (isCurrentTrack) primaryColor.copy(alpha = 0.55f) else ObsidianHairlineBorder
        ),
        modifier = Modifier
            .width(cardWidth)
            .testTag("compact_track_${track.id}")
    ) {
        Column(modifier = Modifier.padding(9.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .border(0.8.dp, ObsidianHairlineBorder, TrackArtShape)
            ) {
                ArtworkImage(
                    url = track.artworkUrl,
                    contentDescription = track.title,
                    maxDecodePx = perf.artworkThumbnailMaxPx,
                    modifier = Modifier.fillMaxSize(),
                    shape = TrackArtShape
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(TrackArtShape)
                        .drawWithCache {
                            val scrim = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.44f)),
                                startY = size.height * 0.42f
                            )
                            onDrawBehind { drawRect(scrim) }
                        }
                )
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(TrackArtShape)
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedSoundBars(
                            barColor = primaryColor,
                            barWidth = 4.dp,
                            maxBarHeight = 22.dp
                        )
                    }
                } else {
                    Surface(
                        color = primaryColor.copy(alpha = 0.94f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (track.durationSeconds > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = DurationBadgeShape,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = formatDuration(track.durationSeconds),
                            style = NumericReadoutStyle,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isCurrentTrack) primaryColor else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = track.artistName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun RemotePlaylistCard(
    playlist: RemotePlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    Surface(
        onClick = onClick,
        shape = CardShape18,
        color = ObsidianSurfaceContainerLow,
        border = BorderStroke(0.8.dp, ObsidianHairlineBorder),
        modifier = modifier
            .width(168.dp)
            .testTag("playlist_card_${playlist.id}")
    ) {
        Column(modifier = Modifier.padding(9.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .border(0.8.dp, ObsidianHairlineBorder, TrackArtShape)
            ) {
                ArtworkImage(
                    url = playlist.artworkUrl,
                    contentDescription = playlist.name,
                    maxDecodePx = if (perf.isLowRamDevice) 260 else 360,
                    modifier = Modifier.fillMaxSize(),
                    shape = TrackArtShape
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(TrackArtShape)
                        .drawWithCache {
                            val scrim = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)),
                                startY = size.height * 0.44f
                            )
                            onDrawBehind { drawRect(scrim) }
                        }
                )
                Surface(
                    color = ObsidianSurfaceContainerHigh.copy(alpha = 0.90f),
                    shape = RankBadgeShape,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(7.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (playlist.isAlbum) "Album" else if (playlist.trackCount > 0) "${playlist.trackCount} tracks" else "Playlist",
                            style = if (playlist.trackCount > 0 && !playlist.isAlbum) NumericReadoutStyle else MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = playlist.creatorName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ArtistAvatarItem(
    artist: Artist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .width(88.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .padding(vertical = 6.dp, horizontal = 4.dp)
            .testTag("artist_avatar_${artist.id}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            ArtworkImage(
                url = artist.avatarUrl,
                contentDescription = artist.name,
                maxDecodePx = 200,
                modifier = Modifier
                    .size(68.dp)
                    .border(
                        width = 0.8.dp,
                        color = ObsidianSpecularBorder,
                        shape = CircleShape
                    ),
                shape = CircleShape
            )
            if (artist.isVerified) {
                Icon(
                    imageVector = Icons.Filled.Verified,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier
                        .size(18.dp)
                        .align(Alignment.BottomEnd)
                        .background(MaterialTheme.colorScheme.background, CircleShape)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(if (subtitle.isNullOrBlank()) 18.dp else 26.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (actionLabel != null && onActionClick != null) {
            Surface(
                onClick = onActionClick,
                shape = RoundedCornerShape(50),
                color = ObsidianSurfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.primary,
                border = BorderStroke(
                    width = 0.8.dp,
                    color = ObsidianSpecularBorder
                )
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
fun SonoraEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(
            painter = painterResource(id = R.drawable.img_empty_library),
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(210.dp)
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(20.dp))
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onActionClick != null) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onActionClick,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("empty_state_cta")
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun ErrorBannerCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Connection Notice",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier.testTag("retry_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackOptionsBottomSheet(
    track: Track,
    isLiked: Boolean,
    isDownloaded: Boolean = false,
    downloadProgress: Float? = null,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onStartRadio: () -> Unit,
    onToggleLike: () -> Unit,
    onDownloadClick: (() -> Unit)? = null,
    onAddToPlaylist: () -> Unit,
    onOpenArtist: () -> Unit,
    onShare: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkImage(
                    url = track.artworkUrl,
                    contentDescription = track.title,
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artistName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            SheetActionItem(
                icon = Icons.Filled.PlayArrow,
                label = "Play next",
                onClick = { onPlayNext(); onDismiss() }
            )
            SheetActionItem(
                icon = Icons.AutoMirrored.Filled.QueueMusic,
                label = "Add to queue",
                onClick = { onAddToQueue(); onDismiss() }
            )
            SheetActionItem(
                icon = Icons.Filled.Radio,
                label = "Start radio",
                onClick = { onStartRadio(); onDismiss() }
            )
            SheetActionItem(
                icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                label = if (isLiked) "Remove from Liked Tracks" else "Save to Liked Tracks",
                tint = if (isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = { onToggleLike(); onDismiss() }
            )
            SheetActionItem(
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                label = "Add to playlist",
                onClick = { onDismiss(); onAddToPlaylist() }
            )
            if (!track.isLocal && onDownloadClick != null) {
                val dlLabel = when {
                    downloadProgress != null -> "Downloading offline (${(downloadProgress * 100).toInt()}%)…"
                    isDownloaded -> "Remove offline download"
                    else -> "Download for offline"
                }
                val dlIcon = if (isDownloaded) Icons.Filled.DownloadDone else Icons.Filled.Download
                val dlTint = if (isDownloaded) Color(0xFF2ED573) else MaterialTheme.colorScheme.onSurface
                SheetActionItem(
                    icon = dlIcon,
                    label = dlLabel,
                    tint = dlTint,
                    onClick = { onDownloadClick(); onDismiss() }
                )
            }
            if (!track.isLocal && track.artistId.isNotBlank()) {
                SheetActionItem(
                    icon = Icons.Filled.Person,
                    label = "Go to artist · ${track.artistName}",
                    onClick = { onDismiss(); onOpenArtist() }
                )
            }
            SheetActionItem(
                icon = Icons.Filled.Share,
                label = "Share track",
                onClick = { onDismiss(); onShare() }
            )
        }
    }
}

@Composable
private fun SheetActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(label, style = MaterialTheme.typography.bodyLarge, color = tint) },
        leadingContent = { Icon(icon, contentDescription = null, tint = tint) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(onClick = onClick)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistBottomSheet(
    playlists: List<LocalPlaylistWithCount>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (LocalPlaylistWithCount) -> Unit,
    onCreateNewPlaylist: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Add to playlist", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = { onDismiss(); onCreateNewPlaylist() }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }
            Spacer(Modifier.height(8.dp))
            if (playlists.isEmpty()) {
                Text(
                    text = "You don't have any playlists yet. Create one to start organizing tracks.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
                Button(
                    onClick = { onDismiss(); onCreateNewPlaylist() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_new_playlist))
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(playlists, key = { it.id }) { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectPlaylist(pl); onDismiss() }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(46.dp)
                            ) {
                                if (!pl.coverUrl.isNullOrBlank()) {
                                    ArtworkImage(url = pl.coverUrl, contentDescription = pl.name, modifier = Modifier.fillMaxSize())
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pl.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${pl.trackCount} tracks",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TextInputDialog(
    title: String,
    placeholder: String,
    confirmLabel: String,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dialog_text_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = value.trim()
                    if (trimmed.isNotBlank()) {
                        onConfirm(trimmed)
                        onDismiss()
                    }
                },
                enabled = value.trim().isNotBlank(),
                modifier = Modifier.testTag("dialog_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
