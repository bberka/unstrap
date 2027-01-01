package org.openstrap.app.testing

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.StrapCommandException
import org.openstrap.app.device.StrapController
import org.openstrap.app.device.SyncRecord
import org.openstrap.app.device.SyncState
import org.openstrap.protocol.services.Alarm
import org.openstrap.protocol.services.AlarmCapabilities
import org.openstrap.protocol.services.MoveReminder
import org.openstrap.protocol.services.Setting
import org.openstrap.protocol.services.SettingsCodec
import org.openstrap.protocol.services.SettingsGroup
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED

/**
 * A connected strap whose health group holds [listed] and takes each write, unless [refuses]. [writes] are what it was
 * asked to write.
 */
class SettingsStrap(listed: List<Setting> = SHARED_AND_MOVE) {
    var refuses = false
    val writes = CopyOnWriteArrayList<List<Setting>>()

    /** How often the alarms were read, which comes before the health group. */
    var reads = 0

    /** A read of the health group waits for [releaseRead]. */
    var holdRead = false
    private var held: Continuation<Any?>? = null

    fun releaseRead() {
        holdRead = false
        held?.resumeWith(Result.success(health))
        held = null
    }

    private var health = SettingsGroup(SettingsCodec.GROUP_HEALTH, 3, listed.associateBy { it.key })
    val connection = MutableStateFlow<ConnectionState>(ConnectionState.Connected(71, "3.27.0.1"))
    private val record = MutableStateFlow(SyncRecord())
    private val sync = MutableStateFlow<SyncState>(SyncState.Idle)
    private val finding = MutableStateFlow(false)
    private val flows = mutableMapOf<String, Any>()

    @Suppress("UNCHECKED_CAST")
    val controller: StrapController =
        Proxy.newProxyInstance(StrapController::class.java.classLoader, arrayOf(StrapController::class.java)) { proxy, method, args ->
            fun done(r: Result<Any?>): Any {
                (args.last() as Continuation<Any?>).resumeWith(r)
                return COROUTINE_SUSPENDED
            }
            when {
                method.name == "hashCode" -> System.identityHashCode(proxy)
                method.name == "equals" -> proxy === args[0]
                method.name == "toString" -> "settings strap"
                method.name == "getConnection" -> connection
                method.name == "getSyncRecord" -> record
                method.name == "getSync" -> sync
                method.name == "getFindingStrap" -> finding
                method.name == "readAlarms" -> {
                    reads++
                    done(Result.success(AlarmCapabilities(1, 10, false, false) to listOf(Alarm(0, 6, 30, Alarm.WEEKDAYS, enabled = true))))
                }
                method.name == "readHealthSettings" ->
                    if (connection.value !is ConnectionState.Connected) done(Result.failure(StrapCommandException("The strap isn't connected")))
                    else if (holdRead) { held = args.last() as Continuation<Any?>; COROUTINE_SUSPENDED } else done(Result.success(health))
                method.name == "writeHealthSettings" -> {
                    val written = args[1] as List<Setting>
                    writes += written
                    if (refuses) done(Result.failure(StrapCommandException("refused")))
                    else {
                        health = health.copy(settings = health.settings + written.associateBy { it.key })
                        done(Result.success(Unit))
                    }
                }
                StateFlow::class.java.isAssignableFrom(method.returnType) -> flows.getOrPut(method.name) { MutableStateFlow<Any?>(null) }
                SharedFlow::class.java.isAssignableFrom(method.returnType) -> flows.getOrPut(method.name) { MutableSharedFlow<Any?>() }
                method.returnType == java.lang.Boolean.TYPE -> false
                else -> Unit
            }
        } as StrapController

    companion object {
        val SHARED_AND_MOVE = listOf(SettingsCodec.boolSetting(SettingsCodec.KEY_HR_PUSH, true)) +
            MoveReminder(true, 8 * 60, 21 * 60, MoveReminder.Break(true, 12 * 60, 14 * 60)).settings()
    }
}
