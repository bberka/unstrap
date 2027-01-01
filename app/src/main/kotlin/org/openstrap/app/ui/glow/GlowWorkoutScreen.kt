package org.openstrap.app.ui.glow

import org.openstrap.app.ui.theme.IconSize
import org.openstrap.app.ui.theme.Space
import org.openstrap.app.ui.theme.Greys
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.workout.FamilySummary
import org.openstrap.app.presentation.Units
import org.openstrap.app.presentation.Pace
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import org.openstrap.app.R
import org.openstrap.app.presentation.TimeOfDay
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.openstrap.app.presentation.Ranges
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import org.openstrap.app.presentation.TabCopy
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import org.openstrap.app.ui.components.FixedList
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.openstrap.app.data.Route
import org.openstrap.app.data.WorkoutAnalysis
import org.openstrap.app.data.Workouts
import org.openstrap.app.ui.dashboard.CaloriesCopy
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.workout.EffectFigures
import org.openstrap.app.ui.workout.PhoneSummary
import org.openstrap.app.ui.workout.ZoneSeconds
import org.openstrap.app.ui.workout.sportFamilyColor
import org.openstrap.app.ui.workout.WorkoutDetailCopy
import org.openstrap.app.ui.workout.WorkoutFact
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/*
 * The page of a past workout (spec 6.3, "Workout detail"), one for the strap's and the phone's: the sentence first on
 * a glow as big as the effort, the heart rate in its zones' colours with the drop after the end, the small facts and
 * the map, Load with time to recover and the heart rate drop, time in zones and the splits. Training effect and EPOC
 * sit behind the (i) on the Load card. A workout row grows into this page (spec 3.5).
 */

/**
 * The workout [a]. A phone workout shows from its [summary] (route, laps, sets and the whole recording, for trimming),
 * a strap workout from [a] alone. [workouts] are all of them, for your usual Load, as the rows that open this page
 * use; [usualDrop] your usual heart rate drop. Trim and undo are for phone workouts.
 */
