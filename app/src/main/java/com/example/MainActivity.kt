package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.RecordingStatus
import com.example.data.repository.SettingsRepository
import com.example.data.repository.VideoRepository
import com.example.service.FloatingBubbleService
import com.example.ui.MainViewModel
import com.example.ui.components.CountdownOverlay
import com.example.ui.components.DeleteVideoDialog
import com.example.ui.components.InAppFloatingController
import com.example.ui.components.RenameVideoDialog
import com.example.ui.components.VideoDetailsDialog
import com.example.ui.components.VideoPlayerDialog
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.ScreenRecorderTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory(
            applicationContext,
            VideoRepository.getInstance(applicationContext),
            SettingsRepository.getInstance(applicationContext)
        )
    }

    // MediaProjection screen capture consent launcher
    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startRecordingWithConsent(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Screen recording permission was denied", Toast.LENGTH_SHORT).show()
        }
    }

    // Audio Permission Launcher
    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.refreshPermissions()
        if (isGranted) {
            Toast.makeText(this, "Microphone permission granted", Toast.LENGTH_SHORT).show()
        }
    }

    // Notification Permission Launcher
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        viewModel.refreshPermissions()
        if (isGranted) {
            Toast.makeText(this, "Notification permission granted", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIntentExtras(intent)

        setContent {
            ScreenRecorderTheme {
                val uiState by viewModel.uiState.collectAsState()
                val snackbarHostState = remember { SnackbarHostState() }
                val context = LocalContext.current

                LaunchedEffect(uiState.toastMessage) {
                    uiState.toastMessage?.let { msg ->
                        snackbarHostState.showSnackbar(msg)
                        viewModel.clearToast()
                    }
                }

                ScreenRecorderAppContent(
                    uiState = uiState,
                    snackbarHostState = snackbarHostState,
                    onTabSelected = { viewModel.selectTab(it) },
                    onStartRecording = { initiateScreenRecording() },
                    onStopRecording = { viewModel.stopRecording() },
                    onPauseRecording = { viewModel.pauseRecording() },
                    onResumeRecording = { viewModel.resumeRecording() },
                    onToggleOverlay = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                            val overlayIntent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                            startActivity(overlayIntent)
                        } else {
                            viewModel.toggleOverlayService(enable)
                        }
                    },
                    onRequestAudioPermission = {
                        audioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onSearchQueryChange = { viewModel.setSearchQuery(it) },
                    onRefreshRecordings = { viewModel.refreshRecordings() },
                    onPlayVideo = { viewModel.playVideo(it) },
                    onShareVideo = { viewModel.shareVideo(context, it) },
                    onRenameVideo = { viewModel.promptRename(it) },
                    onDeleteVideo = { viewModel.promptDelete(it) },
                    onInfoVideo = { viewModel.showVideoInfo(it) },
                    onSettingsChanged = { viewModel.updateSettings(it) },
                    onConfirmRename = { viewModel.performRename(it) },
                    onCancelRename = { viewModel.cancelRename() },
                    onConfirmDelete = { viewModel.performDelete() },
                    onCancelDelete = { viewModel.cancelDelete() },
                    onClosePlayer = { viewModel.closePlayer() },
                    onCloseInfo = { viewModel.closeVideoInfo() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        viewModel.refreshRecordings()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentExtras(intent)
    }

    private fun handleIntentExtras(intent: Intent?) {
        if (intent == null) return

        if (intent.getBooleanExtra(FloatingBubbleService.EXTRA_REQUEST_RECORD_PROJECTION, false)) {
            initiateScreenRecording()
        }

        val videoUriStr = intent.getStringExtra("PLAY_VIDEO_URI")
        if (!videoUriStr.isNullOrBlank()) {
            viewModel.playVideoByUri(videoUriStr)
        }
    }

    private fun initiateScreenRecording() {
        val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = mpManager.createScreenCaptureIntent()
        projectionLauncher.launch(captureIntent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenRecorderAppContent(
    uiState: com.example.ui.UiState,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (Int) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onRequestAudioPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onRefreshRecordings: () -> Unit,
    onPlayVideo: (com.example.data.model.RecordedVideo) -> Unit,
    onShareVideo: (com.example.data.model.RecordedVideo) -> Unit,
    onRenameVideo: (com.example.data.model.RecordedVideo) -> Unit,
    onDeleteVideo: (com.example.data.model.RecordedVideo) -> Unit,
    onInfoVideo: (com.example.data.model.RecordedVideo) -> Unit,
    onSettingsChanged: (com.example.data.model.RecordSettings) -> Unit,
    onConfirmRename: (String) -> Unit,
    onCancelRename: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onClosePlayer: () -> Unit,
    onCloseInfo: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = when (uiState.selectedTab) {
                                0 -> "Recordings Gallery"
                                1 -> "Recording Studio"
                                else -> "Settings"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 8.dp
                ) {
                    NavigationBarItem(
                        selected = uiState.selectedTab == 0,
                        onClick = { onTabSelected(0) },
                        icon = { Icon(Icons.Default.VideoLibrary, contentDescription = "Gallery") },
                        label = { Text("Gallery") },
                        modifier = Modifier.testTag("nav_gallery_tab"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )

                    NavigationBarItem(
                        selected = uiState.selectedTab == 1,
                        onClick = { onTabSelected(1) },
                        icon = {
                            Icon(
                                imageVector = if (uiState.recordingState.isRecordingOrPaused) Icons.Default.FiberManualRecord else Icons.Default.Videocam,
                                contentDescription = "Studio",
                                tint = if (uiState.recordingState.isRecordingOrPaused) Color(0xFFFF1744) else MaterialTheme.colorScheme.onSurface
                            )
                        },
                        label = {
                            Text(
                                text = if (uiState.recordingState.isRecordingOrPaused) uiState.recordingState.formattedTimer else "Studio"
                            )
                        },
                        modifier = Modifier.testTag("nav_studio_tab"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )

                    NavigationBarItem(
                        selected = uiState.selectedTab == 2,
                        onClick = { onTabSelected(2) },
                        icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                        modifier = Modifier.testTag("nav_settings_tab"),
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            },
            floatingActionButton = {
                if (uiState.selectedTab == 0) {
                    if (uiState.recordingState.isRecordingOrPaused) {
                        ExtendedFloatingActionButton(
                            onClick = onStopRecording,
                            icon = { Icon(Icons.Default.Stop, contentDescription = "Stop recording") },
                            text = { Text("Stop (${uiState.recordingState.formattedTimer})") },
                            containerColor = Color(0xFFE53935),
                            contentColor = Color.White,
                            modifier = Modifier.testTag("fab_stop_recording")
                        )
                    } else {
                        ExtendedFloatingActionButton(
                            onClick = onStartRecording,
                            icon = { Icon(Icons.Default.FiberManualRecord, contentDescription = "Start recording") },
                            text = { Text("Record Screen") },
                            containerColor = Color(0xFFE53935),
                            contentColor = Color.White,
                            modifier = Modifier.testTag("fab_start_recording")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (uiState.selectedTab) {
                    0 -> GalleryScreen(
                        recordings = uiState.filteredRecordings,
                        searchQuery = uiState.searchQuery,
                        isLoading = uiState.isLoadingRecordings,
                        onSearchQueryChange = onSearchQueryChange,
                        onRefresh = onRefreshRecordings,
                        onPlayVideo = onPlayVideo,
                        onShareVideo = onShareVideo,
                        onRenameVideo = onRenameVideo,
                        onDeleteVideo = onDeleteVideo,
                        onInfoVideo = onInfoVideo,
                        onStartRecordingClick = onStartRecording
                    )
                    1 -> StudioScreen(
                        recordingState = uiState.recordingState,
                        settings = uiState.settings,
                        isOverlayEnabled = uiState.isOverlayEnabled,
                        hasOverlayPermission = uiState.hasOverlayPermission,
                        hasAudioPermission = uiState.hasAudioPermission,
                        hasNotificationPermission = uiState.hasNotificationPermission,
                        onStartRecording = onStartRecording,
                        onStopRecording = onStopRecording,
                        onPauseRecording = onPauseRecording,
                        onResumeRecording = onResumeRecording,
                        onToggleOverlay = onToggleOverlay,
                        onOpenSettings = { onTabSelected(2) },
                        onRequestAudioPermission = onRequestAudioPermission,
                        onRequestNotificationPermission = onRequestNotificationPermission
                    )
                    2 -> SettingsScreen(
                        settings = uiState.settings,
                        onSettingsChanged = onSettingsChanged
                    )
                }
            }
        }

        // In-App Draggable Floating Controller (Layered on top of Scaffold)
        InAppFloatingController(
            recordingState = uiState.recordingState,
            onStartRecording = onStartRecording,
            onStopRecording = onStopRecording,
            onPauseRecording = onPauseRecording,
            onResumeRecording = onResumeRecording
        )

        // Countdown Overlay (3, 2, 1)
        if (uiState.recordingState.status == RecordingStatus.COUNTDOWN) {
            CountdownOverlay(countdownRemaining = uiState.recordingState.countdownRemaining)
        }

        // In-App Video Player Dialog
        uiState.activePlayingVideo?.let { video ->
            VideoPlayerDialog(
                video = video,
                onDismiss = onClosePlayer,
                onShare = { onShareVideo(video) },
                onDelete = { onDeleteVideo(video) }
            )
        }

        // Video Details Dialog
        uiState.activeInfoVideo?.let { video ->
            VideoDetailsDialog(
                video = video,
                onDismiss = onCloseInfo
            )
        }

        // Rename Video Dialog
        uiState.videoToRename?.let { video ->
            RenameVideoDialog(
                video = video,
                onConfirm = onConfirmRename,
                onDismiss = onCancelRename
            )
        }

        // Delete Video Confirmation Dialog
        uiState.videoToDelete?.let { video ->
            DeleteVideoDialog(
                video = video,
                onConfirm = onConfirmDelete,
                onDismiss = onCancelDelete
            )
        }
    }
}
