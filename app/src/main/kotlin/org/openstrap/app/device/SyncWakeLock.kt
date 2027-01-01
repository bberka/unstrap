package org.openstrap.app.device

import android.content.Context
import android.os.PowerManager

/**
 * [SyncCoordinator.Awake] as partial wake locks, one a hold: a ping's wait and a running sync overlap, and neither may
 * let the other's go. Each ends by itself.
 */
internal class SyncWakeLock(context: Context) : SyncCoordinator.Awake {
    private val power = context.getSystemService(PowerManager::class.java)

    override fun hold(ms: Long): SyncCoordinator.Hold {
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "unstrap:sync").apply { setReferenceCounted(false) }
        lock.acquire(ms)
        return SyncCoordinator.Hold { if (lock.isHeld) lock.release() }
    }
}
