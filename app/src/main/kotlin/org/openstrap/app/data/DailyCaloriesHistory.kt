package org.openstrap.app.data

import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openstrap.app.data.db.DailyCaloriesRow
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.restingHrIn
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.data.settings.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Keeps [DailyCaloriesRow] for every day with data, so week, month and year views read a row rather than run the model.
 * The day shown in the app writes its own row each time its Recovery is worked out ([HealthRepository]). This fills
 * the rest after a sync: days without a row (the first run backfills them all), the last [RECENT_DAYS] (a sync can
 * still bring their minutes or a workout), and every day when the profile or the rule ([MODEL]) has changed, days that
 * have a row but no data included. Phone workouts from before
 * version 20 get their kcal first, so their days count it, and after a profile change every phone workout's kcal is
 * worked out again first, so a day never fits its minutes to a total from the old profile.
 *
 * Each day uses the weight it had ([Weights.on]), so a new weigh-in moves only the days from it to the next one, which
 * [rewriteOwed] works out again.
 *
 * Both writers work a day out with [calories], so a day's page and its bar in the week show the same kcal (data
 * integrity item 18).
 */
class DailyCaloriesHistory(private val dao: HealthDao) {
    private val engine = RecoveryEngine(dao)

    /** The days written. */
    @Suppress("ReturnCount") // Two early outs, no BMR and nothing to write, before the day loop.
    suspend fun update(
        profile: UserProfile, profileChanged: Boolean, zone: ZoneId = ZoneId.systemDefault(), now: Long = Instant.now().epochSecond,
        modelChanged: Boolean = false,
    ): Int {
        if (EnergyExpenditure.bmrPerMinute(profile, profile.age()) == null) return 0
        val effects = WorkoutEffectEngine(dao)
        // A new profile moves every phone workout's kcal, and the days fit their minutes to it, so those go first.
        for (w in dao.appWorkoutsAll()) if (w.end != null && (w.totalKcal == null || profileChanged)) {
            catching { effects.backfillKcal(w, profile, zone, again = profileChanged) }
                .onFailure { log("phone workout ${w.start} kcal", it) }
        }

        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val have = dao.dailyCaloriesDaysOnce().toHashSet()
        val all = profileChanged || modelChanged
        val days = dao.hoursWithData().first().mapTo(sortedSetOf()) { Instant.ofEpochSecond(it * 3600).atZone(zone).toLocalDate() }
            .apply { if (all) addAll(have) }
            .filter { d -> d <= today && (all || d > today.minusDays(RECENT_DAYS.toLong()) || d !in have) }
        if (days.isEmpty()) return 0

        // Max HR is today's for every day, so it's worked out once.
        val maxHr = engine.maxHeartRate(profile, today, zone)
        val vo2max = WeeklyVo2max(profile, zone, dao.weighInsOnce())
        var written = 0
        for (d in days) if (write(d, profile, maxHr, vo2max.on(d), zone, now)) written++
        return written
    }

    /** VO2max for a run of days, worked out once a week and weight, which is all it moves with ([calories]). */
    private inner class WeeklyVo2max(
        private val profile: UserProfile, private val zone: ZoneId, private val weighIns: List<org.openstrap.app.data.db.WeighIn>,
    ) {
        private val firstDay = Weeks.firstDay()
        private val known = HashMap<Pair<LocalDate, Float?>, Float?>()

        suspend fun on(d: LocalDate): Float? {
            val week = Weeks.start(d, firstDay) to Weights.on(weighIns, d, zone)?.kg
            // Not getOrPut, which would work a week without one out again for each of its days.
            if (week !in known) {
                known[week] = catching { engine.vo2max(profile, d, zone, firstDay) }.onFailure { log("VO2max for $d", it) }.getOrNull()
            }
            return known[week]
        }
    }

