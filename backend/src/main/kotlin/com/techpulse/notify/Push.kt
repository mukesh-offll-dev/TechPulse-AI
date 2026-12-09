package com.techpulse.notify

import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import com.techpulse.db.Db
import com.techpulse.db.DeviceRepo
import com.techpulse.domain.Priority
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import kotlin.math.min

data class PushMessage(
    val notificationId: Long,
    val title: String,
    val body: String,
    val category: String,
    val priority: Priority,
)

sealed interface PushResult {
    data class Success(val messageId: String) : PushResult
    /** The token is no longer valid: remove the device. */
    data class InvalidToken(val code: String) : PushResult
    data class Retryable(val code: String, val message: String?) : PushResult
    data class Fatal(val code: String, val message: String?) : PushResult
}

interface PushSender {
    fun send(token: String, msg: PushMessage): PushResult
}

/**
 * FCM HTTP v1 via the Firebase Admin SDK. Messages are data-only so the app controls channels, grouping and
 * actions. FCM accepting a message does not prove the device displayed it; the app acknowledges receipt.
 */
class FcmPushSender(private val app: FirebaseApp) : PushSender {
    private val messaging = FirebaseMessaging.getInstance(app)

    override fun send(token: String, msg: PushMessage): PushResult {
        val urgent = msg.priority.rank >= Priority.high.rank
        val message = Message.builder()
            .setToken(token)
            .putData("type", "notification")
            .putData("notification_id", msg.notificationId.toString())
            .putData("title", msg.title.take(200))
            .putData("body", msg.body.take(400))
            .putData("category", msg.category)
            .putData("priority", msg.priority.name)
            .setAndroidConfig(
                AndroidConfig.builder()
                    .setPriority(if (urgent) AndroidConfig.Priority.HIGH else AndroidConfig.Priority.NORMAL)
                    .setTtl(Duration.ofDays(if (msg.priority == Priority.critical) 7 else 2).toMillis())
                    .build(),
            )
            .build()
        return try {
            PushResult.Success(messaging.send(message))
        } catch (e: FirebaseMessagingException) {
            val code = e.messagingErrorCode
            when (code) {
                MessagingErrorCode.UNREGISTERED, MessagingErrorCode.SENDER_ID_MISMATCH -> PushResult.InvalidToken(code.name)
                MessagingErrorCode.QUOTA_EXCEEDED, MessagingErrorCode.UNAVAILABLE, MessagingErrorCode.INTERNAL ->
                    PushResult.Retryable(code.name, e.message)
                null -> PushResult.Retryable(e.errorCode?.name ?: "UNKNOWN", e.message)
                else -> PushResult.Fatal(code.name, e.message) // INVALID_ARGUMENT, THIRD_PARTY_AUTH_ERROR
            }
        } catch (e: Exception) {
            PushResult.Retryable("EXCEPTION", e.message)
        }
    }
}

data class DeliveryStats(var sent: Int = 0, var retried: Int = 0, var dead: Int = 0, var invalidTokens: Int = 0, var skipped: Int = 0)

