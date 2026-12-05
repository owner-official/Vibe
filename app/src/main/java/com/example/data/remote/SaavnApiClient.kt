package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.AudioQualityPreference
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

private const val SAAVN_TAG = "SaavnApiClient"

/**
 * Free, zero-API-key JioSaavn REST API client (saavn.sumit.co + fallback mirrors)
 * returning full-length 320kbps AAC/MP4 mainstream songs, playlists, and artists
 * with zero bot-checks or datacenter IP restrictions.
 */
object SaavnApiClient {

    private val mirrors = listOf(
        "https://saavn.sumit.co/api",
        "https://saavn.dev/api",
        "https://jiosaavn-api-privatecvc2.vercel.app/api"
    )

    @Volatile
    private var preferredMirrorIndex = 0

    private fun getJson(pathAndQuery: String): JSONObject? {
        val orderedMirrors = mirrors.indices.map { offset ->
            val idx = (preferredMirrorIndex + offset) % mirrors.size
            idx to mirrors[idx]
        }
        for ((idx, base) in orderedMirrors) {
            val result = runCatching {
                val req = Request.Builder()
                    .url("$base$pathAndQuery")
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36")
                    .header("Accept", "application/json")
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank() || !body.trimStart().startsWith("{")) return@use null
                    val json = JSONObject(body)
                    if (json.has("data")) json else null
                }
            }.onFailure {
                Log.d(SAAVN_TAG, "Mirror $base failed for $pathAndQuery: ${it.message}")
            }.getOrNull()

