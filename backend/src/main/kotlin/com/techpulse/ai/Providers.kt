package com.techpulse.ai

import com.techpulse.config.AiConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Duration

data class AiCompletion(val text: String, val inputTokens: Int, val outputTokens: Int)

class AiProviderException(message: String, val retryable: Boolean) : Exception(message)

/** Provider-independent completion interface. Implementations must return JSON text matching [schema]. */
interface AiProvider {
    val name: String
    val model: String
    val isConfigured: Boolean
    fun complete(system: String, user: String, schema: JsonObject): AiCompletion
    fun costUsd(inputTokens: Int, outputTokens: Int): Double
}

private val JSON_MEDIA = "application/json".toMediaType()
private val AiJson = Json { ignoreUnknownKeys = true }

private fun httpClient(timeoutSeconds: Int) = OkHttpClient.Builder()
    .connectTimeout(Duration.ofSeconds(10))
    .readTimeout(Duration.ofSeconds(timeoutSeconds.toLong()))
    .callTimeout(Duration.ofSeconds(timeoutSeconds.toLong() + 10))
    .build()

/** Short in-call retries for transient overload (429/502/503/504); longer outages fall through to the next provider. */
private val TRANSIENT_DELAYS_MS = longArrayOf(2_000, 6_000)

private fun postJson(client: OkHttpClient, url: String, headers: Map<String, String>, body: JsonObject): JsonObject {
    val req = Request.Builder().url(url).post(body.toString().toRequestBody(JSON_MEDIA)).apply {
        headers.forEach { (k, v) -> header(k, v) }
    }.build()
    var attempt = 0
    while (true) {
        try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body.string()
                if (resp.isSuccessful) return AiJson.parseToJsonElement(text).jsonObject
                val transient = resp.code == 429 || resp.code == 502 || resp.code == 503 || resp.code == 504
                if (transient && attempt < TRANSIENT_DELAYS_MS.size) {
                    val retryAfterMs = resp.header("Retry-After")?.toLongOrNull()?.times(1000)?.coerceAtMost(10_000)
                    Thread.sleep(retryAfterMs ?: TRANSIENT_DELAYS_MS[attempt])
                    attempt++
                    return@use null
                }
                // Never include request headers (API keys) in errors; response bodies are short error descriptions.
                throw AiProviderException("HTTP ${resp.code}: ${text.take(300)}", retryable = resp.code == 429 || resp.code >= 500)
            }
        } catch (e: IOException) {
            throw AiProviderException("network error: ${e.message}", retryable = true)
        }
    }
}

class GeminiProvider(private val cfg: AiConfig) : AiProvider {
    override val name = "gemini"
    override val model = cfg.geminiModel
    override val isConfigured = !cfg.geminiApiKey.isNullOrBlank()
    private val client = httpClient(cfg.timeoutSeconds)

