package org.openstrap.app.data

import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import kotlin.math.abs

/**
 * Whether the heart rate the phone recorded live in a workout is the one the strap measured, once the strap's own history
 * of that time is in, and the readings put right where it clearly isn't (issue 150: a counter was recorded for a rowing
 * workout's heart rate, while the strap's own record was right). Plain Kotlin, as [WorkoutRecorder];
 * [org.openstrap.app.device.WorkoutHeartRateRepair] reads and writes the database around it.
 *
 * It compares whole minutes. Over 238 minutes of 13 real workouts (walks, December 2026) the two were 0.6 bpm apart
 * in the middle case, under 5 in 99 of 100, and 8.4 at most. [CLEARLY_OFF_BPM] is nearly twice that worst one, so honest
 * readings stay as they are, and a minute has to be off from every record the strap has of it.
 */
object WorkoutHeartRateCheck {
    /** A minute's live average this far from the strap's isn't the same heart rate. */
    const val CLEARLY_OFF_BPM = 15
    /** The readings a minute needs before its average is compared. */
    const val MIN_READINGS = 30
    /** One minute alone may be a glitch of either; this many are not. */
    const val MIN_WRONG_MINUTES = 2

    /**
     * What the strap has of the workout's time: its heart rate each second, from a session it ran alongside ([seconds]),
     * its average for a minute ([averages], the heart_rate table) and the minute's own record ([records], activity_minute),
     * the last two by minute start.
     */
    class Strap(val seconds: Map<Long, Int>, val averages: Map<Long, Int>, val records: Map<Long, Int>) {
        internal val secondsByMinute =
            seconds.filterValues(WorkoutRecorder::isValid).entries.groupBy({ minuteOf(it.key) }, { it.key to it.value })

        internal fun minute(m: Long): Int? = (averages[m] ?: records[m])?.takeIf(WorkoutRecorder::isValid)

        /** Every figure the strap has for minute [m]. */
        internal fun figures(m: Long): List<Double> = listOfNotNull(
            secondsByMinute[m]?.takeIf { it.size >= MIN_READINGS }?.let { s -> s.map { it.second }.average() },
            averages[m]?.takeIf(WorkoutRecorder::isValid)?.toDouble(), records[m]?.takeIf(WorkoutRecorder::isValid)?.toDouble(),
        )
    }

    /** The workout's readings put right, and how many of the [compared] minutes were [wrong]. */
    data class Corrected(val readings: List<AppWorkoutHeartRate>, val wrong: Int, val compared: Int)

    /**
     * [hr], every reading of [w], with the minutes that are clearly wrong taken from the [strap]; null when they agree or
     * there is too little to tell. When at least half the minutes compared are wrong, and those are at least half of the
     * workout, the source itself was wrong: then every minute is taken from the strap, a counter passing the real heart
     * rate for a moment included, and one the strap has nothing for goes.
     */
    fun corrected(w: AppWorkout, hr: List<AppWorkoutHeartRate>, strap: Strap): Corrected? {
        // Still recording, its end is not known, and it isn't checked.
        val end = w.recordedEnd ?: w.end ?: w.start
        val live = hr.filter { !it.fromHistory }.groupBy { minuteOf(it.timestamp) }
        val whole = WorkoutRecorder.missingMinutes(w.start, end, w.pauseRanges, emptyList()).toHashSet()
        val compared = live.filter { (m, r) -> m in whole && r.size >= MIN_READINGS && strap.figures(m).isNotEmpty() }
        val wrong = compared.filter { (m, r) ->
            val average = r.map { it.bpm }.average()
            strap.figures(m).all { abs(it - average) >= CLEARLY_OFF_BPM }
        }.keys
        if (wrong.size < MIN_WRONG_MINUTES) return null
        val all = wrong.size * 2 >= compared.size && compared.size * 2 >= live.size
        val readings = hr.filter { it.fromHistory } + live.flatMap { (m, r) ->
            if (all || m in wrong) fromStrap(w, m, r, end, whole = m in whole, strap) else r
        }
        return Corrected(readings.sortedBy { it.timestamp }, wrong.size, compared.size)
    }

    /**
     * Minute [m] of [w] from the strap, for its readings [r]: each second of the strap's when it has enough of them, else
     * its figure for the minute. That is a history row, as a filled minute has, in a [whole] minute; one cut by the start,
     * the end or a pause keeps the seconds it had, each at that figure, so nothing spills over the cut.
     */
    private fun fromStrap(
        w: AppWorkout, m: Long, r: List<AppWorkoutHeartRate>, end: Long, whole: Boolean, strap: Strap,
    ): List<AppWorkoutHeartRate> {
        val seconds = strap.secondsByMinute[m].orEmpty().filter { (t, _) -> t in w.start..end && w.pauseRanges.none { t in it } }
        val bpm = strap.minute(m)
        return when {
            seconds.isNotEmpty() && seconds.size >= minOf(MIN_READINGS, r.size) ->
                seconds.map { (t, second) -> AppWorkoutHeartRate(w.start, t, second) }
            bpm == null -> emptyList()
            whole -> listOf(AppWorkoutHeartRate(w.start, m, bpm, fromHistory = true))
            else -> r.map { it.copy(bpm = bpm) }
        }
    }

    private fun minuteOf(t: Long) = Math.floorDiv(t, MINUTE_S) * MINUTE_S

    private const val MINUTE_S = 60L
}
