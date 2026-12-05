package org.openstrap.app.export

import org.openstrap.app.data.settings.BackupFailure
import org.openstrap.app.data.settings.BackupKeep
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The names automatic backup writes into the folder the user chose, and which of them it may delete. A backup is
 * written under a temporary name first and renamed when complete, so a file named like a backup is always whole. Only
 * files with exactly these names are ever deleted: anything else in the folder is the user's.
 */
object BackupFiles {
    // Before the app was renamed unstrap its backups were "OpenStrap-backup-<date>". Both stay ours, so old backups are
    // still found, kept in the count and deleted in turn. Backups from before the time was in the name are date-only.
    private val BACKUP = Regex("""^(?:unstrap|OpenStrap)-backup-(\d{4}-\d{2}-\d{2})(?:-(\d{6}))?\.zip$""")
    private val TEMP = Regex("""^(?:unstrap|OpenStrap)-backup-\d{4}-\d{2}-\d{2}(?:-\d{6})?(?:-previous)?\.part$""")
    private val STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd-HHmmss")

    /**
     * "unstrap-backup-2026-10-29-031200.zip": the day and the second it was taken, so several backups a day, even a
     * "Back up now" beside a timed one, are separate files.
     */
    fun name(at: LocalDateTime): String = "unstrap-backup-${at.format(STAMP)}.zip"

    /** The name a backup is written under until it is complete. Not .zip, so no provider adds an extension to it. */
    fun tempName(at: LocalDateTime): String = "unstrap-backup-${at.format(STAMP)}.part"

    /** The name the earlier backup of the same second waits under while its replacement is put in place. Counts as a temp. */
    fun asideName(at: LocalDateTime): String = "unstrap-backup-${at.format(STAMP)}-previous.part"

    /** When [name] was taken, or null when it isn't one of ours. A date-only backup counts as taken at midnight. */
    fun whenOf(name: String): LocalDateTime? {
        val (date, time) = BACKUP.matchEntire(name)?.destructured ?: return null
        return runCatching { LocalDateTime.parse("$date-${time.ifEmpty { "000000" }}", STAMP) }.getOrNull()
    }

    /** A half-written backup left by a run that died part way. */
    fun isTemp(name: String): Boolean = TEMP.matches(name)

    /**
     * Of the names in the folder, the backups cleanup deletes: every one of ours but the [keep] newest, by when each was
     * taken. A backup is never deleted, not even when the phone's clock was set back, so [justWritten], the one just
     * made, always stays and counts among the [keep]. Nothing else is ever returned, temp files included.
     */
    fun toDelete(names: List<String>, keep: Int = BackupKeep.DEFAULT, justWritten: String? = null): List<String> {
        val ranked = names.mapNotNull { n -> whenOf(n)?.let { n to it } }
            .sortedWith(compareByDescending<Pair<String, LocalDateTime>> { it.second }.thenBy { it.first })
            .map { it.first }
        val newest = justWritten?.takeIf { it in ranked }
        val room = if (newest == null) keep else keep - 1
        val kept = ranked.filter { it != newest }.take(room.coerceAtLeast(0)).toSet() + listOfNotNull(newest)
        return ranked.filter { it !in kept }
    }

    /** What an exception thrown while writing means for the user. */
    // An early return per cause reads as the list of causes it is.
    @Suppress("ReturnCount")
    fun classify(e: Throwable): BackupFailure {
        var t: Throwable? = e
        while (t != null) {
            if (t is SecurityException) return BackupFailure.PermissionLost
            val m = t.message.orEmpty()
            if ("ENOSPC" in m || "No space" in m || "EDQUOT" in m) return BackupFailure.NoSpace
            if (t is java.io.FileNotFoundException) return BackupFailure.FolderGone
            t = t.cause
        }
        return if (e is IOException) BackupFailure.CantWrite else BackupFailure.Other
    }
}
