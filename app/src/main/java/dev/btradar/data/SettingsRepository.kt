package dev.btradar.data

import android.bluetooth.le.ScanSettings
import android.content.Context
import dev.btradar.domain.CalibrationQuality
import dev.btradar.domain.PhoneCalibration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ScanMode(val label: String, val description: String, val androidMode: Int) {
    LOW_POWER("Low power", "Scans in short bursts. Slow updates, lowest battery use.", ScanSettings.SCAN_MODE_LOW_POWER),
    BALANCED("Balanced", "Moderate update rate and battery use.", ScanSettings.SCAN_MODE_BALANCED),
    LOW_LATENCY("Low latency", "Scans continuously. Fastest updates, highest battery use.", ScanSettings.SCAN_MODE_LOW_LATENCY),
}

data class AppSettings(
    val scanMode: ScanMode = ScanMode.BALANCED,
    /** Raw readings in the rolling-median window. */
    val medianWindow: Int = 9,
    /** EMA weight applied to each new median value. Lower = smoother but slower. */
    val smoothing: Float = 0.35f,
    /** A device counts as active if heard within this many seconds. */
    val activeTimeoutSec: Int = 30,
    val keepScreenOn: Boolean = false,
    val retentionHours: Int = 24,
    val phone: PhoneCalibration = PhoneCalibration(),
)

/** Small, synchronous settings store backed by SharedPreferences and exposed as a StateFlow. */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString("scanMode", next.scanMode.name)
            .putInt("medianWindow", next.medianWindow)
            .putFloat("smoothing", next.smoothing)
            .putInt("activeTimeoutSec", next.activeTimeoutSec)
            .putBoolean("keepScreenOn", next.keepScreenOn)
            .putInt("retentionHours", next.retentionHours)
            .putFloat("phone.defaultMeasuredPower", next.phone.defaultMeasuredPower.toFloat())
            .putFloat("phone.pathLossExponent", next.phone.pathLossExponent.toFloat())
            .putFloat("phone.receiverOffsetDb", next.phone.receiverOffsetDb.toFloat())
            .putString("phone.calibratedFrom", next.phone.calibratedFrom)
            .putString("phone.quality", next.phone.quality?.name)
            .apply()
        _settings.value = next
    }

    private fun load(): AppSettings {
        val d = AppSettings()
        val p = d.phone
        return AppSettings(
            scanMode = prefs.getString("scanMode", null)
                ?.let { runCatching { ScanMode.valueOf(it) }.getOrNull() } ?: d.scanMode,
            medianWindow = prefs.getInt("medianWindow", d.medianWindow),
            smoothing = prefs.getFloat("smoothing", d.smoothing),
            activeTimeoutSec = prefs.getInt("activeTimeoutSec", d.activeTimeoutSec),
            keepScreenOn = prefs.getBoolean("keepScreenOn", d.keepScreenOn),
            retentionHours = prefs.getInt("retentionHours", d.retentionHours),
            phone = PhoneCalibration(
                defaultMeasuredPower = prefs.getFloat("phone.defaultMeasuredPower", p.defaultMeasuredPower.toFloat()).toDouble(),
                pathLossExponent = prefs.getFloat("phone.pathLossExponent", p.pathLossExponent.toFloat()).toDouble(),
                receiverOffsetDb = prefs.getFloat("phone.receiverOffsetDb", p.receiverOffsetDb.toFloat()).toDouble(),
                calibratedFrom = prefs.getString("phone.calibratedFrom", null),
                quality = prefs.getString("phone.quality", null)
                    ?.let { runCatching { CalibrationQuality.valueOf(it) }.getOrNull() },
            ),
        )
    }
}
