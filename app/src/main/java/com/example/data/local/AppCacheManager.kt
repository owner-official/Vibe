package com.example.data.local

import android.content.Context
import android.os.SystemClock
import coil.imageLoader
import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.NetworkModule
import com.example.model.Artist
import com.example.model.RemotePlaylist
import com.example.model.ResolvedAudioStream
import com.example.model.Track
import java.io.File
import java.util.Locale

/**
 * High-speed in-memory TTL + LRU cache + disk cache inspector/cleaner for Owner's Vibe.
 * Keeps feeds, YouTube search results, suggestions, recommendations, and resolved stream URLs
 * instant across tab switches and repeat queries while keeping downloaded offline tracks untouched.
 */
object AppCacheManager {

    private data class CacheEntry<T>(
        val value: T,
        val expiresAtMs: Long
    ) {
        fun isValid(now: Long = SystemClock.elapsedRealtime()): Boolean = now < expiresAtMs
    }

    private class LruTtlCache<T>(private val maxEntries: Int) {
        private val map = object : LinkedHashMap<String, CacheEntry<T>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry<T>>?): Boolean {
                return size > maxEntries
            }
        }

        @Synchronized
        fun get(key: String): T? {
            val entry = map[key] ?: return null
            if (!entry.isValid()) {
                map.remove(key)
                return null
            }
            return entry.value
        }

        @Synchronized
        fun put(key: String, value: T, ttlMs: Long) {
            map[key] = CacheEntry(value, SystemClock.elapsedRealtime() + ttlMs)
        }

        @Synchronized
        fun remove(key: String) {
            map.remove(key)
        }

        @Synchronized
        fun removeIfKeyMatches(predicate: (String) -> Boolean) {
            val iter = map.keys.iterator()
            while (iter.hasNext()) {
                if (predicate(iter.next())) {
                    iter.remove()
                }
            }
        }

        @Synchronized
        fun clear() {
            map.clear()
        }
    }

    private const val FEED_TTL_MS = 10 * 60 * 1000L
    private const val SEARCH_TTL_MS = 15 * 60 * 1000L
    private const val SUGGESTION_TTL_MS = 30 * 60 * 1000L
    private const val STREAM_TTL_MS = 10 * 60 * 1000L

    private const val MAX_FEED_CACHE_ENTRIES = 24
    private const val MAX_SEARCH_CACHE_ENTRIES = 32
    private const val MAX_STREAM_CACHE_ENTRIES = 64

    private val trendingCache = LruTtlCache<List<Track>>(MAX_FEED_CACHE_ENTRIES)
    private val undergroundCache = LruTtlCache<List<Track>>(MAX_FEED_CACHE_ENTRIES)
    private val playlistFeedCache = LruTtlCache<List<RemotePlaylist>>(MAX_FEED_CACHE_ENTRIES)
    private val searchTracksCache = LruTtlCache<List<Track>>(MAX_SEARCH_CACHE_ENTRIES)
    private val searchArtistsCache = LruTtlCache<List<Artist>>(MAX_SEARCH_CACHE_ENTRIES)
    private val searchPlaylistsCache = LruTtlCache<List<RemotePlaylist>>(MAX_SEARCH_CACHE_ENTRIES)
    private val suggestionsCache = LruTtlCache<List<String>>(MAX_SEARCH_CACHE_ENTRIES)
    private val recommendationsCache = LruTtlCache<List<Track>>(MAX_SEARCH_CACHE_ENTRIES)
    private val streamUrlCache = LruTtlCache<ResolvedAudioStream>(MAX_STREAM_CACHE_ENTRIES)

    private val OWNED_CACHE_DIRS = listOf("http_cache", "coil_image_cache", "image_cache")

    fun getTrending(key: String): List<Track>? = trendingCache.get(key)
    fun putTrending(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) trendingCache.put(key, tracks, FEED_TTL_MS)
    }

    fun getUnderground(key: String): List<Track>? = undergroundCache.get(key)
    fun putUnderground(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) undergroundCache.put(key, tracks, FEED_TTL_MS)
    }

    fun getPlaylistsFeed(key: String): List<RemotePlaylist>? = playlistFeedCache.get(key)
    fun putPlaylistsFeed(key: String, playlists: List<RemotePlaylist>) {
        if (playlists.isNotEmpty()) playlistFeedCache.put(key, playlists, FEED_TTL_MS)
    }

    fun getSearchTracks(key: String): List<Track>? = searchTracksCache.get(key)
    fun putSearchTracks(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) searchTracksCache.put(key, tracks, SEARCH_TTL_MS)
    }

    fun getSearchArtists(key: String): List<Artist>? = searchArtistsCache.get(key)
    fun putSearchArtists(key: String, artists: List<Artist>) {
        if (artists.isNotEmpty()) searchArtistsCache.put(key, artists, SEARCH_TTL_MS)
    }

    fun getSearchPlaylists(key: String): List<RemotePlaylist>? = searchPlaylistsCache.get(key)
    fun putSearchPlaylists(key: String, playlists: List<RemotePlaylist>) {
        if (playlists.isNotEmpty()) searchPlaylistsCache.put(key, playlists, SEARCH_TTL_MS)
    }

    fun getSuggestions(key: String): List<String>? = suggestionsCache.get(key)
    fun putSuggestions(key: String, list: List<String>) {
        if (list.isNotEmpty()) suggestionsCache.put(key, list, SUGGESTION_TTL_MS)
    }

    fun getRecommendations(key: String): List<Track>? = recommendationsCache.get(key)
    fun putRecommendations(key: String, tracks: List<Track>) {
        if (tracks.isNotEmpty()) recommendationsCache.put(key, tracks, SEARCH_TTL_MS)
    }

    fun getResolvedStream(key: String): ResolvedAudioStream? = streamUrlCache.get(key)
    fun putResolvedStream(key: String, stream: ResolvedAudioStream) {
        if (stream.url.startsWith("https://")) {
            streamUrlCache.put(key, stream, STREAM_TTL_MS)
        }
    }
    fun evictResolvedStream(key: String) {
        streamUrlCache.remove(key)
    }

    fun evictResolvedStreamsForTrack(trackId: String) {
        val cleanId = trackId.trim()
        if (cleanId.isEmpty()) return
        val prefix = "v2|$cleanId|"
        streamUrlCache.removeIfKeyMatches { it.startsWith(prefix) || it == cleanId }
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
        BotBypassAudioResolver.clearAllCachedStreams()
    }

    fun calculateDiskCacheBytes(context: Context): Long {
        val cacheDir = context.cacheDir ?: return 0L
        return OWNED_CACHE_DIRS.sumOf { dirName ->
            folderSizeBytes(File(cacheDir, dirName))
        }.let { ownedBytes ->
            if (ownedBytes > 0L) ownedBytes else folderSizeBytes(cacheDir)
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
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
            val cacheDir = context.cacheDir ?: return@runCatching
            OWNED_CACHE_DIRS.forEach { dirName ->
                val target = File(cacheDir, dirName)
                if (target.exists()) {
                    target.deleteRecursively()
                }
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 10.0 -> String.format(Locale.US, "%.1f MB", mb)
            mb >= 0.1 -> String.format(Locale.US, "%.2f MB", mb)
            else -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        }
    }

    private fun folderSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { folderSizeBytes(it) } ?: 0L
    }
}
