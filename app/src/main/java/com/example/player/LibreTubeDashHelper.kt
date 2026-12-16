package com.example.player

import android.net.Uri
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import com.example.model.VideoQualityOption
import com.example.model.VideoQualityPreference
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * LibreTube-style MPEG-DASH MPD Manifest Builder (`libre-tube/LibreTube` `DashHelper` architecture).
 *
 * Synthesizes an ISO-BMFF / WebM On-Demand MPEG-DASH `.mpd` manifest directly from adaptive
 * `videoOnlyStreams` and `audioStreams` extracted by NewPipeExtractor or YouTube InnerTube.
 *
 * Why this delivers LibreTube-grade video playback in Media3/ExoPlayer:
 *  - Uses exact `SegmentBase indexRange` + `Initialization range` byte offsets so ExoPlayer
 *    fetches tiny ~1 KB `moov`/`sidx` headers first and streams clean rolling segments on demand.
 *  - Enables native Media3 Adaptive Bitrate (ABR), zero-stutter seeking, rock-solid A/V sync,
 *    and instant enforcement of the user's Settings -> Video Quality resolution cap!
 */
object LibreTubeDashHelper {

    data class DashVideoRepresentation(
        val itag: Int,
        val url: String,
        val mimeType: String,
        val codecs: String,
        val bitrate: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val initStart: Long,
        val initEnd: Long,
        val indexStart: Long,
        val indexEnd: Long
    ) {
        fun hasValidSegmentRanges(): Boolean =
            url.startsWith("http") &&
                initStart >= 0L && initEnd > initStart &&
                indexStart > 0L && indexEnd > indexStart
    }

    data class DashAudioRepresentation(
        val itag: Int,
        val url: String,
        val mimeType: String,
        val codecs: String,
        val bitrate: Int,
        val sampleRate: Int = 44100,
        val initStart: Long,
        val initEnd: Long,
        val indexStart: Long,
        val indexEnd: Long
    ) {
        fun hasValidSegmentRanges(): Boolean =
            url.startsWith("http") &&
                initStart >= 0L && initEnd > initStart &&
                indexStart > 0L && indexEnd > indexStart
    }

