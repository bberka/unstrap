package org.openstrap.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrengthTest {
    private fun hr(from: Long, to: Long, bpm: Int) = (from until to).map { it to bpm }

    @Test
    fun restEndsAtItsTime() {
        val rest = Strength.Rest(90, null)
        assertFalse(Strength.restOver(rest, 0, 90, hr(0, 89, 150), 89))
        assertTrue(Strength.restOver(rest, 0, 90, hr(0, 90, 150), 90))
    }

    @Test
    fun orEarlierOnceHeartRateHoldsBelowTheLevel() {
        val rest = Strength.Rest(90, 110)
        val h = hr(0, 30, 130) + hr(30, 60, 105)
        // Below since 30; held 5 s by 35.
        assertFalse(Strength.restOver(rest, 0, 90, h, 33))
        assertTrue(Strength.restOver(rest, 0, 90, h, 35))
    }

    @Test
    fun notOnHeartRateTooEarlyOrOnOneLowReading() {
        val rest = Strength.Rest(90, 110)
        assertFalse(Strength.restOver(rest, 0, 90, hr(0, 20, 100), 15))
        val spike = hr(0, 40, 130) + listOf(40L to 100) + hr(41, 50, 130)
        assertFalse(Strength.restOver(rest, 0, 90, spike, 45))
    }

    @Test
    fun theTimeLimitAlwaysAppliesAndExtends() {
        val rest = Strength.Rest(60, 110)
        // Heart rate never drops: rest still ends at its time, or when extended, at the new time.
        assertTrue(Strength.restOver(rest, 0, 60, hr(0, 60, 140), 60))
        assertFalse(Strength.restOver(rest, 0, 60 + Strength.EXTEND_S, hr(0, 70, 140), 70))
    }

    @Test
    fun restCodesRoundTrip() {
        assertEquals(Strength.Rest(90, 110), Strength.Rest.parse(Strength.Rest(90, 110).code))
        assertEquals(Strength.Rest(120, null), Strength.Rest.parse(Strength.Rest(120, null).code))
        assertNull(Strength.Rest.parse("x"))
    }

    private fun set(i: Int, exercise: String?, reps: Int?, kg: Float?) =
        org.openstrap.app.data.db.AppWorkoutSet(1, i, 100L * i, 100L * i + 40, exercise = exercise, reps = reps, weightKg = kg)

    @Test
    fun theLogCardFillsFromTheLastSetOfThatExercise() {
        val sets = listOf(set(0, "Bench press", 10, 60f), set(1, "Squat", 8, 100f), set(2, "Bench press", 8, 62.5f), set(3, "Bench press", null, null))
        // This workout's last logged set of it comes first, matched whatever the case.
        assertEquals(8 to 62.5f, Strength.prefill("bench press", sets, 12, 50f))
        // Not logged here yet: what the exercise list remembers, else the defaults.
        assertEquals(12 to 50f, Strength.prefill("Deadlift", sets, 12, 50f))
        assertEquals(Strength.DEFAULT_REPS to Strength.DEFAULT_KG, Strength.prefill("Deadlift", sets, null, null))
    }

    @Test
    fun kgLiftedCountsOnlyLoggedSets() {
        val sets = listOf(set(0, "Bench press", 10, 60f), set(1, "Squat", 8, 100f), set(2, null, null, null), set(3, "Plank", 1, null))
        assertEquals(1400f, Strength.kgLifted(sets)!!, 1e-3f)
        assertNull(Strength.kgLifted(listOf(set(0, null, null, null))))
    }

    @Test
    fun yourExercisesComeBeforeTheCommonLifts() {
        val list = Strength.exerciseList(listOf("Cable fly", "squat"))
        assertEquals(listOf("Cable fly", "squat", "Bench press"), list.take(3))
        assertEquals(1, list.count { it.equals("Squat", ignoreCase = true) })
    }

    @Test
    fun logSteppersAndWeights() {
        assertEquals(62.5f, Strength.stepKg(60f, 1))
        assertEquals(0f, Strength.stepKg(0f, -1))
        assertEquals(1, Strength.stepReps(1, -1))
        assertEquals("60", Strength.kgText(60f))
        assertEquals("62.5", Strength.kgText(62.5f))
        assertEquals(148, Strength.peak(listOf(10L to 120, 20L to 148, 50L to 160), 0, 40))
        // Both ends count; nothing in the span, or nothing at all, is no peak.
        assertEquals(160, Strength.peak(listOf(10L to 120, 20L to 148, 50L to 160), 20, 50))
        assertEquals(null, Strength.peak(listOf(10L to 120, 50L to 160), 20, 40))
        assertEquals(null, Strength.peak(emptyList(), 0, 40))
    }

    @Test
    fun totalRepsWorkAndRestSeconds() {
        val sets = listOf(
            org.openstrap.app.data.db.AppWorkoutSet(1, 0, start = 100, end = 145, restEnd = 235, reps = 10, weightKg = 60f),
            org.openstrap.app.data.db.AppWorkoutSet(1, 1, start = 240, end = 290, restEnd = 380, reps = 8, weightKg = 65f),
            // Unfinished set: ignored by totalReps, workSeconds, restSeconds.
            org.openstrap.app.data.db.AppWorkoutSet(1, 2, start = 390, end = null, restEnd = null, reps = 12, weightKg = 65f),
            // Finished unlogged set with no rest.
            org.openstrap.app.data.db.AppWorkoutSet(1, 3, start = 500, end = 530, restEnd = null, reps = null, weightKg = null),
        )
        assertEquals(18, Strength.totalReps(sets))
        assertEquals(45L + 50L + 30L, Strength.workSeconds(sets))
        assertEquals(90L + 90L, Strength.restSeconds(sets))
        assertNull(Strength.totalReps(emptyList()))
        assertNull(Strength.totalReps(listOf(set(0, null, null, null))))
        assertEquals(0L, Strength.workSeconds(emptyList()))
        assertEquals(0L, Strength.restSeconds(emptyList()))
        assertEquals(41L, Strength.avgSetSeconds(sets))
        assertEquals(90L, Strength.avgRestSeconds(sets))
        assertNull(Strength.avgSetSeconds(emptyList()))
        assertNull(Strength.avgRestSeconds(emptyList()))
    }

    @Test
    fun exerciseBreakdownsGroupsByNameAndEstimates1Rm() {
        val sets = listOf(
            org.openstrap.app.data.db.AppWorkoutSet(1, 0, exercise = "Bench press", start = 100, end = 140, restEnd = 230, reps = 10, weightKg = 60f),
            org.openstrap.app.data.db.AppWorkoutSet(1, 1, exercise = "Bench press", start = 240, end = 285, restEnd = 375, reps = 6, weightKg = 70f),
            org.openstrap.app.data.db.AppWorkoutSet(1, 2, exercise = "Squat", start = 400, end = 450, restEnd = null, reps = 5, weightKg = 100f),
            // Unnamed set is skipped in per-exercise breakdown.
            org.openstrap.app.data.db.AppWorkoutSet(1, 3, exercise = null, start = 500, end = 540, restEnd = null, reps = 10, weightKg = 20f),
        )
        val rows = Strength.exerciseBreakdowns(sets)
        assertEquals(2, rows.size)
        assertEquals("Bench press", rows[0].name)
        assertEquals(2, rows[0].sets)
        assertEquals(16, rows[0].reps)
        assertEquals(1020f, rows[0].volumeKg)
        // Epley: 70 * (1 + 6/30) = 84.0 vs 60 * (1 + 10/30) = 80.0 -> 84.0
        assertEquals(84f, rows[0].estOneRmKg!!, 0.01f)
        assertEquals("Squat", rows[1].name)
        assertEquals(1, rows[1].sets)
        assertEquals(5, rows[1].reps)
        assertEquals(500f, rows[1].volumeKg)
    }

    @Test
    fun exerciseBreakdownsGroupsCaseInsensitivelyAndOmitsZeroKgVolume() {
        val sets = listOf(
            org.openstrap.app.data.db.AppWorkoutSet(1, 0, exercise = "Bench Press", start = 100, end = 140, restEnd = null, reps = 10, weightKg = 60f),
            org.openstrap.app.data.db.AppWorkoutSet(1, 1, exercise = "  bench press  ", start = 200, end = 240, restEnd = null, reps = 8, weightKg = 60f),
            org.openstrap.app.data.db.AppWorkoutSet(1, 2, exercise = "Push-ups", start = 300, end = 340, restEnd = null, reps = 20, weightKg = 0f),
        )
        val rows = Strength.exerciseBreakdowns(sets)
        assertEquals(2, rows.size)
        assertEquals("Bench Press", rows[0].name)
        assertEquals(2, rows[0].sets)
        assertEquals(18, rows[0].reps)
        assertEquals(1080f, rows[0].volumeKg)
        assertEquals("Push-ups", rows[1].name)
        assertEquals(1, rows[1].sets)
        assertEquals(20, rows[1].reps)
        assertNull(rows[1].volumeKg)
        assertNull(rows[1].estOneRmKg)
    }
}
