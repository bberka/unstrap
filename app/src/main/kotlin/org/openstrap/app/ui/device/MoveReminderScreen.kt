package org.openstrap.app.ui.device

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.MoveReminderSettings
import org.openstrap.app.data.settings.QuietHours
import org.openstrap.app.device.MoveReminderCopy
import org.openstrap.app.ui.alarms.quietHoursRowSummary
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.SwitchRow

/**
 * The Move reminder settings page, opened from the Strap page: master switch (off by default), interval picker
 * (30 min, 45 min, 1 hr, 2 hr, or custom), and whether to also buzz the strap.
 */
@Composable
fun MoveReminderScreen(
    state: MoveReminderSettings,
    quietHours: QuietHours,
    contentPadding: PaddingValues,
    onChange: (MoveReminderSettings) -> Unit,
    onQuietHours: () -> Unit,
    onBack: () -> Unit,
    onPreviewBuzz: (BuzzPattern) -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var intervalOpen by rememberSaveable { mutableStateOf(false) }
    var customOpen by rememberSaveable { mutableStateOf(false) }
    var patternOpen by rememberSaveable { mutableStateOf(false) }

    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.move_reminder_title), onBack) }
        item {
            PageGroup(footnote = stringResource(R.string.move_reminder_footnote)) {
                SwitchRow(
                    stringResource(R.string.move_reminder_switch),
                    null,
                    state.enabled,
                    { on -> onChange(state.copy(enabled = on)) },
                    divider = false,
                )
                if (state.enabled) {
                    NavRow(
                        stringResource(R.string.move_reminder_after),
                        MoveReminderCopy.duration(state.intervalMinutes),
                        onClick = { intervalOpen = true },
                    )
                    SwitchRow(
                        stringResource(R.string.move_reminder_buzz),
                        stringResource(R.string.move_reminder_buzz_note),
                        state.buzzStrap,
                        { on -> onChange(state.copy(buzzStrap = on)) },
                    )
                    if (state.buzzStrap) {
                        NavRow(
                            stringResource(R.string.you_phone_pattern),
                            state.buzzPattern.label,
                            onClick = { patternOpen = true },
                        )
                    }
                    NavRow(
                        stringResource(R.string.you_phone_quiet),
                        quietHoursRowSummary(quietHours),
                        onClick = onQuietHours,
                    )
                }
            }
        }
    }

    if (intervalOpen) {
        val presets = MoveReminderSettings.PRESETS
        val isCustom = state.intervalMinutes !in presets
        val customLabel = if (isCustom) {
            stringResource(R.string.move_reminder_custom_value, MoveReminderCopy.duration(state.intervalMinutes))
        } else {
            stringResource(R.string.move_reminder_custom)
        }
        val labels = presets.map { MoveReminderCopy.duration(it) } + customLabel
        val currentIndex = if (isCustom) presets.size else presets.indexOf(state.intervalMinutes)
        RadioSheet(
            title = stringResource(R.string.move_reminder_interval_sheet),
            options = labels,
            initial = currentIndex,
            onSave = { index ->
                intervalOpen = false
                if (index < presets.size) {
                    onChange(state.copy(intervalMinutes = presets[index]))
                } else {
                    customOpen = true
                }
            },
            onDismiss = { intervalOpen = false },
        )
    }

    if (customOpen) {
        StepperSheet(
            title = stringResource(R.string.move_reminder_custom_sheet),
            initial = state.intervalMinutes,
            range = MoveReminderSettings.RANGE,
            step = MoveReminderSettings.CUSTOM_STEP_MINUTES,
            format = { MoveReminderCopy.duration(it) },
            note = stringResource(R.string.move_reminder_custom_note),
            onSave = { minutes ->
                customOpen = false
                onChange(state.copy(intervalMinutes = minutes))
            },
            onDismiss = { customOpen = false },
        )
    }

    if (patternOpen) {
        SegmentSheet(
            stringResource(R.string.you_phone_pattern),
            BuzzPattern.entries.map { it.label },
            state.buzzPattern.ordinal,
            onSave = { index ->
                val chosen = BuzzPattern.entries[index]
                patternOpen = false
                onChange(state.copy(buzzPattern = chosen))
                onPreviewBuzz(chosen)
            },
            onDismiss = { patternOpen = false },
        )
    }
}
