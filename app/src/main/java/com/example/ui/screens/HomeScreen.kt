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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.AudioQualityPreference
import com.example.model.MusicGenres
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.ui.components.ArtworkImage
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
    onOpenSearch: () -> Unit = {},
    onImportLocalAudio: () -> Unit,
    onLoadMoreTrending: () -> Unit = {},
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    val quickPickTracks = remember(listenHistory, state.trendingTracks) {
        (listenHistory.take(4) + state.trendingTracks.take(4))
            .distinctBy { it.id }
            .take(4)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home_screen"),
        contentPadding = bottomContentPadding
    ) {
        // 1. Sleek Quick Search Capsule Trigger
        item(key = "home_quick_search") {
            val pillShape = CircleShape
            Surface(
                onClick = onOpenSearch,
                shape = pillShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(48.dp)
                    .border(
                        width = 0.85.dp,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                            )
                        ),
                        shape = pillShape
                    )
                    .testTag("home_quick_search_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Search Bollywood, Arijit, K-Pop, songs…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "IN",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // 2. India & Asia + Global Genre Pills
        item(key = "genre_chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(MusicGenres.all, key = { it }) { genre ->
                    val selected = genre == state.selectedGenre
                    Surface(
                        onClick = { onSelectGenre(genre) },
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f)
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .border(
                                width = if (selected) 0.dp else 0.75.dp,
                                color = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                shape = CircleShape
                            )
                            .testTag("genre_chip_$genre")
                    ) {
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }

        // 3. Flagship Editorial Hero Banner (India & Asia Top Charts + Dynamic Spotlight Cover)
        item(key = "hero_banner") {
            val heroShape = RoundedCornerShape(26.dp)
            val spotlightTrack = state.trendingTracks.firstOrNull()
            val primaryColor = MaterialTheme.colorScheme.primary

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(216.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = heroShape,
                        ambientColor = Color.Black.copy(alpha = 0.48f),
                        spotColor = Color.Black.copy(alpha = 0.58f)
                    )
                    .clip(heroShape)
                    .border(
                        width = 0.85.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.22f),
                                Color.White.copy(alpha = 0.05f)
                            )
                        ),
                        shape = heroShape
                    )
            ) {
                if (!spotlightTrack?.artworkUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = spotlightTrack?.artworkUrl,
                        contentDescription = "Featured music showcase",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_music_banner),
                        contentDescription = "Featured music showcase",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Cinematic multi-stop readability scrim + subtle accent glow
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color(0xF0070910),
                                    0.58f to Color(0xC2090C14),
                                    1.0f to Color(0x70070910)
                                )
                            )
                        )
                        .drawBehind {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(primaryColor.copy(alpha = 0.30f), Color.Transparent),
                                    center = Offset(size.width * 0.12f, size.height * 0.15f),
                                    radius = size.width * 0.72f
                                )
                            )
                        }
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = if (state.selectedGenre == "All") "INDIA & ASIA · TOP CHARTS" else "${state.selectedGenre.uppercase()} · SPOTLIGHT",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.7.sp
                                ),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        Surface(
                            onClick = onOpenSettings,
                            color = Color.Black.copy(alpha = 0.54f),
                            shape = CircleShape,
                            modifier = Modifier.border(
                                0.8.dp,
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
                                CircleShape
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.selectedGenre == "All") "India & Asia Waves" else "Top ${state.selectedGenre} Cuts",
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = spotlightTrack?.let { "#1 Now · ${it.title} — ${it.artistName}" }
                                    ?: "Full-length ${activeQuality.label} audio with live lyrics & 5-band EQ",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.80f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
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
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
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
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.16f),
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier.testTag("hero_shuffle_button")
                                ) {
                                    Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_shuffle))
                                }
                            }
                        }

                        if (!spotlightTrack?.artworkUrl.isNullOrBlank()) {
                            Spacer(Modifier.width(12.dp))
                            val thumbShape = RoundedCornerShape(16.dp)
                            ArtworkImage(
                                url = spotlightTrack?.artworkUrl,
                                contentDescription = spotlightTrack?.title,
                                modifier = Modifier
                                    .size(82.dp)
                                    .shadow(12.dp, thumbShape)
                                    .border(1.dp, Color.White.copy(alpha = 0.25f), thumbShape),
                                shape = thumbShape
                            )
                        }
                    }
                }
            }
        }

        // 4. Error Notice
        if (state.errorMessage != null) {
            item(key = "home_error") {
                ErrorBannerCard(message = state.errorMessage, onRetry = onRetry)
            }
        }

        // 5. Loading indicator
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

        // 6. Instant 2x2 Quick-Play Grid (Fast Resume & Top Cuts)
        if (quickPickTracks.size >= 2) {
            item(key = "quick_play_grid") {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickPickTracks.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowItems.forEach { track ->
                                val isPlaying = track.id == currentTrackId
                                val tileShape = RoundedCornerShape(14.dp)
                                Surface(
                                    onClick = {
                                        val idx = quickPickTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                                        onPlayTrackList(quickPickTracks, idx, "Quick Picks", false)
                                    },
                                    shape = tileShape,
                                    color = if (isPlaying) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.90f)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(58.dp)
                                        .border(
                                            width = if (isPlaying) 1.1.dp else 0.65.dp,
                                            color = if (isPlaying) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                            } else {
                                                Color.White.copy(alpha = 0.08f)
                                            },
                                            shape = tileShape
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ArtworkImage(
                                            url = track.artworkUrl,
                                            contentDescription = track.title,
                                            modifier = Modifier.size(58.dp),
                                            shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        ) {
                                            Text(
                                                text = track.title,
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = track.artistName,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            if (rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // 7. Continue Listening (Listen History)
        if (listenHistory.isNotEmpty()) {
            item(key = "continue_header") {
                Spacer(Modifier.height(14.dp))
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

        // 8. Personalized History Recommendations
        if (state.recommendedTracks.isNotEmpty()) {
            item(key = "history_recs_header") {
                Spacer(Modifier.height(14.dp))
                SectionHeader(
                    title = "Picked for you",
                    subtitle = state.recommendedSeedTitle.takeIf { it.isNotBlank() }?.let { "Inspired by $it" },
                    actionLabel = "Play mix",
                    onActionClick = {
                        onPlayTrackList(state.recommendedTracks, 0, "Your History Mix", false)
                    }
                )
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

        // 9. Trending Now in India & Asia
        if (state.trendingTracks.isNotEmpty()) {
            item(key = "trending_header") {
                Spacer(Modifier.height(14.dp))
                SectionHeader(
                    title = if (state.selectedGenre == "All") "Trending in India & Asia" else "${state.selectedGenre} Hits",
                    subtitle = "Full-length live charts",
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

        // 10. Curated Playlists Carousel
        if (state.curatedPlaylists.isNotEmpty()) {
            item(key = "playlists_header") {
                Spacer(Modifier.height(16.dp))
                SectionHeader(
                    title = stringResource(R.string.section_curated_playlists),
                    subtitle = "India, Asia & global collections"
                )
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

        // 11. Indian Indie & Underground Rising
        if (state.undergroundTracks.isNotEmpty()) {
            item(key = "underground_header") {
                Spacer(Modifier.height(16.dp))
                SectionHeader(
                    title = "Indie & Chill Gems",
                    subtitle = "Fresh acoustic, lo-fi & rising artists"
                )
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
                            onClick = { onPlayTrackList(state.undergroundTracks, index, "Indie & Chill Gems", false) },
                            onMoreClick = { onTrackMoreClick(track) }
                        )
                    }
                }
            }
        }

        // 12. Offline / Local Audio Card
        item(key = "local_import_card") {
            Spacer(Modifier.height(20.dp))
            val cardShape = RoundedCornerShape(22.dp)
            Card(
                onClick = onImportLocalAudio,
                shape = cardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .border(
                        width = 0.85.dp,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
                                Color.White.copy(alpha = 0.08f)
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
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(15.dp),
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
                            text = "Import MP3, FLAC, WAV, or M4A directly from storage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
