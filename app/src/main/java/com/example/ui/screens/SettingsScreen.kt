package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.model.AppThemeMode
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.PipedInstanceInfo
import com.example.model.StreamSourceMode
import com.example.model.UserPreferences

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    preferences: UserPreferences,
    instanceTestStatus: String?,
    pipedInstances: List<PipedInstanceInfo>,
    isLoadingInstances: Boolean,
    onBack: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onAmoledChange: (Boolean) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onStreamSourceChange: (StreamSourceMode) -> Unit,
    onAudioQualityChange: (AudioQualityPreference) -> Unit,
    onAudioFormatChange: (AudioFormatPreference) -> Unit,
    onProxyPipedChange: (Boolean) -> Unit,
    onSponsorBlockChange: (Boolean) -> Unit,
    onRadioAutoplayChange: (Boolean) -> Unit,
    onSavePipedUrl: (String) -> Unit,
    onTestPipedUrl: (String) -> Unit,
    onRefreshPipedInstances: () -> Unit,
    onEqPresetChange: (EqualizerPreset) -> Unit,
    onAutoplayChange: (Boolean) -> Unit,
    onPauseListenHistoryChange: (Boolean) -> Unit,
    onPauseSearchHistoryChange: (Boolean) -> Unit,
    onClearListenHistory: () -> Unit,
    onClearSearchHistory: () -> Unit,
    bottomContentPadding: PaddingValues = PaddingValues(bottom = 120.dp)
) {
    BackHandler(onBack = onBack)
    var pipedUrlDraft by remember(preferences.pipedInstanceUrl) {
        mutableStateOf(preferences.pipedInstanceUrl)
    }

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
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "${preferences.streamSource.label} · ${preferences.audioQuality.badge}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        // 1. Multi-Tier Audio Quality & Fidelity Studio Card
        item(key = "section_quality") {
            SettingsSectionCard(
                title = "Audio Stream Quality",
                subtitle = "Choose from 6 streaming bitrates — applies immediately to new playback",
                icon = Icons.Filled.HighQuality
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = if (selected) 1.4.dp else 0.7.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                    },
                                    shape = cardShape
                                )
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
                                            imageVector = Icons.Filled.CheckCircle,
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
                Text("Preferred Audio Codec", style = MaterialTheme.typography.titleSmall)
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
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("audio_format_${fmt.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 2. Streaming Source & Piped Instance Switcher
        item(key = "section_instance") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_instance),
                subtitle = "Switch between free zero-key full-song APIs and LibreTube engines",
                icon = Icons.Filled.CloudQueue
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StreamSourceMode.entries.forEach { mode ->
                        val selected = preferences.streamSource == mode
                        val shape = RoundedCornerShape(14.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)
                                    else Color.Transparent
                                )
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent,
                                    shape = shape
                                )
                                .clickable { onStreamSourceChange(mode) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onStreamSourceChange(mode) },
                                modifier = Modifier.testTag("source_${mode.name.lowercase()}")
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    mode.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    mode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = pipedUrlDraft,
                    onValueChange = { pipedUrlDraft = it },
                    label = { Text("Custom Piped API Instance URL") },
                    placeholder = { Text("https://pipedapi.kavin.rocks") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("piped_url_input")
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onSavePipedUrl(pipedUrlDraft) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("save_piped_url_button")
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                    FilledTonalButton(
                        onClick = { onTestPipedUrl(pipedUrlDraft) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("test_piped_url_button")
                    ) {
                        Text("Test instance")
                    }
                }
                if (!instanceTestStatus.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = instanceTestStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Live Public Piped Instances", style = MaterialTheme.typography.titleSmall)
                    FilledTonalButton(
                        onClick = onRefreshPipedInstances,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(if (isLoadingInstances) "Loading…" else "Refresh", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (pipedInstances.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pipedInstances.take(8).forEach { inst ->
                            val selected = preferences.pipedInstanceUrl.equals(inst.apiUrl, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    pipedUrlDraft = inst.apiUrl
                                    onSavePipedUrl(inst.apiUrl)
                                },
                                label = {
                                    val uptime = String.format("%.0f%%", inst.uptime24h)
                                    Text("${inst.name} ($uptime)")
                                },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. Playback Engine, Equalizer & LibreTube Logic
        item(key = "section_audio") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_audio),
                subtitle = "SponsorBlock, smart radio auto-queue, and 5-band equalizer",
                icon = Icons.Filled.GraphicEq
            ) {
                SettingsToggleRow(
                    title = "SponsorBlock Auto-Skip",
                    subtitle = "Automatically skip sponsors, intros, outros, and non-music sections",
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
                SettingsToggleRow(
                    title = "Proxy Piped Audio Streams",
                    subtitle = "Route Piped audio streams via instance proxy when needed",
                    checked = preferences.proxyPipedStreams,
                    onCheckedChange = onProxyPipedChange,
                    testTag = "switch_proxy_piped"
                )
                Spacer(Modifier.height(10.dp))
                Text("Default Equalizer Preset", style = MaterialTheme.typography.titleSmall)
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
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }
        }

        // 4. Appearance (Obsidian Dark, Pure Black AMOLED, Material You)
        item(key = "section_appearance") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_appearance),
                subtitle = "Personalize surface depth, AMOLED black, and dynamic palette",
                icon = Icons.Filled.Palette
            ) {
                Text("Theme Mode", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = preferences.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                SettingsToggleRow(
                    title = "Pure Black AMOLED Mode",
                    subtitle = "True #000000 dark canvas for OLED displays",
                    checked = preferences.amoledBlack,
                    onCheckedChange = onAmoledChange,
                    testTag = "switch_amoled"
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SettingsToggleRow(
                        title = "Material You Dynamic Color",
                        subtitle = "Match app accents to your Android wallpaper",
                        checked = preferences.dynamicColor,
                        onCheckedChange = onDynamicColorChange,
                        testTag = "switch_dynamic_color"
                    )
                }
            }
        }

        // 5. Privacy & History
        item(key = "section_privacy") {
            SettingsSectionCard(
                title = stringResource(R.string.settings_privacy),
                subtitle = "All playlists, likes, and history stay private on your device",
                icon = Icons.Filled.Security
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
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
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
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear searches")
                    }
                }
            }
        }

        // 6. R8 Release Build & Engine Status Footer
        item(key = "section_build_info") {
            SettingsSectionCard(
                title = "Engine & Build Profile",
                icon = Icons.Filled.Bolt
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Sonora v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = "R8 Minification & Resource Shrinking enabled for Release builds",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (BuildConfig.DEBUG) "DEBUG" else "R8 OPT",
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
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
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
