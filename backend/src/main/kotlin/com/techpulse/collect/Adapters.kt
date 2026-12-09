package com.techpulse.collect

import com.rometools.rome.io.SyndFeedInput
import com.rometools.rome.io.XmlReader
import com.techpulse.domain.CollectedItem
import com.techpulse.domain.ItemKind
import com.techpulse.domain.JobPayload
import com.techpulse.domain.SourceRecord
import com.techpulse.net.FetchRequest
import com.techpulse.net.FetchResult
import com.techpulse.net.HttpFetcher
import com.techpulse.pipeline.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

data class AdapterResult(
    val items: List<CollectedItem>,
    val notModified: Boolean = false,
    val httpStatus: Int? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val cursor: JsonObject? = null,
    /** True when [items] is the complete current listing (job boards): missing jobs are closed. */
    val completeSnapshot: Boolean = false,
)

/** A source adapter turns one configured source into normalized [CollectedItem]s. Adapters never touch the DB. */
interface SourceAdapter {
    val kind: String
    fun fetch(source: SourceRecord): AdapterResult
}

private val LenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.s(key: String): String? = this[key].str()
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun parseInstant(s: String?): Instant? {
    if (s.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(s) }.getOrNull()
        ?: runCatching { LocalDate.parse(s.take(10)).atStartOfDay().toInstant(ZoneOffset.UTC) }.getOrNull()
}

private const val MB = 1024L * 1024L

private fun ok(
    fetcher: HttpFetcher, source: SourceRecord, url: String = source.url, accept: String,
    headers: Map<String, String> = emptyMap(), defaultMaxMb: Long? = null,
): FetchResult {
    val maxMb = source.config["max_body_mb"]?.jsonPrimitive?.longOrNull ?: defaultMaxMb
    return fetcher.fetch(FetchRequest(url, source.etag, source.lastModified, headers, accept, maxMb?.coerceIn(1, 64)?.times(MB)))
}

/** Job boards return every opening with descriptions in one document; allow larger bodies. */
private const val JOB_BOARD_MAX_MB = 32L

/** RSS 0.9x/1.0/2.0 and Atom feeds (ROME; DOCTYPEs are rejected which prevents XXE). */
class RssAdapter(private val fetcher: HttpFetcher) : SourceAdapter {
    override val kind = "rss"

    override fun fetch(source: SourceRecord): AdapterResult {
        return when (val r = ok(fetcher, source, accept = "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5")) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> AdapterResult(parse(r.body), httpStatus = r.status, etag = r.etag, lastModified = r.lastModified)
        }
    }

    fun parse(body: ByteArray): List<CollectedItem> {
        val input = SyndFeedInput().apply { isAllowDoctypes = false }
        val feed = input.build(XmlReader(ByteArrayInputStream(body)))
        return feed.entries.mapNotNull { e ->
            val link = e.link?.takeIf { it.isNotBlank() } ?: e.links.firstOrNull()?.href
            val id = e.uri?.takeIf { it.isNotBlank() } ?: link ?: return@mapNotNull null
            val title = Text.cleanTitle(e.title)
            if (title.isBlank()) return@mapNotNull null
            val html = e.contents.firstOrNull()?.value ?: e.description?.value
            CollectedItem(
                externalId = id.take(500),
                url = link,
                title = title,
                content = Text.htmlToText(html).take(20_000),
                author = e.author?.takeIf { it.isNotBlank() },
                publishedAt = (e.publishedDate ?: e.updatedDate)?.toInstant(),
            )
        }
    }
}

/** GitHub Releases REST API: https://api.github.com/repos/{owner}/{repo}/releases */
class GithubReleasesAdapter(private val fetcher: HttpFetcher, private val token: String?) : SourceAdapter {
    override val kind = "github_releases"

