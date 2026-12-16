package com.example

import android.app.Application
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.remote.NetworkModule
import com.example.util.DevicePerformanceProfile
import java.io.File

/**
 * Custom Application configuring hardware-adaptive Coil artwork caching (RGB_565 + lower memory
 * cap on low-RAM phones, ARGB_8888 on standard devices) and OkHttp HTTP response disk caching.
 */
class OwnersVibeApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        com.example.util.NetworkQualityMonitor.init(this)
        val perf = DevicePerformanceProfile.detect(this)
        NetworkModule.initHttpCache(cacheDir, maxSizeBytes = perf.httpCacheBytes)
    }

    override fun newImageLoader(): ImageLoader {
        val perf = DevicePerformanceProfile.detect(this)
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(perf.coilMemoryCachePercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(perf.coilDiskCacheBytes)
                    .build()
            }
            .bitmapConfig(if (perf.allowRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
            .allowRgb565(perf.allowRgb565)
            .allowHardware(true)
            // Ignore short CDN max-age headers so album covers load instantaneously from disk cache
            .respectCacheHeaders(false)
            .crossfade(perf.coilCrossfadeMs)
            .build()
    }
}
