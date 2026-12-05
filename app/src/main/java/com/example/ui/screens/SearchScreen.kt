package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.formatCompactCount
import com.example.model.formatDuration
import com.example.ui.components.ArtistAvatarItem
import com.example.ui.components.ArtworkImage
import com.example.ui.components.ErrorBannerCard
import com.example.ui.components.RemotePlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonoraEmptyState
import com.example.ui.components.TrackListRow
import com.example.viewmodel.SearchFilter
import com.example.viewmodel.SearchRefinement
import com.example.viewmodel.SearchUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    searchHistory: List<String>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    subscribedArtistIds: Set<String>,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onSelectFilter: (SearchFilter) -> Unit,
    onSelectRefinement: (SearchRefinement) -> Unit,
    onDeleteHistoryItem: (String) -> Unit,
    onClearHistory: () -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onToggleSubscribe: (Artist) -> Unit,
    onOpenPlaylist: (RemotePlaylist) -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 160.dp)
) {
    BackHandler(onBack = onBack)
    val keyboard = LocalSoftwareKeyboardController.current
    val quickTags = listOf("Lo-Fi", "Bollywood", "Pop Hits", "Hip-Hop", "Synthwave", "Chill", "Workout", "Acoustic", "Punjabi", "Ambient")

    val refinedTracks = remember(state.tracks, state.refinement, state.query) {
        when (state.refinement) {
            SearchRefinement.TOP_MATCH -> state.tracks
            SearchRefinement.FULL_SONGS -> state.tracks.filter { it.durationSeconds == 0 || it.durationSeconds >= 120 }
                .ifEmpty { state.tracks }
            SearchRefinement.EXACT_TITLE -> {
                val q = state.query.lowercase().trim()
                val matching = state.tracks.filter { it.title.lowercase().contains(q) }
                if (matching.isNotEmpty()) matching else state.tracks
            }
            SearchRefinement.LONGEST -> state.tracks.sortedByDescending { it.durationSeconds }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("search_screen")
    ) {
        // Elevated Glass Pill Search Bar (Guaranteed crisp icons in Dark & AMOLED Black themes)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("search_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        stringResource(R.string.search_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                    focusedTextColor = MaterialTheme.colorScheme.onSurface,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    cursorColor = MaterialTheme.colorScheme.primary
                ),
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear query",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        keyboard?.hide()
                        onSearch(state.query)
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .testTag("search_input_field")
            )
        }

        // Category Filter Chips (All, Songs, Artists, Playlists)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(SearchFilter.entries, key = { it.name }) { filter ->
                val isSelected = state.activeFilter == filter
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectFilter(filter) },
                    label = {
                        Text(
                            text = filter.label,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                        selectedBorderColor = Color.Transparent
                    ),
                    shape = CircleShape,
                    modifier = Modifier.testTag("search_filter_${filter.name.lowercase()}")
                )
            }
        }

        // Refinement Pills (shown once search results are loaded for All / Songs)
        if (state.hasSearched && !state.isLoading && state.tracks.isNotEmpty() &&
            (state.activeFilter == SearchFilter.ALL || state.activeFilter == SearchFilter.TRACKS)
        ) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "refine_icon") {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Refine results",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 2.dp)
                            .size(16.dp)
                    )
                }
                items(SearchRefinement.entries, key = { it.name }) { ref ->
                    val selected = state.refinement == ref
                    Surface(
                        onClick = { onSelectRefinement(ref) },
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.75f)
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.border(
                            width = 0.8.dp,
                            color = if (selected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            shape = CircleShape
                        )
                    ) {
                        Text(
                            text = ref.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Body
        if (state.suggestions.isNotEmpty() && !state.isLoading && (!state.hasSearched || state.query.isNotBlank())) {
            val showingLiveTypeahead = !state.hasSearched && state.suggestions.isNotEmpty()
            if (showingLiveTypeahead) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = bottomContentPadding
                ) {
                    item(key = "sug_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Suggestions",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(state.suggestions, key = { "sug_$it" }) { suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    keyboard?.hide()
                                    onSearch(suggestion)
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onQueryChange(suggestion) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NorthWest,
                                    contentDescription = "Insert suggestion",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                return@Column
            }
        }

        if (!state.hasSearched || state.query.isBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = bottomContentPadding
            ) {
                item(key = "quick_tags") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = "Explore moods & genres",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickTags.forEach { tag ->
                                Surface(
                                    onClick = {
                                        keyboard?.hide()
                                        onSearch(tag)
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.border(
                                        0.8.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f),
                                        CircleShape
                                    )
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (searchHistory.isNotEmpty()) {
                    item(key = "history_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Recent searches",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            TextButton(onClick = onClearHistory) {
                                Text(stringResource(R.string.action_clear), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    items(searchHistory, key = { "sh_$it" }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    keyboard?.hide()
                                    onSearch(item)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = CircleShape,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = item,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { onQueryChange(item) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.NorthWest,
                                    contentDescription = "Insert query",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onDeleteHistoryItem(item) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove search item",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else if (state.errorMessage != null) {
            ErrorBannerCard(message = state.errorMessage, onRetry = { onSearch(state.query) })
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = bottomContentPadding,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                when (state.activeFilter) {
                    SearchFilter.ALL -> {
                        if (refinedTracks.isEmpty() && state.artists.isEmpty() && state.playlists.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No results found",
                                    subtitle = "Try another song title, artist name, or mood."
                                )
                            }
                        } else {
                            // Top Result Spotlight Card
                            refinedTracks.firstOrNull()?.let { topTrack ->
                                item(key = "top_result_card") {
                                    TopResultCard(
                                        track = topTrack,
                                        onPlay = { onPlayTrackList(refinedTracks, 0, "Search · ${state.query}", false) }
                                    )
                                }
                            }

                            if (refinedTracks.isNotEmpty()) {
                                item(key = "all_songs_header") {
                                    SectionHeader(
                                        title = "Songs",
                                        actionLabel = if (refinedTracks.size > 6) "See all" else null,
                                        onActionClick = { onSelectFilter(SearchFilter.TRACKS) }
                                    )
                                }
                                itemsIndexed(refinedTracks.take(8), key = { _, t -> "all_trk_${t.id}" }) { index, track ->
                                    TrackListRow(
                                        track = track,
                                        isCurrentTrack = track.id == currentTrackId,
                                        isLiked = likedTrackIds.contains(track.id),
                                        onClick = { onPlayTrackList(refinedTracks, index, "Search · ${state.query}", false) },
                                        onMoreClick = { onTrackMoreClick(track) },
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    )
                                }
                            }

                            if (state.artists.isNotEmpty()) {
                                item(key = "all_artists_header") {
                                    Spacer(Modifier.height(8.dp))
                                    SectionHeader(
                                        title = "Artists",
                                        actionLabel = if (state.artists.size > 5) "See all" else null,
                                        onActionClick = { onSelectFilter(SearchFilter.ARTISTS) }
                                    )
                                }
                                item(key = "all_artists_row") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        items(state.artists.take(10), key = { "all_art_${it.id}" }) { artist ->
                                            ArtistAvatarItem(
                                                artist = artist,
                                                onClick = { onOpenArtist(artist) }
                                            )
                                        }
                                    }
                                }
                            }

                            if (state.playlists.isNotEmpty()) {
                                item(key = "all_playlists_header") {
                                    Spacer(Modifier.height(8.dp))
                                    SectionHeader(
                                        title = "Playlists & Albums",
                                        actionLabel = if (state.playlists.size > 5) "See all" else null,
                                        onActionClick = { onSelectFilter(SearchFilter.PLAYLISTS) }
                                    )
                                }
                                item(key = "all_playlists_row") {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(state.playlists.take(10), key = { "all_pl_${it.id}" }) { pl ->
                                            RemotePlaylistCard(
                                                playlist = pl,
                                                onClick = { onOpenPlaylist(pl) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SearchFilter.TRACKS -> {
                        if (refinedTracks.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No songs found",
                                    subtitle = "Try another keyword or switch to Artists or Playlists."
                                )
                            }
                        } else {
                            itemsIndexed(refinedTracks, key = { _, t -> "sr_trk_${t.id}" }) { index, track ->
                                TrackListRow(
                                    track = track,
                                    isCurrentTrack = track.id == currentTrackId,
                                    isLiked = likedTrackIds.contains(track.id),
                                    onClick = { onPlayTrackList(refinedTracks, index, "Search · ${state.query}", false) },
                                    onMoreClick = { onTrackMoreClick(track) },
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                            }
                        }
                    }

                    SearchFilter.ARTISTS -> {
                        if (state.artists.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No artists found",
                                    subtitle = "Try a different artist name."
                                )
                            }
                        } else {
                            items(state.artists, key = { "sr_art_${it.id}" }) { artist ->
                                val isSub = subscribedArtistIds.contains(artist.id)
                                val cardShape = RoundedCornerShape(16.dp)
                                Surface(
                                    onClick = { onOpenArtist(artist) },
                                    shape = cardShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 3.dp)
                                        .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), cardShape)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ArtworkImage(
                                            url = artist.avatarUrl,
                                            contentDescription = artist.name,
                                            modifier = Modifier
                                                .size(52.dp)
                                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), CircleShape),
                                            shape = CircleShape
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = artist.name,
                                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (artist.isVerified) {
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(
                                                        Icons.Rounded.Verified,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.secondary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            if (artist.followerCount > 0L) {
                                                Text(
                                                    text = "${formatCompactCount(artist.followerCount)} followers",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            } else {
                                                Text(
                                                    text = "Artist",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        if (isSub) {
                                            OutlinedButton(onClick = { onToggleSubscribe(artist) }, shape = CircleShape) {
                                                Text(stringResource(R.string.action_subscribed), style = MaterialTheme.typography.labelMedium)
                                            }
                                        } else {
                                            FilledTonalButton(onClick = { onToggleSubscribe(artist) }, shape = CircleShape) {
                                                Text(stringResource(R.string.action_subscribe), style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SearchFilter.PLAYLISTS -> {
                        if (state.playlists.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No playlists found",
                                    subtitle = "Try searching by mood, genre, or curator name."
                                )
                            }
                        } else {
                            items(state.playlists, key = { "sr_pl_${it.id}" }) { pl ->
                                val cardShape = RoundedCornerShape(16.dp)
                                Surface(
                                    onClick = { onOpenPlaylist(pl) },
                                    shape = cardShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 3.dp)
                                        .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), cardShape)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ArtworkImage(
                                            url = pl.artworkUrl,
                                            contentDescription = pl.name,
                                            modifier = Modifier.size(56.dp),
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = pl.name,
                                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${pl.creatorName} · ${if (pl.isAlbum) "Album" else "Playlist"}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (pl.trackCount > 0) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                shape = CircleShape
                                            ) {
                                                Text(
                                                    text = "${pl.trackCount}",
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.secondary,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopResultCard(
    track: Track,
    onPlay: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Surface(
        onClick = onPlay,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
                    )
                ),
                shape = shape
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            Color.Transparent
                        )
                    )
                )
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.size(72.dp),
                shape = RoundedCornerShape(16.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "TOP RESULT",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(track.artistName)
                        if (track.durationSeconds > 0) append(" · ${formatDuration(track.durationSeconds)}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Surface(
                onClick = onPlay,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play top result",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}
