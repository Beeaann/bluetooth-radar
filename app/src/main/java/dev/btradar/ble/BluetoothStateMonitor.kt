package dev.btradar.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AdapterState { ON, OFF, TURNING_ON, TURNING_OFF, UNAVAILABLE }

/** Tracks Bluetooth adapter power state and whether system location services are on. */
class BluetoothStateMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val locationManager = appContext.getSystemService(LocationManager::class.java)

    val bleSupported: Boolean =
        adapter != null && appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

    private val _adapterState = MutableStateFlow(readAdapterState())
    val adapterState: StateFlow<AdapterState> = _adapterState.asStateFlow()

    private val _locationEnabled = MutableStateFlow(readLocationEnabled())
    val locationEnabled: StateFlow<Boolean> = _locationEnabled.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refresh()
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        // System broadcasts are still delivered to non-exported receivers.
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun refresh() {
        _adapterState.value = readAdapterState()
        _locationEnabled.value = readLocationEnabled()
    }

    private fun readAdapterState(): AdapterState {
        val a = adapter ?: return AdapterState.UNAVAILABLE
        return try {
            when (a.state) {
                BluetoothAdapter.STATE_ON -> AdapterState.ON
                BluetoothAdapter.STATE_TURNING_ON -> AdapterState.TURNING_ON
                BluetoothAdapter.STATE_TURNING_OFF -> AdapterState.TURNING_OFF
                else -> AdapterState.OFF
            }
        } catch (e: SecurityException) {
            AdapterState.UNAVAILABLE
        }
    }

    private fun readLocationEnabled(): Boolean =
        locationManager?.let { LocationManagerCompat.isLocationEnabled(it) } ?: false
}
