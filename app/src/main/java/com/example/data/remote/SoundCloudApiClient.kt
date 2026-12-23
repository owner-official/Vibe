package com.example.data.remote

import android.util.Log
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import com.example.model.TrackSource
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

private const val SC_TAG = "SoundCloudApiClient"

/**
 * Zero-Key Public SoundCloud v2 API Client.
 *
 * - Automatically extracts & caches the public web `client_id` from SoundCloud's JS bundles
 *   (no API key, OAuth login, or user credentials needed) and self-heals on HTTP 401/403.
 * - Filters out Go+ 30-second preview snippets (`snipped == true`) so only full-length tracks surface.
 * - Caches per-track transcodings & `track_authorization` tokens in a bounded LRU map so tapping
 *   play resolves the direct progressive MP3 / HLS CDN URL in ~80–150ms.
 */
object SoundCloudApiClient {

    private const val API_V2 = "https://api-v2.soundcloud.com"
    private const val WEB_ORIGIN = "https://soundcloud.com"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"
    private const val FALLBACK_CLIENT_ID = "9jZvetLfDs6An08euQgJ0lYlHkKdGFzV"
    private const val CLIENT_ID_TTL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_META_CACHE = 180

    private val clientIdLock = Any()
    @Volatile
    private var cachedClientId: String? = null
    @Volatile
    private var cachedClientIdAtMs: Long = 0L

    private val scriptSrcRegex = Regex("""<script[^>]+src=["'](https://[^"']+\.js)["']""", RegexOption.IGNORE_CASE)
    private val clientIdRegex = Regex("""client_id\s*:\s*["']([0-9a-zA-Z]{32})["']""")

    private data class ScTranscoding(
        val url: String,
        val protocol: String,
        val mimeType: String,
        val preset: String,
        val quality: String,
        val snipped: Boolean
    )

    private data class CachedScTrackMeta(
        val trackAuth: String,
        val transcodings: List<ScTranscoding>,
        val durationMs: Long,
        val cachedAtMs: Long = System.currentTimeMillis()
    )

    private val trackMetaCache = ConcurrentHashMap<String, CachedScTrackMeta>()

    fun clearTransientCache() {
        trackMetaCache.clear()
    }

    private fun trimMetaCacheIfNeeded() {
        if (trackMetaCache.size <= MAX_META_CACHE) return
        val cutoff = System.currentTimeMillis() - (20 * 60 * 1000L)
        trackMetaCache.entries.removeIf { it.value.cachedAtMs < cutoff }
        while (trackMetaCache.size > MAX_META_CACHE) {
            val oldest = trackMetaCache.entries.minByOrNull { it.value.cachedAtMs }?.key ?: break
            trackMetaCache.remove(oldest)
        }
    }

    fun extractTrackId(track: Track): String {
        return when {
            track.streamUrl.startsWith("sc://") -> track.streamUrl.removePrefix("sc://").trim()
            track.id.startsWith("sc_") -> track.id.removePrefix("sc_").trim()
            else -> ""
        }
    }

