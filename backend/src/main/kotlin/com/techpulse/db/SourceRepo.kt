package com.techpulse.db

import com.techpulse.domain.SourceRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Duration
import java.time.Instant

@Serializable
data class CompanyDef(val slug: String, val name: String, val website: String? = null, val enabled: Boolean = true)

@Serializable
data class SourceDef(
    val slug: String,
    val name: String,
    val company: String? = null,
    val category: String,
    val kind: String,
    val url: String,
    val config: JsonObject = JsonObject(emptyMap()),
    val fetchIntervalMinutes: Int = 60,
    val trustLevel: Int = 3,
    val enabled: Boolean = true,
)

@Serializable
data class SourceRegistry(val companies: List<CompanyDef>, val sources: List<SourceDef>)

object SourceRepo {
    private const val SELECT = """
        SELECT s.*, c.name AS company_name, c.slug AS company_slug
        FROM sources s LEFT JOIN companies c ON c.id = s.company_id
    """

    private fun map(r: Row) = SourceRecord(
        id = r.long("id"),
        slug = r.str("slug"),
        name = r.str("name"),
        companyId = r.longN("company_id"),
        companyName = r.strN("company_name"),
        companySlug = r.strN("company_slug"),
        category = r.str("category"),
        kind = r.str("kind"),
        url = r.str("url"),
        config = DbJson.parseToJsonElement(r.str("config")).jsonObject,
        fetchIntervalMinutes = r.int("fetch_interval_minutes"),
        trustLevel = r.int("trust_level"),
        enabled = r.bool("enabled"),
        etag = r.strN("etag"),
        lastModified = r.strN("last_modified"),
        cursor = r.strN("cursor")?.let { DbJson.parseToJsonElement(it).jsonObject },
        lastFetchedAt = r.instantN("last_fetched_at"),
        lastSuccessAt = r.instantN("last_success_at"),
        nextFetchAt = r.instant("next_fetch_at"),
        consecutiveFailures = r.int("consecutive_failures"),
        health = r.str("health"),
        lastError = r.strN("last_error"),
        createdAt = r.instant("created_at"),
    )

    fun all(tx: Tx): List<SourceRecord> = tx.list("$SELECT ORDER BY s.slug", map = ::map)

    fun byId(tx: Tx, id: Long): SourceRecord? = tx.one("$SELECT WHERE s.id = ?", id, map = ::map)

    fun bySlug(tx: Tx, slug: String): SourceRecord? = tx.one("$SELECT WHERE s.slug = ?", slug, map = ::map)

    /**
     * Atomically lease the next due source. FOR UPDATE SKIP LOCKED plus the lease columns guarantee that
     * concurrent scheduler instances never collect the same source at the same time.
     */
    fun claimNextDue(tx: Tx, owner: String, leaseSeconds: Int): Long? = tx.long(
        """
        UPDATE sources SET lease_owner = ?, lease_until = now() + make_interval(secs => ?)
        WHERE id = (
            SELECT id FROM sources
            WHERE enabled AND next_fetch_at <= now() AND (lease_until IS NULL OR lease_until < now())
            ORDER BY next_fetch_at
            LIMIT 1
            FOR UPDATE SKIP LOCKED
        )
        RETURNING id
        """.trimIndent(),
        owner, leaseSeconds.toDouble(),
    )

    /** Lease a specific source regardless of its schedule (admin "run now"). */
    fun claimById(tx: Tx, id: Long, owner: String, leaseSeconds: Int): Boolean = tx.exec(
        """
        UPDATE sources SET lease_owner = ?, lease_until = now() + make_interval(secs => ?)
        WHERE id = ? AND (lease_until IS NULL OR lease_until < now())
        """.trimIndent(),
        owner, leaseSeconds.toDouble(), id,
    ) == 1

    fun recordSuccess(
        tx: Tx, id: Long, owner: String, etag: String?, lastModified: String?, cursor: JsonObject?, nextFetchAt: Instant,
    ) {
        tx.exec(
            """
            UPDATE sources SET etag = COALESCE(?, etag), last_modified = COALESCE(?, last_modified),
                cursor = COALESCE(?, cursor), last_fetched_at = now(), last_success_at = now(),
                next_fetch_at = ?, consecutive_failures = 0, health = 'healthy', last_error = NULL,
                lease_owner = NULL, lease_until = NULL, updated_at = now()
            WHERE id = ? AND lease_owner = ?
            """.trimIndent(),
            etag, lastModified, cursor?.let { Jsonb(it.toString()) }, nextFetchAt, id, owner,
        )
    }

