package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.remote.NetworkModule
import java.io.File

/**
 * Custom Application configuring high-performance Coil artwork caching (150 MB disk + 25% RAM)
 * and OkHttp HTTP response disk caching (50 MB) for instant covers and smooth browsing.
 */
class OwnersVibeApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        NetworkModule.initHttpCache(cacheDir)
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(150L * 1024L * 1024L)
                    .build()
            }
            .bitmapConfig(android.graphics.Bitmap.Config.ARGB_8888)
            .allowRgb565(false)
            // Ignore short CDN max-age headers so album covers load instantaneously from disk cache
            .respectCacheHeaders(false)
            .crossfade(220)
            .build()
    }
}
