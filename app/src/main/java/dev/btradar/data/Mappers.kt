package dev.btradar.data

import dev.btradar.data.db.CalibrationPointEntity
import dev.btradar.data.db.DeviceEntity
import dev.btradar.domain.CalibrationPoint
import dev.btradar.domain.AddressType
import dev.btradar.domain.BleDevice
import dev.btradar.domain.ManufacturerEntry
import dev.btradar.domain.Presence
import dev.btradar.domain.ServiceDataEntry

/**
 * Compact text encodings for list columns. UUIDs and hex never contain ';' or '=', so no escaping
 * is required.
 */
internal object Codec {
    fun encodeManufacturer(list: List<ManufacturerEntry>) =
        list.joinToString(";") { "${it.companyId}=${it.dataHex}" }

    fun decodeManufacturer(s: String): List<ManufacturerEntry> = s.split(';').mapNotNull { part ->
        val (id, hex) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        id.toIntOrNull()?.let { ManufacturerEntry(it, hex) }
    }

    fun encodeServiceData(list: List<ServiceDataEntry>) = list.joinToString(";") { "${it.uuid}=${it.dataHex}" }

    fun decodeServiceData(s: String): List<ServiceDataEntry> = s.split(';').mapNotNull { part ->
        val (uuid, hex) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        ServiceDataEntry(uuid, hex)
    }

    fun encodeList(list: List<String>) = list.joinToString(";")
    fun decodeList(s: String): List<String> = s.split(';').filter { it.isNotEmpty() }
}

internal fun BleDevice.toEntity() = DeviceEntity(
    address = address,
    addressType = addressType.name,
    advertisedName = advertisedName,
    systemName = systemName,
    lastRssi = rssi,
    smoothedRssi = filteredRssi,
    txPowerLevel = txPowerLevel,
    manufacturerData = Codec.encodeManufacturer(manufacturerData),
    serviceUuids = Codec.encodeList(serviceUuids),
    serviceData = Codec.encodeServiceData(serviceData),
    solicitationUuids = Codec.encodeList(solicitationUuids),
    advertiseFlags = advertiseFlags,
    rawAdvertisementHex = rawAdvertisementHex,
    connectable = connectable,
    legacy = legacy,
    primaryPhy = primaryPhy,
    secondaryPhy = secondaryPhy,
    advertisingSid = advertisingSid,
    periodicAdvertisingInterval = periodicAdvertisingInterval,
    deviceType = deviceType,
    firstSeen = firstSeen,
    lastSeen = lastSeen,
    observationCount = observationCount,
)

internal fun DeviceEntity.toDomain(presence: Presence = Presence.PREVIOUS) = BleDevice(
    address = address,
    addressType = runCatching { AddressType.valueOf(addressType) }.getOrDefault(AddressType.UNKNOWN),
    advertisedName = advertisedName,
    systemName = systemName,
    rssi = lastRssi,
    filteredRssi = smoothedRssi,
    rssiStdDev = null,
    windowSampleCount = 0,
    txPowerLevel = txPowerLevel,
    manufacturerData = Codec.decodeManufacturer(manufacturerData),
    serviceUuids = Codec.decodeList(serviceUuids),
    serviceData = Codec.decodeServiceData(serviceData),
    solicitationUuids = Codec.decodeList(solicitationUuids),
    advertiseFlags = advertiseFlags,
    rawAdvertisementHex = rawAdvertisementHex,
    connectable = connectable,
    legacy = legacy,
    primaryPhy = primaryPhy,
    secondaryPhy = secondaryPhy,
    advertisingSid = advertisingSid,
    periodicAdvertisingInterval = periodicAdvertisingInterval,
    deviceType = deviceType,
    firstSeen = firstSeen,
    lastSeen = lastSeen,
    observationCount = observationCount,
    presence = presence,
    seenInEarlierSession = true,
)

internal fun CalibrationPointEntity.toDomain() =
    CalibrationPoint(id, address, deviceName, distanceMeters, medianRssi, stdDev, sampleCount, timestamp)
