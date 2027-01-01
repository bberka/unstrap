package org.openstrap.app.ui.alarms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.openstrap.app.R
import org.openstrap.app.data.settings.AppBuzz
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.ui.device.SheetClear
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.CardFill
import org.openstrap.app.ui.glow.ChoiceRow
import org.openstrap.app.ui.glow.HaloButton
import org.openstrap.app.ui.glow.HaloButtonSize
import org.openstrap.app.ui.glow.HaloCard
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.glow.NoteVariant
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.theme.Space

/** What a choice is called: a pattern's name as on Buzz pattern. */
@Composable
@ReadOnlyComposable
internal fun choiceName(choice: AppBuzz): String = stringResource(
    when (choice) {
        AppBuzz.SAME -> R.string.you_apps_same
        AppBuzz.SINGLE -> R.string.core_settings_buzz_single
        AppBuzz.DOUBLE -> R.string.core_settings_buzz_double
        AppBuzz.TRIPLE -> R.string.core_settings_buzz_triple
        AppBuzz.LONG -> R.string.core_settings_buzz_long
        AppBuzz.NONE -> R.string.you_apps_never
    },
)

/** The pattern's own choice, for its name. */
internal fun BuzzPattern.asChoice(): AppBuzz = when (this) {
    BuzzPattern.ONE_SHORT -> AppBuzz.SINGLE
    BuzzPattern.TWO_SHORT -> AppBuzz.DOUBLE
    BuzzPattern.THREE_SHORT -> AppBuzz.TRIPLE
    BuzzPattern.ONE_LONG -> AppBuzz.LONG
}

/** How one app buzzes, with Try it to feel the picked one before it's saved, and Remove to take the app off the list. */
@Composable
internal fun AppBuzzSheet(
    name: String,
    initial: AppBuzz,
    pattern: BuzzPattern,
    connected: Boolean,
    tryError: String?,
    onTry: (AppBuzz) -> Unit,
    onSave: (AppBuzz) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf(initial) }
    HaloSheet(
        onDismiss, name,
        action = {
            HaloButton(
                stringResource(R.string.you_apps_try), { onTry(picked) }, size = HaloButtonSize.Small, icon = AppIcons.Vibrate,
                enabled = connected && picked != AppBuzz.NONE,
            )
        },
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save), { onSave(picked) },
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.S8)) {
            HaloCard(fill = CardFill.Rows) {
                AppBuzz.entries.forEachIndexed { i, choice ->
                    ChoiceRow(
                        choiceName(choice), choice == picked, { picked = choice }, divider = i > 0,
                        line = if (choice == AppBuzz.SAME) choiceName(pattern.asChoice()) else null,
                    )
                }
            }
            if (!connected) HaloNote(stringResource(R.string.you_apps_try_offline), variant = NoteVariant.Footnote)
            if (tryError != null) HaloNote(tryError, color = MetricColors.warn)
        }
        SheetClear(stringResource(R.string.you_apps_remove), onRemove)
    }
}
