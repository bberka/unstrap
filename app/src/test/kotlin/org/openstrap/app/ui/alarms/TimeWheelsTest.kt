package org.openstrap.app.ui.alarms

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.ComposeRules
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A scrolled wheel hands its number on (issue 112: alarms and quiet hours always saved the time they opened with). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimeWheelsTest {
    @get:Rule val rules = ComposeRules()

    private var last = -1

    /** The time after scrolling the [wheel]th wheel of [initial] to its row [row]. */
    private fun scrolled(initial: Int, use24Hour: Boolean, wheel: Int, row: Int): Int {
        rules.compose.setContent {
            var minutes by remember { mutableIntStateOf(initial) }
            TimeWheels(minutes, { minutes = it; last = it }, use24Hour = use24Hour)
        }
        rules.compose.onAllNodes(hasScrollToIndexAction())[wheel].performScrollToIndex(row)
        rules.compose.waitForIdle()
        return last
    }

    @Test fun `the hour wheel changes the hour`() = assertEquals(10 * 60, scrolled(7 * 60, use24Hour = true, wheel = 0, row = 10))

    @Test fun `the minute wheel changes the minutes`() = assertEquals(7 * 60 + 30, scrolled(7 * 60, use24Hour = true, wheel = 1, row = 6))

    /** Rows an hour or minute wheel moves from where it opened: the middle lap of its [values]. */
    private fun turned(initial: Int, use24Hour: Boolean, wheel: Int, values: Int, by: Int): Int {
        val at = if (wheel == 0) initial / 60 else initial % 60 / 5
        return scrolled(initial, use24Hour, wheel, 100 * values + at + by)
    }

    @Test fun `after 23 comes 00`() = assertEquals(15, turned(23 * 60 + 15, use24Hour = true, wheel = 0, values = 24, by = 1))

    @Test fun `before 00 comes 23`() = assertEquals(23 * 60 + 15, turned(15, use24Hour = true, wheel = 0, values = 24, by = -1))

    @Test fun `after 55 comes 00 in the same hour`() =
        assertEquals(23 * 60, turned(23 * 60 + 55, use24Hour = true, wheel = 1, values = 12, by = 1))

    @Test fun `on a 12 hour clock the hour takes AM and PM with it`() {
        // 11 PM on to 12 AM, and the third wheel turns to AM.
        assertEquals(30, turned(23 * 60 + 30, use24Hour = false, wheel = 0, values = 24, by = 1))
        rules.compose.onAllNodes(hasScrollToIndexAction())[2].assertCentred("AM")
    }

    @Test fun `AM and PM turn the hour's half of the day and leave its number`() {
        assertEquals(15 * 60 + 5, scrolled(3 * 60 + 5, use24Hour = false, wheel = 2, row = 1))
        // The hour wheel went along: one row on from 3 PM is 4 PM, and the third wheel stays.
        rules.compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(100 * 24 + 16)
        rules.compose.waitForIdle()
        assertEquals(16 * 60 + 5, last)
        rules.compose.onAllNodes(hasScrollToIndexAction())[2].assertCentred("PM")
    }

    @Test fun `with TalkBack the wheels have ends`() {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setTouchExplorationEnabled(true)
        assertEquals(23 * 60, scrolled(7 * 60, use24Hour = true, wheel = 0, row = 23))
        rules.compose.onAllNodes(hasScrollToIndexAction())[0].onChildren().filter(hasText("00")).assertCountEquals(0)
    }

    @Test fun `a wheel turns the short way`() {
        assertEquals(1, turn(23, 0, 24, round = true))
        assertEquals(-1, turn(0, 23, 24, round = true))
        assertEquals(0, turn(5, 5, 24, round = true))
        assertEquals(-23, turn(23, 0, 24, round = false))
    }

    /** [text] is in the wheel's middle row. */
    private fun SemanticsNodeInteraction.assertCentred(text: String) {
        val wheel = fetchSemanticsNode().boundsInRoot
        val row = onChildren().filterToOne(hasText(text)).fetchSemanticsNode().boundsInRoot
        assertEquals(wheel.center.y, row.center.y, 2f)
    }
}
