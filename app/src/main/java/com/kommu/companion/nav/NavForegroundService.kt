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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    @SuppressLint("MissingPermission")
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                onLocationUpdate(loc)
            }
        }
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        try {
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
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
