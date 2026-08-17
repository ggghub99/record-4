package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.service.ScreenRecordService

class ScreenRecorderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            val channelRecording = NotificationChannel(
                ScreenRecordService.CHANNEL_ID,
                "Screen Recording Status & Controls",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows live recording time and notification controls"
                setShowBadge(false)
            }

            val channelFinished = NotificationChannel(
                ScreenRecordService.CHANNEL_FINISHED_ID,
                "Finished Recordings",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a video has been saved to your gallery"
            }

            nm?.createNotificationChannel(channelRecording)
            nm?.createNotificationChannel(channelFinished)
        }
    }
}