    override fun complete(system: String, user: String, schema: JsonObject): AiCompletion {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", user) } }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.2)
                put("maxOutputTokens", 2048)
                put("responseMimeType", "application/json")
                put("responseSchema", toGeminiSchema(schema))
            }
        }
        val res = postJson(client, "${cfg.geminiBaseUrl}/models/$model:generateContent", mapOf("x-goog-api-key" to cfg.geminiApiKey!!), body)
        val candidate = res["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw AiProviderException("no candidates (blocked: ${res["promptFeedback"]})", retryable = false)
        val finish = candidate["finishReason"]?.jsonPrimitive?.contentOrNull
        if (finish != null && finish != "STOP") throw AiProviderException("finishReason=$finish", retryable = finish == "MAX_TOKENS")
        val text = candidate["content"]?.jsonObject?.get("parts")?.jsonArray
            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "" }
            ?: throw AiProviderException("empty content", retryable = false)
        val usage = res["usageMetadata"]?.jsonObject
        val input = usage?.get("promptTokenCount")?.jsonPrimitive?.intOrNull ?: 0
        val output = (usage?.get("candidatesTokenCount")?.jsonPrimitive?.intOrNull ?: 0) +
            (usage?.get("thoughtsTokenCount")?.jsonPrimitive?.intOrNull ?: 0)
        return AiCompletion(text, input, output)
    }

    override fun costUsd(inputTokens: Int, outputTokens: Int) =
        inputTokens / 1e6 * cfg.geminiPriceInPerMTok + outputTokens / 1e6 * cfg.geminiPriceOutPerMTok

    companion object {
        /** Converts the JSON-Schema subset we use into Gemini's OpenAPI-style schema. */
        fun toGeminiSchema(s: JsonObject): JsonObject = buildJsonObject {
            val typeEl = s["type"]
            val types = when (typeEl) {
                is JsonArray -> typeEl.map { it.jsonPrimitive.content }
                is JsonPrimitive -> listOf(typeEl.content)
                else -> listOf("string")
            }
            val main = types.first { it != "null" }
            put("type", main.uppercase())
            if ("null" in types) put("nullable", true)
            s["enum"]?.let { put("enum", it) }
            s["description"]?.let { put("description", it) }
            s["properties"]?.jsonObject?.let { props ->
                putJsonObject("properties") { props.forEach { (k, v) -> put(k, toGeminiSchema(v.jsonObject)) } }
            }
            s["required"]?.let { put("required", it) }
            s["items"]?.let { put("items", toGeminiSchema(it.jsonObject)) }
        }
    }
}

class OpenAiProvider(private val cfg: AiConfig) : AiProvider {
    override val name = "openai"
    override val model = cfg.openAiModel
    override val isConfigured = !cfg.openAiApiKey.isNullOrBlank()
    private val client = httpClient(cfg.timeoutSeconds)

    override fun complete(system: String, user: String, schema: JsonObject): AiCompletion {
        val body = buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
            put("max_completion_tokens", 4096)
            putJsonObject("response_format") {
                put("type", "json_schema")
                putJsonObject("json_schema") {
                    put("name", "techpulse_output")
                    put("strict", true)
                    put("schema", schema)
                }
            }
        }
        val res = postJson(client, "${cfg.openAiBaseUrl}/chat/completions", mapOf("Authorization" to "Bearer ${cfg.openAiApiKey}"), body)
        val choice = res["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw AiProviderException("no choices", retryable = false)
        val message = choice["message"]?.jsonObject
        message?.get("refusal")?.jsonPrimitive?.contentOrNull?.let { throw AiProviderException("refusal: $it", retryable = false) }
        val finish = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
        if (finish != null && finish != "stop") throw AiProviderException("finish_reason=$finish", retryable = false)
        val text = message?.get("content")?.jsonPrimitive?.contentOrNull ?: throw AiProviderException("empty content", retryable = false)
        val usage = res["usage"]?.jsonObject
        return AiCompletion(
            text,
            usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0,
            usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    override fun costUsd(inputTokens: Int, outputTokens: Int) =
        inputTokens / 1e6 * cfg.openAiPriceInPerMTok + outputTokens / 1e6 * cfg.openAiPriceOutPerMTok
}

/** Small JSON-Schema builder helpers (OpenAI strict mode: every property required, no extras). */
object Schemas {
    fun obj(vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { props.forEach { add(it.first) } }
        put("additionalProperties", false)
    }

    fun string(description: String, nullable: Boolean = false, enum: List<String>? = null) = buildJsonObject {
        if (nullable) putJsonArray("type") { add("string"); add("null") } else put("type", "string")
        put("description", description)
        enum?.let { values -> putJsonArray("enum") { values.forEach { add(it) } } }
    }

    fun integer(description: String) = buildJsonObject { put("type", "integer"); put("description", description) }
    fun boolean(description: String) = buildJsonObject { put("type", "boolean"); put("description", description) }
    fun stringArray(description: String) = buildJsonObject {
        put("type", "array"); put("description", description)
        put("items", buildJsonObject { put("type", "string") } as JsonElement)
    }
}
