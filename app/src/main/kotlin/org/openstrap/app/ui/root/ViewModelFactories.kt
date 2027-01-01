package org.openstrap.app.ui.root

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.StateFlow
import org.openstrap.app.AppContainer
import org.openstrap.app.data.SampleData
import org.openstrap.app.data.Today
import org.openstrap.app.data.WorkoutAnalysis
import org.openstrap.app.export.AutoBackup
import org.openstrap.app.ui.alarms.AlarmsViewModel
import org.openstrap.app.device.PhoneInstalledApps
import org.openstrap.app.ui.alarms.AppBuzzViewModel
import org.openstrap.app.ui.alarms.BedtimeBuzzViewModel
import org.openstrap.app.ui.alarms.PhoneAlertsViewModel
import org.openstrap.app.ui.dashboard.DayViewModel
import org.openstrap.app.ui.device.DeviceViewModel
import org.openstrap.app.ui.firmware.FirmwareViewModel
import org.openstrap.app.ui.workout.WorkoutsViewModel

/**
 * How each of the app's view models is made from the container, in one place, so the app root and the pages that
 * share a view model with it can't build it two ways.
 */
internal object ViewModelFactories {
    /** The day shown, which moves on to the new day as soon as the phone's date, time or time zone changes. */
    fun day(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            DayViewModel(
                c.days, c.settings.profile, c.autoHealthConnect::sleepEdited, dateChanges = Today.changes(c.app),
                saved = createSavedStateHandle(),
            )
        }
    }

    fun workouts(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer { WorkoutsViewModel(c.workouts, dateChanges = Today.changes(c.app)) }
    }

    /** The Weight page: your logged weights, Health Connect import, and the profile that says which unit they are shown in. */
    fun weight(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            org.openstrap.app.ui.device.WeightViewModel(
                c.bodyWeight,
                c.settings.profile,
                Today.changes(c.app),
                importFromHealthConnect = { c.healthConnect.importWeights() },
            )
        }
    }

    /** [workouts] is the workouts view model's list: both live as long as the activity, so the list is worked out once. */
    fun root(c: AppContainer, workouts: StateFlow<List<WorkoutAnalysis>>): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            AppRootViewModel(
                c.settings, c.health, c.database.healthDao(), c.strap, c.workout, c.rewards, c.healthConnect, c.updater, c.weightLog,
                workouts,
            )
        }
    }

    fun device(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            DeviceViewModel(
                c.settings, c.strap, c.companion, c.scanner::scan, c.backups,
                AutoBackup(c.app, c.settings, c.workout.restored, c.workout.state, c.backups),
                c.healthConnect, c.autoHealthConnect, c.healthConnectWeight,
                { SampleData.load(c.database.healthDao()) },
            )
        }
    }

    fun firmware(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer { FirmwareViewModel(c.strap, c.settings, c.app.cacheDir) { c.app.contentResolver.openInputStream(it) } }
    }

    fun phoneAlerts(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer { PhoneAlertsViewModel(c.phoneAlerts, c.settings) }
    }

    fun appBuzz(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer { AppBuzzViewModel(c.phoneAlerts, c.settings, PhoneInstalledApps(c.app)) }
    }

    fun bedtimeBuzz(c: AppContainer): ViewModelProvider.Factory = viewModelFactory {
        initializer { BedtimeBuzzViewModel(c.settings, c.bedtimeBuzz.plan, c.phoneAlerts::preview) }
    }

    fun alarms(c: AppContainer): ViewModelProvider.Factory = viewModelFactory { initializer { AlarmsViewModel(c.strap) } }
}