    /**
     * Generates a spec-compliant static MPEG-DASH MPD XML document (matching LibreTube's DashHelper).
     * Returns `null` if there is not at least 1 valid video representation AND 1 valid audio representation
     * with byte-range init/index boxes.
     */
    fun createManifestXml(
        durationSeconds: Long,
        videoStreams: List<DashVideoRepresentation>,
        audioStreams: List<DashAudioRepresentation>
    ): String? {
        val validVideos = videoStreams
            .filter { it.hasValidSegmentRanges() && it.width > 0 && it.height > 0 }
            .distinctBy { "${it.itag}|${it.height}|${baseMimeType(it.mimeType)}" }
        val validAudios = audioStreams
            .filter { it.hasValidSegmentRanges() }
            .distinctBy { "${it.itag}|${baseMimeType(it.mimeType)}" }

        if (validVideos.isEmpty() || validAudios.isEmpty()) return null

        val safeDurationSec = durationSeconds.coerceAtLeast(1L)
        val durationIso = "PT${safeDurationSec}S"

        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.append('\n')
        sb.append(
            """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" """ +
                """profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" """ +
                """minBufferTime="PT1.500S" """ +
                """type="static" """ +
                """mediaPresentationDuration="$durationIso">"""
        )
        sb.append('\n')
        sb.append("""  <Period id="0" start="PT0S" duration="$durationIso">""")
        sb.append('\n')

        var adaptationSetId = 0

        // Group video representations by base MIME type (video/mp4 vs video/webm)
        val videosByMime = validVideos.groupBy { baseMimeType(it.mimeType) }
        // Put video/mp4 (H.264 hardware decoded) first for instant compatibility
        val orderedVideoMimes = videosByMime.keys.sortedBy { if (it == "video/mp4") 0 else 1 }

        for (mime in orderedVideoMimes) {
            val group = videosByMime[mime].orEmpty().sortedByDescending { it.height }
            if (group.isEmpty()) continue
            val maxW = group.maxOf { it.width }
            val maxH = group.maxOf { it.height }
            val maxFps = group.maxOf { it.fps.coerceAtLeast(24) }
            sb.append(
                """    <AdaptationSet id="${adaptationSetId++}" mimeType="$mime" contentType="video" """ +
                    """maxWidth="$maxW" maxHeight="$maxH" maxFrameRate="$maxFps" """ +
                    """subsegmentAlignment="true" subsegmentStartsWithSAP="1">"""
            )
            sb.append('\n')
            for ((idx, v) in group.withIndex()) {
                val repId = if (v.itag > 0) "v_${v.itag}" else "v_${v.height}_$idx"
                val codecAttr = xmlEscape(v.codecs.ifBlank { if (mime == "video/mp4") "avc1.4d401f" else "vp9" })
                val bw = v.bitrate.coerceAtLeast(150_000)
                val fps = v.fps.coerceAtLeast(24)
                sb.append(
                    """      <Representation id="$repId" codecs="$codecAttr" bandwidth="$bw" """ +
                        """width="${v.width}" height="${v.height}" frameRate="$fps">"""
                )
                sb.append('\n')
                sb.append("""        <BaseURL>${xmlEscape(YouTubeChunkedDataSource.stripRangeQueryParam(v.url))}</BaseURL>""")
                sb.append('\n')
                sb.append("""        <SegmentBase indexRange="${v.indexStart}-${v.indexEnd}">""")
                sb.append('\n')
                sb.append("""          <Initialization range="${v.initStart}-${v.initEnd}"/>""")
                sb.append('\n')
                sb.append("""        </SegmentBase>""")
                sb.append('\n')
                sb.append("""      </Representation>""")
                sb.append('\n')
            }
            sb.append("""    </AdaptationSet>""")
            sb.append('\n')
        }

        // Group audio representations by base MIME type (audio/mp4 M4A first, then audio/webm Opus)
        val audiosByMime = validAudios.groupBy { baseMimeType(it.mimeType) }
        val orderedAudioMimes = audiosByMime.keys.sortedBy { if (it == "audio/mp4") 0 else 1 }

        for (mime in orderedAudioMimes) {
            val group = audiosByMime[mime].orEmpty().sortedByDescending { it.bitrate }
            if (group.isEmpty()) continue
            sb.append(
                """    <AdaptationSet id="${adaptationSetId++}" mimeType="$mime" contentType="audio" """ +
                    """lang="und" subsegmentAlignment="true" subsegmentStartsWithSAP="1">"""
            )
            sb.append('\n')
            sb.append("""      <Role schemeIdUri="urn:mpeg:dash:role:2011" value="main"/>""")
            sb.append('\n')
            for ((idx, a) in group.withIndex()) {
                val repId = if (a.itag > 0) "a_${a.itag}" else "a_${a.bitrate}_$idx"
                val codecAttr = xmlEscape(a.codecs.ifBlank { if (mime == "audio/mp4") "mp4a.40.2" else "opus" })
                val bw = a.bitrate.coerceAtLeast(48_000)
                val sr = a.sampleRate.coerceAtLeast(44100)
                sb.append(
                    """      <Representation id="$repId" codecs="$codecAttr" bandwidth="$bw" audioSamplingRate="$sr">"""
                )
                sb.append('\n')
                sb.append("""        <AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="2"/>""")
                sb.append('\n')
                sb.append("""        <BaseURL>${xmlEscape(YouTubeChunkedDataSource.stripRangeQueryParam(a.url))}</BaseURL>""")
                sb.append('\n')
                sb.append("""        <SegmentBase indexRange="${a.indexStart}-${a.indexEnd}">""")
                sb.append('\n')
                sb.append("""          <Initialization range="${a.initStart}-${a.initEnd}"/>""")
                sb.append('\n')
                sb.append("""        </SegmentBase>""")
                sb.append('\n')
                sb.append("""      </Representation>""")
                sb.append('\n')
            }
            sb.append("""    </AdaptationSet>""")
            sb.append('\n')
        }

        sb.append("""  </Period>""")
        sb.append('\n')
        sb.append("""</MPD>""")
        return sb.toString()
    }

    /**
     * Synthesizes a LibreTube MPEG-DASH MPD XML capped at a specific target resolution height
     * (e.g., 720p, 480p, 360p) while prioritizing H.264 MP4 hardware decoding and M4A audio.
     */
    fun createQualityCappedManifestXml(
        durationSeconds: Long,
        videoStreams: List<DashVideoRepresentation>,
        audioStreams: List<DashAudioRepresentation>,
        targetHeight: Int
    ): String? {
        if (targetHeight == Int.MAX_VALUE) {
            return createManifestXml(durationSeconds, videoStreams, audioStreams)
        }
        val validVideos = videoStreams.filter { it.hasValidSegmentRanges() && it.width > 0 && it.height > 0 }
        if (validVideos.isEmpty()) return null

        val exactOrLower = validVideos.filter { it.height == targetHeight }
            .ifEmpty {
                val maxAvailableUnder = validVideos.filter { it.height <= targetHeight }.maxOfOrNull { it.height }
                if (maxAvailableUnder != null) {
                    validVideos.filter { it.height == maxAvailableUnder }
                } else {
                    val minAvailableAbove = validVideos.minOf { it.height }
                    validVideos.filter { it.height == minAvailableAbove }
                }
            }
        return createManifestXml(durationSeconds, exactOrLower, audioStreams)
    }

    /**
     * Parses a synthesized MPEG-DASH XML string directly into a Media3 [DashManifest] in memory.
     */
    @OptIn(UnstableApi::class)
    fun parseDashManifest(mpdXml: String, baseUri: String = "https://www.youtube.com/"): DashManifest? {
        return runCatching {
            val bytes = mpdXml.toByteArray(Charsets.UTF_8)
            DashManifestParser().parse(Uri.parse(baseUri), ByteArrayInputStream(bytes))
        }.getOrNull()
    }

