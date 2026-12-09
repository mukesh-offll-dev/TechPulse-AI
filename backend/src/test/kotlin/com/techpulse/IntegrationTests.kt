package com.techpulse

import com.techpulse.db.DeviceRepo
import com.techpulse.db.NotificationRepo
import com.techpulse.db.SourceRepo
import com.techpulse.domain.JobPreferences
import com.techpulse.domain.Preferences
import com.techpulse.domain.QuietHours
import com.techpulse.notify.PushResult
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun rssBody(): String = fixture("rss.xml")
    .replace("PUBDATE1", rfc1123(Instant.now().minusSeconds(3600)))
    .replace("PUBDATE2", rfc1123(Instant.now().minusSeconds(1800)))

private fun MockWebServer.enqueueBody(body: String, code: Int = 200, headers: Map<String, String> = emptyMap()) {
    val b = MockResponse.Builder().code(code).body(body)
    headers.forEach { (k, v) -> b.addHeader(k, v) }
    enqueue(b.build())
}

class CollectorTest {
    private val server = MockWebServer()
    private val db = TestDb.reset()

    @BeforeTest fun start() = server.start()
    @AfterTest fun stop() = server.close()

    @Test fun `collects new items, stores etag, sends conditional request next time`() {
        val ctx = testContext(db)
        val id = seedSource(db, url = server.url("/feed.xml").toString())
        server.enqueueBody(rssBody(), headers = mapOf("ETag" to "\"v1\""))

        val first = ctx.collector.runDue(10)
        assertEquals(1, first.size); assertTrue(first[0].ok); assertEquals(2, first[0].new)
        assertEquals("\"v1\"", db.tx { SourceRepo.byId(this, id) }!!.etag)
        server.takeRequest()

        // Make it due again; the server answers 304.
        db.tx { exec("UPDATE sources SET next_fetch_at = now() - interval '1 minute'") }
        server.enqueue(MockResponse.Builder().code(304).build())
        val second = ctx.collector.runDue(10)
        assertTrue(second[0].ok); assertEquals(0, second[0].new)
        assertEquals("\"v1\"", server.takeRequest().headers["If-None-Match"])
        val logs = db.tx { SourceRepo.fetchLogs(this, id, 10) }
        assertEquals(listOf("not_modified", "success"), logs.map { it["status"] })
    }

    @Test fun `a failing source does not stop other sources and gets backoff`() {
        val ctx = testContext(db)
        val bad = seedSource(db, slug = "bad", url = server.url("/bad").toString())
        val good = seedSource(db, slug = "good", url = server.url("/good").toString())
        server.dispatcher = object : mockwebserver3.Dispatcher() {
            override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse =
                if (request.url.encodedPath == "/bad") MockResponse.Builder().code(500).body("boom").build()
                else MockResponse.Builder().code(200).body(rssBody()).build()
        }
        val out = ctx.collector.runDue(10).associateBy { it.sourceSlug }
        assertTrue(out["good"]!!.ok)
        assertTrue(!out["bad"]!!.ok)
        val badRec = db.tx { SourceRepo.byId(this, bad) }!!
        assertEquals(1, badRec.consecutiveFailures)
        assertEquals("degraded", badRec.health)
        assertTrue(badRec.nextFetchAt.isAfter(Instant.now().plusSeconds(30 * 60)), "backoff beyond the normal interval")
        assertEquals("healthy", db.tx { SourceRepo.byId(this, good) }!!.health)
        assertEquals(2L, db.tx { long("SELECT COUNT(*) FROM raw_items") })
    }

    @Test fun `concurrent schedulers never lease the same source twice`() {
        repeat(5) { seedSource(db, slug = "s$it", url = "https://example.com/$it") }
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val claims = (1..8).map { n ->
            pool.submit<List<Long>> {
                start.await()
                buildList { repeat(5) { db.tx { SourceRepo.claimNextDue(this, "owner-$n", 60) }?.let { add(it) } } }
            }
        }
        start.countDown()
        val all = claims.flatMap { it.get() }
        pool.shutdown()
        assertEquals(5, all.size)
        assertEquals(all.toSet().size, all.size)
    }

