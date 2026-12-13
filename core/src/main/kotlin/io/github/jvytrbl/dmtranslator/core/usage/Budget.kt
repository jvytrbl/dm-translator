package io.github.jvytrbl.dmtranslator.core.usage

import io.github.jvytrbl.dmtranslator.core.config.BudgetConfig

/** Where today's token use stands against the daily limit. */
sealed interface BudgetState {
    /** No limit set. */
    data object Off : BudgetState

    data class Ok(val used: Long, val limit: Long) : BudgetState

    /** Past the warning share, still translating. */
    data class Warning(val used: Long, val limit: Long) : BudgetState

    /** Limit reached: nothing is sent until tomorrow, unless the user overrides for today. */
    data class Reached(val used: Long, val limit: Long) : BudgetState

    /** Limit reached, but the user chose to keep going today. */
    data class Overridden(val used: Long, val limit: Long) : BudgetState

    val allowsRequests: Boolean get() = this !is Reached
}

object Budget {
    /** [limit] 0 or less means no limit. [overriddenToday]: the user tapped "keep going today". */
    fun state(usedToday: Long, limit: Long, overriddenToday: Boolean, config: BudgetConfig = BudgetConfig()): BudgetState = when {
        limit <= 0 -> BudgetState.Off
        usedToday >= limit -> if (overriddenToday) BudgetState.Overridden(usedToday, limit) else BudgetState.Reached(usedToday, limit)
        usedToday >= limit * config.warnFraction -> BudgetState.Warning(usedToday, limit)
        else -> BudgetState.Ok(usedToday, limit)
    }
}
