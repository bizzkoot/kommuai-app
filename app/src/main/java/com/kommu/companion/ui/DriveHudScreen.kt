package com.kommu.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kommu.companion.ble.*
import com.kommu.companion.nav.NavCoordinator
import com.kommu.companion.nav.formatDistance
import kotlin.math.exp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveHudScreen(
    repo: Ka2Repository,
    navCoordinator: NavCoordinator,
    onGoConnect: () -> Unit,
) {
    val bleStatus by repo.ble.status.collectAsState()
    val rawDrive by repo.driveState.collectAsState()
    val dev by repo.deviceState.collectAsState()
    val navState by navCoordinator.uiState.collectAsState()

    val smoothedDrive = rememberSmoothedDriveState(rawDrive)
    var showEventHistory by remember { mutableStateOf(false) }
    var showKa2Gps by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // Reuses the nav prefs file so the setting is included in app backups.
    val prefs = remember { context.getSharedPreferences("kommu_nav", android.content.Context.MODE_PRIVATE) }
    var showEgoCar by remember { mutableStateOf(prefs.getBoolean("show_ego_car", true)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Single-row compact Header: Status dot + Car + State + BLE Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val stateColor = if (rawDrive.enabled) Color(0xFF4ADE80) else Color(0xFF9CA3AF)
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(stateColor),
                )
                Text(
                    text = dev.carName.ifBlank { "KA2 Drive Cockpit" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = if (rawDrive.enabled) "ENGAGED" else rawDrive.state.ifBlank { "STANDBY" }.uppercase(),
                    color = stateColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                val personalityLabel = rawDrive.personality.ifBlank {
                    when (dev.longitudinalPersonality) {
                        0 -> "Aggressive"
                        1 -> if (dev.supportsLongitudinalPersonality) "Standard" else ""
                        2 -> "Relaxed"
                        else -> ""
                    }
                }
                if (personalityLabel.isNotBlank()) {
                    val pColor = when (personalityLabel.lowercase()) {
                        "relaxed" -> Color(0xFF60A5FA)
                        "aggressive" -> Color(0xFFF59E0B)
                        else -> Color(0xFF4ADE80)
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = pColor.copy(alpha = 0.16f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, pColor.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = personalityLabel,
                            color = pColor,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                }
                // MADS: brake override keeps steering engaged (firmware 5eb113878+ with MadsEnabled on)
                if (dev.madsEnabled && rawDrive.enabled && rawDrive.brakePressed) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.18f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.6f)),
                    ) {
                        Text(
                            text = "MADS · steering kept",
                            color = Color(0xFFFDE68A),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC1F2937))
                    .border(1.dp, if (showEgoCar) Color(0xFF4ADE80) else Color(0xFF4B5563), CircleShape)
                    .clickable {
                        showEgoCar = !showEgoCar
                        prefs.edit().putBoolean("show_ego_car", showEgoCar).apply()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.DirectionsCar,
                    contentDescription = if (showEgoCar) "Hide own car icon" else "Show own car icon",
                    tint = if (showEgoCar) Color(0xFF4ADE80) else Color(0xFF6B7280),
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            // KA2's own GPS (modem GNSS): green = lock, amber = has fix but stale, grey = no fix yet.
            val ka2Pos = dev.lastNavPosition
            val ka2GpsAgeMs = if ((ka2Pos?.timestampMs ?: 0L) > 0L) System.currentTimeMillis() - ka2Pos!!.timestampMs else Long.MAX_VALUE
            val ka2GpsLocked = ka2Pos?.hasFix == true && ka2GpsAgeMs <= 5_000L
            val ka2GpsColor = when {
                ka2GpsLocked -> Color(0xFF4ADE80)
                ka2Pos?.hasFix == true -> Color(0xFFF59E0B)
                else -> Color(0xFF6B7280)
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC1F2937))
                    .border(1.dp, ka2GpsColor, CircleShape)
                    .clickable { showKa2Gps = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "GPS",
                    color = ka2GpsColor,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                onClick = onGoConnect,
                shape = RoundedCornerShape(10.dp),
                color = Color.Transparent,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    when (bleStatus) {
                        BleConnectionStatus.CONNECTED -> Color(0xFF22C55E)
                        BleConnectionStatus.CONNECTING -> Color(0xFF6B7280)
                        else -> Color(0xFF4B5563)
                    },
                ),
            ) {
                Text(
                    text = when (bleStatus) {
                        BleConnectionStatus.CONNECTED -> "Connected"
                        BleConnectionStatus.CONNECTING -> "Connecting..."
                        else -> "Connect"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = when (bleStatus) {
                        BleConnectionStatus.CONNECTED -> Color(0xFF4ADE80)
                        else -> Color(0xFFE5E7EB)
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // Main Drive Visualisation Canvas with official-style centered HUD & green engaged border
        val borderColor = if (rawDrive.enabled) Color(0xFF22C55E) else Color(0xFF1F2937)
        val borderWidth = if (rawDrive.enabled) 3.dp else 1.dp

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .border(borderWidth, borderColor, RoundedCornerShape(18.dp))
                .background(Color(0xFF0B101A)),
        ) {
            FilteredRoadCanvas(
                drive = smoothedDrive,
                showEgoCar = showEgoCar,
                modifier = Modifier.fillMaxSize(),
            )

            // Compact Transparent Telemetry Overlay (Lead | Speed + MAX | DM)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp, start = 10.dp, end = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: Lead Car Follow Indicator
                val hasLead = smoothedDrive.leadOne != null
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsCar,
                        contentDescription = "Lead vehicle",
                        tint = if (hasLead) Color(0xFF4ADE80) else Color(0xFF6B7280),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = smoothedDrive.leadOne?.let { "%.1fm".format(it.dRel) } ?: "No lead",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasLead) Color(0xFFD1FAE5) else Color(0xFF9CA3AF),
                        maxLines = 1,
                    )
                }

                // Center: Compact Speed + MAX Cruise
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "${smoothedDrive.vEgoKph.toInt()}",
                        fontSize = 32.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            text = "km/h",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = Color(0xFF9CA3AF),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "MAX ${if (rawDrive.vCruiseKph > 0.5) "${rawDrive.vCruiseKph.toInt()}" else "--"}",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (rawDrive.enabled) Color(0xFF4ADE80) else Color(0xFF93C5FD),
                            )
                            if (rawDrive.experimentalMode) {
                                Text(
                                    text = "EXP",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = Color(0xFFFDE68A),
                                )
                            }
                        }
                        // OSM speed-limit ceiling (display only — set speed & cluster stay unchanged)
                        if (rawDrive.speedLimitKph != null || rawDrive.appliedCapKph != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                rawDrive.speedLimitKph?.let { limit ->
                                    Text(
                                        text = "LIMIT $limit",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        color = Color(0xFFE5E7EB),
                                        maxLines = 1,
                                    )
                                }
                                rawDrive.appliedCapKph?.let { cap ->
                                    Text(
                                        text = "CAP $cap",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (rawDrive.speedLimitActive) Color(0xFF4ADE80) else Color(0xFF9CA3AF),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Right: Driver Monitoring Indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = "Driver monitoring",
                        tint = if (rawDrive.isDriverMonitoringActive) Color(0xFF4ADE80) else Color(0xFF6B7280),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (rawDrive.isDriverMonitoringActive) "DM On" else "DM Idle",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (rawDrive.isDriverMonitoringActive) Color(0xFFD1FAE5) else Color(0xFF9CA3AF),
                        maxLines = 1,
                    )
                }
            }

            // Translucent Turn-by-Turn Nav Overlay floating below the compact telemetry bar
            val activeRoute = navState.activeRoute
            val ka2Nav = rawDrive.nav
            if (activeRoute != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 60.dp, start = 14.dp, end = 14.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xAA0F3D2E),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${formatDistance(navState.distanceToTurnM)} • ${navState.nextInstruction}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Text(
                                text = "${navState.selectedDestination?.name ?: "Destination"} • ${
                                    formatDistance(if (navState.remainingDistanceM > 0.0) navState.remainingDistanceM else activeRoute.distanceM)
                                }",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFD1FAE5),
                            )
                        }
                        IconButton(onClick = { navCoordinator.toggleMute() }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = if (navState.voiceMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                contentDescription = "Toggle Voice",
                                tint = Color(0xFF4ADE80),
                            )
                        }
                    }
                }
            } else if (ka2Nav != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 60.dp, start = 14.dp, end = 14.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xAA172536),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            text = "KA2 Nav • ${ka2Nav.primary}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }

            // Advisory steering-limit alert (KA2 lateral controller cannot hold this corner at speed)
            if (navState.steerTakeoverText.isNotBlank()) {
                val urgent = navState.steerTakeoverUrgent
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 140.dp, start = 14.dp, end = 14.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = if (urgent) Color(0xF27F1D1D) else Color(0xF278350F),
                    border = androidx.compose.foundation.BorderStroke(2.dp, if (urgent) Color(0xFFEF4444) else Color(0xFFF59E0B)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = navState.steerTakeoverText,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1,
                        )
                        Text(
                            text = navState.steerTakeoverDetail,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (urgent) Color(0xFFFECACA) else Color(0xFFFDE68A),
                            maxLines = 2,
                        )
                    }
                }
            }

            // Standby / Off-road hint
            if (rawDrive.path.x.isEmpty()) {
                Text(
                    text = if (bleStatus == BleConnectionStatus.CONNECTED)
                        "Off-road standby • Road model activates when driving"
                    else
                        "Connect KA2 to view live road model",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9CA3AF),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 118.dp),
                )
            }

            // Curved Lane Hug + live steeringDemand arc overlay
            // The settings stream only runs while the settings channel is selected, so this tab
            // never receives the echoed DrivePathOffset; keep it local and re-seed when it changes.
            val serverOffset = dev.drivePathOffset.toDoubleOrNull() ?: 0.0
            var pathOffset by remember(serverOffset) { mutableStateOf(serverOffset) }
            val hugEnabled = bleStatus == BleConnectionStatus.CONNECTED && dev.supportsDrivePathOffset
            val setPathOffset: (Double) -> Unit = { next ->
                val clamped = kotlin.math.round(next.coerceIn(-0.25, 0.25) * 100.0) / 100.0
                pathOffset = clamped
                repo.saveConfig(mapOf("DrivePathOffset" to if (clamped == 0.0) "0.0" else "%.2f".format(clamped)))
            }
            LaneHugArcOverlay(
                pathOffset = pathOffset,
                steeringDemand = smoothedDrive.steeringDemand,
                enabled = hugEnabled,
                barScale = if (showEgoCar) 1f else 1.3f,
                onNudge = { delta -> setPathOffset(pathOffset + delta) },
                onReset = { setPathOffset(0.0) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 6.dp),
            )
        }

        // Alerts Card (if active) — prominence scaled by alertSize (full / mid / small)
        if (rawDrive.alertText1.isNotBlank() || rawDrive.alertText2.isNotBlank()) {
            val alertSizeLower = rawDrive.alertSize.lowercase()
            val alertPadding = when (alertSizeLower) {
                "full" -> 16.dp
                "small" -> 7.dp
                else -> 10.dp
            }
            val alertBg = when (alertSizeLower) {
                "full" -> Color(0xFF7F1D1D)
                "small" -> Color(0xFF2B1A1A)
                else -> Color(0xFF3B1D1D)
            }
            val alertTitleStyle = when (alertSizeLower) {
                "full" -> MaterialTheme.typography.titleMedium
                "small" -> MaterialTheme.typography.labelLarge
                else -> MaterialTheme.typography.titleSmall
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = alertBg),
            ) {
                Column(modifier = Modifier.padding(alertPadding)) {
                    if (rawDrive.alertText1.isNotBlank()) {
                        Text(
                            rawDrive.alertText1,
                            style = alertTitleStyle,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                    if (rawDrive.alertText2.isNotBlank()) {
                        Text(
                            rawDrive.alertText2,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFECACA),
                        )
                    }
                }
            }
        }

        // Quick In-Car Action Chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val isConnected = bleStatus == BleConnectionStatus.CONNECTED
            val quiet = dev.toggles["QuietMode"] == true
            val hasCondExp = dev.toggles.containsKey("ConditionalExperimentalMode")
            val condExp = dev.toggles["ConditionalExperimentalMode"] == true
            FilterChip(
                selected = quiet,
                onClick = { repo.setToggle("QuietMode", !quiet) },
                enabled = isConnected,
                label = { Text("Quiet Mode") },
                modifier = Modifier.weight(1f),
            )
            if (hasCondExp) {
                FilterChip(
                    selected = condExp,
                    onClick = { repo.setToggle("ConditionalExperimentalMode", !condExp) },
                    enabled = isConnected,
                    label = { Text("Cond. Exp") },
                    modifier = Modifier.weight(1f),
                )
            }
            AssistChip(
                onClick = { navCoordinator.toggleMute() },
                leadingIcon = { Icon(Icons.Default.DirectionsCar, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(if (navState.voiceMuted) "TTS Off" else "TTS On") },
            )
            AssistChip(
                onClick = { showEventHistory = true },
                label = {
                    val count = rawDrive.eventHistory.size
                    Text(if (count > 0) "Events ($count)" else "Events")
                },
            )
        }
    }

    if (showKa2Gps) {
        val ka2Pos = dev.lastNavPosition
        val ageSec = if ((ka2Pos?.timestampMs ?: 0L) > 0L) {
            ((System.currentTimeMillis() - ka2Pos!!.timestampMs) / 1000).coerceAtLeast(0)
        } else null
        AlertDialog(
            onDismissRequest = { showKa2Gps = false },
            title = { Text("KA2 GPS") },
            text = {
                Text(
                    when {
                        ka2Pos == null ->
                            "KA2 has not reported a position yet.\n\n" +
                            "KA2 gets its GPS from its LTE modem (Quectel EC25), not the phone. " +
                            "It needs sky view and can take 30 s–2 min to lock outdoors."
                        ka2Pos.hasFix ->
                            "Locked · %.5f, %.5f\n".format(ka2Pos.latitude, ka2Pos.longitude) +
                            "Accuracy ±%.0f m".format(ka2Pos.accuracyM ?: 0.0) +
                            (ageSec?.let { " · %d s ago".format(it) } ?: "") +
                            (ka2Pos.speedMps?.let { " · %.1f m/s".format(it) } ?: "") +
                            "\n\nPhone GPS is still the navigation source."
                        else ->
                            "KA2 reports no satellite fix yet" +
                            (ageSec?.let { " (last position %d s ago)".format(it) } ?: "") +
                            ".\n\nThe receiver needs sky view; without a SIM there is no A-GPS, so a cold start takes 30 s–2 min outdoors."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = { showKa2Gps = false }) { Text("Close") }
            },
        )
    }

    if (showEventHistory) {
        ModalBottomSheet(
            onDismissRequest = { showEventHistory = false },
            containerColor = Color(0xFF111827),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Recent KA2 Events",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                if (rawDrive.eventHistory.isEmpty()) {
                    Text(
                        text = "No recent NO_ENTRY or disable events reported by KA2.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF),
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                } else {
                    rawDrive.eventHistory.forEach { ev ->
                        val statusColor = when {
                            ev.alertStatus.contains("CRITICAL", ignoreCase = true) ||
                                ev.alertStatus.contains("IMMEDIATE", ignoreCase = true) -> Color(0xFFFCA5A5)
                            ev.alertStatus.contains("USER", ignoreCase = true) ||
                                ev.alertStatus.contains("SOFT", ignoreCase = true) -> Color(0xFFFDE68A)
                            else -> Color(0xFF93C5FD)
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF1F2937),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = ev.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = ev.alertStatus.ifBlank { "event" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                    )
                                    if (ev.lastSeenAt.isNotBlank()) {
                                        Text(
                                            text = ev.lastSeenAt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF9CA3AF),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

/**
 * Exponentially interpolates incoming BLE telemetry at ~60fps so lane lines,
 * path ribbon, lead cars, and speed don't jump or flicker on BLE jitter.
 */
@Composable
private fun rememberSmoothedDriveState(target: Ka2DriveState): Ka2DriveState {
    val latestTarget by rememberUpdatedState(target)
    var smoothed by remember { mutableStateOf(target) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (lastNanos == 0L) 0.016f else ((now - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNanos = now
                val t = latestTarget
                val cur = smoothed

                val alphaFast = 1.0 - exp((-dt * 12f).toDouble())
                val alphaRoad = 1.0 - exp((-dt * 9f).toDouble())

                smoothed = cur.copy(
                    enabled = t.enabled,
                    state = t.state,
                    experimentalMode = t.experimentalMode,
                    isDriverMonitoringActive = t.isDriverMonitoringActive,
                    vEgoKph = lerpDouble(cur.vEgoKph, t.vEgoKph, alphaFast),
                    vCruiseKph = t.vCruiseKph,
                    steeringDemand = lerpDouble(cur.steeringDemand, t.steeringDemand, alphaFast),
                    alertText1 = t.alertText1,
                    alertText2 = t.alertText2,
                    alertStatus = t.alertStatus,
                    alertSize = t.alertSize,
                    personality = t.personality,
                    cameraHeightM = t.cameraHeightM,
                    eventHistory = t.eventHistory,
                    leadOne = lerpLead(cur.leadOne, t.leadOne, alphaRoad),
                    leadTwo = lerpLead(cur.leadTwo, t.leadTwo, alphaRoad),
                    path = lerpPolyline(cur.path, t.path, alphaRoad),
                    laneLines = List(maxOf(cur.laneLines.size, t.laneLines.size)) { i ->
                        lerpPolyline(
                            cur.laneLines.getOrElse(i) { ModelPolyline() },
                            t.laneLines.getOrElse(i) { ModelPolyline() },
                            alphaRoad,
                        )
                    },
                    laneProbs = List(maxOf(cur.laneProbs.size, t.laneProbs.size)) { i ->
                        lerpDouble(cur.laneProbs.getOrElse(i) { 0.0 }, t.laneProbs.getOrElse(i) { 0.0 }, alphaRoad)
                    },
                    roadEdges = List(maxOf(cur.roadEdges.size, t.roadEdges.size)) { i ->
                        lerpPolyline(
                            cur.roadEdges.getOrElse(i) { ModelPolyline() },
                            t.roadEdges.getOrElse(i) { ModelPolyline() },
                            alphaRoad,
                        )
                    },
                    nav = t.nav,
                    speedLimitKph = t.speedLimitKph,
                    appliedCapKph = t.appliedCapKph,
                    speedLimitActive = t.speedLimitActive,
                    controlsAllowed = t.controlsAllowed,
                    pandaFaults = t.pandaFaults,
                    safetyTxBlocked = t.safetyTxBlocked,
                    gasPressed = t.gasPressed,
                    brakePressed = t.brakePressed,
                )
            }
        }
    }
    return smoothed
}

private const val LANE_LINE_MIN_PROB = 0.15

// model lane-line head falls back to a near-straight prior (~0.01) on sharp/low-marking bends
internal fun laneLineAlpha(prob: Double): Float {
    if (prob < LANE_LINE_MIN_PROB) return 0f
    return prob.coerceIn(0.0, 1.0).toFloat() * 0.9f
}

private fun lerpDouble(a: Double, b: Double, alpha: Double): Double = a + (b - a) * alpha

private fun lerpLead(cur: LeadVehicle?, target: LeadVehicle?, alpha: Double): LeadVehicle? {
    if (target == null) return null
    if (cur == null) return target
    return LeadVehicle(
        status = target.status,
        dRel = lerpDouble(cur.dRel, target.dRel, alpha),
        yRel = lerpDouble(cur.yRel, target.yRel, alpha),
    )
}

private fun lerpPolyline(cur: ModelPolyline, target: ModelPolyline, alpha: Double): ModelPolyline {
    if (target.x.isEmpty() || target.y.isEmpty()) return ModelPolyline()
    if (cur.x.size != target.x.size || cur.y.size != target.y.size) return target
    val n = minOf(target.x.size, target.y.size)
    return ModelPolyline(
        x = List(n) { i -> lerpDouble(cur.x[i], target.x[i], alpha) },
        y = List(n) { i -> lerpDouble(cur.y[i], target.y[i], alpha) },
        z = List(n) { i -> lerpDouble(cur.z.getOrElse(i) { 0.0 }, target.z.getOrElse(i) { 0.0 }, alpha) },
    )
}

/**
 * Upsamples the 8-point BLE-resampled polyline to ~24 smooth points via Catmull-Rom
 * and clips/interpolates the near start at xNear so lines extend cleanly to the ego car.
 */
private fun smoothAndClipPolyline(poly: ModelPolyline, xNear: Double = 1.6, stepsPerSeg: Int = 3): ModelPolyline {
    val n = minOf(poly.x.size, poly.y.size)
    if (n < 2) return poly

    // 1. Catmull-Rom upsampling
    val upX = ArrayList<Double>(n * stepsPerSeg)
    val upY = ArrayList<Double>(n * stepsPerSeg)
    val upZ = ArrayList<Double>(n * stepsPerSeg)
    for (i in 0 until n - 1) {
        val i0 = maxOf(0, i - 1)
        val i1 = i
        val i2 = i + 1
        val i3 = minOf(n - 1, i + 2)
        val z0 = poly.z.getOrElse(i0) { 0.0 }
        val z1 = poly.z.getOrElse(i1) { 0.0 }
        val z2 = poly.z.getOrElse(i2) { 0.0 }
        val z3 = poly.z.getOrElse(i3) { 0.0 }

        for (s in 0 until stepsPerSeg) {
            val t = s.toDouble() / stepsPerSeg
            upX.add(catmullRom(poly.x[i0], poly.x[i1], poly.x[i2], poly.x[i3], t))
            upY.add(catmullRom(poly.y[i0], poly.y[i1], poly.y[i2], poly.y[i3], t))
            upZ.add(catmullRom(z0, z1, z2, z3, t))
        }
    }
    upX.add(poly.x[n - 1])
    upY.add(poly.y[n - 1])
    upZ.add(poly.z.getOrElse(n - 1) { 0.0 })

    // 2. Clip/interpolate at xNear so the line doesn't cut off halfway up the screen
    val clippedX = ArrayList<Double>(upX.size)
    val clippedY = ArrayList<Double>(upY.size)
    val clippedZ = ArrayList<Double>(upZ.size)
    for (i in upX.indices) {
        val x = upX[i]
        val y = upY[i]
        val z = upZ[i]
        if (x >= xNear) {
            if (clippedX.isEmpty() && i > 0 && upX[i - 1] < xNear) {
                val dx = x - upX[i - 1]
                val frac = if (dx > 1e-4) (xNear - upX[i - 1]) / dx else 0.0
                clippedX.add(xNear)
                clippedY.add(lerpDouble(upY[i - 1], y, frac))
                clippedZ.add(lerpDouble(upZ[i - 1], z, frac))
            }
            clippedX.add(x)
            clippedY.add(y)
            clippedZ.add(z)
        }
    }
    return ModelPolyline(clippedX, clippedY, clippedZ)
}

private fun catmullRom(p0: Double, p1: Double, p2: Double, p3: Double, t: Double): Double {
    val t2 = t * t
    val t3 = t2 * t
    return 0.5 * (
        (2.0 * p1) +
            (-p0 + p2) * t +
            (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2 +
            (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3
        )
}

@Composable
private fun FilteredRoadCanvas(
    drive: Ka2DriveState,
    showEgoCar: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val horizonY = h * 0.04f
        val xNear = 1.6

        // Continuous sky-to-road background gradient (no hard seam at horizon)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF0A0F1A), Color(0xFF151F2E), Color(0xFF0F1520)),
                startY = 0f,
                endY = h,
            ),
            size = Size(w, h),
        )

        // Perspective projection: xNear maps to bottom of canvas (y = h), far x approaches horizonY
        fun project(xM: Double, yM: Double, zM: Double = 0.0): Offset? {
            if (xM < xNear - 0.05) return null
            val x = xM.toFloat()
            val scale = (w * 0.62f) / (x + 0.6f)
            val px = (w / 2f) + (yM.toFloat() * scale)
            val depthFrac = ((xNear.toFloat() + 1.8f) / (x + 1.8f)).coerceIn(0f, 1f)
            val py = horizonY + ((h - horizonY) * depthFrac) - (zM.toFloat() * scale * 0.28f)
            return Offset(px, py)
        }

        val smoothPath = smoothAndClipPolyline(drive.path, xNear)
        val smoothLanes = drive.laneLines.map { smoothAndClipPolyline(it, xNear) }
        val smoothEdges = drive.roadEdges.map { smoothAndClipPolyline(it, xNear) }

        val hasModel = smoothPath.x.size >= 2 || smoothLanes.any { it.x.size >= 2 }
        if (!hasModel) {
            // Clean standby perspective road surface & dashed lane lines
            val roadPoly = Path().apply {
                moveTo(w * 0.43f, horizonY)
                lineTo(w * 0.57f, horizonY)
                lineTo(w * 0.96f, h)
                lineTo(w * 0.04f, h)
                close()
            }
            drawPath(
                path = roadPoly,
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0x332D3A4E), Color(0x55222C3B)),
                    startY = horizonY,
                    endY = h,
                ),
            )
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(22f, 20f), 0f)
            drawLine(
                color = Color(0x6694A3B8),
                start = Offset(w * 0.44f, horizonY),
                end = Offset(w * 0.16f, h),
                strokeWidth = 3f,
                pathEffect = dashEffect,
            )
            drawLine(
                color = Color(0x6694A3B8),
                start = Offset(w * 0.56f, horizonY),
                end = Offset(w * 0.84f, h),
                strokeWidth = 3f,
                pathEffect = dashEffect,
            )
        } else {
            // Shaded road surface between left & right road edges
            if (smoothEdges.size >= 2) {
                drawRoadSurface(smoothEdges[0], smoothEdges[1], horizonY, h, ::project)
            }

            // Road edges (subtle crimson)
            smoothEdges.forEach { edge ->
                drawProjectedPolyline(edge, Color(0x99EF4444), 3f, ::project)
            }

            // Lane lines (crisp white weighted by model confidence; hide low-confidence priors)
            smoothLanes.forEachIndexed { idx, line ->
                val alpha = laneLineAlpha(drive.laneProbs.getOrElse(idx) { 0.5 })
                if (alpha > 0f) {
                    drawProjectedPolyline(line, Color.White.copy(alpha = alpha), 4.5f, ::project)
                }
            }

            // Path ribbon (green when engaged, blue when standby)
            val pathTop = if (drive.enabled) Color(0x334ADE80) else Color(0x2260A5FA)
            val pathBottom = if (drive.enabled) Color(0xAA22C55E) else Color(0x883B82F6)
            drawPathRibbon(
                poly = smoothPath,
                brush = Brush.verticalGradient(colors = listOf(pathTop, pathBottom), startY = horizonY, endY = h),
                project = ::project,
            )
        }

        // Same physical car width (1.75 m) as the lane/path projection keeps the ego and
        // lead cars at the real scale relative to lane width; lead size scales with distance.
        val carWidthM = 1.75f
        fun carScaleAt(xM: Float): Float {
            val pxPerM = (w * 0.62f) / (xM + 0.6f)
            return (carWidthM * pxPerM) / 74f
        }

        val egoScale = carScaleAt(xNear.toFloat())

        // Lead vehicles (draw secondary first, then primary)
        drive.leadTwo?.let { lead ->
            val leadX = lead.dRel.toFloat().coerceAtLeast(xNear.toFloat())
            project(leadX.toDouble(), -lead.yRel)?.let { pt ->
                drawSimple2dCar(
                    centerBottom = pt,
                    scale = carScaleAt(leadX).coerceIn(0.08f, egoScale),
                    bodyColor = Color(0xFFD97706),
                    accentColor = Color(0xFFFCD34D),
                )
            }
        }
        drive.leadOne?.let { lead ->
            val leadX = lead.dRel.toFloat().coerceAtLeast(xNear.toFloat())
            project(leadX.toDouble(), -lead.yRel)?.let { pt ->
                drawSimple2dCar(
                    centerBottom = pt,
                    scale = carScaleAt(leadX).coerceIn(0.08f, egoScale),
                    bodyColor = Color(0xFFE5E7EB),
                    accentColor = if (drive.enabled) Color(0xFF4ADE80) else Color(0xFF60A5FA),
                )
            }
        }

        // Ego car matches projected lane width at bottom; lower body is cropped below the
        // canvas edge. Visible height is ~45% lower than before (~34% -> ~19% of canvas height).
        if (showEgoCar) {
            val egoCarH = 104f * egoScale
            val maxVisibleEgoH = h * 0.34f * 0.55f
            val egoBottomY = h + (egoCarH - maxVisibleEgoH).coerceAtLeast(0f)
            drawSimple2dCar(
                centerBottom = Offset(w / 2f, egoBottomY),
                scale = egoScale,
                bodyColor = Color(0xFFB8C4D4),
                accentColor = if (drive.enabled) Color(0xFF22C55E) else Color(0xFF3B82F6),
            )
        }
    }
}

private fun DrawScope.drawRoadSurface(
    leftEdge: ModelPolyline,
    rightEdge: ModelPolyline,
    horizonY: Float,
    h: Float,
    project: (Double, Double, Double) -> Offset?,
) {
    val nL = minOf(leftEdge.x.size, leftEdge.y.size)
    val nR = minOf(rightEdge.x.size, rightEdge.y.size)
    if (nL < 2 || nR < 2) return
    val leftPts = (0 until nL).mapNotNull { i ->
        project(leftEdge.x[i], leftEdge.y[i], leftEdge.z.getOrElse(i) { 0.0 })
    }
    val rightPts = (0 until nR).mapNotNull { i ->
        project(rightEdge.x[i], rightEdge.y[i], rightEdge.z.getOrElse(i) { 0.0 })
    }
    if (leftPts.size < 2 || rightPts.size < 2) return
    val poly = Path().apply {
        moveTo(leftPts.first().x, leftPts.first().y)
        for (i in 1 until leftPts.size) lineTo(leftPts[i].x, leftPts[i].y)
        for (i in rightPts.lastIndex downTo 0) lineTo(rightPts[i].x, rightPts[i].y)
        close()
    }
    drawPath(
        path = poly,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0x22334155), Color(0x66273244)),
            startY = horizonY,
            endY = h,
        ),
    )
}

