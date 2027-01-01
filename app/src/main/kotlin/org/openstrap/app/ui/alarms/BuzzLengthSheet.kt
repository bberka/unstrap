package org.openstrap.app.ui.alarms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import org.openstrap.app.R
import org.openstrap.app.data.settings.CallBuzzLength
import org.openstrap.app.ui.glow.ButtonPair
import org.openstrap.app.ui.glow.GlowSegments
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloSheet
import org.openstrap.app.ui.theme.Space

/** Two digits wide in the number's own size, so they fit with large text. */
private val SecondsWheelWidth = 62.sp

/**
 * How long the strap buzzes for a call (HaloBuzzLengthSheet and HaloBuzzLengthUntil boards): a number of seconds on a
 * wheel, or until it's answered, with what that does under it. The seconds stay put while the other side is looked at.
 */
@Composable
internal fun BuzzLengthSheet(length: CallBuzzLength, onSave: (CallBuzzLength) -> Unit, onDismiss: () -> Unit) {
    var until by rememberSaveable { mutableStateOf(length.seconds == null) }
    var seconds by rememberSaveable { mutableIntStateOf(length.seconds ?: CallBuzzLength.DEFAULT_SECONDS) }
    HaloSheet(
        onDismiss, stringResource(R.string.you_phone_call_length),
        footer = {
            ButtonPair(
                stringResource(R.string.you_action_cancel), onDismiss, stringResource(R.string.you_action_save),
                { onSave(if (until) CallBuzzLength.UNTIL_ANSWERED else CallBuzzLength(seconds)) },
            )
        },
    ) {
        Box(Modifier.padding(vertical = Space.S8)) {
            GlowSegments(
                listOf(stringResource(R.string.you_phone_call_length_set), stringResource(R.string.core_settings_call_until_answered)),
                if (until) 1 else 0, { until = it == 1 },
            )
        }
        if (until) {
            HaloNote(stringResource(R.string.you_phone_call_length_until_note, CallBuzzLength.LIMIT_SECONDS))
        } else {
            val name = stringResource(R.string.you_phone_call_length_wheel)
            NumberWheels(stringResource(R.string.you_unit_s)) {
                val width = with(LocalDensity.current) { SecondsWheelWidth.toDp() }
                Wheel(
                    CallBuzzLength.SECONDS.toList(), seconds, { seconds = it }, { it.toString() },
                    Modifier.width(width).semantics { contentDescription = name }, Alignment.End,
                )
            }
            HaloNote(stringResource(R.string.you_phone_call_length_set_note, seconds))
        }
    }
}
