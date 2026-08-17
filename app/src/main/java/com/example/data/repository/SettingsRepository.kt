package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.data.model.AudioSourceOption
import com.example.data.model.RecordSettings
import com.example.data.model.VideoBitrate
import com.example.data.model.VideoFps
import com.example.data.model.VideoResolution
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("screen_recorder_prefs", Context.MODE_PRIVATE)

    private val _settingsFlow = MutableStateFlow(loadSettings())
    val settingsFlow: StateFlow<RecordSettings> = _settingsFlow.asStateFlow()

    private fun loadSettings(): RecordSettings {
        val resName = prefs.getString(KEY_RESOLUTION, VideoResolution.FULL_HD.name)
        val fpsVal = prefs.getInt(KEY_FPS, 30)
        val bitrateVal = prefs.getInt(KEY_BITRATE, 8_000_000)
        val audioName = prefs.getString(KEY_AUDIO, AudioSourceOption.MIC.name)
        val countdown = prefs.getInt(KEY_COUNTDOWN, 3)
        val shake = prefs.getBoolean(KEY_SHAKE, true)
        val screenOff = prefs.getBoolean(KEY_SCREEN_OFF, true)
        val autoHide = prefs.getBoolean(KEY_AUTO_HIDE, false)

        return RecordSettings(
            resolution = VideoResolution.fromName(resName),
            fps = VideoFps.fromFps(fpsVal),
            bitrate = VideoBitrate.fromBitrate(bitrateVal),
            audioSource = AudioSourceOption.fromName(audioName),
            countdownSeconds = countdown,
            shakeToStop = shake,
            stopOnScreenOff = screenOff,
            autoHideFloatingBubble = autoHide
        )
    }

    fun updateSettings(newSettings: RecordSettings) {
        prefs.edit().apply {
            putString(KEY_RESOLUTION, newSettings.resolution.name)
            putInt(KEY_FPS, newSettings.fps.fps)
            putInt(KEY_BITRATE, newSettings.bitrate.bitrateBps)
            putString(KEY_AUDIO, newSettings.audioSource.name)
            putInt(KEY_COUNTDOWN, newSettings.countdownSeconds)
            putBoolean(KEY_SHAKE, newSettings.shakeToStop)
            putBoolean(KEY_SCREEN_OFF, newSettings.stopOnScreenOff)
            putBoolean(KEY_AUTO_HIDE, newSettings.autoHideFloatingBubble)
            apply()
        }
        _settingsFlow.value = newSettings
    }

    companion object {
        private const val KEY_RESOLUTION = "pref_resolution"
        private const val KEY_FPS = "pref_fps"
        private const val KEY_BITRATE = "pref_bitrate"
        private const val KEY_AUDIO = "pref_audio"
        private const val KEY_COUNTDOWN = "pref_countdown"
        private const val KEY_SHAKE = "pref_shake"
        private const val KEY_SCREEN_OFF = "pref_screen_off"
        private const val KEY_AUTO_HIDE = "pref_auto_hide"

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
