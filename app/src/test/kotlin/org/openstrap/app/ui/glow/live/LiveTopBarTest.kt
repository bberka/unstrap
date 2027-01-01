package org.openstrap.app.ui.glow.live

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.appWorkout
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The live top bar with the strap lost says what every other screen says, whole, on a 360 dp phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveTopBarTest {
    @get:Rule val rules = ComposeRules()

    @Test fun `the strap lost is a chip, whole, beside a long sport name`() {
        val now = System.currentTimeMillis() / 1000
        val r = WorkoutState.Recording(appWorkout(start = now - 600, end = null), maxHeartRate = 190)
        rules.compose.setContent {
            LiveFrame(
                r, Color.Green, connected = false, PaddingValues(), LiveControls({}, {}, {}, {}, {}, {}),
                title = "Outdoor cycling, intervals", status = listOf("GPS good" to Color.Green),
            ) {}
        }
        val chip = rules.compose.onNodeWithContentDescription("Strap lost").fetchSemanticsNode()
        val root = rules.compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("squeezed: ${chip.boundsInRoot}", chip.boundsInRoot.width >= with(rules.compose.density) { 20.dp.toPx() })
        assertTrue("past the screen's edge: ${chip.boundsInRoot}", chip.boundsInRoot.right <= root.right)
    }
}
