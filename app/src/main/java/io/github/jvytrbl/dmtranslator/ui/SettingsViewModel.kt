package io.github.jvytrbl.dmtranslator.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.jvytrbl.dmtranslator.AppContainer
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionReport
import io.github.jvytrbl.dmtranslator.core.translate.GroqEffort
import io.github.jvytrbl.dmtranslator.core.translate.ModelInfo
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ReasoningEffort
import io.github.jvytrbl.dmtranslator.core.translate.ThinkingLevel
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Done(val reports: List<ConnectionReport>, val unreadableKeys: List<ProviderId>) : TestState
    data object NoKey : TestState
}

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<AppSettings?> =
        container.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val usage: StateFlow<List<DayUsage>> =
        container.usage.days.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _test = MutableStateFlow<TestState>(TestState.Idle)
    val test: StateFlow<TestState> = _test.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun consumeMessage() = _message.update { null }

    fun saveKey(id: ProviderId, key: String) = viewModelScope.launch {
        _message.value = when (container.settings.saveApiKey(id, key)) {
            SettingsRepository.KeySaveResult.Saved -> "${id.label()} key saved (encrypted)"
            SettingsRepository.KeySaveResult.Empty -> "Key is empty"
            SettingsRepository.KeySaveResult.Invalid -> "That doesn't look like an API key"
        }
    }

    fun clearKey(id: ProviderId) = viewModelScope.launch {
        container.settings.clearApiKey(id)
        _message.value = "${id.label()} key removed"
    }

    fun setPrimary(id: ProviderId) = viewModelScope.launch { container.settings.setPrimary(id) }

    fun saveModel(id: ProviderId, model: String) = viewModelScope.launch {
        _message.value = if (container.settings.setModel(id, model)) "${id.label()} model saved" else "Invalid model ID"
        if (id == ProviderId.OPENROUTER) container.refreshQuota()
    }

    /** Saves [model] and checks that translator alone with it (one sample request). */
    fun tryModel(id: ProviderId, model: String) {
        if (_test.value == TestState.Running) return
        viewModelScope.launch {
            if (!container.settings.setModel(id, model)) {
                _message.value = "Invalid model ID"
                return@launch
            }
            testConnection(only = id)
        }
    }

    fun setOpenrouterEffort(effort: ReasoningEffort) = viewModelScope.launch { container.settings.setOpenrouterEffort(effort) }

    /** Every model OpenRouter offered at the last check, with prices; kept while a new check runs. */
    private val _models = MutableStateFlow<List<ModelInfo>>(emptyList())
    val models: StateFlow<List<ModelInfo>> = _models.asStateFlow()

    fun setThinking(level: ThinkingLevel) = viewModelScope.launch { container.settings.setThinkingLevel(level) }

    fun setGroqEffort(effort: GroqEffort) = viewModelScope.launch { container.settings.setGroqEffort(effort) }

    val budget: StateFlow<BudgetState> =
        container.budget.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetState.Off)

    fun setDailyLimit(limit: Long) = viewModelScope.launch { container.settings.setDailyTokenLimit(limit) }

    fun keepGoingToday() = viewModelScope.launch { container.settings.setBudgetOverride(LocalDate.now().toString()) }

    fun setPronunciation(enabled: Boolean) = viewModelScope.launch { container.settings.setPronunciation(enabled) }

    fun clearUsage() = viewModelScope.launch { container.usage.clear() }

    fun setArabizi(enabled: Boolean) = viewModelScope.launch { container.settings.setArabizi(enabled) }

    fun setBackTranslation(enabled: Boolean) = viewModelScope.launch { container.settings.setBackTranslation(enabled) }

    fun setCompare(enabled: Boolean) = viewModelScope.launch { container.settings.setCompare(enabled) }

    fun setQuickMode(enabled: Boolean) = viewModelScope.launch { container.settings.setQuickMode(enabled) }

    fun setFastestWins(enabled: Boolean) = viewModelScope.launch { container.settings.setFastestWins(enabled) }

    val quota = container.quota.state

    fun refreshQuota() = viewModelScope.launch { container.refreshQuota() }

    /** Checks every saved key, or only [only]'s. */
    fun testConnection(only: ProviderId? = null) {
        if (_test.value == TestState.Running) return
        _test.value = TestState.Running
        viewModelScope.launch {
            val s = container.settings.current()
            val reports = ArrayList<ConnectionReport>()
            val unreadable = ArrayList<ProviderId>()
            for (id in ProviderId.entries) {
                if (!s.hasKey(id) || (only != null && id != only)) continue
                val provider = container.provider(id, s)
                if (provider == null) unreadable += id else reports += container.connectionTester.test(provider, s.modelFor(id))
            }
            reports.firstOrNull { it.provider == ProviderId.OPENROUTER && it.models.isNotEmpty() }?.let { _models.value = it.models }
            _test.value = if (reports.isEmpty() && unreadable.isEmpty()) TestState.NoKey else TestState.Done(reports, unreadable)
            container.refreshQuota()
        }
    }
}

fun ProviderId.label(): String = when (this) {
    ProviderId.GEMINI -> "Gemini"
    ProviderId.GROQ -> "Groq"
    ProviderId.MISTRAL -> "Mistral"
    ProviderId.OPENROUTER -> "OpenRouter"
}
