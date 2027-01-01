package org.openstrap.app.device

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.openstrap.app.R
import org.openstrap.app.data.catching
import org.openstrap.app.i18n.Strings
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.protocol.ChannelSession

/**
 * History sync, queued as Zepp 10.10.5 does: a connect with the app in front, a user action and the strap's pushes.
 * Background syncs are unstrap's own timing: every strap ping (about every 6 h, where Zepp takes each 12th), and a
 * connect behind the app once the last full sync is 6 h old. One queue, one sync at a time, nothing retried on its own.
 * Then the work that follows each sync (body signals, workout gap fill, workout effect, daily calories).
 */
// The sync queue and each piece of work after a sync, as small functions.
@Suppress("TooManyFunctions", "LongParameterList")
internal class SyncCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val dao: HealthDao,
    private val link: LiveLink,
    private val firmwareUpdating: StateFlow<Boolean>,
    private val notifiers: Notifiers,
    private val log: (String) -> Unit,
    /** Whether a phone workout records: Zepp starts no connect or background sync during a phone GPS workout. */
    private val workoutActive: () -> Boolean,
    /** After every finished sync: Zepp's doFree writes the clock with its DST hint. */
    private val afterFinished: suspend (ChannelSession) -> Unit,
    /** Keeps the phone awake through a background sync, which a sleeping phone would stall. */
    private val awake: Awake,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Where a sync's findings go: a detected workout, and the morning's body-signal alert. */
    class Notifiers(val autoDetected: AutoDetectNotifier, val healthAlerts: HealthAlertNotifier)

    /** Holds the phone awake, for at most so many ms or until the [Hold] is let go. Holds don't touch each other. */
    fun interface Awake {
        fun hold(ms: Long): Hold
    }

    fun interface Hold {
        fun release()
    }

    val sync = MutableStateFlow<SyncState>(SyncState.Idle)

    /** A sync the user asked for that sent nothing, and why, for the screen to say. */
    val syncSkipped = MutableSharedFlow<SyncSkip>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val syncRecord = MutableStateFlow(SyncRecord())
    val syncEnded = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The start of each phone workout whose heart rate a sync put right ([WorkoutHeartRateRepair]). */
    val workoutsCorrected = MutableSharedFlow<Long>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Whether the app is in front: Zepp's connect sync needs it. */
    @Volatile private var appVisible = false

    private val policy = SyncPolicy()

    /** Zepp's per-device queue: capacity 5, run one task at a time by a single consumer. */
    private val queue = Channel<SyncTask>(SyncPolicy.QUEUE_CAPACITY, BufferOverflow.DROP_OLDEST)

    @Volatile private var running = false

    /** A sync is running, so a firmware install mustn't start. */
    val isSyncing: Boolean get() = running

    init {
        // What the last runs left, kept across restarts: the one status the header, the Strap page and the widgets read.
        scope.launch {
            catching { settings.strapSnapshot.first() }.onSuccess { kept ->
                // Not once a sync has run in this process: its own result is newer.
                syncRecord.update {
                    if (it.lastAttempt != null) it
                    else it.copy(lastSuccess = it.lastSuccess ?: kept.lastSyncDone, failingSince = kept.failingSince ?: it.failingSince)
                }
            }
        }
        scope.launch { for (task in queue) runTask(task) }
    }

    /**
     * Connected (DEVICE_CONNECTED): a full sync only with the app in front and none good in the last 15 min
     * ([SyncPolicy.OPEN_GAP_MS]). In the background only as a catch-up, for a strap that was out of reach when its pings
     * were due ([SyncPolicy.catchUpDue]). Zepp never syncs there.
     */
    fun onConnected() = scope.launch {
        when {
            workoutActive() -> log("sync: connected during a phone workout, no sync")
            !appVisible -> if (SyncPolicy.catchUpDue(clock(), lastFullMs(), lastStartMs)) {
                enqueue(SyncTask.Full(SyncTask.Trigger.CATCH_UP))
            } else log("sync: connected in the background, no catch-up due")
            !due(SyncPolicy.OPEN_GAP_MS) -> log("sync: connected, synced under 15 min ago")
            else -> enqueue(SyncTask.Full(SyncTask.Trigger.DEVICE_CONNECTED))
        }
    }

    fun setAppVisible(visible: Boolean) {
        appVisible = visible
    }

    /** True only while history downloads, not during the work after it, which may itself send commands. */
    private val downloading = MutableStateFlow(false)

    /** Returns when no history download is running, or after [maxMs]: the strap answers commands slowly during one. */
    suspend fun awaitIdle(maxMs: Long = AWAIT_IDLE_MS) {
        withTimeoutOrNull(maxMs) { downloading.first { !it } }
    }

    /**
     * A user action (the app comes to the front, pull-to-refresh, the widget, the notification's Sync, Sync now): a
     * full sync unless one ended well a short while ago: 2 min if the user [asked], as Zepp's USER_ACTION, and 15 min
     * for the app coming to the front, where Zepp waits 2 min too. Else nothing goes to the strap. Where Zepp then shows
     * 1 s of made-up progress, [syncSkipped] says so, if the user asked.
     */
    fun userAction(asked: Boolean) {
        scope.launch {
            if (link.activeSession == null) return@launch
            if (due(if (asked) SyncPolicy.SUCCESS_GAP_MS else SyncPolicy.OPEN_GAP_MS)) {
                // A quiet sync under way shows nothing, so this one still has to.
                val shown = (sync.value as? SyncState.Running)?.quiet == false
                enqueue(SyncTask.Full(SyncTask.Trigger.USER_ACTION, tell = asked && !shown))
            } else {
                log("sync: synced a short while ago, nothing sent")
                if (asked) syncSkipped.tryEmit(SyncSkip.UpToDate)
            }
        }
    }

    /**
     * A strap ping, about every 6 h. Each queues a background sync after Zepp's random 1 to 59 s, if more than 120 s
     * have passed since the last activity minute synced.
     */
    fun onPing(s: ChannelSession) {
        val wait = SyncPolicy.backgroundDelayMs()
        log("sync: ping, background sync in ${wait / MILLIS_PER_SECOND} s")
        // The delay doesn't count down while the phone sleeps.
        val waiting = awake.hold(wait + WAKE_MARGIN_MS)
        scope.launch {
            delay(wait)
            val minute = catching { settings.lastSync(ACTIVITY_CURSOR) }.getOrNull()?.times(MILLIS_PER_SECOND)
            when {
                link.activeSession !== s -> waiting.release()
                workoutActive() -> {
                    log("sync: background sync skipped, a phone workout records")
                    waiting.release()
                }
                !SyncPolicy.pingSyncDue(clock(), minute) -> {
                    log("sync: background sync skipped, synced under 120 s ago")
                    waiting.release()
                }
                // Left to run out: the sync takes its own hold once it starts.
                else -> enqueue(SyncTask.Full(SyncTask.Trigger.LOW_FREQUENCY))
            }
        }
    }

    /** The strap pushed `11 <type>`: Zepp queues the types, and after a workout push a full sync too. */
    fun syncPushed(typeCode: Int, types: Set<Int>) {
        enqueue(SyncTask.Demand(types))
        if (typeCode in WORKOUT_PUSHES) enqueue(SyncTask.Full(SyncTask.Trigger.FIRMWARE_NOTIFICATION, forceAll = true))
    }

    private fun enqueue(task: SyncTask) {
        if (queue.trySend(task).isFailure) log("sync: queue closed, $task dropped")
    }

    /** Zepp's `SyncCenterManager.start` checks, the 60 s mock, then the sync itself under a 30 min limit. */
    // Each return is a reason the task doesn't reach the strap.
    @Suppress("ReturnCount")
    private suspend fun runTask(task: SyncTask) {
        val s = link.activeSession
        val client = link.gatt
        if (s == null || client == null) return log("sync: $task dropped, not connected")
        if (firmwareUpdating.value) return log("sync: $task dropped, firmware update running")
        if (task is SyncTask.Full && !task.forceAll && policy.mock(lastStartMs, clock())) {
            // Zepp shows 2 s of progress here (its mock sync). unstrap says it was just tried, as nothing is synced.
            if (task.tell) syncSkipped.tryEmit(SyncSkip.JustTried)
            return log("sync: $task within 60 s of the last, nothing sent")
        }
        if (task !is SyncTask.Demand) lastStartMs = clock()
        log("sync: $task")
        running = true
        val held = if (task is SyncTask.Full && task.trigger.background) awake.hold(SyncPolicy.BACKGROUND_AWAKE_MS) else null
        val quiet = SyncPolicy.quiet(task is SyncTask.Full && task.tell, clock(), lastSuccessMs())
        syncRecord.update { it.attempted(clock() / MILLIS_PER_SECOND) }
        // HistorySync writes into [inner]. The app sees its steps, but not how it ended before the work after it is done:
        // until then the coordinator is busy, so the header can't say Synced and offer Disconnect while it still writes.
        val inner = MutableStateFlow<SyncState>(SyncState.Idle)
        val forward = scope.launch { inner.collect { if (it is SyncState.Running) sync.value = it.copy(quiet = quiet) } }
        var end: SyncState? = null
        try {
            val only = (task as? SyncTask.Demand)?.types
            downloading.value = true
            catching {
                withTimeout(SyncPolicy.WHOLE_SYNC_MS) {
                    HistorySync(s, client, dao, settings, inner, log, notifiers.autoDetected::show).run(only)
                }
            }.onFailure { log("sync: $it") }
            downloading.value = false
            forward.cancelAndJoin()
            val result = inner.value.takeIf { it is SyncState.Done || it is SyncState.Failed }
                ?: SyncState.Failed(Strings.app.get(R.string.system_sync_stopped))
            end = result
            if (sync.value !is SyncState.Running) {
                sync.value = SyncState.Running(Strings.app.get(R.string.system_sync_preparing), quiet = quiet)
            }
            recordOutcome(task, result)
            afterSync()
            sync.value = result
            if (link.activeSession === s) catching { afterFinished(s) }.onFailure { log("after sync: $it") }
            // Everything a widget shows may have moved (widgets spec 7): they watch for this.
            syncEnded.tryEmit(Unit)
        } finally {
            running = false
            downloading.value = false
            held?.release()
            forward.cancel()
            // A cancelled worker must not leave the state Running.
            if (sync.value is SyncState.Running) sync.value = end ?: SyncState.Failed(Strings.app.get(R.string.system_sync_stopped))
        }
    }

    /**
     * What a finished sync leaves. Any success sets [lastSuccessMs], which keeps the syncs right after it quiet. Only a full
     * sync moves the kept "Synced" time and ends the failure: a push syncs a few types. A failure of either begins one.
     */
    private suspend fun recordOutcome(task: SyncTask, end: SyncState) {
        val now = clock() / MILLIS_PER_SECOND
        when (end) {
            is SyncState.Done -> {
                lastSuccessMs = end.atEpochSeconds * MILLIS_PER_SECOND
                if (task is SyncTask.Full) {
                    syncRecord.update { it.succeeded(end.atEpochSeconds) }
                    catching { settings.setLastSyncDone(end.atEpochSeconds) }.onFailure { log("sync time not kept: $it") }
                }
            }
            is SyncState.Failed -> {
                syncRecord.update { it.failed(now) }
                catching { settings.setSyncFailing(now) }.onFailure { log("sync failure not kept: $it") }
            }
            else -> Unit
        }
    }

    /** When the last full sync started, of any kind but a push's (Zepp's lastSyncTimeMap). */
    @Volatile private var lastStartMs: Long? = null

    /** When a sync last succeeded, kept across restarts in [SettingsStore.setLastSyncDone]. */
    @Volatile private var lastSuccessMs: Long? = null

    private suspend fun lastSuccessMs(): Long? =
        lastSuccessMs ?: catching { settings.strapSnapshot.first().lastSyncDone?.times(MILLIS_PER_SECOND) }.getOrNull()

    /** When the last full sync succeeded: a push's few types don't put one off. */
    private suspend fun lastFullMs(): Long? =
        catching { settings.strapSnapshot.first().lastSyncDone?.times(MILLIS_PER_SECOND) }.getOrNull()

    /** Whether a full sync may start: the last good one is over [gapMs] ago, or syncs have failed since. */
    private suspend fun due(gapMs: Long): Boolean =
        syncRecord.value.failingSince != null || SyncPolicy.gapPassed(clock(), lastFullMs(), gapMs)

    private suspend fun afterSync() {
        catching { notifyBodySignals() }.onFailure { log("body signals: $it") }
        // Before the gap fill, which then finds any minute this emptied.
        catching { repairWorkouts() }.onFailure { log("workout heart rate: $it") }
        catching { WorkoutGapFill(dao) { settings.profile.first() }.run()?.let { log(it) } }
            .onFailure { log("workout gap fill: $it") }
        catching { updateEffectModel() }.onFailure { log("workout effect: $it") }
        catching { updateDailyCalories() }.onFailure { log("daily energy: $it") }
    }

    /** Puts phone workouts with a wrong heart rate right, all of them the first time, and their days' calories with them. */
    private suspend fun repairWorkouts() {
        val seen = settings.lastSync(WorkoutHeartRateRepair.CHECKED_KEY)
        val all = seen != WorkoutHeartRateRepair.RULE.toLong()
        val done = WorkoutHeartRateRepair(dao, log = log) { settings.profile.first() }.run(all)
        for (w in done.right) {
            catching {
                org.openstrap.app.data.DailyCaloriesHistory(dao)
                    .updateDays(w.start, w.recordedEnd ?: w.end ?: w.start, settings.profile.first())
            }.onFailure { log("daily energy not refreshed: $it") }
            workoutsCorrected.tryEmit(w.start)
        }
        // Not over the mark of a restore made meanwhile.
        if (all && done.complete) WorkoutHeartRateRepair.saveChecked(settings, seen)
    }

    /**
     * After a sync, pushes the body-signal alert for this morning once, when the state machine is in Alert
     * ([org.openstrap.app.data.BodySignals]). Watch stays in the app.
     */
    // Each return is a reason not to push.
    @Suppress("ReturnCount")
    private suspend fun notifyBodySignals() {
        val today = java.time.LocalDate.now()
        val day = org.openstrap.app.data.DayWindow.of(today).from
        // By date, so after a flight west the same morning doesn't push again.
        val pushDay = org.openstrap.app.data.DayKey.of(today)
        if ((settings.lastSync(BODY_SIGNALS_PUSHED) ?: 0L) >= pushDay) return
        val r = org.openstrap.app.data.RecoveryEngine(dao).compute(today, settings.profile.first())
        val body = r.readiness.bodySignals ?: return
        if (body.day != day || body.state != org.openstrap.app.data.BodySignals.State.Alert) return
        notifiers.healthAlerts.showBodySignals(body.families, body.nightsOff)
        settings.setLastSync(BODY_SIGNALS_PUSHED, pushDay)
    }

    /**
     * Once per change of [org.openstrap.app.data.WorkoutEffect.MODEL], works out every phone workout's effect again,
     * so a workout saved under the old model shows the new one's Load. The strap's own figures, where it kept a
     * record, still win ([org.openstrap.app.data.WorkoutEffectEngine.strapEffect]).
     */
    private suspend fun updateEffectModel() {
        val model = org.openstrap.app.data.WorkoutEffect.MODEL.toLong()
        if (settings.lastSync(EFFECT_MODEL) == model) return
        val n = org.openstrap.app.data.WorkoutEffectEngine(dao).recomputeAll(settings.profile.first(), WorkoutSession.LOCK)
        settings.setLastSync(EFFECT_MODEL, model)
        log("workout effect: model $model, $n workouts again")
    }

    /**
     * After a sync, keeps each day's calories row ([org.openstrap.app.data.DailyCaloriesHistory]): the first time every day
     * with data, then the recent days, and all of them again when the profile or rule they were worked out with has changed.
     */
    private suspend fun updateDailyCalories() {
        // The weight kept before there was a log is in it from here on, and the days are known by the key without one.
        org.openstrap.app.data.WeightLog.begin(dao, settings)
        val profile = settings.profile.first()
        val key = org.openstrap.app.data.DailyCaloriesHistory.profileKey(profile)
        val changed = settings.lastSync(org.openstrap.app.data.DailyCaloriesHistory.PROFILE_KEY) != key
        val model = org.openstrap.app.data.DailyCaloriesHistory.MODEL.toLong()
        val history = org.openstrap.app.data.DailyCaloriesHistory(dao)
        // What a weigh-in's rewrite left undone goes first, as it takes the phone workouts with it.
        history.rewriteOwed(settings)
        // Read before the rows are written: a restore that lands meanwhile asks for them all again, and that stays asked.
        val seen = settings.lastSync(org.openstrap.app.data.DailyCaloriesHistory.MODEL_KEY)
        val written = history.update(profile, profileChanged = changed, modelChanged = seen != model)
        settings.setLastSync(org.openstrap.app.data.DailyCaloriesHistory.PROFILE_KEY, key)
        if (!org.openstrap.app.data.DailyCaloriesHistory.saveModel(settings, seen)) log("daily energy: asked to write again meanwhile")
        if (written > 0) log("daily energy: $written days")
    }

    /** Debug aid, see [HistorySync.dumpRaw]. */
    fun dumpRaw(days: Int, types: Set<Int>? = null) {
        val s = link.activeSession ?: return log("dump: not connected")
        val client = link.gatt ?: return
        scope.launch {
            val since = nowSeconds() - days * SECONDS_PER_DAY
            HistorySync(s, client, dao, settings, sync, log).dumpRaw(since, java.io.File(context.filesDir, "raw"), types)
        }
    }

    private fun nowSeconds() = clock() / MILLIS_PER_SECOND

    private companion object {
        /** Pushes after which Zepp queues a full sync too (`rqi` case 1). */
        val WORKOUT_PUSHES = setOf(5, 6)
        /** The activity cursor, Zepp's device lastSyncTime for the background sync. */
        const val ACTIVITY_CURSOR = "gdsp_1"
        const val AWAIT_IDLE_MS = 30_000L
        const val MILLIS_PER_SECOND = 1_000L
        /** Past a background sync's delay, for the sync to start and hold the phone awake itself. */
        const val WAKE_MARGIN_MS = 10_000L
        const val SECONDS_PER_DAY = 86_400L
        /**
         * Settings key: the last morning a body-signal alert was pushed ([org.openstrap.app.data.DayKey]). Builds before
         * kept its local midnight under another key, so the upgrade morning can push once more at most.
         */
        const val BODY_SIGNALS_PUSHED = "body_signals_push_day"
        /** The [org.openstrap.app.data.WorkoutEffect.MODEL] phone workouts' effects were last worked out with. */
        const val EFFECT_MODEL = "workout_effect_model"
    }
}

