package org.openstrap.app.device

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.openstrap.app.OpenStrapApp
import org.openstrap.app.data.HealthRepository
import org.openstrap.app.data.catching
import org.openstrap.app.data.settings.BedtimeBuzzSettings
import org.openstrap.app.data.settings.SettingsStore
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The next bedtime buzz: when it comes, and the [night] it is for, by the day that evening is on. */
data class NextBuzz(val night: LocalDate, val at: Instant)

/** What the pages show of the bedtime buzz: the [usual] bedtime in minutes after midnight and the [next] buzz, null for none. */
data class BedtimePlan(val usual: Int? = null, val next: NextBuzz? = null)

/** When the bedtime buzz comes and why one is skipped, apart from the phone so it can be tested. */
object BedtimeRule {
    private const val NOON = 12 * 60
    private const val SECONDS_A_MINUTE = 60L

    /** An alarm set without exact alarms can come 10 minutes late, and this is just past that. */
    private val LATEST = Duration.ofMinutes(11)

    /**
     * The next buzz after [now], [before] minutes ahead of [bedtime] (minutes after midnight), leaving out the night
     * that was already [handled]. A bedtime before noon is the next day's, so 00:30 belongs to the evening before it.
     * The one [planned], whose alarm is set, is still the next while its alarm may only be late.
     */
    @Suppress("LongParameterList") // The clock, the choice and what was done, all plain values.
    fun next(now: Instant, zone: ZoneId, bedtime: Int, before: Int, handled: LocalDate?, planned: Instant? = null): NextBuzz {
        val clock = LocalTime.ofSecondOfDay(bedtime * SECONDS_A_MINUTE)
        val today = now.atZone(zone).toLocalDate()
        return generateSequence(today.minusDays(1)) { it.plusDays(1) }
            .filter { it != handled }
            .map { night ->
                val day = if (bedtime < NOON) night.plusDays(1) else night
                NextBuzz(night, day.atTime(clock).atZone(zone).toInstant().minusSeconds(before * SECONDS_A_MINUTE))
            }
            .first { it.at > now || (it.at == planned && Duration.between(it.at, now) <= LATEST) }
    }

    /** How things stand when a buzz is due. [worn] and [asleep] are null when the strap hasn't said. */
    data class Moment(
        val late: Duration,
        val workout: Boolean,
        val doNotDisturb: Boolean,
        val connected: Boolean,
        val worn: Boolean?,
        val asleep: Boolean?,
    )

    enum class Skip { Late, Workout, DoNotDisturb, NotConnected, OffWrist, Asleep }

    /** Why the buzz stays away at [m], null to play it. */
    fun skip(m: Moment): Skip? = when {
        m.late > LATEST -> Skip.Late
        m.workout -> Skip.Workout
        m.doNotDisturb -> Skip.DoNotDisturb
        !m.connected -> Skip.NotConnected
        m.worn == false -> Skip.OffWrist
        m.asleep == true -> Skip.Asleep
        else -> null
    }
}

/**
 * The bedtime buzz (issue #87): the phone sets an alarm for it and sends the strap one pattern. One a night, and one
 * that's skipped isn't sent later. The strap's own alarms aren't used, as they take one of its ten places and buzz
 * until they're stopped.
 *
 * The alarm is set again whenever what it's worked out from may have moved: the settings, a sync or a sleep edit (the
 * usual bedtime), the clock or the time zone, and each start of the app, as alarms don't outlive a restart.
 */
