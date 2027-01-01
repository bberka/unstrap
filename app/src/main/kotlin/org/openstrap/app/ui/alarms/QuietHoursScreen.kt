package org.openstrap.app.ui.alarms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R
import org.openstrap.app.data.settings.QuietHours
import org.openstrap.app.i18n.Strings
import org.openstrap.app.presentation.Ranges
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.SwitchRow

/** Short value for a Quiet hours navigation row: "Off" or "22:00 to 07:00". */
fun quietHoursRowSummary(q: QuietHours, strings: Strings = Strings.app): String =
    if (!q.on || q.from == q.to) {
        strings.get(R.string.you_value_off)
    } else {
        Ranges.of(quietClock(q.from), quietClock(q.to))
    }

/**
 * Dedicated Quiet hours page, opened from the Strap page, Phone alerts, or Move reminder.
 * Applies to phone notification buzzes, move reminders, and (optionally) incoming call buzzes.
 */
@Composable
fun QuietHoursScreen(
    quiet: QuietHours,
    callsOn: Boolean,
    contentPadding: PaddingValues,
    onUpdate: ((QuietHours) -> QuietHours) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    // Which end of the quiet hours is being picked: true for From, false for To.
    var pickingFrom by rememberSaveable { mutableStateOf<Boolean?>(null) }

    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_phone_quiet), onBack) }
        item {
            PageGroup(footnote = stringResource(R.string.quiet_hours_footnote)) {
                SwitchRow(
                    stringResource(R.string.you_phone_quiet),
                    if (quiet.on && quiet.from == quiet.to) quietHoursSummary(quiet, callsOn) else null,
                    quiet.on,
                    { on -> onUpdate { it.copy(on = on) } },
                    divider = false,
                )
                if (quiet.on) {
                    NavRow(
                        stringResource(R.string.you_phone_quiet_from),
                        quietClock(quiet.from),
                        onClick = { pickingFrom = true },
                    )
                    NavRow(
                        stringResource(R.string.you_phone_quiet_to),
                        quietClock(quiet.to),
                        onClick = { pickingFrom = false },
                    )
                    if (callsOn) {
                        SwitchRow(
                            stringResource(R.string.you_phone_quiet_calls),
                            stringResource(R.string.you_phone_quiet_calls_note),
                            quiet.calls,
                            { on -> onUpdate { it.copy(calls = on) } },
                        )
                    }
                }
            }
        }
    }

    pickingFrom?.let { from ->
        QuietTimeSheet(
            stringResource(if (from) R.string.you_phone_quiet_from_title else R.string.you_phone_quiet_until_title),
            if (from) quiet.from else quiet.to,
            note = quietHoursSummary(quiet, callsOn),
            onSave = { m ->
                pickingFrom = null
                onUpdate { if (from) it.copy(from = m) else it.copy(to = m) }
            },
            onDismiss = { pickingFrom = null },
        )
    }
}

/** One end of the quiet hours on two wheels (HaloQuietHoursSheet board), then Cancel and Save. */
@Composable
internal fun QuietTimeSheet(title: String, minutes: Int, note: String, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableIntStateOf(minutes) }
    HaloSheet(
        onDismiss, title,
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save), { onSave(picked) },
            )
        },
    ) {
        TimeWheels(minutes, { picked = it })
        HaloNote(note)
    }
}
