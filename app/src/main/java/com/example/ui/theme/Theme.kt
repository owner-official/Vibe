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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.remember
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
    onSecondary = Color(0xFF001F2B),
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = ElectricCyanOnContainer,
    tertiary = WarmAmber,
    onTertiary = Color(0xFF241A00),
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
    outlineVariant = Color(0xFFDDE0EE)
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
    val coverPalette = rememberAnimatedCoverPalette(
        artworkUrl = activeArtworkUrl,
        enabled = coverAdaptiveTheme,
        isDark = isDark
    )

    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> SonoraDarkColorScheme
        else -> SonoraLightColorScheme
    }

    // Apply Aura Mode cohesive obsidian + cyan/blue/violet glass palette, or cover-adaptive / AMOLED palette
    val coverAdaptedScheme = if (auraModeEnabled && isDark) {
        val auraAccent = if (coverAdaptiveTheme && coverPalette.isExtracted) {
            lerp(Color(0xFF38E8FF), coverPalette.accent, 0.35f)
        } else {
            Color(0xFF38E8FF)
        }
        val auraSecondary = if (coverAdaptiveTheme && coverPalette.isExtracted) {
            lerp(Color(0xFF2979FF), coverPalette.secondary, 0.35f)
        } else {
            Color(0xFF8B5CF6)
        }
        val auraObsidianBg = if (amoledBlack) AmoledBlack else Color(0xFF060911)
        baseScheme.copy(
            primary = auraAccent,
            onPrimary = Color(0xFF04101A),
            primaryContainer = Color(0xFF102447),
            onPrimaryContainer = Color(0xFFE0F7FF),
            secondary = auraSecondary,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFF171E3B),
            onSecondaryContainer = Color(0xFFE6EDFF),
            tertiary = Color(0xFF2EE6A8),
            onTertiary = Color(0xFF041913),
            background = auraObsidianBg,
            onBackground = Color(0xFFF4F8FF),
            surface = auraObsidianBg,
            onSurface = Color(0xFFF4F8FF),
            surfaceVariant = Color(0xFF0D1426),
            onSurfaceVariant = Color(0xFFA9B7D6),
            surfaceContainerLowest = auraObsidianBg,
            surfaceContainerLow = Color(0xFF0A101E),
            surfaceContainer = Color(0xFF0D1528),
            surfaceContainerHigh = Color(0xFF121D36),
            surfaceContainerHighest = Color(0xFF182647),
            outline = Color(0xFF2B3E6B),
            outlineVariant = Color(0xFF1D2C52)
        )
    } else if (auraModeEnabled && !isDark) {
        baseScheme.copy(
            primary = Color(0xFF2979FF),
            onPrimary = Color.White,
            secondary = Color(0xFF6D28D9),
            onSecondary = Color.White,
            tertiary = Color(0xFF0891B2)
        )
    } else if (coverAdaptiveTheme && coverPalette.isExtracted) {
        if (isDark) {
            val tintedContainer = lerp(baseScheme.surfaceContainer, coverPalette.midGlow, 0.24f)
            val tintedContainerLow = lerp(baseScheme.surfaceContainerLow, coverPalette.deepBackdrop, 0.35f)
            val tintedContainerHigh = lerp(baseScheme.surfaceContainerHigh, coverPalette.midGlow, 0.28f)
            val tintedContainerHighest = lerp(baseScheme.surfaceContainerHighest, coverPalette.midGlow, 0.32f)
            baseScheme.copy(
                primary = coverPalette.accent,
                onPrimary = coverPalette.onAccent,
                primaryContainer = lerp(Color(0xFF1E1E26), coverPalette.accent, 0.34f),
                onPrimaryContainer = Color(0xFFF9FAFF),
                secondary = coverPalette.secondary,
                onSecondary = Color(0xFF0A0F14),
                secondaryContainer = lerp(Color(0xFF161C26), coverPalette.secondary, 0.30f),
                onSecondaryContainer = Color(0xFFF2F8FF),
                background = if (amoledBlack) AmoledBlack else lerp(ObsidianBg, coverPalette.deepBackdrop, 0.32f),
                onBackground = IvoryText,
                surface = if (amoledBlack) AmoledBlack else lerp(ObsidianSurface, coverPalette.deepBackdrop, 0.28f),
                onSurface = IvoryText,
                onSurfaceVariant = Color(0xFFB5BCD1),
                surfaceContainerLowest = if (amoledBlack) AmoledBlack else lerp(ObsidianBg, coverPalette.deepBackdrop, 0.24f),
                surfaceContainerLow = if (amoledBlack) AmoledSurfaceLow else tintedContainerLow,
                surfaceContainer = if (amoledBlack) AmoledSurface else tintedContainer,
                surfaceContainerHigh = if (amoledBlack) AmoledSurfaceHigh else tintedContainerHigh,
                surfaceContainerHighest = if (amoledBlack) ObsidianSurfaceContainerHigh else tintedContainerHighest
            )
        } else {
            baseScheme.copy(
                primary = coverPalette.accent,
                onPrimary = coverPalette.onAccent,
                primaryContainer = lerp(Color.White, coverPalette.accent, 0.18f),
                onPrimaryContainer = Color(0xFF14161F),
                secondary = coverPalette.secondary,
                onSecondary = Color.White,
                secondaryContainer = lerp(Color.White, coverPalette.secondary, 0.16f),
                onSecondaryContainer = Color(0xFF101824),
                background = lerp(LightBg, coverPalette.deepBackdrop, 0.25f)
            )
        }
    } else if (isDark && amoledBlack) {
        baseScheme.copy(
            background = AmoledBlack,
            onBackground = IvoryText,
            surface = AmoledBlack,
            onSurface = IvoryText,
            onSurfaceVariant = Color(0xFFB5BCD1),
            surfaceContainerLowest = AmoledBlack,
            surfaceContainerLow = AmoledSurfaceLow,
            surfaceContainer = AmoledSurface,
            surfaceContainerHigh = AmoledSurfaceHigh,
            surfaceContainerHighest = ObsidianSurfaceContainerHigh
        )
    } else {
        baseScheme
    }

    // Keep system status/nav bar icons crisp white on dark/black themes and dark on light themes
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !isDark
            insetsController.isAppearanceLightNavigationBars = !isDark
        }
    }

    val perfProfile = remember(context) { DevicePerformanceProfile.detect(context) }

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
