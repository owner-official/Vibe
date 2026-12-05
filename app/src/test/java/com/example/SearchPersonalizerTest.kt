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
}
