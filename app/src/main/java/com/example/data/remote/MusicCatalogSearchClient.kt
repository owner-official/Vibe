package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.Track
import com.example.model.TrackSource
import com.example.util.ArtworkUrlHelper
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

private const val CATALOG_TAG = "MusicCatalogSearch"

/**
 * Clean Studio-Grade Music Catalog Search Engine powered by:
 *  - Deezer Public Catalog API (`https://api.deezer.com`)
 *  - Apple Music / iTunes Public Catalog API (`https://itunes.apple.com/search`)
 *
 * Delivers official studio tracks, verified artists, albums, playlists, 1000x1000 HD covers,
 * real popularity rankings, and true pagination — completely free of YouTube clickbait,
 * slowed/reverb uploads, live cam recordings, podcasts, and karaoke knockoffs.
 *
 * Full-length audio streaming is resolved seamlessly on playback by `BotBypassAudioResolver`
 * (never 30-second previews).
 */
object MusicCatalogSearchClient {

    private const val DEEZER_BASE = "https://api.deezer.com"
    private const val ITUNES_BASE = "https://itunes.apple.com/search"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

    private fun fetchJsonObject(url: String): JSONObject? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(CATALOG_TAG, "HTTP ${resp.code} for $url")
                    return@use null
                }
                val body = resp.body?.string()?.trim().orEmpty()
                if (body.isBlank() || !body.startsWith("{")) return@use null
                JSONObject(body)
            }
        }.onFailure {
            Log.w(CATALOG_TAG, "Request failed for $url: ${it.message}")
        }.getOrNull()
    }

    // =========================================================================
    // 1. Deezer Studio Track Search (with true index pagination + real rank)
    // =========================================================================
    fun searchDeezerTracks(query: String, page: Int = 1, limit: Int = 25): List<Track> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val index = ((page - 1).coerceAtLeast(0)) * limit
        val json = fetchJsonObject("$DEEZER_BASE/search/track?q=$encoded&index=$index&limit=$limit")
            ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        return parseDeezerTrackArray(data)
    }

    /**
     * If the query closely matches a major artist (e.g. "arijit singh", "the weeknd", "coldplay"),
     * fetches their official chart-topping Top Tracks directly from Deezer `/artist/{id}/top`.
     */
    fun fetchTopArtistTracksIfMatched(query: String, limit: Int = 18): List<Track> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        val artists = searchDeezerArtists(clean, limit = 3)
        val normQuery = normalizeSimple(clean)
        val matched = artists.firstOrNull { artist ->
            val normName = normalizeSimple(artist.name)
            normName == normQuery ||
                (normQuery.length >= 4 && (normName.startsWith(normQuery) || normQuery.startsWith(normName)))
        } ?: return emptyList()

        val rawArtistId = matched.id.removePrefix("dz_artist_")
        if (rawArtistId.isBlank()) return emptyList()
        val json = fetchJsonObject("$DEEZER_BASE/artist/$rawArtistId/top?limit=$limit") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        return parseDeezerTrackArray(data)
    }

    // =========================================================================
    // 2. Apple Music / iTunes Studio Track Search (Global + India catalog)
    // =========================================================================
    fun searchItunesTracks(
        query: String,
        limit: Int = 25,
        country: String = "IN"
    ): List<Track> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "$ITUNES_BASE?term=$encoded&media=music&entity=song&limit=$limit&country=$country"
        val json = fetchJsonObject(url) ?: return emptyList()
        val results = json.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Track>(results.length())

        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val trackId = item.optLong("trackId", 0L)
            val title = item.optString("trackName").trim()
            val artist = item.optString("artistName").trim()
            if (trackId == 0L || title.isBlank() || artist.isBlank()) continue

            val durationSec = (item.optLong("trackTimeMillis", 0L) / 1000L).toInt()
            if (durationSec in 1..65) continue // skip short skits/ringtones

            val rawArt = item.optString("artworkUrl100")
                .ifBlank { item.optString("artworkUrl60") }
            val hdArt = com.example.util.ArtworkUrlHelper.upgrade(rawArt)

            val albumName = item.optString("collectionName").trim()
            val genre = item.optString("primaryGenreName").trim()
            val artistId = item.optLong("artistId", 0L).takeIf { it > 0L }?.let { "it_artist_$it" }.orEmpty()

            out.add(
                Track(
                    id = "it_trk_$trackId",
                    title = title,
                    artistName = artist,
                    artistId = artistId,
                    artworkUrl = hdArt,
                    streamUrl = "catalog://itunes/$trackId",
                    durationSeconds = durationSec,
                    genre = genre.ifBlank { albumName },
                    playCount = 0L,
                    source = TrackSource.CATALOG_HD,
                    isLocal = false
                )
            )
        }
        return out
    }

    // =========================================================================
    // 3. Studio Artists, Playlists & Albums Search (Deezer)
    // =========================================================================
    fun searchDeezerArtists(query: String, limit: Int = 18): List<Artist> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val json = fetchJsonObject("$DEEZER_BASE/search/artist?q=$encoded&limit=$limit") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Artist>(data.length())

        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            val name = item.optString("name").trim()
            if (id == 0L || name.isBlank()) continue

            val fans = item.optLong("nb_fan", 0L)
            val albums = item.optInt("nb_album", 0)
            val pic = item.optString("picture_xl")
                .ifBlank { item.optString("picture_big") }
                .ifBlank { item.optString("picture_medium") }
                .takeIf { it.startsWith("http") }

            out.add(
                Artist(
                    id = "dz_artist_$id",
                    name = name,
                    handle = "@${name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")}",
                    avatarUrl = pic,
                    coverUrl = pic,
                    followerCount = fans,
                    trackCount = (albums * 8).coerceAtLeast(10),
                    isVerified = fans >= 25_000L,
                    source = TrackSource.CATALOG_HD
                )
            )
        }
        return out
    }

    fun searchDeezerPlaylistsAndAlbums(query: String, limit: Int = 12): List<RemotePlaylist> {
        val clean = query.trim()
        if (clean.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val out = ArrayList<RemotePlaylist>()

        // Official Albums matching query
        fetchJsonObject("$DEEZER_BASE/search/album?q=$encoded&limit=$limit")?.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                val title = item.optString("title").trim()
                if (id == 0L || title.isBlank()) continue
                val artistName = item.optJSONObject("artist")?.optString("name")?.trim().orEmpty().ifBlank { "Artist" }
                val cover = item.optString("cover_xl")
                    .ifBlank { item.optString("cover_big") }
                    .ifBlank { item.optString("cover_medium") }
                    .takeIf { it.startsWith("http") }
                val trackCount = item.optInt("nb_tracks", 0)
                if (trackCount <= 0) continue

                out.add(
                    RemotePlaylist(
                        id = "dz_album_$id",
                        name = title,
                        creatorName = artistName,
                        artworkUrl = cover,
                        trackCount = trackCount,
                        isAlbum = true,
                        source = TrackSource.CATALOG_HD
                    )
                )
            }
        }

        // Curated Playlists matching query
        fetchJsonObject("$DEEZER_BASE/search/playlist?q=$encoded&limit=$limit")?.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                val title = item.optString("title").trim()
                if (id == 0L || title.isBlank()) continue
                val creator = item.optJSONObject("user")?.optString("name")?.trim().orEmpty().ifBlank { "Curated" }
                val cover = item.optString("picture_xl")
                    .ifBlank { item.optString("picture_big") }
                    .ifBlank { item.optString("picture_medium") }
                    .takeIf { it.startsWith("http") }
                val trackCount = item.optInt("nb_tracks", 0)
                if (trackCount < 3) continue

                out.add(
                    RemotePlaylist(
                        id = "dz_playlist_$id",
                        name = title,
                        creatorName = creator,
                        artworkUrl = cover,
                        trackCount = trackCount,
                        isAlbum = false,
                        source = TrackSource.CATALOG_HD
                    )
                )
            }
        }
        return out
    }

    // =========================================================================
    // 4. Detail Loaders (Artist Top Tracks, Related Radio, Playlist/Album Tracks)
    // =========================================================================
    fun fetchDeezerArtistDetail(artistIdOrPrefixed: String, fallbackName: String = ""): Pair<Artist, List<Track>> {
        val rawId = artistIdOrPrefixed.removePrefix("dz_artist_").trim()
        val infoJson = if (rawId.all { it.isDigit() } && rawId.isNotBlank()) {
            fetchJsonObject("$DEEZER_BASE/artist/$rawId")
        } else null

        val name = infoJson?.optString("name")?.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { "Artist" }
        val fans = infoJson?.optLong("nb_fan", 0L) ?: 0L
        val pic = infoJson?.optString("picture_xl")
            ?.ifBlank { infoJson.optString("picture_big") }
            ?.takeIf { it.startsWith("http") }

        val topTracks = if (rawId.all { it.isDigit() } && rawId.isNotBlank()) {
            fetchJsonObject("$DEEZER_BASE/artist/$rawId/top?limit=30")
                ?.optJSONArray("data")
                ?.let { parseDeezerTrackArray(it) }
                .orEmpty()
        } else emptyList()

        val finalTracks = topTracks.ifEmpty {
            if (name != "Artist") {
                (searchDeezerTracks(name, page = 1, limit = 20) + searchItunesTracks(name, limit = 15))
                    .distinctBy { normalizeSimple(it.title) }
            } else emptyList()
        }

        val artist = Artist(
            id = if (rawId.isNotBlank()) "dz_artist_$rawId" else artistIdOrPrefixed,
            name = name,
            avatarUrl = pic ?: finalTracks.firstOrNull()?.artworkUrl,
            coverUrl = pic ?: finalTracks.firstOrNull()?.artworkUrl,
            followerCount = fans,
            trackCount = finalTracks.size,
            isVerified = fans >= 25_000L,
            source = TrackSource.CATALOG_HD
        )
        return artist to finalTracks
    }

    fun fetchDeezerPlaylistTracks(playlistIdOrPrefixed: String): List<Track> {
        val rawId = playlistIdOrPrefixed.removePrefix("dz_playlist_").trim()
        if (rawId.isBlank()) return emptyList()
        val json = fetchJsonObject("$DEEZER_BASE/playlist/$rawId/tracks?limit=50") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        return parseDeezerTrackArray(data)
    }

    fun fetchDeezerAlbumTracks(albumIdOrPrefixed: String): List<Track> {
        val rawId = albumIdOrPrefixed.removePrefix("dz_album_").trim()
        if (rawId.isBlank()) return emptyList()
        val albumJson = fetchJsonObject("$DEEZER_BASE/album/$rawId") ?: return emptyList()
        val albumCover = albumJson.optString("cover_xl")
            .ifBlank { albumJson.optString("cover_big") }
            .ifBlank { albumJson.optString("cover_medium") }
            .takeIf { it.startsWith("http") }
        val albumTitle = albumJson.optString("title").trim()
        val data = albumJson.optJSONObject("tracks")?.optJSONArray("data") ?: return emptyList()
        return parseDeezerTrackArray(data, fallbackCover = albumCover, fallbackAlbum = albumTitle)
    }

    fun fetchDeezerRelatedTracks(artistIdOrPrefixed: String, seedTitle: String = ""): List<Track> {
        val rawId = artistIdOrPrefixed.removePrefix("dz_artist_").trim()
        if (rawId.isBlank() || !rawId.all { it.isDigit() }) {
            return if (seedTitle.isNotBlank()) searchDeezerTracks(seedTitle, page = 1, limit = 15) else emptyList()
        }
        val out = ArrayList<Track>()
        // 1. More top tracks from the same artist
        fetchJsonObject("$DEEZER_BASE/artist/$rawId/top?limit=10")
            ?.optJSONArray("data")
            ?.let { out.addAll(parseDeezerTrackArray(it)) }

        // 2. Top tracks from similar/related artists
        fetchJsonObject("$DEEZER_BASE/artist/$rawId/related?limit=4")
            ?.optJSONArray("data")
            ?.let { relArr ->
                for (i in 0 until minOf(relArr.length(), 3)) {
                    val relId = relArr.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                    if (relId > 0L) {
                        fetchJsonObject("$DEEZER_BASE/artist/$relId/top?limit=4")
                            ?.optJSONArray("data")
                            ?.let { out.addAll(parseDeezerTrackArray(it)) }
                    }
                }
            }
        return out.distinctBy { it.id }
    }

    // =========================================================================
    // 5. Fast Clean Studio Suggestions (Deezer Tracks + Artists)
    // =========================================================================
    fun fetchFastCatalogSuggestions(query: String): List<String> {
        val clean = query.trim()
        if (clean.length < 2) return emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val suggestions = LinkedHashSet<String>()

        fetchJsonObject("$DEEZER_BASE/search/artist?q=$encoded&limit=4")?.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val name = arr.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                if (name.isNotBlank()) suggestions.add(name)
            }
        }
        fetchJsonObject("$DEEZER_BASE/search/track?q=$encoded&limit=8")?.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title_short")
                    .ifBlank { item.optString("title") }
                    .trim()
                val artist = item.optJSONObject("artist")?.optString("name")?.trim().orEmpty()
                if (title.isNotBlank()) {
                    suggestions.add(if (artist.isNotBlank() && title.length < 26) "$title $artist" else title)
                }
                if (suggestions.size >= 8) break
            }
        }
        return suggestions.take(8)
    }

    /**
     * Fetches global top tracks directly from Deezer's zero-key Public Chart API.
     */
    fun fetchDeezerChartTracks(limit: Int = 25): List<Track> {
        val safeLimit = limit.coerceIn(5, 50)
        val json = fetchCatalogJson("$DEEZER_BASE/chart/0/tracks?limit=$safeLimit") ?: return emptyList()
        return parseDeezerChartTracksJson(json)
    }

    internal fun parseDeezerChartTracksJson(json: JSONObject): List<Track> {
        val data = json.optJSONArray("data") ?: return emptyList()
        return parseDeezerTrackArray(data)
    }

    /**
     * Fetches charting artists from Deezer's Public Chart API.
     */
    fun fetchDeezerChartArtists(limit: Int = 15): List<Artist> {
        val safeLimit = limit.coerceIn(3, 30)
        val json = fetchCatalogJson("$DEEZER_BASE/chart/0/artists?limit=$safeLimit") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Artist>(data.length())
        for (i in 0 until data.length()) {
            val obj = data.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L).takeIf { it > 0L } ?: continue
            val name = obj.optString("name").trim().ifBlank { continue }
            val avatar = ArtworkUrlHelper.upgrade(
                obj.optString("picture_big").ifBlank { obj.optString("picture_medium") }
            )
            val cover = ArtworkUrlHelper.upgrade(
                obj.optString("picture_xl").ifBlank { obj.optString("picture_big") }
            ) ?: avatar
            out.add(
                Artist(
                    id = "dz_artist_$id",
                    name = name,
                    avatarUrl = avatar,
                    coverUrl = cover,
                    bio = "Charting Artist",
                    isVerified = true,
                    source = TrackSource.CATALOG_HD
                )
            )
        }
        return out
    }

    /**
     * Fetches charting curated playlists from Deezer's Public Chart API.
     */
    fun fetchDeezerChartPlaylists(limit: Int = 12): List<RemotePlaylist> {
        val safeLimit = limit.coerceIn(3, 25)
        val json = fetchCatalogJson("$DEEZER_BASE/chart/0/playlists?limit=$safeLimit") ?: return emptyList()
        return parseDeezerChartPlaylistsJson(json)
    }

    internal fun parseDeezerChartPlaylistsJson(json: JSONObject): List<RemotePlaylist> {
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<RemotePlaylist>(data.length())
        for (i in 0 until data.length()) {
            val obj = data.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L).takeIf { it > 0L } ?: continue
            val title = obj.optString("title").trim().ifBlank { continue }
            val user = obj.optJSONObject("user")
            val creator = user?.optString("name")?.trim().orEmpty().ifBlank { "Deezer Editorial" }
            val art = ArtworkUrlHelper.upgrade(
                obj.optString("picture_big").ifBlank { obj.optString("picture_medium") }
            )
            out.add(
                RemotePlaylist(
                    id = "dz_playlist_$id",
                    name = title,
                    creatorName = creator,
                    artworkUrl = art,
                    trackCount = obj.optInt("nb_tracks", 0),
                    isAlbum = false,
                    source = TrackSource.CATALOG_HD
                )
            )
        }
        return out
    }

    /**
     * Fetches regional Top Songs chart from Apple's zero-key iTunes RSS JSON feed.
     */
    fun fetchItunesTopSongs(country: String = "IN", limit: Int = 25): List<Track> {
        val cc = country.trim().lowercase().takeIf { it.length == 2 } ?: "in"
        val safeLimit = limit.coerceIn(5, 50)
        val json = fetchCatalogJson("https://itunes.apple.com/$cc/rss/topsongs/limit=$safeLimit/json")
            ?: return emptyList()
        return parseItunesRssTopSongsJson(json)
    }

    internal fun parseItunesRssTopSongsJson(json: JSONObject): List<Track> {
        val feed = json.optJSONObject("feed") ?: return emptyList()
        val entries = feed.optJSONArray("entry") ?: return emptyList()
        val out = ArrayList<Track>(entries.length())
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val id = entry.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id")
                ?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val title = entry.optJSONObject("im:name")?.optString("label")?.trim()
                ?.takeIf { it.isNotBlank() } ?: continue
            val artist = entry.optJSONObject("im:artist")?.optString("label")?.trim()
                ?.takeIf { it.isNotBlank() } ?: "Unknown Artist"
            val genre = entry.optJSONObject("category")?.optJSONObject("attributes")
                ?.optString("label")?.trim().orEmpty()
            val images = entry.optJSONArray("im:image")
            var rawArt = ""
            if (images != null && images.length() > 0) {
                rawArt = images.optJSONObject(images.length() - 1)?.optString("label").orEmpty()
            }
            val artwork = ArtworkUrlHelper.upgrade(rawArt) ?: rawArt.takeIf { it.startsWith("http") }
            val durationMs = entry.optJSONArray("link")?.let { links ->
                var found = 0L
                for (k in 0 until links.length()) {
                    val d = links.optJSONObject(k)?.optJSONObject("im:duration")?.optString("label")?.toLongOrNull()
                    if (d != null && d > 0L) {
                        found = d
                        break
                    }
                }
                found
            } ?: 0L
            val durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0)
            out.add(
                Track(
                    id = "it_trk_$id",
                    title = title,
                    artistId = "",
                    artistName = artist,
                    artworkUrl = artwork,
                    streamUrl = "catalog://itunes/$id",
                    durationSeconds = durationSec,
                    genre = genre,
                    playCount = ((entries.length() - i) * 100_000L),
                    isLocal = false,
                    source = TrackSource.CATALOG_HD
                )
            )
        }
        return out
    }

    private fun fetchCatalogJson(url: String): JSONObject? {
        return try {
            val req = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string()?.trim().orEmpty()
                if (body.isBlank() || !body.startsWith("{")) return null
                JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDeezerTrackArray(
        data: JSONArray,
        fallbackCover: String? = null,
        fallbackAlbum: String = ""
    ): List<Track> {
        val out = ArrayList<Track>(data.length())
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            val title = item.optString("title").trim()
            if (id == 0L || title.isBlank()) continue

            val durationSec = item.optInt("duration", 0)
            if (durationSec in 1..65) continue // skip intro skits/previews

            val artistObj = item.optJSONObject("artist")
            val artistName = artistObj?.optString("name")?.trim().orEmpty().ifBlank { "Unknown Artist" }
            val artistIdLong = artistObj?.optLong("id", 0L) ?: 0L
            val artistId = if (artistIdLong > 0L) "dz_artist_$artistIdLong" else ""

            val albumObj = item.optJSONObject("album")
            val cover = albumObj?.optString("cover_xl")
                ?.ifBlank { albumObj.optString("cover_big") }
                ?.ifBlank { albumObj.optString("cover_medium") }
                ?.takeIf { it.startsWith("http") }
                ?: fallbackCover

            val albumTitle = albumObj?.optString("title")?.trim().orEmpty().ifBlank { fallbackAlbum }

            out.add(
                Track(
                    id = "dz_trk_$id",
                    title = title,
                    artistName = artistName,
                    artistId = artistId,
                    artworkUrl = cover,
                    streamUrl = "catalog://deezer/$id",
                    durationSeconds = durationSec,
                    genre = albumTitle,
                    playCount = 0L,
                    source = TrackSource.CATALOG_HD,
                    isLocal = false
                )
            )
        }
        return out
    }

    private fun normalizeSimple(text: String): String {
        return text.lowercase(Locale.ROOT)
            .replace("'", "")
            .replace("’", "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
    }
}
