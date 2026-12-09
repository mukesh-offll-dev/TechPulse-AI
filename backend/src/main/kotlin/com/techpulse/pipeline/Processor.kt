package com.techpulse.pipeline

import com.techpulse.ai.AiRouter
import com.techpulse.ai.ExtractiveSummarizer
import com.techpulse.ai.Summary
import com.techpulse.ai.SummaryInput
import com.techpulse.config.PipelineConfig
import com.techpulse.db.Db
import com.techpulse.db.DbJson
import com.techpulse.db.SourceRepo
import com.techpulse.db.Tx
import com.techpulse.db.UserRepo
import com.techpulse.db.jsonbOf
import com.techpulse.domain.Categories
import com.techpulse.domain.ItemKind
import com.techpulse.domain.ItemRecord
import com.techpulse.domain.JobPayload
import com.techpulse.domain.Preferences
import com.techpulse.domain.RawItem
import com.techpulse.domain.SourceRecord
import com.techpulse.domain.User
import com.techpulse.jobs.JobExtractor
import com.techpulse.jobs.JobFacts
import com.techpulse.jobs.JobMatcher
import com.techpulse.notify.NotificationPlanner
import com.techpulse.notify.PlanContext
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant

data class ProcessStats(
    var processed: Int = 0, var duplicates: Int = 0, var rejected: Int = 0, var failed: Int = 0,
    var aiSummaries: Int = 0, var fallbackSummaries: Int = 0, var notifications: Int = 0,
)

sealed interface DedupDecision {
    data object Unique : DedupDecision
    data class Duplicate(val itemId: Long, val reason: String) : DedupDecision
    data class Cluster(val clusterId: Long) : DedupDecision
}

/**
 * Normalize -> Validate -> Deduplicate -> Classify -> Summarize -> Score -> Persist -> Queue notifications.
 * Cheap deterministic steps run first; AI is only invoked for items that at least one user could receive.
 */
