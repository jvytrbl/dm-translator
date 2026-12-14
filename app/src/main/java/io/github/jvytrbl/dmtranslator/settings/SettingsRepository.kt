package io.github.jvytrbl.dmtranslator.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.jvytrbl.dmtranslator.core.config.BudgetConfig
import io.github.jvytrbl.dmtranslator.core.translate.GeminiProvider
import io.github.jvytrbl.dmtranslator.core.translate.GroqEffort
import io.github.jvytrbl.dmtranslator.core.translate.GroqProvider
import io.github.jvytrbl.dmtranslator.core.translate.ModelIds
import io.github.jvytrbl.dmtranslator.core.translate.OpenRouterIds
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ReasoningEffort
import io.github.jvytrbl.dmtranslator.core.translate.ThinkingLevel
import io.github.jvytrbl.dmtranslator.security.KeystoreCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Non-secret settings. API keys are never part of this object. */
data class AppSettings(
    val primary: ProviderId = ProviderId.GEMINI,
    val geminiModel: String = GeminiProvider.DEFAULT_MODEL,
    val groqModel: String = GroqProvider.DEFAULT_MODEL,
    /** Mistral and OpenRouter have no default: the user picks one from the live list (Test connection). */
    val mistralModel: String = "",
    val openrouterModel: String = "",
    val thinkingLevel: ThinkingLevel = ThinkingLevel.MINIMAL,
    val groqEffort: GroqEffort = GroqEffort.LOW,
    /** OpenRouter thinking; DEFAULT sends nothing, so the model decides. */
    val openrouterEffort: ReasoningEffort = ReasoningEffort.DEFAULT,
    val arabiziEnabled: Boolean = false,
    val backTranslationEnabled: Boolean = true,
    val compareEnabled: Boolean = false,
    val quickMode: Boolean = true,
    /** Ask the top two translators at once and use the first good answer (about twice the requests). */
    val fastestWins: Boolean = true,
    /** Learning mode: show how to pronounce the friend's message. */
    val pronunciation: Boolean = true,
    /** Daily token limit; 0 = no limit. */
    val dailyTokenLimit: Long = BudgetConfig().defaultDailyTokens,
    /** ISO date on which the user chose to keep going past the limit. */
    val budgetOverrideDay: String? = null,
    val hasGeminiKey: Boolean = false,
    val hasGroqKey: Boolean = false,
    val hasMistralKey: Boolean = false,
    val hasOpenrouterKey: Boolean = false,
    /** Where the user dragged the panel, as fractions of the screen (0..1); null = default spot. */
    val cardPos: PanelPos? = null,
    val bubblePos: PanelPos? = null,
) {
    fun modelFor(id: ProviderId): String = when (id) {
        ProviderId.GEMINI -> geminiModel
        ProviderId.GROQ -> groqModel
        ProviderId.MISTRAL -> mistralModel
        ProviderId.OPENROUTER -> openrouterModel
    }

    fun hasKey(id: ProviderId): Boolean = when (id) {
        ProviderId.GEMINI -> hasGeminiKey
        ProviderId.GROQ -> hasGroqKey
        ProviderId.MISTRAL -> hasMistralKey
        ProviderId.OPENROUTER -> hasOpenrouterKey
    }

    /** OpenRouter set to a paid model: no daily cap, and each request uses the account's credit. */
    fun paid(id: ProviderId): Boolean = id == ProviderId.OPENROUTER && ready(id) && !OpenRouterIds.isFree(openrouterModel)

    /** A provider can be used once it has a key and a valid model. */
    fun ready(id: ProviderId): Boolean = hasKey(id) && ModelIds.isValid(id, modelFor(id))

    /** The order translators are tried in: the primary first, then every other ready one in [ProviderId] order. */
    fun inLine(): List<ProviderId> = listOf(primary) + ProviderId.entries.filter { it != primary && ready(it) }
}

