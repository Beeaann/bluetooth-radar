package dev.btradar.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PermissionState(
    /** Everything scanning needs. */
    val scanGranted: Boolean,
    /** Optional: system-cached names/device type and the "turn on Bluetooth" prompt (Android 12+). */
    val connectGranted: Boolean,
)

object Permissions {
    /** Permissions without which scanning returns nothing. */
    val required: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /** What we ask for in one go. */
    val requested: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        required + Manifest.permission.BLUETOOTH_CONNECT
    } else {
        required
    }

    fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun current(context: Context) = PermissionState(
        // Coarse is requested alongside fine (required on Android 12+), but fine is what matters.
        scanGranted = required.filter { it != Manifest.permission.ACCESS_COARSE_LOCATION }.all { granted(context, it) },
        connectGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            granted(context, Manifest.permission.BLUETOOTH_CONNECT),
    )
}

class PermissionMonitor(private val context: Context) {
    private val _state = MutableStateFlow(Permissions.current(context))
    val state: StateFlow<PermissionState> = _state.asStateFlow()

    /** Permissions can change outside the app (Settings), so re-check on every resume. */
    fun refresh() {
        _state.value = Permissions.current(context)
    }
}
