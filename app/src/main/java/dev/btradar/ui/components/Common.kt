package dev.btradar.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.btradar.ble.ScanStatus
import dev.btradar.domain.Confidence
import dev.btradar.domain.Presence
import dev.btradar.ui.ScanUiStatus
import androidx.compose.foundation.border
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Current wall-clock time, refreshed every [intervalMs]; drives "seen 3s ago" labels. */
@Composable
fun rememberNow(intervalMs: Long = 1_000): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        value = System.currentTimeMillis()
        delay(intervalMs)
    }
}

fun formatAgo(now: Long, t: Long): String {
    val s = ((now - t) / 1000).coerceAtLeast(0)
    return when {
        s < 2 -> "now"
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60}m ago"
        s < 86_400 -> "${s / 3600}h ago"
        else -> "${s / 86_400}d ago"
    }
}

fun formatTimestamp(t: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(t))

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m ${s % 60}s"
        else -> "${s / 3600}h ${(s % 3600) / 60}m"
    }
}

/** Status line: pulsing dot, state text, device count and a pause/resume control. */
@Composable
fun ScanStatusPill(
    status: ScanUiStatus,
    deviceCount: Int,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (label, color) = when {
        !status.userEnabled -> "PAUSED" to RadarColors.Warning
        status.scanStatus is ScanStatus.Failed -> "ERROR" to RadarColors.Error
        status.scanStatus == ScanStatus.Scanning -> "SCANNING" to RadarColors.Primary
        status.scanStatus == ScanStatus.Starting -> "STARTING" to RadarColors.Secondary
        else -> "IDLE" to RadarColors.TextMuted
    }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Row(
        modifier = modifier
            .background(RadarColors.Surface, RoundedCornerShape(50))
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .alpha(if (status.isScanning) pulse else 1f)
                .background(color, CircleShape),
        )
        Text(label, color = color, fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("$deviceCount active", color = RadarColors.TextMuted, fontFamily = Mono, fontSize = 12.sp)
        TextButton(onClick = onToggle) {
            Text(if (status.userEnabled) "PAUSE" else "RESUME", fontFamily = Mono, fontSize = 12.sp)
        }
    }
}

/** Four-bar signal meter. */
@Composable
fun SignalBars(rssi: Double, color: Color, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    val level = when {
        rssi >= -55 -> 4
        rssi >= -67 -> 3
        rssi >= -80 -> 2
        rssi >= -90 -> 1
        else -> 0
    }
    Canvas(modifier.size(size)) {
        val gap = this.size.width * 0.08f
        val w = (this.size.width - gap * 3) / 4
        for (i in 0 until 4) {
            val h = this.size.height * (0.3f + 0.7f * (i + 1) / 4f)
            drawRoundRect(
                color = if (i < level) color else RadarColors.Outline,
                topLeft = Offset(i * (w + gap), this.size.height - h),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 3),
            )
        }
    }
}

/** Small outlined label, e.g. presence or confidence. */
@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = color,
        fontFamily = Mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

fun presenceColor(p: Presence): Color = when (p) {
    Presence.ACTIVE -> RadarColors.Primary
    Presence.INACTIVE -> RadarColors.Warning
    Presence.PREVIOUS -> RadarColors.TextMuted
}

fun confidenceColor(c: Confidence): Color = when (c) {
    Confidence.HIGH -> RadarColors.Primary
    Confidence.MEDIUM -> RadarColors.Secondary
    Confidence.LOW -> RadarColors.Warning
    Confidence.INSUFFICIENT -> RadarColors.TextMuted
}

@Composable
fun ConfidenceTag(c: Confidence, modifier: Modifier = Modifier) {
    Tag(if (c == Confidence.INSUFFICIENT) "PROXIMITY ONLY" else "${c.label.uppercase()} CONF.", confidenceColor(c), modifier)
}
