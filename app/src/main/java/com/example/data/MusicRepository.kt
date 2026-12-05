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
import com.example.data.remote.YouTubeMusicInnerTubeClient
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val REPO_TAG = "MusicRepository"
private const val ENGINE_TIMEOUT_MS = 7_500L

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
            limit = 24
        )
        return response.data.orEmpty().mapNotNull { it.toDomain(host) }
            .filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
    }

    // --- Public Piped Instances Registry ---
    suspend fun fetchPublicPipedInstances(): Result<List<PipedInstanceInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            pipedApi.getPublicInstances()
                .mapNotNull { it.toDomain() }
                .sortedByDescending { it.uptime24h }
        }
    }

    // --- Live Autocomplete Suggestions ---
    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        withTimeoutOrNull(2_500L) {
            YouTubeMusicInnerTubeClient.fetchSearchSuggestions(query)
        }.orEmpty()
    }

    // =========================================================================
    // Unified Multi-API Blended Fetching (Mixes all working APIs seamlessly)
    // =========================================================================
    suspend fun fetchTrendingTracks(
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        genre: String? = null,
        time: String? = "week"
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytm = ytmJob.await()
                val saavn = saavnJob.await()
                val audius = audiusJob.await()

                val primaryMix = interleaveAndDedupeTracks(
                    listOf(saavn, audius, ytm)
                )
                if (primaryMix.isNotEmpty()) {
                    primaryMix.take(36)
                } else {
                    val localFallback = runCatching {
                        LibreTubeLocalExtractor.fetchTrendingTracks(genre, time)
                    }.getOrDefault(emptyList())
                    dedupeTracks(localFallback).take(30)
                }
            }
        }
    }

    suspend fun fetchUndergroundTracks(sourceMode: StreamSourceMode): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.fetchUndergroundTracks() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.fetchUndergroundTracks() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching {
                            val host = audiusHost()
                            audiusApi.getUndergroundTrending("$host/v1/tracks/trending/underground", limit = 16)
                                .data.orEmpty().mapNotNull { it.toDomain(host) }
                                .filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val blended = interleaveAndDedupeTracks(
                    listOf(audiusJob.await(), saavnJob.await(), ytmJob.await())
                )
                blended.ifEmpty {
                    runCatching { LibreTubeLocalExtractor.fetchUndergroundTracks() }.getOrDefault(emptyList())
                }.take(24)
            }
        }
    }

    suspend fun fetchTrendingPlaylists(sourceMode: StreamSourceMode, time: String = "week"): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching {
                            val host = audiusHost()
                            audiusApi.getTrendingPlaylists("$host/v1/playlists/trending", time = time, limit = 12)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val blended = interleaveAndDedupePlaylists(
                    listOf(saavnJob.await(), ytmJob.await(), audiusJob.await())
                )
                blended.ifEmpty {
                    runCatching { LibreTubeLocalExtractor.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                }.take(18)
            }
        }
    }

    // =========================================================================
    // Refined Multi-API Search Engine (Parallel + Relevance Ranked + Deduped)
    // =========================================================================
    suspend fun searchTracks(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.searchTracks(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.searchTracks(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val newpipeJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { LibreTubeLocalExtractor.searchTracks(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching {
                            val host = audiusHost()
                            audiusApi.searchTracks("$host/v1/tracks/search", query = cleanQuery, limit = 18)
                                .data.orEmpty().mapNotNull { it.toDomain(host) }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val combined = ytmJob.await() + saavnJob.await() + newpipeJob.await() + audiusJob.await()
                val deduped = dedupeTracks(combined)
                rankTracksByRelevance(deduped, cleanQuery).take(45)
            }
        }
    }

    suspend fun searchArtists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.searchArtists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.searchArtists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching {
                            val host = audiusHost()
                            audiusApi.searchUsers("$host/v1/users/search", query = cleanQuery, limit = 12)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val combined = ytmJob.await() + saavnJob.await() + audiusJob.await()
                val deduped = dedupeArtists(combined)
                rankArtistsByRelevance(deduped, cleanQuery).take(24)
            }
        }
    }

    suspend fun searchPlaylists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.searchPlaylists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { SaavnApiClient.searchPlaylists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching {
                            val host = audiusHost()
                            audiusApi.searchPlaylists("$host/v1/playlists/search", query = cleanQuery, limit = 12)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val combined = ytmJob.await() + saavnJob.await() + audiusJob.await()
                val deduped = dedupePlaylists(combined)
                rankPlaylistsByRelevance(deduped, cleanQuery).take(24)
            }
        }
    }

    // --- Smart Deduplication & Relevance Scoring Helpers ---
    private fun normalizeKey(text: String): String {
        return BotBypassAudioResolver.cleanMusicTitle(text)
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun dedupeTracks(tracks: List<Track>): List<Track> {
        val byKey = LinkedHashMap<String, Track>()
        for (t in tracks) {
            val cleanTitle = normalizeKey(t.title)
            val cleanArtist = normalizeKey(BotBypassAudioResolver.cleanArtistName(t.artistName))
                .split(" ").firstOrNull().orEmpty()
            val key = if (cleanTitle.isNotBlank()) "$cleanTitle|$cleanArtist" else t.id
            val existing = byKey[key]
            if (existing == null || trackQualityScore(t) > trackQualityScore(existing)) {
                byKey[key] = t
            }
        }
        return byKey.values.toList()
    }

    private fun trackQualityScore(t: Track): Int {
        var score = 0
        if (!t.artworkUrl.isNullOrBlank()) score += 30
        if (t.artworkUrl?.contains("500x500") == true || t.artworkUrl?.contains("w544") == true) score += 12
        if (t.durationSeconds in 95..900) score += 42
        else if (t.durationSeconds > 900) score += 10
        else if (t.durationSeconds in 1..94) score -= 35
        if (t.source == TrackSource.SAAVN_HD) score += 20
        else if (t.source == TrackSource.AUDIUS) score += 14
        else if (t.source == TrackSource.YOUTUBE_MUSIC) score += 10
        return score
    }

    private fun interleaveAndDedupeTracks(buckets: List<List<Track>>): List<Track> {
        val nonEmpty = buckets.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val maxLen = nonEmpty.maxOf { it.size }
        val interleaved = ArrayList<Track>(nonEmpty.sumOf { it.size })
        for (i in 0 until maxLen) {
            for (b in nonEmpty) {
                if (i < b.size) interleaved.add(b[i])
            }
        }
        return dedupeTracks(interleaved)
    }

    private fun rankTracksByRelevance(tracks: List<Track>, query: String): List<Track> {
        val qNorm = query.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        val qTokens = qNorm.split(" ").filter { it.length >= 2 }
        return tracks.sortedByDescending { t ->
            val titleNorm = BotBypassAudioResolver.cleanMusicTitle(t.title).lowercase()
            val artistNorm = BotBypassAudioResolver.cleanArtistName(t.artistName).lowercase()
            val combinedText = "$titleNorm $artistNorm"
            var score = 0.0

            if (titleNorm == qNorm) score += 120.0
            else if (titleNorm.startsWith(qNorm)) score += 75.0
            else if (titleNorm.contains(qNorm)) score += 50.0

            if (artistNorm == qNorm) score += 70.0
            else if (artistNorm.startsWith(qNorm)) score += 45.0
            else if (artistNorm.contains(qNorm)) score += 30.0

            if (qTokens.isNotEmpty()) {
                val matchedCount = qTokens.count { combinedText.contains(it) }
                score += (matchedCount.toDouble() / qTokens.size) * 55.0
                if (matchedCount == qTokens.size) score += 25.0
            }

            // Favor full-length songs & crisp artwork
            if (t.durationSeconds >= 95) score += 28.0
            else if (t.durationSeconds in 1..94) score -= 45.0

            if (!t.artworkUrl.isNullOrBlank()) score += 16.0
            if (t.playCount > 100_000L) score += 8.0
            score
        }
    }

    private fun dedupeArtists(artists: List<Artist>): List<Artist> {
        val byKey = LinkedHashMap<String, Artist>()
        for (a in artists) {
            val key = BotBypassAudioResolver.cleanArtistName(a.name).lowercase().replace(Regex("[^a-z0-9]+"), "")
                .ifBlank { a.id }
            val existing = byKey[key]
            if (existing == null ||
                (!a.avatarUrl.isNullOrBlank() && existing.avatarUrl.isNullOrBlank()) ||
                a.followerCount > existing.followerCount
            ) {
                byKey[key] = a
            }
        }
        return byKey.values.toList()
    }

    private fun rankArtistsByRelevance(artists: List<Artist>, query: String): List<Artist> {
        val qNorm = query.lowercase().trim()
        return artists.sortedByDescending { a ->
            val n = a.name.lowercase()
            var s = 0.0
            if (n == qNorm) s += 100.0
            else if (n.startsWith(qNorm)) s += 65.0
            else if (n.contains(qNorm)) s += 35.0
            if (!a.avatarUrl.isNullOrBlank()) s += 20.0
            if (a.isVerified) s += 10.0
            s
        }
    }

    private fun dedupePlaylists(playlists: List<RemotePlaylist>): List<RemotePlaylist> {
        val byKey = LinkedHashMap<String, RemotePlaylist>()
        for (p in playlists) {
            val key = p.name.lowercase().replace(Regex("[^a-z0-9]+"), "").ifBlank { p.id }
            val existing = byKey[key]
            if (existing == null || (!p.artworkUrl.isNullOrBlank() && existing.artworkUrl.isNullOrBlank())) {
                byKey[key] = p
            }
        }
        return byKey.values.toList()
    }

    private fun interleaveAndDedupePlaylists(buckets: List<List<RemotePlaylist>>): List<RemotePlaylist> {
        val nonEmpty = buckets.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val maxLen = nonEmpty.maxOf { it.size }
        val interleaved = ArrayList<RemotePlaylist>()
        for (i in 0 until maxLen) {
            for (b in nonEmpty) {
                if (i < b.size) interleaved.add(b[i])
            }
        }
        return dedupePlaylists(interleaved)
    }

    private fun rankPlaylistsByRelevance(playlists: List<RemotePlaylist>, query: String): List<RemotePlaylist> {
        val qNorm = query.lowercase().trim()
        return playlists.sortedByDescending { p ->
            val n = p.name.lowercase()
            var s = 0.0
            if (n == qNorm) s += 90.0
            else if (n.startsWith(qNorm)) s += 55.0
            else if (n.contains(qNorm)) s += 30.0
            if (!p.artworkUrl.isNullOrBlank()) s += 20.0
            if (p.trackCount > 0) s += 8.0
            s
        }
    }

    suspend fun fetchArtistDetail(
        artistId: String,
        source: TrackSource,
        pipedBaseUrl: String,
        fallbackName: String = ""
    ): Result<Pair<Artist, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            val primaryResult = runCatching {
                when (source) {
                    TrackSource.YOUTUBE_MUSIC -> {
                        runCatching { YouTubeMusicInnerTubeClient.fetchArtistDetail(artistId, fallbackName) }
                            .getOrElse { LibreTubeLocalExtractor.fetchArtistDetail(artistId) }
                    }
                    TrackSource.SAAVN_HD -> SaavnApiClient.fetchArtistDetail(artistId)
                    TrackSource.LIBRETUBE_LOCAL -> {
                        runCatching { LibreTubeLocalExtractor.fetchArtistDetail(artistId) }
                            .getOrElse {
                                runCatching { YouTubeMusicInnerTubeClient.fetchArtistDetail(artistId, fallbackName) }
                                    .getOrElse {
                                        val cleanId = artistId.trimEnd('/').substringAfterLast("/").substringBefore("?")
                                        val base = pipedBaseUrl.trimEnd('/')
                                        val channel = pipedApi.getChannel("$base/channel/$cleanId")
                                        val artist = Artist(
                                            id = artistId,
                                            name = channel.name ?: fallbackName.ifBlank { "Artist" },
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
                    }
                    TrackSource.PIPED -> {
                        val base = pipedBaseUrl.trimEnd('/')
                        runCatching {
                            val channel = pipedApi.getChannel("$base/channel/$artistId")
                            val artist = Artist(
                                id = artistId,
                                name = channel.name ?: fallbackName.ifBlank { "Artist" },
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
                            YouTubeMusicInnerTubeClient.fetchArtistDetail(artistId, fallbackName)
                        }
                    }
                    TrackSource.AUDIUS, TrackSource.LOCAL -> {
                        val host = audiusHost()
                        val user = audiusApi.getUser("$host/v1/users/$artistId").data?.toDomain()
                            ?: Artist(id = artistId, name = fallbackName.ifBlank { "Artist" })
                        val tracks = audiusApi.getUserTracks("$host/v1/users/$artistId/tracks")
                            .data.orEmpty().mapNotNull { it.toDomain(host) }
                        user to tracks
                    }
                }
            }.getOrNull()

            if (primaryResult != null && primaryResult.second.isNotEmpty()) {
                return@runCatching primaryResult
            }

            // Cross-API resilience: if primary artist tracks came back empty, search by artist name
            val lookupName = primaryResult?.first?.name?.takeIf { it.isNotBlank() && it != "Artist" }
                ?: fallbackName.ifBlank { artistId }
            val fallbackTracks = searchTracks(lookupName, StreamSourceMode.YOUTUBE_MUSIC, pipedBaseUrl)
                .getOrDefault(emptyList())
                .take(20)
            val resolvedArtist = primaryResult?.first ?: Artist(
                id = artistId,
                name = lookupName,
                avatarUrl = fallbackTracks.firstOrNull()?.artworkUrl,
                isVerified = true,
                source = source
            )
            resolvedArtist to fallbackTracks
        }
    }

    suspend fun fetchRemotePlaylistTracks(
        playlistId: String,
        source: TrackSource,
        pipedBaseUrl: String
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                TrackSource.YOUTUBE_MUSIC -> {
                    runCatching { YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runCatching { LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId) }.getOrDefault(emptyList()) }
                }
                TrackSource.SAAVN_HD -> SaavnApiClient.fetchPlaylistTracks(playlistId)
                TrackSource.LIBRETUBE_LOCAL -> {
                    runCatching { LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runCatching { YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId) }.getOrDefault(emptyList()) }
                }
                TrackSource.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runCatching {
                        pipedApi.getPlaylist("$base/playlists/$playlistId")
                            .relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }
                    }.getOrElse {
                        YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId)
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
        attemptStage: Int = 0
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        BotBypassAudioResolver.resolveStream(
            track = track,
            preferredPipedBaseUrl = pipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi,
            audioQuality = audioQuality,
            audioFormat = audioFormat,
            proxyPipedStreams = proxyPipedStreams,
            attemptStage = attemptStage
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
