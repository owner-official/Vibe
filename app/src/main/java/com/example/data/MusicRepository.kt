package com.example.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.local.LocalAudioTrackEntity
import com.example.data.local.LocalPlaylistEntity
import com.example.data.local.LocalPlaylistWithCount
import com.example.data.local.SearchHistoryEntity
import com.example.data.local.SonoraDao
import com.example.data.local.SubscribedArtistEntity
import com.example.data.local.SubscriptionGroupEntity
import com.example.data.local.toBookmarkedEntity
import com.example.data.local.toHistoryEntity
import com.example.data.local.toLikedEntity
import com.example.data.local.toPlaylistTrackEntity
import com.example.data.local.toRemotePlaylist
import com.example.data.local.toSubscribedEntity
import com.example.data.local.toTrack
import com.example.data.remote.AudiusApiService
import com.example.data.remote.AudiusDiscoveryHost
import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.LibreTubeAuxiliaryApi
import com.example.data.remote.LibreTubeLocalExtractor
import com.example.data.remote.PipedApiService
import com.example.data.remote.SaavnApiClient
import com.example.data.remote.toDomain
import com.example.data.remote.toPipedArtist
import com.example.data.remote.toPipedPlaylist
import com.example.data.remote.toPipedTrack
import com.example.model.Artist
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.PipedInstanceInfo
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.SponsorSegment
import com.example.model.StreamSourceMode
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private const val REPO_TAG = "MusicRepository"

