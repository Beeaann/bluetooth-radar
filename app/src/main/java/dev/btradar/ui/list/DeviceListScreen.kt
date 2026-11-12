package dev.btradar.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.btradar.domain.AdvertisementDecoder
import dev.btradar.domain.BleDevice
import dev.btradar.domain.DistanceEstimate
import dev.btradar.domain.Presence
import dev.btradar.ui.MainViewModel
import dev.btradar.ui.ScanUiStatus
import dev.btradar.ui.components.ConfidenceTag
import dev.btradar.ui.components.ScanStatusPill
import dev.btradar.ui.components.SignalBars
import dev.btradar.ui.components.Tag
import dev.btradar.ui.components.formatAgo
import dev.btradar.ui.components.presenceColor
import dev.btradar.ui.components.rememberNow
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors
import dev.btradar.ui.theme.proximityColor

private enum class Filter(val label: String) { ACTIVE("Active"), INACTIVE("Inactive"), PREVIOUS("Previous"), ALL("All") }

private enum class Sort(val label: String) {
    SIGNAL("Strongest signal"),
    DISTANCE("Nearest estimate"),
    LAST_SEEN("Last seen"),
    FIRST_SEEN("Newest discovered"),
    NAME("Name"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceListScreen(vm: MainViewModel, onOpenDetails: (String) -> Unit) {
    val active by vm.activeDevices.collectAsStateWithLifecycle()
    val all by vm.allDevices.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val model by vm.distanceModel.collectAsStateWithLifecycle()
    val now by rememberNow()
    var filter by rememberSaveable { mutableStateOf(Filter.ACTIVE) }
    var sort by rememberSaveable { mutableStateOf(Sort.SIGNAL) }
    var sortMenu by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    val counts = all.groupingBy { it.presence }.eachCount()
    val newCount = active.count { it.isNew(now) }

    val source = when (filter) {
        Filter.ACTIVE -> active
        Filter.INACTIVE -> all.filter { it.presence == Presence.INACTIVE }
        Filter.PREVIOUS -> all.filter { it.presence == Presence.PREVIOUS }
        Filter.ALL -> all
    }
    val estimates = source.associate { it.address to model.estimate(it) }
    val shown = source
        .filter { d ->
            val q = query.trim()
            q.isEmpty() || d.displayName.contains(q, true) || d.address.contains(q, true) ||
                (AdvertisementDecoder.manufacturerLabel(d)?.contains(q, true) ?: false)
        }
        .let { list ->
            when (sort) {
                Sort.SIGNAL -> list.sortedWith(compareBy<BleDevice> { it.presence.ordinal }.thenByDescending { it.filteredRssi })
                Sort.DISTANCE -> list.sortedBy { estimates[it.address]?.meters ?: Double.MAX_VALUE }
                Sort.LAST_SEEN -> list.sortedByDescending { it.lastSeen }
                Sort.FIRST_SEEN -> list.sortedByDescending { it.firstSeen }
                Sort.NAME -> list.sortedWith(compareBy<BleDevice> { it.name == null }.thenBy { it.displayName.lowercase() })
            }
        }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("DEVICES", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = RadarColors.Primary)
            ScanStatusPill(status, active.size, onToggle = { vm.setScanningEnabled(!status.userEnabled) })
        }
        Text(
            "${active.size} active · ${counts[Presence.INACTIVE] ?: 0} inactive · " +
                "${counts[Presence.PREVIOUS] ?: 0} previous" + if (newCount > 0) " · $newCount new" else "",
            fontFamily = Mono, fontSize = 12.sp, color = RadarColors.TextMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Filter.entries.forEachIndexed { i, f ->
                SegmentedButton(
                    selected = filter == f,
                    onClick = { filter = f },
                    shape = SegmentedButtonDefaults.itemShape(i, Filter.entries.size),
                    icon = {},
                ) { Text(f.label, fontSize = 12.sp, maxLines = 1) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Filter name, address, maker", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Default.Clear, contentDescription = "Clear filter") }
                    }
                },
            )
            Box {
                TextButton(onClick = { sortMenu = true }) { Text("SORT", fontFamily = Mono) }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    Sort.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text((if (s == sort) "✓ " else "   ") + s.label) },
                            onClick = {
                                sort = s
                                sortMenu = false
                            },
                        )
                    }
                }
            }
        }
        if (shown.isEmpty()) {
            EmptyState(status, filter, query.isNotBlank())
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(shown, key = { it.address }) { d ->
                    DeviceRow(d, estimates.getValue(d.address), now, Modifier.animateItem()) { onOpenDetails(d.address) }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(device: BleDevice, estimate: DistanceEstimate, now: Long, modifier: Modifier, onClick: () -> Unit) {
    val active = device.presence == Presence.ACTIVE
    val color = if (active) proximityColor(device.proximity) else RadarColors.TextDim
    val manufacturer = AdvertisementDecoder.manufacturerLabel(device)
    Row(
        modifier
            .fillMaxWidth()
            .background(RadarColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, RadarColors.Outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SignalBars(device.filteredRssi, color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    device.displayName,
                    fontWeight = FontWeight.SemiBold,
                    color = if (device.name == null) RadarColors.TextMuted else RadarColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (device.isNew(now)) Tag("NEW", RadarColors.Secondary)
            }
            Text(
                listOfNotNull(manufacturer, device.address).joinToString(" · "),
                fontSize = 12.sp, color = RadarColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (active) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (estimate.meters == null) "${device.proximity.label} · no distance" else "${estimate.summary} est.",
                        fontSize = 13.sp, color = color, fontWeight = FontWeight.Medium,
                    )
                    ConfidenceTag(estimate.confidence)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(device.presence.label.uppercase(), presenceColor(device.presence))
                    Text("last seen ${formatAgo(now, device.lastSeen)}", fontSize = 12.sp, color = RadarColors.TextMuted)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("%.0f".format(device.filteredRssi), fontFamily = Mono, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
            Text("dBm", fontFamily = Mono, fontSize = 10.sp, color = RadarColors.TextMuted)
        }
    }
}

@Composable
private fun EmptyState(status: ScanUiStatus, filter: Filter, filtered: Boolean) {
    val message = when {
        filtered -> "No devices match the filter."
        filter == Filter.INACTIVE -> "No inactive devices. Devices land here after going silent this session."
        filter == Filter.PREVIOUS -> "No devices from earlier sessions."
        filter == Filter.ALL -> "No devices yet."
        !status.userEnabled -> "Scanning is paused."
        status.isScanning -> "Listening for Bluetooth LE advertisements…"
        else -> "Not scanning. See the banner above."
    }
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = RadarColors.TextMuted, textAlign = TextAlign.Center)
            if (filter == Filter.ACTIVE && status.isScanning && !filtered) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Only devices that are actively advertising appear. Headphones or watches already " +
                        "connected to another phone often stop advertising.",
                    color = RadarColors.TextDim, fontSize = 12.sp, textAlign = TextAlign.Center,
                )
            }
        }
    }
}
