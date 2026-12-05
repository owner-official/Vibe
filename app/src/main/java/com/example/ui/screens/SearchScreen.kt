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
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.SuggestionKind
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
import com.example.viewmodel.SearchUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    state: SearchUiState,
    searchHistory: List<String>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    downloadedTrackIds: Set<String> = emptySet(),
    subscribedArtistIds: Set<String>,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onSelectFilter: (SearchFilter) -> Unit,
    onLoadMoreTracks: () -> Unit,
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
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val quickTags = listOf("Bollywood", "Pop Hits", "Lo-Fi", "Hip-Hop", "Punjabi", "Chill", "Workout", "Acoustic", "Indie", "Electronic")

    // Smooth auto-focus when opening fresh search so user can type immediately
    LaunchedEffect(Unit) {
        if (state.query.isBlank() && !state.hasSearched) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("search_screen")
    ) {
        // Sleek YouTube-Style Capsule Search Bar (Zero text clipping, auto-focus, instant clear & submit)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    keyboard?.hide()
                    onBack()
                },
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

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .padding(end = 6.dp)
                    .border(
                        width = 0.85.dp,
                        color = if (state.query.isNotBlank()) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.50f)
                        },
                        shape = CircleShape
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (state.query.isNotBlank()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (state.query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.search_hint),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = state.query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    onSearch(state.query)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("search_input_field")
                        )
                    }
                    if (state.query.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                onQueryChange("")
                                runCatching { focusRequester.requestFocus() }
                                keyboard?.show()
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear query",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Surface(
                            onClick = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onSearch(state.query)
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("search_submit_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Submit search",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Single Clean Category Filter Bar (Shown only once searched — zero double chip rows!)
        if (state.hasSearched && state.query.isNotBlank()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SearchFilter.entries, key = { it.name }) { filter ->
                    val isSelected = state.activeFilter == filter
                    Surface(
                        onClick = { onSelectFilter(filter) },
                        shape = CircleShape,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        contentColor = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .border(
                                width = if (isSelected) 0.dp else 0.7.dp,
                                color = if (isSelected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = CircleShape
                            )
                            .testTag("search_filter_${filter.name.lowercase()}")
                    ) {
                        Text(
                            text = filter.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // Live Personalized Typeahead Suggestions
        if (!state.hasSearched && state.suggestions.isNotEmpty() && !state.isLoading && state.query.isNotBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = bottomContentPadding
            ) {
                items(state.suggestions.take(9), key = { "sug_${it.kind.name}_${it.text}" }) { suggestion ->
                    val (icon, iconTint) = when (suggestion.kind) {
                        SuggestionKind.RECENT_SEARCH -> Icons.Rounded.History to MaterialTheme.colorScheme.onSurfaceVariant
                        SuggestionKind.PERSONALIZED_TRACK -> Icons.Rounded.Favorite to MaterialTheme.colorScheme.primary
                        SuggestionKind.PERSONALIZED_ARTIST -> Icons.Rounded.AutoAwesome to MaterialTheme.colorScheme.primary
                        SuggestionKind.CATALOG -> Icons.Rounded.Search to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onSearch(suggestion.text)
                            }
                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = suggestion.text,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (suggestion.subtitle.isNotBlank()) {
                                Text(
                                    text = suggestion.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (suggestion.kind == SuggestionKind.PERSONALIZED_TRACK ||
                                        suggestion.kind == SuggestionKind.PERSONALIZED_ARTIST
                                    ) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { onQueryChange(suggestion.text) },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NorthWest,
                                contentDescription = "Insert suggestion into search bar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            return@Column
        }

        // Idle Search Discovery (Personalized For You + Jump Back In + Recent Searches + Moods)
        if (!state.hasSearched || state.query.isBlank()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = bottomContentPadding
            ) {
                if (state.personalizedArtists.isNotEmpty()) {
                    item(key = "for_you_artists") {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Personalized for you",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.personalizedArtists.take(8).forEach { artistName ->
                                    Surface(
                                        onClick = {
                                            focusManager.clearFocus()
                                            keyboard?.hide()
                                            onSearch(artistName)
                                        },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        contentColor = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.border(
                                            width = 0.75.dp,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
                                            shape = CircleShape
                                        )
                                    ) {
                                        Text(
                                            text = artistName,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.personalizedQuickPicks.isNotEmpty()) {
                    item(key = "jump_back_in_header") {
                        Text(
                            text = "Jump back in",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp)
                        )
                    }
                    item(key = "jump_back_in_row") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(state.personalizedQuickPicks, key = { _, t -> "qp_${t.id}" }) { idx, track ->
                                val cardShape = RoundedCornerShape(16.dp)
                                Surface(
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onPlayTrackList(state.personalizedQuickPicks, idx, "Jump back in", false)
                                    },
                                    shape = cardShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .width(214.dp)
                                        .border(
                                            0.65.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            cardShape
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ArtworkImage(
                                            url = track.artworkUrl,
                                            contentDescription = track.title,
                                            modifier = Modifier.size(46.dp),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = track.title,
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurface,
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
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                item(key = "quick_tags") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = "Explore moods & genres",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickTags.forEach { tag ->
                                Surface(
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSearch(tag)
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.border(
                                        0.7.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                        CircleShape
                                    )
                                ) {
                                    Text(
                                        text = tag,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp)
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
                    items(searchHistory.take(12), key = { "sh_$it" }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    keyboard?.hide()
                                    onSearch(item)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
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
            val tracks = state.tracks
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = bottomContentPadding,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                when (state.activeFilter) {
                    SearchFilter.ALL -> {
                        if (tracks.isEmpty() && state.artists.isEmpty() && state.playlists.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No results found",
                                    subtitle = "Try another song title, artist name, or mood."
                                )
                            }
                        } else {
                            // Exact #1 Best Match Card (never duplicated below!)
                            tracks.firstOrNull()?.let { topTrack ->
                                item(key = "top_result_card") {
                                    TopResultCard(
                                        track = topTrack,
                                        isPersonalized = state.personalizedTrackIds.contains(topTrack.id),
                                        onPlay = { onPlayTrackList(tracks, 0, "Search · ${state.query}", false) }
                                    )
                                }
                            }

                            val remainingTracks = if (tracks.size > 1) tracks.drop(1) else emptyList()
                            if (remainingTracks.isNotEmpty()) {
                                item(key = "all_songs_header") {
                                    SectionHeader(
                                        title = "Songs",
                                        actionLabel = null,
                                        onActionClick = null
                                    )
                                }
                                itemsIndexed(remainingTracks, key = { _, t -> "all_trk_${t.id}" }) { offsetIdx, track ->
                                    val realIndex = offsetIdx + 1
                                    TrackListRow(
                                        track = track,
                                        isCurrentTrack = track.id == currentTrackId,
                                        isLiked = likedTrackIds.contains(track.id),
                                        isDownloaded = downloadedTrackIds.contains(track.id),
                                        onClick = { onPlayTrackList(tracks, realIndex, "Search · ${state.query}", false) },
                                        onMoreClick = { onTrackMoreClick(track) },
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    )
                                }
                            }

                            if (state.canLoadMore || state.isLoadingMore) {
                                item(key = "all_load_more") {
                                    LoadMoreSongsButton(
                                        isLoading = state.isLoadingMore,
                                        onClick = onLoadMoreTracks
                                    )
                                }
                            }

                            if (state.artists.isNotEmpty()) {
                                item(key = "all_artists_header") {
                                    Spacer(Modifier.height(10.dp))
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
                                    Spacer(Modifier.height(10.dp))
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
                        if (tracks.isEmpty()) {
                            item {
                                SonoraEmptyState(
                                    title = "No songs found",
                                    subtitle = "Try another song title or artist name."
                                )
                            }
                        } else {
                            itemsIndexed(tracks, key = { _, t -> "sr_trk_${t.id}" }) { index, track ->
                                TrackListRow(
                                    track = track,
                                    isCurrentTrack = track.id == currentTrackId,
                                    isLiked = likedTrackIds.contains(track.id),
                                    isDownloaded = downloadedTrackIds.contains(track.id),
                                    onClick = { onPlayTrackList(tracks, index, "Search · ${state.query}", false) },
                                    onMoreClick = { onTrackMoreClick(track) },
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )
                            }
                            if (state.canLoadMore || state.isLoadingMore) {
                                item(key = "tracks_load_more") {
                                    LoadMoreSongsButton(
                                        isLoading = state.isLoadingMore,
                                        onClick = onLoadMoreTracks
                                    )
                                }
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
                                        .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), cardShape)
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
                                            modifier = Modifier.size(50.dp),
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
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = if (artist.followerCount > 0L) {
                                                    "${formatCompactCount(artist.followerCount)} followers"
                                                } else "Artist",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        if (isSub) {
                                            OutlinedButton(onClick = { onToggleSubscribe(artist) }, shape = CircleShape) {
                                                Text("Following", style = MaterialTheme.typography.labelMedium)
                                            }
                                        } else {
                                            FilledTonalButton(onClick = { onToggleSubscribe(artist) }, shape = CircleShape) {
                                                Text("Follow", style = MaterialTheme.typography.labelMedium)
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
                                        .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), cardShape)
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
                                            modifier = Modifier.size(54.dp),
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
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
internal fun LoadMoreSongsButton(
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            onClick = { if (!isLoading) onClick() },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
                .testTag("load_more_songs_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Loading more…",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                    )
                } else {
                    Text(
                        text = "Load more songs",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopResultCard(
    track: Track,
    isPersonalized: Boolean,
    onPlay: () -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onPlay,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .border(
                width = if (isPersonalized) 1.dp else 0.75.dp,
                color = if (isPersonalized) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                },
                shape = shape
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isPersonalized) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = if (isPersonalized) "FOR YOU · BEST MATCH" else "BEST MATCH",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.1.sp
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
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
                modifier = Modifier.size(44.dp)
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
