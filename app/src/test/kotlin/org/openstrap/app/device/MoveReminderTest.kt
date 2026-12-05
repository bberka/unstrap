package org.openstrap.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.data.settings.MoveReminderSettings
import org.openstrap.app.data.settings.QuietHours
import org.openstrap.app.device.MoveReminder.Action
import org.openstrap.app.device.MoveReminder.Inputs
import org.openstrap.app.device.MoveReminder.Snapshot

class MoveReminderTest {
    private val minuteMs = 60_000L

    private fun inputs(
        nowMin: Long = 0L,
        minuteOfDay: Int = 12 * 60,
        enabled: Boolean = true,
        intervalMinutes: Int = 60,
        quietHours: QuietHours = QuietHours(),
        connected: Boolean = true,
        worn: Boolean? = true,
        workoutActive: Boolean = false,
        todaySteps: Int? = 1_000,
    ) = Inputs(
        nowMs = nowMin * minuteMs,
        minuteOfDay = minuteOfDay,
        settings = MoveReminderSettings(enabled = enabled, intervalMinutes = intervalMinutes),
        quietHours = quietHours,
        connected = connected,
        worn = worn,
        workoutActive = workoutActive,
        todaySteps = todaySteps,
    )

    @Test fun `disabled by default never notifies and clears any shown notification`() {
        val defaults = MoveReminderSettings()
        assertFalse(defaults.enabled)
        assertEquals(60, defaults.intervalMinutes)

        val d1 = MoveReminder.evaluate(Snapshot(), inputs(nowMin = 120, enabled = false))
        assertEquals(Action.None, d1.action)

        val d2 = MoveReminder.evaluate(Snapshot(anchorSteps = 1_000, lastMovedAtMs = 0L, shown = true), inputs(nowMin = 120, enabled = false))
        assertEquals(Action.Clear, d2.action)
        assertFalse(d2.next.shown)
    }

    @Test fun `notifies after configured interval of stillness and repeats on the same cadence`() {
        var state = Snapshot()
        val init = MoveReminder.evaluate(state, inputs(nowMin = 0, intervalMinutes = 45, todaySteps = 1_000))
        assertEquals(Action.None, init.action)
        state = init.next

        // Minor wrist movements (< 15 steps) do not reset the stillness timer.
        val fidget = MoveReminder.evaluate(state, inputs(nowMin = 30, intervalMinutes = 45, todaySteps = 1_010))
        assertEquals(Action.None, fidget.action)
        state = fidget.next

        // At 45 min with no real movement, notify.
        val fire = MoveReminder.evaluate(state, inputs(nowMin = 45, intervalMinutes = 45, todaySteps = 1_012))
        assertEquals(Action.Notify, fire.action)
        assertTrue(fire.next.shown)
        state = fire.next

        // Does not spam 5 minutes later.
        val wait = MoveReminder.evaluate(state, inputs(nowMin = 50, intervalMinutes = 45, todaySteps = 1_012))
        assertEquals(Action.None, wait.action)
        state = wait.next

        // Fires again after another 45 min of stillness.
        val repeat = MoveReminder.evaluate(state, inputs(nowMin = 90, intervalMinutes = 45, todaySteps = 1_012))
        assertEquals(Action.Notify, repeat.action)
    }

    @Test fun `walking clears a shown notification and resets the stillness timer`() {
        var state = MoveReminder.evaluate(Snapshot(), inputs(nowMin = 0, intervalMinutes = 30, todaySteps = 500)).next
        val fire = MoveReminder.evaluate(state, inputs(nowMin = 30, intervalMinutes = 30, todaySteps = 505))
        assertEquals(Action.Notify, fire.action)
        state = fire.next

        val walk = MoveReminder.evaluate(state, inputs(nowMin = 32, intervalMinutes = 30, todaySteps = 525))
        assertEquals(Action.Clear, walk.action)
        assertFalse(walk.next.shown)
        state = walk.next

        // Needs a full 30 min from the walk before reminding again.
        assertEquals(Action.None, MoveReminder.evaluate(state, inputs(nowMin = 61, intervalMinutes = 30, todaySteps = 525)).action)
        assertEquals(Action.Notify, MoveReminder.evaluate(state, inputs(nowMin = 62, intervalMinutes = 30, todaySteps = 525)).action)
    }

    @Test fun `suppressed while off-body, disconnected, recording a workout, or in quiet hours`() {
        val sitting = MoveReminder.evaluate(Snapshot(), inputs(nowMin = 0, intervalMinutes = 30, todaySteps = 1_000)).next

        assertEquals(Action.None, MoveReminder.evaluate(sitting, inputs(nowMin = 60, intervalMinutes = 30, worn = false)).action)
        assertEquals(Action.None, MoveReminder.evaluate(sitting, inputs(nowMin = 60, intervalMinutes = 30, connected = false)).action)
        assertEquals(Action.None, MoveReminder.evaluate(sitting, inputs(nowMin = 60, intervalMinutes = 30, workoutActive = true)).action)
        assertEquals(
            Action.None,
            MoveReminder.evaluate(
                sitting,
                inputs(nowMin = 60, minuteOfDay = 23 * 60, intervalMinutes = 30, quietHours = QuietHours(on = true, from = 22 * 60, to = 7 * 60)),
            ).action,
        )
    }

    @Test fun `custom interval and midnight step rollover work cleanly`() {
        // Custom 75-minute interval
        var state = MoveReminder.evaluate(Snapshot(), inputs(nowMin = 0, intervalMinutes = 75, todaySteps = 8_000)).next
        assertEquals(Action.None, MoveReminder.evaluate(state, inputs(nowMin = 70, intervalMinutes = 75, todaySteps = 8_000)).action)
        assertEquals(Action.Notify, MoveReminder.evaluate(state, inputs(nowMin = 75, intervalMinutes = 75, todaySteps = 8_000)).action)

        // Midnight step rollover (8000 -> 20) counts as movement and clears notification
        val notified = MoveReminder.evaluate(state, inputs(nowMin = 75, intervalMinutes = 75, todaySteps = 8_000)).next
        val rollover = MoveReminder.evaluate(notified, inputs(nowMin = 80, intervalMinutes = 75, todaySteps = 20))
        assertEquals(Action.Clear, rollover.action)
        assertEquals(20, rollover.next.anchorSteps)
    }

    @Test fun `does not notify before a step reading arrives`() {
        val d1 = MoveReminder.evaluate(Snapshot(), inputs(nowMin = 0, intervalMinutes = 30, todaySteps = null))
        assertEquals(Action.None, d1.action)
        val d2 = MoveReminder.evaluate(d1.next, inputs(nowMin = 90, intervalMinutes = 30, todaySteps = null))
        assertEquals(Action.None, d2.action)
    }
}
