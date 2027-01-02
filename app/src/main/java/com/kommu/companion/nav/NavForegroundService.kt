package com.kommu.companion.nav

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.location.Location
import android.os.IBinder
import android.os.Looper
import com.google.android.gms.location.*
import com.kommu.companion.KommuCompanionApp
import com.kommu.companion.ble.BleConnectionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class PhoneGpsState(
    val latitude: Double = 3.1390,
    val longitude: Double = 101.6869,
    val bearing: Double? = null,
    val speedMps: Double = 0.0,
    val accuracyM: Double = 0.0,
    val hasFix: Boolean = false,
)

/**
 * Foreground GPS service streaming phone location to:
 * 1) Map UI & Voice Assistant
 * 2) KA2 appbridged (navRoadMatch with sourceMode="phone")
 */
class NavForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "kommu_nav_gps"
        private const val NOTIF_ID = 1001

        private val _gpsState = MutableStateFlow(PhoneGpsState())
        val gpsState: StateFlow<PhoneGpsState> = _gpsState.asStateFlow()

        /** Navigation simulation owns the GPS stream; real fixes are ignored until it stops. */
        @Volatile private var simulating = false
        fun setSimulating(on: Boolean) { simulating = on }

        fun publishSimulatedLocation(lat: Double, lon: Double, bearing: Double?, speedMps: Double) {
            _gpsState.value = PhoneGpsState(
                latitude = lat,
                longitude = lon,
                bearing = bearing,
                speedMps = speedMps,
                accuracyM = 5.0,
                hasFix = true,
            )
        }
    }

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private var scope: CoroutineScope? = null
    @Volatile private var highAccuracyActive: Boolean? = null

    // Navigating / driving with KA2 connected -> 1 s high accuracy.
    private val fastRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
        .setMinUpdateIntervalMillis(500L)
        .build()
    // Idle (no route, not driving) -> 5 s balanced + 10 m displacement, so a parked phone in the
    // background is not polling GNSS at 2 Hz and draining the battery.
    private val idleRequest = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 5000L)
        .setMinUpdateIntervalMillis(3000L)
        .setMinUpdateDistanceMeters(10f)
        .build()

    private fun applyLocationRequest(highAccuracy: Boolean) {
        if (highAccuracyActive == highAccuracy) return
        highAccuracyActive = highAccuracy
        try {
            fusedClient.requestLocationUpdates(
                if (highAccuracy) fastRequest else idleRequest,
                locationCallback,
                Looper.getMainLooper(),
            )
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        try {
            startForeground(NOTIF_ID, buildNotification())
        } catch (_: SecurityException) {
            // Location permission revoked (or FGS start denied on Android 14+): bail out cleanly.
            stopSelf()
            return
        }

        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                onLocationUpdate(loc)
            }
        }

        val app = application as? KommuCompanionApp
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        if (app == null) {
            applyLocationRequest(false)
        } else {
            // High accuracy only while it is actually useful: an active route, or driving with KA2
            // connected (Drive HUD + trip logging). Everything else uses the idle request.
            scope?.launch {
                combine(
                    app.navCoordinator.uiState.map { it.activeRoute != null },
                    app.ka2Repository.ble.status.map { it == BleConnectionStatus.CONNECTED },
                    // receivedAtMs guards against a frozen drive frame keeping high accuracy on.
                    app.ka2Repository.driveState.map {
                        it.enabled || (System.currentTimeMillis() - it.receivedAtMs < 5_000 && it.vEgoKph >= 4.0)
                    },
                ) { navigating, connected, driving -> navigating || (connected && driving) }
                    .distinctUntilChanged()
                    .collect { applyLocationRequest(it) }
            }
        }
    }

    private fun onLocationUpdate(loc: Location) {
        if (simulating) return
        val bearing = if (loc.hasBearing()) loc.bearing.toDouble() else null
        val speed = if (loc.hasSpeed()) loc.speed.toDouble() else 0.0
        val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 8.0
        _gpsState.value = PhoneGpsState(
            latitude = loc.latitude,
            longitude = loc.longitude,
            bearing = bearing,
            speedMps = speed,
            accuracyM = accuracy,
            hasFix = true,
        )

        val app = application as? KommuCompanionApp ?: return
        app.navCoordinator.onPhoneLocation(loc.latitude, loc.longitude, bearing, speed, accuracy)
    }

    override fun onDestroy() {
        if (::fusedClient.isInitialized && ::locationCallback.isInitialized) {
            fusedClient.removeLocationUpdates(locationCallback)
        }
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "KA2 Navigation GPS",
            NotificationManager.IMPORTANCE_LOW,
        )
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Kommu Companion Navigation")
            .setContentText("Streaming phone GPS & voice guidance for KA2")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }
}
