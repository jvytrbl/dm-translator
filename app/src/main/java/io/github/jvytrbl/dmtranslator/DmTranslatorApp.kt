package io.github.jvytrbl.dmtranslator

import android.app.Application
import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.translate.ConnectionTester
import io.github.jvytrbl.dmtranslator.core.translate.GeminiProvider
import io.github.jvytrbl.dmtranslator.core.translate.GroqProvider
import io.github.jvytrbl.dmtranslator.core.translate.HttpClientFactory
import io.github.jvytrbl.dmtranslator.core.translate.ProviderChain
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.TranslationProvider
import io.github.jvytrbl.dmtranslator.core.translate.TranslationService
import io.github.jvytrbl.dmtranslator.core.translate.UsageSink
import io.github.jvytrbl.dmtranslator.log.AndroidDiagnosticsLog
import io.github.jvytrbl.dmtranslator.security.KeystoreCipher
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.settings.SettingsRepository
import io.github.jvytrbl.dmtranslator.settings.UsageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    val log = AndroidDiagnosticsLog
    val usage = UsageRepository(app)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val usageSink = UsageSink { id, tokens -> io.launch { usage.record(id, tokens) } }

    val connectionTester = ConnectionTester(validationConfig, requestConfig, gate, log)

    suspend fun provider(id: ProviderId, current: AppSettings? = null): TranslationProvider? {
        val s = current ?: settings.current()
        val key = settings.apiKey(id) ?: return null
        return when (id) {
            ProviderId.GEMINI -> GeminiProvider(http, key, s.geminiModel, s.thinkingLevel, usageSink)
            ProviderId.GROQ -> GroqProvider(http, key, s.groqModel, s.groqEffort, usageSink)
        }
    }

    /** Primary from settings; the other provider becomes the fallback when its key is configured. */
    suspend fun translationService(): TranslationService? {
        val s = settings.current()
        val primary = provider(s.primary, s) ?: return null
        val other = if (s.primary == ProviderId.GEMINI) ProviderId.GROQ else ProviderId.GEMINI
        val fallback = provider(other, s)
        return TranslationService(ProviderChain(primary, fallback, gate, requestConfig, log), validationConfig, log)
    }

    /** The non-primary provider on its own (no fallback), for the optional side-by-side check. */
    suspend fun secondaryService(): Pair<ProviderId, TranslationService>? {
        val s = settings.current()
        val other = if (s.primary == ProviderId.GEMINI) ProviderId.GROQ else ProviderId.GEMINI
        val provider = provider(other, s) ?: return null
        return other to TranslationService(ProviderChain(provider, null, gate, requestConfig, log), validationConfig, log)
    }
}
