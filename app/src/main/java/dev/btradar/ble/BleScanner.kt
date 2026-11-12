package dev.btradar.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import android.util.Log
import dev.btradar.data.ScanMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ScanStatus {
    data object Idle : ScanStatus
    data object Starting : ScanStatus
    data object Scanning : ScanStatus
    data class Failed(val code: Int, val message: String, val retrying: Boolean) : ScanStatus
}

/**
 * Wraps BluetoothLeScanner and deals with its sharp edges:
 *  - Android silently rejects a 6th start within 30 s ("scanning too frequently"), so starts are throttled.
 *  - Unfiltered scans get downgraded to opportunistic after 30 min, so the scan is restarted every 25 min.
 *  - APPLICATION_REGISTRATION_FAILED is a known transient stack bug, so it is retried with backoff.
 */
class BleScanner(
    context: Context,
    private val scope: CoroutineScope,
    private val onResult: (ScanResult) -> Unit,
) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    private val _status = MutableStateFlow<ScanStatus>(ScanStatus.Idle)
    val status: StateFlow<ScanStatus> = _status.asStateFlow()

    private var activeCallback: ScanCallback? = null
    private var startJob: Job? = null
    private var restartJob: Job? = null
    private val startTimes = ArrayDeque<Long>()

    /** Must be called on the main thread (all state is confined there). */
    fun start(mode: ScanMode) {
        cancelJobs()
        stopActiveScan()
        _status.value = ScanStatus.Starting
        startJob = scope.launch { startWithRetry(mode, attempt = 0) }
    }

    fun stop() {
        cancelJobs()
        stopActiveScan()
        _status.value = ScanStatus.Idle
    }

    private fun cancelJobs() {
        startJob?.cancel()
        restartJob?.cancel()
        startJob = null
        restartJob = null
    }

    @SuppressLint("MissingPermission")
    private suspend fun startWithRetry(mode: ScanMode, attempt: Int) {
        val wait = throttleDelayMs()
        if (wait > 0) {
            Log.i(TAG, "Throttling scan start by $wait ms")
            delay(wait)
        }
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            _status.value = ScanStatus.Failed(-1, "BLE scanner unavailable. Is Bluetooth on?", retrying = false)
            return
        }

        val settings = ScanSettings.Builder()
            .setScanMode(mode.androidMode)
            .setReportDelay(0)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setNumOfMatches(ScanSettings.MATCH_NUM_MAX_ADVERTISEMENT)
            .apply {
                // Also receive extended (BT 5) advertisements when the controller supports them.
                if (adapter.isLeExtendedAdvertisingSupported) {
                    setLegacy(false)
                    setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
                }
            }
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (activeCallback === this) onResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                if (activeCallback === this) results.forEach(onResult)
            }

            override fun onScanFailed(errorCode: Int) {
                if (activeCallback !== this) return
                scope.launch { handleFailure(mode, attempt, errorCode) }
            }
        }

        try {
            activeCallback = callback
            recordStart()
            scanner.startScan(null, settings, callback)
            _status.value = ScanStatus.Scanning
            restartJob = scope.launch {
                delay(PERIODIC_RESTART_MS)
                Log.i(TAG, "Periodic restart to avoid opportunistic downgrade")
                start(mode)
            }
        } catch (e: SecurityException) {
            activeCallback = null
            _status.value = ScanStatus.Failed(-1, "Missing Bluetooth scan permission.", retrying = false)
        } catch (e: IllegalStateException) {
            activeCallback = null
            _status.value = ScanStatus.Failed(-1, "Bluetooth is turned off.", retrying = false)
        }
    }

    private suspend fun handleFailure(mode: ScanMode, attempt: Int, code: Int) {
        if (code == ScanCallback.SCAN_FAILED_ALREADY_STARTED) {
            _status.value = ScanStatus.Scanning
            return
        }
        activeCallback = null
        restartJob?.cancel()
        val retryable = code == ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ||
            code == SCAN_FAILED_SCANNING_TOO_FREQUENTLY ||
            code == ScanCallback.SCAN_FAILED_INTERNAL_ERROR
        val willRetry = retryable && attempt < MAX_RETRIES
        _status.value = ScanStatus.Failed(code, describe(code), willRetry)
        Log.w(TAG, "Scan failed: ${describe(code)} (attempt $attempt)")
        if (willRetry) {
            val backoff = if (code == SCAN_FAILED_SCANNING_TOO_FREQUENTLY) 30_000L else 2_000L * (attempt + 1)
            startJob = scope.launch {
                delay(backoff)
                startWithRetry(mode, attempt + 1)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopActiveScan() {
        val cb = activeCallback ?: return
        activeCallback = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (e: Exception) {
            // Adapter turning off or permission revoked; the scan is gone either way.
            Log.d(TAG, "stopScan: ${e.message}")
        }
    }

    private fun recordStart() {
        startTimes.addLast(SystemClock.elapsedRealtime())
        while (startTimes.size > MAX_STARTS_PER_WINDOW) startTimes.removeFirst()
    }

    private fun throttleDelayMs(): Long {
        val now = SystemClock.elapsedRealtime()
        while (startTimes.isNotEmpty() && now - startTimes.first() > START_WINDOW_MS) startTimes.removeFirst()
        if (startTimes.size < MAX_STARTS_PER_WINDOW - 1) return 0
        return (startTimes.first() + START_WINDOW_MS - now + 250).coerceAtLeast(0)
    }

    companion object {
        private const val TAG = "BleScanner"
        private const val MAX_RETRIES = 3
        private const val MAX_STARTS_PER_WINDOW = 5
        private const val START_WINDOW_MS = 30_000L
        private const val PERIODIC_RESTART_MS = 25 * 60_000L

        /** ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY is hidden before API 33. */
        private const val SCAN_FAILED_SCANNING_TOO_FREQUENTLY = 6

        fun describe(code: Int): String = when (code) {
            ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "Scan already started"
            ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED ->
                "Bluetooth stack refused to register the scanner (often transient)"
            ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "Internal Bluetooth error"
            ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "BLE scanning not supported on this device"
            5 -> "Out of hardware scanning resources"
            SCAN_FAILED_SCANNING_TOO_FREQUENTLY -> "Android blocked the scan: started too frequently"
            else -> "Scan failed (code $code)"
        }
    }
}
