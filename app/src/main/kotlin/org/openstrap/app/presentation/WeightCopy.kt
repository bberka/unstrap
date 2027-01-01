package org.openstrap.app.presentation

import org.openstrap.app.R
import org.openstrap.app.data.Days
import org.openstrap.app.data.Weeks
import org.openstrap.app.data.Weights
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.i18n.Strings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import org.openstrap.app.data.settings.Units as BodyUnits

/**
 * A weigh-in log's words and figures for the Weight page and Today's card, in kilos or pounds ([imperial]) and seen
 * from [today]. Weights are compared in the tenths they are shown in, so a change always agrees with the two numbers
 * beside it. Every list of weigh-ins is newest first ([org.openstrap.app.data.WeightLog.entries]).
 */
@Suppress("TooManyFunctions") // one function per thing the page, the card and the sheets say
internal class WeightCopy(
    private val imperial: Boolean,
    private val today: LocalDate,
    private val zone: ZoneId,
    private val locale: Locale = Locale.getDefault(),
    private val use24Hour: Boolean = ClockSetting.use24Hour,
    private val strings: Strings = Strings.app,
) {
    val unit: String get() = strings.get(if (imperial) R.string.you_profile_unit_lb else R.string.you_profile_unit_kg)

    /** [kg] in the unit shown, not rounded. */
    fun value(kg: Float): Float = if (imperial) BodyUnits.kgToLb(kg) else kg

    private fun tenths(kg: Float): Int = BodyUnits.tenths(value(kg))

    /** "78.4", and "79.0", so a column of weights lines up. */
    fun number(kg: Float): String = written(tenths(kg), BodyUnits.decimalMark(locale))

    /** [number] in dots, whose decimal mark is a point in every language. */
    fun dots(kg: Float): String = written(tenths(kg), '.')

    fun withUnit(kg: Float): String = unitAfter(number(kg))

    private fun unitAfter(number: String) = strings.format(if (imperial) R.string.core_unit_lb else R.string.core_unit_kg, number)

    private fun written(tenths: Int, mark: Char) = "${tenths / TEN}$mark${tenths % TEN}"

    fun date(entry: WeighIn): LocalDate = Days.date(entry.time, zone)

    /** "Today", "Yesterday", "Wed 11 Nov", "11 Nov 2025". */
    fun day(date: LocalDate): String = when {
        date == today -> strings.get(R.string.core_day_today)
        date == today.minusDays(1) -> strings.get(R.string.core_day_yesterday)
        date.year == today.year -> DayWords.short(date, locale)
        else -> DayWords.dayMonthYear(date, locale)
    }

    private fun dayInSentence(date: LocalDate): String = when (date) {
        today -> strings.get(R.string.core_day_today_in_sentence)
        today.minusDays(1) -> strings.get(R.string.core_day_yesterday_in_sentence)
        else -> day(date)
    }

    fun clock(time: Long): String = TimeOfDay.format(time, zone, use24Hour, locale)

    /** "Today, 07:31". */
    fun taken(entry: WeighIn): String = strings.format(R.string.you_stamp_dated, day(date(entry)), clock(entry.time))

    /** A list row's second line: "07:20", or "06:41, from openScale" with the app it came from. */
    fun time(entry: WeighIn, app: String?): String =
        if (entry.typed) clock(entry.time)
        else strings.format(R.string.weight_from_app, clock(entry.time), app ?: strings.get(R.string.weight_health_connect))

    /** "Today, 07:31", and with the app the weight came from: "Today, 07:31, from openScale". */
    fun source(entry: WeighIn, app: String?): String = strings.format(R.string.you_stamp_dated, day(date(entry)), time(entry, app))

    /** You's row: "78.4 kg, today", or that there is none yet. */
    fun youLine(newest: WeighIn?): String =
        if (newest == null) strings.get(R.string.weight_none)
        else strings.format(R.string.you_stamp_dated, withUnit(newest.kg), dayInSentence(date(newest)))

    /** Profile's row: "Logged today". */
    fun logged(newest: WeighIn): String = strings.format(R.string.weight_logged, dayInSentence(date(newest)))

    /** A month's heading in the list: "November", with its year when that isn't this one. */
    fun month(date: LocalDate): String = date.format(Formatters.of(if (date.year == today.year) "LLLL" else "LLLL yyyy", locale))
        .replaceFirstChar { it.titlecase(locale) }

    /* ---------------------------------------------- Change ---------------------------------------------- */

    /** From [from] to [to] with a true minus: "−1.2", "+0.4", "0.0". */
    fun change(from: WeighIn, to: WeighIn): String {
        val t = tenths(to.kg) - tenths(from.kg)
        val sign = if (t < 0) "−" else if (t > 0) "+" else ""
        return sign + written(abs(t), BodyUnits.decimalMark(locale))
    }

    private fun size(from: WeighIn, to: WeighIn) = unitAfter(written(abs(tenths(to.kg) - tenths(from.kg)), BodyUnits.decimalMark(locale)))

    /** "Down 1.2 kg since 16 October." */
    fun sentence(from: WeighIn, to: WeighIn): String {
        val date = date(from)
        val since = date.format(
            Formatters.of(strings.get(if (date.year == today.year) R.string.weight_date_long else R.string.weight_date_long_year), locale),
        )
        return moved(from, to, since, R.string.weight_down_since, R.string.weight_up_since, R.string.weight_same_since)
    }

    /** Today's card: "Down 1.2 kg since 16 Oct". */
    fun cardLine(from: WeighIn, to: WeighIn): String =
        moved(from, to, dayMonth(date(from)), R.string.weight_card_down, R.string.weight_card_up, R.string.weight_card_same)

    private fun moved(from: WeighIn, to: WeighIn, since: String, down: Int, up: Int, same: Int): String {
        val by = tenths(to.kg) - tenths(from.kg)
        return if (by == 0) strings.format(same, since) else strings.format(if (by < 0) down else up, size(from, to), since)
    }

    /** "16 Oct", with its year when that isn't this one. */
    fun dayMonth(date: LocalDate): String =
        if (date.year == today.year) DayWords.dayMonth(date, locale) else DayWords.dayMonthYear(date, locale)

    /* ---------------------------------------------- Delete ---------------------------------------------- */

    /** "78.8 kg, Mon 9 Nov at 07:20. If you copy to Health Connect, it goes from there too." */
    fun deleteText(entry: WeighIn): String =
        strings.format(R.string.weight_delete_text, withUnit(entry.kg), dayInSentence(date(entry)), clock(entry.time))

    /**
     * What deleting [entry] does to the calories: the days that take another weight, and which. Null when no day does,
     * as with the earlier of two weigh-ins on one day.
     */
    @Suppress("ReturnCount") // nothing to say, or one of three sentences
    fun deleteEffect(entries: List<WeighIn>, entry: WeighIn): String? {
        val after = entries.filter { it.id != entry.id }
        if (after.isEmpty()) return strings.get(R.string.weight_after_none_left)
        val days = Weights.changedDays(entries, after, zone) ?: return null
        val shown = days.first.coerceAtMost(today.toEpochDay())
        val kg = Weights.on(after, LocalDate.ofEpochDay(shown), zone)?.let { withUnit(it.kg) } ?: return null
        val from = LocalDate.ofEpochDay(shown)
        val to = LocalDate.ofEpochDay(days.last.coerceAtMost(today.toEpochDay()))
        return when {
            days.first == Weights.FIRST_DAY -> strings.format(R.string.weight_after_until_next, dayMonth(to), kg)
            to == today && from != today -> strings.format(R.string.weight_after_from_before, dayMonth(from), kg)
            else -> strings.format(R.string.weight_after_days_before, days(from, to), kg)
        }
    }

    /** "9 Nov", "9 and 10 Nov", "9 Nov to 12 Nov". */
    private fun days(from: LocalDate, to: LocalDate): String = when (ChronoUnit.DAYS.between(from, to)) {
        0L -> dayMonth(from)
        1L -> strings.format(
            R.string.weight_two_days, if (from.month == to.month && dayFirst) "${from.dayOfMonth}" else dayMonth(from), dayMonth(to),
        )
        else -> Ranges.of(dayMonth(from), dayMonth(to), strings)
    }

    /** Whether this language's short date starts with the day, so that two dates can share their month. */
    private val dayFirst: Boolean get() = strings.get(R.string.weight_date_long).startsWith("d")

    /* ----------------------------------------------- Chart ---------------------------------------------- */

    /** Under the number while the finger is on [point]: when it was taken, or which week it is the average of. */
    fun pointLabel(point: WeightTrend.Point): String =
        if (point.average) strings.format(R.string.weight_week_of, dayMonth(point.from)) else taken(point.last)

    /** The four labels under a chart of [trend], its last the day it ends on. */
    fun axis(trend: WeightTrend): List<String> = (0 until AXIS_LABELS).map { i ->
        val slot = trend.points.lastIndex * i / (AXIS_LABELS - 1)
        val date = trend.dateOf(slot)
        when {
            i == AXIS_LABELS - 1 -> strings.get(R.string.core_day_today)
            trend.range == Range.Week -> DayWords.weekdayShort(date, locale)
            trend.range == Range.Year -> DayWords.monthShort(date, locale)
            else -> DayWords.dayMonth(date, locale)
        }
    }

    /** A gridline's value: whole, or with its tenth when the lines are closer than one apart. */
    fun tick(value: Float, whole: Boolean): String =
        if (whole) "${Math.round(value)}" else written(BodyUnits.tenths(value), BodyUnits.decimalMark(locale))

    fun chartDescription(from: WeighIn, to: WeighIn): String = strings.format(
        R.string.weight_chart, withUnit(from.kg), dayMonth(date(from)), withUnit(to.kg), dayMonth(date(to)),
    )

    companion object {
        private const val TEN = 10
        private const val AXIS_LABELS = 4
    }
}

