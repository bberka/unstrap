package org.openstrap.app.ui.glow.live

import org.openstrap.app.ui.glow.CardDivider
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloTitle
import org.openstrap.app.ui.glow.ZonesBlock
import org.openstrap.app.presentation.Pace
import org.openstrap.app.presentation.Ranges
import org.openstrap.app.presentation.Units
import org.openstrap.app.ui.theme.Space
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import org.openstrap.app.R
import org.openstrap.app.data.Route
import org.openstrap.app.data.Strength
import org.openstrap.app.data.WorkoutEffect
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.Workouts
import kotlin.math.roundToInt
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.ui.dashboard.LocalHeartZones
import org.openstrap.app.ui.glow.workoutClock
import org.openstrap.app.ui.workout.FamilySummary
import org.openstrap.app.ui.workout.ZoneSeconds

/*
 * The stats page every live screen swipes to (issue #94): the workout so far in three solid cards (the heart rate with
 * its average, peak and lowest; the time in each zone; the energy and the time paused) and, for the sports that have
 * one, a fourth with the session's own totals (the climb and the fastest split, the reps and the work and rest, the
 * time worked). Read once with the rest of the screen: it has no clock of its own, so a second composes only the clocks
 * above it.
 */

/**
 * The stats page (issue #94): the heart rate now in [bpm] with [stats] (average, peak, lowest), the time in each of
 * [zoneSeconds], the energy so far ([kcal], its active and total, and the time paused) and, for the sport, the
 * session's own totals, from [route] for a distance workout ([speed] for a ride) and from the sets or rounds logged.
 * Upright it takes the height left above the controls and scrolls; on its side the page's pane already scrolls.
 */
@Suppress("UnstableCollections", "ComposeUnstableCollections")
@Composable
internal fun ColumnScope.LiveStatsPage(
    r: WorkoutState.Recording,
    bpm: Int?,
    stats: WorkoutRecorder.Stats?,
    zoneSeconds: ZoneSeconds,
    kcal: WorkoutRecorder.Kcal?,
    route: List<Route.Point> = emptyList(),
    speed: Boolean = false,
    history: List<Pair<Long, Int>> = emptyList(),
) {
    val landscape = LocalLiveLandscape.current
    val scrollMod = if (landscape) Modifier.fillMaxWidth()
    else Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
    Column(scrollMod, verticalArrangement = Arrangement.spacedBy(Space.S12)) {
        LiveCard {
            HeartLine(bpm, r.maxHeartRate, r.paused)
            CardDivider()
            LiveFigures(
                listOf(
                    stats?.average?.toString() to stringResource(R.string.workout_live_figure_avg_bpm),
                    stats?.max?.toString() to stringResource(R.string.workout_live_figure_peak_bpm),
                    stats?.min?.toString() to stringResource(R.string.workout_live_figure_min_bpm),
                ),
            )
            if (stats != null && r.maxHeartRate > 0) {
                val avgPct = (stats.average * PCT_SCALE / r.maxHeartRate.toFloat()).roundToInt()
                val peakPct = (stats.max * PCT_SCALE / r.maxHeartRate.toFloat()).roundToInt()
                HaloNote(stringResource(R.string.workout_live_hr_pct_max, avgPct, peakPct))
            }
        }
        LiveCard {
            // The zones as the summary draws them once there is time in one; before that, the bar and why it's blank.
            if (zoneSeconds.sum() > 0) ZonesBlock(zoneSeconds, r.maxHeartRate) else {
                HaloTitle(stringResource(R.string.workout_live_zones_title))
                ZoneTimeBar(zoneSeconds, WorkoutRecorder.liveZone(bpm, r.maxHeartRate, LocalHeartZones.current))
                HaloNote(stringResource(R.string.workout_live_zones_none))
            }
        }
        // The pauses' own seconds, worked out from the ranges: no clock is read here, so nothing composes again each
        // second with it (a pause under way isn't a range yet, and the paused view counts it).
        val pausedS = r.workout.pauseRanges.sumOf { (it.last - it.first).coerceAtLeast(0L) }
        val liveEffect = remember(history.size, history.lastOrNull()?.first, r.workout.start, r.workout.pauseRanges, r.maxHeartRate) {
            WorkoutEffect.liveEstimate(history, r.workout.start, r.workout.pauseRanges, r.maxHeartRate)
        }
        LiveCard {
            HaloTitle(stringResource(R.string.workout_live_stats_energy))
            LiveFigures(
                listOfNotNull(
                    kcal?.active?.toInt()?.toString() to activeKcalLabel(kcal != null),
                    kcal?.total?.toInt()?.toString()?.let { it to stringResource(R.string.workout_live_figure_total_kcal) },
                    pausedS.takeIf { it > 0 }?.let { workoutClock(it) to stringResource(R.string.workout_live_figure_paused) },
                ),
            )
            if (liveEffect != null) {
                val locale = LocalLocale.current.platformLocale
                CardDivider()
                LiveFigures(
                    listOf(
                        liveEffect.load.toString() to stringResource(R.string.workout_live_figure_est_load),
                        String.format(locale, "%.1f", liveEffect.aerobicTe) to
                            stringResource(R.string.workout_live_figure_aerobic_te),
                    ),
                )
            }
        }
        val sessionFigures = sessionFigures(r, route, speed)
        if (sessionFigures.isNotEmpty()) LiveCard {
            HaloTitle(stringResource(R.string.workout_live_stats_session))
            LiveFigures(sessionFigures)
        }
    }
}

