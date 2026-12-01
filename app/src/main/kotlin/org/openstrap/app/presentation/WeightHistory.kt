package org.openstrap.app.presentation

import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** How far back the weight chart looks. */
enum class WeightRange(val days: Int) {
    Week(DAYS_WEEK),
    Month(DAYS_MONTH),
    Quarter(DAYS_QUARTER),
}

private const val DAYS_WEEK = 7
private const val DAYS_MONTH = 30
private const val DAYS_QUARTER = 90

/**
 * A weight chart's points for [WeightRange]: [values] one a day, null for a day with no measurement, and the [dates]
 * they stand for. [deltaKg] is the change over the range in kilograms (the stored unit, whatever is shown), null until
 * two measurements fall in it.
 */
data class WeightTrend(
    val values: List<Float?>,
    val dates: List<LocalDate>,
    val axisLabels: List<String>,
    val deltaKg: Float?,
    val pointCount: Int,
)

/**
 * The logged weights as a chart: one point a day, the day's newest measurement, from a week to a quarter back, and how
 * much the weight changed over it. Plain functions, so the bucketing is tested without a database.
 */
object WeightHistory {
    fun trend(
        entries: List<BodyWeightRow>,
        range: WeightRange,
        today: LocalDate,
        zone: ZoneId,
        imperial: Boolean,
        locale: Locale = Locale.getDefault(),
    ): WeightTrend {
        val first = today.minusDays((range.days - 1).toLong())
        // The day's newest measurement wins, so two logged on one day leave the later as that day's point.
        val newestOnDay = HashMap<LocalDate, BodyWeightRow>()
        for (entry in entries) {
            val day = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
            if (day < first || day > today) continue
            val held = newestOnDay[day]
            if (held == null || entry.timestamp > held.timestamp) newestOnDay[day] = entry
        }

        val dates = (0 until range.days).map { first.plusDays(it.toLong()) }
        val values = dates.map { day -> newestOnDay[day]?.let { if (imperial) Units.kgToLb(it.weightKg) else it.weightKg } }
        val pointCount = values.count { it != null }

        val inRange = entries
            .filter { Instant.ofEpochSecond(it.timestamp).atZone(zone).toLocalDate().let { day -> day in first..today } }
            .sortedBy { it.timestamp }
        val deltaKg = if (inRange.size >= 2) inRange.last().weightKg - inRange.first().weightKg else null

        return WeightTrend(
            values = values,
            dates = dates,
            axisLabels = listOf(dates.first(), dates[dates.size / 2], dates.last()).map { DayWords.short(it, locale) },
            deltaKg = deltaKg,
            pointCount = pointCount,
        )
    }
}
