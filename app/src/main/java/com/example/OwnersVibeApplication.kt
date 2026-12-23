package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import com.example.data.local.AppCacheManager
import com.example.data.remote.BotBypassAudioResolver
import com.example.data.remote.NetworkModule
import com.example.ui.theme.clearCoverPaletteCache
import com.example.util.DevicePerformanceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File

/**
 * Custom Application configuring hardware-adaptive Coil artwork caching (RGB_565 + lower memory
 * cap + bounded bitmap decoder threads on low-RAM phones), OkHttp HTTP disk caching, and
 * proactive memory-pressure trimming.
 */
class OwnersVibeApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        com.example.util.NetworkQualityMonitor.init(this)
        val perf = DevicePerformanceProfile.detect(this)
        // Set immediately so cold-start InnerTube prewarming and feed loads honor low-RAM mode
        // before ExoPlayer is lazily constructed.
        BotBypassAudioResolver.preferLowCpuResolution = perf.isLowRamDevice
        NetworkModule.initHttpCache(cacheDir, maxSizeBytes = perf.httpCacheBytes)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader {
        val perf = DevicePerformanceProfile.detect(this)
        val maxParallel = perf.maxImageParallelism
        val boundedDecodeDispatcher = Dispatchers.IO.limitedParallelism(maxParallel)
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
            .decoderDispatcher(boundedDecodeDispatcher)
            .bitmapFactoryMaxParallelism(maxParallel)
            .bitmapConfig(if (perf.allowRgb565) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
            .allowRgb565(perf.allowRgb565)
            .allowHardware(true)
            // Ignore short CDN max-age headers so album covers load instantaneously from disk cache
            .respectCacheHeaders(false)
            .crossfade(perf.coilCrossfadeMs)
            .build()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                runCatching { imageLoader.memoryCache?.clear() }
                clearCoverPaletteCache()
                com.example.ui.player.clearFullPlayerBackdropCache()
                AppCacheManager.clearMemoryCaches()
            }
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                runCatching { imageLoader.memoryCache?.trimMemory(level) }
                clearCoverPaletteCache()
                com.example.ui.player.clearFullPlayerBackdropCache()
            }
        }
    }
}
