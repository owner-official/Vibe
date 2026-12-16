package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.AppCacheManager
import com.example.model.AppThemeMode
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.UserPreferences
import com.example.model.VideoQualityPreference

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    cacheSizeBytes: Long = 0L,
    downloadedCount: Int = 0,
    downloadedTotalBytes: Long = 0L,
    onBack: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onCoverAdaptiveThemeChange: (Boolean) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onAudioQualityChange: (AudioQualityPreference) -> Unit,
    onVideoQualityChange: (VideoQualityPreference) -> Unit = {},
    onAudioFormatChange: (AudioFormatPreference) -> Unit,
    onSponsorBlockChange: (Boolean) -> Unit,
    onRadioAutoplayChange: (Boolean) -> Unit,
    onEqPresetChange: (EqualizerPreset) -> Unit,
    onAutoplayChange: (Boolean) -> Unit,
    onPauseListenHistoryChange: (Boolean) -> Unit,
    onPauseSearchHistoryChange: (Boolean) -> Unit,
    onClearListenHistory: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearCache: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    BackHandler(onBack = onBack)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("settings_screen"),
        contentPadding = bottomContentPadding
    ) {
        // Top App Bar
        item(key = "settings_topbar") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Spacer(Modifier.width(4.dp))
                val networkSnap = remember(preferences.audioQuality, preferences.videoQuality) {
                    com.example.util.NetworkQualityMonitor.getCurrentSnapshot()
                }
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Audio ${preferences.audioQuality.badge} · Video ${preferences.videoQuality.badge} · ${networkSnap.transportLabel} (${networkSnap.tier.badgeLabel})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        // 1. Multi-Tier Audio Quality & Fidelity Studio Card
        item(key = "section_quality") {
            val liveSnap = remember(preferences.audioQuality) {
                com.example.util.NetworkQualityMonitor.getCurrentSnapshot()
            }
            SettingsSectionCard(
                title = "Audio Stream Quality",
                subtitle = if (preferences.audioQuality == AudioQualityPreference.AUTO) {
                    "Auto active (${liveSnap.transportLabel}: ${liveSnap.tier.recommendedAudio.targetKbps}K) — or pick a fixed bitrate"
                } else {
                    "Choose Auto (default) or lock any streaming bitrate"
                },
                icon = Icons.Rounded.HighQuality
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioQualityPreference.entries.forEach { quality ->
                        val selected = preferences.audioQuality == quality
                        val cardShape = RoundedCornerShape(15.dp)
                        Surface(
                            onClick = { onAudioQualityChange(quality) },
                            shape = cardShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f)
                            },
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(
                                width = if (selected) 1.4.dp else 0.7.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("audio_quality_${quality.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier.width(52.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = quality.badge,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.secondary
                                            }
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = quality.label,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = quality.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Spacer(Modifier.width(8.dp))

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = quality.dataUsageLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (selected) {
                                        Spacer(Modifier.height(2.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    "Preferred Audio Codec",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AudioFormatPreference.entries.forEach { fmt ->
                        val isSel = preferences.audioFormat == fmt
                        FilterChip(
                            selected = isSel,
                            onClick = { onAudioFormatChange(fmt) },
                            label = { Text(fmt.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("audio_format_${fmt.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 1.5 Video Stream Quality (LibreTube Adaptive DASH / Resolution Preference)
        item(key = "section_video_quality") {
            val liveVideoSnap = remember(preferences.videoQuality) {
                com.example.util.NetworkQualityMonitor.getCurrentSnapshot()
            }
            SettingsSectionCard(
                title = "Video Stream Quality",
                subtitle = if (preferences.videoQuality == VideoQualityPreference.AUTO) {
                    "Auto active (${liveVideoSnap.transportLabel}: up to ${liveVideoSnap.tier.recommendedVideoHeight}p) — or lock a resolution"
                } else {
                    "Powered by LibreTube adaptive DASH — applies immediately to video playback"
                },
                icon = Icons.Rounded.OndemandVideo
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoQualityPreference.entries.forEach { quality ->
                        val selected = preferences.videoQuality == quality
                        val cardShape = RoundedCornerShape(15.dp)
                        Surface(
                            onClick = { onVideoQualityChange(quality) },
                            shape = cardShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f)
                            },
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            border = BorderStroke(
                                width = if (selected) 1.4.dp else 0.7.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_quality_${quality.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier.width(52.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = quality.badge,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.secondary
                                            }
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = quality.label,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = quality.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Spacer(Modifier.width(8.dp))

                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = quality.dataUsageLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (selected) {
                                        Spacer(Modifier.height(2.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Appearance (Dynamic Cover Blur Theme, Theme Mode, Pure Black AMOLED, Material You)
        item(key = "section_appearance") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_appearance),
                subtitle = "Dynamic cover-art blur palette, AMOLED black, and surface depth",
                icon = Icons.Rounded.Palette
            ) {
                Text(
                    "Theme Mode",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = preferences.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "Dynamic Cover Blur Theme",
                    subtitle = "Automatically adapt app colors and ambient blur glow to the playing song's cover art",
                    checked = preferences.coverAdaptiveTheme,
                    onCheckedChange = onCoverAdaptiveThemeChange,
                    testTag = "switch_cover_adaptive_theme"
                )
                SettingsToggleRow(
                    title = "Pure Black AMOLED Mode",
                    subtitle = "True #000000 dark canvas with crisp high-contrast icons",
                    checked = preferences.amoledBlack,
                    onCheckedChange = onAmoledChange,
                    testTag = "switch_amoled"
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingsToggleRow(
                        title = "Material You Dynamic Color",
                        subtitle = "Match fallback accents to your Android wallpaper",
                        checked = preferences.dynamicColor,
                        onCheckedChange = onDynamicColorChange,
                        testTag = "switch_dynamic_color"
                    )
                }
            }
        }

        // 3. Playback Engine & Equalizer
        item(key = "section_audio") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_audio),
                subtitle = "Smart queue, SponsorBlock skipping, and 5-band equalizer",
                icon = Icons.Rounded.GraphicEq
            ) {
                SettingsToggleRow(
                    title = "Skip Non-Music Sections",
                    subtitle = "Automatically skip sponsors, intros, outros, and silent breaks",
                    checked = preferences.sponsorBlockEnabled,
                    onCheckedChange = onSponsorBlockChange,
                    testTag = "switch_sponsorblock"
                )
                SettingsToggleRow(
                    title = "Autoplay Next Track",
                    subtitle = "Automatically continue through your queue",
                    checked = preferences.autoplayNext,
                    onCheckedChange = onAutoplayChange,
                    testTag = "switch_autoplay"
                )
                SettingsToggleRow(
                    title = "Radio Auto-Queue",
                    subtitle = "Queue related tracks automatically at the end of playback",
                    checked = preferences.radioAutoplayEnabled,
                    onCheckedChange = onRadioAutoplayChange,
                    testTag = "switch_radio_autoplay"
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Default Equalizer Preset",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EqualizerPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = preferences.eqPreset == preset,
                            onClick = { onEqPresetChange(preset) },
                            label = { Text(preset.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                labelColor = MaterialTheme.colorScheme.onSurface
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }
        }

        // 4. Privacy & History
        item(key = "section_privacy") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_privacy),
                subtitle = "All playlists, likes, and history stay private on your device",
                icon = Icons.Rounded.Security
            ) {
                SettingsToggleRow(
                    title = "Pause Listen History",
                    subtitle = "Don't record newly played songs locally",
                    checked = preferences.pauseListenHistory,
                    onCheckedChange = onPauseListenHistoryChange,
                    testTag = "switch_pause_history"
                )
                SettingsToggleRow(
                    title = "Pause Search History",
                    subtitle = "Don't save recent search queries",
                    checked = preferences.pauseSearchHistory,
                    onCheckedChange = onPauseSearchHistoryChange,
                    testTag = "switch_pause_search"
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onClearListenHistory,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_listen_history_btn")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear history")
                    }
                    FilledTonalButton(
                        onClick = onClearSearchHistory,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_search_history_btn")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear searches")
                    }
                }
            }
        }

        // 4.5 Storage, Caching & Offline Downloads
        item(key = "section_storage_cache") {
            SettingsSectionCard(
                title = "Storage & Caching",
                subtitle = "Smart artwork, search & stream cache keeps browsing instant",
                icon = Icons.Rounded.Storage
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "App Cache",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${AppCacheManager.formatBytes(cacheSizeBytes)} used for artwork, feeds & search",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    FilledTonalButton(
                        onClick = onClearCache,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("settings_clear_cache_btn")
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear cache")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenDownloads)
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DownloadDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Offline Downloads",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$downloadedCount saved songs · ${AppCacheManager.formatBytes(downloadedTotalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "Manage",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 5. App Info Footer
        item(key = "section_build_info") {
            SettingsSectionCard(
                title = "Owner's Vibe Engine",
                icon = Icons.Rounded.Bolt
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Owner's Vibe v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Unified high-definition audio engine with background media controls",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (BuildConfig.DEBUG) "DEBUG" else "RELEASE",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
