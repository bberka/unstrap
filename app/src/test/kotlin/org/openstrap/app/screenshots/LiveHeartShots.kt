package org.openstrap.app.screenshots

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.test.core.app.ApplicationProvider
import org.junit.Before
import org.junit.Test
import org.openstrap.app.data.HeartTrace
import org.openstrap.app.data.Route
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.db.AppWorkoutRound
import org.openstrap.app.data.db.AppWorkoutSet
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.testing.appWorkout
import org.openstrap.app.ui.components.FixedList
import org.openstrap.app.ui.glow.live.GlowWorkoutLiveScreen
import org.openstrap.app.ui.glow.live.LocalLiveClock
import org.openstrap.app.ui.workout.ZoneSeconds
import org.robolectric.annotation.Config

/**
 * The live screens with their heart rate, one picture per sport group and per state without a reading, after the boards
 * HaloLiveRunA and its family: the boards' numbers, at their size, with the clock held still.
 */
@Config(sdk = [35], qualifiers = "w390dp-h844dp-xxhdpi")
class LiveHeartShots : ScreenshotTest() {
    private val connected = ConnectionState.Connected(batteryPercent = 71, firmware = null)

    /** Animations off, so the hero's core rests where it is instead of beating with the heart rate. */
    @Before fun stillGlow() {
        android.provider.Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f,
        )
    }

    @Test fun run() = run("live_run", connected, 156)

    /** A short phone: the chart and then the splits leave whole, never the bpm. */
    @Config(sdk = [35], qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun runShort() = run("live_run_short", connected, 156)

    @Config(sdk = [35], qualifiers = "w360dp-h640dp-xxhdpi")
    @Test fun strengthShort() = strength("live_strength_short", done = 2)

    @Config(sdk = [35], qualifiers = "w360dp-h720dp-xxhdpi")
    @Test fun treadmillShort() = indoor("live_treadmill_short", 2, 142, steps = true)

    @Test fun runStrapLost() = run("live_run_strap_lost", ConnectionState.Disconnected, null)

    @Test fun treadmill() = indoor("live_treadmill", 2, 142, steps = true)

    @Test fun treadmillNoReading() = indoor("live_treadmill_no_reading", 2, null, steps = true)

    @Test fun rowing() = indoor("live_rowing", 23, 142, steps = false)

    @Test fun strength() = strength("live_strength", done = 2)

    @Test fun strengthFourSets() = strength("live_strength_4_sets", done = 4)

    @Test fun hiit() {
        val start = NOW - 126
        val rounds = (0..4).map { i ->
            val from = start + i * 30
            val over = i < 4
            AppWorkoutRound(start, i, from, workEnd = if (over) from + 20 else null, restEnd = if (over) from + 30 else null)
        }
        val r = WorkoutState.Recording(
            appWorkout(start = start, end = null, sportType = 49).copy(structure = "t:20/10x8"), MAX_HR, rounds = rounds,
        )
        // Up in each round, down a little in each rest.
        val readings = readings(start) { t -> 140 + (t - start).toInt() * 26 / 126 + if ((t - start) % 30 < 20) 0 else -5 }
        screen("live_hiit", r, 166, readings, ZoneSeconds(listOf(10, 20, 30, 66, 0)), WorkoutRecorder.Stats(149, 168, 140))
    }

    @Test fun padel() {
        val start = NOW - 2052
        val r = WorkoutState.Recording(
            appWorkout(start = start, end = null, sportType = 216).copy(structure = "p:2x1800/600"), MAX_HR,
            rounds = listOf(AppWorkoutRound(start, 0, start + 784)),
        )
        val readings = readings(start) { t -> climb(t - start, 90, 164, 420) + wave(t, 260, 9) }
        screen("live_padel", r, 164, readings, ZoneSeconds(listOf(100, 200, 700, 900, 100)), WorkoutRecorder.Stats(152, 176, 90))
    }

    @Test fun yoga() {
        val start = NOW - 1110
        val r = WorkoutState.Recording(appWorkout(start = start, end = null, sportType = 60, target = "t:1800"), MAX_HR)
        val readings = readings(start) { t -> 88 - ((t - start) / 80).toInt() + wave(t, 90, 2) }
        // One text size: its screen dims itself after 10 s, before the clock gets to the others.
        screen(
            "live_yoga", r, 72, readings, ZoneSeconds(listOf(1110, 0, 0, 0, 0)), WorkoutRecorder.Stats(78, 92, 70),
            fontScales = listOf(1f),
        )
    }

    private fun run(name: String, connection: ConnectionState, bpm: Int?) {
        val start = NOW - 1452
        val r = WorkoutState.Recording(
            appWorkout(start = start, end = null, sportType = 1).copy(useGps = true, distanceMeters = 4020f), MAX_HR,
        )
        // Each kilometre a little quicker, as the board's splits.
        var meters = 0.0
        val route = (0..1452).map { i ->
            if (i > 0) meters += 1000.0 / listOf(385, 372, 362, 358, 348)[(meters / 1000).toInt().coerceAtMost(4)]
            Route.Point(start + i, 25.0 + meters / 111_320, 55.0, 5f)
        }
        // Without the strap the last two minutes have no readings.
        val until = if (bpm == null) NOW - 150 else NOW
        val readings = readings(start, until) { t -> climb(t - start, 100, 156, 800) + wave(t, 240, 3) }
        screen(name, r, bpm, readings, ZoneSeconds(listOf(100, 250, 400, 370, 0)), WorkoutRecorder.Stats(147, 160, 100), connection, route)
    }

    private fun indoor(name: String, sport: Int, bpm: Int?, steps: Boolean) {
        val start = NOW - 1120
        val r = WorkoutState.Recording(
            appWorkout(start = start, end = null, sportType = sport, target = "z:1-2")
                .copy(distanceMeters = if (steps) 3120f else null, distanceFromSteps = steps),
            MAX_HR,
        )
        val until = if (bpm == null) NOW - 150 else NOW
        val readings = readings(start, until) { t -> climb(t - start, 100, 142, 420) + wave(t, 200, 4) }
        screen(name, r, bpm, readings, ZoneSeconds(listOf(100, 200, 640, 100, 0)), WorkoutRecorder.Stats(134, 161, 100))
    }

    private fun strength(name: String, done: Int) {
        val start = NOW - 1122
        val sets = (0 until done).map { i ->
            val from = start + 100 + i * 180
            AppWorkoutSet(start, i, from, end = from + 48 - i, restEnd = from + 138, reps = if (i == 3) 7 else 8, weightKg = 70f)
        } + AppWorkoutSet(start, done, NOW - 42)
        val r = WorkoutState.Recording(
            appWorkout(start = start, end = null, sportType = 52).copy(setsTarget = 5, rest = "90:110"), MAX_HR,
            sets = sets, exercise = "Bench press", logSets = true,
        )
        val readings = readings(start) { t -> 130 + wave(t + 60, 180, 17) }
        screen(name, r, 146, readings, ZoneSeconds(listOf(100, 300, 450, 100, 0)), WorkoutRecorder.Stats(138, 150, 110))
    }

    private fun readings(start: Long, until: Long = NOW, bpm: (Long) -> Int) = (start..until).map { it to bpm(it) }

    /** From [from] up to [to] over [seconds], then level. */
    private fun climb(t: Long, from: Int, to: Int, seconds: Int) =
        (from + (to - from) * kotlin.math.sin(minOf(t, seconds.toLong()) * Math.PI / 2 / seconds)).toInt()

    private fun wave(t: Long, period: Int, height: Int) = (height * kotlin.math.sin(t * 2 * Math.PI / period)).toInt()

    private fun screen(
        name: String, r: WorkoutState.Recording, bpm: Int?, readings: List<Pair<Long, Int>>, zones: ZoneSeconds,
        stats: WorkoutRecorder.Stats, connection: ConnectionState = connected, route: List<Route.Point> = emptyList(),
        fontScales: List<Float> = FONT_SCALES,
    ) {
        val trace = HeartTrace().apply { readings.forEach { add(it.first, it.second) } }.points()
        shoot("live_heart", name, grainy = true, settle = ::awaitGlow, fontScales = fontScales) {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalLiveClock provides { NOW }) {
                GlowWorkoutLiveScreen(
                    r, bpm, readings.takeLast(600), stats, zones, connection, PaddingValues(), {}, {}, {}, {}, {}, {},
                    route = route, history = readings, heartLine = FixedList(trace),
                    kcal = WorkoutRecorder.Kcal(active = 312f, total = 380f),
                )
            }
        }
    }

    /** A lit card's gradient is made off the main thread: give it time, or the hero is drawn flat. */
    private fun awaitGlow() = repeat(GLOW_WAITS) {
        Thread.sleep(GLOW_WAIT_MS)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private companion object {
        const val GLOW_WAITS = 20
        const val GLOW_WAIT_MS = 50L

        /** A Friday evening, held still so the pictures don't change. */
        const val NOW = 1_794_591_732L
        const val MAX_HR = 186
    }
}
