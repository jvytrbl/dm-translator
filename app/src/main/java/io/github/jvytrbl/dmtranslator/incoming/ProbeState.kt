package io.github.jvytrbl.dmtranslator.incoming

import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** In-memory counters for the readability probe. Counts and view ids only; never message text. */
object ProbeState {
    data class Snapshot(
        val connected: Boolean = false,
        val scans: Int = 0,
        val last: ProbeSummary? = null,
        val best: ProbeSummary? = null,
        val instagramForeground: Boolean = false,
        val leaveDetections: Int = 0,
        val lastWindowCount: Int = 0,
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun connected(value: Boolean) = _state.update { it.copy(connected = value) }

    fun recordScan(summary: ProbeSummary) = _state.update {
        val bestSoFar = it.best
        val better = bestSoFar == null || summary.arabic + summary.chinese > bestSoFar.arabic + bestSoFar.chinese
        it.copy(scans = it.scans + 1, last = summary, best = if (better) summary else bestSoFar)
    }

    fun foreground(value: Boolean, windowCount: Int) = _state.update {
        it.copy(
            instagramForeground = value,
            lastWindowCount = windowCount,
            leaveDetections = if (it.instagramForeground && !value) it.leaveDetections + 1 else it.leaveDetections,
        )
    }

    fun reset() = _state.update { Snapshot(connected = it.connected) }
}
