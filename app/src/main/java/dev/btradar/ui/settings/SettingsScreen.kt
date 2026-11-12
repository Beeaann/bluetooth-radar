package dev.btradar.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.btradar.data.ScanMode
import dev.btradar.ui.MainViewModel
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val stats by vm.storageStats.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("SETTINGS", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = RadarColors.Primary)

        Group("Scanning") {
            ScanMode.entries.forEach { mode ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(scanMode = mode) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.scanMode == mode, onClick = { vm.updateSettings { it.copy(scanMode = mode) } })
                    Column {
                        Text(mode.label)
                        Text(mode.description, fontSize = 12.sp, color = RadarColors.TextMuted)
                    }
                }
            }
            Hint("Scanning runs only while the app is on screen.")
        }

        Group("Signal processing") {
            SliderSetting(
                "Median window",
                valueText = "${s.medianWindow} readings",
                value = s.medianWindow.toFloat(),
                range = 3f..15f,
                steps = 11,
                onChange = { v -> vm.updateSettings { it.copy(medianWindow = v.roundToInt()) } },
            )
            Hint("Rolling median over recent raw readings. Rejects one-off spikes from reflections and bodies.")
            SliderSetting(
                "Smoothing",
                valueText = when {
                    s.smoothing <= 0.2f -> "Heavy"
                    s.smoothing <= 0.45f -> "Medium"
                    else -> "Light"
                } + " (α=%.2f)".format(s.smoothing),
                value = s.smoothing,
                range = 0.1f..0.8f,
                onChange = { v -> vm.updateSettings { it.copy(smoothing = v) } },
            )
            Hint("Exponential moving average applied after the median. Heavier is steadier but reacts slower.")
            SliderSetting(
                "Active timeout",
                valueText = "${s.activeTimeoutSec} s",
                value = s.activeTimeoutSec.toFloat(),
                range = 10f..120f,
                steps = 10,
                onChange = { v -> vm.updateSettings { it.copy(activeTimeoutSec = (v / 10).roundToInt() * 10) } },
            )
            Hint("A device silent for longer than this becomes inactive. Distance model settings are on the Calibrate tab.")
        }

        Group("Display") {
            SwitchSetting("Keep screen on", "While the app is open", s.keepScreenOn) { v ->
                vm.updateSettings { it.copy(keepScreenOn = v) }
            }
        }

        Group("History") {
            Text("${stats.devices} devices · ${"%,d".format(stats.observations)} RSSI observations stored", fontFamily = Mono, fontSize = 13.sp)
            Text("Keep history for", fontSize = 14.sp)
            listOf(1 to "1 hour", 24 to "1 day", 168 to "1 week", 720 to "30 days").forEach { (hours, label) ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.updateSettings { it.copy(retentionHours = hours) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.retentionHours == hours, onClick = { vm.updateSettings { it.copy(retentionHours = hours) } })
                    Text(label)
                }
            }
            OutlinedButton(onClick = { confirmClear = true }) { Text("Clear stored history", color = RadarColors.Error) }
        }

        Group("Permissions") {
            Text("Scan permissions: " + if (status.permissions.scanGranted) "granted" else "missing", fontSize = 13.sp)
            Text(
                "Nearby devices (names, enable Bluetooth): " + if (status.permissions.connectGranted) "granted" else "not granted",
                fontSize = 13.sp,
            )
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }) { Text("Open app settings") }
        }

        Group("About the measurements") {
            Hint(
                "RSSI is received signal strength in dBm: closer to 0 is stronger. Distances are estimated from " +
                    "RSSI with a log-distance path-loss model. They are estimates, never measurements: transmit " +
                    "power, walls, bodies, antenna orientation and reflections all shift them. Ranges widen and " +
                    "confidence drops when the signal is unstable or the model is uncalibrated, and below a usable " +
                    "signal level only proximity is shown.\n\n" +
                    "A single Bluetooth radio cannot tell direction, so the app does not show any.\n\n" +
                    "Many devices use rotating private addresses for privacy. Devices are never merged across " +
                    "addresses, so one physical device may appear as several entries over time.",
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?") },
            text = { Text("Deletes all stored devices and RSSI observations. Devices in range will reappear as they advertise.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirmClear = false
                }) { Text("Clear", color = RadarColors.Error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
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
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = RadarColors.TextMuted, lineHeight = 16.sp)
}

@Composable
private fun SwitchSetting(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, fontSize = 12.sp, color = RadarColors.TextMuted)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderSetting(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    steps: Int = 0,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title)
            Text(valueText, fontFamily = Mono, fontSize = 13.sp, color = RadarColors.Primary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}
