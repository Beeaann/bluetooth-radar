package dev.btradar.ui.details

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.btradar.domain.AddressType
import dev.btradar.domain.AdvertisementDecoder
import dev.btradar.domain.AssignedNumbers
import dev.btradar.domain.BleDevice
import dev.btradar.domain.DistanceModel
import dev.btradar.domain.Presence
import dev.btradar.domain.SignalStats
import dev.btradar.ui.components.ConfidenceTag
import dev.btradar.ui.components.Tag
import dev.btradar.ui.components.presenceColor
import androidx.compose.material3.OutlinedButton
import kotlin.math.log10
import dev.btradar.domain.RssiSample
import dev.btradar.domain.SignalMath
import dev.btradar.ui.components.formatAgo
import dev.btradar.ui.components.formatDuration
import dev.btradar.ui.components.formatTimestamp
import dev.btradar.ui.components.rememberNow
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors
import dev.btradar.ui.theme.proximityColor

private const val NOT_AVAILABLE = "Not available"
private const val NOT_ADVERTISED = "Not advertised"
private const val NOT_REPORTED = "Not reported by Android"

/**
 * Every piece of information collected about a device. Shared by the radar's bottom sheet and the
 * full-screen details route. Missing values are labelled, never invented.
 */
@Composable
fun DeviceDetailsContent(
    device: BleDevice,
    history: List<RssiSample>,
    model: DistanceModel,
    connectGranted: Boolean,
    modifier: Modifier = Modifier,
    onCalibrate: (() -> Unit)? = null,
) {
    val now by rememberNow()
    val structures = remember(device.rawAdvertisementHex) {
        device.rawAdvertisementHex?.let {
            runCatching { AdvertisementDecoder.parseAdStructures(AdvertisementDecoder.fromHex(it)) }.getOrNull()
        }.orEmpty()
    }
    val active = device.presence == Presence.ACTIVE
    val color = if (active) proximityColor(device.proximity) else RadarColors.TextMuted
    val estimate = model.estimate(device)
    val reference = model.referenceFor(device)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---------------------------------------------------------------- header
        Column {
            Text(
                device.displayName,
                style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                color = if (device.name == null) RadarColors.TextMuted else RadarColors.Text,
            )
            SelectionContainer {
                Text(device.address, fontFamily = Mono, color = RadarColors.TextMuted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tag(device.presence.label.uppercase(), presenceColor(device.presence))
                if (device.isNew(now)) Tag("NEW", RadarColors.Secondary)
                Tag(device.proximity.label.uppercase(), color)
                if (device.addressType.rotates == true) Tag("ROTATING ADDRESS", RadarColors.Warning)
            }
        }

        // ---------------------------------------------------------------- distance
        Section("Distance estimate") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    estimate.summary,
                    fontFamily = Mono, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    color = if (estimate.meters == null) RadarColors.TextMuted else color,
                )
                ConfidenceTag(estimate.confidence)
            }
            if (estimate.meters != null) {
                Field("Likely range", SignalMath.formatRange(estimate.lowMeters!!, estimate.highMeters!!))
                Field("Central estimate", "≈${SignalMath.formatMeters(estimate.meters)} m")
                Field("Uncertainty", "±%.1f dB (1σ)".format(estimate.uncertaintyDb))
            } else {
                Text(
                    "Distance not shown; proximity only (${device.proximity.label}).",
                    fontSize = 13.sp, color = RadarColors.TextMuted,
                )
            }
            Label("Why this confidence")
            estimate.reasons.forEach { Text("• $it", fontSize = 12.sp, color = RadarColors.Text) }
            Spacer(Modifier.height(4.dp))
            Field("Model", "Log-distance path loss")
            Field("1 m reference (A)", "%.1f dBm".format(reference.measuredPower))
            Field("Reference source", reference.source.label)
            Field("Path-loss exponent", "n = %.2f".format(reference.exponent))
            Text(
                "An estimate from signal strength, not a measurement. Walls, bodies, antenna orientation " +
                    "and reflections routinely shift real distance by 2x or more.",
                fontSize = 11.sp, color = RadarColors.TextDim, lineHeight = 15.sp,
            )
            if (onCalibrate != null && active) {
                OutlinedButton(onClick = onCalibrate, modifier = Modifier.fillMaxWidth()) {
                    Text("Calibrate using this device")
                }
            }
        }

        // ---------------------------------------------------------------- signal
        Section("Signal") {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("%.0f".format(device.filteredRssi), fontFamily = Mono, fontSize = 30.sp, color = color, fontWeight = FontWeight.Bold)
                Text(" dBm filtered", fontFamily = Mono, color = RadarColors.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
            }
            Field("Latest raw RSSI", "${device.rssi} dBm")
            Field(
                "Filter",
                if (active) "Median of ${device.windowSampleCount} reading(s), then EMA" else null,
                "Not currently heard",
            )
            Field("Stability (σ)", device.rssiStdDev?.let { "%.1f dB".format(it) }, if (active) "Needs 2+ readings" else "Not currently heard")
            Field("Trend", if (active) SignalStats.trend(history, now).label else null, "Not currently heard")
            Field("Proximity", device.proximity.label)
            Field("Advertised TX power", device.txPowerLevel?.let { "$it dBm" }, NOT_ADVERTISED)
            Spacer(Modifier.height(4.dp))
            if (history.size >= 2) {
                Label("RSSI over time (dots raw, line filtered)")
                RssiChart(history, Modifier.fillMaxWidth().height(130.dp))
                val raw = history.map { it.rssi }
                Text(
                    "${history.size} samples over ${formatDuration(history.last().timestamp - history.first().timestamp)} · " +
                        "min ${raw.min()} · max ${raw.max()} · avg ${"%.1f".format(raw.average())} dBm",
                    fontFamily = Mono, fontSize = 11.sp, color = RadarColors.TextMuted,
                )
                Spacer(Modifier.height(4.dp))
                Label("Estimated distance over time (log scale, current model)")
                DistanceChart(
                    history.map { it.timestamp to model.metersAt(it.filtered, device) },
                    Modifier.fillMaxWidth().height(110.dp),
                )
            } else {
                Text("Signal history: not enough samples yet", color = RadarColors.TextDim, fontSize = 13.sp)
            }
        }

        // ---------------------------------------------------------------- identity
        Section("Identity") {
            Field("Advertised name", device.advertisedName, NOT_ADVERTISED)
            Field(
                "System cached name",
                device.systemName,
                if (connectGranted) NOT_AVAILABLE else "Needs \"Nearby devices\" permission",
            )
            Field("Address", device.address, mono = true)
            Field("Address type", device.addressType.label)
            Text(device.addressType.description, fontSize = 12.sp, color = RadarColors.TextMuted)
            if (device.addressType == AddressType.UNKNOWN) {
                AddressType.randomSubtype(device.address)?.let {
                    Text(
                        "If this is a random address, its bit pattern indicates: ${it.label}.",
                        fontSize = 12.sp, color = RadarColors.TextMuted,
                    )
                }
            }
            Field(
                "Device type",
                when (device.deviceType) {
                    1 -> "Classic (BR/EDR)"
                    2 -> "Low Energy"
                    3 -> "Dual mode"
                    else -> null
                },
                if (connectGranted) NOT_REPORTED else "Needs \"Nearby devices\" permission",
            )
            Field("Appearance", AdvertisementDecoder.appearance(structures), NOT_ADVERTISED)
        }

        // ---------------------------------------------------------------- manufacturer
        Section("Manufacturer data") {
            if (device.manufacturerData.isEmpty()) {
                Unavailable(NOT_ADVERTISED)
            }
            device.manufacturerData.forEach { m ->
                val company = AssignedNumbers.companyName(m.companyId) ?: "Unlisted company"
                Field("Company", "%s (0x%04X)".format(company, m.companyId))
                HexBlock(m.dataHex)
                AdvertisementDecoder.decodeIBeacon(m)?.let { b ->
                    Field("iBeacon UUID", b.uuid, mono = true)
                    Field("iBeacon major / minor", "${b.major} / ${b.minor}")
                    Field("iBeacon measured power", "${b.measuredPower} dBm @ 1 m")
                }
                val continuity = AdvertisementDecoder.decodeAppleContinuity(m)
                if (continuity.isNotEmpty() && AdvertisementDecoder.decodeIBeacon(m) == null) {
                    Field("Apple message types", continuity.joinToString(", "))
                    Text("Apple formats are community-documented, not official.", fontSize = 11.sp, color = RadarColors.TextDim)
                }
                Spacer(Modifier.height(4.dp))
            }
        }

        // ---------------------------------------------------------------- services
        Section("Services") {
            Label("Service UUIDs")
            if (device.serviceUuids.isEmpty()) Unavailable(NOT_ADVERTISED)
            device.serviceUuids.forEach { UuidLine(it) }

            Spacer(Modifier.height(6.dp))
            Label("Service data")
            if (device.serviceData.isEmpty()) Unavailable(NOT_ADVERTISED)
            device.serviceData.forEach { sd ->
                UuidLine(sd.uuid)
                HexBlock(sd.dataHex)
                AdvertisementDecoder.decodeEddystone(sd)?.let { Field("Eddystone", it) }
            }

            Spacer(Modifier.height(6.dp))
            Label("Solicited services")
            if (device.solicitationUuids.isEmpty()) {
                Unavailable(if (android.os.Build.VERSION.SDK_INT >= 29) NOT_ADVERTISED else "Requires Android 10+")
            }
            device.solicitationUuids.forEach { UuidLine(it) }
        }

        // ---------------------------------------------------------------- advertising
        Section("Advertising") {
            Field("Flags", device.advertiseFlags?.let {
                "0x%02X: %s".format(it, AdvertisementDecoder.decodeFlags(it).joinToString(", "))
            }, NOT_ADVERTISED)
            Field("Connectable", device.connectable?.let { if (it) "Yes" else "No" }, NOT_REPORTED)
            Field("PDU type", device.legacy?.let { if (it) "Legacy" else "Extended (Bluetooth 5)" }, NOT_REPORTED)
            Field("Primary PHY", AdvertisementDecoder.phyName(device.primaryPhy), NOT_REPORTED)
            Field("Secondary PHY", AdvertisementDecoder.phyName(device.secondaryPhy), "Not used (legacy advertising)")
            Field("Advertising SID", device.advertisingSid?.toString(), "Not present")
            Field(
                "Periodic adv. interval",
                device.periodicAdvertisingInterval?.let { "%.2f ms".format(it * 1.25) },
                "None",
            )
            Spacer(Modifier.height(4.dp))
            Label("AD structures")
            if (structures.isEmpty()) Unavailable(NOT_AVAILABLE)
            structures.forEach { s ->
                Text(
                    "0x%02X %s".format(s.type, s.typeName),
                    fontSize = 12.sp, color = RadarColors.Text, fontWeight = FontWeight.Medium,
                )
                if (s.dataHex.isNotEmpty()) HexBlock(s.dataHex)
            }
            Spacer(Modifier.height(4.dp))
            Label("Raw advertisement (${device.rawAdvertisementHex?.length?.div(2) ?: 0} bytes)")
            device.rawAdvertisementHex?.let { HexBlock(it) } ?: Unavailable(NOT_AVAILABLE)
        }

        // ---------------------------------------------------------------- timeline
        Section("Timeline") {
            Field("First seen", "${formatTimestamp(device.firstSeen)}  (${formatAgo(now, device.firstSeen)})")
            Field("Last seen", "${formatTimestamp(device.lastSeen)}  (${formatAgo(now, device.lastSeen)})")
            Field("Observations", "%,d advertisements received".format(device.observationCount))
            Field("Seen in an earlier session", if (device.seenInEarlierSession) "Yes" else "No")
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RadarColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, RadarColors.Outline, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title.uppercase(), color = RadarColors.Primary, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = RadarColors.TextMuted, fontSize = 12.sp)
}

