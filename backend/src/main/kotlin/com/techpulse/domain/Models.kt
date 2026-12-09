package com.techpulse.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate

object Categories {
    const val AI = "ai"
    const val TECH = "tech_companies"
    const val SOFTWARE = "software_dev"
    const val CLOUD = "cloud"
    const val SECURITY = "security"
    const val OPEN_SOURCE = "open_source"
    const val JOBS = "jobs"
    const val INTERNSHIPS = "internships"
    const val RESEARCH = "research"
    const val CERTIFICATIONS = "certifications"
    const val HACKATHONS = "hackathons"
    const val SKILLS = "skills"

    val ALL = listOf(AI, TECH, SOFTWARE, CLOUD, SECURITY, OPEN_SOURCE, JOBS, INTERNSHIPS, RESEARCH, CERTIFICATIONS, HACKATHONS, SKILLS)
    /** Categories the AI may assign to a non-job update. */
    val UPDATE_CATEGORIES = ALL - JOBS - INTERNSHIPS
}

enum class Priority(val rank: Int) {
    low(0), normal(1), high(2), critical(3);

    companion object {
        fun parse(s: String?): Priority? = entries.firstOrNull { it.name == s?.lowercase() }
    }
}

object ItemKind {
    const val UPDATE = "update"
    const val JOB = "job"
}

data class SourceRecord(
    val id: Long,
    val slug: String,
    val name: String,
    val companyId: Long?,
    val companyName: String?,
    val companySlug: String?,
    val category: String,
    val kind: String,
    val url: String,
    val config: JsonObject,
    val fetchIntervalMinutes: Int,
    val trustLevel: Int,
    val enabled: Boolean,
    val etag: String?,
    val lastModified: String?,
    val cursor: JsonObject?,
    val lastFetchedAt: Instant?,
    val lastSuccessAt: Instant?,
    val nextFetchAt: Instant,
    val consecutiveFailures: Int,
    val health: String,
    val lastError: String?,
    val createdAt: Instant,
)

/** Structured job data supplied by an official recruitment API. Unknown values stay null. */
@Serializable
data class JobPayload(
    val officialJobId: String,
    val title: String,
    val company: String? = null,
    val location: String? = null,
    val workMode: String? = null,
    val employmentType: String? = null,
    val department: String? = null,
    val applyUrl: String? = null,
    val postedAt: String? = null,
    val deadline: String? = null,
)

data class CollectedItem(
    val externalId: String,
    val url: String?,
    val title: String,
    val content: String?,
    val author: String? = null,
    val publishedAt: Instant?,
    val kind: String = ItemKind.UPDATE,
    val job: JobPayload? = null,
)

data class RawItem(
    val id: Long,
    val sourceId: Long,
    val externalId: String,
    val kind: String,
    val url: String?,
    val title: String,
    val content: String?,
    val publishedAt: Instant?,
    val payload: String?,
    val contentHash: String,
    val fetchedAt: Instant,
    val attempts: Int,
)

data class ItemRecord(
    val id: Long,
    val sourceId: Long,
    val kind: String,
    val title: String,
    val company: String?,
    val category: String,
    val summary: String,
    val highlights: List<String>,
    val whyItMatters: String?,
    val skills: List<String>,
    val recommendedAction: String?,
    val sourceUrl: String,
    val publishedAt: Instant?,
    val importance: Int,
    val aiGenerated: Boolean,
    val clusterId: Long?,
    val createdAt: Instant,
)

data class JobRecord(
    val itemId: Long,
    val sourceId: Long,
    val officialJobId: String,
    val company: String?,
    val title: String,
    val location: String?,
    val workMode: String?,
    val employmentType: String?,
    val experience: String?,
    val minExperienceYears: Int?,
    val level: String?,
    val eligibility: String?,
    val requiredSkills: List<String>,
    val deadline: LocalDate?,
    val applyUrl: String?,
    val status: String,
)

data class User(
    val id: Long,
    val firebaseUid: String,
    val email: String?,
    val displayName: String?,
    val isAdmin: Boolean,
    val isActive: Boolean,
)

data class Device(
    val id: Long,
    val userId: Long,
    val fcmToken: String,
    val invalidatedAt: Instant?,
)