/**
 * The weigh-ins of a Week, Month or Year ending [today], laid out for its chart: a slot a day, or for a year a slot a
 * week with that week's average. A slot without a weigh-in is null and the line passes over it.
 */
internal class WeightTrend(val range: Range, entries: List<WeighIn>, private val today: LocalDate, private val zone: ZoneId) {
    /** The weigh-in a slot shows: a day's last one, or a week's average and its [last]. [from] is the slot's first day. */
    class Point(val kg: Float, val from: LocalDate, val last: WeighIn, val average: Boolean)

    private val first: LocalDate = today.minusDays(range.days - 1L)

    /** This range's weigh-ins, newest first. */
    val entries: List<WeighIn> = entries.filter { date(it) in first..today }

    val points: List<Point?> = if (range == Range.Year) weeks() else days()

    /** The two ends the change is counted between, null with fewer than two weigh-ins. */
    val ends: Pair<WeighIn, WeighIn>? = if (this.entries.size < 2) null else this.entries.last() to this.entries.first()

    val lowest: WeighIn? = this.entries.minByOrNull { it.kg }
    val highest: WeighIn? = this.entries.maxByOrNull { it.kg }

    /** The first day of [slot]. */
    fun dateOf(slot: Int): LocalDate =
        if (range == Range.Year) Weeks.start(first).plusWeeks(slot.toLong()) else first.plusDays(slot.toLong())

