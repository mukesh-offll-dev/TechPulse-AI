package com.techpulse.app.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.techpulse.app.data.FirebaseGate
import com.techpulse.app.data.repo.DeviceRepository
import com.techpulse.app.data.repo.NotificationRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Flushes offline read/bookmark changes, pulls new notifications, keeps the FCM token registered and
 * acknowledges pushes. Runs periodically (fallback when pushes are delayed or the app was force-stopped)
 * and on demand (pull-to-refresh, push received, connectivity regained).
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val notifications: NotificationRepository,
    private val devices: DeviceRepository,
    private val firebase: FirebaseGate,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (firebase.auth?.currentUser == null) return Result.success()
        runCatching { devices.registerCurrentToken() }

        val ackId = inputData.getLong(KEY_ACK_ID, -1L)
        if (ackId > 0) devices.currentToken()?.let { notifications.ack(ackId, it) }

        val result = notifications.sync()
        val error = result.exceptionOrNull() ?: return Result.success()
        return when {
            error is IOException -> Result.retry()
            error is HttpException && (error.code() >= 500 || error.code() == 429) -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        const val KEY_ACK_ID = "ack_notification_id"
    }
}

object SyncScheduler {
    private const val PERIODIC = "techpulse-periodic-sync"
    private const val ONE_SHOT = "techpulse-sync-now"

    private val networkConstraint = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(networkConstraint)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** One-off sync (not expedited: that would need a foreground service on API < 31); [ackNotificationId] acknowledges a received push to the backend. */
    fun syncNow(context: Context, ackNotificationId: Long? = null) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(networkConstraint)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_ACK_ID to (ackNotificationId ?: -1L)))
            .build()
        // APPEND_OR_REPLACE keeps acknowledgements from being dropped when several pushes arrive together.
        WorkManager.getInstance(context).enqueueUniqueWork(ONE_SHOT, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        WorkManager.getInstance(context).cancelUniqueWork(ONE_SHOT)
    }
}
