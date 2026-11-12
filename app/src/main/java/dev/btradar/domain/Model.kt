package dev.btradar.domain

/** One manufacturer-specific data block (AD type 0xFF), keyed by Bluetooth SIG company identifier. */
data class ManufacturerEntry(val companyId: Int, val dataHex: String)

/** One service data block (AD types 0x16 / 0x20 / 0x21). */
data class ServiceDataEntry(val uuid: String, val dataHex: String)

/** A single RSSI reading plus the filtered (median + EMA) value at that moment. */
data class RssiSample(val timestamp: Long, val rssi: Int, val filtered: Double)

/**
 * A single parsed advertisement, free of Android types so it can be tested and persisted.
 * Every nullable field means "not present in this advertisement / not reported by the OS".
 */
data class Advertisement(
    val address: String,
    val reportedAddressType: Int?,
    val advertisedName: String?,
    val systemName: String?,
    val rssi: Int,
    val timestamp: Long,
    val txPowerLevel: Int?,
    val manufacturerData: List<ManufacturerEntry>,
    val serviceUuids: List<String>,
    val serviceData: List<ServiceDataEntry>,
    val solicitationUuids: List<String>,
    val advertiseFlags: Int?,
    val rawAdvertisementHex: String?,
    val connectable: Boolean?,
    val legacy: Boolean?,
    val primaryPhy: Int?,
    val secondaryPhy: Int?,
    val advertisingSid: Int?,
    val periodicAdvertisingInterval: Int?,
    val deviceType: Int?,
)

/** Where a device stands relative to the current session. */
enum class Presence(val label: String) {
    /** Heard within the active timeout. */
    ACTIVE("Active"),
    /** Heard earlier this session, silent for longer than the active timeout. */
    INACTIVE("Inactive"),
    /** Only known from an earlier session; not heard since the app started. */
    PREVIOUS("Previously detected"),
}

/**
 * Everything we know about one advertiser address. Devices are never merged across addresses:
 * BLE offers no reliable way to link two random addresses without bonding, and merging on
 * look-alike payloads would combine unrelated devices (e.g. every iPhone looks similar).
 */
data class BleDevice(
    val address: String,
    val addressType: AddressType,
    val advertisedName: String?,
    val systemName: String?,
    /** Latest raw reading. */
    val rssi: Int,
    /** Rolling-median then EMA filtered RSSI. */
    val filteredRssi: Double,
    /** Standard deviation of raw RSSI in the current filter window; null if unknown. */
    val rssiStdDev: Double?,
    /** Raw samples currently in the filter window. 0 for stored-only devices. */
    val windowSampleCount: Int,
    val txPowerLevel: Int?,
    val manufacturerData: List<ManufacturerEntry>,
    val serviceUuids: List<String>,
    val serviceData: List<ServiceDataEntry>,
    val solicitationUuids: List<String>,
    val advertiseFlags: Int?,
    val rawAdvertisementHex: String?,
    val connectable: Boolean?,
    val legacy: Boolean?,
    val primaryPhy: Int?,
    val secondaryPhy: Int?,
    val advertisingSid: Int?,
    val periodicAdvertisingInterval: Int?,
    val deviceType: Int?,
    val firstSeen: Long,
    val lastSeen: Long,
    val observationCount: Long,
    val presence: Presence,
    /** True when this address had been stored before the current session started. */
    val seenInEarlierSession: Boolean = false,
) {
    val name: String?
        get() = advertisedName?.takeIf { it.isNotBlank() } ?: systemName?.takeIf { it.isNotBlank() }

    val displayName: String get() = name ?: "Unknown Device"

    val proximity: Proximity get() = Proximity.fromRssi(filteredRssi)

    /** iBeacon "measured power" (calibrated RSSI at 1 m by the beacon's maker), if advertised. */
    val beaconMeasuredPower: Int?
        get() = manufacturerData.firstNotNullOfOrNull { AdvertisementDecoder.decodeIBeacon(it)?.measuredPower }

    /** First heard during this session within the last [windowMs]. */
    fun isNew(now: Long, windowMs: Long = 60_000): Boolean =
        presence == Presence.ACTIVE && !seenInEarlierSession && now - firstSeen <= windowMs
}

/** Coarse, calibration-free signal buckets. Always available, even when distance is not. */
enum class Proximity(val label: String, val minRssi: Double) {
    IMMEDIATE("Immediate", -55.0),
    NEAR("Near", -67.0),
    MEDIUM("Medium", -80.0),
    FAR("Far", -90.0),
    EDGE("Edge of range", Double.NEGATIVE_INFINITY);

    companion object {
        fun fromRssi(rssi: Double): Proximity = entries.first { rssi >= it.minRssi }
    }
}
