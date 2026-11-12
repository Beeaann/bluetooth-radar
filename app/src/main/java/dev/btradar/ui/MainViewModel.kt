package dev.btradar.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.btradar.BtRadarApplication
import dev.btradar.ble.AdapterState
import dev.btradar.ble.PermissionState
import dev.btradar.ble.ScanStatus
import dev.btradar.data.AppSettings
import dev.btradar.data.CaptureState
import dev.btradar.domain.BleDevice
import dev.btradar.domain.Calibration
import dev.btradar.domain.CalibrationPoint
import dev.btradar.domain.DistanceModel
import dev.btradar.domain.PhoneCalibration
import dev.btradar.domain.RssiSample
import dev.btradar.domain.SignalMath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the UI needs to explain why it is (or isn't) scanning. */
data class ScanUiStatus(
    val bleSupported: Boolean,
    val permissions: PermissionState,
    val adapterState: AdapterState,
    val locationEnabled: Boolean,
    val scanStatus: ScanStatus,
    val userEnabled: Boolean,
) {
    val isScanning: Boolean get() = scanStatus == ScanStatus.Scanning
}

data class StorageStats(val devices: Int, val observations: Int)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as BtRadarApplication).container

    val activeDevices: StateFlow<List<BleDevice>> = c.repository.activeDevices
    val allDevices: StateFlow<List<BleDevice>> =
        c.repository.allDevices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<AppSettings> = c.settings.settings

    val calibrationPoints: StateFlow<List<CalibrationPoint>> =
        c.calibration.points.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val captureState: StateFlow<CaptureState> = c.calibration.state

    /** Current distance model: phone calibration plus a fit for every calibrated reference device. */
    val distanceModel: StateFlow<DistanceModel> =
        combine(c.settings.settings, c.calibration.points) { s, points ->
            val fits = points.groupBy { it.address }
                .mapNotNull { (address, pts) -> Calibration.fit(pts, s.phone.pathLossExponent)?.let { address to it } }
                .toMap()
            DistanceModel(s.phone, fits)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DistanceModel(c.settings.settings.value.phone))

    val status: StateFlow<ScanUiStatus> = combine(
        c.permissions.state,
        c.bluetooth.adapterState,
        c.bluetooth.locationEnabled,
        c.scanner.status,
        c.coordinator.userEnabled,
    ) { perms, adapter, location, scan, enabled ->
        ScanUiStatus(c.bluetooth.bleSupported, perms, adapter, location, scan, enabled)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        ScanUiStatus(
            c.bluetooth.bleSupported, c.permissions.state.value, c.bluetooth.adapterState.value,
            c.bluetooth.locationEnabled.value, c.scanner.status.value, c.coordinator.userEnabled.value,
        ),
    )

    val storageStats: StateFlow<StorageStats> =
        combine(c.repository.storedDeviceCount, c.repository.storedObservationCount, ::StorageStats)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StorageStats(0, 0))

    fun observeDevice(address: String): Flow<BleDevice?> = c.repository.observeDevice(address)
    fun observeHistory(address: String): Flow<List<RssiSample>> = c.repository.observeHistory(address)

    fun setScanningEnabled(enabled: Boolean) = c.coordinator.setUserEnabled(enabled)

    fun onForegroundChanged(foreground: Boolean) {
        if (foreground) refreshSystemState()
        c.coordinator.setForeground(foreground)
    }

    fun refreshSystemState() {
        c.permissions.refresh()
        c.bluetooth.refresh()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) = c.settings.update(transform)

    fun updatePhone(transform: (PhoneCalibration) -> PhoneCalibration) =
        c.settings.update { it.copy(phone = transform(it.phone)) }

    fun resetPhoneCalibration() = updatePhone { PhoneCalibration() }

    fun clearHistory() {
        viewModelScope.launch { c.repository.clearHistory() }
    }

    // ------------------------------------------------------------------ calibration

    fun startCapture(device: BleDevice, distanceMeters: Double) =
        c.calibration.startCapture(device.address, device.name, distanceMeters)

    fun cancelCapture() = c.calibration.cancel()
    fun dismissCaptureResult() = c.calibration.dismissResult()

    fun deleteCalibrationPoint(id: Long) {
        viewModelScope.launch { c.calibration.deletePoint(id) }
    }

    fun deleteDeviceCalibration(address: String) {
        viewModelScope.launch { c.calibration.deleteDevice(address) }
    }

    /** Uses a reference device's fit to calibrate the phone-wide model (see [Calibration.phoneCalibrationFrom]). */
    fun applyAsPhoneCalibration(address: String) {
        viewModelScope.launch {
            val current = c.settings.settings.value.phone
            val points = c.calibration.points.first().filter { it.address == address }
            val fit = Calibration.fit(points, current.pathLossExponent) ?: return@launch
            val device = c.repository.observeDevice(address).first()
            val advertised = device?.beaconMeasuredPower?.toDouble()
                ?: device?.txPowerLevel?.let { it - SignalMath.LOSS_0_TO_1_M }
            val label = (device?.name ?: points.firstNotNullOfOrNull { it.deviceName } ?: address) +
                " · ${fit.pointCount} point(s) at ${fit.distinctDistances} distance(s)"
            updatePhone { Calibration.phoneCalibrationFrom(fit, advertised, current, label) }
        }
    }
}
