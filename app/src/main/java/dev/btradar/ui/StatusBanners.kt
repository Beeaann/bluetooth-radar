package dev.btradar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.btradar.ble.AdapterState
import dev.btradar.ble.ScanStatus
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors

/** Banners explaining anything that stops or degrades scanning, each with a fix-it action. */
@Composable
fun StatusBanners(
    status: ScanUiStatus,
    onEnableBluetooth: () -> Unit,
    onOpenLocationSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (status.adapterState) {
            AdapterState.OFF -> Banner(
                "Bluetooth is off",
                "Turn on Bluetooth to scan for nearby devices.",
                RadarColors.Warning,
                "Turn on",
                onEnableBluetooth,
            )
            AdapterState.TURNING_ON -> Banner("Bluetooth is turning on…", null, RadarColors.Secondary)
            AdapterState.TURNING_OFF -> Banner("Bluetooth is turning off", null, RadarColors.Warning)
            AdapterState.UNAVAILABLE -> Banner("Bluetooth adapter unavailable", null, RadarColors.Error)
            AdapterState.ON -> Unit
        }
        if (!status.locationEnabled) {
            Banner(
                "Location services are off",
                "Android may return no Bluetooth scan results while system location is off.",
                RadarColors.Warning,
                "Settings",
                onOpenLocationSettings,
            )
        }
        val scan = status.scanStatus
        if (scan is ScanStatus.Failed && status.adapterState == AdapterState.ON) {
            Banner(
                "Scan failed",
                scan.message + if (scan.retrying) " · retrying automatically" else "",
                RadarColors.Error,
            )
        }
    }
}

@Composable
private fun Banner(
    title: String,
    body: String?,
    color: Color,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            body?.let { Text(it, color = RadarColors.TextMuted, fontSize = 12.sp) }
        }
        if (action != null && onAction != null) {
            TextButton(onClick = onAction) { Text(action, color = color) }
        }
    }
}

/** Shown instead of the app until the scan permissions are granted. */
@Composable
fun PermissionGate(
    permanentlyDenied: Boolean,
    onRequest: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("BLUETOOTH SCANNER", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = RadarColors.Primary)
            Spacer(Modifier.height(16.dp))
            Text(
                "To find nearby Bluetooth Low Energy devices, the app needs permission to scan.",
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "• Nearby devices: scan for and read Bluetooth advertisements\n" +
                    "• Location: Android treats Bluetooth scans as location data, and without it the " +
                    "system hides beacons and many other devices\n\n" +
                    "Nothing leaves your phone. The app never connects or pairs to anything.",
                color = RadarColors.TextMuted,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(24.dp))
            if (permanentlyDenied) {
                Text(
                    "Permission was denied. Enable it in the app's settings.",
                    color = RadarColors.Warning, fontSize = 13.sp, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onOpenAppSettings) { Text("Open app settings") }
                OutlinedButton(onClick = onRequest) { Text("Ask again") }
            } else {
                Button(onClick = onRequest) { Text("Grant permissions") }
            }
        }
    }
}
