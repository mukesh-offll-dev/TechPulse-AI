package com.techpulse.app

import com.techpulse.app.data.remote.JobDto
import com.techpulse.app.data.remote.NotificationDto
import com.techpulse.app.data.repo.Reconciler
import com.techpulse.app.data.repo.job
import com.techpulse.app.data.repo.toEntity
import com.techpulse.app.push.NotificationHelper
import com.techpulse.app.push.PushPayload
import com.techpulse.app.ui.components.DayBucket
import com.techpulse.app.ui.components.categoryShortLabel
import com.techpulse.app.ui.components.dayBucket
import com.techpulse.app.ui.components.relativeTime
import com.techpulse.app.ui.components.withoutEmoji
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LogicTest {
    private fun dto(id: Long = 1, read: String? = null, bookmarked: String? = null, job: JobDto? = null) = NotificationDto(
        id = id, itemId = 10, kind = if (job != null) "job" else "update", title = "Title", body = "Body", category = "ai",
        company = "OpenAI", priority = "high", relevance = 80, summary = "Summary", highlights = listOf("a"), skills = listOf("Kotlin"),
        sourceUrl = "https://openai.com/x", sourceName = "OpenAI News", createdAt = "2026-12-09T10:00:00Z", readAt = read,
        bookmarkedAt = bookmarked, job = job, changeSeq = 5,
    )

    @Test fun deepLinkParsing() {
        assertEquals(42L, DeepLinks.notificationId("techpulse://notification/42"))
        assertEquals(42L, DeepLinks.notificationId("techpulse://notification/42/"))
        assertNull(DeepLinks.notificationId("techpulse://notification/abc"))
        assertNull(DeepLinks.notificationId("https://evil.example/notification/42"))
        assertNull(DeepLinks.notificationId(null))
    }

    @Test fun pushPayloadParsing() {
        val p = PushPayload.from(mapOf("type" to "notification", "notification_id" to "7", "title" to "T", "body" to "B", "category" to "jobs", "priority" to "critical"))
        assertNotNull(p)
        assertEquals(7L, p!!.notificationId)
        assertEquals(NotificationHelper.CH_CRITICAL, NotificationHelper.channelFor(p.priority))
        assertNull(PushPayload.from(mapOf("type" to "other")))
        assertNull(PushPayload.from(mapOf("type" to "notification", "notification_id" to "x")))
    }

    @Test fun channelMapping() {
        assertEquals(NotificationHelper.CH_HIGH, NotificationHelper.channelFor("high"))
        assertEquals(NotificationHelper.CH_NORMAL, NotificationHelper.channelFor("normal"))
        assertEquals(NotificationHelper.CH_LOW, NotificationHelper.channelFor("low"))
        assertEquals(NotificationHelper.CH_NORMAL, NotificationHelper.channelFor("unknown"))
    }

    @Test fun dtoToEntityKeepsJobFieldsAndNulls() {
        val e = dto(job = JobDto(officialJobId = "J1", title = "SWE Intern", status = "open")).toEntity()
        assertEquals(1796810400000L, e.createdAt)
        val job = e.job()!!
        assertEquals("J1", job.officialJobId)
        assertNull(job.deadline)
        assertNull(job.eligibility)
    }

    @Test fun pendingLocalChangeWinsOverStaleServerRow() {
        val server = dto(read = null, bookmarked = null).toEntity()
        val local = server.copy(readAt = 123L, bookmarkedAt = 456L)
        val merged = Reconciler.merge(server, local, hasPendingLocalChange = true)
        assertEquals(123L, merged.readAt)
        assertEquals(456L, merged.bookmarkedAt)
        // Without a pending change the server is authoritative.
        assertNull(Reconciler.merge(server, local, hasPendingLocalChange = false).readAt)
    }

    @Test fun relativeTimes() {
        val now = 1_000_000_000_000L
        assertEquals("now", relativeTime(now - 10_000, now))
        assertEquals("5m", relativeTime(now - 5 * 60_000, now))
        assertEquals("3h", relativeTime(now - 3 * 3_600_000, now))
        assertEquals("2d", relativeTime(now - 2 * 86_400_000L, now))
    }

    @Test fun dayBuckets() {
        val zone = ZoneId.of("Asia/Kolkata")
        val now = ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(d: Int, h: Int) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(DayBucket.TODAY, dayBucket(at(10, 0), now, zone))
        assertEquals(DayBucket.YESTERDAY, dayBucket(at(9, 23), now, zone))
        assertEquals(DayBucket.YESTERDAY, dayBucket(at(9, 0), now, zone))
        assertEquals(DayBucket.EARLIER, dayBucket(at(8, 23), now, zone))
    }

    @Test fun emojiIsRemovedFromDisplayText() {
        assertEquals("Launch day for v2.0", "\uD83D\uDE80 Launch day for v2.0 \uD83C\uDF89".withoutEmoji())
        assertEquals("Security fix", "\u26A0\uFE0F Security fix".withoutEmoji())
        assertEquals("C++ and Kotlin 2.5 - 50% faster", "C++ and Kotlin 2.5 - 50% faster".withoutEmoji())
    }

    @Test fun shortCategoryLabels() {
        assertEquals("Development", categoryShortLabel("software_dev"))
        assertEquals("AI", categoryShortLabel("ai"))
    }
}
