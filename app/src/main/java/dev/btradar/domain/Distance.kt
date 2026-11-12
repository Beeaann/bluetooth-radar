package dev.btradar.domain

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

// =====================================================================================
// Calibration
// =====================================================================================

/** Median RSSI captured from one reference device held at a known distance. */
data class CalibrationPoint(
    val id: Long,
    val address: String,
    val deviceName: String?,
    val distanceMeters: Double,
    val medianRssi: Double,
    val stdDev: Double,
    val sampleCount: Int,
    val timestamp: Long,
)

enum class CalibrationQuality(val label: String) { POOR("Poor"), FAIR("Fair"), GOOD("Good") }

/** Log-distance model fitted to calibration points: rssi = A - 10 n log10(d). */
data class CalibrationFit(
    /** A: expected RSSI at 1 m. */
    val measuredPower: Double,
    /** n: path-loss exponent. */
    val pathLossExponent: Double,
    /** False when n could not be fitted (one distance only, or implausible slope). */
    val exponentFitted: Boolean,
    /** RMS residual of the fit, or capture spread for single-distance calibrations. */
    val rmsErrorDb: Double,
    val pointCount: Int,
    val distinctDistances: Int,
    val quality: CalibrationQuality,
    val notes: List<String>,
)

object Calibration {
    /** Indoors n is typically 1.6 (corridors) to ~4 (obstructed); outside this range a fit is suspect. */
    const val MIN_EXPONENT = 1.4
    const val MAX_EXPONENT = 6.0
    val STANDARD_DISTANCES = listOf(1.0, 2.0, 3.0, 5.0)

    fun fit(points: List<CalibrationPoint>, fallbackExponent: Double): CalibrationFit? {
        if (points.isEmpty()) return null
        val xs = points.map { -10.0 * log10(it.distanceMeters) }
        val ys = points.map { it.medianRssi }
        val distinct = points.map { it.distanceMeters }.distinct().size
        val notes = mutableListOf<String>()

        var n = fallbackExponent
        var fitted = false
        if (distinct >= 2) {
            val mx = xs.average()
            val my = ys.average()
            val varX = xs.sumOf { (it - mx) * (it - mx) }
            val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / varX
            if (slope in MIN_EXPONENT..MAX_EXPONENT) {
                n = slope
                fitted = true
            } else {
                notes += "Fitted exponent %.1f is physically implausible; kept n = %.1f. Re-record with a clear line of sight."
                    .format(slope, fallbackExponent)
            }
        } else {
            notes += "Record at least two different distances to calibrate the path-loss exponent."
        }

        val a = xs.indices.map { ys[it] - n * xs[it] }.average()
        val rms = if (points.size == 1) {
            points[0].stdDev
        } else {
            sqrt(xs.indices.map { val r = ys[it] - (a + n * xs[it]); r * r }.average())
        }
        val captureSpread = points.map { it.stdDev }.average()
        if (captureSpread > 5) notes += "Readings were unstable while capturing (σ ≈ %.1f dB).".format(captureSpread)

        val quality = when {
            distinct >= 2 && fitted && rms <= 3.0 && captureSpread <= 5.0 -> CalibrationQuality.GOOD
            (fitted && rms <= 5.0) || (distinct == 1 && captureSpread <= 4.0) -> CalibrationQuality.FAIR
            else -> CalibrationQuality.POOR
        }
        return CalibrationFit(a, n, fitted, rms, points.size, distinct, quality, notes)
    }

    /**
     * Turns a reference-device fit into phone-wide settings. The exponent n describes the
     * environment and transfers to every device. The 1 m power does not (each transmitter
     * differs), so:
     *  - if the reference advertises its own 1 m power, the difference becomes a receiver offset
     *    for this phone, which corrects every other device's advertised power;
     *  - otherwise the fitted A becomes the default for devices that advertise nothing.
     */
    fun phoneCalibrationFrom(
        fit: CalibrationFit,
        advertisedReferenceAt1m: Double?,
        current: PhoneCalibration,
        referenceLabel: String,
    ): PhoneCalibration {
        val n = if (fit.exponentFitted) fit.pathLossExponent else current.pathLossExponent
        val base = current.copy(
            pathLossExponent = n,
            calibratedFrom = referenceLabel,
            quality = fit.quality,
        )
        return if (advertisedReferenceAt1m != null) {
            base.copy(receiverOffsetDb = (fit.measuredPower - advertisedReferenceAt1m).coerceIn(-20.0, 20.0))
        } else {
            base.copy(defaultMeasuredPower = fit.measuredPower - current.receiverOffsetDb)
        }
    }
}