    /**
     * Writes the rows of the days from [from] to [to] (epoch seconds) again, for a phone workout edited, trimmed or
     * deleted there: its kcal moved, and the day's must follow without waiting for a sync. The day shown rewrites its
     * own anyway. With [only], just those of the days.
     */
    suspend fun updateDays(
        from: Long, to: Long, profile: UserProfile, zone: ZoneId = ZoneId.systemDefault(), now: Long = Instant.now().epochSecond,
        only: Set<LocalDate>? = null,
    ) {
        if (EnergyExpenditure.bmrPerMinute(profile, profile.age()) == null) return
        val first = Instant.ofEpochSecond(from).atZone(zone).toLocalDate()
        val last = Instant.ofEpochSecond(maxOf(from, to)).atZone(zone).toLocalDate()
        val maxHr = engine.maxHeartRate(profile, Instant.ofEpochSecond(now).atZone(zone).toLocalDate(), zone)
        val vo2max = WeeklyVo2max(profile, zone, dao.weighInsOnce())
        var d = first
        while (d <= last) {
            if (only == null || d in only) write(d, profile, maxHr, vo2max.on(d), zone, now)
            d = d.plusDays(1)
        }
    }

    /**
     * Works out again the days a change to the weight log moved ([SettingsStore.weightOwed]), [CHUNK_DAYS] at a time from
     * the earliest, their phone workouts first as [update] does. How far it got is stored after each part, so one cut
     * short carries on where it stopped the next time this runs, which is after a sync at the latest. One at a time: a
     * second call waits, then does what the first left.
     */
    suspend fun rewriteOwed(settings: SettingsStore, zone: ZoneId = ZoneId.systemDefault(), now: Long = Instant.now().epochSecond) =
        rewriteLock.withLock {
            while (rewritePart(settings, zone, now)) Unit
        }

    /** The next part of [rewriteOwed]. Whether there was one. */
    private suspend fun rewritePart(settings: SettingsStore, zone: ZoneId, now: Long): Boolean {
        val owed = settings.weightOwed() ?: return false
        val profile = settings.profile.first()
        val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val next = if (EnergyExpenditure.bmrPerMinute(profile, profile.age()) == null) null else {
            val stored = dao.dailyCaloriesDaysOnce().filter { it <= today && it.toEpochDay() in owed }.sorted()
            val after = stored.getOrNull(CHUNK_DAYS)
            val to = minOf(after?.minusDays(1) ?: today, LocalDate.ofEpochDay(owed.last))
            rewrite(LocalDate.ofEpochDay(owed.first), to, stored.take(CHUNK_DAYS), profile, zone, now)
            after
        }
        settings.weightOwedDone(owed, next?.toEpochDay())
        return true
    }

    /** One part of [rewriteOwed]: the kcal of the phone workouts started from [from] to [to], then the rows of [days]. */
    private suspend fun rewrite(from: LocalDate, to: LocalDate, days: List<LocalDate>, profile: UserProfile, zone: ZoneId, now: Long) {
        val effects = WorkoutEffectEngine(dao)
        val rows = days.toMutableSet()
        for (w in dao.appWorkoutsOnce(Days.start(from, zone), Days.end(to, zone) - 1)) {
            val end = w.end
            if (end == null || Days.date(w.from, zone) !in from..to) continue
            catching { effects.backfillKcal(w, profile, zone, again = true) }.onFailure { log("phone workout ${w.start} kcal", it) }
            // One over midnight moves the day after too.
            rows += Days.date(end, zone)
        }
        if (rows.isNotEmpty()) updateDays(Days.start(rows.min(), zone), Days.start(rows.max(), zone), profile, zone, now, only = rows)
    }

    /** Works out [d] ([calories]) and writes its row. False when the model can't. */
    private suspend fun write(d: LocalDate, profile: UserProfile, maxHr: Float, vo2max: Float?, zone: ZoneId, now: Long): Boolean {
        val e = catching { calories(d, profile, maxHr, vo2max, zone, now) }
            .onFailure { log("energy for $d", it) }.getOrNull() ?: return false
        dao.insertDailyCalories(listOf(row(d, e, now)))
        return true
    }

