package io.github.jvytrbl.dmtranslator.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import io.github.jvytrbl.dmtranslator.core.usage.UsageLedger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.usageStore: DataStore<Preferences> by preferencesDataStore(name = "usage")

/** Daily request and token counts per provider (numbers only, never message text), last 7 days. */
class UsageRepository(context: Context) {
    private val store = context.applicationContext.usageStore

    val days: Flow<List<DayUsage>> = store.data.map { UsageLedger.decode(it[LEDGER]) }

    suspend fun record(provider: ProviderId, usage: TokenUsage?) {
        val today = LocalDate.now().toString()
        store.edit { it[LEDGER] = UsageLedger.encode(UsageLedger.add(UsageLedger.decode(it[LEDGER]), today, provider, usage)) }
    }

    suspend fun clear() = store.edit { it.remove(LEDGER) }

    private companion object {
        val LEDGER = stringPreferencesKey("usage_ledger_v1")
    }
}