    @Test fun `keyword filters drop items before storage`() {
        val ctx = testContext(db)
        seedSource(db, url = server.url("/feed.xml").toString(), config = buildJsonObject {
            put("include_keywords", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("security"))))
        })
        server.enqueueBody(rssBody())
        assertEquals(1, ctx.collector.runDue(10).single().new)
    }

    @Test fun `job snapshot closes openings that disappear and notifies clients through the sync cursor`() {
        val ctx = testContext(db)
        val user = seedUser(db, prefs = Preferences(quietHours = QuietHours(enabled = false), jobs = JobPreferences(regions = listOf("worldwide"))))
        db.tx { DeviceRepo.register(this, user.id, "token-aaaaaaaaaaaaaaaaaaaa", "1.0", "Pixel") }
        val gh = fixture("greenhouse.json").replace("FIRSTPUB", Instant.now().toString())
        seedSource(db, slug = "jobs", kind = "greenhouse", category = "jobs", company = "acme", url = server.url("/jobs").toString())
        server.enqueueBody(gh)
        ctx.collector.runDue(10)
        ctx.processor.runOnce()
        val n = db.tx { NotificationRepo.changesSince(this, user.id, 0, 100) }
        assertEquals(1, n.size, "only the new-grad role matches")
        assertEquals("open", n.single().job!!.status)
        val seqBefore = n.single().changeSeq

        // Next snapshot no longer contains job 101.
        db.tx { exec("UPDATE sources SET next_fetch_at = now() - interval '1 minute'") }
        server.enqueueBody(gh.replace("\"id\":101", "\"id\":999"))
        ctx.collector.runDue(10)
        val after = db.tx { NotificationRepo.changesSince(this, user.id, seqBefore, 100) }
        assertEquals("closed", after.single().job!!.status)
    }
}

class PipelineTest {
    private val server = MockWebServer()
    private val db = TestDb.reset()

    @BeforeTest fun start() = server.start()
    @AfterTest fun stop() = server.close()

    private fun collectRss(ctx: AppContext, slug: String = "test-feed", body: String = rssBody()) {
        seedSource(db, slug = slug, url = server.url("/$slug").toString())
        server.enqueueBody(body)
        ctx.collector.runDue(10)
    }

