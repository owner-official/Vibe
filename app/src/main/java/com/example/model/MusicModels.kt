package com.example.model

import androidx.compose.runtime.Immutable

enum class TrackSource {
    CATALOG_HD,
    YOUTUBE_MUSIC,
    SAAVN_HD,
    SOUNDCLOUD,
    LIBRETUBE_LOCAL,
    PIPED,
    AUDIUS,
    LOCAL
}

enum class StreamSourceMode(val label: String, val subtitle: String) {
    YOUTUBE_MUSIC(
        "YouTube Music (InnerTube HD)",
        "Official YouTube Music charts, search & full-length songs via multi-client InnerTube + NewPipe"
    ),
    SAAVN_HD(
        "JioSaavn HD (Free Full Songs)",
        "320kbps full-length mainstream songs, playlists & artists — zero keys, zero bot checks"
    ),
    AUDIUS(
        "Audius Open Network",
        "Decentralized full-length electronic, hip-hop & indie music via api.audius.co"
    ),
    LIBRETUBE_LOCAL(
        "LibreTube Local (NewPipe)",
        "Direct YouTube extraction via NewPipeExtractor with smart full-length fallback"
    ),
    PIPED(
        "Piped API Instance",
        "Stream through a privacy-preserving Piped server from LibreTube's live registry"
    )
}

enum class AudioQualityPreference(
    val label: String,
    val subtitle: String,
    val badge: String,
    val targetKbps: Int,
    val dataUsageLabel: String
) {
    AUTO(
        label = "Auto (Network Adaptive)",
        subtitle = "Adjusts audio quality automatically to your internet speed",
        badge = "AUTO",
        targetKbps = 256,
        dataUsageLabel = "Smart"
    ),
    LOSSLESS(
        label = "Hi-Res / Max",
        subtitle = "Highest available stream bitrate & studio clarity",
        badge = "MAX",
        targetKbps = 320,
        dataUsageLabel = "~2.4 MB/min"
    ),
    VERY_HIGH(
        label = "Very High (320 kbps)",
        subtitle = "Crisp studio AAC / MP3 bitrate for headphones",
        badge = "320K",
        targetKbps = 320,
        dataUsageLabel = "~2.3 MB/min"
    ),
    HIGH(
        label = "High (256 kbps)",
        subtitle = "Rich high-fidelity sound for Bluetooth & speakers",
        badge = "256K",
        targetKbps = 256,
        dataUsageLabel = "~1.9 MB/min"
    ),
    MEDIUM(
        label = "Balanced (160 kbps)",
        subtitle = "Great everyday quality with moderate data usage",
        badge = "160K",
        targetKbps = 160,
        dataUsageLabel = "~1.2 MB/min"
    ),
    LOW(
        label = "Data Saver (96 kbps)",
        subtitle = "Fast loading on cellular & low-bandwidth networks",
        badge = "96K",
        targetKbps = 96,
        dataUsageLabel = "~0.7 MB/min"
    ),
    ULTRA_LOW(
        label = "Ultra Saver (48 kbps)",
        subtitle = "Minimum mobile data consumption for travel",
        badge = "48K",
        targetKbps = 48,
        dataUsageLabel = "~0.35 MB/min"
    )
}

enum class AudioFormatPreference(val label: String) {
    AUTO("Auto"),
    M4A("M4A (AAC)"),
    OPUS("WebM (Opus)")
}

enum class VideoQualityPreference(
    val label: String,
    val subtitle: String,
    val badge: String,
    val maxHeight: Int,
    val dataUsageLabel: String,
    val youtubeEmbedQuality: String
) {
    AUTO(
        label = "Auto (Adaptive DASH)",
        subtitle = "LibreTube adaptive streaming — adjusts smoothly to your network",
        badge = "AUTO",
        maxHeight = Int.MAX_VALUE,
        dataUsageLabel = "Smart",
        youtubeEmbedQuality = "auto"
    ),
    P1080(
        label = "Full HD (1080p)",
        subtitle = "Sharp 1080p HD video with studio audio",
        badge = "1080P",
        maxHeight = 1080,
        dataUsageLabel = "~25 MB/min",
        youtubeEmbedQuality = "hd1080"
    ),
    P720(
        label = "HD (720p)",
        subtitle = "Crisp HD video balanced for fast loading",
        badge = "720P",
        maxHeight = 720,
        dataUsageLabel = "~14 MB/min",
        youtubeEmbedQuality = "hd720"
    ),
    P480(
        label = "Standard (480p)",
        subtitle = "Smooth playback with moderate mobile data usage",
        badge = "480P",
        maxHeight = 480,
        dataUsageLabel = "~7 MB/min",
        youtubeEmbedQuality = "large"
    ),
    P360(
        label = "Data Saver (360p)",
        subtitle = "Fast start on mobile networks with low data use",
        badge = "360P",
        maxHeight = 360,
        dataUsageLabel = "~4 MB/min",
        youtubeEmbedQuality = "medium"
    ),
    P240(
        label = "Low Data (240p)",
        subtitle = "Lightweight video for slow connections",
        badge = "240P",
        maxHeight = 240,
        dataUsageLabel = "~2.5 MB/min",
        youtubeEmbedQuality = "small"
    ),
    P144(
        label = "Ultra Saver (144p)",
        subtitle = "Minimum data consumption for weak cellular signal",
        badge = "144P",
        maxHeight = 144,
        dataUsageLabel = "~1.2 MB/min",
        youtubeEmbedQuality = "tiny"
    )
}

