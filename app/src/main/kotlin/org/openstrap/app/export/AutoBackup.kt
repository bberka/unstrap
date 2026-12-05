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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.openstrap.app.OpenStrapApp
import org.openstrap.app.data.BackupRepository
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.BackupFailure
import org.openstrap.app.data.settings.BackupFrequency
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.StrapController
import org.openstrap.app.device.WorkoutState
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Automatic backup: the same zip as Save a copy (every table and the settings) goes into a folder the user chose, which
 * Google Drive, Nextcloud or Syncthing may keep somewhere else too. How often is the user's [BackupFrequency]: daily
 * (while charging), after each strap sync, or every 15 minutes to 12 hours. Written under a temporary name and renamed
 * when complete ([BackupFiles]). With cleanup on, all but the newest [org.openstrap.app.data.settings.BackupState.keep]
 * are deleted after each run. Never while a workout records: the run waits and tries again. A failure is kept for the
 * You page to say, never a notification. [restored] and [workout] are the workout session's, so a backup never runs
 * beside a recording.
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
        val backup = settings.backup.first()
        val folder = backup.folder ?: return@exclusive Outcome.Off
        // Until the session has looked for a workout left recording, Idle doesn't mean none.
        withTimeoutOrNull(10_000) { restored.first { it } }
        if (workout.value is WorkoutState.Recording) return@exclusive Outcome.Recording
        val now = System.currentTimeMillis() / 1000
        catching {
            val name = withContext(Dispatchers.IO) { write(Uri.parse(folder), backup.cleanup, backup.keep) }
            settings.setBackupDone(now)
            Outcome.Done(name)
        }.getOrElse { e ->
            val failure = (e as? Failed)?.failure ?: BackupFiles.classify(e)
            if (e !is Failed) Log.w("unstrap", "backup: failed ($failure): $e")
            settings.setBackupFailed(failure, now)
            Outcome.Failed(failure)
        }
    }

    /** One backup now, the way the schedule makes them. During a workout it waits for the end instead, through WorkManager. */
    suspend fun runNow(): Outcome = run().also { if (it == Outcome.Recording) afterWorkout(context) }

    /**
     * Automatic backup into the folder [uri] the user just picked: keeps the right to write there across restarts, lets
     * go of the folder before and starts the schedule. False, with nothing changed, when Android won't keep the right.
     */
    suspend fun chooseFolder(uri: Uri): Boolean {
        val kept = runCatching { context.contentResolver.takePersistableUriPermission(uri, FOLDER_ACCESS) }
        kept.onFailure { Log.w("unstrap", "backup: folder permission not kept: $it") }
        if (kept.isFailure) return false
        val before = settings.backup.first().folder
        if (before != null && before != uri.toString()) releaseFolder(before)
        val name = withContext(Dispatchers.IO) { runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull() }
        settings.setBackupFolder(uri.toString(), name)
        schedule(context, settings.backup.first().frequency)
        return true
    }

    /** Stops automatic backup and lets go of its folder. The backups already there stay. */
    suspend fun turnOff() {
        cancel(context)
        settings.backup.first().folder?.let(::releaseFolder)
        settings.clearBackup()
    }

    /** How often automatic backup runs. When it's on, the schedule changes now. */
    suspend fun setFrequency(frequency: BackupFrequency) {
        settings.setBackupFrequency(frequency)
        if (settings.backup.first().on) schedule(context, frequency)
    }

    suspend fun setCleanup(on: Boolean) = settings.setBackupCleanup(on)

    suspend fun setKeep(keep: Int) = settings.setBackupKeep(keep)

    private fun releaseFolder(folder: String) {
        runCatching { context.contentResolver.releasePersistableUriPermission(folder.toUri(), FOLDER_ACCESS) }
    }

    private class Failed(val failure: BackupFailure) : Exception(failure.name)

    private suspend fun write(folder: Uri, cleanup: Boolean, keep: Int): String {
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.none { it.uri == folder && it.isWritePermission }) throw Failed(BackupFailure.PermissionLost)
        val dir = DocumentFile.fromTreeUri(context, folder)
        if (dir == null || !dir.exists() || !dir.isDirectory) throw Failed(BackupFailure.FolderGone)
        val at = LocalDateTime.now(zone).truncatedTo(ChronoUnit.SECONDS)
        val name = BackupFiles.name(at)
        // What a run that died part way left.
        dir.listFiles().filter { it.name?.let(BackupFiles::isTemp) == true }.forEach { it.delete() }

        val temp = dir.createFile(TEMP_MIME, BackupFiles.tempName(at)) ?: throw Failed(BackupFailure.CantWrite)
        var written = false
        try {
            (resolver.openOutputStream(temp.uri, "w") ?: throw Failed(BackupFailure.CantWrite)).use { backups.writeZip(it) }
            // A second backup with the same name (the same second) replaces the first, but only once the new one is in
            // place: the old one is moved aside, and put back if the new one can't be written. A provider that can't
            // rename deletes it first, as before: the new one is complete by then.
            val aside = BackupFiles.asideName(at)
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

        if (cleanup) {
            for (old in BackupFiles.toDelete(dir.listFiles().mapNotNull { it.name }, keep, justWritten = name)) {
                dir.findFile(old)?.delete()
            }
        }
        return name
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
        private const val PERIODIC = "auto-backup"
        /** The On sync backup, waiting out the quiet time after a sync ([BackupOnSync]). */
        internal const val SYNC_WORK = "auto-backup-sync"
        private const val AFTER_WORKOUT = "auto-backup-retry"
        private const val TEMP_MIME = "application/octet-stream"
        private const val ZIP_MIME = "application/zip"
        private const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /**
         * Starts automatic backup at [frequency]: a timed one as a periodic WorkManager job (daily needs charging, all
         * need a battery that isn't low), replacing any earlier schedule. On sync has no timer: [BackupOnSync] queues it.
         */
        fun schedule(context: Context, frequency: BackupFrequency) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork(SYNC_WORK)
            val minutes = frequency.periodMinutes
            if (minutes == null) {
                work.cancelUniqueWork(PERIODIC)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiresCharging(frequency.needsCharging)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<BackupWorker>(minutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                // The first timed run waits a whole period: a periodic job otherwise runs at once, beside the
                // "Back up now" that choosing a folder does, and the second file takes a kept backup's place.
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.REPLACE, request)
        }

        /** Back up now, asked during a workout: runs once it's over, trying again every half hour until then. */
        fun afterWorkout(context: Context) {
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(AFTER_WORKOUT, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            WorkManager.getInstance(context).cancelUniqueWork(SYNC_WORK)
            WorkManager.getInstance(context).cancelUniqueWork(AFTER_WORKOUT)
        }
    }
}

