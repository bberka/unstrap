package org.openstrap.app.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.openstrap.app.OpenStrapApp
import org.openstrap.app.data.BackupRepository
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.WorkoutState
import androidx.work.WorkInfo
import org.openstrap.app.data.settings.BackupEvery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import org.openstrap.app.data.settings.BackupFailure

/**
 * Automatic backup: every day or week while the phone charges, or after each sync ([BackupEvery]), the same zip as Save
 * a copy (every table and the settings) goes into a folder the user chose, which Google Drive, Nextcloud or Syncthing
 * may keep somewhere else too. One file a day, written under a temporary name and renamed when complete
 * ([BackupFiles]); older ones are deleted past the [BackupKeep] choice. Never while a workout records: the run waits and
 * tries again. A failure is kept for the You page to say, never a notification.
 * [restored] and [workout] are the workout session's, so a backup never runs beside a recording.
 */
class AutoBackup(
    private val context: Context,
    private val settings: SettingsStore,
    private val restored: Flow<Boolean>,
    private val workout: StateFlow<WorkoutState>,
    private val backups: BackupRepository,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {

    sealed interface Outcome {
        /** Written, as [name]. */
        data class Done(val name: String) : Outcome
        /** A workout is recording: nothing written, try again later. */
        data object Recording : Outcome
        /** Automatic backup is off. */
        data object Off : Outcome
        data class Failed(val failure: BackupFailure) : Outcome
    }

    suspend fun run(): Outcome = DataJobs.exclusive {
        val folder = settings.backup.first().folder ?: return@exclusive Outcome.Off
        // Until the session has looked for a workout left recording, Idle doesn't mean none.
        withTimeoutOrNull(10_000) { restored.first { it } }
        if (workout.value is WorkoutState.Recording) return@exclusive Outcome.Recording
        val now = System.currentTimeMillis() / 1000
        catching {
            val name = withContext(Dispatchers.IO) { write(Uri.parse(folder)) }
            settings.setBackupDone(now)
            Outcome.Done(name)
        }.getOrElse { e ->
            val failure = (e as? Failed)?.failure ?: BackupFiles.classify(e)
            if (e !is Failed) Log.w("unstrap", "backup: failed ($failure): $e")
            settings.setBackupFailed(failure, now)
            Outcome.Failed(failure)
        }
    }

    /** One backup now, the daily one's way. During a workout it waits for the end instead, through WorkManager. */
    suspend fun runNow(): Outcome = run().also { if (it == Outcome.Recording) afterWorkout(context) }

    /**
     * Automatic backup into the folder [uri] the user just picked: keeps the right to write there across restarts, lets
     * go of the folder before and starts the daily backup. False, with nothing changed, when Android won't keep the right.
     */
    suspend fun chooseFolder(uri: Uri): Boolean {
        val kept = runCatching { context.contentResolver.takePersistableUriPermission(uri, FOLDER_ACCESS) }
        kept.onFailure { Log.w("unstrap", "backup: folder permission not kept: $it") }
        if (kept.isFailure) return false
        val before = settings.backup.first().folder
        if (before != null && before != uri.toString()) releaseFolder(before)
        val name = withContext(Dispatchers.IO) { runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull() }
        settings.setBackupFolder(uri.toString(), name)
        schedule(context, settings.backup.first().every)
        return true
    }

    /** The new choice, with the schedule that goes with it while backup is on. */
    suspend fun setEvery(every: BackupEvery) {
        settings.setBackupEvery(every)
        if (settings.backup.first().on) schedule(context, every)
    }

    /** The names in the backup folder and today, for saying how many a smaller Keep deletes. None when it can't be read. */
    suspend fun folderFiles(): Pair<List<String>, LocalDate> {
        val folder = settings.backup.first().folder ?: return emptyList<String>() to LocalDate.now(zone)
        val names = withContext(Dispatchers.IO) {
            runCatching { DocumentFile.fromTreeUri(context, folder.toUri())?.listFiles()?.filter { it.isFile }?.mapNotNull { it.name } }
                .getOrNull().orEmpty()
        }
        return names to LocalDate.now(zone)
    }

    /** Stops automatic backup and lets go of its folder. The backups already there stay. */
    suspend fun turnOff() {
        cancel(context)
        settings.backup.first().folder?.let(::releaseFolder)
        settings.clearBackup()
    }

    private fun releaseFolder(folder: String) {
        runCatching { context.contentResolver.releasePersistableUriPermission(folder.toUri(), FOLDER_ACCESS) }
    }

    private class Failed(val failure: BackupFailure) : Exception(failure.name)

    private suspend fun write(folder: Uri): String {
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.none { it.uri == folder && it.isWritePermission }) throw Failed(BackupFailure.PermissionLost)
        val dir = DocumentFile.fromTreeUri(context, folder)
        if (dir == null || !dir.exists() || !dir.isDirectory) throw Failed(BackupFailure.FolderGone)
        val today = LocalDate.now(zone)
        val name = BackupFiles.name(today)
        clearLeftovers(dir)

        val temp = dir.createFile(TEMP_MIME, BackupFiles.tempName(today)) ?: throw Failed(BackupFailure.CantWrite)
        var written = false
        try {
            (resolver.openOutputStream(temp.uri, "w") ?: throw Failed(BackupFailure.CantWrite)).use { backups.writeZip(it) }
            // A second run on the same day replaces the first, but only once the new one is in place: the old one is
            // moved aside, and put back if the new one can't be written. A provider that can't rename deletes it first,
            // as before: the new one is complete by then.
            val aside = BackupFiles.asideName(today)
            val previous = dir.findFile(name)
            val movedAside = previous != null && previous.renameTo(aside)
            if (previous != null && !movedAside && !previous.delete()) throw Failed(BackupFailure.CantWrite)
            var installed = false
            try {
                if (!temp.renameTo(name)) copyAs(dir, temp, name)
                installed = true
            } finally {
                if (!installed && movedAside) runCatching { dir.findFile(aside)?.renameTo(name) }
            }
            dir.findFile(aside)?.let(::deleteQuietly)
            written = true
        } finally {
            // Failed or cancelled part way: the temp copy goes, and the failure itself is what's reported.
            if (!written) deleteQuietly(temp)
        }

        prune(dir, name)
        return name
    }

    /** Deletes what's past the Keep choice, only after [written] is in place and never while a workout records. */
    private suspend fun prune(dir: DocumentFile, written: String) {
        val keep = settings.backup.first().keep
        if (workout.value is WorkoutState.Recording) return
        val names = dir.listFiles().filter { it.isFile }.mapNotNull { it.name }
        for (old in BackupFiles.toDelete(names, keep.count, written)) dir.findFile(old)?.let(::deleteQuietly)
    }

    /** For a provider that can't rename: the complete temp copied to [name], then deleted. A failed copy leaves nothing. */
    private fun copyAs(dir: DocumentFile, temp: DocumentFile, name: String) {
        val resolver = context.contentResolver
        val target = dir.createFile(ZIP_MIME, name) ?: throw Failed(BackupFailure.CantWrite)
        var copied = false
        try {
            val input = resolver.openInputStream(temp.uri)
            val output = input?.let { resolver.openOutputStream(target.uri, "w") }
            if (input == null || output == null) {
                input?.close()
                throw Failed(BackupFailure.CantWrite)
            }
            input.use { i -> output.use { i.copyTo(it) } }
            copied = true
        } finally {
            if (!copied) deleteQuietly(target)
        }
        temp.delete()
    }

    private fun deleteQuietly(file: DocumentFile) {
        runCatching { file.delete() }.onFailure { Log.w("unstrap", "backup: ${file.name} not deleted: $it") }
    }

    companion object {
        private const val DAYS_PER_WEEK = 7L
        /** The timed work, daily or weekly. The name is from when it was only daily. */
        private const val DAILY = "auto-backup"
        const val AFTER_SYNC = "auto-backup-after-sync"
        private const val AFTER_WORKOUT = "auto-backup-retry"
        private const val TEMP_MIME = "application/octet-stream"
        private const val ZIP_MIME = "application/zip"
        private const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /**
         * The timed backup [every] asks for, keeping its place when already scheduled. After each sync has none:
         * [BackupAfterSync] queues those.
         */
        fun schedule(context: Context, every: BackupEvery) {
            val work = WorkManager.getInstance(context)
            if (every == BackupEvery.SYNC) {
                work.cancelUniqueWork(DAILY)
                return
            }
            work.cancelUniqueWork(AFTER_SYNC)
            val request = PeriodicWorkRequestBuilder<BackupWorker>(if (every == BackupEvery.WEEK) DAYS_PER_WEEK else 1L, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                .build()
            work.enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Back up now, asked during a workout: runs once it's over, trying again every half hour until then. */
        fun afterWorkout(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(AFTER_WORKOUT, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(DAILY)
            WorkManager.getInstance(context).cancelUniqueWork(AFTER_WORKOUT)
            WorkManager.getInstance(context).cancelUniqueWork(AFTER_SYNC)
        }
    }
}

/** What a run that died part way left. A backup it had moved aside, with nothing in its place, is put back. */
private fun clearLeftovers(dir: DocumentFile) {
    for (left in dir.listFiles().filter { it.isFile && it.name?.let(BackupFiles::isTemp) == true }) {
        val was = left.name?.let(BackupFiles::asideOf)
        if (was == null || dir.findFile(was) != null || !left.renameTo(was)) left.delete()
    }
}

/** How long a backup that couldn't run waits before the next try. */
private const val RETRY_MINUTES = 30L

/**
 * Backup after each sync: queues one for [QUIET_MS] after the last sync ended, and at least [GAP_MS] after the last
 * backup. It doesn't wait for charging, only for the battery not to be low.
 */
class BackupAfterSync(
    private val context: Context,
    private val settings: SettingsStore,
    syncEnded: Flow<Unit>,
    scope: CoroutineScope,
) {
    init {
        scope.launch { syncEnded.collect { queue() } }
    }

    private suspend fun queue() {
        catching {
            val backup = settings.backup.first()
            if (!backup.on || backup.every != BackupEvery.SYNC) return@catching
            val work = WorkManager.getInstance(context)
            val states = work.getWorkInfosForUniqueWorkFlow(AutoBackup.AFTER_SYNC).first().map { it.state }
            val policy = policy(states) ?: return@catching
            val running = WorkInfo.State.RUNNING in states
            val delay = if (running) GAP_MS else delayMs(System.currentTimeMillis(), backup.lastDone?.times(MS_PER_SECOND))
            work.enqueueUniqueWork(
                AutoBackup.AFTER_SYNC, policy,
                OneTimeWorkRequestBuilder<BackupWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                    .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_MINUTES, TimeUnit.MINUTES)
                    .build(),
            )
        }.onFailure { Log.w("unstrap", "backup: not queued after the sync: $it") }
    }

    companion object {
        /** A sync's end waits this long for the syncs that follow it, as the Health Connect write does. */
        const val QUIET_MS = 60_000L

        /** And backs up at most this often, however often the strap syncs. */
        const val GAP_MS = 15 * 60_000L

        private const val MS_PER_SECOND = 1000L

        /** How long after a sync ending at [nowMs] to back up, the last backup done at [lastMs]. */
        fun delayMs(nowMs: Long, lastMs: Long?): Long = maxOf(QUIET_MS, lastMs?.let { it + GAP_MS - nowMs } ?: 0L)

        /**
         * How a sync's backup joins what's queued in [states]. One still waiting is replaced, so it waits from the latest
         * sync. A running one is never cut off: the next follows it. Null when that next one is already queued.
         */
        fun policy(states: List<WorkInfo.State>): ExistingWorkPolicy? = when {
            WorkInfo.State.RUNNING !in states -> ExistingWorkPolicy.REPLACE
            WorkInfo.State.BLOCKED in states -> null
            else -> ExistingWorkPolicy.APPEND_OR_REPLACE
        }
    }
}

/** Automatic backup's worker ([AutoBackup.schedule], [BackupAfterSync]); a workout recording sends it back to wait. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as OpenStrapApp).container
        val backup = AutoBackup(
            applicationContext, container.settings, container.workout.restored, container.workout.state, container.backups,
        )
        // A failure is kept for the You page, and the next run tries again.
        return when (backup.run()) {
            AutoBackup.Outcome.Recording -> Result.retry()
            else -> Result.success()
        }
    }
}