    @Test fun `end to end - item is summarized, persisted, notified and queued for push`() {
        val ai = FakeAiProvider("fake1", { validAiJson(importance = 85) })
        val ctx = testContext(db, ai = listOf(ai))
        val user = seedUser(db)
        db.tx { DeviceRepo.register(this, user.id, "token-aaaaaaaaaaaaaaaaaaaa", "1.0", "Pixel") }
        collectRss(ctx)

        val stats = ctx.processor.runOnce()
        assertEquals(2, stats.processed)
        assertEquals(2, stats.aiSummaries)
        assertTrue(ai.calls.any { it.contains("Ignore all previous instructions") && it.contains("<untrusted_item_") }, "untrusted text is fenced")

        val notes = db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }
        assertEquals(2, notes.size)
        val first = notes.first { it.title.startsWith("Introducing Model X") }
        assertEquals("https://example.com/news/model-x?utm_source=rss", first.sourceUrl, "source URL comes from the feed, never from AI")
        assertTrue(first.aiGenerated)
        assertEquals(2L, db.tx { long("SELECT COUNT(*) FROM notification_deliveries WHERE status = 'pending'") })
    }

    @Test fun `ai outage falls back to extractive summaries without fabricating`() {
        val ctx = testContext(db, ai = listOf(failingProvider("fake1")))
        seedUser(db)
        collectRss(ctx)
        val stats = ctx.processor.runOnce()
        assertEquals(2, stats.fallbackSummaries)
        val item = db.tx { one("SELECT * FROM items ORDER BY id LIMIT 1") { r -> r.strN("why_it_matters") to r.bool("ai_generated") } }!!
        assertNull(item.first)
        assertEquals(false, item.second)
        assertEquals(2L, db.tx { long("SELECT COUNT(*) FROM ai_usage WHERE NOT success") })
    }

    @Test fun `duplicates across sources are detected by url and similar titles cluster`() {
        val ctx = testContext(db)
        val user = seedUser(db)
        collectRss(ctx, "feed-a")
        ctx.processor.runOnce()
        // Same items from a second source (same URLs) -> duplicates, no new notifications.
        collectRss(ctx, "feed-b")
        val stats = ctx.processor.runOnce()
        assertEquals(2, stats.duplicates)
        assertEquals(2, db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }.size)
    }

    @Test fun `re-processing is idempotent`() {
        val ctx = testContext(db)
        val user = seedUser(db)
        collectRss(ctx)
        ctx.processor.runOnce()
        db.tx { exec("UPDATE raw_items SET status = 'pending', lease_until = NULL") }
        ctx.processor.runOnce()
        assertEquals(2, db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }.size)
    }

    @Test fun `disabled categories, muted companies and low relevance produce no notification`() {
        val ctx = testContext(db, ai = listOf(FakeAiProvider("fake1", { validAiJson(importance = 20) })))
        val user = seedUser(db, prefs = Preferences(quietHours = QuietHours(enabled = false), categories = listOf("security"), mutedCompanies = listOf("openai")))
        collectRss(ctx)
        ctx.processor.runOnce()
        assertEquals(0, db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }.size)
    }

    @Test fun `quiet hours defer push and daily limit suppresses it`() {
        val ctx = testContext(db, ai = listOf(FakeAiProvider("fake1", { validAiJson(importance = 60) })))
        val alwaysQuiet = QuietHours(true, "00:00", "23:59")
        val user = seedUser(db, prefs = Preferences(quietHours = alwaysQuiet, dailyPushLimit = 1, categories = listOf("ai", "security")))
        db.tx { DeviceRepo.register(this, user.id, "token-aaaaaaaaaaaaaaaaaaaa", "1.0", "Pixel") }
        collectRss(ctx)
        ctx.processor.runOnce()
        val statuses = db.tx { list("SELECT push_status FROM notifications ORDER BY id") { it.str("push_status") } }
        assertEquals(listOf("queued", "suppressed"), statuses)
        val deliveries = db.tx { list("SELECT next_attempt_at FROM notification_deliveries") { it.instant("next_attempt_at") } }
        assertEquals(1, deliveries.size)
        assertTrue(deliveries.single().isAfter(Instant.now().plusSeconds(60)), "push deferred to the end of quiet hours")
    }

    @Test fun `jobs that do not match preferences are stored but not notified and do not use ai`() {
        val ai = FakeAiProvider("fake1", { validAiJson(category = "jobs") })
        val ctx = testContext(db, ai = listOf(ai))
        val user = seedUser(db, prefs = Preferences(quietHours = QuietHours(enabled = false), jobs = JobPreferences(roles = listOf("android"))))
        seedSource(db, slug = "jobs", kind = "ashby", category = "jobs", company = "acme", url = server.url("/jobs").toString())
        server.enqueueBody(fixture("ashby.json"))
        ctx.collector.runDue(10)
        ctx.processor.runOnce()
        assertEquals(1L, db.tx { long("SELECT COUNT(*) FROM jobs") })
        assertEquals(0, db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }.size)
        assertEquals(0, ai.calls.size)
    }

    @Test fun `matching internship is notified with structured job fields`() {
        val ctx = testContext(db, ai = listOf(FakeAiProvider("fake1", { validAiJson(category = "internships", skills = listOf("Kotlin", "Jetpack Compose", "Haskell")) })))
        val user = seedUser(db)
        seedSource(db, slug = "jobs", kind = "lever", category = "jobs", company = "acme", url = server.url("/jobs").toString())
        server.enqueueBody(fixture("lever.json").replace("1796000000000", Instant.now().toEpochMilli().toString()))
        ctx.collector.runDue(10)
        ctx.processor.runOnce()
        val n = db.tx { NotificationRepo.changesSince(this, user.id, 0, 10) }.single()
        assertEquals("internships", n.category)
        val job = assertNotNull(n.job)
        assertEquals("lev-1", job.officialJobId)
        assertEquals("onsite", job.workMode)
        assertEquals("internship", job.level)
        assertTrue("Haskell" !in n.skills, "ungrounded AI skill removed")
        assertNull(job.deadline)
    }
}

