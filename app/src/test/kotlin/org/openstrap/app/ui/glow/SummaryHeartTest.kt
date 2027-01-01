package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.openstrap.app.data.SportTypes
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.SummaryWorkouts
import org.openstrap.app.testing.ZoneRule
import org.openstrap.app.ui.workout.PhoneSummary
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Treadmill, rowing and games show their heart rate on the one card, alike after the workout and on its own page (#94). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SummaryHeartTest {
    private val compose = ComposeRules()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(ZoneRule()).around(compose)

    private val shown = mutableStateOf<PhoneSummary?>(null)
    private val past = mutableStateOf(false)

    private fun start(first: PhoneSummary) {
        shown.value = first
        compose.compose.setContent {
            val s = shown.value ?: return@setContent
            if (past.value) GlowWorkoutDetailScreen(
                s.analysis, s, listOf(s.analysis), null, PaddingValues(), onBack = {}, onDelete = {},
            ) else GlowWorkoutSummaryScreen(
                s, null, emptyList(), listOf(s.analysis), null, PaddingValues(),
                onDone = {}, onDelete = {}, onTrim = { _, _ -> }, onUndoTrim = {},
            )
        }
    }

    /** How many places show [text]. A lit card keeps a second, unplaced copy of its content, which doesn't count. */
    private fun count(text: String) =
        compose.compose.onAllNodesWithText(text).fetchSemanticsNodes().count { it.boundsInRoot.height > 0f }

    /** Checks there is one heart rate card and no zone list, and reads back each zone's time on it. */
    private fun card(): List<String> {
        compose.compose.waitForIdle()
        val zones = (1..5).flatMap { z ->
            compose.compose.onAllNodes(hasContentDescription("Zone $z, ", substring = true)).fetchSemanticsNodes()
                .map { it.config.toString().substringAfter("Zone $z, ").substringBefore("]") }
        }
        assertEquals(1, count("Heart rate"))
        assertEquals(0, count("Time in zones"))
        assertEquals(0, count("Avg bpm"))
        return zones
    }

    private fun same(first: PhoneSummary) {
        start(first)
        val after = card()
        assertEquals(5, after.size)
        past.value = true
        assertEquals(after, card())
    }

    @Test fun rowing() = same(SummaryWorkouts.of(SportTypes.ROWING_MACHINE))

    @Test fun `a paused treadmill run`() {
        same(SummaryWorkouts.of(SportTypes.TREADMILL, pausedFor = 20))
    }

    @Test fun `a trimmed game`() = same(SummaryWorkouts.of(PADEL, keptFor = 1_200, halves = true))

    @Test fun `no heart rate leaves the card out of the summary`() {
        start(SummaryWorkouts.of(SportTypes.ROWING_MACHINE, heart = false))
        compose.compose.waitForIdle()
        compose.compose.onNodeWithText("Heart rate").assertDoesNotExist()
    }

    private companion object {
        const val PADEL = 205
    }
}
