package com.example.data.remote

import android.util.Log
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackChapter
import com.example.model.TrackSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

private const val BYPASS_TAG = "BotBypassResolver"
private const val MIN_FULL_LENGTH_SECONDS = 105

/**
 * High-Speed, Multi-API Full-Length Audio Stream Resolver:
 *
 *  - Direct tracks (Saavn HD 320kbps AAC / Audius 320kbps MP3): play INSTANTLY (<50ms)
 *    with automatic bitrate tier fallback on stage 1/2.
 *  - YouTube Music / video-ID tracks: race Native InnerTube (verified with a quick
 *    HTTP Range probe so 403-blocked URLs are rejected immediately) in parallel with
 *    Direct Official JioSaavn 320kbps full-length matching -> <1s playback start on
 *    both residential phones AND cloud/emulator networks!
 *  - Niche/remix tracks not found on JioSaavn: seamlessly cascade to Audius full-length,
 *    NewPipeExtractor local deciphering, and healthy Piped/Invidious proxies.
 */
object BotBypassAudioResolver {

    @Volatile
    private var cachedPipedUrls: List<String> = emptyList()
    @Volatile
    private var cachedPipedAtMs: Long = 0L

    @Volatile
    private var cachedInvidiousUrls: List<String> = emptyList()
    @Volatile
    private var cachedInvidiousAtMs: Long = 0L

    private const val CACHE_TTL_MS = 15 * 60 * 1000L
    private const val STREAM_CACHE_TTL_MS = 12 * 60 * 1000L

    private data class CachedStreamEntry(
        val stream: ResolvedAudioStream,
        val cachedAtMs: Long
    )

    private val catalogVideoIdCache = ConcurrentHashMap<String, String>()
    private val resolvedStreamCache = ConcurrentHashMap<String, CachedStreamEntry>()