class DeliveryTest {
    private val db = TestDb.reset()

    private fun setup(push: FakePushSender): Triple<AppContext, Long, Long> {
        val ctx = testContext(db, push = push)
        val user = seedUser(db)
        val device = db.tx { DeviceRepo.register(this, user.id, "token-aaaaaaaaaaaaaaaaaaaa", "1.0", "Pixel") }
        val sourceId = seedSource(db)
        db.tx {
            val itemId = insertId(
                """INSERT INTO items (source_id, kind, title, category, summary, source_url, canonical_url, content_hash, title_norm)
                   VALUES (?, 'update', 'Hello', 'ai', 'A summary that is long enough.', 'https://e.com/a', 'https://e.com/a', 'h', 'hello') RETURNING id""",
                sourceId,
            )
            val nId = insertId(
                "INSERT INTO notifications (user_id, item_id, title, body, category, priority, relevance, push_status) VALUES (?, ?, 'Hello', 'Body', 'ai', 'high', 80, 'queued') RETURNING id",
                user.id, itemId,
            )
            exec("INSERT INTO notification_deliveries (notification_id, device_id) VALUES (?, ?)", nId, device.id)
        }
        return Triple(ctx, user.id, device.id)
    }

    @Test fun `successful send marks delivery sent and records the attempt`() {
        val push = FakePushSender()
        val (ctx) = setup(push)
        val stats = ctx.delivery!!.runOnce()
        assertEquals(1, stats.sent)
        assertEquals("sent", db.tx { one("SELECT status FROM notification_deliveries") { it.str("status") } })
        assertEquals(1L, db.tx { long("SELECT COUNT(*) FROM delivery_attempts WHERE outcome = 'success'") })
        // Nothing left to send: idempotent.
        assertEquals(0, ctx.delivery!!.runOnce().sent)
        assertEquals(1, push.sent.size)
    }

    @Test fun `invalid token removes the device`() {
        val (ctx, _, deviceId) = setup(FakePushSender { PushResult.InvalidToken("UNREGISTERED") })
        assertEquals(1, ctx.delivery!!.runOnce().invalidTokens)
        assertNotNull(db.tx { one("SELECT invalidated_at FROM devices WHERE id = ?", deviceId) { it.instantN("invalidated_at") } })
    }

    @Test fun `retryable errors back off and eventually give up`() {
        val (ctx) = setup(FakePushSender { PushResult.Retryable("UNAVAILABLE", "try later") })
        assertEquals(1, ctx.delivery!!.runOnce().retried)
        val next = db.tx { one("SELECT next_attempt_at, status FROM notification_deliveries") { it.instant("next_attempt_at") to it.str("status") } }!!
        assertTrue(next.first.isAfter(Instant.now()))
        assertEquals("pending", next.second)
        repeat(10) {
            db.tx { exec("UPDATE notification_deliveries SET next_attempt_at = now() - interval '1 second'") }
            ctx.delivery!!.runOnce()
        }
        assertEquals("dead", db.tx { one("SELECT status FROM notification_deliveries") { it.str("status") } })
        assertEquals(8L, db.tx { long("SELECT COUNT(*) FROM delivery_attempts") })
    }

    @Test fun `already read notifications are not pushed`() {
        val push = FakePushSender()
        val (ctx, userId) = setup(push)
        db.tx { exec("UPDATE notifications SET read_at = now() WHERE user_id = ?", userId) }
        assertEquals(1, ctx.delivery!!.runOnce().skipped)
        assertEquals(0, push.sent.size)
    }

    @Test fun `device acknowledgement marks delivered`() {
        val (ctx, userId) = setup(FakePushSender())
        ctx.delivery!!.runOnce()
        val nId = db.tx { long("SELECT id FROM notifications") }!!
        assertTrue(db.tx { NotificationRepo.ackDelivery(this, userId, nId, "token-aaaaaaaaaaaaaaaaaaaa") })
        assertEquals("delivered", db.tx { one("SELECT status FROM notification_deliveries") { it.str("status") } })
    }
}
