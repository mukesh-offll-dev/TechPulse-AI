package com.techpulse

import com.techpulse.ai.AiRouter
import com.techpulse.collect.AdapterRegistry
import com.techpulse.collect.AshbyAdapter
import com.techpulse.collect.CisaKevAdapter
import com.techpulse.collect.GithubReleasesAdapter
import com.techpulse.collect.GreenhouseAdapter
import com.techpulse.collect.LeverAdapter
import com.techpulse.collect.RssAdapter
import com.techpulse.collect.WebPageMonitorAdapter
import com.techpulse.net.HttpFetcher

/**
 * Manual smoke test against the REAL internet: collects every source in the bundled registry into an
 * embedded PostgreSQL and runs the pipeline without AI. Run with: ./gradlew liveSmoke
 * Not part of `test` because it depends on third-party availability.
 */
fun main() {
    val db = TestDb.reset()
    val cfg = testConfig(mapOf("HTTP_ALLOW_PRIVATE_NETWORKS" to "false", "GITHUB_TOKEN" to (System.getenv("GITHUB_TOKEN") ?: "")))
    val fetcher = HttpFetcher(cfg.http)
    val adapters = AdapterRegistry(
        listOf(
            RssAdapter(fetcher), GithubReleasesAdapter(fetcher, cfg.github.token), CisaKevAdapter(fetcher), GreenhouseAdapter(fetcher),
            LeverAdapter(fetcher), AshbyAdapter(fetcher), WebPageMonitorAdapter(fetcher, cfg.http.userAgent),
        ),
    )
    val ctx = AppContext(cfg, db, adapters, AiRouter(cfg.ai, emptyList(), db), null, FakeVerifier(), "smoke")
    seedSources(db, null)
    seedUser(db)

    val outcomes = ctx.collector.runDue(100).sortedBy { it.sourceSlug }
    outcomes.forEach { println("%-28s %-5s seen=%-4d new=%-4d %s".format(it.sourceSlug, if (it.ok) "OK" else "FAIL", it.seen, it.new, it.error ?: "")) }
    val stats = ctx.processor.runOnce(maxBatches = 200)
    println("pipeline: $stats")
    db.tx {
        println("items by category: " + list("SELECT category, COUNT(*) c FROM items GROUP BY 1 ORDER BY 2 DESC") { "${it.str("category")}=${it.int("c")}" })
        println("jobs: " + long("SELECT COUNT(*) FROM jobs") + ", notifications: " + long("SELECT COUNT(*) FROM notifications"))
        println("sample notifications:")
        list("SELECT priority, relevance, category, title FROM notifications ORDER BY relevance DESC LIMIT 12") {
            "  [${it.str("priority")}/${it.int("relevance")}] ${it.str("category")}: ${it.str("title").take(90)}"
        }.forEach(::println)
    }
    val failed = outcomes.count { !it.ok }
    println("sources ok=${outcomes.size - failed} failed=$failed")
    System.exit(0)
}
