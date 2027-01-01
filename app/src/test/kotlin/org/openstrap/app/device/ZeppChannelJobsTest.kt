package org.openstrap.app.device

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.testing.inMemoryDb
import org.openstrap.protocol.ByteWriter
import org.openstrap.protocol.ChannelSession
import org.openstrap.protocol.StrapLink
import org.openstrap.protocol.services.Endpoints
import org.openstrap.protocol.services.ReadinessCodec
import org.openstrap.protocol.transport.Reassembler
import org.openstrap.protocol.transport.buildChunks
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** Which readiness scores a sync keeps when Zepp has written its own over the strap's (#120). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ZeppChannelJobsTest {
    /** A strap that answers each score request with [scores]. */
    private class ScoringStrap : StrapLink {
        override val payloadMtu = 244
        override val controlNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        override val dataNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        var scores: List<ByteArray> = emptyList()
        private var session = 0
        private val phone = Reassembler({ true }, { _, data, _ -> data }) { msg ->
            val head = byteArrayOf((ReadinessCodec.SCORE + 1).toByte(), 0, scores.size.toByte())
            reply(msg.endpoint, scores.fold(head) { all, record -> all + record })
        }

        fun reply(endpoint: Int, payload: ByteArray) {
            val id = session++ and 0xFF
            buildChunks(endpoint, id, payload, payload.size, false, payloadMtu, false).forEach(dataNotifications::tryEmit)
        }

        override suspend fun writeControl(data: ByteArray) {
            phone.accept(data)
        }

        override suspend fun writeData(data: ByteArray) = Unit
    }

    private class Cursors : SyncCursors {
        val values = mutableMapOf<String, Long>()
        override suspend fun get(key: String) = values[key]
        override suspend fun set(key: String, epochSeconds: Long) {
            values[key] = epochSeconds
        }
    }

    private lateinit var db: OpenStrapDatabase
    private val strap = ScoringStrap()
    private val cursors = Cursors()
    private val monday = LocalDate.of(2026, 11, 9)

    @Before fun open() {
        db = inMemoryDb()
    }

    @After fun close() = db.close()

    private fun midnight(day: LocalDate) = day.atStartOfDay(ZoneOffset.UTC).toEpochSecond()

    /** A 44-byte score record of version 4.[sub]. */
    private fun record(day: LocalDate, sub: Int, score: Int): ByteArray {
        val at = midnight(day)
        return ByteWriter().u32(at).u32(at + 8 * 3600).u8(0).u8(4).u8(50).u8(55).u8(0).u8(4).u8(sub).u8(score).toByteArray() +
            ByteArray(28) { -1 }
    }

    private fun TestScope.jobs(): ZeppChannelJobs {
        val session = ChannelSession(strap)
        session.start(backgroundScope)
        runCurrent()
        strap.reply(Endpoints.SERVICES, byteArrayOf(5, 1, Endpoints.READINESS.toByte(), (Endpoints.READINESS shr 8).toByte(), 0))
        runCurrent()
        return ZeppChannelJobs(session, db.healthDao(), cursors, ZoneOffset.UTC, {}) {}
    }

    private suspend fun ZeppChannelJobs.sync(vararg records: ByteArray) {
        strap.scores = records.toList()
        assertTrue(readiness(ReadinessCodec.SCORE))
    }

    private suspend fun saved() =
        db.healthDao().strapReadinessAll().sortedBy { it.day }.map { Triple(it.day, it.score, it.algorithmVersion) }

    @Test fun `a score Zepp wrote back doesn't replace the strap's own`() = runTest {
        val jobs = jobs()
        jobs.sync(record(monday, 3, 74))
        jobs.sync(record(monday, 4, 80), record(monday.plusDays(1), 4, 81))
        assertEquals(listOf(Triple(monday, 74, "4.3"), Triple(monday.plusDays(1), 81, "4.4")), saved())
        // The next request still starts after the newest day the strap sent.
        assertEquals(midnight(monday.plusDays(1)) + 1, cursors.values["gdsp_readiness_08"])
    }

    @Test fun `the strap's own score replaces Zepp's and its own earlier one`() = runTest {
        val jobs = jobs()
        jobs.sync(record(monday, 4, 80))
        jobs.sync(record(monday, 3, 74))
        assertEquals(listOf(Triple(monday, 74, "4.3")), saved())
        jobs.sync(record(monday, 3, 76))
        assertEquals(listOf(Triple(monday, 76, "4.3")), saved())
    }

    @Test fun `a newer score of Zepp's replaces its earlier one`() = runTest {
        val jobs = jobs()
        jobs.sync(record(monday, 4, 80))
        jobs.sync(record(monday, 4, 82))
        assertEquals(listOf(Triple(monday, 82, "4.4")), saved())
    }

    @Test fun `several days in one reply are all saved`() = runTest {
        jobs().sync(record(monday, 3, 74), record(monday.plusDays(1), 3, 90), record(monday.plusDays(2), 3, 91))
        assertEquals(listOf(74, 90, 91), saved().map { it.second })
    }
}
