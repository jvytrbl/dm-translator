package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Gemini API, REST generateContent on v1beta. */
class GeminiProvider(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val model: String,
    private val thinkingLevel: ThinkingLevel,
    private val usage: UsageSink = UsageSink.None,
    private val baseUrl: HttpUrl = DEFAULT_BASE.toHttpUrl(),
) : TranslationProvider {

    override val id: ProviderId = ProviderId.GEMINI

    override val setup: String get() = "$model|$thinkingLevel|${apiKey.hashCode()}"

    override suspend fun complete(request: LlmRequest): ProviderResult {
        if (apiKey.isBlank() || !ModelIds.isValid(id, model)) return ProviderResult.Failure(ProviderError.NOT_CONFIGURED)
        val url = baseUrl.newBuilder().addPathSegments("v1beta/models").addPathSegment("$model:generateContent").build()
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", request.systemPrompt) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", request.userContent) } }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseSchema", Schemas.gemini(request.kind))
                if (thinkingLevel != ThinkingLevel.OFF) putJsonObject("thinkingConfig") { put("thinkingLevel", thinkingLevel.name) }
            }
        }
        val httpRequest = Request.Builder().url(url).header(KEY_HEADER, apiKey)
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

        val candidates = root["candidates"] as? JsonArray
        if (candidates.isNullOrEmpty()) {
            val blocked = (root["promptFeedback"] as? JsonObject)?.get("blockReason") != null
            return ProviderResult.Failure(if (blocked) ProviderError.BLOCKED else ProviderError.EMPTY_RESPONSE)
        }
        val first = candidates[0] as? JsonObject ?: return ProviderResult.Failure(ProviderError.MALFORMED_ENVELOPE)
        val parts = ((first["content"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val text = parts.mapNotNull { p ->
            val o = p as? JsonObject ?: return@mapNotNull null
            if ((o["thought"] as? JsonPrimitive)?.booleanOrNull == true) null else (o["text"] as? JsonPrimitive)?.contentOrNull
        }.joinToString("")
        if (text.isBlank()) {
            val finish = (first["finishReason"] as? JsonPrimitive)?.contentOrNull
            return ProviderResult.Failure(if (finish in BLOCK_FINISH_REASONS) ProviderError.BLOCKED else ProviderError.EMPTY_RESPONSE)
        }
        return ProviderResult.Success(text)
    }

    /** `usageMetadata`: thoughtsTokenCount is reported separately from candidatesTokenCount. */
    private fun tokenUsage(root: JsonObject): TokenUsage? {
        val u = root["usageMetadata"] as? JsonObject ?: return null
        val input = u.long("promptTokenCount") ?: return null
        return TokenUsage(input = input, output = u.long("candidatesTokenCount") ?: 0L, thinking = u.long("thoughtsTokenCount") ?: 0L)
    }

    override suspend fun listModels(): ModelListResult {
        if (apiKey.isBlank()) return ModelListResult.Failed(ProviderError.NOT_CONFIGURED)
        val ids = ArrayList<String>()
        var pageToken: String? = null
        repeat(MAX_PAGES) {
            val url = baseUrl.newBuilder().addPathSegments("v1beta/models")
                .addQueryParameter("pageSize", PAGE_SIZE.toString())
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val out = http.send(Request.Builder().url(url).header(KEY_HEADER, apiKey).get().build())
            if (out is HttpOutcome.Failed) return ModelListResult.Failed(out.error)
            out as HttpOutcome.Response
            if (out.code !in 200..299) return ModelListResult.Failed(errorForStatus(out.code), out.code)
            val root = try {
                Schemas.envelopeJson.parseToJsonElement(out.body) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return ModelListResult.Failed(ProviderError.MALFORMED_ENVELOPE)
            (root["models"] as? JsonArray).orEmpty().forEach { m ->
                val o = m as? JsonObject ?: return@forEach
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                val methods = (o["supportedGenerationMethods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                if ("generateContent" in methods) ids += name.removePrefix("models/")
            }
            pageToken = (root["nextPageToken"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
            if (pageToken == null) return ModelListResult.Ok(ids)
        }
        return ModelListResult.Ok(ids)
    }

    companion object {
        const val DEFAULT_BASE = "https://generativelanguage.googleapis.com/"
        const val DEFAULT_MODEL = "gemini-3.5-flash"
        private const val KEY_HEADER = "x-goog-api-key"
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 10
        private val BLOCK_FINISH_REASONS = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")
    }
}
