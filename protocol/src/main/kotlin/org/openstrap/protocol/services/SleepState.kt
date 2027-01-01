package org.openstrap.protocol.services

import org.openstrap.protocol.u8

/**
 * The strap's sleep state, `06 state` pushed on 0x001D: 1 asleep, 0 awake. Read from Zepp 10.10.5 (q7l, qhv), which
 * listens for it on every connection. It hasn't been seen from the strap yet, so nothing may count on it coming.
 */
object SleepState {
    const val PUSH = 0x06

    /** True asleep, false awake, null for another message or a state Zepp doesn't know either. */
    fun parse(payload: ByteArray): Boolean? = when {
        payload.size < 2 || payload.u8(0) != PUSH -> null
        payload.u8(1) == 1 -> true
        payload.u8(1) == 0 -> false
        else -> null
    }
}