@Composable
fun GlowWorkoutDetailScreen(
    a: WorkoutAnalysis?,
    summary: PhoneSummary?,
    workouts: List<WorkoutAnalysis>,
    usualDrop: Int?,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onTrim: (from: Long, to: Long) -> Unit = { _, _ -> },
    onUndoTrim: () -> Unit = {},
    /** Your BMR a minute, for a strap workout's active kcal; null without a profile. */
    bmrPerMinute: Float? = null,
    /** The active kcal of the workout's day, for In your day, and the way to that day's Calories. */
    dayActiveKcal: Float? = null,
    onOpenDay: (() -> Unit)? = null,
    /** Names a free training; blank takes the name away. */
    onName: (String) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    // A workout recorded on the phone opens as its summary did, per kind (workouts spec 2.8), with a back arrow.
    if (a?.fromPhone == true && summary != null) {
        PastSummary(
            summary, workouts, contentPadding, onBack, onDelete, onTrim, onUndoTrim, dayActiveKcal, onOpenDay,
            foundTag = !a.startedByYou, onName = onName,
        )
        return
    }
    // A phone workout whose summary hasn't loaded yet shows only its header.
    val shown = a?.takeIf { !it.fromPhone }
    val list = rememberLazyListState()
    var info by rememberSaveable { mutableStateOf(false) }
    val usual = remember(workouts) { Workouts.usualLoad(workouts.map { it.workout.trainingLoad }) }
    val zones = shown?.zoneSeconds.orEmpty()
    CompositionLocalProvider(LocalGlowPaused provides { list.isScrollInProgress }) {
        HaloPageList(contentPadding, variant = PageVariant.Tab, state = list) {
            item {
                // The day and times under the name, as a phone workout's page has them.
                val day = shown?.let {
                    stringResource(
                        R.string.glow_workout_day_times, WorkoutDetailCopy.day(it.shownStart, LocalDate.now()),
                        Ranges.times(it.shownStart, it.end),
                    )
                }
                HaloPageHeader(
                    (shown ?: a)?.sportName ?: stringResource(R.string.glow_workout_untitled), onBack, subtitle = day,
                    titleSuffix = (shown ?: a)?.let { workoutTags(it.workout.sportType) },
                    trailing = if (shown == null) null else {
                        { WorkoutMenu(stringResource(R.string.glow_workout_delete_strap), onDelete) }
                    },
                )
            }
            if (shown == null) return@HaloPageList
            val w = shown.workout
            val family = FamilySummary.familyOf(w.sportType, null)
            // The header's corner holds the menu, so a workout the strap found says so here (board HaloPastWorkout).
            if (!shown.startedByYou) item { HaloTag(TabCopy.AUTO_DETECTED) }
            item {
                // The summary's hero with the length in dots: a strap workout has no kind of its own to show.
                val sentence = WorkoutDetailCopy.sentence(w.sportType, shown.activeSeconds, w.trainingLoad, usual, zones)
                val title = stringResource(R.string.glow_summary_figure_time)
                val hero = SummaryHero(Units.length(shown.activeSeconds, Units.DOT_LOCALE), "", sentence = sentence, title = title)
                SummaryHeroCard(
                    hero, sportFamilyColor(w.sportType, family), family = family, note = Ranges.times(shown.shownStart, shown.end),
                )
            }
            if (shown.heartRate.isNotEmpty() || w.averageHeartRate != null) item { WorkoutHeartCard(shown, null) }
            val activeKcal = Workouts.activeKcal(shown, bmrPerMinute)
            val facts = WorkoutDetailCopy.facts(
                shown.distanceMeters, shown.distanceFromSteps,
                0L, w.steps, w.calories,
                activeKcal = activeKcal.takeIf { bmrPerMinute != null },
            ) + listOfNotNull(WorkoutDetailCopy.targetFact(shown.target, shown.targetReachedSeconds, shown.activeKcal?.roundToInt()))
            if (facts.isNotEmpty()) item { WorkoutFacts(facts, null, shown) }
            if (zones.sum() > 0) item { ZonesList(remember(zones) { ZoneSeconds(zones) }, shown.maxHeartRate) }
            // The workout's share of its day, right under its kcal (calories spec 4.2).
            val today = LocalDate.now()
            val inDay = activeKcal?.let { k ->
                val date = Instant.ofEpochSecond(shown.shownStart).atZone(ZoneId.systemDefault()).toLocalDate()
                CaloriesCopy.inYourDay(WorkoutDetailCopy.sport(w.sportType), k, dayActiveKcal?.roundToInt(), date, today, false)
            }
            if (inDay != null) item { InYourDayCard(inDay, onOpenDay) }
            val drop = WorkoutDetailCopy.dropLine(shown.recovery60, shown.recoveryIsMeaningful, usualDrop)
            val loadShown = w.trainingLoad != null || (shown.recoveryMinutes ?: 0) > 0 || drop != null
            if (loadShown) item { WorkoutLoadCard(shown, usual, drop = drop, onInfo = { info = true }) }
        }
    }
    if (info && shown != null) EffectInfo(shown, usual, emptyList(), false, onDismiss = { info = false })
}

/**
 * A past phone workout (workouts spec 2.8, past): the summary's hero and the kind's own section, then everything this
 * page always had: the heart rate line with the drop after the end, the facts and the map, In your day, Load with its
 * (i), the splits where the kind's section doesn't show them. Share, Trim and Delete are in the header. No Done and nothing
 * earned: that was said when it ended.
 */
