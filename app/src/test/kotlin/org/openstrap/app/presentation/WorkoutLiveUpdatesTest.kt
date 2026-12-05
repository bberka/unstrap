package org.openstrap.app.presentation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which workouts post as a Live Update: Samsung only after the user opts in, every other phone as before. */
class WorkoutLiveUpdatesTest {
    private val android16 = 36
    private val android15 = 35

    @Test fun `a phone other than Samsung posts the Live Update whatever the switch says`() {
        for (optIn in listOf(false, true)) {
            assertTrue("Pixel, opt-in $optIn", WorkoutLiveUpdates.shown(android16, "Google", canPost = true, samsungOptIn = optIn))
            assertFalse(
                "Pixel, opt-in $optIn, system refuses",
                WorkoutLiveUpdates.shown(android16, "Google", canPost = false, samsungOptIn = optIn),
            )
        }
    }

    @Test fun `before Android 16 no phone posts the Live Update`() {
        assertFalse(WorkoutLiveUpdates.shown(android15, "Google", canPost = true, samsungOptIn = true))
        assertFalse(WorkoutLiveUpdates.shown(android15, "samsung", canPost = true, samsungOptIn = true))
    }

    @Test fun `on Samsung a workout stays on the card until the user turns the switch on`() {
        assertFalse(WorkoutLiveUpdates.shown(android16, "samsung", canPost = true, samsungOptIn = false))
    }

    @Test fun `on Samsung the switch posts the Live Update when the system allows it`() {
        assertTrue(WorkoutLiveUpdates.shown(android16, "samsung", canPost = true, samsungOptIn = true))
        assertFalse(WorkoutLiveUpdates.shown(android16, "samsung", canPost = false, samsungOptIn = true))
    }

    @Test fun `the manufacturer is matched whatever its case`() {
        assertTrue(WorkoutLiveUpdates.isSamsung("SAMSUNG"))
        assertTrue(WorkoutLiveUpdates.isSamsung("Samsung"))
        assertFalse(WorkoutLiveUpdates.isSamsung("Samsung Electronics Co"))
        assertFalse(WorkoutLiveUpdates.isSamsung("Google"))
        assertFalse(WorkoutLiveUpdates.shown(android16, "SAMSUNG", canPost = true, samsungOptIn = false))
    }

    @Test fun `the switch is offered on Samsung from Android 16 only`() {
        assertTrue(WorkoutLiveUpdates.offered(android16, "samsung"))
        assertTrue(WorkoutLiveUpdates.offered(37, "Samsung"))
        assertFalse(WorkoutLiveUpdates.offered(android15, "samsung"))
        assertFalse(WorkoutLiveUpdates.offered(android16, "Google"))
        assertFalse(WorkoutLiveUpdates.offered(android15, "Google"))
    }
}