/** A queued sync: a full one, or the types a push named (Zepp's DemandGDSPStrategy). */
internal sealed interface SyncTask {
    /** [background]: it can run with the phone asleep. [CATCH_UP] is unstrap's own, the rest are Zepp's. */
    enum class Trigger(val background: Boolean = false) {
        DEVICE_CONNECTED, USER_ACTION, LOW_FREQUENCY(background = true), CATCH_UP(background = true), FIRMWARE_NOTIFICATION,
    }

    /**
     * [forceAll]: Zepp's `gvn` after a workout push, which skips the 60 s mock. [tell]: the user asked and waits to see
     * it, so they hear if nothing is sent.
     */
    data class Full(val trigger: Trigger, val forceAll: Boolean = false, val tell: Boolean = false) : SyncTask

    data class Demand(val types: Set<Int>) : SyncTask
}

/**
 * Zepp 10.10.5's sync timing, copied with its quirks, and unstrap's own catch-up. Holds the process-wide counter; one
 * strap, so one device.
 */
internal class SyncPolicy {
    /** Calls of the 60 s mock check with a previous start (`bxt.c`, never reset). */
    private var mockChecks = 0

    /**
     * Zepp's `bxt.a`: a full sync that starts no more than 60 s after the last one started becomes a progress run with
     * nothing sent. Every check with a previous start counts, and each 3rd count runs for real.
     */
    @Synchronized
    fun mock(lastStartMs: Long?, nowMs: Long): Boolean {
        if (lastStartMs == null || lastStartMs == 0L) return false
        val i = mockChecks++
        val forced = i != 0 && i % MOCK_FORCE_EVERY == 0
        return !forced && lastStartMs < nowMs && lastStartMs + MOCK_WINDOW_MS >= nowMs
    }

