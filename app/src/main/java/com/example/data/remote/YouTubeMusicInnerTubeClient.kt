package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

private const val YTM_TAG = "YouTubeMusicAPI"
private val YTM_JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/**
 * Native Kotlin YouTube Music InnerTube API Client (architecture inspired by Metrolist / OuterTune / InnerTune).
 *
 * - Uses official `music.youtube.com/youtubei/v1/` (`WEB_REMIX`) for YouTube Music charts, songs, artists,
 *   playlists, and Up-Next radio (`RDAMVM<videoId>`) with dynamically bootstrapped `visitorData`.
 * - Resolves FULL-LENGTH audio streams across 5 InnerTube player clients (`ANDROID_VR 1.65.10`,
 *   `ANDROID_VR 1.60.19`, `IOS 20.10.4` + HLS, `ANDROID_TESTSUITE`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`)
 *   and attaches exact matched `User-Agent` & session headers to prevent ExoPlayer's ~1:00-1:30 HTTP 403 cutoff.
 * - Filters out Shorts & short clips (< 95s) on discovery/chart feeds so users always get full-length songs.
 */
object YouTubeMusicInnerTubeClient {

    private const val WEB_REMIX_CLIENT_NAME = "WEB_REMIX"
    private const val WEB_REMIX_CLIENT_ID = "67"
    private const val DEFAULT_WEB_REMIX_CLIENT_VERSION = "1.20260101.01.00"
    private const val WEB_REMIX_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

    // Official YouTube Music InnerTube JSON Search Filter Params (raw base64 protobuf — NEVER URL-encoded!)
    private const val PARAM_SONGS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
    private const val PARAM_VIDEOS = "EgWKAQIQAWoMEAMQBBAJEAoQBRAV"
    private const val PARAM_ARTISTS = "EgWKAQIgAWoMEAMQBBAJEAoQBRAV"
    private const val PARAM_PLAYLISTS = "EgeKAQQoAEABagoQAxAEEAkQBRAK"

    // Used for Trending / Charts / Radio feeds so Shorts don't pollute discovery carousels
    private const val MIN_FULL_SONG_SECONDS = 100
    // Used ONLY for direct user search so genuine short YouTube Music songs (e.g. 1:20 phonk/interludes) still appear
    private const val MIN_SEARCH_SONG_SECONDS = 30

    // India-first + Asia-Pacific region codes for localized charts, search & suggestions
    private val ASIA_PRIORITY_REGIONS = setOf(
        "IN", "PK", "BD", "NP", "LK", "BT", "MV",
        "SG", "MY", "ID", "PH", "TH", "VN", "KH", "MM",
        "JP", "KR", "TW", "HK", "AE", "SA", "QA", "OM", "KW"
    )

    fun activeRegionCode(): String {
        val deviceCountry = java.util.Locale.getDefault().country.uppercase(java.util.Locale.ROOT)
        return if (deviceCountry in ASIA_PRIORITY_REGIONS) deviceCountry else "IN"
    }

    private fun activeAcceptLanguage(): String {
        return when (activeRegionCode()) {
            "IN" -> "en-IN,hi-IN;q=0.9,en;q=0.8"
            "JP" -> "ja-JP,en-IN;q=0.8,en;q=0.7"
            "KR" -> "ko-KR,en-IN;q=0.8,en;q=0.7"
            else -> "en-IN,en;q=0.9"
        }
    }

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedMobileVisitorData: String? = null

    @Volatile
    private var cachedApiKey: String? = null

    @Volatile
    private var cachedClientVersion: String = DEFAULT_WEB_REMIX_CLIENT_VERSION

    @Volatile
    private var sessionBootstrappedAtMs: Long = 0L

    @Volatile
    private var mobileSessionBootstrappedAtMs: Long = 0L

    private const val SESSION_TTL_MS = 30 * 60 * 1000L

