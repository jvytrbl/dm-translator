package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.input.IncomingCandidate
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import io.github.jvytrbl.dmtranslator.core.input.OutgoingInput
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.log.LogEvent
import io.github.jvytrbl.dmtranslator.core.validate.IncomingValidation
import io.github.jvytrbl.dmtranslator.core.validate.OutgoingValidation
import io.github.jvytrbl.dmtranslator.core.validate.OutputValidator
import io.github.jvytrbl.dmtranslator.core.validate.SentMessage
import io.github.jvytrbl.dmtranslator.core.validate.SuggestValidation
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedOutgoing
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedSuggestion
import io.github.jvytrbl.dmtranslator.core.validate.ValidationFailure

sealed interface FailureReason {
    /**
     * [provider]: the one whose error is shown; [tried]: every provider tried, in order (empty if unknown);
     * [errors]: what each one in [tried] failed with, in the same order.
     */
    data class Provider(
        val error: ProviderError,
        val provider: ProviderId? = null,
        val tried: List<ProviderId> = emptyList(),
        val errors: List<ProviderError> = emptyList(),
    ) : FailureReason
    data class Validation(val failure: ValidationFailure) : FailureReason
}

internal fun ChainResult.Failure.reason() = FailureReason.Provider(error, provider, tried, errors)

sealed interface IncomingOutcome {
    val candidate: IncomingCandidate

    /** [answered]: which translator produced it and how long that took (null if unknown). */
    class Translated(override val candidate: IncomingCandidate, val result: ValidatedIncoming, val answered: Answered? = null) : IncomingOutcome {
        override fun toString(): String = "Translated($result)"
    }

    /** Shown as "couldn't translate" with the original text. */
    class Failed(override val candidate: IncomingCandidate, val reason: FailureReason) : IncomingOutcome {
        override fun toString(): String = "Failed($reason)"
    }

    /** Over the batch cap; not sent. */
    class Skipped(override val candidate: IncomingCandidate) : IncomingOutcome {
        override fun toString(): String = "Skipped"
    }
}

sealed interface OutgoingOutcome {
    class Translated(val result: ValidatedOutgoing) : OutgoingOutcome {
        override fun toString(): String = "Translated($result)"
    }

    data class Failed(val reason: FailureReason) : OutgoingOutcome

    sealed interface InputRejected : OutgoingOutcome {
        data object Empty : InputRejected
        data class TooLong(val maxChars: Int) : InputRejected
    }
}

sealed interface SuggestOutcome {
    class Suggested(val replies: List<ValidatedSuggestion>) : SuggestOutcome {
        override fun toString(): String = "Suggested(${replies.size})"
    }

    data class Failed(val reason: FailureReason) : SuggestOutcome

    /** No friend message to reply to. */
    data object NoContext : SuggestOutcome
}

/**
 * What a reader of the outgoing translation would understand, produced by an independent
 * incoming-style call (not the model's own claim about what it wrote).
 */
sealed interface BackTranslation {
    /** [partial] is true when only the first part of a long reply could be checked. */
    class Checked(val result: ValidatedIncoming, val partial: Boolean) : BackTranslation {
        override fun toString(): String = "Checked($result, partial=$partial)"
    }

    /** The meaning couldn't be checked; the translation itself is still valid and usable. */
    data class Unavailable(val reason: FailureReason?) : BackTranslation
}

/**
 * The only path from text to a displayable translation:
 * sanitize + gate (pipeline) -> provider chain -> OutputValidator -> one corrective retry -> fail safe.
 */
