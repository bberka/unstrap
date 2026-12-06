package org.openstrap.app.data

import org.openstrap.app.R
import org.openstrap.app.i18n.Strings

/**
 * Strength training as sets and rest rather than distance, worked out in pure Kotlin like [Recovery]. Rest ends at
 * the chosen time or earlier once heart rate drops below a chosen level, whichever comes first (Hevy's rest timer is
 * time only). Arm-worn optical heart rate is least reliable while lifting, so the heart-rate rule is a convenience:
 * the time limit always applies.
 */
@Suppress("TooManyFunctions")
object Strength {
    /** How rest works for a workout, chosen on the ready screen; stored as [code] ("r:90:110"). */
    data class Rest(val seconds: Long, val belowBpm: Int?) {
        val code: String get() = "r:$seconds:${belowBpm ?: 0}"

        companion object {
            val DEFAULT = Rest(90, null)
            fun parse(code: String?): Rest? {
                val parts = code?.split(':')?.takeIf { it.size == 3 && it[0] == "r" } ?: return null
                val s = parts[1].toLongOrNull() ?: return null
                return Rest(s, parts[2].toIntOrNull()?.takeIf { it > 0 })
            }
            val TIMES = listOf(60L, 90L, 120L, 180L)
            val LEVELS = listOf(null, 100, 110, 120)
            val RANGE_S = 30L..300L
        }
    }

    /** Ready's sets stepper; below its first is open, no plan. */
    val SETS = 1..10

    /** The exercise list's built in lifts (workouts spec 11: a short list plus typed names), after your own. */
    val COMMON_LIFTS: List<String> get() = LIFT_IDS.map(Strings.app::get)

    private val LIFT_IDS = listOf(
        R.string.core_strength_bench_press, R.string.core_strength_squat, R.string.core_strength_deadlift,
        R.string.core_strength_overhead_press, R.string.core_strength_barbell_row, R.string.core_strength_pull_up,
        R.string.core_strength_lat_pulldown, R.string.core_strength_romanian_deadlift, R.string.core_strength_hip_thrust,
        R.string.core_strength_leg_press, R.string.core_strength_lunge, R.string.core_strength_dumbbell_curl,
        R.string.core_strength_triceps_extension, R.string.core_strength_push_up, R.string.core_strength_dips,
        R.string.core_strength_plank,
    )

    /** The exercise list: yours, last used first ([used]), then the built in lifts you haven't used. */
    fun exerciseList(used: List<String>): List<String> = used + COMMON_LIFTS.filter { c -> used.none { it.equals(c, ignoreCase = true) } }

    /** Without anything to fill the log card from: 10 reps and 20 kg. */
    const val DEFAULT_REPS = 10
    const val DEFAULT_KG = 20f

    /** The log card's reps and kg steppers. */
    val REPS = 1..100
    const val KG_STEP = 2.5f
    const val KG_MAX = 500f

    fun stepReps(reps: Int, by: Int): Int = (reps + by).coerceIn(REPS)
    fun stepKg(kg: Float, by: Int): Float = (kg + by * KG_STEP).coerceIn(0f, KG_MAX)

    /**
     * What the log card opens on for [exercise] (workouts spec 2.4): the last set of it logged in this workout ([sets]),
     * else what was last logged for it ([lastReps], [lastKg] from the exercise list), else [DEFAULT_REPS] and
     * [DEFAULT_KG].
     */
    fun prefill(exercise: String?, sets: List<org.openstrap.app.data.db.AppWorkoutSet>, lastReps: Int?, lastKg: Float?): Pair<Int, Float> {
        val here = sets.lastOrNull { it.reps != null && it.exercise.equals(exercise, ignoreCase = true) }
        return (here?.reps ?: lastReps ?: DEFAULT_REPS) to (here?.weightKg ?: lastKg ?: DEFAULT_KG)
    }

