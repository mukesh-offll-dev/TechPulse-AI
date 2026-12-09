package com.techpulse.domain

import kotlinx.serialization.Serializable
import java.time.LocalTime
import java.time.ZoneId

@Serializable
data class QuietHours(
    val enabled: Boolean = true,
    val start: String = "22:30",
    val end: String = "07:00",
)

@Serializable
data class JobPreferences(
    val enabled: Boolean = true,
    /** Role families, see [JobRoles]. Empty = any role. */
    val roles: List<String> = listOf("software_engineering", "ai_engineering", "backend", "android", "cloud", "automation"),
    /** internship | fresher | graduate_program | entry | mid | senior */
    val levels: List<String> = listOf("internship", "fresher", "graduate_program", "entry"),
    /** india | worldwide */
    val regions: List<String> = listOf("india"),
    /** remote | hybrid | onsite. Jobs whose work mode is unknown are not excluded by this filter. */
    val workModes: List<String> = listOf("remote", "hybrid", "onsite"),
    /** Exclude jobs whose stated minimum experience is above this. null = no limit. */
    val maxExperienceYears: Int? = 1,
    /** Include jobs whose seniority could not be determined from the title or description. */
    val includeUnknownLevel: Boolean = false,
    val includeKeywords: List<String> = emptyList(),
    val excludeKeywords: List<String> = emptyList(),
    /** Company slugs. Empty = all companies. */
    val companies: List<String> = emptyList(),
)

@Serializable
data class Preferences(
    /** Enabled category slugs. */
    val categories: List<String> = Categories.ALL - Categories.RESEARCH,
    /** Followed company slugs (boost relevance). */
    val followedCompanies: List<String> = emptyList(),
    /** Muted company slugs (never notify). */
    val mutedCompanies: List<String> = emptyList(),
    /** Interest keywords / skills used for relevance scoring. */
    val interests: List<String> = listOf("kotlin", "android", "llm", "ai agents", "backend", "cloud", "python"),
    /** Minimum relevance (0-100) for an update to enter the inbox. */
    val minRelevance: Int = 55,
    /** Minimum priority that triggers a push; lower ones go to the inbox silently. */
    val pushMinPriority: String = "normal",
    val quietHours: QuietHours = QuietHours(),
    val timezone: String = "Asia/Kolkata",
    /** Max pushes per local day (critical alerts are exempt). */
    val dailyPushLimit: Int = 25,
    val jobs: JobPreferences = JobPreferences(),
) {
    fun validate(knownCategories: Set<String>): List<String> {
        val errors = mutableListOf<String>()
        categories.filterNot { it in knownCategories }.takeIf { it.isNotEmpty() }?.let { errors += "unknown categories: $it" }
        if (minRelevance !in 0..100) errors += "minRelevance must be 0..100"
        if (Priority.parse(pushMinPriority) == null) errors += "pushMinPriority must be one of ${Priority.entries}"
        if (dailyPushLimit !in 0..500) errors += "dailyPushLimit must be 0..500"
        if (runCatching { ZoneId.of(timezone) }.isFailure) errors += "invalid timezone"
        if (runCatching { LocalTime.parse(quietHours.start); LocalTime.parse(quietHours.end) }.isFailure) errors += "quietHours must be HH:mm"
        jobs.roles.filterNot { it in JobRoles.ROLE_KEYWORDS }.takeIf { it.isNotEmpty() }?.let { errors += "unknown job roles: $it" }
        jobs.levels.filterNot { it in JobRoles.LEVELS }.takeIf { it.isNotEmpty() }?.let { errors += "unknown job levels: $it" }
        jobs.regions.filterNot { it in setOf("india", "worldwide") }.takeIf { it.isNotEmpty() }?.let { errors += "unknown regions: $it" }
        jobs.workModes.filterNot { it in setOf("remote", "hybrid", "onsite") }.takeIf { it.isNotEmpty() }?.let { errors += "unknown work modes: $it" }
        jobs.maxExperienceYears?.let { if (it !in 0..40) errors += "maxExperienceYears must be 0..40" }
        val listSizes = listOf(interests, followedCompanies, mutedCompanies, jobs.includeKeywords, jobs.excludeKeywords, jobs.companies)
        if (listSizes.any { it.size > 100 } || listSizes.flatten().any { it.length > 80 }) errors += "lists are limited to 100 entries of 80 chars"
        return errors
    }
}

object JobRoles {
    val LEVELS = setOf("internship", "fresher", "graduate_program", "entry", "mid", "senior")

    /** Title keywords per role family (matched case-insensitively on word boundaries). */
    val ROLE_KEYWORDS: Map<String, List<String>> = mapOf(
        "software_engineering" to listOf("software engineer", "software developer", "sde", "swe", "developer", "programmer", "engineer, software", "member of technical staff"),
        "ai_engineering" to listOf("machine learning", "ml engineer", "ai engineer", "applied ai", "applied scientist", "research engineer", "llm", "deep learning", "nlp", "computer vision", "inference", "ai/ml"),
        "backend" to listOf("backend", "back-end", "back end", "server", "api", "platform engineer", "distributed systems"),
        "automation" to listOf("automation", "test engineer", "sdet", "qa engineer", "quality engineer", "rpa"),
        "cloud" to listOf("cloud", "devops", "site reliability", "sre", "infrastructure", "kubernetes", "platform"),
        "android" to listOf("android", "mobile", "kotlin"),
        "frontend" to listOf("frontend", "front-end", "front end", "web developer", "ui engineer"),
        "data" to listOf("data engineer", "data scientist", "analytics engineer", "data analyst"),
        "security" to listOf("security engineer", "security analyst", "appsec", "penetration", "detection"),
    )
}
