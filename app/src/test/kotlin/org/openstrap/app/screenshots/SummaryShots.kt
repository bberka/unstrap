package org.openstrap.app.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.openstrap.app.data.SportTypes
import org.openstrap.app.testing.SummaryWorkouts
import org.openstrap.app.testing.ZoneRule
import org.openstrap.app.ui.glow.GlowWorkoutSummaryScreen
import org.openstrap.app.ui.workout.PhoneSummary

/** Pins the summary's heart rate card (#94) on rowing, a treadmill run and padel. */
class SummaryShots : ScreenshotTest() {
    @get:Rule val zone = ZoneRule()

    private fun summary(name: String, s: PhoneSummary) = shoot("summary", name, grainy = true, prepare = ::awaitLight) {
        Box(Modifier.fillMaxWidth().height(914.dp)) {
            GlowWorkoutSummaryScreen(
                s, null, emptyList(), listOf(s.analysis), null, PaddingValues(),
                onDone = {}, onDelete = {}, onTrim = { _, _ -> }, onUndoTrim = {},
            )
        }
    }

    @Test fun rowing() = summary("summary_rowing", SummaryWorkouts.of(SportTypes.ROWING_MACHINE))

    @Test fun treadmill() = summary("summary_treadmill", SummaryWorkouts.of(SportTypes.TREADMILL, pausedFor = 20))

    @Test fun padel() = summary("summary_padel", SummaryWorkouts.of(PADEL, halves = true))

    private companion object {
        const val PADEL = 205
    }
}
