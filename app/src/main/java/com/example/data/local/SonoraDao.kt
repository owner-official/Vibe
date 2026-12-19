package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class LocalPlaylistWithCount(
    val id: Long,
    val name: String,
    val description: String,
    val coverUrl: String?,
    val createdAt: Long,
    val trackCount: Int
)

@Dao
interface SonoraDao {
    // Liked Tracks
    @Query("SELECT * FROM liked_tracks ORDER BY likedAt DESC")
    fun observeLikedTracks(): Flow<List<LikedTrackEntity>>

    @Query("SELECT trackId FROM liked_tracks")
    fun observeLikedTrackIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLikedTrack(track: LikedTrackEntity)

    @Query("DELETE FROM liked_tracks WHERE trackId = :trackId")
    suspend fun deleteLikedTrack(trackId: String)

    // Listen History
    @Query("SELECT * FROM listen_history ORDER BY playedAt DESC LIMIT 100")
    fun observeListenHistory(): Flow<List<ListenHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: ListenHistoryEntity)

    @Query(
        """
        DELETE FROM listen_history
        WHERE trackId NOT IN (
            SELECT trackId FROM listen_history ORDER BY playedAt DESC LIMIT :keepCount
        )
        """
    )
    suspend fun pruneListenHistory(keepCount: Int = 100)

    @Transaction
    suspend fun insertHistoryAndPrune(entry: ListenHistoryEntity, keepCount: Int = 100) {
        insertHistory(entry)
        pruneListenHistory(keepCount)
    }

    @Query("DELETE FROM listen_history WHERE trackId = :trackId")
    suspend fun deleteHistoryTrack(trackId: String)

    @Query("DELETE FROM listen_history")
    suspend fun clearListenHistory()

    // Local Playlists
    @Query(
        """
        SELECT p.id, p.name, p.description, p.coverUrl, p.createdAt,
               COUNT(pt.trackId) AS trackCount
        FROM local_playlists p
        LEFT JOIN playlist_tracks pt ON pt.playlistId = p.id
        GROUP BY p.id
        ORDER BY p.createdAt DESC
        """
    )
    fun observeLocalPlaylists(): Flow<List<LocalPlaylistWithCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLocalPlaylist(playlist: LocalPlaylistEntity): Long

    @Query("UPDATE local_playlists SET name = :name WHERE id = :playlistId")
    suspend fun renameLocalPlaylist(playlistId: Long, name: String)

    @Query("UPDATE local_playlists SET coverUrl = :coverUrl WHERE id = :playlistId AND coverUrl IS NULL")
    suspend fun setPlaylistCoverIfMissing(playlistId: Long, coverUrl: String?)

    @Query("DELETE FROM local_playlists WHERE id = :playlistId")
    suspend fun deleteLocalPlaylist(playlistId: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun deleteAllTracksFromPlaylist(playlistId: Long)

    @Transaction
    suspend fun deletePlaylistAndTracks(playlistId: Long) {
        deleteAllTracksFromPlaylist(playlistId)
        deleteLocalPlaylist(playlistId)
    }

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY addedAt ASC")
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<PlaylistTrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTrack(track: PlaylistTrackEntity)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String)

    // Subscribed Artists & Groups
    @Query("SELECT * FROM subscribed_artists ORDER BY subscribedAt DESC")
    fun observeSubscribedArtists(): Flow<List<SubscribedArtistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubscribedArtist(artist: SubscribedArtistEntity)

    @Query("UPDATE subscribed_artists SET groupName = :groupName WHERE artistId = :artistId")
    suspend fun updateArtistGroup(artistId: String, groupName: String)

    @Query("DELETE FROM subscribed_artists WHERE artistId = :artistId")
    suspend fun deleteSubscribedArtist(artistId: String)

    @Query("SELECT * FROM subscription_groups ORDER BY createdAt ASC")
    fun observeSubscriptionGroups(): Flow<List<SubscriptionGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSubscriptionGroup(group: SubscriptionGroupEntity)

    @Query("DELETE FROM subscription_groups WHERE name = :name")
    suspend fun deleteSubscriptionGroup(name: String)

    @Query("UPDATE subscribed_artists SET groupName = '' WHERE groupName = :groupName")
    suspend fun clearGroupFromArtists(groupName: String)

    @Transaction
    suspend fun deleteSubscriptionGroupAndClearArtists(name: String) {
        clearGroupFromArtists(name)
        deleteSubscriptionGroup(name)
    }

    // Bookmarked Remote Playlists
    @Query("SELECT * FROM bookmarked_playlists ORDER BY savedAt DESC")
    fun observeBookmarkedPlaylists(): Flow<List<BookmarkedPlaylistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmarkedPlaylist(playlist: BookmarkedPlaylistEntity)

    @Query("DELETE FROM bookmarked_playlists WHERE playlistId = :playlistId")
    suspend fun deleteBookmarkedPlaylist(playlistId: String)

    // Local Audio Files
    @Query("SELECT * FROM local_audio_tracks ORDER BY addedAt DESC")
    fun observeLocalAudioTracks(): Flow<List<LocalAudioTrackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLocalAudioTracks(tracks: List<LocalAudioTrackEntity>)

    @Query("DELETE FROM local_audio_tracks WHERE uriString = :uriString")
    suspend fun deleteLocalAudioTrack(uriString: String)

    // Search History
    @Query("SELECT * FROM search_history ORDER BY searchedAt DESC LIMIT 20")
    fun observeSearchHistory(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSearchQuery(entry: SearchHistoryEntity)

    @Query(
        """
        DELETE FROM search_history
        WHERE `query` NOT IN (
            SELECT `query` FROM search_history ORDER BY searchedAt DESC LIMIT :keepCount
        )
        """
    )
    suspend fun pruneSearchHistory(keepCount: Int = 20)

    @Transaction
    suspend fun insertSearchQueryAndPrune(entry: SearchHistoryEntity, keepCount: Int = 20) {
        insertSearchQuery(entry)
        pruneSearchHistory(keepCount)
    }

    @Query("DELETE FROM search_history WHERE `query` = :query")
    suspend fun deleteSearchQuery(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    // Offline Downloaded Tracks
    @Query("SELECT * FROM downloaded_tracks ORDER BY downloadedAt DESC")
    fun observeDownloadedTracks(): Flow<List<DownloadedTrackEntity>>

    @Query("SELECT trackId FROM downloaded_tracks")
    fun observeDownloadedTrackIds(): Flow<List<String>>

    @Query("SELECT COALESCE(SUM(fileSizeBytes), 0) FROM downloaded_tracks")
    fun observeDownloadedTotalBytes(): Flow<Long>

    @Query("SELECT * FROM downloaded_tracks WHERE trackId = :trackId LIMIT 1")
    suspend fun getDownloadedTrackById(trackId: String): DownloadedTrackEntity?

    @Query("SELECT * FROM downloaded_tracks")
    suspend fun getAllDownloadedTracks(): List<DownloadedTrackEntity>

    @Query("UPDATE downloaded_tracks SET localArtworkPath = :path WHERE trackId = :trackId")
    suspend fun updateDownloadedArtworkPath(trackId: String, path: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDownloadedTrack(track: DownloadedTrackEntity)

    @Query("DELETE FROM downloaded_tracks WHERE trackId = :trackId")
    suspend fun deleteDownloadedTrack(trackId: String)

    @Query("DELETE FROM downloaded_tracks")
    suspend fun deleteAllDownloadedTracks()
}
