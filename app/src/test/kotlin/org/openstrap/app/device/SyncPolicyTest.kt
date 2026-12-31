package org.openstrap.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPolicyTest {
    private val now = 1_794_054_000_000L

    @Test
    fun catchUpOnceTheLastFullSyncIsOverSixHoursOld() {
        val sixHours = 6 * 3_600_000L
        assertTrue(SyncPolicy.catchUpDue(now, null, null))
        assertFalse(SyncPolicy.catchUpDue(now, now - sixHours, null))
        assertTrue(SyncPolicy.catchUpDue(now, now - sixHours - 1, null))
    }

    @Test
    fun aSyncSoonAfterAGoodOneIsQuietUnlessTheUserWaitsForIt() {
        assertTrue(SyncPolicy.quiet(false, now, now - 30_000))
        assertFalse(SyncPolicy.quiet(true, now, now - 30_000))
        assertFalse(SyncPolicy.quiet(false, now, now - 121_000))
        assertFalse(SyncPolicy.quiet(false, now, null))
    }

    @Test
    fun catchUpWaitsAnHourAfterTheLastTry() {
        val old = now - 24 * 3_600_000L
        assertFalse(SyncPolicy.catchUpDue(now, old, now - 3_600_000))
        assertTrue(SyncPolicy.catchUpDue(now, old, now - 3_600_001))
    }

    @Test
    fun successGapIsMoreThan120Seconds() {
        assertTrue(SyncPolicy.successGapPassed(now, null))
        assertFalse(SyncPolicy.successGapPassed(now, now - 120_000))
        assertTrue(SyncPolicy.successGapPassed(now, now - 120_001))
    }

    @Test
    fun aSyncFromBeforeTheClockWasPutBackHoldsNothingUp() {
        val ahead = now + 24 * 3_600_000L
        assertTrue(SyncPolicy.gapPassed(now, ahead, SyncPolicy.OPEN_GAP_MS))
        assertTrue(SyncPolicy.successGapPassed(now, ahead))
        assertTrue(SyncPolicy.catchUpDue(now, ahead, ahead))
        assertFalse(SyncPolicy.gapPassed(now, now, SyncPolicy.OPEN_GAP_MS))
    }

    @Test
    fun aPingSyncsOnlyWhenTheActivityCursorIsOver120SecondsOld() {
        assertTrue(SyncPolicy.pingSyncDue(now, null))
        assertFalse(SyncPolicy.pingSyncDue(now, now - 120_000))
        assertTrue(SyncPolicy.pingSyncDue(now, now - 120_001))
        // Just synced: the cursor counts the minute in progress, so it is ahead of the phone's clock. Zepp skips it.
        assertFalse(SyncPolicy.pingSyncDue(now, now + 59_000))
        assertFalse(SyncPolicy.pingSyncDue(now, now + SyncPolicy.CURSOR_AHEAD_MS))
        // Further ahead than a cursor is ever written: from before the clock was put back.
        assertTrue(SyncPolicy.pingSyncDue(now, now + SyncPolicy.CURSOR_AHEAD_MS + 1))
        assertTrue(SyncPolicy.pingSyncDue(now, now + 24 * 3_600_000L))
    }

    @Test
    fun noMockWithoutAPreviousStart() {
        val p = SyncPolicy()
        assertFalse(p.mock(null, now))
        assertFalse(p.mock(0L, now))
    }

    @Test
    fun mockWithin60sExceptEachThirdCheck() {
        val p = SyncPolicy()
        // Zepp's counter: 0 mock, 1 mock, 2 mock, 3 real, 4 mock, 5 mock, 6 real.
        val results = (0 until 7).map { p.mock(now - 10_000, now) }
        assertEquals(listOf(true, true, true, false, true, true, false), results)
    }

    @Test
    fun checksOutsideTheWindowStillCount() {
        val p = SyncPolicy()
        assertFalse(p.mock(now - 61_000, now))
        assertFalse(p.mock(now - 61_000, now))
        assertTrue(p.mock(now - 30_000, now))
        // The 4th check (counter 3) runs for real even inside the window.
        assertFalse(p.mock(now - 30_000, now))
    }

    @Test
    fun mockWindowEdges() {
        assertTrue(SyncPolicy().mock(now - 60_000, now))
        assertFalse(SyncPolicy().mock(now - 60_001, now))
        assertFalse(SyncPolicy().mock(now, now))
    }

    @Test
    fun backgroundDelayIsOneTo59Seconds() {
        val r = kotlin.random.Random(7)
        repeat(1_000) { assertTrue(SyncPolicy.backgroundDelayMs(r) in 1_000L..59_000L) }
    }
}
