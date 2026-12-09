package com.techpulse.config

import java.time.ZoneId

/**
 * All runtime configuration comes from environment variables (12-factor).
 * Secrets are never read from files inside the repository.
 */
data class AppConfig(
    val env: String,
    val port: Int,
    val databaseUrl: String,
    val databaseUser: String?,
    val databasePassword: String?,
    val dbPoolSize: Int,
    val firebaseProjectId: String?,
    /** Raw JSON of the service account, or base64 of it. */
    val firebaseServiceAccountJson: String?,
    val pushEnabled: Boolean,
    val allowedEmails: Set<String>,
    val adminEmails: Set<String>,
    val ai: AiConfig,
    val github: GithubConfig,
    val http: HttpConfig,
    val pipeline: PipelineConfig,
    val scheduler: SchedulerConfig,
    val rateLimitPerMinute: Int,
    val defaultTimezone: ZoneId,
    /** Shared secret for POST /internal/cron (external scheduler such as cron-job.org). Unset = endpoint disabled. */
    val cronSecret: String? = null,
) {
    val isProduction get() = env == "production"

    companion object {
        fun fromEnv(e: Map<String, String> = System.getenv()): AppConfig {
            // Values pasted into hosting dashboards often keep the quotes from a .env file: strip one matching pair.
            fun s(k: String) = e[k]?.trim()?.let { v ->
                if (v.length >= 2 && (v.first() == '\'' || v.first() == '"') && v.last() == v.first()) v.substring(1, v.length - 1).trim() else v
            }?.takeIf { it.isNotEmpty() }
            fun i(k: String, d: Int) = s(k)?.toInt() ?: d
            fun d(k: String, def: Double) = s(k)?.toDouble() ?: def
            fun b(k: String, def: Boolean) = s(k)?.lowercase()?.let { it == "true" || it == "1" || it == "yes" } ?: def
            val db = DatabaseUrl.parse(s("DATABASE_URL") ?: error("DATABASE_URL is required (jdbc:postgresql://host/db?sslmode=require)"))
            fun set(k: String) = s(k)?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

            return AppConfig(
                env = s("APP_ENV") ?: "development",
                port = i("PORT", 8080),
                databaseUrl = db.url,
                databaseUser = s("DATABASE_USER") ?: db.user,
                databasePassword = s("DATABASE_PASSWORD") ?: db.password,
                dbPoolSize = i("DB_POOL_SIZE", 5),
                firebaseProjectId = s("FIREBASE_PROJECT_ID"),
                firebaseServiceAccountJson = s("FIREBASE_SERVICE_ACCOUNT_JSON"),
                pushEnabled = b("PUSH_ENABLED", true),
                allowedEmails = set("ALLOWED_EMAILS"),
                adminEmails = set("ADMIN_EMAILS"),
                ai = AiConfig(
                    providerOrder = s("AI_PROVIDER_ORDER")?.split(',')?.map { it.trim().lowercase() } ?: listOf("gemini", "openai"),
                    geminiApiKey = s("GEMINI_API_KEY"),
                    geminiModel = s("GEMINI_MODEL") ?: "gemini-flash-lite-latest",
                    openAiApiKey = s("OPENAI_API_KEY"),
                    openAiModel = s("OPENAI_MODEL") ?: "gpt-5-mini",
                    openAiBaseUrl = s("OPENAI_BASE_URL") ?: "https://api.openai.com/v1",
                    geminiBaseUrl = s("GEMINI_BASE_URL") ?: "https://generativelanguage.googleapis.com/v1beta",
                    dailyBudgetUsd = d("AI_DAILY_BUDGET_USD", 0.50),
                    monthlyBudgetUsd = d("AI_MONTHLY_BUDGET_USD", 5.0),
                    maxCallsPerCycle = i("AI_MAX_CALLS_PER_CYCLE", 40),
                    geminiPriceInPerMTok = d("GEMINI_PRICE_INPUT_PER_MTOK", 0.30),
                    geminiPriceOutPerMTok = d("GEMINI_PRICE_OUTPUT_PER_MTOK", 2.50),
                    openAiPriceInPerMTok = d("OPENAI_PRICE_INPUT_PER_MTOK", 0.25),
                    openAiPriceOutPerMTok = d("OPENAI_PRICE_OUTPUT_PER_MTOK", 2.00),
                    timeoutSeconds = i("AI_TIMEOUT_SECONDS", 45),
                ),
                github = GithubConfig(token = s("GITHUB_TOKEN")),
                http = HttpConfig(
                    userAgent = s("HTTP_USER_AGENT") ?: "TechPulseBot/1.0 (personal feed reader)",
                    maxBodyBytes = i("HTTP_MAX_BODY_BYTES", 8 * 1024 * 1024).toLong(),
                    timeoutSeconds = i("HTTP_TIMEOUT_SECONDS", 20),
                    allowPrivateNetworks = b("HTTP_ALLOW_PRIVATE_NETWORKS", false),
                ),
                pipeline = PipelineConfig(
                    maxItemAgeDays = i("PIPELINE_MAX_ITEM_AGE_DAYS", 14),
                    notifyMaxAgeHours = i("NOTIFY_MAX_AGE_HOURS", 72),
                    jobNotifyMaxAgeDays = i("JOB_NOTIFY_MAX_AGE_DAYS", 14),
                    batchSize = i("PIPELINE_BATCH_SIZE", 50),
                ),
                scheduler = SchedulerConfig(
                    tickSeconds = i("SCHEDULER_TICK_SECONDS", 60),
                    maxSourcesPerTick = i("SCHEDULER_MAX_SOURCES_PER_TICK", 20),
                    parallelism = i("SCHEDULER_PARALLELISM", 4),
                    leaseSeconds = i("SCHEDULER_LEASE_SECONDS", 300),
                ),
                rateLimitPerMinute = i("RATE_LIMIT_PER_MINUTE", 120),
                defaultTimezone = ZoneId.of(s("DEFAULT_TIMEZONE") ?: "Asia/Kolkata"),
                cronSecret = s("CRON_SECRET")?.takeIf { it.length >= 16 },
            )
        }
    }
}

