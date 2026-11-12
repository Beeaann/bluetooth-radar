package dev.btradar.data

import dev.btradar.ble.ScanCoordinator
import dev.btradar.data.db.CalibrationDao
import dev.btradar.data.db.CalibrationPointEntity
import dev.btradar.domain.CalibrationPoint
import dev.btradar.domain.SignalMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface CaptureState {
    data object Idle : CaptureState

    data class Capturing(
        val address: String,
        val distanceMeters: Double,
        val startedAt: Long,
        val durationMs: Long,
        val samples: List<Int>,
    ) : CaptureState

    data class Completed(val point: CalibrationPoint) : CaptureState
    data class Failed(val message: String) : CaptureState
}

/**
 * Records calibration points: collects raw RSSI from one reference device for a fixed time while
 * it sits at a known distance, then stores the median. Scanning is boosted to low latency during
 * capture so slow advertisers still yield enough readings.
 */
class CalibrationManager(
    private val scope: CoroutineScope,
    private val tracker: DeviceTracker,
    private val dao: CalibrationDao,
    private val coordinator: ScanCoordinator,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    val points: Flow<List<CalibrationPoint>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    private var job: Job? = null

    fun startCapture(address: String, deviceName: String?, distanceMeters: Double, durationMs: Long = DEFAULT_DURATION_MS) {
        job?.cancel()
        job = scope.launch {
            val samples = ArrayList<Int>()
            val start = clock()
            _state.value = CaptureState.Capturing(address, distanceMeters, start, durationMs, emptyList())
            coordinator.setCalibrationBoost(true)
            try {
                withTimeoutOrNull(durationMs) {
                    tracker.rawReadings.filter { it.address == address }.collect {
                        samples += it.rssi
                        _state.value = CaptureState.Capturing(address, distanceMeters, start, durationMs, samples.toList())
                    }
                }
            } finally {
                coordinator.setCalibrationBoost(false)
            }

            if (samples.size < MIN_SAMPLES) {
                _state.value = CaptureState.Failed(
                    "Only ${samples.size} readings in ${durationMs / 1000} s (need $MIN_SAMPLES). " +
                        "Make sure the device is advertising and try again.",
                )
                return@launch
            }
            val entity = CalibrationPointEntity(
                address = address,
                deviceName = deviceName,
                distanceMeters = distanceMeters,
                medianRssi = SignalMath.median(samples),
                stdDev = SignalMath.stdDev(samples) ?: 0.0,
                sampleCount = samples.size,
                timestamp = clock(),
            )
            val id = dao.insert(entity)
            _state.value = CaptureState.Completed(entity.copy(id = id).toDomain())
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _state.value = CaptureState.Idle
    }

    fun dismissResult() {
        if (_state.value !is CaptureState.Capturing) _state.value = CaptureState.Idle
    }

    suspend fun deletePoint(id: Long) = dao.delete(id)
    suspend fun deleteDevice(address: String) = dao.deleteForDevice(address)

    companion object {
        const val DEFAULT_DURATION_MS = 12_000L
        const val MIN_SAMPLES = 8
    }
}
