package org.openstrap.app.device

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.HeartZones
import org.openstrap.app.data.WorkoutRecorder
import org.openstrap.app.data.db.AppWorkout
import org.openstrap.app.data.db.AppWorkoutHeartRate
import org.openstrap.app.data.db.AppWorkoutRound
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.db.WorkoutHeartRate
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.app.testing.profile
import org.openstrap.app.testing.workout
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** Issue 150's rowing workout, saved with a counter for its heart rate, against the strap's own record of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkoutHeartRateRepairTest {
    private lateinit var db: OpenStrapDatabase
    private val dao: HealthDao get() = db.healthDao()
    private val t0 = 1_800_000_000L / 60 * 60 + 17
    private val end = t0 + 87 * 60
    private val now = end + 3600
    private val log = mutableListOf<String>()

    /** The heart rate it really had: warming up, then between 135 and 181. */
    private fun real(second: Long): Int = if (second < 600) 90 + (second / 12).toInt() else 158 + ((second / 7) % 47).toInt() - 23

    private fun repair(lock: Mutex = Mutex()) = WorkoutHeartRateRepair(dao, lock, log = { log += it }) { profile() }

    @Before
    fun setUp() {
        db = inMemoryDb()
    }

    @After
    fun tearDown() = db.close()

    /** The workout as saved: every second's reading [bpm], its figures from them. */
    private fun saved(w: AppWorkout = AppWorkout(t0, end, ROWING), bpm: (Long) -> Int) = runBlocking {
        val hr = (0L until end - t0).map { AppWorkoutHeartRate(t0, t0 + it, bpm(it)) }.filter { WorkoutRecorder.isValid(it.bpm) }
        dao.insertAppWorkoutHeartRate(hr)
        dao.upsertAppWorkout(org.openstrap.app.data.WorkoutEffectEngine(dao).withEffect(WorkoutRecorder.withStats(w, hr), hr, profile()))
    }

    /** What a sync brings: the strap's minutes to an hour after, and its own session with [session]. */
    private fun synced(session: Boolean) = runBlocking {
        dao.insertHeartRate((t0 / 60 * 60..now step 60).map { m ->
            HeartRateSample(m, if (m >= end) 80 else (m until m + 60).map { real((it - t0).coerceAtLeast(0)) }.average().toInt())
        })
        if (session) {
            dao.insertWorkouts(listOf(workout(start = t0 + 2, end = end, trainingLoad = 90, averageHeartRate = 149)))
            dao.replaceWorkoutDetail(t0 + 2, (2L until end - t0 + 180).map { WorkoutHeartRate(t0 + 2, t0 + it, real(it)) })
        }
    }

    private fun counter(second: Long) = (second % 256).toInt()
    private fun stored() = runBlocking { dao.appWorkoutOnce(t0) }!!
    private fun readings() = runBlocking { dao.appWorkoutHeartRateOnce(t0) }
    private fun analysed() = WorkoutRecorder.analyse(stored(), readings(), 190, HeartZones.STANDARD)

    @Test
    fun theStrapsSessionTakesTheCountersPlaceAndEveryFigureFollows() {
        saved(bpm = ::counter)
        val before = stored()
        assertEquals(230, before.maxHeartRate)
        synced(session = true)
        val done = runBlocking { repair().run(all = false, now) }
        assertEquals(listOf(t0), done.right.map { it.start })
        assertTrue(readings().all { it.bpm == real(it.timestamp - t0) })
        val w = stored()
        assertEquals(149, w.averageHeartRate)
        assertEquals(90f, w.epoc!!, 0f)
        assertTrue(w.effectFromStrap)
        assertTrue("kcal ${before.totalKcal} to ${w.totalKcal}", abs(w.totalKcal!! - before.totalKcal!!) > 20)
        // Peak on the graph, and the time in each zone.
        assertEquals(181, analysed().heartRate.maxOf { it.bpm })
        val right = AppWorkout(t0, end, ROWING).let { a ->
            WorkoutRecorder.analyse(a, (2L..end - t0).map { AppWorkoutHeartRate(t0, t0 + it, real(it)) }, 190, HeartZones.STANDARD)
        }
        assertEquals(right.zoneSeconds.toList(), analysed().zoneSeconds.toList())

        // Again changes nothing.
        assertTrue(runBlocking { repair().run(all = true, now) }.right.isEmpty())
        assertEquals(1, log.size)
    }

    @Test
    fun withoutASessionTheStrapsMinutesTakeItsPlace() {
        saved(bpm = ::counter)
        val before = stored()
        synced(session = false)
        runBlocking { repair().run(all = false, now) }
        val w = stored()
        assertTrue("average ${w.averageHeartRate}", abs(w.averageHeartRate!! - (0L until end - t0).map(::real).average()) < 3)
        assertTrue("peak ${w.maxHeartRate}", w.maxHeartRate!! in 150..181)
        assertFalse(w.effectFromStrap)
        assertFalse(before.epoc == w.epoc)
        assertTrue(readings().all { it.timestamp in t0..end })
        assertTrue(runBlocking { repair().run(all = true, now) }.right.isEmpty())
    }

    @Test
    fun aRightWorkoutStaysAsItIs() {
        saved(bpm = ::real)
        val (w, hr) = stored() to readings()
        synced(session = true)
        val done = runBlocking { repair().run(all = true, now) }
        assertTrue(done.right.isEmpty() && done.complete)
        assertEquals(w, stored())
        assertEquals(hr, readings())
    }

    @Test
    fun nothingIsTouchedUntilTheStrapsHistoryReachesTheEnd() {
        saved(bpm = ::counter)
        runBlocking { dao.insertHeartRate((t0 / 60 * 60 until t0 + 1800 step 60).map { HeartRateSample(it, 150) }) }
        assertTrue(runBlocking { repair().run(all = false, now) }.right.isEmpty())
        assertEquals(230, stored().maxHeartRate)
        synced(session = false)
        assertEquals(1, runBlocking { repair().run(all = false, now) }.right.size)
    }

    @Test
    fun anOlderWorkoutIsPutRightOnlyWhenAllAreChecked() {
        saved(bpm = ::counter)
        synced(session = true)
        val later = now + 60 * 86_400L
        assertTrue(runBlocking { repair().run(all = false, later) }.right.isEmpty())
        assertEquals(1, runBlocking { repair().run(all = true, later) }.right.size)
    }

    @Test
    fun aTrimStandsAndAnUndoHasTheRightReadings() {
        saved(AppWorkout(t0, t0 + 1800, ROWING, recordedEnd = end), ::counter)
        synced(session = true)
        runBlocking { repair().run(all = false, now) }
        val w = stored()
        assertEquals(t0 + 1800, w.end)
        assertEquals(end, w.recordedEnd)
        // The strap's figures are for the whole of it, so the trimmed one's come from its readings.
        assertFalse(w.effectFromStrap)
        assertEquals((2L..1800L).maxOf(::real), w.maxHeartRate)
        assertEquals(end, readings().maxOf { it.timestamp })
    }

    @Test
    fun roundPeaksAndAKcalGoalFollow() {
        saved(AppWorkout(t0, end, ROWING, target = "k:5000", targetReachedAt = t0 + 900), ::counter)
        runBlocking { dao.upsertRounds(listOf(AppWorkoutRound(t0, 0, t0 + 1200, t0 + 1500, t0 + 1560, peakBpm = 230), AppWorkoutRound(t0, 1, t0 + 1560))) }
        synced(session = true)
        runBlocking { repair().run(all = false, now) }
        val rounds = runBlocking { dao.roundsOnce(t0) }
        assertEquals(listOf((1200L..1500L).maxOf(::real), null), rounds.map { it.peakBpm })
        assertNull(stored().targetReachedAt)
    }

    @Test
    fun aRecordingWorkoutIsLeftAlone() {
        runBlocking {
            dao.upsertAppWorkout(AppWorkout(t0, null, ROWING))
            dao.insertAppWorkoutHeartRate((30L until 3000L).map { AppWorkoutHeartRate(t0, t0 + it, 40) })
        }
        synced(session = true)
        assertTrue(runBlocking { repair().run(all = true, now) }.right.isEmpty())
        assertEquals(2970, readings().size)
    }

    @Test
    fun itWaitsForTheWorkoutLockAndReadsTheRowAgain() {
        saved(bpm = ::counter)
        synced(session = true)
        val lock = Mutex()
        runBlocking {
            lock.lock()
            val run = async(Dispatchers.Default) { repair(lock).run(all = false, now) }
            delay(SETTLE_MS)
            assertEquals(230, stored().maxHeartRate)
            // Discarded while it waited.
            dao.deleteAppWorkout(t0)
            lock.unlock()
            assertTrue(withTimeout(WAIT_MS) { run.await() }.right.isEmpty())
            assertNull(dao.appWorkoutOnce(t0))
        }
    }

    private companion object {
        const val ROWING = 23
        const val SETTLE_MS = 300L
        const val WAIT_MS = 10_000L
    }
}
