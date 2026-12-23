package com.example.data.remote

import android.util.Log
import com.example.model.LyricLine
import com.example.model.SponsorSegment
import com.example.model.TrackLyrics
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

private const val AUX_TAG = "LibreTubeAux"

/**
 * Auxiliary streaming integrations modeled after LibreTube:
 * 1. SponsorBlock API (skips sponsor, intro, outro, selfpromo, interaction, music_offtopic)
 * 2. LRCLIB Lyrics API (synced LRC + plain lyrics for music playback)
 */
object LibreTubeAuxiliaryApi {

    private val lrcTimeRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?\]""")
    private val enhancedWordTimeRegex = Regex("""<\d{1,2}:\d{2}(?:\.\d{1,3})?>""")
    private val lyricsCache = object : android.util.LruCache<String, TrackLyrics>(48) {}
    private val missedLyricsUntilMs = object : android.util.LruCache<String, Long>(48) {}
    private const val LYRICS_MISS_TTL_MS = 5 * 60 * 1000L

    fun fetchSponsorBlockSegments(videoId: String): List<SponsorSegment> {
        if (videoId.isBlank()) return emptyList()
        val categoriesParam = URLEncoder.encode(
            """["sponsor","intro","outro","selfpromo","interaction","music_offtopic"]""",
            "UTF-8"
        )
        val url = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=$categoriesParam"
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Sonora-LibreTube/1.0")
                .build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                if (!body.startsWith("[")) return@use emptyList()
                val arr = JSONArray(body)
                val segments = mutableListOf<SponsorSegment>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uuid = obj.optString("UUID").ifBlank { "seg_$i" }
                    val category = obj.optString("category").ifBlank { "sponsor" }
                    val segArr = obj.optJSONArray("segment") ?: continue
                    if (segArr.length() < 2) continue
                    val startMs = (segArr.optDouble(0, 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                    val endMs = (segArr.optDouble(1, 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                    if (endMs > startMs + 500L) {
                        segments.add(SponsorSegment(uuid, startMs, endMs, category))
                    }
                }
                segments.sortedBy { it.startMs }
            }
        }.onFailure {
            Log.d(AUX_TAG, "SponsorBlock lookup skipped for $videoId: ${it.message}")
        }.getOrDefault(emptyList())
    }

    fun fetchLyrics(
        title: String,
        artist: String,
        durationSeconds: Int,
        trackId: String? = null
    ): TrackLyrics? {
        val cleanTitle = BotBypassAudioResolver.cleanMusicTitle(title)
        val cleanArtist = BotBypassAudioResolver.cleanArtistName(artist)
        if (cleanTitle.isBlank()) return null

        val cacheKey = "${cleanTitle.lowercase()}|${cleanArtist.lowercase()}|$durationSeconds"
        lyricsCache.get(cacheKey)?.let { return it }
        val missedUntil = missedLyricsUntilMs.get(cacheKey)
        if (missedUntil != null && System.currentTimeMillis() < missedUntil) {
            return null
        }

        val resolved = fetchFromLrcLib(cleanTitle, cleanArtist, durationSeconds)
            ?: fetchFromSaavnIfEligible(trackId)
            ?: fetchFromLyricsOvh(cleanTitle, cleanArtist)

        if (resolved != null) {
            lyricsCache.put(cacheKey, resolved)
            missedLyricsUntilMs.remove(cacheKey)
        } else {
            missedLyricsUntilMs.put(cacheKey, System.currentTimeMillis() + LYRICS_MISS_TTL_MS)
        }
        return resolved
    }

    private fun fetchFromSaavnIfEligible(trackId: String?): TrackLyrics? {
        val id = trackId?.trim().orEmpty()
        if (!id.startsWith("sv_")) return null
        val plain = SaavnApiClient.fetchLyrics(id) ?: return null
        return TrackLyrics(syncedLines = emptyList(), plainLyrics = plain, isSynced = false)
    }

    internal fun parseLyricsOvhJsonForTest(jsonBody: String): TrackLyrics? {
        return try {
            val obj = JSONObject(jsonBody)
            val plain = obj.optString("lyrics").replace("\r\n", "\n").trim()
            if (plain.isBlank()) null else TrackLyrics(
                syncedLines = emptyList(),
                plainLyrics = plain,
                isSynced = false
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromLyricsOvh(cleanTitle: String, cleanArtist: String): TrackLyrics? {
        if (cleanArtist.isBlank()) return null
        return try {
            val encodedArtist = URLEncoder.encode(cleanArtist, "UTF-8").replace("+", "%20")
            val encodedTitle = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
            val url = "https://api.lyrics.ovh/v1/$encodedArtist/$encodedTitle"
            val req = Request.Builder().url(url).build()
            NetworkModule.fastProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                parseLyricsOvhJsonForTest(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromLrcLib(cleanTitle: String, cleanArtist: String, durationSeconds: Int): TrackLyrics? {
        val client = NetworkModule.fastProbeHttpClient

        // 1. Exact match endpoint
        val exactUrl = buildString {
            append("https://lrclib.net/api/get?track_name=")
            append(URLEncoder.encode(cleanTitle, "UTF-8"))
            if (cleanArtist.isNotBlank()) {
                append("&artist_name=")
                append(URLEncoder.encode(cleanArtist, "UTF-8"))
            }
            if (durationSeconds > 0) {
                append("&duration=")
                append(durationSeconds)
            }
        }

        val exactHit = runCatching {
            val req = Request.Builder()
                .url(exactUrl)
                .header("User-Agent", "Sonora-LibreTube/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                parseLrcLibObject(JSONObject(resp.body?.string().orEmpty()))
            }
        }.getOrNull()

        if (exactHit != null) return exactHit

        // 2. Fuzzy search fallback
        val q = "$cleanTitle $cleanArtist".trim()
        val searchUrl = "https://lrclib.net/api/search?q=${URLEncoder.encode(q, "UTF-8")}"
        return runCatching {
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "Sonora-LibreTube/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONArray(resp.body?.string().orEmpty())
                for (i in 0 until arr.length()) {
                    val parsed = parseLrcLibObject(arr.optJSONObject(i) ?: continue)
                    if (parsed != null) return@use parsed
                }
                null
            }
        }.getOrNull()
    }

    private fun parseLrcLibObject(obj: JSONObject): TrackLyrics? {
        val syncedRaw = obj.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        val plainRaw = obj.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
        if (syncedRaw.isBlank() && plainRaw.isBlank()) return null

        val syncedLines = if (syncedRaw.isNotBlank()) parseLrcText(syncedRaw) else emptyList()
        return if (syncedLines.isNotEmpty()) {
            TrackLyrics(
                syncedLines = syncedLines,
                plainLyrics = plainRaw.ifBlank { syncedLines.joinToString("\n") { it.text } },
                isSynced = true
            )
        } else {
            val plainLines = plainRaw.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .map { LyricLine(timeMs = null, text = it) }
            TrackLyrics(
                syncedLines = plainLines,
                plainLyrics = plainRaw,
                isSynced = false
            )
        }
    }

    internal fun parseLrcTextForTest(lrc: String): List<LyricLine> = parseLrcText(lrc)

    private fun parseLrcText(lrc: String): List<LyricLine> {
        val lines = mutableListOf<LyricLine>()
        for (rawLine in lrc.lines()) {
            val matches = lrcTimeRegex.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val text = rawLine
                .replace(lrcTimeRegex, "")
                .replace(enhancedWordTimeRegex, "")
                .replace(Regex(""" {2,}"""), " ")
                .trim()
            if (text.isBlank()) continue
            for (match in matches) {
                val min = match.groupValues[1].toLongOrNull() ?: 0L
                val sec = match.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = match.groupValues.getOrNull(3).orEmpty()
                val ms = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.take(3).toLongOrNull() ?: 0L
                }
                val totalMs = (min * 60_000L) + (sec * 1000L) + ms
                lines.add(LyricLine(timeMs = totalMs, text = text))
            }
        }
        return lines.sortedBy { it.timeMs ?: Long.MAX_VALUE }
    }
}