@Immutable
data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: String
) {
    val displayLabel: String
        get() = when (category.lowercase()) {
            "sponsor" -> "Sponsor"
            "intro" -> "Intro"
            "outro" -> "Outro / Credits"
            "selfpromo" -> "Self-Promo"
            "interaction" -> "Interaction"
            "music_offtopic" -> "Non-Music"
            else -> category.replaceFirstChar { it.uppercase() }
        }
}

@Immutable
data class TrackChapter(
    val title: String,
    val startMs: Long,
    val thumbnailUrl: String? = null
)

@Immutable
data class LyricLine(
    val timeMs: Long?,
    val text: String
)

@Immutable
data class TrackLyrics(
    val syncedLines: List<LyricLine> = emptyList(),
    val plainLyrics: String = "",
    val isSynced: Boolean = false
)

@Immutable
data class ResolvedAudioStream(
    val url: String,
    val resolvedVia: String,
    val isFallbackMatch: Boolean = false,
    val audioCodecLabel: String = "",
    val bitrateKbps: Int = 0,
    val relatedTracks: List<Track> = emptyList(),
    val chapters: List<TrackChapter> = emptyList(),
    val requestHeaders: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val localArtworkUri: String? = null
)

@Immutable
data class YouTubeVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val thumbnailUrl: String,
    val durationSeconds: Int = 0,
    val viewCountText: String = "",
    val publishedText: String = ""
) {
    fun toAudioTrack(): Track = Track(
        id = videoId,
        title = title,
        artistId = channelId,
        artistName = channelName.ifBlank { "YouTube" },
        artworkUrl = thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
        streamUrl = "yt://$videoId",
        durationSeconds = durationSeconds,
        genre = "YouTube",
        isLocal = false,
        source = TrackSource.YOUTUBE_MUSIC
    )
}

@Immutable
data class VideoQualityOption(
    val label: String,
    val height: Int,
    val videoUrl: String,
    val audioUrl: String? = null,
    val isHls: Boolean = false,
    val isDash: Boolean = false,
    val dashManifestXml: String? = null
)

@Immutable
data class ResolvedVideoStream(
    val videoId: String,
    val options: List<VideoQualityOption>,
    val defaultOptionIndex: Int = 0,
    val audioOnlyUrl: String? = null,
    val audioCodecLabel: String = "",
    val resolvedVia: String = "",
    val requestHeaders: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val aspectRatio: Float = 16f / 9f,
    val isEmbeddedFallback: Boolean = false
)

@Immutable
data class PipedInstanceInfo(
    val name: String,
    val apiUrl: String,
    val locations: String = "",
    val uptime24h: Double = 0.0,
    val upToDate: Boolean = true
)

