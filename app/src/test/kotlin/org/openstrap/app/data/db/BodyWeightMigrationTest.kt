package org.openstrap.app.data.db

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.testing.MigrationHarness
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A version 32 database opens at 33 with what it held intact, plus an empty weight table whose measurements carry their
 * own id, so a reading keeps its Health Connect record when the user edits it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BodyWeightMigrationTest {
    @get:Rule val harness = MigrationHarness()

    /** Whether the migrated database has [index], the one Room makes for a timestamped table. */
    private fun androidx.sqlite.db.SupportSQLiteDatabase.hasIndex(index: String): Boolean =
        query("SELECT name FROM sqlite_master WHERE type = 'index' AND name = ?", arrayOf(index)).use { it.moveToFirst() }

    @Test
    fun heartRateKeptAndBodyWeightAdded() = runTest {
        val room = harness.open(harness.create(32) {
            execSQL("INSERT INTO heart_rate (timestamp, bpm, source) VALUES (1000, 62, 0)")
            execSQL("INSERT INTO heart_rate (timestamp, bpm, source) VALUES (2000, 58, 0)")
        })
        val dao = room.healthDao()

        // What version 32 held is still there.
        assertEquals(listOf(HeartRateSample(1000, 62), HeartRateSample(2000, 58)), dao.heartRateOnce(0, 3000))

        // The new table, with the index its chart and list read by time through.
        assertTrue(room.openHelper.readableDatabase.hasIndex("index_body_weight_timestamp"))
        assertEquals(emptyList<BodyWeightRow>(), dao.bodyWeightsAll())

        dao.upsertBodyWeight(BodyWeightRow("older", 3000, 78.5f))
        dao.upsertBodyWeight(BodyWeightRow("newer", 4000, 77f, BodyWeightRow.SOURCE_HEALTH_CONNECT))
        assertEquals(listOf("newer", "older"), dao.bodyWeightsAll().map { it.id })
        assertEquals(77f, dao.latestBodyWeightOnce()!!.weightKg)

        // A measurement written again keeps its id, so it is still one row.
        dao.upsertBodyWeight(BodyWeightRow("newer", 5000, 76.5f, BodyWeightRow.SOURCE_MANUAL))
        assertEquals(listOf("newer", "older"), dao.bodyWeightsAll().map { it.id })
        assertEquals(76.5f, dao.bodyWeightOnce("newer")!!.weightKg)

        dao.deleteBodyWeight("newer")
        assertEquals(listOf("older"), dao.bodyWeightsAll().map { it.id })
        assertEquals(78.5f, dao.latestBodyWeightOnce()!!.weightKg)
    }
}