/**
 * On sync: queues a backup after each strap sync while the frequency is [BackupFrequency.ON_SYNC]. The sync's end waits
 * [QUIET_MS] for the syncs that follow it, so back-to-back syncs make one backup. Runs through [BackupWorker], as the
 * timed ones do, and never throws: a failure is logged.
 */
class BackupOnSync(
    private val context: Context,
    private val settings: SettingsStore,
    strap: StrapController,
    /** The app's scope ([org.openstrap.app.AppContainer.appScope]): the queueing outlives any screen. */
    scope: CoroutineScope,
) {
    init {
        scope.launch { strap.syncEnded.collect { syncEnded() } }
    }

    private suspend fun syncEnded() {
        catching {
            val backup = settings.backup.first()
            if (!backup.on || backup.frequency != BackupFrequency.ON_SYNC) return@catching
            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setInitialDelay(QUIET_MS, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            // KEEP: a backup already waiting reads the folder when it runs, so it covers this sync too.
            WorkManager.getInstance(context).enqueueUniqueWork(AutoBackup.SYNC_WORK, ExistingWorkPolicy.KEEP, request)
        }.onFailure { Log.w("unstrap", "backup: on sync not queued: $it") }
    }

    companion object {
        /** How long after a sync's end the backup waits, so the syncs right after it count as one. */
        const val QUIET_MS = 60_000L
    }
}

/** The automatic backup's worker, timed or On sync; a workout recording sends it back to wait. */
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
