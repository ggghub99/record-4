package com.example.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.RecordSettings
import com.example.data.model.RecordedVideo
import com.example.data.model.RecordingState
import com.example.data.repository.SettingsRepository
import com.example.data.repository.VideoRepository
import com.example.service.FloatingBubbleService
import com.example.service.RecordingStateManager
import com.example.service.ScreenRecordService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class UiState(
    val recordings: List<RecordedVideo> = emptyList(),
    val filteredRecordings: List<RecordedVideo> = emptyList(),
    val searchQuery: String = "",
    val recordingState: RecordingState = RecordingState(),
    val settings: RecordSettings = RecordSettings(),
    val selectedTab: Int = 0, // 0 = Gallery, 1 = Studio / Controls, 2 = Settings
    val activePlayingVideo: RecordedVideo? = null,
    val activeInfoVideo: RecordedVideo? = null,
    val videoToRename: RecordedVideo? = null,
    val videoToDelete: RecordedVideo? = null,
    val isOverlayEnabled: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val isLoadingRecordings: Boolean = false,
    val toastMessage: String? = null
)

class MainViewModel(
    private val context: Context,
    private val videoRepository: VideoRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _rawRecordings = MutableStateFlow<List<RecordedVideo>>(emptyList())
    private val _selectedTab = MutableStateFlow(1)
    private val _activePlayingVideo = MutableStateFlow<RecordedVideo?>(null)
    private val _activeInfoVideo = MutableStateFlow<RecordedVideo?>(null)
    private val _videoToRename = MutableStateFlow<RecordedVideo?>(null)
    private val _videoToDelete = MutableStateFlow<RecordedVideo?>(null)
    private val _isOverlayEnabled = MutableStateFlow(false)
    private val _permissionState = MutableStateFlow(Triple(false, false, false)) // overlay, audio, notif
    private val _isLoadingRecordings = MutableStateFlow(false)
    private val _toastMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<UiState> = combine(
        _rawRecordings,
        _searchQuery,
        RecordingStateManager.state,
        settingsRepository.settingsFlow,
        _selectedTab,
        _activePlayingVideo,
        _activeInfoVideo,
        _videoToRename,
        _videoToDelete,
        _isOverlayEnabled,
        _permissionState,
        _isLoadingRecordings,
        _toastMessage
    ) { params ->
        val recordings = params[0] as List<RecordedVideo>
        val query = params[1] as String
        val recState = params[2] as RecordingState
        val settings = params[3] as RecordSettings
        val tab = params[4] as Int
        val playing = params[5] as RecordedVideo?
        val info = params[6] as RecordedVideo?
        val toRename = params[7] as RecordedVideo?
        val toDelete = params[8] as RecordedVideo?
        val overlayEnabled = params[9] as Boolean
        val permissions = params[10] as Triple<Boolean, Boolean, Boolean>
        val isLoading = params[11] as Boolean
        val toast = params[12] as String?

        val filtered = if (query.isBlank()) {
            recordings
        } else {
            recordings.filter { it.title.contains(query, ignoreCase = true) }
        }

        UiState(
            recordings = recordings,
            filteredRecordings = filtered,
            searchQuery = query,
            recordingState = recState,
            settings = settings,
            selectedTab = tab,
            activePlayingVideo = playing,
            activeInfoVideo = info,
            videoToRename = toRename,
            videoToDelete = toDelete,
            isOverlayEnabled = overlayEnabled,
            hasOverlayPermission = permissions.first,
            hasAudioPermission = permissions.second,
            hasNotificationPermission = permissions.third,
            isLoadingRecordings = isLoading,
            toastMessage = toast
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UiState()
    )

    init {
        refreshPermissions()
        refreshRecordings()
        observeRecordingEvents()
    }

    fun refreshPermissions() {
        val hasOverlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        _permissionState.value = Triple(hasOverlay, hasAudio, hasNotif)
        _isOverlayEnabled.value = hasOverlay && isServiceRunning(FloatingBubbleService::class.java)
    }

    fun refreshRecordings() {
        viewModelScope.launch {
            _isLoadingRecordings.value = true
            val list = videoRepository.getRecordings()
            _rawRecordings.value = list
            _isLoadingRecordings.value = false
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectTab(tab: Int) {
        _selectedTab.value = tab
    }

    fun updateSettings(newSettings: RecordSettings) {
        settingsRepository.updateSettings(newSettings)
        RecordingStateManager.updateSettings(newSettings)
        _toastMessage.value = "Settings updated"
    }

    fun toggleOverlayService(enable: Boolean) {
        if (enable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                _toastMessage.value = "Overlay permission required"
                return
            }
            FloatingBubbleService.start(context)
            _isOverlayEnabled.value = true
            _toastMessage.value = "Floating Bubble activated"
        } else {
            FloatingBubbleService.stop(context)
            _isOverlayEnabled.value = false
            _toastMessage.value = "Floating Bubble closed"
        }
    }

    fun startRecordingWithConsent(resultCode: Int, data: Intent) {
        val currentSettings = settingsRepository.settingsFlow.value
        val countdown = currentSettings.countdownSeconds

        if (countdown > 0) {
            RecordingStateManager.startCountdown(countdown) {
                ScreenRecordService.start(context, resultCode, data)
            }
        } else {
            ScreenRecordService.start(context, resultCode, data)
        }
    }

    fun pauseRecording() {
        ScreenRecordService.pause(context)
    }

    fun resumeRecording() {
        ScreenRecordService.resume(context)
    }

    fun stopRecording() {
        ScreenRecordService.stop(context)
    }

    fun playVideo(video: RecordedVideo) {
        _activePlayingVideo.value = video
    }

    fun playVideoByUri(uriString: String) {
        viewModelScope.launch {
            val list = videoRepository.getRecordings()
            val match = list.firstOrNull { it.uri.toString() == uriString }
            if (match != null) {
                _activePlayingVideo.value = match
            } else {
                val parsed = Uri.parse(uriString)
                _activePlayingVideo.value = RecordedVideo(
                    id = 0,
                    uri = parsed,
                    title = "Screen Recording",
                    durationMs = 0,
                    sizeBytes = 0,
                    dateAddedSec = System.currentTimeMillis() / 1000,
                    width = 1080,
                    height = 1920
                )
            }
        }
    }

    fun closePlayer() {
        _activePlayingVideo.value = null
    }

    fun showVideoInfo(video: RecordedVideo) {
        _activeInfoVideo.value = video
    }

    fun closeVideoInfo() {
        _activeInfoVideo.value = null
    }

    fun promptRename(video: RecordedVideo) {
        _videoToRename.value = video
    }

    fun cancelRename() {
        _videoToRename.value = null
    }

    fun performRename(newName: String) {
        val target = _videoToRename.value ?: return
        if (newName.isBlank()) return

        viewModelScope.launch {
            val success = videoRepository.renameVideo(target, newName)
            if (success) {
                _toastMessage.value = "Video renamed successfully"
                refreshRecordings()
            } else {
                _toastMessage.value = "Failed to rename video"
            }
            _videoToRename.value = null
        }
    }

    fun promptDelete(video: RecordedVideo) {
        _videoToDelete.value = video
    }

    fun cancelDelete() {
        _videoToDelete.value = null
    }

    fun performDelete() {
        val target = _videoToDelete.value ?: return
        viewModelScope.launch {
            val success = videoRepository.deleteVideo(target)
            if (success) {
                _toastMessage.value = "Video deleted"
                if (_activePlayingVideo.value?.id == target.id) {
                    _activePlayingVideo.value = null
                }
                refreshRecordings()
            } else {
                _toastMessage.value = "Could not delete video"
            }
            _videoToDelete.value = null
        }
    }

    fun shareVideo(context: Context, video: RecordedVideo) {
        val intent = videoRepository.createShareIntent(video)
        val chooser = Intent.createChooser(intent, "Share Recording").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun observeRecordingEvents() {
        viewModelScope.launch {
            RecordingStateManager.events.collect { event ->
                when (event) {
                    is com.example.service.RecordingEvent.Started -> {
                        _toastMessage.value = "Recording in progress..."
                    }
                    is com.example.service.RecordingEvent.Stopped -> {
                        _toastMessage.value = "Recording saved to gallery"
                        refreshRecordings()
                    }
                    is com.example.service.RecordingEvent.Error -> {
                        _toastMessage.value = "Recording error: ${event.message}"
                    }
                    else -> {}
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun isServiceRunning(serviceClass: Class<*>): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager?
        for (service in manager?.getRunningServices(Int.MAX_VALUE) ?: emptyList()) {
            if (serviceClass.name == service.service.className) {
                return true
            }
        }
        return false
    }

    class Factory(
        private val context: Context,
        private val videoRepository: VideoRepository,
        private val settingsRepository: SettingsRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(context, videoRepository, settingsRepository) as T
        }
    }
}
