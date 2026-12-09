package com.techpulse.api

import com.techpulse.domain.Preferences
import kotlinx.serialization.Serializable

@Serializable
data class ErrorDto(val error: String, val message: String, val details: List<String> = emptyList())

@Serializable
data class UserDto(val id: Long, val email: String?, val displayName: String?, val isAdmin: Boolean)

@Serializable
data class SessionDto(val user: UserDto, val preferences: Preferences)

@Serializable
data class JobDto(
    val officialJobId: String,
    val company: String?,
    val title: String,
    val location: String?,
    val workMode: String?,
    val employmentType: String?,
    val experience: String?,
    val level: String?,
    val eligibility: String?,
    val requiredSkills: List<String>,
    val deadline: String?,
    val applyUrl: String?,
    val status: String,
)

@Serializable
data class NotificationDto(
    val id: Long,
    val itemId: Long,
    val kind: String,
    val title: String,
    val body: String,
    val category: String,
    val company: String?,
    val priority: String,
    val relevance: Int,
    val summary: String,
    val highlights: List<String>,
    val whyItMatters: String?,
    val skills: List<String>,
    val recommendedAction: String?,
    val sourceUrl: String,
    val sourceName: String,
    val publishedAt: String?,
    val createdAt: String,
    val readAt: String?,
    val bookmarkedAt: String?,
    val aiGenerated: Boolean,
    val job: JobDto?,
    val changeSeq: Long,
)

@Serializable
data class NotificationPage(val items: List<NotificationDto>, val nextCursor: String?)

@Serializable
data class SyncResponse(val changes: List<NotificationDto>, val cursor: Long, val hasMore: Boolean, val serverTime: String)

@Serializable
data class StateChange(
    val id: Long,
    val read: Boolean? = null,
    val bookmarked: Boolean? = null,
    /** Client timestamp (ISO-8601) when the user made the change; used for last-writer-wins. */
    val at: String,
)

@Serializable
data class StateChangeBatch(val changes: List<StateChange>)

@Serializable
data class StateChangeResult(val applied: List<NotificationDto>, val notFound: List<Long>)

@Serializable
data class UnreadCountDto(val unread: Int, val byCategory: Map<String, Int>)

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
data class SourceDto(
    val id: Long,
    val slug: String,
    val name: String,
    val company: String?,
    val category: String,
    val kind: String,
    val url: String,
    val config: String,
    val fetchIntervalMinutes: Int,
    val trustLevel: Int,
    val enabled: Boolean,
    val health: String,
    val consecutiveFailures: Int,
    val lastError: String?,
    val lastSuccessAt: String?,
    val nextFetchAt: String,
)

@Serializable
data class SourceUpsert(
    val slug: String,
    val name: String,
    val company: String? = null,
    val category: String,
    val kind: String,
    val url: String,
    /** JSON object as a string, e.g. {"include_keywords":["llm"]} */
    val config: String = "{}",
    val fetchIntervalMinutes: Int = 60,
    val trustLevel: Int = 3,
    val enabled: Boolean = true,
)

@Serializable
data class FetchLogDto(
    val startedAt: String, val status: String, val httpStatus: Int?, val itemsSeen: Int, val itemsNew: Int,
    val error: String?, val durationMs: Int,
)

@Serializable
data class AiUsageDto(val todayUsd: Double, val monthUsd: Double, val callsToday: Int, val failuresToday: Int, val dailyBudgetUsd: Double, val monthlyBudgetUsd: Double, val providersConfigured: List<String>)

@Serializable
data class RunResultDto(val source: String, val ok: Boolean, val seen: Int, val new: Int, val error: String?)

@Serializable
data class TestPushRequest(val title: String = "TechPulse test", val body: String = "Push delivery is working.")

@Serializable
data class TestPushResult(val devices: Int, val results: List<String>)
