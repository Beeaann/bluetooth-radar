package dev.btradar.ui.calibration

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.btradar.data.CaptureState
import dev.btradar.domain.Calibration
import dev.btradar.domain.CalibrationFit
import dev.btradar.domain.CalibrationPoint
import dev.btradar.domain.CalibrationQuality
import dev.btradar.domain.SignalMath
import dev.btradar.ui.MainViewModel
import dev.btradar.ui.components.Tag
import dev.btradar.ui.components.rememberNow
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors
import kotlin.math.log10
import kotlin.math.roundToInt

private val DISTANCES = listOf(0.5) + Calibration.STANDARD_DISTANCES + listOf(10.0)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationScreen(vm: MainViewModel, initialAddress: String?) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val active by vm.activeDevices.collectAsStateWithLifecycle()
    val all by vm.allDevices.collectAsStateWithLifecycle()
    val points by vm.calibrationPoints.collectAsStateWithLifecycle()
    val capture by vm.captureState.collectAsStateWithLifecycle()
    val model by vm.distanceModel.collectAsStateWithLifecycle()
    val now by rememberNow(200)
    val phone = settings.phone

    var selected by rememberSaveable { mutableStateOf(initialAddress) }
    var distance by rememberSaveable { mutableDoubleStateOf(1.0) }
    var picker by remember { mutableStateOf(false) }

    val selectedDevice = selected?.let { a -> active.find { it.address == a } ?: all.find { it.address == a } }
    val selectedPoints = points.filter { it.address == selected }
    val fit = selected?.let { model.deviceFits[it] }
    val capturing = capture is CaptureState.Capturing

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("CALIBRATION", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = RadarColors.Primary)
        Hint(
            "Distance is estimated with the log-distance model RSSI = A − 10·n·log10(d). Calibration measures " +
                "A (signal at 1 m) and n (how fast signal fades here) instead of assuming them.",
        )

        // ---------------------------------------------------------------- reference device
        Card("Calibrate with a reference device") {
            Hint(
                "1. Pick a device that's advertising nearby (a beacon, tag or spare phone works best).\n" +
                    "2. Place it at a measured distance from this phone, at the same height, with clear line of sight.\n" +
                    "3. Hold still and record. Repeat at 1, 2, 3 and 5 m for a full fit.",
            )
            Box {
                OutlinedButton(onClick = { picker = true }, modifier = Modifier.fillMaxWidth(), enabled = !capturing) {
                    Text(
                        selectedDevice?.let { "${it.displayName} · ${it.address}" } ?: selected ?: "Choose a device",
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = picker, onDismissRequest = { picker = false }) {
                    if (active.isEmpty()) DropdownMenuItem(text = { Text("No active devices") }, onClick = { picker = false })
                    active.take(40).forEach { d ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "%.0f dBm  %s".format(d.filteredRssi, d.displayName) +
                                        if (points.any { it.address == d.address }) "  (calibrated)" else "",
                                    fontFamily = Mono, fontSize = 13.sp, maxLines = 1,
                                )
                            },
                            onClick = {
                                selected = d.address
                                picker = false
                                vm.dismissCaptureResult()
                            },
                        )
                    }
                }
            }
            selectedDevice?.let { d ->
                Text(
                    if (active.any { it.address == d.address }) {
                        "Live: %.0f dBm filtered · σ %s".format(d.filteredRssi, d.rssiStdDev?.let { "%.1f dB".format(it) } ?: "–")
                    } else {
                        "Not currently heard; it must be advertising to record."
                    },
                    fontFamily = Mono, fontSize = 12.sp, color = RadarColors.TextMuted,
                )
                if (d.addressType.rotates == true) {
                    Text(
                        "This device appears to rotate its address. Its calibration stops applying once the " +
                            "address changes, so prefer a device with a stable address.",
                        fontSize = 12.sp, color = RadarColors.Warning,
                    )
                }
            }

            Text("Distance to the device", fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DISTANCES.forEach { m ->
                    FilterChip(
                        selected = distance == m,
                        onClick = { distance = m },
                        enabled = !capturing,
                        label = { Text("${SignalMath.formatMeters(m)} m") },
                    )
                }
            }

            when (val c = capture) {
                is CaptureState.Capturing -> {
                    val progress = ((now - c.startedAt).toFloat() / c.durationMs).coerceIn(0f, 1f)
                    Text("Recording at ${SignalMath.formatMeters(c.distanceMeters)} m… hold still", color = RadarColors.Primary)
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${c.samples.size} readings" + if (c.samples.isNotEmpty()) {
                            " · median %.1f dBm".format(SignalMath.median(c.samples))
                        } else "",
                        fontFamily = Mono, fontSize = 12.sp, color = RadarColors.TextMuted,
                    )
                    OutlinedButton(onClick = { vm.cancelCapture() }) { Text("Cancel") }
                }
                else -> {
                    val canRecord = selectedDevice != null && active.any { it.address == selectedDevice.address }
                    Button(
                        onClick = { selectedDevice?.let { vm.startCapture(it, distance) } },
                        enabled = canRecord,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Record at ${SignalMath.formatMeters(distance)} m (12 s)") }
                    if (c is CaptureState.Completed) {
                        Text(
                            "Recorded ${SignalMath.formatMeters(c.point.distanceMeters)} m: median %.1f dBm, σ %.1f dB, %d readings."
                                .format(c.point.medianRssi, c.point.stdDev, c.point.sampleCount),
                            fontSize = 13.sp, color = RadarColors.Primary,
                        )
                    }
                    if (c is CaptureState.Failed) Text(c.message, fontSize = 13.sp, color = RadarColors.Error)
                }
            }

            if (selectedPoints.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Recorded points", fontSize = 14.sp)
                selectedPoints.forEach { p -> PointRow(p) { vm.deleteCalibrationPoint(p.id) } }
                fit?.let { f ->
                    FitSummary(f)
                    if (selectedPoints.size >= 2) FitChart(selectedPoints, f, Modifier.fillMaxWidth().height(150.dp))
                }
                Text(
                    "This device's distance now uses its own calibration automatically.",
                    fontSize = 12.sp, color = RadarColors.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { selected?.let(vm::applyAsPhoneCalibration) }, enabled = !capturing) {
                        Text("Apply to phone")
                    }
                    TextButton(onClick = { selected?.let(vm::deleteDeviceCalibration) }, enabled = !capturing) {
                        Text("Delete calibration", color = RadarColors.Error)
                    }
                }
                Hint(
                    "\"Apply to phone\" uses this fit for every device: the fitted n becomes the environment " +
                        "exponent. If this device advertises its own 1 m/TX power, the difference becomes the phone's " +
                        "receiver offset; otherwise the fitted A becomes the default for devices that advertise nothing.",
                )
            }
        }

        // ---------------------------------------------------------------- other calibrated devices
        val others = points.groupBy { it.address }.filterKeys { it != selected }
        if (others.isNotEmpty()) {
            Card("Other calibrated devices") {
                others.forEach { (address, pts) ->
                    val f = model.deviceFits[address]
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = address }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(pts.firstNotNullOfOrNull { it.deviceName } ?: "Unknown Device", maxLines = 1)
                            Text("$address · ${pts.size} point(s)", fontFamily = Mono, fontSize = 11.sp, color = RadarColors.TextMuted)
                        }
                        f?.let { QualityTag(it.quality) }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- phone
        Card("Receiving phone") {
            Text(
                phone.calibratedFrom?.let { "Calibrated from $it" } ?: "Not calibrated: using typical values",
                fontSize = 13.sp,
            )
            phone.quality?.let { QualityTag(it) }
            SliderRow(
                "Path-loss exponent", "n = %.1f".format(phone.pathLossExponent),
                phone.pathLossExponent.toFloat(), 1.6f..4.0f, 23,
            ) { v -> vm.updatePhone { it.copy(pathLossExponent = (v * 10).roundToInt() / 10.0, quality = null, calibratedFrom = null) } }
            Hint("Environment: ~2 open space, 2.5–3.5 indoors, higher with many obstacles.")
            SliderRow(
                "Receiver offset", "%+.0f dB".format(phone.receiverOffsetDb),
                phone.receiverOffsetDb.toFloat(), -15f..15f, 29,
            ) { v -> vm.updatePhone { it.copy(receiverOffsetDb = v.roundToInt().toDouble(), quality = null, calibratedFrom = null) } }
            Hint("How much stronger (+) or weaker (−) this phone reports signals than typical. Applied to advertised powers.")
            SliderRow(
                "Default 1 m power", "%.0f dBm".format(phone.defaultMeasuredPower),
                phone.defaultMeasuredPower.toFloat(), -80f..-40f, 39,
            ) { v -> vm.updatePhone { it.copy(defaultMeasuredPower = v.roundToInt().toDouble(), quality = null, calibratedFrom = null) } }
            Hint("Assumed for devices that don't advertise their transmit power (most phones and wearables).")
            TextButton(onClick = { vm.resetPhoneCalibration() }) { Text("Reset to defaults") }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PointRow(p: CalibrationPoint, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "%-6s %7.1f dBm  σ%4.1f  ×%d".format("${SignalMath.formatMeters(p.distanceMeters)} m", p.medianRssi, p.stdDev, p.sampleCount),
            fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete point", tint = RadarColors.TextMuted) }
    }
}

@Composable
private fun FitSummary(f: CalibrationFit) {
    Column(
        Modifier.fillMaxWidth().background(RadarColors.Background, RoundedCornerShape(8.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Fit", fontWeight = FontWeight.SemiBold)
            QualityTag(f.quality)
        }
        Text("A (1 m) = %.1f dBm".format(f.measuredPower), fontFamily = Mono, fontSize = 12.sp)
        Text(
            "n = %.2f %s".format(f.pathLossExponent, if (f.exponentFitted) "(fitted)" else "(assumed from phone)"),
            fontFamily = Mono, fontSize = 12.sp,
        )
        Text(
            "error = %.1f dB RMS · %d point(s) at %d distance(s)".format(f.rmsErrorDb, f.pointCount, f.distinctDistances),
            fontFamily = Mono, fontSize = 12.sp,
        )
        f.notes.forEach { Text("• $it", fontSize = 12.sp, color = RadarColors.Warning) }
    }
}

/** Recorded medians against the fitted curve, distance on a log axis. */
@Composable
private fun FitChart(points: List<CalibrationPoint>, fit: CalibrationFit, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = RadarColors.TextDim, fontSize = 9.sp, fontFamily = Mono)
    Canvas(modifier.background(RadarColors.Background, RoundedCornerShape(8.dp)).padding(10.dp)) {
        val dMin = 0.3
        val dMax = 15.0
        val rTop = -30.0
        val rBottom = -100.0
        fun x(d: Double) = (size.width * (log10(d) - log10(dMin)) / (log10(dMax) - log10(dMin))).toFloat()
        fun y(r: Double) = (size.height * (rTop - r.coerceIn(rBottom, rTop)) / (rTop - rBottom)).toFloat()
        listOf(0.5, 1.0, 2.0, 5.0, 10.0).forEach { d ->
            drawLine(RadarColors.Outline, Offset(x(d), 0f), Offset(x(d), size.height), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
            drawText(measurer, "${SignalMath.formatMeters(d)}m", Offset(x(d) + 2f, size.height - 12.sp.toPx()), style)
        }
        listOf(-40, -60, -80).forEach { r ->
            drawText(measurer, "$r", Offset(0f, y(r.toDouble()) - 6.sp.toPx()), style)
        }
        var prev: Offset? = null
        var d = dMin
        while (d <= dMax) {
            val p = Offset(x(d), y(SignalMath.rssiAtDistance(d, fit.measuredPower, fit.pathLossExponent)))
            prev?.let { drawLine(RadarColors.Primary, it, p, 2.dp.toPx()) }
            prev = p
            d *= 1.1
        }
        points.forEach { p ->
            val c = Offset(x(p.distanceMeters), y(p.medianRssi))
            drawLine(RadarColors.Secondary.copy(alpha = 0.5f), Offset(c.x, y(p.medianRssi + p.stdDev)), Offset(c.x, y(p.medianRssi - p.stdDev)), 1.5f)
            drawCircle(RadarColors.Secondary, 4.dp.toPx(), c)
            drawCircle(RadarColors.Background, 4.dp.toPx(), c, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
private fun QualityTag(q: CalibrationQuality) {
    Tag(
        "${q.label.uppercase()} CALIBRATION",
        when (q) {
            CalibrationQuality.GOOD -> RadarColors.Primary
            CalibrationQuality.FAIR -> RadarColors.Secondary
            CalibrationQuality.POOR -> RadarColors.Warning
        },
    )
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RadarColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, RadarColors.Outline, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title.uppercase(), color = RadarColors.Primary, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = RadarColors.TextMuted, lineHeight = 16.sp)
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title)
            Spacer(Modifier.width(8.dp))
            Text(valueText, fontFamily = Mono, fontSize = 13.sp, color = RadarColors.Primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}