@Composable
private fun PastSummary(
    summary: PhoneSummary,
    workouts: List<WorkoutAnalysis>,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onTrim: (from: Long, to: Long) -> Unit,
    onUndoTrim: () -> Unit,
    dayActiveKcal: Float?,
    onOpenDay: (() -> Unit)?,
    foundTag: Boolean,
    onName: (String) -> Unit,
) {
    val a = summary.analysis
    val w = a.workout
    val list = rememberLazyListState()
    var info by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val others = remember(workouts, w.start) { workouts.filter { it.workout.start != w.start }.sortedByDescending { it.workout.start } }
    val usual = remember(others) { Workouts.usualLoad(others.map { it.workout.trainingLoad }) }
    val family = org.openstrap.app.ui.workout.FamilySummary.familyOf(w.sportType, summary.structure)
    val weekStarts = remember(workouts) { workoutDayStarts(workouts) }
    val trim = rememberWorkoutTrim(summary, onTrim, onUndoTrim)
    // Share opens the share screen in the page's place, as after the workout (board HaloPastWorkout); close comes back.
    var sharing by rememberSaveable { mutableStateOf(false) }
    val shareHero = remember(family, summary, usual) { summaryHero(family, summary, usual) }
    if (sharing) {
        // Full screen over the tabs: just the navigation bar, not the tab page's room for the header and the hidden bar.
        WorkoutShareScreen(
            summary, shareHero, emptyList(), emptyList(),
            androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues(), onClose = { sharing = false },
        )
        return
    }
    val routeMap = routeMapModel()
    if (routeMap?.isOpen(w.start) == true) {
        RouteMapPage(summary, routeMap, androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues())
        return
    }
    CompositionLocalProvider(LocalGlowPaused provides { list.isScrollInProgress }) {
        HaloPageList(contentPadding, variant = PageVariant.Tab, state = list) {
            item {
                val today = LocalDate.now()
                val day = WorkoutDetailCopy.day(a.shownStart, today)
                HaloPageHeader(a.sportName, onBack, titleSuffix = workoutTags(a.workout.sportType),
                    subtitle = if (a.name != null) namedSubtitle(a, WorkoutDetailCopy.day(a.shownStart, today, midLine = true))
                    else stringResource(R.string.glow_workout_day_times, day, Ranges.times(a.shownStart, a.end)),
                    onTitle = if (a.canName) ({ naming = true }) else null,
                    titleIcon = AppIcons.PencilEdit, titleLabel = stringResource(R.string.glow_name_title),
                    // Share in the header's corner, so it is there without scrolling, then the menu (board HaloPastWorkout).
                    trailing = {
                        WorkoutMenu(
                            stringResource(R.string.glow_workout_delete_phone), onDelete,
                            onTrim = trim.open, onShare = { sharing = true },
                        )
                    })
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.S12)) {
                    // The header's corner holds Share and the menu, so a workout the strap found says so here.
                    if (foundTag) HaloTag(TabCopy.AUTO_DETECTED)
                    // The stored time in zones, as the summary, the share card and the family section read it, so
                    // the page shows one total.
                    val zones = remember(a) { ZoneSeconds(a.zoneSeconds) }
                    // The page's sentence ("An easy 40 min walk") where the kind has none of its own.
                    val hero = pastHero(summaryHero(family, summary, usual), a, usual, zones)
                    SummaryHeroCard(hero, sportFamilyColor(w.sportType, family), family = family, note = Ranges.times(a.shownStart, a.end))
                    FamilySection(
                        family, summary, emptyList(), others, weekStarts, heartLine = false, figures = hero.figures,
                        // Always there, even before any heart rate, since it says what was trimmed.
                        heart = { WorkoutHeartCard(a, zones, trim) },
                    )
                    val facts = WorkoutDetailCopy.facts(
                        a.distanceMeters, a.distanceFromSteps, (a.durationSeconds - a.activeSeconds).coerceAtLeast(0), w.steps, w.calories,
                        activeKcal = Workouts.activeKcal(a, null),
                    ) + listOfNotNull(WorkoutDetailCopy.targetFact(a.target, a.targetReachedSeconds, a.activeKcal?.roundToInt()))
                    // The map is in the route card for a run; any other kind with a kept route has it here. The figures
                    // the hero's row shows are not said twice: only what it doesn't have.
                    val map = family != Workouts.Family.Distance && Route.mappable(summary.route)
                    val said = setOfNotNull(WorkoutFact.Kind.Distance, WorkoutFact.Kind.Calories.takeIf { showsKcal(hero) })
                    val rest = facts.filter { it.kind !in said }
                    if (rest.isNotEmpty() || map) WorkoutFacts(rest, summary.takeIf { map }, null)
                    val inDay = Workouts.activeKcal(a, null)?.let { k ->
                        val date = Instant.ofEpochSecond(a.shownStart).atZone(ZoneId.systemDefault()).toLocalDate()
                        val sport = WorkoutDetailCopy.sport(w.sportType)
                        CaloriesCopy.inYourDay(sport, k, dayActiveKcal?.roundToInt(), date, LocalDate.now(), true)
                    }
                    if (inDay != null) InYourDayCard(inDay, onOpenDay)
                    val drop = WorkoutDetailCopy.dropLine(a.recovery60, a.recoveryIsMeaningful, null)
                    if (w.trainingLoad != null || (a.recoveryMinutes ?: 0) > 0 || drop != null) {
                        WorkoutLoadCard(a, usual, drop = drop, onInfo = { info = true })
                    }
                    if (family != Workouts.Family.Distance && family != Workouts.Family.Strength) SplitsList(summary, liveRoute = emptyList())
                }
            }
        }
    }
    if (info) EffectInfo(a, usual, summary.strapWorkouts, summary.effectFromStrap, onDismiss = { info = false })
    HaloTrimSheet(trim)
    if (naming) NameTrainingSheet(a, FixedList(workouts), onName, onDismiss = { naming = false })
}

