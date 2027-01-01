package org.openstrap.app.device

import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openstrap.app.data.Strength
import org.openstrap.app.data.WorkoutEffectEngine
import org.openstrap.app.data.WorkoutHeartRateCheck
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.WorkoutTarget
import org.openstrap.app.data.Workouts
import org.openstrap.app.data.catching
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.db.AppWorkoutRound
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.data.settings.UserProfile

/**
 * After a history sync, checks finished phone workouts against the strap's own record ([WorkoutHeartRateCheck]) and puts
 * the wrong ones right: their readings, and with them the average, peak, effect, load, kcal and rounds. The graph and zone
 * times are worked out from the readings each time. Running it again changes nothing.
 *
 * Each workout under [lock] and read again inside it, as [WorkoutGapFill]. Its readings and figures are stored together,
 * so one cut short leaves the workout as it was, to be found again.
 */
class WorkoutHeartRateRepair(
    private val dao: HealthDao,
    private val lock: Mutex = WorkoutSession.LOCK,
    private val log: (String) -> Unit = {},
    private val profile: suspend () -> UserProfile = { UserProfile() },
) {
    /** The workouts put [right], as stored now, and whether every one could be checked ([complete]). */
    data class Outcome(val right: List<AppWorkout>, val complete: Boolean)

    /** Checks the workouts of the last [LOOKBACK_S], or with [all] every one stored. */
    suspend fun run(all: Boolean, now: Long = java.time.Instant.now().epochSecond): Outcome {
        val right = mutableListOf<AppWorkout>()
        var complete = true
        for (listed in dao.appWorkoutsOnce(if (all) 0 else now - LOOKBACK_S, now)) {
            if (listed.end == null) continue
            catching { lock.withLock { dao.appWorkoutOnce(listed.start)?.let { repair(it) } } }
                .onSuccess { if (it != null) right += it }
                .onFailure {
                    complete = false
                    Log.w("unstrap", "workout heart rate: ${listed.start} not checked: $it")
                }
        }
        return Outcome(right, complete)
    }

    /** [w] put right and stored, or null when there was nothing to put right. The caller holds [lock]. */
    @Suppress("ReturnCount") // Each early out is a reason to leave the workout as it is.
    private suspend fun repair(w: AppWorkout): AppWorkout? {
        val end = w.recordedEnd ?: w.end ?: return null
        val twins = Workouts.strapTwins(dao.workoutsOnce(w.start, end), w.start..end)
        // Until the strap's history is in up to the end, a wrong last part would look like one the strap has nothing for.
        if (twins.none { Workouts.strapCovers(it.start..it.end, w.start..end) } && strapHistoryEnd() < end - MINUTE_S) return null
        val hr = dao.appWorkoutHeartRateOnce(w.start)
        val c = WorkoutHeartRateCheck.corrected(w, hr, strapOf(w.start, end, twins.map { it.start })) ?: return null
        val now = figures(w, c.readings)
        dao.storeCorrectedWorkout(now, c.readings, rounds(w.start, c.readings))
        log("workout heart rate: ${c.wrong} of ${c.compared} minutes were not the strap's, now taken from its history")
        return now
    }

    private suspend fun strapHistoryEnd(): Long =
        maxOf(dao.latestHeartRateTime().first() ?: 0, dao.latestActivity(Long.MAX_VALUE) ?: 0)

    private suspend fun strapOf(start: Long, end: Long, twins: List<Long>): WorkoutHeartRateCheck.Strap {
        // From the minute it began in.
        val from = start - MINUTE_S
        return WorkoutHeartRateCheck.Strap(
            seconds = twins.flatMap { dao.workoutHeartRateOnce(it) }.associate { it.timestamp to it.bpm },
            averages = dao.heartRateOnce(from, end).filter { it.source == HeartRateSample.SOURCE_HISTORY && it.timestamp % MINUTE_S == 0L }
                .associate { it.timestamp to it.bpm },
            records = dao.activityOnce(from, end).mapNotNull { m -> m.heartRate?.let { m.timestamp to it } }.toMap(),
        )
    }

    /** [w] with every figure that comes from its heart rate worked out again from [hr]. */
    private suspend fun figures(w: AppWorkout, hr: List<AppWorkoutHeartRate>): AppWorkout {
        // A VO2max from the wrong readings goes too: without a kept route it can't be worked out again.
        val fresh = WorkoutEffectEngine(dao).withEffect(WorkoutRecorder.withStats(w.copy(vo2max = null), hr), hr, profile())
        val goal = WorkoutTarget.parse(w.target) as? WorkoutTarget.Kcal ?: return fresh
        // The kcal goal that the wrong readings reached.
        val reached = (fresh.activeKcal ?: 0f) >= goal.kcal
        return if (reached) fresh else fresh.copy(targetReachedAt = null)
    }

    /** The finished rounds with their peak read again from [hr]. */
    private suspend fun rounds(start: Long, hr: List<AppWorkoutHeartRate>): List<AppWorkoutRound> {
        val readings = WorkoutRecorder.expand(hr).map { it.timestamp to it.bpm }
        return dao.roundsOnce(start).mapNotNull { r -> r.workEnd?.let { r.copy(peakBpm = Strength.peak(readings, r.workStart, it)) } }
    }

    companion object {
        /** Bump to have every stored workout checked again; kept under [CHECKED_KEY]. */
        const val RULE = 1
        /** Settings key ([SettingsStore.lastSync]): the [RULE] every workout was last checked with. */
        const val CHECKED_KEY = "workout_hr_check"

        /**
         * Has the next sync check every workout again, after a restore brought some. A mark of its own each time, so a sync
         * already running can't save [RULE] over it ([saveChecked]).
         */
        suspend fun checkAll(settings: SettingsStore, nowMs: Long = System.currentTimeMillis()) =
            settings.setLastSync(CHECKED_KEY, -nowMs)

        /** After every workout was checked with [RULE], from [seen] (what [CHECKED_KEY] held as it began). */
        suspend fun saveChecked(settings: SettingsStore, seen: Long?): Boolean =
            settings.setLastSyncIf(CHECKED_KEY, seen, RULE.toLong())

        /** The strap's history reaches back about this far, so an older workout has nothing new to be checked against. */
        private const val LOOKBACK_S = 7 * 86_400L
        private const val MINUTE_S = 60L
    }
}