    override fun fetch(source: SourceRecord): AdapterResult {
        val headers = buildMap {
            put("X-GitHub-Api-Version", "2022-11-28")
            token?.let { put("Authorization", "Bearer $it") }
        }
        return when (val r = ok(fetcher, source, accept = "application/vnd.github+json", headers = headers)) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> {
                val includePre = source.config["include_prereleases"]?.jsonPrimitive?.booleanOrNull ?: false
                val repo = Regex("/repos/[^/]+/([^/?]+)").find(source.url)?.groupValues?.get(1)
                AdapterResult(parse(r.text(), includePre, repo), httpStatus = r.status, etag = r.etag, lastModified = r.lastModified)
            }
        }
    }

    fun parse(json: String, includePrereleases: Boolean, repo: String? = null): List<CollectedItem> =
        LenientJson.parseToJsonElement(json).jsonArray.mapNotNull { el ->
            val o = el.jsonObject
            if (o["draft"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            if (!includePrereleases && o["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val id = o["id"].str() ?: return@mapNotNull null
            val name = o.s("name") ?: o.s("tag_name") ?: return@mapNotNull null
            // Release names are often just "v1.2.3": prefix the project so the notification is self-explanatory.
            val title = if (repo != null && !name.contains(repo, ignoreCase = true)) "$repo $name" else name
            CollectedItem(
                externalId = id,
                url = o.s("html_url"),
                title = Text.cleanTitle(title),
                content = Text.clean(o.s("body")).take(20_000),
                author = o.obj("author")?.s("login"),
                publishedAt = parseInstant(o.s("published_at")),
            )
        }
}

/** CISA Known Exploited Vulnerabilities catalog (JSON). */
class CisaKevAdapter(private val fetcher: HttpFetcher) : SourceAdapter {
    override val kind = "cisa_kev"

    override fun fetch(source: SourceRecord): AdapterResult {
        return when (val r = ok(fetcher, source, accept = "application/json")) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> {
                val days = source.config["recent_days"]?.jsonPrimitive?.longOrNull ?: 14
                AdapterResult(parse(r.text(), Instant.now().minusSeconds(days * 86_400)), httpStatus = r.status, etag = r.etag, lastModified = r.lastModified)
            }
        }
    }

    fun parse(json: String, since: Instant): List<CollectedItem> {
        val root = LenientJson.parseToJsonElement(json).jsonObject
        return root.arr("vulnerabilities").orEmpty().mapNotNull { el ->
            val v = el.jsonObject
            val cve = v.s("cveID") ?: return@mapNotNull null
            val added = parseInstant(v.s("dateAdded"))
            if (added != null && added < since) return@mapNotNull null
            val content = buildString {
                appendLine("${v.s("vendorProject") ?: ""} ${v.s("product") ?: ""}".trim())
                v.s("shortDescription")?.let { appendLine(it) }
                v.s("requiredAction")?.let { appendLine("Required action: $it") }
                v.s("dueDate")?.let { appendLine("Federal remediation due date: $it") }
                v.s("knownRansomwareCampaignUse")?.let { appendLine("Known ransomware use: $it") }
            }
            CollectedItem(
                externalId = cve,
                url = "https://nvd.nist.gov/vuln/detail/$cve",
                title = Text.cleanTitle("$cve: ${v.s("vulnerabilityName") ?: "Known exploited vulnerability"}"),
                content = content.trim(),
                publishedAt = added,
            )
        }
    }
}

/** Shared helpers for official job-board APIs. */
internal object JobText {
    fun workModeFrom(vararg hints: String?): String? {
        val t = hints.filterNotNull().joinToString(" ").lowercase()
        return when {
            t.contains("hybrid") -> "hybrid"
            t.contains("remote") -> "remote"
            t.contains("on-site") || t.contains("onsite") || t.contains("on site") || t.contains("in office") || t.contains("in-office") -> "onsite"
            else -> null
        }
    }
}

/** Greenhouse Job Board API: https://boards-api.greenhouse.io/v1/boards/{board}/jobs?content=true */
class GreenhouseAdapter(private val fetcher: HttpFetcher) : SourceAdapter {
    override val kind = "greenhouse"

    override fun fetch(source: SourceRecord): AdapterResult {
        val url = if (source.url.contains("content=")) source.url else source.url + (if ('?' in source.url) "&" else "?") + "content=true"
        return when (val r = ok(fetcher, source, url = url, accept = "application/json", defaultMaxMb = JOB_BOARD_MAX_MB)) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> AdapterResult(parse(r.text(), source.companyName), httpStatus = r.status, etag = r.etag, completeSnapshot = true)
        }
    }

    fun parse(json: String, company: String?): List<CollectedItem> =
        LenientJson.parseToJsonElement(json).jsonObject.arr("jobs").orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"].str() ?: return@mapNotNull null
            val title = Text.cleanTitle(o.s("title") ?: return@mapNotNull null)
            val location = o.obj("location")?.s("name")
            val locationType = o.arr("metadata").orEmpty().map { it.jsonObject }
                .firstOrNull { it.s("name")?.contains("location type", ignoreCase = true) == true || it.s("name")?.contains("workplace", ignoreCase = true) == true }
                ?.let { m -> m["value"].str() ?: (m["value"] as? JsonArray)?.joinToString(" ") { it.str() ?: "" } }
            val url = o.s("absolute_url")
            CollectedItem(
                externalId = id,
                url = url,
                title = title,
                content = Text.htmlToText(o.s("content")).take(20_000),
                publishedAt = parseInstant(o.s("first_published")) ?: parseInstant(o.s("updated_at")),
                kind = ItemKind.JOB,
                job = JobPayload(
                    officialJobId = id,
                    title = title,
                    company = o.s("company_name") ?: company,
                    location = location,
                    workMode = JobText.workModeFrom(locationType, location),
                    department = o.arr("departments")?.firstOrNull()?.jsonObject?.s("name"),
                    applyUrl = url,
                    postedAt = o.s("first_published"),
                ),
            )
        }
}