/**
 * In your day (board HaloPastWorkout): what share of its day's active kcal the workout is ([CaloriesCopy.inYourDay]), on a
 * plain panel with a caret when it opens that day's Calories.
 */
@Composable
private fun InYourDayCard(text: String, onOpen: (() -> Unit)?) {
    HaloCard(onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.glow_workout_in_your_day), color = Color.White, style = GlowType.cardTitle, maxLines = 1)
            if (onOpen != null) Icon(AppIcons.TapCaret, null, Modifier.size(IconSize.Caret), tint = Ink.Tertiary)
        }
        Text(text, color = SoftInk, style = GlowType.buttonSmall.copy(fontWeight = FontWeight.Normal))
    }
}

/**
 * The small facts ([WorkoutDetailCopy.facts]) as the board draws them (HaloPastWorkout): distance, average pace and
 * kcal as the figures row for a strap [workout] (a phone workout's are in its hero's), the rest (paused, steps, target) as
 * rows on a solid card, and the map under them when the route was kept.
 */
@Composable
private fun WorkoutFacts(facts: List<WorkoutFact>, summary: PhoneSummary?, workout: WorkoutAnalysis?) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.S12)) {
        if (workout != null) {
            val distance = facts.firstOrNull { it.kind == WorkoutFact.Kind.Distance }
            val kcal = facts.firstOrNull { it.kind == WorkoutFact.Kind.Calories }
            val pace = distance?.let {
                Pace.clock(Pace.of(FamilySummary.gpsDistance(workout.distanceMeters, workout.distanceFromSteps), workout.activeSeconds))
            }
            // Distance carries its unit ("km"); pace and kcal have none.
            val shown = listOfNotNull(
                distance?.let { d -> Triple(d.value, d.name, d.status?.takeIf { ' ' !in it && ',' !in it }) },
                pace?.let { Triple(it, stringResource(R.string.glow_summary_figure_avg_pace), null) },
                kcal?.let { Triple(it.value, it.name, null) },
            )
            val figures = shown.map { it.first to it.second }
            val padded = shown.map { it.third }
            HaloFigures(figures, units = padded)
        }
        val rest = facts.filter { workout == null || (it.kind != WorkoutFact.Kind.Distance && it.kind != WorkoutFact.Kind.Calories) }
        if (rest.isNotEmpty() || summary != null) HaloCard {
            if (rest.isNotEmpty()) Column {
                rest.forEach { f -> FactRow(f.name, WorkoutDetailCopy.factLine(f)) }
            }
            summary?.let { RouteMap(it) }
        }
    }
}

/** The (i) on the Load card: Load, training effect, time to recover, the heart rate drop and VO2 max explained. */
@Composable
internal fun EffectInfo(a: WorkoutAnalysis, usual: Float?, strap: List<WorkoutAnalysis>, fromStrap: Boolean, onDismiss: () -> Unit) {
    val w = a.workout
    val sheet = WorkoutDetailCopy.effectSheet(
        aerobic = w.aerobicTrainingEffect, anaerobic = w.anaerobicTrainingEffect, load = w.trainingLoad, usualLoad = usual,
        recoveryMinutes = a.recoveryMinutes, drop60 = a.recovery60, drop120 = a.recovery120, endBpm = a.endHeartRate,
        meaningfulDrop = a.recoveryIsMeaningful, vo2max = a.effect?.vo2max ?: w.vo2max?.toFloat(), fromPhone = a.fromPhone,
        strap = strap.map { s ->
            EffectFigures(
                s.workout.aerobicTrainingEffect, s.workout.anaerobicTrainingEffect, s.workout.trainingLoad, s.recoveryMinutes,
                from = TimeOfDay.format(s.workout.start, ZoneId.systemDefault()),
            )
        },
        effectFromStrap = fromStrap, ownRecoveryMinutes = a.ownRecoveryMinutes, sportType = w.sportType,
    )
    InfoSheet(sheet.info, MetricColors.load, sheet.here, sheet.hereLine, onDismiss, rows = sheet.rows)
}

