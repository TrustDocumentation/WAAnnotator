package com.waannotator.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.waannotator.WAAApplication
import com.waannotator.data.db.AnnotationDatabase
import com.waannotator.data.repository.AnnotationRepository
import com.waannotator.service.OverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * BootReceiver
 * TRACE: Receives BOOT_COMPLETED → checks if overlay permission is still granted →
 *        starts OverlayService via startForegroundService().
 *        Postcondition: OverlayService runs after device reboot if permission was granted.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED &&
            intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        if (android.provider.Settings.canDrawOverlays(context)) {
            val serviceIntent = Intent(context, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        }
    }
}

/**
 * FollowUpReceiver
 * TRACE: Fired by WorkManager when a follow-up date is due.
 *        Reads the chatId from the intent extras → loads annotation → fires notification.
 *        Updates lastNotifiedDate in DB to prevent duplicate notifications the same day.
 *        Edge cases:
 *          - Annotation deleted before alarm fires → no notification (getByChatId returns null).
 *          - Already notified today → skipped (lastNotifiedDate == todayIso).
 */
class FollowUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val chatId = intent?.getStringExtra("chat_id") ?: return
        val repo = AnnotationRepository(context)

        CoroutineScope(Dispatchers.IO).launch {
            val ann = repo.getByChatId(chatId) ?: return@launch
            if (ann.archived) return@launch

            val todayIso = com.waannotator.util.DateUtil.todayIso()
            if (ann.lastNotifiedDate == todayIso) return@launch
            if (!ann.isOverdue()) return@launch

            // Fire notification
            val nm = NotificationManagerCompat.from(context)
            val notif = NotificationCompat.Builder(context, WAAApplication.CHANNEL_FOLLOWUP)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle("WA Annotator — Follow-up due")
                .setContentText(
                    if (ann.title.isNotEmpty())
                        "\"${ann.title}\" (${ann.chatName}): ${ann.notes.take(80)}"
                    else
                        "Follow-up due for ${ann.chatName}"
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setVibrate(longArrayOf(0, 250, 100, 250))
                .build()

            try {
                nm.notify(chatId.hashCode(), notif)
            } catch (_: SecurityException) {} // POST_NOTIFICATIONS not granted

            repo.updateLastNotified(chatId)
        }
    }
}
