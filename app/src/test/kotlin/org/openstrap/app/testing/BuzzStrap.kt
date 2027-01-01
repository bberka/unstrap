package org.openstrap.app.testing

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.StrapCommandException
import org.openstrap.app.device.StrapController
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/** A strap that only buzzes: [buzzes] are the patterns it played. Any other command fails the test. */
class BuzzStrap(connected: Boolean = true) {
    val connection = MutableStateFlow<ConnectionState>(if (connected) ConnectionState.Connected(80, "3.27.0.1") else ConnectionState.Disconnected)
    val worn = MutableStateFlow<Boolean?>(true)
    val asleep = MutableStateFlow<Boolean?>(null)
    val syncEnded = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val buzzes = CopyOnWriteArrayList<List<Int>>()

    /** Run as a pattern is played. */
    var onBuzz: () -> Unit = {}

    val controller: StrapController =
        Proxy.newProxyInstance(StrapController::class.java.classLoader, arrayOf(StrapController::class.java)) { proxy, method, args ->
            when (method.name) {
                "getConnection" -> connection
                "getWorn" -> worn
                "getAsleep" -> asleep
                "getSyncEnded" -> syncEnded
                "backgroundConnect" -> Unit
                "getAlarmsChanged", "getSettingsChanged" -> MutableSharedFlow<Any>()
                "readAlarms", "readHealthSettings" -> throw StrapCommandException("not here")
                "buzz" -> {
                    @Suppress("UNCHECKED_CAST")
                    buzzes += args[0] as List<Int>
                    onBuzz()
                }
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "BuzzStrap"
                else -> error("not expected: ${method.name}")
            }
        } as StrapController
}
