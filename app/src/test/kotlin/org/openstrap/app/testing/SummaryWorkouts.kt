package org.openstrap.app.testing

import org.openstrap.app.data.HeartZones
import org.openstrap.app.data.Structure
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.db.AppWorkoutRound
import org.openstrap.app.data.db.WorkoutHeartRate
import org.openstrap.app.ui.workout.PhoneSummary
import kotlin.math.roundToInt
import kotlin.math.sin

/** Phone workouts of the sample week for the summary tests: a warm up, then a wavering hard middle. */
object SummaryWorkouts {
    /** Fri 13 Nov 2026, 18:05 UTC. */
    const val START = 1_794_593_100L
    const val SECONDS = 1_920L
    private const val MAX_HR = 186

    /**
     * [sport] recorded on the phone for [SECONDS]; [heart] off for no heart rate at all, [pausedFor] seconds paused,
     * [keptFor] its end trimmed to that long, [halves] a game's two halves.
     */
    fun of(sport: Int, heart: Boolean = true, pausedFor: Long = 0, keptFor: Long? = null, halves: Boolean = false): PhoneSummary {
        val end = START + (keptFor ?: SECONDS)
        val pauses = if (pausedFor > 0) "${START + 600}-${START + 600 + pausedFor}" else ""
        val readings = if (!heart) emptyList() else (0L..SECONDS step 5).map { t ->
            val bpm = (if (t < 420) 96 + t * 44 / 420 else 140 + (sin(t / 90.0) * 12 + (t - 420) * 14.0 / SECONDS).toLong())
            AppWorkoutHeartRate(START, START + t, bpm.toInt(), false)
        }
        val shown = readings.filter { it.timestamp <= end }
        val w = AppWorkout(
            START, end, sport, pauses = pauses, recordedEnd = keptFor?.let { START + SECONDS },
            averageHeartRate = shown.map { it.bpm }.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
            maxHeartRate = shown.maxOfOrNull { it.bpm },
        )
        val rounds = if (!halves) emptyList() else listOf(
            AppWorkoutRound(START, 0, START, START + 900), AppWorkoutRound(START, 1, START + 960, end),
        )
        return PhoneSummary(
            WorkoutRecorder.analyse(w, readings, MAX_HR, HeartZones.STANDARD),
            shown.map { WorkoutHeartRate(START, it.timestamp, it.bpm) }, START, START + SECONDS, null,
            structure = if (halves) Structure.Periods(2, 900, 60) else null, rounds = rounds,
        )
    }
}
