package org.openstrap.app.ui.glow.live

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.appWorkout
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A paused strength workout shows the peak so far, which its own row only gets when it ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp")
class PausedStrengthTest {
    @get:Rule val rules = ComposeRules()

    @Test fun `the peak so far shows`() {
        val now = System.currentTimeMillis() / 1000
        val r = WorkoutState.Recording(appWorkout(start = now - 600, end = null, sportType = 50).copy(pausedAt = now - 30), maxHeartRate = 190)
        rules.compose.setContent {
            LiveStrengthScreen(
                r, 120, (0 until 300).map { now - 330 + it to 120 }, 173, ConnectionState.Connected(80, null), PaddingValues(),
                LiveControls({}, {}, {}, {}, {}, {}), emptyList(), {}, {}, {}, {}, { _, _, _, _ -> },
            )
        }
        rules.compose.onNodeWithText("173").assertExists()
    }
}
