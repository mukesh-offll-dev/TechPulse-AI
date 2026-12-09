package com.techpulse.db

import com.techpulse.api.JobDto
import com.techpulse.api.NotificationDto
import java.time.Instant

object NotificationRepo {
    private const val SELECT = """
        SELECT n.*, i.kind, i.company, i.summary, i.highlights, i.why_it_matters, i.skills, i.recommended_action,
               i.source_url, i.published_at, i.ai_generated, s.name AS source_name,
               j.official_job_id, j.company AS job_company, j.title AS job_title, j.location, j.work_mode,
               j.employment_type, j.experience, j.level, j.eligibility, j.required_skills, j.deadline, j.apply_url,
               j.status AS job_status
        FROM notifications n
        JOIN items i ON i.id = n.item_id
        JOIN sources s ON s.id = i.source_id
        LEFT JOIN jobs j ON j.item_id = i.id
    """

    fun map(r: Row) = NotificationDto(
        id = r.long("id"),
        itemId = r.long("item_id"),
        kind = r.str("kind"),
        title = r.str("title"),
        body = r.str("body"),
        category = r.str("category"),
        company = r.strN("company"),
        priority = r.str("priority"),
        relevance = r.int("relevance"),
        summary = r.str("summary"),
        highlights = r.stringList("highlights"),
        whyItMatters = r.strN("why_it_matters"),
        skills = r.stringList("skills"),
        recommendedAction = r.strN("recommended_action"),
        sourceUrl = r.str("source_url"),
        sourceName = r.str("source_name"),
        publishedAt = r.instantN("published_at")?.toString(),
        createdAt = r.instant("created_at").toString(),
        readAt = r.instantN("read_at")?.toString(),
        bookmarkedAt = r.instantN("bookmarked_at")?.toString(),
        aiGenerated = r.bool("ai_generated"),
        job = r.strN("official_job_id")?.let { jobId ->
            JobDto(
                officialJobId = jobId,
                company = r.strN("job_company"),
                title = r.str("job_title"),
                location = r.strN("location"),
                workMode = r.strN("work_mode"),
                employmentType = r.strN("employment_type"),
                experience = r.strN("experience"),
                level = r.strN("level"),
                eligibility = r.strN("eligibility"),
                requiredSkills = r.stringList("required_skills"),
                deadline = r.dateN("deadline")?.toString(),
                applyUrl = r.strN("apply_url"),
                status = r.str("job_status"),
            )
        },
        changeSeq = r.long("change_seq"),
    )

    data class Filter(
        val category: String? = null,
        val unreadOnly: Boolean = false,
        val bookmarkedOnly: Boolean = false,
        val query: String? = null,
    )

    /** Keyset pagination, newest first. [beforeId] is the cursor (exclusive). */
    fun page(tx: Tx, userId: Long, beforeId: Long?, limit: Int, f: Filter): List<NotificationDto> {
        val where = StringBuilder("WHERE n.user_id = ?")
        val params = mutableListOf<Any?>(userId)
        beforeId?.let { where.append(" AND n.id < ?"); params += it }
        f.category?.let { where.append(" AND n.category = ?"); params += it }
        if (f.unreadOnly) where.append(" AND n.read_at IS NULL")
        if (f.bookmarkedOnly) where.append(" AND n.bookmarked_at IS NOT NULL")
        f.query?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
            where.append(" AND (n.title ILIKE ? OR i.summary ILIKE ? OR i.company ILIKE ?)")
            val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            params += like; params += like; params += like
        }
        params += limit
        return tx.list("$SELECT $where ORDER BY n.id DESC LIMIT ?", *params.toTypedArray(), map = ::map)
    }

    fun get(tx: Tx, userId: Long, id: Long): NotificationDto? =
        tx.one("$SELECT WHERE n.user_id = ? AND n.id = ?", userId, id, map = ::map)

    /** Incremental sync: everything whose change_seq is greater than the client's cursor. */
    fun changesSince(tx: Tx, userId: Long, cursor: Long, limit: Int): List<NotificationDto> =
        tx.list("$SELECT WHERE n.user_id = ? AND n.change_seq > ? ORDER BY n.change_seq ASC LIMIT ?", userId, cursor, limit, map = ::map)

    /**
     * Applies a read/bookmark change with last-writer-wins on the client timestamp, so offline actions
     * replayed late never overwrite a newer change made on another device.
     */
    fun applyState(tx: Tx, userId: Long, id: Long, read: Boolean?, bookmarked: Boolean?, at: Instant): Boolean {
        data class Cur(val readStateAt: Instant?, val bookmarkStateAt: Instant?)
        val cur = tx.one(
            "SELECT read_state_at, bookmark_state_at FROM notifications WHERE user_id = ? AND id = ? FOR UPDATE", userId, id,
        ) { Cur(it.instantN("read_state_at"), it.instantN("bookmark_state_at")) } ?: return false

        val applyRead = read != null && (cur.readStateAt == null || cur.readStateAt < at)
        val applyBookmark = bookmarked != null && (cur.bookmarkStateAt == null || cur.bookmarkStateAt < at)
        if (!applyRead && !applyBookmark) return true

        tx.exec(
            """
            UPDATE notifications SET
                read_at = CASE WHEN ? THEN (CASE WHEN ? THEN COALESCE(read_at, ?) ELSE NULL END) ELSE read_at END,
                read_state_at = CASE WHEN ? THEN ? ELSE read_state_at END,
                bookmarked_at = CASE WHEN ? THEN (CASE WHEN ? THEN COALESCE(bookmarked_at, ?) ELSE NULL END) ELSE bookmarked_at END,
                bookmark_state_at = CASE WHEN ? THEN ? ELSE bookmark_state_at END,
                change_seq = nextval('notification_change_seq')
            WHERE id = ?
            """.trimIndent(),
            applyRead, read == true, at, applyRead, at,
            applyBookmark, bookmarked == true, at, applyBookmark, at,
            id,
        )
        return true
    }

    fun markAllRead(tx: Tx, userId: Long, at: Instant, category: String?): Int {
        val categoryClause = if (category != null) " AND category = ?" else ""
        val params = mutableListOf<Any?>(at, at, userId, at)
        category?.let { params += it }
        return tx.exec(
            """
            UPDATE notifications SET read_at = ?, read_state_at = ?, change_seq = nextval('notification_change_seq')
            WHERE user_id = ? AND read_at IS NULL AND (read_state_at IS NULL OR read_state_at < ?)$categoryClause
            """.trimIndent(),
            *params.toTypedArray(),
        )
    }

    fun unreadCounts(tx: Tx, userId: Long): Map<String, Int> = tx.list(
        "SELECT category, COUNT(*) AS c FROM notifications WHERE user_id = ? AND read_at IS NULL GROUP BY category", userId,
    ) { it.str("category") to it.int("c") }.toMap()

    /** Device acknowledged receipt of a push (FCM acceptance alone does not prove delivery). */
    fun ackDelivery(tx: Tx, userId: Long, notificationId: Long, token: String): Boolean = tx.exec(
        """
        UPDATE notification_deliveries d SET status = 'delivered', delivered_at = now(), updated_at = now()
        FROM devices dv, notifications n
        WHERE d.device_id = dv.id AND d.notification_id = n.id AND n.id = ? AND n.user_id = ? AND dv.fcm_token = ?
          AND d.status IN ('pending', 'sent')
        """.trimIndent(),
        notificationId, userId, token,
    ) > 0
}
