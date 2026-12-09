package com.techpulse

import com.techpulse.api.ApiJson
import com.techpulse.api.NotificationDto
import com.techpulse.api.NotificationPage
import com.techpulse.api.SessionDto
import com.techpulse.api.StateChangeResult
import com.techpulse.api.SyncResponse
import com.techpulse.api.UnreadCountDto
import com.techpulse.api.module
import com.techpulse.auth.VerifiedIdentity
import com.techpulse.db.Db
import com.techpulse.db.DeviceRepo
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiTest {
    private val db = TestDb.reset()
    private val verifier = FakeVerifier(
        mutableMapOf(
            "alice-token" to VerifiedIdentity("alice", "alice@example.com", true, "Alice"),
            "bob-token" to VerifiedIdentity("bob", "bob@example.com", true, "Bob"),
            "admin-token" to VerifiedIdentity("root", "admin@example.com", true, "Admin"),
            "mallory-token" to VerifiedIdentity("mallory", "mallory@example.com", true, "Mallory"),
        ),
    )
    private val ctx = testContext(
        db, verifier = verifier,
        cfgOverrides = mapOf(
            "ALLOWED_EMAILS" to "alice@example.com,bob@example.com,admin@example.com", "ADMIN_EMAILS" to "admin@example.com",
            "HTTP_ALLOW_PRIVATE_NETWORKS" to "false",
        ),
    )

    private fun api(block: suspend ApplicationTestBuilder.(HttpClient) -> Unit) = testApplication {
        application { module(ctx) }
        val client = createClient { install(ContentNegotiation) { json(ApiJson) } }
        block(client)
    }

    private fun seedNotification(db: Db, userId: Long, title: String): Long = db.tx {
        val sourceId = long("SELECT id FROM sources LIMIT 1") ?: seedSource(db)
        val itemId = insertId(
            """INSERT INTO items (source_id, kind, title, category, summary, highlights, skills, source_url, canonical_url, content_hash, title_norm, ai_generated)
               VALUES (?, 'update', ?, 'ai', 'Summary text for the item.', '["h1"]', '["Kotlin"]', 'https://e.com/x', ?, ?, ?, true) RETURNING id""",
            sourceId, title, "https://e.com/$title", "hash-$title", title.lowercase(),
        )
        insertId(
            "INSERT INTO notifications (user_id, item_id, title, body, category, priority, relevance, push_status) VALUES (?, ?, ?, 'Body', 'ai', 'normal', 70, 'none') RETURNING id",
            userId, itemId, title,
        )!!
    }

    @Test fun `cron hook is disabled without a secret and requires the exact secret`() {
        api { c -> assertEquals(HttpStatusCode.NotFound, c.post("/internal/cron").status) }
        val cronCtx = testContext(db, verifier = verifier, cfgOverrides = mapOf("CRON_SECRET" to "s3cret-value-0123456789"))
        testApplication {
            application { module(cronCtx) }
            assertEquals(HttpStatusCode.Unauthorized, client.post("/internal/cron").status)
            assertEquals(HttpStatusCode.Unauthorized, client.post("/internal/cron") { headers.append("X-Cron-Secret", "s3cret-value-012345678") }.status)
            assertEquals(HttpStatusCode.Accepted, client.post("/internal/cron") { headers.append("X-Cron-Secret", "s3cret-value-0123456789") }.status)
        }
        val deadline = System.currentTimeMillis() + 60_000
        while (cronCtx.cycleInProgress && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue(!cronCtx.cycleInProgress, "triggered cycle finished")
    }

    private fun seedItem(title: String, category: String, importance: Int, hoursAgo: Long): Long = db.tx {
        val sourceId = long("SELECT id FROM sources LIMIT 1") ?: seedSource(db)
        insertId(
            """INSERT INTO items (source_id, kind, title, category, summary, highlights, skills, source_url, canonical_url, content_hash, title_norm, ai_generated, importance, published_at)
               VALUES (?, 'update', ?, ?, 'Summary text for the item.', '[]', '[]', 'https://e.com/x', ?, ?, ?, true, ?, now() - make_interval(hours => ?::int)) RETURNING id""",
            sourceId, title, category, "https://e.com/$title", "hash-$title", title.lowercase(), importance, hoursAgo,
        )!!
    }

    @Test fun `first session backfills recent relevant updates into the inbox without pushing`() = api { c ->
        val fresh = seedItem("Fresh AI launch", "ai", 75, 5)
        seedItem("Old AI launch", "ai", 75, 24 * 10)           // older than the notify window
        seedItem("Weak AI note", "ai", 20, 2)                  // below minRelevance
        seedItem("Research paper", "research", 90, 2)          // category not enabled by default
        assertEquals(HttpStatusCode.OK, c.post("/v1/auth/session") { bearerAuth("alice-token") }.status)
        val rows = db.tx { list("SELECT item_id, push_status, push_reason FROM notifications n JOIN users u ON u.id = n.user_id WHERE u.firebase_uid = 'alice'") { Triple(it.long("item_id"), it.str("push_status"), it.strN("push_reason")) } }
        assertEquals(listOf(Triple(fresh, "none", "backfill")), rows)
        assertEquals(0, db.tx { long("SELECT COUNT(*) FROM notification_deliveries") })
        // Idempotent: a second session or saving preferences does not duplicate.
        c.post("/v1/auth/session") { bearerAuth("alice-token") }
        c.put("/v1/preferences") { bearerAuth("alice-token"); contentType(ContentType.Application.Json); setBody(ApiJson.encodeToString(com.techpulse.domain.Preferences.serializer(), com.techpulse.domain.Preferences())) }
        assertEquals(1, db.tx { long("SELECT COUNT(*) FROM notifications") })
    }

    @Test fun `users without saved preferences are still planned with defaults`() {
        db.tx { com.techpulse.db.UserRepo.upsert(this, "carol", "carol@example.com", "Carol", grantAdmin = false) }
        val users = db.tx { com.techpulse.db.UserRepo.activeUsersWithPrefs(this) }
        assertEquals(listOf("carol@example.com"), users.map { it.first.email })
        assertEquals(com.techpulse.domain.Preferences().categories, users.single().second.categories)
    }

    @Test fun `test push goes only to the caller's own devices`() = api { c ->
        c.post("/v1/devices") { bearerAuth("alice-token"); contentType(ContentType.Application.Json); setBody("""{"token":"alice-fcm-token-0123456789","appVersion":"1.0"}""") }
        c.post("/v1/devices") { bearerAuth("bob-token"); contentType(ContentType.Application.Json); setBody("""{"token":"bob-fcm-token-0123456789ab","appVersion":"1.0"}""") }
        val res = c.post("/v1/devices/test-push") { bearerAuth("alice-token") }
        assertEquals(HttpStatusCode.OK, res.status)
        val sent = (ctx.pushSender as FakePushSender).sent
        assertEquals(listOf("alice-fcm-token-0123456789"), sent.map { it.first })
        assertEquals(HttpStatusCode.Unauthorized, c.post("/v1/devices/test-push").status)
    }

    @Test fun `requests without a valid token are rejected`() = api { c ->
        assertEquals(HttpStatusCode.Unauthorized, c.get("/v1/me").status)
        assertEquals(HttpStatusCode.Unauthorized, c.get("/v1/me") { bearerAuth("forged") }.status)
        assertEquals(HttpStatusCode.OK, c.get("/healthz").status)
    }

    @Test fun `email allowlist blocks other accounts`() = api { c ->
        assertEquals(HttpStatusCode.Forbidden, c.post("/v1/auth/session") { bearerAuth("mallory-token") }.status)
    }

    @Test fun `session creates the user with default preferences`() = api { c ->
        val s = c.post("/v1/auth/session") { bearerAuth("alice-token") }.body<SessionDto>()
        assertEquals("alice@example.com", s.user.email)
        assertTrue(!s.user.isAdmin)
        assertEquals(55, s.preferences.minRelevance)
    }

    @Test fun `users can only see their own notifications`() = api { c ->
        c.post("/v1/auth/session") { bearerAuth("alice-token") }
        c.post("/v1/auth/session") { bearerAuth("bob-token") }
        val aliceId = db.tx { long("SELECT id FROM users WHERE firebase_uid = 'alice'") }!!
        val nId = seedNotification(db, aliceId, "Alice news")

        assertEquals(HttpStatusCode.OK, c.get("/v1/notifications/$nId") { bearerAuth("alice-token") }.status)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/notifications/$nId") { bearerAuth("bob-token") }.status)
        assertEquals(HttpStatusCode.NotFound, c.patch("/v1/notifications/$nId") {
            bearerAuth("bob-token"); contentType(ContentType.Application.Json); setBody("""{"read":true}""")
        }.status)
        assertEquals(0, c.get("/v1/sync") { bearerAuth("bob-token") }.body<SyncResponse>().changes.size)
    }

    @Test fun `inbox pagination, filters, search and unread counts`() = api { c ->
        c.post("/v1/auth/session") { bearerAuth("alice-token") }
        val uid = db.tx { long("SELECT id FROM users WHERE firebase_uid = 'alice'") }!!
        (1..5).forEach { seedNotification(db, uid, "News $it") }
        val p1 = c.get("/v1/notifications?limit=2") { bearerAuth("alice-token") }.body<NotificationPage>()
        assertEquals(listOf("News 5", "News 4"), p1.items.map { it.title })
        val p2 = c.get("/v1/notifications?limit=2&cursor=${p1.nextCursor}") { bearerAuth("alice-token") }.body<NotificationPage>()
        assertEquals(listOf("News 3", "News 2"), p2.items.map { it.title })
        assertEquals(1, c.get("/v1/notifications?q=News%203") { bearerAuth("alice-token") }.body<NotificationPage>().items.size)
        assertEquals(5, c.get("/v1/notifications/unread-count") { bearerAuth("alice-token") }.body<UnreadCountDto>().unread)
    }

    @Test fun `incremental sync and last-writer-wins state reconciliation`() = api { c ->
        c.post("/v1/auth/session") { bearerAuth("alice-token") }
        val uid = db.tx { long("SELECT id FROM users WHERE firebase_uid = 'alice'") }!!
        val n1 = seedNotification(db, uid, "One")
        seedNotification(db, uid, "Two")

        val full = c.get("/v1/sync?cursor=0") { bearerAuth("alice-token") }.body<SyncResponse>()
        assertEquals(2, full.changes.size)
        val empty = c.get("/v1/sync?cursor=${full.cursor}") { bearerAuth("alice-token") }.body<SyncResponse>()
        assertEquals(0, empty.changes.size)

        val t1 = Instant.now()
        val t0 = t1.minusSeconds(60)
        // Newer change: mark read + bookmark.
        val r = c.post("/v1/notifications/state") {
            bearerAuth("alice-token"); contentType(ContentType.Application.Json)
            setBody("""{"changes":[{"id":$n1,"read":true,"bookmarked":true,"at":"$t1"},{"id":999999,"read":true,"at":"$t1"}]}""")
        }.body<StateChangeResult>()
        assertEquals(listOf(999999L), r.notFound)
        assertNotNull(r.applied.single().readAt)

        // Older offline change replayed later must not win.
        c.post("/v1/notifications/state") {
            bearerAuth("alice-token"); contentType(ContentType.Application.Json)
            setBody("""{"changes":[{"id":$n1,"read":false,"bookmarked":false,"at":"$t0"}]}""")
        }
        val after = c.get("/v1/notifications/$n1") { bearerAuth("alice-token") }.body<NotificationDto>()
        assertNotNull(after.readAt); assertNotNull(after.bookmarkedAt)

        // The change is visible through the sync cursor.
        val delta = c.get("/v1/sync?cursor=${full.cursor}") { bearerAuth("alice-token") }.body<SyncResponse>()
        assertEquals(listOf(n1), delta.changes.map { it.id })

        // Unread via PATCH with a newer timestamp works.
        val patched = c.patch("/v1/notifications/$n1") {
            bearerAuth("alice-token"); contentType(ContentType.Application.Json)
            setBody("""{"read":false,"at":"${t1.plusSeconds(5)}"}""")
        }.body<NotificationDto>()
        assertNull(patched.readAt)
    }

    @Test fun `preferences are validated`() = api { c ->
        c.post("/v1/auth/session") { bearerAuth("alice-token") }
        val bad = c.put("/v1/preferences") {
            bearerAuth("alice-token"); contentType(ContentType.Application.Json)
            setBody("""{"minRelevance":500,"timezone":"Nowhere/City"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val ok = c.put("/v1/preferences") {
            bearerAuth("alice-token"); contentType(ContentType.Application.Json)
            setBody("""{"minRelevance":70,"categories":["ai","jobs"]}""")
        }
        assertEquals(HttpStatusCode.OK, ok.status)
    }

    @Test fun `device token refresh and ownership transfer`() = api { c ->
        val token = "fcm-token-0123456789abcdef"
        c.post("/v1/devices") { bearerAuth("alice-token"); contentType(ContentType.Application.Json); setBody("""{"token":"$token","appVersion":"1.0"}""") }
        c.post("/v1/devices") { bearerAuth("bob-token"); contentType(ContentType.Application.Json); setBody("""{"token":"$token","appVersion":"1.1"}""") }
        val owner = db.tx { one("SELECT u.firebase_uid FROM devices d JOIN users u ON u.id = d.user_id") { it.str("firebase_uid") } }
        assertEquals("bob", owner)
        val aliceId = db.tx { long("SELECT id FROM users WHERE firebase_uid = 'alice'") }!!
        assertTrue(db.tx { DeviceRepo.active(this, aliceId) }.isEmpty())
        assertEquals(HttpStatusCode.BadRequest, c.post("/v1/devices") { bearerAuth("bob-token"); contentType(ContentType.Application.Json); setBody("""{"token":"x"}""") }.status)
    }

    @Test fun `admin endpoints require the admin role and validate sources`() = api { c ->
        assertEquals(HttpStatusCode.Forbidden, c.get("/v1/admin/sources") { bearerAuth("alice-token") }.status)
        assertEquals(HttpStatusCode.OK, c.get("/v1/admin/sources") { bearerAuth("admin-token") }.status)
        val ssrf = c.post("/v1/admin/sources") {
            bearerAuth("admin-token"); contentType(ContentType.Application.Json)
            setBody("""{"slug":"evil","name":"Evil","category":"ai","kind":"rss","url":"http://169.254.169.254/latest"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, ssrf.status, "cloud metadata endpoint must be rejected")
        val badKind = c.post("/v1/admin/sources") {
            bearerAuth("admin-token"); contentType(ContentType.Application.Json)
            setBody("""{"slug":"x-source","name":"X","category":"ai","kind":"scraper","url":"https://example.com/feed"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, badKind.status)
    }

    @Test fun `malformed bodies return 400 without stack traces`() = api { c ->
        val r = c.put("/v1/preferences") { bearerAuth("alice-token"); contentType(ContentType.Application.Json); setBody("{not json") }
        assertEquals(HttpStatusCode.BadRequest, r.status)
    }
}
