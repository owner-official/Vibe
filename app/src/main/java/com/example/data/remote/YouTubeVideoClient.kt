package com.example.data.remote

import android.util.Log
import com.example.model.ResolvedVideoStream
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import com.example.model.YouTubeVideoItem
import com.example.player.LibreTubeDashHelper
import com.example.util.NetworkQualityMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

private const val YTV_TAG = "YouTubeVideoClient"
private val YTV_JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/**
 * General-purpose YouTube Video Search & Dual Video+Audio Stream Resolver.
 *
 * - Search: Performs authentic general YouTube search (NO song/music filter params!) so typing
 *   ANY topic (vlogs, tech, gaming, tutorials, movies, trailers, podcasts, songs, etc.) returns
 *   real YouTube video results via:
 *     1. Official YouTube WEB InnerTube API (`www.youtube.com/youtubei/v1/search`) with live
 *        bootstrapped `visitorData` & `INNERTUBE_API_KEY`.
 *     2. Direct YouTube Web HTML (`www.youtube.com/results?search_query=...`) `ytInitialData` parser.
 *     3. NewPipeExtractor general YouTube search (`emptyList()` content filter).
 *     4. Piped general search (`all` / `videos`).
 * - Streaming: Resolves BOTH multi-quality Video+Audio streams AND a dedicated high-clarity
 *   Audio-Only stream using 5 proven InnerTube player clients (`ANDROID_VR 1.65.10`, `IOS 20.10.4`,
 *   `ANDROID_VR 1.60.19`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`, `ANDROID_TESTSUITE`) with live
 *   `visitorData` + `X-Goog-Visitor-Id`, followed by NewPipeExtractor and Piped fallbacks.
 */
object YouTubeVideoClient {

    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    private const val DEFAULT_WEB_CLIENT_VERSION = "2.20260101.00.00"
    private const val SESSION_TTL_MS = 30 * 60 * 1000L

