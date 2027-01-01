// The sheet reads the workouts and root view models for its heart rate and sports, as inside AppRoot.
@file:Suppress("ViewModelForwarding", "ComposeViewModelForwarding")

package org.openstrap.app.ui.root

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import org.openstrap.app.AppContainer
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.glow.GlowStretchScreen
import org.openstrap.app.ui.glow.PickerSports
import org.openstrap.app.ui.glow.STRETCH_ROOM_S
import org.openstrap.app.ui.workout.WorkoutsViewModel

/** When the phone's saved workouts were, as recorded, which nothing else can be saved over. */
@Composable
internal fun takenTimes(workoutsVm: WorkoutsViewModel): FixedList<LongRange> {
    val workouts by workoutsVm.workouts.collectAsStateWithLifecycle()
    return remember(workouts) { FixedList(workouts.filter { it.fromPhone }.map { it.workout.start..(it.recordedEnd ?: it.end) }) }
}

/** The stretch the strap noticed, shown before it is saved as a workout, over everything. */
@Composable
internal fun SaveStretchHost(nav: AppNavState, container: AppContainer, workoutsVm: WorkoutsViewModel, rootVm: AppRootViewModel) {
    val s = nav.savingStretch ?: return
    Box(Modifier.fillMaxSize()) {
        val series by produceState<FixedList<Pair<Long, Int>>?>(null, s) {
            val from = s.first - STRETCH_ROOM_S
            val to = s.last + STRETCH_ROOM_S
            // Around midnight that is two days' heart rate.
            val days = listOf(from, to).map { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }.distinct()
            value = FixedList(days.flatMap { workoutsVm.dayMinuteHeartRate(it) }.filter { it.first in from until to })
        }
        val maxHr by workoutsVm.maxHeartRate.collectAsStateWithLifecycle()
        val (recent, sides) = pickerSports(workoutsVm, rootVm)
        // The stretch as it was offered, whatever the handles say, so what they leave out isn't offered after.
        val answered = { container.workout.dismissSuggestion(s.first, s.last) }
        GlowStretchScreen(
            s, series, maxHr ?: FALLBACK_MAX_HR, takenTimes(workoutsVm), WindowInsets.navigationBars.asPaddingValues(),
            onSave = { from, to, sport ->
                container.workout.saveFromHistory(from, to, sport)
                if (from != s.first || to != s.last) answered()
                nav.setSavingStretch(null)
            },
            onNotWorkout = {
                answered()
                nav.setSavingStretch(null)
            },
            onBack = { nav.setSavingStretch(null) },
            sports = PickerSports(recent, sides),
        )
    }
}
