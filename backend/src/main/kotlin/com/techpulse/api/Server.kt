package com.techpulse.api

import com.techpulse.AppContext
import com.techpulse.ai.AiUsageRepo
import com.techpulse.auth.AuthException
import com.techpulse.db.DbJson
import com.techpulse.db.DeviceRepo
import com.techpulse.db.NotificationRepo
import com.techpulse.db.SourceDef
import com.techpulse.db.SourceRepo
import com.techpulse.db.UserRepo
import com.techpulse.domain.JobRoles
import com.techpulse.domain.Preferences
import com.techpulse.domain.Priority
import com.techpulse.domain.User
import com.techpulse.net.NetworkPolicy
import com.techpulse.notify.PushMessage
import com.techpulse.notify.PushResult
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import java.time.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

class ApiException(val status: HttpStatusCode, val code: String, message: String, val details: List<String> = emptyList()) : Exception(message)

private val log = LoggerFactory.getLogger("api")

val ApiJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

@Serializable
data class NotificationPatch(val read: Boolean? = null, val bookmarked: Boolean? = null, val at: String? = null)

@Serializable
data class MarkAllReadRequest(val category: String? = null, val at: String? = null)

@Serializable
data class EnabledPatch(val enabled: Boolean)

fun Application.module(ctx: AppContext) {
    install(XForwardedHeaders)
    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("Referrer-Policy", "no-referrer")
        header("Cache-Control", "no-store")
    }
    install(CallId) {
        retrieveFromHeader("X-Request-Id")
        generate { UUID.randomUUID().toString() }
        verify { it.length in 8..64 && it.all { c -> c.isLetterOrDigit() || c == '-' } }
    }
    install(CallLogging) {
        level = Level.INFO
        callIdMdc("request_id")
        // Never log Authorization headers or bodies.
        format { call -> "${call.request.local.method.value} ${call.request.path()} -> ${call.response.status()?.value}" }
    }
    install(ContentNegotiation) { json(ApiJson) }
    install(RateLimit) {
        register(RateLimitName("api")) {
            rateLimiter(limit = ctx.cfg.rateLimitPerMinute, refillPeriod = 60.seconds)
            requestKey { call -> call.request.header("Authorization")?.hashCode() ?: call.request.origin.remoteHost }
        }
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ErrorDto(e.code, e.message ?: e.code, e.details)) }
        exception<AuthException> { call, e -> call.respond(HttpStatusCode.fromValue(e.status), ErrorDto(e.code, e.message ?: e.code)) }
        exception<BadRequestException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorDto("bad_request", e.message ?: "bad request")) }
        exception<SerializationException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorDto("bad_request", "malformed JSON body")) }
        exception<Throwable> { call, e ->
            log.error("unhandled error on {}", call.request.path(), e)
            call.respond(HttpStatusCode.InternalServerError, ErrorDto("internal_error", "unexpected server error"))
        }
    }

    routing {
        get("/healthz") { call.respond(mapOf("status" to "ok")) }
        get("/readyz") {
            val ok = runCatching { io { ctx.db.tx { long("SELECT 1") } } }.isSuccess
            call.respond(if (ok) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable, mapOf("status" to if (ok) "ready" else "db_unavailable"))
        }
        // External scheduler hook (cron-job.org etc.). Disabled (404) unless CRON_SECRET is set.
        post("/internal/cron") {
            val secret = ctx.cfg.cronSecret ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "not found")
            val given = call.request.header("X-Cron-Secret") ?: ""
            if (!java.security.MessageDigest.isEqual(given.toByteArray(), secret.toByteArray())) {
                throw ApiException(HttpStatusCode.Unauthorized, "unauthorized", "invalid cron secret")
            }
            val started = ctx.triggerCycle()
            call.respond(HttpStatusCode.Accepted, mapOf("status" to if (started) "started" else "already_running"))
        }
        rateLimit(RateLimitName("api")) {
            route("/v1") {
                userRoutes(ctx)
                notificationRoutes(ctx)
                route("/admin") { adminRoutes(ctx) }
            }
        }
    }
}

private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

private suspend fun ApplicationCall.user(ctx: AppContext): User = io { ctx.auth.authenticate(request.header("Authorization")) }

private suspend fun ApplicationCall.admin(ctx: AppContext): User =
    user(ctx).also { if (!it.isAdmin) throw ApiException(HttpStatusCode.Forbidden, "forbidden", "admin only") }

private fun ApplicationCall.longParam(name: String): Long =
    parameters[name]?.toLongOrNull() ?: throw ApiException(HttpStatusCode.BadRequest, "bad_request", "invalid $name")

