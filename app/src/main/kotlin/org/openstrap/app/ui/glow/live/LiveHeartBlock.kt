package org.openstrap.app.ui.glow.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.WorkoutTarget
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.presentation.WorkoutCopy
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.dashboard.LocalHeartZones
import org.openstrap.app.ui.glow.BeatingHeart
import org.openstrap.app.ui.glow.BigNumber
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloBigNumber
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.LargeChipPad
import org.openstrap.app.ui.glow.ZoneChip
import org.openstrap.app.ui.glow.drawZoneBands
import org.openstrap.app.ui.glow.drawZoneLine
import org.openstrap.app.ui.glow.workoutClock
import org.openstrap.app.ui.glow.zoneBandY
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.Space
import org.openstrap.app.ui.workout.ZONE_COLORS
import org.openstrap.app.ui.workout.ZoneSeconds

/*
 * The heart rate on the live screens (boards HaloLiveRunA and its family): bpm with the zone's large chip, and the
 * whole workout's line over a band for each zone. With no heart rate nothing old stays up: dashes, why in the chip's
 * place at the same height, and the line stops at the last reading.
 */

/** Why there's no heart rate: the link is gone, or the strap is linked and reads nothing (worn loose). */
@Composable
@ReadOnlyComposable
private fun noBpmTitle(connected: Boolean): String =
    stringResource(if (connected) R.string.glow_no_value else R.string.workout_live_strap_lost)

/**
 * The right of the heart block: the zone's large chip, with the time in that zone under it when [timed]; or, with no
 * [zone] to show, two lines saying why, as tall as what they stand for so nothing jumps.
 */
@Composable
private fun ZoneOrReason(zone: Int?, seconds: ZoneSeconds?, connected: Boolean, timed: Boolean) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(if (timed) Space.S4 else 0.dp)) {
        if (zone != null) {
            ZoneChip(zone, large = true)
            if (timed) Text(
                stringResource(R.string.workout_live_in_zone, workoutClock((seconds?.get(zone) ?: 0).toLong()), zone + 1),
                color = LiveLabelInk, style = GlowType.secondary, maxLines = 1,
            )
        } else {
            // The chip's own padding, so this line stands as tall as the chip.
            Text(
                noBpmTitle(connected), Modifier.padding(vertical = if (timed) LargeChipPad else 0.dp), color = Color.White,
                style = GlowType.cardTitle, maxLines = 1,
            )
            Text(stringResource(R.string.core_notif_still_recording), color = LiveLabelInk, style = GlowType.secondary, maxLines = 1)
        }
    }
}

/**
 * The heart rate as the block's first row: a white heart and the bpm large ([unit] after it), the chip at the right
 * with the time in its zone from [seconds], left out when null (HIIT). No [bpm]: an outline heart and dashes in grey.
 */
@Composable
internal fun LiveBpmRow(
    bpm: Int?, maxHr: Int, connected: Boolean, seconds: ZoneSeconds?, modifier: Modifier = Modifier, unit: String? = null,
) {
    val zone = WorkoutRecorder.liveZone(bpm, maxHr, LocalHeartZones.current)
    Row(
        modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.S8),
        ) {
            BeatingHeart(bpm, 22.dp)
            // The dashes say nothing to a screen reader: the lines at the right say why there's no number.
            Text(
                bpm?.toString() ?: "--", if (bpm == null) Modifier.clearAndSetSemantics {} else Modifier,
                color = if (bpm != null) Color.White else GlowType.noteColor, style = GlowType.figureLarge, maxLines = 1,
            )
            Text(
                unit ?: stringResource(R.string.workout_live_unit_bpm), color = GlowType.noteColor, style = GlowType.secondary,
                maxLines = 1,
            )
        }
        ZoneOrReason(zone, seconds, connected, timed = seconds != null)
    }
}

/** The block's first row where the hero already shows the bpm: [title], then the chip and its time. */
@Composable
internal fun LiveZoneRow(title: String, bpm: Int?, maxHr: Int, connected: Boolean, seconds: ZoneSeconds) {
    val zone = WorkoutRecorder.liveZone(bpm, maxHr, LocalHeartZones.current)
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Color.White, style = GlowType.cardTitle, maxLines = 2, modifier = Modifier.weight(1f))
        ZoneOrReason(zone, seconds, connected, timed = true)
    }
}

/** The chart's height where there's room (board HaloLiveRunA), and on a short phone on its side. */
internal val LiveChartHeight = 60.dp
internal val ShortChartHeight = 40.dp

/** A zone's band behind the line, and the band of the zone you're in (board HaloLiveRunA). */
private const val BAND_ALPHA = 0.07f
private const val LIT_BAND_ALPHA = 0.16f

/**
 * The workout's heart rate from [start] to now over the zone bands ([line]: ([org.openstrap.app.data.HeartTrace])),
 * each part in its zone's colour, a white dot on the latest reading. With no [bpm] the line stops there with a grey
 * dot, the time since stays empty and no band is lit. [now] is read only as it draws, so a second without a reading
 * moves the line without composing anything again. [labels] puts Start and Now under it. Upright, the chart gives way
 * when the screen is short of height.
 */
