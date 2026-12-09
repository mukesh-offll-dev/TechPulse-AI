package com.techpulse

import com.techpulse.api.module
import com.techpulse.config.AppConfig
import com.techpulse.db.Db
import com.techpulse.db.DbJson
import com.techpulse.db.SourceRegistry
import com.techpulse.db.SourceRepo
import com.techpulse.pipeline.Maintenance
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private val log = LoggerFactory.getLogger("main")

/**
 * One artifact, several process roles:
 *   api        - REST API only
 *   scheduler  - collects due sources in a loop
 *   worker     - processes collected items and delivers pushes in a loop
 *   all        - api + scheduler + worker in one process (cheapest always-on deployment)
 *   cycle      - one collect -> process -> deliver pass, then exit (managed cron / Cloud Run Jobs)
 *   migrate    - apply database migrations and exit
 *   seed-sources [file] - upsert the source registry (bundled sources.json by default) and exit
 *   check-firebase - verify Firebase Admin credentials (Auth + FCM dry run) and list sign-in providers
 */
fun main(args: Array<String>) {
    val mode = args.firstOrNull() ?: System.getenv("APP_MODE") ?: "all"
    val cfg = AppConfig.fromEnv()
    log.info("starting techpulse mode={} env={}", mode, cfg.env)

    when (mode) {
        "migrate" -> {
            Db.migrate(Db.connect(cfg).dataSource)
            log.info("migrations applied"); return
        }
        "seed-sources" -> {
            val db = Db.connect(cfg)
            Db.migrate(db.dataSource)
            val n = seedSources(db, args.getOrNull(1))
            log.info("seeded {} sources", n); return
        }
        "check-firebase" -> exitProcess(if (checkFirebase(cfg)) 0 else 1)
    }

    val ctx = AppContext.production(cfg)
    Db.migrate(ctx.db.dataSource)
    if (ctx.db.tx { long("SELECT COUNT(*) FROM sources") } == 0L) {
        log.info("empty source registry: seeding bundled sources.json")
        seedSources(ctx.db, null)
    }

    val running = AtomicBoolean(true)
    Runtime.getRuntime().addShutdownHook(Thread { running.set(false) })

    when (mode) {
        "api" -> startApi(ctx, wait = true)
        "scheduler" -> schedulerLoop(ctx, running)
        "worker" -> workerLoop(ctx, running)
        "all" -> {
            thread(name = "scheduler", isDaemon = true) { schedulerLoop(ctx, running) }
            thread(name = "worker", isDaemon = true) { workerLoop(ctx, running) }
            startApi(ctx, wait = true)
        }
        "cycle" -> {
            val ok = runCycle(ctx)
            exitProcess(if (ok) 0 else 1)
        }
        else -> {
            System.err.println("unknown mode '$mode'")
            exitProcess(2)
        }
    }
}

/**
 * Verifies Firebase Admin credentials against the real services without side effects:
 * lists at most one Auth user and sends an FCM message in dry-run mode to a dummy token
 * (INVALID_ARGUMENT means the credentials were accepted and only the token was rejected).
 */
fun checkFirebase(cfg: AppConfig): Boolean {
    val app = com.techpulse.auth.FirebaseInit.init(cfg)
    if (app == null) { println("FAIL firebase: not configured (set FIREBASE_PROJECT_ID / FIREBASE_SERVICE_ACCOUNT_JSON)"); return false }
    println("project: ${app.options.projectId}")
    var ok = true
    runCatching { com.google.firebase.auth.FirebaseAuth.getInstance(app).listUsers(null, 1) }
        .onSuccess { page -> println("OK   auth: credentials accepted (${page.values.count()} user(s) on first page)") }
        .onFailure { ok = false; println("FAIL auth: ${it.message}") }
    val probe = com.google.firebase.messaging.Message.builder()
        .setToken("techpulse-credential-check-not-a-real-token").putData("type", "check").build()
    runCatching { com.google.firebase.messaging.FirebaseMessaging.getInstance(app).send(probe, true) }
        .onSuccess { println("OK   fcm: dry-run accepted") }
        .onFailure { e ->
            val code = (e as? com.google.firebase.messaging.FirebaseMessagingException)?.messagingErrorCode
            val errorCode = (e as? com.google.firebase.FirebaseException)?.errorCode
            if (code == com.google.firebase.messaging.MessagingErrorCode.INVALID_ARGUMENT ||
                code == com.google.firebase.messaging.MessagingErrorCode.UNREGISTERED ||
                errorCode == com.google.firebase.ErrorCode.INVALID_ARGUMENT
            ) println("OK   fcm: credentials accepted (dummy token rejected as expected: $code)")
            else { ok = false; println("FAIL fcm: ${errorCode ?: ""} ${code ?: ""} ${e.message}") }
        }
    // Sign-in providers (read-only Identity Toolkit config; needs the service-account credentials).
    cfg.firebaseServiceAccountJson?.let { raw ->
        runCatching {
            val json = if (raw.trimStart().startsWith("{")) raw else String(java.util.Base64.getDecoder().decode(raw.trim()))
            val creds = com.google.auth.oauth2.GoogleCredentials.fromStream(json.byteInputStream())
                .createScoped("https://www.googleapis.com/auth/cloud-platform")
            creds.refreshIfExpired()
            val req = java.net.http.HttpRequest.newBuilder(
                java.net.URI("https://identitytoolkit.googleapis.com/admin/v2/projects/${app.options.projectId}/config")
            ).header("Authorization", "Bearer ${creds.accessToken!!.tokenValue}").GET().build()
            val res = java.net.http.HttpClient.newHttpClient().send(req, java.net.http.HttpResponse.BodyHandlers.ofString())
            check(res.statusCode() == 200) { "HTTP ${res.statusCode()}: ${res.body().take(300)}" }
            val cfgJson = DbJson.parseToJsonElement(res.body()) as kotlinx.serialization.json.JsonObject
            val email = cfgJson["signIn"]?.let { (it as kotlinx.serialization.json.JsonObject)["email"] }?.toString()
            println("info sign-in email provider: ${email ?: "not enabled"}")
            val idps = java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI("https://identitytoolkit.googleapis.com/admin/v2/projects/${app.options.projectId}/defaultSupportedIdpConfigs"))
                    .header("Authorization", "Bearer ${creds.accessToken!!.tokenValue}").GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()
            ).body()
            val google = Regex("\"name\":\\s*\"[^\"]*google\\.com\"[\\s\\S]*?\"enabled\":\\s*(true|false)").find(idps)?.groupValues?.get(1)
            val clientId = Regex("\"clientId\":\\s*\"([^\"]+)\"").find(idps)?.groupValues?.get(1)
            println("info sign-in google provider: ${google?.let { "enabled=$it" } ?: "not configured"}${clientId?.let { " webClientId=$it" } ?: ""}")
        }.onFailure { println("info sign-in providers: could not read (${it.message})") }
    }
    return ok
}