/** Phone-wide model parameters, set manually or derived from a reference device. */
data class PhoneCalibration(
    /** RSSI at 1 m assumed for devices that do not advertise their power (before offset). */
    val defaultMeasuredPower: Double = SignalMath.DEFAULT_MEASURED_POWER,
    /** Environment path-loss exponent: ~2 open space, 2.5–3.5 indoors. */
    val pathLossExponent: Double = 2.5,
    /** How much stronger (+) or weaker (−) this phone reports signals than a nominal receiver. */
    val receiverOffsetDb: Double = 0.0,
    /** Human description of the reference used, or null if set by hand / defaults. */
    val calibratedFrom: String? = null,
    val quality: CalibrationQuality? = null,
)

// =====================================================================================
// Estimation
// =====================================================================================

enum class ReferenceSource(val label: String) {
    DEVICE_CALIBRATION("Calibrated against this device"),
    BEACON_MEASURED_POWER("iBeacon measured power + phone offset"),
    ADVERTISED_TX_POWER("Advertised TX power − 41 dB + phone offset"),
    PHONE_DEFAULT("Phone default (device does not advertise its power)"),
}

enum class Confidence(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low"),
    INSUFFICIENT("Insufficient"),
}

data class DistanceEstimate(
    /** Central estimate; null when the signal is insufficient. */
    val meters: Double?,
    val lowMeters: Double?,
    val highMeters: Double?,
    val confidence: Confidence,
    /** Why the confidence is what it is, most important first. */
    val reasons: List<String>,
    val source: ReferenceSource,
    val measuredPower: Double,
    val pathLossExponent: Double,
    /** Combined 1-sigma uncertainty used for the range, in dB. */
    val uncertaintyDb: Double,
    val proximity: Proximity,
) {
    /**
     * Display text. Only high-confidence estimates get a single number (still marked "≈");
     * otherwise a range; with insufficient signal, proximity only.
     */
    val summary: String
        get() = when {
            confidence == Confidence.INSUFFICIENT || meters == null -> proximity.label
            confidence == Confidence.HIGH -> "≈${SignalMath.formatMeters(meters)} m"
            else -> SignalMath.formatRange(lowMeters!!, highMeters!!)
        }
}

