package org.openstrap.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.openstrap.app.device.callBuzzMillis
import org.openstrap.app.device.callPreviewMillis

/** How long a call buzzes is kept as seconds (#121), and the three lengths there were before still read. */
class CallBuzzLengthTest {
    @Test fun `the lengths kept by 3_1_5 and in its backups still read`() {
        assertEquals(CallBuzzLength(5), CallBuzzLength.of("FIVE"))
        assertEquals(CallBuzzLength(10), CallBuzzLength.of("TEN"))
        assertEquals(CallBuzzLength(15), CallBuzzLength.of("FIFTEEN"))
        assertEquals(CallBuzzLength.UNTIL_ANSWERED, CallBuzzLength.of("UNTIL_ANSWERED"))
    }

    @Test fun `every length reads back as it was kept`() {
        (CallBuzzLength.SECONDS.map(::CallBuzzLength) + CallBuzzLength.UNTIL_ANSWERED).forEach {
            assertEquals(it, CallBuzzLength.of(it.stored))
        }
    }

    @Test fun `nothing kept, or something unreadable, is 10 s`() {
        listOf(null, "", "0", "31", "-3", "soon").forEach { assertEquals(CallBuzzLength(10), CallBuzzLength.of(it)) }
    }

    @Test fun `its row says the seconds`() {
        assertEquals("3 s", CallBuzzLength(3).label)
        assertEquals("Until answered", CallBuzzLength.UNTIL_ANSWERED.label)
    }

    @Test fun `a pulsed buzz ends in the rest after its last pulse`() {
        assertEquals(3_000L, callBuzzMillis(CallBuzzLength(3), pulsed = false))
        assertEquals(2_800L, callBuzzMillis(CallBuzzLength(3), pulsed = true))
        assertNull(callBuzzMillis(CallBuzzLength.UNTIL_ANSWERED, pulsed = true))
    }

    @Test fun `trying a buzz takes as long as a call's, up to 10 s`() {
        assertEquals(3_000L, callPreviewMillis(CallBuzzLength(3), pulsed = false))
        assertEquals(2_800L, callPreviewMillis(CallBuzzLength(3), pulsed = true))
        assertEquals(10_000L, callPreviewMillis(CallBuzzLength(30), pulsed = false))
        assertEquals(4_000L, callPreviewMillis(CallBuzzLength.UNTIL_ANSWERED, pulsed = false))
    }
}
