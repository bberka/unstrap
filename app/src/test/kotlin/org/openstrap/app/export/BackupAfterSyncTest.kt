package org.openstrap.app.export

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupAfterSyncTest {
    @Test fun `it waits a minute after the sync, or for a quarter hour since the last backup`() {
        val now = 10_000_000L
        assertEquals(60_000L, BackupAfterSync.delayMs(now, null))
        assertEquals(60_000L, BackupAfterSync.delayMs(now, now - 3_600_000L))
        assertEquals(600_000L, BackupAfterSync.delayMs(now, now - 300_000L))
    }

    @Test fun `a sync replaces the backup still waiting, and follows one that is running`() {
        assertEquals(ExistingWorkPolicy.REPLACE, BackupAfterSync.policy(emptyList()))
        assertEquals(ExistingWorkPolicy.REPLACE, BackupAfterSync.policy(listOf(State.ENQUEUED)))
        assertEquals(ExistingWorkPolicy.REPLACE, BackupAfterSync.policy(listOf(State.SUCCEEDED)))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, BackupAfterSync.policy(listOf(State.RUNNING)))
        assertNull(BackupAfterSync.policy(listOf(State.RUNNING, State.BLOCKED)))
    }
}
