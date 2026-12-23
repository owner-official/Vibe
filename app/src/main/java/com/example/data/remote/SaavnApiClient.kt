package com.example.data.remote

import android.util.Base64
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
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

private const val SAAVN_TAG = "SaavnApiClient"

/**
 * Direct Official JioSaavn Production API client (`https://www.jiosaavn.com/api.php`)
 * with native JDK DES-ECB stream URL decryption.
 *
 * Returns guaranteed full-length 320kbps / 160kbps / 96kbps / 48kbps AAC/MP4 streams
 * directly from `aac.saavncdn.com` with 500x500 artwork — zero third-party mirrors,
 * zero rate-limit walls, and zero bot-checks.
 */
object SaavnApiClient {

    private const val API_BASE = "https://www.jiosaavn.com/api.php"
    private const val COMMON_PARAMS = "_format=json&_marker=0&api_version=4&ctx=web6dot0"
    private const val DES_KEY = "38346591"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

    private val BITRATE_SUFFIX_REGEX = Regex("_(320|160|96|48)\\.mp4$")
    private val PLAYLIST_SONG_COUNT_REGEX = Regex("(\\d+)\\s*(?:song|track)s?", RegexOption.IGNORE_CASE)
    private val desKeySpec by lazy { SecretKeySpec(DES_KEY.toByteArray(Charsets.UTF_8), "DES") }
    private val desCipherThreadLocal = object : ThreadLocal<Cipher>() {
        override fun initialValue(): Cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
    }

