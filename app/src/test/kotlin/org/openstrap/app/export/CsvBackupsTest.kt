package org.openstrap.app.export

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.openstrap.app.data.WeightLog
import org.openstrap.app.data.BackupResult
import org.openstrap.app.data.DailyCaloriesHistory
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.settings.Goals
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.WorkoutHeartRateRepair
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Save a copy and Restore through the repository: records and settings round trip, and a bad file is a failure, not a crash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CsvBackupsTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var oldDb: OpenStrapDatabase
    private lateinit var newDb: OpenStrapDatabase
    private val logged = mutableListOf<String>()

    private fun settings(name: String) =
        SettingsStore.of(PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("$name.preferences_pb").also { it.delete() } })

    private val oldSettings by lazy { settings("old") }
    private val newSettings by lazy { settings("new") }
    private val oldPhone by lazy { CsvBackups(context, oldDb, oldSettings, CsvExporter(oldDb.healthDao()), WeightLog(oldDb.healthDao(), oldSettings, scope), logged::add) }
    private val newPhone by lazy { CsvBackups(context, newDb, newSettings, CsvExporter(newDb.healthDao()), WeightLog(newDb.healthDao(), newSettings, scope), logged::add) }

    @Before fun open() {
        oldDb = inMemoryDb(); newDb = inMemoryDb()
    }

    @After fun close() {
        oldDb.close(); newDb.close(); scope.cancel()
    }

    private fun file(name: String): Uri = Uri.fromFile(File(folder.root, name))

    @Test fun `a copy restores its records and settings on another phone`() = runBlocking {
        val day = 1792195200L
        oldDb.healthDao().insertHeartRate((0 until 48).map { HeartRateSample(day + it * 3600L, 60 + it % 10) })
        oldSettings.saveGoals(Goals(steps = 9_000))
        val zip = file("copy.zip")

        assertEquals(BackupResult.Saved, oldPhone.exportCsv(zip))
        assertEquals(BackupResult.Restored(48, settings = true, skipped = 0), newPhone.importCsv(zip))
        assertEquals(9_000, newSettings.goals.first().steps)
        // Twice changes nothing.
        assertEquals(BackupResult.Restored(0, settings = false, skipped = 0), newPhone.importCsv(zip))
    }

    @Test fun `the weight log comes back with its removed ones, twice the same, and an entry removed here stays removed`() = runBlocking {
        val day = 1792195200L
        val old = listOf(
            WeighIn("a", day, 79.6f, updatedAt = 1), WeighIn("b", day + 86_400, 78.8f, updatedAt = 2, deleted = true),
            WeighIn("c", day + 172_800, 78.4f, WeighIn.HEALTH_CONNECT, "com.health.openscale", 3),
        )
        oldDb.healthDao().upsertWeighIns(old)
        val zip = file("weight.zip")
        oldPhone.exportCsv(zip)
        newPhone.importCsv(zip)
        assertEquals(old, newDb.healthDao().weighInsAll())
        assertEquals(78.4f to day + 172_800, newSettings.profile.first().let { it.weightKg to it.bodyMeasuredAt })
        newDb.healthDao().upsertWeighIns(listOf(old[0].copy(deleted = true, updatedAt = 9)))
        newPhone.importCsv(zip)
        assertEquals(listOf("c"), newDb.healthDao().weighInsOnce().map { it.id })
    }

    @Test fun `a backup from before the weight log gives its profile's weight`() = runBlocking {
        val json = File(folder.root, "old.json").apply {
            writeText("""{"version":1,"settings":{"profile_weight_kg":72.5,"profile_body_measured_at":1792195200,"profile_height_cm":176}}""")
        }
        newPhone.importSettings(Uri.fromFile(json))
        assertEquals(listOf(72.5f to 1792195200L), newDb.healthDao().weighInsOnce().map { it.kg to it.time })
        assertEquals(72.5f, newSettings.profile.first().weightKg)
    }

    @Test fun `the settings alone round trip`() = runBlocking {
        oldSettings.saveGoals(Goals(steps = 7_500))
        val json = file("settings.json")
        assertEquals(BackupResult.Saved, oldPhone.exportSettings(json))
        assertEquals(BackupResult.Restored(0, settings = true, skipped = 0), newPhone.importSettings(json))
        assertEquals(7_500, newSettings.goals.first().steps)
    }

    @Test fun `restored calories are worked out again, the usual bedtime stays chosen`() = runBlocking {
        oldDb.healthDao().insertHeartRate(listOf(HeartRateSample(1792195200L, 60)))
        oldSettings.updateBedtimeBuzz { it.copy(on = true, time = 23 * 60) }
        newSettings.setLastSync(DailyCaloriesHistory.MODEL_KEY, DailyCaloriesHistory.MODEL.toLong())
        newSettings.updateBedtimeBuzz { it.copy(time = 22 * 60) }
        newSettings.updateBedtimeBuzz { it.copy(time = null) }
        val zip = file("copy.zip")
        oldPhone.exportCsv(zip)
        newPhone.importCsv(zip)
        assertNotEquals(DailyCaloriesHistory.MODEL.toLong(), newSettings.lastSync(DailyCaloriesHistory.MODEL_KEY))
        assertEquals(null, newSettings.bedtimeBuzz.first().time)
        // A second restore brings nothing, so there is nothing to work out.
        newSettings.setLastSync(DailyCaloriesHistory.MODEL_KEY, DailyCaloriesHistory.MODEL.toLong())
        newPhone.importCsv(zip)
        assertEquals(DailyCaloriesHistory.MODEL.toLong(), newSettings.lastSync(DailyCaloriesHistory.MODEL_KEY))
    }

    @Test fun `restored workouts have their heart rate checked, a sync under way included`() = runBlocking {
        val key = WorkoutHeartRateRepair.CHECKED_KEY
        val rule = WorkoutHeartRateRepair.RULE.toLong()
        oldDb.healthDao().insertHeartRate(listOf(HeartRateSample(1792195200L, 60)))
        val zip = file("copy.zip")
        oldPhone.exportCsv(zip)
        // The first check of all starts, and the restore lands before it is saved as done.
        val seen = newSettings.lastSync(key)
        newPhone.importCsv(zip)
        assertEquals(false, WorkoutHeartRateRepair.saveChecked(newSettings, seen))
        assertNotEquals(rule, newSettings.lastSync(key))
        // The next one covers what was restored.
        assertEquals(true, WorkoutHeartRateRepair.saveChecked(newSettings, newSettings.lastSync(key)))
        assertEquals(rule, newSettings.lastSync(key))
    }

    @Test fun `a file that isn't a copy fails without throwing`() = runBlocking {
        val notZip = File(folder.root, "notes.zip").apply { writeText("not a zip") }
        val result = newPhone.importCsv(Uri.fromFile(notZip))
        assertTrue("$result", result is BackupResult.Failed)
        val missing = newPhone.importCsv(file("gone.zip"))
        assertTrue("$missing", missing is BackupResult.Failed)
    }
}
