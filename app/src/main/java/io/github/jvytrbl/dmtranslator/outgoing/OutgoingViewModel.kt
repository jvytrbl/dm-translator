package io.github.jvytrbl.dmtranslator.outgoing

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.jvytrbl.dmtranslator.AppContainer
import io.github.jvytrbl.dmtranslator.core.translate.BackTranslation
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.OutgoingOutcome
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedOutgoing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class OutgoingError { NO_KEY, EMPTY, TOO_LONG, RATE_LIMITED, AUTH, OFFLINE, SERVER, BLOCKED, UNRELIABLE, BUDGET, OTHER }

sealed interface BackState {
    data object Off : BackState
    data object Checking : BackState
    class Checked(val result: BackTranslation.Checked, val elapsedMs: Long) : BackState
    data object Unavailable : BackState
}

sealed interface OutgoingUiState {
    data object Working : OutgoingUiState

    /** Holds only validated output: [ValidatedOutgoing] can't be built outside the validator. */
    class Ready(val translation: ValidatedOutgoing, val back: BackState, val elapsedMs: Long) : OutgoingUiState

    data class Error(val error: OutgoingError, val maxChars: Int? = null) : OutgoingUiState
}

/** Translate + optional back-translation, shared by the selection-menu card and the Instagram panel. */
class ReplyTranslator(private val container: AppContainer) {

    suspend fun run(text: String?, target: TargetLang, emit: (OutgoingUiState) -> Unit) {
        emit(OutgoingUiState.Working)
        val service = container.translationService()
        if (service == null) {
            emit(OutgoingUiState.Error(OutgoingError.NO_KEY))
            return
        }
        val startedAt = SystemClock.elapsedRealtime()
        val translation = when (val out = service.translateOutgoing(text, target)) {
            is OutgoingOutcome.Translated -> out.result
            OutgoingOutcome.InputRejected.Empty -> return emit(OutgoingUiState.Error(OutgoingError.EMPTY))
            is OutgoingOutcome.InputRejected.TooLong -> return emit(OutgoingUiState.Error(OutgoingError.TOO_LONG, out.maxChars))
            is OutgoingOutcome.Failed -> return emit(OutgoingUiState.Error(out.reason.toError()))
        }
        val elapsed = SystemClock.elapsedRealtime() - startedAt
        if (!container.settings.current().backTranslationEnabled) {
            emit(OutgoingUiState.Ready(translation, BackState.Off, elapsed))
            return
        }
        emit(OutgoingUiState.Ready(translation, BackState.Checking, elapsed))
        // The check runs on the other provider when its key is saved: each provider has its own
        // 2-second request gap, so it doesn't wait behind the translation.
        val checker = container.secondaryService()?.second ?: service
        val backStart = SystemClock.elapsedRealtime()
        val back = when (val b = checker.backTranslate(translation)) {
            is BackTranslation.Checked -> BackState.Checked(b, SystemClock.elapsedRealtime() - backStart)
            is BackTranslation.Unavailable -> BackState.Unavailable
        }
        emit(OutgoingUiState.Ready(translation, back, elapsed))
    }
}

/** User-facing error category for a failed request (translation or reply ideas). */
internal fun FailureReason.toError(): OutgoingError = when (this) {
    is FailureReason.Validation -> OutgoingError.UNRELIABLE
    is FailureReason.Provider -> when (error) {
        ProviderError.RATE_LIMITED -> OutgoingError.RATE_LIMITED
        ProviderError.AUTH, ProviderError.NOT_CONFIGURED -> OutgoingError.AUTH
        ProviderError.NETWORK, ProviderError.TIMEOUT -> OutgoingError.OFFLINE
        ProviderError.SERVER -> OutgoingError.SERVER
        ProviderError.BLOCKED -> OutgoingError.BLOCKED
        ProviderError.BUDGET_REACHED -> OutgoingError.BUDGET
        ProviderError.BAD_REQUEST, ProviderError.NOT_FOUND, ProviderError.EMPTY_RESPONSE, ProviderError.NO_CREDIT,
        ProviderError.MALFORMED_ENVELOPE, ProviderError.UNEXPECTED -> OutgoingError.OTHER
    }
}

/** Runs once per selection; survives rotation, so a turn of the phone never re-sends the request. */
class OutgoingViewModel(container: AppContainer, text: String?, target: TargetLang) : ViewModel() {

    private val _state = MutableStateFlow<OutgoingUiState>(OutgoingUiState.Working)
    val state: StateFlow<OutgoingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { ReplyTranslator(container).run(text, target) { _state.value = it } }
    }
}
