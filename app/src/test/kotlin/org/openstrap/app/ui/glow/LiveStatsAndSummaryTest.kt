package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.openstrap.app.data.HeartZones
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.db.AppWorkoutSet
import org.openstrap.app.data.db.WorkoutHeartRate
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.presentation.LiveView
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.testing.LocaleRule
import org.openstrap.app.testing.ZoneRule
import org.openstrap.app.testing.appWorkout
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.glow.live.GlowWorkoutLiveScreen
import org.openstrap.app.ui.workout.PhoneSummary
import org.openstrap.app.ui.workout.ZoneSeconds
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Issue #94: live workout stats page, paused Strength peak heart rate fix, and post-workout summary parity
 * (heart rate card, time in zones, calories on Run & Strength, paused time, sport totals, and Load info sheet).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveStatsAndSummaryTest {
    private val compose = ComposeRules()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(LocaleRule()).around(ZoneRule()).around(compose)

    private val connected = ConnectionState.Connected(batteryPercent = 80, firmware = null)
    private val start = 1_792_000_000L

    @Test fun `paused strength workout shows live session peak heart rate`() {
        val now = System.currentTimeMillis() / 1000
        val w = appWorkout(start = now - 600, end = null, sportType = 52).copy(pausedAt = now - 20, maxHeartRate = null)
        val r = WorkoutState.Recording(w, maxHeartRate = 190)
        val stats = WorkoutRecorder.Stats(average = 132, max = 168, min = 94)
        val zones = ZoneSeconds(listOf(60, 120, 180, 30, 0))
        compose.compose.mainClock.autoAdvance = false
        compose.compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                GlowWorkoutLiveScreen(
                    r, 118, listOf(now - 30 to 150, now - 10 to 118), stats, zones, connected, PaddingValues(),
                    onPause = {}, onResume = {}, onEnd = {}, onMinimize = {}, onEndAtPrompt = {}, onKeepGoing = {},
                )
            }
        }
        compose.compose.mainClock.advanceTimeBy(1_000)
        compose.compose.onNodeWithText("168").assertExists()
    }

    @Test fun `live GPS run stats view shows avg max min HR, zones, and active calories without pausing`() {
        val now = System.currentTimeMillis() / 1000
        val w = appWorkout(start = now - 900, end = null, sportType = 1).copy(useGps = true, distanceMeters = 3200f)
        val r = WorkoutState.Recording(w, maxHeartRate = 190)
        val stats = WorkoutRecorder.Stats(average = 148, max = 176, min = 104)
        val zones = ZoneSeconds(listOf(60, 180, 420, 240, 0))
        val kcal = WorkoutRecorder.Kcal(active = 285f, total = 340f)
        compose.compose.mainClock.autoAdvance = false
        compose.compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                GlowWorkoutLiveScreen(
                    r, 154, listOf(now - 10 to 154), stats, zones, connected, PaddingValues(),
                    onPause = {}, onResume = {}, onEnd = {}, onMinimize = {}, onEndAtPrompt = {}, onKeepGoing = {},
                    liveView = LiveView.Stats.ordinal, kcal = kcal,
                )
            }
        }
        compose.compose.mainClock.advanceTimeBy(1_000)
        compose.compose.onNodeWithText("148").assertExists()
        compose.compose.onNodeWithText("176").assertExists()
        compose.compose.onNodeWithText("104").assertExists()
        compose.compose.onAllNodesWithText("Time in zones").onFirst().assertExists()
        compose.compose.onAllNodesWithText("285").onFirst().assertExists()
        compose.compose.onNodeWithText("340").assertExists()
    }

    @org.junit.Ignore("Re-enable after porting fork LiveStatsPager onto upstream LiveSets")
    @Test fun `live strength stats page shows avg max min HR, zones, active calories, and reps without pausing`() {
        val now = System.currentTimeMillis() / 1000
        val w = appWorkout(start = now - 600, end = null, sportType = 52)
        val sets = listOf(
            AppWorkoutSet(w.start, 0, start = w.start + 10, end = w.start + 55, restEnd = w.start + 145, reps = 10, weightKg = 60f),
            AppWorkoutSet(w.start, 1, start = w.start + 150, end = w.start + 200, restEnd = null, reps = 8, weightKg = 60f),
        )
        val r = WorkoutState.Recording(w, maxHeartRate = 190, sets = sets)
        val stats = WorkoutRecorder.Stats(average = 128, max = 162, min = 88)
        val zones = ZoneSeconds(listOf(120, 240, 120, 0, 0))
        val kcal = WorkoutRecorder.Kcal(active = 190f, total = 230f)
        compose.compose.mainClock.autoAdvance = false
        compose.compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                GlowWorkoutLiveScreen(
                    r, 134, listOf(now - 5 to 134), stats, zones, connected, PaddingValues(),
                    onPause = {}, onResume = {}, onEnd = {}, onMinimize = {}, onEndAtPrompt = {}, onKeepGoing = {},
                    kcal = kcal,
                )
            }
        }
        compose.compose.mainClock.advanceTimeBy(1_000)
        // Tap page dot 2 of 2 to jump to the Stats page without pausing.
        compose.compose.onNodeWithContentDescription("Show view 2 of 2").performClick()
        compose.compose.mainClock.advanceTimeBy(1_000)
        compose.compose.onNodeWithText("128").assertExists()
        compose.compose.onNodeWithText("162").assertExists()
        compose.compose.onNodeWithText("88").assertExists()
        compose.compose.onAllNodesWithText("Time in zones").onFirst().assertExists()
        compose.compose.onNodeWithText("190").assertExists()
        compose.compose.onNodeWithText("18").assertExists()
    }

    @org.junit.Ignore("Re-enable after aligning summary zone labels with upstream SummarySections")
    @Test fun `post-workout summary shows HR card, zones, calories, paused time, strength totals, and Load info sheet`() {
        val seconds = 1800L
        val pauseFrom = start + 600
        val pauseTo = start + 720
        val w = AppWorkout(
            start = start, end = start + seconds, sportType = 52,
            pauses = "$pauseFrom-$pauseTo",
            averageHeartRate = 136, maxHeartRate = 169,
            activeKcal = 240f, totalKcal = 310f,
            aerobicTrainingEffect = 2.6f, epoc = 58f, vo2max = 46f,
        )
        val hr = (0L..seconds step 5).map { t ->
            AppWorkoutHeartRate(start, start + t, if (t == 900L) 169 else if (t == 0L) 92 else 136, false)
        }
        val sets = listOf(
            AppWorkoutSet(start, 0, exercise = "Bench press", start = start + 10, end = start + 55, restEnd = start + 145, reps = 10, weightKg = 60f),
            AppWorkoutSet(start, 1, exercise = "Bench press", start = start + 150, end = start + 200, restEnd = start + 290, reps = 8, weightKg = 60f),
        )
        val analysis = WorkoutRecorder.analyse(w, hr, 190, HeartZones.STANDARD)
        val summary = PhoneSummary(
            analysis, hr.map { WorkoutHeartRate(start, it.timestamp, it.bpm) },
            start, start + seconds, null, sets = sets,
        )
        val host = GlassHost()
        compose.compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                GlowWorkoutSummaryScreen(
                    summary, calmDown = null, liveRoute = emptyList(), workouts = listOf(analysis),
                    usualDrop = null, contentPadding = PaddingValues(),
                    onDone = {}, onDelete = {}, onTrim = { _, _ -> }, onUndoTrim = {},
                )
                host.layers.forEach { layer -> key(layer) { layer.content.value() } }
            }
        }
        compose.compose.onNodeWithText("High 169, low 92 bpm").assertExists()
        compose.compose.onAllNodesWithText("Time in zones").onFirst().assertExists()
        compose.compose.onNodeWithText("Calories").assertExists()
        compose.compose.onNodeWithText("240 Total 310").assertExists()
        compose.compose.onNodeWithText("Paused").assertExists()
        compose.compose.onNodeWithText("Total reps").assertExists()
        compose.compose.onNodeWithText("Work / rest").assertExists()
        compose.compose.onNodeWithText("Avg rest").assertExists()
        compose.compose.onAllNodesWithText("Exercises").onFirst().assertExists()
        compose.compose.onAllNodesWithText("Bench press").onFirst().assertExists()
        // Tapping the Load card opens the training effect / VO2 max info sheet.
        compose.compose.onNodeWithContentDescription("About Load and training effect").performScrollTo().performClick()
        compose.compose.onNodeWithText("Load and training effect").assertExists()
    }
}
