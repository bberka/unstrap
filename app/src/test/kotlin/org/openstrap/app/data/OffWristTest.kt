package org.openstrap.app.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.ActivityMinute
import org.openstrap.app.data.db.DailyCaloriesRow
import org.openstrap.app.data.db.HeartRateSample
import org.openstrap.app.data.db.HrvSample
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.db.SkinTemperature
import org.openstrap.app.data.db.SleepEdit
import org.openstrap.app.data.db.SleepSession
import org.openstrap.app.data.db.SleepStage
import org.openstrap.app.testing.ZoneRule
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.app.testing.profile
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Time with the strap off the body. It can log a sleep on a table, with a made-up heart rate and no HRV, and it writes a
 * minute of zero steps whether it's worn or not. Neither may count as you.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OffWristTest {
    @get:Rule val zone = ZoneRule()

    private lateinit var db: OpenStrapDatabase
    private val dao get() = db.healthDao()
    private val source get() = SleepSource(dao)
    private val first = LocalDate.of(2026, 9, 1)
    private val you = profile(birthYear = 1990)
    private val bmr = EnergyExpenditure.bmr(70f, 175, 36, you.sex)

    @Before fun open() { db = inMemoryDb() }
    @After fun close() = db.close()

    private fun midnight(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toEpochSecond()

    /** A night 23:00 to 07:00 ending on [d], [worn] on the body or lying on a table, as the strap logs each. */
    private suspend fun night(d: LocalDate, worn: Boolean = true, celsius: Float? = if (worn) 34.8f else 24f, hrv: Boolean = worn): SleepSession {
        val start = midnight(d) - 3600
        val s = SleepSession(start, start + 8 * 3600, midnight(d), deepMinutes = 90, lightMinutes = 270, remMinutes = 100, awakeMinutes = 20)
        dao.insertSleepSessions(listOf(s))
        dao.insertSleepStages(listOf(SleepStage(s.start, s.end, s.start, SleepStage.LIGHT)))
        dao.insertHeartRate((0 until 480).map { HeartRateSample(start + it * 60L, 58) })
        if (hrv) dao.insertHrv((0 until 16).map { HrvSample(start + it * 1800L, 50 + it % 5) })
        if (celsius != null) dao.insertSkinTemperature((0 until 480).map { SkinTemperature(start + it * 60L, celsius) })
        return s
    }

    private suspend fun shown() = source.sessionsOnce(0, Long.MAX_VALUE / 2)

    @Test fun `a sleep logged on a table is left out, a real one stays`() = runBlocking {
        val real = night(first)
        val table = night(first.plusDays(1), worn = false)
        assertEquals(listOf(real), shown())
        assertEquals(shown(), source.sessions(0, Long.MAX_VALUE / 2).first())
        assertEquals(listOf(table.start..table.end), source.offWristOnce(0, Long.MAX_VALUE / 2))
    }

    @Test fun `it takes both signs, no HRV and cold skin`() = runBlocking {
        night(first, worn = false, hrv = true)
        night(first.plusDays(1), worn = true, hrv = false)
        night(first.plusDays(2), worn = false, celsius = null)
        assertEquals(3, shown().size)
        assertTrue(source.offWristOnce(0, Long.MAX_VALUE / 2).isEmpty())
    }

    @Test fun `a sleep the user gave times or deleted stays theirs`() = runBlocking {
        val s = night(first, worn = false)
        dao.upsertSleepEdit(SleepEdit(s.start, nap = false, start = s.start + 600, end = s.end, editedAt = 1))
        assertEquals(s.start + 600, shown().single().start)
        assertTrue(source.offWristOnce(0, Long.MAX_VALUE / 2).isEmpty())
        dao.upsertSleepEdit(SleepEdit(s.start, nap = false, deleted = true, editedAt = 2))
        assertTrue(shown().isEmpty())
        assertTrue(source.nightDeleted(s.end, s.end))
    }

    @Test fun `a night on a table moves no score`() = runBlocking {
        for (n in 0L until 14) night(first.plusDays(n))
        val engine = RecoveryEngine(dao)
        val on = first.plusDays(14)
        night(on.plusDays(1))
        val now = midnight(on.plusDays(1)) + 86_399
        val without = engine.compute(on.plusDays(1), you, ZoneOffset.UTC, now)
        night(on, worn = false)
        assertNull(engine.compute(on, you, ZoneOffset.UTC, midnight(on) + 86_399).tonight)
        val with = engine.compute(on.plusDays(1), you, ZoneOffset.UTC, now)
        assertNotNull(with.readiness.score)
        assertEquals(without.readiness.contributors, with.readiness.contributors)
        assertEquals(without.charge.atWake, with.charge.atWake)
        assertEquals(without.regularity, with.regularity)
    }

    private suspend fun minutes(d: LocalDate, kind: Int, hr: Int?) =
        dao.insertActivity((0 until 1440).map { ActivityMinute(midnight(d) + it * 60L, 0, 0, kind, hr) })

    private suspend fun kcal(d: LocalDate) =
        checkNotNull(RecoveryEngine(dao).calories(d, you, 60f, 185f, null, ZoneOffset.UTC, midnight(d) + 86_400))

    @Test fun `a day with the strap off burns what rest burns and nothing active`() = runBlocking {
        minutes(first, kind = 3, hr = null)
        val d = kcal(first)
        assertEquals(bmr, d.totalKcal, 1f)
        assertEquals(0f, d.activeKcal, 1e-3f)
        assertEquals(0, d.minutesWithData)
        assertTrue(d.partial)
    }

    @Test fun `a still worn day counts, with or without a heart rate every minute`() = runBlocking {
        minutes(first, kind = 0, hr = 65)
        minutes(first.plusDays(1), kind = 0, hr = null)
        for (d in listOf(first, first.plusDays(1))) {
            assertEquals(1440, kcal(d).minutesWithData)
            assertFalse(kcal(d).partial)
            assertEquals(bmr * 0.15f, kcal(d).activeKcal, 1f)
        }
    }

    @Test fun `the made-up heart rate of a night on a table isn't activity`() = runBlocking {
        minutes(first, kind = 0, hr = 58)
        night(first, worn = false)
        val d = kcal(first)
        // 00:00 to 07:00 of it, both ends included.
        assertEquals(1440 - 421, d.minutesWithData)
        assertEquals((1440 - 421) / 1440f * bmr * 0.15f, d.activeKcal, 1f)
    }

    @Test fun `the evening of a night on a table isn't worn either`() = runBlocking {
        minutes(first, kind = 0, hr = 58)
        night(first.plusDays(1), worn = false)
        val table = midnight(first.plusDays(1)) - 3600
        assertEquals(listOf(table..table + 8 * 3600), source.offWristOnce(midnight(first), midnight(first) + 86_399))
        // From 23:00 on.
        assertEquals(1440 - 60, kcal(first).minutesWithData)
    }

    @Test fun `a new rule writes an old row again, on a day without data too`() = runBlocking {
        minutes(first, kind = 3, hr = null)
        dao.insertDailyCalories(listOf(DailyCaloriesRow(first, 0, 2019f, 263f, 1756f, 1440, false, 0f, 0f, "")))
        val history = DailyCaloriesHistory(dao)
        val now = midnight(first.plusDays(30))
        history.update(you, profileChanged = false, zone = ZoneOffset.UTC, now = now)
        assertEquals(263f, dao.dailyCaloriesOnce(first, first).single().activeKcal, 1e-3f)
        history.update(you, profileChanged = false, zone = ZoneOffset.UTC, now = now, modelChanged = true)
        val row = dao.dailyCaloriesOnce(first, first).single()
        assertEquals(0f, row.activeKcal, 1e-3f)
        assertTrue(row.partial)
    }
}
