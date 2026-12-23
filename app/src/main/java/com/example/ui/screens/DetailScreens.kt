package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.formatCompactCount
import com.example.ui.components.ArtworkImage
import com.example.ui.components.ErrorBannerCard
import com.example.ui.components.SonoraEmptyState
import com.example.ui.components.TrackListRow
import com.example.ui.theme.ObsidianSpecularBorder
import com.example.ui.theme.ObsidianSurfaceContainerLow
import com.example.viewmodel.ArtistDetailUiState
import com.example.viewmodel.PlaylistDetailUiState

@Composable
fun ArtistDetailScreen(
    state: ArtistDetailUiState,
    isSubscribed: Boolean,
    currentGroup: String,
    availableGroups: List<String>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onBack: () -> Unit,
    onToggleSubscribe: (Artist) -> Unit,
    onAssignGroup: (String, String) -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    BackHandler(onBack = onBack)
    var showGroupDialog by remember { mutableStateOf(false) }

    val perf = com.example.util.LocalPerformanceProfile.current
    val artist = state.artist

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("artist_detail_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Cover + Avatar Header
        item(key = "artist_header") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(226.dp)
            ) {
                ArtworkImage(
                    url = artist?.coverUrl ?: artist?.avatarUrl,
                    contentDescription = artist?.name,
                    maxDecodePx = if (perf.isLowRamDevice) 480 else 720,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                    fallbackDrawable = R.drawable.img_hero_music_banner
                )
                val headerBg = MaterialTheme.colorScheme.background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val scrim = Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.45f),
                                    Color.Black.copy(alpha = 0.25f),
                                    headerBg
                                )
                            )
                            onDrawBehind { drawRect(scrim) }
                        }
                )
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(10.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.48f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                        .testTag("artist_back_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = Color.White
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArtworkImage(
                        url = artist?.avatarUrl,
                        contentDescription = artist?.name,
                        maxDecodePx = 280,
                        modifier = Modifier
                            .size(80.dp)
                            .border(1.dp, ObsidianSpecularBorder, CircleShape),
                        shape = CircleShape
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = artist?.name ?: "Loading…",
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (artist?.isVerified == true) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (artist != null) {
                            Text(
                                text = "${formatCompactCount(artist.followerCount)} followers · ${state.tracks.size.coerceAtLeast(artist.trackCount)} tracks",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Subscribe + Group + Play actions
        if (artist != null) {
            item(key = "artist_actions") {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (artist.bio.isNotBlank()) {
                        Text(
                            text = artist.bio,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isSubscribed) {
                            OutlinedButton(
                                onClick = { onToggleSubscribe(artist) },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("artist_subscribe_button")
                            ) {
                                Text(stringResource(R.string.action_subscribed), fontWeight = FontWeight.SemiBold)
                            }
                            if (availableGroups.isNotEmpty()) {
                                FilledTonalButton(
                                    onClick = { showGroupDialog = true },
                                    shape = CircleShape,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(currentGroup.ifBlank { "Group" })
                                }
                            }
                        } else {
                            Button(
                                onClick = { onToggleSubscribe(artist) },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("artist_subscribe_button")
                            ) {
                                Text(stringResource(R.string.action_subscribe), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    if (state.tracks.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onPlayTrackList(state.tracks, 0, artist.name, false) },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_play_all), fontWeight = FontWeight.SemiBold)
                            }
                            FilledTonalButton(
                                onClick = { onPlayTrackList(state.tracks, 0, "${artist.name} · Shuffle", true) },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_shuffle), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        if (state.isLoading) {
            item(key = "artist_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else if (state.errorMessage != null) {
            item(key = "artist_error") {
                ErrorBannerCard(message = state.errorMessage, onRetry = onBack)
            }
        } else if (state.tracks.isEmpty()) {
            item(key = "artist_empty") {
                SonoraEmptyState(
                    title = "No public tracks available",
                    subtitle = "This artist hasn't published streamable tracks yet."
                )
            }
        } else {
            itemsIndexed(state.tracks, key = { _, t -> "art_trk_${t.id}" }) { index, track ->
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    rank = index + 1,
                    onClick = { onPlayTrackList(state.tracks, index, artist?.name ?: "Artist", false) },
                    onMoreClick = { onTrackMoreClick(track) },
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }

    if (showGroupDialog && artist != null) {
        AlertDialog(
            onDismissRequest = { showGroupDialog = false },
            title = { Text("Assign to Group") },
            text = {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onAssignGroup(artist.id, "")
                                showGroupDialog = false
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = currentGroup.isBlank(), onClick = {
                            onAssignGroup(artist.id, "")
                            showGroupDialog = false
                        })
                        Spacer(Modifier.width(8.dp))
                        Text("None (All)")
                    }
                    availableGroups.forEach { grp ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAssignGroup(artist.id, grp)
                                    showGroupDialog = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = currentGroup == grp, onClick = {
                                onAssignGroup(artist.id, grp)
                                showGroupDialog = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(grp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGroupDialog = false }) { Text("Done") }
            }
        )
    }
}

@Composable
fun PlaylistDetailScreen(
    state: PlaylistDetailUiState,
    resolvedTracks: List<Track>,
    isBookmarked: Boolean,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    downloadedTrackIds: Set<String> = emptySet(),
    onBack: () -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    onToggleBookmark: (RemotePlaylist) -> Unit,
    onRemoveTrack: ((Track) -> Unit)? = null,
    onClearHistory: (() -> Unit)? = null,
    onImportLocalAudio: (() -> Unit)? = null,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    BackHandler(onBack = onBack)
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var filterQuery by remember(state.title, state.isSpecialLibraryType, state.localPlaylistId) { mutableStateOf("") }
    val displayedTracks = remember(resolvedTracks, filterQuery) {
        val q = filterQuery.trim().lowercase()
        if (q.isBlank()) {
            resolvedTracks
        } else {
            resolvedTracks.filter { t ->
                t.title.lowercase().contains(q) ||
                    t.artistName.lowercase().contains(q) ||
                    t.genre.lowercase().contains(q)
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("playlist_detail_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Top navigation bar
        item(key = "pl_topbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("playlist_back_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.remotePlaylist != null) {
                        IconButton(
                            onClick = { onToggleBookmark(state.remotePlaylist) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("playlist_bookmark_button")
                        ) {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = "Bookmark playlist",
                                tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    if (state.isSpecialLibraryType == "HISTORY" && resolvedTracks.isNotEmpty() && onClearHistory != null) {
                        TextButton(
                            onClick = { showClearHistoryConfirm = true },
                            modifier = Modifier.testTag("history_clear_all_button")
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Clear all")
                        }
                    }
                    if (state.isSpecialLibraryType == "LOCAL_AUDIO" && onImportLocalAudio != null) {
                        FilledTonalButton(
                            onClick = onImportLocalAudio,
                            shape = CircleShape,
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                    }
                }
            }
        }

        // Elevated Playlist Hero Card
        item(key = "pl_header") {
            val heroShape = RoundedCornerShape(22.dp)
            Surface(
                shape = heroShape,
                color = ObsidianSurfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .border(0.8.dp, ObsidianSpecularBorder, heroShape)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    val detailPerf = com.example.util.LocalPerformanceProfile.current
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArtworkImage(
                            url = state.artworkUrl ?: resolvedTracks.firstOrNull()?.artworkUrl,
                            contentDescription = state.title,
                            maxDecodePx = if (detailPerf.isLowRamDevice) 320 else 480,
                            modifier = Modifier
                                .size(112.dp)
                                .border(0.8.dp, ObsidianSpecularBorder, RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp)
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${resolvedTracks.size} tracks · ${state.subtitle}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        }

        // Instant in-playlist / collection filter bar
        if (resolvedTracks.size >= 4) {
            item(key = "pl_filter") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ObsidianSurfaceContainerLow,
                    border = BorderStroke(0.8.dp, ObsidianSpecularBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .height(44.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (filterQuery.isEmpty()) {
                                Text(
                                    text = "Filter ${resolvedTracks.size} tracks by title or artist…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = filterQuery,
                                onValueChange = { filterQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("playlist_filter_input")
                            )
                        }
                        if (filterQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { filterQuery = "" },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear filter",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Play & Shuffle Row
        if (displayedTracks.isNotEmpty()) {
            item(key = "pl_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onPlayTrackList(displayedTracks, 0, state.title, false) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("playlist_play_all")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_play_all), fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = { onPlayTrackList(displayedTracks, 0, "${state.title} · Shuffle", true) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("playlist_shuffle_all")
                    ) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_shuffle), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        if (state.isLoading) {
            item(key = "pl_loading") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else if (state.errorMessage != null) {
            item(key = "pl_error") {
                ErrorBannerCard(message = state.errorMessage, onRetry = onBack)
            }
        } else if (resolvedTracks.isEmpty()) {
            item(key = "pl_empty") {
                SonoraEmptyState(
                    title = "No tracks here yet",
                    subtitle = when (state.isSpecialLibraryType) {
                        "LOCAL_AUDIO" -> "Tap Import to select MP3, FLAC, WAV, or M4A audio files from your device."
                        "LIKED" -> "Tap the heart icon on any track to save it here."
                        "HISTORY" -> "Tracks you play will appear here automatically."
                        "DOWNLOADS" -> "Tap the download button in the player or track menu to save songs for offline listening."
                        else -> "Add tracks to this playlist from any song's menu."
                    },
                    actionLabel = if (state.isSpecialLibraryType == "LOCAL_AUDIO") "Import audio" else null,
                    onActionClick = onImportLocalAudio
                )
            }
        } else if (displayedTracks.isEmpty()) {
            item(key = "pl_filter_empty") {
                SonoraEmptyState(
                    title = "No matching tracks",
                    subtitle = "No songs match \"$filterQuery\" in ${state.title}.",
                    actionLabel = "Clear filter",
                    onActionClick = { filterQuery = "" }
                )
            }
        } else {
            itemsIndexed(displayedTracks, key = { idx, t -> "pl_trk_${idx}_${t.id}" }) { index, track ->
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    isDownloaded = downloadedTrackIds.contains(track.id),
                    rank = index + 1,
                    onClick = { onPlayTrackList(displayedTracks, index, state.title, false) },
                    onMoreClick = { onTrackMoreClick(track) },
                    onRemoveClick = onRemoveTrack?.let { removeFn -> { removeFn(track) } },
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }

    if (showClearHistoryConfirm && onClearHistory != null) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            title = { Text("Clear Listen History?", fontWeight = FontWeight.Bold) },
            text = { Text("All ${resolvedTracks.size} recently played songs will be removed from your history and personalized recommendations will reset.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryConfirm = false
                        onClearHistory()
                    },
                    modifier = Modifier.testTag("confirm_clear_history_button")
                ) {
                    Text("Clear all", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
