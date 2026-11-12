package dev.btradar.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanResult
import android.os.Build
import dev.btradar.domain.AddressType
import dev.btradar.domain.Advertisement
import dev.btradar.domain.AdvertisementDecoder
import dev.btradar.domain.ManufacturerEntry
import dev.btradar.domain.ServiceDataEntry

/** Converts an Android [ScanResult] into a plain [Advertisement]. Missing fields stay null. */
object AdvertisementParser {

    @SuppressLint("MissingPermission")
    fun parse(result: ScanResult, connectGranted: Boolean, now: Long = System.currentTimeMillis()): Advertisement {
        val device = result.device
        val record = result.scanRecord

        val manufacturer = buildList {
            val sparse = record?.manufacturerSpecificData ?: return@buildList
            for (i in 0 until sparse.size()) {
                add(ManufacturerEntry(sparse.keyAt(i), AdvertisementDecoder.toHex(sparse.valueAt(i) ?: ByteArray(0))))
            }
        }
        val serviceData = record?.serviceData?.map { (uuid, bytes) ->
            ServiceDataEntry(uuid.uuid.toString(), AdvertisementDecoder.toHex(bytes ?: ByteArray(0)))
        }.orEmpty()
        val solicitation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            record?.serviceSolicitationUuids?.map { it.uuid.toString() }.orEmpty()
        } else {
            emptyList()
        }
        val raw = record?.bytes?.let { bytes ->
            bytes.copyOf(AdvertisementDecoder.significantLength(bytes)).takeIf { it.isNotEmpty() }
        }

        // The cached system name and device type need BLUETOOTH_CONNECT on Android 12+.
        val systemName = if (connectGranted) runCatching { device.name }.getOrNull() else null
        val deviceType = if (connectGranted) {
            runCatching { device.type }.getOrNull()?.takeIf { it != BluetoothDevice.DEVICE_TYPE_UNKNOWN }
        } else {
            null
        }

        val txPower = record?.txPowerLevel?.takeIf { it != Int.MIN_VALUE }
            ?: result.txPower.takeIf { it != ScanResult.TX_POWER_NOT_PRESENT }

        return Advertisement(
            address = device.address,
            reportedAddressType = reportedAddressType(device),
            advertisedName = record?.deviceName?.takeIf { it.isNotBlank() },
            systemName = systemName?.takeIf { it.isNotBlank() },
            rssi = result.rssi,
            timestamp = now,
            txPowerLevel = txPower,
            manufacturerData = manufacturer,
            serviceUuids = record?.serviceUuids?.map { it.uuid.toString() }.orEmpty(),
            serviceData = serviceData,
            solicitationUuids = solicitation,
            advertiseFlags = record?.advertiseFlags?.takeIf { it >= 0 },
            rawAdvertisementHex = raw?.let(AdvertisementDecoder::toHex),
            connectable = result.isConnectable,
            legacy = result.isLegacy,
            primaryPhy = result.primaryPhy.takeIf { it != ScanResult.PHY_UNUSED },
            secondaryPhy = result.secondaryPhy.takeIf { it != ScanResult.PHY_UNUSED },
            advertisingSid = result.advertisingSid.takeIf { it != ScanResult.SID_NOT_PRESENT },
            periodicAdvertisingInterval = result.periodicAdvertisingInterval.takeIf { it != 0 },
            deviceType = deviceType,
        )
    }

    /**
     * BluetoothDevice.getAddressType() only exists from API 35, and this app compiles against 34,
     * so it is looked up reflectively. Returns null when the OS does not report it.
     */
    private val getAddressType by lazy {
        if (Build.VERSION.SDK_INT >= 35) {
            runCatching { BluetoothDevice::class.java.getMethod("getAddressType") }.getOrNull()
        } else {
            null
        }
    }

    private fun reportedAddressType(device: BluetoothDevice): Int? {
        val type = runCatching { getAddressType?.invoke(device) as? Int }.getOrNull() ?: return null
        return type.takeIf { it == AddressType.REPORTED_PUBLIC || it == AddressType.REPORTED_RANDOM }
    }
}
