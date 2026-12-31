package org.openstrap.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.WorkoutHeartRateCheck.Strap

class WorkoutHeartRateCheckTest {
    private val t0 = 1_800_000_000L / 60 * 60
    private val none = emptyMap<Long, Int>()

    private fun workout(minutes: Int, start: Long = t0) = AppWorkout(start, start + minutes * 60L, sportType = 23)

    /** Live readings a second from [w]'s start to its end, those the app keeps. */
    private fun live(w: AppWorkout, bpm: (second: Long) -> Int) =
        (0 until w.end!! - w.start).map { AppWorkoutHeartRate(w.start, w.start + it, bpm(it)) }.filter { WorkoutRecorder.isValid(it.bpm) }

    private fun perMinute(minutes: Int, bpm: (minute: Int) -> Int) = (0 until minutes).associate { t0 + it * 60L to bpm(it) }

    @Test
    fun readingsNearTheStrapsStay() {
        val w = workout(30)
        val hr = live(w) { 140 }
        // The most two honest ones were apart, 8.4, and up to the limit.
        for (off in listOf(0, 1, 9, 14)) assertNull(WorkoutHeartRateCheck.corrected(w, hr, Strap(none, perMinute(30) { 140 + off }, none)))
    }

    @Test
    fun oneWrongMinuteIsLeft() {
        val w = workout(30)
        assertNull(WorkoutHeartRateCheck.corrected(w, live(w) { 140 }, Strap(none, perMinute(30) { if (it == 7) 100 else 140 }, none)))
    }

    @Test
    fun aMinuteMustBeOffFromEveryRecordOfTheStraps() {
        val w = workout(10)
        // Its two records of the minutes disagree, and the live one is near the second.
        assertNull(WorkoutHeartRateCheck.corrected(w, live(w) { 140 }, Strap(none, perMinute(10) { 100 }, perMinute(10) { 138 })))
    }

    @Test
    fun withNothingFromTheStrapNothingChanges() {
        val w = workout(10)
        assertNull(WorkoutHeartRateCheck.corrected(w, live(w) { (it % 256).toInt() }, Strap(none, none, none)))
        // Too few readings a minute to compare.
        val sparse = live(w) { 60 }.filter { it.timestamp % 10 == 0L }
        assertNull(WorkoutHeartRateCheck.corrected(w, sparse, Strap(none, perMinute(10) { 140 }, none)))
    }

    /** Heart rate stuck for a while in a workout that was otherwise right: only those minutes go. */
    @Test
    fun onlyTheWrongMinutesAreReplaced() {
        val w = workout(30)
        val c = WorkoutHeartRateCheck.corrected(w, live(w) { if (it / 60 in 10..14) 80 else 150 }, Strap(none, perMinute(30) { 151 }, none))!!
        assertEquals(5, c.wrong)
        assertEquals((10L..14L).map { AppWorkoutHeartRate(t0, t0 + it * 60, 151, fromHistory = true) }, c.readings.filter { it.fromHistory })
        assertEquals(25 * 60, c.readings.count { !it.fromHistory && it.bpm == 150 })
        assertFalse(c.readings.any { it.bpm == 80 })
        assertNull("again changes nothing", WorkoutHeartRateCheck.corrected(w, c.readings, Strap(none, perMinute(30) { 151 }, none)))
    }

    /** Issue 150: 87 minutes of the low byte of the elapsed seconds, at every heart rate a workout can have. */
    @Test
    fun aCounterIsReplacedThroughout() {
        for (heart in 70..190 step 10) {
            val w = workout(87)
            val c = WorkoutHeartRateCheck.corrected(w, live(w) { (it % 256).toInt() }, Strap(none, perMinute(87) { heart }, none))!!
            assertEquals("at $heart", listOf(heart), c.readings.map { it.bpm }.distinct())
            assertEquals(87, c.readings.size)
        }
    }

    @Test
    fun theStrapsSecondsAreTakenWhenItHasThem() {
        val w = workout(20)
        val seconds = (0L until 20 * 60 + 180).associate { t0 + it to 140 + (it % 40).toInt() }
        val c = WorkoutHeartRateCheck.corrected(w, live(w) { (it % 256).toInt() }, Strap(seconds, perMinute(20) { 160 }, none))!!
        assertTrue(c.readings.none { it.fromHistory })
        assertEquals(seconds.filterKeys { it < w.end!! }, c.readings.associate { it.timestamp to it.bpm })
    }

    /** The minutes the start, the end and a pause cut keep the seconds they had, so nothing lands outside the workout. */
    @Test
    fun cutMinutesStayInsideTheWorkout() {
        val start = t0 + 25
        val w = AppWorkout(start, start + 20 * 60 + 10, sportType = 23, pauses = "${t0 + 330}-${t0 + 450}")
        val hr = live(w) { (it % 256).toInt() }.filter { it.timestamp !in t0 + 330..t0 + 450 }
        val c = WorkoutHeartRateCheck.corrected(w, hr, Strap(none, perMinute(21) { 160 }, none))!!
        assertTrue(c.readings.all { it.bpm == 160 && it.timestamp in w.start..w.end!! && it.timestamp !in t0 + 330..t0 + 450 })
        assertTrue(c.readings.filter { it.fromHistory }.none { it.timestamp + 59 in t0 + 330..t0 + 450 || it.timestamp + 59 > w.end!! })
        assertTrue(c.readings.any { it.timestamp < t0 + 60 })
    }

    @Test
    fun minutesTheStrapHasNothingForGoWithAWrongSource() {
        val w = workout(20)
        val c = WorkoutHeartRateCheck.corrected(w, live(w) { (it % 256).toInt() }, Strap(none, perMinute(20) { 150 }.filterKeys { it != t0 + 600 }, none))!!
        assertEquals(19, c.readings.size)
    }
}
