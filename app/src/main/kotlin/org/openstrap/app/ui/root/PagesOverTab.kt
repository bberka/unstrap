// The pages over the tab read the device, firmware, day and workouts view models they show, as they did inside AppRoot.
// Their keyed effects run once per key after the frame commits, as they did there. A SideEffect would run on every
// recomposition.
@file:Suppress("ViewModelForwarding", "ComposeViewModelForwarding", "UnnecessaryLaunchedEffect")

package org.openstrap.app.ui.root

import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch
import org.openstrap.app.AppContainer
import org.openstrap.app.BuildConfig
import org.openstrap.app.PendingAction
import org.openstrap.app.R
import org.openstrap.app.ui.workout.sportFamilyColor
import org.openstrap.app.ui.theme.SportIcons
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.i18n.Strings
import org.openstrap.app.presentation.StartSport
import org.openstrap.app.data.settings.AppShortcuts
import org.openstrap.app.data.Recovery
import org.openstrap.app.data.SampleData
import org.openstrap.app.data.settings.UserProfile
import org.openstrap.app.data.sleepNeed
import org.openstrap.app.device.ConnectionState
import org.openstrap.app.device.WorkoutState
import org.openstrap.app.presentation.WorkoutLiveUpdates
import org.openstrap.app.ui.alarms.AlarmsScreen
import org.openstrap.app.ui.alarms.AlarmsViewModel
import org.openstrap.app.ui.alarms.AppBuzzScreen
import org.openstrap.app.ui.alarms.BedtimeBuzzScreen
import org.openstrap.app.ui.alarms.BedtimeBuzzViewModel
import org.openstrap.app.ui.alarms.bedtimeSummary
import org.openstrap.app.ui.alarms.HealthAlertsScreen
import org.openstrap.app.ui.alarms.MoveReminderPage
import org.openstrap.app.ui.alarms.PhoneAlertsScreen
import org.openstrap.app.ui.device.AppearancePage
import org.openstrap.app.ui.device.AppShortcutsPage
import org.openstrap.app.ui.device.ShortcutList
import org.openstrap.app.ui.device.ShortcutLook
import org.openstrap.app.ui.device.WorkoutSettingsScreen
import org.openstrap.app.ui.components.GrowFromButton
import org.openstrap.app.ui.components.GrowProgress
import org.openstrap.app.ui.components.ListDetail
import org.openstrap.app.ui.components.NavRailWidth
import org.openstrap.app.ui.components.OledSurfaces
import org.openstrap.app.ui.components.PushContent
import org.openstrap.app.ui.components.SidePaneWidth
import org.openstrap.app.ui.dashboard.StrapView
import org.openstrap.app.ui.device.BackupPage
import org.openstrap.app.ui.device.DeletedSleepPage
import org.openstrap.app.ui.device.LanServerPage
import org.openstrap.app.ui.device.SleepGoalSheet
import org.openstrap.app.ui.device.DeviceScreen
import org.openstrap.app.ui.device.DiagnosticsScreen
import org.openstrap.app.ui.device.HC_STORE_FAILED
import org.openstrap.app.ui.device.HealthConnectPage
import org.openstrap.app.ui.device.ProfileScreen
import org.openstrap.app.ui.device.UpdatesPage
import org.openstrap.app.ui.device.YouPage
import org.openstrap.app.ui.device.installHealthConnect
import org.openstrap.app.ui.device.openHealthConnect
import org.openstrap.app.ui.device.rememberHealthConnectAvailability
import org.openstrap.app.ui.firmware.FirmwareScreen
import org.openstrap.app.ui.firmware.ZeppAccountScreen
import org.openstrap.app.ui.glow.GlowLayout
import org.openstrap.app.device.appLabel
import org.openstrap.app.presentation.WeightCopy
import org.openstrap.app.ui.weight.WeightActions
import org.openstrap.app.ui.weight.WeightPage
import org.openstrap.app.update.Releases
import java.time.ZoneId

/**
 * The pages over the tab: the You page and the Strap page, and what they open. They grow out of the button that
 * opened them and shrink back into it, drawn as they were while they go, and meanwhile back and taps belong to the tab
 * again.
 */
