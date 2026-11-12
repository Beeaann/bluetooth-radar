package dev.btradar

import dev.btradar.data.Codec
import dev.btradar.data.DeviceTracker
import dev.btradar.data.RssiFilter
import dev.btradar.domain.AddressType
import dev.btradar.domain.Advertisement
import dev.btradar.domain.AdvertisementDecoder
import dev.btradar.domain.BleDevice
import dev.btradar.domain.Calibration
import dev.btradar.domain.CalibrationPoint
import dev.btradar.domain.CalibrationQuality
import dev.btradar.domain.Confidence
import dev.btradar.domain.DistanceModel
import dev.btradar.domain.ManufacturerEntry
import dev.btradar.domain.PhoneCalibration
import dev.btradar.domain.Presence
import dev.btradar.domain.Proximity
import dev.btradar.domain.ReferenceSource
import dev.btradar.domain.RssiSample
import dev.btradar.domain.ServiceDataEntry
import dev.btradar.domain.SignalMath
import dev.btradar.domain.SignalStats
import dev.btradar.domain.SignalTrend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun device(
    filteredRssi: Double = -60.0,
    std: Double? = 1.5,
    window: Int = 9,
    observations: Long = 100,
    presence: Presence = Presence.ACTIVE,
    txPower: Int? = null,
    mfr: List<ManufacturerEntry> = emptyList(),
    address: String = "AA:BB:CC:DD:EE:FF",
) = BleDevice(
    address = address, addressType = AddressType.UNKNOWN, advertisedName = null, systemName = null,
    rssi = filteredRssi.toInt(), filteredRssi = filteredRssi, rssiStdDev = std, windowSampleCount = window,
    txPowerLevel = txPower, manufacturerData = mfr, serviceUuids = emptyList(), serviceData = emptyList(),
    solicitationUuids = emptyList(), advertiseFlags = null, rawAdvertisementHex = null, connectable = null,
    legacy = null, primaryPhy = null, secondaryPhy = null, advertisingSid = null, periodicAdvertisingInterval = null,
    deviceType = null, firstSeen = 0, lastSeen = 0, observationCount = observations, presence = presence,
)

private fun point(d: Double, rssi: Double, std: Double = 1.5, address: String = "AA:BB:CC:DD:EE:FF") =
    CalibrationPoint(0, address, null, d, rssi, std, 60, 0)

class SignalMathTest {
    @Test fun emaStartsAtFirstValueAndConverges() {
        var v: Double? = SignalMath.ema(null, -80.0, 0.3)
        assertEquals(-80.0, v!!, 0.0)
        repeat(60) { v = SignalMath.ema(v, -50.0, 0.3) }
        assertEquals(-50.0, v!!, 0.01)
    }

    @Test fun medianAndStdDev() {
        assertEquals(-60.0, SignalMath.median(listOf(-60, -90, -58)), 0.0)
        assertEquals(-59.0, SignalMath.median(listOf(-60, -58)), 0.0)
        assertNull(SignalMath.stdDev(listOf(-60)))
        assertEquals(1.0, SignalMath.stdDev(listOf(-61, -60, -59))!!, 1e-9)
    }

    @Test fun pathLossModelAndInverse() {
        assertEquals(1.0, SignalMath.distanceMeters(-59.0, -59.0, 2.0), 1e-9)
        assertEquals(10.0, SignalMath.distanceMeters(-79.0, -59.0, 2.0), 1e-9)
        assertEquals(-79.0, SignalMath.rssiAtDistance(10.0, -59.0, 2.0), 1e-9)
    }

    @Test fun slope() {
        val pts = (0..10).map { it * 1000L to -80.0 + it }
        assertEquals(1.0, SignalMath.slopePerSecond(pts)!!, 1e-9)
        assertNull(SignalMath.slopePerSecond(pts.take(3)))
    }

    @Test fun proximityBuckets() {
        assertEquals(Proximity.IMMEDIATE, Proximity.fromRssi(-40.0))
        assertEquals(Proximity.NEAR, Proximity.fromRssi(-60.0))
        assertEquals(Proximity.MEDIUM, Proximity.fromRssi(-75.0))
        assertEquals(Proximity.FAR, Proximity.fromRssi(-85.0))
        assertEquals(Proximity.EDGE, Proximity.fromRssi(-99.0))
    }
}

