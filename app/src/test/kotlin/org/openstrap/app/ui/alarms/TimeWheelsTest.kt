package org.openstrap.app.ui.alarms

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollToIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.ComposeRules
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TimeWheelsTest {
    @get:Rule val rules = ComposeRules()

    @Test fun `scrolling the hour and minute wheels reports the new time`() {
        var latest = 7 * 60
        rules.compose.setContent {
            TimeWheels(initial = 7 * 60, onChange = { latest = it }, use24Hour = true)
        }
        rules.compose.waitForIdle()
        assertEquals(7 * 60, latest)

        val wheels = rules.compose.onAllNodes(hasScrollAction())
        // Scroll the hour wheel from 07 to 09 (two leading blank items shift index by 0 for firstVisibleItemIndex).
        wheels[0].performScrollToIndex(9)
        rules.compose.waitForIdle()
        assertNotEquals(7 * 60, latest)
        assertEquals(9 * 60, latest)

        // Scroll the minute wheel (5-minute steps) to index 6 -> 30 minutes.
        wheels[1].performScrollToIndex(6)
        rules.compose.waitForIdle()
        assertEquals(9 * 60 + 30, latest)
    }
}
