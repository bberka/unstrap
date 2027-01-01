package org.openstrap.app.export

import org.openstrap.app.data.settings.BackupFailure
import java.io.IOException
import java.time.LocalDate

/**
 * The names automatic backup writes into the folder the user chose, and which of them it may delete. A backup is
 * written under a temporary name first and renamed when complete, so a file named like a backup is always whole. Only
 * files with exactly these names are ever deleted: anything else in the folder is the user's.
 */
object BackupFiles {
    // Before the app was renamed unstrap its backups were "OpenStrap-backup-<date>". Both stay ours, so old backups are
    // still found, kept in the count and deleted in turn.
    private val BACKUP = Regex("""^(?:unstrap|OpenStrap)-backup-(\d{4}-\d{2}-\d{2})\.zip$""")
    private val ASIDE = Regex("""^((?:unstrap|OpenStrap)-backup-\d{4}-\d{2}-\d{2})-previous\.part$""")
    private val TEMP = Regex("""^(?:unstrap|OpenStrap)-backup-\d{4}-\d{2}-\d{2}(?:-previous)?\.part$""")

    /** "unstrap-backup-2026-10-29.zip". */
    fun name(date: LocalDate): String = "unstrap-backup-$date.zip"

    /** The name a backup is written under until it is complete. Not .zip, so no provider adds an extension to it. */
    fun tempName(date: LocalDate): String = "unstrap-backup-$date.part"

    /** The name the earlier backup of the same day waits under while its replacement is put in place. Counts as a temp. */
    fun asideName(date: LocalDate): String = "unstrap-backup-$date-previous.part"

    /** The day a backup file was made, or null when [name] isn't one of ours. */
    fun dateOf(name: String): LocalDate? =
        BACKUP.matchEntire(name)?.groupValues?.get(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** A half-written backup left by a run that died part way. */
    fun isTemp(name: String): Boolean = TEMP.matches(name)

    /** The name a "-previous" temp was moved aside from, or null when [name] isn't one. */
    fun asideOf(name: String): String? = ASIDE.matchEntire(name)?.let { "${it.groupValues[1]}.zip" }

    /**
     * Of the names in the folder, the backups to delete once [written] is in place: every one of ours but it and the
     * newest, [keep] in all. Null [keep] is everything. [written] stays even when the folder holds files dated later.
     */
    fun toDelete(names: List<String>, keep: Int?, written: String): List<String> {
        if (keep == null) return emptyList()
        val others = names.filter { it != written }.mapNotNull { n -> dateOf(n)?.let { n to it } }
        return others.sortedByDescending { it.second }.drop((keep - 1).coerceAtLeast(0)).map { it.first }
    }

    /**
     * How many of the folder's backups go after the next one, for [keep]. The next one replaces today's file only when
     * backup follows each sync and [today]'s is already there; else it's one more.
     */
    fun goingNext(names: List<String>, keep: Int?, today: LocalDate, replacesToday: Boolean): Int {
        if (keep == null) return 0
        val ours = names.mapNotNull(::dateOf)
        val after = ours.size + if (replacesToday && today in ours) 0 else 1
        return (after - keep).coerceAtLeast(0)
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
