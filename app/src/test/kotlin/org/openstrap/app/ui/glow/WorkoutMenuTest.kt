package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.openstrap.app.data.SportTypes
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.SummaryWorkouts
import org.openstrap.app.testing.ZoneRule
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The three dots in a workout's header: Trim start and end, then Delete workout, which asks before it deletes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkoutMenuTest {
    private val compose = ComposeRules()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(ZoneRule()).around(compose)

    private val ui get() = compose.compose
    private val workout = SummaryWorkouts.of(SportTypes.ROWING_MACHINE)
    private var deleted = 0

    private fun show(content: @Composable () -> Unit) {
        val host = GlassHost()
        ui.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                content()
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
    }

    private fun deleteAsksFirst() {
        ui.onNodeWithText("Delete workout").assertDoesNotExist()
        ui.onNodeWithContentDescription("More options").performClick()
        ui.onNodeWithText("Delete workout").performClick()
        ui.onNodeWithText("Delete this workout?").assertExists()
        assertEquals(0, deleted)
        ui.onNodeWithText("Delete").performClick()
        assertEquals(1, deleted)
    }

    @Test fun `the summary trims and deletes from the menu`() {
        show {
            GlowWorkoutSummaryScreen(
                workout, null, emptyList(), listOf(workout.analysis), null, PaddingValues(),
                onDone = {}, onDelete = { deleted++ }, onTrim = { _, _ -> }, onUndoTrim = {},
            )
        }
        ui.onNodeWithContentDescription("More options").performClick()
        ui.onNodeWithText("Trim start and end").performClick()
        ui.onNodeWithText("Cancel").performClick()
        deleteAsksFirst()
    }

    @Test fun `a past phone workout has Share beside the menu`() {
        show {
            GlowWorkoutDetailScreen(
                workout.analysis, workout, listOf(workout.analysis), null, PaddingValues(), onBack = {}, onDelete = { deleted++ },
            )
        }
        ui.onNodeWithContentDescription("Share").assertIsDisplayed()
        deleteAsksFirst()
    }

    @Test fun `a strap workout has only Delete`() {
        val strap = workout.analysis.copy(fromPhone = false)
        show { GlowWorkoutDetailScreen(strap, null, listOf(strap), null, PaddingValues(), onBack = {}, onDelete = { deleted++ }) }
        ui.onNodeWithContentDescription("More options").performClick()
        ui.onNodeWithText("Trim start and end").assertDoesNotExist()
        ui.onNodeWithText("Delete workout").performClick()
        ui.onNodeWithText("Delete").performClick()
        assertEquals(1, deleted)
    }
}
