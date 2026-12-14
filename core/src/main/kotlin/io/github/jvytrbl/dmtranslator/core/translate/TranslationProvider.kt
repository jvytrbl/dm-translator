package io.github.jvytrbl.dmtranslator.core.translate

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Declaration order is also the backup order: the first other provider with a key and a model is the fallback. */
enum class ProviderId { GEMINI, GROQ, MISTRAL, OPENROUTER }

enum class ResponseKind { INCOMING, OUTGOING, SUGGEST }

enum class ThinkingLevel { OFF, MINIMAL, LOW, MEDIUM, HIGH }

/** Groq `reasoning_effort` for the openai/gpt-oss models (Groq's default is medium). */
enum class GroqEffort { LOW, MEDIUM, HIGH }

/**
 * OpenRouter `reasoning.effort` (OpenRouterTeam/typescript-sdk, ChatRequestEffort). [DEFAULT] sends no
 * reasoning field, so the model decides; [wire] is the value sent otherwise.
 */
enum class ReasoningEffort(val wire: String?) {
    DEFAULT(null), NONE("none"), MINIMAL("minimal"), LOW("low"), MEDIUM("medium"),
}

/** US dollars per million tokens, from a model list's per-token price strings. */
data class ModelPrice(val inputPerM: java.math.BigDecimal, val outputPerM: java.math.BigDecimal) {
    val free: Boolean get() = inputPerM.signum() == 0 && outputPerM.signum() == 0
}

/** One model a provider offers. [price] and [thinking] are known for OpenRouter only. */
data class ModelInfo(val id: String, val price: ModelPrice? = null, val thinking: Boolean = false)

/** Token counts a provider reported for one request: prompt sent, visible answer, hidden thinking. */
data class TokenUsage(val input: Long, val output: Long, val thinking: Long) {
    val total: Long get() = input + output + thinking
}

/** Receives one call per request that reached the provider; [usage] is null when none was reported. */
fun interface UsageSink {
    fun record(provider: ProviderId, usage: TokenUsage?)

    companion object {
        val None = UsageSink { _, _ -> }
    }
}

internal fun ProviderResult.withRate(rate: RateHeaders?): ProviderResult = when (this) {
    is ProviderResult.Success -> ProviderResult.Success(raw, rate)
    is ProviderResult.Failure -> copy(rate = rate)
}

/**
 * Receives every result that came back from a provider, for the quota tracker. [cooldownMs] is set
 * when the chain stopped using that provider for a while after a 429. Numbers only, never text.
 */
fun interface QuotaSink {
    fun record(provider: ProviderId, result: ProviderResult, cooldownMs: Long?)

    companion object {
        val None = QuotaSink { _, _, _ -> }
    }
}

internal fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }

enum class ProviderError {
    RATE_LIMITED, SERVER, AUTH, BAD_REQUEST, NOT_FOUND, NETWORK, TIMEOUT,
    /** 402: the account has no credit left for a paid model (OpenRouter). */
    NO_CREDIT,
    EMPTY_RESPONSE, BLOCKED, MALFORMED_ENVELOPE, NOT_CONFIGURED,
    /** The daily token budget is used up; no request was sent. */
    BUDGET_REACHED,
    /** Something failed inside the app itself; never shown with details. */
    UNEXPECTED,
}

class LlmRequest(val systemPrompt: String, val userContent: String, val kind: ResponseKind) {
    override fun toString(): String = "LlmRequest(kind=$kind, userLen=${userContent.length})"
}

sealed interface ProviderResult {
    /** [raw] is unvalidated model output: it must go through OutputValidator before use. */
    class Success(val raw: String, override val rate: RateHeaders? = null) : ProviderResult {
        override fun toString(): String = "Success(len=${raw.length})"
    }

    data class Failure(
        val error: ProviderError,
        val httpStatus: Int? = null,
        val retryAfterMs: Long? = null,
        override val rate: RateHeaders? = null,
    ) : ProviderResult

    /** Quota numbers the provider reported with this answer (Groq only), or null. */
    val rate: RateHeaders?
}

sealed interface ModelListResult {
    /** [info]: price and thinking support per id, where the provider reports them (OpenRouter). */
    data class Ok(val ids: List<String>, val info: Map<String, ModelInfo> = emptyMap()) : ModelListResult
    data class Failed(val error: ProviderError, val httpStatus: Int? = null) : ModelListResult
}

interface TranslationProvider {
    val id: ProviderId

    /**
     * What this provider is set up with (model, thinking, which key), so a failure only the user can
     * fix is remembered for this setup only: changing the model or key tries it again at once.
     * Never contains the key itself.
     */
    val setup: String get() = ""
    suspend fun complete(request: LlmRequest): ProviderResult
    suspend fun listModels(): ModelListResult
}

object ModelIds {
    private val GEMINI = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")
    private val GROQ = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$")
    /** OpenRouter also has "latest" aliases that start with `~`, e.g. `~vendor/model-latest`. */
    private val OPENROUTER = Regex("^~?[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$")

    fun isValid(provider: ProviderId, id: String): Boolean = when (provider) {
        ProviderId.GEMINI, ProviderId.MISTRAL -> GEMINI.matches(id)
        ProviderId.GROQ -> GROQ.matches(id) && !id.contains("..")
        ProviderId.OPENROUTER -> OPENROUTER.matches(id) && !id.contains("..")
    }
}

/** OpenRouter model id rules (openrouter.ai/docs: model variants, free models). */
object OpenRouterIds {
    /** Routing shortcuts that may end an id: `:nitro` (fastest host), `:floor` (cheapest), `:exacto`. */
    private val ROUTING = setOf("nitro", "floor", "exacto")

    /** The listed model an id refers to, without a routing shortcut. */
    fun listed(id: String): String {
        val suffix = id.substringAfterLast(':', "")
        return if (suffix in ROUTING) id.substringBeforeLast(':') else id
    }

    /** Free models end in `:free`; `openrouter/free` picks one of them. */
    fun isFree(id: String): Boolean = listed(id).let { it.endsWith(":free") || it == "openrouter/free" }
}
