package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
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
import com.example.model.YouTubeVideoItem
import com.example.model.formatCompactCount
import com.example.model.formatDuration
import com.example.ui.components.ArtistAvatarItem
import com.example.ui.components.ArtworkImage
import com.example.ui.components.ErrorBannerCard
import com.example.ui.components.RemotePlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonoraEmptyState
import com.example.ui.components.SonoraPillChip
import com.example.ui.components.TrackListRow
import com.example.viewmodel.SearchFilter
import com.example.viewmodel.SearchUiState

private enum class SearchViewMode {
    SUGGESTIONS,
    IDLE,
    LOADING,
    ERROR,
    RESULTS
}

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
    onPlayVideoList: (List<YouTubeVideoItem>, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
    onOpenVideo: (YouTubeVideoItem) -> Unit = {},
    onPlayVideoAudioOnly: (YouTubeVideoItem) -> Unit = {},
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 160.dp)
) {
    BackHandler(onBack = onBack)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var isInputFocused by remember { mutableStateOf(false) }

    val isVideoMode = state.activeFilter == SearchFilter.VIDEOS

    val regionMoodTiles = remember {
        listOf(
            Triple("Bollywood Hits", "Hindi top songs", Color(0xFFFF4D6D)),
            Triple("Punjabi Vibes", "Punjabi hits", Color(0xFFF59E0B)),
            Triple("Tamil & Telugu", "Tamil Telugu hits", Color(0xFF10B981)),
            Triple("K-Pop & Global", "K-Pop pop hits", Color(0xFFA855F7)),
            Triple("Hindi Lo-Fi", "Bollywood lofi chill", Color(0xFF38BDF8)),
            Triple("Desi Hip-Hop", "Desi rap hits", Color(0xFFEF4444)),
            Triple("Pop Hits", "Top pop hits", Color(0xFFEC4899)),
            Triple("Chill & Indie", "Indie acoustic chill", Color(0xFF14B8A6))
        )
    }

    val videoMoodTiles = remember {
        listOf(
            Triple("Trending Now", "trending today", Color(0xFFFF2E63)),
            Triple("Tech & AI", "latest tech gadgets review", Color(0xFF38BDF8)),
            Triple("Gaming 4K", "gameplay walkthrough 4k", Color(0xFF10B981)),
            Triple("Podcasts & Talks", "best podcast episode", Color(0xFFA855F7)),
            Triple("Comedy & Vlogs", "funny vlog standup", Color(0xFFF59E0B)),
            Triple("Music Videos", "official music video 4k", Color(0xFFEC4899))
        )
    }

    // Smooth auto-focus when opening fresh search so user can type immediately
    LaunchedEffect(Unit) {
        if (state.query.isBlank() && !state.hasSearched) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val barBorderColor by animateColorAsState(
        targetValue = when {
            state.query.isNotBlank() || isInputFocused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.62f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "search_bar_border"
    )
    val barIconColor by animateColorAsState(
        targetValue = if (state.query.isNotBlank() || isInputFocused) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200),
        label = "search_bar_icon_tint"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("search_screen")
    ) {
        // Sleek Single-Border Capsule Search Header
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
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    width = if (isInputFocused || state.query.isNotBlank()) 1.1.dp else 0.75.dp,
                    color = barBorderColor
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .padding(end = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 15.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isVideoMode) Icons.Rounded.SmartDisplay else Icons.Rounded.Search,
                        contentDescription = null,
                        tint = if (isVideoMode) Color(0xFFFF2E63) else barIconColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (state.query.isEmpty()) {
                            Text(
                                text = if (isVideoMode) {
                                    "Search anything on YouTube…"
                                } else {
                                    stringResource(R.string.search_hint)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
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
                                .onFocusChanged { isInputFocused = it.isFocused }
                                .testTag("search_input_field")
                        )
                    }

                    AnimatedVisibility(
                        visible = state.query.isNotEmpty(),
                        enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.8f, animationSpec = tween(160)),
                        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.8f, animationSpec = tween(120))
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    onQueryChange("")
                                    runCatching { focusRequester.requestFocus() }
                                    keyboard?.show()
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear query",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(2.dp))
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSearch(state.query)
                                    }
                                    .testTag("search_submit_button")
                            ) {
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

        // Always-accessible Category Filter Row (including dedicated YouTube Videos section)
        Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(SearchFilter.entries, key = { it.name }) { filter ->
                    SonoraPillChip(
                        label = filter.label,
                        selected = state.activeFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        minWidth = 60.dp,
                        leadingIcon = if (filter == SearchFilter.VIDEOS) Icons.Rounded.SmartDisplay else null,
                        modifier = Modifier.testTag("search_filter_${filter.name.lowercase()}")
                    )
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        val viewMode = when {
            !state.hasSearched && state.suggestions.isNotEmpty() && !state.isLoading && !state.isLoadingVideos && state.query.isNotBlank() ->
                SearchViewMode.SUGGESTIONS
            !state.hasSearched || state.query.isBlank() ->
                SearchViewMode.IDLE
            isVideoMode && state.isLoadingVideos ->
                SearchViewMode.LOADING
            !isVideoMode && state.isLoading ->
                SearchViewMode.LOADING
            isVideoMode && state.videoErrorMessage != null && state.videos.isEmpty() ->
                SearchViewMode.ERROR
            !isVideoMode && state.errorMessage != null ->
                SearchViewMode.ERROR
            else ->
                SearchViewMode.RESULTS
        }

        AnimatedContent(
            targetState = viewMode,
            transitionSpec = {
                (fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                    slideInVertically(
                        initialOffsetY = { it / 24 },
                        animationSpec = tween(220, easing = FastOutSlowInEasing)
                    )).togetherWith(fadeOut(tween(130)))
            },
            modifier = Modifier.weight(1f),
            label = "search_view_mode"
        ) { mode ->
            when (mode) {
                SearchViewMode.SUGGESTIONS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = bottomContentPadding
                    ) {
                        items(state.suggestions.take(9), key = { "sug_${it.kind.name}_${it.text}" }) { suggestion ->
                            val isPersonalized = suggestion.kind == SuggestionKind.PERSONALIZED_TRACK ||
                                suggestion.kind == SuggestionKind.PERSONALIZED_ARTIST
                            val (icon, iconTint, badgeBg) = when (suggestion.kind) {
                                SuggestionKind.RECENT_SEARCH -> Triple(
                                    Icons.Rounded.History,
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                                SuggestionKind.PERSONALIZED_TRACK -> Triple(
                                    Icons.Rounded.Favorite,
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                )
                                SuggestionKind.PERSONALIZED_ARTIST -> Triple(
                                    Icons.Rounded.AutoAwesome,
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                )
                                SuggestionKind.CATALOG -> Triple(
                                    Icons.Rounded.Search,
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        onSearch(suggestion.text)
                                    }
                                    .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(badgeBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = iconTint,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = suggestion.text,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontWeight = if (isPersonalized) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (suggestion.subtitle.isNotBlank()) {
                                        Text(
                                            text = suggestion.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isPersonalized) {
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
                }

                SearchViewMode.IDLE -> {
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
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                border = BorderStroke(
                                                    0.8.dp,
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)
                                                ),
                                                modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                                ) {
                                                    Text(
                                                        text = artistName,
                                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                        maxLines = 1
                                                    )
                                                }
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
                                            border = BorderStroke(
                                                0.7.dp,
                                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)
                                            ),
                                            modifier = Modifier.width(214.dp)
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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isVideoMode) {
                                            Icon(
                                                imageVector = Icons.Rounded.SmartDisplay,
                                                contentDescription = null,
                                                tint = Color(0xFFFF2E63),
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        Text(
                                            text = if (isVideoMode) "Explore YouTube videos" else "Explore genres & moods",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                val activeTiles = if (isVideoMode) videoMoodTiles else regionMoodTiles
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    activeTiles.chunked(2).forEach { rowTiles ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            rowTiles.forEach { (title, searchQuery, accent) ->
                                                val tileShape = RoundedCornerShape(16.dp)
                                                val interactionSource = remember { MutableInteractionSource() }
                                                val isPressed by interactionSource.collectIsPressedAsState()
                                                val tileScale by animateFloatAsState(
                                                    targetValue = if (isPressed) 0.96f else 1f,
                                                    animationSpec = spring(
                                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                                        stiffness = Spring.StiffnessMedium
                                                    ),
                                                    label = "mood_tile_scale"
                                                )
                                                Surface(
                                                    onClick = {
                                                        focusManager.clearFocus()
                                                        keyboard?.hide()
                                                        onSearch(searchQuery)
                                                    },
                                                    interactionSource = interactionSource,
                                                    shape = tileShape,
                                                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                                    border = BorderStroke(
                                                        width = 0.8.dp,
                                                        brush = Brush.horizontalGradient(
                                                            colors = listOf(
                                                                accent.copy(alpha = 0.45f),
                                                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                                            )
                                                        )
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(62.dp)
                                                        .graphicsLayer {
                                                            scaleX = tileScale
                                                            scaleY = tileScale
                                                        }
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .drawBehind {
                                                                drawRect(
                                                                    brush = Brush.radialGradient(
                                                                        colors = listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                                                                        center = Offset(size.width * 0.14f, size.height * 0.5f),
                                                                        radius = size.width * 0.72f
                                                                    )
                                                                )
                                                            }
                                                            .padding(horizontal = 14.dp),
                                                        contentAlignment = Alignment.CenterStart
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .width(4.dp)
                                                                    .height(26.dp)
                                                                    .clip(CircleShape)
                                                                    .background(accent)
                                                            )
                                                            Spacer(Modifier.width(10.dp))
                                                            Text(
                                                                text = title,
                                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                                color = MaterialTheme.colorScheme.onSurface,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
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
                                        .animateItem()
                                        .padding(horizontal = 12.dp, vertical = 2.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable {
                                            keyboard?.hide()
                                            onSearch(item)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.History,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(17.dp)
                                        )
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
                }

                SearchViewMode.LOADING -> {
                    SearchSkeletonLoading(
                        isVideoMode = isVideoMode,
                        bottomContentPadding = bottomContentPadding
                    )
                }

                SearchViewMode.ERROR -> {
                    ErrorBannerCard(
                        message = (if (isVideoMode) state.videoErrorMessage else state.errorMessage).orEmpty(),
                        onRetry = { onSearch(state.query) }
                    )
                }

                SearchViewMode.RESULTS -> {
                    val tracks = state.tracks
                    AnimatedContent(
                        targetState = state.activeFilter,
                        transitionSpec = {
                            (fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                                slideInVertically(
                                    initialOffsetY = { it / 32 },
                                    animationSpec = tween(210, easing = FastOutSlowInEasing)
                                )).togetherWith(fadeOut(tween(120)))
                        },
                        label = "search_filter_content"
                    ) { activeFilter ->
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = bottomContentPadding,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            when (activeFilter) {
                                SearchFilter.ALL -> {
                                    if (tracks.isEmpty() && state.artists.isEmpty() && state.playlists.isEmpty()) {
                                        item {
                                            SonoraEmptyState(
                                                title = "No results found",
                                                subtitle = "Try another song title, artist name, movie, or mood."
                                            )
                                        }
                                    } else {
                                        tracks.firstOrNull()?.let { topTrack ->
                                            item(key = "top_result_card") {
                                                TopResultCard(
                                                    track = topTrack,
                                                    isPersonalized = state.personalizedTrackIds.contains(topTrack.id),
                                                    isDownloaded = downloadedTrackIds.contains(topTrack.id),
                                                    onPlay = { onPlayTrackList(tracks, 0, "Search · ${state.query}", false) },
                                                    onMoreClick = { onTrackMoreClick(topTrack) },
                                                    modifier = Modifier.animateItem()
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
                                                    modifier = Modifier
                                                        .animateItem()
                                                        .padding(horizontal = 6.dp)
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
                                                modifier = Modifier
                                                    .animateItem()
                                                    .padding(horizontal = 6.dp)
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

                                SearchFilter.VIDEOS -> {
                                    if (state.isLoadingVideos) {
                                        item(key = "yt_videos_loading") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 48.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                    CircularProgressIndicator(
                                                        color = Color(0xFFFF2E63),
                                                        strokeWidth = 2.6.dp,
                                                        modifier = Modifier.size(32.dp)
                                                    )
                                                    Spacer(Modifier.height(10.dp))
                                                    Text(
                                                        text = "Searching YouTube videos...",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    } else if (state.videos.isEmpty()) {
                                        item(key = "yt_videos_empty") {
                                            SonoraEmptyState(
                                                title = "No YouTube videos found",
                                                subtitle = "Try another video title, creator, or keyword."
                                            )
                                        }
                                    } else {
                                        item(key = "yt_videos_header") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.SmartDisplay,
                                                    contentDescription = null,
                                                    tint = Color(0xFFFF2E63),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(Modifier.width(7.dp))
                                                Text(
                                                    text = "YouTube Videos",
                                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.onBackground
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Surface(
                                                    color = Color(0xFFFF2E63).copy(alpha = 0.14f),
                                                    shape = CircleShape
                                                ) {
                                                    Text(
                                                        text = "${state.videos.size}",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = Color(0xFFFF4D6D),
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        itemsIndexed(state.videos, key = { _, v -> "yt_vid_${v.videoId}" }) { index, video ->
                                            YouTubeVideoListRow(
                                                video = video,
                                                isCurrentVideo = video.videoId == currentTrackId,
                                                isLiked = likedTrackIds.contains(video.videoId),
                                                isDownloaded = downloadedTrackIds.contains(video.videoId),
                                                onClick = {
                                                    focusManager.clearFocus()
                                                    keyboard?.hide()
                                                    onPlayVideoList(
                                                        state.videos,
                                                        index,
                                                        "Videos · ${state.query}",
                                                        true
                                                    )
                                                },
                                                onPlayAudioOnly = {
                                                    focusManager.clearFocus()
                                                    keyboard?.hide()
                                                    onPlayVideoAudioOnly(video)
                                                },
                                                onMoreClick = {
                                                    onTrackMoreClick(video.toAudioTrack())
                                                },
                                                modifier = Modifier
                                                    .animateItem()
                                                    .padding(horizontal = 6.dp)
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
                                                border = BorderStroke(
                                                    0.7.dp,
                                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .animateItem()
                                                    .padding(horizontal = 14.dp, vertical = 3.dp)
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
                                                        modifier = Modifier.size(52.dp),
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
                                                        OutlinedButton(
                                                            onClick = { onToggleSubscribe(artist) },
                                                            shape = RoundedCornerShape(50),
                                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                                        ) {
                                                            Text("Following", style = MaterialTheme.typography.labelMedium)
                                                        }
                                                    } else {
                                                        FilledTonalButton(
                                                            onClick = { onToggleSubscribe(artist) },
                                                            shape = RoundedCornerShape(50),
                                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                                                        ) {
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
                                                border = BorderStroke(
                                                    0.7.dp,
                                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f)
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .animateItem()
                                                    .padding(horizontal = 14.dp, vertical = 3.dp)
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
                                                            shape = RoundedCornerShape(50)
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
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .testTag("load_more_songs_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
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
private fun SearchSkeletonLoading(
    isVideoMode: Boolean = false,
    bottomContentPadding: PaddingValues
) {
    val pulse = rememberInfiniteTransition(label = "search_skeleton")
    val alpha by pulse.animateFloat(
        initialValue = 0.24f,
        targetValue = 0.56f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeleton_alpha"
    )
    val shimmerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = alpha)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = bottomContentPadding
    ) {
        if (isVideoMode) {
            items(4, key = { "sk_vid_$it" }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(54.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(shimmerColor)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.78f)
                                .height(14.dp)
                                .clip(CircleShape)
                                .background(shimmerColor)
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.50f)
                                .height(11.dp)
                                .clip(CircleShape)
                                .background(shimmerColor)
                        )
                    }
                }
            }
        } else {
            item(key = "sk_top") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .height(102.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(shimmerColor)
                )
            }
            items(7, key = { "sk_row_$it" }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(shimmerColor)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .height(14.dp)
                                .clip(CircleShape)
                                .background(shimmerColor)
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.42f)
                                .height(11.dp)
                                .clip(CircleShape)
                                .background(shimmerColor)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Clean song-style row for YouTube videos in Search, matching TrackListRow and other sections.
 * Tapping launches the unified player directly in Video mode where users can toggle Song | Video seamlessly.
 */
@Composable
private fun YouTubeVideoListRow(
    video: YouTubeVideoItem,
    isCurrentVideo: Boolean,
    isLiked: Boolean = false,
    isDownloaded: Boolean = false,
    onClick: () -> Unit,
    onPlayAudioOnly: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rowBg by animateColorAsState(
        targetValue = if (isCurrentVideo) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(220),
        label = "video_row_bg"
    )
    val thumbShape = RoundedCornerShape(11.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
            .testTag("yt_video_row_${video.videoId}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Compact 16:9 video thumbnail with duration pill
        Box(
            modifier = Modifier
                .width(96.dp)
                .height(54.dp)
                .clip(thumbShape)
                .background(Color(0xFF0A0D16))
        ) {
            ArtworkImage(
                url = video.thumbnailUrl,
                contentDescription = video.title,
                modifier = Modifier.fillMaxSize(),
                shape = thumbShape
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.60f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.58f)
                            )
                        )
                    )
            )
            if (isCurrentVideo) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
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
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                    )
                }
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (isCurrentVideo) FontWeight.Bold else FontWeight.SemiBold,
                    lineHeight = 19.sp
                ),
                color = if (isCurrentVideo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = null,
                    tint = if (isCurrentVideo) MaterialTheme.colorScheme.primary else Color(0xFFFF4D6D),
                    modifier = Modifier.size(12.dp)
                )
                Spacer(Modifier.width(4.dp))
                val metaLine = buildString {
                    append(video.channelName.ifBlank { "YouTube" })
                    if (video.viewCountText.isNotBlank()) append(" · ${video.viewCountText}")
                    if (video.publishedText.isNotBlank()) append(" · ${video.publishedText}")
                }
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isDownloaded) {
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Rounded.DownloadDone,
                        contentDescription = "Downloaded offline",
                        tint = Color(0xFF2ED573),
                        modifier = Modifier.size(13.dp)
                    )
                }
                if (isLiked) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = "Liked",
                        tint = Color(0xFFFF4D6D),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }

        IconButton(
            onClick = onPlayAudioOnly,
            modifier = Modifier
                .size(48.dp)
                .testTag("yt_video_audio_${video.videoId}")
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = stringResource(R.string.cd_play_video_as_song),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        IconButton(
            onClick = onMoreClick,
            modifier = Modifier
                .size(48.dp)
                .testTag("yt_video_more_${video.videoId}")
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.cd_more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun TopResultCard(
    track: Track,
    isPersonalized: Boolean,
    isDownloaded: Boolean = false,
    onPlay: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "top_result_scale"
    )
    val shape = RoundedCornerShape(22.dp)
    val primaryColor = MaterialTheme.colorScheme.primary
    val artShape = RoundedCornerShape(15.dp)

    Surface(
        onClick = onPlay,
        interactionSource = interactionSource,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            width = if (isPersonalized) 1.0.dp else 0.75.dp,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    primaryColor.copy(alpha = if (isPersonalized) 0.58f else 0.34f),
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            )
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.36f),
                spotColor = Color.Black.copy(alpha = 0.48f)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(primaryColor.copy(alpha = 0.18f), Color.Transparent),
                            center = Offset(size.width * 0.16f, size.height * 0.5f),
                            radius = size.width * 0.65f
                        )
                    )
                }
                .padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtworkImage(
                url = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier
                    .size(76.dp)
                    .shadow(8.dp, artShape),
                shape = artShape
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
                        text = if (isPersonalized) "FOR YOU · TOP RESULT" else "TOP RESULT",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (isDownloaded) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.DownloadDone,
                            contentDescription = "Downloaded offline",
                            tint = Color(0xFF2ED573),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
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
            Spacer(Modifier.width(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .shadow(8.dp, CircleShape, ambientColor = primaryColor, spotColor = primaryColor)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = true),
                        onClick = onPlay
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play top result",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(26.dp)
                )
            }
            IconButton(
                onClick = onMoreClick,
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