class Processor(
    private val db: Db,
    private val ai: AiRouter,
    private val planner: NotificationPlanner,
    private val cfg: PipelineConfig,
    private val clock: () -> Instant = Instant::now,
) {
    private val log = LoggerFactory.getLogger(Processor::class.java)

    fun runOnce(maxBatches: Int = 10): ProcessStats {
        ai.resetCycle()
        val stats = ProcessStats()
        val users = db.tx { UserRepo.activeUsersWithPrefs(this) }
        val sources = HashMap<Long, SourceRecord?>()
        repeat(maxBatches) {
            val batch = db.tx { claim(this, cfg.batchSize) }
            if (batch.isEmpty()) return stats
            for (raw in batch) {
                val source = sources.getOrPut(raw.sourceId) { db.tx { SourceRepo.byId(this, raw.sourceId) } }
                if (source == null) { markStatus(raw.id, "rejected", "source deleted"); stats.rejected++; continue }
                try {
                    process(raw, source, users, stats)
                } catch (e: Exception) {
                    log.error("processing raw item {} failed", raw.id, e)
                    val terminal = raw.attempts >= 3
                    markStatus(raw.id, if (terminal) "failed" else "pending", "${e.javaClass.simpleName}: ${e.message}")
                    if (terminal) stats.failed++
                }
            }
        }
        return stats
    }

    private fun claim(tx: Tx, limit: Int): List<RawItem> = tx.list(
        """
        UPDATE raw_items SET lease_until = now() + interval '10 minutes', attempts = attempts + 1
        WHERE id IN (
            SELECT id FROM raw_items WHERE status = 'pending' AND (lease_until IS NULL OR lease_until < now())
            ORDER BY fetched_at, id LIMIT ? FOR UPDATE SKIP LOCKED
        )
        RETURNING *
        """.trimIndent(),
        limit,
    ) { r ->
        RawItem(
            r.long("id"), r.long("source_id"), r.str("external_id"), r.str("kind"), r.strN("url"), r.str("title"),
            r.strN("content"), r.instantN("published_at"), r.strN("payload"), r.str("content_hash"), r.instant("fetched_at"),
            r.int("attempts"),
        )
    }.sortedBy { it.id }

    private fun markStatus(id: Long, status: String, reason: String?, itemId: Long? = null) = db.tx {
        exec(
            "UPDATE raw_items SET status = ?, status_reason = ?, item_id = COALESCE(?, item_id), lease_until = NULL WHERE id = ?",
            status, reason?.take(500), itemId, id,
        )
    }

    internal fun process(raw: RawItem, source: SourceRecord, users: List<Pair<User, Preferences>>, stats: ProcessStats) {
        val now = clock()

        // 1. Normalize
        val title = Text.cleanTitle(raw.title)
        val content = Text.clean(raw.content)
        val canonical = Text.canonicalUrl(raw.url)
        val publishedAt = raw.publishedAt?.let { if (it.isAfter(now.plus(Duration.ofDays(1)))) now else it }
        val job: JobPayload? = raw.payload?.let { DbJson.decodeFromString<JobPayload>(it) }

        // 2. Validate
        val invalid = when {
            title.length < 3 -> "title too short"
            canonical == null -> "missing or invalid URL"
            raw.kind == ItemKind.JOB && job == null -> "job without structured payload"
            raw.kind != ItemKind.JOB && publishedAt != null && publishedAt.isBefore(now.minus(Duration.ofDays(cfg.maxItemAgeDays.toLong()))) -> "stale"
            else -> null
        }
        if (invalid != null) { markStatus(raw.id, "rejected", invalid); stats.rejected++; return }

        // 3. Deduplicate
        val dedup = db.tx { deduplicate(this, raw, source, title, canonical!!, job) }
        if (dedup is DedupDecision.Duplicate) {
            markStatus(raw.id, "duplicate", dedup.reason, dedup.itemId); stats.duplicates++; return
        }
        val clusterId = (dedup as? DedupDecision.Cluster)?.clusterId

        // 4. Classify (deterministic) + job facts
        val facts: JobFacts? = job?.let { JobExtractor.extract(it, content) }
        val category = classify(source, title, content, facts)

        // 5. Cheap relevance gate, then summarize
        val input = SummaryInput(
            kind = raw.kind, title = title, content = content, sourceName = source.name,
            company = facts?.company ?: source.companyName, defaultCategory = category, publishedAt = publishedAt?.toString(),
        )
        val jobMatches: Map<Long, Int> = if (facts != null) {
            users.mapNotNull { (u, p) ->
                if (category !in p.categories) return@mapNotNull null
                JobMatcher.match(facts, p.jobs, source.companySlug, content).takeIf { it.matched }?.let { u.id to it.score }
            }.toMap()
        } else emptyMap()
        val anyoneInterested = if (facts != null) jobMatches.isNotEmpty() else users.any { (_, p) ->
            category in p.categories && (source.companySlug == null || source.companySlug !in p.mutedCompanies)
        }
        val maxAge = if (facts != null) Duration.ofDays(cfg.jobNotifyMaxAgeDays.toLong()) else Duration.ofHours(cfg.notifyMaxAgeHours.toLong())
        val fresh = publishedAt == null || Duration.between(publishedAt, now) <= maxAge
        val useAi = anyoneInterested && fresh && source.config["use_ai"]?.toString() != "false"

        val summary: Summary = (if (useAi) ai.summarize(input) else null)
            ?.also { stats.aiSummaries++ }
            ?: ExtractiveSummarizer.summarize(input, ExtractiveSummarizer.SKILLS).also { stats.fallbackSummaries++ }

        val finalCategory = if (facts != null) category else summary.category
        val skills = if (facts != null) (facts.requiredSkills + summary.skills).distinctBy { it.lowercase() }.take(12) else summary.skills

        // 6. Persist item (+ job) and queue notifications atomically.
        val planned = db.tx {
            val row = one(
                """
                INSERT INTO items (source_id, kind, title, company, category, summary, highlights, why_it_matters, skills,
                    recommended_action, source_url, canonical_url, content_hash, title_norm, published_at, importance,
                    ai_generated, ai_provider, ai_model, cluster_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id, created_at
                """.trimIndent(),
                source.id, raw.kind, title, facts?.company ?: source.companyName, finalCategory, summary.summary,
                jsonbOf(summary.highlights), summary.whyItMatters, jsonbOf(skills), summary.recommendedAction,
                raw.url, canonical, raw.contentHash, Text.normalizeTitle(title), publishedAt, summary.importance,
                summary.aiGenerated, summary.provider, summary.model, clusterId,
            ) { it.long("id") to it.instant("created_at") }!!
            val itemId = row.first

            if (facts != null) insertJob(this, itemId, source.id, facts, skills)

            val item = ItemRecord(
                itemId, source.id, raw.kind, title, facts?.company ?: source.companyName, finalCategory, summary.summary,
                summary.highlights, summary.whyItMatters, skills, summary.recommendedAction, raw.url!!, publishedAt,
                summary.importance, summary.aiGenerated, clusterId, row.second,
            )
            val ctx = PlanContext(
                item = item,
                companySlug = source.companySlug,
                trustLevel = source.trustLevel,
                substantive = summary.substantive,
                jobMatchScore = if (facts != null) { u, _ -> jobMatches[u.id] } else null,
            )
            val result = planner.plan(this, ctx, users)
            exec("UPDATE raw_items SET status = 'processed', status_reason = NULL, item_id = ?, lease_until = NULL WHERE id = ?", itemId, raw.id)
            result
        }
        stats.processed++
        stats.notifications += planned.size
    }

    private fun classify(source: SourceRecord, title: String, content: String, facts: JobFacts?): String {
        if (facts != null) return if (facts.level == "internship" || facts.graduateProgram) Categories.INTERNSHIPS else Categories.JOBS
        val text = title + " " + content.take(2000)
        return when {
            source.category == Categories.RESEARCH -> Categories.RESEARCH
            Regex("\\bCVE-\\d{4}-\\d{4,}\\b").containsMatchIn(text) || Text.containsWord(title, "vulnerability") || Text.containsWord(title, "zero-day") -> Categories.SECURITY
            Text.containsWord(title, "hackathon") -> Categories.HACKATHONS
            Text.containsWord(title, "certification") || Text.containsWord(title, "certified") -> Categories.CERTIFICATIONS
            else -> source.category
        }
    }

    /** Exact URL, content hash, title similarity (near-duplicate -> duplicate, related -> same cluster). */
    internal fun deduplicate(tx: Tx, raw: RawItem, source: SourceRecord, title: String, canonical: String, job: JobPayload?): DedupDecision {
        tx.long("SELECT id FROM items WHERE canonical_url = ? LIMIT 1", canonical)?.let { return DedupDecision.Duplicate(it, "same url") }
        tx.long("SELECT id FROM items WHERE content_hash = ? LIMIT 1", raw.contentHash)?.let { return DedupDecision.Duplicate(it, "same content") }

        if (job != null) {
            tx.long("SELECT item_id FROM jobs WHERE source_id = ? AND official_job_id = ?", source.id, job.officialJobId)
                ?.let { return DedupDecision.Duplicate(it, "same job id") }
            // Same opening cross-posted: same company, same normalized title and location, still open.
            tx.long(
                """
                SELECT j.item_id FROM jobs j JOIN items i ON i.id = j.item_id
                WHERE j.status = 'open' AND lower(coalesce(j.company, '')) = lower(coalesce(?, ''))
                  AND i.title_norm = ? AND coalesce(j.location, '') = coalesce(?, '') LIMIT 1
                """.trimIndent(),
                job.company, Text.normalizeTitle(title), job.location,
            )?.let { return DedupDecision.Duplicate(it, "same job reposted") }
            return DedupDecision.Unique
        }

        data class Recent(val id: Long, val title: String, val clusterId: Long?, val sourceId: Long)
        val recent = tx.list(
            "SELECT id, title, cluster_id, source_id FROM items WHERE kind = 'update' AND created_at > now() - interval '7 days' ORDER BY id DESC LIMIT 1000",
        ) { Recent(it.long("id"), it.str("title"), it.longN("cluster_id"), it.long("source_id")) }
        var best: Recent? = null
        var bestSim = 0.0
        for (r in recent) {
            val sim = Text.similarity(title, r.title)
            if (sim > bestSim) { bestSim = sim; best = r }
        }
        if (best != null) {
            // Release notes like "v1.2.3" vs "v1.2.4" from the same repo are distinct items, never duplicates.
            val versioned = Regex("\\d+\\.\\d+").containsMatchIn(title)
            if (bestSim >= 0.85 && !(versioned && best.sourceId == source.id)) return DedupDecision.Duplicate(best.id, "similar title (%.2f)".format(bestSim))
            if (bestSim >= 0.55 && best.sourceId != source.id) return DedupDecision.Cluster(best.clusterId ?: best.id)
        }
        return DedupDecision.Unique
    }

    private fun insertJob(tx: Tx, itemId: Long, sourceId: Long, f: JobFacts, skills: List<String>) {
        tx.exec(
            """
            INSERT INTO jobs (item_id, source_id, official_job_id, company, title, location, work_mode, employment_type,
                experience, min_experience_years, level, eligibility, required_skills, deadline, apply_url, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'open')
            ON CONFLICT (source_id, official_job_id) DO NOTHING
            """.trimIndent(),
            itemId, sourceId, f.officialJobId, f.company, f.title, f.location, f.workMode, f.employmentType,
            f.experience, f.minExperienceYears, f.level, f.eligibility, jsonbOf(skills), f.deadline, f.applyUrl,
        )
    }
}
