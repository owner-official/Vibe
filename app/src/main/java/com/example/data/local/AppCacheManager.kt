package com.example.data.local

import android.content.Context
import coil.imageLoader
import com.example.data.remote.NetworkModule
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * High-speed in-memory TTL cache + disk cache inspector/cleaner for Owner's Vibe.
 * Keeps feeds, YouTube search results, suggestions, recommendations, and resolved stream URLs
 * instant across tab switches and repeat queries while keeping downloaded offline tracks untouched.
 */
object AppCacheManager {

    private data class CacheEntry<T>(
        val value: T,
        val expiresAtMs: Long
    ) {
        fun isValid(now: Long = System.currentTimeMillis()): Boolean = now < expiresAtMs
    }

    private const val FEED_TTL_MS = 10 * 60 * 1000L
    private const val SEARCH_TTL_MS = 15 * 60 * 1000L
    private const val SUGGESTION_TTL_MS = 30 * 60 * 1000L
    private const val STREAM_TTL_MS = 10 * 60 * 1000L

    private val trendingCache = ConcurrentHashMap<String, CacheEntry<List<Track>>>()
    private val undergroundCache = ConcurrentHashMap<String, CacheEntry<List<Track>>>()
    private val playlistFeedCache = ConcurrentHashMap<String, CacheEntry<List<RemotePlaylist>>>()
    private val searchTracksCache = ConcurrentHashMap<String, CacheEntry<List<Track>>>()
    private val searchArtistsCache = ConcurrentHashMap<String, CacheEntry<List<Artist>>>()
    private val searchPlaylistsCache = ConcurrentHashMap<String, CacheEntry<List<RemotePlaylist>>>()
    private val suggestionsCache = ConcurrentHashMap<String, CacheEntry<List<String>>>()
    private val recommendationsCache = ConcurrentHashMap<String, CacheEntry<List<Track>>>()
    private val streamUrlCache = ConcurrentHashMap<String, CacheEntry<ResolvedAudioStream>>()

    fun getTrending(key: String): List<Track>? = trendingCache[key]?.takeIf { it.isValid() }?.value
    fun putTrending(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) trendingCache[key] = CacheEntry(tracks, System.currentTimeMillis() + FEED_TTL_MS)
    }

    fun getUnderground(key: String): List<Track>? = undergroundCache[key]?.takeIf { it.isValid() }?.value
    fun putUnderground(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) undergroundCache[key] = CacheEntry(tracks, System.currentTimeMillis() + FEED_TTL_MS)
    }

    fun getPlaylistsFeed(key: String): List<RemotePlaylist>? = playlistFeedCache[key]?.takeIf { it.isValid() }?.value
    fun putPlaylistsFeed(key: String, playlists: List<RemotePlaylist>) {
        if (playlists.isNotEmpty()) playlistFeedCache[key] = CacheEntry(playlists, System.currentTimeMillis() + FEED_TTL_MS)
    }

    fun getSearchTracks(key: String): List<Track>? = searchTracksCache[key]?.takeIf { it.isValid() }?.value
    fun putSearchTracks(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) searchTracksCache[key] = CacheEntry(tracks, System.currentTimeMillis() + SEARCH_TTL_MS)
    }

    fun getSearchArtists(key: String): List<Artist>? = searchArtistsCache[key]?.takeIf { it.isValid() }?.value
    fun putSearchArtists(key: String, artists: List<Artist>) {
        if (artists.isNotEmpty()) searchArtistsCache[key] = CacheEntry(artists, System.currentTimeMillis() + SEARCH_TTL_MS)
    }

    fun getSearchPlaylists(key: String): List<RemotePlaylist>? = searchPlaylistsCache[key]?.takeIf { it.isValid() }?.value
    fun putSearchPlaylists(key: String, playlists: List<RemotePlaylist>) {
        if (playlists.isNotEmpty()) searchPlaylistsCache[key] = CacheEntry(playlists, System.currentTimeMillis() + SEARCH_TTL_MS)
    }

    fun getSuggestions(key: String): List<String>? = suggestionsCache[key]?.takeIf { it.isValid() }?.value
    fun putSuggestions(key: String, list: List<String>) {
        if (list.isNotEmpty()) suggestionsCache[key] = CacheEntry(list, System.currentTimeMillis() + SUGGESTION_TTL_MS)
    }

    fun getRecommendations(key: String): List<Track>? = recommendationsCache[key]?.takeIf { it.isValid() }?.value
    fun putRecommendations(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) recommendationsCache[key] = CacheEntry(tracks, System.currentTimeMillis() + SEARCH_TTL_MS)
    }

    fun getResolvedStream(key: String): ResolvedAudioStream? = streamUrlCache[key]?.takeIf { it.isValid() }?.value
    fun putResolvedStream(key: String, stream: ResolvedAudioStream) {
        if (stream.url.startsWith("https://")) {
            streamUrlCache[key] = CacheEntry(stream, System.currentTimeMillis() + STREAM_TTL_MS)
        }
    }
    fun evictResolvedStream(key: String) {
        streamUrlCache.remove(key)
    }

    fun evictResolvedStreamsForTrack(trackId: String) {
        val cleanId = trackId.trim()
        if (cleanId.isEmpty()) return
        val prefix = "v2|$cleanId|"
        streamUrlCache.keys.filter { it.startsWith(prefix) || it == cleanId }.forEach {
            streamUrlCache.remove(it)
        }
    }

    fun clearMemoryCaches() {
        trendingCache.clear()
        undergroundCache.clear()
        playlistFeedCache.clear()
        searchTracksCache.clear()
        searchArtistsCache.clear()
        searchPlaylistsCache.clear()
        suggestionsCache.clear()
        recommendationsCache.clear()
        streamUrlCache.clear()
    }

    fun calculateDiskCacheBytes(context: Context): Long {
        val cacheDir = context.cacheDir ?: return 0L
        return folderSizeBytes(cacheDir)
    }

    fun clearAllCaches(context: Context) {
        clearMemoryCaches()
        runCatching {
            context.imageLoader.memoryCache?.clear()
            context.imageLoader.diskCache?.clear()
        }
        runCatching {
            NetworkModule.clearHttpCache()
        }
        runCatching {
            context.cacheDir?.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format("%.2f GB", mb / 1024.0)
            mb >= 10.0 -> String.format("%.1f MB", mb)
            mb >= 0.1 -> String.format("%.2f MB", mb)
            else -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        }
    }

    private fun folderSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { folderSizeBytes(it) } ?: 0L
    }
}
