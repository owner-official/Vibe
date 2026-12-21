package com.example.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.model.AppThemeMode
import com.example.util.DevicePerformanceProfile
import com.example.util.LocalPerformanceProfile

val LocalAuraModeEnabled = compositionLocalOf { false }

private val SonoraDarkColorScheme = darkColorScheme(
    primary = CoralCrimson,
    onPrimary = Color.White,
    primaryContainer = CoralSoftContainer,
    onPrimaryContainer = CoralOnContainer,
    secondary = ElectricCyan,
    onSecondary = Color(0xFF04151E),
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = ElectricCyanOnContainer,
    tertiary = WarmAmber,
    onTertiary = Color(0xFF1E1600),
    tertiaryContainer = WarmAmberContainer,
    onTertiaryContainer = Color(0xFFFFECB3),
    background = ObsidianBg,
    onBackground = IvoryText,
    surface = ObsidianSurface,
    onSurface = IvoryText,
    surfaceVariant = ObsidianSurfaceContainer,
    onSurfaceVariant = MutedSilver,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurfaceContainerLow,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceContainerHigh,
    surfaceContainerHighest = ObsidianSurfaceContainerHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineVariant
)

private val SonoraLightColorScheme = lightColorScheme(
    primary = CoralCrimsonDark,
    onPrimary = Color.White,
    primaryContainer = LightCoralContainer,
    onPrimaryContainer = LightCoralOnContainer,
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9F2FF),
    onSecondaryContainer = Color(0xFF001E2E),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    background = LightBg,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightMuted,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    outline = LightOutline,
    outlineVariant = Color(0xFFDDE0EA)
)

