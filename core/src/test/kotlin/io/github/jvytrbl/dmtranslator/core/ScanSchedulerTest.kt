package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.incoming.ScanScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSchedulerTest {

    @Test fun `a single event triggers one scan after the settle delay`() = runTest {
        val times = mutableListOf<Long>()
        val s = ScanScheduler(backgroundScope, minGapMs = 600, settleMs = 250, now = { testScheduler.currentTime }) { times += testScheduler.currentTime }
        s.onEvent()
        advanceTimeBy(5_000)
        assertEquals(listOf(250L), times)
    }

    @Test fun `constant events still produce regular scans instead of starving`() = runTest {
        val times = mutableListOf<Long>()
        val s = ScanScheduler(backgroundScope, minGapMs = 600, settleMs = 250, now = { testScheduler.currentTime }) { times += testScheduler.currentTime }
        val events = launch { repeat(30) { s.onEvent(); delay(100) } } // events every 100 ms for 3 s
        events.join()
        advanceTimeBy(5_000)
        assertTrue("expected about 5 scans, got ${times.size}", times.size in 4..6)
        times.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 600) }
        assertTrue(times.first() <= 250)
    }

    @Test fun `events during a pending scan do not schedule extra scans`() = runTest {
        var count = 0
        val s = ScanScheduler(backgroundScope, minGapMs = 600, settleMs = 250, now = { testScheduler.currentTime }) { count++ }
        repeat(5) { s.onEvent() }
        advanceTimeBy(5_000)
        assertEquals(1, count)
    }
}