class DistanceModel(
    val phone: PhoneCalibration = PhoneCalibration(),
    val deviceFits: Map<String, CalibrationFit> = emptyMap(),
    /** Below this filtered RSSI the curve is too flat for distance to mean anything. */
    val minUsableRssi: Double = -97.0,
) {
    data class Reference(val source: ReferenceSource, val measuredPower: Double, val exponent: Double, val sigmaDb: Double)

    fun referenceFor(device: BleDevice): Reference {
        val phoneBonus = when (phone.quality) {
            CalibrationQuality.GOOD -> 1.5
            CalibrationQuality.FAIR -> 0.75
            else -> 0.0
        }
        val n = phone.pathLossExponent
        val off = phone.receiverOffsetDb
        deviceFits[device.address]?.let { fit ->
            val penalty = when (fit.quality) {
                CalibrationQuality.GOOD -> 1.0
                CalibrationQuality.FAIR -> 2.0
                CalibrationQuality.POOR -> 3.5
            }
            return Reference(ReferenceSource.DEVICE_CALIBRATION, fit.measuredPower, fit.pathLossExponent, max(fit.rmsErrorDb, 2.0) + penalty)
        }
        device.beaconMeasuredPower?.takeIf { it in -120..0 }?.let {
            return Reference(ReferenceSource.BEACON_MEASURED_POWER, it + off, n, 4.5 - phoneBonus)
        }
        device.txPowerLevel?.takeIf { it in -100..20 }?.let {
            return Reference(ReferenceSource.ADVERTISED_TX_POWER, it - SignalMath.LOSS_0_TO_1_M + off, n, 6.0 - phoneBonus)
        }
        return Reference(ReferenceSource.PHONE_DEFAULT, phone.defaultMeasuredPower + off, n, 8.0 - phoneBonus)
    }

    /** Distance for an arbitrary RSSI using this device's reference (for history charts). */
    fun metersAt(rssi: Double, device: BleDevice): Double {
        val ref = referenceFor(device)
        return SignalMath.distanceMeters(rssi, ref.measuredPower, ref.exponent)
    }

    fun estimate(device: BleDevice): DistanceEstimate {
        val ref = referenceFor(device)
        val rssi = device.filteredRssi
        val count = device.windowSampleCount
        val std = device.rssiStdDev

        fun insufficient(reason: String) = DistanceEstimate(
            null, null, null, Confidence.INSUFFICIENT, listOf(reason), ref.source,
            ref.measuredPower, ref.exponent, Double.NaN, device.proximity,
        )

        if (device.presence != Presence.ACTIVE) return insufficient("Device is not currently being heard.")
        if (count < MIN_SAMPLES) return insufficient("Only $count recent reading(s); need at least $MIN_SAMPLES.")
        if (rssi < minUsableRssi) {
            return insufficient("Signal too weak (%.0f dBm) for a meaningful distance.".format(rssi))
        }

        // Measurement noise of the filtered value shrinks with more samples; model error does not.
        val sigmaMeasure = (std ?: 5.0) / sqrt(max(1.0, count / 3.0))
        val sigma = sqrt(sigmaMeasure * sigmaMeasure + ref.sigmaDb * ref.sigmaDb)
        val d = SignalMath.distanceMeters(rssi, ref.measuredPower, ref.exponent)
        val factor = 10.0.pow(sigma / (10.0 * ref.exponent))
        val low = d / factor
        val high = d * factor

        val reasons = mutableListOf<String>()
        var score = 0
        when {
            std == null -> reasons += "Signal stability unknown."
            std <= 2.0 -> { score += 2; reasons += "Stable signal (σ %.1f dB).".format(std) }
            std <= 4.0 -> { score += 1; reasons += "Moderately stable signal (σ %.1f dB).".format(std) }
            std <= 7.0 -> reasons += "Fluctuating signal (σ %.1f dB).".format(std)
            else -> { score -= 1; reasons += "Highly unstable signal (σ %.1f dB).".format(std) }
        }
        if (count >= 7) score += 1 else reasons += "Few recent readings ($count)."
        if (device.observationCount >= 30) score += 1 else reasons += "Few total observations (${device.observationCount})."
        score += when (ref.source) {
            ReferenceSource.DEVICE_CALIBRATION -> when (deviceFits[device.address]?.quality) {
                CalibrationQuality.GOOD -> 2
                CalibrationQuality.FAIR -> 1
                else -> 0
            }.also { reasons += "Device calibration: ${deviceFits[device.address]?.quality?.label ?: "?"}." }
            ReferenceSource.BEACON_MEASURED_POWER -> 1.also { reasons += "Uses the beacon's advertised 1 m power." }
            ReferenceSource.ADVERTISED_TX_POWER -> 0.also { reasons += "Uses advertised TX power (approximate 1 m reference)." }
            ReferenceSource.PHONE_DEFAULT -> (-1).also { reasons += "Device does not advertise its transmit power; using a default." }
        }
        if (ref.source != ReferenceSource.DEVICE_CALIBRATION && phone.quality == CalibrationQuality.GOOD) score += 1
        if (rssi < -85) {
            score -= 1
            reasons += "Weak signal: small RSSI changes mean large distance changes."
        }

        val ratio = high / low
        var confidence = when {
            score >= 5 -> Confidence.HIGH
            score >= 2 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        if (ratio > 4 && confidence == Confidence.HIGH) confidence = Confidence.MEDIUM
        if (ratio > MAX_RANGE_RATIO) {
            return insufficient("Uncertainty spans %s; too wide to be useful.".format(SignalMath.formatRange(low, high)))
        }
        return DistanceEstimate(d, low, high, confidence, reasons, ref.source, ref.measuredPower, ref.exponent, sigma, device.proximity)
    }

    companion object {
        const val MIN_SAMPLES = 3
        const val MAX_RANGE_RATIO = 25.0
    }
}

// =====================================================================================
// Signal behaviour
// =====================================================================================

enum class SignalTrend(val label: String) {
    STRENGTHENING("Strengthening (possibly getting closer)"),
    WEAKENING("Weakening (possibly moving away)"),
    STEADY("Steady"),
    UNKNOWN("Not enough data"),
}

object SignalStats {
    /** Trend of the filtered RSSI over the last [windowMs]. Orientation changes also cause trends. */
    fun trend(history: List<RssiSample>, now: Long, windowMs: Long = 20_000, thresholdDbPerSec: Double = 0.25): SignalTrend {
        val recent = history.filter { now - it.timestamp <= windowMs }.map { it.timestamp to it.filtered }
        val slope = SignalMath.slopePerSecond(recent) ?: return SignalTrend.UNKNOWN
        return when {
            slope > thresholdDbPerSec -> SignalTrend.STRENGTHENING
            slope < -thresholdDbPerSec -> SignalTrend.WEAKENING
            else -> SignalTrend.STEADY
        }
    }
}