/** Lever Postings API: https://api.lever.co/v0/postings/{company}?mode=json */
class LeverAdapter(private val fetcher: HttpFetcher) : SourceAdapter {
    override val kind = "lever"

    override fun fetch(source: SourceRecord): AdapterResult {
        val url = if (source.url.contains("mode=json")) source.url else source.url + (if ('?' in source.url) "&" else "?") + "mode=json"
        return when (val r = ok(fetcher, source, url = url, accept = "application/json", defaultMaxMb = JOB_BOARD_MAX_MB)) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> AdapterResult(parse(r.text(), source.companyName), httpStatus = r.status, etag = r.etag, completeSnapshot = true)
        }
    }

    fun parse(json: String, company: String?): List<CollectedItem> =
        LenientJson.parseToJsonElement(json).jsonArray.mapNotNull { el ->
            val o = el.jsonObject
            val id = o.s("id") ?: return@mapNotNull null
            val title = Text.cleanTitle(o.s("text") ?: return@mapNotNull null)
            val cats = o.obj("categories")
            val location = cats?.s("location")
                ?: cats?.arr("allLocations")?.mapNotNull { it.str() }?.joinToString(" | ")
            val lists = o.arr("lists").orEmpty().joinToString("\n") { l ->
                val lo = l.jsonObject
                (lo.s("text") ?: "") + "\n" + Text.htmlToText(lo.s("content"))
            }
            val description = listOfNotNull(o.s("descriptionPlain"), lists, o.s("additionalPlain")).joinToString("\n\n")
            val created = o["createdAt"]?.jsonPrimitive?.longOrNull?.let { Instant.ofEpochMilli(it) }
            CollectedItem(
                externalId = id,
                url = o.s("hostedUrl"),
                title = title,
                content = Text.clean(description).take(20_000),
                publishedAt = created,
                kind = ItemKind.JOB,
                job = JobPayload(
                    officialJobId = id,
                    title = title,
                    company = company,
                    location = location,
                    workMode = JobText.workModeFrom(o.s("workplaceType"), location),
                    employmentType = cats?.s("commitment"),
                    department = cats?.s("department") ?: cats?.s("team"),
                    applyUrl = o.s("applyUrl") ?: o.s("hostedUrl"),
                    postedAt = created?.toString(),
                ),
            )
        }
}

/** Ashby public Job Postings API: https://api.ashbyhq.com/posting-api/job-board/{org} */
class AshbyAdapter(private val fetcher: HttpFetcher) : SourceAdapter {
    override val kind = "ashby"

    override fun fetch(source: SourceRecord): AdapterResult {
        return when (val r = ok(fetcher, source, accept = "application/json", defaultMaxMb = JOB_BOARD_MAX_MB)) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> AdapterResult(parse(r.text(), source.companyName), httpStatus = r.status, etag = r.etag, completeSnapshot = true)
        }
    }

    fun parse(json: String, company: String?): List<CollectedItem> =
        LenientJson.parseToJsonElement(json).jsonObject.arr("jobs").orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            if (o["isListed"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
            val id = o.s("id") ?: return@mapNotNull null
            val title = Text.cleanTitle(o.s("title") ?: return@mapNotNull null)
            val secondary = o.arr("secondaryLocations").orEmpty().mapNotNull { (it as? JsonObject)?.s("location") }
            val location = (listOfNotNull(o.s("location")) + secondary).joinToString(" | ").ifBlank { null }
            val workplace = o.s("workplaceType")
            val remoteFlag = o["isRemote"]?.jsonPrimitive?.booleanOrNull
            val workMode = when (workplace?.lowercase()) {
                "remote" -> "remote"
                "hybrid" -> "hybrid"
                "onsite", "on-site" -> "onsite"
                else -> if (remoteFlag == true) "remote" else JobText.workModeFrom(location)
            }
            val url = o.s("jobUrl")
            CollectedItem(
                externalId = id,
                url = url,
                title = title,
                content = (o.s("descriptionPlain") ?: Text.htmlToText(o.s("descriptionHtml"))).take(20_000),
                publishedAt = parseInstant(o.s("publishedAt")),
                kind = ItemKind.JOB,
                job = JobPayload(
                    officialJobId = id,
                    title = title,
                    company = company,
                    location = location,
                    workMode = workMode,
                    employmentType = o.s("employmentType"),
                    department = o.s("department") ?: o.s("team"),
                    applyUrl = o.s("applyUrl") ?: url,
                    postedAt = o.s("publishedAt"),
                ),
            )
        }
}

