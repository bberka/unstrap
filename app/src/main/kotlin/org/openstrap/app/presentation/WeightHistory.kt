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
private const val MAX_BUCKETS = 90
private const val MIN_RATE_DAYS = 3L
private const val DAYS_PER_WEEK = 7f

/**
 * A weight chart's points for [WeightRange]: [values] one per day (or evenly-spaced bucket for spans over 90 days),
 * null for an empty slot, and the [dates] they stand for. [deltaKg], [minKg], [maxKg], [avgKg], and [weeklyRateKg]
 * stay in kilograms (the stored unit, whatever is shown).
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
 * The logged weights as a chart: one point per day up to a quarter, or evenly-spaced buckets for a year or all time,
 * the newest measurement winning each slot, plus range summary statistics. Plain functions, tested without a database.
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
        val earliestDay = entries
            .map { Instant.ofEpochSecond(it.timestamp).atZone(zone).toLocalDate() }
            .filter { !it.isAfter(today) }
            .minOrNull()
        val spanDays = when (val fixed = range.days) {
            null -> earliestDay?.let { (ChronoUnit.DAYS.between(it, today).toInt() + 1).coerceAtLeast(DAYS_WEEK) } ?: DAYS_MONTH
            else -> fixed
        }
        val first = today.minusDays((spanDays - 1).toLong())

        val inRange = entries
            .filter { Instant.ofEpochSecond(it.timestamp).atZone(zone).toLocalDate().let { day -> day in first..today } }
            .sortedBy { it.timestamp }

        val (dates, bucketRows) = if (spanDays <= MAX_BUCKETS) {
            val newestOnDay = HashMap<LocalDate, BodyWeightRow>()
            for (entry in inRange) {
                val day = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
                val held = newestOnDay[day]
                if (held == null || entry.timestamp > held.timestamp) newestOnDay[day] = entry
            }
            val d = (0 until spanDays).map { first.plusDays(it.toLong()) }
            d to d.map { newestOnDay[it] }
        } else {
            val buckets = arrayOfNulls<BodyWeightRow>(MAX_BUCKETS)
            val spanLong = (spanDays - 1).coerceAtLeast(1).toLong()
            for (entry in inRange) {
                val day = Instant.ofEpochSecond(entry.timestamp).atZone(zone).toLocalDate()
                val offset = ChronoUnit.DAYS.between(first, day).coerceIn(0L, spanLong)
                val idx = ((offset * (MAX_BUCKETS - 1)) / spanLong).toInt().coerceIn(0, MAX_BUCKETS - 1)
                val held = buckets[idx]
                if (held == null || entry.timestamp > held.timestamp) buckets[idx] = entry
            }
            val d = (0 until MAX_BUCKETS).map { idx ->
                val dayOffset = (idx.toLong() * spanLong) / (MAX_BUCKETS - 1)
                first.plusDays(dayOffset)
            }
            d to buckets.toList()
        }

        val values = bucketRows.map { row -> row?.let { if (imperial) Units.kgToLb(it.weightKg) else it.weightKg } }
        val pointCount = values.count { it != null }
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

        return WeightTrend(
            values = values,
            dates = dates,
            axisLabels = listOf(dates.first(), dates[dates.size / 2], dates.last()).map { DayWords.short(it, locale) },
            deltaKg = deltaKg,
            pointCount = pointCount,
            minKg = minKg,
            maxKg = maxKg,
            avgKg = avgKg,
            weeklyRateKg = weeklyRateKg,
        )
    }
}
