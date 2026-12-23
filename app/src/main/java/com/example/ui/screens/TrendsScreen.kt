package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.MusicGenres
import com.example.model.Track
import com.example.ui.components.AnimatedSoundBars
import com.example.ui.components.ArtworkImage
import com.example.ui.components.ErrorBannerCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonoraPillChip
import com.example.ui.components.TrackListRow
import com.example.ui.theme.NumericReadoutStyle
import com.example.ui.theme.ObsidianSpecularBorder
import com.example.ui.theme.ObsidianSurfaceContainerLow
import com.example.viewmodel.TrendsUiState

@Composable
fun TrendsScreen(
    state: TrendsUiState,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    downloadedTrackIds: Set<String> = emptySet(),
    onSelectGenre: (String) -> Unit,
    onSelectTime: (String) -> Unit,
    onRetry: () -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    onLoadMore: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    val timeOptions = remember {
        listOf(
            "week" to "This Week",
            "month" to "This Month",
            "allTime" to "All Time"
        )
    }
    val podiumTracks = remember(state.tracks) { state.tracks.take(3) }
    val startOffset = if (podiumTracks.size >= 3) 3 else 0
    val visibleTracks = remember(state.tracks, state.visibleTrackCount, startOffset) {
        state.tracks.take(state.visibleTrackCount).drop(startOffset)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag("trends_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Editorial Live Top Charts Banner
        item(key = "trends_banner") {
            val shape = RoundedCornerShape(22.dp)
            val bannerPrimary = MaterialTheme.colorScheme.primary
            val bannerSecondary = MaterialTheme.colorScheme.secondary
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(shape)
                    .background(ObsidianSurfaceContainerLow)
                    .drawWithCache {
                        val wash = Brush.radialGradient(
                            colors = listOf(bannerPrimary.copy(alpha = 0.20f), Color.Transparent),
                            center = Offset(size.width * 0.08f, size.height * 0.20f),
                            radius = size.width * 0.72f
                        )
                        val sideGlow = Brush.radialGradient(
                            colors = listOf(bannerSecondary.copy(alpha = 0.12f), Color.Transparent),
                            center = Offset(size.width * 0.92f, size.height * 0.85f),
                            radius = size.width * 0.56f
                        )
                        onDrawBehind {
                            drawRect(wash)
                            drawRect(sideGlow)
                        }
                    }
                    .border(
                        width = 0.8.dp,
                        color = ObsidianSpecularBorder,
                        shape = shape
                    )
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = bannerPrimary.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .size(52.dp)
                            .border(0.8.dp, bannerPrimary.copy(alpha = 0.44f), RoundedCornerShape(14.dp))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Whatshot,
                                contentDescription = null,
                                tint = bannerPrimary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "LIVE TOP CHARTS",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            ),
                            color = bannerPrimary
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (state.selectedGenre == "All") "Top Trending Charts" else "${state.selectedGenre} Top Charts",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${state.tracks.size} full-length songs · Updated live",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Sleek Capsule Timeframe Selector
        item(key = "time_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                timeOptions.forEach { (key, label) ->
                    SonoraPillChip(
                        label = label,
                        selected = state.selectedTime == key,
                        onClick = { onSelectTime(key) },
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.testTag("trend_time_$key")
                    )
                }
            }
        }

        // Genre Pills Strip
        item(key = "trend_genres") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = MusicGenres.all,
                    key = { "tr_$it" },
                    contentType = { "genre_chip" }
                ) { genre ->
                    SonoraPillChip(
                        label = genre,
                        selected = state.selectedGenre == genre,
                        onClick = { onSelectGenre(genre) }
                    )
                }
            }
        }

        // Play / Shuffle Chart Row
        if (state.tracks.isNotEmpty()) {
            item(key = "trend_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            onPlayTrackList(state.tracks, 0, "Top Charts · ${state.selectedGenre}", false)
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trends_play_all")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_play_all))
                    }
                    FilledTonalButton(
                        onClick = {
                            onPlayTrackList(state.tracks, 0, "Top Charts Shuffle", true)
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trends_shuffle_all")
                    ) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_shuffle))
                    }
                }
            }
        }

        if (state.errorMessage != null) {
            item(key = "trends_error") {
                ErrorBannerCard(message = state.errorMessage, onRetry = onRetry)
            }
        }

        if (state.isLoading) {
            item(key = "trends_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else if (state.tracks.isNotEmpty()) {
            // Top 3 Podium Spotlight Carousel (Gold, Silver, Bronze)
            if (podiumTracks.size >= 3) {
                item(key = "trends_podium_header") {
                    Spacer(Modifier.height(4.dp))
                    SectionHeader(
                        title = "Top 3 Spotlight",
                        subtitle = "Highest-ranked songs right now"
                    )
                }
                item(key = "trends_podium_row") {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            items = podiumTracks,
                            key = { _, t -> "podium_${t.id}" },
                            contentType = { _, _ -> "podium_card" }
                        ) { idx, track ->
                            val rank = idx + 1
                            val medalColor = when (rank) {
                                1 -> Color(0xFFF6C453)
                                2 -> Color(0xFFCBD5E1)
                                else -> Color(0xFFE08E5A)
                            }
                            val isPlaying = track.id == currentTrackId
                            val cardShape = RoundedCornerShape(18.dp)
                            Surface(
                                onClick = {
                                    onPlayTrackList(state.tracks, idx, "Top Charts · ${state.selectedGenre}", false)
                                },
                                shape = cardShape,
                                color = ObsidianSurfaceContainerLow,
                                border = BorderStroke(
                                    width = if (isPlaying) 1.dp else 0.8.dp,
                                    color = if (isPlaying) MaterialTheme.colorScheme.primary else medalColor.copy(alpha = 0.42f)
                                ),
                                modifier = Modifier.width(154.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .drawWithCache {
                                            val medalGlow = Brush.radialGradient(
                                                colors = listOf(medalColor.copy(alpha = 0.16f), Color.Transparent),
                                                center = Offset(size.width * 0.18f, size.height * 0.10f),
                                                radius = size.width * 0.90f
                                            )
                                            onDrawBehind { drawRect(medalGlow) }
                                        }
                                        .padding(9.dp)
                                ) {
                                    val artShape = RoundedCornerShape(12.dp)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                    ) {
                                        ArtworkImage(
                                            url = track.artworkUrl,
                                            contentDescription = track.title,
                                            modifier = Modifier.fillMaxSize(),
                                            shape = artShape
                                        )
                                        if (isPlaying) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .clip(artShape)
                                                    .background(Color.Black.copy(alpha = 0.48f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AnimatedSoundBars(
                                                    barColor = MaterialTheme.colorScheme.primary,
                                                    barWidth = 3.dp,
                                                    maxBarHeight = 20.dp
                                                )
                                            }
                                        }
                                        Surface(
                                            color = medalColor,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(7.dp)
                                        ) {
                                            Text(
                                                text = "#$rank",
                                                style = NumericReadoutStyle.copy(fontWeight = FontWeight.ExtraBold),
                                                color = Color(0xFF14120C),
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = track.artistName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }

            // Remaining Chart Rows (#4 onwards if podium shown, otherwise #1 onwards)
            if (visibleTracks.isNotEmpty() && startOffset > 0) {
                item(key = "trends_list_header") {
                    SectionHeader(title = "Full Chart Ranking")
                }
            }
            itemsIndexed(
                items = visibleTracks,
                key = { _, t -> "chart_${t.id}" },
                contentType = { _, _ -> "track_row" }
            ) { offsetIdx, track ->
                val realIdx = offsetIdx + startOffset
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    isDownloaded = downloadedTrackIds.contains(track.id),
                    rank = realIdx + 1,
                    onClick = {
                        onPlayTrackList(state.tracks, realIdx, "Top Charts · ${state.selectedGenre}", false)
                    },
                    onMoreClick = { onTrackMoreClick(track) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            if (state.tracks.size > state.visibleTrackCount) {
                item(key = "trends_load_more") {
                    LoadMoreSongsButton(
                        isLoading = false,
                        onClick = onLoadMore
                    )
                }
            }
        }
    }
}
