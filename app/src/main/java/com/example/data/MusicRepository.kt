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
import com.example.data.remote.SoundCloudApiClient
import com.example.data.remote.YouTubeMusicInnerTubeClient
import com.example.data.remote.YouTubeVideoClient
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
import com.example.model.ResolvedVideoStream
import com.example.model.SponsorSegment
import com.example.model.StreamSourceMode
import com.example.model.Track
import com.example.model.TrackLyrics
import com.example.model.TrackSource
import com.example.model.VideoQualityPreference
import com.example.model.YouTubeVideoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val REPO_TAG = "MusicRepository"
private const val ENGINE_TIMEOUT_MS = 6_000L
private const val SECONDARY_ENGINE_TIMEOUT_MS = 3_200L
private const val SECONDARY_GRACE_MS = 1_200L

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
        runSuspendCatching {
            pipedApi.getPublicInstances()
                .mapNotNull { it.toDomain() }
                .sortedByDescending { it.uptime24h }
        }
    }

    private fun <V> createBoundedLruMap(maxEntries: Int = 32): MutableMap<String, V> =
        java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, V>(16, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean {
                    return size > maxEntries
                }
            }
        )

    private inline fun <T> runSuspendCatching(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private val ytmContinuationTokens = createBoundedLruMap<String>(32)
    private val ytmTopResultIdsCache = createBoundedLruMap<Set<String>>(32)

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
                        runSuspendCatching { YouTubeMusicInnerTubeClient.fetchSearchSuggestions(query) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val catalogJob = async {
                    withTimeoutOrNull(2_000L) {
                        runSuspendCatching { MusicCatalogSearchClient.fetchFastCatalogSuggestions(query) }.getOrDefault(emptyList())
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
        liked: List<Track> = emptyList(),
        maxSeeds: Int = 3
    ): List<Track> = withContext(Dispatchers.IO) {
        val safeMaxSeeds = maxSeeds.coerceIn(1, 3)
        val seeds = (history.take(4) + liked.take(2))
            .distinctBy { it.id }
            .filter { !it.isLocal }
            .take(safeMaxSeeds)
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
                            seed.source == TrackSource.SOUNDCLOUD || seed.id.startsWith("sc_") -> {
                                runSuspendCatching {
                                    SoundCloudApiClient.fetchRelatedTracks(seed.id, limit = 14)
                                }.getOrDefault(emptyList())
                            }
                            seed.source == TrackSource.CATALOG_HD && seed.artistId.startsWith("dz_artist_") -> {
                                runSuspendCatching {
                                    MusicCatalogSearchClient.fetchDeezerRelatedTracks(seed.artistId, seed.title)
                                }.getOrDefault(emptyList())
                            }
                            videoId.isNotBlank() -> {
                                runSuspendCatching { YouTubeMusicInnerTubeClient.fetchRelatedTracks(videoId) }.getOrDefault(emptyList())
                            }
                            else -> {
                                val artistQuery = BotBypassAudioResolver.cleanArtistName(seed.artistName)
                                    .ifBlank { seed.title }
                                runSuspendCatching { MusicCatalogSearchClient.searchDeezerTracks(artistQuery, page = 1, limit = 12) }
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
        runSuspendCatching {
            val cacheKey = "trend|${genre ?: "All"}|${time ?: "week"}"
            AppCacheManager.getTrending(cacheKey)?.let { return@runSuspendCatching it }

            val result = coroutineScope {
                val lowCpu = BotBypassAudioResolver.preferLowCpuResolution
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { SaavnApiClient.fetchTrendingTracks(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val isTopAllGenre = genre.isNullOrBlank() || genre.equals("All", ignoreCase = true) || genre.equals("Trending", ignoreCase = true)
                val audiusJob = if (!lowCpu) async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                } else null
                val scJob = if (!lowCpu) async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { SoundCloudApiClient.fetchTrendingTracks(genre = genre, limit = 15) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                } else null
                val deezerJob = if (!lowCpu && isTopAllGenre) async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { MusicCatalogSearchClient.fetchDeezerChartTracks(limit = 20) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                } else null
                val itunesJob = if (!lowCpu && isTopAllGenre) async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { MusicCatalogSearchClient.fetchItunesTopSongs(country = "IN", limit = 20) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                } else null

                val ytm = ytmJob.await()
                val saavn = if (ytm.size >= 8) {
                    withTimeoutOrNull(SECONDARY_GRACE_MS) { saavnJob.await() }.orEmpty().also { saavnJob.cancel() }
                } else {
                    saavnJob.await()
                }
                val needMoreCharts = (ytm.size + saavn.size) < 10
                val audius = when {
                    audiusJob != null -> if (!needMoreCharts) {
                        withTimeoutOrNull(450L) { audiusJob.await() }.orEmpty().also { audiusJob.cancel() }
                    } else audiusJob.await()
                    needMoreCharts -> withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { fetchAudiusTrending(genre, time) }.getOrDefault(emptyList())
                    }.orEmpty()
                    else -> emptyList()
                }
                val sc = when {
                    scJob != null -> if (!needMoreCharts) {
                        withTimeoutOrNull(300L) { scJob.await() }.orEmpty().also { scJob.cancel() }
                    } else scJob.await()
                    (ytm.size + saavn.size + audius.size) < 12 -> withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { SoundCloudApiClient.fetchTrendingTracks(genre = genre, limit = 15) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                    else -> emptyList()
                }
                val deezer = when {
                    deezerJob != null -> if (!needMoreCharts) {
                        withTimeoutOrNull(300L) { deezerJob.await() }.orEmpty().also { deezerJob.cancel() }
                    } else deezerJob.await()
                    isTopAllGenre && (ytm.size + saavn.size + audius.size + sc.size) < 12 -> withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { MusicCatalogSearchClient.fetchDeezerChartTracks(limit = 20) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                    else -> emptyList()
                }
                val itunes = when {
                    itunesJob != null -> if (!needMoreCharts) {
                        withTimeoutOrNull(300L) { itunesJob.await() }.orEmpty().also { itunesJob.cancel() }
                    } else itunesJob.await()
                    isTopAllGenre && (ytm.size + saavn.size + audius.size + sc.size + deezer.size) < 12 -> withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { MusicCatalogSearchClient.fetchItunesTopSongs(country = "IN", limit = 20) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                    else -> emptyList()
                }

                // YouTube Music first so charts & trending feel identical to YouTube Music!
                val primaryMix = interleaveAndDedupeTracks(
                    listOf(ytm, saavn, audius, deezer, itunes, sc)
                )
                if (primaryMix.isNotEmpty()) {
                    primaryMix.take(36)
                } else {
                    val localFallback = runSuspendCatching {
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
        runSuspendCatching {
            val cacheKey = "underground_all"
            AppCacheManager.getUnderground(cacheKey)?.let { return@runSuspendCatching it }

            val result = coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.fetchUndergroundTracks() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { SaavnApiClient.fetchUndergroundTracks() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            val host = audiusHost()
                            audiusApi.getUndergroundTrending("$host/v1/tracks/trending/underground", limit = 14)
                                .data.orEmpty().mapNotNull { it.toDomain(host) }
                                .filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val scJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            SoundCloudApiClient.fetchTrendingTracks(genre = "Electronic", kind = "trending", limit = 14)
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytm = ytmJob.await()
                val saavn = if (ytm.size >= 8) {
                    withTimeoutOrNull(SECONDARY_GRACE_MS) { saavnJob.await() }.orEmpty().also { saavnJob.cancel() }
                } else {
                    saavnJob.await()
                }
                val audius = if (ytm.size + saavn.size >= 10) {
                    withTimeoutOrNull(450L) { audiusJob.await() }.orEmpty().also { audiusJob.cancel() }
                } else {
                    audiusJob.await()
                }
                val sc = if (ytm.size + saavn.size >= 12) {
                    withTimeoutOrNull(450L) { scJob.await() }.orEmpty().also { scJob.cancel() }
                } else {
                    scJob.await()
                }

                val blended = interleaveAndDedupeTracks(listOf(ytm, saavn, sc, audius))
                blended.ifEmpty {
                    runSuspendCatching { LibreTubeLocalExtractor.fetchUndergroundTracks() }.getOrDefault(emptyList())
                }.take(24)
            }
            AppCacheManager.putUnderground(cacheKey, result)
            result
        }
    }

    /**
     * Fetches a smart cross-engine Vibe Quick-Mix (e.g., Focus & Lo-Fi, Workout Boost, Late Night Chill)
     * blending YouTube Music, JioSaavn studio tracks, and SoundCloud open mixes with fast LRU caching.
     */
    suspend fun fetchVibeMixTracks(
        vibeId: String,
        queryHint: String,
        scGenreHint: String? = null
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val cleanVibe = vibeId.trim()
            val cacheKey = "vibe_mix_v1|$cleanVibe"
            AppCacheManager.getSearchTracks(cacheKey)?.let { return@runSuspendCatching it }

            val mixed = coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            YouTubeMusicInnerTubeClient.searchTracksPage(
                                query = queryHint,
                                requireFullLength = true
                            )?.tracks.orEmpty()
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            SaavnApiClient.searchTracks(
                                query = queryHint,
                                genreLabel = cleanVibe,
                                requireFullLength = true,
                                count = 12
                            )
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val scJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            if (!scGenreHint.isNullOrBlank()) {
                                SoundCloudApiClient.fetchTrendingTracks(genre = scGenreHint, kind = "top", limit = 12)
                            } else {
                                SoundCloudApiClient.searchTracks(query = queryHint, limit = 12, requireFullLength = true)
                            }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytm = ytmJob.await()
                val saavn = withTimeoutOrNull(SECONDARY_GRACE_MS) { saavnJob.await() }.orEmpty()
                val sc = withTimeoutOrNull(SECONDARY_GRACE_MS) { scJob.await() }.orEmpty()
                interleaveAndDedupeTracks(listOf(ytm, saavn, sc)).take(20)
            }
            if (mixed.isNotEmpty()) {
                AppCacheManager.putSearchTracks(cacheKey, mixed)
            }
            mixed
        }
    }

    suspend fun fetchTrendingPlaylists(sourceMode: StreamSourceMode, time: String = "week"): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val cacheKey = "pl_feed|$time"
            AppCacheManager.getPlaylistsFeed(cacheKey)?.let { return@runSuspendCatching it }

            val result = coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { SaavnApiClient.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val audiusJob = async {
                    withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                        runSuspendCatching {
                            val host = audiusHost()
                            audiusApi.getTrendingPlaylists("$host/v1/playlists/trending", time = time, limit = 12)
                                .data.orEmpty().mapNotNull { it.toDomain() }
                        }.getOrDefault(emptyList())
                    }.orEmpty()
                }

                val ytm = ytmJob.await()
                val saavn = if (ytm.size >= 6) {
                    withTimeoutOrNull(SECONDARY_GRACE_MS) { saavnJob.await() }.orEmpty().also { saavnJob.cancel() }
                } else {
                    saavnJob.await()
                }
                val audius = if (ytm.size + saavn.size >= 8) {
                    withTimeoutOrNull(450L) { audiusJob.await() }.orEmpty().also { audiusJob.cancel() }
                } else {
                    audiusJob.await()
                }

                val blended = interleaveAndDedupePlaylists(listOf(ytm, saavn, audius))
                blended.ifEmpty {
                    runSuspendCatching { LibreTubeLocalExtractor.fetchTrendingPlaylists() }.getOrDefault(emptyList())
                }.take(18)
            }
            AppCacheManager.putPlaylistsFeed(cacheKey, result)
            result
        }
    }

    // =========================================================================
    // Exact YouTube Music Search (Same-to-Same Order as YouTube Music!):
    //   PRIMARY = YouTube Music Top Result + Songs Shelf + Songs Tab + Continuation
    //   EXTRAS  = JioSaavn / iTunes / Deezer ONLY for the last 1 to 2 unique songs!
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
        runSuspendCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runSuspendCatching RankedSearchResult(emptyList(), emptySet())

            val region = YouTubeMusicInnerTubeClient.activeRegionCode()
            val normQueryKey = cleanQuery.lowercase()
            val ytmCacheKey = "ytm_exact_v5|$region|$normQueryKey|p$page"
            val bonusCacheKey = "bonus_other_v5|$region|$normQueryKey|p$page"

            val cachedYtm = AppCacheManager.getSearchTracks(ytmCacheKey)
            val cachedBonus = AppCacheManager.getSearchTracks(bonusCacheKey)

            val (ytmPool, otherPool) = if (cachedYtm != null) {
                cachedYtm to cachedBonus.orEmpty()
            } else {
                val fetchedPair = coroutineScope {
                    val ytmJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            if (page <= 1) {
                                // Run YouTube Music's EXACT Top Search (Top Result card + Songs shelf + Videos shelf)
                                // AND official Songs tab (PARAM_SONGS + continuation pagination) in parallel!
                                val exactTopJob = async {
                                    runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchExactYouTubeMusic(cleanQuery)
                                    }.getOrNull()
                                }
                                val songsPageJob = async {
                                    runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = cleanQuery,
                                            requireFullLength = false,
                                            continuationToken = null
                                        )
                                    }.getOrNull()
                                }

                                val exactTop = exactTopJob.await()
                                var songsRes = songsPageJob.await()

                                // If hardcoded Songs param returned empty, retry with YouTube Music's live Songs chip param!
                                if (songsRes?.tracks.isNullOrEmpty() && !exactTop?.songsChipParams.isNullOrBlank()) {
                                    songsRes = runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = cleanQuery,
                                            requireFullLength = false,
                                            continuationToken = null,
                                            customParams = exactTop.songsChipParams
                                        )
                                    }.getOrNull()
                                }

                                songsRes?.nextContinuationToken?.let { token ->
                                    ytmContinuationTokens["$normQueryKey|p2"] = token
                                }

                                val topIds = exactTop?.topResultTracks.orEmpty().map { it.id }.toSet()
                                if (topIds.isNotEmpty()) {
                                    ytmTopResultIdsCache[normQueryKey] = topIds
                                }

                                // Preserve YouTube Music's EXACT display order (same to same as YouTube Music!):
                                // 1. Literal Top Result Song/Video (+ embedded Artist/Album top songs)
                                // 2. "Songs" shelf from YouTube Music Top Search
                                // 3. Full "Songs" tab list from YouTube Music
                                // 4. "Videos" shelf from YouTube Music Top Search
                                val exactOrdered = dedupePreservingFirstOrder(
                                    exactTop?.topResultTracks.orEmpty() +
                                        exactTop?.songsShelfTracks.orEmpty() +
                                        songsRes?.tracks.orEmpty() +
                                        exactTop?.videosShelfTracks.orEmpty()
                                )

                                if (exactOrdered.size < 6) {
                                    val videoFallback = runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchVideoTracks(
                                            query = cleanQuery,
                                            customParams = exactTop?.videosChipParams
                                        )
                                    }.getOrDefault(emptyList())
                                    dedupePreservingFirstOrder(exactOrdered + videoFallback)
                                } else {
                                    exactOrdered
                                }
                            } else {
                                val token = ytmContinuationTokens["$normQueryKey|p$page"]
                                val nextRes = if (!token.isNullOrBlank()) {
                                    runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = cleanQuery,
                                            requireFullLength = false,
                                            continuationToken = token
                                        )
                                    }.getOrNull()
                                } else {
                                    val expandedQuery = when (page) {
                                        2 -> "$cleanQuery full song"
                                        3 -> "$cleanQuery official audio"
                                        else -> "$cleanQuery music"
                                    }
                                    runSuspendCatching {
                                        YouTubeMusicInnerTubeClient.searchTracksPage(
                                            query = expandedQuery,
                                            requireFullLength = false,
                                            continuationToken = null
                                        )
                                    }.getOrNull()
                                }
                                nextRes?.nextContinuationToken?.let { nextTok ->
                                    ytmContinuationTokens["$normQueryKey|p${page + 1}"] = nextTok
                                }
                                dedupePreservingFirstOrder(nextRes?.tracks.orEmpty())
                            }
                        }.orEmpty()
                    }

                    // Other APIs (India-first JioSaavn + Apple Music + Deezer + SoundCloud) fetched lightly ONLY for 1-2 bonus songs
                    val otherJob = async {
                        withTimeoutOrNull(SECONDARY_ENGINE_TIMEOUT_MS) {
                            val saavnJob = async {
                                runSuspendCatching {
                                    SaavnApiClient.searchTracks(
                                        query = cleanQuery,
                                        requireFullLength = true,
                                        page = page,
                                        count = 10
                                    )
                                }.getOrDefault(emptyList())
                            }
                            val itunesJob = async {
                                if (page == 1) {
                                    runSuspendCatching {
                                        MusicCatalogSearchClient.searchItunesTracks(cleanQuery, limit = 6, country = region)
                                    }.getOrDefault(emptyList())
                                } else emptyList()
                            }
                            val dzJob = async {
                                runSuspendCatching {
                                    MusicCatalogSearchClient.searchDeezerTracks(cleanQuery, page = page, limit = 6)
                                }.getOrDefault(emptyList())
                            }
                            val scJob = async {
                                runSuspendCatching {
                                    SoundCloudApiClient.searchTracks(cleanQuery, page = page, limit = 8, requireFullLength = true)
                                }.getOrDefault(emptyList())
                            }
                            dedupeTracks(saavnJob.await() + itunesJob.await() + dzJob.await() + scJob.await())
                                .filter { it.durationSeconds == 0 || it.durationSeconds >= 100 }
                        }.orEmpty()
                    }

                    val ytmPrimary = ytmJob.await()
                    val bonusOther = if (ytmPrimary.size >= 6) {
                        withTimeoutOrNull(SECONDARY_GRACE_MS) { otherJob.await() }.orEmpty().also { otherJob.cancel() }
                    } else {
                        otherJob.await()
                    }
                    ytmPrimary to bonusOther
                }
                if (fetchedPair.first.isNotEmpty()) AppCacheManager.putSearchTracks(ytmCacheKey, fetchedPair.first)
                if (fetchedPair.second.isNotEmpty()) AppCacheManager.putSearchTracks(bonusCacheKey, fetchedPair.second)
                fetchedPair
            }

            // Pick ONLY 1 to 2 unique bonus songs from the other APIs (not already in YouTube Music results)
            val primaryKeys = ytmPool.map {
                SearchPersonalizer.normalizeTrackKey(it.title, it.artistName)
            }.filter { it.isNotBlank() }.toSet()
            val primaryIds = ytmPool.map { it.id }.toSet()

            val uniqueOther = otherPool.filter { candidate ->
                candidate.id !in primaryIds &&
                    SearchPersonalizer.normalizeTrackKey(candidate.title, candidate.artistName) !in primaryKeys
            }
            val rankedOther = SearchPersonalizer.rankTracks(
                tracks = uniqueOther,
                query = cleanQuery,
                tasteProfile = tasteProfile
            )

            // Graceful fallback ONLY if YouTube Music returned empty on a blocked network
            if (ytmPool.isEmpty()) {
                return@runSuspendCatching rankedOther
            }

            // Keep YouTube Music's EXACT same-to-same order (ZERO scrambling!), and gently tag tracks
            // that match the user's personal history/likes/follows for the subtle personal badge.
            val ytmPersonalizedIds = HashSet<String>()
            if (tasteProfile.hasPersonalData) {
                for (t in ytmPool) {
                    val tKey = SearchPersonalizer.normalizeTrackKey(t.title, t.artistName)
                    val pArtist = SearchPersonalizer.primaryArtistKey(t.artistName)
                    val isPersonal = t.id in tasteProfile.likedTrackIds ||
                        tKey in tasteProfile.likedTrackKeys ||
                        t.id in tasteProfile.downloadedTrackIds ||
                        tKey in tasteProfile.downloadedTrackKeys ||
                        (tasteProfile.historyTrackRecency[t.id] ?: 0.0) > 0.0 ||
                        (tasteProfile.historyTrackRecency[tKey] ?: 0.0) > 0.0 ||
                        (t.artistId.isNotBlank() && t.artistId in tasteProfile.subscribedArtistIds) ||
                        (tasteProfile.artistAffinity[pArtist] ?: 0.0) >= 3.0
                    if (isPersonal) ytmPersonalizedIds.add(t.id)
                }
            }

            val bonusCount = if (ytmPool.size >= 4) 2 else 1
            val bonusOneToTwo = rankedOther.tracks.take(bonusCount)
            val bonusIds = bonusOneToTwo.map { it.id }.toSet()

            // Place the 1-2 extra songs at the end of the initial 10-track batch (positions 9-10)
            // while positions 1-8 (and Load More batches) match YouTube Music's EXACT order!
            val finalOrderedTracks = if (page <= 1 && ytmPool.size > 8 && bonusOneToTwo.isNotEmpty()) {
                val headPrimary = ytmPool.take(10 - bonusOneToTwo.size)
                val tailPrimary = ytmPool.drop(10 - bonusOneToTwo.size)
                headPrimary + bonusOneToTwo + tailPrimary
            } else {
                ytmPool + bonusOneToTwo
            }

            val combinedPersonalizedIds = ytmPersonalizedIds +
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
        runSuspendCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runSuspendCatching emptyList()

            val region = YouTubeMusicInnerTubeClient.activeRegionCode()
            val cacheKey = "ytm_artists_v5|$region|${cleanQuery.lowercase()}"
            val cached = AppCacheManager.getSearchArtists(cacheKey)
            if (cached != null) return@runSuspendCatching cached.take(24)

            val (ytmArtists, extraArtists) = coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.searchArtists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { SaavnApiClient.searchArtists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val deezerJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { MusicCatalogSearchClient.searchDeezerArtists(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }
                val scJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { SoundCloudApiClient.searchArtists(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }

                ytmJob.await() to dedupeArtists(saavnJob.await() + deezerJob.await() + scJob.await())
            }

            // Preserve YouTube Music's exact artist order first, with up to 2 unique bonus artists at the end
            val finalArtists = if (ytmArtists.isNotEmpty()) {
                dedupeArtists(ytmArtists + extraArtists.take(2))
            } else {
                SearchPersonalizer.rankArtists(extraArtists, cleanQuery, tasteProfile)
            }
            if (finalArtists.isNotEmpty()) AppCacheManager.putSearchArtists(cacheKey, finalArtists)
            finalArtists.take(24)
        }
    }

    suspend fun searchPlaylists(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String,
        tasteProfile: SearchTasteProfile = SearchTasteProfile()
    ): Result<List<RemotePlaylist>> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runSuspendCatching emptyList()

            val region = YouTubeMusicInnerTubeClient.activeRegionCode()
            val cacheKey = "ytm_playlists_v5|$region|${cleanQuery.lowercase()}"
            val cached = AppCacheManager.getSearchPlaylists(cacheKey)
            if (cached != null) return@runSuspendCatching cached.take(24)

            val (ytmPl, extraPl) = coroutineScope {
                val ytmJob = async {
                    withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.searchPlaylists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val saavnJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { SaavnApiClient.searchPlaylists(cleanQuery) }.getOrDefault(emptyList())
                    }.orEmpty()
                }
                val deezerJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { MusicCatalogSearchClient.searchDeezerPlaylistsAndAlbums(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }
                val scJob = async {
                    withTimeoutOrNull(4_500L) {
                        runSuspendCatching { SoundCloudApiClient.searchPlaylists(cleanQuery, limit = 4) }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }

                ytmJob.await() to dedupePlaylists(saavnJob.await() + deezerJob.await() + scJob.await())
            }

            // Preserve YouTube Music's exact playlist order first, with up to 2 unique bonus playlists at the end
            val finalPlaylists = if (ytmPl.isNotEmpty()) {
                dedupePlaylists(ytmPl + extraPl.take(2))
            } else {
                SearchPersonalizer.rankPlaylists(extraPl, cleanQuery, tasteProfile)
            }
            if (finalPlaylists.isNotEmpty()) AppCacheManager.putSearchPlaylists(cacheKey, finalPlaylists)
            finalPlaylists.take(24)
        }
    }

    // --- Smart Deduplication & Relevance Scoring Helpers ---
    private fun normalizeKey(text: String): String {
        return BotBypassAudioResolver.cleanMusicTitle(text)
            .lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
    }

    private fun primaryArtistKey(rawArtist: String): String {
        val cleaned = BotBypassAudioResolver.cleanArtistName(rawArtist)
            .split(",", "&", " feat", " ft.", " x ", "·", "•")
            .firstOrNull()
            .orEmpty()
        return normalizeKey(cleaned)
    }

    /**
     * Strictly preserves the FIRST occurrence order (used for YouTube Music exact results so
     * Top Result + Songs Shelf + Songs Tab stay same-to-same without replacing earlier entries).
     */
    private fun dedupePreservingFirstOrder(tracks: List<Track>): List<Track> {
        val seenIds = HashSet<String>(tracks.size)
        val seenKeys = HashSet<String>(tracks.size)
        val out = ArrayList<Track>(tracks.size)
        for (t in tracks) {
            if (!seenIds.add(t.id)) continue
            val cleanTitle = normalizeKey(t.title)
            val cleanArtist = primaryArtistKey(t.artistName)
            val key = if (cleanTitle.isNotBlank() && cleanArtist.isNotBlank()) "$cleanTitle|$cleanArtist" else t.id
            if (seenKeys.add(key)) {
                out.add(t)
            }
        }
        return out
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
            TrackSource.YOUTUBE_MUSIC -> score += 32
            TrackSource.CATALOG_HD -> score += 22
            TrackSource.SAAVN_HD -> score += 16
            TrackSource.SOUNDCLOUD -> score += 10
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
            val key = BotBypassAudioResolver.cleanArtistName(a.name).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
                .ifBlank { a.id }
            val existing = byKey[key]
            if (existing == null ||
                (!a.avatarUrl.isNullOrBlank() && existing.avatarUrl.isNullOrBlank())
            ) {
                byKey[key] = a
            }
        }
        return byKey.values.toList()
    }

    private fun dedupePlaylists(playlists: List<RemotePlaylist>): List<RemotePlaylist> {
        val byKey = LinkedHashMap<String, RemotePlaylist>()
        for (p in playlists) {
            val key = p.name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "").ifBlank { p.id }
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
        runSuspendCatching {
            val primaryResult = runSuspendCatching {
                when (source) {
                    TrackSource.CATALOG_HD -> {
                        MusicCatalogSearchClient.fetchDeezerArtistDetail(artistId, fallbackName)
                    }
                    TrackSource.YOUTUBE_MUSIC -> {
                        runSuspendCatching { YouTubeMusicInnerTubeClient.fetchArtistDetail(artistId, fallbackName) }
                            .getOrElse { LibreTubeLocalExtractor.fetchArtistDetail(artistId) }
                    }
                    TrackSource.SAAVN_HD -> SaavnApiClient.fetchArtistDetail(artistId)
                    TrackSource.LIBRETUBE_LOCAL -> {
                        runSuspendCatching { LibreTubeLocalExtractor.fetchArtistDetail(artistId) }
                            .getOrElse {
                                runSuspendCatching { YouTubeMusicInnerTubeClient.fetchArtistDetail(artistId, fallbackName) }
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
                        runSuspendCatching {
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
                    TrackSource.SOUNDCLOUD -> SoundCloudApiClient.fetchArtistDetail(artistId, fallbackName)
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
                return@runSuspendCatching primaryResult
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
        runSuspendCatching {
            when (source) {
                TrackSource.CATALOG_HD -> {
                    when {
                        playlistId.startsWith("dz_album_") -> MusicCatalogSearchClient.fetchDeezerAlbumTracks(playlistId)
                        playlistId.startsWith("dz_playlist_") -> MusicCatalogSearchClient.fetchDeezerPlaylistTracks(playlistId)
                        else -> MusicCatalogSearchClient.fetchDeezerPlaylistTracks(playlistId)
                    }
                }
                TrackSource.YOUTUBE_MUSIC -> {
                    runSuspendCatching { YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runSuspendCatching { LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId) }.getOrDefault(emptyList()) }
                }
                TrackSource.SAAVN_HD -> SaavnApiClient.fetchPlaylistTracks(playlistId)
                TrackSource.LIBRETUBE_LOCAL -> {
                    runSuspendCatching { LibreTubeLocalExtractor.fetchPlaylistTracks(playlistId) }
                        .getOrDefault(emptyList())
                        .ifEmpty { runSuspendCatching { YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId) }.getOrDefault(emptyList()) }
                }
                TrackSource.PIPED -> {
                    val base = pipedBaseUrl.trimEnd('/')
                    runSuspendCatching {
                        pipedApi.getPlaylist("$base/playlists/$playlistId")
                            .relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }
                    }.getOrElse {
                        YouTubeMusicInnerTubeClient.fetchPlaylistTracks(playlistId)
                    }
                }
                TrackSource.SOUNDCLOUD -> SoundCloudApiClient.fetchPlaylistTracks(playlistId)
                TrackSource.AUDIUS, TrackSource.LOCAL -> {
                    val host = audiusHost()
                    audiusApi.getPlaylistTracks("$host/v1/playlists/$playlistId/tracks")
                        .data.orEmpty().mapNotNull { it.toDomain(host) }
                }
            }
        }
    }

    fun prefetchTrackStream(
        track: Track,
        pipedBaseUrl: String,
        audioQuality: AudioQualityPreference = AudioQualityPreference.AUTO,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        isDownloaded: Boolean = false,
        allowHeavyFallback: Boolean = true
    ) {
        if (isDownloaded || track.isLocal || track.source == TrackSource.LOCAL) return
        val effectiveQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
        val cacheKey = "v2|${track.id}|${effectiveQuality.name}|${audioFormat.name}"
        if (AppCacheManager.getResolvedStream(cacheKey) != null) return
        BotBypassAudioResolver.prefetchStream(
            track = track,
            preferredPipedBaseUrl = pipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi,
            audioQuality = effectiveQuality,
            audioFormat = audioFormat,
            proxyPipedStreams = proxyPipedStreams,
            allowHeavyFallback = allowHeavyFallback
        )
    }

    suspend fun resolvePlayableStreamUrl(
        track: Track,
        pipedBaseUrl: String,
        audioQuality: AudioQualityPreference = AudioQualityPreference.AUTO,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        attemptStage: Int = 0
    ): ResolvedAudioStream = withContext(Dispatchers.IO) {
        // 1. Offline-First Playback: if downloaded on device, play local file directly with zero network!
        val offlineFile = downloadManager.getVerifiedLocalFile(track.id)
        if (offlineFile != null) {
            val localArt = downloadManager.getVerifiedLocalArtworkUri(track.id)
            return@withContext ResolvedAudioStream(
                url = Uri.fromFile(offlineFile).toString(),
                resolvedVia = "Offline",
                audioCodecLabel = "OFFLINE",
                durationMs = track.durationSeconds * 1000L,
                localArtworkUri = localArt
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
        val effectiveQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
        val cacheKey = "v2|${track.id}|${effectiveQuality.name}|${audioFormat.name}"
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
            audioQuality = effectiveQuality,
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
        runSuspendCatching {
            val existing = downloadManager.getVerifiedLocalFile(track.id)
            if (existing != null) {
                downloadManager.ensureCoverArtCached(track)
                return@runSuspendCatching
            }

            downloadManager.downloadTrackResilient(
                track = track,
                resolveCandidates = {
                    val fastCached = BotBypassAudioResolver.findFastCachedDownloadCandidate(track, audioFormat)
                    if (fastCached.isNotEmpty()) {
                        fastCached
                    } else {
                        BotBypassAudioResolver.resolveDownloadCandidates(
                            track = track,
                            preferredPipedBaseUrl = pipedBaseUrl,
                            audiusApi = audiusApi,
                            pipedApi = pipedApi,
                            audioQuality = audioQuality,
                            audioFormat = audioFormat,
                            proxyPipedStreams = proxyPipedStreams
                        )
                    }
                },
                resolveFallbackCandidates = {
                    val vid = BotBypassAudioResolver.extractVideoId(track)
                    BotBypassAudioResolver.evictCachedTrackStream(track.id, vid)
                    com.example.data.local.AppCacheManager.evictResolvedStreamsForTrack(track.id)
                    BotBypassAudioResolver.resolveDownloadCandidates(
                        track = track,
                        preferredPipedBaseUrl = pipedBaseUrl,
                        audiusApi = audiusApi,
                        pipedApi = pipedApi,
                        audioQuality = audioQuality,
                        audioFormat = audioFormat,
                        proxyPipedStreams = proxyPipedStreams
                    )
                }
            ).getOrThrow()
            Unit
        }
    }

    suspend fun backfillMissingDownloadCovers() = downloadManager.backfillMissingCoverArt()

    suspend fun removeDownloadedTrack(trackId: String) = downloadManager.deleteDownload(trackId)

    suspend fun removeHistoryTrack(trackId: String) = dao.deleteHistoryTrack(trackId)

    suspend fun fetchSponsorBlockSegments(track: Track): List<SponsorSegment> = withContext(Dispatchers.IO) {
        val videoId = BotBypassAudioResolver.extractVideoId(track)
        if (videoId.isBlank()) return@withContext emptyList()
        LibreTubeAuxiliaryApi.fetchSponsorBlockSegments(videoId)
    }

    suspend fun fetchTrackLyrics(track: Track): TrackLyrics? = withContext(Dispatchers.IO) {
        LibreTubeAuxiliaryApi.fetchLyrics(track.title, track.artistName, track.durationSeconds, trackId = track.id)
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

    suspend fun searchYouTubeVideos(
        query: String,
        pipedBaseUrl: String
    ): Result<List<YouTubeVideoItem>> = withContext(Dispatchers.IO) {
        runSuspendCatching {
            YouTubeVideoClient.searchVideosOnly(
                query = query,
                pipedApi = pipedApi,
                pipedBaseUrl = pipedBaseUrl
            )
        }
    }

    suspend fun fetchGeneralYouTubeSuggestions(query: String): List<SearchSuggestionItem> = withContext(Dispatchers.IO) {
        val raw = YouTubeVideoClient.fetchGeneralYouTubeSuggestions(query)
        raw.map { text ->
            SearchSuggestionItem(
                text = text,
                kind = SuggestionKind.CATALOG,
                subtitle = "YouTube"
            )
        }
    }

    suspend fun resolveYouTubeVideoStream(
        videoId: String,
        pipedBaseUrl: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? = withContext(Dispatchers.IO) {
        YouTubeVideoClient.resolveVideoStream(
            videoId = videoId,
            pipedApi = pipedApi,
            pipedBaseUrl = pipedBaseUrl,
            videoQuality = videoQuality
        )
    }

    suspend fun resolveVideoStreamForTrack(
        track: Track,
        pipedBaseUrl: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? = withContext(Dispatchers.IO) {
        if (track.isLocal) return@withContext null
        val videoId = BotBypassAudioResolver.lookupVideoIdForTrack(track)
        if (videoId.isBlank()) return@withContext null
        YouTubeVideoClient.resolveVideoStream(
            videoId = videoId,
            pipedApi = pipedApi,
            pipedBaseUrl = pipedBaseUrl,
            videoQuality = videoQuality
        )
    }

    suspend fun testPipedInstance(pipedBaseUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        runSuspendCatching {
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
        dao.insertHistoryAndPrune(track.toHistoryEntity())
    }

    suspend fun clearListenHistory() = dao.clearListenHistory()

    suspend fun createPlaylist(name: String, description: String = ""): Long {
        return dao.insertLocalPlaylist(LocalPlaylistEntity(name = name.trim(), description = description.trim()))
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String) {
        dao.renameLocalPlaylist(playlistId, newName.trim())
    }

    suspend fun deletePlaylist(playlistId: Long) {
        dao.deletePlaylistAndTracks(playlistId)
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
        dao.deleteSubscriptionGroupAndClearArtists(name)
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
            dao.insertSearchQueryAndPrune(SearchHistoryEntity(query = clean))
        }
    }

    suspend fun deleteSearchQuery(query: String) = dao.deleteSearchQuery(query)
    suspend fun clearSearchHistory() = dao.clearSearchHistory()

    suspend fun importLocalAudioUris(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        val imported = mutableListOf<LocalAudioTrackEntity>()
        for (uri in uris) {
            runSuspendCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            var title = queryDisplayName(uri)?.substringBeforeLast(".") ?: "Local Audio"
            var artist = "Local Device"
            var durationSec = 0

            val retriever = MediaMetadataRetriever()
            runSuspendCatching {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { title = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.takeIf { it.isNotBlank() }?.let { artist = it }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.let { durationSec = (it / 1000L).toInt() }
            }
            runSuspendCatching { retriever.release() }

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
        return runSuspendCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }
}