@Composable
internal fun PagesOverTab(
    nav: AppNavState,
    hooks: PageHooks,
    requestBluetooth: (() -> Unit) -> Unit,
    strap: StrapHeader,
    previewing: Boolean,
    padding: PaddingValues,
    rail: Boolean,
    growFrom: Rect?,
    pageGrow: GrowProgress,
    navGlass: HazeState,
    idleBack: NavigationEventDispatcherOwner,
    openPage: (Page) -> Unit,
    closePages: () -> Boolean,
    firmwareInstalling: () -> Boolean,
) {
    val keptPages = remember { arrayOf(nav.pages) }
    if (nav.pages.isNotEmpty()) keptPages[0] = nav.pages
    val tabBack = LocalNavigationEventDispatcherOwner.current
    val profile by hooks.deviceVm.profile.collectAsStateWithLifecycle()
    GrowFromButton(
        nav.pages.isNotEmpty(), growFrom,
        Modifier.fillMaxSize().padding(start = if (rail) NavRailWidth else 0.dp),
        progress = pageGrow,
    ) { closing ->
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).hazeSource(navGlass, zIndex = 1f)) {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides (if (closing || tabBack == null) idleBack else tabBack)) {
                OledSurfaces {
                    OverPages(
                        nav.pages.ifEmpty { keptPages[0] }, hooks, requestBluetooth, profile, padding, strap.view.lastSeen,
                        strap.view.takeIf { previewing },
                        open = openPage, close = nav::closePage,
                        // A row on a wide screen's list: its page beside the list, in place of the one there, unless
                        // an update is being installed there.
                        openBeside = { p -> nav.openBeside(p, firmwareInstalling()) },
                        closeAll = { closePages() },
                        onGoals = { nav.setEditGoals(true) },
                    )
                }
            }
        }
    }
}

/**
 * The top page over the tab, sliding in and out like a stack, each closing back to the one under it. On a wide screen
 * (spec 2.4 Unfolded) the You and Strap pages are a list with the page a row opens beside it, as a tab with its
 * detail: the list on the left with that row marked, the page in a pane on the right ([openBeside] puts it there, in
 * place of the one open). Back closes the pane, or goes back within it, and the list's own back closes it all
 * ([closeAll]). A page opened on its own (Profile from a card) is one centred column.
 */
