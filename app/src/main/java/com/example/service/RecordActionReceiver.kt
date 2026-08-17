package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class RecordActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val serviceIntent = Intent(context, ScreenRecordService::class.java).apply {
            this.action = action
        }
        context.startService(serviceIntent)
    }

    companion object {
        const val ACTION_STOP = ScreenRecordService.ACTION_STOP
        const val ACTION_PAUSE = ScreenRecordService.ACTION_PAUSE
        const val ACTION_RESUME = ScreenRecordService.ACTION_RESUME
    }
}

