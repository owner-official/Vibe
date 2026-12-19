package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AppCacheManager
import com.example.data.local.LocalPlaylistWithCount
import com.example.model.RemotePlaylist
import com.example.ui.components.ArtworkImage
import com.example.ui.components.RemotePlaylistCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonoraEmptyState
import com.example.ui.components.TextInputDialog

@Composable
fun LibraryScreen(
    likedCount: Int,
    historyCount: Int,
    localAudioCount: Int,
    downloadedCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    bookmarkedPlaylists: List<RemotePlaylist>,
    localPlaylists: List<LocalPlaylistWithCount>,
    onOpenLikedTracks: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenLocalAudio: () -> Unit,
    onImportLocalAudio: () -> Unit,
    onOpenBookmarkedPlaylist: (RemotePlaylist) -> Unit,
    onOpenLocalPlaylist: (LocalPlaylistWithCount) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var playlistToRename by remember { mutableStateOf<LocalPlaylistWithCount?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_screen"),
        contentPadding = bottomContentPadding
    ) {
        // 2x2 Quick Library Hub (LibreTube Library style)
        item(key = "library_grid") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LibraryHubCard(
                        title = stringResource(R.string.library_liked),
                        subtitle = "$likedCount songs",
                        icon = Icons.Filled.Favorite,
                        accentColor = MaterialTheme.colorScheme.primary,
                        onClick = onOpenLikedTracks,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_liked_card")
                    )
                    LibraryHubCard(
                        title = stringResource(R.string.library_history),
                        subtitle = "$historyCount played",
                        icon = Icons.Filled.History,
                        accentColor = MaterialTheme.colorScheme.secondary,
                        onClick = onOpenHistory,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_history_card")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LibraryHubCard(
                        title = "Offline Downloads",
                        subtitle = if (downloadedCount > 0) {
                            "$downloadedCount songs · ${AppCacheManager.formatBytes(downloadedTotalBytes)}"
                        } else {
                            "0 saved offline"
                        },
                        icon = Icons.Filled.DownloadDone,
                        accentColor = Color(0xFF2ED573),
                        onClick = onOpenDownloads,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_downloads_card")
                    )
                    LibraryHubCard(
                        title = stringResource(R.string.library_local),
                        subtitle = "$localAudioCount files",
                        icon = Icons.Filled.AudioFile,
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        onClick = onOpenLocalAudio,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_local_card")
                    )
                }
                LibraryHubCard(
                    title = "Import Device Audio",
                    subtitle = "Add MP3, FLAC, WAV, or M4A directly from storage",
                    icon = Icons.Filled.Add,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onClick = onImportLocalAudio,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_import_card")
                )
            }
        }

        // Bookmarked Remote Playlists
        if (bookmarkedPlaylists.isNotEmpty()) {
            item(key = "bookmarks_header", contentType = "section_header") {
                Spacer(Modifier.height(8.dp))
                SectionHeader(title = stringResource(R.string.library_bookmarks))
            }
            item(key = "bookmarks_row", contentType = "playlist_carousel") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(bookmarkedPlaylists, key = { "bm_${it.id}" }, contentType = { "remote_playlist_card" }) { pl ->
                        RemotePlaylistCard(
                            playlist = pl,
                            onClick = { onOpenBookmarkedPlaylist(pl) }
                        )
                    }
                }
            }
        }

        // User Local Playlists Header
        item(key = "local_playlists_header", contentType = "section_header") {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.library_playlists),
                    style = MaterialTheme.typography.titleLarge
                )
                Button(
                    onClick = { showCreateDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("new_playlist_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }
        }

        if (localPlaylists.isEmpty()) {
            item(key = "empty_playlists", contentType = "empty_state") {
                SonoraEmptyState(
                    title = "Create your first playlist",
                    subtitle = "Save any streaming track or local audio file into custom playlists stored privately on your device.",
                    actionLabel = stringResource(R.string.action_new_playlist),
                    onActionClick = { showCreateDialog = true }
                )
            }
        } else {
            items(localPlaylists, key = { "loc_pl_${it.id}" }, contentType = { "local_playlist_row" }) { pl ->
                val perf = com.example.util.LocalPerformanceProfile.current
                val plShape = RoundedCornerShape(18.dp)
                Surface(
                    onClick = { onOpenLocalPlaylist(pl) },
                    shape = plShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("local_playlist_${pl.id}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(13.dp),
                            modifier = Modifier
                                .size(54.dp)
                                .then(if (!perf.isLowRamDevice) Modifier.shadow(6.dp, RoundedCornerShape(13.dp)) else Modifier)
                        ) {
                            if (!pl.coverUrl.isNullOrBlank()) {
                                ArtworkImage(url = pl.coverUrl, contentDescription = pl.name, maxDecodePx = 192, modifier = Modifier.fillMaxSize())
                            } else {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.MusicNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pl.name,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${pl.trackCount} ${if (pl.trackCount == 1) "track" else "tracks"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { playlistToRename = pl },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Edit, contentDescription = "Rename playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            onClick = { onDeletePlaylist(pl.id) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete playlist", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        TextInputDialog(
            title = stringResource(R.string.action_new_playlist),
            placeholder = "Playlist name",
            confirmLabel = stringResource(R.string.action_create),
            onDismiss = { showCreateDialog = false },
            onConfirm = onCreatePlaylist
        )
    }

    playlistToRename?.let { target ->
        TextInputDialog(
            title = "Rename Playlist",
            placeholder = "New name",
            confirmLabel = stringResource(R.string.action_save),
            initialValue = target.name,
            onDismiss = { playlistToRename = null },
            onConfirm = { newName -> onRenamePlaylist(target.id, newName) }
        )
    }
}

@Composable
private fun LibraryHubCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val perf = com.example.util.LocalPerformanceProfile.current
    val shape = RoundedCornerShape(22.dp)
    Card(
        onClick = onClick,
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f)),
        border = BorderStroke(
            width = 0.85.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.50f),
                    Color.White.copy(alpha = 0.08f)
                )
            )
        ),
        modifier = modifier
            .then(
                if (!perf.isLowRamDevice) {
                    Modifier.shadow(
                        elevation = 8.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.34f),
                        spotColor = Color.Black.copy(alpha = 0.44f)
                    )
                } else Modifier
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = 0.22f), Color.Transparent),
                            center = Offset(size.width * 0.16f, size.height * 0.18f),
                            radius = size.width * 0.85f
                        )
                    )
                }
                .padding(15.dp)
        ) {
            Surface(
                color = accentColor.copy(alpha = 0.20f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .size(44.dp)
                    .border(0.75.dp, accentColor.copy(alpha = 0.40f), RoundedCornerShape(14.dp))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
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
