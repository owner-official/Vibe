package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.ResolvedVideoStream
import com.example.model.Track
import com.example.model.TrackChapter
import com.example.model.TrackSource
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import com.example.model.YouTubeVideoItem
import com.example.player.LibreTubeDashHelper
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.json.JSONObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder

private const val TAG = "LibreTubeLocal"

private const val DEFAULT_BROWSER_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

private class LibreTubeDownloader(private val client: OkHttpClient) : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val contentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value?.firstOrNull()?.toMediaTypeOrNull()

        val requestBody = when {
            dataToSend != null -> dataToSend.toRequestBody(contentType)
            method.equals("POST", ignoreCase = true) -> ByteArray(0).toRequestBody(contentType)
            else -> null
        }

        val builder = okhttp3.Request.Builder()
            .url(url)
            .method(method, requestBody)

        var hasUserAgent = false
        var existingCookie: String? = null

        for ((key, values) in headers) {
            if (values.isEmpty()) continue
            if (key.equals("User-Agent", ignoreCase = true)) {
                hasUserAgent = true
            }
            if (key.equals("Cookie", ignoreCase = true)) {
                existingCookie = values.joinToString("; ")
                continue
            }
            builder.removeHeader(key)
            for (value in values) {
                builder.addHeader(key, value)
            }
        }

        if (!hasUserAgent) {
            builder.header("User-Agent", DEFAULT_BROWSER_UA)
        }
        if (headers.keys.none { it.equals("Accept-Language", ignoreCase = true) }) {
            builder.header("Accept-Language", "en-US,en;q=0.9")
        }

        // CRITICAL (LibreTube Downloader fix):
        // Never inject web consent cookies (`SOCS=CAI`) onto `/youtubei/v1/` mobile/VR/iOS API POSTs —
        // attaching web cookies to mobile InnerTube requests triggers `LOGIN_REQUIRED` bot walls!
        // Only attach `SOCS=CAI` on HTML web page GETs (`youtube.com/watch`, search HTML, etc.).
        val isInnerTubeApi = url.contains("/youtubei/", ignoreCase = true)
        val isYouTubeWebGet = !isInnerTubeApi &&
            method.equals("GET", ignoreCase = true) &&
            (url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true))

        if (isYouTubeWebGet) {
            val mergedCookie = when {
                existingCookie.isNullOrBlank() -> "SOCS=CAI"
                existingCookie.contains("SOCS=", ignoreCase = true) -> existingCookie
                else -> "$existingCookie; SOCS=CAI"
            }
            builder.header("Cookie", mergedCookie)
        } else if (!existingCookie.isNullOrBlank()) {
            builder.header("Cookie", existingCookie)
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }
            val bodyString = response.body?.string().orEmpty()
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                bodyString,
                response.request.url.toString()
            )
        }
    }
}

object LibreTubeLocalExtractor {

    @Volatile
    private var initialized = false

    @Synchronized
    fun ensureInitialized() {
        if (!initialized) {
            val region = YouTubeMusicInnerTubeClient.activeRegionCode()
            NewPipe.init(
                LibreTubeDownloader(NetworkModule.rawHttpClient),
                Localization("en", region),
                ContentCountry(region)
            )
            initialized = true
        }
    }

    fun isBotCheckError(error: Throwable?): Boolean {
        if (error == null) return false
        val msg = (error.message.orEmpty() + " " + error.cause?.message.orEmpty()).lowercase()
        return msg.contains("not a bot") ||
            msg.contains("sign in") ||
            msg.contains("login_required") ||
            msg.contains("recaptcha") ||
            msg.contains("unplayable") ||
            msg.contains("403") ||
            msg.contains("429")
    }

    private fun extractVideoIdFromUrl(url: String): String {
        return when {
            url.contains("v=") -> url.substringAfter("v=").substringBefore("&")
            url.contains("youtu.be/") -> url.substringAfter("youtu.be/").substringBefore("?")
            url.contains("/shorts/") -> url.substringAfter("/shorts/").substringBefore("?")
            else -> url.substringAfterLast("/").substringBefore("?")
        }
    }

    private fun extractChannelId(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return url.trimEnd('/').substringAfterLast("/").substringBefore("?")
    }

    private fun extractPlaylistId(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return when {
            url.contains("list=") -> url.substringAfter("list=").substringBefore("&")
            else -> url.trimEnd('/').substringAfterLast("/").substringBefore("?")
        }
    }

    private fun StreamInfoItem.toDomainTrack(genreLabel: String = ""): Track? {
        val rawUrl = url?.takeIf { it.isNotBlank() } ?: return null
        val videoId = extractVideoIdFromUrl(rawUrl).takeIf { it.isNotBlank() } ?: return null
        val bestThumb = com.example.util.ArtworkUrlHelper.upgrade(
            thumbnails.maxByOrNull { it.width }?.url ?: thumbnails.firstOrNull()?.url
        )
        val artistUrlOrId = uploaderUrl?.takeIf { it.isNotBlank() } ?: ""
        return Track(
            id = videoId,
            title = name?.takeIf { it.isNotBlank() } ?: "Untitled Track",
            artistId = artistUrlOrId,
            artistName = uploaderName?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
            artworkUrl = bestThumb,
            streamUrl = "yt://$videoId",
            durationSeconds = duration.toInt().coerceAtLeast(0),
            genre = genreLabel,
            playCount = viewCount.coerceAtLeast(0L),
            isLocal = false,
            source = TrackSource.LIBRETUBE_LOCAL
        )
    }

