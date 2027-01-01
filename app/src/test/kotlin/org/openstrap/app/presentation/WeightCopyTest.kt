package org.openstrap.app.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.Weeks
import org.openstrap.app.data.db.WeighIn
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** The Weight page's and card's words and figures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WeightCopyTest {
    private val today = LocalDate.of(2026, 11, 13)
    private val zone = ZoneOffset.UTC
    private fun copy(imperial: Boolean = false) = WeightCopy(imperial, today, zone, Locale.ENGLISH, use24Hour = true)

    private fun e(date: LocalDate, kg: Float, hour: Int = 7, minute: Int = 20) = WeighIn("$date $hour", date.atTime(hour, minute).toEpochSecond(zone), kg)
    private fun e(day: Int, kg: Float, hour: Int = 7) = e(LocalDate.of(2026, 11, day), kg, hour)

    @Test fun `a weight always has its tenth, and a change agrees with the numbers beside it`() {
        assertEquals(listOf("79.0", "78.4", "172.8"), listOf(copy().number(79f), copy().number(78.4f), copy(true).number(78.4f)))
        // 78.44 and 79.56 read 78.4 and 79.6, so the change is 1.2, not the 1.1 of the numbers behind them.
        assertEquals("−1.2", copy().change(e(1, 79.56f), e(13, 78.44f)))
        assertEquals("+0.4", copy().change(e(1, 78f), e(13, 78.4f)))
        assertEquals("0.0", copy().change(e(1, 78.41f), e(13, 78.39f)))
    }

    @Test fun `the sentence and the card's line say which way, how much and since when`() {
        val from = e(LocalDate.of(2026, 10, 16), 79.6f)
        assertEquals("Down 1.2 kg since 16 October.", copy().sentence(from, e(13, 78.4f)))
        assertEquals("Down 1.2 kg since 16 Oct", copy().cardLine(from, e(13, 78.4f)))
        assertEquals("Up 0.4 kg since 16 October.", copy().sentence(from, e(13, 80f)))
        assertEquals("No change since 16 October.", copy().sentence(from, e(13, 79.6f)))
        assertEquals("No change since 16 November 2025.", copy().sentence(e(LocalDate.of(2025, 11, 16), 78.4f), e(13, 78.4f)))
    }

    @Test fun `days, times and sources`() {
        assertEquals("Today, 07:20", copy().taken(e(13, 78f)))
        assertEquals("Yesterday, 07:20", copy().taken(e(12, 78f)))
        assertEquals("Mon 9 Nov, 07:20", copy().taken(e(9, 78f)))
        assertEquals("78.0 kg, today", copy().youLine(e(13, 78f)))
        assertEquals("No weight yet", copy().youLine(null))
        assertEquals("Logged yesterday", copy().logged(e(12, 78f)))
        val scale = e(11, 78f).copy(source = WeighIn.HEALTH_CONNECT, origin = "x")
        assertEquals("07:20, from openScale", copy().time(scale, "openScale"))
        assertEquals("07:20, from Health Connect", copy().time(scale, null))
        assertEquals(listOf("November", "October 2025"), listOf(today, LocalDate.of(2025, 10, 1)).map(copy()::month))
    }

    @Test fun `deleting says which days take which weight`() {
        val a = e(5, 80f)
        val b = e(9, 78.8f)
        val c = e(11, 78.7f)
        fun effect(entries: List<WeighIn>, gone: WeighIn) = copy().deleteEffect(entries, gone)
        assertEquals("Calories for 9 and 10 Nov will use 80.0 kg, the weigh-in before it.", effect(listOf(c, b, a), b))
        assertEquals("Calories from 11 Nov on will use 78.8 kg, the weigh-in before it.", effect(listOf(c, b, a), c))
        assertEquals("Calories up to 8 Nov will use 78.8 kg, the weigh-in after it.", effect(listOf(c, b, a), a))
        assertEquals("Calories for 13 Nov will use 80.0 kg, the weigh-in before it.", effect(listOf(e(13, 78f), a), e(13, 78f)))
        assertTrue(effect(listOf(c, a), a)!!.startsWith("Calories up to 10 Nov"))
        assertNull(effect(listOf(e(9, 78f, hour = 20), b, a), b))
        assertTrue(effect(listOf(a), a)!!.startsWith("It's your only one"))
    }

    @Test fun `a range has a slot a day, a year one a week with its average`() {
        val entries = listOf(e(13, 78.4f), e(9, 78.8f, hour = 20), e(9, 79f), e(LocalDate.of(2026, 10, 16), 79.6f), e(LocalDate.of(2026, 2, 2), 82f))
        val week = WeightTrend(Range.Week, entries, today, zone)
        assertEquals(7, week.points.size)
        assertEquals(listOf(2 to 78.8f, 6 to 78.4f), week.points.mapIndexedNotNull { i, p -> p?.let { i to it.kg } })
        val month = WeightTrend(Range.Month, entries, today, zone)
        assertEquals(30, month.points.size)
        assertEquals(79.6f to 78.4f, month.highest!!.kg to month.lowest!!.kg)
        assertEquals(entries[3] to entries[0], month.ends)
        val year = WeightTrend(Range.Year, entries, today, zone)
        assertEquals(78.73f, year.points.last()!!.kg, 0.01f)
        assertEquals("Average, week of ${Weeks.start(today).dayOfMonth} Nov", copy().pointLabel(year.points.last()!!))
        assertEquals("Today", copy().axis(year).last())
        assertNull(WeightTrend(Range.Week, entries.drop(3), today, zone).ends)
    }

    @Test fun `the card counts from the first of the last 30 days, or the one before`() {
        val old = e(LocalDate.of(2026, 9, 1), 81f)
        val oct = e(LocalDate.of(2026, 10, 16), 79.6f)
        fun facts(vararg list: WeighIn, day: LocalDate = today) = WeightCardFacts.of(list.toList(), day, zone)
        assertEquals(oct, facts(e(13, 78.4f), oct, old)!!.since)
        assertEquals(old, facts(e(13, 78.4f), old)!!.since)
        assertNull(facts(old)!!.since)
        assertNull(facts())
        // A past day shows the weight it had, not today's.
        assertEquals(oct, facts(e(13, 78.4f), oct, old, day = LocalDate.of(2026, 10, 20))!!.now)
        // Before the first weigh-in it is that one, with nothing to count from.
        val before = facts(e(13, 78.4f), old, day = LocalDate.of(2026, 8, 1))!!
        assertEquals(old, before.now)
        assertNull(before.since)
    }
}
