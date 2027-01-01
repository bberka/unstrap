package org.openstrap.app.ui.glow

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.ComposeRules
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A range chart's handles as a screen reader moves them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RangeHandlesTest {
    @get:Rule val rules = ComposeRules()
    private val compose get() = rules.compose

    /** A date of today's size, where a Float in seconds can't hold a minute. */
    private val t0 = 1_800_000_000L

    @Test fun `a handle keeps inside the chart and a minute from the other`() {
        assertEquals(600L to 1_800L, moveHandle(660, 1_800, true, -60, 0, 3_600))
        assertEquals(1_740L to 1_800L, moveHandle(1_740, 1_800, true, 60, 0, 3_600))
        assertEquals(0L to 1_800L, moveHandle(0, 1_800, true, -60, 0, 3_600))
        assertEquals(600L to 3_600L, moveHandle(600, 3_600, false, 60, 0, 3_600))
        assertEquals(600L to 660L, moveHandle(600, 660, false, -60, 0, 3_600))
    }

    @Test fun `each handle moves a minute a step`() {
        var range by mutableStateOf(t0 + 600 to t0 + 1_800)
        compose.setContent {
            RangeHandles(t0, t0 + 3_600, range.first, range.second, { f, t -> range = f to t }, Modifier.size(300.dp, 120.dp))
        }
        val start = compose.onNodeWithContentDescription("Start of the stretch")
        val end = compose.onNodeWithContentDescription("End of the stretch")
        assertEquals(10f, start.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        start.performSemanticsAction(SemanticsActions.SetProgress) { it(11f) }
        compose.runOnIdle { assertEquals(t0 + 660 to t0 + 1_800, range) }
        val later = end.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Move a minute later" }
        compose.runOnIdle { assertTrue(later.action()) }
        compose.runOnIdle { assertEquals(t0 + 660 to t0 + 1_860, range) }
    }

    @Test fun `a handle at its limit says it can't move`() {
        compose.setContent { RangeHandles(t0, t0 + 3_600, t0, t0 + 1_800, { _, _ -> error("moved") }, Modifier.size(300.dp, 120.dp)) }
        val start = compose.onNodeWithContentDescription("Start of the stretch").fetchSemanticsNode()
        val earlier = start.config[SemanticsActions.CustomActions].single { it.label == "Move a minute earlier" }
        compose.runOnIdle { assertFalse(earlier.action()) }
    }
}
