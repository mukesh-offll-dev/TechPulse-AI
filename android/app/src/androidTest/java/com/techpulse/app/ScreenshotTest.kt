package com.techpulse.app

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.techpulse.app.data.local.NotificationEntity
import com.techpulse.app.data.local.ThemeMode
import com.techpulse.app.data.remote.CategoryDto
import com.techpulse.app.data.remote.CompanyDto
import com.techpulse.app.data.remote.JobDto
import com.techpulse.app.data.remote.MetaDto
import com.techpulse.app.data.remote.PreferencesDto
import com.techpulse.app.data.repo.AppJson
import com.techpulse.app.data.repo.InboxFilter
import com.techpulse.app.ui.auth.AuthContent
import com.techpulse.app.ui.auth.AuthUiState
import com.techpulse.app.ui.auth.OnboardingScreen
import com.techpulse.app.ui.detail.DetailContent
import com.techpulse.app.ui.inbox.InboxActions
import com.techpulse.app.ui.inbox.InboxContent
import com.techpulse.app.ui.inbox.withDayHeaders
import com.techpulse.app.ui.preferences.PrefsUiState
import com.techpulse.app.ui.preferences.PreferencesContent
import com.techpulse.app.ui.settings.SettingsActions
import com.techpulse.app.ui.settings.SettingsContent
import com.techpulse.app.ui.settings.SettingsUiState
import com.techpulse.app.ui.theme.TechPulseTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Renders every redesigned screen with representative content and saves PNGs to
 * /sdcard/Android/data/com.techpulse.app[.debug]/files/screens for visual review.
 * The sample content below exists only in this test; the app always shows synced data.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val hour = 3_600_000L

    private fun n(
        id: Long, title: String, body: String, category: String, company: String?, priority: String = "normal",
        ageHours: Long, read: Boolean = false, bookmarked: Boolean = false, kind: String = "update", job: JobDto? = null,
    ) = NotificationEntity(
        id = id, itemId = id, kind = kind, title = title, body = body, category = category, company = company,
        priority = priority, relevance = 82, summary = body, highlights = emptyList(), whyItMatters = null,
        skills = emptyList(), recommendedAction = null, sourceUrl = "https://example.org/post/$id",
        sourceName = company ?: "Source", publishedAt = now - ageHours * hour, createdAt = now - ageHours * hour,
        readAt = if (read) now else null, bookmarkedAt = if (bookmarked) now else null, aiGenerated = true,
        jobJson = job?.let { AppJson.encodeToString(JobDto.serializer(), it) }, changeSeq = id,
    )

    private val sampleJob = JobDto(
        officialJobId = "4471902", company = "Razorpay", title = "Software Engineer, Backend (New Grad)",
        location = "Bengaluru, India", workMode = "hybrid", employmentType = "Full-time", experience = "0-1 years",
        level = "entry", eligibility = "B.Tech / B.E. in Computer Science or related field, graduating 2026",
        requiredSkills = listOf("Kotlin", "Go", "PostgreSQL", "Docker"), deadline = null,
        applyUrl = "https://example.org/apply", status = "open",
    )

    private val inbox = listOf(
        n(1, "Actively exploited vulnerability added to the KEV catalog", "CISA added a remote code execution flaw in a widely used VPN gateway. Federal agencies must patch within 21 days.", "security", "CISA", "critical", 1),
        n(2, "GPT model update brings faster structured outputs", "OpenAI released an update with lower latency for JSON schema outputs and improved tool calling reliability.", "ai", "OpenAI", "high", 2),
        n(3, "Software Engineer, Backend (New Grad)", "Hybrid role in Bengaluru building payment APIs in Kotlin and Go. 0-1 years of experience.", "jobs", "Razorpay", "normal", 5, kind = "job", job = sampleJob),
        n(4, "Kotlin 2.5.0 released", "Faster K2 compilation, stable context parameters and new standard library APIs for UUIDs and time.", "software_dev", "JetBrains", "normal", 20, read = true, bookmarked = true),
        n(5, "New serverless GPU instances are generally available", "On-demand GPU instances for inference workloads now available in Mumbai and Singapore regions.", "cloud", "AWS", "normal", 30, read = true),
        n(6, "Open-weight reasoning model tops coding benchmarks", "The release includes weights, a technical report and an Apache 2.0 license.", "ai", "Hugging Face", "normal", 60, read = true),
    )

    private fun save(name: String) {
        compose.waitForIdle()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.getExternalFilesDir(null), "screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shoot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.setContent { TechPulseTheme(dark = dark) { content() } }
        save(name)
    }

    private val noInboxActions = InboxActions({}, {}, {}, {}, {}, {}, {}, {})

    @Composable
    private fun InboxSample(bookmarksOnly: Boolean, items: List<NotificationEntity>) {
        val done = androidx.paging.LoadStates(
            androidx.paging.LoadState.NotLoading(true), androidx.paging.LoadState.NotLoading(true), androidx.paging.LoadState.NotLoading(true),
        )
        val rows = remember { flowOf(PagingData.from(items, done).withDayHeaders()) }.collectAsLazyPagingItems()
        InboxContent(
            rows = rows, bookmarksOnly = bookmarksOnly, filter = InboxFilter(), refreshing = false,
            unread = items.count { it.readAt == null }, categories = listOf("ai", "jobs", "cloud", "software_dev", "security"),
            syncError = null, hasSynced = true, actions = noInboxActions,
        )
    }

    @Test fun inboxDark() = shoot("01-inbox-dark", true) { InboxSample(false, inbox) }
    @Test fun inboxLight() = shoot("02-inbox-light", false) { InboxSample(false, inbox) }
    @Test fun savedDark() = shoot("03-saved-dark", true) { InboxSample(true, inbox.filter { it.bookmarkedAt != null }) }
    @Test fun savedEmptyDark() = shoot("04-saved-empty-dark", true) { InboxSample(true, emptyList()) }

    private val detailNews = inbox[1].copy(
        summary = "OpenAI released a model update that lowers latency for structured JSON outputs and improves the reliability of tool calls in multi-step agent workflows.",
        highlights = listOf("Up to 40% lower latency for schema-constrained responses", "More reliable parallel tool calling", "Available today in the API for all paid tiers"),
        whyItMatters = "If you build Kotlin backends or Android apps that call LLM APIs, structured outputs make parsing safer and agents more predictable.",
        skills = listOf("LLM APIs", "JSON Schema", "AI agents", "Kotlin"),
        recommendedAction = "Try structured outputs in a small prototype and compare latency with your current prompts.",
    )

    @Test fun detailNewsDark() = shoot("05-detail-news-dark", true) { DetailContent(detailNews, false, {}, {}, {}, {}, {}) }
    @Test fun detailNewsLight() = shoot("06-detail-news-light", false) { DetailContent(detailNews, false, {}, {}, {}, {}, {}) }
    @Test fun detailJobDark() = shoot("07-detail-job-dark", true) {
        DetailContent(
            inbox[2].copy(
                summary = "Razorpay is hiring new graduates to build reliable payment APIs. The team works in Kotlin and Go on AWS.",
                whyItMatters = "Matches your fresher profile, backend role preference and India location.",
                skills = listOf("Kotlin", "Go", "SQL"),
            ),
            false, {}, {}, {}, {}, {},
        )
    }

    @Test fun onboardingDark() = shoot("08-onboarding-dark", true) { OnboardingScreen(onFinish = {}) }
    @Test fun authDark() = shoot("09-auth-dark", true) { AuthContent(AuthUiState(), true, true, { _, _ -> }, { _, _ -> }, {}, {}) }
    @Test fun authLight() = shoot("10-auth-light", false) { AuthContent(AuthUiState(error = "Email or password is incorrect."), true, true, { _, _ -> }, { _, _ -> }, {}, {}) }

    private val meta = MetaDto(
        categories = listOf("ai" to "AI", "tech_companies" to "Tech companies", "software_dev" to "Software development", "cloud" to "Cloud", "security" to "Security", "open_source" to "Open source", "jobs" to "Jobs", "internships" to "Internships")
            .map { CategoryDto(it.first, it.second) },
        companies = listOf("OpenAI", "Google", "AWS", "Microsoft", "NVIDIA", "GitHub", "Anthropic", "Razorpay", "Cloudflare")
            .map { CompanyDto(it.lowercase(), it) },
        jobRoles = listOf("software_engineering", "ai_engineering", "backend", "android", "cloud"),
        jobLevels = listOf("internship", "fresher", "entry"),
    )
    private val prefs = PreferencesDto(
        categories = listOf("ai", "software_dev", "cloud", "security", "jobs"),
        followedCompanies = listOf("openai", "aws", "github"), mutedCompanies = listOf("microsoft"),
        interests = listOf("Kotlin", "Android", "LLM", "AI agents"),
    )

    @Test fun preferencesDark() = shoot("11-preferences-dark", true) {
        PreferencesContent(PrefsUiState(draft = prefs, meta = meta, dirty = true), remember { SnackbarHostState() }, {}, {}, {})
    }
    @Test fun preferencesLight() = shoot("12-preferences-light", false) {
        PreferencesContent(PrefsUiState(draft = prefs, meta = meta), remember { SnackbarHostState() }, {}, {}, {})
    }

    private val settings = SettingsUiState(
        email = "you@example.com", emailVerified = true, canNotify = true, testPushStatus = "Sent. It should appear within a few seconds.",
        theme = ThemeMode.DARK, lastSync = now - 120_000, lastError = null, pending = 0, syncing = false,
    )

    @Test fun settingsDark() = shoot("13-settings-dark", true) { SettingsContent(settings, SettingsActions({}, {}, {}, {}, {})) }
    @Test fun settingsLight() = shoot("14-settings-light", false) { SettingsContent(settings.copy(theme = ThemeMode.LIGHT), SettingsActions({}, {}, {}, {}, {})) }

    @Test fun loadingDark() {
        compose.mainClock.autoAdvance = false
        compose.setContent { TechPulseTheme(dark = true) { com.techpulse.app.ui.components.SkeletonList() } }
        compose.mainClock.advanceTimeBy(600)
        save("15-loading-dark")
    }
}