    private fun ChannelInfoItem.toDomainArtist(): Artist? {
        val rawUrl = url?.takeIf { it.isNotBlank() } ?: return null
        val bestAvatar = com.example.util.ArtworkUrlHelper.upgrade(
            thumbnails.maxByOrNull { it.width }?.url ?: thumbnails.firstOrNull()?.url
        )
        return Artist(
            id = rawUrl,
            name = name?.takeIf { it.isNotBlank() } ?: "Artist",
            handle = extractChannelId(rawUrl),
            avatarUrl = bestAvatar,
            bio = description.orEmpty(),
            followerCount = subscriberCount.coerceAtLeast(0L),
            trackCount = streamCount.toInt().coerceAtLeast(0),
            isVerified = isVerified,
            source = TrackSource.LIBRETUBE_LOCAL
        )
    }

    private fun PlaylistInfoItem.toDomainPlaylist(): RemotePlaylist? {
        val rawUrl = url?.takeIf { it.isNotBlank() } ?: return null
        val bestThumb = com.example.util.ArtworkUrlHelper.upgrade(
            thumbnails.maxByOrNull { it.width }?.url ?: thumbnails.firstOrNull()?.url
        )
        return RemotePlaylist(
            id = rawUrl,
            name = name?.takeIf { it.isNotBlank() } ?: "Playlist",
            creatorName = uploaderName.orEmpty().ifBlank { "YouTube Music" },
            creatorId = uploaderUrl.orEmpty(),
            artworkUrl = bestThumb,
            trackCount = streamCount.toInt().coerceAtLeast(0),
            isAlbum = false,
            source = TrackSource.LIBRETUBE_LOCAL
        )
    }

    fun fetchTrendingTracks(genre: String?, time: String?): List<Track> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val cleanGenre = genre?.takeIf { it != "All" && it.isNotBlank() }

        // For All + week, try YouTube's trending_music kiosk first (exact LibreTube behavior)
        if (cleanGenre == null && (time == null || time == "week")) {
            val kioskTracks = runCatching {
                val kioskList = service.kioskList
                val kioskId = when {
                    kioskList.availableKiosks.contains("trending_music") -> "trending_music"
                    else -> kioskList.defaultKioskId
                }
                val url = kioskList.getListLinkHandlerFactoryByType(kioskId).fromId(kioskId).url
                val kioskInfo = KioskInfo.getInfo(service, url)
                kioskInfo.relatedItems.filterIsInstance<StreamInfoItem>()
                    .mapNotNull { it.toDomainTrack("Trending") }
                    .filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
            }.onFailure {
                Log.w(TAG, "Kiosk fetch fallback to YouTube Music search: ${it.message}")
            }.getOrDefault(emptyList())

            if (kioskTracks.isNotEmpty()) {
                return kioskTracks
            }
        }

