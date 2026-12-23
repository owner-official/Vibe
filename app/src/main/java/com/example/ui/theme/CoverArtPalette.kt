package com.example.ui.theme

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Stable
data class DynamicCoverPalette(
    val accent: Color = CoralCrimson,
    val secondary: Color = ElectricCyan,
    val deepBackdrop: Color = Color(0xFF1A1019),
    val midGlow: Color = Color(0xFF3D1928),
    val onAccent: Color = Color.White,
    val isExtracted: Boolean = false
)

val LocalCoverPalette = compositionLocalOf { DynamicCoverPalette() }

/**
 * Isolated CompositionLocal host that observes [artworkUrlFlow] and extracts [DynamicCoverPalette]
 * without invalidating [SonoraTheme], [MaterialTheme], or remembered [content] callers.
 * Only leaf composables that directly read `LocalCoverPalette.current` recompose on track change.
 */
@Composable
fun LiveCoverPaletteProvider(
    artworkUrlFlow: StateFlow<String?>,
    enabled: Boolean,
    isDark: Boolean,
    isLowRamDevice: Boolean,
    content: @Composable () -> Unit
) {
    val activeArtworkUrl by artworkUrlFlow.collectAsStateWithLifecycle()
    val coverPalette = rememberAnimatedCoverPalette(
        artworkUrl = activeArtworkUrl,
        enabled = enabled,
        isDark = isDark,
        isLowRamDevice = isLowRamDevice
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalCoverPalette provides coverPalette,
        content = content
    )
}

private object CoverPaletteMemoryCache {
    private val cache = object : LruCache<String, DynamicCoverPalette>(32) {}

    fun get(key: String): DynamicCoverPalette? = synchronized(cache) { cache.get(key) }

    fun put(key: String, palette: DynamicCoverPalette) {
        synchronized(cache) { cache.put(key, palette) }
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }
}

fun clearCoverPaletteCache() {
    CoverPaletteMemoryCache.clear()
}

/**
 * Extracts a vivid, balanced, WCAG-contrast-safe dynamic theme palette directly from the
 * currently playing track's album cover art, backed by an in-memory LRU cache.
 */
@Composable
fun rememberAnimatedCoverPalette(
    artworkUrl: String?,
    enabled: Boolean,
    isDark: Boolean,
    isLowRamDevice: Boolean = false
): DynamicCoverPalette {
    val context = LocalContext.current
    val samplePx = if (isLowRamDevice) 32 else 48
    val defaultPalette = remember(isDark) {
        if (isDark) {
            DynamicCoverPalette(
                accent = CoralCrimson,
                secondary = ElectricCyan,
                deepBackdrop = Color(0xFF17101C),
                midGlow = Color(0xFF3A1826),
                onAccent = Color.White,
                isExtracted = false
            )
        } else {
            DynamicCoverPalette(
                accent = CoralCrimsonDark,
                secondary = Color(0xFF0284C7),
                deepBackdrop = Color(0xFFECEAF5),
                midGlow = Color(0xFFFFDCE2),
                onAccent = Color.White,
                isExtracted = false
            )
        }
    }

    val cacheKey = remember(artworkUrl, enabled, isDark, samplePx) {
        if (!enabled || artworkUrl.isNullOrBlank()) null else "$artworkUrl|$isDark|$samplePx"
    }
    var targetPalette by remember(cacheKey, defaultPalette) {
        mutableStateOf((cacheKey?.let { CoverPaletteMemoryCache.get(it) }) ?: defaultPalette)
    }

    LaunchedEffect(cacheKey, defaultPalette) {
        if (cacheKey == null || artworkUrl.isNullOrBlank()) {
            targetPalette = defaultPalette
            return@LaunchedEffect
        }
        CoverPaletteMemoryCache.get(cacheKey)?.let { cached ->
            targetPalette = cached
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val fetchPx = if (isLowRamDevice) 180 else 240
                val coilModel = com.example.util.ArtworkUrlHelper.toCoilModel(artworkUrl, fetchPx) ?: artworkUrl
                val request = ImageRequest.Builder(context)
                    .data(coilModel)
                    .size(samplePx, samplePx)
                    .precision(coil.size.Precision.INEXACT)
                    .allowHardware(false)
                    .build()
                val result = context.imageLoader.execute(request)
                val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                if (bmp != null) extractPaletteFromBitmap(bmp, isDark, samplePx) else null
            }.getOrNull()
        }
        if (extracted != null) {
            CoverPaletteMemoryCache.put(cacheKey, extracted)
        }
        targetPalette = extracted ?: defaultPalette
    }

    return targetPalette
}

