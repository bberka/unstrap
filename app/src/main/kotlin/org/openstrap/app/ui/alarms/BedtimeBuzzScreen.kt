package org.openstrap.app.ui.alarms

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openstrap.app.R
import org.openstrap.app.data.SleepHistory
import org.openstrap.app.data.settings.BedtimeBuzzSettings
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.device.BedtimePlan
import org.openstrap.app.device.NextBuzz
import org.openstrap.app.i18n.Strings
import org.openstrap.app.presentation.TimeOfDay
import org.openstrap.app.ui.device.SegmentSheet
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.GlowSegments
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.SwitchRow
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.theme.Space
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

/** An evening's hours: a buzz from 17:00 to 05:00 is tonight's or tomorrow night's, whichever side of midnight it's on. */
private const val EVENING = 17
private const val MORNING = 5

/** The wheels turn by 5 minutes, and a night without a usual bedtime starts them at 23:00. */
private const val WHEEL_STEP = 5
private const val WHEEL_START = 23 * 60

/** The next buzz as the page says it: "Tonight at 22:39", "Today at 08:30" (someone who sleeps by day) or "Tomorrow at 22:39". */
data class ShownBuzz(@StringRes val line: Int, val time: LocalTime) {
    companion object {
        /** [next] as it reads [now]. */
        fun of(next: NextBuzz, now: Instant, zone: ZoneId): ShownBuzz {
            val at = next.at.atZone(zone)
            val today = now.atZone(zone).toLocalDate()
            val night = at.hour >= EVENING || at.hour < MORNING
            val line = when {
                night && next.night <= today -> R.string.you_bedtime_tonight
                !night && at.toLocalDate() == today -> R.string.you_bedtime_today
                else -> R.string.you_bedtime_tomorrow
            }
            return ShownBuzz(line, at.toLocalTime())
        }
    }
}

/** What the Alarms page's Bedtime buzz row says: "22:39, 30 min before bed", "Off", or that it still needs a bedtime. */
internal fun bedtimeSummary(chosen: BedtimeBuzzSettings, plan: BedtimePlan, strings: Strings = Strings.app): String {
    val bedtime = chosen.time ?: plan.usual
    return when {
        !chosen.on -> strings.get(R.string.you_value_off)
        bedtime == null -> strings.get(R.string.you_bedtime_none)
        else -> strings.format(
            R.string.you_bedtime_summary, TimeOfDay.minutes(SleepHistory.clockMinutes(bedtime - chosen.before)), chosen.before,
        )
    }
}

/**
 * The bedtime buzz (issue #87, board HaloBedtimeBuzz), opened from Alarms: the switch, the bedtime, how long before it
 * the strap buzzes, and how. Switched on without a usual bedtime to go by, it asks for one first.
 */
@Composable
fun BedtimeBuzzScreen(vm: BedtimeBuzzViewModel, contentPadding: PaddingValues, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val stored by vm.chosen.collectAsStateWithLifecycle()
    val planned by vm.plan.collectAsStateWithLifecycle()
    val next by vm.next.collectAsStateWithLifecycle()
    val playError by vm.playError.collectAsStateWithLifecycle()
    DisposableEffect(vm) { onDispose { vm.clearPlayError() } }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = stored
    val plan = planned
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_bedtime_title), onBack) }
        if (chosen == null || plan == null) return@HaloPageList
        item {
            PageGroup(footnote = stringResource(R.string.you_bedtime_note)) {
                val line = next?.takeIf { chosen.on }?.let { stringResource(it.line, TimeOfDay.format(it.time)) }
                // The next buzz is worked out a moment after the switch, so only a missing bedtime says so.
                val needsBedtime = chosen.on && chosen.time == null && plan.usual == null
                SwitchRow(
                    stringResource(R.string.you_bedtime_title),
                    line ?: stringResource(if (needsBedtime) R.string.you_bedtime_none else R.string.you_bedtime_off), chosen.on,
                    { on -> if (on && chosen.time == null && plan.usual == null) picking = "time" else vm.setOn(on) },
                    divider = false,
                )
                if (chosen.on) {
                    NavRow(stringResource(R.string.you_bedtime_time), bedtimeValue(chosen.time, plan.usual), onClick = { picking = "time" })
                    NavRow(
                        stringResource(R.string.you_bedtime_before), stringResource(R.string.core_unit_minutes, chosen.before.toString()),
                        onClick = { picking = "before" },
                    )
                    NavRow(
                        stringResource(R.string.you_bedtime_pattern), choiceName(chosen.pattern.asChoice()),
                        onClick = { picking = "pattern" },
                    )
                }
            }
        }
        playError?.let { msg -> item { HaloNote(msg, color = MetricColors.warn) } }
    }
    if (chosen == null || plan == null) return
    val close = { picking = null }
    when (picking) {
        "time" -> BedtimeSheet(chosen.time, plan.usual, onSave = { vm.setTime(it); close() }, onDismiss = close)
        "before" -> SegmentSheet(
            stringResource(R.string.you_bedtime_before),
            BedtimeBuzzSettings.BEFORE.map { stringResource(R.string.core_unit_minutes, it.toString()) },
            BedtimeBuzzSettings.BEFORE.indexOf(chosen.before),
            onSave = { vm.setBefore(BedtimeBuzzSettings.BEFORE[it]); close() }, onDismiss = close,
        )
        "pattern" -> SegmentSheet(
            stringResource(R.string.you_bedtime_pattern), BuzzPattern.entries.map { choiceName(it.asChoice()) }, chosen.pattern.ordinal,
            onSave = { vm.setPattern(BuzzPattern.entries[it]); close() }, onDismiss = close,
        )
    }
}

/** The Bedtime row's value: "Usual, 23:09", "Usual" while there isn't one, or the time that was set. */
@Composable
@ReadOnlyComposable
private fun bedtimeValue(time: Int?, usual: Int?): String = when {
    time != null -> TimeOfDay.minutes(time)
    usual != null -> stringResource(R.string.you_bedtime_usual, TimeOfDay.minutes(usual))
    else -> stringResource(R.string.you_bedtime_usual_none)
}

/**
 * The bedtime to go by (HaloBedtimeSheet board): the usual one, which moves with the nights, or a time on two wheels.
 * [time] is the one set, null for the usual. Without a [usual] yet its side is dimmed.
 */
@Composable
internal fun BedtimeSheet(time: Int?, usual: Int?, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
    var own by rememberSaveable { mutableStateOf(time != null || usual == null) }
    val start = time ?: usual?.let { SleepHistory.clockMinutes((it / WHEEL_STEP.toFloat()).roundToInt() * WHEEL_STEP) } ?: WHEEL_START
    var picked by rememberSaveable { mutableIntStateOf(start) }
    HaloSheet(
        onDismiss, stringResource(R.string.you_bedtime_time),
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save),
                { onSave(if (own) picked else null) },
            )
        },
    ) {
        Box(Modifier.padding(vertical = Space.S8)) {
            GlowSegments(
                listOf(stringResource(R.string.you_bedtime_my_usual), stringResource(R.string.you_bedtime_set_time)),
                if (own) 1 else 0, { own = it == 1 }, dimmed = if (usual == null) 0 else -1,
            )
        }
        if (own) TimeWheels(picked, { picked = it })
        HaloNote(
            when {
                usual == null -> stringResource(R.string.you_bedtime_no_usual_note)
                own -> stringResource(R.string.you_bedtime_set_note, TimeOfDay.minutes(usual))
                else -> stringResource(R.string.you_bedtime_usual_note, TimeOfDay.minutes(usual))
            },
        )
    }
}
