package org.openstrap.app

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.openstrap.app.ble.BleScanner
import org.openstrap.app.data.HealthRepository
import org.openstrap.app.data.db.OpenStrapDatabase
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.device.BlePermissions
import org.openstrap.app.device.CompanionLink
import org.openstrap.app.device.PhoneAlerts
import org.openstrap.app.device.StrapController
import org.openstrap.app.device.StrapManager
import org.openstrap.app.export.CsvExporter
import org.openstrap.app.health.HealthConnectExporter
import org.openstrap.app.i18n.ResourceStrings
import org.openstrap.app.i18n.Strings

/** Hand-wired dependencies; small enough not to need a DI framework. */
class AppContainer(val app: Application) {
    /** The app's text, first so it is there before anything below writes a notification or a widget. */
    val strings: Strings = ResourceStrings(app).also { Strings.install(it) }

    /**
     * The one scope for work that lives as long as the app. With a [SupervisorJob], an exception nobody caught goes to
     * the thread's default handler, which kills the process, so this handler logs it instead (audit C3). Classes get it
     * passed in rather than building their own.
     */
    // This is where the dispatcher is injected from, so there is nothing to inject it into.
    @Suppress("InjectDispatcher")
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e("unstrap", "app scope: uncaught $e", e) },
    )
    val database = OpenStrapDatabase.create(app)
    val settings = SettingsStore(app)

    init {
        // Keeps the distance system on the profile's choice for the app's life, whether or not a screen is reading it.
        appScope.launch { settings.profile.collect { } }
    }
    val health = HealthRepository(database.healthDao())
    /** The max heart rate every zone goes by: `maxHeartRates.current` to follow it, `maxHeartRates.now()` to read it once. */
    val maxHeartRates = org.openstrap.app.data.MaxHeartRates(database.healthDao(), settings.profile)
    val rewards = org.openstrap.app.data.RewardsKeeper(database.healthDao(), settings, maxHeartRates)
    /** Every weigh-in, and the only way to change one: your weight in the profile follows it. */
    val weightLog = org.openstrap.app.data.WeightLog(database.healthDao(), settings, appScope)
    val scanner = BleScanner(app)
    val csv = CsvExporter(database.healthDao())
    val healthConnect = HealthConnectExporter(app, database.healthDao())
    val strap: StrapController = StrapManager(app, settings, database.healthDao(), scope = appScope)
    val companion = CompanionLink(app, settings)
    val phoneAlerts = PhoneAlerts(app, settings, strap)
    val autoHealthConnect = org.openstrap.app.health.HealthConnectAutoSync(
        app, settings, healthConnect, strap, weightLog, scope = appScope,
    )
    /** Weigh-ins other apps wrote to Health Connect, read while the user has that on. */
    val healthConnectWeight =
        org.openstrap.app.health.HealthConnectWeight(
            healthConnect.weightSource, settings, weightLog, scope = appScope, self = app.packageName,
        )

    init {
        org.openstrap.app.export.BackupAfterSync(app, settings, strap.syncEnded, appScope)
        // Health Connect's own sync writes only the recent days; one put right can be older.
        appScope.launch { strap.workoutsCorrected.collect(autoHealthConnect::workoutSaved) }
    }
    val workout = org.openstrap.app.device.WorkoutSession(
        app, database.healthDao(), settings, strap, maxHeartRates, callRinging = { phoneAlerts.callRinging }, onSaved = autoHealthConnect::workoutSaved,
        onRemoved = autoHealthConnect::workoutDiscarded,
        scope = appScope,
    )
    /** Saved and the Keep recording notice, from the session's state, on the app scope (audit S10). */
    val workoutNotifier = org.openstrap.app.device.WorkoutNotifier(
        app, workout.state, { database.healthDao().appWorkoutOnce(it) }, appScope,
    )
    /** The buzz before bed (issue #87). */
    val bedtimeBuzz = org.openstrap.app.device.BedtimeBuzz(
        app, appScope, settings, strap, health, recording = { workout.state.value is org.openstrap.app.device.WorkoutState.Recording },
    )
    val updater = org.openstrap.app.update.AppUpdater(
        app, settings, recording = { workout.state.value is org.openstrap.app.device.WorkoutState.Recording }, scope = appScope,
    )
    /** A GPS workout's route along the roads, for the route card; the road tiles it reads are kept in the cache dir. */
    val routeSnapper by lazy {
        org.openstrap.app.maps.RouteSnapper(
            org.openstrap.app.maps.RoadTiles(java.io.File(app.cacheDir, "road-tiles"), "unstrap/${BuildConfig.VERSION_NAME}"),
        )
    }
    /** Save a copy, Restore and automatic backup's zip. What a restore couldn't do goes to Diagnostics. */
    val backups: org.openstrap.app.data.BackupRepository by lazy {
        org.openstrap.app.export.CsvBackups(app, database, settings, csv, weightLog, log = { (strap as? StrapManager)?.log(it) })
    }
    /**
     * Today's steps with the strap's live counter on top: one anchor, so Today and the widgets count alike (audit A5).
     * It follows the strap's readings to know the day each came on.
     */
    val liveSteps = org.openstrap.app.data.LiveSteps().also { it.follow(strap.todaySteps, appScope) }
    /** Each day as Today and the tabs show it, read and resolved. */
    val days: org.openstrap.app.data.DayRepository = org.openstrap.app.data.RoomDayRepository(health, liveSteps, strap.todaySteps)
    /** The workouts, analysed, for the lists, pages and summaries. */
    val workouts: org.openstrap.app.data.WorkoutRepository =
        org.openstrap.app.data.RoomWorkoutRepository(database.healthDao(), settings.profile, maxHeartRates, settings.heartZones)

    init {
        // The weight kept before there was a log becomes its first entry.
        appScope.launch { org.openstrap.app.data.WeightLog.begin(database.healthDao(), settings) }
        // The Recovery cache follows the data from here on.
        health.start(appScope, HealthRepository.recoveryInputs(database))
    }
    /** What the home screen widgets show, read fresh each time. The strap's notification reads the Moment from it too. */
    val widgetSnapshot = org.openstrap.app.widget.WidgetSnapshot(
        health, database.healthDao(), settings, liveSteps,
        syncing = { strap.sync.value is org.openstrap.app.device.SyncState.Running },
        todaySteps = { strap.todaySteps.value },
        workoutState = { workout.state.value },
        location = { org.openstrap.app.device.locationAvailable(app) },
        placed = { org.openstrap.app.widget.placedWidgets(app) },
        bluetoothOff = { strap.connection.value == org.openstrap.app.device.ConnectionState.BluetoothOff },
        liveHeartRate = {
            strap.liveHeartRate.value.takeIf { strap.connection.value is org.openstrap.app.device.ConnectionState.Connected }
        },
        liveWorkout = {
            org.openstrap.app.widget.LiveWorkoutFigures(workout.kcal.value?.active, workout.stats.value?.average, workout.stats.value?.max)
        },
    )

    /** The moment as the Moment widget reads it, for the strap's notification: its name, lead and Today's sentence. */
    val strapMoment: suspend () -> org.openstrap.app.device.StrapMoment? = {
        val now = java.time.Instant.now()
        val zone = java.time.ZoneId.systemDefault()
        widgetSnapshot.gather(setOf(org.openstrap.app.data.WidgetKind.Moment), now, zone).momentWidget?.getOrThrow()
            ?.let { org.openstrap.app.widget.MomentWidgetModel.from(it, now, zone) }
            ?.let { org.openstrap.app.device.StrapMoment(it.name, it.lead, it.sentences.firstOrNull()) }
    }

    /** The home screen widgets' refreshes. Built last: it watches the strap, the workout and settings. */
    val widgets = org.openstrap.app.widget.WidgetUpdater(app, appScope, settings, strap, workout, health.sleepEdits(), widgetSnapshot)

    /** Opt-in local network server for SSE event streaming and incremental sync (off by default). */
    val lanServer = org.openstrap.app.lan.LanServerController(
        scope = appScope,
        settings = settings,
        strap = strap,
        dao = database.healthDao(),
        exporter = csv,
        environment = org.openstrap.app.lan.AndroidLanEnvironment(app, log = { (strap as? StrapManager)?.log(it) }),
        tlsProvider = { org.openstrap.app.lan.LanTls.loadOrCreate(java.io.File(app.filesDir, "lan_server.p12")) },
        options = org.openstrap.app.lan.LanControllerOptions(log = { (strap as? StrapManager)?.log(it) }),
    )

    /** Phone-side move reminder (off by default): polls steps while enabled and notifies/buzzes after stillness. */
    val moveReminder = org.openstrap.app.device.MoveReminderController(
        app, appScope, settings, strap, workout.state,
        isAsleep = { nowSec -> org.openstrap.app.device.MoveReminderController.detectSleep(database.healthDao(), nowSec) },
    )
}