/** Drains the notification outbox (notification_deliveries) with leasing, retries and attempt tracking. */
class DeliveryWorker(
    private val db: Db,
    private val sender: PushSender,
    private val maxAttempts: Int = 8,
    private val baseBackoff: Duration = Duration.ofSeconds(30),
) {
    private val log = LoggerFactory.getLogger(DeliveryWorker::class.java)

    private data class Job(
        val deliveryId: Long, val attempts: Int, val deviceId: Long, val token: String, val deviceInvalid: Boolean,
        val notificationId: Long, val title: String, val body: String, val category: String, val priority: String,
        val alreadyRead: Boolean,
    )

    fun runOnce(batchSize: Int = 100): DeliveryStats {
        val stats = DeliveryStats()
        val jobs = db.tx {
            val ids = list(
                """
                UPDATE notification_deliveries SET lease_until = now() + interval '2 minutes', attempts = attempts + 1, updated_at = now()
                WHERE id IN (
                    SELECT id FROM notification_deliveries
                    WHERE status = 'pending' AND next_attempt_at <= now() AND (lease_until IS NULL OR lease_until < now())
                    ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED
                )
                RETURNING id
                """.trimIndent(),
                batchSize,
            ) { it.long("id") }
            if (ids.isEmpty()) emptyList() else list(
                """
                SELECT d.id, d.attempts, dv.id AS device_id, dv.fcm_token, dv.invalidated_at IS NOT NULL AS device_invalid,
                       n.id AS notification_id, n.title, n.body, n.category, n.priority, n.read_at IS NOT NULL AS already_read
                FROM notification_deliveries d
                JOIN devices dv ON dv.id = d.device_id
                JOIN notifications n ON n.id = d.notification_id
                WHERE d.id = ANY(?)
                """.trimIndent(),
                ids.toTypedArray(),
            ) { r ->
                Job(
                    r.long("id"), r.int("attempts"), r.long("device_id"), r.str("fcm_token"), r.bool("device_invalid"),
                    r.long("notification_id"), r.str("title"), r.str("body"), r.str("category"), r.str("priority"),
                    r.bool("already_read"),
                )
            }
        }

        for (job in jobs) {
            if (job.deviceInvalid || job.alreadyRead) {
                finish(job.deliveryId, "cancelled", if (job.alreadyRead) "already read" else "device invalid")
                stats.skipped++
                continue
            }
            val msg = PushMessage(job.notificationId, job.title, job.body, job.category, Priority.parse(job.priority) ?: Priority.normal)
            val result = try { sender.send(job.token, msg) } catch (e: Exception) { PushResult.Retryable("EXCEPTION", e.message) }
            recordAttempt(job.deliveryId, result)
            when (result) {
                is PushResult.Success -> {
                    db.tx {
                        exec(
                            "UPDATE notification_deliveries SET status = 'sent', sent_at = now(), fcm_message_id = ?, lease_until = NULL, last_error = NULL, updated_at = now() WHERE id = ?",
                            result.messageId, job.deliveryId,
                        )
                    }
                    stats.sent++
                }
                is PushResult.InvalidToken -> {
                    db.tx {
                        exec("UPDATE notification_deliveries SET status = 'dead', last_error = ?, lease_until = NULL, updated_at = now() WHERE id = ?", result.code, job.deliveryId)
                        DeviceRepo.invalidate(this, job.deviceId, result.code)
                    }
                    log.info("invalidated device {} ({})", job.deviceId, result.code)
                    stats.invalidTokens++
                }
                is PushResult.Retryable -> {
                    if (job.attempts >= maxAttempts) {
                        finish(job.deliveryId, "dead", "${result.code}: ${result.message}")
                        stats.dead++
                    } else {
                        val delay = baseBackoff.multipliedBy(1L shl min(job.attempts - 1, 10)).coerceAtMost(Duration.ofHours(6))
                        db.tx {
                            exec(
                                "UPDATE notification_deliveries SET next_attempt_at = ?, lease_until = NULL, last_error = ?, updated_at = now() WHERE id = ?",
                                Instant.now().plus(delay), "${result.code}: ${result.message}".take(500), job.deliveryId,
                            )
                        }
                        stats.retried++
                    }
                }
                is PushResult.Fatal -> {
                    finish(job.deliveryId, "dead", "${result.code}: ${result.message}")
                    stats.dead++
                }
            }
        }
        if (jobs.isNotEmpty()) log.info("delivery batch: {}", stats)
        return stats
    }

    private fun finish(id: Long, status: String, error: String?) = db.tx {
        exec("UPDATE notification_deliveries SET status = ?, last_error = ?, lease_until = NULL, updated_at = now() WHERE id = ?", status, error?.take(500), id)
    }

    private fun recordAttempt(id: Long, r: PushResult) = db.tx {
        val (outcome, code, msg) = when (r) {
            is PushResult.Success -> Triple("success", null, null)
            is PushResult.InvalidToken -> Triple("invalid_token", r.code, null)
            is PushResult.Retryable -> Triple("retryable", r.code, r.message)
            is PushResult.Fatal -> Triple("fatal", r.code, r.message)
        }
        exec("INSERT INTO delivery_attempts (delivery_id, outcome, error_code, error) VALUES (?, ?, ?, ?)", id, outcome, code, msg?.take(500))
    }
}
