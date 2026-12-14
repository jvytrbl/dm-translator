package io.github.jvytrbl.dmtranslator

import android.app.Application
import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionTester
import io.github.jvytrbl.dmtranslator.core.translate.GeminiProvider
import io.github.jvytrbl.dmtranslator.core.translate.GroqProvider
import io.github.jvytrbl.dmtranslator.core.translate.HttpClientFactory
import io.github.jvytrbl.dmtranslator.core.translate.OpenAiCompatibleProvider
import io.github.jvytrbl.dmtranslator.core.translate.OpenAiSpec
import io.github.jvytrbl.dmtranslator.core.translate.OpenRouterIds
import io.github.jvytrbl.dmtranslator.core.translate.ProviderChain
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.TranslationProvider
import io.github.jvytrbl.dmtranslator.core.translate.TranslationService
import io.github.jvytrbl.dmtranslator.core.translate.UsageSink
import io.github.jvytrbl.dmtranslator.core.usage.Budget
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import io.github.jvytrbl.dmtranslator.core.usage.QuotaTracker
import io.github.jvytrbl.dmtranslator.log.AndroidDiagnosticsLog
import io.github.jvytrbl.dmtranslator.security.KeystoreCipher
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.settings.SettingsRepository
import io.github.jvytrbl.dmtranslator.settings.UsageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class DmTranslatorApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Process-wide singletons. The gate is shared so the minimum interval holds across every caller. */
class AppContainer(app: Application) {
    val validationConfig = ValidationConfig()
    val requestConfig = RequestConfig()
    val settings = SettingsRepository(app, KeystoreCipher())
    private val http = HttpClientFactory.create(requestConfig)
    private val gate = RequestGate(requestConfig.minIntervalMs)

    /** Try again / refresh: ask translators skipped after a failure only the user could fix (maybe fixed now). */
    fun clearSkipped() = gate.clearBroken()
    val log = AndroidDiagnosticsLog
    val usage = UsageRepository(app)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val usageSink = UsageSink { id, tokens -> io.launch { usage.record(id, tokens) } }

    /** Today's usage against the daily limit, for the panel and the main page. */
    val budget: Flow<BudgetState> = combine(settings.settings, usage.days) { s, days -> budgetState(s, days) }

    private fun budgetState(s: AppSettings, days: List<DayUsage>): BudgetState {
        val today = LocalDate.now().toString()
        val used = days.filter { it.day == today }.sumOf { it.total }
        return Budget.state(used, s.dailyTokenLimit, overriddenToday = s.budgetOverrideDay == today)
    }

    private val budgetAllows: suspend () -> Boolean = { budgetState(settings.current(), usage.days.first()).allowsRequests }

    /** Rate-limit status per provider, for the Settings table and the panel's dots. Memory only. */
    val quota = QuotaTracker()

    val connectionTester = ConnectionTester(validationConfig, requestConfig, gate, log, quota)

    /**
     * Asks OpenRouter how many free-model requests are left today (sends only the key). Called when
     * Settings opens and on Test connection; between those the tracker counts down by itself. A paid
     * model has no daily cap, so then the free count is dropped instead of counted down.
     */
    suspend fun refreshQuota() {
        val s = settings.current()
        if (!s.hasKey(ProviderId.OPENROUTER)) return
        if (!OpenRouterIds.isFree(s.openrouterModel)) {
            quota.clearRequests(ProviderId.OPENROUTER)
            return
        }
        val p = provider(ProviderId.OPENROUTER, s) as? OpenAiCompatibleProvider ?: return
        p.freeDailyRequests()?.let { quota.setFreeDaily(ProviderId.OPENROUTER, it) }
    }

    suspend fun provider(id: ProviderId, current: AppSettings? = null): TranslationProvider? {
        val s = current ?: settings.current()
        val key = settings.apiKey(id) ?: return null
        return when (id) {
            ProviderId.GEMINI -> GeminiProvider(http, key, s.geminiModel, s.thinkingLevel, usageSink)
            ProviderId.GROQ -> GroqProvider(http, key, s.groqModel, s.groqEffort, usageSink)
            ProviderId.MISTRAL -> OpenAiCompatibleProvider(OpenAiSpec.MISTRAL, http, key, s.mistralModel, usageSink)
            ProviderId.OPENROUTER ->
                OpenAiCompatibleProvider(OpenAiSpec.OPENROUTER, http, key, s.openrouterModel, usageSink, effort = s.openrouterEffort)
        }
    }

    private fun chainFor(s: AppSettings): List<ProviderId> = s.inLine()

    /** The backup for the side-by-side check: the first other provider (in [ProviderId] order) with a key and a model. */
    private fun backupFor(s: AppSettings): ProviderId? = ProviderId.entries.firstOrNull { it != s.primary && s.ready(it) }

    /** Primary from settings, then every other ready provider in turn if it fails ([chainFor]). */
    suspend fun translationService(): TranslationService? {
        val s = settings.current()
        if (provider(s.primary, s) == null) return null
        val providers = chainFor(s).mapNotNull { provider(it, s) }
        return TranslationService(
            ProviderChain(providers, gate, requestConfig, log, budgetAllows = budgetAllows, quota = quota, race = s.fastestWins),
            validationConfig,
            log,
        )
    }

    /** The backup provider on its own (no fallback), for the optional side-by-side check. */
    suspend fun secondaryService(): Pair<ProviderId, TranslationService>? {
        val s = settings.current()
        val other = backupFor(s) ?: return null
        val provider = provider(other, s) ?: return null
        return other to TranslationService(ProviderChain(provider, null, gate, requestConfig, log, budgetAllows = budgetAllows, quota = quota), validationConfig, log)
    }
}