@Composable
private fun Unavailable(text: String) {
    Text(text, color = RadarColors.TextDim, fontSize = 13.sp)
}

@Composable
private fun Field(label: String, value: String?, missing: String = NOT_AVAILABLE, mono: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = RadarColors.TextMuted, fontSize = 13.sp, modifier = Modifier.width(132.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                value ?: missing,
                color = if (value == null) RadarColors.TextDim else RadarColors.Text,
                fontSize = 13.sp,
                fontFamily = if (mono && value != null) Mono else null,
            )
        }
    }
}

@Composable
private fun UuidLine(uuid: String) {
    val name = AdvertisementDecoder.serviceName(uuid)
    SelectionContainer {
        Text(
            AdvertisementDecoder.formatUuid(uuid) + (name?.let { "  $it" } ?: ""),
            fontFamily = Mono, fontSize = 12.sp, color = RadarColors.Text,
        )
    }
}

@Composable
private fun HexBlock(hex: String) {
    SelectionContainer {
        Text(
            if (hex.isEmpty()) "(empty)" else AdvertisementDecoder.prettyHex(hex),
            fontFamily = Mono,
            fontSize = 11.sp,
            color = RadarColors.Secondary,
            modifier = Modifier
                .fillMaxWidth()
                .background(RadarColors.Background, RoundedCornerShape(6.dp))
                .padding(8.dp),
        )
    }
}

