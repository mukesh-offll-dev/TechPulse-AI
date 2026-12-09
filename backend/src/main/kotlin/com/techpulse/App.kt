package com.techpulse

import com.techpulse.ai.AiRouter
import com.techpulse.ai.GeminiProvider
import com.techpulse.ai.OpenAiProvider
import com.techpulse.auth.AuthService
import com.techpulse.auth.FirebaseInit
import com.techpulse.auth.FirebaseTokenVerifier
import com.techpulse.auth.TokenVerifier
import com.techpulse.collect.AdapterRegistry
import com.techpulse.collect.AshbyAdapter
import com.techpulse.collect.CisaKevAdapter
import com.techpulse.collect.Collector
import com.techpulse.collect.GithubReleasesAdapter
import com.techpulse.collect.GreenhouseAdapter
import com.techpulse.collect.LeverAdapter
import com.techpulse.collect.RssAdapter
import com.techpulse.collect.WebPageMonitorAdapter
import com.techpulse.config.AppConfig
import com.techpulse.db.Db
import com.techpulse.net.HttpFetcher
import com.techpulse.notify.DeliveryWorker
import com.techpulse.notify.FcmPushSender
import com.techpulse.notify.NotificationPlanner
import com.techpulse.notify.PushSender
import com.techpulse.pipeline.Processor
import java.net.InetAddress
import java.time.Duration
import java.util.UUID

/** Composition root: every dependency is constructed here (and replaced with fakes in tests). */
class AppContext(
    val cfg: AppConfig,
    val db: Db,
    val adapters: AdapterRegistry,
    val ai: AiRouter,
    val pushSender: PushSender?,
    val tokenVerifier: TokenVerifier,
    val workerId: String = "${runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("host")}-${UUID.randomUUID().toString().take(8)}",
) {
    val planner = NotificationPlanner(
        notifyMaxAge = Duration.ofHours(cfg.pipeline.notifyMaxAgeHours.toLong()),
        jobNotifyMaxAge = Duration.ofDays(cfg.pipeline.jobNotifyMaxAgeDays.toLong()),
    )
    val processor = Processor(db, ai, planner, cfg.pipeline)
    val collector = Collector(db, adapters, workerId, cfg.scheduler.leaseSeconds, cfg.scheduler.parallelism, cfg.pipeline.maxItemAgeDays)
    val delivery: DeliveryWorker? = pushSender?.let { DeliveryWorker(db, it) }
    val auth = AuthService(tokenVerifier, db, cfg.allowedEmails, cfg.adminEmails)

    private val cycleRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    val cycleInProgress: Boolean get() = cycleRunning.get()

    /**
     * Starts one collect -> process -> deliver pass in the background unless one is already running.
     * Used by POST /internal/cron so a free host that sleeps when idle is woken and does useful work.
     */
    fun triggerCycle(): Boolean {
        if (!cycleRunning.compareAndSet(false, true)) return false
        Thread({ try { runCycle(this) } finally { cycleRunning.set(false) } }, "cron-cycle").apply { isDaemon = true }.start()
        return true
    }

    companion object {
        fun production(cfg: AppConfig): AppContext {
            val db = Db.connect(cfg)
            val fetcher = HttpFetcher(cfg.http)
            val adapters = AdapterRegistry(
                listOf(
                    RssAdapter(fetcher),
                    GithubReleasesAdapter(fetcher, cfg.github.token),
                    CisaKevAdapter(fetcher),
                    GreenhouseAdapter(fetcher),
                    LeverAdapter(fetcher),
                    AshbyAdapter(fetcher),
                    WebPageMonitorAdapter(fetcher, cfg.http.userAgent),
                ),
            )
            val ai = AiRouter(cfg.ai, listOf(GeminiProvider(cfg.ai), OpenAiProvider(cfg.ai)), db)
            val firebase = FirebaseInit.init(cfg)
            val verifier: TokenVerifier = firebase?.let { FirebaseTokenVerifier(it) }
                ?: TokenVerifier { null }.also {
                    org.slf4j.LoggerFactory.getLogger("startup").warn("Firebase is not configured: all authenticated requests will be rejected")
                }
            val push = if (cfg.pushEnabled) firebase?.let { FcmPushSender(it) } else null
            return AppContext(cfg, db, adapters, ai, push, verifier)
        }
    }
}
