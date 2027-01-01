package org.openstrap.app.ui.glow.live

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.AppWorkoutRound
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.appWorkout
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.workout.ZoneSeconds
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the live heart block says with a heart rate and without one, and what the HIIT line shades. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveHeartStatesTest {
    @get:Rule val rules = ComposeRules()

    private val connected = ConnectionState.Connected(batteryPercent = 80, firmware = null)
    private val now = System.currentTimeMillis() / 1000
    private val start = now - 600
    private val readings = (0 until 300).map { now - 300 + it to 140 }
    private val treadmill = WorkoutState.Recording(appWorkout(start = start, end = null, sportType = 2, target = "z:1-2"), 186)

    private fun show(bpm: Int?, connection: ConnectionState = connected, r: WorkoutState.Recording = treadmill) {
        rules.compose.mainClock.autoAdvance = false
        rules.compose.setContent {
            GlowWorkoutLiveScreen(
                r, bpm, readings, null, ZoneSeconds(listOf(0, 0, 640, 0, 0)), connection, PaddingValues(),
                {}, {}, {}, {}, {}, {}, heartLine = FixedList(readings),
            )
        }
        rules.compose.mainClock.advanceTimeBy(1_000)
    }

    private fun says(text: String, times: Int = 1) =
        rules.compose.onAllNodesWithText(text, substring = true).assertCountEquals(times)

    @Test fun `with a heart rate, the zone and the time in it`() {
        show(142)
        says("10:40 in zone 3")
        says("76% of max")
        says("The strap buzzes if you drift")
        says("Still recording", 0)
    }

    @Test fun `linked with nothing read`() {
        show(null)
        says("No reading")
        says("Still recording")
        says("Wear the strap a little tighter")
        says("No buzzes until it reads again")
        says("in zone", 0)
        rules.compose.onAllNodesWithContentDescription("Strap lost").assertCountEquals(0)
    }

    @Test fun `a game keeps its period without a reading`() {
        val game = appWorkout(start = start, end = null, sportType = 216).copy(structure = "p:2x1800/600")
        show(null, r = WorkoutState.Recording(game, 186, rounds = listOf(AppWorkoutRound(start, 0, start))))
        says("1st half, ")
        says("No reading")
    }

    @Test fun `with the strap lost, nothing old stays and it is said once per place`() {
        // The last bpm is still handed in: it must not show.
        show(142, ConnectionState.Disconnected)
        says("142", 0)
        says("Strap lost", 2)
        says("Still recording")
        says("Waiting for the strap", 0)
        rules.compose.onAllNodesWithContentDescription("Strap lost").assertCountEquals(1)
    }

    @Test fun `the card keeps its height without a reading`() {
        var bpm: Int? = 142
        val state = androidx.compose.runtime.mutableStateOf(bpm)
        rules.compose.mainClock.autoAdvance = false
        rules.compose.setContent {
            GlowWorkoutLiveScreen(
                treadmill, state.value, readings, null, ZoneSeconds(listOf(0, 0, 640, 0, 0)), connected, PaddingValues(),
                {}, {}, {}, {}, {}, {}, heartLine = FixedList(readings),
            )
        }
        rules.compose.mainClock.advanceTimeBy(1_000)
        fun labelTop() = rules.compose.onNodeWithText("Start").getUnclippedBoundsInRoot().top
        val before = labelTop()
        bpm = null
        state.value = bpm
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        rules.compose.mainClock.advanceTimeBy(1_000)
        says("No reading")
        assertEquals(before.value, labelTop().value, 1f)
    }

    @Test fun `the work periods are shaded as far as the line reaches`() {
        val rounds = listOf(
            AppWorkoutRound(0, 0, 0, workEnd = 20, restEnd = 30),
            AppWorkoutRound(0, 1, 30, workEnd = 50, restEnd = 60),
            AppWorkoutRound(0, 2, 60),
        )
        assertEquals(listOf(10L to 20L, 30L to 50L, 60L to 70L), workSpans(rounds, 10, 70))
        assertEquals(emptyList<Pair<Long, Long>>(), workSpans(rounds, 20, 30))
    }
}
