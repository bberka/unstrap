package org.openstrap.app.presentation

import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How far back the weight chart looks. [days] is null for [All], which spans from the earliest logged entry to today. */
enum class WeightRange(val days: Int?) {
    Week(DAYS_WEEK),
    Month(DAYS_MONTH),
    Quarter(DAYS_QUARTER),
    Year(DAYS_YEAR),
    All(null),
}

private const val DAYS_WEEK = 7
private const val DAYS_MONTH = 30
private const val DAYS_QUARTER = 90
private const val DAYS_YEAR = 365
private const val MAX_POINTS = 90
private const val MIN_RATE_DAYS = 3L
private const val DAYS_PER_WEEK = 7f

/**
 * A weight chart's points for [WeightRange]: only days that have a measurement are plotted (days with no data are
 * omitted so the line spans the full chart width). [deltaKg], [minKg], [maxKg], [avgKg], and [weeklyRateKg] stay in
 * kilograms (the stored unit, whatever is shown).
 */
data class WeightTrend(
    val values: List<Float?>,
    val dates: List<LocalDate>,
    val axisLabels: List<String>,
    val deltaKg: Float?,
    val pointCount: Int,
    val minKg: Float? = null,
    val maxKg: Float? = null,
    val avgKg: Float? = null,
    val weeklyRateKg: Float? = null,
)

/**
 * The logged weights as a chart: one point per logged day in the range (the day's newest measurement wins), omitting
 * empty days, downsampled to [MAX_POINTS] for very long histories, plus range summary statistics.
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
        val first = range.days?.let { today.minusDays((it - 1).toLong()) }

        val inRange = entries
            .filter { entry ->
                val day = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
                !day.isAfter(today) && (first == null || !day.isBefore(first))
            }
            .sortedBy { it.timestamp }

        // Keep the newest measurement per local day, in chronological order (empty days omitted).
        val newestOnDay = LinkedHashMap<LocalDate, BodyWeightRow>()
        for (entry in inRange) {
            val day = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
            val held = newestOnDay[day]
            if (held == null || entry.timestamp > held.timestamp) newestOnDay[day] = entry
        }
        val dayPairs = newestOnDay.entries.sortedBy { it.key }.map { it.key to it.value }
        val plotted = if (dayPairs.size <= MAX_POINTS) {
            dayPairs
        } else {
            val lastIndex = dayPairs.lastIndex
            (0 until MAX_POINTS).map { i ->
                dayPairs[(i.toLong() * lastIndex / (MAX_POINTS - 1)).toInt()]
            }
        }

        val dates = plotted.map { it.first }
        val values = plotted.map { (_, row) -> if (imperial) Units.kgToLb(row.weightKg) else row.weightKg }
        val pointCount = values.size

        val deltaKg = if (inRange.size >= 2) inRange.last().weightKg - inRange.first().weightKg else null
        val minKg = inRange.minOfOrNull { it.weightKg }
        val maxKg = inRange.maxOfOrNull { it.weightKg }
        val avgKg = if (inRange.isNotEmpty()) inRange.sumOf { it.weightKg.toDouble() }.toFloat() / inRange.size else null
        val weeklyRateKg = if (deltaKg != null) {
            val firstDay = Instant.ofEpochSecond(inRange.first().timestamp).atZone(zone).toLocalDate()
            val lastDay = Instant.ofEpochSecond(inRange.last().timestamp).atZone(zone).toLocalDate()
            val daysBetween = ChronoUnit.DAYS.between(firstDay, lastDay)
            if (daysBetween >= MIN_RATE_DAYS) deltaKg * (DAYS_PER_WEEK / daysBetween.toFloat()) else null
        } else {
            null
        }

        val axisDates = when {
            dates.isEmpty() -> emptyList()
            dates.size == 1 -> listOf(dates.first())
            dates.size == 2 -> listOf(dates.first(), dates.last())
            else -> listOf(dates.first(), dates[dates.size / 2], dates.last())
        }

        return WeightTrend(
            values = values,
            dates = dates,
            axisLabels = axisDates.map { DayWords.short(it, locale) },
            deltaKg = deltaKg,
            pointCount = pointCount,
            minKg = minKg,
            maxKg = maxKg,
            avgKg = avgKg,
            weeklyRateKg = weeklyRateKg,
        )
    }
}