class RssiFilterTest {
    @Test fun medianRejectsSingleSpike() {
        val f = RssiFilter()
        listOf(-60, -60, -60, -60, -30).forEachIndexed { i, r -> f.add(r, i * 100L, 9, 1.0) }
        // alpha = 1 exposes the raw median: one -30 spike among five readings is ignored.
        assertEquals(-60.0, f.value!!, 0.0)
        assertEquals(5, f.count)
    }

    @Test fun windowIsBoundedAndAgesOut() {
        val f = RssiFilter()
        repeat(20) { f.add(-70, it * 100L, 5, 0.5) }
        assertEquals(5, f.count)
        f.add(-50, 100_000L, 5, 1.0)
        assertEquals(1, f.count) // older samples exceeded MAX_AGE_MS
        assertEquals(-50.0, f.value!!, 0.0)
    }
}

class CalibrationTest {
    @Test fun fitsExactModel() {
        val pts = Calibration.STANDARD_DISTANCES.map { point(it, SignalMath.rssiAtDistance(it, -62.0, 2.2)) }
        val fit = Calibration.fit(pts, 2.5)!!
        assertEquals(-62.0, fit.measuredPower, 1e-6)
        assertEquals(2.2, fit.pathLossExponent, 1e-6)
        assertTrue(fit.exponentFitted)
        assertEquals(CalibrationQuality.GOOD, fit.quality)
    }

    @Test fun singleDistanceKeepsFallbackExponent() {
        val fit = Calibration.fit(listOf(point(2.0, -68.0)), 2.5)!!
        assertFalse(fit.exponentFitted)
        assertEquals(2.5, fit.pathLossExponent, 0.0)
        // A = rssi + 10 n log10(d)
        assertEquals(-68.0 + 25 * kotlin.math.log10(2.0), fit.measuredPower, 1e-9)
        assertEquals(CalibrationQuality.FAIR, fit.quality)
    }

    @Test fun rejectsImplausibleSlope() {
        // Signal *rising* with distance: reflections, not physics.
        val fit = Calibration.fit(listOf(point(1.0, -70.0), point(5.0, -60.0)), 2.5)!!
        assertFalse(fit.exponentFitted)
        assertEquals(2.5, fit.pathLossExponent, 0.0)
        assertEquals(CalibrationQuality.POOR, fit.quality)
        assertTrue(fit.notes.isNotEmpty())
    }

    @Test fun phoneCalibrationUsesOffsetWhenReferenceAdvertisesPower() {
        val fit = Calibration.fit(listOf(point(1.0, -65.0), point(4.0, -77.0)), 2.5)!!
        val phone = Calibration.phoneCalibrationFrom(fit, advertisedReferenceAt1m = -59.0, current = PhoneCalibration(), referenceLabel = "ref")
        assertEquals(fit.measuredPower - -59.0, phone.receiverOffsetDb, 1e-9)
        assertEquals(fit.pathLossExponent, phone.pathLossExponent, 1e-9)
        assertEquals(PhoneCalibration().defaultMeasuredPower, phone.defaultMeasuredPower, 0.0)

        val noAdv = Calibration.phoneCalibrationFrom(fit, null, PhoneCalibration(), "ref")
        assertEquals(fit.measuredPower, noAdv.defaultMeasuredPower, 1e-9)
        assertEquals(0.0, noAdv.receiverOffsetDb, 0.0)
    }
}

class DistanceModelTest {
    @Test fun referencePrecedence() {
        val m = DistanceModel(PhoneCalibration(receiverOffsetDb = -3.0))
        assertEquals(ReferenceSource.PHONE_DEFAULT, m.referenceFor(device()).source)
        val tx = m.referenceFor(device(txPower = 4))
        assertEquals(ReferenceSource.ADVERTISED_TX_POWER, tx.source)
        assertEquals(4 - 41.0 - 3.0, tx.measuredPower, 1e-9)
        val ibeacon = ManufacturerEntry(0x004C, "0215" + "e2c56db5dffb48d2b060d0f5a71096e0" + "0001" + "0002" + "c5")
        assertEquals(ReferenceSource.BEACON_MEASURED_POWER, m.referenceFor(device(txPower = 4, mfr = listOf(ibeacon))).source)

        val fit = Calibration.fit(Calibration.STANDARD_DISTANCES.map { point(it, SignalMath.rssiAtDistance(it, -62.0, 2.2)) }, 2.5)!!
        val calibrated = DistanceModel(PhoneCalibration(), mapOf("AA:BB:CC:DD:EE:FF" to fit))
        val ref = calibrated.referenceFor(device(txPower = 4))
        assertEquals(ReferenceSource.DEVICE_CALIBRATION, ref.source)
        assertEquals(-62.0, ref.measuredPower, 1e-6)
    }

