package org.openstrap.app.ui.glow.live

import org.openstrap.app.ui.glow.HaloButtonSize
import org.openstrap.app.ui.glow.HaloButtonVariant
import org.openstrap.app.ui.glow.HaloButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.openstrap.app.data.Games
import org.openstrap.app.data.Phase
import org.openstrap.app.data.Structure
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.ui.glow.activeSecondsState
import org.openstrap.app.ui.glow.workoutClock
import org.openstrap.app.ui.glow.workoutColor
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.workout.StartCopy
import org.openstrap.app.ui.workout.ZoneSeconds
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.dashboard.LocalHeartZones
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R

/**
 * Games and sports (workouts spec 2.7, board HaloLivePadelA), made for the phone in a bag: the heart rate in dots with
 * the period and the time in it; a card titled with the effort (1 to 5 from the time in zones so far), the zone and
 * the time in it over the whole workout's line; then average bpm, active kcal and hard efforts (spells of 10 s or more
 * in zone 5). Half time starts the break early. The strap buzzes at the end of each period and break, so nothing needs
 * the phone. Free play has no periods.
 */
@Composable
@Suppress("UnusedParameter")
internal fun LiveGameScreen(
    r: WorkoutState.Recording,
    liveHeartRate: Int?,
    readings: List<Pair<Long, Int>>,
    stats: WorkoutRecorder.Stats?,
    zoneSeconds: ZoneSeconds,
    connection: ConnectionState,
    contentPadding: PaddingValues,
    controls: LiveControls,
    kcal: WorkoutRecorder.Kcal?,
    onHalfTime: () -> Unit,
    /** Split across a fold: the heart rate is on the other half, so only the effort is left of the card. */
    split: Boolean = false,
    /** A short half: the total small on top, so the controls keep their labels. */
    compact: Boolean = false,
    heartLine: FixedList<Pair<Long, Int?>> = FixedList(emptyList()),
) {
    val heartZones = LocalHeartZones.current
    val now = nowTickingState()
    val connected = connection is ConnectionState.Connected
    val bpm = liveHeartRate.takeIf { connected && !r.paused }
    ZoneTick(bpm, r)
    val color = workoutColor(r, liveHeartRate, connected, heartZones)
    val periods = r.structure as? Structure.Periods
    // The phase alone picks the buttons; its clock is read in [PeriodRow], so the screen holds still between seconds.
    val phase = remember(r) { androidx.compose.runtime.derivedStateOf { r.phase(now.value) } }.value
    val active = activeSecondsState(r)
    val effort = Games.effort(zoneSeconds.toIntArray())
    val hard = remember(readings.size / 10, heartZones) { Games.hardEfforts(readings, r.maxHeartRate, heartZones) }
    val activeKcal = kcal?.active?.toInt()?.toString() to activeKcalLabel(kcal != null)
    val hardEfforts = hard.toString() to stringResource(R.string.workout_live_figure_hard_efforts)
    val figures = listOf(stats?.average?.toString() to stringResource(R.string.workout_live_figure_avg_bpm), activeKcal, hardEfforts)
    val peak = stats?.max?.toString() to stringResource(R.string.workout_live_figure_peak_bpm)
    val inBreak = periods != null && phase is Phase.Rest
    LiveFrame(
        r, color, connected, contentPadding, controls, time = { active.value },
        battery = (connection as? ConnectionState.Connected)?.batteryPercent,
        // Half time stays on the left, the way every sport's own action does; a break's next step is the white tap.
        lap = if (periods != null && phase is Phase.Work && !r.paused) ({ SideAction(StartCopy.breakName(periods.rounds),
            AppIcons.PauseFill, onHalfTime) }) else null,
        pauseWhite = !inBreak,
        paused = { LivePaused(r, liveHeartRate.takeIf { connected }, readings, listOf(activeKcal, peak, hardEfforts)) },
        fill = true, strapNote = split,
    ) {
        LiveBody {
            LiveBpmHero(
                r, bpm, connected,
                period = if (periods != null && phase != null) ({ tint ->
                    PeriodLine(r, periods, phase, { now.value }, { active.value }, tint)
                }) else null,
            ) { beat, tint -> HeartOfMax(beat, r.maxHeartRate, tint) }
            if (!split) LiveHeartCard(
                giveWay(), chart = { LiveHeartChart(heartLine, r.workout.start, { now.value }, bpm, r.maxHeartRate) },
            ) {
                LiveZoneRow(
                    effort?.let { stringResource(R.string.workout_live_effort_of, it) }
                        ?: stringResource(R.string.workout_live_effort_none),
                    bpm, r.maxHeartRate, connected, zoneSeconds,
                )
            }
            LiveFigures(figures)
        }
        if (periods != null && phase is Phase.Rest) HaloButton(
            stringResource(R.string.workout_live_game_start_period, StartCopy.periodName(phase.round + 1, periods.rounds).lowercase()),
            onHalfTime, Modifier.fillMaxWidth(), HaloButtonVariant.Primary, HaloButtonSize.Main, icon = AppIcons.PlayFill,
        )
    }
}

/** The period and the time in it, or the break and its time left, as the hero's line: its own scope, so only it reads each second. */
@Composable
private fun PeriodLine(r: WorkoutState.Recording, periods: Structure.Periods, phase: Phase, now: () -> Long,
    active: () -> Long, tint: Color) {
    val (title, clock) = when (phase) {
        is Phase.Work -> StartCopy.periodName(phase.round, periods.rounds) to
            workoutClock((WorkoutRecorder.activeSeconds(r.workout, now()) - WorkoutRecorder.activeSeconds(r.workout,
                phase.start)).coerceAtLeast(0))
        is Phase.Rest -> StartCopy.breakName(periods.rounds) to
            stringResource(
                R.string.workout_live_game_break_left,
                workoutClock((phase.endsAt - WorkoutRecorder.activeSeconds(r.workout, now())).coerceAtLeast(0)),
            )
        else -> stringResource(R.string.workout_live_game_full_time) to workoutClock(active())
    }
    HeroLine("$title, $clock", tint)
}
