package org.openstrap.app.ui.glow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.data.Summaries
import org.openstrap.app.data.WorkoutAnalysis
import org.openstrap.app.data.Workouts
import org.openstrap.app.data.db.Workout
import org.openstrap.app.presentation.Ranges
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.components.rememberScrubHaptics
import org.openstrap.app.ui.components.scrub
import org.openstrap.app.ui.dashboard.LocalHeartZones
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.Space
import org.openstrap.app.ui.workout.ZoneSeconds
import kotlin.math.roundToInt

/*
 * A workout's heart rate card, on its summary (boards HaloSummaryRunMore, HaloSummaryStrengthMore) and on the page of a
 * past workout.
 */

/** The heart rate line is drawn in ten-second steps: readable on a phone, and the card still says the time. */
private const val HEART_STEP = 10L

/**
 * Heart rate over the workout in its zones' colours (board HaloPastWorkout), a solid card: "Heart rate" with your
 * maximum, the average as a figure with the highest and lowest under it, then the line over a band for each zone, the
 * time in each at its right ([zones]; null where another card has the times), with the strap's minutes after the end
 * dimmer, as the drop. [afterEnd] false leaves those minutes out, on the summary, whose own card draws the drop. Hold
 * the line to scrub and the figure follows the finger (spec 2.7), with the scrub ticks. A phone workout's [trim] says
 * what was trimmed, with Undo, under the chart, there even before any heart rate has arrived.
 */
@Composable
internal fun WorkoutHeartCard(a: WorkoutAnalysis, zones: ZoneSeconds?, trim: WorkoutTrim? = null, afterEnd: Boolean = true) {
    val w = a.workout
    val first = a.shownStart
    val tail = if (afterEnd) Workouts.RECOVERY_TAIL_S else 0L
    val last = (a.heartRate.maxOfOrNull { it.timestamp } ?: a.end).coerceIn(a.end, a.end + tail)
    val values = remember(a, afterEnd) {
        val n = ((last - first) / HEART_STEP + 1).toInt().coerceAtLeast(2)
        Summaries.bucketMeans(a.heartRate, n, { ((it.timestamp - first) / HEART_STEP).toInt() }, { it.bpm.toFloat() })
    }
    var scrubbed by remember { mutableStateOf<Int?>(null) }
    val at = scrubbed?.let { i -> values.getOrNull(i)?.let { v -> first + i * HEART_STEP to v.roundToInt() } }
    HaloCard {
        val max = if (a.heartRate.isNotEmpty()) stringResource(R.string.glow_summary_zones_max, a.maxHeartRate) else null
        HaloTitle(stringResource(R.string.glow_summary_heart_rate), note = max)
        HeartFigure(w, at, a.end)
        if (a.heartRate.isEmpty()) Text(
            stringResource(R.string.glow_workout_heart_none), color = GlowType.noteColor, style = GlowType.secondary,
        ) else {
            val times = zones?.takeIf { it.sum() > 0 }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S12)) {
                ZoneHeartLine(
                    FixedList(values), first, a.end, a.maxHeartRate, FixedList(a.historyRanges),
                    times?.indices?.maxByOrNull { times[it] }, scrubbed, { scrubbed = it }, Modifier.weight(1f),
                )
                if (times != null) ZoneTimes(times)
            }
            Row(Modifier.fillMaxWidth()) {
                HaloNote(clock(first))
                Spacer(Modifier.weight(1f))
                val after = stringResource(R.string.glow_workout_heart_drop_after, clock(a.end))
                HaloNote(if (last > a.end + HEART_STEP) after else clock(a.end))
            }
            if (a.historyRanges.isNotEmpty()) Text(
                stringResource(
                    R.string.glow_workout_heart_dimmed, a.historyRanges.joinToString(", ") { Ranges.times(it.first, it.last + 1) },
                ),
                color = GlowType.noteColor, style = GlowType.secondary,
            )
        }
        trim?.let { TrimNote(it.summary, it.undo) }
    }
}

