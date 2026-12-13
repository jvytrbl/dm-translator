package io.github.jvytrbl.dmtranslator.outgoing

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

enum class OutgoingError { NO_KEY, EMPTY, TOO_LONG, RATE_LIMITED, AUTH, OFFLINE, SERVER, BLOCKED, UNRELIABLE, OTHER }

sealed interface BackState {
    data object Off : BackState
    data object Checking : BackState
    class Checked(val result: BackTranslation.Checked) : BackState
    data object Unavailable : BackState
}

sealed interface OutgoingUiState {
    data object Working : OutgoingUiState

    /** Holds only validated output: [ValidatedOutgoing] can't be built outside the validator. */
    class Ready(val translation: ValidatedOutgoing, val back: BackState) : OutgoingUiState

    data class Error(val error: OutgoingError, val maxChars: Int? = null) : OutgoingUiState
}

/** Runs once per selection; survives rotation, so a turn of the phone never re-sends the request. */
class OutgoingViewModel(
    private val container: AppContainer,
    private val text: String?,
    private val target: TargetLang,
) : ViewModel() {

    private val _state = MutableStateFlow<OutgoingUiState>(OutgoingUiState.Working)
    val state: StateFlow<OutgoingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { run() }
    }

    private suspend fun run() {
        val service = container.translationService()
        if (service == null) {
            _state.value = OutgoingUiState.Error(OutgoingError.NO_KEY)
            return
        }
        val translation = when (val out = service.translateOutgoing(text, target)) {
            is OutgoingOutcome.Translated -> out.result
            OutgoingOutcome.InputRejected.Empty -> return fail(OutgoingError.EMPTY)
            is OutgoingOutcome.InputRejected.TooLong -> {
                _state.value = OutgoingUiState.Error(OutgoingError.TOO_LONG, out.maxChars)
                return
            }
            is OutgoingOutcome.Failed -> return fail(out.reason.toError())
        }
        if (!container.settings.current().backTranslationEnabled) {
            _state.value = OutgoingUiState.Ready(translation, BackState.Off)
            return
        }
        _state.value = OutgoingUiState.Ready(translation, BackState.Checking)
        val back = when (val b = service.backTranslate(translation)) {
            is BackTranslation.Checked -> BackState.Checked(b)
            is BackTranslation.Unavailable -> BackState.Unavailable
        }
        _state.value = OutgoingUiState.Ready(translation, back)
    }

    private fun fail(error: OutgoingError) {
        _state.value = OutgoingUiState.Error(error)
    }

    private fun FailureReason.toError(): OutgoingError = when (this) {
        is FailureReason.Validation -> OutgoingError.UNRELIABLE
        is FailureReason.Provider -> when (error) {
            ProviderError.RATE_LIMITED -> OutgoingError.RATE_LIMITED
            ProviderError.AUTH, ProviderError.NOT_CONFIGURED -> OutgoingError.AUTH
            ProviderError.NETWORK, ProviderError.TIMEOUT -> OutgoingError.OFFLINE
            ProviderError.SERVER -> OutgoingError.SERVER
            ProviderError.BLOCKED -> OutgoingError.BLOCKED
            ProviderError.BAD_REQUEST, ProviderError.NOT_FOUND, ProviderError.EMPTY_RESPONSE,
            ProviderError.MALFORMED_ENVELOPE -> OutgoingError.OTHER
        }
    }
}
