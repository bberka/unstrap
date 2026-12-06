package org.openstrap.app.device

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.openstrap.app.MainActivity
import org.openstrap.app.R
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.data.settings.MoveReminderSettings
import org.openstrap.app.data.settings.QuietHours
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.i18n.Strings
import org.openstrap.protocol.history.ActivityMode
import java.time.LocalTime

/**
 * Phone-side move reminder state machine: watches the strap's step counter while connected and worn, and signals
 * [Action.Notify] once [MoveReminderSettings.intervalMinutes] pass with fewer than [MOVE_STEPS_THRESHOLD] steps.
 * Paused and cleared while disabled, disconnected, off-body, recording a workout, or inside [QuietHours].
 */
object MoveReminder {
    /** Minimum step increase from the anchor to count as real movement rather than arm gestures. */
    const val MOVE_STEPS_THRESHOLD = 15

    /** How often [MoveReminderController] queries the strap's step count while enabled and connected. */
    const val POLL_INTERVAL_MS = 5 * 60_000L

    private const val MS_PER_MINUTE = 60_000L

    data class Snapshot(
        val anchorSteps: Int? = null,
        val lastMovedAtMs: Long? = null,
        val lastRemindedAtMs: Long? = null,
        val shown: Boolean = false,
    )

    data class Inputs(
        val nowMs: Long,
        val minuteOfDay: Int,
        val settings: MoveReminderSettings,
        val quietHours: QuietHours,
        val connected: Boolean,
        val worn: Boolean?,
        val workoutActive: Boolean,
        val todaySteps: Int?,
        val asleep: Boolean = false,
    )

    enum class Action { Notify, Clear, None }

    data class Decision(val next: Snapshot, val action: Action)

    /** True when an [org.openstrap.app.data.db.ActivityMinute.kind] indicates sleep or resting in bed. */
    fun isSleepMode(kind: Int): Boolean {
        if (kind == ActivityMode.BLANK || kind == org.openstrap.app.data.db.ActivityMinute.KIND_FROM_EXTENDED) return false
        return when (kind and MODE_MASK) {
            ActivityMode.REM,
            ActivityMode.NREM,
            ActivityMode.ON_BED,
            ActivityMode.DREAM,
            ActivityMode.USER_SLEEP,
            -> true
            else -> false
        }
    }

    private const val MODE_MASK = 0x0F

    // Each early return represents a distinct suppression or movement transition.
    @Suppress("ReturnCount")
    fun evaluate(state: Snapshot, input: Inputs): Decision {
        if (!input.settings.enabled || !input.connected || input.worn == false) {
            return Decision(Snapshot(), if (state.shown) Action.Clear else Action.None)
        }
        if (input.workoutActive || input.asleep || input.quietHours.covers(input.minuteOfDay)) {
            val anchor = if (input.workoutActive) input.todaySteps else input.todaySteps ?: state.anchorSteps
            return Decision(
                Snapshot(anchorSteps = anchor, lastMovedAtMs = input.nowMs),
                if (state.shown) Action.Clear else Action.None,
            )
        }

        val updated = applySteps(state, input.todaySteps, input.nowMs)
        if (updated.moved) {
            return Decision(updated.snapshot, if (state.shown) Action.Clear else Action.None)
        }

        val anchor = updated.snapshot.anchorSteps ?: return Decision(
            Snapshot(),
            if (state.shown) Action.Clear else Action.None,
        )
        val lastMoved = updated.snapshot.lastMovedAtMs ?: input.nowMs
        val intervalMs = input.settings.intervalMinutes * MS_PER_MINUTE
        val sinceMove = input.nowMs - lastMoved
        val sinceRemind = updated.snapshot.lastRemindedAtMs?.let { input.nowMs - it } ?: Long.MAX_VALUE
        if (sinceMove >= intervalMs && sinceRemind >= intervalMs) {
            return Decision(
                Snapshot(anchorSteps = anchor, lastMovedAtMs = lastMoved, lastRemindedAtMs = input.nowMs, shown = true),
                Action.Notify,
            )
        }
        return Decision(updated.snapshot, Action.None)
    }

    private data class StepUpdate(val snapshot: Snapshot, val moved: Boolean)