data class AiConfig(
    val providerOrder: List<String>,
    val geminiApiKey: String?,
    val geminiModel: String,
    val openAiApiKey: String?,
    val openAiModel: String,
    val openAiBaseUrl: String,
    val geminiBaseUrl: String,
    val dailyBudgetUsd: Double,
    val monthlyBudgetUsd: Double,
    val maxCallsPerCycle: Int,
    val geminiPriceInPerMTok: Double,
    val geminiPriceOutPerMTok: Double,
    val openAiPriceInPerMTok: Double,
    val openAiPriceOutPerMTok: Double,
    val timeoutSeconds: Int,
)

data class GithubConfig(val token: String?)

data class HttpConfig(
    val userAgent: String,
    val maxBodyBytes: Long,
    val timeoutSeconds: Int,
    val allowPrivateNetworks: Boolean,
)

data class PipelineConfig(
    val maxItemAgeDays: Int,
    val notifyMaxAgeHours: Int,
    val jobNotifyMaxAgeDays: Int,
    val batchSize: Int,
)

data class SchedulerConfig(
    val tickSeconds: Int,
    val maxSourcesPerTick: Int,
    val parallelism: Int,
    val leaseSeconds: Int,
)

/**
 * Accepts either a JDBC URL or the libpq/Neon form `postgresql://user:password@host/db?sslmode=require`,
 * which is converted to JDBC with the credentials split out.
 */
data class DatabaseUrl(val url: String, val user: String?, val password: String?) {
    companion object {
        fun parse(raw: String): DatabaseUrl {
            if (raw.startsWith("jdbc:")) return DatabaseUrl(raw, null, null)
            val m = Regex("^postgres(?:ql)?://(?:([^:@/]+)(?::([^@/]*))?@)?(.+)$").find(raw)
                ?: error("DATABASE_URL must start with jdbc:postgresql:// or postgresql://")
            val dec = { v: String -> java.net.URLDecoder.decode(v, Charsets.UTF_8) }
            val rest = m.groupValues[3].replace("channel_binding=", "channelBinding=")
            return DatabaseUrl("jdbc:postgresql://$rest", m.groupValues[1].takeIf { it.isNotEmpty() }?.let(dec), m.groupValues[2].takeIf { it.isNotEmpty() }?.let(dec))
        }
    }
}
