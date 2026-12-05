package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AudioQualityPreference
import com.example.model.MusicGenres
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.ui.components.CompactTrackCard
import com.example.ui.components.ErrorBannerCard
import com.example.ui.components.RemotePlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.TrackListRow
import com.example.viewmodel.HomeUiState

@Composable
fun HomeScreen(
    state: HomeUiState,
    listenHistory: List<Track>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    downloadedTrackIds: Set<String> = emptySet(),
    activeQuality: AudioQualityPreference,
    onSelectGenre: (String) -> Unit,
    onRetry: () -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    onOpenRemotePlaylist: (RemotePlaylist) -> Unit,
    onOpenTrendsTab: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onImportLocalAudio: () -> Unit,
    onLoadMoreTrending: () -> Unit = {},
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Genre Filter Chips
        item(key = "genre_chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(MusicGenres.all, key = { it }) { genre ->
                    val selected = genre == state.selectedGenre
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectGenre(genre) },
                        label = {
                            Text(
                                genre,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                )
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            selectedBorderColor = Color.Transparent
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("genre_chip_$genre")
                    )
                }
            }
        }

        // Featured Hero Banner (Editorial Studio Card)
        item(key = "hero_banner") {
            val heroShape = RoundedCornerShape(24.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(210.dp)
                    .shadow(
                        elevation = 14.dp,
                        shape = heroShape,
                        ambientColor = Color.Black.copy(alpha = 0.45f),
                        spotColor = Color.Black.copy(alpha = 0.55f)
                    )
                    .clip(heroShape)
                    .border(
                        width = 0.75.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.18f),
                                Color.White.copy(alpha = 0.04f)
                            )
                        ),
                        shape = heroShape
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_music_banner),
                    contentDescription = "Featured music showcase",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xE6080A10),
                                    Color(0x99080A10),
                                    Color(0x40080A10)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(9.dp)
                        ) {
                            Text(
                                text = if (state.selectedGenre == "All") "AD-FREE · FULL SONGS" else state.selectedGenre.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }

                        Surface(
                            onClick = onOpenSettings,
                            color = Color.Black.copy(alpha = 0.56f),
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.border(
                                0.8.dp,
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
                                RoundedCornerShape(9.dp)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.HighQuality,
                                    contentDescription = "Audio quality settings",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = activeQuality.badge,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }
                        }
                    }

                    Column {
                        Text(
                            text = if (state.selectedGenre == "All") "Fresh Waves & Top Charts" else "Top ${state.selectedGenre} Cuts",
                            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Stream instantly in ${activeQuality.label} with live lyrics & 5-band EQ",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f)
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    if (state.trendingTracks.isNotEmpty()) {
                                        onPlayTrackList(state.trendingTracks, 0, "Trending · ${state.selectedGenre}", false)
                                    }
                                },
                                enabled = state.trendingTracks.isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("hero_play_all_button")
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_play_all))
                            }

                            FilledTonalButton(
                                onClick = {
                                    if (state.trendingTracks.isNotEmpty()) {
                                        onPlayTrackList(state.trendingTracks, 0, "Shuffle · ${state.selectedGenre}", true)
                                    }
                                },
                                enabled = state.trendingTracks.isNotEmpty(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color.White.copy(alpha = 0.16f),
                                    contentColor = Color.White
                                ),
                                modifier = Modifier.testTag("hero_shuffle_button")
                            ) {
                                Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_shuffle))
                            }
                        }
                    }
                }
            }
        }

        // Error notice if offline
        if (state.errorMessage != null) {
            item(key = "home_error") {
                ErrorBannerCard(message = state.errorMessage, onRetry = onRetry)
            }
        }

        // Loading indicator
        if (state.isLoading && state.trendingTracks.isEmpty()) {
            item(key = "home_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // Continue Listening (Listen History)
        if (listenHistory.isNotEmpty()) {
            item(key = "continue_header") {
                Spacer(Modifier.height(10.dp))
                SectionHeader(
                    title = stringResource(R.string.section_continue_listening),
                    actionLabel = "See all",
                    onActionClick = onOpenHistory
                )
            }
            item(key = "continue_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(listenHistory.take(12), key = { idx, t -> "hist_${idx}_${t.id}" }) { index, track ->
                        CompactTrackCard(
                            track = track,
                            isCurrentTrack = track.id == currentTrackId,
                            onClick = { onPlayTrackList(listenHistory, index, "Listen History", false) },
                            onMoreClick = { onTrackMoreClick(track) },
                            cardWidth = 148.dp
                        )
                    }
                }
            }
        }

        // Personalized YouTube-Style Recommendations Based on User History
        if (state.recommendedTracks.isNotEmpty()) {
            item(key = "history_recs_header") {
                Spacer(Modifier.height(14.dp))
                SectionHeader(
                    title = "Picked for you",
                    actionLabel = "Play mix",
                    onActionClick = {
                        onPlayTrackList(state.recommendedTracks, 0, "Your History Mix", false)
                    }
                )
                if (state.recommendedSeedTitle.isNotBlank()) {
                    Text(
                        text = "Because you listened to ${state.recommendedSeedTitle}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 6.dp)
                    )
                }
            }
            item(key = "history_recs_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.testTag("home_history_recommendations_row")
                ) {
                    itemsIndexed(state.recommendedTracks, key = { idx, t -> "rec_${idx}_${t.id}" }) { index, track ->
                        CompactTrackCard(
                            track = track,
                            isCurrentTrack = track.id == currentTrackId,
                            onClick = { onPlayTrackList(state.recommendedTracks, index, "Picked for you", false) },
                            onMoreClick = { onTrackMoreClick(track) },
                            cardWidth = 152.dp
                        )
                    }
                }
            }
        }

        // Trending Now List
        if (state.trendingTracks.isNotEmpty()) {
            item(key = "trending_header") {
                Spacer(Modifier.height(14.dp))
                SectionHeader(
                    title = stringResource(R.string.section_trending_now),
                    actionLabel = "Full chart",
                    onActionClick = onOpenTrendsTab
                )
            }
            val visibleTrending = state.trendingTracks.take(state.visibleTrendingCount)
            itemsIndexed(visibleTrending, key = { _, t -> "home_trend_${t.id}" }) { index, track ->
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    isDownloaded = downloadedTrackIds.contains(track.id),
                    rank = index + 1,
                    onClick = {
                        onPlayTrackList(state.trendingTracks, index, "Trending · ${state.selectedGenre}", false)
                    },
                    onMoreClick = { onTrackMoreClick(track) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
            if (state.trendingTracks.size > state.visibleTrendingCount) {
                item(key = "home_load_more") {
                    LoadMoreSongsButton(
                        isLoading = false,
                        onClick = onLoadMoreTrending
                    )
                }
            }
        }

        // Curated Playlists Carousel
        if (state.curatedPlaylists.isNotEmpty()) {
            item(key = "playlists_header") {
                Spacer(Modifier.height(16.dp))
                SectionHeader(title = stringResource(R.string.section_curated_playlists))
            }
            item(key = "playlists_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(state.curatedPlaylists, key = { "pl_${it.id}" }) { playlist ->
                        RemotePlaylistCard(
                            playlist = playlist,
                            onClick = { onOpenRemotePlaylist(playlist) }
                        )
                    }
                }
            }
        }

        // Underground Rising Carousel
        if (state.undergroundTracks.isNotEmpty()) {
            item(key = "underground_header") {
                Spacer(Modifier.height(16.dp))
                SectionHeader(title = stringResource(R.string.section_underground))
            }
            item(key = "underground_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(state.undergroundTracks, key = { _, t -> "ug_${t.id}" }) { index, track ->
                        CompactTrackCard(
                            track = track,
                            isCurrentTrack = track.id == currentTrackId,
                            onClick = { onPlayTrackList(state.undergroundTracks, index, "Underground Rising", false) },
                            onMoreClick = { onTrackMoreClick(track) }
                        )
                    }
                }
            }
        }

        // Offline / Local Audio Card
        item(key = "local_import_card") {
            Spacer(Modifier.height(20.dp))
            val cardShape = RoundedCornerShape(22.dp)
            Card(
                onClick = onImportLocalAudio,
                shape = cardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .border(
                        width = 1.dp,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        ),
                        shape = cardShape
                    )
                    .testTag("home_import_local_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.AudioFile,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Play Local Audio Files",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Import MP3, FLAC, WAV, or M4A tracks directly with zero storage permissions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