// The stack of pages is a new list on each change and is read whole, so its stability changes nothing here.
@Composable
private fun OverPages(
    pages: List<Page>,
    hooks: PageHooks,
    requestBluetooth: (() -> Unit) -> Unit,
    profile: UserProfile,
    padding: PaddingValues,
    lastSeen: Long?,
    /** Debug: a previewed strap state for the Strap page's card. */
    preview: StrapView?,
    open: (Page) -> Unit,
    close: () -> Unit,
    openBeside: (Page) -> Unit,
    closeAll: () -> Unit,
    onGoals: () -> Unit,
) {
    val container = hooks.container
    // Read from the strap when first needed (the Strap page's rows show what it holds), and again on each page that edits it.
    val needsAlarms = pages.any { it in ALARM_PAGES }
    val alarmsVm: AlarmsViewModel? = if (needsAlarms) viewModel(key = "alarms", factory = ViewModelFactories.alarms(container)) else null
    // One page. [list] is set for the You or Strap page as the list beside a pane: its rows open there, the row whose
    // page is open is marked, and its back closes everything.
    val page: @Composable (Page?, List<Page>?) -> Unit = page@{ shown, list ->
        val rowOpens: (Page) -> Unit = if (list != null) openBeside else open
        val selected = list?.getOrNull(1)
        val back = if (list != null) closeAll else close
        when (shown) {
            null -> Unit
            Page.You -> YouPageHost(hooks, profile, padding, rowOpens, selected, onGoals, back)
            Page.Strap, Page.Alarms, Page.BedtimeBuzz, Page.HealthAlerts, Page.MoveReminder, Page.PhoneAlerts, Page.AppBuzz,
            Page.QuietHours, Page.Firmware, Page.ZeppAccount -> {
                StrapPage(shown, hooks, alarmsVm, requestBluetooth, padding, lastSeen, preview, rowOpens, selected, back, open, close)
            }
            else -> DataPage(shown, hooks, profile, padding, open, close)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val root = pages.firstOrNull()
        if (maxWidth >= SidePaneWidth && (root == Page.You || root == Page.Strap)) {
            ListDetail(
                pages.drop(1), isOpen = { it.isNotEmpty() }, keys = { s -> s.map { it.name } },
                minWidth = SidePaneWidth,
                closedMaxWidth = GlowLayout.PageMaxWidth,
                detail = { stack -> page(stack.lastOrNull(), null) },
            ) { page(root, pages) }
        } else {
            PushContent(pages, depth = { it.size }) { stack -> page(stack.lastOrNull(), null) }
        }
    }
}

/** The Strap page and what it opens: alarms, health alerts, phone alerts, firmware and the Zepp account. */
@Composable
private fun StrapPage(
    shown: Page,
    hooks: PageHooks,
    alarmsVm: AlarmsViewModel?,
    requestBluetooth: (() -> Unit) -> Unit,
    padding: PaddingValues,
    lastSeen: Long?,
    preview: StrapView?,
    rowOpens: (Page) -> Unit,
    selected: Page?,
    back: () -> Unit,
    open: (Page) -> Unit,
    close: () -> Unit,
) {
    val container = hooks.container
    when (shown) {
        Page.Strap -> alarmsVm?.let { StrapPageHost(hooks, it, requestBluetooth, padding, lastSeen, preview, rowOpens, selected, back) }
        Page.Alarms, Page.HealthAlerts -> alarmsVm?.let {
            AlarmsPage(container, it, health = shown == Page.HealthAlerts, padding, onBedtime = { open(Page.BedtimeBuzz) }, close)
        }
        Page.MoveReminder -> alarmsVm?.let { MoveReminderPage(it, container.strap.connection, padding, close) }
        Page.BedtimeBuzz -> BedtimeBuzzScreen(
            viewModel(key = "bedtimeBuzz", factory = ViewModelFactories.bedtimeBuzz(container)), padding, onBack = close,
        )
        Page.QuietHours -> {
            val quietHours by hooks.deviceVm.quietHours.collectAsStateWithLifecycle()
            val callsOn by hooks.deviceVm.buzzOnCalls.collectAsStateWithLifecycle()
            org.openstrap.app.ui.alarms.QuietHoursScreen(
                quietHours,
                callsOn,
                padding,
                onUpdate = hooks.deviceVm::updateQuietHours,
                onBack = close,
            )
        }
        Page.PhoneAlerts -> PhoneAlertsScreen(
            viewModel(key = "phoneAlerts", factory = ViewModelFactories.phoneAlerts(container)), padding,
            onApps = { open(Page.AppBuzz) }, onQuietHours = { open(Page.QuietHours) }, onBack = close,
        )
        Page.AppBuzz -> AppBuzzScreen(viewModel(key = "appBuzz", factory = ViewModelFactories.appBuzz(container)), padding, onBack = close)
        Page.Firmware -> FirmwareScreen(hooks.firmwareVm, padding, onBack = close, onZeppAccount = { open(Page.ZeppAccount) })
        Page.ZeppAccount -> ZeppAccountScreen(hooks.firmwareVm, padding, onBack = close)
        else -> Unit
    }
}

/** The You page's other pages: your data, the app's updates, goals and badges, profile, zones and diagnostics. */
@Composable
private fun DataPage(
    shown: Page,
    hooks: PageHooks,
    profile: UserProfile,
    padding: PaddingValues,
    open: (Page) -> Unit,
    close: () -> Unit,
) {
    val container = hooks.container
    val weighIns by hooks.rootVm.weighIns.collectAsStateWithLifecycle()
    when (shown) {
        Page.HealthConnect -> HealthConnectPageHost(hooks, padding, close)
        Page.Backup -> BackupPageHost(hooks, padding, close)
        Page.LanServer -> LanServerPageHost(container, padding, close)
        Page.Updates -> UpdatesPageHost(container, hooks.rootVm, padding, close)
        Page.DeletedSleep -> {
            val deleted by hooks.dayVm.deletedSleep.collectAsStateWithLifecycle()
            DeletedSleepPage(deleted, padding, onRestore = hooks.dayVm::restoreSleep, onBack = close)
        }
        Page.GoalsAndBests, Page.AllBadges, Page.WeeklyRecap ->
            RewardsPage(shown, hooks.rootVm, container.rewards.firstDay, padding, open, close)
        Page.Profile -> ProfileScreen(
            profile, padding, onSave = { hooks.deviceVm.saveProfile(it); close() }, onBack = close,
            onHeartZones = { open(Page.HeartZones) }, onWeight = { open(Page.Weight) },
            weighIn = weighIns?.entries?.firstOrNull(), today = weighIns?.today,
        )
        Page.Weight -> {
            val context = LocalContext.current
            // A name is asked of the phone once per app, however long the log.
            val names = remember(context) { mutableMapOf<String, String?>() }
            WeightPage(
                weighIns, padding,
                WeightActions(hooks.rootVm::logWeight, hooks.rootVm::editWeighIn, hooks.rootVm::deleteWeighIn),
                appName = { app -> names.getOrPut(app) { appLabel(context, app) } },
                onHealthConnect = { open(Page.HealthConnect) }, onBack = close,
            )
        }
        Page.HeartZones -> HeartZonesPage(container, padding, hooks.rootVm::setMaxHeartRate, hooks.rootVm::setHeartZones, close)
        Page.WorkoutSettings -> {
            val askToEnd by hooks.rootVm.askToEnd.collectAsStateWithLifecycle()
            val maxHr by hooks.workoutsVm.maxHeartRate.collectAsStateWithLifecycle()
            val liveUpdates by hooks.rootVm.workoutLiveUpdates.collectAsStateWithLifecycle()
            WorkoutSettingsScreen(
                askToEnd, maxHr, padding, onAskToEnd = hooks.rootVm::setAskToEnd, onHeartZones = { open(Page.HeartZones) },
                liveUpdatesOffered = WorkoutLiveUpdates.offered(Build.VERSION.SDK_INT, Build.MANUFACTURER),
                liveUpdates = liveUpdates, onLiveUpdates = hooks.rootVm::setWorkoutLiveUpdates,
                onBack = close,
            )
        }
        Page.Appearance -> {
            val plainNumbers by hooks.rootVm.plainNumbers.collectAsStateWithLifecycle()
            AppearancePage(plainNumbers, padding, onPlainNumbers = hooks.rootVm::setPlainNumbers, onBack = close)
        }
        Page.AppShortcuts -> {
            val shortcuts by hooks.rootVm.appShortcuts.collectAsStateWithLifecycle()
            val sides by hooks.rootVm.workoutSides.collectAsStateWithLifecycle()
            AppShortcutsPage(
                ShortcutList(shortcuts), { id -> shortcutLook(id, sides) }, padding,
                onChange = hooks.rootVm::setAppShortcuts, onBack = close,
            )
        }
        Page.Diagnostics -> {
            val log by container.strap.log.collectAsStateWithLifecycle()
            DiagnosticsScreen(log, padding, onBack = close)
        }
        else -> Unit
    }
}

@Composable
private fun AlarmsPage(
    container: AppContainer,
    alarms: AlarmsViewModel,
    health: Boolean,
    padding: PaddingValues,
    onBedtime: () -> Unit,
    close: () -> Unit,
    bedtimeVm: BedtimeBuzzViewModel = viewModel(key = "bedtimeBuzz", factory = ViewModelFactories.bedtimeBuzz(container)),
) {
    LaunchedEffect(Unit) { alarms.refresh() }
    val alarmsState by alarms.state.collectAsStateWithLifecycle()
    if (health) {
        HealthAlertsScreen(alarms, alarmsState, padding, onBack = close)
    } else {
        val chosen by bedtimeVm.chosen.collectAsStateWithLifecycle()
        val plan by bedtimeVm.plan.collectAsStateWithLifecycle()
        val bedtime = chosen?.let { c -> plan?.let { bedtimeSummary(c, it) } }
        AlarmsScreen(alarms, alarmsState, padding, bedtime, onBedtime, onBack = close)
    }
}

/** The You page: who you are, your goals, your data and the app. */
@Composable
private fun YouPageHost(
    hooks: PageHooks,
    profile: UserProfile,
    padding: PaddingValues,
    open: (Page) -> Unit,
    selected: Page?,
    onGoals: () -> Unit,
    onBack: () -> Unit,
) {
    val container = hooks.container
    val deviceVm = hooks.deviceVm
    val goals by hooks.rootVm.goals.collectAsStateWithLifecycle()
    val log by container.strap.log.collectAsStateWithLifecycle()
    val hcAuto by deviceVm.healthConnectAuto.collectAsStateWithLifecycle()
    val hcAvailability = rememberHealthConnectAvailability()
    val backup by deviceVm.backup.collectAsStateWithLifecycle()
    val updates by container.updater.state.collectAsStateWithLifecycle()
    val updateWaiting by hooks.rootVm.updateWaiting.collectAsStateWithLifecycle()
    val deletedSleep by hooks.dayVm.deletedSleep.collectAsStateWithLifecycle()
    val youMaxHr by hooks.workoutsVm.maxHeartRate.collectAsStateWithLifecycle()
    val askToEnd by hooks.rootVm.askToEnd.collectAsStateWithLifecycle()
    val lanServerState by container.lanServer.state.collectAsStateWithLifecycle()
    val plainNumbers by hooks.rootVm.plainNumbers.collectAsStateWithLifecycle()
    val appShortcuts by hooks.rootVm.appShortcuts.collectAsStateWithLifecycle()
    val weighIns by hooks.rootVm.weighIns.collectAsStateWithLifecycle()
    // The Sleep goal row's own sheet, a small picker in place of the five goals.
    var sleepGoalOpen by rememberSaveable { mutableStateOf(false) }
    // Permissions can be taken back in Health Connect while away: the row says so on return.
    LifecycleResumeEffect(Unit) {
        deviceVm.checkAutoHealthConnect()
        onPauseOrDispose { }
    }
    YouPage(
        profile, goals, Recovery.sleepNeed(profile.age(), profile.sleepNeedMinutes), log.size, padding,
        onProfile = { open(Page.Profile) },
        weightLine = weighIns?.let { WeightCopy(it.imperial, it.today, ZoneId.systemDefault()).youLine(it.entries.firstOrNull()) },
        onWeight = { open(Page.Weight) },
        maxHeartRate = youMaxHr,
        onHeartZones = { open(Page.HeartZones) },
        onGoals = onGoals,
        onSleepGoal = { sleepGoalOpen = true },
        onGoalsAndBests = { open(Page.GoalsAndBests) },
        askToEnd = askToEnd,
        onWorkouts = { open(Page.WorkoutSettings) },
        plainNumbers = plainNumbers,
        onAppearance = { open(Page.Appearance) },
        appShortcutCount = appShortcuts.size,
        onAppShortcuts = { open(Page.AppShortcuts) },
        healthConnectAuto = hcAuto,
        healthConnectAvailability = hcAvailability,
        onHealthConnect = { open(Page.HealthConnect) },
        backup = backup,
        onBackup = { open(Page.Backup) },
        lanServerState = lanServerState,
        onLanServer = { open(Page.LanServer) },
        deletedSleep = deletedSleep.size,
        onDeletedSleep = { open(Page.DeletedSleep) },
        updates = updates,
        installedVersion = container.updater.installed,
        updateWaiting = updateWaiting,
        onUpdates = { open(Page.Updates) },
        onDiagnostics = { open(Page.Diagnostics) },
        onSampleData = if (SampleData.AVAILABLE && isTestApp) ({ deviceVm.loadSampleData() }) else null,
        onBack = onBack,
        selected = selected?.row,
    )
    if (sleepGoalOpen) {
        SleepGoalSheet(
            goals.sleepMinutes, Recovery.sleepNeed(profile.age(), profile.sleepNeedMinutes), profile.sleepNeedMinutes != null,
            onSave = { minutes ->
                hooks.rootVm.saveGoals(goals.copy(sleepMinutes = minutes))
                sleepGoalOpen = false
            },
            onDismiss = { sleepGoalOpen = false },
            ageKnown = profile.age() != null,
        )
    }
}

/** The Strap page, with what the strap holds read once it's connected. */
@Composable
private fun StrapPageHost(
    hooks: PageHooks,
    alarms: AlarmsViewModel,
    requestBluetooth: (() -> Unit) -> Unit,
    padding: PaddingValues,
    lastSeen: Long?,
    preview: StrapView?,
    open: (Page) -> Unit,
    selected: Page?,
    onBack: () -> Unit,
) {
    val container = hooks.container
    val alarmsState by alarms.state.collectAsStateWithLifecycle()
    val account by hooks.firmwareVm.account.collectAsStateWithLifecycle()
    val connection by container.strap.connection.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Nothing read yet (the strap wasn't there when it was asked): ask again once it's connected.
    LaunchedEffect(connection is ConnectionState.Connected) {
        if (connection is ConnectionState.Connected && alarmsState.caps == null && !alarmsState.busy) alarms.refresh()
    }
    DeviceScreen(
        hooks.deviceVm, padding, requestBluetooth, alarmsState, account != null, lastSeen,
        onAlarms = { open(Page.Alarms) },
        onPhoneAlerts = { open(Page.PhoneAlerts) },
        onHealthAlerts = { open(Page.HealthAlerts) },
        onMoveReminder = { open(Page.MoveReminder) },
        onShareHeartRate = { alarms.setShareHeartRate(it) },
        onFirmware = { open(Page.Firmware) },
        onZeppAccount = { open(Page.ZeppAccount) },
        onBack = onBack,
        onMoveReminder = { open(Page.MoveReminder) },
        onQuietHours = { open(Page.QuietHours) },
        preview = preview,
        selected = selected?.row,
        onShareHeartRate = { on ->
            scope.launch {
                if (!alarms.setShareHeartRate(on).await()) alarms.state.value.error?.let(hooks.deviceVm::showMessage)
            }
        },
    )
}

@Composable
private fun HealthConnectPageHost(hooks: PageHooks, padding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val deviceVm = hooks.deviceVm
    val hcAuto by deviceVm.healthConnectAuto.collectAsStateWithLifecycle()
    val weightRead by deviceVm.weightRead.collectAsStateWithLifecycle()
    val hcAvailability = rememberHealthConnectAvailability()
    val hcCopying by deviceVm.healthConnectCopying.collectAsStateWithLifecycle()
    // As on the You page: the switch says so when permissions were taken back meanwhile.
    LifecycleResumeEffect(Unit) {
        deviceVm.checkAutoHealthConnect()
        onPauseOrDispose { }
    }
    HealthConnectPage(
        hcAuto, hcAvailability, padding,
        onAuto = hooks.healthConnect.auto,
        onCopyNow = hooks.healthConnect.export,
        onRestore = hooks.healthConnect.import,
        onOpen = {
            if (!openHealthConnect(context)) Toast.makeText(context, hcMissingMessage(hcAvailability), Toast.LENGTH_LONG).show()
        },
        onInstall = {
            if (!installHealthConnect(context)) Toast.makeText(context, HC_STORE_FAILED, Toast.LENGTH_LONG).show()
        },
        onBack = onBack,
        caloriesMissing = hooks.healthConnect.caloriesMissing,
        onOfferCalories = hooks.healthConnect.offerCalories,
        offersSkinTemperature = hooks.healthConnect.offersSkinTemperature,
        copying = hcCopying,
        weight = weightRead, onWeight = hooks.healthConnect.weight,
    )
}

@Composable
private fun BackupPageHost(hooks: PageHooks, padding: PaddingValues, onBack: () -> Unit) {
    val deviceVm = hooks.deviceVm
    val backup by deviceVm.backup.collectAsStateWithLifecycle()
    val backingUp by deviceVm.backingUp.collectAsStateWithLifecycle()
    val folder = backup.folder?.let(Uri::parse)
    val files by deviceVm.backupFolder.collectAsStateWithLifecycle()
    BackupPage(
        backup, backingUp, files, padding,
        onTurnOn = hooks.backup.turnOn,
        onTurnOff = { deviceVm.turnOffBackup() },
        onFolder = { hooks.backup.chooseFolder(folder) },
        onBackUpNow = { deviceVm.backUpNow() },
        onEvery = { deviceVm.setBackupEvery(it) },
        onKeep = { deviceVm.setBackupKeep(it) },
        onPickKeep = { deviceVm.readBackupFolder() },
        onRestore = { hooks.backup.restore(folder) },
        onSaveCopy = hooks.backup.saveCopy,
        onBack = onBack,
    )
}

@Composable
private fun LanServerPageHost(container: AppContainer, padding: PaddingValues, onBack: () -> Unit) {
    val config by container.settings.lanServer.collectAsStateWithLifecycle(initialValue = org.openstrap.app.data.settings.LanServerConfig())
    val state by container.lanServer.state.collectAsStateWithLifecycle()
    val scope = container.appScope
    LanServerPage(
        config = config,
        state = state,
        contentPadding = padding,
        onEnableChange = { on -> scope.launch { container.settings.setLanServerEnabled(on) } },
        onPortChange = { port -> scope.launch { container.settings.setLanServerPort(port) } },
        onAllowLiveHrChange = { on -> scope.launch { container.settings.setLanServerAllowLiveHr(on) } },
        onMdnsChange = { on -> scope.launch { container.settings.setLanServerMdnsEnabled(on) } },
        onWifiOnlyChange = { on -> scope.launch { container.settings.setLanServerWifiOnly(on) } },
        onChargingOnlyChange = { on -> scope.launch { container.settings.setLanServerChargingOnly(on) } },
        onRotateToken = { scope.launch { container.lanServer.rotateToken() } },
        onBack = onBack,
    )
}

/** The Updates page, with Android's "Install unknown apps" switch asked for when an install needs it. */
@Composable
private fun UpdatesPageHost(container: AppContainer, rootVm: AppRootViewModel, padding: PaddingValues, onBack: () -> Unit) {
    val updater = container.updater
    val updates by updater.state.collectAsStateWithLifecycle()
    val auto by rootVm.updateAuto.collectAsStateWithLifecycle()
    val workoutNow by container.workout.state.collectAsStateWithLifecycle()
    // Seen: the dots on the avatar and the Updates row go, and again for a release found while it's open.
    LaunchedEffect(Releases.newer(updates.releases, updater.installed).firstOrNull()?.tag) { updater.markSeen() }
    // Back from Android's "Install unknown apps" switch: on, the install goes ahead. Kept by its tag, so it still
    // installs after the activity was recreated in Settings.
    var waiting by rememberSaveable(stateSaver = PendingAction.Saver) { mutableStateOf<PendingAction?>(null) }
    val allowLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        (waiting as? PendingAction.Install)?.let { install -> waiting = install.copy(answered = true) }
    }
    val context = LocalContext.current
    // Whatever way the wait ends, it is cleared: the install goes ahead, "install unknown apps" stayed off (a toast says
    // so), or the release is gone from the list (the list is only empty before the saved one is read, so that waits).
    LaunchedEffect(waiting, updates.releases) {
        val install = (waiting as? PendingAction.Install)?.takeIf { it.answered } ?: return@LaunchedEffect
        val release = updates.releases.firstOrNull { it.tag == install.tag }
        if (release == null && updates.releases.isEmpty()) return@LaunchedEffect
        waiting = null
        when {
            release == null -> Unit
            updater.canInstall() -> updater.install(release)
            else -> Toast.makeText(context, R.string.update_install_not_allowed, Toast.LENGTH_LONG).show()
        }
    }
    // Back from Android's confirm screen with nothing installing, the page doesn't stay on Installing.
    LifecycleResumeEffect(updater) {
        updater.reconcile()
        onPauseOrDispose { }
    }
    val uri = LocalUriHandler.current
    UpdatesPage(
        updates, updater.installed, auto, workoutNow is WorkoutState.Recording, padding,
        onInstall = { r ->
            when {
                r.apk == null -> uri.openUri(r.page)
                updater.canInstall() -> updater.install(r)
                else -> {
                    waiting = PendingAction.Install(r.tag)
                    allowLauncher.launch(updater.allowInstalls)
                }
            }
        },
        onCheck = updater::checkNow,
        onAuto = updater::setAuto,
        onGitHub = { uri.openUri(Releases.PAGE) },
        onBack = {
            updater.dismissFailure()
            onBack()
        },
    )
}

/** The .dev and .demo apps install beside the real one with their own data, so made-up days can't reach a real history. */
private val isTestApp = BuildConfig.APPLICATION_ID.endsWith(".dev") || BuildConfig.APPLICATION_ID.endsWith(".demo")

/** A shortcut's row on the App icon shortcuts page: a sport's name, icon and colour on [sides], or Sync now's. */
private fun shortcutLook(id: String, sides: Map<Int, Boolean>): ShortcutLook {
    val sport = AppShortcuts.sportOf(id)?.let { StartSport.of(it, sides) }
        ?: return ShortcutLook(Strings.app.get(R.string.you_strap_sync_now), AppIcons.Refresh04, null)
    return ShortcutLook(sport.name, SportIcons.of(sport.shownType), sportFamilyColor(sport.shownType))
}

/** The pages that read the strap's alarms and settings. */
private val ALARM_PAGES = setOf(Page.Strap, Page.Alarms, Page.HealthAlerts, Page.MoveReminder)
