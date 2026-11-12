package dev.btradar.ble

import dev.btradar.data.ScanMode
import dev.btradar.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Decides when and how the scanner runs: only while the app is visible, the user has not paused it,
 * permissions are granted, and the adapter is on. Scanning in the foreground only is the main
 * battery-saving measure.
 */
class ScanCoordinator(
    scope: CoroutineScope,
    private val scanner: BleScanner,
    bluetooth: BluetoothStateMonitor,
    permissions: PermissionMonitor,
    settings: SettingsRepository,
) {
    private val _userEnabled = MutableStateFlow(true)
    val userEnabled: StateFlow<Boolean> = _userEnabled.asStateFlow()

    private val inForeground = MutableStateFlow(false)
    private val calibrationBoost = MutableStateFlow(false)

    init {
        scope.launch {
            combine(
                _userEnabled,
                inForeground,
                permissions.state.map { it.scanGranted }.distinctUntilChanged(),
                bluetooth.adapterState,
                combine(settings.settings.map { it.scanMode }, calibrationBoost) { mode, boost ->
                    if (boost) ScanMode.LOW_LATENCY else mode
                }.distinctUntilChanged(),
            ) { wanted, foreground, granted, adapter, mode ->
                if (wanted && foreground && granted && adapter == AdapterState.ON) mode else null
            }
                .distinctUntilChanged()
                .collect { mode: ScanMode? ->
                    if (mode == null) scanner.stop() else scanner.start(mode)
                }
        }
    }

    fun setUserEnabled(enabled: Boolean) {
        _userEnabled.value = enabled
    }

    /** Forces low-latency scanning, e.g. while capturing calibration readings. */
    fun setCalibrationBoost(enabled: Boolean) {
        calibrationBoost.value = enabled
    }

    fun setForeground(foreground: Boolean) {
        inForeground.value = foreground
    }
}
