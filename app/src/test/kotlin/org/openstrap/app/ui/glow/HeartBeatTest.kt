package org.openstrap.app.ui.glow

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.ComposeRules
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The heart beats in time with the heart rate, and rests without one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HeartBeatTest {
    @get:Rule val rules = ComposeRules()

    private val bpm = mutableStateOf<Int?>(60)
    private var beat: () -> Float = { 0f }

    private fun start() {
        rules.compose.mainClock.autoAdvance = false
        rules.compose.setContent { beat = rememberHeartBeat(bpm.value) }
        rules.compose.mainClock.advanceTimeByFrame()
    }

    /** How many beats start within [ms]. */
    private fun beatsIn(ms: Long): Int {
        var count = 0
        var up = beat() > HALF
        repeat((ms / STEP_MS).toInt()) {
            rules.compose.mainClock.advanceTimeBy(STEP_MS)
            val now = beat() > HALF
            if (now && !up) count++
            up = now
        }
        return count
    }

    @Test fun `it beats as often as the heart does`() {
        start()
        val slow = beatsIn(10_000)
        assertTrue("$slow", slow in 9..11)
        bpm.value = 150
        Snapshot.sendApplyNotifications()
        beatsIn(1_000)
        val quick = beatsIn(10_000)
        assertTrue("$quick", quick in 24..26)
    }

    @Test fun `without a heart rate it rests`() {
        start()
        bpm.value = null
        Snapshot.sendApplyNotifications()
        rules.compose.mainClock.advanceTimeBy(100)
        assertEquals(0, beatsIn(3_000))
        assertEquals(0f, beat(), 0f)
    }

    @Test fun `the time between beats`() {
        assertEquals(1000, beatMs(60))
        assertEquals(400, beatMs(150))
        assertEquals(250, beatMs(300))
        assertEquals(2000, beatMs(0))
    }

    private companion object {
        const val HALF = 0.5f
        const val STEP_MS = 16L
    }
}
