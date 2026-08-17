package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.AudioSourceOption
import com.example.data.model.RecordSettings
import com.example.data.model.RecordingStatus
import com.example.data.model.VideoResolution
import com.example.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

class ScreenRecordService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var notificationUpdateJob: Job? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null

    private var outputUri: Uri? = null
    private var pfd: ParcelFileDescriptor? = null
    private var tempVideoFile: File? = null
    private var currentSettings: RecordSettings = RecordSettings()

    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var lastShakeTime: Long = 0
    private var lastAccelMagnitude = 0.0

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                if (currentSettings.stopOnScreenOff && RecordingStateManager.state.value.isRecordingOrPaused) {
                    Log.d(TAG, "Screen turned off. Stopping recording as configured.")
                    stopScreenRecording()
                }
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            super.onStop()
            Log.d(TAG, "MediaProjection onStop triggered")
            stopScreenRecording()
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels()
        registerScreenOffReceiver()
        initShakeSensor()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action

        when (action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != 0 && resultData != null) {
                    val settingsRepo = SettingsRepository.getInstance(this)
                    currentSettings = settingsRepo.settingsFlow.value
                    startScreenRecording(resultCode, resultData)
                } else {
                    stopSelf()
                }
            }
            ACTION_PAUSE -> pauseScreenRecording()
            ACTION_RESUME -> resumeScreenRecording()
            ACTION_STOP -> stopScreenRecording()
            else -> {
                if (!RecordingStateManager.state.value.isRecordingOrPaused) {
                    stopSelf()
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun startScreenRecording(resultCode: Int, resultData: Intent) {
        try {
            // Start Foreground immediately with high priority notification
            val initialNotification = buildNotification("Starting recording...", isPaused = false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    initialNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, initialNotification)
            }

            // Setup Screen Metrics
            val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val displayMetrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(displayMetrics)

            var recordWidth = displayMetrics.widthPixels
            var recordHeight = displayMetrics.heightPixels
            val densityDpi = displayMetrics.densityDpi

            // Make sure dimensions are even
            if (recordWidth % 2 != 0) recordWidth -= 1
            if (recordHeight % 2 != 0) recordHeight -= 1

            // Scale resolution if not NATIVE
            if (currentSettings.resolution != VideoResolution.NATIVE) {
                val targetW = currentSettings.resolution.width
                val targetH = currentSettings.resolution.height
                val isPortrait = recordHeight >= recordWidth

                val chosenW = if (isPortrait) minOf(targetW, targetH) else maxOf(targetW, targetH)
                val chosenH = if (isPortrait) maxOf(targetW, targetH) else minOf(targetW, targetH)

                // Only downscale if target is smaller or within bounds
                if (chosenW > 0 && chosenH > 0) {
                    recordWidth = (chosenW / 2) * 2
                    recordHeight = (chosenH / 2) * 2
                }
            }

            // Setup Output File (MediaStore + Temp file backup)
            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "ScreenRecord_$timeStamp.mp4"

            tempVideoFile = File(cacheDir, fileName)
            if (tempVideoFile?.exists() == true) tempVideoFile?.delete()

            // Prepare MediaStore entry
            val contentValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecordings")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }

            outputUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)

            // Setup MediaRecorder with safe audio fallback
            var isAudioConfigured = false
            val hasMic = currentSettings.audioSource == AudioSourceOption.MIC

            fun setupRecorder(withAudio: Boolean): MediaRecorder {
                val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(this)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }

                if (withAudio) {
                    try {
                        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to set audio source MIC", e)
                    }
                }

                recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)

                // Output destination
                if (outputUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    pfd = contentResolver.openFileDescriptor(outputUri!!, "rw")
                    if (pfd != null) {
                        recorder.setOutputFile(pfd!!.fileDescriptor)
                    } else {
                        recorder.setOutputFile(tempVideoFile!!.absolutePath)
                    }
                } else {
                    recorder.setOutputFile(tempVideoFile!!.absolutePath)
                }

                recorder.setVideoSize(recordWidth, recordHeight)
                recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                if (withAudio) {
                    try {
                        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                        recorder.setAudioEncodingBitRate(128000)
                        recorder.setAudioSamplingRate(44100)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to set AAC audio encoder", e)
                    }
                }

                recorder.setVideoEncodingBitRate(currentSettings.bitrate.bitrateBps)
                recorder.setVideoFrameRate(currentSettings.fps.fps)
                recorder.prepare()
                return recorder
            }

            try {
                mediaRecorder = setupRecorder(hasMic)
                isAudioConfigured = hasMic
            } catch (e: Exception) {
                if (hasMic) {
                    Log.w(TAG, "Audio setup failed, falling back to video-only recording", e)
                    mediaRecorder?.release()
                    pfd?.close()
                    pfd = null
                    mediaRecorder = setupRecorder(false)
                } else {
                    throw e
                }
            }

            // Auto-start floating bubble if permission granted
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                try {
                    FloatingBubbleService.start(this)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not auto-start FloatingBubbleService", e)
                }
            }

            // Obtain MediaProjection
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mpManager.getMediaProjection(resultCode, resultData)
            mediaProjection?.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

            // Create VirtualDisplay
            val surface = mediaRecorder?.surface
            if (surface == null) {
                throw IllegalStateException("MediaRecorder surface is null")
            }

            virtualDisplay = mediaProjection?.createVirtualDisplay(
                "ScreenRecorderDisplay",
                recordWidth,
                recordHeight,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null
            )

            // Start Recording!
            mediaRecorder?.start()
            vibrateDevice(50)

            RecordingStateManager.onRecordingStarted(outputUri, currentSettings)
            startLiveNotificationUpdates()

            Log.d(TAG, "Screen recording started successfully ($recordWidth x $recordHeight @ ${currentSettings.fps.fps}fps)")

        } catch (e: Exception) {
            Log.e(TAG, "Failed to start screen recording", e)
            RecordingStateManager.onRecordingError(e.localizedMessage ?: "Failed to start recorder")
            cleanUpResources()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun pauseScreenRecording() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                mediaRecorder?.pause()
                RecordingStateManager.onRecordingPaused()
                vibrateDevice(30)
                updateNotification()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error pausing recording", e)
        }
    }

    private fun resumeScreenRecording() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                mediaRecorder?.resume()
                RecordingStateManager.onRecordingResumed()
                vibrateDevice(30)
                updateNotification()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error resuming recording", e)
        }
    }

    private fun stopScreenRecording() {
        notificationUpdateJob?.cancel()
        vibrateDevice(100)

        var finalSavedUri = outputUri

        try {
            mediaRecorder?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error during mediaRecorder.stop() (likely stopped immediately)", e)
        }

        try {
            pfd?.close()
            pfd = null
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Finalize MediaStore pending flag
        if (outputUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                contentResolver.update(outputUri!!, values, null, null)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update IS_PENDING on MediaStore", e)
            }
        } else if (tempVideoFile != null && tempVideoFile!!.exists()) {
            // If outputUri was not saved directly to MediaStore via pfd, copy from temp file
            finalSavedUri = copyTempFileToMediaStore(tempVideoFile!!)
        }

        cleanUpResources()
        RecordingStateManager.onRecordingStopped(finalSavedUri)

        // Show Post-Recording Notification
        showRecordingFinishedNotification(finalSavedUri)

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun copyTempFileToMediaStore(file: File): Uri? {
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.SIZE, file.length())
                put(MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecordings")
                }
            }
            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(file).use { input ->
                        input.copyTo(out)
                    }
                }
                file.delete()
            }
            uri
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy temp file to MediaStore", e)
            Uri.fromFile(file)
        }
    }

    private fun cleanUpResources() {
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaRecorder = null

        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        virtualDisplay = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaProjection = null
    }

    private fun startLiveNotificationUpdates() {
        notificationUpdateJob?.cancel()
        notificationUpdateJob = serviceScope.launch {
            while (RecordingStateManager.state.value.isRecordingOrPaused) {
                updateNotification()
                delay(1000)
            }
        }
    }

    private fun updateNotification() {
        val state = RecordingStateManager.state.value
        val isPaused = state.status == RecordingStatus.PAUSED
        val text = if (isPaused) "Paused • ${state.formattedTimer}" else "Recording screen • ${state.formattedTimer}"
        val notification = buildNotification(text, isPaused)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(contentText: String, isPaused: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Stop Action
        val stopIntent = Intent(this, RecordActionReceiver::class.java).apply {
            action = RecordActionReceiver.ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getBroadcast(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Pause/Resume Action
        val pauseResumeAction = if (isPaused) {
            val resumeIntent = Intent(this, RecordActionReceiver::class.java).apply {
                action = RecordActionReceiver.ACTION_RESUME
            }
            val resumePendingIntent = PendingIntent.getBroadcast(
                this,
                2,
                resumeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                "Resume",
                resumePendingIntent
            ).build()
        } else {
            val pauseIntent = Intent(this, RecordActionReceiver::class.java).apply {
                action = RecordActionReceiver.ACTION_PAUSE
            }
            val pausePendingIntent = PendingIntent.getBroadcast(
                this,
                3,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                "Pause",
                pausePendingIntent
            ).build()
        }

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Stop",
            stopPendingIntent
        ).build()

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen Recorder")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(pauseResumeAction)
            .addAction(stopAction)
            .build()
    }

    private fun showRecordingFinishedNotification(videoUri: Uri?) {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (videoUri != null) {
                putExtra("PLAY_VIDEO_URI", videoUri.toString())
            }
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_FINISHED_ID)
            .setContentTitle("Screen recording saved")
            .setContentText("Tap to view your recorded video")
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentIntent(openAppPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        if (videoUri != null) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, videoUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val sharePendingIntent = PendingIntent.getActivity(
                this,
                11,
                Intent.createChooser(shareIntent, "Share Screen Recording"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_share, "Share", sharePendingIntent)
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_FINISHED_ID, builder.build())
    }

    private fun ensureNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val ongoingChannel = NotificationChannel(
                CHANNEL_ID,
                "Screen Recording Controls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active screen recording status and quick controls"
                setShowBadge(false)
            }

            val finishedChannel = NotificationChannel(
                CHANNEL_FINISHED_ID,
                "Recording Completed",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when recordings are finalized and saved"
            }

            nm.createNotificationChannel(ongoingChannel)
            nm.createNotificationChannel(finishedChannel)
        }
    }

    private fun registerScreenOffReceiver() {
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        registerReceiver(screenOffReceiver, filter)
    }

    private fun initShakeSensor() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        accelerometer?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || !currentSettings.shakeToStop || !RecordingStateManager.state.value.isRecordingOrPaused) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        val magnitude = sqrt((x * x + y * y + z * z).toDouble())
        val delta = magnitude - lastAccelMagnitude
        lastAccelMagnitude = magnitude

        // Shake threshold check (delta > 14 m/s^2)
        if (delta > 14) {
            val now = System.currentTimeMillis()
            if (now - lastShakeTime > 1500) {
                lastShakeTime = now
                Log.d(TAG, "Shake gesture detected! Stopping recording.")
                stopScreenRecording()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun vibrateDevice(durationMs: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vibratorManager.defaultVibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    vibrator.vibrate(durationMs)
                }
            }
        } catch (e: Exception) {
            // Ignore vibration errors
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (e: Exception) {
            // Ignore if not registered
        }
        sensorManager?.unregisterListener(this)
        cleanUpResources()
        notificationUpdateJob?.cancel()
    }

    companion object {
        const val TAG = "ScreenRecordService"
        const val CHANNEL_ID = "screen_record_channel"
        const val CHANNEL_FINISHED_ID = "screen_record_finished_channel"
        const val NOTIFICATION_ID = 1001
        const val NOTIFICATION_FINISHED_ID = 1002

        const val ACTION_START = "com.example.action.START"
        const val ACTION_STOP = "com.example.action.STOP"
        const val ACTION_PAUSE = "com.example.action.PAUSE"
        const val ACTION_RESUME = "com.example.action.RESUME"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }
    }
}
