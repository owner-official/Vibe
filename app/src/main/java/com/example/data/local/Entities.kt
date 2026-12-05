package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource

@Entity(tableName = "liked_tracks")
data class LikedTrackEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val artistHandle: String,
    val artworkUrl: String?,
    val streamUrl: String,
    val durationSeconds: Int,
    val genre: String,
    val playCount: Long,
    val isLocal: Boolean,
    val source: String,
    val likedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "listen_history")
data class ListenHistoryEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val artistHandle: String,
    val artworkUrl: String?,
    val streamUrl: String,
    val durationSeconds: Int,
    val genre: String,
    val playCount: Long,
    val isLocal: Boolean,
    val source: String,
    val playedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "local_playlists")
data class LocalPlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "playlist_tracks", primaryKeys = ["playlistId", "trackId"])
data class PlaylistTrackEntity(
    val playlistId: Long,
    val trackId: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val artistHandle: String,
    val artworkUrl: String?,
    val streamUrl: String,
    val durationSeconds: Int,
    val genre: String,
    val playCount: Long,
    val isLocal: Boolean,
    val source: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "subscribed_artists")
data class SubscribedArtistEntity(
    @PrimaryKey val artistId: String,
    val name: String,
    val handle: String,
    val avatarUrl: String?,
    val coverUrl: String?,
    val bio: String,
    val followerCount: Long,
    val trackCount: Int,
    val isVerified: Boolean,
    val source: String,
    val groupName: String = "",
    val subscribedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "subscription_groups")
data class SubscriptionGroupEntity(
    @PrimaryKey val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "bookmarked_playlists")
data class BookmarkedPlaylistEntity(
    @PrimaryKey val playlistId: String,
    val name: String,
    val description: String,
    val creatorName: String,
    val creatorId: String,
    val artworkUrl: String?,
    val trackCount: Int,
    val isAlbum: Boolean,
    val source: String,
    val savedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "local_audio_tracks")
data class LocalAudioTrackEntity(
    @PrimaryKey val uriString: String,
    val title: String,
    val artistName: String,
    val durationSeconds: Int,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val searchedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "downloaded_tracks")
data class DownloadedTrackEntity(
    @PrimaryKey val trackId: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val artistHandle: String,
    val artworkUrl: String?,
    val localArtworkPath: String?,
    val localAudioPath: String,
    val fileSizeBytes: Long,
    val durationSeconds: Int,
    val genre: String,
    val playCount: Long,
    val source: String,
    val downloadedAt: Long = System.currentTimeMillis()
)

fun LikedTrackEntity.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.AUDIUS)
)

fun ListenHistoryEntity.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.AUDIUS)
)

fun PlaylistTrackEntity.toTrack(): Track = Track(
    id = trackId,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.AUDIUS)
)

fun LocalAudioTrackEntity.toTrack(): Track = Track(
    id = "local_${uriString.hashCode()}",
    title = title,
    artistId = "local_artist",
    artistName = artistName,
    artworkUrl = null,
    streamUrl = uriString,
    durationSeconds = durationSeconds,
    genre = "Local Audio",
    isLocal = true,
    source = TrackSource.LOCAL
)

fun DownloadedTrackEntity.toTrack(): Track {
    val art = localArtworkPath?.takeIf { java.io.File(it).exists() }?.let { "file://$it" } ?: artworkUrl
    return Track(
        id = trackId,
        title = title,
        artistId = artistId,
        artistName = artistName,
        artistHandle = artistHandle,
        artworkUrl = art,
        streamUrl = "file://$localAudioPath",
        durationSeconds = durationSeconds,
        genre = genre.ifBlank { "Offline" },
        playCount = playCount,
        isLocal = true,
        source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.LOCAL)
    )
}

fun SubscribedArtistEntity.toArtist(): Artist = Artist(
    id = artistId,
    name = name,
    handle = handle,
    avatarUrl = avatarUrl,
    coverUrl = coverUrl,
    bio = bio,
    followerCount = followerCount,
    trackCount = trackCount,
    isVerified = isVerified,
    source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.AUDIUS)
)

fun BookmarkedPlaylistEntity.toRemotePlaylist(): RemotePlaylist = RemotePlaylist(
    id = playlistId,
    name = name,
    description = description,
    creatorName = creatorName,
    creatorId = creatorId,
    artworkUrl = artworkUrl,
    trackCount = trackCount,
    isAlbum = isAlbum,
    source = runCatching { TrackSource.valueOf(source) }.getOrDefault(TrackSource.AUDIUS)
)

fun Track.toLikedEntity(): LikedTrackEntity = LikedTrackEntity(
    trackId = id,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = source.name
)

fun Track.toHistoryEntity(): ListenHistoryEntity = ListenHistoryEntity(
    trackId = id,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = source.name
)

fun Track.toPlaylistTrackEntity(playlistId: Long): PlaylistTrackEntity = PlaylistTrackEntity(
    playlistId = playlistId,
    trackId = id,
    title = title,
    artistId = artistId,
    artistName = artistName,
    artistHandle = artistHandle,
    artworkUrl = artworkUrl,
    streamUrl = streamUrl,
    durationSeconds = durationSeconds,
    genre = genre,
    playCount = playCount,
    isLocal = isLocal,
    source = source.name
)

fun Artist.toSubscribedEntity(groupName: String = ""): SubscribedArtistEntity = SubscribedArtistEntity(
    artistId = id,
    name = name,
    handle = handle,
    avatarUrl = avatarUrl,
    coverUrl = coverUrl,
    bio = bio,
    followerCount = followerCount,
    trackCount = trackCount,
    isVerified = isVerified,
    source = source.name,
    groupName = groupName
)

fun RemotePlaylist.toBookmarkedEntity(): BookmarkedPlaylistEntity = BookmarkedPlaylistEntity(
    playlistId = id,
    name = name,
    description = description,
    creatorName = creatorName,
    creatorId = creatorId,
    artworkUrl = artworkUrl,
    trackCount = trackCount,
    isAlbum = isAlbum,
    source = source.name
)
