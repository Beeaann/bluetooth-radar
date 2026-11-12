package dev.btradar.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.btradar.ble.Permissions
import dev.btradar.ui.calibration.CalibrationScreen
import dev.btradar.ui.details.DeviceDetailsScreen
import dev.btradar.ui.list.DeviceListScreen
import dev.btradar.ui.settings.SettingsScreen
import dev.btradar.ui.theme.RadarColors

private object Routes {
    const val DEVICES = "devices"
    const val CALIBRATE = "calibrate?address={address}"
    const val SETTINGS = "settings"
    const val DETAILS = "device/{address}"
    fun details(address: String) = "device/${Uri.encode(address)}"
    fun calibrate(address: String? = null) =
        if (address == null) "calibrate" else "calibrate?address=${Uri.encode(address)}"
}

@Composable
fun BtRadarApp(vm: MainViewModel) {
    val context = LocalContext.current
    val status by vm.status.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    val view = LocalView.current
    DisposableEffect(settings.keepScreenOn) {
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    var askedOnce by rememberSaveable { mutableStateOf(false) }
    var permanentlyDenied by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshSystemState()
        val activity = context.findActivity()
        // After a denial, no rationale means Android will no longer show the dialog.
        permanentlyDenied = !Permissions.current(context).scanGranted && activity != null &&
            Permissions.required.none { p -> ActivityCompat.shouldShowRequestPermissionRationale(activity, p) }
    }
    val enableBtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.refreshSystemState()
    }

    if (!status.bleSupported) {
        Text("This device does not support Bluetooth Low Energy.", Modifier.padding(32.dp))
        return
    }

    if (!status.permissions.scanGranted) {
        Scaffold(containerColor = RadarColors.Background) { padding ->
            Column(Modifier.padding(padding)) {
                PermissionGate(
                    permanentlyDenied = askedOnce && permanentlyDenied,
                    onRequest = {
                        askedOnce = true
                        permissionLauncher.launch(Permissions.requested)
                    },
                    onOpenAppSettings = { context.openAppSettings() },
                )
            }
        }
        return
    }

    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val topLevel = route in setOf(Routes.DEVICES, Routes.CALIBRATE, Routes.SETTINGS)

    Scaffold(
        containerColor = RadarColors.Background,
        bottomBar = {
            if (topLevel) {
                NavigationBar(containerColor = RadarColors.Surface) {
                    val colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = RadarColors.Primary,
                        selectedTextColor = RadarColors.Primary,
                        indicatorColor = RadarColors.SurfaceHigh,
                        unselectedIconColor = RadarColors.TextMuted,
                        unselectedTextColor = RadarColors.TextMuted,
                    )
                    listOf(
                        Triple(Routes.DEVICES, Routes.DEVICES, "Devices"),
                        Triple(Routes.CALIBRATE, Routes.calibrate(), "Calibrate"),
                        Triple(Routes.SETTINGS, Routes.SETTINGS, "Settings"),
                    )
                        .forEach { (pattern, target, label) ->
                            val selected = route == pattern
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    nav.navigate(target) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    when (pattern) {
                                        Routes.DEVICES -> Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                                        Routes.CALIBRATE -> Icon(Icons.Default.Build, contentDescription = null)
                                        else -> Icon(Icons.Default.Settings, contentDescription = null)
                                    }
                                },
                                label = { Text(label) },
                                colors = colors,
                            )
                        }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            StatusBanners(
                status = status,
                onEnableBluetooth = {
                    val canRequest = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                        Permissions.granted(context, Manifest.permission.BLUETOOTH_CONNECT)
                    try {
                        if (canRequest) {
                            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                        } else {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                    } catch (e: Exception) {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                },
                onOpenLocationSettings = {
                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                },
            )
            Spacer(Modifier.height(4.dp))
            NavHost(nav, startDestination = Routes.DEVICES, modifier = Modifier.weight(1f)) {
                composable(Routes.DEVICES) { DeviceListScreen(vm) { nav.navigate(Routes.details(it)) } }
                composable(
                    Routes.CALIBRATE,
                    arguments = listOf(
                        navArgument("address") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { entry -> CalibrationScreen(vm, entry.arguments?.getString("address")) }
                composable(Routes.SETTINGS) { SettingsScreen(vm) }
                composable(
                    Routes.DETAILS,
                    arguments = listOf(navArgument("address") { type = NavType.StringType }),
                ) { entry ->
                    val address = entry.arguments?.getString("address").orEmpty()
                    DeviceDetailsScreen(
                        vm,
                        address,
                        onBack = { nav.popBackStack() },
                        onCalibrate = { nav.navigate(Routes.calibrate(it)) },
                    )
                }
            }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun Context.openAppSettings() {
    startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )
}
