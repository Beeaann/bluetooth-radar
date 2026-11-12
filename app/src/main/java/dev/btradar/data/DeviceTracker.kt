package dev.btradar.data

import android.util.Log
import dev.btradar.data.db.DeviceDao
import dev.btradar.data.db.DeviceEntity
import dev.btradar.data.db.ObservationEntity
import dev.btradar.domain.AddressType
import dev.btradar.domain.Advertisement
import dev.btradar.domain.BleDevice
import dev.btradar.domain.Presence
import dev.btradar.domain.RssiSample
import dev.btradar.domain.SignalMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** One raw RSSI reading, for consumers such as calibration capture. */
data class RawReading(val address: String, val rssi: Int, val timestamp: Long)

/**
 * In-memory, real-time state of every device heard this session.
 *
 * Scan callbacks can arrive dozens of times per second, so they only mutate in-memory records.
 * A UI ticker publishes a sorted snapshot a few times per second, and a slower persistence ticker
 * batches writes to Room.
 *
 * Identity is the advertiser address and nothing else. Rotating private addresses therefore show
 * up as separate entries; that is deliberate, because merging on similar-looking payloads would
 * combine unrelated devices.
 */
class DeviceTracker(
    private val scope: CoroutineScope,
    private val dao: DeviceDao,
    private val settings: StateFlow<AppSettings>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Record(first: Advertisement) {
        var merged: Advertisement = first
        val filter = RssiFilter()
        var firstSeen = first.timestamp
        var lastSeen = first.timestamp
        var sessionCount = 0L
        var baseCount = 0L
        var baseLoaded = false
        var seenBefore = false
        var persistDirty = false
        var lastObservationAt = 0L
        val history = ArrayDeque<RssiSample>()
        val pendingObservations = ArrayList<ObservationEntity>()
    }

    private val lock = Any()
    private val records = HashMap<String, Record>()

    /** Every address heard this session, including ones evicted from memory. */
    private val sessionAddresses = HashSet<String>()

    private val _devices = MutableStateFlow<List<BleDevice>>(emptyList())

    /** Active devices (heard within the active timeout), strongest filtered signal first. */
    val devices: StateFlow<List<BleDevice>> = _devices.asStateFlow()

    private val _raw = MutableSharedFlow<RawReading>(extraBufferCapacity = 512)

    /** Every raw reading as it arrives (unfiltered), e.g. for calibration capture. */
    val rawReadings: SharedFlow<RawReading> = _raw.asSharedFlow()

    init {
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(UI_PUBLISH_INTERVAL_MS)
                publish()
            }
        }
        scope.launch(Dispatchers.IO) {
            prune()
            var sincePrune = 0L
            while (isActive) {
                delay(PERSIST_INTERVAL_MS)
                flush()
                sincePrune += PERSIST_INTERVAL_MS
                if (sincePrune >= PRUNE_INTERVAL_MS) {
                    prune()
                    sincePrune = 0
                }
            }
        }
    }

    fun onAdvertisement(ad: Advertisement) {
        val s = settings.value
        val now = ad.timestamp
        var isNew = false
        synchronized(lock) {
            val rec = records[ad.address] ?: Record(ad).also {
                records[ad.address] = it
                sessionAddresses += ad.address
                isNew = true
            }
            if (!isNew) {
                // Coming back after going inactive: start the filter fresh rather than dragging old values.
                if (now - rec.lastSeen > s.activeTimeoutSec * 1000L) rec.filter.reset()
                rec.merged = merge(rec.merged, ad)
            }
            val filtered = rec.filter.add(ad.rssi, now, s.medianWindow, s.smoothing.toDouble())
            rec.lastSeen = now
            rec.sessionCount++

            val lastSample = rec.history.lastOrNull()
            if (lastSample == null || now - lastSample.timestamp >= HISTORY_SPACING_MS) {
                rec.history.addLast(RssiSample(now, ad.rssi, filtered))
                while (rec.history.size > HISTORY_CAPACITY) rec.history.removeFirst()
            }
            if (now - rec.lastObservationAt >= OBSERVATION_SPACING_MS) {
                rec.pendingObservations += ObservationEntity(address = ad.address, timestamp = now, rssi = ad.rssi)
                rec.lastObservationAt = now
            }
            rec.persistDirty = true
        }
        _raw.tryEmit(RawReading(ad.address, ad.rssi, now))
        if (isNew) scope.launch(Dispatchers.IO) { loadBase(ad.address) }
    }

    /** In-memory snapshot (active or inactive); null if never heard or already evicted. */
    fun snapshot(address: String): BleDevice? {
        val now = clock()
        val timeoutMs = settings.value.activeTimeoutSec * 1000L
        return synchronized(lock) { records[address]?.toDevice(now, timeoutMs) }
    }

    fun heardThisSession(address: String): Boolean = synchronized(lock) { address in sessionAddresses }

    /** Inactive devices still held in memory. */
    fun inactiveSnapshots(): List<BleDevice> {
        val now = clock()
        val timeoutMs = settings.value.activeTimeoutSec * 1000L
        return synchronized(lock) {
            records.values.filter { now - it.lastSeen > timeoutMs }.map { it.toDevice(now, timeoutMs) }
        }
    }

    fun history(address: String): List<RssiSample> =
        synchronized(lock) { records[address]?.history?.toList() ?: emptyList() }

    suspend fun clearAll() {
        synchronized(lock) {
            records.clear()
            sessionAddresses.clear()
        }
        dao.clearObservations()
        dao.clearDevices()
        publish()
    }

    private fun publish() {
        val now = clock()
        val timeoutMs = settings.value.activeTimeoutSec * 1000L
        val list = synchronized(lock) {
            records.values.filter { now - it.lastSeen <= timeoutMs }.map { it.toDevice(now, timeoutMs) }
        }
        _devices.value = list.sortedByDescending { it.filteredRssi }
    }

    /** Pulls first-seen and observation count from earlier sessions so totals are cumulative. */
    private suspend fun loadBase(address: String) {
        val stored = try {
            dao.getDevice(address)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load stored device", e)
            null
        }
        synchronized(lock) {
            val rec = records[address] ?: return
            rec.baseLoaded = true
            if (stored != null) {
                rec.firstSeen = minOf(rec.firstSeen, stored.firstSeen)
                rec.baseCount = stored.observationCount
                rec.seenBefore = true
            }
        }
    }

    private suspend fun flush() {
        val now = clock()
        val timeoutMs = settings.value.activeTimeoutSec * 1000L
        val entities = ArrayList<DeviceEntity>()
        val observations = ArrayList<ObservationEntity>()
        synchronized(lock) {
            val it = records.values.iterator()
            while (it.hasNext()) {
                val rec = it.next()
                if (rec.baseLoaded && rec.persistDirty) {
                    entities += rec.toDevice(now, timeoutMs).toEntity()
                    rec.persistDirty = false
                }
                if (rec.pendingObservations.isNotEmpty()) {
                    observations += rec.pendingObservations
                    rec.pendingObservations.clear()
                }
                // Bound memory: drop long-silent devices once persisted (they stay "inactive" via the DB).
                if (rec.baseLoaded && !rec.persistDirty && now - rec.lastSeen > maxOf(EVICT_AFTER_MS, timeoutMs)) {
                    it.remove()
                }
            }
        }
        try {
            if (entities.isNotEmpty()) dao.upsertDevices(entities)
            if (observations.isNotEmpty()) dao.insertObservations(observations)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist ${entities.size} devices", e)
        }
    }

    private suspend fun prune() {
        val cutoff = clock() - settings.value.retentionHours * 3_600_000L
        try {
            dao.pruneObservations(cutoff)
            dao.pruneDevices(cutoff)
        } catch (e: Exception) {
            Log.w(TAG, "Prune failed", e)
        }
    }

    private fun Record.toDevice(now: Long, timeoutMs: Long): BleDevice {
        val ad = merged
        return BleDevice(
            address = ad.address,
            addressType = AddressType.classify(ad.address, ad.reportedAddressType),
            advertisedName = ad.advertisedName,
            systemName = ad.systemName,
            rssi = ad.rssi,
            filteredRssi = filter.value ?: ad.rssi.toDouble(),
            rssiStdDev = filter.stdDev(),
            windowSampleCount = filter.count,
            txPowerLevel = ad.txPowerLevel,
            manufacturerData = ad.manufacturerData,
            serviceUuids = ad.serviceUuids,
            serviceData = ad.serviceData,
            solicitationUuids = ad.solicitationUuids,
            advertiseFlags = ad.advertiseFlags,
            rawAdvertisementHex = ad.rawAdvertisementHex,
            connectable = ad.connectable,
            legacy = ad.legacy,
            primaryPhy = ad.primaryPhy,
            secondaryPhy = ad.secondaryPhy,
            advertisingSid = ad.advertisingSid,
            periodicAdvertisingInterval = ad.periodicAdvertisingInterval,
            deviceType = ad.deviceType,
            firstSeen = firstSeen,
            lastSeen = lastSeen,
            observationCount = baseCount + sessionCount,
            presence = if (now - lastSeen <= timeoutMs) Presence.ACTIVE else Presence.INACTIVE,
            seenInEarlierSession = seenBefore,
        )
    }

    companion object {
        private const val TAG = "DeviceTracker"
        const val UI_PUBLISH_INTERVAL_MS = 400L
        const val PERSIST_INTERVAL_MS = 5_000L
        const val PRUNE_INTERVAL_MS = 10 * 60_000L
        const val EVICT_AFTER_MS = 10 * 60_000L
        const val HISTORY_SPACING_MS = 500L
        const val HISTORY_CAPACITY = 360
        const val OBSERVATION_SPACING_MS = 1_000L

        /**
         * Advertisements and scan responses carry different fields, so a packet without a name
         * must not erase the name learned from a previous packet.
         */
        fun merge(old: Advertisement, new: Advertisement): Advertisement = new.copy(
            reportedAddressType = new.reportedAddressType ?: old.reportedAddressType,
            advertisedName = new.advertisedName ?: old.advertisedName,
            systemName = new.systemName ?: old.systemName,
            txPowerLevel = new.txPowerLevel ?: old.txPowerLevel,
            manufacturerData = new.manufacturerData.ifEmpty { old.manufacturerData },
            serviceUuids = new.serviceUuids.ifEmpty { old.serviceUuids },
            serviceData = new.serviceData.ifEmpty { old.serviceData },
            solicitationUuids = new.solicitationUuids.ifEmpty { old.solicitationUuids },
            advertiseFlags = new.advertiseFlags ?: old.advertiseFlags,
            rawAdvertisementHex = new.rawAdvertisementHex ?: old.rawAdvertisementHex,
            deviceType = new.deviceType ?: old.deviceType,
        )
    }
}

/**
 * Two-stage RSSI filter: a rolling median rejects single-packet spikes (multipath, body
 * blocking), then an EMA smooths what remains. Samples older than [MAX_AGE_MS] leave the window
 * so slow advertisers don't keep stale readings.
 */
class RssiFilter {
    private val window = ArrayDeque<Pair<Long, Int>>()

    var value: Double? = null
        private set

    val count: Int get() = window.size

    fun add(rssi: Int, timestamp: Long, windowSize: Int, alpha: Double): Double {
        window.addLast(timestamp to rssi)
        while (window.size > windowSize.coerceAtLeast(1)) window.removeFirst()
        while (window.size > 1 && timestamp - window.first().first > MAX_AGE_MS) window.removeFirst()
        val median = SignalMath.median(window.map { it.second })
        val next = SignalMath.ema(value, median, alpha)
        value = next
        return next
    }

    fun stdDev(): Double? = SignalMath.stdDev(window.map { it.second })

    fun reset() {
        window.clear()
        value = null
    }

    companion object {
        const val MAX_AGE_MS = 15_000L
    }
}
