package com.example.service

import android.net.Uri
import com.example.data.model.RecordSettings
import com.example.data.model.RecordingState
import com.example.data.model.RecordingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

object RecordingStateManager {
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var timerJob: Job? = null

    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RecordingEvent>(extraBufferCapacity = 10)
    val events: SharedFlow<RecordingEvent> = _events.asSharedFlow()

    fun updateSettings(settings: RecordSettings) {
        _state.value = _state.value.copy(settings = settings)
    }

    fun startCountdown(totalSeconds: Int, onFinish: () -> Unit) {
        if (totalSeconds <= 0) {
            onFinish()
            return
        }

        timerJob?.cancel()
        _state.value = _state.value.copy(
            status = RecordingStatus.COUNTDOWN,
            countdownRemaining = totalSeconds,
            errorMessage = null
        )

        timerJob = scope.launch {
            for (i in totalSeconds downTo 1) {
                _state.value = _state.value.copy(countdownRemaining = i)
                delay(1000)
            }
            _state.value = _state.value.copy(countdownRemaining = 0)
            onFinish()
        }
    }

    fun onRecordingStarted(activeUri: Uri?, settings: RecordSettings) {
        timerJob?.cancel()
        _state.value = _state.value.copy(
            status = RecordingStatus.RECORDING,
            elapsedSeconds = 0L,
            activeUri = activeUri,
            settings = settings,
            errorMessage = null
        )

        startElapsedTimer()
        scope.launch {
            _events.emit(RecordingEvent.Started)
        }
    }

    fun onRecordingPaused() {
        if (_state.value.status == RecordingStatus.RECORDING) {
            timerJob?.cancel()
            _state.value = _state.value.copy(status = RecordingStatus.PAUSED)
            scope.launch {
                _events.emit(RecordingEvent.Paused)
            }
        }
    }

    fun onRecordingResumed() {
        if (_state.value.status == RecordingStatus.PAUSED) {
            _state.value = _state.value.copy(status = RecordingStatus.RECORDING)
            startElapsedTimer()
            scope.launch {
                _events.emit(RecordingEvent.Resumed)
            }
        }
    }

    fun onRecordingStopped(savedUri: Uri?) {
        timerJob?.cancel()
        val currentUri = savedUri ?: _state.value.activeUri
        _state.value = _state.value.copy(
            status = RecordingStatus.STOPPED,
            lastRecordedUri = currentUri,
            activeUri = null
        )
        scope.launch {
            _events.emit(RecordingEvent.Stopped(currentUri))
        }
    }

    fun onRecordingError(message: String) {
        timerJob?.cancel()
        _state.value = _state.value.copy(
            status = RecordingStatus.ERROR,
            errorMessage = message
        )
        scope.launch {
            _events.emit(RecordingEvent.Error(message))
        }
    }

    fun reset() {
        timerJob?.cancel()
        _state.value = RecordingState(settings = _state.value.settings)
    }

    private fun startElapsedTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (true) {
                delay(1000)
                if (_state.value.status == RecordingStatus.RECORDING) {
                    _state.value = _state.value.copy(
                        elapsedSeconds = _state.value.elapsedSeconds + 1
                    )
                }
            }
        }
    }
}

sealed interface RecordingEvent {
    data object Started : RecordingEvent
    data object Paused : RecordingEvent
    data object Resumed : RecordingEvent
    data class Stopped(val uri: Uri?) : RecordingEvent
    data class Error(val message: String) : RecordingEvent
}