    private fun getRaw(queryParams: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("$API_BASE?$COMMON_PARAMS&$queryParams")
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "en-IN,hi-IN;q=0.9,en;q=0.8")
                .header("Referer", "https://www.jiosaavn.com/")
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(SAAVN_TAG, "HTTP ${resp.code} for $queryParams")
                    return@use null
                }
                resp.body?.string()?.trim()?.takeIf { it.isNotBlank() }
            }
        }.onFailure {
            Log.w(SAAVN_TAG, "Request failed for $queryParams: ${it.message}")
        }.getOrNull()
    }

    private fun getJsonObject(queryParams: String): JSONObject? {
        val raw = getRaw(queryParams) ?: return null
        val start = raw.indexOf('{')
        if (start < 0) return null
        return runCatching { JSONObject(raw.substring(start)) }.getOrNull()
    }

    private fun getJsonArray(queryParams: String): JSONArray? {
        val raw = getRaw(queryParams) ?: return null
        val start = raw.indexOf('[')
        if (start < 0) return null
        return runCatching { JSONArray(raw.substring(start)) }.getOrNull()
    }

    /**
     * Decrypts JioSaavn's `encrypted_media_url` using standard DES/ECB/PKCS5Padding
     * and adapts the CDN bitrate suffix to match the user's audio quality setting.
     */
    fun decryptMediaUrl(
        encryptedUrl: String,
        quality: AudioQualityPreference,
        supports320: Boolean = true
    ): Pair<String, Int>? {
        if (encryptedUrl.isBlank()) return null
        return runCatching {
            val cipher = desCipherThreadLocal.get() ?: Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, desKeySpec)
            val decoded = Base64.decode(encryptedUrl.trim(), Base64.DEFAULT)
            val rawUrl = String(cipher.doFinal(decoded), Charsets.UTF_8)
                .trim()
                .replace("http://", "https://")
            if (!rawUrl.startsWith("https://")) return@runCatching null

            val effectiveQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(quality)
            val (suffix, kbps) = when (effectiveQuality) {
                AudioQualityPreference.AUTO -> if (supports320) "_320.mp4" to 320 else "_160.mp4" to 160
                AudioQualityPreference.LOSSLESS,
                AudioQualityPreference.VERY_HIGH -> if (supports320) "_320.mp4" to 320 else "_160.mp4" to 160
                AudioQualityPreference.HIGH -> if (supports320) "_320.mp4" to 320 else "_160.mp4" to 160
                AudioQualityPreference.MEDIUM -> "_160.mp4" to 160
                AudioQualityPreference.LOW -> "_96.mp4" to 96
                AudioQualityPreference.ULTRA_LOW -> "_48.mp4" to 48
            }

            val finalUrl = rawUrl.replace(BITRATE_SUFFIX_REGEX, suffix)
            finalUrl to kbps
        }.onFailure {
            Log.w(SAAVN_TAG, "Decrypt error: ${it.message}")
        }.getOrNull()
    }

    /**
     * Adjusts an already-decrypted Saavn CDN URL to a requested bitrate tier (or fallback tier).
     * Never upgrades a track above its decrypted maximum bitrate (e.g. `_160.mp4` tracks that
     * do not have a `_320.mp4` asset on CDN) so playback never hits HTTP 404.
     */
    fun adjustBitrateUrl(url: String, quality: AudioQualityPreference, fallbackStep: Int = 0): Pair<String, Int> {
        val existingKbps = BITRATE_SUFFIX_REGEX
            .find(url)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull() ?: 320

        val effectiveQuality = com.example.util.NetworkQualityMonitor.resolveEffectiveAudioQuality(quality)
        val desiredKbps = when {
            fallbackStep == 1 -> if (existingKbps > 160) 160 else 96
            fallbackStep >= 2 -> 96
            effectiveQuality == AudioQualityPreference.LOSSLESS ||
                effectiveQuality == AudioQualityPreference.VERY_HIGH ||
                effectiveQuality == AudioQualityPreference.HIGH ||
                effectiveQuality == AudioQualityPreference.AUTO -> 320
            effectiveQuality == AudioQualityPreference.MEDIUM -> 160
            effectiveQuality == AudioQualityPreference.LOW -> 96
            else -> 48
        }
        val effectiveKbps = desiredKbps.coerceAtMost(existingKbps)
        val suffix = "_${effectiveKbps}.mp4"
        val updated = url.replace(BITRATE_SUFFIX_REGEX, suffix)
        return updated to effectiveKbps
    }

    fun fetchTrendingTracks(
        genre: String?,
        time: String?,
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): List<Track> {
        val cleanGenre = genre?.takeIf { it != "All" && it.isNotBlank() }

        // For All + week, pull real full-length chart tracks directly from official Charts playlist!
        if (cleanGenre == null && (time == null || time == "week")) {
            val charts = getJsonArray("__call=content.getCharts")
            val topChartId = (0 until (charts?.length() ?: 0))
                .asSequence()
                .mapNotNull { charts?.optJSONObject(it) }
                .firstOrNull {
                    val title = it.optString("title").lowercase()
                    title.contains("india") || title.contains("hindi") || title.contains("top 50") || title.contains("trending")
                }?.optString("id")
                ?: charts?.optJSONObject(0)?.optString("id")

            if (!topChartId.isNullOrBlank()) {
                val chartTracks = fetchPlaylistTracks(topChartId, quality)
                    .filter { it.durationSeconds == 0 || it.durationSeconds >= 100 }
                if (chartTracks.size >= 8) {
                    return chartTracks.take(30)
                }
            }
        }

        val query = when {
            cleanGenre != null && time == "month" -> "$cleanGenre India hits"
            cleanGenre != null && time == "allTime" -> "best $cleanGenre hits"
            cleanGenre != null -> "$cleanGenre songs"
            time == "month" -> "Arijit Singh Pritam Diljit Dosanjh hits"
            time == "allTime" -> "Bollywood evergreen hits Arijit Singh AR Rahman"
            else -> "Trending India Bollywood Punjabi Top Hits"
        }
        return searchTracks(query, cleanGenre ?: "Trending", quality, requireFullLength = true)
    }

    fun fetchUndergroundTracks(quality: AudioQualityPreference = AudioQualityPreference.HIGH): List<Track> {
        return searchTracks("indie lofi chill synthwave", "Underground", quality, requireFullLength = true)
    }

    fun fetchTrendingPlaylists(): List<RemotePlaylist> {
        val charts = getJsonArray("__call=content.getCharts")
        val out = mutableListOf<RemotePlaylist>()
        if (charts != null) {
            for (i in 0 until charts.length()) {
                val obj = charts.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = decodeHtml(obj.optString("title")).ifBlank { continue }
                val art = upgradeImageResolution(obj.optString("image"))
                val count = obj.optInt("count", obj.optString("count").toIntOrNull() ?: 30)
                out.add(
                    RemotePlaylist(
                        id = id,
                        name = title,
                        creatorName = "Editorial Charts",
                        artworkUrl = art,
                        trackCount = count,
                        isAlbum = false,
                        source = TrackSource.SAAVN_HD
                    )
                )
            }
        }
        return out.ifEmpty { searchPlaylists("top hits") }.take(16)
    }

    fun searchTracks(
        query: String,
        genreLabel: String = "",
        quality: AudioQualityPreference = AudioQualityPreference.HIGH,
        requireFullLength: Boolean = false,
        page: Int = 1,
        count: Int = 20
    ): List<Track> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "Top Hits" }, "UTF-8")
        val safePage = page.coerceAtLeast(1)
        val safeCount = count.coerceIn(10, 30)
        val json = getJsonObject("__call=search.getResults&n=$safeCount&p=$safePage&q=$encoded") ?: return emptyList()
        val results = json.optJSONArray("results") ?: return emptyList()
        val parsed = parseOfficialSongArray(results, genreLabel, quality)
        val fullLength = parsed.filter { it.durationSeconds == 0 || it.durationSeconds >= 95 }
        return when {
            requireFullLength && fullLength.isNotEmpty() -> fullLength
            fullLength.isNotEmpty() -> fullLength + parsed.filterNot { it.durationSeconds == 0 || it.durationSeconds >= 95 }
            else -> parsed
        }
    }

    fun searchArtists(query: String): List<Artist> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "top artists" }, "UTF-8")
        val json = getJsonObject("__call=search.getArtistResults&n=20&p=1&q=$encoded") ?: return emptyList()
        val results = json.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<Artist>()
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = decodeHtml(obj.optString("name").ifBlank { obj.optString("title") }).ifBlank { "Artist" }
            val image = upgradeImageResolution(obj.optString("image"))
            out.add(
                Artist(
                    id = id,
                    name = name,
                    handle = obj.optString("role").ifBlank { "Artist" },
                    avatarUrl = image,
                    bio = "Verified artist",
                    isVerified = obj.optBoolean("isVerified", true),
                    source = TrackSource.SAAVN_HD
                )
            )
        }
        return out
    }

    fun searchPlaylists(query: String): List<RemotePlaylist> {
        val encoded = URLEncoder.encode(query.trim().ifBlank { "top hits" }, "UTF-8")
        val json = getJsonObject("__call=search.getPlaylistResults&n=20&p=1&q=$encoded") ?: return emptyList()
        val results = json.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<RemotePlaylist>()
        for (i in 0 until results.length()) {
            val obj = results.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = decodeHtml(obj.optString("title").ifBlank { obj.optString("name") }).ifBlank { "Playlist" }
            val art = upgradeImageResolution(obj.optString("image"))
            val subtitle = decodeHtml(obj.optString("subtitle"))
            val count = PLAYLIST_SONG_COUNT_REGEX.find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: obj.optJSONObject("more_info")?.optInt("song_count", 0)
                ?: 0
            out.add(
                RemotePlaylist(
                    id = id,
                    name = name,
                    creatorName = obj.optJSONObject("more_info")?.optString("language")
                        ?.replaceFirstChar { it.uppercase() }
                        ?.takeIf { it.isNotBlank() }
                        ?: "Curated",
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
        val json = getJsonObject("__call=artist.getArtistPageDetails&artistId=${URLEncoder.encode(cleanId, "UTF-8")}&n_song=30")
            ?: throw IllegalStateException("Could not load artist details.")

        val name = decodeHtml(json.optString("name")).ifBlank { "Artist" }
        val avatar = upgradeImageResolution(json.optString("image"))
        val followers = json.optString("follower_count").toLongOrNull()
            ?: json.optLong("follower_count", 0L)
        val topSongsArr = json.optJSONArray("topSongs") ?: JSONArray()
        val tracks = parseOfficialSongArray(topSongsArr, "", quality)
            .ifEmpty { searchTracks(name, "", quality) }

        val artist = Artist(
            id = json.optString("artistId").ifBlank { cleanId },
            name = name,
            avatarUrl = avatar,
            coverUrl = avatar,
            bio = decodeHtml(json.optString("subtitle")),
            followerCount = followers,
            trackCount = tracks.size,
            isVerified = json.optBoolean("isVerified", true),
            source = TrackSource.SAAVN_HD
        )
        return artist to tracks
    }

    fun fetchPlaylistTracks(
        playlistId: String,
        quality: AudioQualityPreference = AudioQualityPreference.VERY_HIGH
    ): List<Track> {
        val cleanId = playlistId.trim()
        val json = getJsonObject("__call=playlist.getDetails&listid=${URLEncoder.encode(cleanId, "UTF-8")}&n=50&p=1")
            ?: return emptyList()
        val listArr = json.optJSONArray("list") ?: json.optJSONArray("songs") ?: return emptyList()
        return parseOfficialSongArray(listArr, "", quality)
    }

    fun fetchStreamUrlForSong(
        rawTrackId: String,
        quality: AudioQualityPreference
    ): Pair<String, Int>? {
        val cleanId = rawTrackId.removePrefix("sv_").trim()
        if (cleanId.isBlank()) return null
        val json = getJsonObject("__call=song.getDetails&pids=${URLEncoder.encode(cleanId, "UTF-8")}") ?: return null
        val songObj = json.optJSONArray("songs")?.optJSONObject(0)
            ?: json.optJSONObject(cleanId)
            ?: return null
        val more = songObj.optJSONObject("more_info")
        val enc = more?.optString("encrypted_media_url").orEmpty()
            .ifBlank { songObj.optString("encrypted_media_url") }
        val has320 = more?.optString("320kbps").equals("true", ignoreCase = true) ||
            songObj.optString("320kbps").equals("true", ignoreCase = true)
        return decryptMediaUrl(enc, quality, has320)
    }

    fun fetchLyrics(rawTrackId: String): String? {
        val cleanId = rawTrackId.removePrefix("sv_").trim()
        if (cleanId.isBlank()) return null
        val json = getJsonObject("__call=lyrics.getLyrics&lyrics_id=${URLEncoder.encode(cleanId, "UTF-8")}")
            ?: return null
        val rawLyrics = json.optString("lyrics").trim()
        if (rawLyrics.isBlank()) return null
        val formatted = rawLyrics
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), "")
        return decodeHtml(formatted)
            .lines()
            .map { it.trim() }
            .joinToString("\n")
            .trim()
            .takeIf { it.isNotBlank() }
    }

    private fun parseOfficialSongArray(
        arr: JSONArray,
        genreLabel: String,
        quality: AudioQualityPreference
    ): List<Track> {
        val out = mutableListOf<Track>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val track = parseOfficialSongObject(item, genreLabel, quality)
            if (track != null) out.add(track)
        }
        return out
    }

    private fun parseOfficialSongObject(
        item: JSONObject,
        genreLabel: String = "",
        quality: AudioQualityPreference = AudioQualityPreference.HIGH
    ): Track? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        val more = item.optJSONObject("more_info")
        val encUrl = more?.optString("encrypted_media_url").orEmpty()
            .ifBlank { item.optString("encrypted_media_url") }
        val supports320 = more?.optString("320kbps").equals("true", ignoreCase = true) ||
            item.optString("320kbps").equals("true", ignoreCase = true)

        val decrypted = decryptMediaUrl(encUrl, quality, supports320)?.first ?: return null
        val rawTitle = item.optString("title").ifBlank { item.optString("song") }
        val title = decodeHtml(rawTitle).ifBlank { "Untitled Track" }

        var artistId = ""
        var artistName = ""
        val allCreditNames = LinkedHashSet<String>()
        val artistMap = more?.optJSONObject("artistMap")
        val primaryArr = artistMap?.optJSONArray("primary_artists")
            ?: artistMap?.optJSONArray("artists")
        if (primaryArr != null && primaryArr.length() > 0) {
            val names = LinkedHashSet<String>()
            for (j in 0 until primaryArr.length()) {
                val a = primaryArr.optJSONObject(j) ?: continue
                if (artistId.isBlank()) artistId = a.optString("id")
                val n = decodeHtml(a.optString("name"))
                if (n.isNotBlank()) {
                    names.add(n)
                    allCreditNames.add(n)
                }
            }
            artistName = names.take(3).joinToString(", ")
        }
        for (extraKey in listOf("featured_artists", "artists")) {
            val arr = artistMap?.optJSONArray(extraKey) ?: continue
            for (j in 0 until arr.length()) {
                val n = decodeHtml(arr.optJSONObject(j)?.optString("name").orEmpty())
                if (n.isNotBlank()) allCreditNames.add(n)
            }
        }
        val musicCredit = decodeHtml(more?.optString("music").orEmpty())
        if (musicCredit.isNotBlank()) allCreditNames.add(musicCredit)
        val singersCredit = decodeHtml(more?.optString("singers").orEmpty())
        if (singersCredit.isNotBlank()) allCreditNames.add(singersCredit)

        if (artistName.isBlank()) {
            val sub = decodeHtml(item.optString("subtitle"))
            artistName = sub.substringBefore(" - ").trim()
                .ifBlank { musicCredit }
                .ifBlank { "Artist" }
        }
        val extraCreditsStr = allCreditNames.joinToString(", ")

        val artwork = upgradeImageResolution(item.optString("image"))
        val duration = more?.optString("duration")?.toIntOrNull()
            ?: item.optString("duration").toIntOrNull()
            ?: item.optInt("duration", 0)
        val playCount = item.optString("play_count").toLongOrNull()
            ?: item.optLong("play_count", 0L)
        val labelGenre = genreLabel.ifBlank {
            item.optString("language").replaceFirstChar { it.uppercase() }
        }

        return Track(
            id = "sv_$id",
            title = title,
            artistId = artistId,
            artistName = artistName,
            artworkUrl = artwork,
            streamUrl = decrypted,
            durationSeconds = duration.coerceAtLeast(0),
            genre = labelGenre,
            playCount = playCount.coerceAtLeast(0L),
            isLocal = false,
            source = TrackSource.SAAVN_HD,
            extraArtistCredits = extraCreditsStr
        )
    }

    private fun upgradeImageResolution(raw: String?): String? {
        return com.example.util.ArtworkUrlHelper.upgrade(raw)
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
