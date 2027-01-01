package org.openstrap.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartTraceTest {
    private fun trace(vararg readings: Pair<Long, Int>) = HeartTrace().apply { readings.forEach { add(it.first, it.second) } }

    private fun every(seconds: Long, bpm: (Long) -> Int = { 120 }) =
        HeartTrace().apply { (0 until seconds).forEach { add(1_000 + it, bpm(it)) } }.points()

    @Test fun `each step is its average and the last point the latest reading`() {
        val line = trace(100L to 100, 105L to 110, 110L to 120, 118L to 140).points()
        assertEquals(listOf(102L to 105, 118L to 140), line)
    }

    @Test fun `a long workout stays at sixty points at most, about one a minute after half an hour`() {
        listOf(600L, 1800L, 3600L, 6 * 3600L).forEach { seconds ->
            val line = every(seconds)
            assertTrue("$seconds s: ${line.size}", line.size in 30..HeartTrace.MAX_STEPS)
            assertEquals(1_000 + seconds - 1, line.last().first)
        }
    }

    @Test fun `thinning keeps the averages exact`() {
        // 20 minutes at 100 and 20 at 160: after the steps have doubled, the two halves still average themselves.
        val line = every(2400) { if (it < 1200) 100 else 160 }
        assertEquals(setOf(100, 160), line.mapNotNull { it.second }.toSet())
    }

    @Test fun `a long gap breaks the line and a minute of strap history does not`() {
        val gap = trace(0L to 100, 1L to 100, 300L to 130).points()
        assertNull(gap[1].second)
        assertEquals(3, gap.size)
        assertEquals(3, trace(0L to 100, 60L to 100, 120L to 100).points().size)
    }

    @Test fun `cleared, it starts again`() {
        val t = trace(0L to 100)
        t.clear()
        assertEquals(emptyList<Pair<Long, Int?>>(), t.points())
    }
}
