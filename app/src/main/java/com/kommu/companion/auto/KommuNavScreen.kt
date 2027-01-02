package com.kommu.companion.auto

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.core.content.ContextCompat
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.BleConstants
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.nav.NavCoordinator
import com.kommu.companion.nav.NavForegroundService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.TimeZone

/**
 * Android Auto navigation screen displaying live [NavCoordinator] routing state
 * alongside [Ka2Repository] connection/engagement status and quick actions.
 *
 * Updates are throttled to ~1 Hz to respect Android Auto template rate limits.
 */
class KommuNavScreen(
    carContext: CarContext,
    private val navCoordinator: NavCoordinator,
    private val ka2Repository: Ka2Repository,
) : Screen(carContext), DefaultLifecycleObserver {

    private var observeJob: Job? = null
    private var lastInvalidateMs: Long = 0L

    init {
        lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        // When Android Auto opens without MainActivity, nothing else starts the BLE stream or the
        // GPS service: curPage stays at None and appbridged sends no telemetry at all.
        ka2Repository.selectChannel(BleConstants.CHANNEL_VISUALISATION)
        ka2Repository.setNavPanelSubscribed(true)
        try {
            ContextCompat.startForegroundService(
                carContext,
                Intent(carContext, NavForegroundService::class.java),
            )
        } catch (_: Exception) {
            // Android 12+ blocks FGS starts from the background; the template still works.
        }
        observeJob?.cancel()
        observeJob = owner.lifecycleScope.launch {
            combine(
                navCoordinator.uiState,
                ka2Repository.ble.status,
                ka2Repository.driveState,
            ) { nav, bleStatus, drive ->
                Triple(nav.nextInstruction, nav.distanceToTurnM, Pair(bleStatus, drive.enabled))
            }.collect {
                val now = System.currentTimeMillis()
                if (now - lastInvalidateMs >= 1000L) {
                    lastInvalidateMs = now
                    invalidate()
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        observeJob?.cancel()
        observeJob = null
    }

    override fun onGetTemplate(): Template {
        val nav = navCoordinator.uiState.value
        val bleStatus = ka2Repository.ble.status.value
        val drive = ka2Repository.driveState.value
        val dev = ka2Repository.deviceState.value

        val ka2StatusLabel = when {
            bleStatus != BleConnectionStatus.CONNECTED -> "KA2 Off"
            drive.enabled -> "KA2 Engaged"
            else -> "KA2 Standby"
        }
        val ka2BgColor = when {
            bleStatus != BleConnectionStatus.CONNECTED -> CarColor.DEFAULT
            drive.enabled -> CarColor.GREEN
            else -> CarColor.BLUE
        }

        val actionStripBuilder = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(if (nav.voiceMuted) "Unmute" else "Mute")
                    .setOnClickListener {
                        navCoordinator.toggleMute()
                        invalidate()
                    }
                    .build()
            )

        if (dev.navStopCount > 1) {
            actionStripBuilder.addAction(
                Action.Builder()
                    .setTitle("Skip Stop")
                    .setOnClickListener {
                        navCoordinator.skipCurrentStop()
                        invalidate()
                    }
                    .build()
            )
        }

        if (nav.activeRoute != null || dev.navActive) {
            actionStripBuilder.addAction(
                Action.Builder()
                    .setTitle("End Route")
                    .setBackgroundColor(CarColor.RED)
                    .setOnClickListener {
                        navCoordinator.clearNavigation()
                        invalidate()
                    }
                    .build()
            )
        }

        val mapActionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(ka2StatusLabel)
                    .setBackgroundColor(ka2BgColor)
                    .build()
            )
            .build()

        val builder = NavigationTemplate.Builder()
            .setActionStrip(actionStripBuilder.build())
            .setMapActionStrip(mapActionStrip)

        val currentStepText = nav.nextInstruction.ifBlank {
            if (nav.activeRoute != null) "Following route" else ka2StatusLabel
        }
        val step = Step.Builder(currentStepText).build()
        val distanceToTurn = toCarDistance(nav.distanceToTurnM)
        val routingInfo = RoutingInfo.Builder()
            .setCurrentStep(step, distanceToTurn)
            .apply {
                if (nav.afterNextInstruction.isNotBlank()) {
                    setNextStep(Step.Builder(nav.afterNextInstruction).build())
                }
            }
            .build()
        builder.setNavigationInfo(routingInfo)

        if (nav.activeRoute != null && nav.remainingDurationSec > 0.0) {
            val etaMillis = System.currentTimeMillis() + (nav.remainingDurationSec * 1000.0).toLong()
            val estimate = TravelEstimate.Builder(
                toCarDistance(nav.remainingDistanceM),
                DateTimeWithZone.create(etaMillis, TimeZone.getDefault()),
            )
                .setRemainingTimeSeconds(nav.remainingDurationSec.toLong())
                .build()
            builder.setDestinationTravelEstimate(estimate)
        }

        return builder.build()
    }

    private fun toCarDistance(meters: Double): Distance {
        return if (meters >= 1000.0) {
            Distance.create(meters / 1000.0, Distance.UNIT_KILOMETERS)
        } else {
            Distance.create(meters.coerceAtLeast(0.0), Distance.UNIT_METERS)
        }
    }
}
