package com.techpulse.app.data.repo

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.techpulse.app.data.local.AppDatabase
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.local.PendingActionEntity
import com.techpulse.app.data.local.SettingsStore
import com.techpulse.app.data.remote.JobDto
import com.techpulse.app.data.remote.NotificationDto
import com.techpulse.app.data.remote.StateChange
import com.techpulse.app.data.remote.StateChangeBatch
import com.techpulse.app.data.remote.TechPulseApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class InboxFilter(
    val category: String? = null,
    val unreadOnly: Boolean = false,
    val bookmarkedOnly: Boolean = false,
    val query: String? = null,
)

internal val AppJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

fun NotificationDto.toEntity(): NotificationEntity = NotificationEntity(
    id = id, itemId = itemId, kind = kind, title = title, body = body, category = category, company = company,
    priority = priority, relevance = relevance, summary = summary, highlights = highlights, whyItMatters = whyItMatters,
    skills = skills, recommendedAction = recommendedAction, sourceUrl = sourceUrl, sourceName = sourceName,
    publishedAt = publishedAt?.let(::epochMillis), createdAt = epochMillis(createdAt) ?: 0L,
    readAt = readAt?.let(::epochMillis), bookmarkedAt = bookmarkedAt?.let(::epochMillis), aiGenerated = aiGenerated,
    jobJson = job?.let { AppJson.encodeToString(it) }, changeSeq = changeSeq,
)

fun NotificationEntity.job(): JobDto? = jobJson?.let { runCatching { AppJson.decodeFromString<JobDto>(it) }.getOrNull() }

private fun epochMillis(iso: String): Long? = runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()

/**
 * Reconciliation rule for incoming server rows: if the user changed read/bookmark state locally and that
 * change has not been acknowledged yet, the local state wins until the outbox is flushed (the server then
 * applies last-writer-wins on the original timestamps).
 */
object Reconciler {
    fun merge(remote: NotificationEntity, local: NotificationEntity?, hasPendingLocalChange: Boolean): NotificationEntity =
        if (hasPendingLocalChange && local != null) remote.copy(readAt = local.readAt, bookmarkedAt = local.bookmarkedAt) else remote
}

@Singleton
class NotificationRepository @Inject constructor(
    private val db: AppDatabase,
    private val api: TechPulseApi,
    private val settings: SettingsStore,
) {
    private val dao = db.notifications()
    private val pending = db.pendingActions()
    private val syncLock = Mutex()

    fun pager(filter: InboxFilter): Flow<PagingData<NotificationEntity>> =
        Pager(PagingConfig(pageSize = 30, prefetchDistance = 10, enablePlaceholders = false)) {
            dao.paging(filter.category, filter.unreadOnly, filter.bookmarkedOnly, filter.query?.trim()?.takeIf { it.isNotEmpty() })
        }.flow

    fun observe(id: Long): Flow<NotificationEntity?> = dao.observe(id)
    val unreadCount: Flow<Int> = dao.unreadCount()
    val categories: Flow<List<String>> = dao.categories()
    val pendingCount: Flow<Int> = pending.count()

    suspend fun setRead(id: Long, read: Boolean, now: Long = System.currentTimeMillis()) {
        dao.setRead(id, if (read) now else null)
        pending.insert(PendingActionEntity(notificationId = id, read = read, bookmarked = null, at = now))
    }

    suspend fun setBookmarked(id: Long, bookmarked: Boolean, now: Long = System.currentTimeMillis()) {
        dao.setBookmarked(id, if (bookmarked) now else null)
        pending.insert(PendingActionEntity(notificationId = id, read = null, bookmarked = bookmarked, at = now))
    }

    suspend fun markAllRead(category: String?) {
        val now = System.currentTimeMillis()
        dao.unreadIds(category).forEach { setRead(it, true, now) }
    }

    /** Fetches a single notification (e.g. a push arrived before the next sync). */
    suspend fun fetchOne(id: Long): NotificationEntity? = runCatching { api.notification(id).toEntity() }.getOrNull()
        ?.also { remote -> upsertMerged(listOf(remote)) }

    /** Outbox flush then incremental pull. Safe to call concurrently; runs one at a time. */
    suspend fun sync(): Result<Int> = syncLock.withLock {
        runCatching {
            pushPending()
            pullChanges()
        }.also { settings.markSynced(it.exceptionOrNull()?.let { e -> e.message ?: e.javaClass.simpleName }) }
    }

    private suspend fun pushPending() {
        while (true) {
            val batch = pending.oldest(200)
            if (batch.isEmpty()) return
            val result = api.pushState(
                StateChangeBatch(batch.map { StateChange(it.notificationId, it.read, it.bookmarked, Instant.ofEpochMilli(it.at).toString()) }),
            )
            pending.delete(batch.map { it.localId })
            upsertMerged(result.applied.map { it.toEntity() })
        }
    }

    private suspend fun pullChanges(): Int {
        var cursor = settings.syncCursor()
        var total = 0
        do {
            val page = api.sync(cursor)
            upsertMerged(page.changes.map { it.toEntity() })
            cursor = page.cursor
            settings.setSyncCursor(cursor)
            total += page.changes.size
        } while (page.hasMore)
        return total
    }

    private suspend fun upsertMerged(remote: List<NotificationEntity>) {
        if (remote.isEmpty()) return
        val pendingIds = pending.pendingNotificationIds().toSet()
        val merged = remote.map { r -> Reconciler.merge(r, if (r.id in pendingIds) dao.get(r.id) else null, r.id in pendingIds) }
        dao.upsertAll(merged)
    }

    suspend fun ack(id: Long, token: String) {
        runCatching { api.ack(id, com.techpulse.app.data.remote.DeliveryAck(token)) }
    }
}
