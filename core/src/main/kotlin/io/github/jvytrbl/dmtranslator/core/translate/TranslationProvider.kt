package io.github.jvytrbl.dmtranslator.core.translate

enum class ProviderId { GEMINI, GROQ }

enum class ResponseKind { INCOMING, OUTGOING }

enum class ThinkingLevel { OFF, MINIMAL, LOW, MEDIUM, HIGH }

enum class ProviderError {
    RATE_LIMITED, SERVER, AUTH, BAD_REQUEST, NOT_FOUND, NETWORK, TIMEOUT,
    EMPTY_RESPONSE, BLOCKED, MALFORMED_ENVELOPE, NOT_CONFIGURED,
    /** Something failed inside the app itself; never shown with details. */
    UNEXPECTED,
}

class LlmRequest(val systemPrompt: String, val userContent: String, val kind: ResponseKind) {
    override fun toString(): String = "LlmRequest(kind=$kind, userLen=${userContent.length})"
}

sealed interface ProviderResult {
    /** [raw] is unvalidated model output: it must go through OutputValidator before use. */
    class Success(val raw: String) : ProviderResult {
        override fun toString(): String = "Success(len=${raw.length})"
    }

    data class Failure(val error: ProviderError, val httpStatus: Int? = null, val retryAfterMs: Long? = null) : ProviderResult
}

sealed interface ModelListResult {
    data class Ok(val ids: List<String>) : ModelListResult
    data class Failed(val error: ProviderError, val httpStatus: Int? = null) : ModelListResult
}

interface TranslationProvider {
    val id: ProviderId
    suspend fun complete(request: LlmRequest): ProviderResult
    suspend fun listModels(): ModelListResult
}

object ModelIds {
    private val GEMINI = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")
    private val GROQ = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$")

    fun isValid(provider: ProviderId, id: String): Boolean = when (provider) {
        ProviderId.GEMINI -> GEMINI.matches(id)
        ProviderId.GROQ -> GROQ.matches(id) && !id.contains("..")
    }
}
