package org.openstrap.app.ui.alarms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.ComposeRules
import org.openstrap.app.ui.components.GlassHost
import org.openstrap.app.ui.components.GlassOverlay
import org.openstrap.app.ui.components.LocalGlassHost
import org.openstrap.app.ui.glow.HaloSheet
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A finger anywhere on the wheels turns a wheel and never pulls the sheet down (seen on the phone 2026-12-25: only a swipe
 * on the numbers themselves turned one, and past AM or 12 the sheet closed).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class WheelTouchTest {
    @get:Rule val rules = ComposeRules()

    private var picked = -1
    private var closed = false

    private fun open(minutes: Int) {
        val host = GlassHost()
        rules.compose.setContent {
            CompositionLocalProvider(LocalGlassHost provides host) {
                Box(Modifier.fillMaxSize()) {
                    var time by remember { mutableIntStateOf(minutes) }
                    HaloSheet({ closed = true }, "Bedtime") {
                        TimeWheels(time, { time = it; picked = it }, Modifier.testTag("wheels"), use24Hour = false)
                    }
                    GlassOverlay(host, remember { HazeState() })
                }
            }
        }
        rules.compose.waitForIdle()
    }

    private fun touch(block: TouchInjectionScope.() -> Unit) {
        val top = rules.compose.onNodeWithText("Bedtime", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        rules.compose.onNodeWithTag("wheels", useUnmergedTree = true).performTouchInput(block)
        rules.compose.waitForIdle()
        assertFalse("the sheet stays open", closed)
        assertEquals("and where it was", top.value, rules.compose.onNodeWithText("Bedtime", useUnmergedTree = true).getUnclippedBoundsInRoot().top.value, 0.5f)
    }

    /** A slow drag from [x] of the way across, by [rows] rows: up is positive, to a later value. */
    private fun TouchInjectionScope.drag(x: Float, rows: Float) {
        val from = Offset(width * x, centerY)
        val row = height / ROWS
        down(from)
        repeat(STEPS) { moveBy(Offset(0f, -rows * row / STEPS), delayMillis = 40) }
        // Held still before it lifts, so no fling adds to it.
        repeat(3) { moveBy(Offset(0f, 0.01f), delayMillis = 60) }
        up()
    }

    @Test fun `left of the numbers turns the hour`() {
        open(ONE_45)
        touch { drag(0.02f, 2f) }
        assertTrue("later than 1: $picked", picked / 60 in 2..3)
        assertEquals(45, picked % 60)
    }

    @Test fun `right of the last wheel turns that one`() {
        open(ONE_45)
        touch { drag(0.98f, 1.2f) }
        assertEquals(ONE_45 + 12 * 60, picked)
    }

    @Test fun `past a wheel's end the sheet stays`() {
        open(ONE_45)
        // AM is the first of its wheel, with nothing above it.
        touch { drag(0.83f, -4f) }
        assertEquals(ONE_45, picked)
    }

    @Test fun `past 12 the hour goes round and the sheet stays`() {
        open(ONE_45)
        touch { drag(0.25f, -4f) }
        assertTrue("the evening before: $picked", picked / 60 in 20..23)
        assertEquals(45, picked % 60)
    }

    @Test fun `a fling past the end doesn't close it`() {
        open(ONE_45)
        touch {
            down(Offset(width * 0.83f, height * 0.3f))
            repeat(6) { moveBy(Offset(0f, height * 0.1f), delayMillis = 10) }
            up()
        }
        assertEquals(ONE_45, picked)
    }

    @Test fun `the number itself still turns`() {
        open(ONE_45)
        touch { drag(0.55f, 1.2f) }
        assertTrue("later than 45: $picked", picked in ONE_45 + 5..ONE_45 + 10)
    }

    private companion object {
        const val ONE_45 = 105
        const val STEPS = 12
        const val ROWS = 5.14f
    }
}