private fun extractPaletteFromBitmap(bitmap: Bitmap, isDark: Boolean, maxDim: Int = 48): DynamicCoverPalette? {
    val createdScaled = bitmap.width > maxDim || bitmap.height > maxDim
    val scaled = if (createdScaled) {
        Bitmap.createScaledBitmap(bitmap, maxDim, maxDim, false)
    } else bitmap

    val width = scaled.width
    val height = scaled.height
    if (width <= 0 || height <= 0) {
        if (createdScaled && !scaled.isRecycled) scaled.recycle()
        return null
    }

    // Quantize pixels into 24 hue buckets (15 degrees each) weighted by colorfulness & prominence
    val hueCount = 24
    val weights = DoubleArray(hueCount)
    val sumR = DoubleArray(hueCount)
    val sumG = DoubleArray(hueCount)
    val sumB = DoubleArray(hueCount)
    val hsl = FloatArray(3)

    val pixels = IntArray(width * height)
    try {
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        if (createdScaled && !scaled.isRecycled) {
            scaled.recycle()
        }
    }

    var fallbackR = 0.0
    var fallbackG = 0.0
    var fallbackB = 0.0
    var fallbackWeight = 0.0

    for (px in pixels) {
        val alpha = (px ushr 24) and 0xFF
        if (alpha < 180) continue
        val r = (px ushr 16) and 0xFF
        val g = (px ushr 8) and 0xFF
        val b = px and 0xFF

        ColorUtils.RGBToHSL(r, g, b, hsl)
        val hue = hsl[0]
        val sat = hsl[1]
        val light = hsl[2]

        fallbackR += r
        fallbackG += g
        fallbackB += b
        fallbackWeight += 1.0

        // Skip near-black, near-white, or washed-out gray pixels for primary vibrant extraction
        if (sat < 0.16f || light < 0.12f || light > 0.90f) continue

        val bucket = ((hue / 360f) * hueCount).toInt().coerceIn(0, hueCount - 1)
        val lightnessBonus = 1.0 - abs(light - 0.52f)
        val w = (sat * sat * 2.2 + 0.35) * lightnessBonus.coerceAtLeast(0.25)
        weights[bucket] += w
        sumR[bucket] += r * w
        sumG[bucket] += g * w
        sumB[bucket] += b * w
    }

    val bestBucket = weights.indices.maxByOrNull { weights[it] } ?: -1
    val primaryArgb: Int = if (bestBucket >= 0 && weights[bestBucket] > 0.5) {
        val w = weights[bestBucket]
        android.graphics.Color.rgb(
            (sumR[bestBucket] / w).toInt().coerceIn(0, 255),
            (sumG[bestBucket] / w).toInt().coerceIn(0, 255),
            (sumB[bestBucket] / w).toInt().coerceIn(0, 255)
        )
    } else if (fallbackWeight > 0.0) {
        android.graphics.Color.rgb(
            (fallbackR / fallbackWeight).toInt().coerceIn(0, 255),
            (fallbackG / fallbackWeight).toInt().coerceIn(0, 255),
            (fallbackB / fallbackWeight).toInt().coerceIn(0, 255)
        )
    } else {
        return null
    }

    // Pick a distinct secondary bucket at least 3 hue steps (~45deg) away for rich dual-tone gradients
    val secondBucket = weights.indices
        .filter { idx ->
            val dist = minOf(abs(idx - bestBucket), hueCount - abs(idx - bestBucket))
            dist >= 3 && weights[idx] > 0.4
        }
        .maxByOrNull { weights[it] }

    val primaryHsl = FloatArray(3)
    ColorUtils.colorToHSL(primaryArgb, primaryHsl)

    val secondaryHsl = FloatArray(3)
    if (secondBucket != null) {
        val w = weights[secondBucket]
        val secArgb = android.graphics.Color.rgb(
            (sumR[secondBucket] / w).toInt().coerceIn(0, 255),
            (sumG[secondBucket] / w).toInt().coerceIn(0, 255),
            (sumB[secondBucket] / w).toInt().coerceIn(0, 255)
        )
        ColorUtils.colorToHSL(secArgb, secondaryHsl)
    } else {
        // Harmonious analogous hue shift (+48 degrees)
        secondaryHsl[0] = (primaryHsl[0] + 48f) % 360f
        secondaryHsl[1] = primaryHsl[1].coerceIn(0.45f, 0.82f)
        secondaryHsl[2] = primaryHsl[2]
    }

    // Tune lightness & saturation for guaranteed high-contrast legibility on both Dark & Light themes
    val accentHsl = floatArrayOf(
        primaryHsl[0],
        primaryHsl[1].coerceIn(0.42f, 0.90f),
        if (isDark) primaryHsl[2].coerceIn(0.56f, 0.72f) else primaryHsl[2].coerceIn(0.36f, 0.50f)
    )
    val secTunedHsl = floatArrayOf(
        secondaryHsl[0],
        secondaryHsl[1].coerceIn(0.38f, 0.85f),
        if (isDark) secondaryHsl[2].coerceIn(0.58f, 0.75f) else secondaryHsl[2].coerceIn(0.38f, 0.52f)
    )
    val backdropHsl = floatArrayOf(
        primaryHsl[0],
        primaryHsl[1].coerceIn(0.30f, 0.66f),
        if (isDark) 0.13f else 0.93f
    )
    val midGlowHsl = floatArrayOf(
        primaryHsl[0],
        primaryHsl[1].coerceIn(0.38f, 0.76f),
        if (isDark) 0.26f else 0.85f
    )

    val accentColor = Color(ColorUtils.HSLToColor(accentHsl))
    val secondaryColor = Color(ColorUtils.HSLToColor(secTunedHsl))
    val backdropColor = Color(ColorUtils.HSLToColor(backdropHsl))
    val midGlowColor = Color(ColorUtils.HSLToColor(midGlowHsl))

    val accentLuminance = ColorUtils.calculateLuminance(accentColor.toArgb())
    val onAccentColor = if (accentLuminance > 0.44) Color(0xFF0E1015) else Color.White

    return DynamicCoverPalette(
        accent = accentColor,
        secondary = secondaryColor,
        deepBackdrop = backdropColor,
        midGlow = midGlowColor,
        onAccent = onAccentColor,
        isExtracted = true
    )
}
