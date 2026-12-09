package com.techpulse

import com.techpulse.ai.AiCompletion
import com.techpulse.ai.AiProvider
import com.techpulse.ai.AiProviderException
import com.techpulse.ai.AiRouter
import com.techpulse.auth.TokenVerifier
import com.techpulse.auth.VerifiedIdentity
import com.techpulse.collect.AdapterRegistry
import com.techpulse.collect.AshbyAdapter
import com.techpulse.collect.CisaKevAdapter
import com.techpulse.collect.GithubReleasesAdapter
import com.techpulse.collect.GreenhouseAdapter
import com.techpulse.collect.LeverAdapter
import com.techpulse.collect.RssAdapter
import com.techpulse.collect.WebPageMonitorAdapter
import com.techpulse.config.AppConfig
import com.techpulse.db.CompanyDef
import com.techpulse.db.Db
import com.techpulse.db.SourceDef
import com.techpulse.db.SourceRepo
import com.techpulse.db.UserRepo
import com.techpulse.domain.Preferences
import com.techpulse.domain.User
import com.techpulse.net.HttpFetcher
import com.techpulse.notify.PushMessage
import com.techpulse.notify.PushResult
import com.techpulse.notify.PushSender
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.CopyOnWriteArrayList

object TestDb {
    private val pg: EmbeddedPostgres by lazy { EmbeddedPostgres.start() }

    val db: Db by lazy {
        val ds = pg.postgresDatabase
        Db.migrate(ds)
        Db(ds)
    }

    fun reset(): Db {
        db.tx {
            exec(
                """
                TRUNCATE users, user_preferences, devices, companies, sources, fetch_logs, raw_items, items, jobs,
                         notifications, notification_deliveries, delivery_attempts, ai_usage RESTART IDENTITY CASCADE
                """.trimIndent(),
            )
        }
        return db
    }
}

fun testConfig(overrides: Map<String, String> = emptyMap()): AppConfig = AppConfig.fromEnv(
    mapOf(
        "DATABASE_URL" to "jdbc:postgresql://unused/test",
        "HTTP_ALLOW_PRIVATE_NETWORKS" to "true",
        "AI_PROVIDER_ORDER" to "fake1,fake2",
        "RATE_LIMIT_PER_MINUTE" to "1000",
    ) + overrides,
)

fun fixture(name: String): String =
    TestDb::class.java.getResource("/fixtures/$name")?.readText() ?: error("missing fixture $name")

class FakeAiProvider(
    override val name: String,
    private val responder: (String) -> String,
    override val model: String = "fake-model",
) : AiProvider {
    val calls = CopyOnWriteArrayList<String>()
    override val isConfigured = true
    override fun complete(system: String, user: String, schema: JsonObject): AiCompletion {
        calls += user
        return AiCompletion(responder(user), 100, 50)
    }
    override fun costUsd(inputTokens: Int, outputTokens: Int) = 0.001
}

fun failingProvider(name: String) = FakeAiProvider(name, { throw AiProviderException("down", retryable = true) })

fun validAiJson(
    summary: String = "OpenAI released a new model with improved reasoning and lower latency for developers.",
    category: String = "ai",
    importance: Int = 80,
    skills: List<String> = listOf("LLM", "Python"),
) = """
    {"summary":"$summary","highlights":["Faster responses","Lower price"],"why_it_matters":"Cheaper inference for apps.",
     "skills":[${skills.joinToString(",") { "\"$it\"" }}],"recommended_action":"Try it in a side project.",
     "category":"$category","importance":$importance,"is_substantive":true}
""".trimIndent()

class FakePushSender(var next: (String) -> PushResult = { PushResult.Success("msg-$it") }) : PushSender {
    val sent = CopyOnWriteArrayList<Pair<String, PushMessage>>()
    override fun send(token: String, msg: PushMessage): PushResult {
        sent += token to msg
        return next(token)
    }
}

class FakeVerifier(val identities: MutableMap<String, VerifiedIdentity> = mutableMapOf()) : TokenVerifier {
    override fun verify(idToken: String): VerifiedIdentity? = identities[idToken]
}

fun testAdapters(): AdapterRegistry {
    val fetcher = HttpFetcher(testConfig().http, maxRetries = 1, baseBackoffMs = 10, minHostIntervalMs = 0)
    return AdapterRegistry(
        listOf(
            RssAdapter(fetcher), GithubReleasesAdapter(fetcher, null), CisaKevAdapter(fetcher), GreenhouseAdapter(fetcher),
            LeverAdapter(fetcher), AshbyAdapter(fetcher), WebPageMonitorAdapter(fetcher, "TechPulseBot/1.0"),
        ),
    )
}

fun testContext(
    db: Db,
    ai: List<AiProvider> = listOf(FakeAiProvider("fake1", { validAiJson() })),
    push: PushSender? = FakePushSender(),
    verifier: TokenVerifier = FakeVerifier(),
    cfgOverrides: Map<String, String> = emptyMap(),
): AppContext {
    val cfg = testConfig(cfgOverrides)
    return AppContext(cfg, db, testAdapters(), AiRouter(cfg.ai, ai, db), push, verifier, workerId = "test-worker")
}

fun seedSource(
    db: Db,
    slug: String = "test-feed",
    url: String = "https://example.com/feed.xml",
    kind: String = "rss",
    category: String = "ai",
    company: String? = "openai",
    config: JsonObject = JsonObject(emptyMap()),
): Long = db.tx {
    company?.let { SourceRepo.upsertCompany(this, CompanyDef(it, it.replaceFirstChar { c -> c.uppercase() })) }
    SourceRepo.upsertSource(this, SourceDef(slug, "Source $slug", company, category, kind, url, config, fetchIntervalMinutes = 30))
}

fun seedUser(db: Db, uid: String = "uid-1", email: String = "me@example.com", prefs: Preferences = Preferences(quietHours = com.techpulse.domain.QuietHours(enabled = false))): User =
    db.tx {
        val u = UserRepo.upsert(this, uid, email, "Me", grantAdmin = false)
        UserRepo.savePreferences(this, u.id, prefs)
        u
    }
