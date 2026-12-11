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

    // -------------------------------------------------------------------------
    // Dynamic Session Bootstrap (visitorData + clientVersion + public web key)
    // -------------------------------------------------------------------------
    private fun ensureMobileVisitorData(): String? {
        val now = System.currentTimeMillis()
        val existing = cachedMobileVisitorData
        if (!existing.isNullOrBlank() && now - mobileSessionBootstrappedAtMs < SESSION_TTL_MS) {
            return existing
        }
        runCatching {
            val clientObj = JSONObject().apply {
                put("clientName", "ANDROID_VR")
                put("clientVersion", "1.65.10")
                put("hl", "en")
                put("gl", activeRegionCode())
                put("osName", "Android")
                put("osVersion", "12L")
                put("androidSdkVersion", 32)
            }
            val payload = JSONObject().put("context", JSONObject().put("client", clientObj))
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .post(payload.toString().toRequestBody(YTM_JSON_MEDIA))
                .header(
                    "User-Agent",
                    "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                )
                .header("X-YouTube-Client-Name", "28")
                .header("X-YouTube-Client-Version", "1.65.10")
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val vd = json.optJSONObject("responseContext")?.optString("visitorData")
                    if (!vd.isNullOrBlank()) {
                        cachedMobileVisitorData = vd
                        mobileSessionBootstrappedAtMs = now
                    }
                }
            }
        }.onFailure {
            Log.d(YTM_TAG, "Mobile visitor_id fetch failed: ${it.message}")
        }
        return cachedMobileVisitorData ?: cachedVisitorData
    }

    private fun ensureSession() {
        val now = System.currentTimeMillis()
        if (!cachedVisitorData.isNullOrBlank() && now - sessionBootstrappedAtMs < SESSION_TTL_MS) {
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
                        sessionBootstrappedAtMs = now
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
                            sessionBootstrappedAtMs = now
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

    private fun postMusicEndpoint(endpoint: String, extraBody: JSONObject): JSONObject? {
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
        return runCatching {
            NetworkModule.rawHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(YTM_TAG, "YouTube Music $endpoint HTTP ${resp.code}")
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
    // Full-Length Audio Stream Resolution (6-Client Isolated InnerTube Rotation)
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
        val attachMobileVisitorId: Boolean = false
    )

    private val playerClients = listOf(
        // 1. ANDROID_VR 1.65.10 (Quest 3) — unthrottled non-ciphered M4A & Opus (clean mobile headers)
        PlayerClientSpec(
            label = "YT Music VR",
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
        // 2. IOS 20.10.4 — direct M4A + segmented full-length HLS manifest (resists progressive 403s)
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
        // 3. ANDROID_VR 1.43.32 — classic Quest build serving unthrottled M4A itag 140
        PlayerClientSpec(
            label = "YT Music VR Classic",
            clientName = "ANDROID_VR",
            clientVersion = "1.43.32",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 4. ANDROID_TESTSUITE 1.9 — classic non-ciphered Android test suite client for M4A
        PlayerClientSpec(
            label = "YT TestSuite M4A",
            clientName = "ANDROID_TESTSUITE",
            clientVersion = "1.9",
            headerClientId = "30",
            userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 13) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "osName" to "Android",
                "osVersion" to "13",
                "androidSdkVersion" to 33
            )
        ),
        // 5. ANDROID_VR 1.60.19 — alternate Quest build when 1.65.10 is rate-limited
        PlayerClientSpec(
            label = "YT Music VR Alt",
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
        // 6. TVHTML5_SIMPLY_EMBEDDED_PLAYER 2.0 — resilient embedded Smart TV client (bypasses mobile bot checks)
        PlayerClientSpec(
            label = "YT Music TV Embed",
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            headerClientId = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            isEmbedded = true,
            attachWebVisitorContext = true
        ),
        // 7. ANDROID_CREATOR 24.30.100 — YouTube Studio Android client (non-ciphered mobile audio)
        PlayerClientSpec(
            label = "YT Studio Mobile",
            clientName = "ANDROID_CREATOR",
            clientVersion = "24.30.100",
            headerClientId = "14",
            userAgent = "com.google.android.apps.youtube.creator/24.30.100 (Linux; U; Android 14) gzip",
            attachMobileVisitorId = true,
            extraClientFields = mapOf(
                "osName" to "Android",
                "osVersion" to "14",
                "androidSdkVersion" to 34
            )
        ),
        // 8. WEB_EMBEDDED_PLAYER — embedded web player fallback with live visitorData
        PlayerClientSpec(
            label = "YT Web Embed",
            clientName = "WEB_EMBEDDED_PLAYER",
            clientVersion = "1.20260101.00.00",
            headerClientId = "56",
            userAgent = WEB_REMIX_UA,
            isEmbedded = true,
            attachWebVisitorContext = true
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
        expectedDurationSeconds: Int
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
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", generateCpn())
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", contextObj)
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

            NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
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
                    return@use null
                }
                val streamHeaders = buildMap {
                    put("User-Agent", spec.userAgent)
                    if (spec.isEmbedded) {
                        put("Origin", spec.endpointHost)
                        put("Referer", "${spec.endpointHost}/")
                    }
                    if (!activeVisitorData.isNullOrBlank()) {
                        put("X-Goog-Visitor-Id", activeVisitorData)
                    }
                }
                parsePlayerStreamingData(
                    json = json,
                    engineLabel = spec.label,
                    audioQuality = audioQuality,
                    audioFormat = audioFormat,
                    preferHls = preferHls,
                    streamHeaders = streamHeaders,
                    expectedDurationSeconds = expectedDurationSeconds
                )
            }
        }.getOrNull()
    }

    /**
     * Races all InnerTube clients IN PARALLEL (and automatically brings in iOS HLS after a 950ms
     * head-start for direct M4A/Opus when [preferHls] is false) and returns IMMEDIATELY as soon as
     * the first validated full-length stream arrives.
     */
    suspend fun resolveAudioStreamParallel(
        videoId: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean = false,
        expectedDurationSeconds: Int = 0,
        timeoutMs: Long = 7_500L,
        streamValidator: ((ResolvedAudioStream) -> Boolean)? = null
    ): ResolvedAudioStream? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val mobileVdJob = launch(Dispatchers.IO) { runCatching { ensureMobileVisitorData() } }
                val webSessionJob = launch(Dispatchers.IO) { runCatching { ensureSession() } }
                withTimeoutOrNull(1_100L) {
                    mobileVdJob.join()
                }

                val orderedClients = if (preferHls) {
                    playerClients.sortedBy { if (it.clientName == "IOS") 0 else 1 }
                } else {
                    playerClients
                }

                val winnerChannel = Channel<ResolvedAudioStream>(Channel.UNLIMITED)
                // Add +1 staggered iOS HLS rescue racer when preferHls == false
                val includeStaggeredHls = !preferHls
                val remaining = AtomicInteger(orderedClients.size + if (includeStaggeredHls) 1 else 0)

                for (spec in orderedClients) {
                    launch(Dispatchers.IO) {
                        try {
                            if (spec.attachWebVisitorContext) {
                                withTimeoutOrNull(900L) { webSessionJob.join() }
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
                                expectedDurationSeconds = expectedDurationSeconds
                            )
                            if (resolved != null) {
                                val truncated = isStreamDurationTruncated(resolved.durationMs, expectedDurationSeconds)
                                val passes = streamValidator == null || streamValidator(resolved)
                                if (!truncated && passes) {
                                    winnerChannel.trySend(resolved)
                                }
                            }
                        } finally {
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
                            // Give progressive M4A/Opus a 950ms head start before falling back to iOS HLS
                            kotlinx.coroutines.delay(950L)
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
                                    expectedDurationSeconds = expectedDurationSeconds
                                )
                                if (hlsResolved != null) {
                                    val truncated = isStreamDurationTruncated(hlsResolved.durationMs, expectedDurationSeconds)
                                    val passes = streamValidator == null || streamValidator(hlsResolved)
                                    if (!truncated && passes) {
                                        winnerChannel.trySend(hlsResolved)
                                    }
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

        // When preferHls is requested (or on recovery), prioritize iOS client first because its segmented
        // HLS manifest completely avoids progressive ~1:31 stream cutoffs!
        val orderedClients = if (preferHls) {
            playerClients.sortedBy { if (it.clientName == "IOS") 0 else 1 }
        } else {
            playerClients
        }

        var fallbackTruncated: ResolvedAudioStream? = null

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
                expectedDurationSeconds = expectedDurationSeconds
            )

            if (resolved != null) {
                val isSuspiciouslyTruncated = isStreamDurationTruncated(
                    streamDurationMs = resolved.durationMs,
                    expectedDurationSeconds = expectedDurationSeconds
                )
                val passesProbe = streamValidator == null || streamValidator(resolved)
                if (!isSuspiciouslyTruncated && passesProbe) {
                    return resolved
                } else if (passesProbe) {
                    Log.w(YTM_TAG, "Skipping truncated stream (${resolved.durationMs / 1000}s vs expected ${expectedDurationSeconds}s) from ${spec.label}")
                    if (fallbackTruncated == null) fallbackTruncated = resolved
                } else {
                    Log.d(YTM_TAG, "Stream from ${spec.label} failed reachability probe; cycling to next InnerTube client")
                }
            }
        }
        return fallbackTruncated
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

    private fun parsePlayerStreamingData(
        json: JSONObject,
        engineLabel: String,
        audioQuality: AudioQualityPreference,
        audioFormat: AudioFormatPreference,
        preferHls: Boolean,
        streamHeaders: Map<String, String>,
        expectedDurationSeconds: Int = 0
    ): ResolvedAudioStream? {
        val streamingData = json.optJSONObject("streamingData") ?: return null
        val videoDurationMs = (json.optJSONObject("videoDetails")
            ?.optString("lengthSeconds")
            ?.toLongOrNull() ?: 0L) * 1000L

        val hlsManifest = streamingData.optString("hlsManifestUrl").takeIf { it.startsWith("http") }
        if (preferHls && hlsManifest != null) {
            return ResolvedAudioStream(
                url = hlsManifest,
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
                val url = fmt.optString("url").takeIf { it.startsWith("http") } ?: continue
                val mime = fmt.optString("mimeType").lowercase()
                if (!mime.startsWith("audio/")) continue
                val bitrateBps = fmt.optInt("averageBitrate", fmt.optInt("bitrate", 0))
                val kbps = (bitrateBps / 1000).coerceAtLeast(1)
                val approxDur = fmt.optString("approxDurationMs").toLongOrNull() ?: videoDurationMs
                val clen = fmt.optString("contentLength").toLongOrNull() ?: 0L

                // Guard against truncated ~1:31 progressive payloads where contentLength is far shorter than full audio
                if (clen > 0L && bitrateBps > 16_000 && videoDurationMs >= 130_000L) {
                    val estSecondsFromBytes = (clen * 8L) / bitrateBps.toLong()
                    if (estSecondsFromBytes in 1L..105L && estSecondsFromBytes < (videoDurationMs / 1000L) * 65 / 100) {
                        continue
                    }
                }

                val codec = when {
                    mime.contains("opus") || mime.contains("webm") -> "Opus"
                    mime.contains("mp4") -> "M4A"
                    else -> "Audio"
                }
                candidates.add(AudioFormatCandidate(url, mime, kbps, codec, approxDur, clen))
            }
        }

        val formatFiltered = when (audioFormat) {
            AudioFormatPreference.M4A -> candidates.filter { it.mime.contains("mp4") }
            AudioFormatPreference.OPUS -> candidates.filter { it.mime.contains("webm") || it.mime.contains("opus") }
            AudioFormatPreference.AUTO -> candidates.filter { it.mime.contains("mp4") }
        }.ifEmpty { candidates }

        val chosen = pickCandidateByQuality(formatFiltered, audioQuality)
        if (chosen != null) {
            val effectiveDurMs = if (chosen.approxDurationMs > 0L && videoDurationMs > 0L) {
                minOf(chosen.approxDurationMs, videoDurationMs)
            } else {
                chosen.approxDurationMs.coerceAtLeast(videoDurationMs)
            }
            if (!isStreamDurationTruncated(effectiveDurMs, expectedDurationSeconds) || hlsManifest == null) {
                return ResolvedAudioStream(
                    url = chosen.url,
                    resolvedVia = engineLabel,
                    audioCodecLabel = chosen.codecLabel,
                    bitrateKbps = chosen.bitrateKbps,
                    requestHeaders = streamHeaders,
                    durationMs = effectiveDurMs
                )
            }
        }

        if (hlsManifest != null) {
            return ResolvedAudioStream(
                url = hlsManifest,
                resolvedVia = "$engineLabel HLS",
                audioCodecLabel = "HLS",
                requestHeaders = streamHeaders,
                durationMs = videoDurationMs
            )
        }

        val formats = streamingData.optJSONArray("formats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                val url = fmt.optString("url").takeIf { it.startsWith("http") } ?: continue
                val approxDur = fmt.optString("approxDurationMs").toLongOrNull() ?: videoDurationMs
                return ResolvedAudioStream(
                    url = url,
                    resolvedVia = engineLabel,
                    audioCodecLabel = "M4A",
                    bitrateKbps = 128,
                    requestHeaders = streamHeaders,
                    durationMs = approxDur
                )
            }
        }
        return null
    }

    private fun pickCandidateByQuality(
        candidates: List<AudioFormatCandidate>,
        quality: AudioQualityPreference
    ): AudioFormatCandidate? {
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
