package com.example

import com.example.data.remote.BotBypassAudioResolver
import com.example.model.ResolvedVideoStream
import com.example.model.VideoQualityOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotBypassAudioResolverTest {

    @Test
    fun exactSameSongWithMovieSuffixAndSharedArtistMatches() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Kesariya",
            rawWantArtist = "Arijit Singh, Pritam",
            wantDurationSec = 268,
            candTitle = "Kesariya (From \"Brahmastra\")",
            candArtist = "Pritam, Arijit Singh, Amitabh Bhattacharya",
            candDurationSec = 268
        )
        assertTrue("Expected strict match >= 0.74, got $score", score >= 0.74)
    }

    @Test
    fun songTitleDashMovieFromRecordLabelMatchesSameSong() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Kesariya - Brahmastra | Ranbir Kapoor | Alia Bhatt | Pritam | Arijit Singh",
            rawWantArtist = "Sony Music India",
            wantDurationSec = 270,
            candTitle = "Kesariya (From \"Brahmastra\")",
            candArtist = "Pritam, Arijit Singh",
            candDurationSec = 268
        )
        assertTrue("Expected record-label upload with singer in pipe metadata to match, got $score", score >= 0.74)
    }

    @Test
    fun songTitleDashMovieNeverMatchesDifferentSongFromSameMovie() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Kesariya - Brahmastra",
            rawWantArtist = "Sony Music India",
            wantDurationSec = 268,
            candTitle = "Deva Deva (From \"Brahmastra\")",
            candArtist = "Pritam, Arijit Singh",
            candDurationSec = 279
        )
        assertEquals("Different song from same movie must be hard-rejected", 0.0, score, 0.0001)
    }

    @Test
    fun artistDashSongTitleMatchesExactStudioTrack() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Arijit Singh - Tum Hi Ho (Full Video)",
            rawWantArtist = "T-Series",
            wantDurationSec = 262,
            candTitle = "Tum Hi Ho",
            candArtist = "Arijit Singh",
            candDurationSec = 262
        )
        assertTrue("Expected Artist - Song format to match, got $score", score >= 0.74)
    }

    @Test
    fun sameArtistDifferentSongIsRejected() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Channa Mereya",
            rawWantArtist = "Arijit Singh",
            wantDurationSec = 289,
            candTitle = "Ae Dil Hai Mushkil",
            candArtist = "Arijit Singh",
            candDurationSec = 269
        )
        assertEquals("Different song by same artist must be rejected", 0.0, score, 0.0001)
    }

    @Test
    fun sameTitleDifferentArtistIsRejected() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Alone",
            rawWantArtist = "Alan Walker",
            wantDurationSec = 161,
            candTitle = "Alone",
            candArtist = "Marshmello",
            candDurationSec = 274
        )
        assertEquals("Same title by different artist must be rejected", 0.0, score, 0.0001)
    }

    @Test
    fun sharedSingleCommonWordIsRejected() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Dil Diyan Gallan",
            rawWantArtist = "Atif Aslam",
            wantDurationSec = 260,
            candTitle = "Dil To Pagal Hai",
            candArtist = "Lata Mangeshkar",
            candDurationSec = 330
        )
        assertEquals("Partial overlap on common word 'Dil' must be rejected", 0.0, score, 0.0001)
    }

    @Test
    fun originalSongRejectsLofiRemixSlowedKaraokeAndCover() {
        val variants = listOf(
            "Tum Hi Ho (Lofi Flip)" to "Arijit Singh",
            "Tum Hi Ho - Slowed & Reverb" to "Arijit Singh",
            "Tum Hi Ho (DJ Remix)" to "Arijit Singh",
            "Tum Hi Ho (Karaoke)" to "Arijit Singh",
            "Tum Hi Ho (Acoustic Cover)" to "Arijit Singh",
            "Tum Hi Ho" to "Karaoke Hits India"
        )
        for ((candTitle, candArtist) in variants) {
            val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
                rawWantTitle = "Tum Hi Ho",
                rawWantArtist = "Arijit Singh",
                wantDurationSec = 262,
                candTitle = candTitle,
                candArtist = candArtist,
                candDurationSec = 260
            )
            assertEquals("Original song must reject variant '$candTitle' by '$candArtist'", 0.0, score, 0.0001)
        }
    }

    @Test
    fun lofiOrSlowedRequestRejectsPlainStudioOriginal() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Zara Zara - Lofi",
            rawWantArtist = "JalRaj",
            wantDurationSec = 215,
            candTitle = "Zara Zara",
            candArtist = "Bombay Jayashri",
            candDurationSec = 298
        )
        assertEquals("Lofi request must not match original studio version", 0.0, score, 0.0001)
    }

    @Test
    fun wildlyDifferentDurationJukeboxOrMashupIsRejected() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Blinding Lights",
            rawWantArtist = "The Weeknd",
            wantDurationSec = 200,
            candTitle = "Blinding Lights",
            candArtist = "The Weeknd",
            candDurationSec = 540
        )
        assertEquals("Wildly different duration must be rejected", 0.0, score, 0.0001)
    }

    @Test
    fun ambiguousSingleWordFromGenericUploaderWithoutArtistConfirmationIsRejected() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Alone",
            rawWantArtist = "YouTube Music",
            wantDurationSec = 200,
            candTitle = "Alone",
            candArtist = "Some Other Artist",
            candDurationSec = 205
        )
        assertEquals("Ambiguous single-word title without artist match must be rejected", 0.0, score, 0.0001)
    }

    @Test
    fun hindiPunjabiTransliterationSpellingVariantsMatchSameSong() {
        val cases = listOf(
            Triple("Raataan Lambiyan", "Jubin Nautiyal, Asees Kaur", "Rataan Lambiyaan"),
            Triple("Pehla Pyaar", "Armaan Malik", "Pehla Pyar"),
            Triple("Kesariya", "Arijit Singh", "Keshariya")
        )
        for ((wantTitle, artist, candTitle) in cases) {
            val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
                rawWantTitle = wantTitle,
                rawWantArtist = artist,
                wantDurationSec = 230,
                candTitle = candTitle,
                candArtist = artist,
                candDurationSec = 231
            )
            assertTrue("Expected transliteration '$wantTitle' <-> '$candTitle' to match >= 0.74, got $score", score >= 0.74)
        }
    }

    @Test
    fun extraArtistCreditsEnablesComposerVsSingerMatch() {
        val score = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Apna Bana Le",
            rawWantArtist = "Arijit Singh",
            wantDurationSec = 261,
            candTitle = "Apna Bana Le (From \"Bhediya\")",
            candArtist = "Sachin-Jigar",
            candDurationSec = 261,
            candExtraArtistCredits = "Sachin-Jigar, Arijit Singh, Amitabh Bhattacharya"
        )
        assertTrue("Expected match via extraArtistCredits >= 0.74, got $score", score >= 0.74)
    }

    @Test
    fun candidateSongDashMovieMatchesSameSongAndRejectsOtherSong() {
        val sameScore = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Tum Hi Ho",
            rawWantArtist = "Arijit Singh",
            wantDurationSec = 262,
            candTitle = "Tum Hi Ho - Aashiqui 2",
            candArtist = "Arijit Singh, Mithoon",
            candDurationSec = 262
        )
        assertTrue("Expected candidate 'Song - Movie' to match >= 0.74, got $sameScore", sameScore >= 0.74)

        val diffScore = BotBypassAudioResolver.evaluateCrossCatalogMatch(
            rawWantTitle = "Tum Hi Ho",
            rawWantArtist = "Arijit Singh",
            wantDurationSec = 262,
            candTitle = "Sunn Raha Hai - Aashiqui 2",
            candArtist = "Arijit Singh, Mithoon",
            candDurationSec = 265
        )
        assertEquals("Different song from same movie must still be rejected", 0.0, diffScore, 0.0001)
    }

    @Test
    fun cacheVerifiedVideoStreamAudioStoresPlayableAudioAndRejectsEmbeds() {
        val validVideoId = "dQw4w9WgXcQ"
        val embedVideoId = "9bZkp7q19f0"

        BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(
            ResolvedVideoStream(
                videoId = validVideoId,
                options = listOf(
                    VideoQualityOption(
                        label = "720p",
                        height = 720,
                        videoUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                        audioUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=140"
                    )
                ),
                audioOnlyUrl = "https://rr1---sn.googlevideo.com/videoplayback?itag=140&clen=4000000",
                audioCodecLabel = "M4A",
                resolvedVia = "NewPipe Video",
                durationMs = 212_000L,
                isEmbeddedFallback = false
            )
        )

        val cached = BotBypassAudioResolver.getCachedVerifiedVideoAudio(validVideoId)
        assertNotNull(cached)
        assertEquals("M4A", cached?.audioCodecLabel)
        assertEquals(212_000L, cached?.durationMs)

        BotBypassAudioResolver.cacheVerifiedVideoStreamAudio(
            ResolvedVideoStream(
                videoId = embedVideoId,
                options = emptyList(),
                audioOnlyUrl = "https://www.youtube.com/embed/$embedVideoId",
                audioCodecLabel = "M4A",
                resolvedVia = "Embed",
                isEmbeddedFallback = true
            )
        )
        assertNull(BotBypassAudioResolver.getCachedVerifiedVideoAudio(embedVideoId))
    }
}

