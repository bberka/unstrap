package org.openstrap.app.ui.dashboard

import androidx.compose.ui.graphics.Color
import org.openstrap.app.R
import org.openstrap.app.data.History
import org.openstrap.app.data.SleepHistory
import org.openstrap.app.data.SleepRegularity
import org.openstrap.app.i18n.Strings
import org.openstrap.app.presentation.TimeOfDay
import org.openstrap.app.ui.theme.MetricColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.openstrap.app.ui.glow.pictures.BedWake
import java.time.ZoneId
import kotlin.math.roundToInt
import org.openstrap.app.presentation.AFTER_FIRST_NIGHT
import org.openstrap.app.presentation.DetailCopy
import org.openstrap.app.presentation.Metric
import org.openstrap.app.presentation.TodayCopy

/**
 * A row of the Sleep tab's night vitals: the [value] in dot-matrix digits (null while there's none), what it says
 * against your previous nights ([status]) and which way it's off ([direction], null with no normal yet).
 */
internal class NightVital(
    val metric: Metric,
    val label: String,
    val color: Color,
    val value: String?,
    val status: String,
    val direction: Int? = null,
)

/**
 * The six night vitals the Sleep tab lists (spec 5.2), always all six, in order: lowest heart rate, HRV, breathing
 * rate, blood oxygen, skin temperature (its level, with the signed change from your normal under it once there is one) and
 * average heart rate.
 * HRV, breathing, blood oxygen and skin temperature are read against your previous nights once there are a week of them.
 * Blood oxygen's line says it is the night average, and skin temperature's its change from your normal.
 */
internal fun nightVitals(state: DayUiState, firstNights: Boolean = false, strings: Strings = Strings.app): List<NightVital> {
    val session = state.sleep
    val missing = when {
        firstNights && session == null -> AFTER_FIRST_NIGHT
        session == null -> strings.get(R.string.day_sleep_vital_no_sleep)
        else -> strings.get(R.string.day_sleep_vital_no_reading)
    }
    // The same value and normal the night-scoped detail shows ([SleepCopy]).
    fun against(
        metric: Metric, label: String, color: Color, second: (Float, History.Normal?) -> String? = { _, _ -> null },
        show: (Float, History.Normal?) -> String,
    ): NightVital {
        val v = SleepCopy.nightValue(state, metric) ?: return NightVital(metric, label, color, null, missing)
        val n = SleepCopy.nightNormal(state, metric)
        val direction = History.status(v, n)
        val status = second(v, n) ?: SleepCopy.learning(state, metric, strings) ?: TodayCopy.normalWord(direction)
        return NightVital(metric, label, color, show(v, n), status, direction.takeIf { n != null })
    }
    val lowest = SleepCopy.lowestHeart(state)
    val average = SleepCopy.averageHeart(state)
    return listOf(
        NightVital(
            Metric.HeartRate, strings.get(R.string.day_sleep_vital_lowest_heart), MetricColors.heart, lowest?.y?.roundToInt()?.toString(),
            lowest?.let { strings.format(R.string.day_sleep_vital_lowest_at, clockOf(it.x)) } ?: missing,
        ),
        against(Metric.Hrv, strings.get(R.string.day_info_hrv_name), MetricColors.hrv) { v, _ -> "${v.roundToInt()}" },
        against(Metric.Breathing, strings.get(R.string.day_info_breathing_name), MetricColors.sleepLight) { v, _ ->
            Metric.Breathing.format(v)
        },
        // Blood oxygen is read all day too, so its row says this is the night's average.
        against(
            Metric.Spo2, strings.get(R.string.day_info_spo2_name), MetricColors.spo2,
            second = { _, _ -> strings.get(R.string.glow_today_spo2_night_average) },
        ) { v, _ -> "${v.roundToInt()}%" },
        // The night's average level, with how far it is from your normal under it once there is one.
        against(
            Metric.SkinTemperature, strings.get(R.string.day_info_skin_temp_name), MetricColors.temperature,
            second = { v, n -> n?.let { DetailCopy.changeWithUnit(Metric.SkinTemperature, v - it.mean) } },
        ) { v, _ -> Metric.SkinTemperature.format(v) },
        NightVital(
            Metric.HeartRate, strings.get(R.string.day_sleep_vital_average_heart), MetricColors.heart, average?.toString(),
            if (average != null) strings.get(R.string.day_sleep_vital_while_asleep) else missing,
        ),
    )
}

/**
 * The last seven nights: when each sleep started and ended on a shared clock, your usual times and how regular the
 * week was. Regularity is the Sleep Regularity Index from RecoveryResult
 * (SleepRegularity.Result.sri), banded at the UK Biobank quintile cuts; null [regularity] means it is still loading.
 */
internal class SleepWeek(
    val nights: List<SleepNight>,
    val slept: Int,
    val usual: SleepHistory.UsualTimes?,
    val regularity: SleepRegularity.Result?,
) {
    /** The SRI shown as "Regularity", or null when withheld or loading. Its method is in its info sheet ([InfoCopy.regularityNotes]). */
    val sri: Float? get() = regularity?.sri
    val band: SleepRegularity.Band? get() = regularity?.band
}

