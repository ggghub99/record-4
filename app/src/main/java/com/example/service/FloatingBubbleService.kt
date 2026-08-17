package com.example.service

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.MainActivity
import com.example.data.model.RecordingStatus
import com.example.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

class FloatingBubbleService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private var stateCollectJob: Job? = null

    private var windowManager: WindowManager? = null
    private var overlayContainer: FrameLayout? = null
    private var bubbleCard: LinearLayout? = null
    private var expandedMenu: LinearLayout? = null
    private var stopBtn: ImageView? = null
    private var pauseResumeBtn: ImageView? = null
    private var appBtn: ImageView? = null
    private var closeBtn: ImageView? = null
    private var timerText: TextView? = null
    private var bubbleIcon: ImageView? = null

    private lateinit var layoutParams: WindowManager.LayoutParams
    private var isExpanded = true
    private var isHiddenForRecording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        initOverlayView()
        observeRecordingState()
    }

    private fun initOverlayView() {
        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 240
        }

        val context = this
        overlayContainer = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Main Horizontal Pill/Card Container
        bubbleCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))

            val shape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(0xF0121624.toInt()) // High contrast deep dark glass
                setStroke(dp(2f), 0xFFE53935.toInt()) // Vibrant red outline
            }
            background = shape
            elevation = dp(12).toFloat()
        }

        // Primary Bubble Icon (Red Record Target)
        bubbleIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setImageResource(android.R.drawable.presence_video_online)
            setColorFilter(Color.parseColor("#FF1744"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setOnClickListener {
                toggleExpandedMenu()
            }
        }

        // Elapsed Timer Text
        timerText = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            text = "REC"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.MONOSPACE
            setOnClickListener {
                toggleExpandedMenu()
            }
        }

        // Expandable Quick Action Bar
        expandedMenu = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.VISIBLE

            // Stop Button (Red)
            stopBtn = createActionButton(
                android.R.drawable.ic_notification_clear_all,
                "#FF1744",
                "Stop Recording"
            ) {
                handleStopClick()
            }

            // Pause / Resume Button (Amber)
            pauseResumeBtn = createActionButton(
                android.R.drawable.ic_media_pause,
                "#FFD600",
                "Pause / Resume"
            ) {
                handlePauseResumeClick()
            }

            // Open Full App Button (Blue)
            appBtn = createActionButton(
                android.R.drawable.ic_menu_slideshow,
                "#2979FF",
                "Open App"
            ) {
                openMainActivity()
            }

            // Close Overlay Button
            closeBtn = createActionButton(
                android.R.drawable.ic_menu_close_clear_cancel,
                "#B0BEC5",
                "Close Overlay"
            ) {
                stopSelf()
            }

            addView(stopBtn)
            addView(pauseResumeBtn)
            addView(appBtn)
            addView(closeBtn)
        }

        bubbleCard?.addView(bubbleIcon)
        bubbleCard?.addView(timerText)
        bubbleCard?.addView(expandedMenu)

        overlayContainer?.addView(bubbleCard)

        setupDragAndTouchGestures()

        try {
            windowManager?.addView(overlayContainer, layoutParams)
        } catch (e: Exception) {
            e.printStackTrace()
            stopSelf()
        }
    }

    private fun createActionButton(
        iconRes: Int,
        tintColorHex: String,
        description: String,
        onClick: () -> Unit
    ): ImageView {
        val button = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            setImageResource(iconRes)
            setColorFilter(Color.parseColor(tintColorHex))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = description

            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x33FFFFFF)
            }
            background = bg

            setOnClickListener {
                onClick()
            }
        }
        return button
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTouchGestures() {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isMoving = false

        bubbleCard?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isMoving = false
                    false // allow child click listeners to receive events if no move
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - initialTouchX).toInt()
                    val deltaY = (event.rawY - initialTouchY).toInt()

                    if (abs(deltaX) > 12 || abs(deltaY) > 12) {
                        isMoving = true
                        layoutParams.x = initialX + deltaX
                        layoutParams.y = initialY + deltaY
                        try {
                            windowManager?.updateViewLayout(overlayContainer, layoutParams)
                        } catch (e: Exception) {
                            // Ignored
                        }
                    }
                    isMoving
                }
                MotionEvent.ACTION_UP -> {
                    if (isMoving) {
                        snapToNearestScreenEdge()
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun toggleExpandedMenu() {
        isExpanded = !isExpanded
        expandedMenu?.visibility = if (isExpanded) View.VISIBLE else View.GONE
    }

    private fun snapToNearestScreenEdge() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getMetrics(metrics)
        val screenWidth = metrics.widthPixels

        val middle = screenWidth / 2
        val targetX = if (layoutParams.x < middle) dp(12) else screenWidth - (overlayContainer?.width ?: dp(60)) - dp(12)

        layoutParams.x = targetX
        try {
            windowManager?.updateViewLayout(overlayContainer, layoutParams)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun handleStopClick() {
        val state = RecordingStateManager.state.value
        if (state.isRecordingOrPaused) {
            ScreenRecordService.stop(this)
        } else {
            // Start recording
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_REQUEST_RECORD_PROJECTION, true)
            }
            startActivity(intent)
        }
    }

    private fun handlePauseResumeClick() {
        val state = RecordingStateManager.state.value
        if (state.status == RecordingStatus.RECORDING) {
            ScreenRecordService.pause(this)
        } else if (state.status == RecordingStatus.PAUSED) {
            ScreenRecordService.resume(this)
        } else {
            // Not recording, trigger start
            handleStopClick()
        }
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun observeRecordingState() {
        stateCollectJob?.cancel()
        stateCollectJob = serviceScope.launch {
            RecordingStateManager.state.collectLatest { state ->
                updateUiForRecordingState(state.status, state.formattedTimer)
            }
        }
    }

    private fun updateUiForRecordingState(status: RecordingStatus, formattedTime: String) {
        val settings = SettingsRepository.getInstance(this).settingsFlow.value

        when (status) {
            RecordingStatus.RECORDING -> {
                pauseResumeBtn?.setImageResource(android.R.drawable.ic_media_pause)
                pauseResumeBtn?.setColorFilter(Color.parseColor("#FFD600"))
                stopBtn?.setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                stopBtn?.setColorFilter(Color.parseColor("#FF1744"))
                timerText?.text = formattedTime
                timerText?.visibility = View.VISIBLE

                if (settings.autoHideFloatingBubble && !isHiddenForRecording) {
                    isHiddenForRecording = true
                    overlayContainer?.visibility = View.GONE
                } else if (!settings.autoHideFloatingBubble && isHiddenForRecording) {
                    isHiddenForRecording = false
                    overlayContainer?.visibility = View.VISIBLE
                }
            }
            RecordingStatus.PAUSED -> {
                pauseResumeBtn?.setImageResource(android.R.drawable.ic_media_play)
                pauseResumeBtn?.setColorFilter(Color.parseColor("#00E676"))
                stopBtn?.setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                stopBtn?.setColorFilter(Color.parseColor("#FF1744"))
                timerText?.text = "|| $formattedTime"
                timerText?.visibility = View.VISIBLE
            }
            RecordingStatus.IDLE, RecordingStatus.STOPPED, RecordingStatus.ERROR -> {
                pauseResumeBtn?.setImageResource(android.R.drawable.ic_media_play)
                pauseResumeBtn?.setColorFilter(Color.parseColor("#FF1744"))
                stopBtn?.setImageResource(android.R.drawable.ic_media_play)
                stopBtn?.setColorFilter(Color.parseColor("#FF1744"))
                timerText?.text = "REC"
                timerText?.visibility = if (isExpanded) View.VISIBLE else View.GONE

                if (isHiddenForRecording) {
                    isHiddenForRecording = false
                    overlayContainer?.visibility = View.VISIBLE
                }
            }
            RecordingStatus.COUNTDOWN -> {
                timerText?.text = "STARTING"
                timerText?.visibility = View.VISIBLE
            }
        }
    }

    private fun dp(dp: Number): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        stateCollectJob?.cancel()
        if (overlayContainer != null && windowManager != null) {
            try {
                if (overlayContainer?.isAttachedToWindow == true) {
                    windowManager?.removeView(overlayContainer)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    companion object {
        const val EXTRA_REQUEST_RECORD_PROJECTION = "extra_request_record_projection"

        fun start(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            context.stopService(intent)
        }
    }
}

