package dev.btradar

import android.app.Application
import androidx.room.Room
import dev.btradar.ble.AdvertisementParser
import dev.btradar.ble.BleScanner
import dev.btradar.ble.BluetoothStateMonitor
import dev.btradar.ble.PermissionMonitor
import dev.btradar.ble.ScanCoordinator
import dev.btradar.data.CalibrationManager
import dev.btradar.data.DeviceRepository
import dev.btradar.data.DeviceTracker
import dev.btradar.data.SettingsRepository
import dev.btradar.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency graph. One instance per process, owned by [BtRadarApplication]. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings = SettingsRepository(app)
    private val database = Room.databaseBuilder(app, AppDatabase::class.java, "btradar.db")
        .fallbackToDestructiveMigration()
        .build()

    val tracker = DeviceTracker(appScope, database.deviceDao(), settings.settings)
    val repository = DeviceRepository(tracker, database.deviceDao())

    val bluetooth = BluetoothStateMonitor(app)
    val permissions = PermissionMonitor(app)

    val scanner = BleScanner(app, appScope) { result ->
        tracker.onAdvertisement(AdvertisementParser.parse(result, permissions.state.value.connectGranted))
    }
    val coordinator = ScanCoordinator(appScope, scanner, bluetooth, permissions, settings)

    val calibration = CalibrationManager(appScope, tracker, database.calibrationDao(), coordinator)
}

class BtRadarApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
