package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.BookmarkBorder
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
                    .height(210.dp)
            ) {
                ArtworkImage(
                    url = artist?.coverUrl ?: artist?.avatarUrl,
                    contentDescription = artist?.name,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                    fallbackDrawable = R.drawable.img_hero_music_banner
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.45f),
                                    Color.Black.copy(alpha = 0.25f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                )
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(8.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .testTag("artist_back_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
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
                        modifier = Modifier.size(76.dp),
                        shape = CircleShape
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = artist?.name ?: "Loading…",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (artist?.isVerified == true) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Filled.Verified,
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
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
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
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("artist_subscribe_button")
                            ) {
                                Text(stringResource(R.string.action_subscribed))
                            }
                            if (availableGroups.isNotEmpty()) {
                                FilledTonalButton(
                                    onClick = { showGroupDialog = true },
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(currentGroup.ifBlank { "Group" })
                                }
                            }
                        } else {
                            Button(
                                onClick = { onToggleSubscribe(artist) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("artist_subscribe_button")
                            ) {
                                Text(stringResource(R.string.action_subscribe))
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
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_play_all))
                            }
                            FilledTonalButton(
                                onClick = { onPlayTrackList(state.tracks, 0, "${artist.name} · Shuffle", true) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_shuffle))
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
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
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
                                imageVector = if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = "Bookmark playlist",
                                tint = if (isBookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    if (state.isSpecialLibraryType == "HISTORY" && resolvedTracks.isNotEmpty() && onClearHistory != null) {
                        TextButton(onClick = onClearHistory) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_clear))
                        }
                    }
                    if (state.isSpecialLibraryType == "LOCAL_AUDIO" && onImportLocalAudio != null) {
                        FilledTonalButton(
                            onClick = onImportLocalAudio,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                    }
                }
            }
        }

        // Playlist Cover & Meta
        item(key = "pl_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ArtworkImage(
                    url = state.artworkUrl ?: resolvedTracks.firstOrNull()?.artworkUrl,
                    contentDescription = state.title,
                    modifier = Modifier.size(110.dp),
                    shape = RoundedCornerShape(20.dp)
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${resolvedTracks.size} tracks · ${state.subtitle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2
                    )
                }
            }
        }

        // Play & Shuffle Row
        if (resolvedTracks.isNotEmpty()) {
            item(key = "pl_actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onPlayTrackList(resolvedTracks, 0, state.title, false) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("playlist_play_all")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_play_all))
                    }
                    FilledTonalButton(
                        onClick = { onPlayTrackList(resolvedTracks, 0, "${state.title} · Shuffle", true) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("playlist_shuffle_all")
                    ) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_shuffle))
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
                        else -> "Add tracks to this playlist from any song's menu."
                    },
                    actionLabel = if (state.isSpecialLibraryType == "LOCAL_AUDIO") "Import audio" else null,
                    onActionClick = onImportLocalAudio
                )
            }
        } else {
            itemsIndexed(resolvedTracks, key = { idx, t -> "pl_trk_${idx}_${t.id}" }) { index, track ->
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    rank = index + 1,
                    onClick = { onPlayTrackList(resolvedTracks, index, state.title, false) },
                    onMoreClick = { onTrackMoreClick(track) },
                    onRemoveClick = onRemoveTrack?.let { removeFn -> { removeFn(track) } },
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }
        }
    }
}
