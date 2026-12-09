package com.techpulse.collect

import com.techpulse.db.Db
import com.techpulse.db.DbJson
import com.techpulse.db.Jsonb
import com.techpulse.db.SourceRepo
import com.techpulse.db.Tx
import com.techpulse.domain.CollectedItem
import com.techpulse.domain.SourceRecord
import com.techpulse.net.HttpStatusException
import com.techpulse.pipeline.Text
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class CollectOutcome(val sourceSlug: String, val ok: Boolean, val seen: Int, val new: Int, val error: String? = null)

/**
 * Runs adapters for due sources. Each source is leased, collected and recorded independently:
 * one failing source never affects the others.
 */
class Collector(
    private val db: Db,
    private val adapters: AdapterRegistry,
    private val owner: String,
    private val leaseSeconds: Int = 300,
    private val parallelism: Int = 4,
    private val maxItemAgeDays: Int = 14,
) {
    private val log = LoggerFactory.getLogger(Collector::class.java)

    fun runDue(maxSources: Int): List<CollectOutcome> {
        val claimed = mutableListOf<Long>()
        repeat(maxSources) {
            val id = db.tx { SourceRepo.claimNextDue(this, owner, leaseSeconds) } ?: return@repeat
            claimed += id
        }
        if (claimed.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(min(parallelism, claimed.size).coerceAtLeast(1))
        try {
            val futures = claimed.map { id -> pool.submit(Callable { collectLeased(id) }) }
            return futures.map { it.get(leaseSeconds.toLong(), TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    /** Admin "run now". Returns null if the source is currently leased by someone else. */
    fun runOne(sourceId: Long): CollectOutcome? {
        if (!db.tx { SourceRepo.claimById(this, sourceId, owner, leaseSeconds) }) return null
        return collectLeased(sourceId)
    }

    private fun collectLeased(sourceId: Long): CollectOutcome {
        val started = Instant.now()
        val source = db.tx { SourceRepo.byId(this, sourceId) } ?: return CollectOutcome("#$sourceId", false, 0, 0, "source vanished")
        try {
            val adapter = adapters.get(source.kind) ?: error("no adapter for kind '${source.kind}'")
            val result = adapter.fetch(source)
            val filtered = applyFilters(source, result.items)
            val newCount = db.tx {
                val inserted = insertRawItems(this, source, filtered)
                // An empty listing is more likely an API hiccup than every job closing at once.
                if (result.completeSnapshot && !result.notModified && result.items.isNotEmpty()) reconcileJobs(this, source.id, result.items.map { it.externalId })
                SourceRepo.recordSuccess(this, source.id, owner, result.etag, result.lastModified, result.cursor, nextFetch(source, 0))
                SourceRepo.logFetch(
                    this, source.id, started, Instant.now(), if (result.notModified) "not_modified" else "success",
                    result.httpStatus, result.items.size, inserted, null,
                )
                inserted
            }
            log.info("collected source={} seen={} new={} notModified={}", source.slug, result.items.size, newCount, result.notModified)
            return CollectOutcome(source.slug, true, result.items.size, newCount)
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            val msg = "${t.javaClass.simpleName}: ${t.message}".take(1000)
            log.warn("collect failed source={} error={}", source.slug, msg)
            runCatching {
                db.tx {
                    val status = (t as? HttpStatusException)?.status
                    SourceRepo.recordFailure(this, source.id, owner, msg, nextFetch(source, source.consecutiveFailures + 1, t))
                    SourceRepo.logFetch(this, source.id, started, Instant.now(), "error", status, 0, 0, msg)
                }
            }.onFailure { log.error("could not record failure for {}", source.slug, it) }
            return CollectOutcome(source.slug, false, 0, 0, msg)
        }
    }

    /** Exponential backoff on failure: interval * 2^failures, capped at 24h; honors Retry-After. */
    private fun nextFetch(source: SourceRecord, failures: Int, error: Throwable? = null): Instant {
        val base = Duration.ofMinutes(source.fetchIntervalMinutes.toLong())
        if (failures == 0) return Instant.now().plus(base)
        val backoff = base.multipliedBy(1L shl min(failures, 6)).coerceAtMost(Duration.ofHours(24))
        val retryAfter = (error as? HttpStatusException)?.retryAfterSeconds?.let { Duration.ofSeconds(it) }
        return Instant.now().plus(maxOf(backoff, retryAfter ?: Duration.ZERO))
    }

    /** Cheap, deterministic filtering before anything is stored or sent to AI. */
    internal fun applyFilters(source: SourceRecord, items: List<CollectedItem>): List<CollectedItem> {
        val cfg = source.config
        val include = cfg["include_keywords"]?.jsonArray?.mapNotNull { it.str() }.orEmpty()
        val exclude = cfg["exclude_keywords"]?.jsonArray?.mapNotNull { it.str() }.orEmpty()
        val maxItems = cfg["max_items_per_fetch"]?.jsonPrimitive?.intOrNull ?: 100
        val applyKeywordsToJobs = cfg["filter_jobs"]?.jsonPrimitive?.booleanOrNull ?: false
        val oldest = Instant.now().minus(Duration.ofDays(maxItemAgeDays.toLong()))

        return items.asSequence()
            .filter { it.title.isNotBlank() }
            .filter { it.kind == "job" || it.publishedAt == null || it.publishedAt.isAfter(oldest) }
            .filter { item ->
                if (item.kind == "job" && !applyKeywordsToJobs) return@filter true
                val text = item.title + "\n" + (item.content ?: "").take(3000)
                (include.isEmpty() || include.any { Text.containsWord(text, it) }) && exclude.none { Text.containsWord(text, it) }
            }
            .let { seq -> if (items.firstOrNull()?.kind == "job") seq else seq.take(maxItems) }
            .toList()
    }

    private fun insertRawItems(tx: Tx, source: SourceRecord, items: List<CollectedItem>): Int {
        if (items.isEmpty()) return 0
        val rows = items.map { it ->
            listOf(
                source.id, it.externalId, it.kind, it.url, it.title, it.content, it.author, it.publishedAt,
                it.job?.let { j -> Jsonb(DbJson.encodeToString(j)) }, Text.contentHash(it.title, it.content),
            )
        }
        val counts = tx.batch(
            """
            INSERT INTO raw_items (source_id, external_id, kind, url, title, content, author, published_at, payload, content_hash)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (source_id, external_id) DO NOTHING
            """.trimIndent(),
            rows,
        )
        return counts.count { it > 0 }
    }

    /** Marks jobs missing from a complete listing as closed, and reopens ones that reappear. */
    private fun reconcileJobs(tx: Tx, sourceId: Long, currentIds: List<String>) {
        val ids = currentIds.toTypedArray()
        tx.exec(
            "UPDATE jobs SET last_seen_at = now(), status = 'open', closed_at = NULL WHERE source_id = ? AND official_job_id = ANY(?)",
            sourceId, ids,
        )
        val closedItems = tx.list(
            """
            UPDATE jobs SET status = 'closed', closed_at = now()
            WHERE source_id = ? AND status = 'open' AND NOT (official_job_id = ANY(?))
            RETURNING item_id
            """.trimIndent(),
            sourceId, ids,
        ) { it.long("item_id") }
        if (closedItems.isNotEmpty()) {
            // Bump the sync cursor so clients learn that these openings closed.
            tx.exec(
                "UPDATE notifications SET change_seq = nextval('notification_change_seq') WHERE item_id = ANY(?)",
                closedItems.toTypedArray(),
            )
            log.info("closed {} job(s) for source {}", closedItems.size, sourceId)
        }
    }
}
