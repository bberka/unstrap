package org.openstrap.app.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.openstrap.app.data.settings.BackupFailure
import org.openstrap.app.data.settings.BackupKeep

class BackupFilesTest {
    private val day = LocalDate.of(2026, 10, 29)

    private fun at(h: Int, m: Int = 0, s: Int = 0, d: LocalDate = day): LocalDateTime = LocalDateTime.of(d, LocalTime.of(h, m, s))

    /** Backups made [n] hours after midnight of [day], the way the app names them. */
    private fun hourly(n: Int): List<String> = (0 until n).map { BackupFiles.name(at(0).plusHours(it.toLong())) }

    @Test fun `a backup is named by the second it was taken, and its temp names are never backups`() {
        assertEquals("unstrap-backup-2026-10-29-031200.zip", BackupFiles.name(at(3, 12)))
        assertEquals(at(3, 12), BackupFiles.whenOf(BackupFiles.name(at(3, 12))))
        assertNull(BackupFiles.whenOf(BackupFiles.tempName(at(3, 12))))
        assertTrue(BackupFiles.isTemp(BackupFiles.tempName(at(3, 12))))
        assertFalse(BackupFiles.isTemp(BackupFiles.name(at(3, 12))))
    }

    @Test fun `the name an old backup waits under is a temp, never a backup`() {
        assertTrue(BackupFiles.isTemp(BackupFiles.asideName(at(3, 12))))
        assertNull(BackupFiles.whenOf(BackupFiles.asideName(at(3, 12))))
        assertTrue(BackupFiles.toDelete(listOf(BackupFiles.asideName(at(3, 12)))).isEmpty())
    }

    @Test fun `only our own names count as backups`() {
        for (name in listOf(
            "unstrap-backup-2026-10-29-031200 (1).zip", "unstrap-backup-2026-10-29-03120.zip",
            "unstrap-backup-2026-10-29-031200.zip.bak", "unstrap-backup-2026-10-29-256100.zip", "unstrap-backup-2026-13-40.zip",
            "unstrap-backup-2026-10-29 (1).zip", "Unstrap-backup-2026-10-29.zip", "unstrap-backup-2026-10-29.zip.bak",
            "unstrap-backup-2026-10-29-031200.part", "OpenStrap-backup-2026-10-29-031200 (1).zip",
            "openstrap-backup-2026-10-29.zip", "OpenStrap-backup-2026-13-40.zip", "openstrap-export.zip", "notes.txt", "",
        )) assertNull(name, BackupFiles.whenOf(name))
    }

    @Test fun `backups from before the rename and before the time was kept are still ours, taken at midnight`() {
        assertEquals(day.atStartOfDay(), BackupFiles.whenOf("OpenStrap-backup-2026-10-29.zip"))
        assertEquals(day.atStartOfDay(), BackupFiles.whenOf("unstrap-backup-2026-10-29.zip"))
        assertEquals(at(3, 12), BackupFiles.whenOf("OpenStrap-backup-2026-10-29-031200.zip"))
        assertTrue(BackupFiles.isTemp("OpenStrap-backup-2026-10-29.part"))
        assertTrue(BackupFiles.isTemp("OpenStrap-backup-2026-10-29-031200.part"))
    }

    @Test fun `cleanup keeps the newest by when they were taken, whatever their names, and deletes the rest`() {
        val legacyOld = "OpenStrap-backup-2026-10-01.zip"
        val legacyDay = "unstrap-backup-2026-10-02.zip"
        val sameDayEarly = BackupFiles.name(at(3, 12))
        val sameDayMid = BackupFiles.name(at(10))
        val sameDayLate = BackupFiles.name(at(15, 30))
        val sameDayLast = BackupFiles.name(at(23, 59, 59))
        val nextDay = BackupFiles.name(at(1, d = day.plusDays(1)))
        val last = BackupFiles.name(at(12, d = day.plusDays(2)))
        val names = listOf(legacyOld, legacyDay, sameDayEarly, sameDayMid, sameDayLate, sameDayLast, nextDay, last).shuffled()

        // The five newest: the last two days' and the three latest of the 29th. The 29th's earliest, and the two old
        // date-only backups, which are taken at midnight, go.
        assertEquals(setOf(sameDayEarly, legacyDay, legacyOld), BackupFiles.toDelete(names, keep = 5).toSet())
    }

