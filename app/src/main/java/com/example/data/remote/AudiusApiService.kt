package com.example.data.remote

import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource
import com.squareup.moshi.Json
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Url

data class AudiusDiscoveryNodesResponse(
    val data: List<String>? = emptyList()
)

data class AudiusListResponse<T>(
    val data: List<T>? = emptyList()
)

data class AudiusSingleResponse<T>(
    val data: T? = null
)

data class AudiusUserDto(
    val id: String? = null,
    val name: String? = null,
    val handle: String? = null,
    val bio: String? = null,
    @Json(name = "follower_count") val followerCount: Long? = 0L,
    @Json(name = "track_count") val trackCount: Int? = 0,
    @Json(name = "is_verified") val isVerified: Boolean? = false,
    @Json(name = "profile_picture") val profilePicture: Map<String, String>? = null,
    @Json(name = "cover_photo") val coverPhoto: Map<String, String>? = null
)

data class AudiusTrackDto(
    val id: String? = null,
    val title: String? = null,
    val duration: Int? = 0,
    val genre: String? = null,
    val mood: String? = null,
    @Json(name = "play_count") val playCount: Long? = 0L,
    @Json(name = "favorite_count") val favoriteCount: Long? = 0L,
    val artwork: Map<String, String>? = null,
    val user: AudiusUserDto? = null,
    @Json(name = "is_streamable") val isStreamable: Boolean? = true
)

data class AudiusPlaylistDto(
    val id: String? = null,
    @Json(name = "playlist_name") val playlistName: String? = null,
    val description: String? = null,
    @Json(name = "is_album") val isAlbum: Boolean? = false,
    val artwork: Map<String, String>? = null,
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
    @Volatile
    private var cachedHost: String? = null

    private const val OFFICIAL_ROUTER = "https://api.audius.co"

    suspend fun resolveBaseUrl(api: AudiusApiService): String {
        cachedHost?.let { return it }
        val discovered = runCatching {
            api.getDiscoveryNodes().data.orEmpty()
                .filter { it.startsWith("https://") }
                .shuffled()
                .firstOrNull()
        }.getOrNull()
        val chosen = (discovered ?: OFFICIAL_ROUTER).trimEnd('/')
        cachedHost = chosen
        return chosen
    }

    fun invalidate() {
        cachedHost = null
    }
}

fun AudiusTrackDto.toDomain(baseHost: String): Track? {
    val trackId = id?.takeIf { it.isNotBlank() } ?: return null
    val art = artwork?.get("480x480") ?: artwork?.get("1000x1000") ?: artwork?.get("150x150")
    return Track(
        id = trackId,
        title = title?.takeIf { it.isNotBlank() } ?: "Untitled Track",
        artistId = user?.id.orEmpty(),
        artistName = user?.name?.takeIf { it.isNotBlank() } ?: "Unknown Artist",
        artistHandle = user?.handle.orEmpty(),
        artworkUrl = art,
        // Use Audius's official global router for 302 redirect to a live healthy Creator Node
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
    val avatar = profilePicture?.get("480x480") ?: profilePicture?.get("150x150")
    val cover = coverPhoto?.get("2000x") ?: coverPhoto?.get("640x")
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
    val art = artwork?.get("480x480") ?: artwork?.get("1000x1000") ?: artwork?.get("150x150")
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
