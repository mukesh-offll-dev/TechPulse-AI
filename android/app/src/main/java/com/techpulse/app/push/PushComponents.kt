package com.techpulse.app.push

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.techpulse.app.data.repo.DeviceRepository
import com.techpulse.app.data.repo.NotificationRepository
import com.techpulse.app.sync.SyncScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives data-only FCM messages. The notification is shown immediately from the payload; full content is
 * pulled by a sync job, which also acknowledges receipt so the backend can track real delivery.
 */
@AndroidEntryPoint
class TechPulseMessagingService : FirebaseMessagingService() {
    @Inject lateinit var devices: DeviceRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushPayload.from(message.data) ?: return
        if (payload.notificationId > 0) {
            NotificationHelper.show(this, payload)
            SyncScheduler.syncNow(this, ackNotificationId = payload.notificationId)
        } else {
            // Diagnostic test push from the admin endpoint: display only.
            NotificationHelper.show(this, payload.copy(notificationId = System.currentTimeMillis() % 100_000))
        }
    }

    override fun onNewToken(token: String) {
        scope.launch {
            devices.onNewToken(token)
            SyncScheduler.syncNow(this@TechPulseMessagingService) // registers the new token
        }
    }
}

/** Handles "Mark read" / "Bookmark" notification actions offline-first. */
@AndroidEntryPoint
class NotificationActionReceiver : BroadcastReceiver() {
    @Inject lateinit var repo: NotificationRepository

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L).takeIf { it > 0 } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_READ -> repo.setRead(id, true)
                    ACTION_BOOKMARK -> { repo.setBookmarked(id, true); repo.setRead(id, true) }
                }
                NotificationHelper.cancel(context, id)
                SyncScheduler.syncNow(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_READ = "com.techpulse.app.action.MARK_READ"
        const val ACTION_BOOKMARK = "com.techpulse.app.action.BOOKMARK"
        private const val EXTRA_ID = "notification_id"

        fun intent(context: Context, action: String, id: Long): PendingIntent = PendingIntent.getBroadcast(
            context,
            (action.hashCode() * 31 + id).toInt(),
            Intent(context, NotificationActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
