package org.openstrap.app.health

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.WeightLog
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.testing.inMemoryDb
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZoneOffset
import kotlin.reflect.KClass

/** When weigh-ins are read from Health Connect, and which are written there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HealthConnectWeightTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val work = SupervisorJob()
    private val file = File(context.cacheDir, "hcweight_${System.nanoTime()}.preferences_pb")
    private val settings = SettingsStore.of(PreferenceDataStoreFactory.create(scope = storeScope) { file })
    private val db = inMemoryDb()
    private val log = WeightLog(db.healthDao(), settings, storeScope)
    private var now = 1_794_555_060L

    private inner class Source : HealthConnectWeight.Source {
        var available = true
        var granted = true
        var fails: Exception? = null
        var reads = 0
        var records = listOf(FoundWeight("a", now - 100, 78.4f, "com.health.openscale"))

        override fun isAvailable() = available
        override suspend fun canRead() = granted
        override suspend fun weights(from: Long, to: Long): List<FoundWeight> {
            reads++
            fails?.let { throw it }
            return records
        }
    }

    private val source = Source()
    private val weight = HealthConnectWeight(source, settings, log, CoroutineScope(Dispatchers.IO + work), "org.openstrap.app") { now }

    @After fun close() {
        storeScope.cancel()
        work.cancel()
        db.close()
    }

    private suspend fun open() {
        weight.appOpened()
        work.children.toList<Job>().joinAll()
    }

    @Test fun `nothing is read until it is switched on, then at most every 15 minutes`() = runTest {
        open()
        assertEquals(0, source.reads)
        weight.turnOn()
        assertEquals(78.4f, settings.profile.first().weightKg)
        open()
        assertEquals(1, source.reads)
        now += 15 * 60
        open()
        assertEquals(2, source.reads)
        assertEquals(now, settings.weightRead.first().lastRead)
    }

    @Test fun `the permission taken back turns it off and keeps what was read`() = runTest {
        weight.turnOn()
        source.granted = false
        // Said at once, not after the next 15 minutes.
        open()
        val state = settings.weightRead.first()
        assertFalse(state.on)
        assertTrue(state.stopped)
        assertEquals(1, log.entries.first().size)
        source.granted = true
        weight.turnOn()
        assertFalse(settings.weightRead.first().stopped)
    }

    @Test fun `a failed read keeps the switch and the last time, and Health Connect away changes nothing`() = runTest {
        weight.turnOn()
        val last = settings.weightRead.first().lastRead
        now += 3_600
        source.fails = IllegalStateException("busy")
        open()
        assertEquals(true to last, settings.weightRead.first().let { it.on to it.lastRead })
        source.available = false
        source.granted = false
        open()
        assertTrue(settings.weightRead.first().on)
        assertEquals(1, log.entries.first().size)
    }

    @Test fun `a restored weigh-in outlives the first reads, one read here goes with its record`() = runTest {
        val restored = WeighIn("b", now - 5_000, 79f, WeighIn.HEALTH_CONNECT, "com.health.openscale", updatedAt = (now - 5_000) * 1000)
        db.healthDao().upsertWeighIns(listOf(restored))
        weight.turnOn()
        source.records = emptyList()
        now += 15 * 60
        open()
        assertEquals(listOf("b"), log.entries.first().map { it.id })
    }

    private class Store : RecordStore {
        val written = mutableListOf<WeightRecord>()
        val removed = mutableListOf<String>()
        override suspend fun insert(records: List<Record>) { written += records.filterIsInstance<WeightRecord>() }
        override suspend fun ownRecords(type: KClass<out Record>, range: TimeRangeFilter): List<Record>? = null
        override suspend fun deleteIds(type: KClass<out Record>, ids: List<String>) = error("not by id")
        override suspend fun deleteClientIds(type: KClass<out Record>, ids: List<String>) { removed += ids }
        override suspend fun deleteRange(type: KClass<out Record>, range: TimeRangeFilter) = error("not by range")
    }

    @Test fun `only what was typed and changed since is written, and what was removed is taken out`() = runTest {
        val entries = listOf(
            WeighIn("old", 1_000, 80f, updatedAt = 10),
            WeighIn("new", 2_000, 78.4f, updatedAt = 30),
            WeighIn("gone", 3_000, 79f, updatedAt = 40, deleted = true),
            WeighIn("scale", 4_000, 77f, WeighIn.HEALTH_CONNECT, "com.health.openscale", 50),
            WeighIn("scale2", 4_000, 77f, WeighIn.HEALTH_CONNECT, "com.health.openscale", 50, deleted = true),
        )
        val store = Store()
        val done = store.writeWeights(entries, after = 10) { ZoneOffset.UTC }
        val r = store.written.single()
        assertEquals("openstrap:weight:new" to 30L, r.metadata.clientRecordId to r.metadata.clientRecordVersion)
        assertEquals(78.4, r.weight.inKilograms, 0.0)
        assertEquals(listOf("openstrap:weight:gone"), store.removed)
        assertEquals(1 to 40L, done.records to done.upTo)
        // Copy now sends them all, and nothing new since leaves the mark where it was.
        assertEquals(2, Store().writeWeights(entries, after = 0) { ZoneOffset.UTC }.records)
        assertEquals(40L, Store().writeWeights(entries, after = 40) { ZoneOffset.UTC }.upTo)
    }
}
