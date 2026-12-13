package io.github.jvytrbl.dmtranslator.core.incoming

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Throttle, not debounce: the first event schedules a scan after [settleMs]; later events are
 * absorbed while a scan is pending; scans are at least [minGapMs] apart. A screen that changes
 * constantly (typing dots, read receipts) therefore still gets scanned regularly.
 */
class ScanScheduler(
    private val scope: CoroutineScope,
    private val minGapMs: Long,
    private val settleMs: Long,
    private val now: () -> Long,
    private val action: suspend () -> Unit,
) {
    private val lock = Any()
    private var pending: Job? = null
    private var lastScanAt: Long? = null

    fun onEvent() {
        synchronized(lock) { schedule() }
    }

    private fun schedule() {
        if (pending?.isActive == true) return
        val sinceLast = lastScanAt?.let { it + minGapMs - now() } ?: 0L
        val wait = maxOf(settleMs, sinceLast)
        pending = scope.launch {
            delay(wait)
            synchronized(lock) { lastScanAt = now() }
            action()
        }
    }
}
