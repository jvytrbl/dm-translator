package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.TranslationProvider

class FakeProvider(override val id: ProviderId, private val now: () -> Long = { 0L }) : TranslationProvider {
    val requests = mutableListOf<LlmRequest>()
    val callTimes = mutableListOf<Long>()
    private val script = ArrayDeque<ProviderResult>()

    fun succeed(raw: String) = apply { script.addLast(ProviderResult.Success(raw)) }
    fun fail(error: ProviderError, status: Int? = null, retryAfterMs: Long? = null) =
        apply { script.addLast(ProviderResult.Failure(error, status, retryAfterMs)) }

    override suspend fun complete(request: LlmRequest): ProviderResult {
        requests += request
        callTimes += now()
        return script.removeFirstOrNull() ?: error("FakeProvider ${id.name}: no scripted response left")
    }

    var models: ModelListResult = ModelListResult.Ok(emptyList())

    override suspend fun listModels(): ModelListResult = models
}