    private fun encodeParam(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun ensureClientId(forceRefresh: Boolean = false): String {
        val now = System.currentTimeMillis()
        val existing = cachedClientId
        if (!forceRefresh && !existing.isNullOrBlank() && (now - cachedClientIdAtMs) < CLIENT_ID_TTL_MS) {
            return existing
        }
        synchronized(clientIdLock) {
            val doubleCheck = cachedClientId
            if (!forceRefresh && !doubleCheck.isNullOrBlank() &&
                (System.currentTimeMillis() - cachedClientIdAtMs) < CLIENT_ID_TTL_MS
            ) {
                return doubleCheck
            }
            val extracted = runCatching { fetchClientIdFromWeb() }.getOrNull()
            val resolved = extracted?.takeIf { it.length == 32 } ?: FALLBACK_CLIENT_ID
            cachedClientId = resolved
            cachedClientIdAtMs = System.currentTimeMillis()
            return resolved
        }
    }

    private fun fetchClientIdFromWeb(): String? {
        val pageReq = Request.Builder()
            .url(WEB_ORIGIN)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        val html = NetworkModule.fastProbeHttpClient.newCall(pageReq).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return null

        val scriptUrls = scriptSrcRegex.findAll(html)
            .map { it.groupValues[1] }
            .toList()
            .asReversed()
            .take(5)

        for (jsUrl in scriptUrls) {
            val found = runCatching {
                val jsReq = Request.Builder()
                    .url(jsUrl)
                    .header("User-Agent", USER_AGENT)
                    .build()
                NetworkModule.fastProbeHttpClient.newCall(jsReq).execute().use { jsResp ->
                    if (!jsResp.isSuccessful) return@use null
                    val body = jsResp.body?.string().orEmpty()
                    clientIdRegex.find(body)?.groupValues?.getOrNull(1)
                }
            }.getOrNull()
            if (!found.isNullOrBlank()) {
                return found
            }
        }
        return null
    }

    private fun executeGetJson(urlBuilder: (clientId: String) -> String): JSONObject? {
        var clientId = ensureClientId(forceRefresh = false)
        repeat(2) { attempt ->
            val url = urlBuilder(clientId)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", WEB_ORIGIN)
                .header("Referer", "$WEB_ORIGIN/")
                .build()
            var shouldRetry = false
            val result = runCatching {
                NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.isSuccessful -> {
                            val body = resp.body?.string().orEmpty()
                            if (body.isNotBlank()) JSONObject(body) else null
                        }
                        resp.code == 401 || resp.code == 403 -> {
                            shouldRetry = true
                            null
                        }
                        else -> null
                    }
                }
            }.getOrNull()
            if (result != null) return result
            if (!shouldRetry || attempt > 0) return null
            clientId = ensureClientId(forceRefresh = true)
        }
        return null
    }

    private fun executeGetJsonArray(urlBuilder: (clientId: String) -> String): JSONArray? {
        var clientId = ensureClientId(forceRefresh = false)
        repeat(2) { attempt ->
            val url = urlBuilder(clientId)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", WEB_ORIGIN)
                .header("Referer", "$WEB_ORIGIN/")
                .build()
            var shouldRetry = false
            val result = runCatching {
                NetworkModule.okHttpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.isSuccessful -> {
                            val body = resp.body?.string().orEmpty()
                            if (body.isNotBlank()) JSONArray(body) else null
                        }
                        resp.code == 401 || resp.code == 403 -> {
                            shouldRetry = true
                            null
                        }
                        else -> null
                    }
                }
            }.getOrNull()
            if (result != null) return result
            if (!shouldRetry || attempt > 0) return null
            clientId = ensureClientId(forceRefresh = true)
        }
        return null
    }

    private fun upgradeArtwork(rawUrl: String?): String? {
        val clean = rawUrl?.trim()?.takeIf { it.startsWith("http") } ?: return null
        return clean
            .replace("-large.", "-t500x500.")
            .replace("-t300x300.", "-t500x500.")
    }

    private fun parseTranscodings(obj: JSONObject): List<ScTranscoding> {
        val arr = obj.optJSONObject("media")?.optJSONArray("transcodings") ?: return emptyList()
        val list = ArrayList<ScTranscoding>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            if (!url.startsWith("https://")) continue
            val format = item.optJSONObject("format")
            val protocol = format?.optString("protocol").orEmpty().lowercase()
            // Skip DRM-encrypted FairPlay / Widevine transcodings
            if (protocol.startsWith("cbc-") || protocol.startsWith("ctr-")) continue
            val mimeType = format?.optString("mime_type").orEmpty().lowercase()
            val preset = item.optString("preset").lowercase()
            val quality = item.optString("quality").ifBlank { "sq" }.lowercase()
            val snipped = item.optBoolean("snipped", false)
            list.add(
                ScTranscoding(
                    url = url,
                    protocol = protocol,
                    mimeType = mimeType,
                    preset = preset,
                    quality = quality,
                    snipped = snipped
                )
            )
        }
        return list
    }

    private fun mapTrack(obj: JSONObject, genreOverride: String = ""): Track? {
        val rawId = obj.optLong("id", 0L)
        if (rawId <= 0L) return null
        val idStr = rawId.toString()

        val title = obj.optString("title").trim()
        if (title.isBlank()) return null

        val policy = obj.optString("policy").uppercase()
        if (policy == "BLOCK" || policy == "SNIP") return null

        val streamable = if (obj.has("streamable")) obj.optBoolean("streamable", true) else true
        if (!streamable) return null

        val transcodings = parseTranscodings(obj)
        val playableTranscodings = transcodings.filter { !it.snipped }
        // Exclude paid Go+ tracks whose only streams are 30s snippets
        if (transcodings.isNotEmpty() && playableTranscodings.isEmpty()) return null

        val durationMs = obj.optLong("duration", 0L)
        val durationSec = (durationMs / 1000L).toInt().coerceAtLeast(0)
        // Exclude ultra-short clips/jingles if full track expected
        if (durationSec in 1..29) return null

        val user = obj.optJSONObject("user")
        val pubMeta = obj.optJSONObject("publisher_metadata")
        val artistName = pubMeta?.optString("artist")?.trim()?.takeIf { it.isNotBlank() }
            ?: user?.optString("username")?.trim()?.takeIf { it.isNotBlank() }
            ?: user?.optString("full_name")?.trim()?.takeIf { it.isNotBlank() }
            ?: "Unknown Artist"
        val userId = user?.optLong("id", 0L)?.takeIf { it > 0L }?.toString() ?: ""
        val handle = user?.optString("permalink").orEmpty()

        val artUrl = upgradeArtwork(obj.optString("artwork_url"))
            ?: upgradeArtwork(user?.optString("avatar_url"))

        val trackAuth = obj.optString("track_authorization").trim()
        if (playableTranscodings.isNotEmpty()) {
            trackMetaCache[idStr] = CachedScTrackMeta(
                trackAuth = trackAuth,
                transcodings = playableTranscodings,
                durationMs = durationMs
            )
            trimMetaCacheIfNeeded()
        }

        val genre = genreOverride.ifBlank {
            obj.optString("genre").trim().ifBlank { "Electronic" }
        }
        val playCount = obj.optLong("playback_count", 0L)
        val favCount = obj.optLong("likes_count", 0L)

        return Track(
            id = "sc_$idStr",
            title = title,
            artistId = if (userId.isNotBlank()) "sc_artist_$userId" else "",
            artistName = artistName,
            artistHandle = handle,
            artworkUrl = artUrl,
            streamUrl = "sc://$idStr",
            durationSeconds = durationSec,
            genre = genre,
            mood = "",
            playCount = playCount,
            favoriteCount = favCount,
            isLocal = false,
            source = TrackSource.SOUNDCLOUD
        )
    }

    private fun mapUser(obj: JSONObject): Artist? {
        val rawId = obj.optLong("id", 0L)
        if (rawId <= 0L) return null
        val name = obj.optString("username").trim()
            .ifBlank { obj.optString("full_name").trim() }
            .ifBlank { return null }
        val avatar = upgradeArtwork(obj.optString("avatar_url"))
        val header = obj.optJSONObject("visuals")
            ?.optJSONArray("visuals")
            ?.optJSONObject(0)
            ?.optString("visual_url")
            ?.takeIf { it.startsWith("http") }
            ?: avatar
        val verified = obj.optBoolean("verified", false) ||
            obj.optJSONObject("badges")?.optBoolean("verified", false) == true
        return Artist(
            id = "sc_artist_$rawId",
            name = name,
            handle = obj.optString("permalink").trim(),
            avatarUrl = avatar,
            coverUrl = header,
            bio = obj.optString("description").trim().take(220),
            followerCount = obj.optLong("followers_count", 0L),
            trackCount = obj.optInt("track_count", 0),
            isVerified = verified,
            source = TrackSource.SOUNDCLOUD
        )
    }

    private fun mapPlaylist(obj: JSONObject): RemotePlaylist? {
        val rawId = obj.optLong("id", 0L)
        if (rawId <= 0L) return null
        val name = obj.optString("title").trim().ifBlank { return null }
        val user = obj.optJSONObject("user")
        val tracksArr = obj.optJSONArray("tracks")
        val firstTrackArt = if (tracksArr != null && tracksArr.length() > 0) {
            upgradeArtwork(tracksArr.optJSONObject(0)?.optString("artwork_url"))
        } else null
        val art = upgradeArtwork(obj.optString("artwork_url"))
            ?: firstTrackArt
            ?: upgradeArtwork(user?.optString("avatar_url"))
        return RemotePlaylist(
            id = "sc_pl_$rawId",
            name = name,
            description = obj.optString("description").trim().take(180),
            creatorName = user?.optString("username")?.trim().orEmpty().ifBlank { "Curator" },
            creatorId = user?.optLong("id", 0L)?.takeIf { it > 0L }?.let { "sc_artist_$it" }.orEmpty(),
            artworkUrl = art,
            trackCount = obj.optInt("track_count", tracksArr?.length() ?: 0),
            isAlbum = obj.optBoolean("is_album", false),
            source = TrackSource.SOUNDCLOUD
        )
    }

    internal fun parseTrackJsonForTest(obj: JSONObject): Track? = mapTrack(obj)

    fun searchTracks(
        query: String,
        page: Int = 1,
        limit: Int = 20,
        requireFullLength: Boolean = true,
        genreLabel: String = ""
    ): List<Track> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val safeLimit = limit.coerceIn(5, 30)
        val offset = ((page - 1).coerceAtLeast(0)) * safeLimit
        val json = executeGetJson { cid ->
            "$API_V2/search/tracks?q=${encodeParam(q)}&client_id=$cid&limit=$safeLimit&offset=$offset&linked_partitioning=1&app_locale=en"
        } ?: return emptyList()
        val arr = json.optJSONArray("collection") ?: return emptyList()
        val out = ArrayList<Track>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val track = mapTrack(item, genreOverride = genreLabel) ?: continue
            if (requireFullLength && track.durationSeconds > 0 && track.durationSeconds < 85) continue
            out.add(track)
        }
        return out
    }

    fun searchArtists(query: String, limit: Int = 10): List<Artist> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val json = executeGetJson { cid ->
            "$API_V2/search/users?q=${encodeParam(q)}&client_id=$cid&limit=${limit.coerceIn(3, 20)}&offset=0"
        } ?: return emptyList()
        val arr = json.optJSONArray("collection") ?: return emptyList()
        val out = ArrayList<Artist>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(::mapUser)?.let(out::add)
        }
        return out
    }

    fun searchPlaylists(query: String, limit: Int = 10): List<RemotePlaylist> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val json = executeGetJson { cid ->
            "$API_V2/search/playlists?q=${encodeParam(q)}&client_id=$cid&limit=${limit.coerceIn(3, 20)}&offset=0"
        } ?: return emptyList()
        val arr = json.optJSONArray("collection") ?: return emptyList()
        val out = ArrayList<RemotePlaylist>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(::mapPlaylist)?.let(out::add)
        }
        return out
    }

    private fun mapChartGenreSlug(genre: String?): String {
        val g = genre?.trim().orEmpty().lowercase()
        return when {
            g.isBlank() || g == "all" || g == "trending" -> "soundcloud:genres:all-music"
            g.contains("hip") || g.contains("rap") -> "soundcloud:genres:hiphoprap"
            g.contains("pop") -> "soundcloud:genres:pop"
            g.contains("electronic") || g.contains("edm") -> "soundcloud:genres:electronic"
            g.contains("lo-fi") || g.contains("lofi") || g.contains("chill") || g.contains("ambient") -> "soundcloud:genres:ambient"
            g.contains("rock") -> "soundcloud:genres:rock"
            g.contains("indie") -> "soundcloud:genres:indie"
            g.contains("r&b") || g.contains("soul") -> "soundcloud:genres:rbsoul"
            g.contains("dance") || g.contains("house") -> "soundcloud:genres:danceedm"
            g.contains("trap") -> "soundcloud:genres:trap"
            g.contains("world") || g.contains("bollywood") || g.contains("desi") -> "soundcloud:genres:world"
            else -> "soundcloud:genres:all-music"
        }
    }

    fun fetchTrendingTracks(
        genre: String? = null,
        kind: String = "trending",
        limit: Int = 20
    ): List<Track> {
        val chartKind = if (kind == "top") "top" else "trending"
        val slug = mapChartGenreSlug(genre)
        val json = executeGetJson { cid ->
            "$API_V2/charts?kind=$chartKind&genre=${encodeParam(slug)}&client_id=$cid&limit=${limit.coerceIn(5, 35)}&offset=0&linked_partitioning=1"
        } ?: return emptyList()
        val arr = json.optJSONArray("collection") ?: return emptyList()
        val out = ArrayList<Track>(arr.length())
        for (i in 0 until arr.length()) {
            val entry = arr.optJSONObject(i) ?: continue
            val trackObj = entry.optJSONObject("track") ?: entry
            val track = mapTrack(trackObj) ?: continue
            if (track.durationSeconds in 1..89) continue
            out.add(track)
        }
        return out
    }

    fun fetchRelatedTracks(rawTrackOrId: String, limit: Int = 18): List<Track> {
        val scId = rawTrackOrId.removePrefix("sc_").removePrefix("sc://").trim()
        if (scId.isBlank() || scId.any { !it.isDigit() }) return emptyList()
        val json = executeGetJson { cid ->
            "$API_V2/tracks/$scId/related?client_id=$cid&limit=${limit.coerceIn(5, 25)}&offset=0"
        } ?: return emptyList()
        val arr = json.optJSONArray("collection") ?: return emptyList()
        val out = ArrayList<Track>(arr.length())
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i)?.let { mapTrack(it) } ?: continue
            if (t.durationSeconds == 0 || t.durationSeconds >= 85) {
                out.add(t)
            }
        }
        return out
    }

    fun fetchArtistDetail(artistId: String, fallbackName: String = ""): Pair<Artist, List<Track>> {
        val cleanId = artistId.removePrefix("sc_artist_").trim()
        val userJson = executeGetJson { cid ->
            "$API_V2/users/$cleanId?client_id=$cid"
        }
        val artist = userJson?.let(::mapUser) ?: Artist(
            id = if (artistId.startsWith("sc_artist_")) artistId else "sc_artist_$cleanId",
            name = fallbackName.ifBlank { "Artist" },
            source = TrackSource.SOUNDCLOUD
        )
        val tracksJson = executeGetJson { cid ->
            "$API_V2/users/$cleanId/tracks?client_id=$cid&limit=30&offset=0&linked_partitioning=1"
        }
        val arr = tracksJson?.optJSONArray("collection")
        val tracks = if (arr != null) {
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { obj -> mapTrack(obj) } }
        } else {
            emptyList()
        }
        return artist to tracks
    }

    fun fetchPlaylistTracks(playlistId: String): List<Track> {
        val cleanId = playlistId.removePrefix("sc_pl_").trim()
        val json = executeGetJson { cid ->
            "$API_V2/playlists/$cleanId?client_id=$cid&representation=full"
        } ?: return emptyList()
        val arr = json.optJSONArray("tracks") ?: return emptyList()
        val resolved = ArrayList<Track>(arr.length())
        val missingIds = ArrayList<Long>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val track = mapTrack(obj)
            if (track != null) {
                resolved.add(track)
            } else {
                val id = obj.optLong("id", 0L)
                if (id > 0L) missingIds.add(id)
            }
        }
        if (missingIds.isNotEmpty()) {
            missingIds.take(40).chunked(20).forEach { batch ->
                val idsParam = batch.joinToString(",")
                val batchArr = executeGetJsonArray { cid ->
                    "$API_V2/tracks?ids=$idsParam&client_id=$cid"
                }
                if (batchArr != null) {
                    for (j in 0 until batchArr.length()) {
                        batchArr.optJSONObject(j)?.let { mapTrack(it) }?.let(resolved::add)
                    }
                }
            }
        }
        return resolved.distinctBy { it.id }
    }

    private fun fetchTrackMeta(scTrackId: String): CachedScTrackMeta? {
        trackMetaCache[scTrackId]?.takeIf {
            (System.currentTimeMillis() - it.cachedAtMs) < 15 * 60 * 1000L
        }?.let { return it }

        val json = executeGetJson { cid ->
            "$API_V2/tracks/$scTrackId?client_id=$cid"
        } ?: return null
        val transcodings = parseTranscodings(json).filter { !it.snipped }
        if (transcodings.isEmpty()) return null
        val meta = CachedScTrackMeta(
            trackAuth = json.optString("track_authorization").trim(),
            transcodings = transcodings,
            durationMs = json.optLong("duration", 0L)
        )
        trackMetaCache[scTrackId] = meta
        trimMetaCacheIfNeeded()
        return meta
    }

    private fun inferCodecLabel(transcoding: ScTranscoding): String {
        val m = transcoding.mimeType
        val p = transcoding.preset
        return when {
            m.contains("opus") || p.contains("opus") -> "OPUS"
            m.contains("mp4") || p.contains("aac") -> "M4A"
            else -> "MP3"
        }
    }

    fun resolvePlayableStream(
        track: Track,
        preferHls: Boolean = false,
        requireProgressiveOnly: Boolean = false
    ): ResolvedAudioStream? {
        val scId = extractTrackId(track).ifBlank { return null }
        val meta = fetchTrackMeta(scId) ?: return null

        val ordered = meta.transcodings
            .filter { !requireProgressiveOnly || it.protocol == "progressive" }
            .sortedWith(
                compareByDescending<ScTranscoding> {
                    if (preferHls) {
                        if (it.protocol == "hls") 2 else 1
                    } else {
                        if (it.protocol == "progressive") 2 else 1
                    }
                }.thenByDescending {
                    if (it.quality == "hq") 2 else 1
                }.thenByDescending {
                    when {
                        it.mimeType.contains("mpeg") || it.preset.contains("mp3") -> 3
                        it.mimeType.contains("mp4") || it.preset.contains("aac") -> 2
                        else -> 1
                    }
                }
            )

        for (candidate in ordered) {
            val resolvedJson = executeGetJson { cid ->
                buildString {
                    append(candidate.url)
                    append(if (candidate.url.contains("?")) "&" else "?")
                    append("client_id=").append(cid)
                    if (meta.trackAuth.isNotBlank()) {
                        append("&track_authorization=").append(encodeParam(meta.trackAuth))
                    }
                }
            }
            val directUrl = resolvedJson?.optString("url")?.trim().orEmpty()
            if (!directUrl.startsWith("https://")) continue

            val codec = inferCodecLabel(candidate)
            val displayCodec = if (candidate.protocol == "hls" && codec == "MP3") "HLS" else codec
            val kbps = if (candidate.quality == "hq") 256 else 128

            return ResolvedAudioStream(
                url = directUrl,
                resolvedVia = "SoundCloud",
                audioCodecLabel = displayCodec,
                bitrateKbps = kbps,
                requestHeaders = mapOf("User-Agent" to USER_AGENT),
                durationMs = meta.durationMs.takeIf { it > 0L } ?: (track.durationSeconds * 1000L)
            )
        }
        Log.d(SC_TAG, "No playable stream found for SoundCloud track sc_$scId")
        return null
    }
}
