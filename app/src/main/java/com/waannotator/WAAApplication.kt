package com.waannotator

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.waannotator.data.db.AnnotationDatabase
import com.waannotator.data.repository.AnnotationRepository

class WAAApplication : Application() {

    val database by lazy { AnnotationDatabase.getInstance(this) }
    val repository by lazy { AnnotationRepository(this) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    // TRACE: createNotificationChannels() → registers two channels:
    //        1. CHANNEL_FOLLOWUP — follow-up reminders (high importance, vibrate)
    //        2. CHANNEL_SERVICE  — foreground service persistent notification (low importance)
    //        Postcondition: both channels exist in NotificationManager.
    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)

            // Follow-up reminder channel
            val followUp = NotificationChannel(
                CHANNEL_FOLLOWUP,
                "Follow-up Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when a WhatsApp chat follow-up date is due"
                enableVibration(true)
                enableLights(true)
            }

            // Foreground service channel (silent)
            val service = NotificationChannel(
                CHANNEL_SERVICE,
                "Overlay Service",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Required to keep the WA Annotator overlay running"
                setShowBadge(false)
            }

            nm.createNotificationChannel(followUp)
            nm.createNotificationChannel(service)
        }
    }

    companion object {
        const val CHANNEL_FOLLOWUP = "waa_followup"
        const val CHANNEL_SERVICE  = "waa_service"
        const val NOTIF_ID_SERVICE = 1001
        const val ACTION_CHAT_CHANGED = "com.waannotator.CHAT_CHANGED"
        const val EXTRA_CHAT_NAME = "chat_name"
    }
}
