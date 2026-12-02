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
 * The logged weights as a chart: only logged days are plotted (empty days omitted), the day's newest measurement wins,
 * in the unit the user reads, with range summary stats and how much the weight changed over the range.
 */
class WeightHistoryTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 3, 10)

    private fun epoch(day: LocalDate, hour: Int = 9): Long = day.atTime(hour, 0).atZone(zone).toEpochSecond()

    private fun row(id: String, day: LocalDate, hour: Int = 9, kg: Float = 70f) = BodyWeightRow(id, epoch(day, hour), kg)

    private fun trend(entries: List<BodyWeightRow>, range: WeightRange, imperial: Boolean = false) =
        WeightHistory.trend(entries, range, today, zone, imperial, Locale.US)

    @Test fun `empty days are omitted so only logged days appear in chronological order`() {
        val entries = listOf(row("old", today.minusDays(5), kg = 74f), row("now", today, kg = 72f))
        for (range in listOf(WeightRange.Week, WeightRange.Month, WeightRange.Quarter)) {
            val trend = trend(entries, range)
            assertEquals(2, trend.values.size)
            assertEquals(listOf(today.minusDays(5), today), trend.dates)
            assertEquals(listOf(74f, 72f), trend.values)
            assertEquals(2, trend.pointCount)
        }
        assertEquals(listOf(7, 30, 90, 365, null), WeightRange.entries.map { it.days })
    }

    @Test fun `year and all ranges compute min, avg, max and weekly rate and cap very long histories`() {
        val entries = listOf(
            row("old", today.minusDays(200), kg = 80f),
            row("mid", today.minusDays(100), kg = 76f),
            row("now", today, kg = 72f),
        )
        val year = trend(entries, WeightRange.Year)
        assertEquals(3, year.values.size)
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

        // Over 90 distinct logged days are downsampled to 90 points keeping first and last.
        val many = (0 until 150).map { i -> row("d$i", today.minusDays(i.toLong()), kg = 70f + i * 0.1f) }
        val capped = trend(many, WeightRange.Year)
        assertEquals(90, capped.values.size)
        assertEquals(today.minusDays(149), capped.dates.first())
        assertEquals(today, capped.dates.last())
    }

    @Test fun `a measurement older than the range is neither a point nor part of the change`() {
        val entries = listOf(row("old", today.minusDays(60), kg = 90f), row("new", today, kg = 70f))
        val week = trend(entries, WeightRange.Week)
        assertEquals(1, week.pointCount)
        assertEquals(listOf(70f), week.values)
        assertNull(week.deltaKg)

        val quarter = trend(entries, WeightRange.Quarter)
        assertEquals(2, quarter.pointCount)
        assertEquals(-20f, quarter.deltaKg!!)
    }

    @Test fun `two measurements on one local day leave the later timestamp as that day's point`() {
        val day = today.minusDays(1)
        val chart = trend(listOf(row("early", day, hour = 8, kg = 74f), row("late", day, hour = 20, kg = 72.5f)), WeightRange.Week)
        assertEquals(1, chart.pointCount)
        assertEquals(listOf(day), chart.dates)
        assertEquals(listOf(72.5f), chart.values)
    }

    @Test fun `a measurement is bucketed by the phone's day, not by UTC's`() {
        val lateUtc = LocalDate.of(2026, 3, 9).atTime(23, 30).atZone(ZoneId.of("UTC")).toEpochSecond()
        val chart = trend(listOf(BodyWeightRow("late", lateUtc, 71f)), WeightRange.Week)
        assertEquals(listOf(today), chart.dates)
        assertEquals(1, chart.pointCount)
        assertEquals(listOf(71f), chart.values)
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
        assertEquals(-1.5f, trend(listOf(row("a", today, 8, 71.5f), row("b", today, 20, 70f)), WeightRange.Week).deltaKg!!)
        assertEquals(3f, trend(listOf(row("a", today.minusDays(3), kg = 70f), row("b", today, kg = 73f)), WeightRange.Week).deltaKg!!)
    }

    @Test fun `the axis names the first, middle and last logged dates`() {
        assertEquals(emptyList<String>(), trend(emptyList(), WeightRange.Week).axisLabels)
        val two = trend(listOf(row("a", today.minusDays(5), kg = 72f), row("b", today, kg = 71f)), WeightRange.Week)
        assertEquals(listOf(DayWords.short(today.minusDays(5), Locale.US), DayWords.short(today, Locale.US)), two.axisLabels)

        val three = trend(
            listOf(row("a", today.minusDays(6), kg = 73f), row("b", today.minusDays(3), kg = 72f), row("c", today, kg = 71f)),
            WeightRange.Week,
        )
        assertEquals(listOf("Wed 4 Mar", "Sat 7 Mar", "Tue 10 Mar"), three.axisLabels)
    }
}