            if (result != null) {
                preferredMirrorIndex = idx
                return result
            }
        }
        return null
    }

    fun fetchTrendingTracks(
        genre: String?,
        time: String?,
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): List<Track> {
        val cleanGenre = genre?.takeIf { it != "All" && it.isNotBlank() }
        val query = when {
            cleanGenre != null && time == "month" -> "$cleanGenre top hits"
            cleanGenre != null && time == "allTime" -> "best $cleanGenre songs"
            cleanGenre != null -> "$cleanGenre music"
            time == "month" -> "top trending english hindi hits"
            time == "allTime" -> "most played hit songs"
            else -> "trending top songs 2025"
        }
        return searchTracks(query, cleanGenre ?: "Trending", quality)
    }

    fun fetchUndergroundTracks(quality: AudioQualityPreference = AudioQualityPreference.HIGH): List<Track> {
        return searchTracks("indie chill synthwave lofi", "Underground", quality)
    }

    fun fetchTrendingPlaylists(): List<RemotePlaylist> {
        return searchPlaylists("top hits")
    }

    fun searchTracks(
        query: String,
        genreLabel: String = "",
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): List<Track> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "trending hits" }, "UTF-8")
        val json = getJson("/search/songs?query=$encoded&page=0&limit=30") ?: return emptyList()
        val data = json.optJSONObject("data") ?: return emptyList()
        val results = data.optJSONArray("results") ?: return emptyList()
        return parseSongArray(results, genreLabel, quality)
    }

    fun searchArtists(query: String): List<Artist> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "top artists" }, "UTF-8")
        val json = getJson("/search/artists?query=$encoded&page=0&limit=20") ?: return emptyList()
        val results = json.optJSONObject("data")?.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<Artist>()
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = decodeHtml(obj.optString("name").ifBlank { obj.optString("title") }).ifBlank { "Artist" }
            val image = pickBestUrl(obj.optJSONArray("image"))
            out.add(
                Artist(
                    id = id,
                    name = name,
                    handle = obj.optString("role").ifBlank { "Artist" },
                    avatarUrl = image,
                    bio = obj.optString("description").ifBlank { "Verified artist on JioSaavn HD" },
                    isVerified = obj.optBoolean("isVerified", true),
                    source = TrackSource.SAAVN_HD
                )
            )
        }
        return out
    }

    fun searchPlaylists(query: String): List<RemotePlaylist> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "top hits" }, "UTF-8")
        val json = getJson("/search/playlists?query=$encoded&page=0&limit=20") ?: return emptyList()
        val results = json.optJSONObject("data")?.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<RemotePlaylist>()
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = decodeHtml(obj.optString("name").ifBlank { obj.optString("title") }).ifBlank { "Playlist" }
            val art = pickBestUrl(obj.optJSONArray("image"))
            val count = obj.optInt("songCount", obj.optString("songCount").toIntOrNull() ?: 0)
            out.add(
                RemotePlaylist(
                    id = id,
                    name = name,
                    creatorName = obj.optString("language").replaceFirstChar { it.uppercase() }.ifBlank { "Saavn Editorial" },
                    artworkUrl = art,
                    trackCount = count,
                    isAlbum = false,
                    source = TrackSource.SAAVN_HD
                )
            )
        }
        return out
    }

    fun fetchArtistDetail(
        artistId: String,
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): Pair<Artist, List<Track>> {
        val cleanId = artistId.trim()
        val json = getJson("/artists?id=${URLEncoder.encode(cleanId, "UTF-8")}")
            ?: throw IllegalStateException("Could not load artist details.")
        val data = json.optJSONObject("data")
            ?: throw IllegalStateException("Artist data unavailable.")

        val name = decodeHtml(data.optString("name")).ifBlank { "Artist" }
        val avatar = pickBestUrl(data.optJSONArray("image"))
        val followers = data.optLong("followerCount", data.optString("followerCount").toLongOrNull() ?: 0L)
        val bioArr = data.optJSONArray("bio")
        val bio = if (bioArr != null && bioArr.length() > 0) {
            (0 until bioArr.length()).mapNotNull { idx ->
                bioArr.optJSONObject(idx)?.optString("text")?.takeIf { it.isNotBlank() }
            }.joinToString("\n\n").let(::decodeHtml)
        } else {
            decodeHtml(data.optString("bio"))
        }
        val topSongsArr = data.optJSONArray("topSongs") ?: JSONArray()
        val tracks = parseSongArray(topSongsArr, "", quality)
            .ifEmpty { searchTracks(name, "", quality) }

        val artist = Artist(
            id = data.optString("id").ifBlank { cleanId },
            name = name,
            avatarUrl = avatar,
            coverUrl = avatar,
            bio = bio,
            followerCount = followers,
            trackCount = tracks.size,
            isVerified = data.optBoolean("isVerified", true),
            source = TrackSource.SAAVN_HD
        )
        return artist to tracks
    }

    fun fetchPlaylistTracks(
        playlistId: String,
        quality: AudioQualityPreference = AudioQualityPreference.VERY_HIGH
    ): List<Track> {
        val cleanId = playlistId.trim()
        val json = getJson("/playlists?id=${URLEncoder.encode(cleanId, "UTF-8")}&limit=50")
            ?: throw IllegalStateException("Could not load playlist.")
        val data = json.optJSONObject("data") ?: return emptyList()
        val songs = data.optJSONArray("songs") ?: return emptyList()
        return parseSongArray(songs, "", quality)
    }

    /**
     * Dynamically fetches the exact requested bitrate URL for a JioSaavn song ID
     * when the user changes audio quality settings on the fly.
     */
    fun fetchStreamUrlForSong(
        rawTrackId: String,
        quality: AudioQualityPreference
    ): Pair<String, Int>? {
        val cleanId = rawTrackId.removePrefix("sv_").trim()
        if (cleanId.isBlank()) return null
        val json = getJson("/songs/${URLEncoder.encode(cleanId, "UTF-8")}") ?: return null
        val dataArr = json.optJSONArray("data")
        val songObj = dataArr?.optJSONObject(0) ?: json.optJSONObject("data") ?: return null
        return pickDownloadUrlWithBitrate(songObj.optJSONArray("downloadUrl"), quality)
    }

    fun parseSongArray(
        arr: JSONArray,
        genreLabel: String,
        quality: AudioQualityPreference
    ): List<Track> {
        val out = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val track = parseSongObject(item, genreLabel, quality)
            if (track != null) out.add(track)
        }
        return out
    }

    fun parseSongObject(
        item: JSONObject,
        genreLabel: String = "",
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): Track? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        val streamUrl = pickDownloadUrl(item.optJSONArray("downloadUrl"), quality) ?: return null
        val rawTitle = item.optString("name").ifBlank { item.optString("title") }
        val title = decodeHtml(rawTitle).ifBlank { "Untitled Track" }

        // Handle both v4 (artists.primary array) and v3 (primaryArtists string)
        var artistId = ""
        var artistName = ""
        val primaryArr = item.optJSONObject("artists")?.optJSONArray("primary")
        if (primaryArr != null && primaryArr.length() > 0) {
            val names = mutableListOf<String>()
            for (j in 0 until primaryArr.length()) {
                val a = primaryArr.optJSONObject(j) ?: continue
                if (artistId.isBlank()) artistId = a.optString("id")
                val n = decodeHtml(a.optString("name"))
                if (n.isNotBlank()) names.add(n)
            }
            artistName = names.joinToString(", ")
        }
        if (artistName.isBlank()) {
            artistName = decodeHtml(item.optString("primaryArtists").ifBlank { item.optString("artist") })
                .ifBlank { "Unknown Artist" }
        }
        if (artistId.isBlank()) {
            artistId = item.optString("primaryArtistsId").substringBefore(",").trim()
        }

        val artwork = pickBestUrl(item.optJSONArray("image"))
        val duration = item.optInt("duration", item.optString("duration").toIntOrNull() ?: 0)
        val playCount = item.optLong("playCount", item.optString("playCount").toLongOrNull() ?: 0L)
        val labelGenre = genreLabel.ifBlank {
            item.optString("language").replaceFirstChar { it.uppercase() }
        }

        return Track(
            id = "sv_$id",
            title = title,
            artistId = artistId,
            artistName = artistName,
            artworkUrl = artwork,
            streamUrl = streamUrl,
            durationSeconds = duration.coerceAtLeast(0),
            genre = labelGenre,
            playCount = playCount.coerceAtLeast(0L),
            isLocal = false,
            source = TrackSource.SAAVN_HD
        )
    }

    fun pickDownloadUrl(
        downloadUrls: JSONArray?,
        quality: AudioQualityPreference
    ): String? = pickDownloadUrlWithBitrate(downloadUrls, quality)?.first

    fun pickDownloadUrlWithBitrate(
        downloadUrls: JSONArray?,
        quality: AudioQualityPreference
    ): Pair<String, Int>? {
        if (downloadUrls == null || downloadUrls.length() == 0) return null
        val candidates = mutableListOf<Pair<Int, String>>()
        for (i in 0 until downloadUrls.length()) {
            val obj = downloadUrls.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url").ifBlank { obj.optString("link") }
            val url = ensureHttps(rawUrl) ?: continue
            val kbps = obj.optString("quality").filter { it.isDigit() }.toIntOrNull() ?: 160
            candidates.add(kbps to url)
        }
        if (candidates.isEmpty()) return null
        val sorted = candidates.sortedBy { it.first }
        val picked = when (quality) {
            AudioQualityPreference.LOSSLESS,
            AudioQualityPreference.VERY_HIGH -> sorted.last()
            AudioQualityPreference.HIGH -> sorted.minByOrNull { abs(it.first - 256) } ?: sorted.last()
            AudioQualityPreference.MEDIUM -> sorted.minByOrNull { abs(it.first - 160) } ?: sorted[sorted.size / 2]
            AudioQualityPreference.LOW -> sorted.minByOrNull { abs(it.first - 96) } ?: sorted.first()
            AudioQualityPreference.ULTRA_LOW -> sorted.minByOrNull { abs(it.first - 48) } ?: sorted.first()
        }
        return picked.second to picked.first
    }

    private fun pickBestUrl(images: JSONArray?): String? {
        if (images == null || images.length() == 0) return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until images.length()) {
            val obj = images.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url").ifBlank { obj.optString("link") }
            val url = ensureHttps(rawUrl) ?: continue
            val w = obj.optString("quality").substringBefore("x").toIntOrNull() ?: (i * 100)
            if (w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun ensureHttps(raw: String): String? {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("http://") -> "https://" + trimmed.removePrefix("http://")
            else -> null
        }
    }

    private fun decodeHtml(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }
}
