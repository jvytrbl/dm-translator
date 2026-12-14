package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Groq, OpenAI-compatible chat completions. */
class GroqProvider(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val model: String,
    private val effort: GroqEffort = GroqEffort.LOW,
    private val usage: UsageSink = UsageSink.None,
    private val baseUrl: HttpUrl = DEFAULT_BASE.toHttpUrl(),
) : TranslationProvider {

    override val id: ProviderId = ProviderId.GROQ

    override val setup: String get() = "$model|$effort|${apiKey.hashCode()}"

    override suspend fun complete(request: LlmRequest): ProviderResult {
        if (apiKey.isBlank() || !ModelIds.isValid(id, model)) return ProviderResult.Failure(ProviderError.NOT_CONFIGURED)
        val (schemaName, schema) = Schemas.groq(request.kind)
        val body = buildJsonObject {
            put("model", model)
            // Only the gpt-oss models accept low/medium/high; other models reject unsupported values.
            if (model.startsWith(GPT_OSS_PREFIX)) put("reasoning_effort", effort.name.lowercase())
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", request.systemPrompt) }
                addJsonObject { put("role", "user"); put("content", request.userContent) }
            }
            putJsonObject("response_format") {
                put("type", "json_schema")
                putJsonObject("json_schema") {
                    put("name", schemaName)
                    put("schema", schema)
                    put("strict", false)
                }
            }
        }
        val url = baseUrl.newBuilder().addPathSegments("openai/v1/chat/completions").build()
        val httpRequest = Request.Builder().url(url).header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(JSON_MEDIA)).build()

        return when (val out = http.send(httpRequest)) {
            is HttpOutcome.Failed -> ProviderResult.Failure(out.error)
            is HttpOutcome.Response ->
                if (out.code !in 200..299) {
                    usage.record(id, null)
                    ProviderResult.Failure(errorForStatus(out.code), out.code, out.retryAfterMs, out.rate)
                } else {
                    parse(out.body).withRate(out.rate)
                }
        }
    }

    private fun parse(body: String): ProviderResult {
        val root = try {
            Schemas.envelopeJson.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        usage.record(id, root?.let(::tokenUsage))
        if (root == null) return ProviderResult.Failure(ProviderError.MALFORMED_ENVELOPE)
        val choices = root["choices"] as? JsonArray
        val message = ((choices?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject)
        val content = (message?.get("content") as? JsonPrimitive)?.contentOrNull
        if (content.isNullOrBlank()) return ProviderResult.Failure(ProviderError.EMPTY_RESPONSE)
        return ProviderResult.Success(content)
    }

    /** `usage`: completion_tokens includes reasoning_tokens, so the visible answer is the difference. */
    private fun tokenUsage(root: JsonObject): TokenUsage? {
        val u = root["usage"] as? JsonObject ?: return null
        val input = u.long("prompt_tokens") ?: return null
        val completion = u.long("completion_tokens") ?: return null
        val reasoning = ((u["completion_tokens_details"] as? JsonObject)?.long("reasoning_tokens") ?: 0L).coerceAtMost(completion)
        return TokenUsage(input = input, output = completion - reasoning, thinking = reasoning)
    }

    override suspend fun listModels(): ModelListResult {
        if (apiKey.isBlank()) return ModelListResult.Failed(ProviderError.NOT_CONFIGURED)
        val url = baseUrl.newBuilder().addPathSegments("openai/v1/models").build()
        val out = http.send(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").get().build())
        if (out is HttpOutcome.Failed) return ModelListResult.Failed(out.error)
        out as HttpOutcome.Response
        if (out.code !in 200..299) return ModelListResult.Failed(errorForStatus(out.code), out.code)
        val root = try {
            Schemas.envelopeJson.parseToJsonElement(out.body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return ModelListResult.Failed(ProviderError.MALFORMED_ENVELOPE)
        val ids = (root["data"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }
        return ModelListResult.Ok(ids)
    }

    companion object {
        const val DEFAULT_BASE = "https://api.groq.com/"
        const val DEFAULT_MODEL = "openai/gpt-oss-20b"
        private const val GPT_OSS_PREFIX = "openai/gpt-oss-"
    }
}