private fun parseInstant(s: String?, field: String): Instant? = s?.let {
    runCatching { Instant.parse(it) }.getOrElse { throw ApiException(HttpStatusCode.BadRequest, "bad_request", "$field must be ISO-8601") }
}

private fun User.dto() = UserDto(id, email, displayName, isAdmin)

private fun Route.userRoutes(ctx: AppContext) {
    post("/auth/session") {
        val user = call.user(ctx)
        val prefs = io {
            ctx.db.tx {
                val p = UserRepo.preferences(this, user.id)
                // First session (empty inbox): start with recent relevant updates instead of an empty screen.
                if (long("SELECT COUNT(*) FROM notifications WHERE user_id = ?", user.id) == 0L) ctx.planner.backfill(this, user, p)
                p
            }
        }
        call.respond(SessionDto(user.dto(), prefs))
    }
    get("/me") { call.respond(call.user(ctx).dto()) }

    get("/meta") {
        call.user(ctx)
        val meta = io {
            ctx.db.tx {
                MetaDto(
                    SourceRepo.categories(this).map { CategoryDto(it.first, it.second) },
                    SourceRepo.companies(this).filter { it.enabled }.map { CompanyDto(it.slug, it.name, it.website, it.enabled) },
                    JobRoles.ROLE_KEYWORDS.keys.toList(),
                    JobRoles.LEVELS.toList(),
                )
            }
        }
        call.respond(meta)
    }

    get("/preferences") {
        val user = call.user(ctx)
        call.respond(io { ctx.db.tx { UserRepo.preferences(this, user.id) } })
    }
    put("/preferences") {
        val user = call.user(ctx)
        val prefs = call.receive<Preferences>()
        val errors = io { ctx.db.tx { prefs.validate(SourceRepo.categorySlugs(this)) } }
        if (errors.isNotEmpty()) throw ApiException(HttpStatusCode.BadRequest, "invalid_preferences", "invalid preferences", errors)
        io {
            ctx.db.tx {
                UserRepo.savePreferences(this, user.id, prefs)
                ctx.planner.backfill(this, user, prefs) // newly enabled categories/interests show up right away
            }
        }
        call.respond(prefs)
    }

    // Any signed-in user may test delivery to their own devices (fixed text, rate-limited like the rest of /v1).
    post("/devices/test-push") {
        val user = call.user(ctx)
        call.respond(sendTestPush(ctx, user, TestPushRequest()))
    }
    post("/devices") {
        val user = call.user(ctx)
        val reg = call.receive<DeviceRegistration>()
        if (reg.token.length !in 20..4096) throw ApiException(HttpStatusCode.BadRequest, "bad_request", "invalid token")
        io { ctx.db.tx { DeviceRepo.register(this, user.id, reg.token, reg.appVersion?.take(40), reg.deviceName?.take(80)) } }
        call.respond(HttpStatusCode.NoContent)
    }
    post("/devices/unregister") {
        val user = call.user(ctx)
        val reg = call.receive<DeviceRegistration>()
        io { ctx.db.tx { DeviceRepo.unregister(this, user.id, reg.token) } }
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun Route.notificationRoutes(ctx: AppContext) {
    get("/notifications") {
        val user = call.user(ctx)
        val p = call.request.queryParameters
        val limit = (p["limit"]?.toIntOrNull() ?: 30).coerceIn(1, 100)
        val cursor = p["cursor"]?.toLongOrNull()
        val filter = NotificationRepo.Filter(
            category = p["category"]?.takeIf { it.isNotBlank() },
            unreadOnly = p["unread"] == "true",
            bookmarkedOnly = p["bookmarked"] == "true",
            query = p["q"]?.take(100),
        )
        val items = io { ctx.db.tx { NotificationRepo.page(this, user.id, cursor, limit, filter) } }
        call.respond(NotificationPage(items, if (items.size == limit) items.last().id.toString() else null))
    }
    get("/notifications/unread-count") {
        val user = call.user(ctx)
        val counts = io { ctx.db.tx { NotificationRepo.unreadCounts(this, user.id) } }
        call.respond(UnreadCountDto(counts.values.sum(), counts))
    }
    get("/notifications/{id}") {
        val user = call.user(ctx)
        val id = call.longParam("id")
        val n = io { ctx.db.tx { NotificationRepo.get(this, user.id, id) } }
            ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "notification not found")
        call.respond(n)
    }
    patch("/notifications/{id}") {
        val user = call.user(ctx)
        val id = call.longParam("id")
        val body = call.receive<NotificationPatch>()
        val at = parseInstant(body.at, "at") ?: Instant.now()
        val result = io {
            ctx.db.tx {
                if (!NotificationRepo.applyState(this, user.id, id, body.read, body.bookmarked, at)) null
                else NotificationRepo.get(this, user.id, id)
            }
        } ?: throw ApiException(HttpStatusCode.NotFound, "not_found", "notification not found")
        call.respond(result)
    }
    post("/notifications/state") {
        val user = call.user(ctx)
        val batch = call.receive<StateChangeBatch>()
        if (batch.changes.size > 500) throw ApiException(HttpStatusCode.BadRequest, "bad_request", "at most 500 changes per request")
        val parsed = batch.changes.map { it to (parseInstant(it.at, "at")!!) }
        val result = io {
            ctx.db.tx {
                val notFound = mutableListOf<Long>()
                val applied = mutableListOf<NotificationDto>()
                for ((c, at) in parsed.sortedBy { it.second }) {
                    if (NotificationRepo.applyState(this, user.id, c.id, c.read, c.bookmarked, at)) {
                        NotificationRepo.get(this, user.id, c.id)?.let { applied += it }
                    } else notFound += c.id
                }
                StateChangeResult(applied.distinctBy { it.id }, notFound)
            }
        }
        call.respond(result)
    }
    post("/notifications/mark-all-read") {
        val user = call.user(ctx)
        val req = runCatching { call.receive<MarkAllReadRequest>() }.getOrDefault(MarkAllReadRequest())
        val at = parseInstant(req.at, "at") ?: Instant.now()
        val n = io { ctx.db.tx { NotificationRepo.markAllRead(this, user.id, at, req.category) } }
        call.respond(mapOf("updated" to n))
    }
    post("/notifications/{id}/ack") {
        val user = call.user(ctx)
        val id = call.longParam("id")
        val ack = call.receive<DeliveryAck>()
        io { ctx.db.tx { NotificationRepo.ackDelivery(this, user.id, id, ack.token) } }
        call.respond(HttpStatusCode.NoContent)
    }
    get("/sync") {
        val user = call.user(ctx)
        val cursor = call.request.queryParameters["cursor"]?.toLongOrNull() ?: 0L
        val limit = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 200).coerceIn(1, 500)
        val changes = io { ctx.db.tx { NotificationRepo.changesSince(this, user.id, cursor, limit) } }
        call.respond(SyncResponse(changes, changes.lastOrNull()?.changeSeq ?: cursor, changes.size == limit, Instant.now().toString()))
    }
}

