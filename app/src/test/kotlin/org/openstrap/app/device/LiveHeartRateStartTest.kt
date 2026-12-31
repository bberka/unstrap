package org.openstrap.app.device

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.ble.GattClient
import org.openstrap.app.ble.GattStrapLink
import org.openstrap.protocol.ChannelSession
import org.openstrap.protocol.StrapLink
import org.openstrap.protocol.hexToBytes
import org.openstrap.protocol.services.Endpoints
import org.openstrap.protocol.toHex
import org.openstrap.protocol.transport.Reassembler
import org.openstrap.protocol.transport.buildChunks
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A workout's live heart rate when the strap refuses the start or doesn't answer it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveHeartRateStartTest {
    /** Answers the open with [open] and the subscribe with [subscribe], null for no answer, and keeps what it was sent. */
    private class Strap(var open: String?, var subscribe: String?) : StrapLink {
        override val payloadMtu = 244
        override val controlNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        override val dataNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        val sent = mutableListOf<String>()
        private var session = 0
        private val phone = Reassembler({ true }, { _, data, _ -> data }) { msg ->
            val hex = msg.payload.toHex()
            sent += hex
            when (hex) {
                OPEN -> open?.let { push(msg.endpoint, it) }
                SUBSCRIBE -> subscribe?.let { push(msg.endpoint, it) }
            }
        }

        fun push(endpoint: Int, hex: String) {
            val payload = hex.hexToBytes()
            buildChunks(endpoint, session++ and 0xFF, payload, payload.size, false, payloadMtu, false).forEach(dataNotifications::tryEmit)
        }

        override suspend fun writeControl(data: ByteArray) {
            phone.accept(data)
        }

        override suspend fun writeData(data: ByteArray) = Unit
    }

    private val log = mutableListOf<String>()

    /** A workout recording on [strap], connected. */
    private fun TestScope.record(strap: Strap): LiveHeartRateStream {
        val session = ChannelSession(strap)
        session.start(backgroundScope)
        runCurrent()
        // The services the strap lists: 0x001D and 0x0048, unencrypted.
        strap.push(Endpoints.SERVICES, "05011d0000")
        strap.push(Endpoints.SERVICES, "0501480000")
        runCurrent()
        val client = GattClient(RuntimeEnvironment.getApplication(), "AA:BB:CC:00:01:01")
        val link = object : LiveLink {
            override val session = session
            override val gatt = client
            override val link: GattStrapLink? = null
            override val activeSession = session
        }
        val connected = MutableStateFlow<ConnectionState>(ConnectionState.Connected(64, null))
        val live = LiveHeartRateStream(
            backgroundScope, link, connected, MutableStateFlow(false), { log += it }, clock = { testScheduler.currentTime },
        )
        live.setWorkoutActive(true)
        runCurrent()
        return live
    }

    private fun Strap.reads(bpm: String) = push(Endpoints.HEART_RATE, bpm)

    @Test
    fun aGoodStartIsSentOnceAndItsFirstReadingLogged() = runTest {
        val strap = Strap(open = "0500", subscribe = "0401")
        val live = record(strap)
        strap.reads("054f00")
        strap.reads("055000")
        runCurrent()
        assertEquals(80, live.liveHeartRate.value)
        advanceTimeBy(60_000)
        assertEquals(1, strap.sent.count { it == OPEN })
        assertEquals(1, strap.sent.count { it == SUBSCRIBE })
        assertEquals(listOf("live hr: first reading 79 bpm (054f00)"), log.filter { "first reading" in it })
    }

    @Test
    fun aRefusedOpenStillSubscribesAndShowsTheReadings() = runTest {
        val strap = Strap(open = "0503", subscribe = "0401")
        val live = record(strap)
        assertEquals(1, strap.sent.count { it == SUBSCRIBE })
        strap.reads("054f00")
        runCurrent()
        assertEquals(79, live.liveHeartRate.value)
        assertTrue(log.any { "open refused" in it })
    }

    @Test
    fun anUnansweredOpenStillSubscribes() = runTest {
        val strap = Strap(open = null, subscribe = "0401")
        record(strap)
        advanceTimeBy(15_001)
        assertEquals(1, strap.sent.count { it == SUBSCRIBE })
    }

    @Test
    fun aFailedStartIsTriedAgainUntilItWorks() = runTest {
        val strap = Strap(open = "0500", subscribe = null)
        val live = record(strap)
        // Unanswered for 5 s, then refused after the 2 s wait, then accepted after the 5 s one.
        advanceTimeBy(6_000)
        assertEquals(1, strap.sent.count { it == SUBSCRIBE })
        strap.subscribe = "0400"
        advanceTimeBy(1_500)
        assertEquals(2, strap.sent.count { it == SUBSCRIBE })
        strap.subscribe = "0401"
        advanceTimeBy(5_000)
        assertEquals(3, strap.sent.count { it == SUBSCRIBE })
        strap.reads("054f00")
        runCurrent()
        assertEquals(79, live.liveHeartRate.value)
        advanceTimeBy(8_000)
        assertEquals(3, strap.sent.count { it == SUBSCRIBE })
    }

    @Test
    fun readingsWithoutAnAnswerEndTheTries() = runTest {
        val strap = Strap(open = "0500", subscribe = null)
        val live = record(strap)
        strap.reads("054f00")
        advanceTimeBy(60_000)
        assertEquals(1, strap.sent.count { it == SUBSCRIBE })
        assertTrue(live.liveHeartRate.value == null) // Nothing after the first, so it was cleared as stale.
    }

    @Test
    fun theTriesEndWithTheWorkout() = runTest {
        val strap = Strap(open = "0500", subscribe = null)
        val live = record(strap)
        advanceTimeBy(6_000)
        live.setWorkoutActive(false)
        runCurrent()
        val before = strap.sent.count { it == SUBSCRIBE }
        advanceTimeBy(120_000)
        assertEquals(before, strap.sent.count { it == SUBSCRIBE })
        assertTrue(strap.sent.last() == "0300")
    }

    @Test
    fun aStrapThatReadsNothingIsLoggedOnce() = runTest {
        val strap = Strap(open = "0500", subscribe = "0401")
        val live = record(strap)
        repeat(3) { strap.reads("050000") }
        runCurrent()
        assertEquals(null, live.liveHeartRate.value)
        assertEquals(1, log.count { "sends no reading" in it })
    }

    private companion object {
        const val OPEN = "0401"
        const val SUBSCRIBE = "0301"
    }
}
