package org.openstrap.app.ui.alarms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import org.openstrap.app.R
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.i18n.Strings
import org.openstrap.app.ui.glow.BannerKind
import org.openstrap.app.ui.glow.HaloBanner
import org.openstrap.app.ui.glow.HaloCard
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.SwitchRow
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.protocol.services.MoveReminder

/** The Strap page's value for the move reminder: "Off", or "On, 08:00 to 21:00". */
internal fun moveReminderSummary(r: MoveReminder, strings: Strings = Strings.app): String =
    if (r.on) strings.format(R.string.you_move_summary, quietClock(r.from), quietClock(r.to)) else strings.get(R.string.you_value_off)

/** The four times of the reminder, each with its sheet's title and note, and how a new one goes in. */
private enum class MoveTime(val title: Int, val note: Int) {
    From(R.string.you_move_from_title, R.string.you_move_hours_note),
    To(R.string.you_move_to_title, R.string.you_move_hours_note),
    BreakFrom(R.string.you_move_break_from_title, R.string.you_move_break_note),
    BreakTo(R.string.you_move_break_to_title, R.string.you_move_break_note);

    fun of(r: MoveReminder): Int = when (this) {
        From -> r.from
        To -> r.to
        BreakFrom -> r.midday?.from ?: 0
        BreakTo -> r.midday?.to ?: 0
    }

    fun set(r: MoveReminder, minutes: Int): MoveReminder = when (this) {
        From -> r.copy(from = minutes)
        To -> r.copy(to = minutes)
        BreakFrom -> r.copy(midday = r.midday?.copy(from = minutes))
        BreakTo -> r.copy(midday = r.midday?.copy(to = minutes))
    }
}

/** The move reminder page, read from the strap afresh as it opens. */
@Composable
internal fun MoveReminderPage(
    alarms: AlarmsViewModel, connection: StateFlow<ConnectionState>, contentPadding: PaddingValues, onBack: () -> Unit,
) {
    val state by alarms.state.collectAsStateWithLifecycle()
    val link by connection.collectAsStateWithLifecycle()
    val connected = link is ConnectionState.Connected
    // As it opens, and as the strap comes back: a page Android brought back opens before the strap has connected.
    DisposableEffect(alarms, connected) {
        if (connected || alarms.state.value.health == null) alarms.refresh()
        onDispose {}
    }
    MoveReminderScreen(
        state, connected, contentPadding,
        onChange = { alarms.updateMoveReminder(it) }, onRetry = alarms::refresh, onBack = onBack,
    )
}

/**
 * The strap's move reminder (board HaloMoveReminder): the switch with its hours, then the midday break with its own.
 * With the switch off the rows under it are hidden, and the strap keeps their values. What shows is what the strap
 * reports, and without a connection it can't be changed.
 */
@Composable
internal fun MoveReminderScreen(
    state: AlarmsUiState, connected: Boolean, contentPadding: PaddingValues,
    onChange: ((MoveReminder) -> MoveReminder) -> Unit, onRetry: () -> Unit, onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var picking by rememberSaveable { mutableStateOf<MoveTime?>(null) }
    val reminder = state.health?.let(MoveReminder::of)
    val enabled = connected && !state.busy
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_strap_row_move), onBack) }
        if (reminder == null) {
            if (state.busy) item { HaloCard { HaloNote(stringResource(R.string.you_alarms_reading)) } }
            else state.healthError?.let { item {
                HaloBanner(BannerKind.Warn, it, action = stringResource(R.string.you_alarms_try_again), onAction = onRetry)
            } }
            return@HaloPageList
        }
        item {
            PageGroup(footnote = stringResource(R.string.you_move_footnote)) {
                SwitchRow(
                    stringResource(R.string.you_strap_row_move), stringResource(R.string.you_move_note), reminder.on,
                    { on -> onChange { it.copy(on = on) } }, divider = false, enabled = enabled,
                )
                if (reminder.on) {
                    NavRow(
                        stringResource(R.string.you_move_from), quietClock(reminder.from), { picking = MoveTime.From },
                        enabled = enabled,
                    )
                    NavRow(
                        stringResource(R.string.you_move_to), quietClock(reminder.to), { picking = MoveTime.To },
                        enabled = enabled,
                    )
                }
            }
        }
        val midday = reminder.midday
        if (reminder.on && midday != null) item {
            PageGroup(heading = stringResource(R.string.you_move_break)) {
                SwitchRow(
                    stringResource(R.string.you_move_midday), stringResource(R.string.you_move_break_note), midday.on,
                    { on -> onChange { it.copy(midday = it.midday?.copy(on = on)) } }, divider = false, enabled = enabled,
                )
                if (midday.on) {
                    NavRow(
                        stringResource(R.string.you_move_from), quietClock(midday.from), { picking = MoveTime.BreakFrom },
                        enabled = enabled,
                    )
                    NavRow(
                        stringResource(R.string.you_move_to), quietClock(midday.to), { picking = MoveTime.BreakTo },
                        enabled = enabled,
                    )
                }
            }
        }
        state.error?.let { item { HaloNote(it, color = MetricColors.warn) } }
    }
    val time = picking
    if (time != null && reminder != null) QuietTimeSheet(
        stringResource(time.title), time.of(reminder), note = stringResource(time.note),
        onSave = { m -> picking = null; onChange { time.set(it, m) } }, onDismiss = { picking = null },
    )
}