data class PanelPos(val x: Float, val y: Float)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(context: Context, private val cipher: KeystoreCipher) {
    private val store = context.applicationContext.settingsStore

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            primary = p[PRIMARY]?.let { runCatching { ProviderId.valueOf(it) }.getOrNull() } ?: ProviderId.GEMINI,
            geminiModel = p[GEMINI_MODEL]?.takeIf { ModelIds.isValid(ProviderId.GEMINI, it) } ?: GeminiProvider.DEFAULT_MODEL,
            groqModel = p[GROQ_MODEL]?.takeIf { ModelIds.isValid(ProviderId.GROQ, it) } ?: GroqProvider.DEFAULT_MODEL,
            mistralModel = p[MISTRAL_MODEL]?.takeIf { ModelIds.isValid(ProviderId.MISTRAL, it) } ?: "",
            openrouterModel = p[OPENROUTER_MODEL]?.takeIf { ModelIds.isValid(ProviderId.OPENROUTER, it) } ?: "",
            thinkingLevel = p[THINKING]?.let { runCatching { ThinkingLevel.valueOf(it) }.getOrNull() } ?: ThinkingLevel.MINIMAL,
            groqEffort = p[GROQ_EFFORT]?.let { runCatching { GroqEffort.valueOf(it) }.getOrNull() } ?: GroqEffort.LOW,
            openrouterEffort = p[OPENROUTER_EFFORT]?.let { runCatching { ReasoningEffort.valueOf(it) }.getOrNull() } ?: ReasoningEffort.DEFAULT,
            arabiziEnabled = p[ARABIZI] ?: false,
            backTranslationEnabled = p[BACK_TRANSLATION] ?: true,
            compareEnabled = p[COMPARE] ?: false,
            quickMode = p[QUICK] ?: true,
            fastestWins = p[FASTEST_WINS] ?: true,
            pronunciation = p[PRONUNCIATION] ?: true,
            dailyTokenLimit = p[DAILY_LIMIT]?.takeIf { it >= 0 } ?: BudgetConfig().defaultDailyTokens,
            budgetOverrideDay = p[BUDGET_OVERRIDE],
            hasGeminiKey = p[GEMINI_KEY] != null,
            hasGroqKey = p[GROQ_KEY] != null,
            hasMistralKey = p[MISTRAL_KEY] != null,
            hasOpenrouterKey = p[OPENROUTER_KEY] != null,
            cardPos = pos(p[CARD_X], p[CARD_Y]),
            bubblePos = pos(p[BUBBLE_X], p[BUBBLE_Y]),
        )
    }

    suspend fun current(): AppSettings = settings.first()

    /** Decrypts on demand; the plaintext key lives only in memory for the caller's use. */
    suspend fun apiKey(id: ProviderId): String? {
        val pref = keyPref(id)
        val blob = store.data.first()[pref] ?: return null
        return withContext(Dispatchers.Default) { cipher.decrypt(blob, pref.name) }
    }

    suspend fun saveApiKey(id: ProviderId, key: String): KeySaveResult {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return KeySaveResult.Empty
        if (trimmed.length > MAX_KEY_CHARS || trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code > 0x7E }) return KeySaveResult.Invalid
        val pref = keyPref(id)
        val blob = withContext(Dispatchers.Default) { cipher.encrypt(trimmed, pref.name) }
        store.edit { it[pref] = blob }
        return KeySaveResult.Saved
    }

    suspend fun clearApiKey(id: ProviderId) {
        store.edit {
            it.remove(keyPref(id))
            if (id != ProviderId.GEMINI && it[PRIMARY] == id.name) it[PRIMARY] = ProviderId.GEMINI.name
        }
    }

    suspend fun setPrimary(id: ProviderId) = store.edit { it[PRIMARY] = id.name }

    suspend fun setModel(id: ProviderId, model: String): Boolean {
        val m = model.trim()
        if (!ModelIds.isValid(id, m)) return false
        store.edit { it[modelPref(id)] = m }
        return true
    }

    suspend fun setThinkingLevel(level: ThinkingLevel) = store.edit { it[THINKING] = level.name }

    suspend fun setGroqEffort(effort: GroqEffort) = store.edit { it[GROQ_EFFORT] = effort.name }

    suspend fun setOpenrouterEffort(effort: ReasoningEffort) = store.edit { it[OPENROUTER_EFFORT] = effort.name }

    suspend fun setArabizi(enabled: Boolean) = store.edit { it[ARABIZI] = enabled }

    suspend fun setBackTranslation(enabled: Boolean) = store.edit { it[BACK_TRANSLATION] = enabled }

    suspend fun setCompare(enabled: Boolean) = store.edit { it[COMPARE] = enabled }

    suspend fun setQuickMode(enabled: Boolean) = store.edit { it[QUICK] = enabled }

    suspend fun setFastestWins(enabled: Boolean) = store.edit { it[FASTEST_WINS] = enabled }

    suspend fun setPronunciation(enabled: Boolean) = store.edit { it[PRONUNCIATION] = enabled }

    suspend fun setDailyTokenLimit(limit: Long) = store.edit { it[DAILY_LIMIT] = limit.coerceAtLeast(0) }

    suspend fun setBudgetOverride(day: String) = store.edit { it[BUDGET_OVERRIDE] = day }

    suspend fun setPanelPos(bubble: Boolean, pos: PanelPos) = store.edit {
        it[if (bubble) BUBBLE_X else CARD_X] = pos.x.coerceIn(0f, 1f)
        it[if (bubble) BUBBLE_Y else CARD_Y] = pos.y.coerceIn(0f, 1f)
    }

    suspend fun clearPanelPos() = store.edit { p -> listOf(CARD_X, CARD_Y, BUBBLE_X, BUBBLE_Y).forEach { p.remove(it) } }

    private fun pos(x: Float?, y: Float?): PanelPos? =
        if (x != null && y != null && x in 0f..1f && y in 0f..1f) PanelPos(x, y) else null

    private fun keyPref(id: ProviderId) = when (id) {
        ProviderId.GEMINI -> GEMINI_KEY
        ProviderId.GROQ -> GROQ_KEY
        ProviderId.MISTRAL -> MISTRAL_KEY
        ProviderId.OPENROUTER -> OPENROUTER_KEY
    }

    private fun modelPref(id: ProviderId) = when (id) {
        ProviderId.GEMINI -> GEMINI_MODEL
        ProviderId.GROQ -> GROQ_MODEL
        ProviderId.MISTRAL -> MISTRAL_MODEL
        ProviderId.OPENROUTER -> OPENROUTER_MODEL
    }

    enum class KeySaveResult { Saved, Empty, Invalid }

    private companion object {
        const val MAX_KEY_CHARS = 512
        val GEMINI_KEY = stringPreferencesKey("gemini_key_enc")
        val GROQ_KEY = stringPreferencesKey("groq_key_enc")
        val MISTRAL_KEY = stringPreferencesKey("mistral_key_enc")
        val OPENROUTER_KEY = stringPreferencesKey("openrouter_key_enc")
        val PRIMARY = stringPreferencesKey("primary_provider")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val GROQ_MODEL = stringPreferencesKey("groq_model")
        val MISTRAL_MODEL = stringPreferencesKey("mistral_model")
        val OPENROUTER_MODEL = stringPreferencesKey("openrouter_model")
        val THINKING = stringPreferencesKey("thinking_level")
        val GROQ_EFFORT = stringPreferencesKey("groq_reasoning_effort")
        val OPENROUTER_EFFORT = stringPreferencesKey("openrouter_reasoning_effort")
        val ARABIZI = booleanPreferencesKey("arabizi_enabled")
        val BACK_TRANSLATION = booleanPreferencesKey("back_translation_enabled")
        val COMPARE = booleanPreferencesKey("compare_enabled")
        val QUICK = booleanPreferencesKey("quick_mode")
        val FASTEST_WINS = booleanPreferencesKey("fastest_wins")
        val PRONUNCIATION = booleanPreferencesKey("pronunciation")
        val DAILY_LIMIT = longPreferencesKey("daily_token_limit")
        val BUDGET_OVERRIDE = stringPreferencesKey("budget_override_day")
        val CARD_X = floatPreferencesKey("panel_card_x")
        val CARD_Y = floatPreferencesKey("panel_card_y")
        val BUBBLE_X = floatPreferencesKey("panel_bubble_x")
        val BUBBLE_Y = floatPreferencesKey("panel_bubble_y")
    }
}
