package dev.btradar.ui.details

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.btradar.ui.MainViewModel
import dev.btradar.ui.theme.Mono
import dev.btradar.ui.theme.RadarColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailsScreen(vm: MainViewModel, address: String, onBack: () -> Unit, onCalibrate: (String) -> Unit) {
    val deviceFlow = remember(address) { vm.observeDevice(address) }
    val historyFlow = remember(address) { vm.observeHistory(address) }
    val device by deviceFlow.collectAsStateWithLifecycle(initialValue = null)
    val history by historyFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val model by vm.distanceModel.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = RadarColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("DEVICE", fontFamily = Mono) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = RadarColors.Background),
            )
        },
    ) { padding ->
        val d = device
        if (d == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            DeviceDetailsContent(
                device = d,
                history = history,
                model = model,
                connectGranted = status.permissions.connectGranted,
                modifier = Modifier
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                onCalibrate = { onCalibrate(d.address) },
            )
        }
    }
}
