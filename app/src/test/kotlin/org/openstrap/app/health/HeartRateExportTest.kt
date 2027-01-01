package org.openstrap.app.health

import android.content.Context
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.db.Workout
import org.openstrap.app.data.db.WorkoutHeartRate
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.reflect.KClass

/**
 * The heart rate written to Health Connect: each hour one record, with the workouts' readings at their stored
 * resolution merged in. Re-exporting an hour replaces its record, never adds a second one, and a later export of part
 * of an hour writes all of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HeartRateExportTest {
    private lateinit var db: OpenStrapDatabase
    private val dao: HealthDao get() = db.healthDao()
    private lateinit var exporter: HealthConnectExporter
    private val h = 3600L

    @Before fun open() {
        db = inMemoryDb()
        exporter = HealthConnectExporter(ApplicationProvider.getApplicationContext<Context>(), dao)
    }

    @After fun close() = db.close()

    /** Health Connect holding OpenStrap's records: a record with a clientRecordId the higher version of which replaces it. */
    private class FakeHealthConnect : RecordStore {
        val records = mutableListOf<Record>()
        private var ids = 0

        override suspend fun insert(records: List<Record>) {
            for (r in records) {
                val held = this.records.indexOfFirst { it.metadata.clientRecordId == r.metadata.clientRecordId }
                if (held >= 0) {
                    // Only a higher clientRecordVersion replaces a record; an equal or lower one is ignored.
                    if (this.records[held].metadata.clientRecordVersion >= r.metadata.clientRecordVersion) continue
                    this.records.removeAt(held)
                }
                setId(r.metadata, "id${ids++}")
                this.records += r
            }
        }

        override suspend fun ownRecords(type: KClass<out Record>, range: TimeRangeFilter): List<Record>? =
            records.filter { type.isInstance(it) }

        override suspend fun deleteIds(type: KClass<out Record>, ids: List<String>) {
            records.removeAll { it.metadata.id in ids }
        }

        override suspend fun deleteClientIds(type: KClass<out Record>, clientIds: List<String>) {
            records.removeAll { it.metadata.clientRecordId in clientIds }
        }

        override suspend fun deleteRange(type: KClass<out Record>, range: TimeRangeFilter) {
            records.removeAll { type.isInstance(it) }
        }

        private fun setId(metadata: Metadata, id: String) {
            Metadata::class.java.getDeclaredField("id").apply { isAccessible = true }.set(metadata, id)
        }

        fun heartRates() = records.filterIsInstance<HeartRateRecord>()
    }

    private fun HeartRateRecord.times() = samples.map { it.time.epochSecond }

    private fun HeartRateRecord.bpmAt(epochSecond: Long) = samples.single { it.time.epochSecond == epochSecond }.beatsPerMinute

    @Suppress("UNUSED_PARAMETER")
    private suspend fun heartRateOf(from: Long, to: Long, now: Long): List<HeartRateRecord> =
        exporter.heartRate(from, to).map { it as HeartRateRecord }

    @Test fun `workout readings merge into the hour's record, and where a second repeats the workout's reading is kept`() = runTest {
        dao.insertHeartRateIfMissing(listOf(HeartRateSample(100 * h + 60, 80), HeartRateSample(100 * h + 120, 81)))
        dao.insertAppWorkouts(listOf(AppWorkout(start = 100 * h, end = 100 * h + 3599, sportType = 1)))
        dao.insertAppWorkoutHeartRateIfMissing(
            listOf(AppWorkoutHeartRate(100 * h, 100 * h + 60, 120), AppWorkoutHeartRate(100 * h, 100 * h + 61, 121)),
        )
        dao.insertWorkouts(listOf(Workout(start = 100 * h - 600, end = 100 * h + 600, sportType = 1)))
        dao.insertWorkoutHeartRate(listOf(WorkoutHeartRate(100 * h - 600, 100 * h + 200, 130)))

        val records = heartRateOf(100 * h, 100 * h + 3599, now = 5)

        assertEquals(listOf("openstrap:hr:${100 * h}"), records.map { it.metadata.clientRecordId })
        assertEquals(listOf(100 * h + 60, 100 * h + 61, 100 * h + 120, 100 * h + 200), records.single().times())
        assertEquals(120L, records.single().bpmAt(100 * h + 60))
        assertEquals(81L, records.single().bpmAt(100 * h + 120))
    }

    @Test fun `an hour exported one a minute is replaced by the workout's seconds, not left as it was`() = runTest {
        dao.insertHeartRateIfMissing((0 until 60).map { HeartRateSample(100 * h + it * 60L, 80) })
        val fake = FakeHealthConnect()
        fake.write(heartRateOf(100 * h, 100 * h + 3599, now = 1000), emptyList())
        assertEquals(60, fake.heartRates().single().samples.size)

        dao.insertAppWorkouts(listOf(AppWorkout(start = 100 * h, end = 100 * h + 3599, sportType = 1)))
        dao.insertAppWorkoutHeartRateIfMissing((0 until 600).map { AppWorkoutHeartRate(100 * h, 100 * h + 600 + it.toLong(), 150) })
        fake.write(heartRateOf(100 * h, 100 * h + 3599, now = 2000), emptyList())

        val stored = fake.heartRates().single()
        // 60 minute readings and 600 seconds; the minute readings at 10:00 to 10:19 are the workout's seconds, so they go.
        assertEquals(60 + 600 - 10, stored.samples.size)
        assertEquals(150L, stored.bpmAt(100 * h + 600))
        assertEquals(80L, stored.bpmAt(100 * h))
    }

    @Test fun `exporting the same hours again adds no record and no timestamp twice`() = runTest {
        dao.insertHeartRateIfMissing(listOf(HeartRateSample(100 * h + 60, 80)))
        dao.insertAppWorkouts(listOf(AppWorkout(start = 100 * h, end = 100 * h + 3599, sportType = 1)))
        dao.insertAppWorkoutHeartRateIfMissing(listOf(AppWorkoutHeartRate(100 * h, 100 * h + 60, 120), AppWorkoutHeartRate(100 * h, 100 * h + 90, 125)))
        val fake = FakeHealthConnect()
        for (now in listOf(1000L, 2000L, 3000L)) fake.write(heartRateOf(100 * h, 100 * h + 3599, now), emptyList())

        val stored = fake.heartRates()
        assertEquals(listOf("openstrap:hr:${100 * h}"), stored.map { it.metadata.clientRecordId })
        assertEquals(listOf(100 * h + 60, 100 * h + 90), stored.single().times())
    }

    @Test fun `a range starting part way through an hour writes all of the hour's workout readings`() = runTest {
        dao.insertAppWorkouts(listOf(AppWorkout(start = 100 * h, end = 100 * h + 3599, sportType = 1)))
        dao.insertAppWorkoutHeartRateIfMissing(listOf(AppWorkoutHeartRate(100 * h, 100 * h + 100, 120), AppWorkoutHeartRate(100 * h, 100 * h + 3000, 130)))
        // From 10:30 to 10:35, as an auto export of the last two days reaches back to.
        val records = heartRateOf(100 * h + 1800, 100 * h + 2100, now = 5)
        assertEquals(listOf(100 * h + 100, 100 * h + 3000), records.single().times())
    }

    @Test fun `a full hour of one reading a second is one record of 3600 samples, each second once`() = runTest {
        dao.insertHeartRateIfMissing((0 until 60).map { HeartRateSample(100 * h + it * 60L, 80) })
        dao.insertAppWorkouts(listOf(AppWorkout(start = 100 * h, end = 100 * h + 3599, sportType = 1)))
        dao.insertAppWorkoutHeartRateIfMissing((0 until 3600).map { AppWorkoutHeartRate(100 * h, 100 * h + it.toLong(), 100 + it % 50) })

        val records = heartRateOf(100 * h, 100 * h + 3599, now = 5)

        assertEquals(1, records.size)
        val times = records.single().times()
        assertEquals(3600, times.size)
        assertEquals(times.size, times.toSet().size)
        assertTrue(records.single().samples.size <= 3600)
    }
}
