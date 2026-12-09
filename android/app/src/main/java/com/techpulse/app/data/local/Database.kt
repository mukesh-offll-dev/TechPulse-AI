package com.techpulse.app.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

/** Local copy of a synchronized notification. PostgreSQL stays authoritative; this is an offline cache. */
@Entity(
    tableName = "notifications",
    indices = [Index("createdAt"), Index("category"), Index("bookmarkedAt")],
)
data class NotificationEntity(
    @PrimaryKey val id: Long,
    val itemId: Long,
    val kind: String,
    val title: String,
    val body: String,
    val category: String,
    val company: String?,
    val priority: String,
    val relevance: Int,
    val summary: String,
    val highlights: List<String>,
    val whyItMatters: String?,
    val skills: List<String>,
    val recommendedAction: String?,
    val sourceUrl: String,
    val sourceName: String,
    val publishedAt: Long?,
    val createdAt: Long,
    val readAt: Long?,
    val bookmarkedAt: Long?,
    val aiGenerated: Boolean,
    /** JSON of [com.techpulse.app.data.remote.JobDto] when kind == "job". */
    val jobJson: String?,
    val changeSeq: Long,
)

/** An offline read/bookmark change waiting to be sent to the server (outbox). */
@Entity(tableName = "pending_actions", indices = [Index("notificationId")])
data class PendingActionEntity(
    @PrimaryKey(autoGenerate = true) val localId: Long = 0,
    val notificationId: Long,
    val read: Boolean?,
    val bookmarked: Boolean?,
    val at: Long,
)

class Converters {
    private val json = Json { ignoreUnknownKeys = true }
    @TypeConverter fun fromList(v: List<String>): String = json.encodeToString(v)
    @TypeConverter fun toList(v: String): List<String> = runCatching { json.decodeFromString<List<String>>(v) }.getOrDefault(emptyList())
}

data class CategoryCount(val category: String, val count: Int)

@Dao
interface NotificationDao {
    @Query(
        """
        SELECT * FROM notifications
        WHERE (:category IS NULL OR category = :category)
          AND (:unreadOnly = 0 OR readAt IS NULL)
          AND (:bookmarkedOnly = 0 OR bookmarkedAt IS NOT NULL)
          AND (:query IS NULL OR title LIKE '%' || :query || '%' OR summary LIKE '%' || :query || '%'
               OR company LIKE '%' || :query || '%' OR sourceName LIKE '%' || :query || '%')
        ORDER BY CASE WHEN :bookmarkedOnly = 1 THEN bookmarkedAt ELSE createdAt END DESC, id DESC
        """,
    )
    fun paging(category: String?, unreadOnly: Boolean, bookmarkedOnly: Boolean, query: String?): PagingSource<Int, NotificationEntity>

    @Query("SELECT * FROM notifications WHERE id = :id")
    fun observe(id: Long): Flow<NotificationEntity?>

    @Query("SELECT * FROM notifications WHERE id = :id")
    suspend fun get(id: Long): NotificationEntity?

    @Query("SELECT COUNT(*) FROM notifications WHERE readAt IS NULL")
    fun unreadCount(): Flow<Int>

    @Query("SELECT category, COUNT(*) AS count FROM notifications WHERE readAt IS NULL GROUP BY category")
    fun unreadByCategory(): Flow<List<CategoryCount>>

    @Query("SELECT DISTINCT category FROM notifications ORDER BY category")
    fun categories(): Flow<List<String>>

    @Upsert
    suspend fun upsertAll(items: List<NotificationEntity>)

    @Query("UPDATE notifications SET readAt = :readAt WHERE id = :id")
    suspend fun setRead(id: Long, readAt: Long?)

    @Query("UPDATE notifications SET bookmarkedAt = :bookmarkedAt WHERE id = :id")
    suspend fun setBookmarked(id: Long, bookmarkedAt: Long?)

    @Query("SELECT id FROM notifications WHERE readAt IS NULL AND (:category IS NULL OR category = :category)")
    suspend fun unreadIds(category: String?): List<Long>

    @Query("DELETE FROM notifications")
    suspend fun clear()
}

@Dao
interface PendingActionDao {
    @Query("SELECT * FROM pending_actions ORDER BY at ASC LIMIT :limit")
    suspend fun oldest(limit: Int): List<PendingActionEntity>

    @Query("SELECT DISTINCT notificationId FROM pending_actions")
    suspend fun pendingNotificationIds(): List<Long>

    @androidx.room.Insert
    suspend fun insert(a: PendingActionEntity)

    @Query("DELETE FROM pending_actions WHERE localId IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM pending_actions")
    fun count(): Flow<Int>

    @Query("DELETE FROM pending_actions")
    suspend fun clear()
}

@Database(entities = [NotificationEntity::class, PendingActionEntity::class], version = 1, exportSchema = true)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun notifications(): NotificationDao
    abstract fun pendingActions(): PendingActionDao

    @Transaction
    open suspend fun clearAll() {
        notifications().clear()
        pendingActions().clear()
    }
}
