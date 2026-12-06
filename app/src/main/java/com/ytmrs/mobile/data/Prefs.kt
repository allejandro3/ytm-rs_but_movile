package com.ytmrs.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("ytm_prefs", Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(sp.getString("theme_mode", "dark") ?: "dark")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _accent = MutableStateFlow(sp.getString("accent", "#FF4E45") ?: "#FF4E45")
    val accent: StateFlow<String> = _accent.asStateFlow()

    /**
     * Autoplay: the queue keeps playing similar songs after the last one, as YouTube Music
     * does. On by default; the queue sheet and Ajustes can turn it off.
     */
    private val _autoplay = MutableStateFlow(sp.getBoolean("autoplay", true))
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(sp.getFloat("playback_speed", 1.0f))
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _equalizerEnabled = MutableStateFlow(sp.getBoolean("equalizer_enabled", false))
    val equalizerEnabled: StateFlow<Boolean> = _equalizerEnabled.asStateFlow()

    private val _equalizerPreset = MutableStateFlow(sp.getInt("equalizer_preset", 0))
    val equalizerPreset: StateFlow<Int> = _equalizerPreset.asStateFlow()

    private val _loudnessNormalization = MutableStateFlow(sp.getBoolean("loudness_normalization", false))
    val loudnessNormalization: StateFlow<Boolean> = _loudnessNormalization.asStateFlow()

    private val _filterExplicit = MutableStateFlow(sp.getBoolean("filter_explicit", false))
    val filterExplicit: StateFlow<Boolean> = _filterExplicit.asStateFlow()

    fun setThemeMode(value: String) {
        sp.edit().putString("theme_mode", value).apply()
        _themeMode.value = value
    }

    fun setAccent(value: String) {
        sp.edit().putString("accent", value).apply()
        _accent.value = value
    }

    fun setAutoplay(value: Boolean) {
        sp.edit().putBoolean("autoplay", value).apply()
        _autoplay.value = value
    }

    fun setPlaybackSpeed(value: Float) {
        sp.edit().putFloat("playback_speed", value).apply()
        _playbackSpeed.value = value
    }

    fun setEqualizerEnabled(value: Boolean) {
        sp.edit().putBoolean("equalizer_enabled", value).apply()
        _equalizerEnabled.value = value
    }

    fun setEqualizerPreset(value: Int) {
        sp.edit().putInt("equalizer_preset", value).apply()
        _equalizerPreset.value = value
    }

    fun setLoudnessNormalization(value: Boolean) {
        sp.edit().putBoolean("loudness_normalization", value).apply()
        _loudnessNormalization.value = value
    }

    fun setFilterExplicit(value: Boolean) {
        sp.edit().putBoolean("filter_explicit", value).apply()
        _filterExplicit.value = value
    }
}
