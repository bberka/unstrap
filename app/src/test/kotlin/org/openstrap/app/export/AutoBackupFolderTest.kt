package org.openstrap.app.export

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.openstrap.app.data.BackupRepository
import org.openstrap.app.data.BackupResult
import org.openstrap.app.data.settings.BackupKeep
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.testing.appWorkout
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.ZoneOffset

/** What automatic backup writes into a real folder, and above all what it deletes there (#95). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoBackupFolderTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsStore.of(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("s.preferences_pb").also { it.delete() } })
    }
    private val workout = MutableStateFlow<WorkoutState>(WorkoutState.Idle)
    private var zips = 0
    private var onWrite: () -> Unit = {}
    private val backups = object : BackupRepository {
        override suspend fun writeZip(out: OutputStream) { onWrite(); out.write("zip ${++zips}".toByteArray()) }
        override suspend fun exportCsv(to: Uri) = BackupResult.Saved
        override suspend fun importCsv(from: Uri) = BackupResult.Saved
        override suspend fun exportSettings(to: Uri) = BackupResult.Saved
        override suspend fun importSettings(from: Uri) = BackupResult.Saved
    }
    private lateinit var dir: File
    private lateinit var backup: AutoBackup
    private val today = LocalDate.now(ZoneOffset.UTC)
    private val others = listOf("photo.jpg", "notes.zip", "unstrap-backup-2020-01-01 (1).zip")

    @Before fun setUp() {
        dir = folder.newFolder("Backups")
        FolderProvider.root = dir
        val info = ProviderInfo().apply {
            authority = AUTHORITY; exported = true; grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        }
        Robolectric.buildContentProvider(FolderProvider::class.java).create(info)
        backup = AutoBackup(context, settings, flowOf(true), workout, backups, ZoneOffset.UTC)
        val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, FolderProvider.ROOT)
        context.contentResolver.takePersistableUriPermission(
            tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        runBlocking { settings.setBackupFolder(tree.toString(), "Backups") }
        others.forEach { File(dir, it).writeText("mine") }
    }

    @After fun tearDown() = scope.cancel()

    private fun old(days: Int) = (1L..days).forEach { File(dir, BackupFiles.name(today.minusDays(it))).writeText("old") }
    private fun names() = dir.list().orEmpty().toSet()
    private fun dated(days: LongRange) = days.map { BackupFiles.name(today.minusDays(it)) }.toSet()
    private suspend fun run() = assertEquals(AutoBackup.Outcome.Done(BackupFiles.name(today)), backup.run())

    @Test fun `two backups in a day leave one file, the later one`() = runBlocking {
        run()
        run()
        assertEquals(others.toSet() + BackupFiles.name(today), names())
        assertEquals("zip 2", File(dir, BackupFiles.name(today)).readText())
    }

    @Test fun `with no choice made the seven newest stay`() = runBlocking {
        old(20)
        run()
        assertEquals(others.toSet() + dated(0L..6), names())
    }

    @Test fun `every Keep choice leaves files unstrap didn't make`() = runBlocking {
        for (keep in BackupKeep.entries.reversed()) {
            old(100)
            settings.setBackupKeep(keep)
            run()
            val kept = keep.count?.let { it - 1L } ?: 100L
            assertEquals(keep.name, others.toSet() + dated(0L..kept), names())
        }
    }

    @Test fun `a folder named like a backup is left alone`() = runBlocking {
        val mine = File(dir, BackupFiles.name(today.minusDays(400))).apply { mkdir() }
        File(mine, "inside").writeText("mine")
        old(10)
        run()
        assertEquals("mine", File(mine, "inside").readText())
    }

    @Test fun `a backup that fails deletes nothing`() = runBlocking {
        old(10)
        val before = names()
        onWrite = { throw java.io.IOException("Broken pipe") }
        backup.run()
        assertEquals(before, names())
    }

    @Test fun `nothing is deleted once a workout started while writing`() = runBlocking {
        old(10)
        onWrite = { workout.value = WorkoutState.Recording(appWorkout(start = 1_792_000_000L, end = null), maxHeartRate = 190) }
        run()
        assertEquals(others.toSet() + dated(0L..10), names())
    }

    @Test fun `an old backup left moved aside is put back`() = runBlocking {
        val yesterday = today.minusDays(1)
        File(dir, BackupFiles.asideName(yesterday)).writeText("aside")
        run()
        assertEquals("aside", File(dir, BackupFiles.name(yesterday)).readText())
        assertEquals("zip 1", File(dir, BackupFiles.name(today)).readText())
        assertEquals(BackupKeep.LAST_7, settings.backup.first().keep)
    }

    /**
     * Serves [root] as a document tree, each document's id its path under it. A plain provider: the platform's
     * DocumentsProvider refuses the query form Robolectric sends it.
     */
    class FolderProvider : ContentProvider() {
        override fun onCreate() = true

        private fun file(id: String) = if (id == ROOT) root else File(root, id.removePrefix("$ROOT/"))
        private fun id(file: File) = if (file == root) ROOT else "$ROOT/${file.relativeTo(root).path}"
        private fun uri(tree: Uri, file: File) = DocumentsContract.buildDocumentUriUsingTree(tree, id(file))

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            val asked = file(DocumentsContract.getDocumentId(uri))
            val files = if (uri.lastPathSegment == "children") asked.listFiles().orEmpty().toList() else listOf(asked)
            val columns = projection?.map { it }?.toTypedArray() ?: arrayOf(Document.COLUMN_DOCUMENT_ID)
            return MatrixCursor(columns).also { c ->
                for (f in files.filter { it.exists() }) c.addRow(
                    columns.map {
                        when (it) {
                            Document.COLUMN_DOCUMENT_ID -> id(f)
                            Document.COLUMN_DISPLAY_NAME -> f.name
                            Document.COLUMN_MIME_TYPE -> if (f.isDirectory) Document.MIME_TYPE_DIR else "application/zip"
                            else -> null
                        }
                    },
                )
            }
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            @Suppress("DEPRECATION")
            val uri = extras!!.getParcelable<Uri>("uri")!!
            val at = file(DocumentsContract.getDocumentId(uri))
            val name = extras.getString(Document.COLUMN_DISPLAY_NAME)
            val result = when (method) {
                "android:createDocument" -> File(at, name!!).also { it.createNewFile() }
                "android:renameDocument" -> File(at.parentFile, name!!).also { check(!it.exists() && at.renameTo(it)) }
                "android:deleteDocument" -> null.also { at.deleteRecursively() }
                else -> error(method)
            }
            return Bundle().apply { if (result != null) putParcelable("uri", uri(uri, result)) }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file(DocumentsContract.getDocumentId(uri)), ParcelFileDescriptor.parseMode(mode))

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

        companion object {
            const val ROOT = "root"
            lateinit var root: File
        }
    }

    private companion object {
        const val AUTHORITY = "org.openstrap.app.test.folder"
    }
}