/**
 * Monitors a permitted public web page for changes. Honors robots.txt, never authenticates and
 * never attempts to bypass anti-bot measures. The first fetch only records a baseline.
 * config: { "selector": "main" }
 */
class WebPageMonitorAdapter(private val fetcher: HttpFetcher, private val userAgent: String) : SourceAdapter {
    override val kind = "web_page"

    override fun fetch(source: SourceRecord): AdapterResult {
        if (!RobotsTxt.isAllowed(fetcher, source.url, userAgent)) {
            throw IllegalStateException("robots.txt disallows ${source.url}")
        }
        return when (val r = ok(fetcher, source, accept = "text/html")) {
            is FetchResult.NotModified -> AdapterResult(emptyList(), notModified = true, httpStatus = 304)
            is FetchResult.Ok -> {
                val selector = source.config["selector"].str() ?: "body"
                val doc = Jsoup.parse(r.text(), r.finalUrl)
                val region = doc.select(selector).firstOrNull() ?: doc.body()
                val text = Text.htmlToText(region.html())
                val hash = Text.sha256(text)
                val previous = source.cursor?.s("hash")
                val items = if (previous != null && previous != hash) {
                    listOf(
                        CollectedItem(
                            externalId = "page:$hash",
                            url = source.url,
                            title = Text.cleanTitle("${source.name} was updated"),
                            content = text.take(20_000),
                            publishedAt = Instant.now(),
                        ),
                    )
                } else emptyList()
                AdapterResult(items, httpStatus = r.status, etag = r.etag, lastModified = r.lastModified, cursor = buildJsonObject { put("hash", hash) })
            }
        }
    }
}

/** Minimal robots.txt evaluation (User-agent groups, Allow/Disallow prefix rules, longest match wins). */
object RobotsTxt {
    fun isAllowed(fetcher: HttpFetcher, pageUrl: String, userAgent: String): Boolean {
        val u = java.net.URI(pageUrl)
        val robotsUrl = "${u.scheme}://${u.authority}/robots.txt"
        val body = try {
            when (val r = fetcher.fetch(FetchRequest(robotsUrl, accept = "text/plain"))) {
                is FetchResult.Ok -> r.text()
                else -> return true
            }
        } catch (e: com.techpulse.net.HttpStatusException) {
            // 4xx: no robots file -> allowed. 5xx: treat as disallowed (RFC 9309).
            return e.status in 400..499
        }
        return evaluate(body, u.rawPath.ifEmpty { "/" }, userAgent)
    }

    fun evaluate(robots: String, path: String, userAgent: String): Boolean {
        val token = userAgent.substringBefore('/').lowercase()
        data class Group(val agents: MutableList<String> = mutableListOf(), val rules: MutableList<Pair<Boolean, String>> = mutableListOf())
        val groups = mutableListOf<Group>()
        var current: Group? = null
        var lastWasAgent = false
        robots.lineSequence().map { it.substringBefore('#').trim() }.filter { it.contains(':') }.forEach { line ->
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':').trim()
            when (key) {
                "user-agent" -> {
                    if (current == null || !lastWasAgent) current = Group().also { groups += it }
                    current!!.agents += value.lowercase()
                    lastWasAgent = true
                }
                "allow", "disallow" -> {
                    current?.rules?.add((key == "allow") to value)
                    lastWasAgent = false
                }
                else -> lastWasAgent = false
            }
        }
        val group = groups.firstOrNull { g -> g.agents.any { it != "*" && token.contains(it) } }
            ?: groups.firstOrNull { "*" in it.agents }
            ?: return true
        val match = group.rules.filter { (_, p) -> p.isNotEmpty() && path.startsWith(p.removeSuffix("*")) }
            .maxByOrNull { it.second.length } ?: return true
        return match.first
    }
}

class AdapterRegistry(adapters: List<SourceAdapter>) {
    private val byKind = adapters.associateBy { it.kind }
    fun get(kind: String): SourceAdapter? = byKind[kind]
    val kinds: Set<String> get() = byKind.keys
}
