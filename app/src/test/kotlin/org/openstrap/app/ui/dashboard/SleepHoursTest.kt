package org.openstrap.app.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.openstrap.app.data.db.SleepSession
import java.time.LocalDate
import java.time.ZoneOffset

/** The Sleep detail's Week: hours asleep against your goal, and what it says of them. */
class SleepHoursTest {
    private val date = LocalDate.of(2026, 11, 13)
    private val goal = 450 * 60L

    /** Nights ending on [date], oldest first, by their minutes asleep; null for a night with no sleep. */
    private fun state(vararg minutes: Int?, score: Int? = 80): DayUiState {
        val nights = minutes.mapIndexed { i, m ->
            val d = date.minusDays((minutes.size - 1 - i).toLong())
            val start = d.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
            SleepNight(d, m?.let { SleepSession(start, start + it * 60L, score = score) })
        }
        return DayUiState(date = date, nights = nights, sleep = nights.last().session, loaded = true)
    }

    private fun words(vararg minutes: Int?, today: Boolean = true) = SleepCopy.weekHours(sleepHours(state(*minutes), goal)!!, today)

    @Test fun `the week and the week before are averaged apart`() {
        val w = sleepHours(state(400, 420, 440, 460, 480, 500, 457, 482, 490, 456, 464, 452, 461, 444), goal)!!
        assertEquals(7, w.nights.size)
        assertEquals(464 * 60L, w.average / 60 * 60)
        assertEquals(451 * 60L, w.weekBefore!! / 60 * 60)
        assertEquals(490 * 60L, w.longest)
        assertEquals(6, w.reached)
        assertEquals(80, w.averageScore)
        assertEquals("Above your goal", SleepCopy.weekAgainstGoal(w))
        assertEquals("6 of 7 nights reached your goal. Last night was the shortest.", SleepCopy.weekHours(w, today = true))
        assertEquals("6 of 7 nights reached your goal. That night was the shortest.", SleepCopy.weekHours(w, today = false))
    }

    @Test fun `nights without sleep are left out, not counted as zero`() {
        val w = sleepHours(state(480, null, 480, null, 420, 420, null), goal)!!
        assertEquals(4, w.count)
        assertEquals(450 * 60L, w.average)
        assertEquals("At your goal", SleepCopy.weekAgainstGoal(w))
        assertNull(w.nights.last().second)
        // The night shown has no sleep, so nothing is said of it.
        assertEquals("2 of 4 nights reached your goal.", SleepCopy.weekHours(w, today = true))
        assertNull(w.weekBefore)
    }

    @Test fun `under three nights there is no comparison with the goal`() {
        for (minutes in listOf(arrayOf(null, null, 480), arrayOf(null, 460, 400))) {
            val w = sleepHours(state(*minutes), goal)!!
            assertNull(SleepCopy.weekAgainstGoal(w))
            assertNull(SleepCopy.weekHours(w, today = true))
        }
        assertEquals("Below your goal", SleepCopy.weekAgainstGoal(sleepHours(state(460, 400, 400), goal)!!))
    }

    @Test fun `a screen reader hears each night`() {
        assertEquals("Tuesday, 7 h 12 min asleep", SleepCopy.weekNight("Tuesday", 432 * 60L))
        assertEquals("Tuesday, no sleep", SleepCopy.weekNight("Tuesday", null))
    }

    @Test fun `the Activity week page averages the same nights to the same figure`() {
        val asleep = listOf(452 * 60L + 59, 461 * 60L + 59, 444 * 60L)
        val days = asleep.mapIndexed { i, s -> WeekStory.Day(date.plusDays(i.toLong()), null, null, emptyList(), s) }
        assertEquals(sleepHours(state(452, 461, 444), goal)!!.average, WeekStory.totals(days).asleepANight)
    }

    @Test fun `every night and no night have their own words`() {
        assertEquals("Every night reached your goal. Last night was the longest.", words(460, 455, 480))
        assertEquals("No night reached your goal.", words(400, 380, 390))
        // A tie is nobody's shortest.
        assertEquals("1 of 3 nights reached your goal.", words(460, 400, 400))
    }

    @Test fun `no sleep in the week is null, whatever the week before had`() {
        assertNull(sleepHours(state(480, null, null, null, null, null, null, null), goal))
        assertNull(sleepHours(DayUiState(date = date), goal))
    }

    @Test fun `a week without scores has no average score`() {
        assertNull(sleepHours(state(480, 470, 460, score = null), goal)!!.averageScore)
    }
}
