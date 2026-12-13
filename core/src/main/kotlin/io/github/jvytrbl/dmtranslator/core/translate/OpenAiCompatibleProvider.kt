package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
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

/**
 * What differs between OpenAI-style chat-completions services. Endpoints and fields come from each
 * provider's official SDK (mistralai/client-python, OpenRouterTeam/typescript-sdk).
 */
class OpenAiSpec(
    val id: ProviderId,
    val baseUrl: String,
    /** Extra request fields, e.g. OpenRouter's provider routing. */
    val extra: JsonObjectBuilder.() -> Unit = {},
    /** Which entries of the model list to offer. */
    val offer: (JsonObject) -> Boolean = { true },
) {
    companion object {
        /** Mistral La Plateforme: POST /v1/chat/completions, GET /v1/models. */
        val MISTRAL = OpenAiSpec(ProviderId.MISTRAL, "https://api.mistral.ai/v1/")

        /**
         * OpenRouter: POST /api/v1/chat/completions, GET /api/v1/models. Only free models (prompt and
         * completion price "0") that answer in text only (architecture.output_modalities, which keeps out
         * e.g. music models) and accept a response format are offered, and requests may only be
         * routed to hosts that honour every parameter sent (provider.require_parameters).
         */
        val OPENROUTER = OpenAiSpec(
            ProviderId.OPENROUTER,
            "https://openrouter.ai/api/v1/",
            extra = { putJsonObject("provider") { put("require_parameters", true) } },
            offer = ::isFreeWithStructuredOutput,
        )

        internal fun isFreeWithStructuredOutput(model: JsonObject): Boolean {
            val pricing = model["pricing"] as? JsonObject ?: return false
            fun zero(name: String) = (pricing[name] as? JsonPrimitive)?.contentOrNull?.toBigDecimalOrNull()?.signum() == 0
            val params = (model["supported_parameters"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val outputs = ((model["architecture"] as? JsonObject)?.get("output_modalities") as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            return zero("prompt") && zero("completion") && outputs == listOf("text") &&
                ("response_format" in params || "structured_outputs" in params)
        }
    }
}

/** OpenRouter's free-model requests for the current UTC day. */
data class FreeDailyRequests(val limit: Long, val remaining: Long)

/** Chat completions in the OpenAI format with a JSON schema answer, for Mistral and OpenRouter. */
class OpenAiCompatibleProvider(
    private val spec: OpenAiSpec,
    private val http: OkHttpClient,
    private val apiKey: String,
    private val model: String,
    private val usage: UsageSink = UsageSink.None,
    private val baseUrl: HttpUrl = spec.baseUrl.toHttpUrl(),
) : TranslationProvider {

    override val id: ProviderId = spec.id

    override suspend fun complete(request: LlmRequest): ProviderResult {
        if (apiKey.isBlank() || !ModelIds.isValid(id, model)) return ProviderResult.Failure(ProviderError.NOT_CONFIGURED)
        val (schemaName, schema) = Schemas.groq(request.kind)
        val body = buildJsonObject {
            put("model", model)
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
            spec.extra(this)
        }
        val url = baseUrl.newBuilder().addPathSegments("chat/completions").build()
        val httpRequest = Request.Builder().url(url).header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(JSON_MEDIA)).build()

        return when (val out = http.send(httpRequest)) {
            is HttpOutcome.Failed -> ProviderResult.Failure(out.error)
            is HttpOutcome.Response ->
                if (out.code !in 200..299) {
                    usage.record(id, null)
                    ProviderResult.Failure(errorForStatus(out.code), out.code, out.retryAfterMs)
                } else {
                    parse(out.body)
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

    /** `usage`: prompt_tokens, completion_tokens (which includes any completion_tokens_details.reasoning_tokens). */
    private fun tokenUsage(root: JsonObject): TokenUsage? {
        val u = root["usage"] as? JsonObject ?: return null
        val input = u.long("prompt_tokens") ?: return null
        val completion = u.long("completion_tokens") ?: return null
        val reasoning = ((u["completion_tokens_details"] as? JsonObject)?.long("reasoning_tokens") ?: 0L).coerceAtMost(completion)
        return TokenUsage(input = input, output = completion - reasoning, thinking = reasoning)
    }

    /**
     * OpenRouter only: GET /api/v1/key -> data.free_model_daily_requests {limit, remaining, used}, the
     * account's free-model requests per UTC day (OpenRouterTeam/typescript-sdk, getCurrentKey). Sends
     * only the key, never message text. Null for other providers or on any failure.
     */
    suspend fun freeDailyRequests(): FreeDailyRequests? {
        if (id != ProviderId.OPENROUTER || apiKey.isBlank()) return null
        val url = baseUrl.newBuilder().addPathSegments("key").build()
        val out = http.send(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").get().build())
        if (out !is HttpOutcome.Response || out.code !in 200..299) return null
        val root = try {
            Schemas.envelopeJson.parseToJsonElement(out.body) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        val free = ((root?.get("data") as? JsonObject)?.get("free_model_daily_requests") as? JsonObject) ?: return null
        val limit = free.long("limit") ?: return null
        val remaining = free.long("remaining") ?: return null
        return FreeDailyRequests(limit = limit, remaining = remaining.coerceAtMost(limit))
    }

    override suspend fun listModels(): ModelListResult {
        if (apiKey.isBlank()) return ModelListResult.Failed(ProviderError.NOT_CONFIGURED)
        val url = baseUrl.newBuilder().addPathSegments("models").build()
        val out = http.send(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").get().build())
        if (out is HttpOutcome.Failed) return ModelListResult.Failed(out.error)
        out as HttpOutcome.Response
        if (out.code !in 200..299) return ModelListResult.Failed(errorForStatus(out.code), out.code)
        val root = try {
            Schemas.envelopeJson.parseToJsonElement(out.body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return ModelListResult.Failed(ProviderError.MALFORMED_ENVELOPE)
        val ids = (root["data"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter(spec.offer)
            .mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }
        return ModelListResult.Ok(ids)
    }
}