    fun toDataUri(mpdXml: String): Uri {
        val encoded = Base64.encodeToString(mpdXml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return Uri.parse("data:application/dash+xml;charset=utf-8;base64,$encoded")
    }

    private fun VideoQualityOption.isAutoAdaptiveOption(): Boolean =
        isHls || (isDash && label.startsWith("Auto", ignoreCase = true))

    /**
     * Selects the exact default [VideoQualityOption] index matching the user's Settings -> Video Quality.
     *
     * - [VideoQualityPreference.AUTO]: prefers LibreTube Adaptive DASH ("Auto (DASH)") or HLS ("Auto (HD)"),
     *   otherwise picks crisp 720p HD (or highest available <= 1080p).
     * - Specific resolution (1080p / 720p / 480p / 360p / 240p / 144p):
     *   1. Exact explicit resolution match (`height == maxHeight`, whether DASH-capped or direct MP4).
     *   2. Closest explicit resolution `<= maxHeight` (e.g., 1080p preference -> 720p).
     *   3. Adaptive "Auto (DASH)" / "Auto (HD)" stream (ExoPlayer applies `setMaxVideoSize`).
     *   4. Closest available resolution.
     */
    fun selectOptionIndexForQuality(
        options: List<VideoQualityOption>,
        preference: VideoQualityPreference,
        autoFallbackTargetHeight: Int = 720
    ): Int {
        if (options.isEmpty()) return 0

        if (preference == VideoQualityPreference.AUTO) {
            val desiredHeight = autoFallbackTargetHeight.coerceIn(144, 1080)
            if (desiredHeight <= 480) {
                options.indexOfFirst { !it.isAutoAdaptiveOption() && it.height == desiredHeight }
                    .takeIf { it >= 0 }?.let { return it }
                options.indices.filter { !options[it].isAutoAdaptiveOption() && options[it].height in 144..desiredHeight }
                    .maxByOrNull { options[it].height }
                    ?.let { return it }
            }
            options.indexOfFirst { it.isDash && it.label.startsWith("Auto", ignoreCase = true) }
                .takeIf { it >= 0 }?.let { return it }
            options.indexOfFirst { it.isDash }.takeIf { it >= 0 }?.let { return it }
            options.indexOfFirst { it.isHls }.takeIf { it >= 0 }?.let { return it }
            options.indexOfFirst { !it.isAutoAdaptiveOption() && it.height == desiredHeight }.takeIf { it >= 0 }?.let { return it }
            options.indices.filter { !options[it].isAutoAdaptiveOption() && options[it].height in 144..desiredHeight }
                .maxByOrNull { options[it].height }
                ?.let { return it }
            options.indices.filter { !options[it].isAutoAdaptiveOption() && options[it].height <= 1080 }
                .minByOrNull { options[it].height }
                ?.let { return it }
            return 0
        }

        val target = preference.maxHeight

        // 1. Exact resolution match (explicit 1080p / 720p / 480p / 360p / 240p / 144p, DASH-backed or progressive)
        options.indexOfFirst { !it.isAutoAdaptiveOption() && it.height == target }
            .takeIf { it >= 0 }
            ?.let { return it }

        // 2. Closest explicit stream <= target height (e.g., user picked 1080p but video maxes out at 720p)
        val explicitBelowOrEqual = options.indices
            .filter { !options[it].isAutoAdaptiveOption() && options[it].height in 144..target }
            .maxByOrNull { options[it].height }
        if (explicitBelowOrEqual != null) return explicitBelowOrEqual

        // 3. Adaptive DASH / HLS stream (ExoPlayer applies setMaxVideoSize(Int.MAX_VALUE, target)!)
        options.indexOfFirst { it.isDash }.takeIf { it >= 0 }?.let { return it }
        options.indexOfFirst { it.isHls }.takeIf { it >= 0 }?.let { return it }

        // 4. Smallest available stream above target (never fail to play!)
        return options.indices.minByOrNull { kotlin.math.abs(options[it].height - target) } ?: 0
    }

    fun baseMimeType(rawMime: String): String {
        val clean = rawMime.substringBefore(";").trim().lowercase(Locale.ROOT)
        return when {
            clean.contains("mp4") && clean.startsWith("video") -> "video/mp4"
            clean.contains("webm") && clean.startsWith("video") -> "video/webm"
            clean.contains("mp4") && clean.startsWith("audio") -> "audio/mp4"
            clean.contains("webm") && clean.startsWith("audio") -> "audio/webm"
            clean.isNotBlank() -> clean
            else -> "video/mp4"
        }
    }

    fun extractCodecsFromMime(rawMime: String): String {
        val match = Regex("""codecs\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE).find(rawMime)
        return match?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun xmlEscape(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
