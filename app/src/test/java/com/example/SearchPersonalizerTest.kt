package com.example

import com.example.data.SearchPersonalizer
import com.example.model.Track
import com.example.model.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPersonalizerTest {

    private fun track(
        id: String,
        title: String,
        artist: String,
        plays: Long = 0L,
        duration: Int = 210
    ) = Track(
        id = id,
        title = title,
        artistName = artist,
        artistId = "art_$id",
        artworkUrl = "https://example.com/art.jpg",
        streamUrl = "catalog://deezer/$id",
        durationSeconds = duration,
        playCount = plays,
        source = TrackSource.CATALOG_HD
    )

    @Test
    fun exactTitleMatchBeatsHighViewCountSong() {
        val exact = track(id = "exact", title = "Tum Se", artist = "Sachin-Jigar", plays = 1_200L)
        val megaViralPartial = track(id = "viral", title = "Tum Hi Ho", artist = "Arijit Singh", plays = 950_000_000L)
        val unrelatedMega = track(id = "other", title = "Shape of You", artist = "Ed Sheeran", plays = 2_000_000_000L)

        val profile = SearchPersonalizer.buildTasteProfile(
            listenHistory = emptyList(),
            likedTracks = emptyList(),
            downloadedTracks = emptyList(),
            subscribedArtists = emptyList(),
            localAudioTracks = emptyList(),
            searchHistory = emptyList()
        )

        val result = SearchPersonalizer.rankTracks(
            tracks = listOf(unrelatedMega, megaViralPartial, exact),
            query = "tum se",
            tasteProfile = profile
        )

        assertEquals("exact", result.tracks.first().id)
    }

    @Test
    fun personalizationBoostsMatchingFavoriteArtistOverGenericMatch() {
        val favoriteArtistTrack = track(id = "fav", title = "Tere Bina", artist = "A.R. Rahman")
        val genericTrack = track(id = "gen", title = "Tere Bina", artist = "Other Artist")

        val likedHistory = listOf(
            track(id = "h1", title = "Kun Faya Kun", artist = "A.R. Rahman"),
            track(id = "h2", title = "Nadaan Parindey", artist = "A.R. Rahman")
        )
        val profile = SearchPersonalizer.buildTasteProfile(
            listenHistory = likedHistory,
            likedTracks = likedHistory,
            downloadedTracks = emptyList(),
            subscribedArtists = emptyList(),
            localAudioTracks = emptyList(),
            searchHistory = emptyList()
        )

        val result = SearchPersonalizer.rankTracks(
            tracks = listOf(genericTrack, favoriteArtistTrack),
            query = "tere bina",
            tasteProfile = profile
        )

        assertEquals("fav", result.tracks.first().id)
        assertTrue(result.personalizedTrackIds.contains("fav"))
    }

    @Test
    fun typoTolerantSearchFindsStudioTrackAboveSlowedVariant() {
        val official = track(id = "off", title = "Blinding Lights", artist = "The Weeknd")
        val slowed = track(id = "slow", title = "Blinding Lights (Slowed + Reverb)", artist = "Remix Channel")

        val result = SearchPersonalizer.rankTracks(
            tracks = listOf(slowed, official),
            query = "blidning lights",
            tasteProfile = SearchPersonalizer.buildTasteProfile(
                emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()
            )
        )

        assertEquals("off", result.tracks.first().id)
    }

    @Test
    fun unicodeAsianScriptQueriesMatchNativeTitles() {
        val emptyProfile = SearchPersonalizer.buildTasteProfile(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()
        )
        val hindiTarget = track(id = "hi_1", title = "केसरिया (ब्रह्मास्त्र)", artist = "अरिजीत सिंह")
        val unrelated = track(id = "en_1", title = "Kesariya Remix", artist = "Random DJ")

        val hindiResult = SearchPersonalizer.rankTracks(
            tracks = listOf(unrelated, hindiTarget),
            query = "केसरिया",
            tasteProfile = emptyProfile
        )
        assertEquals("hi_1", hindiResult.tracks.first().id)

        val koreanTarget = track(id = "kr_1", title = "봄날 (Spring Day)", artist = "BTS")
        val koreanOther = track(id = "kr_2", title = "Dynamite", artist = "BTS")
        val koreanResult = SearchPersonalizer.rankTracks(
            tracks = listOf(koreanOther, koreanTarget),
            query = "봄날",
            tasteProfile = emptyProfile
        )
        assertEquals("kr_1", koreanResult.tracks.first().id)
    }

    @Test
    fun hinglishAndSpaceCollapsedPhoneticQueriesFindDesiredArtistAndSong() {
        val emptyProfile = SearchPersonalizer.buildTasteProfile(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()
        )
        val sidhu = track(id = "sidhu", title = "295", artist = "Sidhu Moose Wala")
        val distractor = track(id = "dist", title = "295 Beats", artist = "Type Beat Maker")

        val sidhuResult = SearchPersonalizer.rankTracks(
            tracks = listOf(distractor, sidhu),
            query = "sidhu moosewala",
            tasteProfile = emptyProfile
        )
        assertEquals("sidhu", sidhuResult.tracks.first().id)

        val arijit = track(id = "arijit", title = "Kesariya", artist = "Arijit Singh")
        val other = track(id = "other", title = "Random Melody", artist = "Unknown")

        val arijitResult = SearchPersonalizer.rankTracks(
            tracks = listOf(other, arijit),
            query = "arjit singh keshariya",
            tasteProfile = emptyProfile
        )
        assertEquals("arijit", arijitResult.tracks.first().id)
    }

    @Test
    fun movieOrSoundtrackNameInParenthesesMatchesWithoutPenalty() {
        val emptyProfile = SearchPersonalizer.buildTasteProfile(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()
        )
        val streeOst = track(
            id = "stree2",
            title = "Aaj Ki Raat (From \"Stree 2\")",
            artist = "Madhubanti Bagchi, Divya Kumar, Sachin-Jigar"
        )
        val unrelated = track(id = "other", title = "Random Song", artist = "Artist 2")

        val result = SearchPersonalizer.rankTracks(
            tracks = listOf(unrelated, streeOst),
            query = "stree 2",
            tasteProfile = emptyProfile
        )
        assertEquals("stree2", result.tracks.first().id)
    }

    @Test
    fun topResultSemanticTrustRanksOfficialResultFirstWhileBlockingSpam() {
        val emptyProfile = SearchPersonalizer.buildTasteProfile(
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()
        )
        val officialTop = track(id = "ytm_top", title = "Chaleya", artist = "Anirudh Ravichander, Arijit Singh")
        val spamTop = track(id = "ytm_spam", title = "Chaleya (Nightcore Karaoke Ringtone)", artist = "Spam Channel")
        val generic = track(id = "generic", title = "Jawan Theme", artist = "Anirudh Ravichander")

        val result = SearchPersonalizer.rankTracks(
            tracks = listOf(generic, spamTop, officialTop),
            query = "jawan song",
            tasteProfile = emptyProfile,
            topResultIds = setOf("ytm_top", "ytm_spam")
        )
        assertEquals("ytm_top", result.tracks.first().id)
    }
}

