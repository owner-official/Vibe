package com.example.data.remote

import android.util.Log
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackChapter
import com.example.model.TrackSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
    private val bgRefreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val isRefreshingPiped = AtomicBoolean(false)
    private val isRefreshingInvidious = AtomicBoolean(false)

    private data class CachedStreamEntry(
        val stream: ResolvedAudioStream,
        val cachedAtMs: Long
    )

    enum class HybridAudioEngine {
        INNERTUBE_M4A,
        LIBRETUBE_M4A,
        SAAVN_AAC,
        VIDEO_AUDIO_M4A
    }

    private const val MAX_STREAM_CACHE_ENTRIES = 64
    private const val STICKY_HEAD_START_MS = 350L
    private const val LOW_RAM_STICKY_HEAD_START_MS = 950L
    private const val LOW_RAM_HEAVY_RACER_DELAY_MS = 3_200L
    private const val PROXY_RESCUE_DELAY_MS = 1_350L
    private const val LOW_RAM_PROXY_RESCUE_DELAY_MS = 2_600L
    private val probeUriAttrRegex = Regex("""URI="(https?://[^"]+)"""")
    private val probeClenUrlRegex = Regex("""[?&]clen=(\d+)""")

    @Volatile
    var preferLowCpuResolution: Boolean = false

    private val catalogVideoIdCache = ConcurrentHashMap<String, String>()
    private val resolvedStreamCache = ConcurrentHashMap<String, CachedStreamEntry>()
    private val verifiedVideoAudioCache = ConcurrentHashMap<String, CachedStreamEntry>()
    private val lastVerifiedSaavnUrlByTrack = ConcurrentHashMap<String, String>()
    private val inFlightStreamResolutions = ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<ResolvedAudioStream>>()

    // Sticky Hybrid API Router: starts with M4A-first InnerTube, remembers whichever API plays
    // most reliably on the user's device/network, and automatically switches away if an API fails!
    @Volatile
    private var preferredHybridEngine: HybridAudioEngine = HybridAudioEngine.INNERTUBE_M4A
    private val hybridEngineScore = ConcurrentHashMap<HybridAudioEngine, Int>()
    private val hybridEngineFailStreak = ConcurrentHashMap<HybridAudioEngine, Int>()

    fun getPreferredHybridEngine(): HybridAudioEngine = preferredHybridEngine

    fun classifyHybridEngine(stream: ResolvedAudioStream): HybridAudioEngine {
        val urlLower = stream.url.lowercase()
        val viaLower = stream.resolvedVia.lowercase()
        return when {
            urlLower.contains("saavncdn") || viaLower.contains("saavn") -> HybridAudioEngine.SAAVN_AAC
            viaLower.contains("libretube") || viaLower.contains("newpipe") -> HybridAudioEngine.LIBRETUBE_M4A
            viaLower.contains("video audio") || viaLower.contains("youtube ios") ||
                viaLower.contains("youtube tv") || viaLower.contains("youtube vr") -> HybridAudioEngine.VIDEO_AUDIO_M4A
            else -> HybridAudioEngine.INNERTUBE_M4A
        }
    }

    fun reportPlaybackSuccess(stream: ResolvedAudioStream) {
        val engine = classifyHybridEngine(stream)
        reportEngineSuccess(engine)
    }

    fun reportEngineSuccess(engine: HybridAudioEngine) {
        hybridEngineFailStreak[engine] = 0
        val newScore = hybridEngineScore.compute(engine) { _, prev ->
            ((prev ?: 0) + 2).coerceAtMost(20)
        } ?: 2
        val currentPreferred = preferredHybridEngine
        val currentScore = hybridEngineScore[currentPreferred] ?: 0
        if (engine == currentPreferred || newScore >= currentScore || (hybridEngineFailStreak[currentPreferred] ?: 0) > 0) {
            preferredHybridEngine = engine
        }
    }

    fun reportPlaybackFailure(stream: ResolvedAudioStream) {
        val engine = classifyHybridEngine(stream)
        reportEngineFailure(engine)
        YouTubeMusicInnerTubeClient.reportStreamFailureFromUrl(stream.resolvedVia, stream.url)
    }

    fun reportEngineFailure(engine: HybridAudioEngine) {
        val streak = hybridEngineFailStreak.merge(engine, 1) { old, inc -> old + inc } ?: 1
        hybridEngineScore.compute(engine) { _, prev ->
            ((prev ?: 0) - 3).coerceAtLeast(-10)
        }
        if (preferredHybridEngine == engine) {
            // Immediately switch sticky API to the healthiest alternate engine!
            val fallbackOrder = listOf(
                HybridAudioEngine.INNERTUBE_M4A,
                HybridAudioEngine.LIBRETUBE_M4A,
                HybridAudioEngine.SAAVN_AAC,
                HybridAudioEngine.VIDEO_AUDIO_M4A
            ).filter { it != engine }
            val nextBest = fallbackOrder.maxByOrNull { cand ->
                (hybridEngineScore[cand] ?: 0) - ((hybridEngineFailStreak[cand] ?: 0) * 4)
            } ?: HybridAudioEngine.INNERTUBE_M4A
            preferredHybridEngine = nextBest
            Log.i(BYPASS_TAG, "Hybrid API auto-switched from $engine -> $nextBest after failure #$streak")
        }
    }

    internal fun resetHybridEngineStats() {
        preferredHybridEngine = HybridAudioEngine.INNERTUBE_M4A
        hybridEngineScore.clear()
        hybridEngineFailStreak.clear()
    }

    internal fun selectActiveLeaderEngine(
        preferred: HybridAudioEngine,
        allowSaavn: Boolean,
        allowVideoBridge: Boolean
    ): HybridAudioEngine {
        return when (preferred) {
            HybridAudioEngine.SAAVN_AAC -> if (allowSaavn) HybridAudioEngine.SAAVN_AAC else HybridAudioEngine.INNERTUBE_M4A
            HybridAudioEngine.VIDEO_AUDIO_M4A -> if (allowVideoBridge) HybridAudioEngine.VIDEO_AUDIO_M4A else HybridAudioEngine.INNERTUBE_M4A
            else -> preferred
        }
    }

    private fun trimStreamCacheIfNeeded(cache: ConcurrentHashMap<String, CachedStreamEntry>) {
        if (cache.size <= MAX_STREAM_CACHE_ENTRIES) return
        val now = System.currentTimeMillis()
        cache.entries.removeIf { (now - it.value.cachedAtMs) >= STREAM_CACHE_TTL_MS }
        while (cache.size > MAX_STREAM_CACHE_ENTRIES) {
            val oldestKey = cache.entries.minByOrNull { it.value.cachedAtMs }?.key ?: break
            cache.remove(oldestKey)
        }
    }

    fun clearAllCachedStreams() {
        resolvedStreamCache.clear()
        verifiedVideoAudioCache.clear()
        catalogVideoIdCache.clear()
        lastVerifiedSaavnUrlByTrack.clear()
        SoundCloudApiClient.clearTransientCache()
    }

    internal fun putResolvedStreamCache(key: String, stream: ResolvedAudioStream) {
        resolvedStreamCache[key] = CachedStreamEntry(stream, System.currentTimeMillis())
        trimStreamCacheIfNeeded(resolvedStreamCache)
    }

    fun isStreamCached(
        track: Track,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO
    ): Boolean {
        if (track.source == TrackSource.LOCAL) return true
        if (track.streamUrl.startsWith("https://") && track.streamUrl.contains("saavncdn", ignoreCase = true)) return true
        val effectiveAudioQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
        val key = "v2|${track.id}|${effectiveAudioQuality.name}|${audioFormat.name}"
        val cached = resolvedStreamCache[key] ?: return false
        return (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS
    }

    /**
     * Quietly warms the audio stream URL for the upcoming queue track on a background IO coroutine
     * so skipping to Next starts almost instantaneously without re-running InnerTube resolution.
     */
    fun prefetchStream(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        allowHeavyFallback: Boolean = true
    ) {
        val effectiveAudioQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
        if (isStreamCached(track, effectiveAudioQuality, audioFormat)) return
        val key = "v2|${track.id}|${effectiveAudioQuality.name}|${audioFormat.name}"
        if (inFlightStreamResolutions.containsKey(key)) return
        if (!allowHeavyFallback && inFlightStreamResolutions.size >= 1) return
        bgRefreshScope.launch {
            runCatching {
                resolveStream(
                    track = track,
                    preferredPipedBaseUrl = preferredPipedBaseUrl,
                    audiusApi = audiusApi,
                    pipedApi = pipedApi,
                    audioQuality = audioQuality,
                    audioFormat = audioFormat,
                    proxyPipedStreams = proxyPipedStreams,
                    attemptStage = 0,
                    allowHeavyFallback = allowHeavyFallback
                )
            }
        }
    }

    fun cacheVerifiedVideoAudio(videoId: String, stream: ResolvedAudioStream) {
        val cleanId = videoId.trim()
        if (cleanId.length != 11) return
        if (!stream.url.startsWith("http", ignoreCase = true)) return
        if (stream.url.contains("/embed/")) return
        verifiedVideoAudioCache[cleanId] = CachedStreamEntry(stream, System.currentTimeMillis())
        trimStreamCacheIfNeeded(verifiedVideoAudioCache)
    }

    fun cacheVerifiedVideoStreamAudio(resolvedVideo: com.example.model.ResolvedVideoStream) {
        if (resolvedVideo.isEmbeddedFallback) return
        val audioUrl = resolvedVideo.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return
        val alignedHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
            url = audioUrl,
            preferredHeaders = resolvedVideo.requestHeaders
        ).ifEmpty {
            mapOf("User-Agent" to DEFAULT_MOBILE_USER_AGENT)
        }
        val audioStream = ResolvedAudioStream(
            url = audioUrl,
            resolvedVia = resolvedVideo.resolvedVia.ifBlank { "Video Audio" },
            audioCodecLabel = resolvedVideo.audioCodecLabel.ifBlank { "M4A" },
            requestHeaders = alignedHeaders,
            durationMs = resolvedVideo.durationMs
        )
        cacheVerifiedVideoAudio(resolvedVideo.videoId, audioStream)
    }

    fun getCachedVerifiedVideoAudio(videoId: String): ResolvedAudioStream? {
        val cleanId = videoId.trim()
        if (cleanId.length != 11) return null
        val entry = verifiedVideoAudioCache[cleanId] ?: return null
        if ((System.currentTimeMillis() - entry.cachedAtMs) >= STREAM_CACHE_TTL_MS) {
            verifiedVideoAudioCache.remove(cleanId)
            return null
        }
        return entry.stream
    }

    fun evictCachedVideoAudio(videoId: String) {
        val cleanId = videoId.trim()
        if (cleanId.isNotEmpty()) {
            verifiedVideoAudioCache.remove(cleanId)
        }
    }

    fun evictCachedTrackStream(trackId: String, videoId: String = "") {
        val cleanTrackId = trackId.trim()
        if (cleanTrackId.isNotEmpty()) {
            val prefix = "v2|$cleanTrackId|"
            resolvedStreamCache.keys.filter { it.startsWith(prefix) }.forEach {
                resolvedStreamCache.remove(it)
            }
            if (cleanTrackId.length == 11) {
                verifiedVideoAudioCache.remove(cleanTrackId)
            }
        }
        val cleanVid = videoId.trim()
        if (cleanVid.isNotEmpty()) {
            verifiedVideoAudioCache.remove(cleanVid)
        }
    }

    private val defaultInvidiousFallbacks = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yewtu.be"
    )

    private val defaultPipedFallbacks = listOf(
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt",
        "https://pipedapi.kavin.rocks"
    )

    fun getCachedOrDefaultPipedHosts(
        preferredBaseUrl: String = "",
        pipedApi: PipedApiService? = null
    ): List<String> {
        val now = System.currentTimeMillis()
        if (pipedApi != null &&
            (cachedPipedUrls.isEmpty() || now - cachedPipedAtMs > CACHE_TTL_MS) &&
            isRefreshingPiped.compareAndSet(false, true)
        ) {
            bgRefreshScope.launch {
                try {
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
                        cachedPipedAtMs = System.currentTimeMillis()
                    }
                } finally {
                    isRefreshingPiped.set(false)
                }
            }
        }
        return LinkedHashSet<String>().apply {
            val cleanPreferred = preferredBaseUrl.trim().trimEnd('/')
            if (cleanPreferred.startsWith("https://")) add(cleanPreferred)
            addAll(cachedPipedUrls)
            addAll(defaultPipedFallbacks)
        }.toList()
    }

    fun getCachedOrDefaultInvidiousHosts(): List<String> {
        val now = System.currentTimeMillis()
        if ((cachedInvidiousUrls.isEmpty() || now - cachedInvidiousAtMs > CACHE_TTL_MS) &&
            isRefreshingInvidious.compareAndSet(false, true)
        ) {
            bgRefreshScope.launch {
                try {
                    val client = NetworkModule.fastProbeHttpClient
                    val discovered = runCatching {
                        val req = Request.Builder()
                            .url("https://api.invidious.io/instances.json?sort_by=health")
                            .header("User-Agent", DEFAULT_MOBILE_USER_AGENT)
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
                    if (discovered.isNotEmpty()) {
                        cachedInvidiousUrls = discovered
                        cachedInvidiousAtMs = System.currentTimeMillis()
                    }
                } finally {
                    isRefreshingInvidious.set(false)
                }
            }
        }
        return LinkedHashSet<String>().apply {
            addAll(cachedInvidiousUrls)
            addAll(defaultInvidiousFallbacks)
        }.toList()
    }

    internal const val DEFAULT_MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

    suspend fun resolveStream(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference = AudioQualityPreference.HIGH,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        proxyPipedStreams: Boolean = true,
        attemptStage: Int = 0,
        allowHeavyFallback: Boolean = true
    ): ResolvedAudioStream {
        // 1. Local device files
        if (track.source == TrackSource.LOCAL) {
            return ResolvedAudioStream(
                url = track.streamUrl,
                resolvedVia = "Direct",
                audioCodecLabel = "HI-RES"
            )
        }

        val effectiveAudioQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
        val streamCacheKey = "v2|${track.id}|${effectiveAudioQuality.name}|${audioFormat.name}"
        if (attemptStage == 0) {
            val cached = resolvedStreamCache[streamCacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) < STREAM_CACHE_TTL_MS) {
                return cached.stream
            }
            // Single-flight deduplication: if a prefetch or rapid double-tap is already resolving
            // this exact song, join that in-flight result instead of firing a duplicate InnerTube storm!
            val existingInFlight = inFlightStreamResolutions[streamCacheKey]
            if (existingInFlight != null) {
                val joined = withTimeoutOrNull(10_500L) {
                    runCatching { existingInFlight.await() }.getOrNull()
                }
                if (joined != null && joined.url.startsWith("http", ignoreCase = true)) {
                    return joined
                }
            }
            val newDeferred = kotlinx.coroutines.CompletableDeferred<ResolvedAudioStream>()
            val racer = inFlightStreamResolutions.putIfAbsent(streamCacheKey, newDeferred)
            if (racer != null) {
                val joined = withTimeoutOrNull(10_500L) {
                    runCatching { racer.await() }.getOrNull()
                }
                if (joined != null && joined.url.startsWith("http", ignoreCase = true)) {
                    return joined
                }
            } else {
                return try {
                    val result = resolveStreamInternal(
                        track = track,
                        streamCacheKey = streamCacheKey,
                        preferredPipedBaseUrl = preferredPipedBaseUrl,
                        audiusApi = audiusApi,
                        pipedApi = pipedApi,
                        audioQuality = effectiveAudioQuality,
                        audioFormat = audioFormat,
                        proxyPipedStreams = proxyPipedStreams,
                        attemptStage = 0,
                        allowHeavyFallback = allowHeavyFallback
                    )
                    if (result.url.startsWith("http", ignoreCase = true)) {
                        putResolvedStreamCache(streamCacheKey, result)
                    }
                    newDeferred.complete(result)
                    result
                } catch (t: Throwable) {
                    newDeferred.completeExceptionally(t)
                    throw t
                } finally {
                    inFlightStreamResolutions.remove(streamCacheKey, newDeferred)
                }
            }
        } else {
            val prefix = "v2|${track.id}|"
            resolvedStreamCache.keys.filter { it.startsWith(prefix) }.forEach {
                resolvedStreamCache.remove(it)
            }
            inFlightStreamResolutions.keys.filter { it.startsWith(prefix) }.forEach { k ->
                inFlightStreamResolutions.remove(k)?.cancel()
            }
        }

        return resolveStreamInternal(
            track = track,
            streamCacheKey = streamCacheKey,
            preferredPipedBaseUrl = preferredPipedBaseUrl,
            audiusApi = audiusApi,
            pipedApi = pipedApi,
            audioQuality = effectiveAudioQuality,
            audioFormat = audioFormat,
            proxyPipedStreams = proxyPipedStreams,
            attemptStage = attemptStage,
            allowHeavyFallback = allowHeavyFallback
        )
    }

    private suspend fun resolveStreamInternal(
        track: Track,
        streamCacheKey: String,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        proxyPipedStreams: Boolean,
        attemptStage: Int,
        allowHeavyFallback: Boolean = true
    ): ResolvedAudioStream {

        // 2. Direct Official JioSaavn HD tracks (or any track already paired with a verified Saavn CDN URL)
        if (track.streamUrl.startsWith("https://") &&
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

        // 3.2 SoundCloud v2 public tracks — fast ~80-150ms progressive MP3 / HLS resolution
        if (track.source == TrackSource.SOUNDCLOUD || track.streamUrl.startsWith("sc://")) {
            val scResolved = withTimeoutOrNull(5_500L) {
                runCatching {
                    SoundCloudApiClient.resolvePlayableStream(
                        track = track,
                        preferHls = attemptStage > 0
                    )
                }.getOrNull()
            }
            if (scResolved != null) {
                return scResolved
            }
        }

        var videoId = extractVideoId(track).ifBlank { catalogVideoIdCache[track.id].orEmpty() }

        // 3.5. Studio Catalog tracks (Deezer / Apple Music): race STRICT verified JioSaavn 320kbps match
        //      in parallel with YouTube Music official song videoId lookup + direct stream resolution!
        if (videoId.isBlank() && (track.source == TrackSource.CATALOG_HD || track.streamUrl.startsWith("catalog://"))) {
            val resolvedPair = coroutineScope {
                val saavnDirectJob = async {
                    if (attemptStage == 0) {
                        withTimeoutOrNull(4_200L) {
                            resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality)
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
            resolvedPair.first?.let { hit ->
                Log.i(BYPASS_TAG, "Catalog fast-resolved '${track.title}' via verified 320kbps studio match")
                return hit
            }
            if (resolvedPair.second.isNotBlank()) {
                videoId = resolvedPair.second
                catalogVideoIdCache[track.id] = videoId
            }
        }

        val isGeneralYouTubeVideo = track.genre.equals("YouTube", ignoreCase = true)
        val allowCrossCatalog = !isGeneralYouTubeVideo && !isSpecialYouTubeVariant(track.title)

        // 3.8 Reuse verified audio already resolved from Video mode for this exact YouTube video
        if (attemptStage == 0 && videoId.length == 11) {
            val cachedVideoAudio = getCachedVerifiedVideoAudio(videoId)
            if (cachedVideoAudio != null &&
                (audioFormat != AudioFormatPreference.OPUS || cachedVideoAudio.audioCodecLabel.contains("Opus", ignoreCase = true)) &&
                !YouTubeMusicInnerTubeClient.isStreamDurationTruncated(cachedVideoAudio.durationMs, track.durationSeconds)
            ) {
                putResolvedStreamCache(streamCacheKey, cachedVideoAudio)
                Log.i(BYPASS_TAG, "Reusing verified Video-Audio stream for '${track.title}' (${cachedVideoAudio.audioCodecLabel})")
                return cachedVideoAudio
            }
        }

        val unprobedAudioFallbacks = java.util.concurrent.CopyOnWriteArrayList<ResolvedAudioStream>()
        val seenUnprobedUrls = ConcurrentHashMap.newKeySet<String>()
        fun collectUnprobedFallback(candidate: ResolvedAudioStream?) {
            if (candidate == null) return
            val u = candidate.url
            if (!u.startsWith("http", ignoreCase = true)) return
            if (YouTubeMusicInnerTubeClient.isStreamDurationTruncated(candidate.durationMs, track.durationSeconds)) return
            if (seenUnprobedUrls.add(u)) {
                val alignedHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                    url = u,
                    preferredHeaders = candidate.requestHeaders
                )
                unprobedAudioFallbacks.add(
                    if (alignedHeaders != candidate.requestHeaders) {
                        candidate.copy(requestHeaders = alignedHeaders)
                    } else {
                        candidate
                    }
                )
            }
        }

        // 4. Sticky Hybrid M4A / AAC Resolution for YouTube Music / Video-ID tracks:
        //    Gives the currently winning sticky API (default: InnerTube M4A) immediate priority so
        //    subsequent songs consistently use the working API; if it misses or takes >680ms, backup
        //    engines (LibreTube M4A, JioSaavn 320K AAC, Video-Audio M4A, and staggered Invidious/Piped
        //    proxy rescue) wake up immediately and whichever succeeds gets promoted for future songs!
        if (attemptStage == 0 && videoId.isNotBlank()) {
            val allowSaavnRacer = allowCrossCatalog && audioFormat != AudioFormatPreference.OPUS
            val includeVideoAudioBridge = isGeneralYouTubeVideo || track.streamUrl.startsWith("yt://")
            val activeLeader = selectActiveLeaderEngine(
                preferred = preferredHybridEngine,
                allowSaavn = allowSaavnRacer,
                allowVideoBridge = includeVideoAudioBridge
            )
            val effectiveLeader = if (!allowHeavyFallback && activeLeader != HybridAudioEngine.SAAVN_AAC) {
                HybridAudioEngine.INNERTUBE_M4A
            } else {
                activeLeader
            }
            val validator: (ResolvedAudioStream) -> Boolean = { candidate ->
                isStreamPlayableAndFullLength(candidate, track.durationSeconds)
            }
            val parallelHit = withTimeoutOrNull(if (allowHeavyFallback) 9_800L else 5_500L) {
                coroutineScope {
                    val winnerChannel = Channel<Pair<HybridAudioEngine, ResolvedAudioStream>>(Channel.UNLIMITED)
                    val leaderFinishedEmpty = kotlinx.coroutines.CompletableDeferred<Unit>()
                    val totalRacers = (if (allowHeavyFallback) 3 else 1) +
                        (if (allowSaavnRacer) 1 else 0) +
                        (if (allowHeavyFallback && includeVideoAudioBridge) 1 else 0)
                    val remaining = AtomicInteger(totalRacers)

                    suspend fun awaitTurn(engine: HybridAudioEngine) {
                        if (engine != effectiveLeader) {
                            val delayMs = if (preferLowCpuResolution) LOW_RAM_STICKY_HEAD_START_MS else STICKY_HEAD_START_MS
                            withTimeoutOrNull(delayMs) { leaderFinishedEmpty.await() }
                        }
                    }

                    // Racer 1: Strict verified JioSaavn 320kbps studio AAC (kept 100% intact!)
                    if (allowSaavnRacer) {
                        launch(Dispatchers.IO) {
                            try {
                                awaitTurn(HybridAudioEngine.SAAVN_AAC)
                                val saavnHit = withTimeoutOrNull(4_500L) {
                                    resolveFastJioSaavnMatch(
                                        track = track,
                                        audioQuality = audioQuality,
                                        minScore = STRICT_CROSS_CATALOG_MIN_SCORE
                                    )
                                }
                                if (saavnHit != null) {
                                    winnerChannel.trySend(HybridAudioEngine.SAAVN_AAC to saavnHit)
                                } else if (effectiveLeader == HybridAudioEngine.SAAVN_AAC) {
                                    leaderFinishedEmpty.complete(Unit)
                                }
                            } finally {
                                if (effectiveLeader == HybridAudioEngine.SAAVN_AAC) leaderFinishedEmpty.complete(Unit)
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    // Racer 2: Parallel InnerTube M4A (with sticky InnerTube client priority + staggered iOS HLS)
                    launch(Dispatchers.IO) {
                        try {
                            awaitTurn(HybridAudioEngine.INNERTUBE_M4A)
                            val ytHit = YouTubeMusicInnerTubeClient.resolveAudioStreamParallel(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = false,
                                expectedDurationSeconds = track.durationSeconds,
                                timeoutMs = if (allowHeavyFallback) 7_500L else 4_500L,
                                streamValidator = validator,
                                onUnvalidatedCandidate = ::collectUnprobedFallback
                            )
                            if (ytHit != null) {
                                winnerChannel.trySend(HybridAudioEngine.INNERTUBE_M4A to ytHit)
                            } else if (effectiveLeader == HybridAudioEngine.INNERTUBE_M4A) {
                                leaderFinishedEmpty.complete(Unit)
                            }
                        } finally {
                            if (effectiveLeader == HybridAudioEngine.INNERTUBE_M4A) leaderFinishedEmpty.complete(Unit)
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    // Racer 3: LibreTube Full-Local (NewPipeExtractor direct YouTube M4A/Opus extraction)
                    // On low-RAM devices (e.g. Samsung F13), delay heavy Rhino JS extraction so fast HTTP
                    // InnerTube/Saavn racers win first without spiking CPU & heap RAM on every play tap.
                    // During background prefetch on low-RAM phones (allowHeavyFallback == false), skip completely!
                    if (allowHeavyFallback) {
                        launch(Dispatchers.IO) {
                            try {
                                if (preferLowCpuResolution && activeLeader != HybridAudioEngine.LIBRETUBE_M4A) {
                                    withTimeoutOrNull(LOW_RAM_HEAVY_RACER_DELAY_MS) { leaderFinishedEmpty.await() }
                                } else {
                                    awaitTurn(HybridAudioEngine.LIBRETUBE_M4A)
                                }
                                val npHit = withTimeoutOrNull(8_000L) {
                                    runCatching {
                                        LibreTubeLocalExtractor.resolveDetailedStream(
                                            videoIdOrUrl = videoId,
                                            quality = audioQuality,
                                            format = audioFormat,
                                            streamValidator = validator,
                                            onUnvalidatedCandidate = ::collectUnprobedFallback
                                        )
                                    }.onFailure {
                                        Log.d(BYPASS_TAG, "NewPipe Stage 0 miss for $videoId: ${it.message}")
                                    }.getOrNull()
                                }
                                if (npHit != null) {
                                    winnerChannel.trySend(HybridAudioEngine.LIBRETUBE_M4A to npHit)
                                } else if (activeLeader == HybridAudioEngine.LIBRETUBE_M4A) {
                                    leaderFinishedEmpty.complete(Unit)
                                }
                            } finally {
                                if (activeLeader == HybridAudioEngine.LIBRETUBE_M4A) leaderFinishedEmpty.complete(Unit)
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    // Racer 4: Direct YouTube Video-Audio M4A Bridge
                    if (allowHeavyFallback && includeVideoAudioBridge) {
                        launch(Dispatchers.IO) {
                            try {
                                if (preferLowCpuResolution && activeLeader != HybridAudioEngine.VIDEO_AUDIO_M4A) {
                                    withTimeoutOrNull(LOW_RAM_HEAVY_RACER_DELAY_MS) { leaderFinishedEmpty.await() }
                                } else {
                                    awaitTurn(HybridAudioEngine.VIDEO_AUDIO_M4A)
                                }
                                val videoAudio = withTimeoutOrNull(7_800L) {
                                    YouTubeVideoClient.resolveAudioOnlyFromVideo(
                                        videoId = videoId,
                                        pipedApi = pipedApi,
                                        pipedBaseUrl = preferredPipedBaseUrl
                                    )
                                }
                                if (videoAudio != null) {
                                    collectUnprobedFallback(videoAudio)
                                }
                                if (videoAudio != null && validator(videoAudio)) {
                                    winnerChannel.trySend(HybridAudioEngine.VIDEO_AUDIO_M4A to videoAudio)
                                } else if (activeLeader == HybridAudioEngine.VIDEO_AUDIO_M4A) {
                                    leaderFinishedEmpty.complete(Unit)
                                }
                            } finally {
                                if (activeLeader == HybridAudioEngine.VIDEO_AUDIO_M4A) leaderFinishedEmpty.complete(Unit)
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    // Racer 5: Staggered Invidious / Piped Proxy Rescue inside Stage 0
                    // Wakes up after 1.35s standard / 2.6s low-RAM (or immediately if leader finishes empty)
                    // so carrier/ISP IPs where YouTube enforces strict PO-tokens still resolve YouTube audio swiftly!
                    if (allowHeavyFallback) {
                        launch(Dispatchers.IO) {
                            try {
                                val proxyDelayMs = if (preferLowCpuResolution) LOW_RAM_PROXY_RESCUE_DELAY_MS else PROXY_RESCUE_DELAY_MS
                                withTimeoutOrNull(proxyDelayMs) { leaderFinishedEmpty.await() }
                                val proxyHit = withTimeoutOrNull(6_800L) {
                                    coroutineScope {
                                        val proxyCh = Channel<ResolvedAudioStream>(Channel.UNLIMITED)
                                        val proxyRem = AtomicInteger(2)
                                        launch(Dispatchers.IO) {
                                            try {
                                                tryInvidiousInstances(
                                                    videoId = videoId,
                                                    audioQuality = audioQuality,
                                                    audioFormat = audioFormat,
                                                    expectedDurationSeconds = track.durationSeconds,
                                                    onUnvalidatedCandidate = ::collectUnprobedFallback
                                                )?.let { proxyCh.trySend(it) }
                                            } finally {
                                                if (proxyRem.decrementAndGet() == 0) proxyCh.close()
                                            }
                                        }
                                        launch(Dispatchers.IO) {
                                            try {
                                                tryPipedInstances(
                                                    videoId = videoId,
                                                    preferredBaseUrl = preferredPipedBaseUrl,
                                                    pipedApi = pipedApi,
                                                    audioQuality = audioQuality,
                                                    audioFormat = audioFormat,
                                                    proxyPipedStreams = proxyPipedStreams,
                                                    expectedDurationSeconds = track.durationSeconds,
                                                    onUnvalidatedCandidate = ::collectUnprobedFallback
                                                )?.let { proxyCh.trySend(it) }
                                            } finally {
                                                if (proxyRem.decrementAndGet() == 0) proxyCh.close()
                                            }
                                        }
                                        val firstProxy = proxyCh.receiveCatching().getOrNull()
                                        coroutineContext.cancelChildren()
                                        firstProxy
                                    }
                                }
                                if (proxyHit != null) {
                                    winnerChannel.trySend(HybridAudioEngine.INNERTUBE_M4A to proxyHit)
                                }
                            } finally {
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    val winner = winnerChannel.receiveCatching().getOrNull()
                    coroutineContext.cancelChildren()
                    winner
                }
            }

            if (parallelHit != null) {
                val (winningEngine, winningStream) = parallelHit
                reportEngineSuccess(winningEngine)
                putResolvedStreamCache(streamCacheKey, winningStream)
                if (winningStream.url.contains("saavncdn", ignoreCase = true)) {
                    lastVerifiedSaavnUrlByTrack[track.id] = winningStream.url
                }
                Log.i(BYPASS_TAG, "Hybrid sticky-resolved '${track.title}' via $winningEngine (${winningStream.resolvedVia}, ${winningStream.audioCodecLabel} ${winningStream.bitrateKbps}kbps)")
                return winningStream
            }
            if (!allowHeavyFallback) {
                throw IllegalStateException("Lightweight prefetch missed for '${track.title}'")
            }
        }

        // 5. Stage 1 recovery:
        //    If Stage 0 was playing a verified JioSaavn studio track, step down bitrate (320 -> 160kbps)
        //    on the EXACT same studio song instantly instead of switching sources!
        if (attemptStage == 1) {
            val prevSaavnUrl = lastVerifiedSaavnUrlByTrack.remove(track.id)
            if (!prevSaavnUrl.isNullOrBlank() && prevSaavnUrl.contains("saavncdn", ignoreCase = true)) {
                val (steppedUrl, steppedKbps) = SaavnApiClient.adjustBitrateUrl(prevSaavnUrl, audioQuality, 1)
                if (!steppedUrl.equals(prevSaavnUrl, ignoreCase = true)) {
                    Log.i(BYPASS_TAG, "Stage 1 instant bitrate step-down to ${steppedKbps}kbps on same studio stream for '${track.title}'")
                    return ResolvedAudioStream(
                        url = steppedUrl,
                        resolvedVia = "Direct",
                        audioCodecLabel = "AAC",
                        bitrateKbps = steppedKbps,
                        durationMs = track.durationSeconds * 1000L
                    )
                }
            }
        }

        if (attemptStage == 1 && videoId.isNotBlank()) {
            val validator: (ResolvedAudioStream) -> Boolean = { candidate ->
                isStreamPlayableAndFullLength(candidate, track.durationSeconds)
            }
            val allowSaavnFallback = allowCrossCatalog && audioFormat != AudioFormatPreference.OPUS
            val stage1Hit = withTimeoutOrNull(8_500L) {
                coroutineScope {
                    val winnerChannel = Channel<ResolvedAudioStream>(Channel.UNLIMITED)
                    val remaining = AtomicInteger(if (allowSaavnFallback) 3 else 2)

                    if (allowSaavnFallback) {
                        launch(Dispatchers.IO) {
                            try {
                                val saavnHit = withTimeoutOrNull(4_200L) {
                                    resolveFastJioSaavnMatch(
                                        track = track,
                                        audioQuality = audioQuality,
                                        minScore = STRICT_CROSS_CATALOG_MIN_SCORE
                                    )
                                }
                                if (saavnHit != null) winnerChannel.trySend(saavnHit)
                            } finally {
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    launch(Dispatchers.IO) {
                        try {
                            val ytHit = YouTubeMusicInnerTubeClient.resolveAudioStreamParallel(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = true,
                                expectedDurationSeconds = track.durationSeconds,
                                timeoutMs = 6_500L,
                                streamValidator = validator,
                                onUnvalidatedCandidate = ::collectUnprobedFallback
                            )
                            if (ytHit != null) winnerChannel.trySend(ytHit)
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    launch(Dispatchers.IO) {
                        try {
                            val npHit = runCatching {
                                LibreTubeLocalExtractor.resolveDetailedStream(
                                    videoIdOrUrl = videoId,
                                    quality = audioQuality,
                                    format = audioFormat,
                                    preferHls = true,
                                    streamValidator = validator,
                                    onUnvalidatedCandidate = ::collectUnprobedFallback
                                )
                            }.getOrNull()
                            if (npHit != null) {
                                winnerChannel.trySend(npHit)
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    val winner = winnerChannel.receiveCatching().getOrNull()
                    coroutineContext.cancelChildren()
                    winner
                }
            }
            if (stage1Hit != null) {
                return stage1Hit
            }
        }

        // 6. Stage 2 recovery: STRICT verified JioSaavn / Audius CDN match (ONLY if exact same song!)
        if (attemptStage <= 2 && allowCrossCatalog) {
            val crossMatch = resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality)
            if (crossMatch != null) {
                return crossMatch
            }
        }

        // 7. Stage 3 / Fast Parallel Proxy & Video-Bridge Rescue for EXACT videoId:
        //    Races NewPipe + Piped (verified) + Invidious (verified) + LibreTube Video-Audio Bridge
        if (videoId.isNotBlank()) {
            val validator: (ResolvedAudioStream) -> Boolean = { candidate ->
                isStreamPlayableAndFullLength(candidate, track.durationSeconds)
            }
            val rescueWinner = withTimeoutOrNull(7_500L) {
                coroutineScope {
                    val winnerChannel = Channel<ResolvedAudioStream>(Channel.UNLIMITED)
                    val racerCount = if (attemptStage >= 2) 4 else 3
                    val remaining = AtomicInteger(racerCount)

                    if (attemptStage >= 2) {
                        launch(Dispatchers.IO) {
                            try {
                                val freshNewPipe = runCatching {
                                    LibreTubeLocalExtractor.resolveDetailedStream(
                                        videoIdOrUrl = videoId,
                                        quality = audioQuality,
                                        format = audioFormat,
                                        preferHls = true,
                                        streamValidator = validator,
                                        onUnvalidatedCandidate = ::collectUnprobedFallback
                                    )
                                }.getOrNull()
                                if (freshNewPipe != null) {
                                    winnerChannel.trySend(freshNewPipe)
                                }
                            } finally {
                                if (remaining.decrementAndGet() == 0) winnerChannel.close()
                            }
                        }
                    }

                    launch(Dispatchers.IO) {
                        try {
                            tryPipedInstances(
                                videoId = videoId,
                                preferredBaseUrl = preferredPipedBaseUrl,
                                pipedApi = pipedApi,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                proxyPipedStreams = proxyPipedStreams,
                                expectedDurationSeconds = track.durationSeconds,
                                onUnvalidatedCandidate = ::collectUnprobedFallback
                            )?.let { winnerChannel.trySend(it) }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    launch(Dispatchers.IO) {
                        try {
                            tryInvidiousInstances(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                expectedDurationSeconds = track.durationSeconds,
                                onUnvalidatedCandidate = ::collectUnprobedFallback
                            )?.let { winnerChannel.trySend(it) }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    launch(Dispatchers.IO) {
                        try {
                            val videoAudioBridge = runCatching {
                                YouTubeVideoClient.resolveVideoStream(
                                    videoId = videoId,
                                    pipedApi = pipedApi,
                                    pipedBaseUrl = preferredPipedBaseUrl
                                )
                            }.getOrNull()
                            if (videoAudioBridge != null && !videoAudioBridge.isEmbeddedFallback &&
                                !videoAudioBridge.audioOnlyUrl.isNullOrBlank() &&
                                videoAudioBridge.audioOnlyUrl.startsWith("http")
                            ) {
                                val audioUrl = videoAudioBridge.audioOnlyUrl
                                val alignedHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                                    url = audioUrl,
                                    preferredHeaders = videoAudioBridge.requestHeaders
                                ).ifEmpty {
                                    LibreTubeLocalExtractor.inferClientHeadersForUrl(audioUrl)
                                }
                                val bridged = ResolvedAudioStream(
                                    url = audioUrl,
                                    resolvedVia = videoAudioBridge.resolvedVia.ifBlank { "LibreTube Direct" },
                                    audioCodecLabel = videoAudioBridge.audioCodecLabel.ifBlank { "M4A" },
                                    requestHeaders = alignedHeaders,
                                    durationMs = videoAudioBridge.durationMs
                                )
                                collectUnprobedFallback(bridged)
                                if (validator(bridged)) {
                                    winnerChannel.trySend(bridged)
                                }
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }

                    val winner = winnerChannel.receiveCatching().getOrNull()
                    coroutineContext.cancelChildren()
                    winner
                }
            }
            if (rescueWinner != null) {
                putResolvedStreamCache(streamCacheKey, rescueWinner)
                return rescueWinner
            }
        }

        // 8. Soft Fallback: If strict probe validation timed out or got throttled on carrier/proxy networks
        //    but InnerTube / NewPipe / Piped / Invidious DID extract valid full-length audio URLs, hand the
        //    highest-priority M4A/HLS/Opus candidate to ExoPlayer (with exact &c=-matched CDN headers!).
        val bestSoftFallback = selectBestUnprobedAudioFallback(
            candidates = unprobedAudioFallbacks,
            audioFormat = audioFormat,
            expectedDurationSeconds = track.durationSeconds
        )
        if (bestSoftFallback != null) {
            Log.w(
                BYPASS_TAG,
                "Using best extracted audio fallback after probe misses for '${track.title}' via ${bestSoftFallback.resolvedVia} (${bestSoftFallback.audioCodecLabel})"
            )
            putResolvedStreamCache(streamCacheKey, bestSoftFallback)
            return bestSoftFallback
        }

        // NEVER fall back to an unrelated song! Report clearly if this exact track could not be streamed directly.
        if (videoId.isNotBlank()) {
            throw IllegalStateException("Audio stream temporarily unavailable. Tap Play to retry or skip.")
        }
        throw IllegalStateException("Unable to load this exact track right now. Tap Play to retry or skip.")
    }

    internal fun selectBestUnprobedAudioFallback(
        candidates: List<ResolvedAudioStream>,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
        expectedDurationSeconds: Int = 0
    ): ResolvedAudioStream? {
        val eligible = candidates.filter { cand ->
            cand.url.startsWith("http", ignoreCase = true) &&
                !YouTubeMusicInnerTubeClient.isStreamDurationTruncated(cand.durationMs, expectedDurationSeconds)
        }
        if (eligible.isEmpty()) return null
        return eligible.maxByOrNull { cand ->
            var score = 0
            val codec = cand.audioCodecLabel.uppercase()
            val isHls = isHlsStream(cand)
            val isM4a = codec.contains("M4A") || codec.contains("AAC")
            val isOpus = codec.contains("OPUS") || codec.contains("WEBM")
            score += when (audioFormat) {
                AudioFormatPreference.OPUS -> when {
                    isOpus -> 5_000
                    isM4a -> 4_000
                    isHls -> 3_500
                    else -> 2_000
                }
                AudioFormatPreference.M4A,
                AudioFormatPreference.AUTO -> when {
                    isM4a && !isHls -> 5_000
                    isHls -> 4_400
                    isOpus -> 3_600
                    else -> 2_000
                }
            }
            val via = cand.resolvedVia.uppercase()
            score += when {
                via.contains("INVIDIOUS") || via.contains("PIPED") -> 1_200
                via.contains("VR") || via.contains("IOS") || via.contains("TV") -> 1_000
                via.contains("NEWPIPE") || via.contains("LIBRETUBE") -> 900
                else -> 600
            }
            score += cand.bitrateKbps.coerceIn(0, 320)
            score
        }
    }

    fun findFastCachedDownloadCandidate(
        track: Track,
        audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO
    ): List<ResolvedAudioStream> {
        val out = ArrayList<ResolvedAudioStream>(2)
        val seen = HashSet<String>()
        val now = System.currentTimeMillis()
        fun addIfDirect(stream: ResolvedAudioStream?) {
            if (stream == null) return
            if (!stream.url.startsWith("http", ignoreCase = true) || isHlsStream(stream)) return
            if (seen.add(stream.url)) out.add(stream)
        }
        val keyPrefix = "v2|${track.id}|"
        resolvedStreamCache.entries
            .filter { it.key.startsWith(keyPrefix) && (now - it.value.cachedAtMs) < STREAM_CACHE_TTL_MS }
            .sortedByDescending { it.value.cachedAtMs }
            .forEach { addIfDirect(it.value.stream) }

        val videoId = extractVideoId(track).ifBlank { catalogVideoIdCache[track.id].orEmpty() }
        if (videoId.length == 11) {
            addIfDirect(getCachedVerifiedVideoAudio(videoId))
        }
        if (audioFormat != AudioFormatPreference.OPUS && out.size > 1) {
            out.sortByDescending {
                val c = it.audioCodecLabel.uppercase()
                if (c.contains("AAC") || c.contains("M4A")) 2 else 1
            }
        }
        return out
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

        // 2.5 Direct SoundCloud progressive MP3 / AAC download candidates
        if (track.source == TrackSource.SOUNDCLOUD || track.streamUrl.startsWith("sc://")) {
            val scStream = withTimeoutOrNull(4_500L) {
                runCatching {
                    SoundCloudApiClient.resolvePlayableStream(
                        track = track,
                        preferHls = false,
                        requireProgressiveOnly = true
                    )
                }.getOrNull()
            }
            addIfDirect(scStream)
            if (out.isNotEmpty()) return out
        }

        var videoId = extractVideoId(track).ifBlank { catalogVideoIdCache[track.id].orEmpty() }
        if (videoId.isBlank() && (track.source == TrackSource.CATALOG_HD || track.streamUrl.startsWith("catalog://"))) {
            videoId = withTimeoutOrNull(4_000L) { lookupBestYouTubeVideoId(track) }.orEmpty()
            if (videoId.isNotBlank()) catalogVideoIdCache[track.id] = videoId
        }

        val isGeneralYouTubeVideo = track.genre.equals("YouTube", ignoreCase = true)
        val allowCrossCatalog = !isGeneralYouTubeVideo && !isSpecialYouTubeVariant(track.title)

        // 3. Race YouTube InnerTube direct non-HLS stream + STRICT verified JioSaavn 320kbps AAC in parallel.
        // As soon as one finishes, give the sibling at most 1.5s for a secondary backup instead of blocking full timeout.
        val downloadValidator: (ResolvedAudioStream) -> Boolean = { cand ->
            !isHlsStream(cand) && isStreamPlayableAndFullLength(cand, track.durationSeconds)
        }
        val (ytDirect, saavnDirect) = coroutineScope {
            val ytJob = async {
                if (videoId.isNotBlank()) {
                    withTimeoutOrNull(6_500L) {
                        runCatching {
                            YouTubeMusicInnerTubeClient.resolveAudioStream(
                                videoId = videoId,
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = false,
                                expectedDurationSeconds = track.durationSeconds,
                                streamValidator = downloadValidator
                            )
                        }.getOrNull()
                    }
                } else null
            }
            val saavnJob = async {
                if (allowCrossCatalog) {
                    withTimeoutOrNull(5_500L) {
                        resolveFullLengthCrossCatalogAudio(track, audiusApi, audioQuality)
                    }
                } else null
            }
            val firstWinner = kotlinx.coroutines.selects.select<String?> {
                ytJob.onAwait { if (it != null) "yt" else null }
                saavnJob.onAwait { if (it != null) "saavn" else null }
            }
            val ytRes = if (firstWinner == "saavn") {
                withTimeoutOrNull(1_500L) { ytJob.await() }
            } else {
                ytJob.await()
            }
            val saavnRes = if (firstWinner == "yt") {
                withTimeoutOrNull(1_500L) { saavnJob.await() }
            } else {
                saavnJob.await()
            }
            ytRes to saavnRes
        }

        // Prefer reliable verified JioSaavn 320kbps AAC first for normal songs, then YouTube M4A/direct audio
        if (allowCrossCatalog && audioFormat != AudioFormatPreference.OPUS) {
            addIfDirect(saavnDirect)
            addIfDirect(ytDirect)
        } else {
            addIfDirect(ytDirect)
            addIfDirect(saavnDirect)
        }

        // 4. Only run NewPipe / Piped / Invidious if no direct stream succeeded yet (avoids multi-second delay on valid streams!)
        if (out.isEmpty() && videoId.isNotBlank()) {
            val newPipe = withTimeoutOrNull(5_500L) {
                runCatching {
                    LibreTubeLocalExtractor.resolveDetailedStream(
                        videoIdOrUrl = videoId,
                        quality = audioQuality,
                        format = audioFormat,
                        streamValidator = downloadValidator
                    )
                }.getOrNull()
            }
            if (newPipe != null) {
                addIfDirect(newPipe)
            }
        }

        if (out.isEmpty() && videoId.isNotBlank()) {
            withTimeoutOrNull(4_500L) {
                tryPipedInstances(videoId, preferredPipedBaseUrl, pipedApi, audioQuality, audioFormat, proxyPipedStreams, track.durationSeconds)
            }?.let { addIfDirect(it) }
            if (out.isEmpty()) {
                withTimeoutOrNull(4_500L) {
                    tryInvidiousInstances(videoId, audioQuality, audioFormat, track.durationSeconds)
                }?.let { addIfDirect(it) }
            }
        }

        return out
    }

    fun isHlsStream(stream: ResolvedAudioStream): Boolean {
        val lower = stream.url.lowercase()
        return stream.audioCodecLabel.contains("HLS", ignoreCase = true) ||
            lower.contains(".m3u8") ||
            lower.contains("manifest.googlevideo.com") ||
            lower.contains("/manifest/") ||
            lower.contains("hls_variant") ||
            lower.contains("hls_playlist") ||
            lower.contains("/playlist/index")
    }

    /**
     * Quick HTTP probe verifying a resolved stream URL actually returns audio (200/206)
     * AND isn't a truncated ~1:31 preview payload or an HTML error page.
     *
     * For `googlevideo.com`, tries YouTube's `&range=0-16383` query parameter FIRST and
     * automatically retries with standard HTTP `Range: bytes=0-16383` header on HTTP 403/400
     * (many LibreTube/NewPipe/iOS streams reject query-range while working cleanly with HTTP Range!).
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
        val clenFromUrl = probeClenUrlRegex.find(url)
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L

        fun buildProbeHeaders(reqBuilder: Request.Builder, targetUrl: String = url) {
            val effectiveHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                url = targetUrl,
                preferredHeaders = stream.requestHeaders
            )
            var hasUa = false
            effectiveHeaders.forEach { (k, v) ->
                if (v.isNotBlank()) {
                    reqBuilder.header(k, v)
                    if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                }
            }
            if (!hasUa) {
                reqBuilder.header("User-Agent", DEFAULT_MOBILE_USER_AGENT)
            }
        }

        fun executeMidStreamProbe(midStart: Long, midEnd: Long, useQueryRange: Boolean): Boolean {
            return runCatching {
                val midUrl = if (useQueryRange) {
                    com.example.player.YouTubeChunkedDataSource.withRangeQueryParam(url, midStart, midEnd)
                } else {
                    url
                }
                val mReq = Request.Builder().url(midUrl)
                if (!useQueryRange) {
                    mReq.header("Range", "bytes=$midStart-$midEnd")
                }
                buildProbeHeaders(mReq, midUrl)
                NetworkModule.fastProbeHttpClient.newCall(mReq.build()).execute().use { mResp ->
                    if (mResp.code !in 200..299) return@use false
                    val mCt = mResp.header("Content-Type").orEmpty().lowercase()
                    if (mCt.contains("text/html") || mCt.contains("application/json")) return@use false
                    mResp.body?.byteStream()?.use { input ->
                        input.read(ByteArray(64)) > 0
                    } == true
                }
            }.getOrDefault(false)
        }

        fun executeProbe(useQueryRange: Boolean): Boolean {
            val headOutcome = runCatching {
                val probeUrl = if (isGoogleVideo && useQueryRange) {
                    com.example.player.YouTubeChunkedDataSource.withRangeQueryParam(url, 0L, 4095L)
                } else {
                    url
                }
                val reqBuilder = Request.Builder().url(probeUrl)
                if (!isHls && !(isGoogleVideo && useQueryRange)) {
                    reqBuilder.header("Range", "bytes=0-4095")
                }
                buildProbeHeaders(reqBuilder, probeUrl)
                NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code !in 200..299 && resp.code != 302 && resp.code != 301) return@use (false to 0L)
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (!isHls && (contentType.contains("text/html") || contentType.contains("application/json"))) {
                        return@use (false to 0L)
                    }
                    if (isHls && resp.code == 200) {
                        val playlistText = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        if (!playlistText.contains("#EXTM3U")) {
                            return@use (false to 0L)
                        }
                        val firstChild = playlistText.lineSequence().firstNotNullOfOrNull { rawLine ->
                            val line = rawLine.trim()
                            when {
                                line.startsWith("http") -> line
                                line.contains("URI=\"http", ignoreCase = true) ->
                                    probeUriAttrRegex.find(line)?.groupValues?.getOrNull(1)
                                else -> null
                            }
                        }
                        if (!firstChild.isNullOrBlank()) {
                            val childOk = runCatching {
                                val cReq = Request.Builder()
                                    .url(firstChild)
                                    .header("Range", "bytes=0-1023")
                                buildProbeHeaders(cReq, firstChild)
                                NetworkModule.fastProbeHttpClient.newCall(cReq.build()).execute().use { cr ->
                                    cr.code in 200..299
                                }
                            }.getOrDefault(true)
                            if (!childOk) return@use (false to 0L)
                        }
                    } else if (isGoogleVideo) {
                        val hasInitialPayload = runCatching {
                            resp.body?.byteStream()?.use { input ->
                                input.read(ByteArray(64)) > 0
                            } == true
                        }.getOrDefault(false)
                        if (!hasInitialPayload) return@use (false to 0L)
                    }

                    val contentRange = resp.header("Content-Range").orEmpty()
                    val totalBytes = when {
                        clenFromUrl > 0L -> clenFromUrl
                        contentRange.contains("/") -> contentRange.substringAfter("/", "").toLongOrNull() ?: 0L
                        resp.code == 200 && !isGoogleVideo -> resp.header("Content-Length")?.toLongOrNull() ?: 0L
                        else -> 0L
                    }

                    // For non-HLS streams, inspect clen / Content-Range total size to catch hidden ~1:31 truncated files
                    if (!isHls && expectedDurationSeconds >= 130 && stream.bitrateKbps >= 32 && totalBytes > 0L) {
                        val estSeconds = (totalBytes * 8L) / (stream.bitrateKbps.toLong() * 1000L)
                        val clearlyTruncated = estSeconds in 1L..55L ||
                            (expectedDurationSeconds >= 210 &&
                                stream.bitrateKbps >= 64 &&
                                estSeconds in 1L..95L &&
                                estSeconds < (expectedDurationSeconds * 55L / 100L))
                        if (clearlyTruncated) {
                            Log.w(BYPASS_TAG, "Rejected truncated stream (~${estSeconds}s vs expected ${expectedDurationSeconds}s)")
                            return@use (false to 0L)
                        }
                    }
                    (true to totalBytes)
                }
            }.getOrDefault(false to 0L)

            if (!headOutcome.first) return false
            // Run the mid-stream probe only after the head probe succeeds so failed/cancelled racers
            // never spawn uncancelled background OkHttp sockets contending with ExoPlayer streaming.
            val midTotalBytes = maxOf(clenFromUrl, headOutcome.second)
            if (isGoogleVideo && midTotalBytes > 512_000L) {
                val midRange = YouTubeVideoClient.buildMidStreamProbeRange(midTotalBytes)
                if (midRange != null && !executeMidStreamProbe(midRange.first, midRange.second, useQueryRange)) {
                    Log.w(BYPASS_TAG, "Rejected mid-stream 403/unseekable audio URL at byte ${midRange.first} (${stream.resolvedVia})")
                    return false
                }
            }
            return true
        }

        if (isGoogleVideo) {
            return executeProbe(useQueryRange = true) || executeProbe(useQueryRange = false)
        }
        return executeProbe(useQueryRange = false)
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

        if (track.source == TrackSource.SOUNDCLOUD || track.id.startsWith("sc_")) {
            val scRelated = runCatching {
                SoundCloudApiClient.fetchRelatedTracks(track.id, limit = 16)
            }.getOrDefault(emptyList()).filter { it.id != track.id }
            if (scRelated.size >= 3) return scRelated.take(15)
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

            val scSearchHits = runCatching {
                SoundCloudApiClient.searchTracks(query, page = 1, limit = 15, requireFullLength = true)
            }.getOrDefault(emptyList())
            if (scSearchHits.isNotEmpty()) return scSearchHits.filter { it.id != track.id }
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

        val scored = candidates.map { c ->
            val baseScore = evaluateCrossCatalogMatch(
                rawWantTitle = track.title,
                rawWantArtist = track.artistName,
                wantDurationSec = track.durationSeconds,
                candTitle = c.title,
                candArtist = c.artistName,
                candDurationSec = c.durationSeconds,
                allowVideoIntroSlack = true
            )
            val popularityTieBreaker = if (baseScore > 0.0 && c.playCount >= 1_000_000L) 0.03 else 0.0
            c to (baseScore + popularityTieBreaker)
        }

        val best = scored.maxByOrNull { it.second } ?: return ""
        if (best.second < STRICT_YT_LOOKUP_MIN_SCORE) {
            Log.w(BYPASS_TAG, "Rejected unrelated YouTube lookup for '${track.title}' (best='${best.first.title}', score=${best.second})")
            return ""
        }
        return extractVideoId(best.first)
    }

    fun lookupVideoIdForTrack(track: Track): String {
        val direct = extractVideoId(track)
        if (direct.length == 11) return direct
        catalogVideoIdCache[track.id]?.takeIf { it.length == 11 }?.let { return it }
        val resolved = lookupBestYouTubeVideoId(track)
        if (resolved.length == 11) {
            catalogVideoIdCache[track.id] = resolved
        }
        return resolved
    }

    fun extractVideoId(track: Track): String {
        val raw = when {
            track.streamUrl.startsWith("yt://") -> track.streamUrl.removePrefix("yt://")
            track.streamUrl.startsWith("piped://") -> track.streamUrl.removePrefix("piped://")
            track.id.length == 11 && !track.id.contains("/") && !track.id.startsWith("sv_") &&
                !track.id.startsWith("dz_") && !track.id.startsWith("it_") &&
                !track.id.startsWith("sc_") -> track.id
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

    private fun rankCandidatesByQuality(
        candidates: List<CandidateFormat>,
        quality: AudioQualityPreference
    ): List<CandidateFormat> {
        if (candidates.isEmpty()) return emptyList()
        val sortedAsc = candidates.sortedBy { it.bitrateKbps }
        val effective = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(quality)
        return when (effective) {
            AudioQualityPreference.AUTO -> sortedAsc.sortedBy { abs(it.bitrateKbps - 192) }
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> sortedAsc.reversed()
            AudioQualityPreference.HIGH -> sortedAsc.sortedBy { abs(it.bitrateKbps - 256) }
            AudioQualityPreference.MEDIUM -> sortedAsc.sortedBy { abs(it.bitrateKbps - 160) }
            AudioQualityPreference.LOW -> sortedAsc.sortedBy { abs(it.bitrateKbps - 96) }
            AudioQualityPreference.ULTRA_LOW -> sortedAsc.sortedBy { if (it.bitrateKbps >= 32) it.bitrateKbps else Int.MAX_VALUE }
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
        proxyPipedStreams: Boolean,
        expectedDurationSeconds: Int = 0,
        onUnvalidatedCandidate: ((ResolvedAudioStream) -> Unit)? = null
    ): ResolvedAudioStream? {
        val candidates = getCachedOrDefaultPipedHosts(preferredBaseUrl, pipedApi)
        val headers = mapOf("User-Agent" to DEFAULT_MOBILE_USER_AGENT)
        for (base in candidates.take(3)) {
            val streamList = runCatching {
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

                val rawAudio = resp.audioStreams.orEmpty()
                    .filter { !it.url.isNullOrBlank() && it.url.startsWith("http") }
                    .map { dto ->
                        val mime = dto.mimeType.orEmpty().lowercase()
                        val codec = when {
                            mime.contains("mp4") || dto.codec.orEmpty().contains("mp4a", true) -> "M4A"
                            mime.contains("opus") || mime.contains("webm") -> "Opus"
                            else -> dto.codec?.uppercase()?.takeIf { it.isNotBlank() } ?: "M4A"
                        }
                        CandidateFormat(
                            url = dto.url.orEmpty(),
                            mime = mime,
                            bitrateKbps = ((dto.bitrate ?: 0) / 1000).coerceAtLeast(1),
                            codecLabel = codec
                        )
                    }

                val preferredBucket = when (audioFormat) {
                    AudioFormatPreference.M4A,
                    AudioFormatPreference.AUTO -> rawAudio.filter { it.mime.contains("mp4") }
                    AudioFormatPreference.OPUS -> rawAudio.filter { it.mime.contains("webm") || it.mime.contains("opus") }
                }
                val alternateBucket = rawAudio.filterNot { it in preferredBucket }
                val orderedAudio = rankCandidatesByQuality(preferredBucket, audioQuality) +
                    rankCandidatesByQuality(alternateBucket, audioQuality)

                val out = mutableListOf<ResolvedAudioStream>()
                val seenUrls = HashSet<String>()
                orderedAudio.forEach { cand ->
                    if (seenUrls.add(cand.url)) {
                        out.add(
                            ResolvedAudioStream(
                                url = cand.url,
                                resolvedVia = if (proxyPipedStreams) "Piped Proxy" else "Direct",
                                audioCodecLabel = cand.codecLabel,
                                bitrateKbps = cand.bitrateKbps,
                                relatedTracks = related,
                                chapters = chapters,
                                requestHeaders = headers
                            )
                        )
                    }
                }
                val hlsUrl = resp.hls?.takeIf { it.startsWith("http") }
                if (hlsUrl != null && seenUrls.add(hlsUrl)) {
                    out.add(
                        ResolvedAudioStream(
                            url = hlsUrl,
                            resolvedVia = "Piped HLS",
                            audioCodecLabel = "HLS",
                            relatedTracks = related,
                            chapters = chapters,
                            requestHeaders = headers
                        )
                    )
                }
                // Muxed progressive MP4 streams as last-ditch Piped fallback
                resp.videoStreams.orEmpty()
                    .filter { !it.videoOnly && !it.url.isNullOrBlank() && it.url.startsWith("http") }
                    .forEach { vs ->
                        val url = vs.url.orEmpty()
                        if (seenUrls.add(url)) {
                            out.add(
                                ResolvedAudioStream(
                                    url = url,
                                    resolvedVia = if (proxyPipedStreams) "Piped Proxy" else "Direct",
                                    audioCodecLabel = "MP4",
                                    bitrateKbps = 128,
                                    relatedTracks = related,
                                    chapters = chapters,
                                    requestHeaders = headers
                                )
                            )
                        }
                    }
                out
            }.getOrDefault(emptyList())

            for (cand in streamList) {
                onUnvalidatedCandidate?.invoke(cand)
                if (isStreamPlayableAndFullLength(cand, expectedDurationSeconds)) {
                    return cand
                }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Live Public Invidious Proxies
    // -------------------------------------------------------------------------
    private fun tryInvidiousInstances(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        expectedDurationSeconds: Int = 0,
        onUnvalidatedCandidate: ((ResolvedAudioStream) -> Unit)? = null
    ): ResolvedAudioStream? {
        val client = NetworkModule.fastProbeHttpClient
        val hosts = getCachedOrDefaultInvidiousHosts()
        val headers = mapOf("User-Agent" to DEFAULT_MOBILE_USER_AGENT)

        for (base in hosts.take(3)) {
            val streamList = runCatching {
                val req = Request.Builder()
                    .url("$base/api/v1/videos/$videoId?fields=adaptiveFormats,formatStreams,hlsUrl,lengthSeconds")
                    .header("User-Agent", DEFAULT_MOBILE_USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList<ResolvedAudioStream>()
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val durationMs = json.optLong("lengthSeconds", 0L) * 1000L

                    data class InvFormat(val itag: String, val directUrl: String?, val mime: String, val kbps: Int)
                    val adaptiveList = mutableListOf<InvFormat>()
                    val adaptive = json.optJSONArray("adaptiveFormats")
                    if (adaptive != null) {
                        for (i in 0 until adaptive.length()) {
                            val fmt = adaptive.optJSONObject(i) ?: continue
                            val type = fmt.optString("type").lowercase()
                            if (!type.startsWith("audio/")) continue
                            val bitrateBps = fmt.optString("bitrate").toIntOrNull() ?: fmt.optInt("bitrate", 0)
                            val kbps = (bitrateBps / 1000).coerceAtLeast(1)
                            val itag = fmt.optString("itag").trim()
                            val direct = fmt.optString("url").takeIf { it.startsWith("http") }
                            if (itag.isNotBlank() || direct != null) {
                                adaptiveList.add(InvFormat(itag, direct, type, kbps))
                            }
                        }
                    }

                    val preferredAdaptive = when (audioFormat) {
                        AudioFormatPreference.M4A,
                        AudioFormatPreference.AUTO -> adaptiveList.filter { it.mime.contains("mp4") }
                        AudioFormatPreference.OPUS -> adaptiveList.filter { it.mime.contains("webm") || it.mime.contains("opus") }
                    }
                    val alternateAdaptive = adaptiveList.filterNot { it in preferredAdaptive }

                    fun rankInv(items: List<InvFormat>): List<InvFormat> {
                        val sortedAsc = items.sortedBy { it.kbps }
                        val effective = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(audioQuality)
                        return when (effective) {
                            AudioQualityPreference.AUTO -> sortedAsc.sortedBy { abs(it.kbps - 192) }
                            AudioQualityPreference.LOSSLESS,
                            AudioQualityPreference.VERY_HIGH -> sortedAsc.reversed()
                            AudioQualityPreference.HIGH -> sortedAsc.sortedBy { abs(it.kbps - 256) }
                            AudioQualityPreference.MEDIUM -> sortedAsc.sortedBy { abs(it.kbps - 160) }
                            AudioQualityPreference.LOW -> sortedAsc.sortedBy { abs(it.kbps - 96) }
                            AudioQualityPreference.ULTRA_LOW -> sortedAsc.sortedBy { if (it.kbps >= 32) it.kbps else Int.MAX_VALUE }
                        }
                    }

                    val out = mutableListOf<ResolvedAudioStream>()
                    val seenUrls = HashSet<String>()
                    (rankInv(preferredAdaptive) + rankInv(alternateAdaptive)).forEach { fmt ->
                        val codec = if (fmt.mime.contains("opus")) "Opus" else "M4A"
                        if (fmt.itag.isNotBlank()) {
                            val proxied = "$base/latest_version?id=$videoId&itag=${fmt.itag}&local=true"
                            if (seenUrls.add(proxied)) {
                                out.add(
                                    ResolvedAudioStream(
                                        url = proxied,
                                        resolvedVia = "Invidious Proxy",
                                        audioCodecLabel = codec,
                                        bitrateKbps = fmt.kbps,
                                        requestHeaders = headers,
                                        durationMs = durationMs
                                    )
                                )
                            }
                        }
                        if (fmt.directUrl != null && seenUrls.add(fmt.directUrl)) {
                            out.add(
                                ResolvedAudioStream(
                                    url = fmt.directUrl,
                                    resolvedVia = "Invidious Direct",
                                    audioCodecLabel = codec,
                                    bitrateKbps = fmt.kbps,
                                    requestHeaders = headers,
                                    durationMs = durationMs
                                )
                            )
                        }
                    }

                    val hls = json.optString("hlsUrl").takeIf { it.startsWith("http") }
                    if (hls != null && seenUrls.add(hls)) {
                        out.add(
                            ResolvedAudioStream(
                                url = hls,
                                resolvedVia = "Invidious HLS",
                                audioCodecLabel = "HLS",
                                requestHeaders = headers,
                                durationMs = durationMs
                            )
                        )
                    }

                    val formatStreams = json.optJSONArray("formatStreams")
                    if (formatStreams != null) {
                        for (i in 0 until formatStreams.length()) {
                            val fs = formatStreams.optJSONObject(i) ?: continue
                            val itag = fs.optString("itag").trim()
                            val streamUrl = if (itag.isNotBlank()) {
                                "$base/latest_version?id=$videoId&itag=$itag&local=true"
                            } else {
                                fs.optString("url").takeIf { it.startsWith("http") } ?: continue
                            }
                            if (seenUrls.add(streamUrl)) {
                                out.add(
                                    ResolvedAudioStream(
                                        url = streamUrl,
                                        resolvedVia = "Invidious MP4",
                                        audioCodecLabel = "MP4",
                                        bitrateKbps = 128,
                                        requestHeaders = headers,
                                        durationMs = durationMs
                                    )
                                )
                            }
                        }
                    }
                    out
                }
            }.getOrDefault(emptyList())

            for (cand in streamList) {
                onUnvalidatedCandidate?.invoke(cand)
                if (isStreamPlayableAndFullLength(cand, expectedDurationSeconds)) {
                    return cand
                }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Strict Full-Length Cross-Catalog Audio Match (Zero Wrong-Song Substitution!)
    // -------------------------------------------------------------------------
    private const val STRICT_CROSS_CATALOG_MIN_SCORE = 0.74
    private const val STRICT_YT_LOOKUP_MIN_SCORE = 0.72

    private enum class TrackVariantTag {
        LOFI,
        SLOWED,
        SPED_UP,
        REMIX,
        MASHUP,
        UNPLUGGED,
        LIVE,
        KARAOKE,
        COVER,
        REPRISE,
        EIGHT_D,
        RINGTONE
    }

    private val variantPatterns: List<Pair<TrackVariantTag, Regex>> = listOf(
        TrackVariantTag.LOFI to Regex("""\b(lo[\s-]?fi)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.SLOWED to Regex("""\b(slowed|reverb|slow\s*\+\s*reverb)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.SPED_UP to Regex("""\b(sped\s*up|speed\s*up|nightcore)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.REMIX to Regex("""\b(remix|dj\s*mix|club\s*mix|bootleg|flip)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.MASHUP to Regex("""\b(mashup|medley|jukebox|non[\s-]?stop)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.UNPLUGGED to Regex("""\b(unplugged|acoustic)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.LIVE to Regex("""(\(\s*live\b|\[\s*live\b|\blive\s+(at|in|from|session|performance|version|concert)\b)""", RegexOption.IGNORE_CASE),
        TrackVariantTag.KARAOKE to Regex("""\b(karaoke|instrumental|minus\s*one|backing\s*track|piano\s*version|guitar\s*version|violin\s*version|flute\s*version|bgm)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.COVER to Regex("""\b(cover|tribute|rendition)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.REPRISE to Regex("""\b(reprise|sad\s*version|female\s*version|male\s*version|duet\s*version)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.EIGHT_D to Regex("""\b(8d|3d\s*audio|bass\s*boosted)\b""", RegexOption.IGNORE_CASE),
        TrackVariantTag.RINGTONE to Regex("""\b(ringtone|whatsapp\s*status|dialogue)\b""", RegexOption.IGNORE_CASE)
    )

    private val candidateNonOriginalArtistRegex = Regex(
        """\b(karaoke|lofi|lo-fi|tribute|ringtone|8d\s*audio|slowed|sped\s*up|cover\s*band|instrumental)\b""",
        RegexOption.IGNORE_CASE
    )

    private val recordLabelOrGenericArtists = setOf(
        "youtube", "youtube music", "unknown artist", "artist", "various artists",
        "t-series", "tseries", "t series", "t-series apna punjab", "t-series bhakti sagar",
        "sony music", "sony music india", "sony music south", "sonymusicindiavevo",
        "zee music", "zee music company", "zeemusiccompany",
        "tips", "tips official", "tips music", "tips films",
        "yrf", "yrf music", "yash raj films",
        "saregama", "saregama music", "saregama tamil", "saregama telugu", "saregama punjabi",
        "speed records", "desi melodies", "white hill music", "white hill beats",
        "aditya music", "lahari music", "junglee music", "eros now", "eros now music",
        "times music", "venus", "shemaroo", "shemaroo filmi gaane", "ultra",
        "universal music", "universal music india", "warner music", "warner music india",
        "atlantic records", "republic records", "columbia records", "interscope records",
        "def jam", "monstercat", "ncs", "nocopyrightsounds", "trap nation", "prox",
        "vevo", "music", "official", "lyrics", "lyric video", "vibe"
    )

    private val genericTitleStopwords = setOf(
        "the", "and", "for", "you", "your", "with", "from", "this", "that", "into",
        "song", "songs", "full", "new", "official", "video", "audio", "music", "track",
        "dil", "tera", "mera", "mere", "tere", "tum", "hum", "pyar", "pyaar", "ishq",
        "love", "night", "heart", "life", "part", "vol", "ft", "feat", "version", "mix"
    )

    private val ambiguousSingleWordTitles = setOf(
        "alone", "memories", "forever", "broken", "paradise", "silence", "dreams",
        "dream", "closer", "perfect", "stay", "home", "baby", "crazy", "sorry",
        "hello", "happy", "lonely", "believe", "beautiful", "goodbye", "friends",
        "angel", "hero", "fire", "rain", "star", "stars", "love", "heart", "time",
        "night", "light", "lights", "shine", "smile", "dance", "party", "magic"
    )

    private val artistFillerTokens = setOf(
        "the", "official", "music", "records", "entertainment", "studios", "studio",
        "feat", "ft", "featuring", "and", "with", "presents", "topic", "vevo",
        "dj", "mc", "lil", "mr", "dr", "prod", "by"
    )

    private fun extractVariantTags(title: String, artist: String = ""): Set<TrackVariantTag> {
        val tags = HashSet<TrackVariantTag>()
        for ((tag, regex) in variantPatterns) {
            if (regex.containsMatchIn(title)) {
                tags.add(tag)
            }
        }
        // Catch fake karaoke / lofi / tribute cover artists even when the candidate title looks clean
        if (artist.isNotBlank() && candidateNonOriginalArtistRegex.containsMatchIn(artist)) {
            if (artist.contains("karaoke", ignoreCase = true) || artist.contains("instrumental", ignoreCase = true)) {
                tags.add(TrackVariantTag.KARAOKE)
            }
            if (artist.contains("lofi", ignoreCase = true) || artist.contains("lo-fi", ignoreCase = true)) {
                tags.add(TrackVariantTag.LOFI)
            }
            if (artist.contains("tribute", ignoreCase = true) || artist.contains("cover", ignoreCase = true)) {
                tags.add(TrackVariantTag.COVER)
            }
            if (artist.contains("slowed", ignoreCase = true)) {
                tags.add(TrackVariantTag.SLOWED)
            }
            if (artist.contains("8d", ignoreCase = true)) {
                tags.add(TrackVariantTag.EIGHT_D)
            }
            if (artist.contains("ringtone", ignoreCase = true)) {
                tags.add(TrackVariantTag.RINGTONE)
            }
        }
        return tags
    }

    private fun isSpecialYouTubeVariant(title: String): Boolean {
        return extractVariantTags(title).isNotEmpty()
    }

    private fun isRecordLabelOrGenericArtist(cleanedArtist: String): Boolean {
        val norm = cleanedArtist.lowercase().replace(Regex("""\s+"""), " ").trim()
        if (norm.isBlank()) return true
        if (norm in recordLabelOrGenericArtists) return true
        return norm.endsWith(" music") ||
            norm.endsWith(" records") ||
            norm.endsWith(" films") ||
            norm.endsWith(" entertainment") ||
            norm.endsWith(" studio") ||
            norm.endsWith(" studios") ||
            norm.contains("t-series") ||
            norm.contains("sony music") ||
            norm.contains("zee music") ||
            norm.contains("saregama") ||
            norm.contains("tips music") ||
            norm.contains("aditya music")
    }

    /**
     * Ultra-fast parallel JioSaavn 320kbps AAC lookup for Stage 0 (~350-750ms).
     * Strictly validates every candidate against title, artist, variant parity, and duration
     * so an unrelated song can NEVER hijack playback!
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
        val hasUsableArtist = primaryArtist.isNotBlank() && !isRecordLabelOrGenericArtist(primaryArtist)

        val (primaryTitle, altTitle) = extractCandidateSongTitles(track.title, cleanArtist)
        val coreTitle = stripAllParentheticals(primaryTitle).ifBlank { primaryTitle }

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
                track = track,
                audioQuality = audioQuality,
                minScore = minScore
            )
        }
        val job2 = async {
            if (!coreTitle.equals(queryWithArtist, ignoreCase = true) && coreTitle.length >= 3) {
                tryJioSaavnFullMatch(
                    query = coreTitle,
                    track = track,
                    audioQuality = audioQuality,
                    minScore = minScore
                )
            } else if (altTitle.isNotBlank() && !altTitle.equals(coreTitle, ignoreCase = true)) {
                val altQuery = if (hasUsableArtist) "$altTitle $primaryArtist" else "$altTitle $coreTitle"
                tryJioSaavnFullMatch(
                    query = altQuery,
                    track = track,
                    audioQuality = audioQuality,
                    minScore = minScore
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
        audioQuality: AudioQualityPreference
    ): ResolvedAudioStream? {
        val cleanArtist = cleanArtistName(track.artistName)
        val (primaryTitle, altTitle) = extractCandidateSongTitles(track.title, cleanArtist)
        val coreTitle = stripAllParentheticals(primaryTitle).ifBlank { primaryTitle }
        val hasUsableArtist = cleanArtist.isNotBlank() && !isRecordLabelOrGenericArtist(cleanArtist)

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

        // 1. Clean core title + artist on JioSaavn (STRICT verification!)
        tryJioSaavnFullMatch(coreQuery, track, audioQuality, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }

        // 2. Full cleaned title + artist on JioSaavn (if different from coreQuery)
        if (!fullQuery.equals(coreQuery, ignoreCase = true)) {
            tryJioSaavnFullMatch(fullQuery, track, audioQuality, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }
        }

        // 3. Core title alone (or altTitle + primaryTitle for "Artist - Song" titles) on JioSaavn
        if (coreTitle.isNotBlank() && !coreTitle.equals(coreQuery, ignoreCase = true)) {
            tryJioSaavnFullMatch(coreTitle, track, audioQuality, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }
        }
        if (altTitle.isNotBlank() && !altTitle.equals(coreTitle, ignoreCase = true)) {
            tryJioSaavnFullMatch("$altTitle $coreTitle", track, audioQuality, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }
        }

        // 4. Audius Open Network STRICT match (ONLY exact verified same track!)
        tryAudiusFullMatch(coreQuery, track, audiusApi, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }

        // 5. SoundCloud Open Catalog STRICT match (ONLY exact verified same track!)
        trySoundCloudFullMatch(coreQuery, track, STRICT_CROSS_CATALOG_MIN_SCORE)?.let { return it }

        return null
    }

    private fun isCandidateDurationAcceptable(
        candidateDurationSec: Int,
        expectedDurationSec: Int,
        allowVideoIntroSlack: Boolean = false
    ): Boolean {
        if (candidateDurationSec <= 0) return true
        if (expectedDurationSec >= 130) {
            // Never allow a short teaser/reprise/clip to match a full-length song
            if (candidateDurationSec < MIN_FULL_LENGTH_SECONDS) return false
            if (candidateDurationSec < (expectedDurationSec * 68 / 100)) return false
        } else if (expectedDurationSec == 0) {
            if (candidateDurationSec < MIN_FULL_LENGTH_SECONDS) return false
        }
        if (expectedDurationSec > 0) {
            val diff = abs(candidateDurationSec - expectedDurationSec)
            val maxAllowedDiff = if (allowVideoIntroSlack) {
                maxOf(45, (expectedDurationSec * 30) / 100).coerceAtMost(90)
            } else {
                maxOf(35, (expectedDurationSec * 24) / 100).coerceAtMost(75)
            }
            if (diff > maxAllowedDiff) return false
            // A studio audio candidate should not be dramatically longer than the target (blocks jukeboxes/mashups)
            if (!allowVideoIntroSlack && candidateDurationSec > expectedDurationSec + maxOf(42, (expectedDurationSec * 22) / 100)) {
                return false
            }
        }
        return true
    }

    private fun tryJioSaavnFullMatch(
        query: String,
        track: Track,
        audioQuality: AudioQualityPreference,
        minScore: Double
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
                isCandidateDurationAcceptable(candidate.durationSeconds, track.durationSeconds)
        }
        if (validFullHits.isEmpty()) return null

        val scoredHits = validFullHits.map { candidate ->
            val score = evaluateCrossCatalogMatch(
                rawWantTitle = track.title,
                rawWantArtist = track.artistName,
                wantDurationSec = track.durationSeconds,
                candTitle = candidate.title,
                candArtist = candidate.artistName,
                candDurationSec = candidate.durationSeconds,
                candExtraArtistCredits = candidate.extraArtistCredits
            )
            candidate to score
        }

        val (best, bestScore) = scoredHits.maxByOrNull { it.second } ?: return null
        if (bestScore < minScore) {
            Log.d(BYPASS_TAG, "Rejected Saavn candidate '${best.title}' (${best.artistName}) for '${track.title}' (${track.artistName}): score=$bestScore")
            return null
        }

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
        track: Track,
        audiusApi: AudiusApiService,
        minScore: Double
    ): ResolvedAudioStream? {
        val sanitizedQuery = query.replace(Regex("""[®™©•|]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (sanitizedQuery.isBlank()) return null
        return runCatching {
            val host = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)
            val hits = audiusApi.searchTracks("$host/v1/tracks/search", query = sanitizedQuery, limit = 10)
                .data.orEmpty()
                .mapNotNull { it.toDomain(host) }
                .filter { isCandidateDurationAcceptable(it.durationSeconds, track.durationSeconds) }
            val scored = hits.map { candidate ->
                candidate to evaluateCrossCatalogMatch(
                    rawWantTitle = track.title,
                    rawWantArtist = track.artistName,
                    wantDurationSec = track.durationSeconds,
                    candTitle = candidate.title,
                    candArtist = candidate.artistName,
                    candDurationSec = candidate.durationSeconds
                )
            }
            val (best, score) = scored.maxByOrNull { it.second } ?: return@runCatching null
            if (score >= minScore) {
                ResolvedAudioStream(
                    url = best.streamUrl,
                    resolvedVia = "Direct",
                    isFallbackMatch = true,
                    audioCodecLabel = "MP3",
                    bitrateKbps = 320,
                    durationMs = best.durationSeconds * 1000L
                )
            } else {
                Log.d(BYPASS_TAG, "Rejected Audius candidate '${best.title}' (${best.artistName}) for '${track.title}': score=$score")
                null
            }
        }.getOrNull()
    }

    private fun trySoundCloudFullMatch(
        query: String,
        track: Track,
        minScore: Double
    ): ResolvedAudioStream? {
        val sanitizedQuery = query.replace(Regex("""[®™©•|]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (sanitizedQuery.isBlank()) return null
        return runCatching {
            val hits = SoundCloudApiClient.searchTracks(
                query = sanitizedQuery,
                page = 1,
                limit = 8,
                requireFullLength = track.durationSeconds == 0 || track.durationSeconds >= MIN_FULL_LENGTH_SECONDS
            ).filter { isCandidateDurationAcceptable(it.durationSeconds, track.durationSeconds) }
            val scored = hits.map { candidate ->
                candidate to evaluateCrossCatalogMatch(
                    rawWantTitle = track.title,
                    rawWantArtist = track.artistName,
                    wantDurationSec = track.durationSeconds,
                    candTitle = candidate.title,
                    candArtist = candidate.artistName,
                    candDurationSec = candidate.durationSeconds
                )
            }
            val (best, score) = scored.maxByOrNull { it.second } ?: return@runCatching null
            if (score < minScore) {
                Log.d(BYPASS_TAG, "Rejected SoundCloud candidate '${best.title}' (${best.artistName}) for '${track.title}': score=$score")
                return@runCatching null
            }
            SoundCloudApiClient.resolvePlayableStream(best, preferHls = false)
                ?.copy(isFallbackMatch = true)
        }.getOrNull()
    }

    // -------------------------------------------------------------------------
    // Title/Artist Cleaning & Strict Verified Match Scoring
    // -------------------------------------------------------------------------
    private val noiseBracketRegex = Regex(
        """[\(\[\{][^)\]\}]*(official|video|audio|lyric|lyrics|visualizer|hd|4k|hq|remaster|mv|music video|explicit|clean|full song|feat\.?|ft\.?)[^)\]\}]*[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val anyBracketRegex = Regex("""[\(\[\{][^)\]\}]*[\)\]\}]""")
    private val trailingNoiseRegex = Regex(
        """(\s*[\-|–|—|\|]\s*(official\s*(music\s*)?(video|audio)|lyrics?|lyrical|visualizer|hd|4k|full\s*(song|video|audio)|video\s*song|audio\s*song).*)$""",
        RegexOption.IGNORE_CASE
    )
    private val tokenSplitRegex = Regex("""[^a-z0-9]+""")

    private val dottedAcronymRegex = Regex("""\b([A-Za-z])(?:\.([A-Za-z]))+\.?""")
    private val versionModifierRegex = Regex(
        """\b(lofi|lo-fi|remix|unplugged|acoustic|slowed|reverb|sped\s*up|instrumental|karaoke|reprise|cover|mashup|version)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeBaseTitle(rawTitle: String): String {
        return rawTitle
            .replace(noiseBracketRegex, " ")
            .replace(trailingNoiseRegex, " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
            .replace(Regex("""[®™©]"""), "")
            .replace(dottedAcronymRegex) { mr -> mr.value.replace(".", "") }
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /**
     * Extracts `(primaryTitle, altTitle)` for search query construction without discarding `parts[0]`
     * on `"Song Title - Movie/Album"` titles. Note: `altTitle` is NEVER scored blindly as a free
     * standalone song title — see [evaluateCrossCatalogMatch] for strict artist-verified validation.
     */
    private fun extractCandidateSongTitles(rawTitle: String, cleanedArtist: String): Pair<String, String> {
        var base = normalizeBaseTitle(rawTitle)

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
                if (versionModifierRegex.containsMatchIn(right) && right.split(Regex("""\s+""")).size <= 3) {
                    val combined = "$left $right".replace(Regex("""\s+"""), " ").trim()
                    return combined to ""
                }
                val artistTokens = tokenizeArtist(cleanedArtist)
                val leftTokens = tokenizeArtist(left)
                val leftIsArtist = artistTokens.isNotEmpty() && leftTokens.isNotEmpty() &&
                    leftTokens.any { lt -> artistTokens.any { at -> tokenMatches(lt, at) } }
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

    private fun tokenize(text: String): List<String> {
        return text.lowercase()
            .replace("'", "")
            .replace("’", "")
            .replace("&", " ")
            .split(tokenSplitRegex)
            .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }
            .distinct()
    }

    private fun tokenizeArtist(text: String): Set<String> {
        return tokenize(text)
            .filter { it !in artistFillerTokens && it.length >= 2 }
            .toSet()
    }

    private fun phoneticFold(word: String): String {
        if (word.length < 4) return word
        return word
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("iy", "i")
    }

    private fun isEditDistanceAtMostOne(a: String, b: String): Boolean {
        val lenA = a.length
        val lenB = b.length
        if (abs(lenA - lenB) > 1) return false
        var i = 0
        var j = 0
        var diffs = 0
        while (i < lenA && j < lenB) {
            if (a[i] == b[j]) {
                i++
                j++
            } else {
                diffs++
                if (diffs > 1) return false
                when {
                    lenA > lenB -> i++
                    lenB > lenA -> j++
                    else -> {
                        i++
                        j++
                    }
                }
            }
        }
        if (i < lenA || j < lenB) diffs++
        return diffs <= 1
    }

    private fun tokenMatches(a: String, b: String): Boolean {
        if (a == b) return true
        val minLen = minOf(a.length, b.length)
        val maxLen = maxOf(a.length, b.length)
        // Safe Hindi/Punjabi vowel-length folding (e.g., "pyaar"/"pyar", "raataan"/"rataan", "lambiyaan"/"lambiyan")
        if (minLen >= 4 && phoneticFold(a) == phoneticFold(b)) {
            return true
        }
        // Allow close morphological prefix match only for longer words (e.g., "lovin"/"loving", "dancin"/"dancing")
        if (minLen >= 5 && (maxLen - minLen) <= 2 && (a.startsWith(b) || b.startsWith(a))) {
            return true
        }
        // Allow single-character transliteration typo for longer words sharing the same initial letter
        // (e.g., "kesariya"/"keshariya", "ranjha"/"raanjha") without ever merging short/distinct words
        if (minLen >= 5 && a[0] == b[0] && isEditDistanceAtMostOne(a, b)) {
            return true
        }
        return false
    }

    private fun computeArtistOverlap(wantArtistTokens: Set<String>, candArtistTokens: Set<String>): Double {
        if (wantArtistTokens.isEmpty() || candArtistTokens.isEmpty()) return 0.0
        val matched = wantArtistTokens.count { wt -> candArtistTokens.any { ct -> tokenMatches(wt, ct) } }
        return matched.toDouble() / wantArtistTokens.size
    }

    private fun scoreSingleTitlePair(
        wantTitleCore: String,
        candTitleCore: String,
        wantArtistTokens: Set<String>,
        extraContextTokens: Set<String>,
        candArtistTokens: Set<String>,
        artistIsLabelOrGeneric: Boolean,
        wantDurationSec: Int,
        candDurationSec: Int,
        allowVideoIntroSlack: Boolean
    ): Double {
        val wantTokens = tokenize(wantTitleCore)
        val candTokens = tokenize(candTitleCore)
        if (wantTokens.isEmpty() || candTokens.isEmpty()) return 0.0

        val forwardMatched = wantTokens.count { wt -> candTokens.any { ct -> tokenMatches(wt, ct) } }
        val reverseMatched = candTokens.count { ct -> wantTokens.any { wt -> tokenMatches(ct, wt) } }
        val forwardRecall = forwardMatched.toDouble() / wantTokens.size
        val reversePrecision = reverseMatched.toDouble() / candTokens.size

        // Hard Gate 1: Strict bi-directional title token coverage
        if (wantTokens.size <= 2) {
            if (forwardRecall < 1.0) return 0.0
            if (reversePrecision < 0.66) return 0.0
        } else {
            if (forwardRecall < 0.75) return 0.0
            if (reversePrecision < 0.65) return 0.0
        }

        // Hard Gate 2: Ensure at least one distinctive (non-stopword) title token matched if distinctive tokens exist
        val distinctiveWant = wantTokens.filter { it !in genericTitleStopwords }
        if (distinctiveWant.isNotEmpty()) {
            val distinctiveMatched = distinctiveWant.count { wt -> candTokens.any { ct -> tokenMatches(wt, ct) } }
            val distinctiveRatio = distinctiveMatched.toDouble() / distinctiveWant.size
            if (distinctiveMatched == 0 || distinctiveRatio < 0.66) return 0.0
        }

        val titleF1 = (2.0 * forwardRecall * reversePrecision) / (forwardRecall + reversePrecision)

        // Hard Gate 3: Strict Artist Verification
        val directArtistOverlap = computeArtistOverlap(wantArtistTokens, candArtistTokens)
        val contextArtistMatched = extraContextTokens.isNotEmpty() &&
            candArtistTokens.any { ct -> extraContextTokens.any { et -> tokenMatches(ct, et) } }

        val effectiveArtistScore: Double
        if (!artistIsLabelOrGeneric && wantArtistTokens.isNotEmpty()) {
            // Known real artist: MUST share artist identity with candidate!
            if (directArtistOverlap < 0.34 && !contextArtistMatched) {
                return 0.0
            }
            effectiveArtistScore = maxOf(directArtistOverlap, if (contextArtistMatched) 0.75 else 0.0)
        } else {
            // Uploader is a record label (e.g., T-Series, Sony Music India) or unknown artist:
            if (contextArtistMatched) {
                // Real singer appeared in the YouTube pipe/dash metadata and matched candidate artist!
                effectiveArtistScore = 0.85
            } else {
                // No artist confirmation at all: require exact title match + non-ambiguous title + tight duration!
                if (forwardRecall < 1.0 || reversePrecision < 0.95) return 0.0
                if (wantTokens.size == 1) {
                    val only = wantTokens.first()
                    if (only.length < 6 || only in ambiguousSingleWordTitles) return 0.0
                }
                if (wantDurationSec > 0 && candDurationSec > 0) {
                    val maxStrictDiff = if (allowVideoIntroSlack) 45 else 30
                    if (abs(wantDurationSec - candDurationSec) > maxStrictDiff) return 0.0
                }
                effectiveArtistScore = 0.60
            }
        }

        // Duration alignment bonus (up to +0.10)
        val durationBonus = if (wantDurationSec > 0 && candDurationSec > 0) {
            val diff = abs(wantDurationSec - candDurationSec)
            when {
                diff <= 10 -> 0.10
                diff <= 22 -> 0.06
                diff <= 35 -> 0.03
                else -> 0.0
            }
        } else 0.02

        return ((titleF1 * 0.65) + (effectiveArtistScore * 0.25) + durationBonus).coerceIn(0.0, 1.0)
    }

    /**
     * Strictly verifies whether a cross-catalog candidate (`candTitle`, `candArtist`, `candDurationSec`)
     * is genuinely the EXACT SAME SONG as (`rawWantTitle`, `rawWantArtist`, `wantDurationSec`).
     *
     * Returns `0.0` (hard reject) on ANY variant mismatch, duration mismatch, artist mismatch,
     * or insufficient bi-directional title overlap.
     */
    internal fun evaluateCrossCatalogMatch(
        rawWantTitle: String,
        rawWantArtist: String,
        wantDurationSec: Int,
        candTitle: String,
        candArtist: String,
        candDurationSec: Int,
        allowVideoIntroSlack: Boolean = false,
        candExtraArtistCredits: String = ""
    ): Double {
        if (rawWantTitle.isBlank() || candTitle.isBlank()) return 0.0

        // 1. Duration parity hard gate
        if (!isCandidateDurationAcceptable(candDurationSec, wantDurationSec, allowVideoIntroSlack)) {
            return 0.0
        }

        // 2. Variant parity hard gate (Original NEVER matches Lofi/Remix/Slowed/Cover/Karaoke/Mashup, & vice versa)
        val wantVariants = extractVariantTags(rawWantTitle)
        val candVariants = extractVariantTags(candTitle, candArtist)
        if (wantVariants != candVariants) {
            return 0.0
        }

        // 3. Parse cleaned artist & title segments without letting movie/album names hijack the song title
        val cleanWantArtist = cleanArtistName(rawWantArtist)
        val artistIsLabelOrGeneric = isRecordLabelOrGenericArtist(cleanWantArtist)
        val wantArtistTokens = if (artistIsLabelOrGeneric) emptySet() else tokenizeArtist(cleanWantArtist)

        val cleanCandArtist = cleanArtistName(candArtist)
        val extraCreditTokens = if (candExtraArtistCredits.isNotBlank()) {
            tokenizeArtist(cleanArtistName(candExtraArtistCredits))
        } else {
            emptySet()
        }
        val candArtistTokens = tokenizeArtist(cleanCandArtist) + extraCreditTokens

        val normalizedCand = normalizeBaseTitle(candTitle)
        val candDashNorm = normalizedCand.replace(" – ", " - ").replace(" — ", " - ")
        val candPrimary = if (candDashNorm.contains(" - ")) {
            val cParts = candDashNorm.split(" - ", limit = 2)
            val cLeft = cParts[0].trim()
            val cRight = cParts.getOrNull(1)?.trim().orEmpty()
            if (cLeft.length >= 2 && cRight.length >= 2 && !versionModifierRegex.containsMatchIn(cRight)) {
                cLeft
            } else {
                normalizedCand
            }
        } else {
            normalizedCand
        }
        val candTitleCore = stripAllParentheticals(candPrimary).ifBlank { stripAllParentheticals(normalizedCand).ifBlank { normalizedCand } }

        val normalizedRaw = normalizeBaseTitle(rawWantTitle)
        val pipeParts = normalizedRaw.split("|").map { it.trim() }.filter { it.isNotBlank() }
        val mainSegment = pipeParts.firstOrNull().orEmpty().ifBlank { normalizedRaw }
        val trailingPipeContext = pipeParts.drop(1).joinToString(" ")
        val trailingPipeTokens = tokenizeArtist(trailingPipeContext)

        val dashNormalized = mainSegment.replace(" – ", " - ").replace(" — ", " - ")
        if (dashNormalized.contains(" - ")) {
            val parts = dashNormalized.split(" - ", limit = 2)
            val left = parts[0].trim()
            val right = parts.getOrNull(1)?.trim().orEmpty()
            if (left.length >= 2 && right.length >= 2) {
                // Keep version modifiers attached to the title (e.g., "Zara Zara - Lofi")
                if (versionModifierRegex.containsMatchIn(right) && right.split(Regex("""\s+""")).size <= 3) {
                    val combinedCore = stripAllParentheticals("$left $right").ifBlank { "$left $right" }
                    return scoreSingleTitlePair(
                        wantTitleCore = combinedCore,
                        candTitleCore = candTitleCore,
                        wantArtistTokens = wantArtistTokens,
                        extraContextTokens = trailingPipeTokens,
                        candArtistTokens = candArtistTokens,
                        artistIsLabelOrGeneric = artistIsLabelOrGeneric,
                        wantDurationSec = wantDurationSec,
                        candDurationSec = candDurationSec,
                        allowVideoIntroSlack = allowVideoIntroSlack
                    )
                }

                // Interpretation A: "Song Title - Movie/Subtitle"
                val leftCore = stripAllParentheticals(left).ifBlank { left }
                val scoreA = scoreSingleTitlePair(
                    wantTitleCore = leftCore,
                    candTitleCore = candTitleCore,
                    wantArtistTokens = wantArtistTokens,
                    extraContextTokens = trailingPipeTokens,
                    candArtistTokens = candArtistTokens,
                    artistIsLabelOrGeneric = artistIsLabelOrGeneric,
                    wantDurationSec = wantDurationSec,
                    candDurationSec = candDurationSec,
                    allowVideoIntroSlack = allowVideoIntroSlack
                )

                // Interpretation B: "Artist Name - Song Title"
                // STRICT GUARD: ONLY allowed if `left` genuinely matches the candidate artist!
                // Prevents "Kesariya - Brahmastra" from ever matching "Deva Deva (From Brahmastra)"!
                val leftArtistTokens = tokenizeArtist(left)
                val leftMatchesCandArtist = leftArtistTokens.isNotEmpty() &&
                    computeArtistOverlap(leftArtistTokens, candArtistTokens) >= 0.50
                val scoreB = if (leftMatchesCandArtist) {
                    val rightCore = stripAllParentheticals(right).ifBlank { right }
                    scoreSingleTitlePair(
                        wantTitleCore = rightCore,
                        candTitleCore = candTitleCore,
                        wantArtistTokens = if (wantArtistTokens.isNotEmpty()) wantArtistTokens else leftArtistTokens,
                        extraContextTokens = leftArtistTokens + trailingPipeTokens,
                        candArtistTokens = candArtistTokens,
                        artistIsLabelOrGeneric = false,
                        wantDurationSec = wantDurationSec,
                        candDurationSec = candDurationSec,
                        allowVideoIntroSlack = allowVideoIntroSlack
                    )
                } else 0.0

                return maxOf(scoreA, scoreB)
            }
        }

        val primaryCore = stripAllParentheticals(mainSegment).ifBlank { mainSegment }
        return scoreSingleTitlePair(
            wantTitleCore = primaryCore,
            candTitleCore = candTitleCore,
            wantArtistTokens = wantArtistTokens,
            extraContextTokens = trailingPipeTokens,
            candArtistTokens = candArtistTokens,
            artistIsLabelOrGeneric = artistIsLabelOrGeneric,
            wantDurationSec = wantDurationSec,
            candDurationSec = candDurationSec,
            allowVideoIntroSlack = allowVideoIntroSlack
        )
    }
}
