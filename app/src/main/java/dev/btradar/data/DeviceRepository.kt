package dev.btradar.data

import dev.btradar.data.db.DeviceDao
import dev.btradar.domain.BleDevice
import dev.btradar.domain.Presence
import dev.btradar.domain.RssiSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** Single entry point for UI code: live data from the tracker, history from Room. */
class DeviceRepository(private val tracker: DeviceTracker, private val dao: DeviceDao) {

    val activeDevices: StateFlow<List<BleDevice>> = tracker.devices

    /**
     * Every known device with its presence: active and in-memory inactive devices come from the
     * tracker (fresh values); stored devices are inactive if heard this session, otherwise previous.
     */
    val allDevices: Flow<List<BleDevice>> =
        combine(dao.observeAll(), tracker.devices) { stored, active ->
            val byAddress = LinkedHashMap<String, BleDevice>()
            stored.forEach { e ->
                byAddress[e.address] = e.toDomain(
                    if (tracker.heardThisSession(e.address)) Presence.INACTIVE else Presence.PREVIOUS,
                )
            }
            tracker.inactiveSnapshots().forEach { byAddress[it.address] = it }
            active.forEach { byAddress[it.address] = it }
            byAddress.values.toList()
        }

    fun observeDevice(address: String): Flow<BleDevice?> =
        combine(tracker.devices, dao.observeDevice(address)) { _, stored ->
            tracker.snapshot(address) ?: stored?.toDomain(
                if (tracker.heardThisSession(address)) Presence.INACTIVE else Presence.PREVIOUS,
            )
        }.distinctUntilChanged()

    /** In-memory history while the device is around, otherwise the persisted observations. */
    fun observeHistory(address: String): Flow<List<RssiSample>> = flow {
        val stored = dao.recentObservations(address, 300)
            .map { RssiSample(it.timestamp, it.rssi, it.rssi.toDouble()) }
        emitAll(
            tracker.devices.map { tracker.history(address).ifEmpty { stored } }.distinctUntilChanged(),
        )
    }

    val storedDeviceCount: Flow<Int> = dao.observeDeviceCount()
    val storedObservationCount: Flow<Int> = dao.observeObservationCount()

    suspend fun clearHistory() = tracker.clearAll()
}
