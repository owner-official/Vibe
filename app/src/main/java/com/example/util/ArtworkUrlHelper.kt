package com.example.util

import java.io.File

/**
 * Normalizes and upgrades album/song cover & artist avatar URLs across all music engines
 * (YouTube Music, YouTube Video, JioSaavn, Apple/iTunes, Deezer, Piped) AND preserves
 * locally cached offline cover art (`file://`, `content://`, or absolute paths) so covers
 * always render sharply both online and completely offline.
 */
object ArtworkUrlHelper {

    private val saavnSmallSizeRegex = Regex("""([_-])(50|70|100|150|200|250)x\2""")
    private val itunesSizeRegex = Regex("""/\d{2,4}x\d{2,4}bb\.""")
    private val deezerSizeRegex = Regex("""/(56|120|250|500|1000)x\1-""")
    private val ytimgPathRegex = Regex("""https?://(i\d*\.ytimg\.com|img\.youtube\.com)/vi(_webp)?/([^/?]+)/([^/?]+).*""")

    fun isLocalUri(rawUrl: String?): Boolean {
        val raw = rawUrl?.trim().orEmpty()
        return raw.startsWith("file://", ignoreCase = true) ||
            raw.startsWith("content://", ignoreCase = true) ||
            raw.startsWith("/")
    }

    /**
     * Converts an artwork string into the fastest, most reliable Coil data model:
     * a direct [File] for local offline covers (`file://` or `/...`), or a size-tuned URL string.
     */
    @JvmOverloads
    fun toCoilModel(rawUrl: String?, targetMaxPx: Int = 1080): Any? {
        val upgraded = upgrade(rawUrl, targetMaxPx) ?: return null
        if (upgraded.startsWith("file://", ignoreCase = true)) {
            val filePath = upgraded.removePrefix("file://").removePrefix("FILE://")
            val file = File(filePath)
            return if (file.exists() && file.length() > 0L) file else null
        }
        return upgraded
    }