    /**
     * [d]'s calories, the one rule its row and its page both follow: its own minutes ([RecoveryEngine.calories]) on the
     * strap's daytime resting HR of the [Recovery.RHR_DAYS] up to it, [maxHr] as of today
     * ([RecoveryEngine.maxHeartRate]) and [vo2max] as of its week ([RecoveryEngine.vo2max]). Max HR is today's for
     * every day, so a sync that rewrites a week of rows reads 90 days of heart rate once, not once a day.
     */
    suspend fun calories(
        d: LocalDate, profile: UserProfile, maxHr: Float, vo2max: Float?,
        zone: ZoneId = ZoneId.systemDefault(), now: Long = Instant.now().epochSecond,
    ): EnergyExpenditure.Day? {
        val from = DayWindow.of(d, zone).from
        val restingHr = Recovery.daytimeRestingHr(
            dao.restingHrIn(from - Recovery.RHR_DAYS * 86_400L, from, zone).associate { Days.start(it.day, zone) to it.bpm.toFloat() },
            emptyMap(), from,
        ) ?: DEFAULT_RESTING_HR
        return engine.calories(d, profile, restingHr, maxHr, vo2max, zone, now)
    }

    /** A day or workout the model couldn't work out: it is left as it was, and the reason goes to the log. */
    private fun log(what: String, e: Throwable) = Log.w("unstrap", "daily energy: $what not worked out: $e")

    companion object {
        /** Days back from today rewritten after every sync: the strap's history reaches about a week. */
        const val RECENT_DAYS = 7

        /** The rule the rows follow; a change writes them all again. 2: unworn minutes are resting burn, not activity. */
        const val MODEL = 2

        /**
         * Settings key ([SettingsStore.lastSync]): the [MODEL] the rows were last written with. Anything else writes them
         * all again: none yet, an older rule, or the mark [rewriteAll] leaves.
         */
        const val MODEL_KEY = "daily_energy_model"

        /**
         * Has the next sync write every day again (after a restore: the backup's rows may follow an older rule). A mark
         * of its own each time, so a sync already running, which saves [MODEL] only over the value it started with
         * ([saveModel]), can't write over it.
         */
        suspend fun rewriteAll(settings: SettingsStore, nowMs: Long = System.currentTimeMillis()) =
            settings.setLastSync(MODEL_KEY, -nowMs)

        /** After the rows were written with [MODEL], from [seen] (what [MODEL_KEY] held as they started). */
        suspend fun saveModel(settings: SettingsStore, seen: Long?): Boolean =
            settings.setLastSyncIf(MODEL_KEY, seen, MODEL.toLong())

        private const val DEFAULT_RESTING_HR = 60f

        /** [e] as the row for [day]. */
        fun row(day: LocalDate, e: EnergyExpenditure.Day, now: Long) = DailyCaloriesRow(
            day = day,
            updatedAt = now,
            totalKcal = e.totalKcal,
            activeKcal = e.activeKcal,
            bmrKcal = e.bmrKcal,
            minutesWithData = e.minutesWithData,
            partial = e.partial,
            workoutKcal = e.workoutKcal,
            walkingKcal = e.walkingKcal,
            hourly = e.hourly.total.joinToString(",") { "%.1f".format(java.util.Locale.ROOT, it) },
        )

        /**
         * What in the profile moves every day's calories: height, age, sex and a tested max HR. Not the weight, which
         * is each day's own and has [rewriteOwed]. When it differs from
         * the one the rows were written with, every row is written again. Built from a string, whose hash is the same
         * in every process, as it is stored and compared after the app restarts. An enum's own hash is not.
         */
        fun profileKey(p: UserProfile): Long = "${p.heightCm}|${p.age()}|${p.sex?.name}|${p.maxHeartRate}".hashCode().toLong()

        /** [profileKey] as it was before the weight log, with the weight in it, for [WeightLog.begin] to know the rows by. */
        fun profileKeyWithWeight(p: UserProfile): Long =
            "${p.weightKg}|${p.heightCm}|${p.age()}|${p.sex?.name}|${p.maxHeartRate}".hashCode().toLong()

        /** Settings keys: the [profileKey] the rows were last written with, and the [profileKeyWithWeight] before it. */
        const val PROFILE_KEY = "daily_calories_profile"
        const val PROFILE_KEY_WITH_WEIGHT = "daily_energy_profile"

        /** The days [rewriteOwed] does before it stores how far it got. */
        private const val CHUNK_DAYS = 14
        private val rewriteLock = Mutex()
    }
}
