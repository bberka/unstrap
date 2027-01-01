package org.openstrap.app.device

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.openstrap.app.ble.GattClient
import org.openstrap.app.ble.StrapUuids
import org.openstrap.app.data.catching
import org.openstrap.protocol.ChannelSession
import org.openstrap.protocol.services.Endpoints
import org.openstrap.protocol.services.LiveHeartRate
import org.openstrap.protocol.services.SportSession
import org.openstrap.protocol.toHex
import org.openstrap.protocol.u8

/**
 * Live heart rate from the strap, on the channel push, or the standard 2A37 characteristic without it. As in Zepp
 * 10.10.5 it streams only while something uses it ([wanted]): a screen that shows it, with the app in front, or a
 * workout recording. Never just because the strap connected. There is no switch for it, as in Zepp: the strap's own
 * measuring is set by its monitor frequency.
 */
// One setter per reason to stream, as StrapController has them, plus start, stop and the reading.
@Suppress("TooManyFunctions")
internal class LiveHeartRateStream(
    private val scope: CoroutineScope,
    private val link: LiveLink,
    private val connection: StateFlow<ConnectionState>,
    private val firmwareUpdating: StateFlow<Boolean>,
    private val log: (String) -> Unit,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) {
    val liveHeartRate = MutableStateFlow<Int?>(null)
    val heartRateReadings = MutableSharedFlow<Int>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Which of the strap's heart rate sources is shown and recorded ([HeartRateSources]); guarded by itself. */
    private val sources = HeartRateSources()

    /** Why live HR is wanted, besides a screen showing it: the app in front, a workout recording, or a LAN subscriber. */
    private enum class Reason { AppVisible, Workout, LanSubscriber }

    private val reasons = MutableStateFlow<Set<Reason>>(emptySet())

    /** The screens showing live HR now, each by its own key (Zepp's HeartRateCenter consumers). */
    private val screens = MutableStateFlow<Set<Any>>(emptySet())

    /** A workout records it, a LAN subscriber wants it, or a screen shows it with the app in front. */
    private fun wanted(r: Set<Reason>, shown: Set<Any>) =
        Reason.Workout in r || Reason.LanSubscriber in r || (Reason.AppVisible in r && shown.isNotEmpty())

    /** Bumped by each new connection, so a stream is opened again even when the link dropped and came back unseen. */
    private val connects = MutableStateFlow(0)

    /** True from the first command of a stream to the end of its stop, so a stop is sent only for a stream that opened. */
    private val wireOpen = MutableStateFlow(false)

    /** The session and client the open stream was sent on, for its stop. Touched by the one coroutine in [follow] only. */
    private var openSession: ChannelSession? = null
    private var openClient: GattClient? = null

    /** The open stream has brought a heart rate, so it runs whatever the strap answered to the start. */
    @Volatile private var heard = false

    /** What [follow] acts on: stream or not, on which connection. */
    private data class Plan(val stream: Boolean, val connect: Int)

    init {
        // One ordered coroutine owns the wire: collectLatest ends a stream (cancelled, then joined) before the next
        // block starts, so a stop and a start can't cross, and a failed flash that ends firmwareUpdating restarts it.
        scope.launch {
            combine(reasons, screens, connection, firmwareUpdating, connects) { r, shown, c, fw, n ->
                Plan(wanted(r, shown) && c is ConnectionState.Connected && !fw, n)
            }.distinctUntilChanged().collectLatest { follow(it) }
        }
    }

    fun setAppVisible(visible: Boolean) { set(Reason.AppVisible, visible) }

    /** Called with true at each workout's start, also when the one before left the stream on. */
    fun setWorkoutActive(active: Boolean) {
        if (active) {
            synchronized(sources) { sources.newWorkout() }
            frameLog = FrameLog()
        }
        if (set(Reason.Workout, active)) log(if (active) "workout started: live hr stays on in the background" else "workout ended")
    }

    fun setLanSubscriberActive(active: Boolean) {
        if (set(Reason.LanSubscriber, active)) log(if (active) "lan subscriber: live hr started" else "lan subscriber: live hr stopped")
    }

    /** A screen showing live HR came or went. */
    fun showOnScreen(key: Any, shown: Boolean) {
        screens.update { if (shown) it + key else it - key }
    }

    /** True when [reason] changed. */
    private fun set(reason: Reason, on: Boolean): Boolean {
        var changed = false
        reasons.update { current ->
            changed = (reason in current) != on
            if (on) current + reason else current - reason
        }
        return changed
    }

    /**
     * A new connection, set up but not yet shown as Connected: starts again if something still uses it, as Zepp's `uyl.f`
     * restarts its consumers.
     */
    fun onConnected() {
        connects.update { it + 1 }
    }

    /** The link ended: the stream with it. */
    fun onLinkEnded() {
        liveHeartRate.value = null
        synchronized(sources) { sources.reset() }
    }

    /**
     * Stops streaming and returns once the strap has been told (or a few seconds passed), for a firmware update, which
     * sets [firmwareUpdating] first: the stream follows it on its own, and starts again if the update fails.
     */
    suspend fun pause() {
        withTimeoutOrNull(PAUSE_WAIT_MS) { wireOpen.first { !it } }
    }

    private suspend fun follow(plan: Plan) {
        if (plan.stream) stream() else closeWire()
    }

    /** Tells the strap to stop, if a stream was opened and the link is still up. Not cancellable: both commands go out. */
    private suspend fun closeWire() {
        liveHeartRate.value = null
        val s = openSession
        val client = openClient
        openSession = null
        openClient = null
        if (!wireOpen.value) return
        withContext(NonCancellable) {
            if (connection.value is ConnectionState.Connected) stop(s, client)
            wireOpen.value = false
        }
    }

    private suspend fun stream() {
        liveHeartRate.value = null
        val s = link.activeSession ?: return
        val client = link.gatt ?: return
        synchronized(sources) { sources.reset() }
        heard = false
        openSession = s
        openClient = client
        wireOpen.value = true
        coroutineScope {
            launch { clearWhenStale() }
            val channel = s.services.has(Endpoints.HEART_RATE)
            listen(s, client, channel)
            startUntilItRuns(s, client, channel)
            while (isActive) {
                delay(LiveHeartRate.KEEP_ALIVE_MS)
                // Zepp only logs the keep-alive's result: a failed one doesn't stop the stream.
                catching {
                    if (channel) {
                        s.send(Endpoints.OPEN_APP, LiveHeartRate.KEEP_ALIVE)
                    } else {
                        val keepAlive = LiveHeartRate.LEGACY_KEEP_ALIVE
                        client.write(StrapUuids.HEART_RATE_SERVICE, StrapUuids.HR_CONTROL, keepAlive, withResponse = true)
                    }
                }.onFailure { log("live hr keep-alive failed: $it") }
            }
        }
    }

    /**
     * Starts the stream, and again after a wait each time it fails, for as long as something uses it: the strap runs no
     * session of its own for a walk, run, treadmill or cycling, so this stream is all the heart rate they have.
     */
    private suspend fun startUntilItRuns(s: ChannelSession, client: GattClient, channel: Boolean) {
        var tries = 0
        while (true) {
            val started = catching {
                if (channel) {
                    startChannel(s)
                } else {
                    client.write(StrapUuids.HEART_RATE_SERVICE, StrapUuids.HR_CONTROL, LiveHeartRate.LEGACY_START, withResponse = true)
                    log("live hr started via 2A39")
                    true
                }
            }.onFailure { log("live hr start failed: $it") }.getOrDefault(false)
            if (started || heard) return
            val wait = RETRY_WAITS_MS[tries.coerceAtMost(RETRY_WAITS_MS.lastIndex)]
            tries++
            log("live hr not started, try ${tries + 1} in $wait ms")
            delay(wait)
            if (heard) return
        }
    }

    /**
     * The 0x001D open, then the 0x0048 subscribe; true once the strap accepts the subscribe. Zepp's `az5` gives up unless
     * the open answers `05 00` within 15 s. Here a refused or missing answer is only logged, since the strap sends heart
     * rate on the subscribe alone (hardware-tests.md result 1b).
     */
    private suspend fun startChannel(s: ChannelSession): Boolean {
        catching { s.request(Endpoints.OPEN_APP, LiveHeartRate.OPEN, OPEN_TIMEOUT_MS) { it.isNotEmpty() && it.u8(0) == OPEN_REPLY } }
            .onSuccess {
                val ok = it.size >= 2 && it.u8(1) == OPEN_OK
                log(if (ok) "live hr open: ${it.toHex()}" else "live hr open refused: ${it.toHex()}, subscribing anyway")
            }
            .onFailure { log("live hr open failed, subscribing anyway: $it") }
        val subscribed = s.request(Endpoints.HEART_RATE, LiveHeartRate.SUBSCRIBE, SUBSCRIBE_TIMEOUT_MS) {
            it.isNotEmpty() && it.u8(0) == SUBSCRIBE_REPLY
        }
        log("live hr subscribe: ${subscribed.toHex()}")
        return subscribed.size >= 2 && subscribed.u8(1) == SUBSCRIBE_OK
    }

    /**
     * Collects the channel push on a strap that has 0x0048 ([channel]), else the standard 2A37 characteristic, in this
     * stream's job. Never both: Zepp builds one path per connection and subscribes to 2A37 only on a strap without
     * 0x0048 (`srg0.h`; its 2A37 class `gok` exists only inside the GATT path `dok`).
     */
    private suspend fun CoroutineScope.listen(s: ChannelSession, client: GattClient, channel: Boolean) {
        // The subscribe's own answer comes here too, so the first push with and without a reading are logged by themselves:
        // they tell a stream that never started from a strap that can't read the pulse.
        var emptyLogged = false
        launch {
            s.messagesFor(Endpoints.HEART_RATE).collect { p ->
                if (p.isEmpty() || p.u8(0) != PUSH) return@collect
                val bpm = LiveHeartRate.parsePush(p)
                if (bpm != null && !heard) {
                    log("live hr: first reading $bpm bpm (${p.toHex()})")
                    heard = true
                } else if (bpm == null && !emptyLogged) {
                    emptyLogged = true
                    log("live hr: the strap sends no reading (${p.toHex()})")
                }
                if (bpm != null) offer(HeartRateSources.Source.CHANNEL, bpm, noReading = false)
            }
        }
        // A run of keep-alives is answered alike; log the answer each time it changes (`05 00` open, `05 03` closed).
        var last: String? = null
        launch {
            s.messagesFor(Endpoints.OPEN_APP).collect { p ->
                val hex = p.toHex()
                if (p.isNotEmpty() && p.u8(0) == OPEN_REPLY && hex != last) {
                    last = hex
                    log("live hr 001d < $hex")
                }
            }
        }
        if (channel) return
        var measurements = 0
        launch {
            client.notifications.filter { it.characteristic == StrapUuids.HR_MEASUREMENT }
                .collect { n ->
                    if (measurements++ == 0) log("live hr 2a37 < ${n.value.toHex()}")
                    val offBody = LiveHeartRate.measurementOffBody(n.value)
                    val bpm = LiveHeartRate.parseMeasurement(n.value)
                    if (offBody || bpm != null) offer(HeartRateSources.Source.MEASUREMENT, bpm, offBody)
                }
        }
        catching { client.enableNotifications(StrapUuids.HEART_RATE_SERVICE, StrapUuids.HR_MEASUREMENT) }
            .onFailure { log("2A37 subscribe failed: $it") }
    }

    private suspend fun stop(s: ChannelSession?, client: GattClient?) {
        catching {
            if (s != null && s.services.has(Endpoints.HEART_RATE)) {
                s.send(Endpoints.OPEN_APP, LiveHeartRate.CLOSE)
                s.send(Endpoints.HEART_RATE, LiveHeartRate.UNSUBSCRIBE)
            } else {
                client?.write(StrapUuids.HEART_RATE_SERVICE, StrapUuids.HR_CONTROL, LiveHeartRate.LEGACY_STOP, withResponse = true)
            }
        }.onFailure { log("live hr stop failed: $it") }
    }

    /**
     * A `12` or `14` frame of the strap's workout session (0x0019), [raw] as it came: whether the strap is off the arm, and
     * the heart rate only while the live stream is silent ([HeartRateSources]). It arrives through [StrapManager] whether
     * or not this stream runs.
     */
    fun onSessionData(data: SportSession.Push.Data, raw: ByteArray) {
        if (frameLog.wants(data, raw)) {
            log("sport session frame, ${data.masks} masks, hr ${data.heartRate ?: if (data.noReading) "0" else "none"}: ${raw.toHex()}")
        }
        val decision = synchronized(sources) {
            sources.offerSession(data.heartRate, data.noReading, plain = data.masks == 1, now = clock())
        }
        act(HeartRateSources.Source.SESSION, decision)
    }

    @Volatile private var frameLog = FrameLog()

    /**
     * Which of a workout's session frames are logged, one a second being too many for the kept log: the first, the first
     * with a heart rate, and each new set of fields, up to [MAX_LINES]. Their layout per sport is still being learned.
     */
    private class FrameLog {
        private val masks = HashSet<List<Long>>()
        private var heartRate = false
        private var lines = 0

        fun wants(data: SportSession.Push.Data, raw: ByteArray): Boolean {
            // The workout's first frame is always a new set of fields.
            val newFields = masks.add(SportSession.dataMasks(raw).orEmpty())
            val firstHeartRate = data.heartRate != null && !heartRate
            if (firstHeartRate) heartRate = true
            return (lines < MAX_LINES && (newFields || firstHeartRate)).also { if (it) lines++ }
        }
    }

    private fun offer(source: HeartRateSources.Source, bpm: Int?, noReading: Boolean) =
        act(source, synchronized(sources) { sources.offer(source, bpm, noReading, clock()) })

    private fun act(source: HeartRateSources.Source, decision: HeartRateSources.Decision) {
        when (decision) {
            is HeartRateSources.Decision.Reading -> onReading(decision.bpm)
            HeartRateSources.Decision.NoReading -> {
                if (liveHeartRate.value != null) log("live hr: no reading from the strap ($source)")
                liveHeartRate.value = null
            }
            HeartRateSources.Decision.Ignore -> Unit
        }
    }

    /** A number no source has refreshed for [HeartRateSources.STALE_MS] is cleared rather than left on screen. */
    private suspend fun clearWhenStale() {
        while (true) {
            delay(STALE_CHECK_MS)
            val stale = synchronized(sources) { sources.isStale(clock()).also { if (it) sources.cleared() } }
            if (stale && liveHeartRate.value != null) {
                log("live hr: no reading for ${HeartRateSources.STALE_MS} ms, cleared")
                liveHeartRate.value = null
            }
        }
    }

    /**
     * Shown live, and recorded during a workout; the strap also records per-second HR itself and history sync stores it.
     * Called directly only by the emulator's simulated strap.
     */
    fun onReading(bpm: Int) {
        liveHeartRate.value = bpm
        heartRateReadings.tryEmit(bpm)
    }

    private companion object {
        const val OPEN_TIMEOUT_MS = 15_000L
        const val OPEN_OK = 0x00
        const val SUBSCRIBE_TIMEOUT_MS = 5_000L
        const val OPEN_REPLY = 0x05
        const val SUBSCRIBE_REPLY = 0x04
        const val SUBSCRIBE_OK = 0x01
        const val PUSH = 0x05

        /** The waits between tries to start, the last one for every try after it. */
        val RETRY_WAITS_MS = longArrayOf(2_000, 5_000, 10_000, 30_000)
        const val STALE_CHECK_MS = 2_000L
        const val PAUSE_WAIT_MS = 5_000L
        const val MAX_LINES = 10
    }
}
