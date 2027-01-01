package org.openstrap.app.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDate
import org.openstrap.app.data.settings.BackupFailure
import org.openstrap.app.data.settings.BackupKeep

class BackupFilesTest {
    private val day = LocalDate.of(2026, 10, 29)

    @Test fun `a backup is named by its day, and its temp name is never one`() {
        assertEquals("unstrap-backup-2026-10-29.zip", BackupFiles.name(day))
        assertEquals(day, BackupFiles.dateOf(BackupFiles.name(day)))
        assertNull(BackupFiles.dateOf(BackupFiles.tempName(day)))
        assertTrue(BackupFiles.isTemp(BackupFiles.tempName(day)))
        assertFalse(BackupFiles.isTemp(BackupFiles.name(day)))
    }

    @Test fun `the name an old backup waits under is a temp, never a backup`() {
        assertTrue(BackupFiles.isTemp(BackupFiles.asideName(day)))
        assertNull(BackupFiles.dateOf(BackupFiles.asideName(day)))
        assertTrue(BackupFiles.toDelete(listOf(BackupFiles.asideName(day)), 7, BackupFiles.name(day)).isEmpty())
    }

    @Test fun `only our own names count as backups`() {
        for (name in listOf(
            "unstrap-backup-2026-10-29 (1).zip", "Unstrap-backup-2026-10-29.zip", "unstrap-backup-2026-10-29.zip.bak",
            "unstrap-backup-2026-13-40.zip", "OpenStrap-backup-2026-10-29 (1).zip", "openstrap-backup-2026-10-29.zip",
            "OpenStrap-backup-2026-10-29.zip.bak", "OpenStrap-backup-2026-13-40.zip", "openstrap-export.zip", "notes.txt", "",
        )) assertNull(name, BackupFiles.dateOf(name))
    }

    @Test fun `backups from before the rename are still ours`() {
        assertEquals(day, BackupFiles.dateOf("OpenStrap-backup-2026-10-29.zip"))
        assertTrue(BackupFiles.isTemp("OpenStrap-backup-2026-10-29.part"))
    }

    @Test fun `old and new names count together, the seven newest kept whatever their name`() {
        val old = (5L until 10).map { "OpenStrap-backup-${day.minusDays(it)}.zip" }
        val new = (0L until 5).map { BackupFiles.name(day.minusDays(it)) }
        assertEquals(old.drop(2).toSet(), BackupFiles.toDelete((old + new).shuffled(), 7, new.first()).toSet())
    }

    @Test fun `retention keeps the seven newest and deletes only ours`() {
        val backups = (0L until 10).map { BackupFiles.name(day.minusDays(it)) }.shuffled()
        val others = listOf("openstrap-export.zip", "unstrap-backup-2020-01-01 (1).zip", "OpenStrap-backup-2020-01-01 (1).zip", "photo.jpg", BackupFiles.tempName(day))
        val deleted = BackupFiles.toDelete(backups + others, 7, BackupFiles.name(day))
        assertEquals((7L until 10).map { BackupFiles.name(day.minusDays(it)) }.toSet(), deleted.toSet())
        assertEquals(3, deleted.size)
    }

    @Test fun `seven or fewer backups delete nothing`() {
        assertEquals(emptyList<String>(), BackupFiles.toDelete((0L until 7).map { BackupFiles.name(day.minusDays(it)) }, 7, BackupFiles.name(day)))
        assertEquals(emptyList<String>(), BackupFiles.toDelete(listOf("photo.jpg"), 7, BackupFiles.name(day)))
    }

    @Test fun `a gap in the days still keeps the seven newest files, not the last seven days`() {
        val days = listOf(0L, 1, 5, 9, 20, 30, 40, 50, 60)
        val deleted = BackupFiles.toDelete(days.map { BackupFiles.name(day.minusDays(it)) }, 7, BackupFiles.name(day))
        assertEquals(listOf(BackupFiles.name(day.minusDays(50)), BackupFiles.name(day.minusDays(60))), deleted)
    }

    @Test fun `each Keep choice deletes only our backups past its count`() {
        val backups = (0L until 100).map { BackupFiles.name(day.minusDays(it)) }
        val others = listOf("photo.jpg", "unstrap-backup-2020-01-01 (1).zip", "notes.zip")
        for (keep in BackupKeep.entries) {
            val deleted = BackupFiles.toDelete((backups + others).shuffled(), keep.count, backups.first())
            assertEquals(keep.name, backups.drop(keep.count ?: backups.size).toSet(), deleted.toSet())
        }
    }

    @Test fun `the backup just written stays when the folder holds later dates`() {
        val later = (1L..7).map { BackupFiles.name(day.plusDays(it)) }
        val written = BackupFiles.name(day)
        assertEquals(listOf(BackupFiles.name(day.plusDays(1))), BackupFiles.toDelete(later + written, 7, written))
    }

    @Test fun `the Keep sheet counts what the next backup will delete`() {
        val names = (1L..30).map { BackupFiles.name(day.minusDays(it)) } + "photo.jpg"
        // Today's isn't there yet: it is one more, so one more goes.
        assertEquals(24, BackupFiles.goingNext(names, 7, day, replacesToday = true))
        assertEquals(25, BackupFiles.goingNext(names + BackupFiles.name(day), 7, day.plusDays(1), replacesToday = true))
        // After each sync the next one replaces today's.
        assertEquals(23, BackupFiles.goingNext(names.drop(1) + BackupFiles.name(day), 7, day, replacesToday = true))
        assertEquals(0, BackupFiles.goingNext(names, null, day, replacesToday = false))
        assertEquals(0, BackupFiles.goingNext(names, 90, day, replacesToday = false))
    }

    @Test fun `a moved aside name gives back the one it had`() {
        assertEquals(BackupFiles.name(day), BackupFiles.asideOf(BackupFiles.asideName(day)))
        assertNull(BackupFiles.asideOf(BackupFiles.tempName(day)))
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
