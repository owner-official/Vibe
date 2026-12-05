package com.example.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.example.data.local.AppCacheManager
import com.example.data.local.LocalAudioTrackEntity
import com.example.data.local.LocalPlaylistEntity
import com.example.data.local.LocalPlaylistWithCount
import com.example.data.local.OfflineDownloadManager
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
import com.example.data.remote.MusicCatalogSearchClient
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
    val downloadManager = OfflineDownloadManager(context, dao)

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
    val downloadedTracks: Flow<List<Track>> = dao.observeDownloadedTracks().map { list -> list.map { it.toTrack() } }
    val downloadedTrackIds: Flow<Set<String>> = dao.observeDownloadedTrackIds().map { it.toSet() }
    val downloadedTotalBytes: Flow<Long> = dao.observeDownloadedTotalBytes()
    val downloadProgress = downloadManager.downloadProgress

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

    private val ytmContinuationTokens = java.util.concurrent.ConcurrentHashMap<String, String>()

    // --- Live Personalized Suggestions (YouTube Music Primary + 1-2 Studio Extras) ---
    suspend fun fetchSearchSuggestions(
        query: String,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): List<SearchSuggestionItem> = withContext(Dispatchers.IO) {
        val key = query.trim().lowercase()
        if (key.length < 2) return@withContext emptyList()

        val localItems = SearchPersonalizer.buildInstantLocalSuggestions(query, tasteProfile)
        val cachedRemote = AppCacheManager.getSuggestions(key)
        val remoteStrings = if (cachedRemote != null) {
            cachedRemote
        } else {
            val fetched = coroutineScope {
                val ytJob = async {
                    withTimeoutOrNull(2_200L) {
                        runCatching { YouTubeMusicInnerTubeClient.fetchSearchSuggestions(query) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val catalogJob = async {
                    withTimeoutOrNull(2_000L) {
                        runCatching { MusicCatalogSearchClient.fetchFastCatalogSuggestions(query) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val yt = ytJob.await()
                val cat = catalogJob.await()
                val merged = LinkedHashSet<String>()
                // YouTube Music primary suggestions first, then up to 2 extras from studio catalog
                yt.take(7).forEach { merged.add(it) }
                var extrasAdded = 0
                for (c in cat) {
                    if (merged.size >= 9 || extrasAdded >= 2) break
                    if (merged.add(c)) extrasAdded++
                }
                merged.toList()
            }
            if (fetched.isNotEmpty()) AppCacheManager.putSuggestions(key, fetched)
            fetched
        }
        SearchPersonalizer.mergeSuggestions(
            query = query,
            localItems = localItems,
            remoteStrings = remoteStrings,
            profile = tasteProfile
        )
    }

    // =========================================================================
    // Studio Discovery + Personalized History Recommendations
    // =========================================================================
    suspend fun fetchHistoryRecommendations(
        history: List<Track>,
        liked: List<Track> = emptyList()
    ): List<Track> = withContext(Dispatchers.IO) {
        val seeds = (history.take(4) + liked.take(2))
            .distinctBy { it.id }
            .filter { !it.isLocal }
            .take(3)
        if (seeds.isEmpty()) return@withContext emptyList()

        val cacheKey = seeds.joinToString("|") { it.id }
        AppCacheManager.getRecommendations(cacheKey)?.let { return@withContext it }

        val playedIds = (history.map { it.id } + liked.map { it.id }).toSet()
        val fetched = coroutineScope {
            val radioJobs = seeds.map { seed ->
                async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        val videoId = BotBypassAudioResolver.extractVideoId(seed)
                        when {
                            seed.source == TrackSource.CATALOG_HD && seed.artistId.startsWith("dz_artist_") -> {
                                runCatching {
                                    MusicCatalogSearchClient.fetchDeezerRelatedTracks(seed.artistId, seed.title)
                                }.getOrDefault(emptyList())
                            }
                            videoId.isNotBlank() -> {
                                runCatching { YouTubeMusicInnerTubeClient.fetchRelatedTracks(videoId) }.getOrDefault(emptyList())
                            }
                            else -> {
                                val artistQuery = BotBypassAudioResolver.cleanArtistName(seed.artistName)
                                    .ifBlank { seed.title }
                                runCatching { MusicCatalogSearchClient.searchDeezerTracks(artistQuery, page = 1, limit = 12) }
                                    .getOrDefault(emptyList())
                            }
                        }
                    }.orEmpty()
                }
            }
            val all = radioJobs.flatMap { it.await() }
            dedupeTracks(all)
                .filter { it.id !in playedIds && (it.durationSeconds == 0 || it.durationSeconds in 95..660) }
                .take(20)
        }
        if (fetched.isNotEmpty()) AppCacheManager.putRecommendations(cacheKey, fetched)
        fetched
    }

    suspend fun fetchTrendingTracks(
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        genre: String? = null,
        time: String? = "week"
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val cacheKey = "trend|${genre ?: "All"}|${time ?: "week"}"
            AppCacheManager.getTrending(cacheKey)?.let { return@runCatching it }

            val result = coroutineScope {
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

                // YouTube Music first so charts & trending feel identical to YouTube Music!
                val primaryMix = interleaveAndDedupeTracks(
                    listOf(ytm, saavn, audius)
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
            AppCacheManager.putTrending(cacheKey, result)
            result
        }
    }

    suspend fun fetchUndergroundTracks(sourceMode: StreamSourceMode): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val cacheKey = "underground_all"
            AppCacheManager.getUnderground(cacheKey)?.let { return@runCatching it }

            val result = coroutineScope {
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
                    listOf(ytmJob.await(), saavnJob.await(), audiusJob.await())
                )
                blended.ifEmpty {
                    runCatching { LibreTubeLocalExtractor.fetchUndergroundTracks() }.getOrDefault(emptyList())
                }.take(24)
            }
            AppCacheManager.putUnderground(cacheKey, result)
            result
        }
    }

    suspend fun fetchTrendingPlaylists(sourceMode: StreamSourceMode, time: String = "week"): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val cacheKey = "pl_feed|$time"
            AppCacheManager.getPlaylistsFeed(cacheKey)?.let { return@runCatching it }

            val result = coroutineScope {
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
                    listOf(ytmJob.await(), saavnJob.await(), audiusJob.await())
                )
                blended.ifEmpty {
                    runCatching { LibreTubeLocalExtractor.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                }.take(18)
            }
            AppCacheManager.putPlaylistsFeed(cacheKey, result)
            result
        }
    }

    // =========================================================================
    // Personalized Relevance-First Search:
    //   PRIMARY = YouTube Music (InnerTube Songs + Continuation Pagination)
    //   EXTRAS  = Deezer / iTunes / Saavn ONLY for the last 1 to 2 unique songs!
    // =========================================================================
    suspend fun searchTracks(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): Result<List<Track>> = searchTracksPage(
        query = query,
        page = 1,
        tasteProfile = tasteProfile
    ).map { it.tracks }

    suspend fun searchTracksPage(
        query: String,
        page: Int = 1,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): Result<RankedSearchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching RankedSearchResult(emptyList(), emptySet())

            val normQueryKey = cleanQuery.lowercase()
            val ytmCacheKey = "ytm_primary_v3|$normQueryKey|p$page"
            val bonusCacheKey = "bonus_other_v3|$normQueryKey|p$page"

            val cachedYtm = AppCacheManager.getSearchTracks(ytmCacheKey)
            val cachedBonus = AppCacheManager.getSearchTracks(bonusCacheKey)

            val (ytmPool, otherPool) = if (cachedYtm != null) {
                cachedYtm to cachedBonus.orEmpty()
            } else {
                val fetchedPair = coroutineScope {
                    val ytmJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            if (page <= 1) {
                                val songsRes = runCatching {
                                    YouTubeMusicInnerTubeClient.searchTracksPage(
                                        query = cleanQuery,
                                        requireFullLength = false,
                                        continuationToken = null
                                    )
                                }.getOrNull()
                                songsRes?.nextContinuationToken?.let { token ->
                                    ytmContinuationTokens["$normQueryKey|p2"] = token
                                }
                                val songs = songsRes?.tracks.orEmpty()
                                // Also fetch top card hit from unfiltered YTM only if it is a full-length song
                                val topExtra = if (songs.size < 10) {
                                    runCatching { YouTubeMusicInnerTubeClient.searchPopularTracks(cleanQuery) }
                                        .getOrDefault(emptyList())
                                } else emptyList()
                                dedupeTracks(songs + topExtra)
                            } else {
                                val token = ytmContinuationTokens["$normQueryKey|p$page"]
                                val nextRes = if (!token.isNullOrBlank()) {
                                    runCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = cleanQuery,
                                            requireFullLength = false,
                                            continuationToken = token
                                        )
                                    }.getOrNull()
                                } else {
                                    val expandedQuery = when (page) {
                                        2 -> "$cleanQuery official audio"
                                        3 -> "$cleanQuery full song"
                                        else -> "$cleanQuery music"
                                    }
                                    runCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = expandedQuery,
                                            requireFullLength = true,
                                            continuationToken = null
                                        )
                                    }.getOrNull()
                                }
                                nextRes?.nextContinuationToken?.let { nextTok ->
                                    ytmContinuationTokens["$normQueryKey|p${page + 1}"] = nextTok
                                }
                                dedupeTracks(nextRes?.tracks.orEmpty())
                            }
                        }.orEmpty()
                    }

                    // Other APIs (Deezer + Apple Music/iTunes) fetched lightly ONLY to supply 1-2 extra songs at the end
                    val otherJob = async {
                        withTimeoutOrNull(5_000L) {
                            val dz = runCatching {
                                MusicCatalogSearchClient.searchDeezerTracks(cleanQuery, page = page, limit = 8)
                            }.getOrDefault(emptyList())
                            val itunes = if (page == 1) {
                                runCatching {
                                    MusicCatalogSearchClient.searchItunesTracks(cleanQuery, limit = 6, country = "IN")
                                }.getOrDefault(emptyList())
                            } else emptyList()
                            dedupeTracks(dz + itunes)
                                .filter { it.durationSeconds == 0 || it.durationSeconds >= 105 }
                        }.orEmpty()
                    }

                    ytmJob.await() to otherJob.await()
                }
                if (fetchedPair.first.isNotEmpty()) AppCacheManager.putSearchTracks(ytmCacheKey, fetchedPair.first)
                if (fetchedPair.second.isNotEmpty()) AppCacheManager.putSearchTracks(bonusCacheKey, fetchedPair.second)
                fetchedPair
            }

            // Merge matching personal library tracks on Page 1 so liked/played/downloaded songs surface cleanly
            val personalMatches = if (page <= 1) {
                SearchPersonalizer.matchingPersonalTracks(cleanQuery, tasteProfile)
            } else emptyList()

            val primaryCandidates = dedupeTracks(ytmPool + personalMatches)
            val ytmNativeRank = HashMap<String, Int>(ytmPool.size)
            ytmPool.forEachIndexed { idx, t -> ytmNativeRank.putIfAbsent(t.id, idx) }

            val rankedPrimary = SearchPersonalizer.rankTracks(
                tracks = primaryCandidates,
                query = cleanQuery,
                tasteProfile = tasteProfile,
                nativeRankById = ytmNativeRank
            )

            // Pick ONLY 1 to 2 unique bonus songs from the other APIs (not already in YouTube Music results)
            val primaryKeys = rankedPrimary.tracks.map {
                SearchPersonalizer.normalizeTrackKey(it.title, it.artistName)
            }.toSet()
            val primaryIds = rankedPrimary.tracks.map { it.id }.toSet()

            val uniqueOther = otherPool.filter { candidate ->
                candidate.id !in primaryIds &&
                    SearchPersonalizer.normalizeTrackKey(candidate.title, candidate.artistName) !in primaryKeys
            }
            val rankedOther = SearchPersonalizer.rankTracks(
                tracks = uniqueOther,
                query = cleanQuery,
                tasteProfile = tasteProfile
            )

            // If YouTube Music succeeded, use YouTube Music for primary results and ONLY 1-2 bonus tracks at the end!
            // (If YouTube Music returned empty on a blocked network, gracefully fall back to the other catalog.)
            if (rankedPrimary.tracks.isEmpty()) {
                return@runCatching rankedOther
            }

            val bonusCount = if (rankedPrimary.tracks.size >= 4) 2 else 1
            val bonusOneToTwo = rankedOther.tracks.take(bonusCount)
            val bonusIds = bonusOneToTwo.map { it.id }.toSet()

            // Place the 1-2 extra songs at the end of the initial 10-track batch (positions 9-10)
            // so YouTube Music dominates positions 1-8 and other APIs fill ONLY the last 1-2 slots!
            val finalOrderedTracks = if (page <= 1 && rankedPrimary.tracks.size > 8 && bonusOneToTwo.isNotEmpty()) {
                val headPrimary = rankedPrimary.tracks.take(10 - bonusOneToTwo.size)
                val tailPrimary = rankedPrimary.tracks.drop(10 - bonusOneToTwo.size)
                headPrimary + bonusOneToTwo + tailPrimary
            } else {
                rankedPrimary.tracks + bonusOneToTwo
            }

            val combinedPersonalizedIds = rankedPrimary.personalizedTrackIds +
                rankedOther.personalizedTrackIds.filter { it in bonusIds }

            RankedSearchResult(
                tracks = finalOrderedTracks,
                personalizedTrackIds = combinedPersonalizedIds
            )
        }
    }

    suspend fun searchArtists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): Result<List<Artist>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            val cacheKey = "ytm_artists_v3|${cleanQuery.lowercase()}"
            val pool = AppCacheManager.getSearchArtists(cacheKey) ?: coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.searchArtists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val deezerJob = async {
                    withTimeoutOrNull(5_000L) {
                        runCatching { MusicCatalogSearchClient.searchDeezerArtists(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytmArtists = ytmJob.await()
                val extraArtists = deezerJob.await().take(2)
                val deduped = dedupeArtists(ytmArtists + extraArtists)
                if (deduped.isNotEmpty()) AppCacheManager.putSearchArtists(cacheKey, deduped)
                deduped
            }
            SearchPersonalizer.rankArtists(pool, cleanQuery, tasteProfile).take(24)
        }
    }

    suspend fun searchPlaylists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            val cacheKey = "ytm_playlists_v3|${cleanQuery.lowercase()}"
            val pool = AppCacheManager.getSearchPlaylists(cacheKey) ?: coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runCatching { YouTubeMusicInnerTubeClient.searchPlaylists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val deezerJob = async {
                    withTimeoutOrNull(5_000L) {
                        runCatching { MusicCatalogSearchClient.searchDeezerPlaylistsAndAlbums(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytmPl = ytmJob.await()
                val extraPl = deezerJob.await().take(2)
                val deduped = dedupePlaylists(ytmPl + extraPl)
                if (deduped.isNotEmpty()) AppCacheManager.putSearchPlaylists(cacheKey, deduped)
                deduped
            }
            SearchPersonalizer.rankPlaylists(pool, cleanQuery, tasteProfile).take(24)
        }
    }

    // --- Smart Deduplication & Relevance Scoring Helpers ---
    private fun normalizeKey(text: String): String {
        return BotBypassAudioResolver.cleanMusicTitle(text)
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun primaryArtistKey(rawArtist: String): String {
        val cleaned = BotBypassAudioResolver.cleanArtistName(rawArtist)
            .split(",", "&", " feat", " ft.", " x ", "·", "•")
            .firstOrNull()
            .orEmpty()
        return normalizeKey(cleaned)
    }

    private fun dedupeTracks(tracks: List<Track>): List<Track> {
        val byKey = LinkedHashMap<String, Track>()
        for (t in tracks) {
            val cleanTitle = normalizeKey(t.title)
            val cleanArtist = primaryArtistKey(t.artistName)
            val key = if (cleanTitle.isNotBlank() && cleanArtist.isNotBlank()) {
                "$cleanTitle|$cleanArtist"
            } else {
                t.id
            }
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = t
            } else {
                val mergedPlays = maxOf(existing.playCount, t.playCount)
                val winner = if (trackQualityScore(t) > trackQualityScore(existing)) t else existing
                val loser = if (winner === t) existing else t
                // If loser has a direct verified 320kbps Saavn stream URL and winner is catalog://,
                // attach the direct streamUrl for instant <100ms playback while keeping studio metadata!
                val bestStreamUrl = when {
                    winner.streamUrl.startsWith("https://") -> winner.streamUrl
                    loser.streamUrl.startsWith("https://") && loser.source == TrackSource.SAAVN_HD -> loser.streamUrl
                    else -> winner.streamUrl
                }
                val bestArtwork = when {
                    !winner.artworkUrl.isNullOrBlank() -> winner.artworkUrl
                    else -> loser.artworkUrl
                }
                val bestArtistName = if (winner.artistName.length < loser.artistName.length && loser.artistName.length <= 45) {
                    loser.artistName
                } else {
                    winner.artistName
                }
                byKey[key] = winner.copy(
                    playCount = mergedPlays,
                    streamUrl = bestStreamUrl,
                    artworkUrl = bestArtwork,
                    artistName = bestArtistName
                )
            }
        }
        return byKey.values.toList()
    }

    private fun trackQualityScore(t: Track): Int {
        var score = 0
        if (!t.artworkUrl.isNullOrBlank()) score += 30
        if (t.artworkUrl?.contains("1000x1000") == true || t.artworkUrl?.contains("600x600") == true || t.artworkUrl?.contains("500x500") == true) {
            score += 14
        }
        if (t.durationSeconds in 95..900) score += 42
        else if (t.durationSeconds > 900) score += 10
        else if (t.durationSeconds in 1..94) score -= 35
        when (t.source) {
            TrackSource.CATALOG_HD -> score += 26
            TrackSource.SAAVN_HD -> score += 16
            TrackSource.YOUTUBE_MUSIC -> score += 12
            TrackSource.AUDIUS -> score += 4
            else -> Unit
        }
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

    suspend fun fetchArtistDetail(
        artistId: String,
        source: TrackSource,
        pipedBaseUrl: String,
        fallbackName: String = ""
    ): Result<Pair<Artist, List<Track>>> = withContext(Dispatchers.IO) {
        runCatching {
            val primaryResult = runCatching {
                when (source) {
                    TrackSource.CATALOG_HD -> {
                        MusicCatalogSearchClient.fetchDeezerArtistDetail(artistId, fallbackName)
                    }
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
                TrackSource.CATALOG_HD -> {
                    when {
                        playlistId.startsWith("dz_album_") -> MusicCatalogSearchClient.fetchDeezerAlbumTracks(playlistId)
                        playlistId.startsWith("dz_playlist_") -> MusicCatalogSearchClient.fetchDeezerPlaylistTracks(playlistId)
                        else -> MusicCatalogSearchClient.fetchDeezerPlaylistTracks(playlistId)
                    }
                }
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
        // 1. Offline-First Playback: if downloaded on device, play local file directly with zero network!
        val offlineFile = downloadManager.getVerifiedLocalFile(track.id)
        if (offlineFile != null) {
            return@withContext ResolvedAudioStream(
                url = Uri.fromFile(offlineFile).toString(),
                resolvedVia = "Offline",
                audioCodecLabel = "OFFLINE",
                durationMs = track.durationSeconds * 1000L
            )
        }

        // 2. Direct Local Audio file
        if (track.isLocal && (track.streamUrl.startsWith("file://") || track.streamUrl.startsWith("content://"))) {
            return@withContext ResolvedAudioStream(
                url = track.streamUrl,
                resolvedVia = "Local",
                audioCodecLabel = "LOCAL",
                durationMs = track.durationSeconds * 1000L
            )
        }

        // 3. Fast Stream URL Cache (evict on recovery attempts so retries always fetch a fresh URL)
        val cacheKey = "${track.id}|${audioQuality.name}|${audioFormat.name}"
        if (attemptStage == 0) {
            AppCacheManager.getResolvedStream(cacheKey)?.let { return@withContext it }
        } else {
            AppCacheManager.evictResolvedStream(cacheKey)
        }

        val resolved = BotBypassAudioResolver.resolveStream(
            track = track,
            preferredPipedBaseUrl = pipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi,
            audioQuality = audioQuality,
            audioFormat = audioFormat,
            proxyPipedStreams = proxyPipedStreams,
            attemptStage = attemptStage
        )
        if (resolved.url.startsWith("https://")) {
            AppCacheManager.putResolvedStream(cacheKey, resolved)
        }
        resolved
    }

    suspend fun downloadTrackForOffline(
        track: Track,
        pipedBaseUrl: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        proxyPipedStreams: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val existing = downloadManager.getVerifiedLocalFile(track.id)
            if (existing != null) return@runCatching

            var resolved = BotBypassAudioResolver.resolveStream(
                track = track,
                preferredPipedBaseUrl = pipedBaseUrl,
                audiusApi = audiusApi,
                pipedApi = pipedApi,
                audioQuality = audioQuality,
                audioFormat = audioFormat,
                proxyPipedStreams = proxyPipedStreams,
                attemptStage = 0
            )
            if (resolved.audioCodecLabel.contains("HLS", ignoreCase = true) ||
                resolved.url.contains(".m3u8", ignoreCase = true) ||
                resolved.url.contains("/manifest/hls_playlist", ignoreCase = true)
            ) {
                resolved = BotBypassAudioResolver.resolveStream(
                    track = track,
                    preferredPipedBaseUrl = pipedBaseUrl,
                    audiusApi = audiusApi,
                    pipedApi = pipedApi,
                    audioQuality = audioQuality,
                    audioFormat = audioFormat,
                    proxyPipedStreams = proxyPipedStreams,
                    attemptStage = 2
                )
            }
            downloadManager.downloadTrack(track, resolved).getOrThrow()
            Unit
        }
    }

    suspend fun removeDownloadedTrack(trackId: String) = downloadManager.deleteDownload(trackId)

    suspend fun removeHistoryTrack(trackId: String) = dao.deleteHistoryTrack(trackId)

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
