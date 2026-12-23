package com.example

import com.example.data.remote.LibreTubeAuxiliaryApi
import com.example.data.remote.MusicCatalogSearchClient
import com.example.model.TrackSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeakOptimizationAndSongApiTest {

    @Test
    fun parseDeezerChartTracksJson_extractsTracksAndUpgradesArtwork() {
        val payload = JSONObject().apply {
            put(
                "data",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("id", 987654321L)
                            put("title", "Blinding Lights")
                            put("duration", 200)
                            put("rank", 950000L)
                            put("artist", JSONObject().put("id", 405020L).put("name", "The Weeknd"))
                            put(
                                "album",
                                JSONObject()
                                    .put("title", "After Hours")
                                    .put("cover_big", "https://e-cdns-images.dzcdn.net/images/cover/abc/500x500-000000-80-0-0.jpg")
                            )
                        }
                    )
                }
            )
        }

        val tracks = MusicCatalogSearchClient.parseDeezerChartTracksJson(payload)
        assertEquals(1, tracks.size)
        val track = tracks.first()
        assertEquals("Blinding Lights", track.title)
        assertEquals("The Weeknd", track.artistName)
        assertEquals(200, track.durationSeconds)
        assertEquals(TrackSource.CATALOG_HD, track.source)
        assertEquals("catalog://deezer/987654321", track.streamUrl)
        assertTrue(track.artworkUrl.orEmpty().startsWith("https://"))
    }

    @Test
    fun parseDeezerChartPlaylistsJson_usesRoutablePrefixAndCounts() {
        val payload = JSONObject().apply {
            put(
                "data",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("id", 12345L)
                            put("title", "Global Top 50")
                            put("nb_tracks", 50)
                            put("picture_big", "https://e-cdns-images.dzcdn.net/images/playlist/xyz/500x500.jpg")
                            put("user", JSONObject().put("name", "Deezer Editors"))
                        }
                    )
                }
            )
        }

        val playlists = MusicCatalogSearchClient.parseDeezerChartPlaylistsJson(payload)
        assertEquals(1, playlists.size)
        val pl = playlists.first()
        assertEquals("dz_playlist_12345", pl.id)
        assertEquals("Global Top 50", pl.name)
        assertEquals("Deezer Editors", pl.creatorName)
        assertEquals(50, pl.trackCount)
        assertEquals(TrackSource.CATALOG_HD, pl.source)
    }

    @Test
    fun parseItunesRssTopSongsJson_parsesEntriesDurationAndGenre() {
        val payload = JSONObject().apply {
            put(
                "feed",
                JSONObject().put(
                    "entry",
                    JSONArray().apply {
                        put(
                            JSONObject().apply {
                                put("id", JSONObject().put("attributes", JSONObject().put("im:id", "17200011")))
                                put("im:name", JSONObject().put("label", "Levitating"))
                                put("im:artist", JSONObject().put("label", "Dua Lipa"))
                                put("category", JSONObject().put("attributes", JSONObject().put("label", "Pop")))
                                put(
                                    "im:image",
                                    JSONArray().apply {
                                        put(JSONObject().put("label", "https://is1-ssl.mzstatic.com/image/thumb/100x100bb.jpg"))
                                    }
                                )
                                put(
                                    "link",
                                    JSONArray().apply {
                                        put(
                                            JSONObject().put(
                                                "im:duration",
                                                JSONObject().put("label", "203000")
                                            )
                                        )
                                    }
                                )
                            }
                        )
                    }
                )
            )
        }

        val tracks = MusicCatalogSearchClient.parseItunesRssTopSongsJson(payload)
        assertEquals(1, tracks.size)
        val track = tracks.first()
        assertEquals("it_trk_17200011", track.id)
        assertEquals("Levitating", track.title)
        assertEquals("Dua Lipa", track.artistName)
        assertEquals("Pop", track.genre)
        assertEquals(203, track.durationSeconds)
        assertEquals("catalog://itunes/17200011", track.streamUrl)
        assertEquals(TrackSource.CATALOG_HD, track.source)
        assertTrue(track.artworkUrl.orEmpty().contains("800x800bb") || track.artworkUrl.orEmpty().contains("600x600"))
    }

    @Test
    fun parseLrcText_stripsEnhancedInlineWordTimestampsAndSortsLines() {
        val enhancedLrc = """
            [00:15.50]<00:15.50>Second <00:16.10>line <00:16.40>here
            [00:05.20]<00:05.20>First <00:05.80>line
            [00:09.00]
        """.trimIndent()

        val lines = LibreTubeAuxiliaryApi.parseLrcTextForTest(enhancedLrc)
        assertEquals(2, lines.size)
        assertEquals(5_200L, lines[0].timeMs)
        assertEquals("First line", lines[0].text)
        assertEquals(15_500L, lines[1].timeMs)
        assertEquals("Second line here", lines[1].text)
    }

    @Test
    fun parseLyricsOvhJson_normalizesLineEndingsAndRejectsBlank() {
        val valid = """{"lyrics":"Line one\r\nLine two\r\n"}"""
        val parsed = LibreTubeAuxiliaryApi.parseLyricsOvhJsonForTest(valid)
        assertNotNull(parsed)
        assertEquals("Line one\nLine two", parsed?.plainLyrics)
        org.junit.Assert.assertFalse(parsed?.isSynced ?: true)

        val empty = """{"lyrics":"   \r\n  "}"""
        assertNull(LibreTubeAuxiliaryApi.parseLyricsOvhJsonForTest(empty))
    }
}