private const val PCT_SCALE = 100f

/**
 * What the sport itself has to say (workout-rules.md, section 5): a distance workout its climb and its fastest split
 * from [route], strength its reps and the time under the bar and resting, rounds the time worked; nothing for a sport
 * with none of them.
 */
@Suppress("UnstableCollections", "ComposeUnstableCollections")
@Composable
private fun sessionFigures(r: WorkoutState.Recording, route: List<Route.Point>, speed: Boolean): List<Pair<String?, String>> =
    when (Workouts.family(r.workout.sportType)) {
        // Without GPS there's no route to measure: a treadmill's session has nothing of its own to add.
        Workouts.Family.Distance -> if (!r.workout.useGps) emptyList() else {
            val (elevation, descent, fastestPace) = remember(route.size, route.lastOrNull()?.t, r.workout.pauseRanges) {
                Triple(
                    Route.elevationRange(route),
                    Route.descent(route)?.takeIf { it >= 1.0 },
                    Route.fastestSplitPace(Route.splits(route, r.workout.pauseRanges)),
                )
            }
            listOfNotNull(
                elevation?.let { (lo, hi) ->
                    Ranges.of(Units.minor(lo.toFloat(), Units.DOT_LOCALE), Units.minor(hi.toFloat(), Units.DOT_LOCALE)) + " " +
                        Units.minorUnit() to stringResource(R.string.workout_live_figure_elevation)
                },
                descent?.let { d ->
                    Units.minor(d.toFloat(), Units.DOT_LOCALE) + " " + Units.minorUnit() to
                        stringResource(R.string.workout_live_figure_descent)
                },
                fastestPace?.let { p ->
                    if (speed) liveSpeed(Units.speed(p)) to stringResource(R.string.workout_live_figure_fastest_speed)
                    else Pace.clock(p) to stringResource(R.string.workout_live_figure_fastest_pace)
                },
            )
        }
        Workouts.Family.Strength -> {
            val (totalReps, workSeconds, avgRest) = remember(r.sets) {
                Triple(
                    Strength.totalReps(r.sets),
                    Strength.workSeconds(r.sets).takeIf { it > 0 },
                    Strength.avgRestSeconds(r.sets),
                )
            }
            listOfNotNull(
                totalReps?.let { Units.count(it) to stringResource(R.string.workout_live_figure_total_reps) },
                workSeconds?.let { workoutClock(it) to stringResource(R.string.workout_live_figure_work_time) },
                avgRest?.let { workoutClock(it) to stringResource(R.string.workout_live_figure_avg_rest) },
            )
        }
        Workouts.Family.Intervals -> {
            val workSeconds = remember(r.rounds) { FamilySummary.workSeconds(r.rounds).takeIf { it > 0 } }
            listOfNotNull(
                workSeconds?.let { workoutClock(it) to stringResource(R.string.workout_live_figure_work_time) },
            )
        }
        else -> emptyList()
    }

