package com.kommu.companion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.kommu.companion.ble.BleConstants
import com.kommu.companion.nav.NavForegroundService
import com.kommu.companion.ui.DeviceSettingsScreen
import com.kommu.companion.ui.DriveHudScreen
import com.kommu.companion.ui.LogsScreen
import com.kommu.companion.ui.NavigationScreen
import com.kommu.companion.ui.SelfTestScreen

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Re-check the real grant state instead of the result map: the map only carries the
        // permissions that were actually requested, so after an app update that adds one new
        // permission (POST_NOTIFICATIONS on Android 13+) the BLE/location keys are absent and
        // auto-connect + the GPS service were silently skipped.
        val app = application as KommuCompanionApp
        if (hasLocationPermission()) startLocationService()
        if (app.bleManager.hasBlePermission()) app.bleManager.autoConnectLastDevice()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestAppPermissions()

        val app = application as KommuCompanionApp
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF4ADE80),
                    background = Color(0xFF0E1117),
                    surface = Color(0xFF161B22),
                )
            ) {
                var tab by remember { mutableIntStateOf(0) }
                var showExitDialog by remember { mutableStateOf(false) }

                BackHandler {
                    showExitDialog = true
                }

                LaunchedEffect(tab) {
                    when (tab) {
                        0, 1, 2 -> {
                            app.ka2Repository.selectChannel(BleConstants.CHANNEL_VISUALISATION)
                            app.ka2Repository.setNavPanelSubscribed(true)
                        }
                        3 -> {
                            app.ka2Repository.selectChannel(BleConstants.CHANNEL_SETTINGS)
                        }
                        4 -> {
                            app.ka2Repository.selectChannel(BleConstants.CHANNEL_SETTINGS)
                        }
                    }
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                icon = { Icon(Icons.Default.Map, contentDescription = "Nav") },
                                label = { Text("Nav") },
                            )
                            NavigationBarItem(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                icon = { Icon(Icons.Default.DirectionsCar, contentDescription = "Drive") },
                                label = { Text("Drive") },
                            )
                            NavigationBarItem(
                                selected = tab == 2,
                                onClick = { tab = 2 },
                                icon = { Icon(Icons.Default.History, contentDescription = "Logs") },
                                label = { Text("Logs") },
                            )
                            NavigationBarItem(
                                selected = tab == 3,
                                onClick = { tab = 3 },
                                icon = { Icon(Icons.Default.Settings, contentDescription = "Device") },
                                label = { Text("Device") },
                            )
                            NavigationBarItem(
                                selected = tab == 4,
                                onClick = { tab = 4 },
                                icon = { Icon(Icons.Default.Checklist, contentDescription = "Test") },
                                label = { Text("Test") },
                            )
                        }
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        when (tab) {
                            0 -> NavigationScreen(app.navCoordinator)
                            1 -> DriveHudScreen(app.ka2Repository, app.navCoordinator, onGoConnect = { tab = 3 })
                            2 -> LogsScreen(app.driveLogStore, app.ka2Repository)
                            3 -> DeviceSettingsScreen(app.ka2Repository)
                            4 -> SelfTestScreen(app.ka2Repository)
                        }
                    }
                }

                if (showExitDialog) {
                    AlertDialog(
                        onDismissRequest = { showExitDialog = false },
                        title = { Text("Exit Kommu Companion?") },
                        text = {
                            Text("Exit stops GPS, disconnects KA2 BLE, and closes the app. Minimize keeps it running in the background.")
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showExitDialog = false
                                    // Leaving NavLocationSource on "phone" is deliberate: KA2 falls back to its
                                    // own GPS and keeps the loaded route; sending "device" would clear the route
                                    // and leave the trip unroutable until this app comes back.
                                    app.bleManager.disconnect()
                                    app.navCoordinator.voiceAssistant.shutdown()
                                    stopService(Intent(this@MainActivity, NavForegroundService::class.java))
                                    finishAndRemoveTask()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B)),
                            ) { Text("Exit App", color = Color.White) }
                        },
                        dismissButton = {
                            Row {
                                TextButton(onClick = {
                                    showExitDialog = false
                                    moveTaskToBack(true)
                                }) { Text("Minimize") }
                                TextButton(onClick = { showExitDialog = false }) { Text("Cancel") }
                            }
                        },
                    )
                }
            }
        }
    }

    private fun requestAppPermissions() {
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (needed.isEmpty()) {
            if (hasLocationPermission()) startLocationService()
            (application as KommuCompanionApp).bleManager.autoConnectLastDevice()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun startLocationService() {
        val intent = Intent(this, NavForegroundService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }
}