    private val visitorDataRegex = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
    private val apiKeyRegex = Regex(""""INNERTUBE_API_KEY"\s*:\s*"([^"]+)"""")
    private val clientVersionRegex = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")

    private val mobileSessionLock = Any()
    private val webSessionLock = Any()

    // Track clients that repeatedly return HTTP 403 / LOGIN_REQUIRED on this network so
    // subsequent songs skip dead clients immediately instead of wasting sockets & battery.
    private val audioClientFailureCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val audioClientCooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val AUDIO_CLIENT_COOLDOWN_MS = 2 * 60 * 1000L

    @Volatile
    private var preferredInnerTubeClientKey: String? = null

    fun getPreferredInnerTubeClientKey(): String? = preferredInnerTubeClientKey

    internal fun recordAudioClientFailure(clientKey: String) {
        if (preferredInnerTubeClientKey == clientKey) {
            preferredInnerTubeClientKey = null
        }
        val count = (audioClientFailureCounts[clientKey] ?: 0) + 1
        audioClientFailureCounts[clientKey] = count
        if (count >= 2) {
            audioClientCooldownUntilMs[clientKey] = System.currentTimeMillis() + AUDIO_CLIENT_COOLDOWN_MS
        }
    }

    fun reportStreamFailureFromUrl(resolvedVia: String, streamUrl: String) {
        val urlTag = LibreTubeLocalExtractor.extractClientTagFromUrl(streamUrl).uppercase()
        val viaUpper = resolvedVia.uppercase()
        val matchedKeys = playerClients.filter { spec ->
            (urlTag.isNotBlank() && spec.clientName.equals(urlTag, ignoreCase = true)) ||
                viaUpper.contains(spec.label.uppercase())
        }.map { "${it.clientName}:${it.clientVersion}" }

        if (matchedKeys.isNotEmpty()) {
            matchedKeys.forEach { recordAudioClientFailure(it) }
            return
        }
        val pref = preferredInnerTubeClientKey
        if (!pref.isNullOrBlank()) {
            recordAudioClientFailure(pref)
        }
    }

    internal fun recordAudioClientSuccess(clientKey: String) {
        preferredInnerTubeClientKey = clientKey
        audioClientFailureCounts.remove(clientKey)
        audioClientCooldownUntilMs.remove(clientKey)
    }

    internal fun isAudioClientCooledDown(clientKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = audioClientCooldownUntilMs[clientKey] ?: return false
        if (nowMs >= until) {
            audioClientCooldownUntilMs.remove(clientKey)
            audioClientFailureCounts.remove(clientKey)
            return false
        }
        return true
    }

    internal fun resetAudioClientCooldowns() {
        preferredInnerTubeClientKey = null
        audioClientFailureCounts.clear()
        audioClientCooldownUntilMs.clear()
    }

    private fun invalidateWebSession() {
        synchronized(webSessionLock) {
            cachedVisitorData = null
            cachedApiKey = null
            sessionBootstrappedAtMs = 0L
        }
    }

    // -------------------------------------------------------------------------
    // Dynamic Session Bootstrap (Single-Flight Synchronized visitorData + key)
    // -------------------------------------------------------------------------
    fun getOrFetchMobileVisitorData(): String? = ensureMobileVisitorData()

    private fun ensureMobileVisitorData(): String? {
        val now = System.currentTimeMillis()
        val existing = cachedMobileVisitorData
        if (!existing.isNullOrBlank() && now - mobileSessionBootstrappedAtMs < SESSION_TTL_MS) {
            return existing
        }
        synchronized(mobileSessionLock) {
            val recheckNow = System.currentTimeMillis()
            val recheck = cachedMobileVisitorData
            if (!recheck.isNullOrBlank() && recheckNow - mobileSessionBootstrappedAtMs < SESSION_TTL_MS) {
                return recheck
            }
            runCatching {
                val vrUa = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                val clientObj = JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.71.26")
                    put("userAgent", vrUa)
                    put("hl", "en")
                    put("gl", activeRegionCode())
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("androidSdkVersion", 32)
                }
                val payload = JSONObject().put("context", JSONObject().put("client", clientObj))
                val req = Request.Builder()
                    .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                    .post(payload.toString().toRequestBody(YTM_JSON_MEDIA))
                    .header("User-Agent", vrUa)
                    .header("X-YouTube-Client-Name", "28")
                    .header("X-YouTube-Client-Version", "1.71.26")
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val vd = json.optJSONObject("responseContext")?.optString("visitorData")
                        if (!vd.isNullOrBlank()) {
                            cachedMobileVisitorData = vd
                            mobileSessionBootstrappedAtMs = System.currentTimeMillis()
                        }
                    }
                }
            }.onFailure {
                Log.d(YTM_TAG, "Mobile visitor_id fetch failed: ${it.message}")
            }
            // NEVER fall back to WEB `cachedVisitorData` — sending a web visitorData token
            // to ANDROID_VR / IOS / ANDROID_* player endpoints triggers LOGIN_REQUIRED!
            return cachedMobileVisitorData
        }
    }

    /**
     * Silently warms both mobile (`ANDROID_VR`) and web (`WEB_REMIX`) InnerTube sessions in parallel
     * right after app launch so the very first song tap avoids an extra ~300-800ms bootstrap round-trip.
     */
    suspend fun prewarmSessions() = withContext(Dispatchers.IO) {
        coroutineScope {
            launch(Dispatchers.IO) { runCatching { ensureMobileVisitorData() } }
            if (!BotBypassAudioResolver.preferLowCpuResolution) {
                launch(Dispatchers.IO) { runCatching { ensureSession() } }
            }
        }
    }

    internal fun setCachedSessionsForTest(webVisitorData: String?, mobileVisitorData: String?, bootstrappedAtMs: Long) {
        cachedVisitorData = webVisitorData
        cachedMobileVisitorData = mobileVisitorData
        mobileSessionBootstrappedAtMs = bootstrappedAtMs
    }

    private fun ensureSession(forceRefresh: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && !cachedVisitorData.isNullOrBlank() && now - sessionBootstrappedAtMs < SESSION_TTL_MS) {
            return
        }
        synchronized(webSessionLock) {
            val recheckNow = System.currentTimeMillis()
            if (!forceRefresh && !cachedVisitorData.isNullOrBlank() && recheckNow - sessionBootstrappedAtMs < SESSION_TTL_MS) {
                return
            }

            // Strategy A: Lightweight GET to music.youtube.com to obtain genuine visitorData, clientVersion & web key
            runCatching {
                val req = Request.Builder()
                    .url("https://music.youtube.com/")
                    .header("User-Agent", WEB_REMIX_UA)
                    .header("Accept-Language", activeAcceptLanguage())
                    .header("Cookie", "SOCS=CAI")
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        visitorDataRegex.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                            cachedVisitorData = it
                        }
                        apiKeyRegex.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                            cachedApiKey = it
                        }
                        clientVersionRegex.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.startsWith("1.") }?.let {
                            cachedClientVersion = it
                        }
                        if (!cachedVisitorData.isNullOrBlank()) {
                            sessionBootstrappedAtMs = System.currentTimeMillis()
                        }
                    }
                }
            }.onFailure {
                Log.d(YTM_TAG, "Bootstrap music.youtube.com failed: ${it.message}")
            }

            // Strategy B: Fallback to official visitor_id endpoint
            if (cachedVisitorData.isNullOrBlank()) {
                runCatching {
                    val payload = JSONObject().put("context", buildWebRemixContext(null))
                    val req = Request.Builder()
                        .url("https://music.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                        .post(payload.toString().toRequestBody(YTM_JSON_MEDIA))
                        .header("User-Agent", WEB_REMIX_UA)
                        .header("Origin", "https://music.youtube.com")
                        .header("X-Origin", "https://music.youtube.com")
                        .header("Referer", "https://music.youtube.com/")
                        .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
                        .header("X-YouTube-Client-Version", cachedClientVersion)
                        .header("X-YouTube-Bootstrap-Logged-In", "false")
                        .header("Cookie", "SOCS=CAI")
                        .build()
                    NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val json = JSONObject(resp.body?.string().orEmpty())
                            val vd = json.optJSONObject("responseContext")?.optString("visitorData")
                            if (!vd.isNullOrBlank()) {
                                cachedVisitorData = vd
                                sessionBootstrappedAtMs = System.currentTimeMillis()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun buildWebRemixContext(visitorData: String?): JSONObject {
        val region = activeRegionCode()
        val client = JSONObject().apply {
            put("clientName", WEB_REMIX_CLIENT_NAME)
            put("clientVersion", cachedClientVersion)
            put("hl", "en")
            put("gl", region)
            if (!visitorData.isNullOrBlank()) {
                put("visitorData", visitorData)
            }
        }
        return JSONObject().put("client", client)
    }

    private fun postMusicEndpoint(endpoint: String, extraBody: JSONObject, allowSessionRetry: Boolean = true): JSONObject? {
        ensureSession()
        val vd = cachedVisitorData
        val payload = JSONObject(extraBody.toString()).apply {
            put("context", buildWebRemixContext(vd))
        }
        val keySuffix = cachedApiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" } ?: ""
        val continuation = extraBody.optString("continuation").takeIf { it.isNotBlank() }
        val continuationSuffix = if (continuation != null) {
            val enc = java.net.URLEncoder.encode(continuation, "UTF-8")
            "&ctoken=$enc&continuation=$enc&type=next"
        } else {
            ""
        }
        val reqBuilder = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false$continuationSuffix$keySuffix")
            .post(payload.toString().toRequestBody(YTM_JSON_MEDIA))
            .header("User-Agent", WEB_REMIX_UA)
            .header("Origin", "https://music.youtube.com")
            .header("X-Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("Accept-Language", activeAcceptLanguage())
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", cachedClientVersion)
            .header("X-YouTube-Bootstrap-Logged-In", "false")
            .header("Cookie", "SOCS=CAI")
        if (!vd.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", vd)
        }
        var shouldRetrySession = false
        val responseJson = runCatching {
            NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(YTM_TAG, "YouTube Music $endpoint HTTP ${resp.code}")
                    if (allowSessionRetry && (resp.code == 400 || resp.code == 403)) {
                        shouldRetrySession = true
                    }
                    return@use null
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                json.optJSONObject("responseContext")?.optString("visitorData")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { cachedVisitorData = it }
                json
            }
        }.onFailure {
            Log.w(YTM_TAG, "YouTube Music $endpoint error: ${it.message}")
        }.getOrNull()

        if (responseJson == null && shouldRetrySession && allowSessionRetry) {
            invalidateWebSession()
            ensureSession(forceRefresh = true)
            return postMusicEndpoint(endpoint, extraBody, allowSessionRetry = false)
        }
        return responseJson
    }

    // -------------------------------------------------------------------------
    // Catalog: Trending / Charts / Genres / Search / Artist / Playlist / Radio
    // -------------------------------------------------------------------------
    fun fetchTrendingTracks(genre: String?, time: String?): List<Track> {
        val cleanGenre = genre?.takeIf { it != "All" && it.isNotBlank() }

        // For All + week, try official YouTube Music Charts browse (`FEmusic_charts`) first!
        if (cleanGenre == null && (time == null || time == "week")) {
            val chartJson = postMusicEndpoint(
                "browse",
                JSONObject().put("browseId", "FEmusic_charts")
            )
            if (chartJson != null) {
                val parsed = extractResponsiveTracks(chartJson, "Charts")
                    .filter { isFullLengthOrUnknown(it) }
                    .distinctBy { it.id }
                if (parsed.size >= 8) return parsed.take(30)
            }
        }

        val query = when {
            cleanGenre != null && time == "month" -> "top $cleanGenre India Asia hit songs"
            cleanGenre != null && time == "allTime" -> "best $cleanGenre all time hits"
            cleanGenre != null -> "latest $cleanGenre hit songs"
            time == "month" -> "top Bollywood Hindi Punjabi Asia hit songs"
            time == "allTime" -> "greatest Bollywood Indian Asian hit songs"
            else -> "top India trending songs Bollywood Punjabi hits"
        }
        val songs = searchTracks(query, cleanGenre ?: "Trending", requireFullLength = true)
        val realSongs = songs.filter { it.durationSeconds in MIN_FULL_SONG_SECONDS..900 }
        return (realSongs.ifEmpty { songs }).distinctBy { it.id }
    }

    fun fetchUndergroundTracks(): List<Track> {
        return searchTracks("Indian indie lofi chill Hindi acoustic songs", "Underground", requireFullLength = true)
            .distinctBy { it.id }
    }

    fun fetchTrendingPlaylists(): List<RemotePlaylist> {
        val browseJson = postMusicEndpoint("browse", JSONObject().put("browseId", "FEmusic_explore"))
        val fromExplore = if (browseJson != null) {
            extractTwoRowPlaylists(browseJson).distinctBy { it.id }
        } else emptyList()
        if (fromExplore.size >= 5) return fromExplore.take(15)
        return searchPlaylists("India top hits Bollywood Punjabi playlist").take(15)
    }

    data class YtmSearchPageResult(
        val tracks: List<Track>,
        val nextContinuationToken: String? = null,
        val topResultIds: Set<String> = emptySet()
    )

    data class YtmExactTopSearchResult(
        val topResultTracks: List<Track> = emptyList(),
        val songsShelfTracks: List<Track> = emptyList(),
        val videosShelfTracks: List<Track> = emptyList(),
        val songsChipParams: String? = null,
        val videosChipParams: String? = null
    )

    fun searchTracks(
        query: String,
        genreLabel: String = "",
        requireFullLength: Boolean = false
    ): List<Track> = searchTracksPage(
        query = query,
        genreLabel = genreLabel,
        requireFullLength = requireFullLength,
        continuationToken = null
    ).tracks

    /**
     * Exact YouTube Music Songs Search (`PARAM_SONGS` or live Songs chip params) with genuine continuation pagination.
     * Preserves YouTube Music's exact server order (same to same as YouTube Music).
     */
    fun searchTracksPage(
        query: String,
        genreLabel: String = "",
        requireFullLength: Boolean = false,
        continuationToken: String? = null,
        customParams: String? = null
    ): YtmSearchPageResult {
        val cleanQuery = query.trim().ifBlank { "top songs" }
        val allowShortClips = isShortClipQuery(cleanQuery)
        val effectiveParams = customParams?.takeIf { it.isNotBlank() } ?: PARAM_SONGS

        val body = if (!continuationToken.isNullOrBlank()) {
            JSONObject().put("continuation", continuationToken)
        } else {
            JSONObject()
                .put("query", cleanQuery)
                .put("params", effectiveParams)
        }

        val json = postMusicEndpoint("search", body) ?: return YtmSearchPageResult(emptyList(), null)
        val nextToken = extractContinuationToken(json)
        val all = extractResponsiveTracks(json, genreLabel)
            .distinctBy { it.id }
            .map { it.copy(playCount = 0L) }

        val filtered = when {
            allowShortClips -> all
            requireFullLength -> {
                val fullLength = all.filter { isFullLengthOrUnknown(it) }
                fullLength.ifEmpty { all }
            }
            else -> {
                // Direct user search: keep ALL genuine YouTube Music songs (only drop <30s clips)
                val songsOnly = all.filter { it.durationSeconds == 0 || it.durationSeconds >= MIN_SEARCH_SONG_SECONDS }
                songsOnly.ifEmpty { all }
            }
        }
        return YtmSearchPageResult(tracks = filtered, nextContinuationToken = nextToken)
    }

    /**
     * Exact YouTube Music Unfiltered Top Search (`POST /youtubei/v1/search` with only `query`),
     * matching the exact layout & order shown in the YouTube Music app:
     * 1. Top Result card (`musicCardShelfRenderer`) + its embedded top songs (if Artist/Album card)
     * 2. "Songs" shelf (`musicShelfRenderer` titled "Songs")
     * 3. "Videos" shelf (`musicShelfRenderer` titled "Videos")
     * Also extracts the live `"Songs"` & `"Videos"` filter chip params directly from YouTube Music's response!
     */
    fun searchExactYouTubeMusic(
        query: String,
        genreLabel: String = ""
    ): YtmExactTopSearchResult {
        val cleanQuery = query.trim().ifBlank { return YtmExactTopSearchResult() }
        val allowShortClips = isShortClipQuery(cleanQuery)
        val json = postMusicEndpoint(
            "search",
            JSONObject().put("query", cleanQuery)
        ) ?: return YtmExactTopSearchResult()

        fun filterSearchTracks(list: List<Track>): List<Track> {
            val cleaned = list.distinctBy { it.id }.map { it.copy(playCount = 0L) }
            if (allowShortClips) return cleaned
            val valid = cleaned.filter { it.durationSeconds == 0 || it.durationSeconds >= MIN_SEARCH_SONG_SECONDS }
            return valid.ifEmpty { cleaned }
        }

        val topCard = filterSearchTracks(extractCardShelfTracks(json, genreLabel))
        val (songsShelf, videosShelf) = extractNamedMusicShelves(json, genreLabel)
        val chipParams = extractSearchFilterChipParams(json)

        return YtmExactTopSearchResult(
            topResultTracks = topCard,
            songsShelfTracks = filterSearchTracks(songsShelf),
            videosShelfTracks = filterSearchTracks(videosShelf),
            songsChipParams = chipParams["songs"],
            videosChipParams = chipParams["videos"]
        )
    }

    fun searchPopularTracksWithTopIds(
        query: String,
        genreLabel: String = ""
    ): YtmSearchPageResult {
        val exact = searchExactYouTubeMusic(query, genreLabel)
        val topIds = exact.topResultTracks.map { it.id }.toSet()
        val merged = (exact.topResultTracks + exact.songsShelfTracks + exact.videosShelfTracks)
            .distinctBy { it.id }
        return YtmSearchPageResult(
            tracks = merged,
            nextContinuationToken = null,
            topResultIds = topIds
        )
    }

    fun searchPopularTracks(
        query: String,
        genreLabel: String = ""
    ): List<Track> = searchPopularTracksWithTopIds(query, genreLabel).tracks

    /**
     * Exact YouTube Music Videos Search (`PARAM_VIDEOS` or live Videos chip params)
     * for official music videos, lyric videos, movie OSTs, and regional uploads.
     */
    fun searchVideoTracks(
        query: String,
        genreLabel: String = "",
        customParams: String? = null
    ): List<Track> {
        val cleanQuery = query.trim().ifBlank { return emptyList() }
        val allowShortClips = isShortClipQuery(cleanQuery)
        val effectiveParams = customParams?.takeIf { it.isNotBlank() } ?: PARAM_VIDEOS
        val json = postMusicEndpoint(
            "search",
            JSONObject()
                .put("query", cleanQuery)
                .put("params", effectiveParams)
        ) ?: return emptyList()
        val all = extractResponsiveTracks(json, genreLabel)
            .distinctBy { it.id }
            .map { it.copy(playCount = 0L) }
        if (allowShortClips) return all
        val valid = all.filter { it.durationSeconds == 0 || it.durationSeconds >= MIN_SEARCH_SONG_SECONDS }
        return valid.ifEmpty { all }
    }

    private fun isShortClipQuery(query: String): Boolean {
        val q = query.lowercase()
        return q.contains("teaser") || q.contains("trailer") || q.contains("promo") ||
            q.contains("ringtone") || q.contains("interlude") || q.contains("intro") ||
            q.contains("skit") || q.contains("short")
    }

    private fun extractContinuationToken(root: JSONObject): String? {
        var found: String? = null
        collectObjectsByKey(root, "nextContinuationData") { obj ->
            if (found == null) {
                found = obj.optString("continuation").takeIf { it.isNotBlank() }
            }
        }
        return found
    }

    fun fetchSearchSuggestions(query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()

        // Primary: YouTube Music native get_search_suggestions
        val ytmSuggestions = runCatching {
            val json = postMusicEndpoint(
                "music/get_search_suggestions",
                JSONObject().put("input", clean)
            ) ?: return@runCatching emptyList()
            val out = LinkedHashSet<String>()
            val contents = json.optJSONArray("contents") ?: return@runCatching emptyList()
            for (i in 0 until contents.length()) {
                val section = contents.optJSONObject(i)
                    ?.optJSONObject("searchSuggestionsSectionRenderer") ?: continue
                val items = section.optJSONArray("contents") ?: continue
                for (j in 0 until items.length()) {
                    val item = items.optJSONObject(j) ?: continue
                    val renderer = item.optJSONObject("searchSuggestionRenderer") ?: continue
                    val text = renderer.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("searchEndpoint")
                        ?.optString("query")
                        ?.takeIf { it.isNotBlank() }
                        ?: renderer.optJSONObject("suggestion")
                            ?.optJSONArray("runs")
                            ?.let { runs ->
                                buildString {
                                    for (k in 0 until runs.length()) {
                                        append(runs.optJSONObject(k)?.optString("text").orEmpty())
                                    }
                                }
                            }
                    if (!text.isNullOrBlank()) out.add(text.trim())
                    if (out.size >= 8) break
                }
            }
            out.toList()
        }.getOrDefault(emptyList())

        if (ytmSuggestions.isNotEmpty()) return ytmSuggestions

        // Fallback: fast public autocomplete endpoint localized to India/Asia region
        return runCatching {
            val encoded = java.net.URLEncoder.encode(clean, "UTF-8")
            val region = activeRegionCode()
            val req = Request.Builder()
                .url("https://suggestqueries-clients6.youtube.com/complete/search?client=firefox&ds=yt&gl=$region&hl=en&q=$encoded")
                .header("User-Agent", WEB_REMIX_UA)
                .header("Accept-Language", activeAcceptLanguage())
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                val items = arr.optJSONArray(1) ?: return@use emptyList()
                (0 until items.length()).mapNotNull { idx ->
                    items.optString(idx)?.takeIf { it.isNotBlank() }
                }.take(8)
            }
        }.getOrDefault(emptyList())
    }

    fun searchArtists(query: String): List<Artist> {
        val cleanQuery = query.trim().ifBlank { "popular artists" }
        val json = postMusicEndpoint(
            "search",
            JSONObject()
                .put("query", cleanQuery)
                .put("params", PARAM_ARTISTS)
        ) ?: return emptyList()

        val out = mutableListOf<Artist>()
        collectObjectsByKey(json, "musicResponsiveListItemRenderer") { item ->
            val navBrowseId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.isNotBlank() } ?: return@collectObjectsByKey
            val cols = item.optJSONArray("flexColumns") ?: return@collectObjectsByKey
            val name = extractFlexColumnText(cols, 0).ifBlank { return@collectObjectsByKey }
            val subText = extractFlexColumnText(cols, 1)
            val avatar = extractBestThumbnail(item)
            out.add(
                Artist(
                    id = navBrowseId,
                    name = name,
                    handle = navBrowseId,
                    avatarUrl = avatar,
                    bio = subText.ifBlank { "Artist on YouTube Music" },
                    followerCount = parseSubscriberCount(subText),
                    isVerified = true,
                    source = TrackSource.YOUTUBE_MUSIC
                )
            )
        }
        return out.distinctBy { it.id }
    }

    fun searchPlaylists(query: String): List<RemotePlaylist> {
        val cleanQuery = query.trim().ifBlank { "top hits" }
        val json = postMusicEndpoint(
            "search",
            JSONObject()
                .put("query", cleanQuery)
                .put("params", PARAM_PLAYLISTS)
        ) ?: return emptyList()

        val out = mutableListOf<RemotePlaylist>()
        collectObjectsByKey(json, "musicResponsiveListItemRenderer") { item ->
            val browseId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.isNotBlank() } ?: return@collectObjectsByKey
            val cols = item.optJSONArray("flexColumns") ?: return@collectObjectsByKey
            val title = extractFlexColumnText(cols, 0).ifBlank { return@collectObjectsByKey }
            val subtitle = extractFlexColumnText(cols, 1)
            val creator = subtitle.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
            val art = extractBestThumbnail(item)
            out.add(
                RemotePlaylist(
                    id = browseId,
                    name = title,
                    creatorName = creator,
                    artworkUrl = art,
                    trackCount = 0,
                    isAlbum = false,
                    source = TrackSource.YOUTUBE_MUSIC
                )
            )
        }
        return out.distinctBy { it.id }
    }

    fun fetchArtistDetail(artistIdOrName: String, fallbackName: String = ""): Pair<Artist, List<Track>> {
        val cleanId = artistIdOrName.trim()
        val browseId = when {
            cleanId.startsWith("UC") || cleanId.startsWith("MP") -> cleanId
            cleanId.contains("/channel/") -> cleanId.substringAfter("/channel/").substringBefore("?").substringBefore("/")
            else -> ""
        }

        if (browseId.isNotBlank()) {
            val json = postMusicEndpoint("browse", JSONObject().put("browseId", browseId))
            if (json != null) {
                val header = json.optJSONObject("header")?.optJSONObject("musicImmersiveHeaderRenderer")
                    ?: json.optJSONObject("header")?.optJSONObject("musicVisualHeaderRenderer")
                val name = extractRunsText(header?.optJSONObject("title")).ifBlank {
                    fallbackName.ifBlank { "Artist" }
                }
                val bio = extractRunsText(header?.optJSONObject("description"))
                val thumb = extractBestThumbnail(header)
                val tracks = extractResponsiveTracks(json, "")
                    .filter { isFullLengthOrUnknown(it) }
                    .distinctBy { it.id }
                    .ifEmpty { searchTracks(name, requireFullLength = true) }

                val artist = Artist(
                    id = browseId,
                    name = name,
                    handle = browseId,
                    avatarUrl = thumb ?: tracks.firstOrNull()?.artworkUrl,
                    coverUrl = thumb,
                    bio = bio,
                    trackCount = tracks.size,
                    isVerified = true,
                    source = TrackSource.YOUTUBE_MUSIC
                )
                return artist to tracks
            }
        }

        val query = fallbackName.ifBlank { cleanId }.ifBlank { "Top Artist" }
        val tracks = searchTracks(query, requireFullLength = true)
        val artist = Artist(
            id = cleanId.ifBlank { query },
            name = query,
            avatarUrl = tracks.firstOrNull()?.artworkUrl,
            trackCount = tracks.size,
            isVerified = true,
            source = TrackSource.YOUTUBE_MUSIC
        )
        return artist to tracks
    }

    fun fetchPlaylistTracks(playlistIdOrUrl: String): List<Track> {
        val raw = playlistIdOrUrl.trim()
        val browseId = when {
            raw.startsWith("VL") || raw.startsWith("MPREb_") -> raw
            raw.contains("list=") -> "VL" + raw.substringAfter("list=").substringBefore("&")
            raw.startsWith("PL") || raw.startsWith("RD") || raw.startsWith("OLAK") -> "VL$raw"
            else -> raw
        }
        val json = postMusicEndpoint("browse", JSONObject().put("browseId", browseId))
            ?: return emptyList()
        return extractResponsiveTracks(json, "")
            .distinctBy { it.id }
    }

    fun fetchRelatedTracks(videoId: String): List<Track> {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return emptyList()
        val json = postMusicEndpoint(
            "next",
            JSONObject()
                .put("videoId", cleanId)
                .put("playlistId", "RDAMVM$cleanId")
                .put("isAudioOnly", true)
        ) ?: return emptyList()

        val out = mutableListOf<Track>()
        collectObjectsByKey(json, "playlistPanelVideoRenderer") { item ->
            val vid = item.optString("videoId").takeIf { it.length == 11 } ?: return@collectObjectsByKey
            if (vid == cleanId) return@collectObjectsByKey
            val title = extractRunsText(item.optJSONObject("title")).ifBlank { return@collectObjectsByKey }
            val byline = extractRunsText(item.optJSONObject("shortBylineText"))
                .ifBlank { extractRunsText(item.optJSONObject("longBylineText")) }
            val artistName = byline.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
            val durationSec = parseDurationText(extractRunsText(item.optJSONObject("lengthText")))
            if (durationSec in 1 until MIN_FULL_SONG_SECONDS) return@collectObjectsByKey
            val art = extractBestThumbnail(item)
            out.add(
                Track(
                    id = vid,
                    title = title,
                    artistId = extractBrowseIdFromRuns(item.optJSONObject("shortBylineText")),
                    artistName = artistName,
                    artworkUrl = art,
                    streamUrl = "yt://$vid",
                    durationSeconds = durationSec,
                    genre = "Radio",
                    isLocal = false,
                    source = TrackSource.YOUTUBE_MUSIC
                )
            )
        }
        return out.distinctBy { it.id }.take(18)
    }

    // -------------------------------------------------------------------------
    // Full-Length Audio Stream Resolution (8-Client Isolated InnerTube Rotation)
    // -------------------------------------------------------------------------
    private data class PlayerClientSpec(
        val label: String,
        val clientName: String,
        val clientVersion: String,
        val headerClientId: String,
        val userAgent: String,
        val endpointHost: String = "https://www.youtube.com",
        val extraClientFields: Map<String, Any> = emptyMap(),
        val isEmbedded: Boolean = false,
        val attachWebVisitorContext: Boolean = false,
        val attachMobileVisitorId: Boolean = false,
        val usesSignatureTimestamp: Boolean = false
    )

    private val playerClients = listOf(
        // 1. ANDROID_VR 1.71.26 (Quest 3 Android 12L SDK 32) — primary non-ciphered M4A & Opus client
        PlayerClientSpec(
            label = "YT Music VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.71.26",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 2. TVHTML5_SIMPLY 1.0 — yt-dlp's top unauthenticated fallback for copyrighted music (cipher + sts!)
        PlayerClientSpec(
            label = "YT Music TV Simply",
            clientName = "TVHTML5_SIMPLY",
            clientVersion = "1.0",
            headerClientId = "75",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 3. IOS 20.10.4 — direct M4A + segmented full-length HLS manifest (resists progressive 403s)
        PlayerClientSpec(
            label = "YT Music iOS",
            clientName = "IOS",
            clientVersion = "20.10.4",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone16,2",
                "osName" to "iPhone",
                "osVersion" to "18.3.2.22D82"
            )
        ),
        // 4. ANDROID_VR 1.65.10 (Quest 3 Android 12L) — proven unthrottled M4A & Opus
        PlayerClientSpec(
            label = "YT Music VR 12L",
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 5. TVHTML5_SIMPLY_EMBEDDED_PLAYER 2.0 — resilient embedded Smart TV client (cipher + sts, NO web cookies!)
        PlayerClientSpec(
            label = "YT Music TV Embed",
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            headerClientId = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            isEmbedded = true,
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 6. TVHTML5 7.20250923.16.00 — Living Room Smart TV client (cipher + sts, NO web cookies!)
        PlayerClientSpec(
            label = "YT Music TV",
            clientName = "TVHTML5",
            clientVersion = "7.20250923.16.00",
            headerClientId = "7",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 7. VISIONOS 0.1 — lightweight Apple Vision Pro HLS + adaptive M4A client
        PlayerClientSpec(
            label = "YT VisionOS",
            clientName = "VISIONOS",
            clientVersion = "0.1",
            headerClientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15",
            attachMobileVisitorId = false,
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "RealityDevice14,1",
                "osName" to "visionOS",
                "osVersion" to "1.3.21O771"
            )
        ),
        // 8. ANDROID_VR 1.61.48 — secondary VR client version fallback
        PlayerClientSpec(
            label = "YT Music VR Alt",
            clientName = "ANDROID_VR",
            clientVersion = "1.61.48",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 9. IOS 19.45.4 — secondary iOS client for M4A & HLS audio
        PlayerClientSpec(
            label = "YT Music iOS Alt",
            clientName = "IOS",
            clientVersion = "19.45.4",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/19.45.4 (iPhone15,3; U; CPU iOS 18_1_1 like Mac OS X;)",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone15,3",
                "osName" to "iPhone",
                "osVersion" to "18.1.1.22B91"
            )
        ),
        // 10. WEB_SAFARI — macOS Safari returning HLS master + decipherable adaptive M4A
        PlayerClientSpec(
            label = "YT Safari Audio",
            clientName = "WEB_SAFARI",
            clientVersion = "1.20260101.01.00",
            headerClientId = "67",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15",
            attachWebVisitorContext = true,
            usesSignatureTimestamp = true
        ),
        // 11. WEB_EMBEDDED_PLAYER — embedded web player fallback with live sts & cipher deciphering
        PlayerClientSpec(
            label = "YT Web Embed",
            clientName = "WEB_EMBEDDED_PLAYER",
            clientVersion = "1.20260101.00.00",
            headerClientId = "56",
            userAgent = WEB_REMIX_UA,
            isEmbedded = true,
            attachWebVisitorContext = true,
            usesSignatureTimestamp = true
        )
    )

    private data class AudioFormatCandidate(
        val url: String,
        val mime: String,
        val bitrateKbps: Int,
        val codecLabel: String,
        val approxDurationMs: Long,
        val contentLengthBytes: Long = 0L
    )

    private fun generateCpn(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val rnd = java.util.concurrent.ThreadLocalRandom.current()
        return buildString(16) {
            repeat(16) { append(chars[rnd.nextInt(chars.length)]) }
        }
    }

    private fun resolveAudioViaSingleClient(
        spec: PlayerClientSpec,
        videoId: String,
        webVisitorData: String?,
        mobileVisitorData: String?,
        keySuffix: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean,
        expectedDurationSeconds: Int,
        streamValidator: ((ResolvedAudioStream) -> Boolean)? = null,
        onUnvalidatedCandidate: ((ResolvedAudioStream) -> Unit)? = null
    ): ResolvedAudioStream? {
        return runCatching {
            val activeVisitorData = when {
                spec.attachWebVisitorContext -> webVisitorData
                spec.attachMobileVisitorId -> mobileVisitorData
                else -> null
            }
            val clientObj = JSONObject().apply {
                put("clientName", spec.clientName)
                put("clientVersion", spec.clientVersion)
                put("userAgent", spec.userAgent)
                put("hl", "en")
                put("gl", activeRegionCode())
                if (!activeVisitorData.isNullOrBlank()) {
                    put("visitorData", activeVisitorData)
                }
                spec.extraClientFields.forEach { (k, v) -> put(k, v) }
            }
            val contextObj = JSONObject().apply {
                put("client", clientObj)
                if (spec.isEmbedded) {
                    put("thirdParty", JSONObject().put("embedUrl", "https://www.youtube.com/"))
                }
            }
            val sts = if (spec.usesSignatureTimestamp) {
                LibreTubeLocalExtractor.getSignatureTimestampOrNull(videoId)
            } else {
                null
            }
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", generateCpn())
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", contextObj)
                if (sts != null && sts > 0) {
                    put(
                        "playbackContext",
                        JSONObject().put(
                            "contentPlaybackContext",
                            JSONObject().put("signatureTimestamp", sts)
                        )
                    )
                }
            }

            val endpointUrl = if (spec.attachWebVisitorContext) {
                "${spec.endpointHost}/youtubei/v1/player?prettyPrint=false$keySuffix"
            } else {
                "${spec.endpointHost}/youtubei/v1/player?prettyPrint=false"
            }

            val reqBuilder = Request.Builder()
                .url(endpointUrl)
                .post(payload.toString().toRequestBody(YTM_JSON_MEDIA))
                .header("User-Agent", spec.userAgent)
                .header("X-YouTube-Client-Name", spec.headerClientId)
                .header("X-YouTube-Client-Version", spec.clientVersion)

            if (spec.attachWebVisitorContext) {
                reqBuilder.header("Origin", spec.endpointHost)
                reqBuilder.header("Referer", "${spec.endpointHost}/")
                reqBuilder.header("Cookie", "SOCS=CAI")
                if (!webVisitorData.isNullOrBlank()) {
                    reqBuilder.header("X-Goog-Visitor-Id", webVisitorData)
                }
            } else if (spec.attachMobileVisitorId && !mobileVisitorData.isNullOrBlank()) {
                reqBuilder.header("X-Goog-Visitor-Id", mobileVisitorData)
            }

            val clientKey = "${spec.clientName}:${spec.clientVersion}"
            NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 400 || resp.code == 403) {
                        recordAudioClientFailure(clientKey)
                    }
                    return@use null
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                if (spec.attachMobileVisitorId) {
                    json.optJSONObject("responseContext")?.optString("visitorData")
                        ?.takeIf { it.isNotBlank() }
                        ?.let {
                            cachedMobileVisitorData = it
                            mobileSessionBootstrappedAtMs = System.currentTimeMillis()
                        }
                }
                val playability = json.optJSONObject("playabilityStatus")
                val status = playability?.optString("status").orEmpty()
                if (!status.equals("OK", ignoreCase = true)) {
                    Log.d(YTM_TAG, "${spec.label} $status: ${playability?.optString("reason")}")
                    if (status.equals("LOGIN_REQUIRED", ignoreCase = true)) {
                        recordAudioClientFailure(clientKey)
                    }
                    return@use null
                }
                // Keep media CDN headers strictly scoped (avoid X-Goog-Visitor-Id on googlevideo.com CDN nodes)
                val baseStreamHeaders = buildMap {
                    put("User-Agent", spec.userAgent)
                    if (spec.isEmbedded || spec.clientName.startsWith("TVHTML5") || spec.attachWebVisitorContext) {
                        put("Origin", spec.endpointHost)
                        put("Referer", "${spec.endpointHost}/")
                    }
                }
                val effectivePreferHls = preferHls || spec.clientName == "IOS" || spec.clientName == "VISIONOS"
                val candidates = parsePlayerAudioCandidates(
                    json = json,
                    engineLabel = spec.label,
                    audioQuality = audioQuality,
                    audioFormat = audioFormat,
                    preferHls = effectivePreferHls,
                    streamHeaders = baseStreamHeaders,
                    videoId = videoId
                )
                for (rawCand in candidates) {
                    if (isStreamDurationTruncated(rawCand.durationMs, expectedDurationSeconds)) continue
                    val alignedHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
                        url = rawCand.url,
                        preferredHeaders = rawCand.requestHeaders
                    )
                    val cand = if (alignedHeaders != rawCand.requestHeaders) {
                        rawCand.copy(requestHeaders = alignedHeaders)
                    } else {
                        rawCand
                    }
                    onUnvalidatedCandidate?.invoke(cand)
                    if (streamValidator == null || streamValidator(cand)) {
                        recordAudioClientSuccess(clientKey)
                        return@use cand
                    }
                }
                null
            }
        }.getOrNull()
    }

    /**
     * Races healthy InnerTube clients IN PARALLEL (and automatically brings in iOS HLS after a 900ms
     * head-start for direct M4A/Opus when [preferHls] is false) and returns IMMEDIATELY as soon as
     * the first validated full-length stream arrives. Cooled-down clients are skipped to save CPU/sockets.
     */
    suspend fun resolveAudioStreamParallel(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean = false,
        expectedDurationSeconds: Int = 0,
        timeoutMs: Long = 7_500L,
        streamValidator: ((ResolvedAudioStream) -> Boolean)? = null,
        onUnvalidatedCandidate: ((ResolvedAudioStream) -> Unit)? = null
    ): ResolvedAudioStream? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                if (cachedMobileVisitorData.isNullOrBlank()) {
                    val mobileVdJob = launch(Dispatchers.IO) { runCatching { ensureMobileVisitorData() } }
                    withTimeoutOrNull(320L) {
                        mobileVdJob.join()
                    }
                }

                val healthyClients = playerClients.filterNot { spec ->
                    isAudioClientCooledDown("${spec.clientName}:${spec.clientVersion}")
                }.ifEmpty {
                    resetAudioClientCooldowns()
                    playerClients
                }

                val stickyKey = preferredInnerTubeClientKey
                val sortedClients = when {
                    preferHls -> healthyClients.sortedBy {
                        val key = "${it.clientName}:${it.clientVersion}"
                        when {
                            it.clientName == "IOS" -> 0
                            stickyKey != null && key == stickyKey -> 1
                            else -> 2
                        }
                    }
                    !stickyKey.isNullOrBlank() -> healthyClients.sortedBy {
                        when {
                            "${it.clientName}:${it.clientVersion}" == stickyKey -> 0
                            it.clientName == "ANDROID_VR" -> 1
                            it.clientName == "IOS" -> 2
                            it.clientName == "TVHTML5_SIMPLY" -> 3
                            else -> 4
                        }
                    }
                    else -> healthyClients
                }
                val lowCpu = BotBypassAudioResolver.preferLowCpuResolution
                val clientCap = if (lowCpu) 3 else 0
                val orderedClients = if (clientCap > 0 && sortedClients.size > clientCap) {
                    sortedClients.take(clientCap)
                } else {
                    sortedClients
                }

                val needsWebSession = orderedClients.any { it.attachWebVisitorContext }
                val webSessionJob = if (needsWebSession) {
                    launch(Dispatchers.IO) { runCatching { ensureSession() } }
                } else {
                    null
                }

                val hasStickyLeader = !preferHls && !stickyKey.isNullOrBlank() &&
                    orderedClients.firstOrNull()?.let { "${it.clientName}:${it.clientVersion}" == stickyKey } == true
                val stickyFinishedEmpty = kotlinx.coroutines.CompletableDeferred<Unit>()
                val stickyHeadStartMs = if (lowCpu) 650L else 250L
                val hlsStaggerMs = if (lowCpu) 950L else 380L

                val winnerChannel = Channel<ResolvedAudioStream>(Channel.UNLIMITED)
                // Add +1 staggered iOS HLS rescue racer when preferHls == false
                val includeStaggeredHls = !preferHls
                val remaining = AtomicInteger(orderedClients.size + if (includeStaggeredHls) 1 else 0)

                for ((idx, spec) in orderedClients.withIndex()) {
                    val isStickyLeader = hasStickyLeader && idx == 0
                    launch(Dispatchers.IO) {
                        try {
                            if (hasStickyLeader && !isStickyLeader) {
                                // Give the sticky working InnerTube client a head-start
                                // (or wake up immediately if it returns null!) to avoid unnecessary sockets.
                                withTimeoutOrNull(stickyHeadStartMs) { stickyFinishedEmpty.await() }
                            }
                            if (spec.attachWebVisitorContext && webSessionJob != null) {
                                withTimeoutOrNull(450L) { webSessionJob.join() }
                            }
                            val resolved = resolveAudioViaSingleClient(
                                spec = spec,
                                videoId = videoId,
                                webVisitorData = cachedVisitorData,
                                mobileVisitorData = cachedMobileVisitorData,
                                keySuffix = cachedApiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" } ?: "",
                                audioQuality = audioQuality,
                                audioFormat = audioFormat,
                                preferHls = preferHls,
                                expectedDurationSeconds = expectedDurationSeconds,
                                streamValidator = streamValidator,
                                onUnvalidatedCandidate = onUnvalidatedCandidate
                            )
                            if (resolved != null) {
                                winnerChannel.trySend(resolved)
                            } else if (isStickyLeader) {
                                stickyFinishedEmpty.complete(Unit)
                            }
                        } finally {
                            if (isStickyLeader) stickyFinishedEmpty.complete(Unit)
                            if (remaining.decrementAndGet() == 0) {
                                winnerChannel.close()
                            }
                        }
                    }
                }

                if (includeStaggeredHls) {
                    val iosSpec = playerClients.firstOrNull { it.clientName == "IOS" }
                    launch(Dispatchers.IO) {
                        try {
                            // Give progressive M4A/Opus a head start before bringing in segmented iOS HLS
                            kotlinx.coroutines.delay(hlsStaggerMs)
                            if (iosSpec != null) {
                                val hlsResolved = resolveAudioViaSingleClient(
                                    spec = iosSpec,
                                    videoId = videoId,
                                    webVisitorData = cachedVisitorData,
                                    mobileVisitorData = cachedMobileVisitorData,
                                    keySuffix = "",
                                    audioQuality = audioQuality,
                                    audioFormat = audioFormat,
                                    preferHls = true,
                                    expectedDurationSeconds = expectedDurationSeconds,
                                    streamValidator = streamValidator,
                                    onUnvalidatedCandidate = onUnvalidatedCandidate
                                )
                                if (hlsResolved != null) {
                                    winnerChannel.trySend(hlsResolved)
                                }
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) {
                                winnerChannel.close()
                            }
                        }
                    }
                }

                val winner = winnerChannel.receiveCatching().getOrNull()
                coroutineContext.cancelChildren()
                winner
            }
        }
    }

    fun resolveAudioStream(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean = false,
        expectedDurationSeconds: Int = 0,
        streamValidator: ((ResolvedAudioStream) -> Boolean)? = null
    ): ResolvedAudioStream? {
        ensureMobileVisitorData()
        ensureSession()
        val webVd = cachedVisitorData
        val mobileVd = cachedMobileVisitorData
        val keySuffix = cachedApiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" } ?: ""

        // When preferHls is requested (or on recovery), prioritize iOS client first; otherwise sticky working client first!
        val stickyKey = preferredInnerTubeClientKey
        val orderedClients = when {
            preferHls -> playerClients.sortedBy { if (it.clientName == "IOS") 0 else 1 }
            !stickyKey.isNullOrBlank() -> playerClients.sortedBy {
                if ("${it.clientName}:${it.clientVersion}" == stickyKey) 0 else 1
            }
            else -> playerClients
        }

        for (spec in orderedClients) {
            val resolved = resolveAudioViaSingleClient(
                spec = spec,
                videoId = videoId,
                webVisitorData = webVd,
                mobileVisitorData = mobileVd,
                keySuffix = keySuffix,
                audioQuality = audioQuality,
                audioFormat = audioFormat,
                preferHls = preferHls,
                expectedDurationSeconds = expectedDurationSeconds,
                streamValidator = streamValidator
            )
            if (resolved != null) {
                return resolved
            }
        }
        return null
    }

    fun isStreamDurationTruncated(streamDurationMs: Long, expectedDurationSeconds: Int): Boolean {
        if (streamDurationMs <= 0L) return false
        val actualSec = streamDurationMs / 1000L
        if (expectedDurationSeconds >= 130) {
            if (actualSec in 1L..105L) return true
            if (actualSec < (expectedDurationSeconds * 0.72).toLong()) return true
        }
        return false
    }

    internal fun parsePlayerAudioCandidates(
        json: JSONObject,
        engineLabel: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean,
        streamHeaders: Map<String, String>,
        videoId: String = ""
    ): List<ResolvedAudioStream> {
        val streamingData = json.optJSONObject("streamingData") ?: return emptyList()
        val videoDurationMs = (json.optJSONObject("videoDetails")
            ?.optString("lengthSeconds")
            ?.toLongOrNull() ?: 0L) * 1000L

        val hlsManifest = streamingData.optString("hlsManifestUrl").takeIf { it.startsWith("http") }
        val hlsStream = hlsManifest?.let {
            ResolvedAudioStream(
                url = it,
                resolvedVia = "$engineLabel HLS",
                audioCodecLabel = "HLS",
                requestHeaders = streamHeaders,
                durationMs = videoDurationMs
            )
        }

        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        val candidates = mutableListOf<AudioFormatCandidate>()

        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                val mime = fmt.optString("mimeType").lowercase()
                if (!mime.startsWith("audio/")) continue
                val url = LibreTubeLocalExtractor.resolveFormatStreamUrl(videoId, fmt) ?: continue
                val bitrateBps = fmt.optInt("averageBitrate", fmt.optInt("bitrate", 0))
                val kbps = (bitrateBps / 1000).coerceAtLeast(1)
                val approxDur = fmt.optString("approxDurationMs").toLongOrNull() ?: videoDurationMs
                val clen = fmt.optString("contentLength").toLongOrNull() ?: 0L

                val codec = when {
                    mime.contains("opus") || mime.contains("webm") -> "Opus"
                    mime.contains("mp4") -> "M4A"
                    else -> "Audio"
                }
                candidates.add(AudioFormatCandidate(url, mime, kbps, codec, approxDur, clen))
            }
        }

        val preferredSet = when (audioFormat) {
            AudioFormatPreference.M4A -> candidates.filter { it.mime.contains("mp4") }
            AudioFormatPreference.OPUS -> candidates.filter { it.mime.contains("webm") || it.mime.contains("opus") }
            AudioFormatPreference.AUTO -> candidates.filter { it.mime.contains("mp4") }
        }
        val alternateSet = candidates.filter { it !in preferredSet }
        val rankedAdaptive = rankCandidatesByQuality(preferredSet, audioQuality) +
            rankCandidatesByQuality(alternateSet, audioQuality)

        val out = ArrayList<ResolvedAudioStream>(rankedAdaptive.size + 4)
        val seenUrls = HashSet<String>()

        fun addStream(stream: ResolvedAudioStream) {
            if (stream.url.startsWith("http") && seenUrls.add(stream.url)) {
                out.add(stream)
            }
        }

        if (preferHls && hlsStream != null) {
            addStream(hlsStream)
        }

        for (chosen in rankedAdaptive) {
            val effectiveDurMs = if (chosen.approxDurationMs > 0L && videoDurationMs > 0L) {
                minOf(chosen.approxDurationMs, videoDurationMs)
            } else {
                chosen.approxDurationMs.coerceAtLeast(videoDurationMs)
            }
            addStream(
                ResolvedAudioStream(
                    url = chosen.url,
                    resolvedVia = engineLabel,
                    audioCodecLabel = chosen.codecLabel,
                    bitrateKbps = chosen.bitrateKbps,
                    requestHeaders = streamHeaders,
                    durationMs = effectiveDurMs
                )
            )
        }

        if (!preferHls && hlsStream != null) {
            addStream(hlsStream)
        }

        // Progressive muxed formats (itag 18 360p / itag 22 720p) ordered lowest-height first for fast audio rescue
        val formats = streamingData.optJSONArray("formats")
        if (formats != null) {
            val muxed = mutableListOf<Triple<Int, String, Long>>()
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                val url = LibreTubeLocalExtractor.resolveFormatStreamUrl(videoId, fmt) ?: continue
                val height = fmt.optInt("height", 360)
                val approxDur = fmt.optString("approxDurationMs").toLongOrNull() ?: videoDurationMs
                muxed.add(Triple(height, url, approxDur))
            }
            for ((_, url, approxDur) in muxed.sortedBy { it.first }) {
                addStream(
                    ResolvedAudioStream(
                        url = url,
                        resolvedVia = engineLabel,
                        audioCodecLabel = "M4A",
                        bitrateKbps = 128,
                        requestHeaders = streamHeaders,
                        durationMs = approxDur
                    )
                )
            }
        }
        return out
    }

    private fun rankCandidatesByQuality(
        candidates: List<AudioFormatCandidate>,
        quality: AudioQualityPreference
    ): List<AudioFormatCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val effective = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(quality)
        return when (effective) {
            AudioQualityPreference.AUTO -> candidates.sortedBy { abs(it.bitrateKbps - 192) }
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> candidates.sortedByDescending { it.bitrateKbps }
            AudioQualityPreference.HIGH -> candidates.sortedBy { abs(it.bitrateKbps - 256) }
            AudioQualityPreference.MEDIUM -> candidates.sortedBy { abs(it.bitrateKbps - 160) }
            AudioQualityPreference.LOW -> candidates.sortedBy { abs(it.bitrateKbps - 96) }
            AudioQualityPreference.ULTRA_LOW -> candidates.sortedBy {
                if (it.bitrateKbps >= 32) it.bitrateKbps else (10_000 + it.bitrateKbps)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Recursive YouTube Music JSON Parsing Helpers
    // -------------------------------------------------------------------------
    private fun extractSearchFilterChipParams(root: JSONObject): Map<String, String> {
        val result = HashMap<String, String>()
        collectObjectsByKey(root, "chipCloudChipRenderer") { chip ->
            val label = extractRunsText(chip.optJSONObject("text")).trim().lowercase()
            val params = chip.optJSONObject("navigationEndpoint")
                ?.optJSONObject("searchEndpoint")
                ?.optString("params")
                ?.takeIf { it.isNotBlank() } ?: return@collectObjectsByKey
            when {
                label == "songs" -> result["songs"] = params
                label == "videos" -> result["videos"] = params
                label == "artists" -> result["artists"] = params
                label.contains("playlist") -> result["playlists"] = params
            }
        }
        return result
    }

    /**
     * Parses YouTube Music `musicShelfRenderer` sections in exact display order, separating
     * `"Songs"` shelves from `"Videos"` shelves and ignoring Albums/Artists/Podcasts/Episodes.
     */
    private fun extractNamedMusicShelves(root: JSONObject, genreLabel: String): Pair<List<Track>, List<Track>> {
        val songs = mutableListOf<Track>()
        val videos = mutableListOf<Track>()
        val otherTrackShelves = mutableListOf<Track>()

        collectObjectsByKey(root, "musicShelfRenderer") { shelf ->
            val shelfTitle = extractRunsText(shelf.optJSONObject("title")).trim().lowercase()
            val itemsObj = JSONObject().put("contents", shelf.optJSONArray("contents") ?: JSONArray())
            when {
                shelfTitle.contains("podcast") || shelfTitle.contains("episode") ||
                    shelfTitle.contains("artist") || shelfTitle.contains("album") ||
                    shelfTitle.contains("playlist") || shelfTitle.contains("profile") -> Unit
                shelfTitle == "songs" || shelfTitle.contains("song") -> {
                    songs.addAll(extractResponsiveTracks(itemsObj, genreLabel))
                }
                shelfTitle == "videos" || shelfTitle.contains("video") -> {
                    videos.addAll(extractResponsiveTracks(itemsObj, genreLabel))
                }
                else -> {
                    otherTrackShelves.addAll(extractResponsiveTracks(itemsObj, genreLabel))
                }
            }
        }

        val finalSongs = if (songs.isNotEmpty()) songs else otherTrackShelves
        return finalSongs.distinctBy { it.id } to videos.distinctBy { it.id }
    }

    private fun extractCardShelfTracks(root: JSONObject, genreLabel: String): List<Track> {
        val out = mutableListOf<Track>()
        collectObjectsByKey(root, "musicCardShelfRenderer") { card ->
            val subtitle = extractRunsText(card.optJSONObject("subtitle"))
            val parts = subtitle.split("•", "·").map { it.trim() }.filter { it.isNotBlank() }
            val firstTypeToken = parts.firstOrNull()?.lowercase().orEmpty()
            val isNonTrackCard = firstTypeToken == "artist" ||
                firstTypeToken == "album" ||
                firstTypeToken == "ep" ||
                firstTypeToken == "playlist" ||
                firstTypeToken == "community playlist" ||
                firstTypeToken == "podcast" ||
                firstTypeToken == "profile" ||
                subtitle.lowercase().contains("monthly audience") ||
                subtitle.lowercase().contains("subscribers")

            if (!isNonTrackCard) {
                val videoId = card.optJSONObject("title")
                    ?.optJSONArray("runs")
                    ?.let { runs ->
                        (0 until runs.length()).firstNotNullOfOrNull { idx ->
                            runs.optJSONObject(idx)
                                ?.optJSONObject("navigationEndpoint")
                                ?.optJSONObject("watchEndpoint")
                                ?.optString("videoId")
                                ?.takeIf { it.length == 11 }
                        }
                    }
                    ?: card.optJSONObject("onTap")
                        ?.optJSONObject("watchEndpoint")
                        ?.optString("videoId")
                        ?.takeIf { it.length == 11 }
                    ?: card.optJSONObject("thumbnailOverlay")
                        ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                        ?.optJSONObject("content")
                        ?.optJSONObject("musicPlayButtonRenderer")
                        ?.optJSONObject("playNavigationEndpoint")
                        ?.optJSONObject("watchEndpoint")
                        ?.optString("videoId")
                        ?.takeIf { it.length == 11 }
                    ?: card.optJSONArray("buttons")?.let { btns ->
                        (0 until btns.length()).firstNotNullOfOrNull { idx ->
                            val btn = btns.optJSONObject(idx)?.optJSONObject("buttonRenderer")
                            btn?.optJSONObject("command")
                                ?.optJSONObject("watchEndpoint")
                                ?.optString("videoId")
                                ?.takeIf { it.length == 11 }
                                ?: btn?.optJSONObject("navigationEndpoint")
                                    ?.optJSONObject("watchEndpoint")
                                    ?.optString("videoId")
                                    ?.takeIf { it.length == 11 }
                        }
                    }

                if (videoId != null) {
                    val title = extractRunsText(card.optJSONObject("title"))
                    if (title.isNotBlank()) {
                        var durationSec = 0
                        for (p in parts) {
                            if (durationSec <= 0) {
                                val d = parseDurationText(p)
                                if (d > 0) durationSec = d
                            }
                        }

                        val artistFromRuns = extractArtistNamesFromRuns(card.optJSONObject("subtitle"))
                        val artistPart = artistFromRuns.ifBlank {
                            parts.firstOrNull { part ->
                                val lower = part.lowercase()
                                lower != "song" && lower != "video" && lower != "single" &&
                                    lower != "explicit" && !part.contains(":") &&
                                    !lower.contains("plays") && !lower.contains("views")
                            } ?: "YouTube Music"
                        }

                        val art = extractBestThumbnail(card)
                        out.add(
                            Track(
                                id = videoId,
                                title = title,
                                artistId = extractBrowseIdFromRuns(card.optJSONObject("subtitle")),
                                artistName = artistPart,
                                artworkUrl = art,
                                streamUrl = "yt://$videoId",
                                durationSeconds = durationSec,
                                genre = genreLabel,
                                playCount = 0L,
                                isLocal = false,
                                source = TrackSource.YOUTUBE_MUSIC
                            )
                        )
                    }
                }
            }

            // When the Top Result card is an Artist or Album, YouTube Music embeds their top songs inside `contents`!
            card.optJSONArray("contents")?.let { cardContents ->
                val subObj = JSONObject().put("contents", cardContents)
                out.addAll(extractResponsiveTracks(subObj, genreLabel))
            }
        }
        return out.distinctBy { it.id }
    }

    private fun extractArtistNamesFromRuns(textObj: JSONObject?): String {
        val runs = textObj?.optJSONArray("runs") ?: return ""
        val artistNames = mutableListOf<String>()
        for (i in 0 until runs.length()) {
            val run = runs.optJSONObject(i) ?: continue
            val text = run.optString("text").trim()
            if (text.isBlank()) continue
            val browse = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            val browseId = browse?.optString("browseId").orEmpty()
            val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
                ?.optJSONObject("browseEndpointContextMusicConfig")
                ?.optString("pageType").orEmpty()
            if (browseId.startsWith("UC") || pageType == "MUSIC_PAGE_TYPE_ARTIST") {
                if (text !in artistNames) artistNames.add(text)
            }
        }
        return artistNames.joinToString(", ")
    }

    private fun extractResponsiveTracks(root: JSONObject, genreLabel: String): List<Track> {
        val out = mutableListOf<Track>()
        collectObjectsByKey(root, "musicResponsiveListItemRenderer") { item ->
            val videoId = extractVideoIdFromRenderer(item) ?: return@collectObjectsByKey
            val cols = item.optJSONArray("flexColumns") ?: return@collectObjectsByKey
            val title = extractFlexColumnText(cols, 0).ifBlank { return@collectObjectsByKey }
            val metaText = extractFlexColumnText(cols, 1)
            val fixedCols = item.optJSONArray("fixedColumns")
            val fixedDurText = if (fixedCols != null) extractFlexColumnText(fixedCols, 0) else ""

            val parts = metaText.split("•", "·").map { it.trim() }.filter { it.isNotBlank() }
            // Filter out non-music Podcast / Episode items from unfiltered YouTube Music search
            if (parts.any { it.equals("Episode", ignoreCase = true) || it.equals("Podcast", ignoreCase = true) }) {
                return@collectObjectsByKey
            }
            // Also inspect additional flexColumns (col 2, col 3) where YouTube Music puts play/view counts or duration
            val allMetaParts = buildList {
                addAll(parts)
                for (c in 2 until cols.length()) {
                    val extraText = extractFlexColumnText(cols, c)
                    if (extraText.isNotBlank()) {
                        addAll(extraText.split("•", "·").map { it.trim() }.filter { it.isNotBlank() })
                    }
                }
            }

            var durationSec = parseDurationText(fixedDurText)
            if (durationSec <= 0) {
                for (p in allMetaParts.reversed()) {
                    val parsed = parseDurationText(p)
                    if (parsed > 0) {
                        durationSec = parsed
                        break
                    }
                }
            }

            var playCount = 0L
            for (p in allMetaParts) {
                val parsedCount = parseCompactPlayCount(p)
                if (parsedCount > 0L) {
                    playCount = parsedCount
                    break
                }
            }

            // Prefer exact artist runs from YouTube Music metadata (handles multi-artist credits cleanly!)
            val col1TextObj = cols.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
            val artistFromRuns = extractArtistNamesFromRuns(col1TextObj)
            val artistPart = artistFromRuns.ifBlank {
                parts.firstOrNull { part ->
                    val lower = part.lowercase()
                    lower != "song" && lower != "video" && lower != "single" &&
                        lower != "album" && lower != "ep" && lower != "explicit" &&
                        !part.contains(":") && !lower.contains("plays") && !lower.contains("views")
                } ?: "YouTube Music"
            }

            val artistBrowseId = extractArtistBrowseIdFromFlexCols(cols)
            val art = extractBestThumbnail(item)

            out.add(
                Track(
                    id = videoId,
                    title = title,
                    artistId = artistBrowseId,
                    artistName = artistPart,
                    artworkUrl = art,
                    streamUrl = "yt://$videoId",
                    durationSeconds = durationSec,
                    genre = genreLabel,
                    playCount = playCount,
                    isLocal = false,
                    source = TrackSource.YOUTUBE_MUSIC
                )
            )
        }
        return out
    }

    private val compactCountRegex = Regex("""(\d+(?:\.\d+)?)\s*([kmbKMB])?\s*(?:plays?|views?)""")

    private fun parseCompactPlayCount(raw: String): Long {
        val m = compactCountRegex.find(raw.lowercase()) ?: return 0L
        val num = m.groupValues.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        val suffix = m.groupValues.getOrNull(2).orEmpty().lowercase()
        val mult = when (suffix) {
            "b" -> 1_000_000_000.0
            "m" -> 1_000_000.0
            "k" -> 1_000.0
            else -> 1.0
        }
        return (num * mult).toLong().coerceAtLeast(0L)
    }

    private fun extractTwoRowPlaylists(root: JSONObject): List<RemotePlaylist> {
        val out = mutableListOf<RemotePlaylist>()
        collectObjectsByKey(root, "musicTwoRowItemRenderer") { item ->
            val browseId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.startsWith("VL") || it.startsWith("PL") || it.startsWith("RD") || it.startsWith("MPREb_") }
                ?: return@collectObjectsByKey
            val title = extractRunsText(item.optJSONObject("title")).ifBlank { return@collectObjectsByKey }
            val subtitle = extractRunsText(item.optJSONObject("subtitle"))
            val creator = subtitle.split("•").firstOrNull()?.trim().orEmpty().ifBlank { "YouTube Music" }
            val art = extractBestThumbnail(item)
            out.add(
                RemotePlaylist(
                    id = browseId,
                    name = title,
                    creatorName = creator,
                    artworkUrl = art,
                    isAlbum = browseId.startsWith("MPREb_"),
                    source = TrackSource.YOUTUBE_MUSIC
                )
            )
        }
        return out
    }

    private fun extractVideoIdFromRenderer(item: JSONObject): String? {
        item.optJSONObject("playlistItemData")?.optString("videoId")
            ?.takeIf { it.length == 11 }?.let { return it }

        item.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.takeIf { it.length == 11 }?.let { return it }

        val cols = item.optJSONArray("flexColumns")
        if (cols != null && cols.length() > 0) {
            val runs = cols.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
            if (runs != null) {
                for (i in 0 until runs.length()) {
                    val vid = runs.optJSONObject(i)
                        ?.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("watchEndpoint")
                        ?.optString("videoId")
                    if (!vid.isNullOrBlank() && vid.length == 11) return vid
                }
            }
        }
        return null
    }

    private fun extractArtistBrowseIdFromFlexCols(cols: JSONArray): String {
        for (c in 1 until cols.length()) {
            val textObj = cols.optJSONObject(c)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
            val id = extractBrowseIdFromRuns(textObj)
            if (id.startsWith("UC")) return id
        }
        return ""
    }

    private fun extractBrowseIdFromRuns(textObj: JSONObject?): String {
        val runs = textObj?.optJSONArray("runs") ?: return ""
        for (i in 0 until runs.length()) {
            val bid = runs.optJSONObject(i)
                ?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
            if (!bid.isNullOrBlank() && bid.startsWith("UC")) return bid
        }
        return ""
    }

    private fun extractFlexColumnText(cols: JSONArray, index: Int): String {
        if (index !in 0 until cols.length()) return ""
        val col = cols.optJSONObject(index) ?: return ""
        val renderer = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?: col.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
            ?: return ""
        return extractRunsText(renderer.optJSONObject("text"))
    }

    private fun extractRunsText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple.trim()
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun extractBestThumbnail(obj: JSONObject?): String? {
        if (obj == null) return null
        val thumbArr = obj.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?: obj.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
            ?: obj.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: return null

        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until thumbArr.length()) {
            val t = thumbArr.optJSONObject(i) ?: continue
            val url = t.optString("url").takeIf { it.startsWith("http") } ?: continue
            val w = t.optInt("width", 0)
            if (w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl?.let { upgradeArtworkResolution(it) }
    }

    private fun upgradeArtworkResolution(url: String): String {
        return com.example.util.ArtworkUrlHelper.upgrade(url) ?: url
    }

    private fun parseDurationText(raw: String): Int {
        val clean = raw.trim()
        if (!clean.contains(":")) return 0
        val parts = clean.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun parseSubscriberCount(text: String): Long {
        val match = Regex("""([\d.]+)\s*([KMB])""", RegexOption.IGNORE_CASE).find(text) ?: return 0L
        val num = match.groupValues[1].toDoubleOrNull() ?: return 0L
        val mult = when (match.groupValues[2].uppercase()) {
            "B" -> 1_000_000_000.0
            "M" -> 1_000_000.0
            "K" -> 1_000.0
            else -> 1.0
        }
        return (num * mult).toLong()
    }

    private fun isFullLengthOrUnknown(track: Track): Boolean {
        return track.durationSeconds == 0 || track.durationSeconds >= MIN_FULL_SONG_SECONDS
    }

    private fun collectObjectsByKey(node: Any?, targetKey: String, onMatch: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    if (key == targetKey && value is JSONObject) {
                        onMatch(value)
                    } else {
                        collectObjectsByKey(value, targetKey, onMatch)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectObjectsByKey(node.opt(i), targetKey, onMatch)
                }
            }
        }
    }
}