    private fun date(e: WeighIn): LocalDate = Instant.ofEpochSecond(e.time).atZone(zone).toLocalDate()

    private fun days(): List<Point?> {
        val byDay = entries.groupBy(::date)
        return List(range.days) { i -> byDay[dateOf(i)]?.first()?.let { Point(it.kg, dateOf(i), it, average = false) } }
    }

    private fun weeks(): List<Point?> {
        val byWeek = entries.groupBy { Weeks.start(date(it)) }
        val count = ChronoUnit.WEEKS.between(Weeks.start(first), Weeks.start(today)).toInt() + 1
        return List(count) { i ->
            byWeek[dateOf(i)]?.let { w -> Point(w.map { it.kg }.average().toFloat(), dateOf(i), w.first(), average = true) }
        }
    }
}

/**
 * What Today's Weight card shows for [day] (board HaloWeightCard): the weight in force that day, what it is counted
 * [since], and the weigh-ins on its line, oldest first. [since] is the first weigh-in of the 30 days up to [day], or
 * the one before when those have no other. Null with no weigh-in at all.
 */
internal class WeightCardFacts(val now: WeighIn, val since: WeighIn?, val line: List<WeighIn>) {
    companion object {
        fun of(entries: List<WeighIn>, day: LocalDate, zone: ZoneId): WeightCardFacts? {
            val now = Weights.on(entries, day, zone) ?: return null
            val before = entries.dropWhile { it.id != now.id }
            val from = Days.end(day.minusDays(Range.Month.days.toLong()), zone)
            val line = before.filter { it.time >= from }.ifEmpty { listOf(now) }
                .let { if (it.size > 1) it else before.take(2) }
            return WeightCardFacts(now, line.lastOrNull().takeIf { line.size > 1 }, line.reversed())
        }
    }
}
