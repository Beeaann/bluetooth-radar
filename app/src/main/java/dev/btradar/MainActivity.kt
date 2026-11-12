package dev.btradar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.btradar.ui.BtRadarApp
import dev.btradar.ui.MainViewModel
import dev.btradar.ui.theme.BtRadarTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Scan only while visible: the single biggest battery saving.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = vm.onForegroundChanged(true)
            override fun onStop(owner: LifecycleOwner) = vm.onForegroundChanged(false)
        })

        setContent {
            BtRadarTheme {
                BtRadarApp(vm)
            }
        }
    }
}
