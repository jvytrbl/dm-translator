package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import java.math.BigDecimal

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
    /** Price and thinking support of a model list entry, where the list reports them. */
    val describe: (JsonObject) -> ModelInfo? = { null },
    /** Path of the model list, under [baseUrl]. */
    val modelsPath: String = "models",
) {
    companion object {
        /** Mistral La Plateforme: POST /v1/chat/completions, GET /v1/models. */
        val MISTRAL = OpenAiSpec(ProviderId.MISTRAL, "https://api.mistral.ai/v1/")

        /**
         * OpenRouter: POST /api/v1/chat/completions, GET /api/v1/models/user: the model list filtered by the
         * account's provider preferences and privacy settings (OpenRouterTeam/typescript-sdk,
         * modelsListForUser), so a model the account can't route to isn't offered. Free and paid models are offered
         * if they answer in text only (architecture.output_modalities, which keeps out e.g. music models),
         * accept a response format, and have a real price (routers such as openrouter/auto report "-1").
         * Requests may only be routed to hosts that honour every parameter sent (provider.require_parameters).
         */
        val OPENROUTER = OpenAiSpec(
            ProviderId.OPENROUTER,
            "https://openrouter.ai/api/v1/",
            extra = { putJsonObject("provider") { put("require_parameters", true) } },
            offer = ::isTextWithStructuredOutput,
            describe = ::openRouterInfo,
            modelsPath = "models/user",
        )

        /** Pricing is in US dollars per token, as decimal strings (OpenRouter models API). */
        private fun price(model: JsonObject, name: String): BigDecimal? =
            ((model["pricing"] as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull?.toBigDecimalOrNull()

        private fun strings(value: JsonElement?): List<String> =
            (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

        internal fun isTextWithStructuredOutput(model: JsonObject): Boolean {
            val prompt = price(model, "prompt") ?: return false
            val completion = price(model, "completion") ?: return false
            val params = strings(model["supported_parameters"])
            val outputs = strings((model["architecture"] as? JsonObject)?.get("output_modalities"))
            return prompt.signum() >= 0 && completion.signum() >= 0 && outputs == listOf("text") &&
                ("response_format" in params || "structured_outputs" in params)
        }

        private val MILLION = BigDecimal(1_000_000)

        internal fun openRouterInfo(model: JsonObject): ModelInfo? {
            val id = (model["id"] as? JsonPrimitive)?.contentOrNull ?: return null
            val prompt = price(model, "prompt") ?: return null
            val completion = price(model, "completion") ?: return null
            return ModelInfo(
                id = id,
                price = ModelPrice(prompt.multiply(MILLION).stripTrailingZeros(), completion.multiply(MILLION).stripTrailingZeros()),
                thinking = "reasoning" in strings(model["supported_parameters"]),
            )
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
    /** OpenRouter only: sent as `reasoning.effort` unless it is [ReasoningEffort.DEFAULT]. */
    private val effort: ReasoningEffort = ReasoningEffort.DEFAULT,
) : TranslationProvider {

    override val id: ProviderId = spec.id

    override val setup: String get() = "$model|$effort|${apiKey.hashCode()}"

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
            effort.wire?.takeIf { id == ProviderId.OPENROUTER }?.let { e -> putJsonObject("reasoning") { put("effort", e) } }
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
        val url = baseUrl.newBuilder().addPathSegments(spec.modelsPath).build()
        val out = http.send(Request.Builder().url(url).header("Authorization", "Bearer $apiKey").get().build())
        if (out is HttpOutcome.Failed) return ModelListResult.Failed(out.error)
        out as HttpOutcome.Response
        if (out.code !in 200..299) return ModelListResult.Failed(errorForStatus(out.code), out.code)
        val root = try {
            Schemas.envelopeJson.parseToJsonElement(out.body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return ModelListResult.Failed(ProviderError.MALFORMED_ENVELOPE)
        val offered = (root["data"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter(spec.offer)
        val ids = offered.mapNotNull { (it["id"] as? JsonPrimitive)?.contentOrNull }
        val info = offered.mapNotNull(spec.describe).associateBy { it.id }
        return ModelListResult.Ok(ids, info)
    }
}