@Composable
internal fun rememberLiveStatsPagerState(): PagerState = rememberPagerState(initialPage = 0) { PAGES }

/**
 * Two pages under one [LiveBottomBar] (issue #94): the sport's own screen ([main]) and the stats page ([statsPage]), as
 * a live workout of any kind swipes between them. The pages are laid out as [LiveDistanceScreen]'s are, so the bar sits
 * at the foot upright and beside them on a phone on its side, and both pages share the top bar, the strap's state and
 * the controls. [onPageChanged] hears which page is showing, for a screen that dims only while its own is.
 */
@Suppress("UnstableCollections", "ComposeUnstableCollections")
@Composable
internal fun LiveStatsPager(
    r: WorkoutState.Recording,
    color: Color,
    connected: Boolean,
    contentPadding: PaddingValues,
    controls: LiveControls,
    main: @Composable ColumnScope.() -> Unit,
    lap: (@Composable () -> Unit)? = null,
    /** The total time, read by its own text so only the clock is composed again each second. */
    time: (() -> Long)? = null,
    smallTime: Boolean = false,
    battery: Int? = null,
    status: List<Pair<String, Color>> = emptyList(),
    title: String? = null,
    quiet: Boolean = false,
    tapHint: Boolean = true,
    pauseWhite: Boolean = true,
    onPageChange: (Int) -> Unit = {},
    pager: PagerState = rememberLiveStatsPagerState(),
    statsPage: @Composable ColumnScope.() -> Unit,
) {
    // The screen hears the page it's on; kept current so a page turned composes only what reads it.
    val changed by rememberUpdatedState(onPageChange)
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { changed(it) } }
    val scope = rememberCoroutineScope()
    var measured by remember { mutableStateOf(240.dp) }
    // On its side the bar is a column on the right, so the pages leave no room under them but keep clear of it.
    val landscape = LocalLiveLandscape.current
    val bar = if (landscape) 0.dp else measured
    val direction = LocalLayoutDirection.current
    // Held for both pages, so a swipe composes only the bar again (its dots follow the offset).
    val position = { pager.currentPage + pager.currentPageOffsetFraction }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = landscapeControlsWidth(maxWidth)
        val pagePadding = if (!landscape) contentPadding else PaddingValues(
            start = contentPadding.calculateStartPadding(direction), top = contentPadding.calculateTopPadding(),
            end = side, bottom = contentPadding.calculateBottomPadding(),
        )
        val page: @Composable (Int) -> Unit = { at ->
            LiveFrame(
                r, color, connected, pagePadding, controls, lap, time = time, smallTime = smallTime, battery = battery,
                status = status, fill = true, title = title, quiet = quiet, tapHint = tapHint, bottomRoom = bar,
                pauseWhite = pauseWhite, content = if (at == 0) main else statsPage,
            )
        }
        // Keep off-screen pages uncomposed until swiped, so only the visible page's top-bar clock recomposes each second.
        HorizontalPager(pager, Modifier.fillMaxSize(), verticalAlignment = Alignment.Top, beyondViewportPageCount = 0) {
            page(it)
        }
        LiveBottomBar(
            r, connected, contentPadding, controls, lap, position, PAGES,
            onPage = { scope.launch { pager.animateScrollToPage(it) } },
            onHeight = { if (it != measured) measured = it },
            modifier = if (landscape) Modifier.align(Alignment.CenterEnd).width(side) else Modifier.align(Alignment.BottomCenter),
            pauseWhite = pauseWhite, quiet = quiet, tapHint = tapHint,
        )
    }
}

/** The pages under the bar: the sport's own screen, then the stats page. */
private const val PAGES = 2
