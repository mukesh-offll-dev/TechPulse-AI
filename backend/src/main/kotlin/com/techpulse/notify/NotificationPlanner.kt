package com.techpulse.notify

import com.techpulse.db.DeviceRepo
import com.techpulse.db.Tx
import com.techpulse.domain.Categories
import com.techpulse.domain.ItemRecord
import com.techpulse.domain.Preferences
import com.techpulse.domain.Priority
import com.techpulse.domain.User
import com.techpulse.pipeline.Text
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class PlanContext(
    val item: ItemRecord,
    val companySlug: String?,
    val trustLevel: Int,
    val substantive: Boolean,
    /** For jobs: per-user match score, null when the job does not match that user. */
    val jobMatchScore: ((User, Preferences) -> Int?)? = null,
)

data class PlannedNotification(val userId: Long, val notificationId: Long, val priority: Priority, val pushStatus: String)

/**
 * Decides, per user, whether an item becomes a notification, with which relevance and priority, and whether
 * (and when) it is pushed. Everything is written to PostgreSQL first — the deliveries table is the outbox the
 * delivery worker drains.
 */
class NotificationPlanner(
    private val notifyMaxAge: Duration,
    private val jobNotifyMaxAge: Duration = Duration.ofDays(14),
    private val clock: () -> Instant = Instant::now,
) {

    fun plan(tx: Tx, ctx: PlanContext, users: List<Pair<User, Preferences>>): List<PlannedNotification> {
        val now = clock()
        val item = ctx.item
        val maxAge = if (item.kind == "job") jobNotifyMaxAge else notifyMaxAge
        val fresh = item.publishedAt == null || Duration.between(item.publishedAt, now) <= maxAge
        if (!fresh) return emptyList()

        return users.mapNotNull { (user, prefs) ->
            val score = relevance(ctx, user, prefs) ?: return@mapNotNull null
            if (item.kind != "job" && score < prefs.minRelevance) return@mapNotNull null
            if (item.clusterId != null && alreadyNotifiedCluster(tx, user.id, item.clusterId)) return@mapNotNull null
            val priority = priorityFor(item, score)
            insert(tx, user, prefs, item, score, priority, now)
        }
    }

    /** null = not relevant to this user at all. */
    internal fun relevance(ctx: PlanContext, user: User, prefs: Preferences): Int? {
        val item = ctx.item
        if (item.category !in prefs.categories) return null
        if (ctx.companySlug != null && ctx.companySlug in prefs.mutedCompanies) return null

        if (item.kind == "job") {
            val match = ctx.jobMatchScore?.invoke(user, prefs) ?: return null
            return ((match * 2 + item.importance) / 3).coerceIn(0, 100)
        }

        var score = item.importance
        if (ctx.companySlug != null && ctx.companySlug in prefs.followedCompanies) score += 12
        val text = item.title + "\n" + item.summary + "\n" + item.skills.joinToString(" ")
        val interestHits = prefs.interests.count { Text.containsWord(text, it) }
        score += minOf(15, interestHits * 5)
        score += (ctx.trustLevel - 2) * 3
        if (!ctx.substantive) score -= 30
        return score.coerceIn(0, 100)
    }

    internal fun priorityFor(item: ItemRecord, score: Int): Priority = when {
        item.category == Categories.SECURITY && item.importance >= 90 -> Priority.critical
        score >= 92 -> Priority.critical
        score >= 80 -> Priority.high
        item.kind == "job" -> Priority.normal
        score >= 60 -> Priority.normal
        else -> Priority.low
    }

    private fun alreadyNotifiedCluster(tx: Tx, userId: Long, clusterId: Long): Boolean = tx.long(
        """
        SELECT 1 FROM notifications n JOIN items i ON i.id = n.item_id
        WHERE n.user_id = ? AND (i.cluster_id = ? OR i.id = ?) LIMIT 1
        """.trimIndent(),
        userId, clusterId, clusterId,
    ) != null

    /**
     * Fills a user's inbox with recent relevant updates that were processed before the user existed or
     * enabled those categories. Inbox only (never pushed); idempotent thanks to the (user, item) unique key.
     */
    fun backfill(tx: Tx, user: User, prefs: Preferences, limit: Int = 20): Int {
        val now = clock()
        val since = now.minus(notifyMaxAge)
        val candidates = tx.list(
            """
            SELECT i.*, s.trust_level, c.slug AS company_slug
            FROM items i JOIN sources s ON s.id = i.source_id LEFT JOIN companies c ON c.id = s.company_id
            WHERE i.kind = 'update' AND COALESCE(i.published_at, i.created_at) >= ?
              AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.user_id = ? AND n.item_id = i.id)
            ORDER BY COALESCE(i.published_at, i.created_at) DESC
            LIMIT 400
            """.trimIndent(),
            since, user.id,
        ) { r ->
            PlanContext(
                item = ItemRecord(
                    r.long("id"), r.long("source_id"), r.str("kind"), r.str("title"), r.strN("company"), r.str("category"),
                    r.str("summary"), r.stringList("highlights"), r.strN("why_it_matters"), r.stringList("skills"),
                    r.strN("recommended_action"), r.str("source_url"), r.instantN("published_at"), r.int("importance"),
                    r.bool("ai_generated"), r.longN("cluster_id"), r.instant("created_at"),
                ),
                companySlug = r.strN("company_slug"), trustLevel = r.int("trust_level"), substantive = true,
            )
        }
        val seenClusters = HashSet<Long>()
        return candidates
            .mapNotNull { ctx -> relevance(ctx, user, prefs)?.takeIf { it >= prefs.minRelevance }?.let { ctx to it } }
            .sortedByDescending { it.second }
            .filter { (ctx, _) -> ctx.item.clusterId == null || (seenClusters.add(ctx.item.clusterId) && !alreadyNotifiedCluster(tx, user.id, ctx.item.clusterId)) }
            .take(limit)
            .count { (ctx, score) -> insert(tx, user, prefs, ctx.item, score, priorityFor(ctx.item, score), now, inboxOnly = true) != null }
    }

    private fun insert(
        tx: Tx, user: User, prefs: Preferences, item: ItemRecord, score: Int, priority: Priority, now: Instant,
        inboxOnly: Boolean = false,
    ): PlannedNotification? {
        val zone = runCatching { ZoneId.of(prefs.timezone) }.getOrDefault(ZoneId.of("UTC"))
        val devices = DeviceRepo.active(tx, user.id)
        val (pushStatus, reason) = when {
            inboxOnly -> "none" to "backfill"
            devices.isEmpty() -> "none" to "no registered devices"
            priority.rank < (Priority.parse(prefs.pushMinPriority) ?: Priority.normal).rank -> "suppressed" to "below push threshold"
            priority != Priority.critical && pushesToday(tx, user.id, now, zone) >= prefs.dailyPushLimit -> "suppressed" to "daily limit reached"
            else -> "queued" to null
        }

        val body = Text.leadSentences(item.summary, 180)
        // ON CONFLICT DO NOTHING makes planning idempotent: re-processing never duplicates notifications.
        val id = tx.insertId(
            """
            INSERT INTO notifications (user_id, item_id, title, body, category, priority, relevance, push_status, push_reason, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (user_id, item_id) DO NOTHING
            RETURNING id
            """.trimIndent(),
            user.id, item.id, item.title, body, item.category, priority.name, score, pushStatus, reason, now,
        ) ?: return null

        if (pushStatus == "queued") {
            val sendAt = if (priority == Priority.critical) now else quietHoursEnd(prefs, now, zone) ?: now
            tx.batch(
                """
                INSERT INTO notification_deliveries (notification_id, device_id, next_attempt_at)
                VALUES (?, ?, ?) ON CONFLICT (notification_id, device_id) DO NOTHING
                """.trimIndent(),
                devices.map { listOf(id, it.id, sendAt) },
            )
        }
        return PlannedNotification(user.id, id, priority, pushStatus)
    }

    private fun pushesToday(tx: Tx, userId: Long, now: Instant, zone: ZoneId): Int {
        val startOfDay = ZonedDateTime.ofInstant(now, zone).toLocalDate().atStartOfDay(zone).toInstant()
        return tx.long(
            "SELECT COUNT(*) FROM notifications WHERE user_id = ? AND push_status = 'queued' AND created_at >= ?",
            userId, startOfDay,
        )?.toInt() ?: 0
    }

    companion object {
        /** If [now] falls inside quiet hours, the instant they end; otherwise null. */
        fun quietHoursEnd(prefs: Preferences, now: Instant, zone: ZoneId): Instant? {
            val q = prefs.quietHours
            if (!q.enabled) return null
            val start = LocalTime.parse(q.start)
            val end = LocalTime.parse(q.end)
            if (start == end) return null
            val local = ZonedDateTime.ofInstant(now, zone)
            val t = local.toLocalTime()
            val inQuiet = if (start < end) t >= start && t < end else t >= start || t < end
            if (!inQuiet) return null
            var endAt = local.with(end).withSecond(0).withNano(0)
            if (!endAt.isAfter(local)) endAt = endAt.plusDays(1)
            return endAt.toInstant()
        }
    }
}
