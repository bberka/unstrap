package org.openstrap.app.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** When the bedtime buzz comes and why it doesn't (#87). */
class BedtimeRuleTest {
    private val dubai = ZoneId.of("Asia/Dubai")
    private val madrid = ZoneId.of("Europe/Madrid")
    private val friday = LocalDate.of(2026, 11, 13)

    private fun at(text: String, zone: ZoneId = dubai): Instant = LocalDateTime.parse(text).atZone(zone).toInstant()

    private fun next(now: String, bedtime: Int, before: Int = 30, handled: LocalDate? = null, zone: ZoneId = dubai) =
        BedtimeRule.next(at(now, zone), zone, bedtime, before, handled)

    @Test fun `a bedtime later today buzzes today`() {
        assertEquals(NextBuzz(friday, at("2026-11-13T22:39")), next("2026-11-13T09:00", 23 * 60 + 9))
    }

    @Test fun `a buzz that has passed waits for tomorrow`() {
        assertEquals(NextBuzz(friday.plusDays(1), at("2026-11-14T22:39")), next("2026-11-13T22:39", 23 * 60 + 9))
    }

    @Test fun `one whose alarm is only late is still tonight's`() {
        val planned = at("2026-11-13T22:39")
        fun next(now: String, handled: LocalDate? = null, bedtime: Int = 23 * 60 + 9) =
            BedtimeRule.next(at(now), dubai, bedtime, 30, handled, planned)
        assertEquals(NextBuzz(friday, planned), next("2026-11-13T22:45"))
        // Past what an alarm can be late, played already, or moved since: tomorrow's.
        assertEquals(friday.plusDays(1), next("2026-11-13T22:51").night)
        assertEquals(friday.plusDays(1), next("2026-11-13T22:45", handled = friday).night)
        assertEquals(friday.plusDays(1), next("2026-11-13T22:45", bedtime = 23 * 60).night)
    }

    @Test fun `a bedtime after midnight belongs to the evening before`() {
        assertEquals(NextBuzz(friday, at("2026-11-13T23:45")), next("2026-11-13T21:00", 15))
        // Past midnight and still ahead of a 01:30 bedtime: Friday's night, not Saturday's.
        assertEquals(NextBuzz(friday, at("2026-11-14T01:00")), next("2026-11-14T00:10", 90))
    }

    @Test fun `one buzz a night, even when the usual moves later after it`() {
        val moved = next("2026-11-13T22:39", 23 * 60 + 20, handled = friday)
        assertEquals(NextBuzz(friday.plusDays(1), at("2026-11-14T22:50")), moved)
        val pastMidnight = next("2026-11-14T00:05", 90, handled = friday)
        assertEquals(NextBuzz(friday.plusDays(1), at("2026-11-15T01:00")), pastMidnight)
    }

    @Test fun `the clocks changing in the night keep the minutes before bed`() {
        // Madrid goes from 02:00 to 03:00 on 29 March 2026: 03:15 is 30 minutes after 01:45.
        val spring = next("2026-03-28T20:00", 3 * 60 + 15, zone = madrid)
        assertEquals(at("2026-03-29T01:45", madrid), spring.at)
        // A bedtime inside the hour that is skipped still gets a buzz that night.
        assertEquals(LocalDate.of(2026, 3, 28), next("2026-03-28T20:00", 2 * 60 + 30, zone = madrid).night)
        // And the evening after, the clock on the wall is what counts.
        assertEquals(at("2026-03-29T22:30", madrid), next("2026-03-29T12:00", 23 * 60, zone = madrid).at)
    }

    @Test fun `someone who sleeps by day is buzzed in the morning`() {
        assertEquals(at("2026-11-14T08:30"), next("2026-11-13T20:00", 9 * 60).at)
        assertEquals(at("2026-11-13T13:30"), next("2026-11-13T09:00", 14 * 60).at)
    }

    private val fine = BedtimeRule.Moment(
        late = Duration.ofSeconds(2), workout = false, doNotDisturb = false, connected = true, worn = true, asleep = false,
    )

    @Test fun `each reason skips it, and a strap that hasn't said doesn't`() {
        assertNull(BedtimeRule.skip(fine))
        assertNull(BedtimeRule.skip(fine.copy(worn = null, asleep = null)))
        assertNull(BedtimeRule.skip(fine.copy(late = Duration.ofMinutes(10))))
        assertEquals(BedtimeRule.Skip.Late, BedtimeRule.skip(fine.copy(late = Duration.ofMinutes(12))))
        assertEquals(BedtimeRule.Skip.Workout, BedtimeRule.skip(fine.copy(workout = true)))
        assertEquals(BedtimeRule.Skip.DoNotDisturb, BedtimeRule.skip(fine.copy(doNotDisturb = true)))
        assertEquals(BedtimeRule.Skip.NotConnected, BedtimeRule.skip(fine.copy(connected = false)))
        assertEquals(BedtimeRule.Skip.OffWrist, BedtimeRule.skip(fine.copy(worn = false)))
        assertEquals(BedtimeRule.Skip.Asleep, BedtimeRule.skip(fine.copy(asleep = true)))
    }
}
