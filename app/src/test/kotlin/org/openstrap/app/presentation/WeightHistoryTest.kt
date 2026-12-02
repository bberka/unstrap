package org.openstrap.app.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.settings.Units
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The logged weights as a chart: a point a day over a week, a month or a quarter, the day's newest measurement, in the
 * unit the user reads, and how much the weight changed over the range. Plain functions, so this needs no database.
 */
class WeightHistoryTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 3, 10)

    private fun epoch(day: LocalDate, hour: Int = 9): Long = day.atTime(hour, 0).atZone(zone).toEpochSecond()

    private fun row(id: String, day: LocalDate, hour: Int = 9, kg: Float = 70f) = BodyWeightRow(id, epoch(day, hour), kg)

    private fun trend(entries: List<BodyWeightRow>, range: WeightRange, imperial: Boolean = false) =
        WeightHistory.trend(entries, range, today, zone, imperial, Locale.US)

    @Test fun `a week, a month and a quarter each hold a point a day, the last one today`() {
        for (range in listOf(WeightRange.Week, WeightRange.Month, WeightRange.Quarter)) {
            val days = range.days!!
            val trend = trend(listOf(row("only", today, kg = 72f)), range)
            assertEquals(days, trend.values.size)
            assertEquals(days, trend.dates.size)
            assertEquals(today.minusDays((days - 1).toLong()), trend.dates.first())
            assertEquals(today, trend.dates.last())
            assertEquals(1, trend.pointCount)
            assertEquals(72f, trend.values.last())
            // Every day before it has no measurement.
            assertEquals(days - 1, trend.values.count { it == null })
        }
        assertEquals(listOf(7, 30, 90, 365, null), WeightRange.entries.map { it.days })
    }

    @Test fun `year and all ranges bucket long spans and compute min, avg, max and weekly rate`() {
        val entries = listOf(
            row("old", today.minusDays(200), kg = 80f),
            row("mid", today.minusDays(100), kg = 76f),
            row("now", today, kg = 72f),
        )
        val year = trend(entries, WeightRange.Year)
        assertEquals(90, year.values.size)
        assertEquals(3, year.pointCount)
        assertEquals(72f, year.minKg!!, 0.001f)
        assertEquals(80f, year.maxKg!!, 0.001f)
        assertEquals(76f, year.avgKg!!, 0.001f)
        assertEquals(-8f, year.deltaKg!!, 0.001f)
        assertEquals(-8f * (7f / 200f), year.weeklyRateKg!!, 0.001f)

        val all = trend(entries, WeightRange.All)
        assertEquals(today.minusDays(200), all.dates.first())
        assertEquals(today, all.dates.last())
        assertEquals(3, all.pointCount)
    }

    @Test fun `a measurement older than the range is neither a point nor part of the change`() {
        val entries = listOf(row("old", today.minusDays(60), kg = 90f), row("new", today, kg = 70f))
        val week = trend(entries, WeightRange.Week)
        assertEquals(1, week.pointCount)
        assertEquals(70f, week.values.last())
        assertNull(week.deltaKg)

        // Over a quarter the older measurement is in it, and so is the change.
        val quarter = trend(entries, WeightRange.Quarter)
        assertEquals(2, quarter.pointCount)
        assertEquals(-20f, quarter.deltaKg!!)
    }

    @Test fun `two measurements on one local day leave the later timestamp as that day's point`() {
        val day = today.minusDays(1)
        val chart = trend(listOf(row("early", day, hour = 8, kg = 74f), row("late", day, hour = 20, kg = 72.5f)), WeightRange.Week)
        assertEquals(1, chart.pointCount)
        assertEquals(72.5f, chart.values[chart.dates.indexOf(day)])
        assertNull(chart.values.last())
    }

    @Test fun `a measurement is bucketed by the phone's day, not by UTC's`() {
        // 23:30 UTC on the 9th is 00:30 on the 10th in Berlin, so it is today's point.
        val lateUtc = LocalDate.of(2026, 3, 9).atTime(23, 30).atZone(ZoneId.of("UTC")).toEpochSecond()
        val chart = trend(listOf(BodyWeightRow("late", lateUtc, 71f)), WeightRange.Week)
        assertEquals(today, chart.dates.last())
        assertEquals(1, chart.pointCount)
        assertEquals(71f, chart.values.last())
    }

    @Test fun `pounds show the same weight converted, while the change stays in kilograms`() {
        val entries = listOf(row("old", today.minusDays(2), kg = 80f), row("new", today, kg = 78f))
        val metric = trend(entries, WeightRange.Week, imperial = false)
        val imperial = trend(entries, WeightRange.Week, imperial = true)

        assertEquals(78f, metric.values.last())
        assertEquals(Units.kgToLb(78f), imperial.values.last()!!, 0.001f)
        assertEquals(171.96f, imperial.values.last()!!, 0.01f)
        assertEquals(-2f, metric.deltaKg!!)
        assertEquals(-2f, imperial.deltaKg!!)
    }

    @Test fun `a change needs two measurements in the range`() {
        assertNull(trend(emptyList(), WeightRange.Month).deltaKg)
        assertNull(trend(listOf(row("one", today, kg = 70f)), WeightRange.Month).deltaKg)
        // Two on one day still count as the two the change runs between.
        assertEquals(-1.5f, trend(listOf(row("a", today, 8, 71.5f), row("b", today, 20, 70f)), WeightRange.Week).deltaKg!!)
        // And the change is signed, up as well as down.
        assertEquals(3f, trend(listOf(row("a", today.minusDays(3), kg = 70f), row("b", today, kg = 73f)), WeightRange.Week).deltaKg!!)
    }

    @Test fun `the axis names the first, middle and last day as dates`() {
        val week = WeightHistory.trend(emptyList(), WeightRange.Week, today, zone, imperial = false, locale = Locale.US)
        val dates = listOf(today.minusDays(6), today.minusDays(3), today)
        assertEquals(dates.map { DayWords.short(it, Locale.US) }, week.axisLabels)
        assertEquals(listOf("Wed 4 Mar", "Sat 7 Mar", "Tue 10 Mar"), week.axisLabels)

        // A month names the days it spans, whichever the range.
        val month = WeightHistory.trend(emptyList(), WeightRange.Month, today, zone, imperial = false, locale = Locale.US)
        assertEquals(3, month.axisLabels.size)
        assertEquals(DayWords.short(today.minusDays(29), Locale.US), month.axisLabels.first())
        assertEquals(DayWords.short(today, Locale.US), month.axisLabels.last())
    }
}
