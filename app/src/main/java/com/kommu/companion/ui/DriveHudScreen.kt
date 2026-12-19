package com.kommu.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kommu.companion.ble.*
import com.kommu.companion.nav.NavCoordinator
import com.kommu.companion.nav.formatDistance
import kotlin.math.exp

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Top Header: Car + Engagement + BLE Chip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = dev.carName.ifBlank { "KA2 Drive Cockpit" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (rawDrive.enabled) "ENGAGED • ${rawDrive.state}" else "STANDBY • ${rawDrive.state.ifBlank { "offroad" }}",
                    color = if (rawDrive.enabled) Color(0xFF4ADE80) else Color(0xFF9CA3AF),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            AssistChip(
                onClick = onGoConnect,
                label = {
                    Text(
                        when (bleStatus) {
                            BleConnectionStatus.CONNECTED -> "KA2 Connected"
                            BleConnectionStatus.CONNECTING -> "Connecting..."
                            else -> "Connect KA2"
                        }
                    )
                },
            )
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
                modifier = Modifier.fillMaxSize(),
            )

            // Centered Speed, MAX Cruise, Lead Indicator & Driver Monitoring Icons
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "${smoothedDrive.vEgoKph.toInt()}",
                    fontSize = 54.sp,
                    lineHeight = 56.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = "km/h",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF9CA3AF),
                )

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left: Lead Car Follow Indicator
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(84.dp),
                    ) {
                        val hasLead = smoothedDrive.leadOne != null
                        Icon(
                            imageVector = Icons.Default.DirectionsCar,
                            contentDescription = "Lead vehicle",
                            tint = if (hasLead) Color(0xFF4ADE80) else Color(0xFF4B5563),
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = smoothedDrive.leadOne?.let { "%.1f m".format(it.dRel) } ?: "No lead",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasLead) Color(0xFFD1FAE5) else Color(0xFF6B7280),
                        )
                    }

                    // Center: MAX Cruise Set Speed
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "MAX",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9CA3AF),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (rawDrive.vCruiseKph > 0.5) "${rawDrive.vCruiseKph.toInt()}" else "--",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (rawDrive.enabled) Color(0xFF4ADE80) else Color(0xFF93C5FD),
                        )
                        if (rawDrive.experimentalMode) {
                            Text(
                                text = "EXP",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFDE68A),
                            )
                        }
                    }

                    // Right: Driver Monitoring Indicator
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.width(84.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "Driver monitoring",
                            tint = if (rawDrive.isDriverMonitoringActive) Color(0xFF4ADE80) else Color(0xFF4B5563),
                            modifier = Modifier.size(26.dp),
                        )
                        Text(
                            text = if (rawDrive.isDriverMonitoringActive) "DM Active" else "DM Idle",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (rawDrive.isDriverMonitoringActive) Color(0xFFD1FAE5) else Color(0xFF6B7280),
                        )
                    }
                }
            }

            // Translucent Turn-by-Turn Nav Overlay floating below the HUD header
            val activeRoute = navState.activeRoute
            val ka2Nav = rawDrive.nav
            if (activeRoute != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 148.dp, start = 14.dp, end = 14.dp)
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
                        .padding(top = 148.dp, start = 14.dp, end = 14.dp)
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
        }

        // Alerts Card (if active)
        if (rawDrive.alertText1.isNotBlank() || rawDrive.alertText2.isNotBlank()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF3B1D1D)),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    if (rawDrive.alertText1.isNotBlank()) {
                        Text(
                            rawDrive.alertText1,
                            style = MaterialTheme.typography.titleSmall,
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
            val condExp = dev.toggles["ConditionalExperimentalMode"] == true
            FilterChip(
                selected = quiet,
                onClick = { repo.setToggle("QuietMode", !quiet) },
                enabled = isConnected,
                label = { Text("Quiet Mode") },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = condExp,
                onClick = { repo.setToggle("ConditionalExperimentalMode", !condExp) },
                enabled = isConnected,
                label = { Text("Cond. Exp") },
                modifier = Modifier.weight(1f),
            )
            AssistChip(
                onClick = { navCoordinator.toggleMute() },
                leadingIcon = { Icon(Icons.Default.DirectionsCar, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(if (navState.voiceMuted) "TTS Off" else "TTS On") },
            )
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
                )
            }
        }
    }
    return smoothed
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
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val horizonY = h * 0.28f
        val xNear = 1.6

        // Sky & Road background gradients
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF0A0F1A), Color(0xFF131B28)),
                startY = 0f,
                endY = horizonY,
            ),
            size = Size(w, horizonY),
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF182230), Color(0xFF0F1520)),
                startY = horizonY,
                endY = h,
            ),
            topLeft = Offset(0f, horizonY),
            size = Size(w, h - horizonY),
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

            // Lane lines (crisp white weighted by model confidence)
            smoothLanes.forEachIndexed { idx, line ->
                val prob = drive.laneProbs.getOrElse(idx) { 0.5 }.coerceIn(0.12, 1.0).toFloat()
                drawProjectedPolyline(line, Color.White.copy(alpha = prob * 0.9f), 4.5f, ::project)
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

        // Lead vehicles (draw secondary first, then primary)
        drive.leadTwo?.let { lead ->
            project(lead.dRel.coerceAtLeast(xNear), -lead.yRel)?.let { pt ->
                drawSimple2dCar(
                    centerBottom = pt,
                    scale = (14f / (lead.dRel.toFloat() + 9f)).coerceIn(0.28f, 0.95f),
                    bodyColor = Color(0xFFD97706),
                    accentColor = Color(0xFFFCD34D),
                )
            }
        }
        drive.leadOne?.let { lead ->
            project(lead.dRel.coerceAtLeast(xNear), -lead.yRel)?.let { pt ->
                drawSimple2dCar(
                    centerBottom = pt,
                    scale = (15f / (lead.dRel.toFloat() + 9f)).coerceIn(0.30f, 1.05f),
                    bodyColor = Color(0xFFE5E7EB),
                    accentColor = if (drive.enabled) Color(0xFF4ADE80) else Color(0xFF60A5FA),
                )
            }
        }

        // Simple, well-proportioned 2D Ego Car anchored at bottom center
        val egoScale = (w / 420f).coerceIn(0.75f, 1.25f)
        drawSimple2dCar(
            centerBottom = Offset(w / 2f, h - 14f),
            scale = egoScale,
            bodyColor = Color(0xFFE5E7EB),
            accentColor = if (drive.enabled) Color(0xFF22C55E) else Color(0xFF3B82F6),
        )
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