@Composable
fun SonoraTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    amoledBlack: Boolean = false,
    dynamicColor: Boolean = false,
    coverAdaptiveTheme: Boolean = true,
    auraModeEnabled: Boolean = false,
    activeArtworkUrl: String? = null,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }

    val context = LocalContext.current
    val perfProfile = remember(context) { DevicePerformanceProfile.detect(context) }
    val coverPalette = rememberAnimatedCoverPalette(
        artworkUrl = activeArtworkUrl,
        enabled = coverAdaptiveTheme,
        isDark = isDark,
        isLowRamDevice = perfProfile.isLowRamDevice
    )

    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> SonoraDarkColorScheme
        else -> SonoraLightColorScheme
    }

    // On low-RAM devices (e.g. Samsung F13 ~1GB free), keep the root MaterialTheme colorScheme stable
    // across song changes so tapping Play NEVER triggers a full-app recomposition cascade.
    // MiniPlayer & FullPlayer still read live LocalCoverPalette accents directly!
    val adaptRootScheme = coverAdaptiveTheme && coverPalette.isExtracted && !perfProfile.isLowRamDevice

    // Restrained Flagship Obsidian Luxury scheme: neutral dark surfaces (#07080B / #111318 / #1A1D24)
    // with whisper-subtle (6%–10%) cover-art tinting instead of muddy full-screen washes.
    val coverAdaptedScheme = if (auraModeEnabled && isDark) {
        val auraAccent = if (adaptRootScheme) {
            lerp(Color(0xFF66D9FF), coverPalette.accent, 0.28f)
        } else {
            Color(0xFF66D9FF)
        }
        val auraSecondary = if (adaptRootScheme) {
            lerp(Color(0xFF3B82F6), coverPalette.secondary, 0.25f)
        } else {
            Color(0xFF5B8CFF)
        }
        val bg = if (amoledBlack) AmoledBlack else ObsidianBg
        val sLow = if (amoledBlack) AmoledSurfaceLow else ObsidianSurfaceContainerLow
        val sMid = if (amoledBlack) AmoledSurface else ObsidianSurfaceContainer
        val sHigh = if (amoledBlack) AmoledSurfaceHigh else ObsidianSurfaceContainerHigh
        baseScheme.copy(
            primary = auraAccent,
            onPrimary = Color(0xFF04101A),
            primaryContainer = Color(0xFF122036),
            onPrimaryContainer = Color(0xFFE6F4FF),
            secondary = auraSecondary,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFF171E2E),
            onSecondaryContainer = Color(0xFFE6EDFF),
            tertiary = ElectricCyan,
            onTertiary = Color(0xFF04151E),
            background = bg,
            onBackground = IvoryText,
            surface = if (amoledBlack) AmoledBlack else ObsidianSurface,
            onSurface = IvoryText,
            surfaceVariant = sMid,
            onSurfaceVariant = MutedSilver,
            surfaceContainerLowest = bg,
            surfaceContainerLow = sLow,
            surfaceContainer = sMid,
            surfaceContainerHigh = sHigh,
            surfaceContainerHighest = ObsidianSurfaceContainerHighest,
            outline = ObsidianOutline,
            outlineVariant = ObsidianOutlineVariant
        )
    } else if (auraModeEnabled && !isDark) {
        baseScheme.copy(
            primary = Color(0xFF2563EB),
            onPrimary = Color.White,
            secondary = Color(0xFF4F46E5),
            onSecondary = Color.White,
            tertiary = Color(0xFF0891B2)
        )
    } else if (adaptRootScheme) {
        if (isDark) {
            val tintedContainer = lerp(baseScheme.surfaceContainer, coverPalette.midGlow, 0.08f)
            val tintedContainerLow = lerp(baseScheme.surfaceContainerLow, coverPalette.deepBackdrop, 0.07f)
            val tintedContainerHigh = lerp(baseScheme.surfaceContainerHigh, coverPalette.midGlow, 0.09f)
            val tintedContainerHighest = lerp(baseScheme.surfaceContainerHighest, coverPalette.midGlow, 0.10f)
            baseScheme.copy(
                primary = coverPalette.accent,
                onPrimary = coverPalette.onAccent,
                primaryContainer = lerp(Color(0xFF181A20), coverPalette.accent, 0.24f),
                onPrimaryContainer = IvoryText,
                secondary = coverPalette.secondary,
                onSecondary = Color(0xFF0A0F14),
                secondaryContainer = lerp(Color(0xFF151820), coverPalette.secondary, 0.20f),
                onSecondaryContainer = IvoryText,
                background = if (amoledBlack) AmoledBlack else lerp(ObsidianBg, coverPalette.deepBackdrop, 0.06f),
                onBackground = IvoryText,
                surface = if (amoledBlack) AmoledBlack else lerp(ObsidianSurface, coverPalette.deepBackdrop, 0.06f),
                onSurface = IvoryText,
                onSurfaceVariant = MutedSilver,
                surfaceContainerLowest = if (amoledBlack) AmoledBlack else lerp(ObsidianBg, coverPalette.deepBackdrop, 0.06f),
                surfaceContainerLow = if (amoledBlack) AmoledSurfaceLow else tintedContainerLow,
                surfaceContainer = if (amoledBlack) AmoledSurface else tintedContainer,
                surfaceContainerHigh = if (amoledBlack) AmoledSurfaceHigh else tintedContainerHigh,
                surfaceContainerHighest = if (amoledBlack) ObsidianSurfaceContainerHigh else tintedContainerHighest
            )
        } else {
            baseScheme.copy(
                primary = coverPalette.accent,
                onPrimary = coverPalette.onAccent,
                primaryContainer = lerp(Color.White, coverPalette.accent, 0.14f),
                onPrimaryContainer = LightText,
                secondary = coverPalette.secondary,
                onSecondary = Color.White,
                secondaryContainer = lerp(Color.White, coverPalette.secondary, 0.12f),
                onSecondaryContainer = LightText,
                background = lerp(LightBg, coverPalette.deepBackdrop, 0.08f)
            )
        }
    } else if (isDark && amoledBlack) {
        baseScheme.copy(
            background = AmoledBlack,
            onBackground = IvoryText,
            surface = AmoledBlack,
            onSurface = IvoryText,
            onSurfaceVariant = MutedSilver,
            surfaceContainerLowest = AmoledBlack,
            surfaceContainerLow = AmoledSurfaceLow,
            surfaceContainer = AmoledSurface,
            surfaceContainerHigh = AmoledSurfaceHigh,
            surfaceContainerHighest = ObsidianSurfaceContainerHigh
        )
    } else {
        baseScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    MaterialTheme(
        colorScheme = coverAdaptedScheme,
        typography = Typography
    ) {
        CompositionLocalProvider(
            LocalCoverPalette provides coverPalette,
            LocalPerformanceProfile provides perfProfile,
            LocalAuraModeEnabled provides auraModeEnabled,
            LocalContentColor provides coverAdaptedScheme.onBackground
        ) {
            content()
        }
    }
}
