package org.openstrap.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.data.settings.UserProfile
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The logged weights and the profile's weight kept in step with them: a measurement becomes the profile's with the date
 * it was taken, a backdated one never overwrites a newer reading, and a deleted one falls back to the newest left.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BodyWeightRepositoryTest {
    private lateinit var db: OpenStrapDatabase
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Settings of this test's own: the app's store outlives a test, so one test's weight would leak to the next. */
    private val settings by lazy {
        SettingsStore.of(
            PreferenceDataStoreFactory.create(scope = scope) { folder.newFile("settings.preferences_pb").also { it.delete() } },
        )
    }

    private val saved = mutableListOf<BodyWeightRow>()
    private val deleted = mutableListOf<BodyWeightRow>()
    private var nextId = 0
    private lateinit var repo: BodyWeightRepository

    @Before fun setUp() {
        db = inMemoryDb()
        repo = BodyWeightRepository(
            dao = db.healthDao(),
            settings = settings,
            onSaved = { saved += it },
            onDeleted = { deleted += it },
            newId = { "w${nextId++}" },
        )
    }

    @After fun tearDown() {
        db.close()
        scope.cancel()
    }

    private suspend fun profile(): UserProfile = settings.profile.first()

    private suspend fun stored(): List<BodyWeightRow> = db.healthDao().bodyWeightsAll()

    @Test fun `a logged weight is stored, becomes the profile's and is offered to Health Connect`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 82f, heightCm = 180))
        val row = repo.log(78.4f, 2_000)

        assertEquals(listOf(row), stored())
        assertEquals("w0", row.id)
        assertEquals(78.4f, row.weightKg)
        assertEquals(2_000L, row.timestamp)
        assertEquals(BodyWeightRow.SOURCE_MANUAL, row.source)

        // The profile now reads what the user just weighed, dated when the strap's scale said it.
        assertEquals(listOf(row), saved)
        val p = profile()
        assertEquals(78.4f, p.weightKg)
        assertEquals(2_000L, p.bodyMeasuredAt!!)
        assertEquals(180, p.heightCm)
    }

    @Test fun `a profile with no height keeps the date the user gave it`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 82f, bodyMeasuredAt = 900L))
        repo.log(78.4f, 2_000)

        val p = profile()
        assertEquals(78.4f, p.weightKg)
        assertEquals(900L, p.bodyMeasuredAt!!)
    }

    @Test fun `a backdated weight leaves a newer profile weight alone`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 82f, heightCm = 180))
        val newer = repo.log(80f, 2_000)
        val older = repo.log(70f, 1_000)

        // Both are kept, newest first, and the profile stays the newer one's.
        assertEquals(listOf(newer, older), stored())
        val p = profile()
        assertEquals(80f, p.weightKg)
        assertEquals(2_000L, p.bodyMeasuredAt!!)
    }

    @Test fun `logging an older weight does not overwrite a newer profile bodyMeasuredAt`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 82f, heightCm = 180, bodyMeasuredAt = 5_000L))
        repo.log(75f, 1_000)

        val p = profile()
        assertEquals(82f, p.weightKg)
        assertEquals(5_000L, p.bodyMeasuredAt!!)
    }

    @Test fun `an edited weight keeps its id, becomes the profile's when it is the newest`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 80f, heightCm = 180))
        val row = repo.log(78f, 2_000)
        val updated = repo.update(row.id, 79.5f, 3_000)!!

        assertEquals(row.id, updated.id)
        assertEquals(79.5f, updated.weightKg)
        assertEquals(3_000L, updated.timestamp)
        // One row, not two: Health Connect updates the record its id wrote.
        assertEquals(listOf(updated), stored())
        assertEquals(listOf(row, updated), saved)

        val p = profile()
        assertEquals(79.5f, p.weightKg)
        assertEquals(3_000L, p.bodyMeasuredAt!!)
    }

    @Test fun `a weight moved back in time leaves a newer profile weight alone`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 80f, heightCm = 180))
        val older = repo.log(76f, 1_000)
        val newer = repo.log(74f, 2_000)
        repo.update(newer.id, 73f, 700)

        val p = profile()
        assertEquals(76f, p.weightKg)
        assertEquals(1_000L, p.bodyMeasuredAt!!)
        assertEquals(listOf(older.id, newer.id).sorted(), stored().map { it.id }.sorted())
    }

    @Test fun `deleting a weight falls back to the newest one left`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 80f, heightCm = 180))
        val older = repo.log(76f, 1_000)
        val newer = repo.log(74f, 2_000)
        assertEquals(74f, profile().weightKg)

        val gone = repo.delete(newer.id)!!

        assertEquals(newer, gone)
        assertEquals(listOf(older), stored())
        assertEquals(listOf(newer), deleted)

        val p = profile()
        assertEquals(76f, p.weightKg)
        assertEquals(1_000L, p.bodyMeasuredAt!!)
    }

    @Test fun `a weight that is already gone updates and deletes nothing`() = runTest {
        settings.saveProfile(UserProfile(weightKg = 80f, heightCm = 180))
        assertNull(repo.update("missing", 70f, 1_000))
        assertNull(repo.delete("missing"))
        assertEquals(emptyList<BodyWeightRow>(), stored())
        assertTrue(saved.isEmpty())
        assertTrue(deleted.isEmpty())
        assertEquals(80f, profile().weightKg)
    }

    @Test fun `a weight outside the profile's range is refused`() = runTest {
        for (kg in listOf(24.9f, 300.1f)) {
            val failure = runCatching { repo.log(kg, 1_000) }
            assertTrue("$kg should be refused", failure.exceptionOrNull() is IllegalArgumentException)
        }
        // The ends of the range are the profile's own, so they are taken.
        repo.log(BodyWeightRepository.MIN_WEIGHT_KG, 1_000)
        repo.log(BodyWeightRepository.MAX_WEIGHT_KG, 2_000)
        assertEquals(2, stored().size)
        assertTrue(saved.size == 2)
    }
}
