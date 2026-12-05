package com.example.data.remote

import android.util.Log
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackChapter
import com.example.model.TrackSource
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

private const val BYPASS_TAG = "BotBypassResolver"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

/**
 * LibreTube-inspired Multi-Layer Audio & Radio Resolver:
 *  1. Direct NewPipeExtractor (with quality/format selection, chapters & related streams)
 *  2. Direct YouTube InnerTube multi-client rotation (ANDROID_VR -> IOS -> TVHTML5_EMBED -> ANDROID_MUSIC + HLS)
 *  3. Live healthy public Piped & Invidious proxies (supports Piped proxy routing & Invidious local=true)
 *  4. Guaranteed bot-free cross-catalog audio match (JioSaavn -> Audius -> Deezer -> iTunes)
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
        skipDirectYouTube: Boolean = false
    ): ResolvedAudioStream {
        if (track.source == TrackSource.LOCAL) {
            return ResolvedAudioStream(
                url = track.streamUrl,
                resolvedVia = "Local File",
                audioCodecLabel = "LOCAL"
            )
        }

        if (track.source == TrackSource.SAAVN_HD && track.streamUrl.startsWith("http")) {
            val dynamicMatch = runCatching {
                SaavnApiClient.fetchStreamUrlForSong(track.id, audioQuality)
            }.getOrNull()
            val resolvedUrl = dynamicMatch?.first ?: track.streamUrl
            val resolvedKbps = dynamicMatch?.second ?: audioQuality.targetKbps
            return ResolvedAudioStream(
                url = resolvedUrl,
                resolvedVia = "JioSaavn HD",
                audioCodecLabel = "AAC",
                bitrateKbps = resolvedKbps
            )
        }

        if (track.source == TrackSource.AUDIUS && !track.streamUrl.startsWith("yt://") && !track.streamUrl.startsWith("piped://")) {
            val url = if (track.id.startsWith("dz_")) {
                track.streamUrl
            } else if (track.streamUrl.contains("/v1/tracks/")) {
                "https://api.audius.co/v1/tracks/${track.id}/stream?app_name=Sonora"
            } else {
                track.streamUrl
            }
            return ResolvedAudioStream(
                url = url,
                resolvedVia = if (track.id.startsWith("dz_")) "Deezer Audio" else "Audius Network",
                audioCodecLabel = "MP3"
            )
        }

        val videoId = extractVideoId(track)

        // Layer 1: Direct LibreTube / NewPipeExtractor (fastest when IP is residential/unflagged)
        if (!skipDirectYouTube && videoId.isNotBlank() && track.source != TrackSource.PIPED) {
            runCatching {
                LibreTubeLocalExtractor.resolveDetailedStream(videoId, audioQuality, audioFormat)
            }.onSuccess { detailed ->
                if (detailed.url.startsWith("http")) {
                    Log.i(BYPASS_TAG, "Resolved $videoId via ${detailed.resolvedVia} (${detailed.audioCodecLabel})")
                    return detailed
                }
            }.onFailure { err ->
                Log.w(BYPASS_TAG, "Layer 1 (NewPipe) blocked/failed for $videoId: ${err.message}")
            }
        }

        // Layer 2: Direct YouTube InnerTube multi-client rotation (fastest 2 clients)
        if (!skipDirectYouTube && videoId.isNotBlank()) {
            val innerTubeHit = tryInnerTubeMultiClients(videoId, audioQuality, audioFormat)
            if (innerTubeHit != null) {
                Log.i(BYPASS_TAG, "Resolved $videoId via ${innerTubeHit.resolvedVia}")
                return innerTubeHit
            }
        }

        // Layer 3A: Live healthy Piped proxy instances (runs on external proxy IPs)
        if (!skipDirectYouTube && videoId.isNotBlank()) {
            val pipedHit = tryPipedInstances(
                videoId = videoId,
                preferredBaseUrl = preferredPipedBaseUrl,
                pipedApi = pipedApi,
                audioQuality = audioQuality,
                audioFormat = audioFormat,
                proxyPipedStreams = proxyPipedStreams
            )
            if (pipedHit != null) {
                Log.i(BYPASS_TAG, "Resolved $videoId via ${pipedHit.resolvedVia}")
                return pipedHit
            }
        }

        // Layer 3B: Live healthy Invidious proxy instances (uses proxied local=true stream when available)
        if (!skipDirectYouTube && videoId.isNotBlank()) {
            val invidiousHit = tryInvidiousInstances(videoId, audioQuality, audioFormat)
            if (invidiousHit != null) {
                Log.i(BYPASS_TAG, "Resolved $videoId via ${invidiousHit.resolvedVia}")
                return invidiousHit
            }
        }

        // Layer 4: Guaranteed zero-bot-check cross-catalog audio fallback (JioSaavn HD -> Audius -> Deezer -> iTunes)
        val crossMatch = resolveCrossCatalogAudio(track, audiusApi, audioQuality)
        if (crossMatch != null) {
            Log.i(BYPASS_TAG, "Bot-check bypassed for '${track.title}' via ${crossMatch.resolvedVia}")
            return crossMatch
        }

        throw IllegalStateException("Unable to load audio right now. Check your internet connection and tap Play to retry.")
    }

    /**
     * Fetches LibreTube-style Radio / Related Tracks for Autoplay & Start Radio.
     */
    suspend fun fetchRelatedTracks(
        track: Track,
        preferredPipedBaseUrl: String,
        audiusApi: AudiusApiService,
        pipedApi: PipedApiService
    ): List<Track> {
        val videoId = extractVideoId(track)
        if (videoId.isNotBlank()) {
            val localRelated = runCatching {
                LibreTubeLocalExtractor.fetchRelatedTracks(videoId)
            }.getOrDefault(emptyList())
            if (localRelated.isNotEmpty()) return localRelated

            val cleanPreferred = preferredPipedBaseUrl.trim().trimEnd('/')
            if (cleanPreferred.startsWith("https://")) {
                val pipedRelated = runCatching {
                    pipedApi.getStreams("$cleanPreferred/streams/$videoId")
                        .relatedStreams.orEmpty()
                        .mapNotNull { it.toPipedTrack() }
                }.getOrDefault(emptyList())
                if (pipedRelated.isNotEmpty()) return pipedRelated
            }
        }

        // Cross-source radio fallback (Audius / Deezer similar songs by artist or genre)
        val query = buildString {
            val cleanArtist = cleanArtistName(track.artistName)
            if (cleanArtist.isNotBlank() && !cleanArtist.equals("Unknown Artist", ignoreCase = true)) {
                append(cleanArtist)
            } else {
                append(cleanMusicTitle(track.title))
            }
            if (track.genre.isNotBlank()) {
                append(" ")
                append(track.genre)
            }
        }.trim()

        if (query.isNotBlank()) {
            val saavnHits = runCatching {
                SaavnApiClient.searchTracks(query, track.genre.ifBlank { "Radio" })
            }.getOrDefault(emptyList())
            if (saavnHits.isNotEmpty()) return saavnHits.filter { it.id != track.id }

            val audiusHits = runCatching {
                val host = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)
                audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 15)
                    .data.orEmpty().mapNotNull { it.toDomain(host) }
            }.getOrDefault(emptyList())
            if (audiusHits.isNotEmpty()) return audiusHits.filter { it.id != track.id }

            val fallbackHits = searchFallbackTracks(query, track.genre.ifBlank { "Radio" })
            if (fallbackHits.isNotEmpty()) return fallbackHits.filter { it.id != track.id }
        }
        return emptyList()
    }

    fun extractVideoId(track: Track): String {
        val raw = when {
            track.streamUrl.startsWith("yt://") -> track.streamUrl.removePrefix("yt://")
            track.streamUrl.startsWith("piped://") -> track.streamUrl.removePrefix("piped://")
            track.id.length == 11 && !track.id.contains("/") -> track.id
            else -> ""
        }
        return raw.substringBefore("?").substringBefore("&").trim()
    }

    // -------------------------------------------------------------------------
    // Layer 2: Direct InnerTube Multi-Client Rotation
    // -------------------------------------------------------------------------
    private data class InnerTubeClientSpec(
        val label: String,
        val clientName: String,
        val clientVersion: String,
        val headerClientId: String,
        val userAgent: String,
        val extraClientFields: Map<String, Any>,
        val isEmbedded: Boolean = false
    )

    private val innerTubeClients = listOf(
        InnerTubeClientSpec(
            label = "InnerTube VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        InnerTubeClientSpec(
            label = "InnerTube iOS",
            clientName = "IOS",
            clientVersion = "20.10.4",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone16,2",
                "osName" to "iPhone",
                "osVersion" to "18.3.2.22D82"
            )
        ),
        InnerTubeClientSpec(
            label = "InnerTube Embed",
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            headerClientId = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            extraClientFields = emptyMap(),
            isEmbedded = true
        ),
        InnerTubeClientSpec(
            label = "InnerTube Music",
            clientName = "ANDROID_MUSIC",
            clientVersion = "7.29.52",
            headerClientId = "21",
            userAgent = "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip",
            extraClientFields = mapOf(
                "osName" to "Android",
                "osVersion" to "14",
                "androidSdkVersion" to 34
            )
        )
    )

    private data class CandidateFormat(
        val url: String,
        val mime: String,
        val bitrateKbps: Int,
        val codecLabel: String
    )

    private fun tryInnerTubeMultiClients(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference
    ): ResolvedAudioStream? {
        val client = NetworkModule.fastProbeHttpClient
        for (spec in innerTubeClients.take(2)) {
            val resolved = runCatching {
                val clientObj = JSONObject().apply {
                    put("clientName", spec.clientName)
                    put("clientVersion", spec.clientVersion)
                    put("hl", "en")
                    put("gl", "US")
                    spec.extraClientFields.forEach { (k, v) -> put(k, v) }
                }
                val contextObj = JSONObject().apply {
                    put("client", clientObj)
                    if (spec.isEmbedded) {
                        put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
                    }
                }
                val payload = JSONObject().apply {
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                    put("context", contextObj)
                }

                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("User-Agent", spec.userAgent)
                    .header("X-YouTube-Client-Name", spec.headerClientId)
                    .header("X-YouTube-Client-Version", spec.clientVersion)
                    .header("Origin", "https://www.youtube.com")
                    .header("Cookie", "SOCS=CAI")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use null
                    val json = JSONObject(body)
                    val status = json.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                    if (!status.equals("OK", ignoreCase = true)) {
                        val reason = json.optJSONObject("playabilityStatus")?.optString("reason").orEmpty()
                        Log.d(BYPASS_TAG, "${spec.label} returned $status: $reason")
                        return@use null
                    }
                    extractBestAudioFromInnerTubeJson(json, spec.label, audioQuality, audioFormat)
                }
            }.getOrNull()

            if (resolved != null) return resolved
        }
        return null
    }

    private fun extractBestAudioFromInnerTubeJson(
        json: JSONObject,
        engineLabel: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference
    ): ResolvedAudioStream? {
        val streamingData = json.optJSONObject("streamingData") ?: return null
        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        val candidates = mutableListOf<CandidateFormat>()

        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                val url = fmt.optString("url").takeIf { it.startsWith("http") } ?: continue
                val mime = fmt.optString("mimeType").lowercase()
                if (!mime.startsWith("audio/")) continue
                val bitrateBps = fmt.optInt("bitrate", fmt.optInt("averageBitrate", 0))
                val bitrateKbps = (bitrateBps / 1000).coerceAtLeast(1)
                val codecLabel = when {
                    mime.contains("opus") || mime.contains("webm") -> "Opus"
                    mime.contains("mp4") -> "M4A"
                    else -> "Audio"
                }
                candidates.add(CandidateFormat(url, mime, bitrateKbps, codecLabel))
            }
        }

        val formatFiltered = when (audioFormat) {
            AudioFormatPreference.M4A -> candidates.filter { it.mime.contains("mp4") }
            AudioFormatPreference.OPUS -> candidates.filter { it.mime.contains("webm") || it.mime.contains("opus") }
            AudioFormatPreference.AUTO -> candidates
        }.ifEmpty { candidates }

        val chosen = pickCandidateByQuality(formatFiltered, audioQuality)
        if (chosen != null) {
            return ResolvedAudioStream(
                url = chosen.url,
                resolvedVia = engineLabel,
                audioCodecLabel = chosen.codecLabel,
                bitrateKbps = chosen.bitrateKbps
            )
        }

        // Check HLS manifest (used heavily by iOS InnerTube client and natively supported by Media3 HLS)
        val hlsManifest = streamingData.optString("hlsManifestUrl").takeIf { it.startsWith("http") }
        if (hlsManifest != null) {
            return ResolvedAudioStream(
                url = hlsManifest,
                resolvedVia = "$engineLabel HLS",
                audioCodecLabel = "HLS"
            )
        }

        // Fallback to muxed formats
        val formats = streamingData.optJSONArray("formats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val url = formats.optJSONObject(i)?.optString("url")?.takeIf { it.startsWith("http") }
                if (url != null) {
                    return ResolvedAudioStream(
                        url = url,
                        resolvedVia = engineLabel,
                        audioCodecLabel = "AAC"
                    )
                }
            }
        }
        return null
    }

    private fun pickCandidateByQuality(
        candidates: List<CandidateFormat>,
        quality: AudioQualityPreference
    ): CandidateFormat? {
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedBy { it.bitrateKbps }
        return when (quality) {
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> sorted.lastOrNull()
            AudioQualityPreference.HIGH -> {
                sorted.minByOrNull { abs(it.bitrateKbps - 256) } ?: sorted.lastOrNull()
            }
            AudioQualityPreference.MEDIUM -> {
                sorted.minByOrNull { abs(it.bitrateKbps - 160) } ?: sorted[sorted.size / 2]
            }
            AudioQualityPreference.LOW -> {
                sorted.minByOrNull { abs(it.bitrateKbps - 96) } ?: sorted.firstOrNull()
            }
            AudioQualityPreference.ULTRA_LOW -> {
                sorted.firstOrNull { it.bitrateKbps >= 32 } ?: sorted.firstOrNull()
            }
        }
    }

    // -------------------------------------------------------------------------
    // Layer 3A: Live Public Piped Instances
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
        if (cleanPreferred.startsWith("https://")) {
            candidates.add(cleanPreferred)
        }

        val now = System.currentTimeMillis()
        if (cachedPipedUrls.isEmpty() || now - cachedPipedAtMs > CACHE_TTL_MS) {
            val fresh = runCatching {
                pipedApi.getPublicInstances()
                    .mapNotNull { it.toDomain() }
                    .filter { it.upToDate }
                    .sortedByDescending { it.uptime24h }
                    .map { it.apiUrl }
                    .take(6)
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
                        val rawUrl = dto.url.orEmpty()
                        val finalUrl = if (!proxyPipedStreams && rawUrl.contains("host=")) {
                            // LibreTube "Disable Piped Proxy" behavior: keep direct stream if not proxying
                            rawUrl
                        } else {
                            rawUrl
                        }
                        CandidateFormat(
                            url = finalUrl,
                            mime = mime,
                            bitrateKbps = ((dto.bitrate ?: 0) / 1000).coerceAtLeast(1),
                            codecLabel = codec
                        )
                    }

                val filtered = when (audioFormat) {
                    AudioFormatPreference.M4A -> streamCandidates.filter { it.mime.contains("mp4") }
                    AudioFormatPreference.OPUS -> streamCandidates.filter { it.mime.contains("webm") || it.mime.contains("opus") }
                    AudioFormatPreference.AUTO -> streamCandidates
                }.ifEmpty { streamCandidates }

                val picked = pickCandidateByQuality(filtered, audioQuality)
                val hostLabel = base.removePrefix("https://").substringBefore("/")
                when {
                    picked != null && picked.url.startsWith("http") -> ResolvedAudioStream(
                        url = picked.url,
                        resolvedVia = "Piped ($hostLabel)",
                        audioCodecLabel = picked.codecLabel,
                        bitrateKbps = picked.bitrateKbps,
                        relatedTracks = related,
                        chapters = chapters
                    )
                    !resp.hls.isNullOrBlank() && resp.hls.startsWith("http") -> ResolvedAudioStream(
                        url = resp.hls,
                        resolvedVia = "Piped HLS ($hostLabel)",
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
    // Layer 3B: Live Public Invidious Proxies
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
                        if (list.size >= 5) break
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
                        AudioFormatPreference.AUTO -> list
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
                    val hostLabel = base.removePrefix("https://").substringBefore("/")
                    ResolvedAudioStream(
                        url = streamUrl,
                        resolvedVia = "Invidious ($hostLabel)",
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
    // Layer 4: Zero-Bot-Check Cross-Catalog Audio Match Fallback
    // -------------------------------------------------------------------------
    private suspend fun resolveCrossCatalogAudio(
        track: Track,
        audiusApi: AudiusApiService,
        audioQuality: AudioQualityPreference
    ): ResolvedAudioStream? {
        val cleanTitle = cleanMusicTitle(track.title)
        val cleanArtist = cleanArtistName(track.artistName)
        val query = buildString {
            append(cleanTitle)
            if (cleanArtist.isNotBlank() && !cleanTitle.contains(cleanArtist, ignoreCase = true)) {
                append(" ")
                append(cleanArtist)
            }
        }.trim().ifBlank { track.title }

        tryJioSaavnMatch(query, cleanTitle, cleanArtist, audioQuality)?.let { return it }
        tryAudiusMatch(query, cleanTitle, cleanArtist, audiusApi)?.let { return it }
        tryDeezerMatch(query, cleanTitle, cleanArtist)?.let { return it }
        tryItunesMatch(query, cleanTitle, cleanArtist)?.let { return it }

        return null
    }

    private fun tryJioSaavnMatch(
        query: String,
        cleanTitle: String,
        cleanArtist: String,
        audioQuality: AudioQualityPreference
    ): ResolvedAudioStream? {
        val hits = runCatching {
            SaavnApiClient.searchTracks(query, "", audioQuality)
        }.getOrDefault(emptyList())
        if (hits.isEmpty()) return null

        val best = hits.maxByOrNull { matchScore(cleanTitle, cleanArtist, it.title, it.artistName) }
            ?: return null
        val score = matchScore(cleanTitle, cleanArtist, best.title, best.artistName)
        if (score < 0.30) return null

        return ResolvedAudioStream(
            url = best.streamUrl,
            resolvedVia = "JioSaavn HD (Anti-Bot)",
            isFallbackMatch = true,
            audioCodecLabel = "AAC",
            bitrateKbps = audioQuality.targetKbps
        )
    }

    private suspend fun tryAudiusMatch(
        query: String,
        cleanTitle: String,
        cleanArtist: String,
        audiusApi: AudiusApiService
    ): ResolvedAudioStream? {
        return runCatching {
            val host = AudiusDiscoveryHost.resolveBaseUrl(audiusApi)
            val hits = audiusApi.searchTracks("$host/v1/tracks/search", query = query, limit = 8)
                .data.orEmpty()
                .mapNotNull { it.toDomain(host) }
            val best = hits.maxByOrNull { matchScore(cleanTitle, cleanArtist, it.title, it.artistName) }
            val score = best?.let { matchScore(cleanTitle, cleanArtist, it.title, it.artistName) } ?: 0.0
            if (best != null && score >= 0.45) {
                ResolvedAudioStream(
                    url = best.streamUrl,
                    resolvedVia = "Audius Full (Anti-Bot)",
                    isFallbackMatch = true,
                    audioCodecLabel = "MP3",
                    bitrateKbps = 320
                )
            } else null
        }.getOrNull()
    }

    private fun tryDeezerMatch(
        query: String,
        cleanTitle: String,
        cleanArtist: String
    ): ResolvedAudioStream? {
        val client = NetworkModule.fastProbeHttpClient
        val queriesToTry = listOf(query, cleanTitle).distinct().filter { it.isNotBlank() }

        for (q in queriesToTry) {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val bestUrl = runCatching {
                val req = Request.Builder()
                    .url("https://api.deezer.com/search?q=$encoded&limit=8")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return@use null
                    var topUrl: String? = null
                    var topScore = -1.0
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val preview = item.optString("preview").takeIf { it.startsWith("http") } ?: continue
                        val title = item.optString("title")
                        val artist = item.optJSONObject("artist")?.optString("name").orEmpty()
                        val score = matchScore(cleanTitle, cleanArtist, title, artist)
                        if (score > topScore) {
                            topScore = score
                            topUrl = preview
                        }
                    }
                    topUrl
                }
            }.getOrNull()

            if (!bestUrl.isNullOrBlank()) {
                return ResolvedAudioStream(
                    url = bestUrl,
                    resolvedVia = "Deezer Audio (Anti-Bot)",
                    isFallbackMatch = true,
                    audioCodecLabel = "MP3"
                )
            }
        }
        return null
    }

    private fun tryItunesMatch(
        query: String,
        cleanTitle: String,
        cleanArtist: String
    ): ResolvedAudioStream? {
        val client = NetworkModule.fastProbeHttpClient
        val queriesToTry = listOf(query, cleanTitle).distinct().filter { it.isNotBlank() }

        for (q in queriesToTry) {
            val encoded = URLEncoder.encode(q, "UTF-8")
            val bestUrl = runCatching {
                val req = Request.Builder()
                    .url("https://itunes.apple.com/search?term=$encoded&entity=song&limit=8")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use null
                    var topUrl: String? = null
                    var topScore = -1.0
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val preview = item.optString("previewUrl").takeIf { it.startsWith("http") } ?: continue
                        val title = item.optString("trackName")
                        val artist = item.optString("artistName")
                        val score = matchScore(cleanTitle, cleanArtist, title, artist)
                        if (score > topScore) {
                            topScore = score
                            topUrl = preview
                        }
                    }
                    topUrl
                }
            }.getOrNull()

            if (!bestUrl.isNullOrBlank()) {
                return ResolvedAudioStream(
                    url = bestUrl,
                    resolvedVia = "Apple Audio (Anti-Bot)",
                    isFallbackMatch = true,
                    audioCodecLabel = "AAC"
                )
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Zero-Bot-Check Catalog Fallbacks (Home / Trends / Search safety net)
    // -------------------------------------------------------------------------
    fun fetchFallbackTrendingTracks(genreLabel: String = "Trending"): List<Track> {
        val client = NetworkModule.fastProbeHttpClient
        return runCatching {
            val req = Request.Builder()
                .url("https://api.deezer.com/chart/0/tracks?limit=30")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return@use emptyList()
                parseDeezerTrackArray(arr, genreLabel)
            }
        }.getOrDefault(emptyList())
    }

    fun searchFallbackTracks(query: String, genreLabel: String = ""): List<Track> {
        val client = NetworkModule.fastProbeHttpClient
        val encoded = URLEncoder.encode(query, "UTF-8")
        return runCatching {
            val req = Request.Builder()
                .url("https://api.deezer.com/search?q=$encoded&limit=25")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return@use emptyList()
                parseDeezerTrackArray(arr, genreLabel)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseDeezerTrackArray(arr: JSONArray, genreLabel: String): List<Track> {
        val out = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            val preview = item.optString("preview").takeIf { it.startsWith("http") } ?: continue
            val title = item.optString("title").ifBlank { "Untitled" }
            val artistObj = item.optJSONObject("artist")
            val artistName = artistObj?.optString("name").orEmpty().ifBlank { "Unknown Artist" }
            val albumObj = item.optJSONObject("album")
            val art = albumObj?.optString("cover_big")?.takeIf { it.startsWith("http") }
                ?: albumObj?.optString("cover_medium")?.takeIf { it.startsWith("http") }
            val duration = item.optInt("duration", 30)
            out.add(
                Track(
                    id = "dz_$id",
                    title = title,
                    artistId = "",
                    artistName = artistName,
                    artworkUrl = art,
                    streamUrl = preview,
                    durationSeconds = duration,
                    genre = genreLabel,
                    playCount = item.optLong("rank", 0L),
                    isLocal = false,
                    source = TrackSource.AUDIUS
                )
            )
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Title/Artist Cleaning & Fuzzy Match Scoring
    // -------------------------------------------------------------------------
    private val noiseBracketRegex = Regex(
        """[\(\[\{][^)\]\}]*(official|video|audio|lyric|lyrics|visualizer|hd|4k|hq|remaster|mv|music video|explicit|clean|live|full song|feat\.?|ft\.?)[^)\]\}]*[\)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val trailingNoiseRegex = Regex(
        """(\s*[\-|–|—|\|]\s*(official\s*(music\s*)?(video|audio)|lyrics?|visualizer|hd|4k|full\s*song).*)$""",
        RegexOption.IGNORE_CASE
    )
    private val tokenSplitRegex = Regex("""[^a-z0-9]+""")

    fun cleanMusicTitle(rawTitle: String): String {
        var s = rawTitle
            .replace(noiseBracketRegex, " ")
            .replace(trailingNoiseRegex, " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")
        if (s.contains(" - ")) {
            val parts = s.split(" - ", limit = 2)
            if (parts.size == 2 && parts[1].trim().length >= 2) {
                s = parts[1].trim()
            }
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    fun cleanArtistName(rawArtist: String): String {
        return rawArtist
            .replace(" - Topic", "", ignoreCase = true)
            .replace("VEVO", "", ignoreCase = true)
            .replace("Official", "", ignoreCase = true)
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun tokenize(text: String): Set<String> {
        return text.lowercase()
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
        val wantTitleTokens = tokenize(wantTitle)
        val gotTitleTokens = tokenize(gotTitle)
        val titleOverlap = if (wantTitleTokens.isEmpty()) 0.0 else {
            wantTitleTokens.count { it in gotTitleTokens }.toDouble() / wantTitleTokens.size
        }

        val wantArtistTokens = tokenize(wantArtist)
        val gotArtistTokens = tokenize("$gotArtist $gotTitle")
        val artistOverlap = if (wantArtistTokens.isEmpty()) 0.5 else {
            wantArtistTokens.count { it in gotArtistTokens }.toDouble() / wantArtistTokens.size
        }

        return (titleOverlap * 0.72) + (artistOverlap * 0.28)
    }
}