    @JvmOverloads
    fun upgrade(rawUrl: String?, targetMaxPx: Int = 1080): String? {
        val raw = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null

        // Preserve local offline cover art & content URIs untouched!
        if (raw.startsWith("file://", ignoreCase = true)) {
            val path = raw.removePrefix("file://").removePrefix("FILE://")
            return if (File(path).exists()) raw else null
        }
        if (raw.startsWith("content://", ignoreCase = true)) {
            return raw
        }
        if (raw.startsWith("/")) {
            return if (File(raw).exists()) "file://$raw" else null
        }

        if (!raw.startsWith("http", ignoreCase = true)) return null
        val url = if (raw.startsWith("http://", ignoreCase = true)) {
            "https://" + raw.removePrefix("http://")
        } else {
            raw
        }

        val isThumbnailRequest = targetMaxPx <= 420
        val isMidResRequest = targetMaxPx in 421..720

        // 1. Google / YouTube Music FIFE artwork & artist avatars
        if (url.contains("lh3.googleusercontent.com", ignoreCase = true) ||
            url.contains("yt3.googleusercontent.com", ignoreCase = true) ||
            url.contains("yt3.ggpht.com", ignoreCase = true)
        ) {
            val lastSlashIdx = url.lastIndexOf('/')
            val eqIdx = url.lastIndexOf('=')
            if (eqIdx > lastSlashIdx && eqIdx > 0) {
                val base = url.substring(0, eqIdx)
                val params = url.substring(eqIdx + 1)
                return if (params.contains("-c-k") || url.contains("yt3.", ignoreCase = true)) {
                    val avatarSize = when {
                        targetMaxPx <= 220 -> 200
                        isThumbnailRequest -> 320
                        isMidResRequest -> 540
                        else -> 800
                    }
                    "$base=s$avatarSize-c-k-c0x00ffffff-no-rj"
                } else {
                    val thumbSize = when {
                        targetMaxPx <= 220 -> 240
                        isThumbnailRequest -> 360
                        isMidResRequest -> 600
                        else -> 1080
                    }
                    val jpegQ = when {
                        isThumbnailRequest -> 84
                        isMidResRequest -> 88
                        else -> 95
                    }
                    "$base=w$thumbSize-h$thumbSize-l$jpegQ-rj"
                }
            }
            return url
        }

        // 2. YouTube Video thumbnails: lists use hqdefault.jpg (always exists -> zero 404 retry storms & 12x smaller);
        //    mid-res uses sddefault.jpg; full-screen flagship hero art keeps maxresdefault.jpg with graceful fallback.
        val ytMatch = ytimgPathRegex.matchEntire(url)
        if (ytMatch != null) {
            val videoId = ytMatch.groupValues[3]
            val file = ytMatch.groupValues[4].lowercase()
            if (videoId.isNotBlank() &&
                (file.startsWith("default") ||
                    file.startsWith("mqdefault") ||
                    file.startsWith("hqdefault") ||
                    file.startsWith("sddefault") ||
                    file.startsWith("hq720") ||
                    file.startsWith("maxresdefault"))
            ) {
                val variant = when {
                    targetMaxPx <= 220 -> "mqdefault.jpg"
                    isThumbnailRequest -> "hqdefault.jpg"
                    isMidResRequest -> "sddefault.jpg"
                    else -> "maxresdefault.jpg"
                }
                return "https://i.ytimg.com/vi/$videoId/$variant"
            }
        }

        // 3. JioSaavn CDN thumbnails -> 150x150 for list rows/miniplayer, crisp 500x500 for cards/hero
        if (url.contains("saavncdn.com", ignoreCase = true)) {
            val saavnSize = if (targetMaxPx <= 220) "150x150" else "500x500"
            return saavnSmallSizeRegex.replace(url) { mr -> "${mr.groupValues[1]}$saavnSize" }
        }

        // 4. Apple Music / iTunes artwork -> 300x300bb for thumbnails, 600x600bb mid-res, 800x800bb hero
        if (url.contains("mzstatic.com", ignoreCase = true)) {
            val itunesSize = when {
                isThumbnailRequest -> "/300x300bb."
                isMidResRequest -> "/600x600bb."
                else -> "/800x800bb."
            }
            return itunesSizeRegex.replace(url, itunesSize)
        }

        // 5. Deezer CDN artwork -> 250x250 for thumbnails, 500x500 mid-res, 1000x1000 hero
        if (url.contains("dzcdn.net", ignoreCase = true)) {
            val deezerSize = when {
                isThumbnailRequest -> "/250x250-"
                isMidResRequest -> "/500x500-"
                else -> "/1000x1000-"
            }
            return deezerSizeRegex.replace(url, deezerSize)
        }

        return url
    }

    /**
     * Ordered candidate list for offline cover art download so a missing `maxresdefault.jpg`
     * automatically falls back to `sddefault.jpg`, `hqdefault.jpg`, and the original URL.
     */
    fun buildDownloadCandidates(rawUrl: String?): List<String> {
        val raw = rawUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return emptyList()
        val list = linkedSetOf<String>()
        val upgraded = upgrade(raw)
        if (!upgraded.isNullOrBlank()) {
            list += upgraded
            if (upgraded.contains("/maxresdefault.jpg")) {
                list += upgraded.replace("/maxresdefault.jpg", "/sddefault.jpg")
                list += upgraded.replace("/maxresdefault.jpg", "/hqdefault.jpg")
            } else if (upgraded.contains("/sddefault.jpg")) {
                list += upgraded.replace("/sddefault.jpg", "/hqdefault.jpg")
            }
        }
        val normalizedRaw = if (raw.startsWith("http://", ignoreCase = true)) {
            "https://" + raw.removePrefix("http://")
        } else raw
        list += normalizedRaw
        return list.toList()
    }

    /**
     * If a high-res YouTube `maxresdefault.jpg` returns HTTP 404 for an older upload,
     * steps down cleanly to `sddefault.jpg` (640x480) -> `hqdefault.jpg` (480x360) -> original URL.
     */
    fun nextFallback(failedUrl: String?, originalUrl: String?): String? {
        val current = failedUrl ?: return null
        if (current.contains("/maxresdefault.jpg")) {
            return current.replace("/maxresdefault.jpg", "/sddefault.jpg")
        }
        if (current.contains("/sddefault.jpg")) {
            return current.replace("/sddefault.jpg", "/hqdefault.jpg")
        }
        val orig = originalUrl?.trim()?.takeIf { it.startsWith("http") && it != current }
        return orig
    }
}
