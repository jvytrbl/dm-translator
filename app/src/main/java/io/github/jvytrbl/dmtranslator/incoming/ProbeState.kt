package io.github.jvytrbl.dmtranslator.incoming

import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** In-memory counters for the readability probe. Counts, window types and view ids only; never message text. */
object ProbeState {
    enum class ScanSource { ACTIVE_ROOT, WINDOW_LIST, NONE }

    data class Snapshot(
        val connected: Boolean = false,
        val scans: Int = 0,
        val viaActiveRoot: Int = 0,
        val viaWindowList: Int = 0,
        val skippedNoRoot: Int = 0,
        val last: ProbeSummary? = null,
        val best: ProbeSummary? = null,
        /** One entry per foreground poll, oldest first. Letters A/B/C = which checks said "Instagram is on screen". */
        val foregroundTimeline: List<String> = emptyList(),
        /** Window list at the latest poll, e.g. "APP active focused root=IG". */
        val windows: List<String> = emptyList(),
    )

    private const val TIMELINE = 16
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun connected(value: Boolean) = _state.update { it.copy(connected = value) }

    fun recordScan(summary: ProbeSummary?, source: ScanSource) = _state.update {
        when (source) {
            ScanSource.NONE -> it.copy(skippedNoRoot = it.skippedNoRoot + 1)
            else -> {
                val s = summary ?: return@update it
                val b = it.best
                val better = b == null || s.rawWithScript > b.rawWithScript || s.nodesVisited > b.nodesVisited && s.rawWithScript == b.rawWithScript
                it.copy(
                    scans = it.scans + 1,
                    viaActiveRoot = it.viaActiveRoot + if (source == ScanSource.ACTIVE_ROOT) 1 else 0,
                    viaWindowList = it.viaWindowList + if (source == ScanSource.WINDOW_LIST) 1 else 0,
                    last = s,
                    best = if (better) s else b,
                )
            }
        }
    }

    fun recordPoll(entry: String, windows: List<String>) = _state.update {
        it.copy(foregroundTimeline = (it.foregroundTimeline + entry).takeLast(TIMELINE), windows = windows)
    }

    fun reset() = _state.update { Snapshot(connected = it.connected) }
}
