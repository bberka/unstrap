package org.openstrap.app.ui.glow

import org.junit.Assert.assertEquals
import org.junit.Test

class SteppedScaleTest {
    @Test fun `gridlines stand every step above the axis, up to the next whole one`() {
        assertEquals(0f..9f to listOf(3f, 6f, 9f), steppedScale(8.6f, 3f))
        assertEquals(0f..9f to listOf(3f, 6f, 9f), steppedScale(9f, 3f))
        assertEquals(0f..12f to listOf(3f, 6f, 9f, 12f), steppedScale(9.1f, 3f))
        assertEquals(0f..18f to listOf(6f, 12f, 18f), steppedScale(12.1f, 3f))
        assertEquals(0f..3f to listOf(3f), steppedScale(0f, 3f))
    }
}
