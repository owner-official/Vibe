package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.SubscribedArtistEntity
import com.example.data.local.toArtist
import com.example.model.Artist
import com.example.model.Track
import com.example.model.formatCompactCount
import com.example.ui.components.ArtistAvatarItem
import com.example.ui.components.ArtworkImage
import com.example.ui.components.SectionHeader
import com.example.ui.components.SonoraEmptyState
import com.example.ui.components.TextInputDialog
import com.example.ui.components.TrackListRow
import com.example.ui.theme.ObsidianHairlineBorder
import com.example.ui.theme.ObsidianSpecularBorder
import com.example.ui.theme.ObsidianSurfaceContainerLow
import com.example.viewmodel.SubscriptionsFeedUiState

@Composable
fun SubscriptionsScreen(
    subscribedArtists: List<SubscribedArtistEntity>,
    subscribedArtistIds: Set<String>,
    groups: List<String>,
    feedState: SubscriptionsFeedUiState,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onSelectGroup: (String) -> Unit,
    onCreateGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onRefreshFeed: () -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onToggleSubscribe: (Artist) -> Unit,
    onPlayTrackList: (List<Track>, Int, String, Boolean) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    var showCreateGroupDialog by remember { mutableStateOf(false) }

    val filteredArtists = remember(subscribedArtists, feedState.selectedGroup) {
        if (feedState.selectedGroup == "All") subscribedArtists
        else subscribedArtists.filter { it.groupName == feedState.selectedGroup }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("subscriptions_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Subscription Groups Chip Row
        item(key = "sub_groups_bar") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "group_all") {
                    val selected = feedState.selectedGroup == "All"
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectGroup("All") },
                        label = {
                            Text(
                                "All (${subscribedArtists.size})",
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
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
                            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                        ),
                        shape = CircleShape
                    )
                }
                items(groups, key = { "grp_$it" }) { groupName ->
                    val selected = feedState.selectedGroup == groupName
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectGroup(groupName) },
                        label = {
                            Text(
                                groupName,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Delete group $groupName",
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(16.dp)
                                    .clickable { onDeleteGroup(groupName) }
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = ObsidianSurfaceContainerLow,
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = ObsidianHairlineBorder
                        ),
                        shape = CircleShape
                    )
                }
                item(key = "add_group_btn") {
                    AssistChip(
                        onClick = { showCreateGroupDialog = true },
                        label = { Text("New group") },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        shape = CircleShape,
                        modifier = Modifier.testTag("create_group_chip")
                    )
                }
            }
        }

        // Subscribed Artists Strip Card
        if (filteredArtists.isNotEmpty()) {
            item(key = "subscribed_artists_row") {
                val stripShape = RoundedCornerShape(20.dp)
                Surface(
                    shape = stripShape,
                    color = ObsidianSurfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .border(0.8.dp, ObsidianHairlineBorder, stripShape)
                ) {
                    Column(modifier = Modifier.padding(vertical = 10.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Following · ${filteredArtists.size}",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            IconButton(onClick = onRefreshFeed, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = "Refresh feed",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredArtists, key = { "sub_${it.artistId}" }) { sub ->
                                ArtistAvatarItem(
                                    artist = sub.toArtist(),
                                    onClick = { onOpenArtist(sub.toArtist()) }
                                )
                            }
                        }
                    }
                }
            }

            item(key = "latest_header") {
                Spacer(Modifier.height(10.dp))
                SectionHeader(title = "Latest from subscriptions")
            }

            if (feedState.isLoadingFeed) {
                item(key = "feed_loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
            } else if (feedState.latestTracks.isNotEmpty()) {
                itemsIndexed(feedState.latestTracks, key = { _, t -> "sub_trk_${t.id}" }) { idx, track ->
                    TrackListRow(
                        track = track,
                        isCurrentTrack = track.id == currentTrackId,
                        isLiked = likedTrackIds.contains(track.id),
                        onClick = {
                            onPlayTrackList(feedState.latestTracks, idx, "Subscriptions", false)
                        },
                        onMoreClick = { onTrackMoreClick(track) },
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }
        } else {
            item(key = "empty_subs") {
                SonoraEmptyState(
                    title = if (feedState.selectedGroup == "All") "No artist subscriptions yet" else "No artists in \"${feedState.selectedGroup}\"",
                    subtitle = "Follow artists below or from any track to build your ad-free release feed and organize them into groups."
                )
            }
        }

        // Discover Artists to Subscribe
        if (feedState.discoverArtists.isNotEmpty()) {
            item(key = "discover_header") {
                Spacer(Modifier.height(12.dp))
                SectionHeader(title = "Discover artists")
            }
            items(feedState.discoverArtists, key = { "disc_${it.id}" }) { artist ->
                val isSubscribed = subscribedArtistIds.contains(artist.id)
                val cardShape = RoundedCornerShape(16.dp)
                Surface(
                    onClick = { onOpenArtist(artist) },
                    shape = cardShape,
                    color = ObsidianSurfaceContainerLow,
                    border = BorderStroke(0.8.dp, ObsidianHairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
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
                                .border(0.8.dp, ObsidianSpecularBorder, CircleShape),
                            shape = CircleShape
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = artist.name,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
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
                            Text(
                                text = "${formatCompactCount(artist.followerCount)} followers · ${artist.trackCount} tracks",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (isSubscribed) {
                            OutlinedButton(
                                onClick = { onToggleSubscribe(artist) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(stringResource(R.string.action_subscribed), style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { onToggleSubscribe(artist) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("subscribe_btn_${artist.id}")
                            ) {
                                Text(stringResource(R.string.action_subscribe), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateGroupDialog) {
        TextInputDialog(
            title = "New Subscription Group",
            placeholder = "e.g., Workout, Chill, Electronic",
            confirmLabel = stringResource(R.string.action_create),
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = onCreateGroup
        )
    }
}
