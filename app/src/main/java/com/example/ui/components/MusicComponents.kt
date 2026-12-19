package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material.icons.filled.Equalizer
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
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
    unselectedContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.86f),
    unselectedContentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val effectiveSelectedBg = if (auraMode) Color(0xFF102446) else selectedContainerColor
    val effectiveSelectedContent = if (auraMode) Color(0xFF8EF1FF) else selectedContentColor
    val effectiveUnselectedBg = if (auraMode) Color(0xFF0A101E).copy(alpha = 0.88f) else unselectedContainerColor

    val interactionSource = remember { MutableInteractionSource() }
    val scale = if (!perf.isLowRamDevice) {
        val isPressed by interactionSource.collectIsPressedAsState()
        animateFloatAsState(
            targetValue = if (isPressed) 0.93f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "pill_press_scale"
        ).value
    } else 1f
    val targetBg = if (selected) effectiveSelectedBg else effectiveUnselectedBg
    val targetText = if (selected) effectiveSelectedContent else unselectedContentColor
    val targetBorder = when {
        selected && auraMode -> Color(0xFF38E8FF).copy(alpha = 0.72f)
        selected -> effectiveSelectedBg
        auraMode -> Color(0xFF38E8FF).copy(alpha = 0.22f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f)
    }
    val bgColor = if (!perf.isLowRamDevice) {
        animateColorAsState(
            targetValue = targetBg,
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            label = "pill_bg_color"
        ).value
    } else targetBg
    val textColor = if (!perf.isLowRamDevice) {
        animateColorAsState(
            targetValue = targetText,
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            label = "pill_text_color"
        ).value
    } else targetText
    val borderColor = if (!perf.isLowRamDevice) {
        animateColorAsState(
            targetValue = targetBorder,
            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            label = "pill_border_color"
        ).value
    } else targetBorder

    val pillShape = RoundedCornerShape(50)
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = pillShape,
        color = bgColor,
        contentColor = textColor,
        border = BorderStroke(
            width = if (selected) (if (auraMode) 1.15.dp else 0.dp) else 0.85.dp,
            color = if (selected && !auraMode) Color.Transparent else borderColor
        ),
        modifier = modifier
            .then(
                if (scale != 1f) {
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                } else Modifier
            )
            .then(
                if (selected && !perf.isLowRamDevice) {
                    Modifier.shadow(
                        elevation = 8.dp,
                        shape = pillShape,
                        ambientColor = (if (auraMode) Color(0xFF38E8FF) else effectiveSelectedBg).copy(alpha = 0.45f),
                        spotColor = (if (auraMode) Color(0xFF2979FF) else effectiveSelectedBg).copy(alpha = 0.55f)
                    )
                } else Modifier
            )
            .defaultMinSize(minWidth = minWidth, minHeight = 36.dp)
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
    maxBarHeight: Dp = 18.dp
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val transition = if (perf.enableAmbientAnimations) rememberInfiniteTransition(label = "sound_bars") else null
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
    val interactionSource = remember { MutableInteractionSource() }
    val titleColor = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface

    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val rowShape = RoundedCornerShape(18.dp)
    val rowBgModifier = if (isCurrentTrack) {
        Modifier
            .background(
                Brush.horizontalGradient(
                    colors = if (auraMode) {
                        listOf(
                            Color(0xFF38E8FF).copy(alpha = 0.20f),
                            Color(0xFF2979FF).copy(alpha = 0.14f),
                            Color(0xFF8B5CF6).copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    } else {
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f),
                            Color.Transparent
                        )
                    }
                )
            )
            .border(
                width = 0.95.dp,
                brush = Brush.horizontalGradient(
                    colors = if (auraMode) {
                        listOf(
                            Color(0xFF38E8FF).copy(alpha = 0.64f),
                            Color(0xFF8B5CF6).copy(alpha = 0.24f),
                            Color.Transparent
                        )
                    } else {
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.56f),
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    }
                ),
                shape = rowShape
            )
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.5.dp)
            .clip(rowShape)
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
                    .width(3.5.dp)
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = if (auraMode) {
                                listOf(Color(0xFF38E8FF), Color(0xFF2979FF), Color(0xFF8B5CF6))
                            } else {
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary
                                )
                            }
                        )
                    )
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
                    color = rankColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(0.75.dp, rankColor.copy(alpha = 0.42f)),
                    modifier = Modifier.size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = rank.toString(),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = rankColor
                        )
                    }
                }
            } else {
                Text(
                    text = rank.toString(),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = rankColor.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(28.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
        }

        val artShape = RoundedCornerShape(12.dp)
        Box(
            modifier = Modifier
                .size(54.dp)
                .then(
                    if (!perf.isLowRamDevice) {
                        Modifier.shadow(
                            elevation = if (isCurrentTrack) 10.dp else 5.dp,
                            shape = artShape,
                            ambientColor = Color.Black.copy(alpha = 0.40f),
                            spotColor = Color.Black.copy(alpha = 0.50f)
                        )
                    } else Modifier
                )
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = stringResource(R.string.cd_album_art),
                maxDecodePx = 192,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isCurrentTrack) {
                            Modifier.border(1.4.dp, MaterialTheme.colorScheme.primary, artShape)
                        } else {
                            Modifier
                        }
                    ),
                shape = artShape
            )
            if (isCurrentTrack) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(artShape)
                        .background(Color.Black.copy(alpha = 0.56f)),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedSoundBars(
                        barColor = MaterialTheme.colorScheme.primary,
                        barWidth = 3.5.dp,
                        maxBarHeight = 20.dp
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
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
                        maxLines = 1
                    )
                } else if (track.playCount > 0L) {
                    Text(
                        text = " · ${formatCompactCount(track.playCount)}",
                        style = MaterialTheme.typography.bodySmall,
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
                tint = MaterialTheme.colorScheme.primary,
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
    val interactionSource = remember { MutableInteractionSource() }
    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val scale = if (!perf.isLowRamDevice) {
        val isPressed by interactionSource.collectIsPressedAsState()
        animateFloatAsState(
            targetValue = if (isPressed) 0.96f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "compact_card_scale"
        ).value
    } else 1f
    val cardShape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = cardShape,
        color = when {
            isCurrentTrack && auraMode -> Color(0xFF0E1D3B).copy(alpha = 0.94f)
            isCurrentTrack -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            auraMode -> Color(0xFF090F1D).copy(alpha = 0.94f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.90f)
        },
        border = BorderStroke(
            width = if (isCurrentTrack) 1.3.dp else 0.85.dp,
            brush = when {
                isCurrentTrack && auraMode -> Brush.linearGradient(
                    colors = listOf(Color(0xFF38E8FF), Color(0xFF2979FF), Color(0xFF8B5CF6))
                )
                isCurrentTrack -> Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    )
                )
                auraMode -> Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF38E8FF).copy(alpha = 0.28f),
                        Color(0xFF2979FF).copy(alpha = 0.16f),
                        Color(0xFF8B5CF6).copy(alpha = 0.24f)
                    )
                )
                else -> Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                )
            }
        ),
        modifier = Modifier
            .width(cardWidth)
            .then(
                if (scale != 1f) {
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                } else Modifier
            )
            .then(
                if (!perf.isLowRamDevice) {
                    Modifier.shadow(
                        elevation = if (isCurrentTrack) 10.dp else 6.dp,
                        shape = cardShape,
                        ambientColor = Color.Black.copy(alpha = 0.32f),
                        spotColor = Color.Black.copy(alpha = 0.42f)
                    )
                } else Modifier
            )
            .testTag("compact_track_${track.id}")
    ) {
        Column(modifier = Modifier.padding(9.dp)) {
            val artShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .then(
                        if (!perf.isLowRamDevice) {
                            Modifier.shadow(
                                elevation = 8.dp,
                                shape = artShape,
                                ambientColor = Color.Black.copy(alpha = 0.40f),
                                spotColor = Color.Black.copy(alpha = 0.50f)
                            )
                        } else Modifier
                    )
            ) {
                ArtworkImage(
                    url = track.artworkUrl,
                    contentDescription = track.title,
                    maxDecodePx = if (perf.isLowRamDevice) 260 else 360,
                    modifier = Modifier.fillMaxSize(),
                    shape = artShape
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(artShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f)),
                                startY = 160f
                            )
                        )
                )
                if (isCurrentTrack) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(artShape)
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedSoundBars(
                            barColor = MaterialTheme.colorScheme.primary,
                            barWidth = 4.dp,
                            maxBarHeight = 24.dp
                        )
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.94f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .size(32.dp)
                            .then(
                                if (!perf.isLowRamDevice) {
                                    Modifier.shadow(
                                        elevation = 8.dp,
                                        shape = CircleShape,
                                        ambientColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                        spotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                    )
                                } else Modifier
                            )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
                if (track.durationSeconds > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = formatDuration(track.durationSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
                    modifier = Modifier.size(30.dp)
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
    val interactionSource = remember { MutableInteractionSource() }
    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
    val perf = com.example.util.LocalPerformanceProfile.current
    val scale = if (!perf.isLowRamDevice) {
        val isPressed by interactionSource.collectIsPressedAsState()
        animateFloatAsState(
            targetValue = if (isPressed) 0.96f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "playlist_card_scale"
        ).value
    } else 1f
    val cardShape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = cardShape,
        color = if (auraMode) Color(0xFF090F1D).copy(alpha = 0.94f) else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.90f),
        border = BorderStroke(
            width = if (auraMode) 0.9.dp else 0.75.dp,
            brush = if (auraMode) {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF38E8FF).copy(alpha = 0.30f),
                        Color(0xFF2979FF).copy(alpha = 0.18f),
                        Color(0xFF8B5CF6).copy(alpha = 0.26f)
                    )
                )
            } else {
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.14f),
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                )
            }
        ),
        modifier = modifier
            .width(168.dp)
            .then(
                if (scale != 1f) {
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                } else Modifier
            )
            .then(
                if (!perf.isLowRamDevice) {
                    Modifier.shadow(
                        elevation = 7.dp,
                        shape = cardShape,
                        ambientColor = Color.Black.copy(alpha = 0.34f),
                        spotColor = Color.Black.copy(alpha = 0.44f)
                    )
                } else Modifier
            )
            .testTag("playlist_card_${playlist.id}")
    ) {
        Column(modifier = Modifier.padding(9.dp)) {
            val artShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .then(
                        if (!perf.isLowRamDevice) {
                            Modifier.shadow(
                                elevation = 8.dp,
                                shape = artShape,
                                ambientColor = Color.Black.copy(alpha = 0.42f),
                                spotColor = Color.Black.copy(alpha = 0.50f)
                            )
                        } else Modifier
                    )
            ) {
                ArtworkImage(
                    url = playlist.artworkUrl,
                    contentDescription = playlist.name,
                    maxDecodePx = if (perf.isLowRamDevice) 260 else 360,
                    modifier = Modifier.fillMaxSize(),
                    shape = artShape
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(artShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)),
                                startY = 170f
                            )
                        )
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(8.dp),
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
                            style = MaterialTheme.typography.labelSmall,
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
    val perf = com.example.util.LocalPerformanceProfile.current
    val scale = if (!perf.isLowRamDevice) {
        val isPressed by interactionSource.collectIsPressedAsState()
        animateFloatAsState(
            targetValue = if (isPressed) 0.94f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "artist_avatar_scale"
        ).value
    } else 1f
    Column(
        modifier = modifier
            .width(88.dp)
            .then(
                if (scale != 1f) {
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                } else Modifier
            )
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
        val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
        Box {
            ArtworkImage(
                url = artist.avatarUrl,
                contentDescription = artist.name,
                maxDecodePx = 200,
                modifier = Modifier
                    .size(68.dp)
                    .then(
                        if (auraMode) {
                            Modifier.border(
                                width = 1.6.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF38E8FF).copy(alpha = 0.85f),
                                        Color(0xFF2979FF).copy(alpha = 0.75f),
                                        Color(0xFF8B5CF6).copy(alpha = 0.85f)
                                    )
                                ),
                                shape = CircleShape
                            )
                        } else {
                            Modifier.border(
                                width = 1.4.dp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                shape = CircleShape
                            )
                        }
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
    val auraMode = com.example.ui.theme.LocalAuraModeEnabled.current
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
                    .width(4.dp)
                    .height(if (subtitle.isNullOrBlank()) 20.dp else 28.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.verticalGradient(
                            colors = if (auraMode) {
                                listOf(Color(0xFF38E8FF), Color(0xFF2979FF), Color(0xFF8B5CF6))
                            } else {
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary
                                )
                            }
                        )
                    )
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
                color = if (auraMode) Color(0xFF0C1830).copy(alpha = 0.90f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                contentColor = MaterialTheme.colorScheme.primary,
                border = BorderStroke(
                    width = 0.8.dp,
                    color = if (auraMode) Color(0xFF38E8FF).copy(alpha = 0.42f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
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
