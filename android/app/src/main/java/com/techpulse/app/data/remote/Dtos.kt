package com.techpulse.app.data.remote

import kotlinx.serialization.Serializable

/* Mirrors backend/src/main/kotlin/com/techpulse/api/Dto.kt and domain/Preferences.kt. */

@Serializable
data class UserDto(val id: Long, val email: String? = null, val displayName: String? = null, val isAdmin: Boolean = false)

@Serializable
data class SessionDto(val user: UserDto, val preferences: PreferencesDto)

@Serializable
data class JobDto(
    val officialJobId: String,
    val company: String? = null,
    val title: String,
    val location: String? = null,
    val workMode: String? = null,
    val employmentType: String? = null,
    val experience: String? = null,
    val level: String? = null,
    val eligibility: String? = null,
    val requiredSkills: List<String> = emptyList(),
    val deadline: String? = null,
    val applyUrl: String? = null,
    val status: String = "open",
)

@Serializable
data class NotificationDto(
    val id: Long,
    val itemId: Long,
    val kind: String,
    val title: String,
    val body: String,
    val category: String,
    val company: String? = null,
    val priority: String,
    val relevance: Int,
    val summary: String,
    val highlights: List<String> = emptyList(),
    val whyItMatters: String? = null,
    val skills: List<String> = emptyList(),
    val recommendedAction: String? = null,
    val sourceUrl: String,
    val sourceName: String,
    val publishedAt: String? = null,
    val createdAt: String,
    val readAt: String? = null,
    val bookmarkedAt: String? = null,
    val aiGenerated: Boolean = false,
    val job: JobDto? = null,
    val changeSeq: Long,
)

@Serializable
data class SyncResponse(val changes: List<NotificationDto>, val cursor: Long, val hasMore: Boolean, val serverTime: String)

@Serializable
data class StateChange(val id: Long, val read: Boolean? = null, val bookmarked: Boolean? = null, val at: String)

@Serializable
data class StateChangeBatch(val changes: List<StateChange>)

@Serializable
data class StateChangeResult(val applied: List<NotificationDto>, val notFound: List<Long>)

@Serializable
data class NotificationPatch(val read: Boolean? = null, val bookmarked: Boolean? = null, val at: String? = null)

@Serializable
data class DeviceRegistration(val token: String, val appVersion: String? = null, val deviceName: String? = null)

@Serializable
data class DeliveryAck(val token: String)

@Serializable
data class CategoryDto(val slug: String, val name: String)

@Serializable
data class CompanyDto(val slug: String, val name: String, val website: String? = null, val enabled: Boolean = true)

@Serializable
data class MetaDto(val categories: List<CategoryDto>, val companies: List<CompanyDto>, val jobRoles: List<String>, val jobLevels: List<String>)

@Serializable
data class ErrorDto(val error: String, val message: String, val details: List<String> = emptyList())

@Serializable
data class QuietHoursDto(val enabled: Boolean = true, val start: String = "22:30", val end: String = "07:00")

@Serializable
data class JobPreferencesDto(
    val enabled: Boolean = true,
    val roles: List<String> = listOf("software_engineering", "ai_engineering", "backend", "android", "cloud", "automation"),
    val levels: List<String> = listOf("internship", "fresher", "graduate_program", "entry"),
    val regions: List<String> = listOf("india"),
    val workModes: List<String> = listOf("remote", "hybrid", "onsite"),
    val maxExperienceYears: Int? = 1,
    val includeUnknownLevel: Boolean = false,
    val includeKeywords: List<String> = emptyList(),
    val excludeKeywords: List<String> = emptyList(),
    val companies: List<String> = emptyList(),
)

@Serializable
data class PreferencesDto(
    val categories: List<String> = emptyList(),
    val followedCompanies: List<String> = emptyList(),
    val mutedCompanies: List<String> = emptyList(),
    val interests: List<String> = emptyList(),
    val minRelevance: Int = 55,
    val pushMinPriority: String = "normal",
    val quietHours: QuietHoursDto = QuietHoursDto(),
    val timezone: String = "Asia/Kolkata",
    val dailyPushLimit: Int = 25,
    val jobs: JobPreferencesDto = JobPreferencesDto(),
)

@Serializable
data class TestPushResult(val devices: Int = 0, val results: List<String> = emptyList())
