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

    // --- Live YouTube Autocomplete Suggestions (with instant cache) ---
    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val key = query.trim().lowercase()
        if (key.length < 2) return@withContext emptyList()
        AppCacheManager.getSuggestions(key)?.let { return@withContext it }
        val fetched = withTimeoutOrNull(2_500L) {
            YouTubeMusicInnerTubeClient.fetchSearchSuggestions(query)
        }.orEmpty()
        if (fetched.isNotEmpty()) AppCacheManager.putSuggestions(key, fetched)
        fetched
    }

    // =========================================================================
    // YouTube-First Music Fetching + Personalized History Recommendations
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
                        if (videoId.isNotBlank()) {
                            runCatching { YouTubeMusicInnerTubeClient.fetchRelatedTracks(videoId) }.getOrDefault(emptyList())
                        } else {
                            val artistQuery = BotBypassAudioResolver.cleanArtistName(seed.artistName)
                                .ifBlank { seed.title }
                            runCatching { YouTubeMusicInnerTubeClient.searchPopularTracks("$artistQuery popular songs") }
                                .getOrDefault(emptyList())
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
    // YouTube-Identical Search Engine (Cached + Popular-First + Pagination)
    // =========================================================================
    suspend fun searchTracks(
        query: String,
        sourceMode: StreamSourceMode,
        pipedBaseUrl: String
    ): Result<List<Track>> = searchTracksPage(query = query, page = 1)

    suspend fun searchTracksPage(
        query: String,
        page: Int = 1
    ): Result<List<Track>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@runCatching emptyList()

            val cacheKey = "search|${cleanQuery.lowercase()}|p$page"
            AppCacheManager.getSearchTracks(cacheKey)?.let { return@runCatching it }

            val ranked = if (page <= 1) {
                coroutineScope {
                    // Primary spine: YouTube Music Popular Top Search + YouTube Native Search + YTM Songs
                    val ytmTopJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            runCatching { YouTubeMusicInnerTubeClient.searchPopularTracks(cleanQuery) }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                    val ytNativeJob = async {
                        withTimeoutOrNull(5_500L) {
                            runCatching { LibreTubeLocalExtractor.searchTracks(cleanQuery) }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                    val ytmSongsJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            runCatching { YouTubeMusicInnerTubeClient.searchTracks(cleanQuery) }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                    val saavnJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            runCatching { SaavnApiClient.searchTracks(cleanQuery, page = 1, count = 15) }.getOrDefault(emptyList())
                        }.orEmpty()
                    }

                    val ytmTop = ytmTopJob.await()
                    val ytNative = ytNativeJob.await()
                    val ytmSongs = ytmSongsJob.await()
                    val saavn = saavnJob.await()

                    val nativeRankById = HashMap<String, Int>(ytmTop.size + ytNative.size + ytmSongs.size + saavn.size)
                    val topPopularIds = HashSet<String>(ytmTop.size + ytNative.size)
                    ytmTop.forEachIndexed { idx, t ->
                        topPopularIds.add(t.id)
                        nativeRankById[t.id] = idx
                    }
                    ytNative.take(12).forEachIndexed { idx, t ->
                        topPopularIds.add(t.id)
                        nativeRankById.putIfAbsent(t.id, idx + 1)
                    }
                    ytmSongs.forEachIndexed { idx, t ->
                        nativeRankById.putIfAbsent(t.id, idx + 3)
                    }
                    saavn.forEachIndexed { idx, t ->
                        nativeRankById.putIfAbsent(t.id, idx + 1)
                    }

                    val anchorArtistKey = detectAnchorArtistKey(cleanQuery, ytmTop.ifEmpty { ytNative }, saavn)

                    val combined = ytmTop + ytNative + saavn + ytmSongs
                    val deduped = dedupeTracks(combined)
                    rankTracksByRelevance(
                        tracks = deduped,
                        query = cleanQuery,
                        strictFilter = false,
                        nativeRankById = nativeRankById,
                        topPopularIds = topPopularIds,
                        anchorArtistKey = anchorArtistKey
                    )
                }
            } else {
                coroutineScope {
                    val saavnNextJob = async {
                        withTimeoutOrNull(ENGINE_TIMEOUT_MS) {
                            runCatching {
                                SaavnApiClient.searchTracks(cleanQuery, page = page, count = 15)
                            }.getOrDefault(emptyList())
                        }.orEmpty()
                    }
                    val ytmRelatedJob = async {
                        if (page == 2) {
                            withTimeoutOrNull(5_500L) {
                                runCatching {
                                    YouTubeMusicInnerTubeClient.searchPopularTracks("$cleanQuery songs")
                                }.getOrDefault(emptyList())
                            }.orEmpty()
                        } else emptyList()
                    }
                    val saavnNext = saavnNextJob.await()
                    val ytmExtra = ytmRelatedJob.await()
                    val nativeRankById = HashMap<String, Int>(saavnNext.size + ytmExtra.size)
                    ytmExtra.forEachIndexed { idx, t -> nativeRankById[t.id] = idx }
                    saavnNext.forEachIndexed { idx, t -> nativeRankById.putIfAbsent(t.id, idx + 2) }

                    val combined = ytmExtra + saavnNext
                    val deduped = dedupeTracks(combined)
                    rankTracksByRelevance(
                        tracks = deduped,
                        query = cleanQuery,
                        strictFilter = false,
                        nativeRankById = nativeRankById
                    )
                }
            }

            if (ranked.isNotEmpty()) AppCacheManager.putSearchTracks(cacheKey, ranked)
            ranked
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
                byKey[key] = if (winner.playCount < mergedPlays) winner.copy(playCount = mergedPlays) else winner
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
        if (t.playCount >= 1_000_000L) score += 28
        else if (t.playCount >= 100_000L) score += 12
        if (t.source == TrackSource.SAAVN_HD && t.playCount >= 100_000L) score += 16
        else if (t.source == TrackSource.YOUTUBE_MUSIC) score += 14
        else if (t.source == TrackSource.SAAVN_HD) score += 6
        else if (t.source == TrackSource.AUDIUS) score += 4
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

    private val unwantedVariantTerms = listOf(
        "nightcore", "slowed", "reverb", "sped up", "speed up", "8d", "karaoke",
        "ringtone", "tribute", "chipmunk", "bass boosted", "jukebox", "nonstop",
        "mashup", "whatsapp status", "instrumental", "cover", "lofi", "lo-fi", "remix"
    )

    private val coreBracketStripRegex = Regex("""[\(\[\{][^)\]\}]*[\)\]\}]""")

    private fun normalizeSearchText(text: String): String {
        return text.lowercase()
            .replace("'", "")
            .replace("’", "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }

    private fun detectAnchorArtistKey(
        query: String,
        ytmTop: List<Track>,
        saavn: List<Track>
    ): String {
        val qNorm = normalizeSearchText(query)
        val topSaavnHit = saavn.firstOrNull { it.playCount >= 5_000_000L && normalizeSearchText(it.title).contains(qNorm) }
        val topYtmHit = ytmTop.firstOrNull { normalizeSearchText(it.title).contains(qNorm) } ?: ytmTop.firstOrNull()
        val chosen = when {
            topSaavnHit != null && (topYtmHit == null || topSaavnHit.playCount > topYtmHit.playCount) -> topSaavnHit
            topYtmHit != null -> topYtmHit
            else -> topSaavnHit
        }
        return chosen?.let { primaryArtistKey(it.artistName) }.orEmpty()
    }

    private fun rankTracksByRelevance(
        tracks: List<Track>,
        query: String,
        strictFilter: Boolean = true,
        nativeRankById: Map<String, Int> = emptyMap(),
        topPopularIds: Set<String> = emptySet(),
        anchorArtistKey: String = ""
    ): List<Track> {
        val qNorm = normalizeSearchText(query)
        val qTokens = qNorm.split(" ").filter { it.length >= 2 }
        val userAskedVariants = unwantedVariantTerms.filter { qNorm.contains(it.replace("-", " ")) }

        val scored = tracks.map { t ->
            val rawLower = t.title.lowercase()
            val cleanedTitle = BotBypassAudioResolver.cleanMusicTitle(t.title)
            val coreTitle = normalizeSearchText(cleanedTitle.replace(coreBracketStripRegex, " ").ifBlank { cleanedTitle })
            val fullTitleNorm = normalizeSearchText(cleanedTitle)
            val artistNorm = normalizeSearchText(BotBypassAudioResolver.cleanArtistName(t.artistName))
            val trackPrimaryArtist = primaryArtistKey(t.artistName)
            val combinedText = "$coreTitle $fullTitleNorm $artistNorm"
            val combinedTokens = combinedText.split(" ").filter { it.length >= 2 }.toSet()
            val titleTokens = coreTitle.split(" ").filter { it.length >= 2 }.toSet()

            var score = 0.0

            // 1. Exact & Prefix Title Match
            val isExactTitle = coreTitle == qNorm || fullTitleNorm == qNorm
            when {
                coreTitle == qNorm -> score += 140.0
                fullTitleNorm == qNorm -> score += 125.0
                coreTitle.startsWith(qNorm) -> score += 95.0
                coreTitle.contains(qNorm) -> score += 75.0
                fullTitleNorm.contains(qNorm) -> score += 60.0
            }

            // 2. Artist Match (direct query match OR matches the official anchor artist of the searched song!)
            val isAnchorArtist = anchorArtistKey.isNotBlank() &&
                (trackPrimaryArtist == anchorArtistKey || artistNorm.contains(anchorArtistKey))
            when {
                artistNorm == qNorm -> score += 120.0
                artistNorm.startsWith(qNorm) -> score += 85.0
                artistNorm.contains(qNorm) -> score += 65.0
            }
            if (isAnchorArtist) {
                // Keep the official artist's top hits & official versions right near the top!
                score += if (isExactTitle) 180.0 else 135.0
            }

            // 3. Query Token Coverage across Title & Artist
            var tokenMatchRatio = 0.0
            if (qTokens.isNotEmpty()) {
                val matchedInAll = qTokens.count { qt ->
                    combinedTokens.any { it == qt || (qt.length >= 4 && it.startsWith(qt)) }
                }
                val matchedInTitle = qTokens.count { qt ->
                    titleTokens.any { it == qt || (qt.length >= 4 && it.startsWith(qt)) }
                }
                tokenMatchRatio = matchedInAll.toDouble() / qTokens.size
                val titleTokenRatio = matchedInTitle.toDouble() / qTokens.size

                score += tokenMatchRatio * 75.0
                score += titleTokenRatio * 55.0

                if (matchedInAll == qTokens.size) {
                    score += 40.0
                }
            }

            // 4. Strong Popularity & View-Count Priority:
            // High-view popular songs ALWAYS rise to the top; low-view uploads & obscure covers sink to the bottom!
            val popularityScore = when {
                t.playCount > 0L -> kotlin.math.log10(t.playCount.toDouble() + 1.0) * 58.0
                else -> 0.0
            }
            score += popularityScore

            // Extra boost for viral / high-view tracks (millions & billions of plays/views)
            when {
                t.playCount >= 500_000_000L -> score += 130.0
                t.playCount >= 100_000_000L -> 105.0.let { score += it }
                t.playCount >= 10_000_000L -> score += 80.0
                t.playCount >= 1_000_000L -> score += 55.0
                t.playCount >= 200_000L -> score += 25.0
                t.playCount in 1L..25_000L -> score -= 95.0 // Explicitly push low-view songs to the bottom!
            }

            // 5. YouTube Music Top Popular Shelf & Native Rank priority
            val inTopPopular = t.id in topPopularIds
            val nativeRank = nativeRankById[t.id] ?: 99
            if (inTopPopular) {
                score += when (nativeRank) {
                    0 -> 210.0
                    1 -> 155.0
                    2 -> 130.0
                    3 -> 110.0
                    in 4..7 -> 85.0
                    else -> 55.0
                }
            } else {
                when (t.source) {
                    TrackSource.SAAVN_HD -> {
                        if (t.playCount >= 1_000_000L) {
                            score += when (nativeRank) {
                                0 -> 140.0
                                1 -> 100.0
                                2 -> 75.0
                                else -> 40.0
                            }
                        } else if (t.playCount < 100_000L) {
                            // Obscure low-play Saavn covers go to the very bottom
                            score -= 110.0
                        }
                    }
                    TrackSource.YOUTUBE_MUSIC -> {
                        // Songs-only shelf fallback items (often obscure covers when playCount == 0 & not in Top Popular)
                        if (t.playCount == 0L && !isAnchorArtist) {
                            score -= 70.0
                        }
                    }
                    TrackSource.AUDIUS -> {
                        if (t.playCount < 50_000L) score -= 95.0
                        if (tokenMatchRatio < 0.75) score -= 50.0
                    }
                    else -> Unit
                }
            }

            // 6. Penalty for Nightcore / Slowed / Karaoke / Cover unless user asked for it
            for (term in unwantedVariantTerms) {
                val normTerm = term.replace("-", " ")
                if (normTerm !in userAskedVariants && (rawLower.contains(term) || fullTitleNorm.contains(normTerm))) {
                    score -= if (term in listOf("nightcore", "karaoke", "ringtone", "chipmunk", "tribute", "8d", "jukebox", "nonstop")) {
                        105.0
                    } else {
                        55.0
                    }
                }
            }

            // 7. Full-length studio track quality
            when {
                t.durationSeconds in 95..660 -> score += 26.0
                t.durationSeconds > 660 -> score -= 25.0
                t.durationSeconds in 1..94 -> score -= 55.0
            }
            if (!t.artworkUrl.isNullOrBlank()) score += 12.0

            val isRelevant = tokenMatchRatio >= 0.5 || isAnchorArtist || inTopPopular
            Triple(t, score, isRelevant)
        }

        val sorted = scored.sortedByDescending { it.second }
        if (qTokens.isEmpty()) return sorted.map { it.first }

        // Keep popular & relevant tracks first, followed by remaining matching/low-view tracks at the bottom!
        val relevant = sorted.filter { it.third }
        return if (strictFilter && relevant.size >= 8) {
            relevant.map { it.first }
        } else {
            val rest = sorted.filterNot { it.third }
            (relevant + rest).map { it.first }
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

            val resolved = BotBypassAudioResolver.resolveStream(
                track = track,
                preferredPipedBaseUrl = pipedBaseUrl,
                audiusApi = audiusApi,
                pipedApi = pipedApi,
                audioQuality = audioQuality,
                audioFormat = audioFormat,
                proxyPipedStreams = proxyPipedStreams,
                attemptStage = 0
            )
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