    private fun applySteps(state: Snapshot, steps: Int?, nowMs: Long): StepUpdate {
        if (steps == null) return StepUpdate(state, moved = false)
        val anchor = state.anchorSteps
        return when {
            anchor == null -> StepUpdate(
                Snapshot(anchorSteps = steps, lastMovedAtMs = nowMs, lastRemindedAtMs = null, shown = false),
                moved = false,
            )
            steps < anchor -> {
                val moved = steps >= MOVE_STEPS_THRESHOLD
                StepUpdate(
                    Snapshot(
                        anchorSteps = steps,
                        lastMovedAtMs = if (moved) nowMs else (state.lastMovedAtMs ?: nowMs),
                        lastRemindedAtMs = if (moved) null else state.lastRemindedAtMs,
                        shown = if (moved) false else state.shown,
                    ),
                    moved = moved,
                )
            }
            steps - anchor >= MOVE_STEPS_THRESHOLD -> StepUpdate(
                Snapshot(anchorSteps = steps, lastMovedAtMs = nowMs, lastRemindedAtMs = null, shown = false),
                moved = true,
            )
            else -> StepUpdate(state, moved = false)
        }
    }
}

/** Formats move reminder intervals and summaries, as plain Kotlin for tests and notifications. */
object MoveReminderCopy {
    private const val MINUTES_PER_HOUR = 60

    /** Compact duration label, e.g. "30 min", "1 hr", "1 hr 15 min", "2 hr". */
    fun duration(minutes: Int, strings: Strings = Strings.app): String {
        val hours = minutes / MINUTES_PER_HOUR
        val rem = minutes % MINUTES_PER_HOUR
        return when {
            hours == 0 -> strings.format(R.string.move_reminder_minutes, rem)
            rem == 0 -> strings.format(R.string.move_reminder_hours, hours)
            else -> strings.format(R.string.move_reminder_hours_minutes, hours, rem)
        }
    }

    /** Row value on the Strap page: "Off" or "Every 1 hr". */
    fun summary(settings: MoveReminderSettings, strings: Strings = Strings.app): String =
        if (!settings.enabled) {
            strings.get(R.string.move_reminder_off)
        } else {
            strings.format(R.string.move_reminder_every, duration(settings.intervalMinutes, strings))
        }
}

