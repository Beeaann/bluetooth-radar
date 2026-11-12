package dev.btradar.domain

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

object SignalMath {
    /** Typical RSSI at 1 m for a phone-class BLE transmitter when nothing better is known. */
    const val DEFAULT_MEASURED_POWER = -59.0

    /** Free-space loss from 0 m (AD "TX Power Level") to 1 m at 2.4 GHz, approximately. */
    const val LOSS_0_TO_1_M = 41.0

    /** Exponential moving average. [alpha] = weight of the new value (0..1]. */
    fun ema(previous: Double?, value: Double, alpha: Double): Double =
        if (previous == null) value else previous + alpha.coerceIn(0.01, 1.0) * (value - previous)

    fun median(values: Collection<Int>): Double {
        require(values.isNotEmpty())
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid].toDouble() else (s[mid - 1] + s[mid]) / 2.0
    }

    /** Sample standard deviation; null with fewer than two values. */
    fun stdDev(values: Collection<Number>): Double? {
        if (values.size < 2) return null
        val d = values.map { it.toDouble() }
        val mean = d.average()
        return sqrt(d.sumOf { (it - mean) * (it - mean) } / (d.size - 1))
    }

    /** Log-distance path-loss model: d = 10^((A - rssi) / (10 n)), A = RSSI at 1 m. */
    fun distanceMeters(rssi: Double, measuredPowerAt1m: Double, pathLossExponent: Double): Double =
        10.0.pow((measuredPowerAt1m - rssi) / (10.0 * pathLossExponent))

    /** Inverse of [distanceMeters]. */
    fun rssiAtDistance(meters: Double, measuredPowerAt1m: Double, pathLossExponent: Double): Double =
        measuredPowerAt1m - 10.0 * pathLossExponent * log10(meters)

    fun formatMeters(m: Double): String = when {
        m < 0.1 -> "<0.1"
        m < 10 -> "%.1f".format(m)
        m < 100 -> "%.0f".format(m)
        else -> ">100"
    }

    fun formatRange(low: Double, high: Double): String = "${formatMeters(low)}–${formatMeters(high)} m"

    /**
     * Least-squares slope of (time, value) in units per second. Null when there are too few points
     * or they span too little time to say anything.
     */
    fun slopePerSecond(points: List<Pair<Long, Double>>, minSpanMs: Long = 5_000): Double? {
        if (points.size < 5) return null
        val t0 = points.first().first
        if (points.last().first - t0 < minSpanMs) return null
        val xs = points.map { (it.first - t0) / 1000.0 }
        val ys = points.map { it.second }
        val mx = xs.average()
        val my = ys.average()
        val varX = xs.sumOf { (it - mx) * (it - mx) }
        if (abs(varX) < 1e-9) return null
        return xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / varX
    }
}
