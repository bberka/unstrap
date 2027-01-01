package org.openstrap.app.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.SyncState
import org.openstrap.app.ui.theme.MetricColors

/** The strap dot's colours, and that the state it is nearly always in doesn't animate for good. */
class StrapDotTest {
    private fun look(dot: StrapChip.Dot) = strapDotLook(dot)

    @Test fun `a state that can last breathes a few times and rests`() {
        for (dot in listOf(StrapChip.Dot.Fine, StrapChip.Dot.Low, StrapChip.Dot.Unsynced)) assertEquals("$dot", 3, look(dot).breaths)
        assertEquals(MetricColors.good, look(StrapChip.Dot.Fine).color)
    }

    @Test fun `syncing breathes until it ends, in the colour the strap has`() {
        val connected = ConnectionState.Connected(86, null)
        val syncing = strapChip(true, connected, SyncState.Running("Sleep"), 0, 0)
        assertTrue(syncing.busy)
        assertEquals(StrapDotLook(MetricColors.good, look(StrapChip.Dot.Fine).breathMs), strapDotLook(syncing.dot, syncing.busy))
        val low = strapChip(true, connected.copy(batteryPercent = 12), SyncState.Running("Sleep"), 0, 0)
        assertEquals(MetricColors.warn, strapDotLook(low.dot, low.busy).color)
        assertNull(strapDotLook(low.dot, low.busy).breaths)
        assertEquals(false, strapChip(true, connected, SyncState.Done(0), 0, 0).busy)
    }

    @Test fun `what is happening keeps breathing`() {
        for (dot in listOf(StrapChip.Dot.Charging, StrapChip.Dot.Quiet)) {
            assertNotNull("$dot", look(dot).breathMs)
            assertNull("$dot", look(dot).breaths)
        }
        assertEquals(MetricColors.warn, look(StrapChip.Dot.Unsynced).color)
        assertEquals(MetricColors.strapConnecting, look(StrapChip.Dot.Quiet).color)
    }

    @Test fun `out of reach is red and still`() {
        assertEquals(MetricColors.strapLost, look(StrapChip.Dot.Warn).color)
        assertNull(look(StrapChip.Dot.Warn).breathMs)
    }

    @Test fun `no strap paired is a hollow ring, apart from connecting`() {
        val none = strapChip(false, ConnectionState.NotPaired, SyncState.Idle, null, 0)
        assertEquals(StrapChip.Dot.Unpaired, none.dot)
        assertTrue(look(none.dot).hollow)
        assertNull(look(none.dot).breathMs)
        assertEquals(StrapChip.Dot.Quiet, strapChip(true, ConnectionState.Connecting, SyncState.Idle, null, 0).dot)
    }
}