@Composable
internal fun LiveHeartChart(
    line: FixedList<Pair<Long, Int?>>, start: Long, now: () -> Long, bpm: Int?, maxHr: Int, modifier: Modifier = Modifier,
    height: Dp = LiveChartHeight, labels: Boolean = true,
) {
    val zones = LocalHeartZones.current
    val described = stringResource(R.string.workout_live_chart_description)
    val noBpmDot = GlowType.noteColor
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.S8)) {
        Canvas(giveWay().fillMaxWidth().height(height).semantics { contentDescription = described }) {
            val lit = WorkoutRecorder.liveZone(bpm, maxHr, zones)
            drawZoneBands(lit, BAND_ALPHA, LIT_BAND_ALPHA)
            val last = line.lastOrNull { it.second != null } ?: return@Canvas
            var lowest = Float.MAX_VALUE
            var highest = 0f
            line.forEach { (_, v) ->
                if (v != null) {
                    lowest = minOf(lowest, v.toFloat())
                    highest = maxOf(highest, v.toFloat())
                }
            }
            // With a heart rate the line ends at its latest reading; without, the gap up to now stays empty.
            val end = if (bpm != null) last.first else maxOf(now(), last.first)
            val dot = 3.5.dp.toPx()
            val width = size.width - dot
            fun x(t: Long) = (t - start).toFloat() / (end - start).coerceAtLeast(1) * width
            fun at(t: Long, v: Int) = Offset(x(t), zoneBandY(v.toFloat(), zones, maxHr, lowest, highest))
            drawZoneLine(line.size, 2.4.dp.toPx(), at = { i -> line[i].let { (t, v) -> v?.let { at(t, it) } } }) { i ->
                line[i].second?.let { ZONE_COLORS[WorkoutRecorder.liveZoneOf(it, maxHr, zones)] }
            }
            last.second?.let { drawCircle(if (bpm != null) Color.White else noBpmDot, dot, at(last.first, it)) }
        }
        if (labels) ChartLabels(stringResource(R.string.workout_live_chart_start))
    }
}

/** What a live chart runs from, at its left, and "Now" at its right. */
@Composable
internal fun ChartLabels(from: String) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.S12)) {
    Text(from, color = GlowType.noteColor, style = GlowType.noteSmall, modifier = Modifier.weight(1f))
    Text(stringResource(R.string.workout_live_split_now), color = GlowType.noteColor, style = GlowType.noteSmall, maxLines = 1)
}

/**
 * The hero where the heart rate is the screen's one big number (indoor cardio and games): dashes and why when there's
 * none, else [line] under it. A game's period ([period]) stays there either way, as it's nowhere else and the card
 * below says why there's no number. The zone is in that card, never here.
 */
@Composable
internal fun LiveBpmHero(
    r: WorkoutState.Recording, bpm: Int?, connected: Boolean, period: (@Composable (tint: Color) -> Unit)? = null,
    line: @Composable (bpm: Int, tint: Color) -> Unit,
) {
    val color = liveColor(r)
    val tint = heroTint(color)
    LiveHero(color, liveAngle(r)) {
        HeroTitle(stringResource(R.string.workout_live_heart_title), null, tint)
        HaloBigNumber(
            bpm?.toString() ?: "--", BigNumber.Live,
            if (bpm == null) Modifier.clearAndSetSemantics {} else Modifier,
            color = if (bpm == null) Ink.Tertiary else Color.White,
            unit = stringResource(R.string.workout_live_unit_bpm), unitColor = tint,
        )
        when {
            period != null -> period(tint)
            bpm != null -> line(bpm, tint)
            connected -> HeroLine(stringResource(R.string.workout_live_wear_tighter), tint)
            else -> HeroLine(stringResource(R.string.workout_live_strap_lost), tint)
        }
    }
}

/**
 * The target under the chart: the zones to hold, saying there are no buzzes while there's no heart rate ([bpm]), or
 * how far a time, kcal or distance goal has come. Nothing without a target.
 */
@Composable
internal fun LiveTargetNote(r: WorkoutState.Recording, bpm: Int?, active: () -> Long, kcal: Float?) {
    when (val t = WorkoutTarget.parse(r.workout.target)) {
        is WorkoutTarget.Zones -> {
            val one = t.low == t.high
            Text(
                if (one) stringResource(
                    if (bpm != null) R.string.workout_live_target_zone_buzz else R.string.workout_live_target_zone_no_buzz,
                    t.low + 1,
                ) else stringResource(
                    if (bpm != null) R.string.workout_live_target_zones_buzz else R.string.workout_live_target_zones_no_buzz,
                    t.low + 1, t.high + 1,
                ),
                color = LiveLabelInk, style = GlowType.secondary.copy(fontWeight = FontWeight.Normal),
            )
        }
        is WorkoutTarget.Time -> TimeTargetNote(active, t.seconds)
        is WorkoutTarget.Kcal -> HaloNote(WorkoutCopy.kcalProgress(kcal, t))
        is WorkoutTarget.Distance -> HaloNote(WorkoutCopy.distanceProgress(r.workout.distanceMeters, t))
        null -> Unit
    }
}

/** "76% of max", under the hero's bpm. */
@Composable
internal fun HeartOfMax(bpm: Int, maxHr: Int, tint: Color) =
    HeroLine(stringResource(R.string.workout_live_heart_of_max, bpm * PERCENT / maxHr), tint)

private const val PERCENT = 100