/**
 * Every workout, newest first, as one list under small day headers ("Today", "Yesterday", "Wed 21 Oct"), each a row
 * as on the Activity tab's Workouts card ([WorkoutRow]). One list rather than a panel a day, so no two cards in a row
 * look the same (spec 2.5); each day is still its own item, so a long history scrolls lazily.
 */
// A whole screen, placed by the host, which sizes it.
@Suppress("ModifierMissing", "ComposeModifierMissing")
@Composable
fun GlowWorkoutsScreen(workouts: List<WorkoutAnalysis>, contentPadding: PaddingValues, onOpen: (Long) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val zone = ZoneId.systemDefault()
    val usual = remember(workouts) { Workouts.usualLoad(workouts.map { it.workout.trainingLoad }) }
    val days = remember(workouts) { workouts.groupBy { Instant.ofEpochSecond(it.workout.start).atZone(zone).toLocalDate() }.toList() }
    val today = LocalDate.now()
    HaloPageList(contentPadding, variant = PageVariant.Tab) {
        item {
            HaloPageHeader(
                stringResource(R.string.glow_workout_list_title), onBack,
                subtitle = pluralStringResource(R.plurals.glow_workout_list_recorded, workouts.size, workouts.size),
            )
        }
        if (workouts.isEmpty()) {
            item {
                ListPanel {
                    MetricRow(
                        stringResource(R.string.glow_workout_list_empty), MetricColors.heart, null,
                        stringResource(R.string.glow_workout_list_empty_text),
                        dash = false, divider = false,
                    )
                }
            }
            return@HaloPageList
        }
        days.forEachIndexed { i, (date, day) ->
            item(key = date.toEpochDay()) {
                ListSegment(first = i == 0, last = i == days.lastIndex) {
                    HaloTitle(TabCopy.workoutDay(date, today), Modifier.rowSides().padding(top = Space.S12), variant = TitleVariant.Group)
                    day.forEachIndexed { j, a -> WorkoutRow(a, usual, divider = j > 0) { onOpen(a.workout.start) } }
                }
            }
        }
    }
}

/** The space [ScreenList] leaves between items, which a [ListSegment] fills to join the next. */
private val ListItemGap = 12.dp

/**
 * One stretch of a list split over several lazy items: the [ListPanel] surface and hairline, rounded at the top on
 * the [first] and at the bottom on the [last], and reaching down through the gap to the next stretch otherwise, so
 * the stretches read as one panel.
 */
@Composable
private fun ListSegment(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                val bottom = if (last) size.height else size.height + ListItemGap.toPx()
                // The squircle drawn past the ends that join another stretch, then cut back to this one's span. Its
                // size is that of a whole tall panel, so its corners are the card's own (the cap) (Halo System board, Solid card).
                val r = GlowLayout.cornerPx(androidx.compose.ui.geometry.Size(size.width, size.width), this)
                val top = if (first) 0f else -r
                val end = if (last) bottom else bottom + r
                val panel = androidx.compose.ui.geometry.Size(size.width, end - top)
                clipRect(top = 0f, bottom = bottom) {
                    translate(top = top) { drawOutline(CardTuning.shape.createOutline(panel, layoutDirection, this), Greys.Card) }
                }
            }
            .padding(horizontal = GlowLayout.CardInset)
            .padding(top = if (first) GlowLayout.CardInset - GlowLayout.RowPadding else 0.dp, bottom = if (last) GlowLayout.CardInset - GlowLayout.RowPadding else 0.dp),
        content = content,
    )
}

/** The past workout's hero, with the page's sentence ("An easy 40 min walk") where its kind has none of its own. */
private fun pastHero(h: SummaryHero, a: WorkoutAnalysis, usual: Float?, zones: ZoneSeconds): SummaryHero =
    if (h.sentence != null) h
    else SummaryHero(
        h.value, h.unit, h.figures,
        WorkoutDetailCopy.sentence(a.workout.sportType, a.activeSeconds, a.workout.trainingLoad, usual, zones.toList()),
        h.line, h.pace, h.title,
    )
