package org.openstrap.app.device

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.openstrap.app.ble.GattClient
import org.openstrap.app.ble.GattStrapLink
import org.openstrap.app.data.settings.CallBuzz
import org.openstrap.protocol.ChannelSession
import org.openstrap.protocol.StrapLink
import org.openstrap.protocol.services.Endpoints
import org.openstrap.protocol.toHex
import org.openstrap.protocol.transport.Reassembler
import org.openstrap.protocol.transport.buildChunks
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a ringing call's buzz sends for each style (#121). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CallBuzzStyleTest {
    /** A strap that offers [endpoints], records each command as "endpoint bytes" and says yes to it. */
    private class AnsweringStrap(endpoints: List<Int>) : StrapLink {
        override val payloadMtu = 244
        override val controlNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        override val dataNotifications = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
        val sent = mutableListOf<String>()
        private var session = 0
        private val listed = endpoints
        private val phone = Reassembler({ true }, { _, data, _ -> data }) { msg ->
            sent += "%04x %s".format(msg.endpoint, msg.payload.toHex())
            reply(msg.endpoint, byteArrayOf((msg.payload[0] + 1).toByte(), 1, 1))
        }

        private fun reply(endpoint: Int, payload: ByteArray) {
            val id = session++ and 0xFF
            buildChunks(endpoint, id, payload, payload.size, false, payloadMtu, false).forEach(dataNotifications::tryEmit)
        }

        /** Adds the endpoints, as the strap's change push does. */
        fun announce() = listed.forEach { reply(Endpoints.SERVICES, byteArrayOf(5, 1, it.toByte(), (it shr 8).toByte(), 0)) }

        override suspend fun writeControl(data: ByteArray) {
            phone.accept(data)
        }

        override suspend fun writeData(data: ByteArray) = Unit
    }

    private fun TestScope.coordinator(strap: AnsweringStrap): BuzzCoordinator {
        val session = ChannelSession(strap)
        session.start(backgroundScope)
        runCurrent()
        strap.announce()
        runCurrent()
        val link = object : LiveLink {
            override val session = session
            override val gatt: GattClient? = null
            override val link: GattStrapLink? = null
            override val activeSession = session
        }
        val updating = MutableStateFlow(false)
        return BuzzCoordinator(backgroundScope, link, updating, StrapCommands(link, updating, {})) {}
    }

    private val motorAndFind = listOf(Endpoints.MOTOR_VIBRATE, Endpoints.FIND_DEVICE)

    /** 0x0018 `03`, app scene, then eight pairs: 30 ms on and 50 ms off, the last one with no pause. */
    private val gentle = "0018 0300010108" + "1e003200".repeat(7) + "1e000000"

    @Test fun `gentle plays its burst on the motor once a second until stopped`() = runTest {
        val strap = AnsweringStrap(motorAndFind)
        val buzzer = coordinator(strap)
        buzzer.startCallBuzz(CallBuzz.GENTLE)
        runCurrent()
        assertEquals(listOf(gentle), strap.sent)
        advanceTimeBy(1_001)
        assertEquals(listOf(gentle, gentle), strap.sent)
        buzzer.stopCallBuzz()
        val sent = strap.sent.size
        advanceTimeBy(10_000)
        assertEquals(sent, strap.sent.size)
    }

    @Test fun `without the motor module gentle is the steady buzz`() = runTest {
        val strap = AnsweringStrap(listOf(Endpoints.FIND_DEVICE))
        coordinator(strap).startCallBuzz(CallBuzz.GENTLE)
        advanceTimeBy(3_000)
        assertEquals(listOf("001a 03"), strap.sent)
    }

    @Test fun `switching from steady to gentle ends the steady buzz first`() = runTest {
        val strap = AnsweringStrap(motorAndFind)
        val buzzer = coordinator(strap)
        buzzer.startCallBuzz(CallBuzz.STEADY)
        buzzer.startCallBuzz(CallBuzz.GENTLE)
        runCurrent()
        assertEquals(listOf("001a 03", "001a 06", gentle), strap.sent)
    }
}