    private val FALLBACK_PIPED_HOSTS = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.yt"
    )

    @Volatile
    private var cachedVisitorData: String? = null

    @Volatile
    private var cachedApiKey: String? = null

    @Volatile
    private var cachedWebVersion: String = DEFAULT_WEB_CLIENT_VERSION

    @Volatile
    private var sessionFetchedAtMs: Long = 0L

    private val visitorDataRegex = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
    private val apiKeyRegex = Regex(""""INNERTUBE_API_KEY"\s*:\s*"([^"]+)"""")
    private val clientVersionRegex = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")

    private val defaultInvidiousHosts = listOf(
        "https://inv.nadeko.net",
        "https://invidious.nerdvpn.de",
        "https://yewtu.be"
    )

    private data class VideoPlayerClientSpec(
        val label: String,
        val clientName: String,
        val clientVersion: String,
        val headerClientId: String,
        val userAgent: String,
        val endpointHost: String = "https://www.youtube.com",
        val isEmbedded: Boolean = false,
        val attachWebVisitorContext: Boolean = false,
        val attachMobileVisitorId: Boolean = false,
        val usesSignatureTimestamp: Boolean = false,
        val extraFields: Map<String, Any> = emptyMap()
    )

    private val playerClients = listOf(
        // 1. IOS 20.10.4 — provides segmented adaptive HLS master playlists (immune to 60s single-file cutoff!)
        VideoPlayerClientSpec(
            label = "YouTube iOS",
            clientName = "IOS",
            clientVersion = "20.10.4",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            attachMobileVisitorId = true,
            extraFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone16,2",
                "osName" to "iPhone",
                "osVersion" to "18.3.2.22D82"
            )
        ),
        // 2. ANDROID_VR 1.71.26 — Quest 3 Android 12L SDK 32 client (unthrottled adaptive video + M4A audio)
        VideoPlayerClientSpec(
            label = "YouTube VR",
            clientName = "ANDROID_VR",
            clientVersion = "1.71.26",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 3. TVHTML5_SIMPLY 1.0 — yt-dlp's top unauthenticated fallback for copyrighted music & videos (cipher + sts!)
        VideoPlayerClientSpec(
            label = "YouTube TV Simply",
            clientName = "TVHTML5_SIMPLY",
            clientVersion = "1.0",
            headerClientId = "75",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 4. TVHTML5_SIMPLY_EMBEDDED_PLAYER 2.0 — resilient Smart TV embedded client (cipher + sts, NO web cookies!)
        VideoPlayerClientSpec(
            label = "YouTube TV Embed",
            clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientVersion = "2.0",
            headerClientId = "85",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            isEmbedded = true,
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 5. TVHTML5 7.20250923.16.00 — resilient Living Room / Smart TV client (cipher + sts, NO web cookies!)
        VideoPlayerClientSpec(
            label = "YouTube TV",
            clientName = "TVHTML5",
            clientVersion = "7.20250923.16.00",
            headerClientId = "7",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            attachWebVisitorContext = false,
            usesSignatureTimestamp = true
        ),
        // 6. ANDROID_VR 1.65.10 — Quest 3 Android 12L build
        VideoPlayerClientSpec(
            label = "YouTube VR Alt",
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            headerClientId = "28",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            attachMobileVisitorId = true,
            extraFields = mapOf(
                "deviceMake" to "Oculus",
                "deviceModel" to "Quest 3",
                "osName" to "Android",
                "osVersion" to "12L",
                "androidSdkVersion" to 32
            )
        ),
        // 7. VISIONOS 0.1 — lightweight Apple Vision Pro HLS + adaptive client
        VideoPlayerClientSpec(
            label = "YouTube VisionOS",
            clientName = "VISIONOS",
            clientVersion = "0.1",
            headerClientId = "101",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15",
            extraFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "RealityDevice14,1",
                "osName" to "visionOS",
                "osVersion" to "1.3.21O771"
            )
        ),
        // 8. WEB_SAFARI — macOS Safari returning HLS master + decipherable adaptive formats
        VideoPlayerClientSpec(
            label = "YouTube Safari",
            clientName = "WEB_SAFARI",
            clientVersion = "1.20260101.01.00",
            headerClientId = "67",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15",
            attachWebVisitorContext = true,
            usesSignatureTimestamp = true
        ),
        // 9. IOS 19.45.4 — secondary iOS client
        VideoPlayerClientSpec(
            label = "YouTube iOS Alt",
            clientName = "IOS",
            clientVersion = "19.45.4",
            headerClientId = "5",
            userAgent = "com.google.ios.youtube/19.45.4 (iPhone15,3; U; CPU iOS 18_1_1 like Mac OS X;)",
            attachMobileVisitorId = true,
            extraFields = mapOf(
                "deviceMake" to "Apple",
                "deviceModel" to "iPhone15,3",
                "osName" to "iPhone",
                "osVersion" to "18.1.1.22B91"
            )
        ),
        // 10. MWEB — mobile web fallback with live visitor context + cipher deciphering
        VideoPlayerClientSpec(
            label = "YouTube MWeb",
            clientName = "MWEB",
            clientVersion = "2.20260101.01.00",
            headerClientId = "2",
            userAgent = BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT,
            attachWebVisitorContext = true,
            usesSignatureTimestamp = true
        )
    )

    private val webSessionLock = Any()

    private data class CachedVideoSearchEntry(
        val items: List<YouTubeVideoItem>,
        val cachedAtMs: Long
    )

    private val videoSearchCache = java.util.concurrent.ConcurrentHashMap<String, CachedVideoSearchEntry>()
    private const val VIDEO_SEARCH_CACHE_TTL_MS = 3 * 60 * 1000L
    private const val MAX_VIDEO_SEARCH_CACHE_ENTRIES = 28

    // -------------------------------------------------------------------------
    // Dynamic YouTube Web Session Bootstrap (Single-Flight visitorData + key)
    // -------------------------------------------------------------------------
    private fun invalidateYouTubeWebSession() {
        synchronized(webSessionLock) {
            cachedVisitorData = null
            cachedApiKey = null
            sessionFetchedAtMs = 0L
        }
    }

    private fun ensureYouTubeWebSession(forceRefresh: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && !cachedVisitorData.isNullOrBlank() && !cachedApiKey.isNullOrBlank() && now - sessionFetchedAtMs < SESSION_TTL_MS) {
            return
        }
        synchronized(webSessionLock) {
            val recheckNow = System.currentTimeMillis()
            if (!forceRefresh && !cachedVisitorData.isNullOrBlank() && !cachedApiKey.isNullOrBlank() && recheckNow - sessionFetchedAtMs < SESSION_TTL_MS) {
                return
            }
            runCatching {
                val req = Request.Builder()
                    .url("https://www.youtube.com/?hl=en&gl=${YouTubeMusicInnerTubeClient.activeRegionCode()}")
                    .get()
                    .header("User-Agent", WEB_UA)
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Cookie", "SOCS=CAI; CONSENT=YES+cb")
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        visitorDataRegex.find(html)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() }?.let { cachedVisitorData = it }
                        apiKeyRegex.find(html)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.isNotBlank() }?.let { cachedApiKey = it }
                        clientVersionRegex.find(html)?.groupValues?.getOrNull(1)
                            ?.takeIf { it.startsWith("2.") }?.let { cachedWebVersion = it }
                        sessionFetchedAtMs = System.currentTimeMillis()
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // General YouTube Search Autocomplete (No Music Bias!)
    // -------------------------------------------------------------------------
    suspend fun fetchGeneralYouTubeSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext emptyList()
        runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val req = Request.Builder()
                .url("https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=en&q=$encoded")
                .get()
                .header("User-Agent", WEB_UA)
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                val root = JSONArray(body)
                val arr = root.optJSONArray(1) ?: return@use emptyList()
                val out = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val text = arr.optString(i).trim()
                    if (text.isNotBlank()) out.add(text)
                }
                out.take(8)
            }
        }.getOrDefault(emptyList())
    }

    // -------------------------------------------------------------------------
    // General YouTube Video Search (Exact YouTube Results — Zero Song Filter!)
    // -------------------------------------------------------------------------
    suspend fun searchVideosOnly(
        query: String,
        pipedApi: PipedApiService,
        pipedBaseUrl: String
    ): List<YouTubeVideoItem> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext emptyList()

        val cacheKey = "${YouTubeMusicInnerTubeClient.activeRegionCode()}|${clean.lowercase()}"
        val now = System.currentTimeMillis()
        videoSearchCache[cacheKey]?.let { entry ->
            if (now - entry.cachedAtMs < VIDEO_SEARCH_CACHE_TTL_MS && entry.items.isNotEmpty()) {
                return@withContext entry.items
            }
        }

        fun cacheAndReturn(items: List<YouTubeVideoItem>): List<YouTubeVideoItem> {
            if (items.isNotEmpty()) {
                if (videoSearchCache.size >= MAX_VIDEO_SEARCH_CACHE_ENTRIES) {
                    val oldestKey = videoSearchCache.entries.minByOrNull { it.value.cachedAtMs }?.key
                    if (oldestKey != null) videoSearchCache.remove(oldestKey)
                }
                videoSearchCache[cacheKey] = CachedVideoSearchEntry(items, System.currentTimeMillis())
            }
            return items
        }

        // 1. Primary: Official YouTube WEB InnerTube Search (NO music/song filter!)
        val webApiResults = runCatching { searchViaYouTubeWebInnerTube(clean) }.getOrDefault(emptyList())
        if (webApiResults.isNotEmpty()) {
            return@withContext cacheAndReturn(webApiResults)
        }

        // 2. Fallback: Direct YouTube Web Results HTML (`ytInitialData`) — mirrors YouTube browser results 1:1
        val webHtmlResults = runCatching { searchViaYouTubeResultsHtml(clean) }.getOrDefault(emptyList())
        if (webHtmlResults.isNotEmpty()) {
            return@withContext cacheAndReturn(webHtmlResults)
        }

        // 3. Fallback: LibreTube NewPipeExtractor general YouTube video search
        val newPipeResults = runCatching { LibreTubeLocalExtractor.searchVideosOnly(clean) }
            .getOrDefault(emptyList())
            .ifEmpty { runCatching { searchViaNewPipeGeneral(clean) }.getOrDefault(emptyList()) }
        if (newPipeResults.isNotEmpty()) {
            return@withContext cacheAndReturn(newPipeResults)
        }

        // 4. Fallback: Piped general search (try user's host + public healthy fallbacks)
        val candidateHosts = linkedSetOf(pipedBaseUrl.trimEnd('/')).apply {
            addAll(FALLBACK_PIPED_HOSTS)
        }
        for (host in candidateHosts) {
            if (!host.startsWith("https://")) continue
            val pipedResults = runCatching {
                val resp = pipedApi.search("$host/search", clean, "all")
                val parsed = parsePipedSearchItems(resp.items.orEmpty())
                if (parsed.isNotEmpty()) parsed
                else parsePipedSearchItems(pipedApi.search("$host/search", clean, "videos").items.orEmpty())
            }.getOrDefault(emptyList())
            if (pipedResults.isNotEmpty()) {
                return@withContext cacheAndReturn(pipedResults)
            }
        }

        emptyList()
    }

    private fun parsePipedSearchItems(items: List<PipedStreamItemDto>): List<YouTubeVideoItem> {
        return items.mapNotNull { item ->
            val rawUrl = item.url.orEmpty()
            val vid = Regex("""[?&]v=([a-zA-Z0-9_-]{11})""").find(rawUrl)?.groupValues?.getOrNull(1)
                ?: rawUrl.substringAfterLast("/").substringBefore("?").takeIf { it.length == 11 }
                ?: return@mapNotNull null
            val title = item.title?.trim().orEmpty().ifBlank { item.name?.trim().orEmpty() }
            if (title.isBlank()) return@mapNotNull null
            YouTubeVideoItem(
                videoId = vid,
                title = title,
                channelName = item.uploaderName?.trim().orEmpty().ifBlank { "YouTube" },
                channelId = item.uploaderUrl?.substringAfterLast("/")?.substringBefore("?").orEmpty(),
                thumbnailUrl = item.thumbnail?.takeIf { it.startsWith("http") }
                    ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                durationSeconds = (item.duration ?: 0L).toInt().coerceAtLeast(0),
                viewCountText = item.views?.takeIf { it > 0L }?.let { formatViews(it) }.orEmpty(),
                publishedText = item.uploadedDate.orEmpty()
            )
        }.distinctBy { it.videoId }.take(25)
    }

    private fun searchViaYouTubeWebInnerTube(query: String, allowSessionRetry: Boolean = true): List<YouTubeVideoItem> {
        ensureYouTubeWebSession()
        val region = YouTubeMusicInnerTubeClient.activeRegionCode()
        val vd = cachedVisitorData
        val keySuffix = cachedApiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" } ?: ""

        val clientObj = JSONObject().apply {
            put("clientName", "WEB")
            put("clientVersion", cachedWebVersion)
            put("hl", "en")
            put("gl", region)
            if (!vd.isNullOrBlank()) put("visitorData", vd)
        }
        // Notice: NO song/music filter params! Pure organic YouTube search for ANY query.
        val payload = JSONObject().apply {
            put("query", query)
            put("context", JSONObject().put("client", clientObj))
        }

        val reqBuilder = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false$keySuffix")
            .post(payload.toString().toRequestBody(YTV_JSON_MEDIA))
            .header("User-Agent", WEB_UA)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", cachedWebVersion)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "SOCS=CAI; CONSENT=YES+cb")
        if (!vd.isNullOrBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", vd)
        }

        var shouldRetrySession = false
        val parsed = NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(YTV_TAG, "WEB search HTTP ${resp.code}")
                if (allowSessionRetry && (resp.code == 400 || resp.code == 403)) {
                    shouldRetrySession = true
                }
                return@use emptyList()
            }
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return@use emptyList()
            parseYouTubeSearchJson(body)
        }

        if (parsed.isEmpty() && shouldRetrySession && allowSessionRetry) {
            invalidateYouTubeWebSession()
            ensureYouTubeWebSession(forceRefresh = true)
            return searchViaYouTubeWebInnerTube(query, allowSessionRetry = false)
        }
        return parsed
    }

    private fun searchViaYouTubeResultsHtml(query: String): List<YouTubeVideoItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://www.youtube.com/results?search_query=$encoded&hl=en&gl=${YouTubeMusicInnerTubeClient.activeRegionCode()}")
            .get()
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "SOCS=CAI; CONSENT=YES+cb")
            .build()

        NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val html = resp.body?.string().orEmpty()
            if (html.isBlank()) return emptyList()
            val jsonStr = extractYtInitialDataJson(html) ?: return emptyList()
            return parseYouTubeSearchJson(jsonStr)
        }
    }

    internal fun extractYtInitialDataJson(html: String): String? {
        val markers = listOf("var ytInitialData = ", "window[\"ytInitialData\"] = ", "ytInitialData = ")
        var startIdx = -1
        for (marker in markers) {
            val pos = html.indexOf(marker)
            if (pos >= 0) {
                startIdx = html.indexOf('{', pos + marker.length)
                if (startIdx >= 0) break
            }
        }
        if (startIdx < 0) return null

        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIdx until html.length) {
            val c = html[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return html.substring(startIdx, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    internal fun parseYouTubeSearchJson(jsonString: String): List<YouTubeVideoItem> {
        val root = runCatching { JSONObject(jsonString) }.getOrNull() ?: return emptyList()
        val results = mutableListOf<YouTubeVideoItem>()
        val seen = hashSetOf<String>()
        collectVideoRenderers(root, results, seen)
        return results.take(28)
    }

    private fun collectVideoRenderers(
        node: Any?,
        out: MutableList<YouTubeVideoItem>,
        seen: MutableSet<String>
    ) {
        if (out.size >= 30 || node == null) return
        when (node) {
            is JSONObject -> {
                val vr = node.optJSONObject("videoRenderer")
                    ?: node.optJSONObject("compactVideoRenderer")
                    ?: node.optJSONObject("videoWithContextRenderer")
                if (vr != null) {
                    parseVideoRenderer(vr)?.let { item ->
                        if (seen.add(item.videoId)) out.add(item)
                    }
                    return
                }
                val lockup = node.optJSONObject("lockupViewModel")
                if (lockup != null) {
                    parseLockupViewModel(lockup)?.let { item ->
                        if (seen.add(item.videoId)) out.add(item)
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    collectVideoRenderers(node.opt(key), out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectVideoRenderers(node.opt(i), out, seen)
                }
            }
        }
    }

    private fun parseVideoRenderer(vr: JSONObject): YouTubeVideoItem? {
        val videoId = vr.optString("videoId").trim()
        if (videoId.length != 11) return null

        val title = extractRunsText(vr.optJSONObject("title"))
            .ifBlank { extractRunsText(vr.optJSONObject("headline")) }
        if (title.isBlank()) return null

        val channelObj = vr.optJSONObject("ownerText")
            ?: vr.optJSONObject("longBylineText")
            ?: vr.optJSONObject("shortBylineText")
        val channelName = extractRunsText(channelObj).ifBlank { "YouTube" }
        val channelId = channelObj?.optJSONArray("runs")?.optJSONObject(0)
            ?.optJSONObject("navigationEndpoint")
            ?.optJSONObject("browseEndpoint")
            ?.optString("browseId")
            .orEmpty()

        val lengthText = vr.optJSONObject("lengthText")?.optString("simpleText")
            ?: extractRunsText(vr.optJSONObject("lengthText"))
        val durationSec = parseDurationText(lengthText)

        val thumbs = vr.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val bestThumb = bestThumbnailUrl(thumbs) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        val viewCountText = vr.optJSONObject("shortViewCountText")?.optString("simpleText")
            ?: vr.optJSONObject("viewCountText")?.optString("simpleText")
            ?: extractRunsText(vr.optJSONObject("shortViewCountText"))

        val publishedText = vr.optJSONObject("publishedTimeText")?.optString("simpleText")
            ?: extractRunsText(vr.optJSONObject("publishedTimeText"))

        return YouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = bestThumb,
            durationSeconds = durationSec,
            viewCountText = viewCountText,
            publishedText = publishedText
        )
    }

    private fun parseLockupViewModel(lockup: JSONObject): YouTubeVideoItem? {
        val contentType = lockup.optString("contentType")
        if (contentType.isNotBlank() && !contentType.contains("VIDEO", ignoreCase = true)) {
            return null
        }
        val videoId = lockup.optString("contentId").trim()
        if (videoId.length != 11) return null

        val metadata = lockup.optJSONObject("metadata")
            ?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = metadata.optJSONObject("title")?.optString("content")?.trim().orEmpty()
        if (title.isBlank()) return null

        val rows = metadata.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        val metaParts = mutableListOf<String>()
        if (rows != null) {
            for (r in 0 until rows.length()) {
                val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                for (p in 0 until parts.length()) {
                    val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content")?.trim().orEmpty()
                    if (txt.isNotBlank()) metaParts.add(txt)
                }
            }
        }

        val thumbSources = lockup.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val bestThumb = bestThumbnailUrl(thumbSources) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        var durationSec = 0
        val overlays = lockup.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONArray("overlays")
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val badges = overlays.optJSONObject(i)
                    ?.optJSONObject("thumbnailOverlayBadgeViewModel")
                    ?.optJSONArray("thumbnailBadges") ?: continue
                for (b in 0 until badges.length()) {
                    val badgeTxt = badges.optJSONObject(b)
                        ?.optJSONObject("thumbnailBadgeViewModel")
                        ?.optString("text").orEmpty()
                    val parsed = parseDurationText(badgeTxt)
                    if (parsed > 0) durationSec = parsed
                }
            }
        }

        return YouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = metaParts.getOrNull(0).orEmpty().ifBlank { "YouTube" },
            thumbnailUrl = bestThumb,
            durationSeconds = durationSec,
            viewCountText = metaParts.getOrNull(1).orEmpty(),
            publishedText = metaParts.getOrNull(2).orEmpty()
        )
    }

    private fun searchViaNewPipeGeneral(query: String): List<YouTubeVideoItem> {
        LibreTubeLocalExtractor.ensureInitialized()
        val yt = ServiceList.YouTube
        // Empty contentFilter = exact general YouTube search (all videos, no song restriction)
        val extractor = yt.getSearchExtractor(query, emptyList(), "")
        extractor.fetchPage()
        return extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { item ->
                val vid = Regex("""[?&]v=([a-zA-Z0-9_-]{11})""").find(item.url.orEmpty())?.groupValues?.getOrNull(1)
                    ?: item.url?.substringAfterLast("/")?.substringBefore("?")?.takeIf { it.length == 11 }
                    ?: return@mapNotNull null
                val title = item.name?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                YouTubeVideoItem(
                    videoId = vid,
                    title = title,
                    channelName = item.uploaderName?.trim().orEmpty().ifBlank { "YouTube" },
                    thumbnailUrl = item.thumbnails.maxByOrNull { it.width }?.url
                        ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                    durationSeconds = item.duration.toInt().coerceAtLeast(0),
                    viewCountText = item.viewCount.takeIf { it > 0L }?.let { formatViews(it) }.orEmpty(),
                    publishedText = item.textualUploadDate.orEmpty()
                )
            }
            .distinctBy { it.videoId }
            .take(25)
    }

    // -------------------------------------------------------------------------
    // Dual Video + Audio Stream Resolution (6-Client Isolated InnerTube + Live Probe + NewPipe + Invidious + Piped)
    // -------------------------------------------------------------------------
    private fun generateCpn(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val rnd = java.util.concurrent.ThreadLocalRandom.current()
        return buildString(16) {
            repeat(16) { append(chars[rnd.nextInt(chars.length)]) }
        }
    }

    private const val FAILED_CLIENT_TTL_MS = 5 * 60 * 1000L

    private val failedClientsByVideo =
        java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, Long>>()

    @Volatile
    private var preferredVideoClientTag: String? = null

    fun getPreferredVideoClientTag(): String? = preferredVideoClientTag

    fun markClientSucceeded(resolvedVia: String?, streamUrl: String? = null) {
        val tag = inferClientTag(resolvedVia, streamUrl)
        if (tag.isNotBlank()) {
            preferredVideoClientTag = tag
            Log.i(YTV_TAG, "Promoted sticky video client '$tag'")
        }
    }

    internal fun resetPreferredVideoClient() {
        preferredVideoClientTag = null
    }

    fun inferClientTag(resolvedVia: String?, streamUrl: String? = null): String {
        val urlTag = LibreTubeLocalExtractor.extractClientTagFromUrl(streamUrl.orEmpty())
        if (urlTag.isNotBlank()) return urlTag
        val via = resolvedVia.orEmpty().uppercase()
        return when {
            via.contains("YOUTUBE VR") -> "ANDROID_VR"
            via.contains("YOUTUBE IOS") -> "IOS"
            via.contains("VISIONOS") -> "VISIONOS"
            via.contains("TV SIMPLY") -> "TVHTML5_SIMPLY"
            via.contains("YOUTUBE TV EMBED") -> "TVHTML5_SIMPLY_EMBEDDED_PLAYER"
            via.contains("YOUTUBE TV") -> "TVHTML5"
            via.contains("SAFARI") -> "WEB_SAFARI"
            via.contains("TESTSUITE") -> "ANDROID_TESTSUITE"
            via.contains("CREATOR") -> "ANDROID_CREATOR"
            via.contains("MWEB") -> "MWEB"
            via.contains("LIBRETUBE") || via.contains("NEWPIPE") -> "NEWPIPE"
            via.contains("INVIDIOUS") -> "INVIDIOUS"
            via.contains("PIPED") -> "PIPED"
            else -> ""
        }
    }

    fun markClientFailed(videoId: String, resolvedVia: String? = null, streamUrl: String? = null) {
        val cleanId = videoId.removePrefix("yt://").removePrefix("yt_").trim()
        if (cleanId.length != 11) return
        val tag = inferClientTag(resolvedVia, streamUrl)
        if (tag.isBlank()) return
        if (preferredVideoClientTag == tag) {
            preferredVideoClientTag = null
        }
        val map = failedClientsByVideo.getOrPut(cleanId) {
            java.util.concurrent.ConcurrentHashMap()
        }
        map[tag] = System.currentTimeMillis()
        Log.i(YTV_TAG, "Marked client '$tag' cooling down for $cleanId")
    }

    fun clearFailedClients(videoId: String) {
        val cleanId = videoId.removePrefix("yt://").removePrefix("yt_").trim()
        if (cleanId.isNotBlank()) failedClientsByVideo.remove(cleanId)
    }

    private fun getActiveFailedClients(videoId: String): Set<String> {
        val map = failedClientsByVideo[videoId] ?: return emptySet()
        val now = System.currentTimeMillis()
        map.entries.removeIf { now - it.value > FAILED_CLIENT_TTL_MS }
        if (map.isEmpty()) {
            failedClientsByVideo.remove(videoId)
            return emptySet()
        }
        return map.keys.toSet()
    }

    suspend fun resolveVideoStream(
        videoId: String,
        pipedApi: PipedApiService,
        pipedBaseUrl: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? = withContext(Dispatchers.IO) {
        val cleanVideoId = videoId.removePrefix("yt://").removePrefix("yt_").trim()
        if (cleanVideoId.length != 11) return@withContext null

        val failedClients = getActiveFailedClients(cleanVideoId)
        val stickyTag = preferredVideoClientTag?.takeUnless { it in failedClients }

        // Warm web & mobile visitor sessions concurrently (non-blocking if already warm)
        val sessionDeferred = async {
            runCatching { ensureYouTubeWebSession() }
        }
        val mobileVisitorDeferred = async {
            runCatching { YouTubeMusicInnerTubeClient.getOrFetchMobileVisitorData() }.getOrNull()
        }

        // 1. PURE NATIVE PARALLEL RACE across LibreTube Full-Local (NewPipe DASH MPD)
        //    and healthy InnerTube clients (sticky preferred client runs first!).
        val filteredClients = playerClients.filter { spec ->
            spec.clientName !in failedClients
        }.ifEmpty {
            failedClientsByVideo.remove(cleanVideoId)
            playerClients
        }
        val activePlayerClients = if (!stickyTag.isNullOrBlank()) {
            filteredClients.sortedBy { if (it.clientName == stickyTag) 0 else 1 }
        } else {
            filteredClients
        }
        val runNewPipe = "NEWPIPE" !in failedClients || failedClients.size >= playerClients.size
        val unprobedFallbacks = java.util.concurrent.CopyOnWriteArrayList<ResolvedVideoStream>()

        val parallelNativeWinner: ResolvedVideoStream? = withTimeoutOrNull(13_500L) {
            coroutineScope {
                val winnerChannel = Channel<ResolvedVideoStream>(Channel.UNLIMITED)
                // +1 staggered Invidious/Piped rescue inside Stage 1 so long/restricted videos resolve fast
                val totalRacers = activePlayerClients.size + (if (runNewPipe) 1 else 0) + 1
                val remaining = AtomicInteger(totalRacers)

                // Racer A: LibreTube Full-Local Extractor (NewPipeExtractor + synthesized MPEG-DASH MPD!)
                if (runNewPipe) {
                    launch(Dispatchers.IO) {
                        try {
                            val libreTube = LibreTubeLocalExtractor.extractLibreTubeVideoStream(cleanVideoId, videoQuality)
                            if (libreTube != null) {
                                unprobedFallbacks.add(libreTube)
                                selectVerifiedPlayableStream(libreTube, videoQuality)?.let {
                                    winnerChannel.trySend(it)
                                }
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }
                }

                // Staggered Invidious / Piped rescue (immediate if a native client already failed, else 3.2s delay)
                launch(Dispatchers.IO) {
                    try {
                        if (failedClients.isEmpty()) {
                            kotlinx.coroutines.delay(3_200L)
                        }
                        if ("INVIDIOUS" !in failedClients) {
                            runCatching { resolveViaInvidiousVideo(cleanVideoId, videoQuality) }.getOrNull()?.let {
                                unprobedFallbacks.add(it)
                                selectVerifiedPlayableStream(it, videoQuality)?.let { ok ->
                                    winnerChannel.trySend(ok)
                                    return@launch
                                }
                            }
                        }
                        if ("PIPED" !in failedClients) {
                            val candidateHosts = BotBypassAudioResolver
                                .getCachedOrDefaultPipedHosts(pipedBaseUrl, pipedApi)
                                .take(3)
                            for (host in candidateHosts) {
                                val raw = runCatching {
                                    val resp = pipedApi.getStreams("$host/streams/$cleanVideoId")
                                    buildPipedResolvedStream(cleanVideoId, resp, videoQuality)
                                }.getOrNull()
                                if (raw != null) {
                                    unprobedFallbacks.add(raw)
                                    val hit = selectVerifiedPlayableStream(raw, videoQuality)
                                    if (hit != null) {
                                        winnerChannel.trySend(hit)
                                        break
                                    }
                                }
                            }
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) winnerChannel.close()
                    }
                }

                // Racers B..K: InnerTube video clients in parallel
                for (spec in activePlayerClients) {
                    launch(Dispatchers.IO) {
                        try {
                            val vd = when {
                                spec.attachWebVisitorContext -> {
                                    withTimeoutOrNull(1_400L) { sessionDeferred.await() }
                                    cachedVisitorData
                                }
                                spec.attachMobileVisitorId -> {
                                    withTimeoutOrNull(1_400L) { mobileVisitorDeferred.await() }
                                }
                                else -> null
                            }
                            val keySuffix = if (spec.attachWebVisitorContext) {
                                cachedApiKey?.takeIf { it.isNotBlank() }?.let { "&key=$it" } ?: ""
                            } else {
                                ""
                            }
                            val candidate = resolveViaInnerTubeClient(
                                videoId = cleanVideoId,
                                spec = spec,
                                visitorData = vd,
                                keySuffix = keySuffix,
                                videoQuality = videoQuality
                            )
                            if (candidate != null) {
                                unprobedFallbacks.add(candidate)
                                selectVerifiedPlayableStream(candidate, videoQuality)?.let {
                                    winnerChannel.trySend(it)
                                }
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) winnerChannel.close()
                        }
                    }
                }

                val first = winnerChannel.receiveCatching().getOrNull()
                val winner = if (first != null) {
                    val candidates = mutableListOf(first)
                    val firstOpt = first.options.getOrNull(first.defaultOptionIndex)
                    val firstTag = inferClientTag(first.resolvedVia, firstOpt?.videoUrl)
                    val isStickyWinner = !stickyTag.isNullOrBlank() && firstTag == stickyTag
                    val isFastFragileFirst = !isStickyWinner &&
                        (firstTag == "ANDROID_VR" || (firstTag == "IOS" && firstOpt?.isHls != true))
                    val collectWindowMs = when {
                        isStickyWinner -> 220L
                        isFastFragileFirst -> 1_100L
                        else -> 450L
                    }
                    val collectDeadline = System.currentTimeMillis() + collectWindowMs
                    while (true) {
                        val rem = collectDeadline - System.currentTimeMillis()
                        if (rem <= 0L) break
                        val extra = withTimeoutOrNull(rem) { winnerChannel.receiveCatching().getOrNull() } ?: break
                        candidates.add(extra)
                        val extraOpt = extra.options.getOrNull(extra.defaultOptionIndex)
                        val extraTag = inferClientTag(extra.resolvedVia, extraOpt?.videoUrl)
                        if (extraTag == stickyTag ||
                            extraTag == "NEWPIPE" ||
                            extraTag == "TVHTML5" ||
                            (extraTag == "IOS" && extraOpt?.isHls == true)
                        ) {
                            val shortCap = System.currentTimeMillis() + 140L
                            if (shortCap < collectDeadline) {
                                val peer = withTimeoutOrNull(140L) { winnerChannel.receiveCatching().getOrNull() }
                                if (peer != null) candidates.add(peer)
                            }
                            break
                        }
                    }
                    candidates.maxByOrNull { scoreCandidateStream(it, videoQuality) } ?: first
                } else {
                    null
                }
                coroutineContext.cancelChildren()
                winner
            }
        }

        if (parallelNativeWinner != null) {
            BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(parallelNativeWinner)
            Log.i(
                YTV_TAG,
                "Verified native video stream for $videoId via ${parallelNativeWinner.resolvedVia} (${parallelNativeWinner.options.getOrNull(parallelNativeWinner.defaultOptionIndex)?.label}, pref=${videoQuality.badge})"
            )
            return@withContext parallelNativeWinner
        }

        // 2. PURE NATIVE PROXY RACE against healthy Invidious / Piped hosts (6.0s cap; zero YouTube iframe/ads!)
        val proxyWinner: ResolvedVideoStream? = withTimeoutOrNull(6_000L) {
            coroutineScope {
                val winnerChannel = Channel<ResolvedVideoStream>(Channel.UNLIMITED)
                val remaining = AtomicInteger(2)

                launch(Dispatchers.IO) {
                    try {
                        runCatching { resolveViaInvidiousVideo(cleanVideoId, videoQuality) }.getOrNull()?.let {
                            unprobedFallbacks.add(it)
                            selectVerifiedPlayableStream(it, videoQuality)?.let { ok -> winnerChannel.trySend(ok) }
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) winnerChannel.close()
                    }
                }
                launch(Dispatchers.IO) {
                    try {
                        val candidateHosts = BotBypassAudioResolver
                            .getCachedOrDefaultPipedHosts(pipedBaseUrl, pipedApi)
                            .take(4)
                        for (host in candidateHosts) {
                            val raw = runCatching {
                                val resp = pipedApi.getStreams("$host/streams/$cleanVideoId")
                                buildPipedResolvedStream(cleanVideoId, resp, videoQuality)
                            }.getOrNull()
                            if (raw != null) {
                                unprobedFallbacks.add(raw)
                                val hit = selectVerifiedPlayableStream(raw, videoQuality)
                                if (hit != null) {
                                    winnerChannel.trySend(hit)
                                    break
                                }
                            }
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) winnerChannel.close()
                    }
                }

                val first = winnerChannel.receiveCatching().getOrNull()
                val winner = if (first != null) {
                    val candidates = mutableListOf(first)
                    val collectDeadline = System.currentTimeMillis() + 350L
                    while (true) {
                        val rem = collectDeadline - System.currentTimeMillis()
                        if (rem <= 0L) break
                        val extra = withTimeoutOrNull(rem) { winnerChannel.receiveCatching().getOrNull() } ?: break
                        candidates.add(extra)
                    }
                    candidates.maxByOrNull { scoreCandidateStream(it, videoQuality) } ?: first
                } else {
                    null
                }
                coroutineContext.cancelChildren()
                winner
            }
        }

        if (proxyWinner != null) {
            BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(proxyWinner)
            Log.i(YTV_TAG, "Verified proxy video stream for $videoId via ${proxyWinner.resolvedVia}")
            return@withContext proxyWinner
        }

        // 3. Soft fallback: if strict network probes timed out on a slow/firewalled carrier network
        //    but native extractors DID return playable stream URLs, hand the highest-scored candidate
        //    to ExoPlayer directly (ExoPlayer's own recovery loop handles option fallback seamlessly).
        val bestUnprobed = unprobedFallbacks.maxByOrNull { scoreCandidateStream(it, videoQuality) }
        if (bestUnprobed != null) {
            BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(bestUnprobed)
            Log.w(YTV_TAG, "Using best extracted video stream after probe timeout for $videoId via ${bestUnprobed.resolvedVia}")
            return@withContext bestUnprobed
        }

        Log.w(YTV_TAG, "All pure native extractors returned null for $videoId (never activating iframe/ads)")
        null
    }

    internal fun scoreCandidateStream(
        stream: ResolvedVideoStream,
        preference: VideoQualityPreference
    ): Int {
        val activeOpt = stream.options.getOrNull(stream.defaultOptionIndex) ?: return 0
        var score = 0
        if (activeOpt.isDash) score += 10_000
        else if (activeOpt.isHls) score += 9_500
        else if (activeOpt.audioUrl == null) score += 5_500
        else score += 4_500
        if (stream.options.any { it.isDash }) score += 1_500
        if (stream.options.any { it.isHls }) score += 1_200

        // Resilient client affinity + sticky preferred video client boost
        val tag = inferClientTag(stream.resolvedVia, activeOpt.videoUrl)
        if (!preferredVideoClientTag.isNullOrBlank() && tag == preferredVideoClientTag) {
            score += 3_200
        }
        score += when (tag) {
            "NEWPIPE" -> 2_600
            "TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> 2_300
            "IOS" -> if (activeOpt.isHls) 2_400 else 600
            "WEB_SAFARI" -> 1_800
            "INVIDIOUS", "PIPED" -> 1_800
            "ANDROID_TESTSUITE", "ANDROID_CREATOR" -> 1_100
            "ANDROID_VR" -> 900
            else -> 500
        }

        val autoTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
        score += when {
            preference == VideoQualityPreference.AUTO && activeOpt.height >= autoTargetHeight -> 1_500
            preference == VideoQualityPreference.AUTO -> activeOpt.height
            activeOpt.height == preference.maxHeight -> 2_500
            activeOpt.height <= preference.maxHeight -> activeOpt.height
            else -> 500
        }
        return score
    }

    /**
     * Resolves a verified Audio-Only stream directly from any playable YouTube video so users can listen
     * to any video as a pure audio song without streaming video frames.
     */
    suspend fun resolveAudioOnlyFromVideo(
        videoId: String,
        pipedApi: PipedApiService,
        pipedBaseUrl: String
    ): com.example.model.ResolvedAudioStream? {
        BotBypassAudioResolver.getCachedVerifiedVideoAudio(videoId)?.let { return it }
        val resolved = resolveVideoStream(
            videoId = videoId,
            pipedApi = pipedApi,
            pipedBaseUrl = pipedBaseUrl,
            videoQuality = VideoQualityPreference.P360
        ) ?: return null
        if (resolved.isEmbeddedFallback) return null
        val audioUrl = resolved.audioOnlyUrl?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val alignedHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
            url = audioUrl,
            preferredHeaders = resolved.requestHeaders
        ).ifEmpty {
            LibreTubeLocalExtractor.inferClientHeadersForUrl(audioUrl)
        }
        val audioStream = com.example.model.ResolvedAudioStream(
            url = audioUrl,
            resolvedVia = resolved.resolvedVia.ifBlank { "Video Audio" },
            audioCodecLabel = resolved.audioCodecLabel.ifBlank { "M4A" },
            requestHeaders = alignedHeaders,
            durationMs = resolved.durationMs
        )
        BotBypassAudioResolver.cacheVerifiedVideoAudio(videoId, audioStream)
        return audioStream
    }

    private fun buildPipedResolvedStream(
        videoId: String,
        resp: PipedStreamsResponseDto,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? {
        val options = mutableListOf<VideoQualityOption>()
        val durationSec = (resp.duration ?: 0L).coerceAtLeast(0L)
        val bestAudioObj = resp.audioStreams.orEmpty()
            .filter { !it.url.isNullOrBlank() }
            .maxByOrNull { (it.bitrate ?: 0) + if (it.mimeType.orEmpty().contains("mp4")) 50_000 else 0 }
        val bestAudio = bestAudioObj?.url

        // Synthesize LibreTube DASH SegmentBase MPD if Piped instance provided byte ranges!
        val dashAudios = resp.audioStreams.orEmpty().mapNotNull { au ->
            val u = au.url?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            LibreTubeDashHelper.DashAudioRepresentation(
                itag = 140,
                url = u,
                mimeType = au.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4",
                codecs = au.codec.orEmpty(),
                bitrate = (au.bitrate ?: 128_000).coerceAtLeast(48_000),
                initStart = au.initStart ?: -1L,
                initEnd = au.initEnd ?: -1L,
                indexStart = au.indexStart ?: -1L,
                indexEnd = au.indexEnd ?: -1L
            )
        }
        val dashVideos = resp.videoStreams.orEmpty().mapNotNull { vs ->
            val u = vs.url?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val h = vs.height?.takeIf { it > 0 } ?: parseHeightFromQuality(vs.quality)
            if (!vs.videoOnly || h !in 144..1080) return@mapNotNull null
            LibreTubeDashHelper.DashVideoRepresentation(
                itag = 0,
                url = u,
                mimeType = vs.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4",
                codecs = vs.codec.orEmpty(),
                bitrate = (vs.bitrate ?: 600_000).coerceAtLeast(150_000),
                width = vs.width?.takeIf { it > 0 } ?: ((h * 16) / 9),
                height = h,
                fps = (vs.fps ?: 30).coerceAtLeast(24),
                initStart = vs.initStart ?: -1L,
                initEnd = vs.initEnd ?: -1L,
                indexStart = vs.indexStart ?: -1L,
                indexEnd = vs.indexEnd ?: -1L
            )
        }
        val mpdXml = if (durationSec > 0L) {
            LibreTubeDashHelper.createManifestXml(durationSec, dashVideos, dashAudios)
        } else null
        if (!mpdXml.isNullOrBlank() && bestAudio != null) {
            val primaryDash = dashVideos.firstOrNull { it.hasValidSegmentRanges() && it.height <= 720 }
                ?: dashVideos.firstOrNull { it.hasValidSegmentRanges() }
            if (primaryDash != null) {
                val maxH = dashVideos.filter { it.hasValidSegmentRanges() }.maxOfOrNull { it.height } ?: 720
                options.add(
                    VideoQualityOption(
                        label = "Auto (DASH)",
                        height = maxH,
                        videoUrl = primaryDash.url,
                        audioUrl = bestAudio,
                        isHls = false,
                        isDash = true,
                        dashManifestXml = mpdXml
                    )
                )
            }
        }

        val hls = resp.hls?.takeIf { it.startsWith("http") }
        if (hls != null) {
            options.add(VideoQualityOption(label = "Auto (HD)", height = 720, videoUrl = hls, isHls = true))
        }

        // Add quality-capped DASH options for Piped streams that have valid SegmentBase byte ranges
        if (bestAudio != null && dashVideos.isNotEmpty() && durationSec > 0L) {
            dashVideos.filter { it.hasValidSegmentRanges() }
                .sortedByDescending { it.height }
                .distinctBy { normalizeQualityBucket(it.height) }
                .forEach { dv ->
                    val bucket = normalizeQualityBucket(dv.height)
                    val capped = LibreTubeDashHelper.createQualityCappedManifestXml(durationSec, dashVideos, dashAudios, bucket)
                    if (!capped.isNullOrBlank()) {
                        options.add(
                            VideoQualityOption(
                                label = if (bucket >= 720) "${bucket}p HD" else "${bucket}p",
                                height = bucket,
                                videoUrl = dv.url,
                                audioUrl = bestAudio,
                                isHls = false,
                                isDash = true,
                                dashManifestXml = capped
                            )
                        )
                    }
                }
        }

        // Always include natively seekable muxed MP4 formats (videoOnly == false)
        resp.videoStreams.orEmpty()
            .filter { !it.url.isNullOrBlank() && !it.videoOnly }
            .sortedByDescending { parseHeightFromQuality(it.quality) }
            .distinctBy { parseHeightFromQuality(it.quality) }
            .forEach { vs ->
                val h = parseHeightFromQuality(vs.quality)
                if (h in 144..1080) {
                    val label = if (options.any { !it.isHls && it.height == h }) "${h}p MP4" else if (h >= 720) "${h}p HD" else "${h}p"
                    options.add(
                        VideoQualityOption(
                            label = label,
                            height = h,
                            videoUrl = vs.url.orEmpty(),
                            audioUrl = null,
                            isHls = false
                        )
                    )
                }
            }

        if (options.isEmpty()) return null
        val audioCodec = when {
            bestAudioObj?.mimeType.orEmpty().contains("mp4", true) -> "M4A"
            bestAudioObj?.mimeType.orEmpty().contains("opus", true) -> "Opus"
            else -> "Audio"
        }
        val defaultIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = options,
            preference = videoQuality,
            autoFallbackTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
        )
        return ResolvedVideoStream(
            videoId = videoId,
            options = options,
            defaultOptionIndex = defaultIdx,
            audioOnlyUrl = bestAudio ?: hls ?: options.first().videoUrl,
            audioCodecLabel = audioCodec,
            resolvedVia = if (mpdXml != null) "Piped DASH" else "Piped",
            durationMs = durationSec * 1000L
        )
    }

    /**
     * Probes candidate quality options (starting with the user's Settings-matched option, then DASH/HLS,
     * then muxed/adaptive) with URL memoization so ExoPlayer NEVER plays a 403 URL, and repairs
     * `audioOnlyUrl` if the primary adaptive audio URL failed while HLS or muxed MP4 succeeded.
     */
    private fun selectVerifiedPlayableStream(
        candidate: ResolvedVideoStream,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? {
        if (candidate.options.isEmpty()) return null
        val probeCache = HashMap<String, Boolean>()
        fun checkUrl(url: String, isHls: Boolean): Boolean {
            return probeCache.getOrPut("$isHls|$url") {
                isVideoUrlReachable(url, isHls, candidate.requestHeaders)
            }
        }

        val preferredIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = candidate.options,
            preference = videoQuality,
            autoFallbackTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
        )
        val checkOrder = buildList {
            if (preferredIdx in candidate.options.indices) add(preferredIdx)
            if (candidate.defaultOptionIndex in candidate.options.indices && candidate.defaultOptionIndex !in this) {
                add(candidate.defaultOptionIndex)
            }
            candidate.options.indices.forEach { idx ->
                if (idx !in this && candidate.options[idx].isDash) add(idx)
            }
            candidate.options.indices.forEach { idx ->
                if (idx !in this && candidate.options[idx].isHls) add(idx)
            }
            candidate.options.indices.forEach { idx ->
                if (idx !in this && candidate.options[idx].audioUrl == null) add(idx)
            }
            candidate.options.indices.forEach { idx ->
                if (idx !in this) add(idx)
            }
        }

        for (idx in checkOrder) {
            val opt = candidate.options[idx]
            val videoOk = checkUrl(opt.videoUrl, opt.isHls)
            val audioOk = opt.audioUrl.isNullOrBlank() || checkUrl(opt.audioUrl, false)
            if (videoOk && audioOk) {
                val origAudio = candidate.audioOnlyUrl
                val origAudioOk = !origAudio.isNullOrBlank() && checkUrl(
                    origAudio,
                    com.example.player.YouTubeChunkedDataSource.isPassthroughUrl(origAudio)
                )
                val repairedAudioUrl = when {
                    origAudioOk -> origAudio
                    !opt.audioUrl.isNullOrBlank() && audioOk -> opt.audioUrl
                    else -> {
                        candidate.options.firstOrNull { it.isHls && checkUrl(it.videoUrl, true) }?.videoUrl
                            ?: opt.videoUrl
                    }
                }
                val repairedCodec = if (origAudioOk || (!opt.audioUrl.isNullOrBlank() && repairedAudioUrl == opt.audioUrl)) {
                    candidate.audioCodecLabel
                } else if (com.example.player.YouTubeChunkedDataSource.isPassthroughUrl(repairedAudioUrl)) {
                    "HLS Audio"
                } else {
                    "MP4 Audio"
                }
                return candidate.copy(
                    defaultOptionIndex = idx,
                    audioOnlyUrl = repairedAudioUrl,
                    audioCodecLabel = repairedCodec
                )
            }
        }
        return null
    }

    internal fun buildMidStreamProbeRange(clen: Long): Pair<Long, Long>? {
        if (clen <= 512_000L) return null
        val midStart = (clen / 2L).coerceAtLeast(16_384L)
        if (midStart >= clen - 1L) return null
        val midEnd = (midStart + 32_767L).coerceAtMost(clen - 1L)
        return midStart to midEnd
    }

    internal fun extractHlsSegmentUrls(variantText: String, variantUrl: String): List<String> {
        val out = mutableListOf<String>()
        val baseUrl = runCatching { java.net.URI(variantUrl) }.getOrNull()
        variantText.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isBlank() || line.startsWith("#")) return@forEach
            val resolved = when {
                line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true) -> line
                baseUrl != null -> runCatching { baseUrl.resolve(line).toString() }.getOrNull().orEmpty()
                else -> ""
            }
            if (resolved.startsWith("http")) out.add(resolved)
        }
        return out
    }

    private fun isVideoUrlReachable(
        url: String,
        isHls: Boolean,
        headers: Map<String, String>
    ): Boolean {
        if (!url.startsWith("http")) return false
        val treatAsHls = isHls || com.example.player.YouTubeChunkedDataSource.isPassthroughUrl(url)
        val isGoogleVideo = !treatAsHls && url.contains("googlevideo.com", ignoreCase = true) &&
            url.contains("videoplayback", ignoreCase = true)

        val effectiveHeaders = LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(
            url = url,
            preferredHeaders = headers
        ).ifEmpty {
            LibreTubeLocalExtractor.inferClientHeadersForUrl(url)
        }
        fun applyProbeHeaders(rb: Request.Builder, targetUrl: String = url) {
            val resolvedForTarget = if (targetUrl == url) {
                effectiveHeaders
            } else {
                LibreTubeLocalExtractor.resolveEffectiveHeadersForUrl(targetUrl, effectiveHeaders)
            }
            var hasUa = false
            resolvedForTarget.forEach { (k, v) ->
                if (v.isNotBlank()) {
                    rb.header(k, v)
                    if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                }
            }
            if (!hasUa) {
                rb.header("User-Agent", BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT)
            }
        }

        fun probeRangeSlice(start: Long, end: Long, useQueryRange: Boolean): Pair<Boolean, Long> {
            return runCatching {
                val probeUrl = if (isGoogleVideo && useQueryRange) {
                    com.example.player.YouTubeChunkedDataSource.withRangeQueryParam(url, start, end)
                } else {
                    url
                }
                val rb = Request.Builder().url(probeUrl)
                if (!(isGoogleVideo && useQueryRange)) {
                    rb.header("Range", "bytes=$start-$end")
                }
                applyProbeHeaders(rb)
                NetworkModule.fastProbeHttpClient.newCall(rb.build()).execute().use { resp ->
                    if (resp.code !in 200..299 && resp.code != 301 && resp.code != 302) return@use (false to 0L)
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    if (ct.contains("text/html") || ct.contains("application/json")) {
                        return@use (false to 0L)
                    }
                    if (resp.code in 200..299) {
                        val firstBytes = runCatching {
                            resp.body?.byteStream()?.use { stream ->
                                val buf = ByteArray(1024)
                                stream.read(buf)
                            } ?: 0
                        }.getOrDefault(0)
                        if (firstBytes <= 0) return@use (false to 0L)
                    }
                    val crTotal = resp.header("Content-Range")
                        ?.substringAfter("/", "")
                        ?.trim()
                        ?.toLongOrNull() ?: 0L
                    (true to crTotal)
                }
            }.getOrDefault(false to 0L)
        }

        fun probeOnce(useQueryRange: Boolean): Boolean {
            if (treatAsHls) {
                return runCatching {
                    val rb = Request.Builder().url(url).also { applyProbeHeaders(it) }
                    NetworkModule.fastProbeHttpClient.newCall(rb.build()).execute().use { resp ->
                        if (resp.code !in 200..299 && resp.code != 301 && resp.code != 302) return@use false
                        if (resp.code != 200) return@use true
                        val masterTxt = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        if (!masterTxt.contains("#EXTM3U") && !masterTxt.contains("<MPD")) {
                            return@use false
                        }
                        val uriAttrRegex = Regex("""URI="(https?://[^"]+)"""")
                        val firstVariant = masterTxt.lineSequence().firstNotNullOfOrNull { rawLine ->
                            val line = rawLine.trim()
                            when {
                                line.startsWith("http") -> line
                                line.contains("URI=\"http", ignoreCase = true) ->
                                    uriAttrRegex.find(line)?.groupValues?.getOrNull(1)
                                else -> null
                            }
                        } ?: return@use true

                        // Quick single check that the variant playlist is reachable (no multi-MB .ts downloads)
                        runCatching {
                            val vReq = Request.Builder().url(firstVariant).also { applyProbeHeaders(it, firstVariant) }.build()
                            NetworkModule.fastProbeHttpClient.newCall(vReq).execute().use { vr ->
                                vr.code in 200..299
                            }
                        }.getOrDefault(true)
                    }
                }.getOrDefault(false)
            }

            val headEnd = if (isGoogleVideo) 16_383L else 4_095L
            val (headOk, rangeTotal) = probeRangeSlice(0L, headEnd, useQueryRange = useQueryRange)
            if (!headOk) return false
            if (isGoogleVideo) {
                val urlClen = Regex("""[?&]clen=(\d+)""").find(url)
                    ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                val totalKnownBytes = urlClen.takeIf { it > 0L } ?: rangeTotal
                val midRange = buildMidStreamProbeRange(totalKnownBytes)
                if (midRange != null && !probeRangeSlice(midRange.first, midRange.second, useQueryRange = useQueryRange).first) {
                    Log.w(YTV_TAG, "Rejected unseekable/mid-403 video URL at byte ${midRange.first}")
                    return false
                }
            }
            return true
        }

        if (isGoogleVideo) {
            return probeOnce(useQueryRange = true) || probeOnce(useQueryRange = false)
        }
        return probeOnce(useQueryRange = false)
    }

    private fun resolveViaInvidiousVideo(
        videoId: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? {
        val hosts = BotBypassAudioResolver.getCachedOrDefaultInvidiousHosts()

        for (base in hosts.take(3)) {
            val resolved = runCatching {
                val req = Request.Builder()
                    .url("$base/api/v1/videos/$videoId?fields=formatStreams,adaptiveFormats,hlsUrl,lengthSeconds")
                    .header("User-Agent", BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT)
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val durationMs = json.optLong("lengthSeconds", 0L) * 1000L
                    val options = mutableListOf<VideoQualityOption>()

                    // Proxied local=true muxed MP4 streams (720p / 360p) — ultra-reliable even on cloud IPs!
                    val formatStreams = json.optJSONArray("formatStreams")
                    if (formatStreams != null) {
                        for (i in 0 until formatStreams.length()) {
                            val fs = formatStreams.optJSONObject(i) ?: continue
                            val itag = fs.optString("itag").trim()
                            val qualityLabel = fs.optString("qualityLabel").ifBlank { fs.optString("resolution") }
                            val h = normalizeQualityBucket(parseHeightFromQuality(qualityLabel))
                            val streamUrl = if (itag.isNotBlank()) {
                                "$base/latest_version?id=$videoId&itag=$itag&local=true"
                            } else {
                                fs.optString("url").takeIf { it.startsWith("http") } ?: continue
                            }
                            if (options.none { !it.isHls && it.audioUrl == null && it.height == h }) {
                                options.add(
                                    VideoQualityOption(
                                        label = if (h >= 720) "${h}p HD" else "${h}p",
                                        height = h,
                                        videoUrl = streamUrl,
                                        audioUrl = null,
                                        isHls = false
                                    )
                                )
                            }
                        }
                    }

                    var bestAudioUrl: String? = null
                    val adaptive = json.optJSONArray("adaptiveFormats")
                    if (adaptive != null) {
                        var bestBitrate = -1
                        for (i in 0 until adaptive.length()) {
                            val af = adaptive.optJSONObject(i) ?: continue
                            val type = af.optString("type").lowercase()
                            if (!type.startsWith("audio/")) continue
                            val br = af.optString("bitrate").toIntOrNull() ?: af.optInt("bitrate", 0)
                            val itag = af.optString("itag").trim()
                            if (itag.isNotBlank() && br > bestBitrate) {
                                bestBitrate = br
                                bestAudioUrl = "$base/latest_version?id=$videoId&itag=$itag&local=true"
                            }
                        }
                    }

                    val hls = json.optString("hlsUrl").takeIf { it.startsWith("http") }
                    if (hls != null) {
                        options.add(0, VideoQualityOption(label = "Auto (HD)", height = 720, videoUrl = hls, isHls = true))
                    }

                    if (options.isEmpty()) return@use null
                    val sorted = options.sortedByDescending { if (it.isHls) 750 else it.height }
                    val bestIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
                        options = sorted,
                        preference = videoQuality,
                        autoFallbackTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
                    )
                    ResolvedVideoStream(
                        videoId = videoId,
                        options = sorted,
                        defaultOptionIndex = bestIdx,
                        audioOnlyUrl = bestAudioUrl ?: sorted.first().videoUrl,
                        audioCodecLabel = "M4A",
                        resolvedVia = "Invidious Proxy",
                        requestHeaders = mapOf("User-Agent" to WEB_UA),
                        durationMs = durationMs
                    )
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        return null
    }

    private fun resolveViaInnerTubeClient(
        videoId: String,
        spec: VideoPlayerClientSpec,
        visitorData: String?,
        keySuffix: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? {
        return runCatching {
            val clientObj = JSONObject().apply {
                put("clientName", spec.clientName)
                put("clientVersion", spec.clientVersion)
                put("userAgent", spec.userAgent)
                put("hl", "en")
                put("gl", YouTubeMusicInnerTubeClient.activeRegionCode())
                if ((spec.attachWebVisitorContext || spec.attachMobileVisitorId) && !visitorData.isNullOrBlank()) {
                    put("visitorData", visitorData)
                }
                spec.extraFields.forEach { (k, v) -> put(k, v) }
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
                .post(payload.toString().toRequestBody(YTV_JSON_MEDIA))
                .header("User-Agent", spec.userAgent)
                .header("X-YouTube-Client-Name", spec.headerClientId)
                .header("X-YouTube-Client-Version", spec.clientVersion)

            if ((spec.attachWebVisitorContext || spec.attachMobileVisitorId) && !visitorData.isNullOrBlank()) {
                reqBuilder.header("X-Goog-Visitor-Id", visitorData)
            }
            if (spec.attachWebVisitorContext) {
                reqBuilder.header("Origin", spec.endpointHost)
                reqBuilder.header("Referer", "${spec.endpointHost}/")
                reqBuilder.header("Cookie", "SOCS=CAI")
            }

            NetworkModule.fastProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.d(YTV_TAG, "${spec.label} HTTP ${resp.code}")
                    return@use null
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                val json = JSONObject(body)
                val headers = buildMap {
                    put("User-Agent", spec.userAgent)
                    if (spec.isEmbedded || spec.clientName.startsWith("TVHTML5") || spec.attachWebVisitorContext) {
                        put("Origin", spec.endpointHost)
                        put("Referer", "${spec.endpointHost}/")
                    }
                }
                parsePlayerResponse(
                    videoId = videoId,
                    json = json,
                    resolvedVia = spec.label,
                    requestHeaders = headers,
                    videoQuality = videoQuality
                )
            }
        }.getOrNull()
    }

    internal fun parsePlayerResponse(
        videoId: String,
        json: JSONObject,
        resolvedVia: String,
        requestHeaders: Map<String, String>,
        videoQuality: VideoQualityPreference = VideoQualityPreference.P720
    ): ResolvedVideoStream? {
        val status = json.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (!status.equals("OK", ignoreCase = true)) {
            return null
        }

        val streamingData = json.optJSONObject("streamingData") ?: return null
        val detailsDurationSec = json.optJSONObject("videoDetails")
            ?.optString("lengthSeconds")
            ?.toLongOrNull() ?: 0L
        val maxApproxMs = listOfNotNull(
            streamingData.optJSONArray("adaptiveFormats"),
            streamingData.optJSONArray("formats")
        ).maxOfOrNull { arr ->
            (0 until arr.length()).maxOfOrNull { idx ->
                arr.optJSONObject(idx)?.optString("approxDurationMs")?.toLongOrNull() ?: 0L
            } ?: 0L
        } ?: 0L
        val durationSec = if (detailsDurationSec > 0L) detailsDurationSec else (maxApproxMs / 1000L)
        val durationMs = if (durationSec > 0L) durationSec * 1000L else maxApproxMs

        val options = mutableListOf<VideoQualityOption>()
        val hlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.startsWith("http") }

        // Parse adaptiveFormats: best audio-only stream (M4A preferred, Opus supported) + ALL video resolutions
        // PLUS exact initRange & indexRange byte offsets to synthesize LibreTube's MPEG-DASH MPD manifest!
        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        var bestAudioUrl: String? = null
        var bestAudioScore = -1
        var bestAudioCodec = ""

        data class VideoTrackCandidate(
            val url: String,
            val score: Int
        )
        val videoByBucket = linkedMapOf<Int, VideoTrackCandidate>()
        val dashVideos = mutableListOf<LibreTubeDashHelper.DashVideoRepresentation>()
        val dashAudios = mutableListOf<LibreTubeDashHelper.DashAudioRepresentation>()

        var detectedAspectRatio = 16f / 9f

        if (adaptive != null) {
            for (i in 0 until adaptive.length()) {
                val fmt = adaptive.optJSONObject(i) ?: continue
                val url = LibreTubeLocalExtractor.resolveFormatStreamUrl(videoId, fmt) ?: continue
                val rawMime = fmt.optString("mimeType")
                val mime = rawMime.lowercase()
                val itag = fmt.optInt("itag", 0)
                val bitrate = fmt.optInt("averageBitrate", fmt.optInt("bitrate", 0))
                val initObj = fmt.optJSONObject("initRange")
                val indexObj = fmt.optJSONObject("indexRange")
                val initStart = initObj?.optString("start")?.toLongOrNull() ?: -1L
                val initEnd = initObj?.optString("end")?.toLongOrNull() ?: -1L
                val indexStart = indexObj?.optString("start")?.toLongOrNull() ?: -1L
                val indexEnd = indexObj?.optString("end")?.toLongOrNull() ?: -1L

                if (mime.startsWith("audio/")) {
                    val isM4a = mime.contains("mp4")
                    val isOpus = mime.contains("opus") || mime.contains("webm")
                    val score = bitrate + (if (isM4a) 150_000 else if (isOpus) 60_000 else 0)
                    if (score > bestAudioScore) {
                        bestAudioScore = score
                        bestAudioUrl = url
                        val kbps = (bitrate / 1000).coerceAtLeast(0)
                        val codecName = if (isM4a) "M4A" else if (isOpus) "Opus" else "Audio"
                        bestAudioCodec = if (kbps > 0) "$codecName · ${kbps}k" else codecName
                    }
                    dashAudios.add(
                        LibreTubeDashHelper.DashAudioRepresentation(
                            itag = itag,
                            url = url,
                            mimeType = rawMime,
                            codecs = LibreTubeDashHelper.extractCodecsFromMime(rawMime),
                            bitrate = bitrate.coerceAtLeast(64_000),
                            sampleRate = fmt.optString("audioSampleRate").toIntOrNull() ?: 44100,
                            initStart = initStart,
                            initEnd = initEnd,
                            indexStart = indexStart,
                            indexEnd = indexEnd
                        )
                    )
                } else if (mime.startsWith("video/")) {
                    val isH264 = mime.contains("avc1") || mime.contains("mp4v")
                    val isVp9 = mime.contains("vp9") || mime.contains("vp09")
                    val isAv1 = mime.contains("av01")
                    if (!isH264 && !isVp9 && !isAv1) continue

                    val w = fmt.optInt("width", 0)
                    val h = fmt.optInt("height", 0)
                    val fps = fmt.optInt("fps", 30).coerceAtLeast(24)
                    if (w > 0 && h > 0) {
                        detectedAspectRatio = (w.toFloat() / h.toFloat()).coerceIn(0.42f, 2.50f)
                    }
                    val shortSide = when {
                        w > 0 && h > 0 -> minOf(w, h)
                        h > 0 -> h
                        else -> parseHeightFromQuality(fmt.optString("qualityLabel"))
                    }
                    val bucket = normalizeQualityBucket(shortSide)
                    if (bucket !in 144..1080) continue

                    if (isH264 || isVp9) {
                        dashVideos.add(
                            LibreTubeDashHelper.DashVideoRepresentation(
                                itag = itag,
                                url = url,
                                mimeType = rawMime,
                                codecs = LibreTubeDashHelper.extractCodecsFromMime(rawMime),
                                bitrate = bitrate.coerceAtLeast(200_000),
                                width = if (w > 0) w else (bucket * 16 / 9),
                                height = if (h > 0) h else bucket,
                                fps = fps,
                                initStart = initStart,
                                initEnd = initEnd,
                                indexStart = indexStart,
                                indexEnd = indexEnd
                            )
                        )
                    }

                    // Prefer H.264 MP4 for universal hardware decoding, then VP9, then AV1
                    val codecPriority = when {
                        isH264 -> 20_000_000
                        isVp9 -> 10_000_000
                        else -> 0
                    }
                    val score = codecPriority + bitrate
                    val existing = videoByBucket[bucket]
                    if (existing == null || score > existing.score) {
                        videoByBucket[bucket] = VideoTrackCandidate(url, score)
                    }
                }
            }
        }

        // 1. Synthesize LibreTube MPEG-DASH Adaptive Manifest ("Auto (DASH)") if initRange/indexRange present!
        val mpdXml = if (durationSec > 0L && dashVideos.isNotEmpty() && dashAudios.isNotEmpty()) {
            LibreTubeDashHelper.createManifestXml(durationSec, dashVideos, dashAudios)
        } else {
            null
        }
        if (!mpdXml.isNullOrBlank() && bestAudioUrl != null) {
            val primaryDashVideo = dashVideos.firstOrNull { it.hasValidSegmentRanges() && it.height <= 720 }
                ?: dashVideos.firstOrNull { it.hasValidSegmentRanges() }
            if (primaryDashVideo != null) {
                val maxDashH = dashVideos.filter { it.hasValidSegmentRanges() }.maxOfOrNull { it.height } ?: 720
                options.add(
                    VideoQualityOption(
                        label = "Auto (DASH)",
                        height = maxDashH,
                        videoUrl = primaryDashVideo.url,
                        audioUrl = bestAudioUrl,
                        isHls = false,
                        isDash = true,
                        dashManifestXml = mpdXml
                    )
                )
            }
        }

        // 2. Add Adaptive HLS option (great ABR + backup if adaptive merge fails)
        if (hlsUrl != null) {
            options.add(
                VideoQualityOption(
                    label = "Auto (HD)",
                    height = 720,
                    videoUrl = hlsUrl,
                    audioUrl = null,
                    isHls = true
                )
            )
        }

        // 3. Add quality-capped DASH discrete options (1080p / 720p / 480p / 360p / 240p / 144p)
        //    Only emit when SegmentBase ranges produce a valid DASH MPD so every option seeks cleanly!
        if (bestAudioUrl != null && videoByBucket.isNotEmpty() && durationSec > 0L && dashVideos.isNotEmpty() && dashAudios.isNotEmpty()) {
            videoByBucket.entries
                .sortedByDescending { it.key }
                .forEach { (bucket, cand) ->
                    val cappedMpd = LibreTubeDashHelper.createQualityCappedManifestXml(
                        durationSeconds = durationSec,
                        videoStreams = dashVideos,
                        audioStreams = dashAudios,
                        targetHeight = bucket
                    )
                    if (!cappedMpd.isNullOrBlank()) {
                        options.add(
                            VideoQualityOption(
                                label = if (bucket >= 720) "${bucket}p HD" else "${bucket}p",
                                height = bucket,
                                videoUrl = cand.url,
                                audioUrl = bestAudioUrl,
                                isHls = false,
                                isDash = true,
                                dashManifestXml = cappedMpd
                            )
                        )
                    }
                }
        }

        // 4. Add direct muxed progressive MP4 formats (itag 18 360p / itag 22 720p — always keep available!)
        val formats = streamingData.optJSONArray("formats")
        var fallbackMuxedUrl: String? = null
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val fmt = formats.optJSONObject(i) ?: continue
                val url = LibreTubeLocalExtractor.resolveFormatStreamUrl(videoId, fmt) ?: continue
                if (fallbackMuxedUrl == null) fallbackMuxedUrl = url
                val w = fmt.optInt("width", 0)
                val h = fmt.optInt("height", 360)
                if (w > 0 && h > 0 && detectedAspectRatio == 16f / 9f) {
                    detectedAspectRatio = (w.toFloat() / h.toFloat()).coerceIn(0.42f, 2.50f)
                }
                val bucket = normalizeQualityBucket(if (w > 0 && h > 0) minOf(w, h) else h)
                if (options.none { !it.isHls && !it.isDash && it.audioUrl == null && it.height == bucket }) {
                    val hasAdaptiveSameBucket = options.any { (it.isDash || (!it.isHls && it.audioUrl != null)) && it.height == bucket }
                    val label = when {
                        hasAdaptiveSameBucket -> "${bucket}p MP4"
                        bucket >= 720 -> "${bucket}p HD"
                        else -> "${bucket}p"
                    }
                    options.add(
                        VideoQualityOption(
                            label = label,
                            height = bucket,
                            videoUrl = url,
                            audioUrl = null,
                            isHls = false
                        )
                    )
                }
            }
        }

        // 5. Last-resort adaptive MergingMediaSource fallback ONLY if DASH MPD, HLS, AND muxed MP4 were all absent
        if (options.isEmpty() && bestAudioUrl != null && videoByBucket.isNotEmpty()) {
            videoByBucket.entries
                .sortedByDescending { it.key }
                .forEach { (bucket, cand) ->
                    options.add(
                        VideoQualityOption(
                            label = if (bucket >= 720) "${bucket}p HD" else "${bucket}p",
                            height = bucket,
                            videoUrl = cand.url,
                            audioUrl = bestAudioUrl,
                            isHls = false,
                            isDash = false
                        )
                    )
                }
        }

        if (options.isEmpty()) return null

        val defaultIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
            options = options,
            preference = videoQuality,
            autoFallbackTargetHeight = NetworkQualityMonitor.resolveAutoVideoCapHeight()
        )
        val effectiveAudioUrl = bestAudioUrl ?: hlsUrl ?: fallbackMuxedUrl ?: options.first().videoUrl
        val effectiveAudioCodec = bestAudioCodec.ifBlank {
            if (hlsUrl != null && bestAudioUrl == null) "HLS Audio" else "AAC"
        }

        return ResolvedVideoStream(
            videoId = videoId,
            options = options,
            defaultOptionIndex = defaultIdx,
            audioOnlyUrl = effectiveAudioUrl,
            audioCodecLabel = effectiveAudioCodec,
            resolvedVia = if (mpdXml != null) "$resolvedVia DASH" else resolvedVia,
            requestHeaders = requestHeaders,
            durationMs = durationMs,
            aspectRatio = detectedAspectRatio,
            isEmbeddedFallback = false
        )
    }

    private fun normalizeQualityBucket(shortSide: Int): Int {
        return when {
            shortSide >= 1000 -> 1080
            shortSide >= 680 -> 720
            shortSide >= 440 -> 480
            shortSide >= 320 -> 360
            shortSide >= 200 -> 240
            shortSide >= 120 -> 144
            else -> 360
        }
    }

    private fun extractRunsText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText").trim()
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }.trim()
    }

    private fun bestThumbnailUrl(thumbs: JSONArray?): String? {
        if (thumbs == null || thumbs.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until thumbs.length()) {
            val t = thumbs.optJSONObject(i) ?: continue
            val url = t.optString("url").takeIf { it.startsWith("http") } ?: continue
            val w = t.optInt("width", 0)
            if (w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl
    }

    internal fun parseDurationText(raw: String): Int {
        val parts = raw.trim().split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
    }

    private fun parseHeightFromQuality(quality: String?): Int {
        if (quality.isNullOrBlank()) return 360
        return Regex("""(\d{3,4})""").find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 360
    }

    private fun formatViews(views: Long): String {
        return when {
            views >= 1_000_000_000L -> String.format("%.1fB views", views / 1_000_000_000.0)
            views >= 1_000_000L -> String.format("%.1fM views", views / 1_000_000.0)
            views >= 1_000L -> String.format("%.1fK views", views / 1_000.0)
            else -> "$views views"
        }
    }
}