/** Posts and clears the move reminder notification on its own channel. */
class MoveReminderNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, Strings.app.get(R.string.system_channel_move), NotificationManager.IMPORTANCE_DEFAULT),
        )
        manager.cancel(NOTIFICATION_ID)
    }

    fun show(intervalMinutes: Int) {
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(Strings.app.get(R.string.system_move_title))
            .setContentText(Strings.app.format(R.string.system_move_text, MoveReminderCopy.duration(intervalMinutes)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    fun clear() {
        manager.cancel(NOTIFICATION_ID)
    }

    fun isDoNotDisturb(): Boolean = when (manager.currentInterruptionFilter) {
        NotificationManager.INTERRUPTION_FILTER_NONE,
        NotificationManager.INTERRUPTION_FILTER_ALARMS,
        NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        -> true
        else -> false
    }

    companion object {
        private const val CHANNEL = "move_reminder"
        private const val NOTIFICATION_ID = 18
    }
}

/**
 * Watches [SettingsStore.moveReminder], [StrapController], and [workoutState] to poll steps while enabled
 * and fire phone notifications (and optional strap buzzes) after long periods of stillness.
 */
class MoveReminderController(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val strap: StrapController,
    private val workoutState: StateFlow<WorkoutState>,
    private val isAsleep: suspend (nowSeconds: Long) -> Boolean = { false },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val minuteOfDay: () -> Int = {
        val t = LocalTime.now()
        t.hour * MINUTES_PER_HOUR + t.minute
    },
) {
    private val notifier = MoveReminderNotifier(context)
    private val lock = Any()
    private var snapshot = MoveReminder.Snapshot()
    private var started = false
    private var pollJob: Job? = null

    private data class Observed(
        val settings: MoveReminderSettings,
        val quiet: QuietHours,
        val connected: Boolean,
        val worn: Boolean?,
        val workoutActive: Boolean,
        val steps: Int?,
    )

    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(
                settings.moveReminder,
                settings.quietHours,
                strap.connection,
                strap.wearState,
                strap.todaySteps,
                workoutState,
            ) { values ->
                val move = values[0] as MoveReminderSettings
                val quiet = values[1] as QuietHours
                val conn = values[2] as ConnectionState
                val wear = values[3] as org.openstrap.app.data.db.WearEventRow?
                val steps = values[4] as org.openstrap.protocol.services.StepTotals?
                val w = values[5] as WorkoutState
                Observed(
                    settings = move,
                    quiet = quiet,
                    connected = conn is ConnectionState.Connected,
                    worn = wear?.worn,
                    workoutActive = w !is WorkoutState.Idle,
                    steps = steps?.steps,
                )
            }.collect { observed ->
                evaluateAndApply(observed)
            }
        }
        scope.launch {
            combine(settings.moveReminder, strap.connection) { move, conn ->
                move.enabled && conn is ConnectionState.Connected
            }.distinctUntilChanged().collectLatest { active ->
                pollJob?.cancel()
                if (!active) return@collectLatest
                pollJob = scope.launch { pollLoop() }
            }
        }
    }

    private suspend fun pollLoop() {
        while (true) {
            delay(MoveReminder.POLL_INTERVAL_MS)
            catching { strap.querySteps() }
            delay(QUERY_SETTLE_MS)
            // Re-evaluate even if step count did not change, so the stillness timer fires on schedule.
            val current = Observed(
                settings = settings.moveReminder.firstOr(MoveReminderSettings()),
                quiet = settings.quietHours.firstOr(QuietHours()),
                connected = strap.connection.value is ConnectionState.Connected,
                worn = strap.wearState.value?.worn,
                workoutActive = workoutState.value !is WorkoutState.Idle,
                steps = strap.todaySteps.value?.steps,
            )
            evaluateAndApply(current)
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.Flow<T>.firstOr(default: T): T =
        catching { first() }.getOrDefault(default)

    private suspend fun evaluateAndApply(observed: Observed) {
        val now = nowMs()
        val asleep = if (observed.settings.enabled && observed.connected && observed.worn != false) {
            catching { isAsleep(now / MS_PER_SECOND) }.getOrDefault(false)
        } else {
            false
        }
        val decision = synchronized(lock) {
            val d = MoveReminder.evaluate(
                snapshot,
                MoveReminder.Inputs(
                    nowMs = now,
                    minuteOfDay = minuteOfDay(),
                    settings = observed.settings,
                    quietHours = observed.quiet,
                    connected = observed.connected,
                    worn = observed.worn,
                    workoutActive = observed.workoutActive,
                    todaySteps = observed.steps,
                    asleep = asleep,
                ),
            )
            snapshot = d.next
            d
        }
        when (decision.action) {
            MoveReminder.Action.Notify -> {
                notifier.show(observed.settings.intervalMinutes)
                if (observed.settings.buzzStrap && !notifier.isDoNotDisturb()) {
                    scope.launch { catching { strap.buzz(BuzzPattern.TWO_SHORT.millis) } }
                }
            }
            MoveReminder.Action.Clear -> notifier.clear()
            MoveReminder.Action.None -> Unit
        }
    }

    companion object {
        private const val MINUTES_PER_HOUR = 60
        private const val MS_PER_SECOND = 1_000L
        private const val QUERY_SETTLE_MS = 1_500L
        private const val SLEEP_SESSION_WINDOW_S = 15 * 60L
        private const val SLEEP_MINUTE_WINDOW_S = 30 * 60L

        /** Checks synced sleep sessions (via SleepSource) and recent activity minutes for ongoing or just-ended sleep. */
        suspend fun detectSleep(dao: org.openstrap.app.data.db.HealthDao, nowSeconds: Long): Boolean {
            val recentSessions = org.openstrap.app.data.SleepSource(dao)
                .sessionsOnce(nowSeconds - SLEEP_SESSION_WINDOW_S, nowSeconds + MINUTES_PER_HOUR)
            if (recentSessions.any { it.start <= nowSeconds && it.end >= nowSeconds - SLEEP_SESSION_WINDOW_S }) {
                return true
            }
            val latestMinute = dao.activityOnce(nowSeconds - SLEEP_MINUTE_WINDOW_S, nowSeconds)
                .lastOrNull {
                    it.kind != org.openstrap.app.data.db.ActivityMinute.KIND_FROM_EXTENDED &&
                        it.kind != ActivityMode.BLANK
                }
            return latestMinute != null && MoveReminder.isSleepMode(latestMinute.kind)
        }
    }
}
