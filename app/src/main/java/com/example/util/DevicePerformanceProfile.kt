package com.example.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Hardware-aware performance profile so Owner's Vibe feels snappy and stutter-free
 * even on low-end / low-RAM Android phones (2-3 GB RAM, budget SoCs, Android < 12).
 */
@Immutable
data class DevicePerformanceProfile(
    val isLowRamDevice: Boolean,
    val supportsCheapBlur: Boolean,
    val enableAmbientAnimations: Boolean,
    val coilMemoryCachePercent: Double,
    val coilDiskCacheBytes: Long,
    val coilCrossfadeMs: Int,
    val allowRgb565: Boolean,
    val artworkThumbnailMaxPx: Int,
    val backdropBlurSourcePx: Int,
    val httpCacheBytes: Long,
    val exoMinBufferMs: Int,
    val exoMaxBufferMs: Int,
    val exoBackBufferMs: Int
) {
    companion object {
        val STANDARD = DevicePerformanceProfile(
            isLowRamDevice = false,
            supportsCheapBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            enableAmbientAnimations = true,
            coilMemoryCachePercent = 0.20,
            coilDiskCacheBytes = 100L * 1024L * 1024L,
            coilCrossfadeMs = 120,
            allowRgb565 = false,
            artworkThumbnailMaxPx = 360,
            backdropBlurSourcePx = 160,
            httpCacheBytes = 40L * 1024L * 1024L,
            exoMinBufferMs = 45_000,
            exoMaxBufferMs = 150_000,
            exoBackBufferMs = 20_000
        )

        val LOW_RAM = DevicePerformanceProfile(
            isLowRamDevice = true,
            supportsCheapBlur = false,
            enableAmbientAnimations = false,
            coilMemoryCachePercent = 0.14,
            coilDiskCacheBytes = 40L * 1024L * 1024L,
            coilCrossfadeMs = 0,
            allowRgb565 = true,
            artworkThumbnailMaxPx = 240,
            backdropBlurSourcePx = 96,
            httpCacheBytes = 20L * 1024L * 1024L,
            exoMinBufferMs = 25_000,
            exoMaxBufferMs = 95_000,
            exoBackBufferMs = 10_000
        )

        @Volatile
        private var cached: DevicePerformanceProfile? = null

        fun detect(context: Context): DevicePerformanceProfile {
            cached?.let { return it }
            val resolved = compute(context.applicationContext ?: context)
            cached = resolved
            return resolved
        }

        internal fun classify(
            isSystemLowRam: Boolean,
            totalRamBytes: Long,
            memoryClassMb: Int,
            cpuCores: Int,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): DevicePerformanceProfile {
            val totalRamMb = if (totalRamBytes > 0L) totalRamBytes / (1024L * 1024L) else 0L
            // Include 4 GB and 6 GB budget/mid-budget phones (e.g. Samsung Galaxy F13/A13/M13) where
            // RenderEffect blurs, ARGB_8888 bitmaps, and heavy ambient loops cause frame drops.
            val constrained = isSystemLowRam ||
                (totalRamMb in 1L..5_800L) ||
                (memoryClassMb in 1..224) ||
                (cpuCores in 1..4)
            return if (constrained) {
                LOW_RAM
            } else {
                STANDARD.copy(supportsCheapBlur = sdkInt >= Build.VERSION_CODES.S)
            }
        }

        private fun compute(context: Context): DevicePerformanceProfile {
            return runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(memInfo)
                val isLowRam = am?.isLowRamDevice ?: false
                val memClass = am?.memoryClass ?: 256
                val cores = Runtime.getRuntime().availableProcessors()
                classify(
                    isSystemLowRam = isLowRam,
                    totalRamBytes = memInfo.totalMem,
                    memoryClassMb = memClass,
                    cpuCores = cores,
                    sdkInt = Build.VERSION.SDK_INT
                )
            }.getOrDefault(STANDARD)
        }
    }
}

val LocalPerformanceProfile = staticCompositionLocalOf { DevicePerformanceProfile.STANDARD }