/** Raw readings as dots, smoothed RSSI as a line, on a fixed -100..-30 dBm scale. */
@Composable
fun RssiChart(history: List<RssiSample>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = RadarColors.TextDim, fontSize = 9.sp, fontFamily = Mono)
    Canvas(
        modifier
            .background(RadarColors.Background, RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        val top = -30.0
        val bottom = -100.0
        val t0 = history.first().timestamp
        val span = (history.last().timestamp - t0).coerceAtLeast(1)
        fun x(t: Long) = size.width * (t - t0) / span.toFloat()
        fun y(v: Double) = (size.height * ((top - v.coerceIn(bottom, top)) / (top - bottom))).toFloat()

        listOf(-40, -55, -70, -85, -100).forEach { g ->
            val gy = y(g.toDouble())
            drawLine(
                RadarColors.Outline, Offset(0f, gy), Offset(size.width, gy), 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
            drawText(measurer, "$g", Offset(0f, (gy - 12.sp.toPx()).coerceAtLeast(0f)), labelStyle)
        }
        history.forEach { s ->
            drawCircle(RadarColors.Secondary.copy(alpha = 0.45f), 1.6.dp.toPx(), Offset(x(s.timestamp), y(s.rssi.toDouble())))
        }
        val path = Path()
        history.forEachIndexed { i, s ->
            val p = Offset(x(s.timestamp), y(s.filtered))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, RadarColors.Primary, style = Stroke(2.dp.toPx()))
    }
}

/** Estimated distance on a log scale (0.3-30 m), so changes at short range stay visible. */
@Composable
fun DistanceChart(points: List<Pair<Long, Double>>, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = RadarColors.TextDim, fontSize = 9.sp, fontFamily = Mono)
    Canvas(
        modifier
            .background(RadarColors.Background, RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        val minM = 0.3
        val maxM = 30.0
        val t0 = points.first().first
        val span = (points.last().first - t0).coerceAtLeast(1)
        fun x(t: Long) = size.width * (t - t0) / span.toFloat()
        fun y(m: Double): Float {
            val f = (log10(m.coerceIn(minM, maxM)) - log10(minM)) / (log10(maxM) - log10(minM))
            return (size.height * (1 - f)).toFloat()
        }
        listOf(0.5, 1.0, 2.0, 5.0, 10.0, 20.0).forEach { g ->
            val gy = y(g)
            drawLine(
                RadarColors.Outline, Offset(0f, gy), Offset(size.width, gy), 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
            drawText(measurer, "${SignalMath.formatMeters(g)} m", Offset(0f, (gy - 12.sp.toPx()).coerceAtLeast(0f)), labelStyle)
        }
        val path = Path()
        points.forEachIndexed { i, (t, m) ->
            val p = Offset(x(t), y(m))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, RadarColors.Secondary, style = Stroke(2.dp.toPx()))
    }
}
