package com.example.data.remote

import com.example.model.Artist
import com.example.model.PipedInstanceInfo
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url

@JsonClass(generateAdapter = true)
data class PipedInstanceDto(
    val name: String? = null,
    @Json(name = "api_url") val apiUrl: String? = null,
    val locations: String? = null,
    @Json(name = "up_to_date") val upToDate: Boolean? = true,
    @Json(name = "uptime_24h") val uptime24h: Double? = 0.0
)

@JsonClass(generateAdapter = true)
data class PipedStreamItemDto(
    val url: String? = null,
    val type: String? = null,
    val title: String? = null,
    val name: String? = null,
    val thumbnail: String? = null,
    val uploaderName: String? = null,
    val uploaderUrl: String? = null,
    val uploaderVerified: Boolean? = false,
    val duration: Long? = 0L,
    val views: Long? = 0L,
    val subscribers: Long? = 0L,
    val videos: Int? = 0,
    val description: String? = null,
    val uploadedDate: String? = null
)

@JsonClass(generateAdapter = true)
data class PipedSearchResponseDto(
    val items: List<PipedStreamItemDto>? = emptyList()
)

@JsonClass(generateAdapter = true)
data class PipedAudioStreamDto(
    val url: String? = null,
    val mimeType: String? = null,
    val codec: String? = null,
    val bitrate: Int? = 0,
    val quality: String? = null,
    val initStart: Long? = -1L,
    val initEnd: Long? = -1L,
    val indexStart: Long? = -1L,
    val indexEnd: Long? = -1L
)

@JsonClass(generateAdapter = true)
data class PipedVideoStreamDto(
    val url: String? = null,
    val mimeType: String? = null,
    val codec: String? = null,
    val bitrate: Int? = 0,
    val quality: String? = null,
    val width: Int? = 0,
    val height: Int? = 0,
    val fps: Int? = 30,
    val videoOnly: Boolean = false,
    val initStart: Long? = -1L,
    val initEnd: Long? = -1L,
    val indexStart: Long? = -1L,
    val indexEnd: Long? = -1L
)

@JsonClass(generateAdapter = true)
data class PipedChapterDto(
    val title: String? = null,
    val image: String? = null,
    val start: Long? = 0L
)

@JsonClass(generateAdapter = true)
data class PipedStreamsResponseDto(
    val title: String? = null,
    val uploader: String? = null,
    val uploaderUrl: String? = null,
    val thumbnailUrl: String? = null,
    val duration: Long? = 0L,
    val hls: String? = null,
    val proxyUrl: String? = null,
    val audioStreams: List<PipedAudioStreamDto>? = emptyList(),
    val videoStreams: List<PipedVideoStreamDto>? = emptyList(),
    val relatedStreams: List<PipedStreamItemDto>? = emptyList(),
    val chapters: List<PipedChapterDto>? = emptyList()
)

@JsonClass(generateAdapter = true)
data class PipedChannelResponseDto(
    val id: String? = null,
    val name: String? = null,
    val avatarUrl: String? = null,
    val bannerUrl: String? = null,
    val description: String? = null,
    val subscriberCount: Long? = 0L,
    val verified: Boolean? = false,
    val relatedStreams: List<PipedStreamItemDto>? = emptyList()
)

@JsonClass(generateAdapter = true)
data class PipedPlaylistResponseDto(
    val name: String? = null,
    val uploader: String? = null,
    val uploaderUrl: String? = null,
    val thumbnailUrl: String? = null,
    val videos: Int? = 0,
    val relatedStreams: List<PipedStreamItemDto>? = emptyList()
)

interface PipedApiService {
    @GET
    suspend fun getPublicInstances(
        @Url url: String = "https://piped-instances.kavin.rocks/"
    ): List<PipedInstanceDto>

    @GET
    suspend fun getTrending(
        @Url url: String,
        @Query("region") region: String = "US"
    ): List<PipedStreamItemDto>

    @GET
    suspend fun search(
        @Url url: String,
        @Query("q") query: String,
        @Query("filter") filter: String = "music_songs"
    ): PipedSearchResponseDto

    @GET
    suspend fun getStreams(@Url url: String): PipedStreamsResponseDto

    @GET
    suspend fun getChannel(@Url url: String): PipedChannelResponseDto

    @GET
    suspend fun getPlaylist(@Url url: String): PipedPlaylistResponseDto
}

fun PipedInstanceDto.toDomain(): PipedInstanceInfo? {
    val api = apiUrl?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return null
    return PipedInstanceInfo(
        name = name?.takeIf { it.isNotBlank() } ?: api.removePrefix("https://"),
        apiUrl = api,
        locations = locations.orEmpty(),
        uptime24h = uptime24h ?: 0.0,
        upToDate = upToDate != false
    )
}

fun extractPipedVideoId(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return when {
        url.contains("v=") -> url.substringAfter("v=").substringBefore("&")
        url.contains("/watch/") -> url.substringAfter("/watch/").substringBefore("?")
        else -> url.trim('/').takeIf { it.isNotBlank() }
    }
}

fun extractPipedId(url: String?): String {
    if (url.isNullOrBlank()) return ""
    return url.substringAfterLast("/").substringBefore("?")
}

fun PipedStreamItemDto.toPipedTrack(): Track? {
    val videoId = extractPipedVideoId(url) ?: return null
    return Track(
        id = videoId,
        title = title?.takeIf { it.isNotBlank() } ?: name ?: "Untitled",
        artistId = extractPipedId(uploaderUrl),
        artistName = uploaderName?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
        artworkUrl = com.example.util.ArtworkUrlHelper.upgrade(thumbnail),
        streamUrl = "piped://$videoId",
        durationSeconds = (duration ?: 0L).toInt().coerceAtLeast(0),
        playCount = (views ?: 0L).coerceAtLeast(0L),
        source = TrackSource.PIPED
    )
}

fun PipedStreamItemDto.toPipedArtist(): Artist? {
    val channelId = extractPipedId(url).takeIf { it.isNotBlank() } ?: return null
    return Artist(
        id = channelId,
        name = name ?: title ?: "Channel",
        avatarUrl = com.example.util.ArtworkUrlHelper.upgrade(thumbnail),
        bio = description.orEmpty(),
        followerCount = (subscribers ?: 0L).coerceAtLeast(0L),
        isVerified = uploaderVerified == true,
        source = TrackSource.PIPED
    )
}

fun PipedStreamItemDto.toPipedPlaylist(): RemotePlaylist? {
    val listId = url?.substringAfter("list=")?.substringBefore("&")
        ?.takeIf { it.isNotBlank() } ?: extractPipedId(url).takeIf { it.isNotBlank() } ?: return null
    return RemotePlaylist(
        id = listId,
        name = name ?: title ?: "Playlist",
        creatorName = uploaderName.orEmpty(),
        creatorId = extractPipedId(uploaderUrl),
        artworkUrl = com.example.util.ArtworkUrlHelper.upgrade(thumbnail),
        trackCount = videos ?: 0,
        source = TrackSource.PIPED
    )
}
