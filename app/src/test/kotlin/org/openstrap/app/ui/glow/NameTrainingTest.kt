package org.openstrap.app.ui.glow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.data.HeartZones
import org.openstrap.app.data.WorkoutAnalysis
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.Workouts
import org.openstrap.app.data.db.AppWorkout

/** A free training's name stands for its sport's, and the names used before are offered again. */
class NameTrainingTest {
    private fun training(start: Long, name: String?, sport: Int = 5): WorkoutAnalysis =
        WorkoutRecorder.analyse(AppWorkout(start, start + 3000, sport, name = name), emptyList(), 190, HeartZones.STANDARD)

    @Test
    fun theNameStandsForTheSport() {
        assertEquals("Climbing", training(1000, "Climbing").sportName)
        assertEquals(Workouts.sportName(5), training(1000, null).sportName)
    }

    @Test
    fun onlyAFreeTrainingIsNamed() {
        assertTrue(training(1000, null).canName)
        assertFalse(training(1000, null, sport = 1).canName)
    }

    @Test
    fun namesComeLastUsedFirstOnceEach() {
        val all = listOf(training(1000, "Circuit"), training(5000, "Climbing"), training(9000, "circuit"), training(13_000, null))
        assertEquals(listOf("circuit", "Climbing"), namesUsed(all, null))
        assertEquals(listOf("circuit"), namesUsed(all, "Climbing"))
    }
}
