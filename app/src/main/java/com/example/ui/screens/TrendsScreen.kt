package com.example.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.example.ui.components.TrackListRow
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
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    val timeOptions = listOf(
        "week" to "This Week",
        "month" to "This Month",
        "allTime" to "All Time"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("trends_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Editorial India & Asia Top Charts Banner
        item(key = "trends_banner") {
            val shape = RoundedCornerShape(24.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.42f),
                        spotColor = Color.Black.copy(alpha = 0.52f)
                    )
                    .clip(shape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                MaterialTheme.colorScheme.surfaceContainerLow,
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                            )
                        )
                    )
                    .border(
                        width = 0.85.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.20f),
                                Color.White.copy(alpha = 0.04f)
                            )
                        ),
                        shape = shape
                    )
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .size(52.dp)
                            .border(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Whatshot,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "INDIA & ASIA CHARTS",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.1.sp
                            ),
                            color = MaterialTheme.colorScheme.primary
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
                    val selected = state.selectedTime == key
                    Surface(
                        onClick = { onSelectTime(key) },
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .border(
                                width = if (selected) 0.dp else 0.7.dp,
                                color = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = CircleShape
                            )
                            .testTag("trend_time_$key")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Genre Pills Strip
        item(key = "trend_genres") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(MusicGenres.all, key = { "tr_$it" }) { genre ->
                    val selected = state.selectedGenre == genre
                    Surface(
                        onClick = { onSelectGenre(genre) },
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.border(
                            width = if (selected) 0.dp else 0.7.dp,
                            color = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            shape = CircleShape
                        )
                    ) {
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp)
                        )
                    }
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
            val podiumTracks = state.tracks.take(3)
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
                        itemsIndexed(podiumTracks, key = { _, t -> "podium_${t.id}" }) { idx, track ->
                            val rank = idx + 1
                            val medalColor = when (rank) {
                                1 -> Color(0xFFF6C453)
                                2 -> Color(0xFFCBD5E1)
                                else -> Color(0xFFE08E5A)
                            }
                            val isPlaying = track.id == currentTrackId
                            val cardShape = RoundedCornerShape(20.dp)
                            Surface(
                                onClick = {
                                    onPlayTrackList(state.tracks, idx, "Top Charts · ${state.selectedGenre}", false)
                                },
                                shape = cardShape,
                                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                                modifier = Modifier
                                    .width(154.dp)
                                    .shadow(8.dp, cardShape)
                                    .border(
                                        width = if (isPlaying) 1.5.dp else 0.9.dp,
                                        color = if (isPlaying) MaterialTheme.colorScheme.primary else medalColor.copy(alpha = 0.45f),
                                        shape = cardShape
                                    )
                            ) {
                                Column(modifier = Modifier.padding(9.dp)) {
                                    val artShape = RoundedCornerShape(14.dp)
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
                                                    barWidth = 3.5.dp,
                                                    maxBarHeight = 22.dp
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
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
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
            val startOffset = if (podiumTracks.size >= 3) 3 else 0
            val visibleTracks = state.tracks.take(state.visibleTrackCount).drop(startOffset)
            if (visibleTracks.isNotEmpty() && startOffset > 0) {
                item(key = "trends_list_header") {
                    SectionHeader(title = "Full Chart Ranking")
                }
            }
            itemsIndexed(visibleTracks, key = { _, t -> "chart_${t.id}" }) { offsetIdx, track ->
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
