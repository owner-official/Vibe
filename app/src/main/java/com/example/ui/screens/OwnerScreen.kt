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
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.AppCacheManager
import com.example.data.local.SubscribedArtistEntity
import com.example.data.local.toArtist
import com.example.model.Artist
import com.example.model.Track
import com.example.model.UserPreferences
import com.example.ui.components.ArtistAvatarItem
import com.example.ui.components.SectionHeader
import com.example.ui.components.TrackListRow
import com.example.ui.theme.LocalCoverPalette

/**
 * Flagship "Owner" personal hub for Owner's Vibe:
 * - Customizable Owner identity card with cover-adaptive ambient depth
 * - Interactive 2x2 listening dashboard (Liked, History, Playlists, Local Audio)
 * - Sound Signature quick controls (Quality, EQ, Cover-Adaptive Theme)
 * - Followed artists carousel & Recent Vibes quick-play list
 */
@Composable
fun OwnerScreen(
    preferences: UserPreferences,
    likedTracks: List<Track>,
    listenHistory: List<Track>,
    localPlaylistCount: Int,
    localAudioCount: Int,
    downloadedCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    downloadedTrackIds: Set<String> = emptySet(),
    subscribedArtists: List<SubscribedArtistEntity>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onUpdateOwnerProfile: (String, String) -> Unit,
    onToggleCoverAdaptiveTheme: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLiked: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenLibrary: () -> Unit,
    onOpenLocalAudio: () -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 160.dp)
) {
    val coverPalette = LocalCoverPalette.current
    var showEditDialog by remember { mutableStateOf(false) }

    val vibeTracks = remember(likedTracks, listenHistory) {
        likedTracks.ifEmpty { listenHistory }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("owner_screen"),
        contentPadding = bottomContentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Flagship Owner Identity Hero Card
        item(key = "owner_hero_card") {
            val cardShape = RoundedCornerShape(26.dp)
            val heroBg = lerp(Color(0xFF141620), coverPalette.deepBackdrop, 0.58f)
            val accent = coverPalette.accent
            val initial = preferences.ownerName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "O"

            Surface(
                shape = cardShape,
                color = heroBg,
                contentColor = Color.White,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = cardShape,
                        ambientColor = Color.Black.copy(alpha = 0.48f),
                        spotColor = Color.Black.copy(alpha = 0.62f)
                    )
                    .clip(cardShape)
                    .border(
                        width = 0.75.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.20f),
                                Color.White.copy(alpha = 0.04f)
                            )
                        ),
                        shape = cardShape
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(accent.copy(alpha = 0.34f), Color.Transparent),
                                    center = Offset(size.width * 0.14f, size.height * 0.16f),
                                    radius = size.width * 0.85f
                                )
                            )
                            drawRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(coverPalette.secondary.copy(alpha = 0.20f), Color.Transparent),
                                    center = Offset(size.width * 0.90f, size.height * 0.85f),
                                    radius = size.width * 0.70f
                                )
                            )
                        }
                        .padding(20.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Crisp Initial Emblem Avatar with Royal Crown Crest Badge
                            Box(
                                modifier = Modifier.size(66.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(
                                                    Color(0xFF1C2032),
                                                    accent.copy(alpha = 0.48f)
                                                )
                                            )
                                        )
                                        .border(
                                            width = 1.2.dp,
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    Color(0xFFFFE594).copy(alpha = 0.85f),
                                                    Color.White.copy(alpha = 0.30f)
                                                )
                                            ),
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = initial,
                                        style = MaterialTheme.typography.headlineMedium.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = Color.White
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0E111B))
                                        .border(0.9.dp, Color(0xFFFFD35C), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_owner_crown),
                                        contentDescription = null,
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "OWNER'S VIBE",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 1.4.sp
                                    ),
                                    color = Color(0xFFFFE594).copy(alpha = 0.85f)
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = preferences.ownerName,
                                        style = MaterialTheme.typography.headlineSmall.copy(
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_owner_crown),
                                        contentDescription = "Owner Crown",
                                        tint = Color.Unspecified,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = preferences.ownerTagline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            IconButton(
                                onClick = { showEditDialog = true },
                                modifier = Modifier
                                    .size(44.dp)
                                    .testTag("owner_edit_profile_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit owner profile",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(18.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    if (vibeTracks.isNotEmpty()) {
                                        onPlayTrackList(vibeTracks, 0, "Owner's Vibe Mix", true)
                                    }
                                },
                                enabled = vibeTracks.isNotEmpty(),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = Color(0xFF0E1016),
                                    disabledContainerColor = Color.White.copy(alpha = 0.22f),
                                    disabledContentColor = Color.White.copy(alpha = 0.55f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("owner_play_vibe_button")
                            ) {
                                Icon(
                                    imageVector = if (vibeTracks.isNotEmpty()) Icons.Rounded.Shuffle else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (vibeTracks.isNotEmpty()) "Shuffle Vibe" else "No plays yet",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1
                                )
                            }

                            Surface(
                                onClick = onOpenSettings,
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.12f),
                                contentColor = Color.White,
                                modifier = Modifier.testTag("owner_settings_pill")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = "Settings",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Studio",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Personal Listening Dashboard (2x2 Glass Grid)
        item(key = "owner_stats_grid") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerStatCard(
                        icon = Icons.Rounded.Favorite,
                        label = "Liked Songs",
                        value = likedTracks.size.toString(),
                        accent = Color(0xFFFF5A7A),
                        onClick = onOpenLiked,
                        modifier = Modifier.weight(1f)
                    )
                    OwnerStatCard(
                        icon = Icons.Rounded.History,
                        label = "Recent Plays",
                        value = listenHistory.size.toString(),
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = onOpenHistory,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerStatCard(
                        icon = Icons.Rounded.LibraryMusic,
                        label = "Playlists",
                        value = localPlaylistCount.toString(),
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = onOpenLibrary,
                        modifier = Modifier.weight(1f)
                    )
                    OwnerStatCard(
                        icon = Icons.Rounded.AudioFile,
                        label = "Local Audio",
                        value = localAudioCount.toString(),
                        accent = MaterialTheme.colorScheme.tertiary,
                        onClick = onOpenLocalAudio,
                        modifier = Modifier.weight(1f)
                    )
                }
                OwnerStatCard(
                    icon = Icons.Rounded.DownloadDone,
                    label = if (downloadedCount > 0) {
                        "Offline Downloads · ${AppCacheManager.formatBytes(downloadedTotalBytes)}"
                    } else {
                        "Offline Downloads · Tap any song to save"
                    },
                    value = "$downloadedCount saved",
                    accent = Color(0xFF2ED573),
                    onClick = onOpenDownloads,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("owner_downloads_card")
                )
            }
        }

        // 3. Sound Signature Quick Controls
        item(key = "owner_sound_signature") {
            val shape = RoundedCornerShape(22.dp)
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), shape)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Sound Signature",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SignatureBadgePill(
                            icon = Icons.Rounded.HighQuality,
                            label = preferences.audioQuality.label,
                            onClick = onOpenSettings,
                            modifier = Modifier.weight(1f)
                        )
                        SignatureBadgePill(
                            icon = Icons.Rounded.GraphicEq,
                            label = "EQ · ${preferences.eqPreset.label}",
                            onClick = onOpenSettings,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cover-Adaptive Blur",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Adapt colors and glow to the active song cover",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.coverAdaptiveTheme,
                            onCheckedChange = onToggleCoverAdaptiveTheme
                        )
                    }
                }
            }
        }

        // 4. Followed Artists Strip (when present)
        if (subscribedArtists.isNotEmpty()) {
            item(key = "owner_artists_header") {
                SectionHeader(title = "Followed Artists")
            }
            item(key = "owner_artists_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(subscribedArtists, key = { "own_art_${it.artistId}" }) { sub ->
                        val artist = sub.toArtist()
                        ArtistAvatarItem(
                            artist = artist,
                            onClick = { onOpenArtist(artist) }
                        )
                    }
                }
            }
        }

        // 5. Recent Vibes Quick-Play
        if (listenHistory.isNotEmpty()) {
            item(key = "owner_recent_header") {
                SectionHeader(
                    title = "Recent Vibes",
                    actionLabel = "See all",
                    onActionClick = onOpenHistory
                )
            }
            itemsIndexed(
                items = listenHistory.take(6),
                key = { idx, t -> "own_hist_${idx}_${t.id}" },
                contentType = { _, _ -> "track_row" }
            ) { index, track ->
                TrackListRow(
                    track = track,
                    isCurrentTrack = track.id == currentTrackId,
                    isLiked = likedTrackIds.contains(track.id),
                    isDownloaded = downloadedTrackIds.contains(track.id),
                    onClick = { onPlayTrackList(listenHistory, index, "Recent Vibes", false) },
                    onMoreClick = { onTrackMoreClick(track) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }
    }

    if (showEditDialog) {
        var nameInput by remember(preferences.ownerName) { mutableStateOf(preferences.ownerName) }
        var taglineInput by remember(preferences.ownerTagline) { mutableStateOf(preferences.ownerTagline) }

        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("Edit Owner Profile", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(28) },
                        label = { Text("Owner Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = taglineInput,
                        onValueChange = { taglineInput = it.take(48) },
                        label = { Text("Vibe Tagline") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateOwnerProfile(nameInput, taglineInput)
                        showEditDialog = false
                    }
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun OwnerStatCard(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            0.7.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Surface(
                color = accent.copy(alpha = 0.15f),
                shape = RoundedCornerShape(11.dp),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SignatureBadgePill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