    fun recordFailure(tx: Tx, id: Long, owner: String, error: String, nextFetchAt: Instant) {
        tx.exec(
            """
            UPDATE sources SET last_fetched_at = now(), next_fetch_at = ?,
                consecutive_failures = consecutive_failures + 1,
                health = CASE WHEN consecutive_failures + 1 >= 5 THEN 'failing' ELSE 'degraded' END,
                last_error = ?, lease_owner = NULL, lease_until = NULL, updated_at = now()
            WHERE id = ? AND lease_owner = ?
            """.trimIndent(),
            nextFetchAt, error.take(2000), id, owner,
        )
    }

    fun logFetch(
        tx: Tx, sourceId: Long, startedAt: Instant, finishedAt: Instant, status: String, httpStatus: Int?,
        seen: Int, new: Int, error: String?,
    ) {
        tx.exec(
            """
            INSERT INTO fetch_logs (source_id, started_at, finished_at, status, http_status, items_seen, items_new, error, duration_ms)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            sourceId, startedAt, finishedAt, status, httpStatus, seen, new, error?.take(2000),
            Duration.between(startedAt, finishedAt).toMillis().toInt(),
        )
    }

    fun fetchLogs(tx: Tx, sourceId: Long, limit: Int): List<Map<String, Any?>> = tx.list(
        "SELECT * FROM fetch_logs WHERE source_id = ? ORDER BY started_at DESC LIMIT ?", sourceId, limit,
    ) { r ->
        mapOf(
            "startedAt" to r.instant("started_at").toString(),
            "status" to r.str("status"),
            "httpStatus" to r.intN("http_status"),
            "itemsSeen" to r.int("items_seen"),
            "itemsNew" to r.int("items_new"),
            "error" to r.strN("error"),
            "durationMs" to r.int("duration_ms"),
        )
    }

    fun upsertCompany(tx: Tx, c: CompanyDef): Long = tx.insertId(
        """
        INSERT INTO companies (slug, name, website, enabled) VALUES (?, ?, ?, ?)
        ON CONFLICT (slug) DO UPDATE SET name = EXCLUDED.name, website = EXCLUDED.website, enabled = EXCLUDED.enabled
        RETURNING id
        """.trimIndent(),
        c.slug, c.name, c.website, c.enabled,
    )!!

    fun companyIdBySlug(tx: Tx, slug: String): Long? = tx.long("SELECT id FROM companies WHERE slug = ?", slug)

    /** Insert or update a source definition. Runtime state (etag, health, schedule) is preserved. */
    fun upsertSource(tx: Tx, d: SourceDef): Long {
        val companyId = d.company?.let { companyIdBySlug(tx, it) ?: error("unknown company '${d.company}' for source ${d.slug}") }
        return tx.insertId(
            """
            INSERT INTO sources (slug, name, company_id, category, kind, url, config, fetch_interval_minutes, trust_level, enabled)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (slug) DO UPDATE SET name = EXCLUDED.name, company_id = EXCLUDED.company_id,
                category = EXCLUDED.category, kind = EXCLUDED.kind, url = EXCLUDED.url, config = EXCLUDED.config,
                fetch_interval_minutes = EXCLUDED.fetch_interval_minutes, trust_level = EXCLUDED.trust_level,
                enabled = EXCLUDED.enabled, updated_at = now()
            RETURNING id
            """.trimIndent(),
            d.slug, d.name, companyId, d.category, d.kind, d.url, Jsonb(d.config.toString()),
            d.fetchIntervalMinutes, d.trustLevel, d.enabled,
        )!!
    }

    fun setEnabled(tx: Tx, id: Long, enabled: Boolean): Boolean =
        tx.exec("UPDATE sources SET enabled = ?, updated_at = now() WHERE id = ?", enabled, id) == 1

    fun delete(tx: Tx, id: Long): Boolean = tx.exec("DELETE FROM sources WHERE id = ?", id) == 1

    fun companies(tx: Tx): List<CompanyDef> =
        tx.list("SELECT slug, name, website, enabled FROM companies ORDER BY name") { r ->
            CompanyDef(r.str("slug"), r.str("name"), r.strN("website"), r.bool("enabled"))
        }

    fun categorySlugs(tx: Tx): Set<String> = tx.list("SELECT slug FROM categories") { it.str("slug") }.toSet()

    fun categories(tx: Tx): List<Pair<String, String>> =
        tx.list("SELECT slug, name FROM categories ORDER BY sort_order") { it.str("slug") to it.str("name") }
}