class MusicRepository(
    private val context: Context,
    private val dao: SonoraDao,
    private val audiusApi: AudiusApiService,
    private val pipedApi: PipedApiService
) {
    // --- Reactive Local Library Flows ---
    val likedTracks: Flow<List<Track>> = dao.observeLikedTracks().map { list -> list.map { it.toTrack() } }
    val likedTrackIds: Flow<Set<String>> = dao.observeLikedTrackIds().map { it.toSet() }
    val listenHistory: Flow<List<Track>> = dao.observeListenHistory().map { list -> list.map { it.toTrack() } }
    val localPlaylists: Flow<List<LocalPlaylistWithCount>> = dao.observeLocalPlaylists()
    val subscribedArtists: Flow<List<SubscribedArtistEntity>> = dao.observeSubscribedArtists()
    val subscriptionGroups: Flow<List<SubscriptionGroupEntity>> = dao.observeSubscriptionGroups()
    val bookmarkedPlaylists: Flow<List<RemotePlaylist>> = dao.observeBookmarkedPlaylists().map { list -> list.map { it.toRemotePlaylist() } }
    val localAudioTracks: Flow<List<Track>> = dao.observeLocalAudioTracks().map { list -> list.map { it.toTrack() } }
    val searchHistory: Flow<List<String>> = dao.observeSearchHistory().map { list -> list.map { it.query } }

    fun observeLocalPlaylistTracks(playlistId: Long): Flow<List<Track>> =
        dao.observeTracksForPlaylist(playlistId).map { list -> list.map { it.toTrack() } }

    // --- Audius Live Discovery Helper ---
    private suspend fun audiusHost(): String = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)

    private suspend fun fetchAudiusTrending(genre: String?, time: String?): List<Track> {
        val host = audiusHost()
        val genreParam = genre?.takeIf { it != "All" && it.isNotBlank() }
        val response = audiusApi.getTrendingTracks(
            url = "$host/v1/tracks/trending",
            genre = genreParam,
            time = time,
            limit = 30
        )
        return response.data.orEmpty().mapNotNull { it.toDomain(host) }
    }

    // --- Public Piped Instances Registry (LibreTube official instances API) ---
    suspend fun fetchPublicPipedInstances(): Result<List<PipedInstanceInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            pipedApi.getPublicInstances()
                .mapNotNull { it.toDomain() }
                .sortedByDescending { it.uptime24h }
        }
    }

    // --- Unified Music Fetching (JioSaavn HD + Audius + LibreTube Local + Piped with Smart Fallback) ---
    suspend fun fetchTrendingTracks(
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        genre: String? = null,
        time: String? = "week"
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }
                        .onFailure { Log.w(REPO_TAG, "Saavn HD trending failed, trying Audius", it) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList()) }
                        .ifEmpty { BotBypassAudioResolver.fetchFallbackTrendingTracks(genre ?: "Trending") }
                }

                StreamSourceMode.LIBRETUBE_LOCAL -> {
                    val primary = runCatching {
                        LibreTubeLocalExtractor.fetchTrendingTracks(genre, time)
                    }.onFailure {
                        Log.w(REPO_TAG, "LibreTube Local trending failed, trying Saavn HD fallback", it)
                    }.getOrDefault(emptyList())

                    primary
                        .ifEmpty { runCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList()) }
                        .ifEmpty { runCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList()) }
                        .ifEmpty { BotBypassAudioResolver.fetchFallbackTrendingTracks(genre ?: "Trending") }
                }

                StreamSourceMode.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    val pipedResult = runCatching {
                        if (!genre.isNullOrBlank() && genre != "All") {
                            pipedApi.search("$base/search", query = "$genre music hits", filter = "music_songs")
                                .items.orEmpty().mapNotNull { it.toPipedTrack() }
                        } else {
                            pipedApi.getTrending("$base/trending").mapNotNull { it.toPipedTrack() }
                        }
                    }.onFailure {
                        Log.w(REPO_TAG, "Piped trending failed, falling back to Saavn HD", it)
                    }.getOrDefault(emptyList())

                    pipedResult
                        .ifEmpty {
                            runCatching { LibreTubeLocalExtractor.fetchTrendingTracks(genre, time) }
                                .getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            runCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            runCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            BotBypassAudioResolver.fetchFallbackTrendingTracks(genre ?: "Trending")
                        }
                }

                StreamSourceMode.AUDIUS -> {
                    runCatching { fetchAudiusTrending(genre, time) }
                        .recoverCatching {
                            AudiusDiscoveryHost.invalidate()
                            fetchAudiusTrending(genre, time)
                        }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }
                                .getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            BotBypassAudioResolver.fetchFallbackTrendingTracks(genre ?: "Trending")
                        }
                }
            }
        }
    }

    suspend fun fetchUndergroundTracks(sourceMode: StreamSourceMode): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.fetchUndergroundTracks() }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching {
                                val host = audiusHost()
                                audiusApi.getUndergroundTrending("$host/v1/tracks/trending/underground", limit = 20)
                                    .data.orEmpty().mapNotNull { it.toDomain(host) }
                            }.getOrDefault(emptyList())
                        }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks("indie chill", "Underground") }
                }
                StreamSourceMode.LIBRETUBE_LOCAL, StreamSourceMode.PIPED -> {
                    runCatching { LibreTubeLocalExtractor.fetchUndergroundTracks() }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { SaavnApiClient.fetchUndergroundTracks() }.getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            runCatching {
                                val host = audiusHost()
                                audiusApi.getUndergroundTrending("$host/v1/tracks/trending/underground", limit = 20)
                                    .data.orEmpty().mapNotNull { it.toDomain(host) }
                            }.getOrDefault(emptyList())
                        }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks("indie chill", "Underground") }
                }
                StreamSourceMode.AUDIUS -> {
                    runCatching {
                        val host = audiusHost()
                        audiusApi.getUndergroundTrending("$host/v1/tracks/trending/underground", limit = 20)
                            .data.orEmpty().mapNotNull { it.toDomain(host) }
                    }.getOrDefault(emptyList())
                        .ifEmpty { runCatching { SaavnApiClient.fetchUndergroundTracks() }.getOrDefault(emptyList()) }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks("indie chill", "Underground") }
                }
            }
        }
    }

    suspend fun fetchTrendingPlaylists(sourceMode: StreamSourceMode, time: String = "week"): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.fetchTrendingPlaylists() }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.getTrendingPlaylists("$host/v1/playlists/trending", time = time, limit = 15)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.LIBRETUBE_LOCAL, StreamSourceMode.PIPED -> {
                    runCatching { LibreTubeLocalExtractor.fetchTrendingPlaylists() }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { SaavnApiClient.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.getTrendingPlaylists("$host/v1/playlists/trending", time = time, limit = 15)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.AUDIUS -> {
                    val host = audiusHost()
                    audiusApi.getTrendingPlaylists("$host/v1/playlists/trending", time = time, limit = 15)
                        .data.orEmpty().mapNotNull { it.toDomain() }
                        .ifEmpty { runCatching { SaavnApiClient.fetchTrendingPlaylists() }.getOrDefault(emptyList()) }
                }
            }
        }
    }

    suspend fun searchTracks(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.searchTracks(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching {
                                val host = audiusHost()
                                audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 30)
                                    .data.orEmpty().mapNotNull { it.toDomain(host) }
                            }.getOrDefault(emptyList())
                        }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks(query) }
                }
                StreamSourceMode.LIBRETUBE_LOCAL -> {
                    runCatching { LibreTubeLocalExtractor.searchTracks(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            runCatching { SaavnApiClient.searchTracks(query) }.getOrDefault(emptyList())
                        }
                        .ifEmpty {
                            runCatching {
                                val host = audiusHost()
                                audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 30)
                                    .data.orEmpty().mapNotNull { it.toDomain(host) }
                            }.getOrDefault(emptyList())
                        }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks(query) }
                }
                StreamSourceMode.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        pipedApi.search("$base/search", query = query, filter = "music_songs")
                            .items.orEmpty().mapNotNull { it.toPipedTrack() }
                    }.getOrDefault(emptyList())
                        .ifEmpty { runCatching { LibreTubeLocalExtractor.searchTracks(query) }.getOrDefault(emptyList()) }
                        .ifEmpty { runCatching { SaavnApiClient.searchTracks(query) }.getOrDefault(emptyList()) }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks(query) }
                }
                StreamSourceMode.AUDIUS -> {
                    runCatching {
                        val host = audiusHost()
                        audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 30)
                            .data.orEmpty().mapNotNull { it.toDomain(host) }
                    }.getOrDefault(emptyList())
                        .ifEmpty { runCatching { SaavnApiClient.searchTracks(query) }.getOrDefault(emptyList()) }
                        .ifEmpty { BotBypassAudioResolver.searchFallbackTracks(query) }
                }
            }
        }
    }

    suspend fun searchArtists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.searchArtists(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.searchUsers("$host/v1/users/search", query = query, limit = 20)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.LIBRETUBE_LOCAL -> {
                    runCatching { LibreTubeLocalExtractor.searchArtists(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runCatching { SaavnApiClient.searchArtists(query) }.getOrDefault(emptyList()) }
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.searchUsers("$host/v1/users/search", query = query, limit = 20)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        pipedApi.search("$base/search", query = query, filter = "channels")
                            .items.orEmpty().mapNotNull { it.toPipedArtist() }
                    }.getOrDefault(emptyList())
                        .ifEmpty { runCatching { LibreTubeLocalExtractor.searchArtists(query) }.getOrDefault(emptyList()) }
                        .ifEmpty { SaavnApiClient.searchArtists(query) }
                }
                StreamSourceMode.AUDIUS -> {
                    val host = audiusHost()
                    audiusApi.searchUsers("$host/v1/users/search", query = query, limit = 20)
                        .data.orEmpty().mapNotNull { it.toDomain() }
                        .ifEmpty { SaavnApiClient.searchArtists(query) }
                }
            }
        }
    }

    suspend fun searchPlaylists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            when (sourceMode) {
                StreamSourceMode.SAAVN_HD -> {
                    runCatching { SaavnApiClient.searchPlaylists(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.searchPlaylists("$host/v1/playlists/search", query = query, limit = 20)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.LIBRETUBE_LOCAL -> {
                    runCatching { LibreTubeLocalExtractor.searchPlaylists(query) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runCatching { SaavnApiClient.searchPlaylists(query) }.getOrDefault(emptyList()) }
                        .ifEmpty {
                            val host = audiusHost()
                            audiusApi.searchPlaylists("$host/v1/playlists/search", query = query, limit = 20)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }
                }
                StreamSourceMode.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        pipedApi.search("$base/search", query = query, filter = "playlists")
                            .items.orEmpty().mapNotNull { it.toPipedPlaylist() }
                    }.getOrDefault(emptyList())
                        .ifEmpty { runCatching { LibreTubeLocalExtractor.searchPlaylists(query) }.getOrDefault(emptyList()) }
                        .ifEmpty { SaavnApiClient.searchPlaylists(query) }
                }
                StreamSourceMode.AUDIUS -> {
                    val host = audiusHost()
                    audiusApi.searchPlaylists("$host/v1/playlists/search", query = query, limit = 20)
                        .data.orEmpty().mapNotNull { it.toDomain() }
                        .ifEmpty { SaavnApiClient.searchPlaylists(query) }
                }
            }
        }
    }

    suspend fun fetchArtistDetail(
        artistId: String,
        source: TrackSource,
        pipedBaseUrl: String
    ): Result<Pair<Artist, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                TrackSource.SAAVN_HD -> SaavnApiClient.fetchArtistDetail(artistId)
                TrackSource.LIBRETUBE_LOCAL -> {
                    runCatching { LibreTubeLocalExtractor.fetchArtistDetail(artistId) }
                        .getOrElse {
                            val cleanId = artistId.trimEnd('/').substringAfterLast("/").substringBefore("?")
                            val base = pipedBaseUrl.trimEnd('/')
                            val channel = pipedApi.getChannel("$base/channel/$cleanId")
                            val artist = Artist(
                                id = artistId,
                                name = channel.name ?: "Artist",
                                avatarUrl = channel.avatarUrl,
                                coverUrl = channel.bannerUrl,
                                bio = channel.description.orEmpty(),
                                followerCount = channel.subscriberCount ?: 0L,
                                isVerified = channel.verified == true,
                                source = TrackSource.LIBRETUBE_LOCAL
                            )
                            val tracks = channel.relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }
                            artist to tracks
                        }
                }
                TrackSource.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        val channel = pipedApi.getChannel("$base/channel/$artistId")
                        val artist = Artist(
                            id = artistId,
                            name = channel.name ?: "Artist",
                            avatarUrl = channel.avatarUrl,
                            coverUrl = channel.bannerUrl,
                            bio = channel.description.orEmpty(),
                            followerCount = channel.subscriberCount ?: 0L,
                            isVerified = channel.verified == true,
                            source = TrackSource.PIPED
                        )
                        val tracks = channel.relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }
                        artist to tracks
                    }.getOrElse {
                        LibreTubeLocalExtractor.fetchArtistDetail(artistId)
                    }
                }
                TrackSource.AUDIUS, TrackSource.LOCAL -> {
                    val host = audiusHost()
                    val user = audiusApi.getUser("$host/v1/users/$artistId").data?.toDomain()
                        ?: Artist(id = artistId, name = "Artist")
                    val tracks = audiusApi.getUserTracks("$host/v1/users/$artistId/tracks")
                        .data.orEmpty().mapNotNull { it.toDomain(host) }
                    user to tracks
                }
            }
        }
    }

    suspend fun fetchRemotePlaylistTracks(
        playlistId: String,
        source: TrackSource,
        pipedBaseUrl: String
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                TrackSource.SAAVN_HD -> SaavnApiClient.fetchPlaylistTracks(playlistId)
                TrackSource.LIBRETUBE_LOCAL -> LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId)
                TrackSource.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        pipedApi.getPlaylist("$base/playlists/$playlistId")
                            .relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }
                    }.getOrElse {
                        LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId)
                    }
                }
                TrackSource.AUDIUS, TrackSource.LOCAL -> {
                    val host = audiusHost()
                    audiusApi.getPlaylistTracks("$host/v1/playlists/$playlistId/tracks")
                        .data.orEmpty().mapNotNull { it.toDomain(host) }
                }
            }
        }
    }

    suspend fun resolvePlayableStreamUrl(
        track: Track,
        pipedBaseUrl: String,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        skipDirectYouTube: Boolean = false
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        BotBypassAudioResolver.resolveStream(
            track = track,
            preferredPipedBaseUrl = pipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi,
            audioQuality = audioQuality,
            audioFormat = audioFormat,
            proxyPipedStreams = proxyPipedStreams,
            skipDirectYouTube = skipDirectYouTube
        )
    }

    suspend fun fetchSponsorBlockSegments(track: Track): List<SponsorSegment> = withContext(Dispatchers.IO) {
        val videoId = BotBypassAudioResolver.extractVideoId(track)
        if (videoId.isBlank()) return@withContext emptyList()
        LibreTubeAuxiliaryApi.fetchSponsorBlockSegments(videoId)
    }

    suspend fun fetchTrackLyrics(track: Track): TrackLyrics? = withContext(Dispatchers.IO) {
        LibreTubeAuxiliaryApi.fetchLyrics(track.title, track.artistName, track.durationSeconds)
    }

    suspend fun fetchRelatedRadioTracks(
        track: Track,
        pipedBaseUrl: String
    ): List<Track> = withContext(Dispatchers.IO) {
        BotBypassAudioResolver.fetchRelatedTracks(
            track = track,
            preferredPipedBaseUrl = pipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi
        )
    }

    suspend fun testPipedInstance(pipedBaseUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val base = pipedBaseUrl.trim().trimEnd('/')
            require(base.startsWith("https://")) { "Piped instance URL must use HTTPS." }
            pipedApi.getTrending("$base/trending").size
        }
    }

    // --- Local Persistence Actions ---
    suspend fun toggleLike(track: Track, currentlyLiked: Boolean) {
        if (currentlyLiked) {
            dao.deleteLikedTrack(track.id)
        } else {
            dao.insertLikedTrack(track.toLikedEntity())
        }
    }

    suspend fun recordListenHistory(track: Track, pauseHistory: Boolean) {
        if (pauseHistory) return
        dao.insertHistory(track.toHistoryEntity())
    }

    suspend fun clearListenHistory() = dao.clearListenHistory()

    suspend fun createPlaylist(name: String, description: String = ""): Long {
        return dao.insertLocalPlaylist(LocalPlaylistEntity(name = name.trim(), description = description.trim()))
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String) {
        dao.renameLocalPlaylist(playlistId, newName.trim())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        dao.deleteAllTracksFromPlaylist(playlistId)
        dao.deleteLocalPlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: Long, track: Track) {
        dao.insertPlaylistTrack(track.toPlaylistTrackEntity(playlistId))
        if (!track.artworkUrl.isNullOrBlank()) {
            dao.setPlaylistCoverIfMissing(playlistId, track.artworkUrl)
        }
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String) {
        dao.removeTrackFromPlaylist(playlistId, trackId)
    }

    suspend fun toggleSubscribe(artist: Artist, currentlySubscribed: Boolean, groupName: String = "") {
        if (currentlySubscribed) {
            dao.deleteSubscribedArtist(artist.id)
        } else {
            dao.insertSubscribedArtist(artist.toSubscribedEntity(groupName))
        }
    }

    suspend fun assignArtistToGroup(artistId: String, groupName: String) {
        dao.updateArtistGroup(artistId, groupName)
    }

    suspend fun createSubscriptionGroup(name: String) {
        val clean = name.trim()
        if (clean.isNotBlank()) {
            dao.insertSubscriptionGroup(SubscriptionGroupEntity(name = clean))
        }
    }

    suspend fun deleteSubscriptionGroup(name: String) {
        dao.clearGroupFromArtists(name)
        dao.deleteSubscriptionGroup(name)
    }

    suspend fun toggleBookmarkPlaylist(playlist: RemotePlaylist, currentlyBookmarked: Boolean) {
        if (currentlyBookmarked) {
            dao.deleteBookmarkedPlaylist(playlist.id)
        } else {
            dao.insertBookmarkedPlaylist(playlist.toBookmarkedEntity())
        }
    }

    suspend fun saveSearchQuery(query: String, pauseHistory: Boolean) {
        val clean = query.trim()
        if (!pauseHistory && clean.isNotBlank()) {
            dao.insertSearchQuery(SearchHistoryEntity(query = clean))
        }
    }

    suspend fun deleteSearchQuery(query: String) = dao.deleteSearchQuery(query)
    suspend fun clearSearchHistory() = dao.clearSearchHistory()

    suspend fun importLocalAudioUris(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val imported = mutableListOf<LocalAudioTrackEntity>()
        for (uri in uris) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            var title = queryDisplayName(uri)?.substringBeforeLast(".") ?: "Local Audio"
            var artist = "Local Device"
            var durationSec = 0

            val retriever = MediaMetadataRetriever()
            runCatching {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { durationSec = (it / 1000L).toInt() }
            }
            runCatching { retriever.release() }

            imported.add(
                LocalAudioTrackEntity(
                    uriString = uri.toString(),
                    title = title,
                    artistName = artist,
                    durationSeconds = durationSec
                )
            )
        }
        if (imported.isNotEmpty()) {
            dao.insertLocalAudioTracks(imported)
        }
        imported.size
    }

    suspend fun removeLocalAudioTrack(uriString: String) = dao.deleteLocalAudioTrack(uriString)

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }
}
