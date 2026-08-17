package com.example.data.model

import android.net.Uri

enum class RecordingStatus {
    IDLE,
    COUNTDOWN,
    RECORDING,
    PAUSED,
    STOPPED,
    ERROR
}

data class RecordingState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val elapsedSeconds: Long = 0L,
    val countdownRemaining: Int = 0,
    val activeUri: Uri? = null,
    val settings: RecordSettings = RecordSettings(),
    val errorMessage: String? = null,
    val lastRecordedUri: Uri? = null
) {
    val isRecordingOrPaused: Boolean
        get() = status == RecordingStatus.RECORDING || status == RecordingStatus.PAUSED

    val formattedTimer: String
        get() {
            val minutes = elapsedSeconds / 60
            val seconds = elapsedSeconds % 60
            val hours = minutes / 60
            return if (hours > 0) {
                String.format(java.util.Locale.getDefault(), "%02d:%02d:%02d", hours, minutes % 60, seconds)
            } else {
                String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds)
            }
        }
}