class TranslationService(
    private val chain: ProviderChain,
    private val config: ValidationConfig,
    private val log: DiagnosticsLog = DiagnosticsLog.NONE,
    private val validator: OutputValidator = OutputValidator(config),
    private val pipeline: InputPipeline = InputPipeline(config),
    private val prompts: PromptBuilder = PromptBuilder(),
) {

    private sealed interface OutgoingAttempt {
        data class ProviderFailed(val reason: FailureReason.Provider) : OutgoingAttempt
        class Ok(val valid: OutgoingValidation.Valid) : OutgoingAttempt
        data class Rejected(val reason: ValidationFailure) : OutgoingAttempt
    }

    private fun OutgoingValidation.Rejected.asAttempt(): OutgoingAttempt = OutgoingAttempt.Rejected(reason)

    private fun OutgoingAttempt.toOutcome(): OutgoingOutcome = when (this) {
        is OutgoingAttempt.ProviderFailed -> OutgoingOutcome.Failed(reason)
        is OutgoingAttempt.Ok -> OutgoingOutcome.Translated(valid.result)
        is OutgoingAttempt.Rejected -> OutgoingOutcome.Failed(FailureReason.Validation(reason))
    }

    private sealed interface Attempt {
        data class ProviderFailed(val reason: FailureReason.Provider) : Attempt
        data class Validated(val validation: IncomingValidation, val answered: Answered) : Attempt
    }

    /**
     * [quick]: ask for no slang notes (shorter answer, faster). [romanize]: ask for pronunciation of the original.
     * See [Prompts.incomingSystem].
     */
    suspend fun translateIncoming(
        candidates: List<IncomingCandidate>,
        quick: Boolean = false,
        romanize: Boolean = false,
        context: List<String> = emptyList(),
    ): List<IncomingOutcome> {
        if (candidates.isEmpty()) return emptyList()
        val batch = candidates.takeLast(config.maxBatchSize)
        val skipped = candidates.dropLast(batch.size)
        if (skipped.isNotEmpty()) log.log(LogEvent.BATCH_CAPPED)

        val sent = batch.mapIndexed { i, c -> SentMessage("m${i + 1}", c.text, c.source) }
        val candidateById = sent.zip(batch).associate { (s, c) -> s.id to c }
        val outcomes = HashMap<String, IncomingOutcome>()

        fun failAll(ids: Collection<String>, reason: FailureReason) {
            log.log(LogEvent.GAVE_UP, ids = ids.toList(), reason = reason.enumValue())
            ids.forEach { outcomes[it] = IncomingOutcome.Failed(candidateById.getValue(it), reason) }
        }

        fun accept(valid: Map<String, ValidatedIncoming>, answered: Answered) =
            valid.forEach { (id, v) -> outcomes[id] = IncomingOutcome.Translated(candidateById.getValue(id), v, answered) }

        val prompt = Prompts.incomingSystem(quick, romanize)
        when (val first = attemptIncoming(sent, null, prompt, context)) {
            is Attempt.ProviderFailed -> failAll(candidateById.keys, first.reason)
            is Attempt.Validated -> when (val v = first.validation) {
                is IncomingValidation.BatchRejected -> {
                    log.log(LogEvent.VALIDATION_FAILED, ids = sent.map { it.id }, reason = v.reason)
                    log.log(LogEvent.CORRECTIVE_RETRY, ids = sent.map { it.id }, reason = v.reason)
                    retryIncoming(sent, v.reason, prompt, context, ::accept, ::failAll)
                }
                is IncomingValidation.Checked -> {
                    accept(v.valid, first.answered)
                    if (v.rejected.isNotEmpty()) {
                        v.rejected.forEach { (id, r) -> log.log(LogEvent.VALIDATION_FAILED, ids = listOf(id), reason = r) }
                        val subset = sent.filter { it.id in v.rejected }
                        val reason = v.rejected.values.groupingBy { it }.eachCount().maxBy { it.value }.key
                        log.log(LogEvent.CORRECTIVE_RETRY, ids = subset.map { it.id }, reason = reason)
                        retryIncoming(subset, reason, prompt, context, ::accept, ::failAll, previous = v.rejected)
                    }
                }
            }
        }

        val sentOutcomes = sent.map { outcomes.getValue(it.id) }
        return skipped.map { IncomingOutcome.Skipped(it) } + sentOutcomes
    }

    private suspend fun retryIncoming(
        subset: List<SentMessage>,
        correction: ValidationFailure,
        prompt: String,
        context: List<String>,
        accept: (Map<String, ValidatedIncoming>, Answered) -> Unit,
        failAll: (Collection<String>, FailureReason) -> Unit,
        previous: Map<String, ValidationFailure> = emptyMap(),
    ) {
        val ids = subset.map { it.id }
        when (val second = attemptIncoming(subset, correction, prompt, context)) {
            is Attempt.ProviderFailed ->
                if (previous.isEmpty()) failAll(ids, second.reason)
                else previous.forEach { (id, r) -> failAll(listOf(id), FailureReason.Validation(r)) }
            is Attempt.Validated -> when (val v = second.validation) {
                is IncomingValidation.BatchRejected -> failAll(ids, FailureReason.Validation(v.reason))
                is IncomingValidation.Checked -> {
                    accept(v.valid, second.answered)
                    v.rejected.forEach { (id, r) -> failAll(listOf(id), FailureReason.Validation(r)) }
                }
            }
        }
    }

    private suspend fun attemptIncoming(sent: List<SentMessage>, correction: ValidationFailure?, system: String, context: List<String>): Attempt {
        val request = LlmRequest(system, prompts.incomingUser(sent, correction, context), ResponseKind.INCOMING)
        val accept = { raw: String -> (validator.validateIncoming(raw, sent) as? IncomingValidation.Checked)?.rejected?.isEmpty() == true }
        return when (val r = chain.complete(request, accept)) {
            is ChainResult.Failure -> Attempt.ProviderFailed(r.reason())
            is ChainResult.Success -> Attempt.Validated(validator.validateIncoming(r.raw, sent), r.answered)
        }
    }

    suspend fun translateOutgoing(raw: String?, target: TargetLang): OutgoingOutcome {
        val text = when (val input = pipeline.prepareOutgoing(raw)) {
            OutgoingInput.Empty -> return OutgoingOutcome.InputRejected.Empty
            is OutgoingInput.TooLong -> return OutgoingOutcome.InputRejected.TooLong(input.maxChars)
            is OutgoingInput.Ok -> input.text
        }
        val first = attemptOutgoing(text, target, correction = null)
        val reason = (first as? OutgoingAttempt.Rejected)?.reason ?: return first.toOutcome()
        log.log(LogEvent.VALIDATION_FAILED, reason = reason)
        log.log(LogEvent.CORRECTIVE_RETRY, reason = reason)
        val second = attemptOutgoing(text, target, correction = reason)
        if (second is OutgoingAttempt.Rejected) log.log(LogEvent.GAVE_UP, reason = second.reason)
        return second.toOutcome()
    }

    private suspend fun attemptOutgoing(text: String, target: TargetLang, correction: ValidationFailure?): OutgoingAttempt {
        val request = LlmRequest(Prompts.outgoingSystem(target), prompts.outgoingUser(text, target, correction), ResponseKind.OUTGOING)
        val accept = { raw: String -> validator.validateOutgoing(raw, text, target) is OutgoingValidation.Valid }
        return when (val r = chain.complete(request, accept)) {
            is ChainResult.Failure -> OutgoingAttempt.ProviderFailed(r.reason())
            is ChainResult.Success -> when (val v = validator.validateOutgoing(r.raw, text, target)) {
                is OutgoingValidation.Valid -> OutgoingAttempt.Ok(v)
                is OutgoingValidation.Rejected -> v.asAttempt()
            }
        }
    }

    /**
     * Up to [ValidationConfig.suggestionCount] short replies to the newest of [context] (the friend's sanitized
     * messages, oldest first), in [target]. Same safety path as translations: validator, one corrective retry.
     */
    suspend fun suggestReplies(context: List<IncomingCandidate>, target: TargetLang): SuggestOutcome {
        val recent = context.takeLast(config.suggestionContextMessages).map { it.text }
        if (recent.isEmpty()) return SuggestOutcome.NoContext
        val first = attemptSuggest(recent, target, correction = null)
        val reason = (first as? SuggestOutcome.Failed)?.reason as? FailureReason.Validation ?: return first
        log.log(LogEvent.CORRECTIVE_RETRY, reason = reason.failure)
        val second = attemptSuggest(recent, target, correction = reason.failure)
        if (second is SuggestOutcome.Failed) log.log(LogEvent.GAVE_UP, reason = second.reason.enumValue())
        return second
    }

    private suspend fun attemptSuggest(recent: List<String>, target: TargetLang, correction: ValidationFailure?): SuggestOutcome {
        val request = LlmRequest(
            Prompts.suggestSystem(target, config.suggestionCount),
            prompts.suggestUser(recent, target, correction),
            ResponseKind.SUGGEST,
        )
        val accept = { raw: String -> validator.validateSuggestions(raw, target) is SuggestValidation.Valid }
        return when (val r = chain.complete(request, accept)) {
            is ChainResult.Failure -> SuggestOutcome.Failed(r.reason())
            is ChainResult.Success -> when (val v = validator.validateSuggestions(r.raw, target)) {
                is SuggestValidation.Valid -> SuggestOutcome.Suggested(v.replies)
                is SuggestValidation.Rejected -> {
                    log.log(LogEvent.VALIDATION_FAILED, reason = v.reason)
                    SuggestOutcome.Failed(FailureReason.Validation(v.reason))
                }
            }
        }
    }

    /**
     * Translates validated outgoing text back to English through the full incoming path
     * (sanitize, language gate, provider, validator, one corrective retry).
     */
    suspend fun backTranslate(outgoing: ValidatedOutgoing): BackTranslation {
        val candidate = pipeline.prepareIncoming(listOf(outgoing.text), arabiziEnabled = false).singleOrNull()
            ?: return BackTranslation.Unavailable(null)
        return when (val o = translateIncoming(listOf(candidate)).single()) {
            is IncomingOutcome.Translated -> BackTranslation.Checked(o.result, partial = candidate.truncated)
            is IncomingOutcome.Failed -> BackTranslation.Unavailable(o.reason)
            is IncomingOutcome.Skipped -> BackTranslation.Unavailable(null)
        }
    }

    private fun FailureReason.enumValue(): Enum<*> = when (this) {
        is FailureReason.Provider -> error
        is FailureReason.Validation -> failure
    }
}