fun startApi(ctx: AppContext, wait: Boolean) {
    embeddedServer(Netty, port = ctx.cfg.port, host = "0.0.0.0") { module(ctx) }.start(wait = wait)
}

fun seedSources(db: Db, path: String?): Int {
    val text = if (path != null) File(path).readText()
    else object {}.javaClass.getResource("/sources.json")?.readText() ?: error("bundled sources.json missing")
    val registry = DbJson.decodeFromString<SourceRegistry>(text)
    return db.tx {
        registry.companies.forEach { SourceRepo.upsertCompany(this, it) }
        registry.sources.forEach { SourceRepo.upsertSource(this, it) }
        registry.sources.size
    }
}

/** One full pass. Each stage is isolated so a failure in one does not skip the others. */
fun runCycle(ctx: AppContext): Boolean {
    var ok = true
    runCatching {
        val outcomes = ctx.collector.runDue(ctx.cfg.scheduler.maxSourcesPerTick * 5)
        log.info("cycle collect: {} sources, {} failed", outcomes.size, outcomes.count { !it.ok })
    }.onFailure { ok = false; log.error("collect stage failed", it) }
    runCatching { log.info("cycle process: {}", ctx.processor.runOnce(maxBatches = 20)) }
        .onFailure { ok = false; log.error("process stage failed", it) }
    runCatching { Maintenance.runOnce(ctx.db) }.onFailure { log.error("maintenance failed", it) }
    runCatching { ctx.delivery?.let { d -> repeat(5) { if (d.runOnce().let { it.sent + it.retried + it.dead + it.invalidTokens + it.skipped } == 0) return@runCatching } } }
        .onFailure { ok = false; log.error("delivery stage failed", it) }
    return ok
}

private fun schedulerLoop(ctx: AppContext, running: AtomicBoolean) {
    while (running.get()) {
        runCatching { ctx.collector.runDue(ctx.cfg.scheduler.maxSourcesPerTick) }
            .onFailure { log.error("scheduler tick failed", it) }
        sleepWhile(running, ctx.cfg.scheduler.tickSeconds * 1000L)
    }
}

private fun workerLoop(ctx: AppContext, running: AtomicBoolean) {
    if (ctx.delivery == null) log.warn("push delivery disabled (Firebase not configured or PUSH_ENABLED=false); notifications stay in the inbox")
    var lastMaintenance = 0L
    while (running.get()) {
        if (System.currentTimeMillis() - lastMaintenance > 3_600_000) {
            runCatching { Maintenance.runOnce(ctx.db) }.onFailure { log.error("maintenance failed", it) }
            lastMaintenance = System.currentTimeMillis()
        }
        runCatching { ctx.processor.runOnce() }.onFailure { log.error("processing failed", it) }
        runCatching { ctx.delivery?.runOnce() }.onFailure { log.error("delivery failed", it) }
        sleepWhile(running, 15_000)
    }
}

private fun sleepWhile(running: AtomicBoolean, ms: Long) {
    var left = ms
    while (left > 0 && running.get()) {
        Thread.sleep(minOf(left, 1000))
        left -= 1000
    }
}