private fun DrawScope.drawProjectedPolyline(
    poly: ModelPolyline,
    color: Color,
    strokeWidth: Float,
    project: (Double, Double, Double) -> Offset?,
) {
    val n = minOf(poly.x.size, poly.y.size)
    if (n < 2) return
    val p = Path()
    var started = false
    for (i in 0 until n) {
        val z = poly.z.getOrElse(i) { 0.0 }
        val pt = project(poly.x[i], poly.y[i], z) ?: continue
        if (!started) {
            p.moveTo(pt.x, pt.y)
            started = true
        } else {
            p.lineTo(pt.x, pt.y)
        }
    }
    if (started) {
        drawPath(
            path = p,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun DrawScope.drawPathRibbon(
    poly: ModelPolyline,
    brush: Brush,
    project: (Double, Double, Double) -> Offset?,
) {
    val n = minOf(poly.x.size, poly.y.size)
    if (n < 2) return
    val leftPts = ArrayList<Offset>(n)
    val rightPts = ArrayList<Offset>(n)
    for (i in 0 until n) {
        val x = poly.x[i]
        val y = poly.y[i]
        val z = poly.z.getOrElse(i) { 0.0 }
        val l = project(x, y - 0.85, z) ?: continue
        val r = project(x, y + 0.85, z) ?: continue
        leftPts.add(l)
        rightPts.add(r)
    }
    if (leftPts.size >= 2) {
        val ribbon = Path().apply {
            moveTo(leftPts.first().x, leftPts.first().y)
            for (i in 1 until leftPts.size) lineTo(leftPts[i].x, leftPts[i].y)
            for (i in rightPts.lastIndex downTo 0) lineTo(rightPts[i].x, rightPts[i].y)
            close()
        }
        drawPath(ribbon, brush = brush)
    }
}

/**
 * Clean, minimal 2D top-down/rear-angled car silhouette without distracting details.
 */
private fun DrawScope.drawSimple2dCar(
    centerBottom: Offset,
    scale: Float,
    bodyColor: Color,
    accentColor: Color,
) {
    val carW = 74f * scale
    val carH = 104f * scale
    val left = centerBottom.x - carW / 2f
    val top = centerBottom.y - carH

    // Ground shadow
    drawRoundRect(
        color = Color(0x66000000),
        topLeft = Offset(left - 4f * scale, top + 6f * scale),
        size = Size(carW + 8f * scale, carH),
        cornerRadius = CornerRadius(18f * scale, 18f * scale),
    )

    // Main car body
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(left, top),
        size = Size(carW, carH),
        cornerRadius = CornerRadius(16f * scale, 16f * scale),
    )

    // Subtle roof/cabin contour for 2D depth
    drawRoundRect(
        color = Color(0xFF1F2937),
        topLeft = Offset(left + carW * 0.14f, top + carH * 0.24f),
        size = Size(carW * 0.72f, carH * 0.48f),
        cornerRadius = CornerRadius(10f * scale, 10f * scale),
    )

    // Subtle bottom accent bar (indicates engagement / lead tracking)
    drawRoundRect(
        color = accentColor,
        topLeft = Offset(left + carW * 0.16f, centerBottom.y - 8f * scale),
        size = Size(carW * 0.68f, 4.5f * scale),
        cornerRadius = CornerRadius(2f * scale, 2f * scale),
    )
}

@Composable
private fun LaneHugArcOverlay(
    pathOffset: Double,
    steeringDemand: Double,
    enabled: Boolean,
    barScale: Float = 1f,
    onNudge: (Double) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = when {
        pathOffset > 0.0 -> "R +%.2f m".format(pathOffset)
        pathOffset < 0.0 -> "L %.2f m".format(-pathOffset)
        else -> "CENTER"
    }
    val offsetNorm = (pathOffset / 0.25).coerceIn(-1.0, 1.0).toFloat()
    val demandNorm = steeringDemand.coerceIn(-1.0, 1.0).toFloat()
    val canLeft = enabled && pathOffset > -0.249
    val canRight = enabled && pathOffset < 0.249
    val canReset = enabled && pathOffset != 0.0

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC0B101A))
                    .border(1.dp, if (canLeft) Color(0x66FFFFFF) else Color(0x33FFFFFF), CircleShape)
                    .clickable(enabled = canLeft) { onNudge(-0.05) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronLeft,
                    contentDescription = "Hug Left",
                    tint = if (canLeft) Color.White else Color(0x889CA3AF),
                    modifier = Modifier.size(18.dp),
                )
            }

            Canvas(
                modifier = Modifier
                    .width((176f * barScale).dp)
                    .height((26f * barScale).dp)
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(enabled = canReset) { onReset() },
            ) {
                val casingW = 22.dp.toPx()
                val padX = casingW / 2f + 2.dp.toPx()
                val startX = padX
                val endX = size.width - padX
                val endY = size.height - casingW / 2f
                val ctrlX = size.width / 2f
                // Puts the arc apex exactly casingW/2 from the canvas top so the thick stroke is not clipped.
                val ctrlY = casingW - endY

                fun pointOnArc(t: Float): Offset {
                    val u = 1f - t
                    val x = u * u * startX + 2f * u * t * ctrlX + t * t * endX
                    val y = u * u * endY + 2f * u * t * ctrlY + t * t * endY
                    return Offset(x, y)
                }

                // High-contrast dark outer casing so the arc pops over both car body and cabin
                val trackPath = Path().apply {
                    moveTo(startX, endY)
                    quadraticBezierTo(ctrlX, ctrlY, endX, endY)
                }
                drawPath(
                    path = trackPath,
                    color = Color(0xCC0B101A),
                    style = Stroke(width = casingW, cap = StrokeCap.Round),
                )
                // Solid muted slate arc track
                drawPath(
                    path = trackPath,
                    color = Color(0xE6334155),
                    style = Stroke(width = 14.dp.toPx(), cap = StrokeCap.Round),
                )
                drawPath(
                    path = trackPath,
                    color = Color(0x38FFFFFF),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )

                // Reactive model steeringDemand segment from center
                if (kotlin.math.abs(demandNorm) > 0.02f) {
                    val tCenter = 0.5f
                    val tDemand = (0.5f + demandNorm * 0.5f).coerceIn(0f, 1f)
                    val tMin = minOf(tCenter, tDemand)
                    val tMax = maxOf(tCenter, tDemand)
                    val demandPath = Path()
                    val steps = 16
                    for (i in 0..steps) {
                        val t = tMin + (tMax - tMin) * (i.toFloat() / steps)
                        val pt = pointOnArc(t)
                        if (i == 0) demandPath.moveTo(pt.x, pt.y) else demandPath.lineTo(pt.x, pt.y)
                    }
                    drawPath(
                        path = demandPath,
                        color = Color(0xFF38BDF8),
                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                // Crisp center tick
                val centerPt = pointOnArc(0.5f)
                drawLine(
                    color = Color(0xE6FFFFFF),
                    start = Offset(centerPt.x, centerPt.y - 6.dp.toPx()),
                    end = Offset(centerPt.x, centerPt.y + 6.dp.toPx()),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )

                // Manual Lane Hug target knob along the arc
                val knobPt = pointOnArc((0.5f + offsetNorm * 0.5f).coerceIn(0f, 1f))
                val knobColor = if (enabled) Color.White else Color(0xFFCBD5E1)
                val ringColor = when {
                    pathOffset != 0.0 && enabled -> Color(0xFF4ADE80)
                    enabled -> Color(0xFF0F172A)
                    else -> Color(0xCC0F172A)
                }
                drawCircle(color = ringColor, radius = 6.5.dp.toPx(), center = knobPt)
                drawCircle(color = knobColor, radius = 4.2.dp.toPx(), center = knobPt)
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0xCC0B101A))
                    .border(1.dp, if (canRight) Color(0x66FFFFFF) else Color(0x33FFFFFF), CircleShape)
                    .clickable(enabled = canRight) { onNudge(0.05) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Hug Right",
                    tint = if (canRight) Color.White else Color(0x889CA3AF),
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = when {
                !enabled -> Color(0xFF94A3B8)
                pathOffset == 0.0 -> Color(0xFFE2E8F0)
                else -> Color(0xFF4ADE80)
            },
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(enabled = canReset) { onReset() }
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