    @Test fun `a date-only backup is older than every backup of its day`() {
        val legacy = "unstrap-backup-2026-10-29.zip"
        val stamped = BackupFiles.name(at(0, 0, 1))
        assertEquals(listOf(legacy), BackupFiles.toDelete(listOf(stamped, legacy), keep = 1))
    }

    @Test fun `cleanup never deletes anything that isn't one of ours`() {
        val others = listOf(
            "photo.jpg", "openstrap-export.zip", "notes.txt",
            "unstrap-backup-2026-10-29-031200 (1).zip", "unstrap-backup-2026-10-29-031200.part",
            "unstrap-backup-2026-10-29-031200-previous.part", "OpenStrap-backup-2026-10-29.zip.bak",
            "OpenStrap-backup-2026-10-29 (1).zip", "unstrap-backup-2026-10-29-03120.zip",
        )
        val backups = hourly(10)
        val deleted = BackupFiles.toDelete((backups + others).shuffled(), keep = 7)
        assertEquals(backups.take(3).toSet(), deleted.toSet())
        assertTrue(deleted.none { it in others })
    }

    @Test fun `each choice of how many to keep keeps exactly that many`() {
        val backups = hourly(30)
        for (keep in BackupKeep.CHOICES) {
            assertEquals("keep $keep", 30 - keep, BackupFiles.toDelete(backups.shuffled(), keep).size)
        }
    }

    @Test fun `a gap in the days still keeps the newest files, not the last few days`() {
        val days = listOf(0L, 1, 5, 9, 20, 30, 40, 50, 60)
        val deleted = BackupFiles.toDelete(days.map { BackupFiles.name(at(3, d = day.minusDays(it))) }.shuffled(), keep = 7)
        assertEquals(
            setOf(BackupFiles.name(at(3, d = day.minusDays(50))), BackupFiles.name(at(3, d = day.minusDays(60)))),
            deleted.toSet(),
        )
    }

    @Test fun `seven or fewer backups delete nothing`() {
        assertEquals(emptyList<String>(), BackupFiles.toDelete(hourly(7)))
        assertEquals(emptyList<String>(), BackupFiles.toDelete(listOf("photo.jpg")))
    }

    @Test fun `the backup just written is never deleted, even when the clock was set back`() {
        val earlier = BackupFiles.name(at(9, d = LocalDate.of(2020, 1, 1)))
        val written = hourly(7) + earlier
        val deleted = BackupFiles.toDelete(written, keep = 7, justWritten = earlier)
        assertFalse(earlier in deleted)
        // The newest six of the others and the one just written stay: the oldest of the others goes.
        assertEquals(listOf(BackupFiles.name(at(0))), deleted)
    }

    @Test fun `the backup just written counts among the ones kept`() {
        val backups = hourly(10)
        val deleted = BackupFiles.toDelete(backups, keep = 7, justWritten = backups.last())
        assertEquals(backups.take(3).toSet(), deleted.toSet())
        assertFalse(backups.last() in deleted)
    }

    @Test fun `failures say what went wrong`() {
        assertEquals(BackupFailure.PermissionLost, BackupFiles.classify(SecurityException("Permission Denial")))
        assertEquals(BackupFailure.NoSpace, BackupFiles.classify(IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(BackupFailure.NoSpace, BackupFiles.classify(RuntimeException(IOException("No space left on device"))))
        assertEquals(BackupFailure.FolderGone, BackupFiles.classify(FileNotFoundException("Missing file for primary:Backups")))
        assertEquals(BackupFailure.CantWrite, BackupFiles.classify(IOException("Broken pipe")))
        assertEquals(BackupFailure.Other, BackupFiles.classify(IllegalStateException("odd")))
    }
}