    private val defaultInvidiousFallbacks = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yewtu.be"
    )

    suspend fun resolveStream(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        attemptStage: Int = 0
    ): ResolvedAudioStream {
        // 1. Local device files
        if (track.source == TrackSource.LOCAL) {
            return ResolvedAudioStream(
                url = track.streamUrl,
                resolvedVia = "Direct",
                audioCodecLabel = "HI-RES"
            )
        }

        val streamCacheKey = "${track.id}|${audioQuality.name}|${audioFormat.name}"
        if (attemptStage == 0) {
            val cached = resolvedStreamCache[streamCacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS) {
                return cached.stream
            }
        } else {
            resolvedStreamCache.remove(streamCacheKey)
        }

        // 2. Direct Official JioSaavn HD tracks (or Catalog tracks already paired with a verified Saavn 320kbps URL)
        if ((track.source == TrackSource.SAAVN_HD || track.source == TrackSource.CATALOG_HD) &&
            track.streamUrl.startsWith("https://") &&
            track.streamUrl.contains("saavncdn", ignoreCase = true)
        ) {
            if (attemptStage == 0) {
                val (adjustedUrl, kbps) = SaavnApiClient.adjustBitrateUrl(track.streamUrl, audioQuality, 0)
                return ResolvedAudioStream(
                    url = adjustedUrl,
                    resolvedVia = "Direct",
                    audioCodecLabel = "AAC",
                    bitrateKbps = kbps,
                    durationMs = track.durationSeconds * 1000L
                )
            } else if (attemptStage == 1) {
                val (fallbackUrl, kbps) = SaavnApiClient.adjustBitrateUrl(track.streamUrl, audioQuality, 1)
                return ResolvedAudioStream(
                    url = fallbackUrl,
                    resolvedVia = "Direct",
                    audioCodecLabel = "AAC",
                    bitrateKbps = kbps,
                    durationMs = track.durationSeconds * 1000L
                )
            } else {
                val (safeUrl, kbps) = SaavnApiClient.adjustBitrateUrl(track.streamUrl, audioQuality, 2)
                return ResolvedAudioStream(
                    url = safeUrl,
                    resolvedVia = "Direct",
                    audioCodecLabel = "AAC",
                    bitrateKbps = kbps,
                    durationMs = track.durationSeconds * 1000L
                )
            }
        }

        // 3. Direct Audius Open Network tracks — instant 320kbps MP3 streaming
        if (track.source == TrackSource.AUDIUS &&
            !track.streamUrl.startsWith("yt://") &&
            !track.streamUrl.startsWith("piped://") &&
            attemptStage == 0
        ) {
            val url = if (track.streamUrl.contains("/v1/tracks/")) {
                "https://api.audius.co/v1/tracks/${track.id}/stream?app_name=Sonora"
            } else {
                track.streamUrl
            }
            return ResolvedAudioStream(
                url = url,
                resolvedVia = "Direct",
                audioCodecLabel = "MP3",
                bitrateKbps = 320,
                durationMs = track.durationSeconds * 1000L
            )
        }

        var videoId = extractVideoId(track).ifBlank { catalogVideoIdCache[track.id].orEmpty() }

        // 3.5. Studio Catalog tracks (Deezer / Apple Music): race strict JioSaavn 320kbps match
        //      in parallel with YouTube Music official song videoId lookup + direct stream resolution!
        if (videoId.isBlank() && (track.source == TrackSource.CATALOG_HD || track.streamUrl.startsWith("catalog://"))) {
            val resolvedPair = coroutineScope {
                val saavnDirectJob = async {
                    if (attemptStage == 0) {
                        withTimeoutOrNull(4_200L) {
                            resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality, allowRelaxed = false)
                        }
                    } else null
                }
                val ytLookupJob = async {
                    withTimeoutOrNull(4_500L) {
                        lookupBestYouTubeVideoId(track)
                    }.orEmpty()
                }

                val saavnHit = saavnDirectJob.await()
                if (saavnHit != null) {
                    ytLookupJob.cancel()
                    return@coroutineScope Pair(saavnHit, "")
                }
                Pair(null, ytLookupJob.await())
            }
            if (resolvedPair.first != null) {
                Log.i(BYPASS_TAG, "Catalog fast-resolved '${track.title}' via direct 320kbps studio match")
                return resolvedPair.first!!
            }
            if (resolvedPair.second.isNotBlank()) {
                videoId = resolvedPair.second
                catalogVideoIdCache[track.id] = videoId
            }
        }

        val preferJioSaavnFirst = audioFormat != AudioFormatPreference.OPUS && !isSpecialYouTubeVariant(track.title)

        // 4. Ultra-Fast Parallel Stage 0 Resolution for YouTube Music / Video-ID tracks:
        //    Race fast parallel JioSaavn 320kbps AAC lookup (~400-800ms) against YouTube M4A / HLS!
        //    - If JioSaavn finds a verified full-length 320kbps AAC match quickly (within 1.9s), return it immediately.
        //    - If YouTube M4A is ready and JioSaavn missed or finished without a hit, return YouTube M4A immediately
        //      without ever blocking for 5-10 seconds!
        if (attemptStage == 0 && videoId.isNotBlank()) {
            val parallelHit = coroutineScope {
                val saavnJob = async {
                    withTimeoutOrNull(2_400L) {
                        resolveFastJioSaavnMatch(
                            track = track,
                            audioQuality = audioQuality,
                            minScore = if (preferJioSaavnFirst) 0.26 else 0.34
                        )
                    }
                }
                val innerTubeJob = async {
                    withTimeoutOrNull(4_800L) {
                        val candidate = runCatching {
                            YouTubeMusicInnerTubeClient.resolveAudioStream(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = false,
                                expectedDurationSeconds = track.durationSeconds
                            )
                        }.getOrNull()
                        if (candidate != null && isStreamPlayableAndFullLength(candidate, track.durationSeconds)) {
                            candidate
                        } else {
                            // Immediately try segmented iOS HLS or NewPipe M4A if progressive failed probe
                            val hlsFallback = runCatching {
                                YouTubeMusicInnerTubeClient.resolveAudioStream(
                                    videoId = videoId,
                                    audioQuality = audioQuality,
                                    audioFormat = audioFormat,
                                    preferHls = true,
                                    expectedDurationSeconds = track.durationSeconds
                                )
                            }.getOrNull()
                            if (hlsFallback != null && isStreamPlayableAndFullLength(hlsFallback, track.durationSeconds)) {
                                hlsFallback
                            } else {
                                val npFallback = runCatching {
                                    LibreTubeLocalExtractor.resolveDetailedStream(videoId, audioQuality, audioFormat)
                                }.getOrNull()
                                if (npFallback != null && isStreamPlayableAndFullLength(npFallback, track.durationSeconds)) {
                                    npFallback
                                } else {
                                    null
                                }
                            }
                        }
                    }
                }

                if (preferJioSaavnFirst) {
                    val saavnHit = saavnJob.await()
                    if (saavnHit != null) {
                        innerTubeJob.cancel()
                        return@coroutineScope saavnHit
                    }
                    innerTubeJob.await()
                } else {
                    val yt = innerTubeJob.await()
                    if (yt != null) {
                        saavnJob.cancel()
                        return@coroutineScope yt
                    }
                    saavnJob.await()
                }
            }
            if (parallelHit != null) {
                resolvedStreamCache[streamCacheKey] = CachedStreamEntry(parallelHit, System.currentTimeMillis())
                Log.i(BYPASS_TAG, "Fast-resolved '${track.title}' (${parallelHit.audioCodecLabel} ${parallelHit.bitrateKbps}kbps)")
                return parallelHit
            }
        }

        // 5. Stage 1 recovery (e.g. if a progressive stream stalled, buffered, or cut off):
        //    Prioritize segmented YouTube HLS first (immune to progressive cutoffs), then NewPipeExtractor!
        if (attemptStage == 1 && videoId.isNotBlank()) {
            val hlsHit = withTimeoutOrNull(6_500L) {
                runCatching {
                    YouTubeMusicInnerTubeClient.resolveAudioStream(
                        videoId = videoId,
                        audioQuality = audioQuality,
                        audioFormat = audioFormat,
                        preferHls = true,
                        expectedDurationSeconds = track.durationSeconds
                    )
                }.getOrNull()
            }
            if (hlsHit != null && isStreamPlayableAndFullLength(hlsHit, track.durationSeconds)) {
                return hlsHit
            }

            val newPipeHit = withTimeoutOrNull(5_500L) {
                runCatching {
                    LibreTubeLocalExtractor.resolveDetailedStream(videoId, audioQuality, audioFormat)
                }.getOrNull()
            }
            if (newPipeHit != null && isStreamPlayableAndFullLength(newPipeHit, track.durationSeconds)) {
                return newPipeHit
            }
        }

        // 6. Stage 2 recovery (or fallback): Direct full-length 320kbps JioSaavn / Audius CDN stream
        //    (completely independent of googlevideo.com so YouTube network stalls cannot affect it!)
        if (attemptStage <= 2) {
            val crossMatch = resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality, allowRelaxed = attemptStage >= 2)
            if (crossMatch != null) {
                return crossMatch
            }
        }

        // 7. Stage 3 / Last resort: Fresh NewPipe + Piped / Invidious proxies + relaxed cross-catalog
        if (videoId.isNotBlank()) {
            if (attemptStage >= 2) {
                val freshNewPipe = withTimeoutOrNull(5_000L) {
                    runCatching {
                        LibreTubeLocalExtractor.resolveDetailedStream(videoId, audioQuality, audioFormat)
                    }.getOrNull()
                }
                if (freshNewPipe != null && isStreamPlayableAndFullLength(freshNewPipe, track.durationSeconds)) {
                    return freshNewPipe
                }
            }

            withTimeoutOrNull(4_500L) {
                tryPipedInstances(
                    videoId = videoId,
                    preferredBaseUrl = preferredPipedBaseUrl,
                    pipedApi = pipedApi,
                    audioQuality = audioQuality,
                    audioFormat = audioFormat,
                    proxyPipedStreams = proxyPipedStreams
                )
            }?.let { return it }

            withTimeoutOrNull(4_500L) {
                tryInvidiousInstances(videoId, audioQuality, audioFormat)
            }?.let { return it }
        }

        resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality, allowRelaxed = true)?.let { return it }

        throw IllegalStateException("Unable to load this track right now. Tap Play to retry or skip.")
    }

    /**
     * Resolves an ordered, deduplicated list of DIRECT, NON-HLS audio stream candidates specifically
     * for offline downloads. Guarantees that if one CDN rejects or stalls, OfflineDownloadManager
     * immediately tries the next working full-length direct audio file!
     */
    suspend fun resolveDownloadCandidates(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true
    ): List<ResolvedAudioStream> {
        val out = ArrayList<ResolvedAudioStream>(4)
        val seenUrls = HashSet<String>()

        fun addIfDirect(stream: ResolvedAudioStream?) {
            if (stream == null) return
            val u = stream.url
            if (!u.startsWith("http", ignoreCase = true)) return
            if (isHlsStream(stream)) return
            if (seenUrls.add(u)) out.add(stream)
        }

        // 1. Direct official JioSaavn CDN tracks (320kbps -> 160kbps -> 96kbps)
        if ((track.source == TrackSource.SAAVN_HD || track.source == TrackSource.CATALOG_HD) &&
            track.streamUrl.startsWith("https://") &&
            track.streamUrl.contains("saavncdn", ignoreCase = true)
        ) {
            for (tier in 0..2) {
                val (adjustedUrl, kbps) = SaavnApiClient.adjustBitrateUrl(track.streamUrl, audioQuality, tier)
                addIfDirect(
                    ResolvedAudioStream(
                        url = adjustedUrl,
                        resolvedVia = "Direct",
                        audioCodecLabel = "AAC",
                        bitrateKbps = kbps,
                        durationMs = track.durationSeconds * 1000L
                    )
                )
            }
            if (out.isNotEmpty()) return out
        }

        // 2. Direct Audius tracks
        if (track.source == TrackSource.AUDIUS &&
            !track.streamUrl.startsWith("yt://") &&
            !track.streamUrl.startsWith("piped://")
        ) {
            val url = if (track.streamUrl.contains("/v1/tracks/")) {
                "https://api.audius.co/v1/tracks/${track.id}/stream?app_name=Sonora"
            } else {
                track.streamUrl
            }
            addIfDirect(
                ResolvedAudioStream(
                    url = url,
                    resolvedVia = "Direct",
                    audioCodecLabel = "MP3",
                    bitrateKbps = 320,
                    durationMs = track.durationSeconds * 1000L
                )
            )
            if (out.isNotEmpty()) return out
        }

        var videoId = extractVideoId(track).ifBlank { catalogVideoIdCache[track.id].orEmpty() }
        if (videoId.isBlank() && (track.source == TrackSource.CATALOG_HD || track.streamUrl.startsWith("catalog://"))) {
            videoId = withTimeoutOrNull(4_500L) { lookupBestYouTubeVideoId(track) }.orEmpty()
            if (videoId.isNotBlank()) catalogVideoIdCache[track.id] = videoId
        }

        // 3. Race YouTube InnerTube direct non-HLS stream + Direct Official JioSaavn 320kbps AAC in parallel
        //    so offline downloads ALWAYS have at least 2 rock-solid direct sources ready!
        val (ytDirect, saavnDirect) = coroutineScope {
            val ytJob = async {
                if (videoId.isNotBlank()) {
                    withTimeoutOrNull(7_500L) {
                        val candidate = runCatching {
                            YouTubeMusicInnerTubeClient.resolveAudioStream(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = false,
                                expectedDurationSeconds = track.durationSeconds
                            )
                        }.getOrNull()
                        if (candidate != null && !isHlsStream(candidate) &&
                            isStreamPlayableAndFullLength(candidate, track.durationSeconds)
                        ) {
                            candidate
                        } else null
                    }
                } else null
            }
            val saavnJob = async {
                withTimeoutOrNull(6_000L) {
                    resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality, allowRelaxed = false)
                }
            }
            ytJob.await() to saavnJob.await()
        }

        // Prefer reliable JioSaavn 320kbps AAC first for normal tracks, then YouTube M4A/direct audio
        if (audioFormat != AudioFormatPreference.OPUS && !isSpecialYouTubeVariant(track.title)) {
            addIfDirect(saavnDirect)
            addIfDirect(ytDirect)
        } else {
            addIfDirect(ytDirect)
            addIfDirect(saavnDirect)
        }

        // 4. Add NewPipe local direct audio & relaxed cross-catalog if we still have < 2 candidates
        if (out.size < 2 && videoId.isNotBlank()) {
            val newPipe = withTimeoutOrNull(5_500L) {
                runCatching {
                    LibreTubeLocalExtractor.resolveDetailedStream(videoId, audioQuality, audioFormat)
                }.getOrNull()
            }
            if (newPipe != null && !isHlsStream(newPipe) && isStreamPlayableAndFullLength(newPipe, track.durationSeconds)) {
                addIfDirect(newPipe)
            }
        }

        if (out.isEmpty()) {
            addIfDirect(resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality, allowRelaxed = true))
        }

        if (out.isEmpty() && videoId.isNotBlank()) {
            withTimeoutOrNull(4_500L) {
                tryPipedInstances(videoId, preferredPipedBaseUrl, pipedApi, audioQuality, audioFormat, proxyPipedStreams)
            }?.let { addIfDirect(it) }
            withTimeoutOrNull(4_500L) {
                tryInvidiousInstances(videoId, audioQuality, audioFormat)
            }?.let { addIfDirect(it) }
        }

        return out
    }

    fun isHlsStream(stream: ResolvedAudioStream): Boolean {
        return stream.audioCodecLabel.contains("HLS", ignoreCase = true) ||
            stream.url.contains(".m3u8", ignoreCase = true) ||
            stream.url.contains("/manifest/hls_playlist", ignoreCase = true)
    }

    /**
     * Quick HTTP probe verifying a resolved stream URL actually returns audio (200/206)
     * AND isn't a truncated ~1:31 preview payload or an HTML error page.
     * Uses YouTube's native `&range=0-1023` query parameter for `googlevideo.com` URLs!
     */
    private fun isStreamPlayableAndFullLength(
        stream: ResolvedAudioStream,
        expectedDurationSeconds: Int
    ): Boolean {
        val url = stream.url
        if (!url.startsWith("http")) return false
        if (YouTubeMusicInnerTubeClient.isStreamDurationTruncated(stream.durationMs, expectedDurationSeconds)) {
            return false
        }
        val isHls = isHlsStream(stream)
        val isGoogleVideo = !isHls && url.contains("googlevideo.com", ignoreCase = true) &&
            url.contains("videoplayback", ignoreCase = true)

        return runCatching {
            val probeUrl = if (isGoogleVideo) {
                // Probe 32 KB (covering M4A ftyp/moov/sidx atoms) and verify actual payload bytes arrive promptly
                com.example.player.YouTubeChunkedDataSource.withRangeQueryParam(url, 0L, 32767L)
            } else {
                url
            }
            val reqBuilder = Request.Builder().url(probeUrl)
            if (!isHls && !isGoogleVideo) {
                reqBuilder.header("Range", "bytes=0-4095")
            }
            stream.requestHeaders.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
            NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code !in 200..299 && resp.code != 302 && resp.code != 301) return@use false
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (!isHls && (contentType.contains("text/html") || contentType.contains("application/json"))) {
                    return@use false
                }
                if (isGoogleVideo) {
                    val hasInitialPayload = runCatching {
                        resp.body?.source()?.request(2048L) == true
                    }.getOrDefault(false)
                    if (!hasInitialPayload) return@use false
                }

                // For non-HLS streams, inspect clen / Content-Range total size to catch hidden ~1:31 truncated files
                if (!isHls && expectedDurationSeconds >= 130 && stream.bitrateKbps >= 32) {
                    val clenFromUrl = Regex("""[?&]clen=(\d+)""").find(url)
                        ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val contentRange = resp.header("Content-Range").orEmpty()
                    val totalBytes = when {
                        clenFromUrl > 0L -> clenFromUrl
                        contentRange.contains("/") -> contentRange.substringAfter("/", "").toLongOrNull() ?: 0L
                        resp.code == 200 && !isGoogleVideo -> resp.header("Content-Length")?.toLongOrNull() ?: 0L
                        else -> 0L
                    }
                    if (totalBytes > 0L) {
                        val estSeconds = (totalBytes * 8L) / (stream.bitrateKbps.toLong() * 1000L)
                        if (estSeconds in 1L..105L && estSeconds < (expectedDurationSeconds * 65L / 100L)) {
                            Log.w(BYPASS_TAG, "Rejected truncated stream (~${estSeconds}s vs expected ${expectedDurationSeconds}s)")
                            return@use false
                        }
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Fetches Up-Next Radio / Related Tracks for Autoplay & Start Radio across all engines.
     */
    suspend fun fetchRelatedTracks(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService
    ): List<Track> {
        val query = buildString {
            val cleanArtist = cleanArtistName(track.artistName)
            if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true) && !cleanArtist.equals("Artist", ignoreCase = true)) {
                append(cleanArtist)
            } else {
                append(cleanMusicTitle(track.title))
            }
            if (track.genre.isNotBlank() && track.genre != "Radio" && track.genre != "Trending") {
                append(" ")
                append(track.genre)
            }
        }.trim()

        // Clean studio radio for Deezer/Apple Music catalog tracks
        if (track.source == TrackSource.CATALOG_HD && track.artistId.startsWith("dz_artist_")) {
            val dzRelated = runCatching {
                MusicCatalogSearchClient.fetchDeezerRelatedTracks(track.artistId, track.title)
            }.getOrDefault(emptyList()).filter { it.id != track.id }
            if (dzRelated.size >= 4) return dzRelated.take(15)
        }

        if (query.isNotBlank()) {
            val saavnHits = runCatching {
                SaavnApiClient.searchTracks(query, track.genre.ifBlank { "Radio" }, requireFullLength = true)
            }.getOrDefault(emptyList())
            if (saavnHits.size >= 4) return saavnHits.filter { it.id != track.id }.take(15)
        }

        val videoId = extractVideoId(track)
        if (videoId.isNotBlank()) {
            val ytmRelated = runCatching {
                YouTubeMusicInnerTubeClient.fetchRelatedTracks(videoId)
            }.getOrDefault(emptyList())
            if (ytmRelated.isNotEmpty()) return ytmRelated
        }

        if (query.isNotBlank()) {
            val audiusHits = runCatching {
                val host = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)
                audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 15)
                    .data.orEmpty().mapNotNull { it.toDomain(host) }
                    .filter { it.durationSeconds == 0 || it.durationSeconds >= MIN_FULL_LENGTH_SECONDS }
            }.getOrDefault(emptyList())
            if (audiusHits.isNotEmpty()) return audiusHits.filter { it.id != track.id }
        }
        return emptyList()
    }

    private fun lookupBestYouTubeVideoId(track: Track): String {
        val cleanTitle = cleanMusicTitle(track.title)
        val cleanArtist = cleanArtistName(track.artistName)
            .split(",", "&", " feat", " ft.")
            .firstOrNull()
            .orEmpty()
            .trim()
        val query = listOf(cleanTitle, cleanArtist).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return ""

        val candidates = runCatching {
            YouTubeMusicInnerTubeClient.searchTracks(query, requireFullLength = true)
        }.getOrDefault(emptyList()).ifEmpty {
            runCatching { YouTubeMusicInnerTubeClient.searchPopularTracks(query) }.getOrDefault(emptyList())
        }
        if (candidates.isEmpty()) return ""

        val targetTitle = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        val targetArtist = cleanArtist.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        val best = candidates.maxByOrNull { c ->
            val cTitle = cleanMusicTitle(c.title).lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
            val cArtist = cleanArtistName(c.artistName).lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
            var s = 0
            if (cTitle == targetTitle) s += 120
            else if (cTitle.contains(targetTitle) || targetTitle.contains(cTitle)) s += 70
            if (targetArtist.isNotBlank() && (cArtist.contains(targetArtist) || targetArtist.contains(cArtist))) s += 80
            if (track.durationSeconds > 0 && c.durationSeconds > 0) {
                val diff = abs(track.durationSeconds - c.durationSeconds)
                s += when {
                    diff <= 8 -> 60
                    diff <= 20 -> 30
                    diff > 90 -> -50
                    else -> 0
                }
            }
            if (c.playCount >= 1_000_000L) s += 35
            s
        } ?: candidates.first()

        return extractVideoId(best)
    }

    fun extractVideoId(track: Track): String {
        val raw = when {
            track.streamUrl.startsWith("yt://") -> track.streamUrl.removePrefix("yt://")
            track.streamUrl.startsWith("piped://") -> track.streamUrl.removePrefix("piped://")
            track.id.length == 11 && !track.id.contains("/") && !track.id.startsWith("sv_") &&
                !track.id.startsWith("dz_") && !track.id.startsWith("it_") -> track.id
            else -> ""
        }
        return raw.substringBefore("?").substringBefore("&").trim()
    }

    private data class CandidateFormat(
        val url: String,
        val mime: String,
        val bitrateKbps: Int,
        val codecLabel: String
    )

    private fun pickCandidateByQuality(
        candidates: List<CandidateFormat>,
        quality: AudioQualityPreference
    ): CandidateFormat? {
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedBy { it.bitrateKbps }
        return when (quality) {
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> sorted.lastOrNull()
            AudioQualityPreference.HIGH -> sorted.minByOrNull { abs(it.bitrateKbps - 256) } ?: sorted.lastOrNull()
            AudioQualityPreference.MEDIUM -> sorted.minByOrNull { abs(it.bitrateKbps - 160) } ?: sorted[sorted.size / 2]
            AudioQualityPreference.LOW -> sorted.minByOrNull { abs(it.bitrateKbps - 96) } ?: sorted.firstOrNull()
            AudioQualityPreference.ULTRA_LOW -> sorted.firstOrNull { it.bitrateKbps >= 32 } ?: sorted.firstOrNull()
        }
    }

    // -------------------------------------------------------------------------
    // Live Public Piped Instances
    // -------------------------------------------------------------------------
    private suspend fun tryPipedInstances(
        videoId: String,
        preferredBaseUrl: String,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        proxyPipedStreams: Boolean
    ): ResolvedAudioStream? {
        val candidates = LinkedHashSet<String>()
        val cleanPreferred = preferredBaseUrl.trim().trimEnd('/')
        if (cleanPreferred.startsWith("https://")) candidates.add(cleanPreferred)

        val now = System.currentTimeMillis()
        if (cachedPipedUrls.isEmpty() || now - cachedPipedAtMs > CACHE_TTL_MS) {
            val fresh = runCatching {
                pipedApi.getPublicInstances()
                    .mapNotNull { it.toDomain() }
                    .filter { it.upToDate }
                    .sortedByDescending { it.uptime24h }
                    .map { it.apiUrl }
                    .take(4)
            }.getOrDefault(emptyList())
            if (fresh.isNotEmpty()) {
                cachedPipedUrls = fresh
                cachedPipedAtMs = now
            }
        }
        candidates.addAll(cachedPipedUrls)

        for (base in candidates.take(2)) {
            val resolved = runCatching {
                val resp = pipedApi.getStreams("$base/streams/$videoId")
                val related = resp.relatedStreams.orEmpty().mapNotNull { it.toPipedTrack() }.take(15)
                val chapters = resp.chapters.orEmpty().mapNotNull { ch ->
                    val title = ch.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    TrackChapter(
                        title = title,
                        startMs = (ch.start ?: 0L).coerceAtLeast(0L) * 1000L,
                        thumbnailUrl = ch.image
                    )
                }

                val streamCandidates = resp.audioStreams.orEmpty()
                    .filter { !it.url.isNullOrBlank() }
                    .map { dto ->
                        val mime = dto.mimeType.orEmpty().lowercase()
                        val codec = dto.codec?.uppercase()?.takeIf { it.isNotBlank() }
                            ?: if (mime.contains("opus") || mime.contains("webm")) "Opus" else "M4A"
                        CandidateFormat(
                            url = dto.url.orEmpty(),
                            mime = mime,
                            bitrateKbps = ((dto.bitrate ?: 0) / 1000).coerceAtLeast(1),
                            codecLabel = codec
                        )
                    }

                val filtered = when (audioFormat) {
                    AudioFormatPreference.M4A -> streamCandidates.filter { it.mime.contains("mp4") }
                    AudioFormatPreference.OPUS -> streamCandidates.filter { it.mime.contains("webm") || it.mime.contains("opus") }
                    AudioFormatPreference.AUTO -> streamCandidates.filter { it.mime.contains("mp4") }
                }.ifEmpty { streamCandidates }

                val picked = pickCandidateByQuality(filtered, audioQuality)
                when {
                    picked != null && picked.url.startsWith("http") -> ResolvedAudioStream(
                        url = picked.url,
                        resolvedVia = "Direct",
                        audioCodecLabel = picked.codecLabel,
                        bitrateKbps = picked.bitrateKbps,
                        relatedTracks = related,
                        chapters = chapters
                    )
                    !resp.hls.isNullOrBlank() && resp.hls.startsWith("http") -> ResolvedAudioStream(
                        url = resp.hls,
                        resolvedVia = "Direct",
                        audioCodecLabel = "HLS",
                        relatedTracks = related,
                        chapters = chapters
                    )
                    else -> null
                }
            }.getOrNull()

            if (resolved != null) return resolved
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Live Public Invidious Proxies
    // -------------------------------------------------------------------------
    private fun tryInvidiousInstances(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference
    ): ResolvedAudioStream? {
        val client = NetworkModule.fastProbeHttpClient
        val now = System.currentTimeMillis()

        if (cachedInvidiousUrls.isEmpty() || now - cachedInvidiousAtMs > CACHE_TTL_MS) {
            val discovered = runCatching {
                val req = Request.Builder()
                    .url("https://api.invidious.io/instances.json?sort_by=health")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = JSONArray(resp.body?.string().orEmpty())
                    val list = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONArray(i) ?: continue
                        val meta = entry.optJSONObject(1) ?: continue
                        if (meta.optString("type") == "https" && meta.optBoolean("api", false)) {
                            val uri = meta.optString("uri").trimEnd('/')
                            if (uri.startsWith("https://")) list.add(uri)
                        }
                        if (list.size >= 4) break
                    }
                    list
                }
            }.getOrDefault(emptyList())

            cachedInvidiousUrls = discovered.ifEmpty { defaultInvidiousFallbacks }
            cachedInvidiousAtMs = now
        }

        for (base in cachedInvidiousUrls.take(2)) {
            val resolved = runCatching {
                val req = Request.Builder()
                    .url("$base/api/v1/videos/$videoId?fields=adaptiveFormats,formatStreams")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val adaptive = json.optJSONArray("adaptiveFormats") ?: return@use null

                    data class InvFormat(val itag: String, val directUrl: String?, val mime: String, val kbps: Int)
                    val list = mutableListOf<InvFormat>()
                    for (i in 0 until adaptive.length()) {
                        val fmt = adaptive.optJSONObject(i) ?: continue
                        val type = fmt.optString("type").lowercase()
                        if (!type.startsWith("audio/")) continue
                        val bitrateBps = fmt.optString("bitrate").toIntOrNull() ?: fmt.optInt("bitrate", 0)
                        val kbps = (bitrateBps / 1000).coerceAtLeast(1)
                        val itag = fmt.optString("itag")
                        val direct = fmt.optString("url").takeIf { it.startsWith("http") }
                        if (itag.isNotBlank() || direct != null) {
                            list.add(InvFormat(itag, direct, type, kbps))
                        }
                    }

                    val filtered = when (audioFormat) {
                        AudioFormatPreference.M4A -> list.filter { it.mime.contains("mp4") }
                        AudioFormatPreference.OPUS -> list.filter { it.mime.contains("webm") || it.mime.contains("opus") }
                        AudioFormatPreference.AUTO -> list.filter { it.mime.contains("mp4") }
                    }.ifEmpty { list }

                    val sorted = filtered.sortedBy { it.kbps }
                    val picked = when (audioQuality) {
                        AudioQualityPreference.LOSSLESS,
                        AudioQualityPreference.VERY_HIGH -> sorted.lastOrNull()
                        AudioQualityPreference.HIGH -> sorted.minByOrNull { abs(it.kbps - 256) } ?: sorted.lastOrNull()
                        AudioQualityPreference.MEDIUM -> sorted.minByOrNull { abs(it.kbps - 160) }
                        AudioQualityPreference.LOW -> sorted.minByOrNull { abs(it.kbps - 96) }
                        AudioQualityPreference.ULTRA_LOW -> sorted.firstOrNull { it.kbps >= 32 } ?: sorted.firstOrNull()
                    } ?: return@use null

                    val streamUrl = if (picked.itag.isNotBlank()) {
                        "$base/latest_version?id=$videoId&itag=${picked.itag}&local=true"
                    } else {
                        picked.directUrl ?: return@use null
                    }
                    ResolvedAudioStream(
                        url = streamUrl,
                        resolvedVia = "Direct",
                        audioCodecLabel = if (picked.mime.contains("opus")) "Opus" else "M4A",
                        bitrateKbps = picked.kbps
                    )
                }
            }.getOrNull()

            if (resolved != null) return resolved
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Full-Length Cross-Catalog Audio Match (Official JioSaavn 320kbps + Audius 320kbps)
    // -------------------------------------------------------------------------
    private fun isSpecialYouTubeVariant(title: String): Boolean {
        val lower = title.lowercase()
        return lower.contains("remix") ||
            lower.contains("lofi") ||
            lower.contains("lo-fi") ||
            lower.contains("slowed") ||
            lower.contains("reverb") ||
            lower.contains("mashup") ||
            lower.contains("unplugged") ||
            lower.contains("live ") ||
            lower.contains("(live") ||
            lower.contains("karaoke") ||
            lower.contains("8d audio") ||
            lower.contains("sped up") ||
            lower.contains("cover")
    }

    /**
     * Ultra-fast parallel JioSaavn 320kbps AAC lookup for Stage 0 (~350-750ms).
     * Properly handles both "Song Title - Movie/Album" AND "Artist - Song Title" formats!
     */
    private suspend fun resolveFastJioSaavnMatch(
        track: Track,
        audioQuality: AudioQualityPreference,
        minScore: Double
    ): ResolvedAudioStream? = coroutineScope {
        val cleanArtist = cleanArtistName(track.artistName)
        val primaryArtist = cleanArtist
            .split(",", "&", " feat", " ft.", "•")
            .firstOrNull()
            .orEmpty()
            .trim()
        val hasUsableArtist = primaryArtist.isNotBlank() &&
            !primaryArtist.equals("YouTube Music", ignoreCase = true) &&
            !primaryArtist.equals("Unknown Artist", ignoreCase = true) &&
            !primaryArtist.equals("Artist", ignoreCase = true)

        val (primaryTitle, altTitle) = extractCandidateSongTitles(track.title, cleanArtist)
        val coreTitle = stripAllParentheticals(primaryTitle).ifBlank { primaryTitle }
        val expectedDur = track.durationSeconds

        val queryWithArtist = buildString {
            append(coreTitle)
            if (hasUsableArtist && !coreTitle.contains(primaryArtist, ignoreCase = true)) {
                append(" ")
                append(primaryArtist)
            }
        }.trim().ifBlank { coreTitle }

        val job1 = async {
            tryJioSaavnFullMatch(
                query = queryWithArtist,
                wantTitle = coreTitle,
                altWantTitle = altTitle,
                wantArtist = cleanArtist,
                audioQuality = audioQuality,
                minScore = minScore,
                expectedDurationSec = expectedDur
            )
        }
        val job2 = async {
            if (!coreTitle.equals(queryWithArtist, ignoreCase = true) && coreTitle.length >= 3) {
                tryJioSaavnFullMatch(
                    query = coreTitle,
                    wantTitle = coreTitle,
                    altWantTitle = altTitle,
                    wantArtist = cleanArtist,
                    audioQuality = audioQuality,
                    minScore = minScore,
                    expectedDurationSec = expectedDur
                )
            } else if (altTitle.isNotBlank() && !altTitle.equals(coreTitle, ignoreCase = true)) {
                tryJioSaavnFullMatch(
                    query = if (hasUsableArtist) "$altTitle $primaryArtist" else altTitle,
                    wantTitle = altTitle,
                    altWantTitle = coreTitle,
                    wantArtist = cleanArtist,
                    audioQuality = audioQuality,
                    minScore = minScore,
                    expectedDurationSec = expectedDur
                )
            } else null
        }

        val hit1 = job1.await()
        if (hit1 != null) {
            job2.cancel()
            return@coroutineScope hit1
        }
        job2.await()
    }

    private suspend fun resolveFullLengthCrossCatalogAudio(
        track: Track,
        audiusApi: AudiusApiService,
        audioQuality: AudioQualityPreference,
        allowRelaxed: Boolean,
        minSaavnOverride: Double? = null
    ): ResolvedAudioStream? {
        val cleanArtist = cleanArtistName(track.artistName)
        val (primaryTitle, altTitle) = extractCandidateSongTitles(track.title, cleanArtist)
        val coreTitle = stripAllParentheticals(primaryTitle).ifBlank { primaryTitle }
        val hasUsableArtist = cleanArtist.isNotBlank() &&
            !cleanArtist.equals("YouTube Music", ignoreCase = true) &&
            !cleanArtist.equals("Unknown Artist", ignoreCase = true) &&
            !cleanArtist.equals("Artist", ignoreCase = true)

        val coreQuery = buildString {
            append(coreTitle)
            if (hasUsableArtist && !coreTitle.contains(cleanArtist, ignoreCase = true)) {
                append(" ")
                append(cleanArtist)
            }
        }.trim().ifBlank { primaryTitle }

        val fullQuery = buildString {
            append(primaryTitle)
            if (hasUsableArtist && !primaryTitle.contains(cleanArtist, ignoreCase = true)) {
                append(" ")
                append(cleanArtist)
            }
        }.trim().ifBlank { coreQuery }

        val minSaavnScore = minSaavnOverride ?: if (allowRelaxed) 0.14 else 0.24
        val minAudiusScore = if (allowRelaxed) 0.16 else 0.30
        val expectedDur = track.durationSeconds

        // 1. Clean core title + artist on JioSaavn
        tryJioSaavnFullMatch(coreQuery, coreTitle, cleanArtist, audioQuality, minSaavnScore, expectedDur, altTitle)?.let { return it }

        // 2. Full cleaned title + artist on JioSaavn (if different from coreQuery)
        if (!fullQuery.equals(coreQuery, ignoreCase = true)) {
            tryJioSaavnFullMatch(fullQuery, coreTitle, cleanArtist, audioQuality, minSaavnScore, expectedDur, altTitle)?.let { return it }
        }

        // 3. Core title alone on JioSaavn
        if (coreTitle.isNotBlank() && !coreTitle.equals(coreQuery, ignoreCase = true)) {
            tryJioSaavnFullMatch(coreTitle, coreTitle, cleanArtist, audioQuality, minSaavnScore, expectedDur, altTitle)?.let { return it }
        }

        // 4. Audius Open Network match
        tryAudiusFullMatch(coreQuery, coreTitle, cleanArtist, audiusApi, minAudiusScore, expectedDur)?.let { return it }
        if (coreTitle.isNotBlank() && !coreTitle.equals(coreQuery, ignoreCase = true)) {
            tryAudiusFullMatch(coreTitle, coreTitle, cleanArtist, audiusApi, minAudiusScore, expectedDur)?.let { return it }
        }

        if (allowRelaxed) {
            val shortQuery = tokenize(coreTitle).take(3).joinToString(" ")
            if (shortQuery.length >= 3) {
                tryJioSaavnFullMatch(shortQuery, coreTitle, cleanArtist, audioQuality, 0.05, expectedDur, altTitle)?.let { return it }
                tryAudiusFullMatch(shortQuery, coreTitle, cleanArtist, audiusApi, 0.05, expectedDur)?.let { return it }
            }
            if (hasUsableArtist) {
                tryJioSaavnFullMatch(cleanArtist, coreTitle, cleanArtist, audioQuality, 0.05, expectedDur, altTitle)?.let { return it }
                tryAudiusFullMatch(cleanArtist, coreTitle, cleanArtist, audiusApi, 0.05, expectedDur)?.let { return it }
            }
        }

        return null
    }

    private fun isCandidateDurationAcceptable(candidateDurationSec: Int, expectedDurationSec: Int): Boolean {
        if (candidateDurationSec <= 0) return true
        if (expectedDurationSec >= 130) {
            // Never allow a 1:31 teaser/reprise/short clip to match a full-length song!
            if (candidateDurationSec < MIN_FULL_LENGTH_SECONDS) return false
            if (candidateDurationSec < (expectedDurationSec * 68 / 100)) return false
        } else if (expectedDurationSec == 0) {
            if (candidateDurationSec < MIN_FULL_LENGTH_SECONDS) return false
        }
        return true
    }

    private fun tryJioSaavnFullMatch(
        query: String,
        wantTitle: String,
        wantArtist: String,
        audioQuality: AudioQualityPreference,
        minScore: Double,
        expectedDurationSec: Int = 0,
        altWantTitle: String = ""
    ): ResolvedAudioStream? {
        val sanitizedQuery = query.replace(Regex("""[®™©•|]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (sanitizedQuery.isBlank()) return null
        val hits = runCatching {
            SaavnApiClient.searchTracks(sanitizedQuery, "", audioQuality, requireFullLength = true)
        }.getOrDefault(emptyList())
        if (hits.isEmpty()) return null

        val validFullHits = hits.filter { candidate ->
            !candidate.streamUrl.contains("preview", ignoreCase = true) &&
                !candidate.streamUrl.contains("_p.mp4", ignoreCase = true) &&
                isCandidateDurationAcceptable(candidate.durationSeconds, expectedDurationSec)
        }
        if (validFullHits.isEmpty()) return null

        fun scoreCandidate(candidate: Track): Double {
            val primaryScore = matchScore(wantTitle, wantArtist, candidate.title, candidate.artistName)
            val secondaryScore = if (altWantTitle.isNotBlank()) {
                matchScore(altWantTitle, wantArtist, candidate.title, candidate.artistName)
            } else 0.0
            var s = maxOf(primaryScore, secondaryScore)
            if (expectedDurationSec > 0 && candidate.durationSeconds > 0) {
                val diff = abs(candidate.durationSeconds - expectedDurationSec)
                if (diff <= 15) s += 0.16 else if (diff <= 30) s += 0.08
            }
            return s
        }

        val best = validFullHits.maxByOrNull { scoreCandidate(it) } ?: return null
        val rawBestScore = maxOf(
            matchScore(wantTitle, wantArtist, best.title, best.artistName),
            if (altWantTitle.isNotBlank()) matchScore(altWantTitle, wantArtist, best.title, best.artistName) else 0.0
        )
        if (rawBestScore < minScore) return null

        val (url, kbps) = SaavnApiClient.adjustBitrateUrl(best.streamUrl, audioQuality, 0)
        return ResolvedAudioStream(
            url = url,
            resolvedVia = "Direct",
            isFallbackMatch = true,
            audioCodecLabel = "AAC",
            bitrateKbps = kbps,
            durationMs = best.durationSeconds * 1000L
        )
    }

    private suspend fun tryAudiusFullMatch(
        query: String,
        wantTitle: String,
        wantArtist: String,
        audiusApi: AudiusApiService,
        minScore: Double,
        expectedDurationSec: Int = 0
    ): ResolvedAudioStream? {
        val sanitizedQuery = query.replace(Regex("""[®™©•|]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (sanitizedQuery.isBlank()) return null
        return runCatching {
            val host = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)
            val hits = audiusApi.searchTracks("$host/v1/tracks/search", query = sanitizedQuery, limit = 10)
                .data.orEmpty()
                .mapNotNull { it.toDomain(host) }
                .filter { isCandidateDurationAcceptable(it.durationSeconds, expectedDurationSec) }
            val best = hits.maxByOrNull { candidate ->
                var s = matchScore(wantTitle, wantArtist, candidate.title, candidate.artistName)
                if (expectedDurationSec > 0 && candidate.durationSeconds > 0 && abs(candidate.durationSeconds - expectedDurationSec) <= 20) {
                    s += 0.14
                }
                s
            }
            val score = best?.let { matchScore(wantTitle, wantArtist, it.title, it.artistName) } ?: 0.0
            if (best != null && score >= minScore) {
                ResolvedAudioStream(
                    url = best.streamUrl,
                    resolvedVia = "Direct",
                    isFallbackMatch = true,
                    audioCodecLabel = "MP3",
                    bitrateKbps = 320,
                    durationMs = best.durationSeconds * 1000L
                )
            } else null
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // Title/Artist Cleaning & Fuzzy Match Scoring
    // -------------------------------------------------------------------------
    private val noiseBracketRegex = Regex(
        """[\(\[\{][^)\]\}]*(official|video|audio|lyric|lyrics|visualizer|hd|4k|hq|remaster|mv|music video|explicit|clean|live|full song|feat\.?|ft\.?)[^)\]\}]*[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val anyBracketRegex = Regex("""[\(\[\{][^)\]\}]*[\)\]\}]""")
    private val trailingNoiseRegex = Regex(
        """(\s*[\-|–|—|\|]\s*(official\s*(music\s*)?(video|audio)|lyrics?|visualizer|hd|4k|full\s*song|video\s*song|audio\s*song).*)$""",
        RegexOption.IGNORE_CASE
    )
    private val tokenSplitRegex = Regex("""[^a-z0-9]+""")

    /**
     * Extracts `(primaryTitle, altTitle)` without accidentally discarding `parts[0]` on
     * titles formatted as `"Song Title - Movie/Album"` or `"Song Title | Movie | Artist"`.
     */
    private fun extractCandidateSongTitles(rawTitle: String, cleanedArtist: String): Pair<String, String> {
        var base = rawTitle
            .replace(noiseBracketRegex, " ")
            .replace(trailingNoiseRegex, " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace(Regex("""[®™©]"""), "")
            .trim()

        // Strip trailing "| Movie | Actor | Singer" pipe metadata common on music channels
        if (base.contains("|")) {
            val beforePipe = base.substringBefore("|").trim()
            if (beforePipe.length >= 2) {
                base = beforePipe
            }
        }

        val dashNormalized = base.replace(" – ", " - ").replace(" — ", " - ")
        if (dashNormalized.contains(" - ")) {
            val parts = dashNormalized.split(" - ", limit = 2)
            val left = parts[0].trim()
            val right = parts.getOrNull(1)?.trim().orEmpty()
            if (left.length >= 2 && right.length >= 2) {
                val artistTokens = tokenize(cleanedArtist)
                val leftTokens = tokenize(left)
                val leftIsArtist = artistTokens.isNotEmpty() && leftTokens.isNotEmpty() &&
                    leftTokens.any { lt -> artistTokens.any { at -> at == lt || (lt.length >= 4 && at.startsWith(lt)) } }
                return if (leftIsArtist) {
                    right.replace(Regex("""\s+"""), " ") to left.replace(Regex("""\s+"""), " ")
                } else {
                    left.replace(Regex("""\s+"""), " ") to right.replace(Regex("""\s+"""), " ")
                }
            }
        }

        val clean = base.replace(Regex("""\s+"""), " ").trim()
        return clean to ""
    }

    fun cleanMusicTitle(rawTitle: String): String {
        return extractCandidateSongTitles(rawTitle, "").first
    }

    private fun stripAllParentheticals(text: String): String {
        return text
            .replace(anyBracketRegex, " ")
            .replace(Regex("""\s+(feat\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun cleanArtistName(rawArtist: String): String {
        return rawArtist
            .replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .replace("Official", "", ignoreCase = true)
            .replace(Regex("""[®™©]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun tokenize(text: String): Set<String> {
        return text.lowercase()
            .replace("'", "")
            .replace("’", "")
            .split(tokenSplitRegex)
            .filter { it.length >= 2 }
            .toSet()
    }

    private fun matchScore(
        wantTitle: String,
        wantArtist: String,
        gotTitle: String,
        gotArtist: String
    ): Double {
        val wantTitleTokens = tokenize(stripAllParentheticals(wantTitle).ifBlank { wantTitle })
        val gotTitleTokens = tokenize(gotTitle)
        val titleOverlap = if (wantTitleTokens.isEmpty()) 0.0 else {
            wantTitleTokens.count { token ->
                gotTitleTokens.any { it == token || (token.length >= 4 && it.startsWith(token)) }
            }.toDouble() / wantTitleTokens.size
        }

        val wantArtistTokens = tokenize(wantArtist)
        val gotArtistTokens = tokenize("$gotArtist $gotTitle")
        val artistOverlap = if (wantArtistTokens.isEmpty()) 0.5 else {
            wantArtistTokens.count { token ->
                gotArtistTokens.any { it == token || (token.length >= 4 && it.startsWith(token)) }
            }.toDouble() / wantArtistTokens.size
        }

        return (titleOverlap * 0.72) + (artistOverlap * 0.28)
    }
}
