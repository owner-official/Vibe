package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AppThemeMode
import com.example.model.AudioFormatPreference
import com.example.model.AudioQualityPreference
import com.example.model.EqualizerPreset
import com.example.model.StreamSourceMode
import com.example.model.UserPreferences
import com.example.model.VideoQualityPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sonoraDataStore: DataStore<Preferences> by preferencesDataStore(name = "sonora_settings")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AMOLED_BLACK = booleanPreferencesKey("amoled_black")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val COVER_ADAPTIVE_THEME = booleanPreferencesKey("cover_adaptive_theme")
        val STREAM_SOURCE = stringPreferencesKey("stream_source_v2")
        val PIPED_INSTANCE_URL = stringPreferencesKey("piped_instance_url")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val AUDIO_FORMAT = stringPreferencesKey("audio_format")
        val PROXY_PIPED_STREAMS = booleanPreferencesKey("proxy_piped_streams")
        val SPONSOR_BLOCK_ENABLED = booleanPreferencesKey("sponsor_block_enabled")
        val RADIO_AUTOPLAY_ENABLED = booleanPreferencesKey("radio_autoplay_enabled")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val PLAYBACK_PITCH = floatPreferencesKey("playback_pitch")
        val EQ_PRESET = stringPreferencesKey("eq_preset")
        val PAUSE_LISTEN_HISTORY = booleanPreferencesKey("pause_listen_history")
        val PAUSE_SEARCH_HISTORY = booleanPreferencesKey("pause_search_history")
        val AUTOPLAY_NEXT = booleanPreferencesKey("autoplay_next")
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val OWNER_TAGLINE = stringPreferencesKey("owner_tagline")
        val AURA_MODE_ENABLED = booleanPreferencesKey("aura_mode_enabled")
    }

    val preferencesFlow: Flow<UserPreferences> = context.sonoraDataStore.data.map { prefs ->
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE]?.let {
                runCatching { AppThemeMode.valueOf(it) }.getOrNull()
            } ?: AppThemeMode.DARK,
            amoledBlack = prefs[Keys.AMOLED_BLACK] ?: false,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            coverAdaptiveTheme = prefs[Keys.COVER_ADAPTIVE_THEME] ?: true,
            streamSource = prefs[Keys.STREAM_SOURCE]?.let {
                runCatching { StreamSourceMode.valueOf(it) }.getOrNull()
            } ?: StreamSourceMode.YOUTUBE_MUSIC,
            pipedInstanceUrl = prefs[Keys.PIPED_INSTANCE_URL] ?: "https://pipedapi.kavin.rocks",
            audioQuality = prefs[Keys.AUDIO_QUALITY]?.let {
                runCatching { AudioQualityPreference.valueOf(it) }.getOrNull()
            } ?: AudioQualityPreference.AUTO,
            videoQuality = prefs[Keys.VIDEO_QUALITY]?.let {
                runCatching { VideoQualityPreference.valueOf(it) }.getOrNull()
            } ?: VideoQualityPreference.AUTO,
            audioFormat = prefs[Keys.AUDIO_FORMAT]?.let {
                runCatching { AudioFormatPreference.valueOf(it) }.getOrNull()
            } ?: AudioFormatPreference.AUTO,
            proxyPipedStreams = prefs[Keys.PROXY_PIPED_STREAMS] ?: true,
            sponsorBlockEnabled = prefs[Keys.SPONSOR_BLOCK_ENABLED] ?: true,
            radioAutoplayEnabled = prefs[Keys.RADIO_AUTOPLAY_ENABLED] ?: true,
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            playbackPitch = prefs[Keys.PLAYBACK_PITCH] ?: 1.0f,
            eqPreset = prefs[Keys.EQ_PRESET]?.let {
                runCatching { EqualizerPreset.valueOf(it) }.getOrNull()
            } ?: EqualizerPreset.FLAT,
            pauseListenHistory = prefs[Keys.PAUSE_LISTEN_HISTORY] ?: false,
            pauseSearchHistory = prefs[Keys.PAUSE_SEARCH_HISTORY] ?: false,
            autoplayNext = prefs[Keys.AUTOPLAY_NEXT] ?: true,
            ownerName = prefs[Keys.OWNER_NAME]?.takeIf { it.isNotBlank() } ?: "Owner",
            ownerTagline = prefs[Keys.OWNER_TAGLINE]?.takeIf { it.isNotBlank() } ?: "Pure vibes · Studio sound",
            auraModeEnabled = prefs[Keys.AURA_MODE_ENABLED] ?: false
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.sonoraDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAmoledBlack(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.AMOLED_BLACK] = enabled }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCoverAdaptiveTheme(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.COVER_ADAPTIVE_THEME] = enabled }
    }

    suspend fun setStreamSource(source: StreamSourceMode) {
        context.sonoraDataStore.edit { it[Keys.STREAM_SOURCE] = source.name }
    }

    suspend fun setPipedInstanceUrl(url: String) {
        val cleaned = url.trim().trimEnd('/')
        context.sonoraDataStore.edit { it[Keys.PIPED_INSTANCE_URL] = cleaned }
    }

    suspend fun setAudioQuality(quality: AudioQualityPreference) {
        context.sonoraDataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setVideoQuality(quality: VideoQualityPreference) {
        context.sonoraDataStore.edit { it[Keys.VIDEO_QUALITY] = quality.name }
    }

    suspend fun setAudioFormat(format: AudioFormatPreference) {
        context.sonoraDataStore.edit { it[Keys.AUDIO_FORMAT] = format.name }
    }

    suspend fun setProxyPipedStreams(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.PROXY_PIPED_STREAMS] = enabled }
    }

    suspend fun setSponsorBlockEnabled(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.SPONSOR_BLOCK_ENABLED] = enabled }
    }

    suspend fun setRadioAutoplayEnabled(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.RADIO_AUTOPLAY_ENABLED] = enabled }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.sonoraDataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setPlaybackPitch(pitch: Float) {
        context.sonoraDataStore.edit { it[Keys.PLAYBACK_PITCH] = pitch.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setEqPreset(preset: EqualizerPreset) {
        context.sonoraDataStore.edit { it[Keys.EQ_PRESET] = preset.name }
    }

    suspend fun setPauseListenHistory(paused: Boolean) {
        context.sonoraDataStore.edit { it[Keys.PAUSE_LISTEN_HISTORY] = paused }
    }

    suspend fun setPauseSearchHistory(paused: Boolean) {
        context.sonoraDataStore.edit { it[Keys.PAUSE_SEARCH_HISTORY] = paused }
    }

    suspend fun setAutoplayNext(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.AUTOPLAY_NEXT] = enabled }
    }

    suspend fun setOwnerProfile(name: String, tagline: String) {
        context.sonoraDataStore.edit {
            it[Keys.OWNER_NAME] = name.trim().ifBlank { "Owner" }
            it[Keys.OWNER_TAGLINE] = tagline.trim().ifBlank { "Pure vibes · Studio sound" }
        }
    }

    suspend fun setAuraModeEnabled(enabled: Boolean) {
        context.sonoraDataStore.edit { it[Keys.AURA_MODE_ENABLED] = enabled }
    }
}
