package org.openstrap.app.ui.glow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.data.HeartZones

/** The figures of the sheet that shows a stretch before it is saved as a workout. */
class WorkoutStretchTest {
    private val t0 = 1_800_000_000L / 60 * 60

    @Test
    fun onlyTheMinutesBetweenTheHandlesCount() {
        val hr = (0L until 30L).map { t0 + it * 60 to 140 }
        // 140 of 190 is zone 3.
        assertEquals(listOf(0, 0, 600, 0, 0), zoneSecondsIn(hr, t0 + 300, t0 + 900, 190, HeartZones.STANDARD))
    }

    @Test
    fun aRangeOverASavedWorkoutIsRefused() {
        val taken = listOf(t0..t0 + 600)
        assertTrue(runsInto(taken, t0 + 540, t0 + 1200))
        assertFalse(runsInto(taken, t0 + 660, t0 + 1200))
        assertFalse(runsInto(emptyList(), t0, t0 + 600))
        // One that ends as the other starts touches it, no more.
        assertFalse(runsInto(taken, t0 + 600, t0 + 1200))
        assertFalse(runsInto(taken, t0 - 600, t0))
        assertTrue(runsInto(taken, t0 + 60, t0 + 120))
    }

    @Test
    fun theChartIsMarkedEveryThirty() {
        assertEquals(listOf(90, 120), rangeMarks(listOf(t0 to 72, t0 + 60 to 138)))
    }
}