    @Test fun calibratedStableSignalIsHighConfidenceWithCentralValue() {
        val fit = Calibration.fit(Calibration.STANDARD_DISTANCES.map { point(it, SignalMath.rssiAtDistance(it, -62.0, 2.2)) }, 2.5)!!
        val m = DistanceModel(PhoneCalibration(), mapOf("AA:BB:CC:DD:EE:FF" to fit))
        val rssi = SignalMath.rssiAtDistance(2.0, -62.0, 2.2)
        val e = m.estimate(device(filteredRssi = rssi, std = 1.0))
        assertEquals(Confidence.HIGH, e.confidence)
        assertEquals(2.0, e.meters!!, 1e-6)
        assertTrue(e.lowMeters!! < 2.0 && e.highMeters!! > 2.0)
        assertTrue(e.summary, e.summary.startsWith("≈"))
    }

    @Test fun uncalibratedNoisySignalShowsRangeNotNumber() {
        val e = DistanceModel().estimate(device(filteredRssi = -75.0, std = 5.0, observations = 10))
        assertTrue(e.confidence == Confidence.LOW || e.confidence == Confidence.MEDIUM)
        assertTrue(e.summary, e.summary.contains("–") && !e.summary.startsWith("≈"))
    }

    @Test fun insufficientSignalFallsBackToProximity() {
        val m = DistanceModel()
        val weak = m.estimate(device(filteredRssi = -99.0))
        assertEquals(Confidence.INSUFFICIENT, weak.confidence)
        assertNull(weak.meters)
        assertEquals(Proximity.EDGE.label, weak.summary)

        assertEquals(Confidence.INSUFFICIENT, m.estimate(device(window = 2)).confidence)
        assertEquals(Confidence.INSUFFICIENT, m.estimate(device(presence = Presence.INACTIVE)).confidence)
    }

    @Test fun rangeWidensWithInstability() {
        val m = DistanceModel()
        val stable = m.estimate(device(filteredRssi = -65.0, std = 1.0))
        val noisy = m.estimate(device(filteredRssi = -65.0, std = 8.0))
        assertNotNull(stable.meters)
        assertTrue(noisy.highMeters!! / noisy.lowMeters!! > stable.highMeters!! / stable.lowMeters!!)
    }

    @Test fun trend() {
        val rising = (0..20).map { RssiSample(it * 1000L, -80 + it, -80.0 + it) }
        assertEquals(SignalTrend.STRENGTHENING, SignalStats.trend(rising, 20_000))
        val flat = (0..20).map { RssiSample(it * 1000L, -70, -70.0) }
        assertEquals(SignalTrend.STEADY, SignalStats.trend(flat, 20_000))
        assertEquals(SignalTrend.UNKNOWN, SignalStats.trend(flat.take(2), 20_000))
    }
}

class AddressTypeTest {
    @Test fun classifiesRandomSubtypesFromTopBits() {
        assertEquals(AddressType.RANDOM_STATIC, AddressType.classify("C0:11:22:33:44:55", AddressType.REPORTED_RANDOM))
        assertEquals(AddressType.RANDOM_RESOLVABLE, AddressType.classify("4A:11:22:33:44:55", AddressType.REPORTED_RANDOM))
        assertEquals(AddressType.RANDOM_NON_RESOLVABLE, AddressType.classify("12:11:22:33:44:55", AddressType.REPORTED_RANDOM))
        assertEquals(AddressType.RANDOM_RESERVED, AddressType.classify("80:11:22:33:44:55", AddressType.REPORTED_RANDOM))
    }

    @Test fun doesNotGuessWhenOsDoesNotReport() {
        assertEquals(AddressType.UNKNOWN, AddressType.classify("4A:11:22:33:44:55", null))
        assertEquals(AddressType.PUBLIC, AddressType.classify("4A:11:22:33:44:55", AddressType.REPORTED_PUBLIC))
    }
}