        // Targeted YouTube Music chart search by genre & timeframe
        val query = when {
            cleanGenre != null && time == "month" -> "$cleanGenre top songs this month"
            cleanGenre != null && time == "allTime" -> "greatest $cleanGenre songs of all time"
            cleanGenre != null -> "top $cleanGenre music hits"
            time == "month" -> "top global music hits this month"
            time == "allTime" -> "most popular songs of all time music"
            else -> "top global trending music songs"
        }
        return searchTracks(query, cleanGenre ?: "Trending", requireFullLength = true)
    }

    fun fetchUndergroundTracks(): List<Track> {
        ensureInitialized()
        return searchTracks("indie chill underground music gems", "Underground", requireFullLength = true)
    }

    fun fetchTrendingPlaylists(): List<RemotePlaylist> {
        ensureInitialized()
        return searchPlaylists("top music hits playlist")
    }

    fun searchTracks(query: String, genreLabel: String = "", requireFullLength: Boolean = false): List<Track> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val musicSongs = runCatching {
            val handler = service.searchQHFactory.fromQuery(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
                ""
            )
            SearchInfo.getInfo(service, handler).relatedItems
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { it.toDomainTrack(genreLabel) }
        }.getOrDefault(emptyList())

        val raw = if (musicSongs.isNotEmpty()) {
            musicSongs
        } else {
            val handler = service.searchQHFactory.fromQuery(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                ""
            )
            SearchInfo.getInfo(service, handler).relatedItems
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { it.toDomainTrack(genreLabel) }
        }

        val fullLength = raw.filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
        return when {
            requireFullLength && fullLength.isNotEmpty() -> fullLength
            fullLength.isNotEmpty() -> fullLength + raw.filterNot { it.durationSeconds == 0 || it.durationSeconds >= 95 }
            else -> raw
        }
    }

    /**
     * LibreTube general YouTube video search (returns all standard YouTube videos with no song bias).
     */
    fun searchVideosOnly(query: String): List<YouTubeVideoItem> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val clean = query.trim().ifBlank { return emptyList() }
        return runCatching {
            val handler = service.searchQHFactory.fromQuery(
                clean,
                listOf(YoutubeSearchQueryHandlerFactory.VIDEOS),
                ""
            )
            SearchInfo.getInfo(service, handler).relatedItems
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { item ->
                    val rawUrl = item.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val videoId = extractVideoIdFromUrl(rawUrl).takeIf { it.length == 11 } ?: return@mapNotNull null
                    val bestThumb = com.example.util.ArtworkUrlHelper.upgrade(
                        item.thumbnails.maxByOrNull { it.width }?.url ?: item.thumbnails.firstOrNull()?.url
                    ) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    val viewsText = if (item.viewCount > 0L) {
                        "${com.example.model.formatCompactCount(item.viewCount)} views"
                    } else {
                        ""
                    }
                    YouTubeVideoItem(
                        videoId = videoId,
                        title = item.name?.takeIf { it.isNotBlank() } ?: "YouTube Video",
                        channelName = item.uploaderName?.takeIf { it.isNotBlank() } ?: "YouTube",
                        channelId = extractChannelId(item.uploaderUrl),
                        thumbnailUrl = bestThumb,
                        durationSeconds = item.duration.toInt().coerceAtLeast(0),
                        viewCountText = viewsText,
                        publishedText = item.textualUploadDate.orEmpty()
                    )
                }
                .distinctBy { it.videoId }
                .take(30)
        }.onFailure {
            Log.w(TAG, "LibreTube video search failed: ${it.message}")
        }.getOrDefault(emptyList())
    }

    fun searchArtists(query: String): List<Artist> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val artists = runCatching {
            val handler = service.searchQHFactory.fromQuery(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS),
                ""
            )
            SearchInfo.getInfo(service, handler).relatedItems
                .filterIsInstance<ChannelInfoItem>()
                .mapNotNull { it.toDomainArtist() }
        }.getOrDefault(emptyList())

        if (artists.isNotEmpty()) return artists

        val handler = service.searchQHFactory.fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.CHANNELS),
            ""
        )
        return SearchInfo.getInfo(service, handler).relatedItems
            .filterIsInstance<ChannelInfoItem>()
            .mapNotNull { it.toDomainArtist() }
    }

    fun searchPlaylists(query: String): List<RemotePlaylist> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val playlists = runCatching {
            val handler = service.searchQHFactory.fromQuery(
                query,
                listOf(YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS),
                ""
            )
            SearchInfo.getInfo(service, handler).relatedItems
                .filterIsInstance<PlaylistInfoItem>()
                .mapNotNull { it.toDomainPlaylist() }
        }.getOrDefault(emptyList())

        if (playlists.isNotEmpty()) return playlists

        val handler = service.searchQHFactory.fromQuery(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.PLAYLISTS),
            ""
        )
        return SearchInfo.getInfo(service, handler).relatedItems
            .filterIsInstance<PlaylistInfoItem>()
            .mapNotNull { it.toDomainPlaylist() }
    }

    fun fetchArtistDetail(channelUrlOrId: String): Pair<Artist, List<Track>> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val fullUrl = when {
            channelUrlOrId.startsWith("http") -> channelUrlOrId
            channelUrlOrId.startsWith("@") -> "https://www.youtube.com/$channelUrlOrId"
            else -> "https://www.youtube.com/channel/$channelUrlOrId"
        }
        val info = ChannelInfo.getInfo(service, fullUrl)
        val avatar = info.avatars.maxByOrNull { it.width }?.url ?: info.avatars.firstOrNull()?.url
        val banner = info.banners.maxByOrNull { it.width }?.url ?: info.banners.firstOrNull()?.url
        val artist = Artist(
            id = info.url.ifBlank { fullUrl },
            name = info.name.ifBlank { "Artist" },
            handle = extractChannelId(info.url),
            avatarUrl = avatar,
            coverUrl = banner,
            bio = info.description.orEmpty(),
            followerCount = info.subscriberCount.coerceAtLeast(0L),
            isVerified = info.isVerified,
            source = TrackSource.LIBRETUBE_LOCAL
        )

        val firstTab = info.tabs.firstOrNull()
        val tracks = if (firstTab != null) {
            runCatching {
                ChannelTabInfo.getInfo(service, firstTab).relatedItems
                    .filterIsInstance<StreamInfoItem>()
                    .mapNotNull { it.toDomainTrack() }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val resolvedTracks = tracks.ifEmpty { searchTracks(artist.name) }
        return artist.copy(trackCount = resolvedTracks.size) to resolvedTracks
    }

    fun fetchPlaylistTracks(playlistUrlOrId: String): List<Track> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val fullUrl = when {
            playlistUrlOrId.startsWith("http") -> playlistUrlOrId
            else -> "https://www.youtube.com/playlist?list=$playlistUrlOrId"
        }
        val info = PlaylistInfo.getInfo(service, fullUrl)
        return info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toDomainTrack() }
    }

    fun resolvePlayableAudioUrl(videoIdOrUrl: String): String {
        return resolveDetailedStream(
            videoIdOrUrl = videoIdOrUrl,
            quality = AudioQualityPreference.HIGH,
            format = AudioFormatPreference.AUTO
        ).url
    }

    fun resolveDetailedStream(
        videoIdOrUrl: String,
        quality: AudioQualityPreference,
        format: AudioFormatPreference,
        preferHls: Boolean = false,
        streamValidator: ((ResolvedAudioStream) -> Boolean)? = null,
        onUnvalidatedCandidate: ((ResolvedAudioStream) -> Unit)? = null
    ): ResolvedAudioStream {
        ensureInitialized()
        val service = ServiceList.YouTube
        val watchUrl = when {
            videoIdOrUrl.startsWith("http") -> videoIdOrUrl
            else -> "https://www.youtube.com/watch?v=${videoIdOrUrl.removePrefix("yt://")}"
        }
        val streamInfo = StreamInfo.getInfo(service, watchUrl)

        val relatedTracks = streamInfo.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toDomainTrack("Radio") }
            .take(15)

        val chapters = streamInfo.streamSegments.mapNotNull { seg ->
            val title = seg.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            TrackChapter(
                title = title,
                startMs = (seg.startTimeSeconds.coerceAtLeast(0)) * 1000L,
                thumbnailUrl = seg.previewUrl
            )
        }

        val audioStreams = streamInfo.audioStreams
            .filter { !it.content.isNullOrBlank() && it.content.startsWith("http") }

        val preferredFiltered = when (format) {
            AudioFormatPreference.M4A -> audioStreams.filter { it.format == MediaFormat.M4A }
            AudioFormatPreference.OPUS -> audioStreams.filter {
                it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.WEBMA
            }
            AudioFormatPreference.AUTO -> audioStreams.filter { it.format == MediaFormat.M4A }
        }
        val alternateFiltered = audioStreams.filter { it !in preferredFiltered }

        val rankedAudio = rankStreamsByQuality(preferredFiltered, quality) { it.averageBitrate } +
            rankStreamsByQuality(alternateFiltered, quality) { it.averageBitrate }

        val streamDurationMs = streamInfo.duration.coerceAtLeast(0L) * 1000L

        val candidates = ArrayList<ResolvedAudioStream>(rankedAudio.size + 4)
        val seenUrls = HashSet<String>()
        fun addCandidate(stream: ResolvedAudioStream) {
            if (stream.url.startsWith("http") && seenUrls.add(stream.url)) {
                candidates.add(stream)
            }
        }

        val hlsUrl = streamInfo.hlsUrl?.takeIf { it.startsWith("http") }
        val hlsCandidate = if (!hlsUrl.isNullOrBlank()) {
            ResolvedAudioStream(
                url = hlsUrl,
                resolvedVia = "NewPipe HLS",
                audioCodecLabel = "HLS",
                relatedTracks = relatedTracks,
                chapters = chapters,
                requestHeaders = inferClientHeadersForUrl(hlsUrl),
                durationMs = streamDurationMs
            )
        } else null

        if (preferHls && hlsCandidate != null) {
            addCandidate(hlsCandidate)
        }

        for (audio in rankedAudio) {
            val codecLabel = when (audio.format) {
                MediaFormat.M4A -> "M4A"
                MediaFormat.WEBMA_OPUS -> "Opus"
                MediaFormat.WEBMA -> "WebM"
                else -> audio.format?.name ?: "Audio"
            }
            // Match exact CDN headers to the signed `&c=` client tag (ANDROID_VR / IOS / TVHTML5 / etc.)
            // so googlevideo.com never rejects NewPipe audio streams with HTTP 403!
            val urlHeaders = inferClientHeadersForUrl(audio.content)
            addCandidate(
                ResolvedAudioStream(
                    url = audio.content,
                    resolvedVia = "NewPipe Direct",
                    audioCodecLabel = codecLabel,
                    bitrateKbps = audio.averageBitrate.coerceAtLeast(0),
                    relatedTracks = relatedTracks,
                    chapters = chapters,
                    requestHeaders = urlHeaders,
                    durationMs = streamDurationMs
                )
            )
        }

        if (!preferHls && hlsCandidate != null) {
            addCandidate(hlsCandidate)
        }

        // Last resort: muxed video+audio streams (smallest resolution first so audio loads rapidly)
        streamInfo.videoStreams
            .filter { !it.content.isNullOrBlank() && it.content.startsWith("http") }
            .sortedBy { it.height.takeIf { h -> h > 0 } ?: 360 }
            .forEach { muxed ->
                addCandidate(
                    ResolvedAudioStream(
                        url = muxed.content,
                        resolvedVia = "NewPipe Direct",
                        audioCodecLabel = "M4A",
                        bitrateKbps = 128,
                        relatedTracks = relatedTracks,
                        chapters = chapters,
                        requestHeaders = inferClientHeadersForUrl(muxed.content),
                        durationMs = streamDurationMs
                    )
                )
            }

        if (candidates.isEmpty()) {
            throw IllegalStateException("No playable audio stream found for this track.")
        }
        if (streamValidator == null) {
            return candidates.first()
        }
        for (cand in candidates) {
            onUnvalidatedCandidate?.invoke(cand)
            if (streamValidator(cand)) {
                return cand
            }
        }
        throw IllegalStateException("No reachable NewPipe audio stream found for this track.")
    }

    private val urlClientTagRegex = Regex("""(?:[?&]c=|/c/)([A-Za-z0-9_]+)""", RegexOption.IGNORE_CASE)

    /**
     * Extracts YouTube's signed client tag from BOTH query-encoded (`?c=IOS`, `&c=ANDROID_VR`)
     * AND path-encoded HLS manifest/segment URLs (`.../c/IOS/...`, `.../c/ANDROID_VR/...`).
     */
    fun extractClientTagFromUrl(url: String): String {
        if (url.isBlank()) return ""
        return urlClientTagRegex.find(url)
            ?.groupValues
            ?.getOrNull(1)
            ?.uppercase()
            .orEmpty()
    }

    fun hasClientTagInUrl(url: String): Boolean = extractClientTagFromUrl(url).isNotBlank()

    /**
     * Infers the exact HTTP request headers expected by YouTube's `googlevideo.com` CDN from the
     * URL's signed `c=` or `/c/` client tag so ExoPlayer never suffers HTTP 403 User-Agent mismatches.
     */
    fun inferClientHeadersForUrl(url: String): Map<String, String> {
        val clientTag = extractClientTagFromUrl(url)

        return when {
            clientTag == "ANDROID_VR" -> mapOf(
                "User-Agent" to "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            )
            clientTag == "IOS" || clientTag == "IOS_MUSIC" -> mapOf(
                "User-Agent" to "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            )
            clientTag == "VISIONOS" -> mapOf(
                "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
            )
            clientTag == "ANDROID_CREATOR" -> mapOf(
                "User-Agent" to "com.google.android.apps.youtube.creator/24.30.100 (Linux; U; Android 14) gzip"
            )
            clientTag == "ANDROID_TESTSUITE" -> mapOf(
                "User-Agent" to "com.google.android.youtube/1.9 (Linux; U; Android 13) gzip"
            )
            clientTag == "ANDROID_MUSIC" -> mapOf(
                "User-Agent" to "com.google.android.apps.youtube.music/8.10.52 (Linux; U; Android 14) gzip"
            )
            clientTag.startsWith("ANDROID") -> mapOf(
                "User-Agent" to "com.google.android.youtube/20.11.40 (Linux; U; Android 14) gzip"
            )
            clientTag.startsWith("TVHTML5") -> mapOf(
                "User-Agent" to "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/"
            )
            clientTag == "WEB_SAFARI" -> mapOf(
                "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15",
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/"
            )
            clientTag == "WEB" || clientTag == "WEB_REMIX" || clientTag == "WEB_EMBEDDED_PLAYER" -> mapOf(
                "User-Agent" to DEFAULT_BROWSER_UA,
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/"
            )
            else -> mapOf(
                "User-Agent" to BotBypassAudioResolver.DEFAULT_MOBILE_USER_AGENT,
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/"
            )
        }
    }

    /**
     * Resolves CDN request headers for [url], preserving exact client-version headers in
     * [preferredHeaders] whenever their `User-Agent` already matches the URL's signed client family
     * (e.g., `ANDROID_VR 1.65.10` or `IOS 19.45.4`) and correcting mismatched/missing headers via
     * [inferClientHeadersForUrl].
     */
    fun resolveEffectiveHeadersForUrl(
        url: String,
        preferredHeaders: Map<String, String>
    ): Map<String, String> {
        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)
        val clientTag = if (isGoogleVideo) extractClientTagFromUrl(url) else ""
        if (clientTag.isBlank()) {
            return preferredHeaders
        }
        val preferredUa = preferredHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
            .orEmpty()
        if (preferredUa.isNotBlank() && isUserAgentCompatibleWithClientTag(preferredUa, clientTag)) {
            return preferredHeaders
        }
        return inferClientHeadersForUrl(url)
    }

    internal fun isUserAgentCompatibleWithClientTag(userAgent: String, clientTag: String): Boolean {
        val ua = userAgent.lowercase()
        val tag = clientTag.uppercase()
        return when {
            tag == "ANDROID_VR" -> ua.contains("youtube.vr.oculus")
            tag == "IOS" || tag == "IOS_MUSIC" -> ua.contains("com.google.ios.youtube")
            tag == "VISIONOS" -> ua.contains("safari") && !ua.contains("chrome")
            tag == "ANDROID_CREATOR" -> ua.contains("youtube.creator")
            tag == "ANDROID_TESTSUITE" -> ua.contains("com.google.android.youtube")
            tag == "ANDROID_MUSIC" -> ua.contains("youtube.music")
            tag.startsWith("ANDROID") -> ua.contains("com.google.android.youtube")
            tag.startsWith("TVHTML5") -> ua.contains("cobalt")
            tag == "WEB_SAFARI" -> ua.contains("safari") && !ua.contains("chrome")
            tag == "MWEB" -> ua.contains("mobile")
            tag.startsWith("WEB") -> ua.contains("mozilla/5.0") && !ua.contains("com.google.")
            else -> true
        }
    }

    /**
     * Fetches YouTube's live `signatureTimestamp` (`sts`) via NewPipeExtractor's cached JS player
     * manager so TVHTML5 / WEB InnerTube clients return decryptable streams for copyrighted music.
     */
    fun getSignatureTimestampOrNull(videoId: String): Int? {
        if (videoId.length != 11) return null
        ensureInitialized()
        return runCatching {
            YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
        }.onFailure {
            Log.d(TAG, "getSignatureTimestamp failed for $videoId: ${it.message}")
        }.getOrNull()
    }

    /**
     * Extracts a playable `googlevideo.com` URL from an InnerTube format object — supporting BOTH
     * direct `url` fields AND `signatureCipher` / `cipher` fields (used by TVHTML5 / WEB clients on
     * copyrighted YouTube Music songs) — and deobfuscates YouTube's `n`-parameter throttling when
     * present via NewPipeExtractor's bundled Rhino JS player manager.
     */
    fun resolveFormatStreamUrl(videoId: String, formatJson: JSONObject): String? {
        val directUrl = formatJson.optString("url").takeIf { it.startsWith("http", ignoreCase = true) }
        val rawUrl = if (directUrl != null) {
            directUrl
        } else {
            val cipherRaw = formatJson.optString("signatureCipher")
                .ifBlank { formatJson.optString("cipher") }
                .trim()
            if (cipherRaw.isBlank()) return null
            decipherSignatureCipherUrl(videoId, cipherRaw) ?: return null
        }
        return deobfuscateThrottlingParam(videoId, rawUrl)
    }

    internal fun parseQueryParams(rawQuery: String): Map<String, String> {
        val params = LinkedHashMap<String, String>()
        rawQuery.split("&").forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            if (idx <= 0) return@forEach
            val key = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }
                .getOrDefault(pair.substring(0, idx))
            val value = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }
                .getOrDefault(pair.substring(idx + 1))
            params[key] = value
        }
        return params
    }

    private fun decipherSignatureCipherUrl(videoId: String, cipherRaw: String): String? {
        val params = parseQueryParams(cipherRaw)
        val baseUrl = params["url"]?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val obfuscatedSig = params["s"]?.takeIf { it.isNotBlank() } ?: return baseUrl
        val sigParamName = params["sp"]?.takeIf { it.isNotBlank() } ?: "sig"
        ensureInitialized()
        val decryptedSig = runCatching {
            YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, obfuscatedSig)
        }.onFailure {
            Log.d(TAG, "Signature decipher failed for $videoId: ${it.message}")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val sep = if (baseUrl.contains("?")) "&" else "?"
        val encodedSig = runCatching { URLEncoder.encode(decryptedSig, "UTF-8") }.getOrDefault(decryptedSig)
        return "$baseUrl$sep$sigParamName=$encodedSig"
    }

    private fun deobfuscateThrottlingParam(videoId: String, url: String): String {
        if (!url.contains("googlevideo.com", ignoreCase = true)) return url
        val hasNParam = url.contains("&n=", ignoreCase = true) ||
            url.contains("?n=", ignoreCase = true) ||
            url.contains("/n/", ignoreCase = true)
        if (!hasNParam || videoId.length != 11) return url
        val clientTag = extractClientTagFromUrl(url)
        // Mobile VR / iOS URLs already receive unthrottled CDN URLs; only run JS n-deobfuscation
        // on TV / Web / Android streams that actually suffer n-parameter 403/throttling.
        if (clientTag == "ANDROID_VR" || clientTag == "IOS" || clientTag == "VISIONOS") {
            return url
        }
        ensureInitialized()
        return runCatching {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, url)
                .takeIf { it.startsWith("http", ignoreCase = true) }
                ?: url
        }.getOrDefault(url)
    }

    /**
     * LibreTube Full-Local Video Extractor (`libre-tube/LibreTube` `DashHelper` + NewPipeExtractor).
     *
     * Extracts adaptive `videoOnlyStreams`, `audioStreams`, HLS master playlist, and progressive muxed
     * streams from YouTube via NewPipeExtractor, synthesizes real MPEG-DASH `.mpd` manifests with
     * `SegmentBase` byte ranges for zero-stutter ABR & mid-seek playback, and matches CDN headers to `&c=`.
     */
    fun extractLibreTubeVideoStream(
        videoId: String,
        videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO
    ): ResolvedVideoStream? {
        val cleanId = videoId.removePrefix("yt://").removePrefix("yt_").trim()
        if (cleanId.length != 11) return null
        ensureInitialized()

        return runCatching {
            val service = ServiceList.YouTube
            val streamInfo = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$cleanId")
            val durationSec = streamInfo.duration.coerceAtLeast(0L)
            val durationMs = durationSec * 1000L

            val audioStreams = streamInfo.audioStreams
                .filter { !it.content.isNullOrBlank() && it.content.startsWith("http") }

            val bestAudio = audioStreams
                .filter { it.format == MediaFormat.M4A }
                .maxByOrNull { it.averageBitrate }
                ?: audioStreams
                    .filter { it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.WEBMA }
                    .maxByOrNull { it.averageBitrate }
                ?: audioStreams.maxByOrNull { it.averageBitrate }

            val bestAudioUrl = bestAudio?.content
            val audioCodecLabel = when (bestAudio?.format) {
                MediaFormat.M4A -> "M4A"
                MediaFormat.WEBMA_OPUS -> "Opus"
                MediaFormat.WEBMA -> "WebM"
                else -> bestAudio?.format?.name ?: "AAC"
            }

            // Exclude AV1 when H.264/VP9 exist so Video/MP4 AdaptationSet never mixes avc1 + av01 decoders
            val rawVideoOnly = streamInfo.videoOnlyStreams
                .filter { !it.content.isNullOrBlank() && it.content.startsWith("http") }
            val hasNonAv1Video = rawVideoOnly.any { vs ->
                val codec = vs.codec.orEmpty().lowercase()
                val mime = vs.format?.mimeType.orEmpty().lowercase()
                !codec.contains("av01") && !mime.contains("av01")
            }
            val compatibleVideoOnly = if (hasNonAv1Video) {
                rawVideoOnly.filter { vs ->
                    val codec = vs.codec.orEmpty().lowercase()
                    val mime = vs.format?.mimeType.orEmpty().lowercase()
                    !codec.contains("av01") && !mime.contains("av01")
                }
            } else {
                rawVideoOnly
            }

            // Build LibreTube MPEG-DASH representations from compatible videoOnlyStreams + audioStreams
            val dashVideos = compatibleVideoOnly
                .mapNotNull { vs ->
                    val h = vs.height.takeIf { it > 0 }
                        ?: Regex("""(\d{3,4})p""").find(vs.resolution.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
                        ?: 0
                    val w = vs.width.takeIf { it > 0 } ?: ((h * 16) / 9)
                    if (h !in 144..2160) return@mapNotNull null
                    val mime = vs.format?.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4"
                    LibreTubeDashHelper.DashVideoRepresentation(
                        itag = vs.itag,
                        url = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(vs.content),
                        mimeType = mime,
                        codecs = vs.codec.orEmpty(),
                        bitrate = vs.bitrate.coerceAtLeast(200_000),
                        width = w,
                        height = h,
                        fps = vs.fps.coerceAtLeast(24),
                        initStart = vs.initStart.toLong(),
                        initEnd = vs.initEnd.toLong(),
                        indexStart = vs.indexStart.toLong(),
                        indexEnd = vs.indexEnd.toLong()
                    )
                }

            val dashAudios = audioStreams.map { aus ->
                val mime = aus.format?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4"
                LibreTubeDashHelper.DashAudioRepresentation(
                    itag = aus.itag,
                    url = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(aus.content),
                    mimeType = mime,
                    codecs = aus.codec.orEmpty(),
                    bitrate = (aus.averageBitrate.coerceAtLeast(64) * 1000),
                    sampleRate = 44100,
                    initStart = aus.initStart.toLong(),
                    initEnd = aus.initEnd.toLong(),
                    indexStart = aus.indexStart.toLong(),
                    indexEnd = aus.indexEnd.toLong()
                )
            }

            val options = mutableListOf<VideoQualityOption>()
            val seenAdaptiveHeights = mutableSetOf<Int>()
            val seenMuxedHeights = mutableSetOf<Int>()
            var detectedAspectRatio = 16f / 9f

            // Compute exact aspect ratio from highest-resolution stream (supports 9:16 Shorts & ultrawide!)
            val allVideoStreams = streamInfo.videoOnlyStreams + streamInfo.videoStreams
            val ratioSample = allVideoStreams
                .filter { it.width > 0 && it.height > 0 }
                .maxByOrNull { it.height }
            if (ratioSample != null) {
                detectedAspectRatio = (ratioSample.width.toFloat() / ratioSample.height.toFloat()).coerceIn(0.42f, 2.5f)
            }

            // 1. Synthesize LibreTube MPEG-DASH adaptive manifest ("Auto (DASH)")
            val mpdXml = if (durationSec > 0L) {
                LibreTubeDashHelper.createManifestXml(durationSec, dashVideos, dashAudios)
            } else {
                null
            }
            if (!mpdXml.isNullOrBlank() && !bestAudioUrl.isNullOrBlank()) {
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

            // 2. HLS adaptive stream if provided by NewPipe
            val hlsUrl = streamInfo.hlsUrl?.takeIf { it.startsWith("http") }
            if (!hlsUrl.isNullOrBlank()) {
                options.add(
                    VideoQualityOption(
                        label = "Auto (HD)",
                        height = 1080,
                        videoUrl = hlsUrl,
                        audioUrl = null,
                        isHls = true
                    )
                )
            }

            // 3. Discrete resolutions (1080p down to 144p): emit quality-capped MPEG-DASH SegmentBase MPD
            //    so every selectable resolution has instant zero-glitch seeking (never emit unseekable raw fMP4 merges!).
            if (!bestAudioUrl.isNullOrBlank()) {
                val bestPerHeight = compatibleVideoOnly
                    .filter { it.height in 144..1080 }
                    .groupBy { it.height }
                    .mapValues { (_, list) ->
                        list.sortedWith(
                            compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> {
                                it.format == MediaFormat.MPEG_4
                            }.thenByDescending { it.bitrate }
                        ).first()
                    }
                for ((h, vs) in bestPerHeight.entries.sortedByDescending { it.key }) {
                    val cappedMpd = if (durationSec > 0L) {
                        LibreTubeDashHelper.createQualityCappedManifestXml(
                            durationSeconds = durationSec,
                            videoStreams = dashVideos,
                            audioStreams = dashAudios,
                            targetHeight = h
                        )
                    } else null
                    if (!cappedMpd.isNullOrBlank() && seenAdaptiveHeights.add(h)) {
                        options.add(
                            VideoQualityOption(
                                label = if (h >= 720) "${h}p HD" else "${h}p",
                                height = h,
                                videoUrl = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(vs.content),
                                audioUrl = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(bestAudioUrl),
                                isHls = false,
                                isDash = true,
                                dashManifestXml = cappedMpd
                            )
                        )
                    }
                }
            }

            // 4. Progressive muxed video+audio streams (720p/360p — full moov seek tables, always seekable!)
            val muxedSorted = streamInfo.videoStreams
                .filter { !it.content.isNullOrBlank() && it.content.startsWith("http") }
                .sortedByDescending { it.height }
            for (ms in muxedSorted) {
                val h = ms.height.takeIf { it > 0 } ?: 360
                if (seenMuxedHeights.add(h)) {
                    val label = if (h in seenAdaptiveHeights) "${h}p MP4" else "${h}p"
                    options.add(
                        VideoQualityOption(
                            label = label,
                            height = h,
                            videoUrl = ms.content,
                            audioUrl = null,
                            isHls = false
                        )
                    )
                }
            }

            // 5. Last-resort adaptive MergingMediaSource fallback ONLY if DASH MPD, HLS, AND muxed MP4 were absent
            if (options.isEmpty() && !bestAudioUrl.isNullOrBlank() && compatibleVideoOnly.isNotEmpty()) {
                val cleanAudio = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(bestAudioUrl)
                compatibleVideoOnly
                    .filter { it.height in 144..1080 }
                    .groupBy { it.height }
                    .mapValues { (_, list) ->
                        list.sortedWith(
                            compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> {
                                it.format == MediaFormat.MPEG_4
                            }.thenByDescending { it.bitrate }
                        ).first()
                    }
                    .entries
                    .sortedByDescending { it.key }
                    .forEach { (h, vs) ->
                        options.add(
                            VideoQualityOption(
                                label = if (h >= 720) "${h}p HD" else "${h}p",
                                height = h,
                                videoUrl = com.example.player.YouTubeChunkedDataSource.stripRangeQueryParam(vs.content),
                                audioUrl = cleanAudio,
                                isHls = false,
                                isDash = false
                            )
                        )
                    }
            }

            if (options.isEmpty()) return@runCatching null

            val sampleUrl = options.firstOrNull()?.videoUrl ?: bestAudioUrl.orEmpty()
            val matchedHeaders = inferClientHeadersForUrl(sampleUrl)
            val defaultIdx = LibreTubeDashHelper.selectOptionIndexForQuality(
                options = options,
                preference = videoQuality,
                autoFallbackTargetHeight = com.example.util.NetworkQualityMonitor.resolveAutoVideoCapHeight()
            )
            ResolvedVideoStream(
                videoId = cleanId,
                options = options,
                defaultOptionIndex = defaultIdx,
                audioOnlyUrl = bestAudioUrl ?: hlsUrl ?: muxedSorted.firstOrNull()?.content,
                audioCodecLabel = audioCodecLabel,
                resolvedVia = if (mpdXml != null) "LibreTube DASH" else "LibreTube Direct",
                requestHeaders = matchedHeaders,
                durationMs = durationMs,
                aspectRatio = detectedAspectRatio,
                isEmbeddedFallback = false
            )
        }.onFailure {
            Log.w(TAG, "LibreTube video extract failed for $cleanId: ${it.message}")
        }.getOrNull()
    }

    fun fetchRelatedTracks(videoIdOrUrl: String): List<Track> {
        ensureInitialized()
        val service = ServiceList.YouTube
        val watchUrl = when {
            videoIdOrUrl.startsWith("http") -> videoIdOrUrl
            else -> "https://www.youtube.com/watch?v=${videoIdOrUrl.removePrefix("yt://")}"
        }
        val streamInfo = StreamInfo.getInfo(service, watchUrl)
        return streamInfo.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toDomainTrack("Radio") }
            .take(15)
    }

    private fun <T> rankStreamsByQuality(
        items: List<T>,
        quality: AudioQualityPreference,
        bitrateSelector: (T) -> Int
    ): List<T> {
        if (items.isEmpty()) return emptyList()
        val effective = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(quality)
        return when (effective) {
            AudioQualityPreference.AUTO -> items.sortedBy { kotlin.math.abs(bitrateSelector(it) - 192) }
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> items.sortedByDescending(bitrateSelector)
            AudioQualityPreference.HIGH -> items.sortedBy { kotlin.math.abs(bitrateSelector(it) - 256) }
            AudioQualityPreference.MEDIUM -> items.sortedBy { kotlin.math.abs(bitrateSelector(it) - 160) }
            AudioQualityPreference.LOW -> items.sortedBy { kotlin.math.abs(bitrateSelector(it) - 96) }
            AudioQualityPreference.ULTRA_LOW -> items.sortedBy {
                val br = bitrateSelector(it)
                if (br >= 32) br else (10_000 + br)
            }
        }
    }
}
