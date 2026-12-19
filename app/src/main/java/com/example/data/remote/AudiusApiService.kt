package com.example.data.remote

import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource
import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url

@JsonClass(generateAdapter = true)
data class AudiusDiscoveryNodesResponse(
    val data: List<String>? = emptyList()
)

@JsonClass(generateAdapter = true)
data class AudiusListResponse<T>(
    val data: List<T>? = emptyList()
)

@JsonClass(generateAdapter = true)
data class AudiusSingleResponse<T>(
    val data: T? = null
)

@JsonClass(generateAdapter = true)
data class AudiusUserDto(
    val id: String? = null,
    val name: String? = null,
    val handle: String? = null,
    val bio: String? = null,
    @Json(name = "follower_count") val followerCount: Long? = 0L,
    @Json(name = "track_count") val trackCount: Int? = 0,
    @Json(name = "is_verified") val isVerified: Boolean? = false,
    // Typed as Map<String, Any?> because Audius returns both string URLs ("480x480") and array fields ("mirrors")
    @Json(name = "profile_picture") val profilePicture: Map<String, Any?>? = null,
    @Json(name = "cover_photo") val coverPhoto: Map<String, Any?>? = null
)

@JsonClass(generateAdapter = true)
data class AudiusTrackDto(
    val id: String? = null,
    val title: String? = null,
    val duration: Int? = 0,
    val genre: String? = null,
    val mood: String? = null,
    @Json(name = "play_count") val playCount: Long? = 0L,
    @Json(name = "favorite_count") val favoriteCount: Long? = 0L,
    // Typed as Map<String, Any?> to safely ignore Audius's "mirrors": [...] array field
    val artwork: Map<String, Any?>? = null,
    val user: AudiusUserDto? = null,
    @Json(name = "is_streamable") val isStreamable: Boolean? = true
)

@JsonClass(generateAdapter = true)
data class AudiusPlaylistDto(
    val id: String? = null,
    @Json(name = "playlist_name") val playlistName: String? = null,
    val description: String? = null,
    @Json(name = "is_album") val isAlbum: Boolean? = false,
    val artwork: Map<String, Any?>? = null,
    val user: AudiusUserDto? = null,
    @Json(name = "total_play_count") val totalPlayCount: Long? = 0L,
    @Json(name = "track_count") val trackCount: Int? = null,
    val tracks: List<AudiusTrackDto>? = null
)

interface AudiusApiService {
    @GET
    suspend fun getDiscoveryNodes(@Url url: String = "https://api.audius.co"): AudiusDiscoveryNodesResponse

    @GET
    suspend fun getTrendingTracks(
        @Url url: String,
        @Query("genre") genre: String? = null,
        @Query("time") time: String? = null,
        @Query("limit") limit: Int = 30,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusTrackDto>

    @GET
    suspend fun getUndergroundTrending(
        @Url url: String,
        @Query("limit") limit: Int = 20,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusTrackDto>

    @GET
    suspend fun searchTracks(
        @Url url: String,
        @Query("query") query: String,
        @Query("limit") limit: Int = 30,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusTrackDto>

    @GET
    suspend fun searchUsers(
        @Url url: String,
        @Query("query") query: String,
        @Query("limit") limit: Int = 20,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusUserDto>

    @GET
    suspend fun getTrendingPlaylists(
        @Url url: String,
        @Query("time") time: String? = "week",
        @Query("limit") limit: Int = 15,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusPlaylistDto>

    @GET
    suspend fun searchPlaylists(
        @Url url: String,
        @Query("query") query: String,
        @Query("limit") limit: Int = 20,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusPlaylistDto>

    @GET
    suspend fun getUser(
        @Url url: String,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusSingleResponse<AudiusUserDto>

    @GET
    suspend fun getUserTracks(
        @Url url: String,
        @Query("limit") limit: Int = 40,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusTrackDto>

    @GET
    suspend fun getPlaylistTracks(
        @Url url: String,
        @Query("app_name") appName: String = "Sonora"
    ): AudiusListResponse<AudiusTrackDto>
}

object AudiusDiscoveryHost {
    private const val OFFICIAL_ROUTER = "https://api.audius.co"

    suspend fun resolveBaseUrl(api: AudiusApiService): String {
        // Audius's official global router load-balances automatically and stays 99.9% reliable
        return OFFICIAL_ROUTER
    }

    fun invalidate() {
        // No-op since official router is always fresh
    }
}

private fun Map<String, Any?>?.pickImageUrl(vararg keys: String): String? {
    if (this == null) return null
    for (k in keys) {
        val v = this[k] as? String
        if (!v.isNullOrBlank() && v.startsWith("http")) return v
    }
    return values.firstOrNull { it is String && it.startsWith("http") } as? String
}

fun AudiusTrackDto.toDomain(baseHost: String): Track? {
    val trackId = id?.takeIf { it.isNotBlank() } ?: return null
    if (isStreamable == false) return null
    val art = artwork.pickImageUrl("480x480", "1000x1000", "150x150")
    return Track(
        id = trackId,
        title = title?.takeIf { it.isNotBlank() } ?: "Untitled Track",
        artistId = user?.id.orEmpty(),
        artistName = user?.name?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
        artistHandle = user?.handle.orEmpty(),
        artworkUrl = art,
        streamUrl = "https://api.audius.co/v1/tracks/$trackId/stream?app_name=Sonora",
        durationSeconds = duration ?: 0,
        genre = genre.orEmpty(),
        mood = mood.orEmpty(),
        playCount = playCount ?: 0L,
        favoriteCount = favoriteCount ?: 0L,
        isLocal = false,
        source = TrackSource.AUDIUS
    )
}

fun AudiusUserDto.toDomain(): Artist? {
    val userId = id?.takeIf { it.isNotBlank() } ?: return null
    val avatar = profilePicture.pickImageUrl("480x480", "1000x1000", "150x150")
    val cover = coverPhoto.pickImageUrl("2000x", "640x")
    return Artist(
        id = userId,
        name = name?.takeIf { it.isNotBlank() } ?: handle.orEmpty().ifBlank { "Artist" },
        handle = handle.orEmpty(),
        avatarUrl = avatar,
        coverUrl = cover,
        bio = bio.orEmpty(),
        followerCount = followerCount ?: 0L,
        trackCount = trackCount ?: 0,
        isVerified = isVerified == true,
        source = TrackSource.AUDIUS
    )
}

fun AudiusPlaylistDto.toDomain(): RemotePlaylist? {
    val plId = id?.takeIf { it.isNotBlank() } ?: return null
    val art = artwork.pickImageUrl("480x480", "1000x1000", "150x150")
    return RemotePlaylist(
        id = plId,
        name = playlistName?.takeIf { it.isNotBlank() } ?: "Untitled Playlist",
        description = description.orEmpty(),
        creatorName = user?.name.orEmpty().ifBlank { "Curator" },
        creatorId = user?.id.orEmpty(),
        artworkUrl = art,
        trackCount = trackCount ?: tracks?.size ?: 0,
        isAlbum = isAlbum == true,
        source = TrackSource.AUDIUS
    )
}
