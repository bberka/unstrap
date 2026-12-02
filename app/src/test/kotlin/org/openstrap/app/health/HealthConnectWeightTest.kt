package org.openstrap.app.health

import android.content.Context
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.reflect.KClass

/**
 * The logged weights as Health Connect sees them: one record per measurement under an id its own, kept across an edit so
 * a moved weight never shows twice, dropped with it, and only the user's own weights exported.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthConnectWeightTest {
    private lateinit var db: OpenStrapDatabase
    private val dao get() = db.healthDao()
    private lateinit var exporter: HealthConnectExporter

    @Before fun open() {
        db = inMemoryDb()
        exporter = HealthConnectExporter(ApplicationProvider.getApplicationContext<Context>(), dao)
    }

    @After fun close() = db.close()

    private val row = BodyWeightRow("abc", 1_792_000_000, 78.4f)

    @Test fun `a logged weight becomes a record under its own id, in kilograms`() {
        val record = exporter.weightRecord(row, version = 7)

        assertEquals("openstrap:weight:abc", record.metadata.clientRecordId)
        assertEquals(7L, record.metadata.clientRecordVersion)
        assertEquals(Mass.kilograms(78.4), record.weight)
        assertEquals(78.4, record.weight.inKilograms, 0.0001)
        assertEquals(Instant.ofEpochSecond(row.timestamp), record.time)
        assertEquals(exporter.weightClientId("abc"), record.metadata.clientRecordId)
        // A weight the user typed in, not one an app measured.
        assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY, record.metadata.recordingMethod)
    }

    @Test fun `a weight moved in time keeps its id, so it is updated and not doubled`() {
        val moved = row.copy(timestamp = row.timestamp + 86_400, weightKg = 77.9f)
        val first = exporter.weightRecord(row, version = 1)
        val second = exporter.weightRecord(moved, version = 2)

        assertEquals(first.metadata.clientRecordId, second.metadata.clientRecordId)
        // Only the time and the version move on.
        assertEquals(Instant.ofEpochSecond(moved.timestamp), second.time)
        assertEquals(77.9, second.weight.inKilograms, 0.0001)
        assertEquals(2L, second.metadata.clientRecordVersion)
    }

    @Test fun `a deleted weight is dropped from Health Connect by its client id`() = runTest {
        val store = object : RecordStore {
            val calls = mutableListOf<Pair<KClass<out Record>, List<String>>>()

            override suspend fun insert(records: List<Record>) = Unit
            override suspend fun ownRecords(type: KClass<out Record>, range: TimeRangeFilter): List<Record>? = null
            override suspend fun deleteIds(type: KClass<out Record>, ids: List<String>) = Unit
            override suspend fun deleteClientIds(type: KClass<out Record>, clientIds: List<String>) {
                calls += type to clientIds
            }
            override suspend fun deleteRange(type: KClass<out Record>, range: TimeRangeFilter) = Unit
        }

        store.dropWeight("abc")

        // By client id and not by time: the record's time may have been edited since it was written.
        assertEquals(listOf(WeightRecord::class to listOf("openstrap:weight:abc")), store.calls)
    }

    @Test fun `only the weights the user logged are exported`() = runTest {
        dao.insertBodyWeights(
            listOf(
                BodyWeightRow("manual", 1_000, 70f, BodyWeightRow.SOURCE_MANUAL),
                BodyWeightRow("imported", 2_000, 71f, BodyWeightRow.SOURCE_HEALTH_CONNECT),
                BodyWeightRow("manual2", 3_000, 69.5f, BodyWeightRow.SOURCE_MANUAL),
            ),
        )

        val records = exporter.weights(0, 10_000, now = 42).map { it as WeightRecord }

        assertEquals(listOf("openstrap:weight:manual", "openstrap:weight:manual2"), records.map { it.metadata.clientRecordId })
        assertEquals(listOf(70.0, 69.5), records.map { it.weight.inKilograms })
        assertEquals(listOf(42L, 42L), records.map { it.metadata.clientRecordVersion })
        assertEquals(listOf(Instant.ofEpochSecond(1_000), Instant.ofEpochSecond(3_000)), records.map { it.time })
    }

    @Test fun `a weight outside the range asked for is not exported`() = runTest {
        dao.insertBodyWeights(
            listOf(
                BodyWeightRow("early", 1_000, 70f),
                BodyWeightRow("inside", 2_000, 71f),
            ),
        )
        assertEquals(listOf("openstrap:weight:inside"), exporter.weights(1_500, 10_000, now = 1).map { it.metadata.clientRecordId })
        assertTrue(exporter.weights(5_000, 10_000, now = 1).isEmpty())
    }

    @Test fun `weight records from Health Connect import with deterministic ids and source`() = runTest {
        val own = exporter.weightRecord(BodyWeightRow("uuid-1", 1_792_000_000, 76.2f), version = 1)
        val external = WeightRecord(
            time = Instant.ofEpochSecond(1_792_100_000),
            zoneOffset = java.time.ZoneOffset.UTC,
            weight = Mass.kilograms(75.8),
            metadata = Metadata.unknownRecordingMethod(),
        )
        val outOfRange = WeightRecord(
            time = Instant.ofEpochSecond(1_792_200_000),
            zoneOffset = java.time.ZoneOffset.UTC,
            weight = Mass.kilograms(10.0),
            metadata = Metadata.unknownRecordingMethod(),
        )

        val ownRow = exporter.weightRowFromRecord(own)!!
        assertEquals("uuid-1", ownRow.id)
        assertEquals(BodyWeightRow.SOURCE_MANUAL, ownRow.source)
        assertEquals(76.2f, ownRow.weightKg, 0.001f)

        val extRow = exporter.weightRowFromRecord(external)!!
        assertTrue(extRow.id.startsWith("hc:"))
        assertEquals(BodyWeightRow.SOURCE_HEALTH_CONNECT, extRow.source)
        assertEquals(75.8f, extRow.weightKg, 0.001f)

        assertEquals(null, exporter.weightRowFromRecord(outOfRange))
    }
}