class OpenStrapApp : Application(), androidx.work.Configuration.Provider {
    lateinit var container: AppContainer
        private set

    /** WorkManager as Glance's widget sessions need it: rendering on their own thread ([WidgetWork]). */
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setWorkerFactory(org.openstrap.app.widget.WidgetWork).build()

    override fun onCreate() {
        super.onCreate()
        // The phone's 12 or 24 hour clock, before anything writes a time, and from then on as it changes.
        PhoneClock.follow(this)
        container = AppContainer(this)
        container.companion.refresh()
        // A workout still recording when the process died carries on (the service restarts it too).
        container.workout.restore()
        container.workoutNotifier.start()
        // Android restarts the process on its own (companion presence, a reboot): reconnect without the screen.
        // A no-op when nothing is paired, a connection is already up, or the user tapped Disconnect.
        if (BlePermissions.granted(this)) container.strap.backgroundConnect()
        // The widgets watch what they show from now on, turn the day over at midnight (alarms don't survive a reboot or
        // an update, so it's set on each start) and, on Android 15 and later, give the picker their previews (spec 6.4).
        container.widgets.start()
        // The buzz before bed: its alarm doesn't outlive a restart either.
        container.bedtimeBuzz.start(org.openstrap.app.data.Today.changes(this))
        // The app icon's long-press shortcuts: the person's own, set now and again on each change (issue #102).
        org.openstrap.app.shortcuts.AppShortcutPublisher.follow(this, container.settings, container.appScope)
        // The daily check for a new OpenStrap, unless it was turned off on the Updates page.
        container.updater.start()
        container.appScope.launch {
            // Reconciles the opt-in LAN server with settings and Wi-Fi/charging policy (off by default).
            container.lanServer.start()
            // Watches step count for the opt-in move reminder (off by default).
            container.moveReminder.start()
            // Looks for the first morning of the week, for the weekly recap (workouts spec 3.4).
            org.openstrap.app.device.WeeklyRecap.schedule(this@OpenStrapApp)
        }
    }
}
