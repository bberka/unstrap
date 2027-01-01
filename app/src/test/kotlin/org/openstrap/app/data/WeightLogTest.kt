package org.openstrap.app.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.WeighIn
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.app.testing.profile
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** The weight log: one rule for your weight now and on any day, and what each change does to the profile and the calories. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WeightLogTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val file = File(context.cacheDir, "weight_${System.nanoTime()}.preferences_pb")
    private val settings = SettingsStore.of(PreferenceDataStoreFactory.create(scope = scope) { file })
    private val db = inMemoryDb()
    private val dao = db.healthDao()
    private val zone = ZoneId.systemDefault()
    private val now = LocalDate.of(2026, 11, 13).atTime(7, 31).atZone(zone).toEpochSecond()
    private val log = WeightLog(dao, settings, scope) { now * 1000 }

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private fun day(d: Int) = LocalDate.of(2026, 11, d)
    private fun at(d: Int, hour: Int = 7) = day(d).atTime(hour, 0).atZone(zone).toEpochSecond()
    private fun entry(id: String, d: Int, kg: Float, hour: Int = 7) = WeighIn(id, at(d, hour), kg)

    private suspend fun entries() = log.entries.first()
    private suspend fun weight() = settings.profile.first().let { it.weightKg to it.bodyMeasuredAt }

    @Test fun `a day's weight is the newest up to its end, and the first one before them all`() {
        val list = listOf(entry("c", 9, 78f, hour = 23), entry("b", 9, 79f), entry("a", 5, 80f))
        fun on(d: Int) = Weights.on(list, day(d), zone)?.id
        assertEquals(listOf("a", "a", "a", "c", "c"), listOf(1, 5, 8, 9, 30).map(::on))
        assertNull(Weights.on(emptyList(), day(1), zone))
    }

    @Test fun `the days a change moves are the ones between its neighbours`() {
        fun epoch(d: Int) = day(d).toEpochDay()
        val a = entry("a", 5, 80f)
        val b = entry("b", 9, 79f)
        val c = entry("c", 11, 78f)
        assertEquals(epoch(9)..epoch(10), Weights.changedDays(listOf(c, b, a), listOf(c, a), zone))
        assertEquals(epoch(11)..Weights.LAST_DAY, Weights.changedDays(listOf(c, b, a), listOf(b, a), zone))
        assertEquals(Weights.FIRST_DAY..epoch(8), Weights.changedDays(listOf(c, b, a), listOf(c, b), zone))
        // The earlier of two on one day, or the same weight again, moves none.
        val later = entry("d", 9, 78.5f, hour = 20)
        assertNull(Weights.changedDays(listOf(later, b, a), listOf(later, a), zone))
        assertNull(Weights.changedDays(listOf(a), listOf(entry("e", 12, 80f), a), zone))
        // An empty log has no weight to work a day out with, so the stored days stay.
        assertNull(Weights.changedDays(listOf(a), emptyList(), zone))
    }

    @Test fun `your weight is the newest by its own time, not by when it was logged`() = runTest {
        log.add(at(11), 78.5f)
        log.add(at(9), 78.8f)
        assertEquals(78.5f to at(11), weight())
        val eleventh = entries().first()
        log.edit(eleventh.id, at(8), 78.5f)
        assertEquals(78.8f to at(9), weight())
        log.delete(entries().first().id)
        assertEquals(78.5f to at(8), weight())
        log.delete(entries().single().id)
        assertEquals(null to null, weight())
        // A log whose entries are all gone isn't begun again from an old weight, and the rows stay to be told apart.
        assertEquals(2, dao.weighInsAll().count { it.deleted })
    }

    @Test fun `the weight kept before the log is its first entry, once`() = runTest {
        settings.saveProfile(profile())
        settings.setWeight(72.46f, at(2))
        WeightLog.begin(dao, settings, now * 1000)
        WeightLog.begin(dao, settings, now * 1000)
        val first = entries().single()
        assertEquals(72.46f to at(2), first.kg to first.time)
        assertTrue(first.typed)
    }

    @Test fun `saving the profile leaves the weight to the log`() = runTest {
        log.add(at(11), 78.5f)
        settings.saveProfile(settings.profile.first().copy(weightKg = 60f, heightCm = 180, bodyMeasuredAt = 5))
        assertEquals(78.5f to at(11), weight())
        assertEquals(180, settings.profile.first().heightCm)
    }

    @Test fun `each change takes a newer version, even two in one moment`() = runTest {
        log.add(at(11), 78.5f)
        val added = entries().single()
        log.edit(added.id, added.time, 78.6f)
        val edited = entries().single()
        assertTrue(edited.updatedAt > added.updatedAt)
        log.delete(added.id)
        assertTrue(dao.weighInOnce(added.id)!!.updatedAt > edited.updatedAt)
    }

    @Test fun `one from another app isn't edited here`() = runTest {
        val scale = WeighIn("hc", at(9), 78.8f, WeighIn.HEALTH_CONNECT, "com.health.openscale", 1)
        log.read { WeightLog.Read(listOf(scale), emptyList()) }
        log.edit("hc", at(9), 60f)
        assertEquals(scale, entries().single())
        log.read { here -> WeightLog.Read(emptyList(), here.map { it.id }) }
        assertEquals(emptyList<WeighIn>(), dao.weighInsAll())
    }

    @Test fun `an older backup without a log gives its weight as the first entry`() = runTest {
        log.restoring { settings.setWeight(81f, at(3)) }
        assertEquals(81f, entries().single().kg)
        // One with a log wins over the weight its settings carried.
        log.restoring {
            dao.upsertWeighIns(listOf(entry("new", 10, 77f)))
            settings.setWeight(99f, at(3))
        }
        assertEquals(77f to at(10), weight())
        assertEquals(2, entries().size)
    }

    @Test fun `days are the phone's own, so 23 30 in Dubai is still that day`() {
        val dubai = ZoneOffset.ofHours(4)
        val late = WeighIn("a", day(9).atTime(23, 30).toEpochSecond(dubai), 80f)
        val early = WeighIn("b", day(10).atTime(0, 30).toEpochSecond(dubai), 79f)
        assertEquals("a", Weights.on(listOf(early, late), day(9), dubai)?.id)
        assertEquals("b", Weights.on(listOf(early, late), day(10), dubai)?.id)
    }
}
