package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackChapter
import com.example.model.TrackSource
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
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException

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

        if (url.contains("youtube.com", ignoreCase = true) || url.contains("youtu.be", ignoreCase = true)) {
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
        format: AudioFormatPreference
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
            .filter { !it.content.isNullOrBlank() }

        val formatFiltered = when (format) {
            AudioFormatPreference.M4A -> audioStreams.filter { it.format == MediaFormat.M4A }
            AudioFormatPreference.OPUS -> audioStreams.filter {
                it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.WEBMA
            }
            AudioFormatPreference.AUTO -> audioStreams.filter { it.format == MediaFormat.M4A }
                .ifEmpty {
                    audioStreams.filter {
                        it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.WEBMA
                    }
                }
        }.ifEmpty { audioStreams }

        val chosen = pickStreamByQuality(
            items = formatFiltered,
            quality = quality,
            bitrateSelector = { it.averageBitrate }
        )

        val streamDurationMs = streamInfo.duration.coerceAtLeast(0L) * 1000L
        val matchedHeaders = mapOf(
            "User-Agent" to DEFAULT_BROWSER_UA,
            "Origin" to "https://www.youtube.com",
            "Referer" to "https://www.youtube.com/"
        )

        if (chosen != null && !chosen.content.isNullOrBlank()) {
            val codecLabel = when (chosen.format) {
                MediaFormat.M4A -> "M4A"
                MediaFormat.WEBMA_OPUS -> "Opus"
                MediaFormat.WEBMA -> "WebM"
                else -> chosen.format?.name ?: "Audio"
            }
            return ResolvedAudioStream(
                url = chosen.content,
                resolvedVia = "NewPipe Direct",
                audioCodecLabel = codecLabel,
                bitrateKbps = chosen.averageBitrate.coerceAtLeast(0),
                relatedTracks = relatedTracks,
                chapters = chapters,
                requestHeaders = matchedHeaders,
                durationMs = streamDurationMs
            )
        }

        val hlsUrl = streamInfo.hlsUrl
        if (!hlsUrl.isNullOrBlank()) {
            return ResolvedAudioStream(
                url = hlsUrl,
                resolvedVia = "NewPipe HLS",
                audioCodecLabel = "HLS",
                relatedTracks = relatedTracks,
                chapters = chapters,
                requestHeaders = matchedHeaders,
                durationMs = streamDurationMs
            )
        }

        // Last resort: muxed video+audio stream (ExoPlayer extracts audio seamlessly)
        val fallbackMuxed = streamInfo.videoStreams
            .firstOrNull { !it.content.isNullOrBlank() }
        if (fallbackMuxed != null) {
            return ResolvedAudioStream(
                url = fallbackMuxed.content,
                resolvedVia = "NewPipe Direct",
                audioCodecLabel = "AAC",
                bitrateKbps = 0,
                relatedTracks = relatedTracks,
                chapters = chapters,
                requestHeaders = matchedHeaders,
                durationMs = streamDurationMs
            )
        }

        throw IllegalStateException("No playable audio stream found for this track.")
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

    private fun <T> pickStreamByQuality(
        items: List<T>,
        quality: AudioQualityPreference,
        bitrateSelector: (T) -> Int
    ): T? {
        if (items.isEmpty()) return null
        val sorted = items.sortedBy(bitrateSelector)
        return when (quality) {
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> sorted.lastOrNull()
            AudioQualityPreference.HIGH -> {
                sorted.minByOrNull { kotlin.math.abs(bitrateSelector(it) - 256) } ?: sorted.lastOrNull()
            }
            AudioQualityPreference.MEDIUM -> {
                sorted.minByOrNull { kotlin.math.abs(bitrateSelector(it) - 160) } ?: sorted[sorted.size / 2]
            }
            AudioQualityPreference.LOW -> {
                sorted.minByOrNull { kotlin.math.abs(bitrateSelector(it) - 96) } ?: sorted.firstOrNull()
            }
            AudioQualityPreference.ULTRA_LOW -> {
                sorted.firstOrNull { bitrateSelector(it) >= 32 } ?: sorted.firstOrNull()
            }
        }
    }
}
