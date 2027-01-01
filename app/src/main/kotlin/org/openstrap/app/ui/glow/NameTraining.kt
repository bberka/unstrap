package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import org.openstrap.app.R
import org.openstrap.app.data.WorkoutAnalysis
import org.openstrap.app.data.Workouts
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.theme.Space

/*
 * Naming a free training (boards HaloNamedTraining, HaloNameTrainingSheet): a pencil by its title on its summary and
 * its page, and the sheet it opens.
 */

/** How many names used before the sheet offers. */
private const val NAMES_OFFERED = 6

/** The names given to [workouts], last used first, each once, without [current]. */
internal fun namesUsed(workouts: List<WorkoutAnalysis>, current: String?): List<String> =
    workouts.sortedByDescending { it.workout.start }.mapNotNull { it.name }.distinctBy { it.lowercase() }
        .filterNot { it.equals(current, ignoreCase = true) }.take(NAMES_OFFERED)

/** A named training's line under its title: what it was, then [day]: "Free training, Sat 7 Nov". */
@Composable
@ReadOnlyComposable
internal fun namedSubtitle(a: WorkoutAnalysis, day: String): String =
    stringResource(R.string.glow_name_subtitle, Workouts.sportName(a.workout.sportType), day)

/** The sheet that names [a]: the name, the names of [workouts] to pick from, and what an empty one does. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NameTrainingSheet(
    a: WorkoutAnalysis, workouts: FixedList<WorkoutAnalysis>, onSave: (String) -> Unit, onDismiss: () -> Unit,
) {
    var typed by rememberSaveable(a.workout.start) { mutableStateOf(a.name.orEmpty()) }
    val used = remember(workouts, a.name) { namesUsed(workouts, a.name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // After the field's first frame, so it is there to take the focus.
        withFrameNanos { }
        focus.requestFocus()
    }
    HaloSheet(
        onDismiss, stringResource(R.string.glow_name_title),
        footer = {
            ButtonPair(
                stringResource(R.string.glow_cancel), onDismiss, stringResource(R.string.glow_save),
                { onSave(typed); onDismiss() },
            )
        },
    ) {
        PageField(
            typed, { typed = it.take(AppWorkout.NAME_LENGTH) }, null, Modifier.focusRequester(focus),
            placeholder = Workouts.sportName(a.workout.sportType),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        )
        if (used.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(Space.S8)) {
            HaloNote(stringResource(R.string.glow_name_used))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S8), verticalArrangement = Arrangement.spacedBy(Space.S8)) {
                used.forEach { name -> HaloChip(name, { typed = name }) }
            }
        }
        HaloNote(stringResource(R.string.glow_name_empty, Workouts.sportName(a.workout.sportType)))
    }
}
