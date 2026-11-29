package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.example.logging.CrashLogger

class HzPulseApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        createMonitorNotificationChannel()
    }

    private fun createMonitorNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                MONITOR_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val MONITOR_CHANNEL_ID = "display_monitor_channel"
    }
}