/** The workout's average with its highest and lowest under it, or the reading under the finger ([at]: its time and bpm). */
@Composable
private fun HeartFigure(w: Workout, at: Pair<Long, Int>?, end: Long) {
    val high = w.maxHeartRate
    val low = w.minHeartRate
    val figure = (at?.second ?: w.averageHeartRate)?.toString() ?: return
    val under = when {
        at != null -> stringResource(
            if (at.first > end) R.string.glow_workout_heart_at_after else R.string.glow_workout_heart_at, clock(at.first),
        )
        high != null && low != null -> stringResource(R.string.glow_workout_heart_max_lowest, high, low)
        high != null -> stringResource(R.string.glow_workout_heart_max, high)
        low != null -> stringResource(R.string.glow_workout_heart_lowest, low)
        else -> null
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.S4)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.S8)) {
            Text(figure, color = Color.White, style = GlowType.figureLarge)
            Text(
                stringResource(if (at != null) R.string.glow_unit_bpm else R.string.glow_workout_unit_bpm_average),
                Modifier.padding(bottom = Space.S4), color = SoftInk, style = GlowType.secondary,
            )
        }
        if (under != null) Text(under, color = GlowType.noteColor, style = GlowType.noteSmall)
    }
}

/** How high the heart rate chart is, its five bands sharing it. */
private val HeartChartHeight = 100.dp

/** A zone's band behind the line, and the band of the zone the workout spent longest in. */
private const val BAND_ALPHA = 0.1f
private const val MOST_BAND_ALPHA = 0.26f

/** The time in each zone, hardest first, each level with its band: the longest in white, a zone without any dim. */
@Composable
private fun ZoneTimes(times: ZoneSeconds) {
    val most = times.indices.maxByOrNull { times[it] }
    Column(Modifier.height(HeartChartHeight)) {
        for (z in times.indices.reversed()) Box(Modifier.weight(1f).align(Alignment.End), contentAlignment = Alignment.CenterEnd) {
            val time = workoutClock(times[z].toLong())
            val zone = stringResource(R.string.glow_summary_zone, z + 1)
            Text(
                time, Modifier.clearAndSetSemantics { contentDescription = "$zone, $time" }, maxLines = 1, style = GlowType.caption,
                color = if (z == most) Color.White else if (times[z] <= 0) Ink.Disabled else GlowType.noteColor,
            )
        }
    }
}

/**
 * The line itself over the zones' bands, the [most] used one brighter: each ten-second step in its zone's colour up to
 * the [end], dim white after it with a solid hairline mark at the end; minutes from the strap's [history] dimmed.
 * [scrubbed] is the step under the finger, [onScrub] follows it.
 */
@Composable
private fun ZoneHeartLine(
    values: FixedList<Float?>, first: Long, end: Long, maxHr: Int, history: FixedList<LongRange>,
    most: Int?, scrubbed: Int?, onScrub: (Int?) -> Unit, modifier: Modifier = Modifier,
) {
    val heartZones = LocalHeartZones.current
    var width by remember { mutableFloatStateOf(0f) }
    val tick = rememberScrubHaptics()
    val known = values.filterNotNull()
    val lowest = known.minOrNull() ?: 0f
    val highest = known.maxOrNull() ?: 0f
    val endIndex = ((end - first) / HEART_STEP).toInt()
    Canvas(
        modifier.height(HeartChartHeight).onSizeChanged { width = it.width.toFloat() }.scrub(values) { x ->
            val i = x?.let { nearestReading(values, it, width, 0f) }
            tick(i, values, null, true)
            onScrub(i)
        },
    ) {
        val dx = size.width / (values.size - 1).coerceAtLeast(1)
        drawZoneBands(most, BAND_ALPHA, MOST_BAND_ALPHA)
        fun y(v: Float) = zoneBandY(v, heartZones, maxHr, lowest, highest)
        if (endIndex in 1 until values.lastIndex) drawLine(
            Ink.Disabled, Offset(endIndex * dx, 0f), Offset(endIndex * dx, size.height), strokeWidth = 1.dp.toPx(),
        )
        drawZoneLine(values.size, 2.5.dp.toPx(), at = { i -> values[i]?.let { Offset(i * dx, y(it)) } }) { i ->
            val v = values[i] ?: return@drawZoneLine null
            val t = first + i * HEART_STEP
            val color = if (i >= endIndex) Ink.Tertiary else zoneColor(v.roundToInt(), maxHr, heartZones)
            // The strap's history, filled in after: the same line, dimmed (spec 2.7, no dashes).
            if (history.any { t in it }) color.copy(alpha = color.alpha * 0.45f) else color
        }
        scrubbed?.let { i ->
            val v = values.getOrNull(i) ?: return@let
            val p = Offset(i * dx, y(v))
            drawLine(Ink.Tertiary, Offset(p.x, 0f), Offset(p.x, size.height), strokeWidth = 1.dp.toPx())
            drawCircle(Ink.ScrimDeep, 6.dp.toPx(), p)
            drawCircle(Color.White, 4.dp.toPx(), p)
        }
    }
}