    companion object {
        /** A connect in the background catches up once the last full sync is older than this, the strap's ping interval. */
        const val CATCH_UP_AFTER_MS = 6 * 3_600_000L
        /** And this long after the last try, so a link that keeps dropping doesn't start a sync at every connect. */
        const val CATCH_UP_RETRY_MS = 3_600_000L
        /** The longest a background sync keeps the phone awake. */
        const val BACKGROUND_AWAKE_MS = 10 * 60_000L
        const val MOCK_FORCE_EVERY = 3
        const val MOCK_WINDOW_MS = 60_000L
        const val SUCCESS_GAP_MS = 120_000L
        /** How far ahead of the phone's clock a written cursor may be ([ZeppCursors.onWrite]'s hour). */
        const val CURSOR_AHEAD_MS = 3_600_000L
        /** Opening the app, or a connect with it open, syncs at most this often. Zepp's gap is [SUCCESS_GAP_MS]. */
        const val OPEN_GAP_MS = 15 * 60_000L
        const val QUEUE_CAPACITY = 5
        const val WHOLE_SYNC_MS = 30 * 60_000L
        private const val BACKGROUND_DELAY_MIN_MS = 1_000L
        private const val BACKGROUND_DELAY_MAX_MS = 59_000L

        /** Zepp's `n3d.f`: more than 120 s since [lastMs], or nothing yet. */
        fun successGapPassed(nowMs: Long, lastMs: Long?): Boolean = gapPassed(nowMs, lastMs, SUCCESS_GAP_MS)

        /**
         * Whether a ping's sync runs: Zepp's `n3d.f` on the activity cursor [cursorMs], more than 120 s since it or none
         * yet. The cursor counts the minute in progress and may sit up to [CURSOR_AHEAD_MS] ahead
         * ([ZeppCursors.onWrite]): that is a sync just done, skipped as Zepp skips it. Further ahead, it is from before
         * the phone's clock was put back.
         */
        fun pingSyncDue(nowMs: Long, cursorMs: Long?): Boolean =
            cursorMs == null || cursorMs > nowMs + CURSOR_AHEAD_MS || nowMs - cursorMs > SUCCESS_GAP_MS

        /**
         * As Zepp's home page: a sync this soon after a good one (a strap's push, mostly) runs without the header's
         * gap. Not one the user [waits] to see.
         */
        fun quiet(waits: Boolean, nowMs: Long, lastSuccessMs: Long?): Boolean = !waits && !successGapPassed(nowMs, lastSuccessMs)

        /** More than [gapMs] since [lastMs], or nothing yet. A time still to come is from before the phone's clock was put back. */
        fun gapPassed(nowMs: Long, lastMs: Long?, gapMs: Long): Boolean = lastMs == null || lastMs > nowMs || nowMs - lastMs > gapMs

        /** Whether a background connect syncs: the last full sync at [lastFullMs], the last try at [lastStartMs]. */
        fun catchUpDue(nowMs: Long, lastFullMs: Long?, lastStartMs: Long?): Boolean =
            gapPassed(nowMs, lastFullMs, CATCH_UP_AFTER_MS) && gapPassed(nowMs, lastStartMs, CATCH_UP_RETRY_MS)

        /** Zepp's `gjo(1000, 59000)`. */
        fun backgroundDelayMs(random: kotlin.random.Random = kotlin.random.Random): Long =
            random.nextLong(BACKGROUND_DELAY_MIN_MS, BACKGROUND_DELAY_MAX_MS + 1)
    }
}