enum class AppThemeMode(val label: String) {
    SYSTEM("System default"),
    DARK("Obsidian Dark"),
    LIGHT("Daylight")
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class EqualizerPreset(
    val label: String,
    val bandGainsDb: List<Float> // 5 bands: 60Hz, 230Hz, 910Hz, 3.6kHz, 14kHz (-10f..+10f)
) {
    FLAT("Flat", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS_BOOST("Bass Boost", listOf(7f, 4.5f, 0f, 1f, 2f)),
    VOCAL("Vocal Clarity", listOf(-2f, 1f, 5f, 4f, 1f)),
    ELECTRONIC("Electronic", listOf(5.5f, 2f, -1f, 3.5f, 6f)),
    ACOUSTIC("Acoustic", listOf(3f, 2f, 1.5f, 3f, 2.5f)),
    ROCK("Rock", listOf(4.5f, 2f, -1.5f, 3f, 5f)),
    LATE_NIGHT("Late Night", listOf(3f, 1f, -2f, -1f, 1.5f))
}

@Immutable
data class Track(
    val id: String,
    val title: String,
    val artistId: String,
    val artistName: String,
    val artistHandle: String = "",
    val artworkUrl: String? = null,
    val streamUrl: String,
    val durationSeconds: Int = 0,
    val genre: String = "",
    val mood: String = "",
    val playCount: Long = 0L,
    val favoriteCount: Long = 0L,
    val isLocal: Boolean = false,
    val source: TrackSource = TrackSource.AUDIUS,
    val extraArtistCredits: String = ""
)

/**
 * Returns `true` strictly for online YouTube Video tracks (from Videos search / saved YT videos).
 * Regular music tracks (JioSaavn, Audius, Deezer/Apple catalog, YT Music songs, and offline files)
 * return `false` so the Song | Video toggle only appears on real YouTube videos.
 */
fun Track.isYouTubeVideoTrack(): Boolean =
    !isLocal &&
        source != TrackSource.LOCAL &&
        genre.equals("YouTube", ignoreCase = true)

@Immutable
data class Artist(
    val id: String,
    val name: String,
    val handle: String = "",
    val avatarUrl: String? = null,
    val coverUrl: String? = null,
    val bio: String = "",
    val followerCount: Long = 0L,
    val trackCount: Int = 0,
    val isVerified: Boolean = false,
    val source: TrackSource = TrackSource.AUDIUS
)

@Immutable
data class RemotePlaylist(
    val id: String,
    val name: String,
    val description: String = "",
    val creatorName: String = "",
    val creatorId: String = "",
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val isAlbum: Boolean = false,
    val source: TrackSource = TrackSource.AUDIUS
)

@Immutable
data class UserPreferences(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val amoledBlack: Boolean = false,
    val dynamicColor: Boolean = false,
    val coverAdaptiveTheme: Boolean = true,
    val streamSource: StreamSourceMode = StreamSourceMode.YOUTUBE_MUSIC,
    val pipedInstanceUrl: String = "https://pipedapi.kavin.rocks",
    val audioQuality: AudioQualityPreference = AudioQualityPreference.AUTO,
    val videoQuality: VideoQualityPreference = VideoQualityPreference.AUTO,
    val audioFormat: AudioFormatPreference = AudioFormatPreference.AUTO,
    val proxyPipedStreams: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val radioAutoplayEnabled: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val eqPreset: EqualizerPreset = EqualizerPreset.FLAT,
    val pauseListenHistory: Boolean = false,
    val pauseSearchHistory: Boolean = false,
    val autoplayNext: Boolean = true,
    val ownerName: String = "Owner",
    val ownerTagline: String = "Pure vibes · Studio sound",
    val auraModeEnabled: Boolean = false
)

@Immutable
data class PlaybackState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val eqPreset: EqualizerPreset = EqualizerPreset.FLAT,
    val eqBands: List<Float> = EqualizerPreset.FLAT.bandGainsDb,
    val sleepTimerRemainingMs: Long = 0L,
    val sleepTimerEndOfTrack: Boolean = false,
    val playbackSourceLabel: String = "Queue",
    val activeStreamEngine: String = "",
    val audioCodecBadge: String = "",
    val sponsorSegments: List<SponsorSegment> = emptyList(),
    val chapters: List<TrackChapter> = emptyList(),
    val lyrics: TrackLyrics? = null,
    val isLoadingLyrics: Boolean = false,
    val isVideoMode: Boolean = false,
    val isVideoLoading: Boolean = false,
    val isEmbeddedVideoActive: Boolean = false,
    val embeddedVideoId: String? = null,
    val videoAspectRatio: Float = 16f / 9f,
    val videoQualityOptions: List<VideoQualityOption> = emptyList(),
    val selectedVideoQualityIndex: Int = 0,
    val preferredVideoQuality: VideoQualityPreference = VideoQualityPreference.AUTO,
    val videoErrorMessage: String? = null,
    val errorMessage: String? = null,
    val audioSessionId: Int = 0
)

object MusicGenres {
    val all = listOf(
        "All",
        "Bollywood",
        "Punjabi",
        "Hindi Indie",
        "Tamil/Telugu",
        "K-Pop",
        "Pop",
        "Hip-Hop/Rap",
        "Lo-Fi",
        "Electronic",
        "R&B/Soul",
        "Rock",
        "Chill"
    )
}

fun formatDuration(seconds: Int): String {
    if (seconds <= 0) return "0:00"
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) {
        String.format("%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format("%d:%02d", mins, secs)
    }
}

fun formatMillis(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
    return formatDuration(totalSeconds)
}

fun formatCompactCount(count: Long): String {
    return when {
        count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
        count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
        else -> count.toString()
    }
}
