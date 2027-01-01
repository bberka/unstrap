package org.openstrap.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openstrap.app.device.HeartRateSources.Decision
import org.openstrap.app.device.HeartRateSources.Source

class HeartRateSourcesTest {
    private val s = HeartRateSources()

    private fun channel(bpm: Int, now: Long) = s.offer(Source.CHANNEL, bpm, false, now)
    private fun measurement(bpm: Int?, now: Long) = s.offer(Source.MEASUREMENT, bpm, bpm == null, now)
    private fun frame(bpm: Int, now: Long, plain: Boolean = true) =
        s.offerSession(bpm.takeIf { it != 0 }, noReading = bpm == 0, plain = plain, now = now)

    @Test
    fun liveStreamAloneIsShown() {
        assertEquals(Decision.Reading(72), channel(72, 0))
    }

    /** Issue 150: the session frames' number was a counter, and the live stream had the heart rate. */
    @Test
    fun theLiveStreamIsRecordedWhateverTheSessionFramesSay() {
        for (t in 0L until 600L) {
            assertEquals(Decision.Reading(149), channel(149, t * 1_000))
            assertEquals(Decision.Ignore, frame((t % 256).toInt(), t * 1_000 + 500, plain = false))
        }
    }

    @Test
    fun aSessionFrameSayingZeroHoldsTheLiveStreamOff() {
        channel(80, 0)
        assertEquals(Decision.NoReading, frame(0, 1_000))
        // The stuck number a user saw off the arm: dropped for as long as the frames say 0.
        for (t in 2L..60L) {
            assertEquals(Decision.Ignore, channel(80, t * 1_000))
            assertEquals(Decision.NoReading, frame(0, t * 1_000 + 500))
        }
        // Back on the arm: at once.
        assertEquals(Decision.Ignore, frame(95, 61_000))
        assertEquals(Decision.Reading(95), channel(95, 61_200))
    }

    @Test
    fun theHoldEndsWhenTheSessionFramesStop() {
        frame(0, 0)
        assertEquals(Decision.Ignore, channel(80, HeartRateSources.OFF_ARM_MS - 1))
        assertEquals(Decision.Reading(80), channel(80, HeartRateSources.OFF_ARM_MS))
    }

    @Test
    fun sessionFramesStandInWhileTheLiveStreamIsSilent() {
        // Before the live stream has opened.
        assertEquals(Decision.Reading(120), frame(120, 0))
        channel(121, 1_000)
        assertEquals(Decision.Ignore, frame(122, 1_000 + HeartRateSources.LIVE_LEADS_MS - 1))
        assertEquals(Decision.Reading(123), frame(123, 1_000 + HeartRateSources.LIVE_LEADS_MS))
        // And hand back as soon as it speaks.
        assertEquals(Decision.Reading(124), channel(124, 7_000))
        assertEquals(Decision.Ignore, frame(125, 7_500))
    }

    @Test
    fun framesInAnUnseenLayoutStandInOnlyOnceTheyFollowedTheLiveStream() {
        assertEquals(Decision.Ignore, frame(150, 0, plain = false))
        assertEquals(Decision.Ignore, frame(0, 1_000, plain = false))
        assertEquals("an unproven 0 holds nothing off", Decision.Reading(140), channel(140, 1_500))
        var t = 2_000L
        repeat(HeartRateSources.FRAMES_TO_TRUST) {
            channel(140, t)
            assertEquals(Decision.Ignore, frame(143, t + 100, plain = false))
            t += 1_000
        }
        assertEquals(Decision.NoReading, frame(0, t, plain = false))
        assertEquals(Decision.Ignore, channel(140, t + 100))
        // A reconnect keeps the proof, a new workout doesn't.
        s.reset()
        assertEquals(Decision.Reading(141), frame(141, t + 200, plain = false))
        s.newWorkout()
        assertEquals(Decision.Ignore, frame(141, t + 300, plain = false))
    }

    /** Whatever the heart rate is, a counter of seconds never passes as one. */
    @Test
    fun aCounterNeverEarnsTrust() {
        for (heart in 40..220 step 5) {
            val sources = HeartRateSources()
            for (t in 0L until 1_024L) {
                sources.offer(Source.CHANNEL, heart, false, t * 1_000)
                val count = (t % 256).toInt()
                val bpm = count.takeIf { it in 30..240 }
                assertEquals(Decision.Ignore, sources.offerSession(bpm, noReading = count == 0, plain = false, now = t * 1_000 + 1))
            }
        }
    }

    @Test
    fun aStrapWithoutTheChannelFollowsTheSameRules() {
        assertEquals(Decision.Reading(73), measurement(73, 0))
        assertEquals(Decision.Ignore, frame(90, 500))
        assertEquals(Decision.NoReading, frame(0, 1_000))
        assertEquals(Decision.Ignore, measurement(73, 1_500))
        frame(74, 2_000)
        assertEquals(Decision.Reading(74), measurement(74, 2_500))
        // Its own contact bits.
        assertEquals(Decision.NoReading, measurement(null, 3_500))
    }

    @Test
    fun measurementOnlyWithoutTheChannel() {
        channel(72, 0)
        assertEquals(Decision.Ignore, measurement(73, 500))
        assertEquals(Decision.Reading(73), measurement(73, HeartRateSources.CHANNEL_FRESH_MS))
    }

    @Test
    fun aFrameWithoutHeartRateChangesNothing() {
        frame(0, 0)
        assertEquals(Decision.Ignore, s.offerSession(null, noReading = false, plain = true, now = 500))
        assertEquals(Decision.Ignore, channel(80, 1_000))
        s.reset()
        assertEquals(Decision.Ignore, s.offerSession(null, noReading = false, plain = true, now = 1_500))
        assertEquals(Decision.Reading(80), channel(80, 2_000))
    }

    @Test
    fun aReadingGoesStaleAfterTenSeconds() {
        assertFalse(s.isStale(0))
        channel(72, 0)
        assertFalse(s.isStale(HeartRateSources.STALE_MS - 1))
        assertTrue(s.isStale(HeartRateSources.STALE_MS))
        s.cleared()
        assertFalse(s.isStale(HeartRateSources.STALE_MS * 2))
    }

    @Test
    fun aNewLinkForgetsTheHold() {
        frame(0, 0)
        s.reset()
        assertEquals(Decision.Reading(80), channel(80, 100))
    }
}