class BedtimeBuzz(
    private val app: Application,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val strap: StrapController,
    private val health: HealthRepository,
    private val recording: () -> Boolean,
) {
    private val _plan = MutableStateFlow<BedtimePlan?>(null)
    /** What's planned, null until it is first worked out. */
    val plan: StateFlow<BedtimePlan?> = _plan.asStateFlow()

    private val scheduling = Mutex()

    /** Starts watching. Called once, as the app starts. [clockChanges]: the phone's time, date or zone was changed. */
    fun start(clockChanges: Flow<Unit>) {
        scope.launch {
            merge(settings.bedtimeBuzz.map { }, strap.syncEnded, health.sleepEdits().map { }, clockChanges).conflate()
                .collect { schedule() }
        }
    }

    /** Works the next buzz out from what is stored and sets its alarm, or clears it. */
    suspend fun schedule() = scheduling.withLock {
        catching {
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val chosen = settings.bedtimeBuzz.first()
            // The one Today counts down to, not the Sleep tab's average of the week.
            val usual = health.usualBedtime(now.atZone(zone).toLocalDate())?.let { it.hour * MINUTES_AN_HOUR + it.minute }
            val bedtime = chosen.time ?: usual
            val next = if (chosen.on && bedtime != null) {
                BedtimeRule.next(now, zone, bedtime, chosen.before, settings.bedtimeHandled.first(), settings.bedtimePlanned.first())
            } else null
            settings.setBedtimePlanned(next?.at)
            _plan.value = BedtimePlan(usual, next)
            setAlarm(next)
        }.onFailure { log("bedtime buzz not set: $it") }
        Unit
    }

    /** The alarm for the buzz of [night], due [at]: sets the next night's, then buzzes or leaves this one. */
    suspend fun due(night: LocalDate, at: Instant) {
        val chosen = settings.bedtimeBuzz.first()
        // Kept first, so a second alarm or a restart half way through can't buzz twice.
        val play = scheduling.withLock {
            (chosen.on && settings.bedtimeHandled.first() != night).also { if (it) settings.setBedtimeHandled(night) }
        }
        // Before the buzz, which can wait on the strap for longer than Android gives the broadcast.
        schedule()
        if (play) catching { buzz(chosen, at) }.onFailure { log("bedtime buzz not played: ${it.message}") }
    }

    private suspend fun buzz(chosen: BedtimeBuzzSettings, at: Instant) {
        // The alarm may be what started the app, with the strap still on its way.
        if (strap.connection.value !is ConnectionState.Connected && BlePermissions.granted(app)) {
            strap.backgroundConnect()
            withTimeoutOrNull(CONNECT_WAIT_MS) { strap.connection.first { it is ConnectionState.Connected } }
        }
        val filter = app.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        val skip = BedtimeRule.skip(
            BedtimeRule.Moment(
                late = Duration.between(at, Instant.now()),
                workout = recording(),
                doNotDisturb = filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
                    filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
                connected = strap.connection.value is ConnectionState.Connected,
                worn = strap.worn.value,
                asleep = strap.asleep.value,
            ),
        )
        log("bedtime buzz: ${skip?.let { "skipped, $it" } ?: "sent"}")
        if (skip == null) strap.buzz(chosen.pattern.millis)
    }

    /**
     * Exact while the app may set exact alarms, else within 10 minutes, the shortest window Android keeps to. Never
     * `USE_EXACT_ALARM`, which is for clocks and calendars.
     */
    private fun setAlarm(next: NextBuzz?) {
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(app, BedtimeBuzzReceiver::class.java).setAction(BedtimeBuzzReceiver.ACTION_DUE)
        if (next != null) {
            intent.putExtra(BedtimeBuzzReceiver.EXTRA_NIGHT, next.night.toEpochDay())
                .putExtra(BedtimeBuzzReceiver.EXTRA_AT, next.at.toEpochMilli())
        }
        val pending = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == null) return alarms.cancel(pending)
        val at = next.at.toEpochMilli()
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
        try {
            if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pending)
        } catch (e: SecurityException) {
            // The exact alarm access was taken back between the check and the call.
            Log.i("unstrap", "bedtime buzz: exact alarm refused, setting a window: $e")
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, pending)
        }
    }

    private fun log(message: String) {
        (strap as? StrapManager)?.log(message)
    }

    private companion object {
        const val WINDOW_MS = 10 * 60_000L
        const val MINUTES_AN_HOUR = 60
        /** How long a buzz waits for the strap to connect, inside a broadcast's few seconds. */
        const val CONNECT_WAIT_MS = 7_000L
    }
}

/**
 * Where the bedtime buzz's alarm lands, and what sets it again after the phone restarts or its clock or time zone
 * changes. Only the system and the app itself can reach it.
 */
class BedtimeBuzzReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as? OpenStrapApp)?.container ?: return
        val work: suspend () -> Unit = when (intent.action) {
            ACTION_DUE -> {
                val night = LocalDate.ofEpochDay(intent.getLongExtra(EXTRA_NIGHT, 0))
                val at = Instant.ofEpochMilli(intent.getLongExtra(EXTRA_AT, 0));
                { container.bedtimeBuzz.due(night, at) }
            }
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> container.bedtimeBuzz::schedule
            else -> return
        }
        val done = goAsync()
        launchForBroadcast(container.appScope, "bedtime buzz: ${intent.action}", done::finish, work = work)
    }

    internal companion object {
        const val ACTION_DUE = "org.openstrap.app.device.BEDTIME_BUZZ"
        const val EXTRA_NIGHT = "night"
        const val EXTRA_AT = "at"
    }
}
