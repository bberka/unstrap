package org.openstrap.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupOptionsTest {
    @Test fun `an existing user's backup is daily, waiting for charging, as it always was`() {
        assertEquals(BackupFrequency.DAILY, BackupFrequency.of(null))
        assertEquals(BackupFrequency.DAILY, BackupFrequency.of("A_FREQUENCY_FROM_A_FUTURE_VERSION"))
        assertEquals(24 * 60L, BackupFrequency.DAILY.periodMinutes)
        assertTrue(BackupFrequency.DAILY.needsCharging)
        assertEquals(BackupFrequency.DAILY, BackupState(null, null, null, null, null).frequency)
    }

    @Test fun `only daily waits for charging, and every timed one meets WorkManager's 15 minute minimum`() {
        for (f in BackupFrequency.entries) {
            assertEquals("$f charging", f == BackupFrequency.DAILY, f.needsCharging)
            val period = f.periodMinutes
            if (f == BackupFrequency.ON_SYNC) assertNull(period) else assertTrue("$f period", period!! >= 15)
        }
    }

    @Test fun `the choices are the ones offered, in order from on sync to daily`() {
        assertEquals(
            listOf(
                BackupFrequency.ON_SYNC, BackupFrequency.EVERY_15_MINUTES, BackupFrequency.EVERY_30_MINUTES,
                BackupFrequency.EVERY_HOUR, BackupFrequency.EVERY_6_HOURS, BackupFrequency.EVERY_12_HOURS, BackupFrequency.DAILY,
            ),
            BackupFrequency.entries,
        )
        assertEquals(listOf(15L, 30L, 60L, 360L, 720L, 1440L), BackupFrequency.entries.mapNotNull { it.periodMinutes })
    }

    @Test fun `a stored frequency comes back as it was saved`() {
        for (f in BackupFrequency.entries) assertEquals(f, BackupFrequency.of(f.name))
    }

    @Test fun `the default keep is seven, and the choices are five, seven, ten and twenty`() {
        assertEquals(7, BackupKeep.DEFAULT)
        assertEquals(listOf(5, 7, 10, 20), BackupKeep.CHOICES)
        assertTrue(BackupKeep.DEFAULT in BackupKeep.CHOICES)
        assertEquals(7, BackupState(null, null, null, null, null).keep)
        assertTrue(BackupState(null, null, null, null, null).cleanup)
    }

    @Test fun `a stored keep that isn't a choice is the default`() {
        assertEquals(7, BackupKeep.of(null))
        assertEquals(7, BackupKeep.of(3))
        assertEquals(20, BackupKeep.of(20))
        assertEquals(7, BackupKeep.of(0))
    }
}