/** The last seven nights' facts, or null when none of them has sleep. [regularity] comes from the selected day's recovery. */
internal fun sleepWeek(
    state: DayUiState, regularity: SleepRegularity.Result?, zone: ZoneId = ZoneId.systemDefault(),
): SleepWeek? {
    val week = state.nights.takeLast(SleepHistory.WEEK_NIGHTS)
    val slept = week.filter { it.session != null }
    if (slept.isEmpty()) return null
    return SleepWeek(
        nights = week,
        slept = slept.size,
        usual = SleepHistory.usualTimes(state.nights.mapNotNull { n -> n.session?.let { n.date to it } }.toMap(), state.date, zone),
        regularity = regularity,
    )
}

/**
 * The Sleep score detail's Week (board HaloDetailSleepWeek): how long you slept each of the last 7 nights against your
 * goal of [goalSeconds]. [nights] are oldest first, the night shown last, with null for a night with no sleep, which
 * the averages and counts leave out.
 */
internal class SleepHours(val nights: List<Pair<LocalDate, Long?>>, val goalSeconds: Long, val weekBefore: Long?, val averageScore: Int?) {
    private val slept = nights.mapNotNull { it.second }

    /** Nights with sleep. */
    val count: Int get() = slept.size

    /** Nights that reached the goal. */
    val reached: Int = slept.count { it >= goalSeconds }
    val average: Long = SleepHistory.averageAsleep(slept) ?: 0L
    val longest: Long = slept.max()

    /** Whether there are nights enough ([MIN_TO_COMPARE]) to set the week against the goal and rank its nights. */
    val compares: Boolean get() = count >= MIN_TO_COMPARE

    /** Whether the night shown is the week's shortest or longest on its own; false for both unless the week [compares]. */
    val lastIsShortest: Boolean get() = ranked { others, last -> last < others.min() }
    val lastIsLongest: Boolean get() = ranked { others, last -> last > others.max() }

    private fun ranked(test: (List<Long>, Long) -> Boolean): Boolean {
        val last = nights.last().second ?: return false
        return compares && test(slept.dropLast(1), last)
    }

    private companion object {
        const val MIN_TO_COMPARE = 3
    }
}

/** The week's [SleepHours] in whole minutes, as they are shown; null when none of its nights has sleep. */
internal fun sleepHours(state: DayUiState, goalSeconds: Long): SleepHours? {
    // The night shown goes by the day's own figures, so Day and Week say the same length and score for it.
    fun asleep(n: SleepNight) =
        (if (n.date == state.date) state.asleepSeconds else n.asleepSeconds)?.let { it / MINUTE_SECONDS * MINUTE_SECONDS }
    fun score(n: SleepNight) = if (n.date == state.date) state.sleep?.score else n.session?.score
    val week = state.nights.takeLast(SleepHistory.WEEK_NIGHTS)
    if (week.all { asleep(it) == null }) return null
    val before = state.nights.dropLast(SleepHistory.WEEK_NIGHTS).takeLast(SleepHistory.WEEK_NIGHTS).mapNotNull(::asleep)
    return SleepHours(
        week.map { it.date to asleep(it) }, goalSeconds,
        weekBefore = SleepHistory.averageAsleep(before),
        averageScore = week.mapNotNull(::score).takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
    )
}

private const val MINUTE_SECONDS = 60L

/**
 * The week's nights as Sleep regularity's bed and wake bars ([org.openstrap.app.ui.glow.pictures.BedWakeBars]): each
 * night's falling asleep and waking as clock times, null for a night with no sleep, oldest first, and your usual
 * times ([SleepWeek.usual]) the same way, null while there are none.
 */
internal fun bedWakeWeek(week: SleepWeek, zone: ZoneId): Pair<List<BedWake?>, BedWake?> {
    fun at(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(zone).toLocalTime()
    fun clock(minutes: Int) = SleepHistory.clockMinutes(minutes).let { LocalTime.of(it / 60, it % 60) }
    val nights = week.nights.map { n -> n.session?.let { BedWake(at(it.start), at(it.end)) } }
    val usual = week.usual?.let { BedWake(clock(it.bedtime), clock(it.wake)) }
    return nights to usual
}

/** The hours of the day the naps picture spans ([org.openstrap.app.ui.glow.pictures.NapDay]), from and to. */
internal const val NAP_DAY_FROM_HOUR = 6
internal const val NAP_DAY_TO_HOUR = 22

/**
 * The span of [date] the naps picture covers, in epoch seconds: [NAP_DAY_FROM_HOUR] to [NAP_DAY_TO_HOUR], stretched to
 * the hour so a nap outside it still fits.
 */
internal fun napDaySpan(date: java.time.LocalDate, naps: List<org.openstrap.app.data.db.SleepSession>, zone: ZoneId): LongRange {
    val from = date.atTime(NAP_DAY_FROM_HOUR, 0).atZone(zone).toEpochSecond()
    val to = date.atTime(NAP_DAY_TO_HOUR, 0).atZone(zone).toEpochSecond()
    val hour = 3600L
    val start = minOf(from, naps.minOfOrNull { Math.floorDiv(it.start, hour) * hour } ?: from)
    val end = maxOf(to, naps.maxOfOrNull { Math.floorDiv(it.end + hour - 1, hour) * hour } ?: to)
    return start..end
}

private fun clockOf(epochSeconds: Long): String = TimeOfDay.format(epochSeconds, ZoneId.systemDefault())
