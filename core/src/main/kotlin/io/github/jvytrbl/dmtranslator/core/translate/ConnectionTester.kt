package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming

sealed interface ModelCheck {
    data object Found : ModelCheck
    data class NotFound(val suggestions: List<String>) : ModelCheck
    data class ListFailed(val error: ProviderError) : ModelCheck
}

sealed interface TranslationCheck {
    data object NotRun : TranslationCheck
    class Ok(val result: ValidatedIncoming) : TranslationCheck {
        override fun toString(): String = "Ok($result)"
    }
    data class Failed(val reason: FailureReason) : TranslationCheck
}

/** [models]: what the provider offers, with prices, when it reports them (OpenRouter), for picking another. */
data class ConnectionReport(
    val provider: ProviderId,
    val model: ModelCheck,
    val translation: TranslationCheck,
    val models: List<ModelInfo> = emptyList(),
)

/**
 * Checks a provider against the live API: the model id must appear in the provider's own
 * model list, then one real sample message must survive the full validation pipeline.
 */
class ConnectionTester(
    private val config: ValidationConfig,
    private val requestConfig: RequestConfig,
    private val gate: RequestGate,
    private val log: DiagnosticsLog = DiagnosticsLog.NONE,
    private val quota: QuotaSink = QuotaSink.None,
) {
    suspend fun test(provider: TranslationProvider, modelId: String): ConnectionReport {
        val list = provider.listModels()
        val models = (list as? ModelListResult.Ok)?.let { ok -> ok.ids.mapNotNull { ok.info[it] } }.orEmpty()
        val listed = if (provider.id == ProviderId.OPENROUTER) OpenRouterIds.listed(modelId) else modelId
        val modelCheck = when (list) {
            is ModelListResult.Failed -> ModelCheck.ListFailed(list.error)
            is ModelListResult.Ok ->
                if (listed in list.ids) ModelCheck.Found
                else ModelCheck.NotFound(suggest(provider.id, list.ids))
        }
        if (modelCheck != ModelCheck.Found) return ConnectionReport(provider.id, modelCheck, TranslationCheck.NotRun, models)

        val chain = ProviderChain(provider, null, gate, requestConfig, log, quota = quota, skipBroken = false)
        val service = TranslationService(chain, config, log)
        val candidates = InputPipeline(config).prepareIncoming(listOf(SAMPLE), arabiziEnabled = false)
        val check = when (val o = service.translateIncoming(candidates).single()) {
            is IncomingOutcome.Translated -> TranslationCheck.Ok(o.result)
            is IncomingOutcome.Failed -> TranslationCheck.Failed(o.reason)
            is IncomingOutcome.Skipped -> TranslationCheck.NotRun
        }
        return ConnectionReport(provider.id, modelCheck, check, models)
    }

    private fun suggest(id: ProviderId, ids: List<String>): List<String> = when (id) {
        ProviderId.GEMINI -> ids.filter { it.contains("flash") }.sorted()
        // Saba (built for Arabic) first.
        ProviderId.MISTRAL -> ids.sortedWith(compareBy<String> { !it.contains("saba") }.thenBy { it })
        ProviderId.GROQ -> ids.sorted()
        // Free ones only here; paid ones are picked from the full list, with their prices.
        ProviderId.OPENROUTER -> ids.filter(OpenRouterIds::isFree).sorted()
    }.take(MAX_SUGGESTIONS)

    companion object {
        /** A real sample from the brief. */
        const val SAMPLE = "خايس هنا"
        private const val MAX_SUGGESTIONS = 12
    }
}
