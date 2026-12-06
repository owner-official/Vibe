package com.example.util

/**
 * Normalizes and upgrades album/song cover & artist avatar URLs across all music engines
 * (YouTube Music, YouTube Video, JioSaavn, Apple/iTunes, Deezer, Piped) so covers never look blurry.
 */
object ArtworkUrlHelper {

    private val saavnSmallSizeRegex = Regex("""([_-])(50|70|100|150|200|250)x\2""")
    private val itunesSizeRegex = Regex("""/\d{2,4}x\d{2,4}bb\.""")
    private val deezerSizeRegex = Regex("""/(56|120|250|500)x\1-""")
    private val ytimgPathRegex = Regex("""https?://(i\d*\.ytimg\.com|img\.youtube\.com)/vi(_webp)?/([^/?]+)/([^/?]+).*""")

    fun upgrade(rawUrl: String?): String? {
        val raw = rawUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return null
        val url = if (raw.startsWith("http://", ignoreCase = true)) {
            "https://" + raw.removePrefix("http://")
        } else {
            raw
        }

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
                    "$base=s800-c-k-c0x00ffffff-no-rj"
                } else {
                    "$base=w1080-h1080-l95-rj"
                }
            }
            return url
        }

        // 2. YouTube Video thumbnails (upgrade default/mq/hq/sd to HD maxresdefault.jpg;
        //    ArtworkImage handles instant fallback to sddefault/hqdefault if a track lacks maxres)
        val ytMatch = ytimgPathRegex.matchEntire(url)
        if (ytMatch != null) {
            val videoId = ytMatch.groupValues[3]
            val file = ytMatch.groupValues[4].lowercase()
            if (videoId.isNotBlank() &&
                (file.startsWith("default") ||
                    file.startsWith("mqdefault") ||
                    file.startsWith("hqdefault") ||
                    file.startsWith("sddefault") ||
                    file.startsWith("hq720"))
            ) {
                return "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
            }
        }

        // 3. JioSaavn CDN thumbnails -> crisp 500x500
        if (url.contains("saavncdn.com", ignoreCase = true)) {
            return saavnSmallSizeRegex.replace(url) { mr -> "${mr.groupValues[1]}500x500" }
        }

        // 4. Apple Music / iTunes artwork -> 800x800bb
        if (url.contains("mzstatic.com", ignoreCase = true)) {
            return itunesSizeRegex.replace(url, "/800x800bb.")
        }

        // 5. Deezer CDN artwork -> 1000x1000
        if (url.contains("dzcdn.net", ignoreCase = true)) {
            return deezerSizeRegex.replace(url, "/1000x1000-")
        }

        return url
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