class AdvertisementDecoderTest {
    private val iBeaconHex = "0215" + "e2c56db5dffb48d2b060d0f5a71096e0" + "0001" + "0002" + "c5"

    @Test fun hexRoundTrip() {
        val bytes = byteArrayOf(0x00, 0x7F, 0x80.toByte(), 0xFF.toByte())
        assertEquals("007f80ff", AdvertisementDecoder.toHex(bytes))
        assertTrue(bytes.contentEquals(AdvertisementDecoder.fromHex("007f80ff")))
    }

    @Test fun parsesAdStructuresAndStopsAtPadding() {
        val raw = AdvertisementDecoder.fromHex("020106" + "03094869" + "00000000")
        val s = AdvertisementDecoder.parseAdStructures(raw)
        assertEquals(2, s.size)
        assertEquals("Complete Local Name", s[1].typeName)
        assertEquals(7, AdvertisementDecoder.significantLength(raw))
        assertEquals(1, AdvertisementDecoder.parseAdStructures(AdvertisementDecoder.fromHex("020106" + "0509")).size)
    }

    @Test fun decodesIBeacon() {
        val b = AdvertisementDecoder.decodeIBeacon(ManufacturerEntry(0x004C, iBeaconHex))!!
        assertEquals("E2C56DB5-DFFB-48D2-B060-D0F5A71096E0", b.uuid)
        assertEquals(1, b.major)
        assertEquals(2, b.minor)
        assertEquals(-59, b.measuredPower)
        assertNull(AdvertisementDecoder.decodeIBeacon(ManufacturerEntry(0x0075, iBeaconHex)))
    }

    @Test fun decodesAppleTlvsAndEddystone() {
        assertEquals(
            listOf("Nearby Info", "Handoff"),
            AdvertisementDecoder.decodeAppleContinuity(ManufacturerEntry(0x004C, "1005011c00aabb" + "0c0100")),
        )
        val text = AdvertisementDecoder.decodeEddystone(ServiceDataEntry("0000feaa-0000-1000-8000-00805f9b34fb", "10eb01" + "616263" + "00"))!!
        assertTrue(text, text.contains("https://www.abc.com/"))
    }

    @Test fun uuidsAndFlags() {
        assertEquals("0x180F", AdvertisementDecoder.formatUuid("0000180F-0000-1000-8000-00805F9B34FB"))
        assertNull(AdvertisementDecoder.shortUuid("6e400001-b5a3-f393-e0a9-e50e24dcca9e"))
        assertEquals(listOf("LE General Discoverable", "BR/EDR Not Supported"), AdvertisementDecoder.decodeFlags(0x06))
    }
}

class TrackerMergeAndCodecTest {
    private fun ad(name: String?, mfr: List<ManufacturerEntry>, rssi: Int) = Advertisement(
        address = "AA:BB:CC:DD:EE:FF", reportedAddressType = null, advertisedName = name, systemName = null,
        rssi = rssi, timestamp = 0, txPowerLevel = null, manufacturerData = mfr, serviceUuids = emptyList(),
        serviceData = emptyList(), solicitationUuids = emptyList(), advertiseFlags = null,
        rawAdvertisementHex = null, connectable = null, legacy = null, primaryPhy = null, secondaryPhy = null,
        advertisingSid = null, periodicAdvertisingInterval = null, deviceType = null,
    )

    @Test fun mergeKeepsNameFromEarlierPacket() {
        val merged = DeviceTracker.merge(ad("Sensor", emptyList(), -60), ad(null, listOf(ManufacturerEntry(0x59, "01")), -70))
        assertEquals("Sensor", merged.advertisedName)
        assertEquals(-70, merged.rssi)
        assertEquals(1, merged.manufacturerData.size)
    }

    @Test fun codecRoundTrip() {
        val m = listOf(ManufacturerEntry(76, "0215ab"), ManufacturerEntry(89, ""))
        assertEquals(m, Codec.decodeManufacturer(Codec.encodeManufacturer(m)))
        val sd = listOf(ServiceDataEntry("0000feaa-0000-1000-8000-00805f9b34fb", "10eb"))
        assertEquals(sd, Codec.decodeServiceData(Codec.encodeServiceData(sd)))
        assertEquals(emptyList<String>(), Codec.decodeList(""))
    }
}
