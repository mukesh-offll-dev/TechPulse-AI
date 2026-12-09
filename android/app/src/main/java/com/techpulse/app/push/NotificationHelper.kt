package com.techpulse.app.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.techpulse.app.MainActivity
import com.techpulse.app.R

/** Incoming push payload (data-only FCM message built by the backend). */
data class PushPayload(
    val notificationId: Long,
    val title: String,
    val body: String,
    val category: String,
    val priority: String,
) {
    companion object {
        fun from(data: Map<String, String>): PushPayload? {
            if (data["type"] != "notification") return null
            return PushPayload(
                notificationId = data["notification_id"]?.toLongOrNull() ?: return null,
                title = data["title"].orEmpty().ifBlank { "TechPulse" },
                body = data["body"].orEmpty(),
                category = data["category"].orEmpty().ifBlank { "general" },
                priority = data["priority"].orEmpty().ifBlank { "normal" },
            )
        }
    }
}

object NotificationHelper {
    const val CH_CRITICAL = "techpulse_critical"
    const val CH_HIGH = "techpulse_high"
    const val CH_NORMAL = "techpulse_normal"
    const val CH_LOW = "techpulse_low"
    private const val GROUP_PREFIX = "techpulse_group_"

    fun channelFor(priority: String): String = when (priority) {
        "critical" -> CH_CRITICAL
        "high" -> CH_HIGH
        "low" -> CH_LOW
        else -> CH_NORMAL
    }

    fun deepLink(id: Long): Uri = Uri.parse("techpulse://notification/$id")

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_CRITICAL, context.getString(R.string.channel_critical), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_critical_desc); enableVibration(true) },
                NotificationChannel(CH_HIGH, context.getString(R.string.channel_high), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = context.getString(R.string.channel_high_desc) },
                NotificationChannel(CH_NORMAL, context.getString(R.string.channel_normal), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.channel_normal_desc) },
                NotificationChannel(CH_LOW, context.getString(R.string.channel_low), NotificationManager.IMPORTANCE_LOW)
                    .apply { description = context.getString(R.string.channel_low_desc) },
            ),
        )
    }

    fun canPost(context: Context): Boolean =
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Shows a notification grouped by category, with deep link and mark-read / bookmark actions. */
    fun show(context: Context, p: PushPayload) {
        if (!canPost(context)) return
        val notifId = p.notificationId.toInt()
        val open = PendingIntent.getActivity(
            context, notifId,
            Intent(Intent.ACTION_VIEW, deepLink(p.notificationId), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val group = GROUP_PREFIX + p.category
        val builder = NotificationCompat.Builder(context, channelFor(p.priority))
            .setSmallIcon(R.drawable.ic_stat_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand))
            .setContentTitle(p.title)
            .setContentText(p.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(p.body))
            .setSubText(categoryLabel(p.category))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setGroup(group)
            .setCategory(if (p.priority == "critical") NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(
                when (p.priority) {
                    "critical", "high" -> NotificationCompat.PRIORITY_HIGH
                    "low" -> NotificationCompat.PRIORITY_LOW
                    else -> NotificationCompat.PRIORITY_DEFAULT
                },
            )
            .addAction(0, context.getString(R.string.action_mark_read), NotificationActionReceiver.intent(context, NotificationActionReceiver.ACTION_READ, p.notificationId))
            .addAction(0, context.getString(R.string.action_bookmark), NotificationActionReceiver.intent(context, NotificationActionReceiver.ACTION_BOOKMARK, p.notificationId))

        val nm = NotificationManagerCompat.from(context)
        try {
            nm.notify(notifId, builder.build())
            // Group summary so several updates of one category collapse together.
            val summary = NotificationCompat.Builder(context, channelFor(p.priority))
                .setSmallIcon(R.drawable.ic_stat_notification)
                .setColor(ContextCompat.getColor(context, R.color.brand))
                .setContentTitle(categoryLabel(p.category))
                .setStyle(NotificationCompat.InboxStyle().setSummaryText(categoryLabel(p.category)))
                .setGroup(group)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .build()
            nm.notify(group.hashCode(), summary)
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }

    fun cancel(context: Context, notificationId: Long) = NotificationManagerCompat.from(context).cancel(notificationId.toInt())

    fun categoryLabel(slug: String): String = when (slug) {
        "ai" -> "AI"
        "tech_companies" -> "Tech companies"
        "software_dev" -> "Software development"
        "cloud" -> "Cloud"
        "security" -> "Security"
        "open_source" -> "Open source"
        "jobs" -> "Jobs"
        "internships" -> "Internships"
        "research" -> "Research"
        "certifications" -> "Certifications"
        "hackathons" -> "Hackathons"
        "skills" -> "Skills"
        else -> slug.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}