    /** Kilograms lifted: reps times weight over the sets logged with both; null when none was. */
    fun kgLifted(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Float? {
        val logged = sets.filter { it.reps != null && it.weightKg != null }
        return if (logged.isEmpty()) null else logged.sumOf { it.reps!! * it.weightKg!!.toDouble() }.toFloat()
    }

    /** Reps done over the finished sets ([end] and [reps] both logged); null without any, or when none was counted. */
    fun totalReps(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Int? =
        sets.mapNotNull { s -> s.reps?.takeIf { s.end != null } }.sum().takeIf { it > 0 }

    /** Seconds under the bar: the finished sets' [end] less [start], never negative. */
    fun workSeconds(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Long =
        sets.sumOf { s -> s.end?.let { (it - s.start).coerceAtLeast(0L) } ?: 0L }

    /** Seconds spent resting: each finished set's [restEnd] less its [end], where a rest was recorded. */
    fun restSeconds(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Long = sets.sumOf { s ->
        val end = s.end
        val restEnd = s.restEnd
        if (end != null && restEnd != null && restEnd > end) restEnd - end else 0L
    }

    /** Average duration in seconds of finished sets, or null without any. */
    fun avgSetSeconds(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Long? {
        val finished = sets.mapNotNull { s -> s.end?.let { (it - s.start).coerceAtLeast(0L) } }
        return if (finished.isEmpty()) null else finished.sum() / finished.size
    }

    /** Average duration in seconds of recorded rests, or null without any. */
    fun avgRestSeconds(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): Long? {
        val rests = sets.mapNotNull { s ->
            val end = s.end
            val restEnd = s.restEnd
            if (end != null && restEnd != null && restEnd > end) restEnd - end else null
        }
        return if (rests.isEmpty()) null else rests.sum() / rests.size
    }

    /** Per-exercise summary for a Strength workout: sets, total reps, volume (kg), heaviest set, and Epley est. 1RM. */
    data class ExerciseBreakdown(
        val name: String,
        val sets: Int,
        val reps: Int,
        val volumeKg: Float?,
        val bestWeightKg: Float?,
        val bestReps: Int?,
        val estOneRmKg: Float?,
    )

    /** Epley formula upper rep bound: above 12 reps, 1RM estimates diverge too far from true max. */
    private const val MAX_ONE_RM_REPS = 12
    private const val EPLEY_DIVISOR = 30f

    /**
     * Groups finished sets by trimmed exercise name (preserving first-seen order, skipping unnamed sets) and computes
     * sets, total reps, total kg volume, heaviest set, and Epley estimated 1RM.
     */
    fun exerciseBreakdowns(sets: List<org.openstrap.app.data.db.AppWorkoutSet>): List<ExerciseBreakdown> {
        val grouped = LinkedHashMap<String, Pair<String, MutableList<org.openstrap.app.data.db.AppWorkoutSet>>>()
        sets.filter { it.end != null }.forEach { s ->
            val name = s.exercise?.trim()?.takeIf { it.isNotEmpty() }
            if (name != null) {
                grouped.getOrPut(name.lowercase()) { name to mutableListOf() }.second += s
            }
        }
        return grouped.values.map { (name, list) ->
            val reps = list.sumOf { it.reps ?: 0 }
            val volume = kgLifted(list)?.takeIf { it > 0f }
            val weighted = list.filter { it.weightKg != null && it.weightKg > 0f && (it.reps ?: 0) > 0 }
            val best = weighted.maxWithOrNull(compareBy<org.openstrap.app.data.db.AppWorkoutSet> { it.weightKg!! }.thenBy { it.reps!! })
            val est1Rm = weighted.mapNotNull { s ->
                val r = s.reps ?: return@mapNotNull null
                val w = s.weightKg ?: return@mapNotNull null
                when {
                    r == 1 -> w
                    r in 2..MAX_ONE_RM_REPS -> w * (1f + r / EPLEY_DIVISOR)
                    else -> null
                }
            }.maxOrNull()
            ExerciseBreakdown(name, list.size, reps, volume, best?.weightKg, best?.reps, est1Rm)
        }
    }

    /**
     * The highest heart rate of [readings] (time, bpm, oldest first, as every workout's are) from [from] to [to]; null
     * without any. Found by a binary search and a scan of just that stretch: it's asked once per set row and round.
     */
    fun peak(readings: List<Pair<Long, Int>>, from: Long, to: Long): Int? {
        var lo = 0
        var hi = readings.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (readings[mid].first < from) lo = mid + 1 else hi = mid
        }
        var best: Int? = null
        var i = lo
        while (i < readings.size && readings[i].first <= to) {
            val bpm = readings[i].second
            if (best == null || bpm > best) best = bpm
            i++
        }
        return best
    }

    /** "60", or "62.5" kg. */
    fun kgText(kg: Float): String = if (kg % 1f == 0f) kg.toInt().toString() else String.format(java.util.Locale.ROOT, "%.1f", kg)

    /**
     * Whether a rest that began at [restStart] (and may have been extended to [restUntil]) is over at [now]: its time
     * is up, or heart rate has stayed below the rule's level for [HR_HOLD_S] seconds after [MIN_REST_S] of rest.
     * [hr] is (time, bpm), ascending.
     */
    fun restOver(rest: Rest, restStart: Long, restUntil: Long, hr: List<Pair<Long, Int>>, now: Long): Boolean {
        if (now >= restUntil) return true
        val below = rest.belowBpm ?: return false
        if (now - restStart < MIN_REST_S) return false
        val recent = hr.filter { it.first in (now - HR_HOLD_S)..now }
        return recent.size >= HR_HOLD_S / 2 && recent.all { it.second < below }
    }

    /** Heart rate must hold below the level this long, so one low reading doesn't end rest. */
    const val HR_HOLD_S = 5L
    /** Rest never ends on heart rate this early: the drop after a set takes a moment to show. */
    const val MIN_REST_S = 20L
    /** "+30 s". */
    const val EXTEND_S = 30L
}