private fun Route.adminRoutes(ctx: AppContext) {
    get("/sources") {
        call.admin(ctx)
        val sources = io { ctx.db.tx { SourceRepo.all(this) } }
        call.respond(sources.map {
            SourceDto(
                it.id, it.slug, it.name, it.companySlug, it.category, it.kind, it.url, it.config.toString(),
                it.fetchIntervalMinutes, it.trustLevel, it.enabled, it.health, it.consecutiveFailures, it.lastError,
                it.lastSuccessAt?.toString(), it.nextFetchAt.toString(),
            )
        })
    }
    post("/sources") {
        call.admin(ctx)
        val req = call.receive<SourceUpsert>()
        val errors = mutableListOf<String>()
        if (!Regex("^[a-z0-9][a-z0-9-]{1,62}$").matches(req.slug)) errors += "slug must be lowercase letters, digits and dashes"
        if (req.kind !in ctx.adapters.kinds) errors += "kind must be one of ${ctx.adapters.kinds}"
        NetworkPolicy.validateUrl(req.url, ctx.cfg.http.allowPrivateNetworks)?.let { errors += "url: $it" }
        if (req.fetchIntervalMinutes !in 5..10_080) errors += "fetchIntervalMinutes must be 5..10080"
        if (req.trustLevel !in 1..3) errors += "trustLevel must be 1..3"
        val config = runCatching { DbJson.parseToJsonElement(req.config).jsonObject }.getOrElse { errors += "config must be a JSON object"; JsonObject(emptyMap()) }
        if (errors.isNotEmpty()) throw ApiException(HttpStatusCode.BadRequest, "invalid_source", "invalid source", errors)
        val id = io {
            ctx.db.tx {
                if (req.category !in SourceRepo.categorySlugs(this)) throw ApiException(HttpStatusCode.BadRequest, "invalid_source", "unknown category")
                if (req.company != null && SourceRepo.companyIdBySlug(this, req.company) == null) throw ApiException(HttpStatusCode.BadRequest, "invalid_source", "unknown company")
                SourceRepo.upsertSource(this, SourceDef(req.slug, req.name, req.company, req.category, req.kind, req.url, config, req.fetchIntervalMinutes, req.trustLevel, req.enabled))
            }
        }
        call.respond(HttpStatusCode.OK, mapOf("id" to id))
    }
    patch("/sources/{id}") {
        call.admin(ctx)
        val id = call.longParam("id")
        val body = call.receive<EnabledPatch>()
        if (!io { ctx.db.tx { SourceRepo.setEnabled(this, id, body.enabled) } }) throw ApiException(HttpStatusCode.NotFound, "not_found", "source not found")
        call.respond(HttpStatusCode.NoContent)
    }
    delete("/sources/{id}") {
        call.admin(ctx)
        val id = call.longParam("id")
        if (!io { ctx.db.tx { SourceRepo.delete(this, id) } }) throw ApiException(HttpStatusCode.NotFound, "not_found", "source not found")
        call.respond(HttpStatusCode.NoContent)
    }
    get("/sources/{id}/logs") {
        call.admin(ctx)
        val id = call.longParam("id")
        val logs = io { ctx.db.tx { SourceRepo.fetchLogs(this, id, 50) } }
        call.respond(logs.map {
            FetchLogDto(it["startedAt"] as String, it["status"] as String, it["httpStatus"] as Int?, it["itemsSeen"] as Int, it["itemsNew"] as Int, it["error"] as String?, it["durationMs"] as Int)
        })
    }
    post("/sources/{id}/run") {
        call.admin(ctx)
        val id = call.longParam("id")
        val r = io { ctx.collector.runOne(id) } ?: throw ApiException(HttpStatusCode.Conflict, "busy", "source is being collected right now")
        call.respond(RunResultDto(r.sourceSlug, r.ok, r.seen, r.new, r.error))
    }
    get("/companies") {
        call.admin(ctx)
        call.respond(io { ctx.db.tx { SourceRepo.companies(this) } }.map { CompanyDto(it.slug, it.name, it.website, it.enabled) })
    }
    post("/companies") {
        call.admin(ctx)
        val c = call.receive<CompanyDto>()
        if (!Regex("^[a-z0-9][a-z0-9-]{1,62}$").matches(c.slug) || c.name.isBlank()) throw ApiException(HttpStatusCode.BadRequest, "bad_request", "invalid company")
        c.website?.let { w -> NetworkPolicy.validateUrl(w)?.let { throw ApiException(HttpStatusCode.BadRequest, "bad_request", "website: $it") } }
        val id = io { ctx.db.tx { SourceRepo.upsertCompany(this, com.techpulse.db.CompanyDef(c.slug, c.name, c.website, c.enabled)) } }
        call.respond(mapOf("id" to id))
    }
    get("/ai-usage") {
        call.admin(ctx)
        val s = io { ctx.db.tx { AiUsageRepo.spend(this) } }
        val configured = buildList {
            if (!ctx.cfg.ai.geminiApiKey.isNullOrBlank()) add("gemini")
            if (!ctx.cfg.ai.openAiApiKey.isNullOrBlank()) add("openai")
        }
        call.respond(AiUsageDto(s.today, s.month, s.callsToday, s.failuresToday, ctx.cfg.ai.dailyBudgetUsd, ctx.cfg.ai.monthlyBudgetUsd, configured))
    }
    post("/pipeline/run") {
        call.admin(ctx)
        val stats = io {
            val p = ctx.processor.runOnce()
            val d = ctx.delivery?.runOnce()
            mapOf("processed" to p.processed, "duplicates" to p.duplicates, "notifications" to p.notifications, "pushSent" to (d?.sent ?: 0))
        }
        call.respond(stats)
    }
    post("/test-push") {
        val user = call.admin(ctx)
        val req = runCatching { call.receive<TestPushRequest>() }.getOrDefault(TestPushRequest())
        call.respond(sendTestPush(ctx, user, req))
    }
}

/** Sends a display-only diagnostic push to the caller's own active devices (never to anyone else's). */
private suspend fun sendTestPush(ctx: AppContext, user: User, req: TestPushRequest): TestPushResult {
    val sender = ctx.pushSender ?: throw ApiException(HttpStatusCode.ServiceUnavailable, "push_disabled", "push is not configured")
    val results = io {
        ctx.db.tx { DeviceRepo.active(this, user.id) }.map { d ->
            val r = sender.send(d.fcmToken, PushMessage(0, req.title.take(100), req.body.take(300), "system", Priority.high))
            if (r is PushResult.InvalidToken) ctx.db.tx { DeviceRepo.invalidate(this, d.id, r.code) }
            r.javaClass.simpleName
        }
    }
    return TestPushResult(results.size, results)
}
