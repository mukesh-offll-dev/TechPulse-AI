package com.techpulse.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.techpulse.app.data.local.AppDatabase
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.local.PendingActionEntity
import com.techpulse.app.push.NotificationHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private fun entity(id: Long, category: String = "ai", read: Long? = null, bookmarked: Long? = null, title: String = "Title $id") = NotificationEntity(
    id = id, itemId = id, kind = "update", title = title, body = "Body", category = category, company = "Acme", priority = "normal",
    relevance = 60, summary = "Summary $id", highlights = listOf("h"), whyItMatters = null, skills = listOf("Kotlin"),
    recommendedAction = null, sourceUrl = "https://example.com/$id", sourceName = "Example", publishedAt = null,
    createdAt = 1_000L * id, readAt = read, bookmarkedAt = bookmarked, aiGenerated = true, jobJson = null, changeSeq = id,
)

/** Offline storage: Room keeps synchronized content queryable without a network. */
@RunWith(AndroidJUnit4::class)
class OfflineStorageTest {
    private lateinit var db: AppDatabase

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java).build()
    }

    @After fun tearDown() = db.close()

    private suspend fun page(category: String? = null, unread: Boolean = false, bookmarked: Boolean = false, q: String? = null): List<NotificationEntity> {
        val source = db.notifications().paging(category, unread, bookmarked, q)
        val result = source.load(PagingSource.LoadParams.Refresh(null, 50, false))
        return (result as PagingSource.LoadResult.Page).data
    }

    @Test fun filtersSearchAndOrdering() = runTest {
        db.notifications().upsertAll(
            listOf(entity(1), entity(2, category = "jobs", read = 5L), entity(3, bookmarked = 9L, title = "Kotlin release"), entity(4, category = "security")),
        )
        assertEquals(listOf(4L, 3L, 2L, 1L), page().map { it.id })
        assertEquals(listOf(2L), page(category = "jobs").map { it.id })
        assertEquals(listOf(4L, 3L, 1L), page(unread = true).map { it.id })
        assertEquals(listOf(3L), page(bookmarked = true).map { it.id })
        assertEquals(listOf(3L), page(q = "Kotlin rel").map { it.id })
        assertEquals(3, db.notifications().unreadCount().first())
    }

    @Test fun upsertReplacesAndPendingActionsQueue() = runTest {
        db.notifications().upsertAll(listOf(entity(1)))
        db.notifications().upsertAll(listOf(entity(1, read = 77L)))
        assertEquals(77L, db.notifications().get(1)!!.readAt)
        db.pendingActions().insert(PendingActionEntity(notificationId = 1, read = true, bookmarked = null, at = 1))
        db.pendingActions().insert(PendingActionEntity(notificationId = 1, read = null, bookmarked = true, at = 2))
        val pending = db.pendingActions().oldest(10)
        assertEquals(2, pending.size)
        db.pendingActions().delete(pending.map { it.localId })
        assertEquals(0, db.pendingActions().count().first())
    }
}

/** Android 13+: POST_NOTIFICATIONS granted -> notifications can be posted. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class NotificationPermissionTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @Test fun canPostWhenGranted() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        NotificationHelper.createChannels(ctx)
        assertTrue(NotificationHelper.canPost(ctx))
    }
}

/** The deep link intent filter resolves techpulse://notification/{id} to MainActivity. */
@RunWith(AndroidJUnit4::class)
class DeepLinkResolutionTest {
    @Test fun deepLinkResolvesToMainActivity() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("techpulse://notification/42")).setPackage(ctx.packageName)
        val resolved = ctx.packageManager.resolveActivity(intent, 0)
        assertNotNull(resolved)
        assertEquals(MainActivity::class.java.name, resolved!!.activityInfo.name)
        assertEquals(42L, DeepLinks.notificationId(intent.dataString))
    }
}
