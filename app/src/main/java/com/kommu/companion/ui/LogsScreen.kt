package com.kommu.companion.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.BleConstants
import com.kommu.companion.ble.Ka2HotspotConnector
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.ble.Ka2VideoDownloadState
import com.kommu.companion.ble.Ka2VideoDrive
import com.kommu.companion.logs.DriveLogEntry
import com.kommu.companion.logs.DriveLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val LOG_MANUAL_SOURCE = "log-manual-source"
private const val LOG_ASSISTED_SOURCE = "log-assisted-source"
private const val LOG_MANUAL_LAYER = "log-manual-layer"
private const val LOG_ASSISTED_LAYER = "log-assisted-layer"

@Composable
fun LogsScreen(
    logStore: DriveLogStore,
    repo: Ka2Repository,
) {
    val savedLogs by logStore.logs.collectAsState()
    val activeTrip by logStore.activeTrip.collectAsState()
    val bleStatus by repo.ble.status.collectAsState()
    val videoState by repo.videoState.collectAsState()

    val allTrips = remember(activeTrip, savedLogs) {
        if (activeTrip != null) listOf(activeTrip!!) + savedLogs else savedLogs
    }

    var selectedId by remember { mutableStateOf<String?>(null) }
    val selectedTrip = remember(allTrips, selectedId) {
        allTrips.firstOrNull { it.id == selectedId } ?: allTrips.firstOrNull()
    }
    var showPicker by remember { mutableStateOf(false) }
    var showKa2Browser by remember { mutableStateOf(false) }
    // In-app replay of a downloaded clip (ExoPlayer + telemetry overlay); null = not replaying.
    var replay by remember { mutableStateOf<ReplayRequest?>(null) }

    replay?.let { req ->
        VideoReplayScreen(
            videoUri = req.uri,
            title = req.title,
            driveLog = savedLogs.firstOrNull { it.id == "ka2-${req.driveId}" },
            segmentStartMs = req.segmentStartMs,
            onBack = { replay = null },
        )
        return
    }

    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }

    LaunchedEffect(selectedTrip, styleReady) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        updateTripMapLayers(map, style, selectedTrip)
    }

    val ctx = LocalContext.current
    // MapView is created once and *must* be torn down: MainActivity drops this tab's composables
    // on every tab switch, so without onPause/onStop/onDestroy each visit leaks GL + a render thread.
    val mapView = remember {
        MapView(ctx).apply {
            onCreate(null)
            getMapAsync { map ->
                mapRef = map
                map.uiSettings.isCompassEnabled = true
                map.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/dark")) { style ->
                    style.addSource(GeoJsonSource(LOG_MANUAL_SOURCE, emptyFeatureCollection()))
                    style.addSource(GeoJsonSource(LOG_ASSISTED_SOURCE, emptyFeatureCollection()))
                    style.addLayer(
                        LineLayer(LOG_MANUAL_LAYER, LOG_MANUAL_SOURCE).withProperties(
                            PropertyFactory.lineColor("#38BDF8"),
                            PropertyFactory.lineWidth(5.5f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        )
                    )
                    style.addLayer(
                        LineLayer(LOG_ASSISTED_LAYER, LOG_ASSISTED_SOURCE).withProperties(
                            PropertyFactory.lineColor("#A855F7"),
                            PropertyFactory.lineWidth(6.5f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        )
                    )
                    styleReady = true
                }
            }
        }
    }
    DisposableEffect(mapView) {
        mapView.onStart()
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Restore visualisation channel and release hotspot binding when closing the KA2 browser
    DisposableEffect(showKa2Browser) {
        if (showKa2Browser) {
            repo.selectChannel(BleConstants.CHANNEL_VIDEO)
            repo.requestVideoList()
        }
        onDispose {
            if (showKa2Browser) {
                repo.closeVideoDrive()
                repo.selectChannel(BleConstants.CHANNEL_VISUALISATION)
                Ka2HotspotConnector.disconnect(ctx)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1117)),
    ) {
        // Upper Map Section
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.15f),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { mapView },
            )

            // Top Car / Trip Selector Pill
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                    .clickable(enabled = allTrips.isNotEmpty()) { showPicker = true },
                shape = RoundedCornerShape(24.dp),
                color = Color(0xDD161B22),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activeTrip != null && selectedTrip?.id == activeTrip?.id) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF4ADE80)),
                        )
                    }
                    Text(
                        text = selectedTrip?.carName ?: "No Drive Logs Yet",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (allTrips.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Select trip",
                            tint = Color(0xFF9CA3AF),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Legend (Manual vs KommuAssist)
            if (selectedTrip != null) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xCC161B22),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LegendDot(color = Color(0xFF38BDF8), label = "Manual")
                        LegendDot(color = Color(0xFFA855F7), label = "Assisted")
                    }
                }
            }

            // KA2 SD Card Dashcam & Log Sync Pill Button
            Surface(
                onClick = { showKa2Browser = true },
                shape = RoundedCornerShape(24.dp),
                color = Color(0xDD161B22),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Videocam,
                        contentDescription = "KA2 Dashcam & Logs",
                        tint = if (bleStatus == BleConnectionStatus.CONNECTED) Color(0xFF4ADE80) else Color(0xFF9CA3AF),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Dashcam",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Bottom Trip Summary Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.95f),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            color = Color(0xFF161B22),
        ) {
            if (selectedTrip == null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Default.Route,
                        contentDescription = null,
                        tint = Color(0xFF4B5563),
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No recorded drives yet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "New drives record automatically when connected to KA2, or sync past drives from KA2's SD card.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = { showKa2Browser = true },
                        enabled = bleStatus == BleConnectionStatus.CONNECTED,
                    ) {
                        Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Browse KA2 Drives & Dashcam")
                    }
                }
            } else {
                TripSummaryContent(
                    trip = selectedTrip,
                    isLive = selectedTrip.id == activeTrip?.id,
                    onDelete = {
                        logStore.deleteTrip(selectedTrip.id)
                        if (selectedId == selectedTrip.id) selectedId = null
                    },
                )
            }
        }
    }

    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Recorded Drives (${allTrips.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    allTrips.take(12).forEach { trip ->
                        val isLive = trip.id == activeTrip?.id
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedId = trip.id
                                    showPicker = false
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = if (trip.id == selectedTrip?.id) Color(0xFF1F2937) else Color(0xFF111827),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = (if (isLive) "LIVE • " else "") + formatDateHeader(trip.startTimeMs),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isLive) Color(0xFF4ADE80) else Color.White,
                                )
                                Text(
                                    text = "%.1f km • %d mins • %d%% assisted".format(
                                        trip.totalDistanceM / 1000.0,
                                        (trip.totalDurationMs / 60000L).coerceAtLeast(1L),
                                        trip.assistedDistancePct,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF9CA3AF),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPicker = false }) { Text("Close") }
            },
        )
    }

    if (showKa2Browser) {
        Ka2DrivesAndDashcamDialog(
            repo = repo,
            bleConnected = bleStatus == BleConnectionStatus.CONNECTED,
            videoDrives = videoState.drives,
            thumbnails = videoState.thumbnails,
            download = videoState.download,
            isLoadingList = videoState.isLoadingList,
            isLoadingLog = videoState.isLoadingLog,
            lastError = videoState.lastError,
            onImportedTrip = { driveId ->
                selectedId = "ka2-$driveId"
                showKa2Browser = false
            },
            onReplay = { uri, dl ->
                val drive = savedLogs.firstOrNull { it.id == "ka2-${dl.driveId}" }
                replay = ReplayRequest(
                    uri = uri,
                    title = "${dl.driveId} • Seg ${dl.segment} (${dl.camera})",
                    driveId = dl.driveId,
                    // Prefer KA2's own per-segment start timestamp; fall back to 60 s chunks.
                    segmentStartMs = drive?.segmentStartsMs?.get(dl.segment)
                        ?: drive?.startTimeMs?.plus(dl.segment * 60_000L),
                )
            },
            onDismiss = {
                videoState.download?.let { repo.cancelVideoDownload(it.transferId) }
                Ka2HotspotConnector.disconnect(ctx)
                showKa2Browser = false
            },
        )
    }
}

@Composable
private fun Ka2DrivesAndDashcamDialog(
    repo: Ka2Repository,
    bleConnected: Boolean,
    videoDrives: List<Ka2VideoDrive>,
    thumbnails: Map<String, ByteArray>,
    download: Ka2VideoDownloadState?,
    isLoadingList: Boolean,
    isLoadingLog: Boolean,
    lastError: String?,
    onImportedTrip: (String) -> Unit,
    onReplay: (Uri, Ka2VideoDownloadState) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var expandedDriveId by remember { mutableStateOf<String?>(null) }
    var httpError by remember { mutableStateOf<String?>(null) }
    var activeStream by remember { mutableStateOf<Ka2VideoDownloadState?>(null) }

    // Listen for newly imported KA2 drive log
    LaunchedEffect(Unit) {
        repo.ka2DriveLog.collect { entry ->
            val rawDriveId = entry.id.removePrefix("ka2-")
            onImportedTrip(rawDriveId)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.84f),
            shape = RoundedCornerShape(22.dp),
            color = Color(0xFF161B22),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header
                val hotspotSsid by Ka2HotspotConnector.connectedSsid.collectAsState()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "KA2 SD Card Drives",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                        Text(
                            text = if (bleConnected) "Stream dashcam clips or sync drive logs" else "Connect KA2 via BLE first",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9CA3AF),
                        )
                        hotspotSsid?.let { ssid ->
                            Spacer(Modifier.height(4.dp))
                            Surface(
                                color = Color(0xFF14532D).copy(alpha = 0.7f),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = "KA2 Wi-Fi Connected ($ssid)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF86EFAC),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Row {
                        IconButton(onClick = { repo.requestVideoList() }, enabled = bleConnected) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF9CA3AF))
                        }
                    }
                }

                if (!bleConnected) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Connect to KA2 via BLE to browse SD card drives and dashcam clips.", color = Color(0xFF9CA3AF))
                    }
                } else {
                    if (isLoadingList || isLoadingLog) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Color(0xFF4ADE80))
                    }
                    if (!lastError.isNullOrBlank() || !httpError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFF3B1D1D),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = httpError ?: lastError ?: "",
                                color = Color(0xFFFECACA),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    // Active Clip Card (clean non-wrapping layout)
                    download?.let { dl ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF1E293B),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${dl.driveId} • Seg ${dl.segment} (${dl.camera})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    IconButton(
                                        onClick = { repo.cancelVideoDownload(dl.transferId) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Color(0xFF9CA3AF), modifier = Modifier.size(18.dp))
                                    }
                                }
                                Text(
                                    text = "Status: ${dl.phase}" + if (dl.totalBytes > 0) " • ${dl.totalBytes / (1024 * 1024)} MB" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFD1D5DB),
                                )
                                if (!dl.ssid.isNullOrBlank()) {
                                    Text(
                                        text = "Wi-Fi: ${dl.ssid}  (PW: ${dl.password.orEmpty()})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF93C5FD),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (dl.phase == "ready" && !dl.baseUrl.isNullOrBlank() && !dl.token.isNullOrBlank()) {
                                        Button(
                                            onClick = {
                                                httpError = null
                                                activeStream = dl
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Stream", maxLines = 1, softWrap = false)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                httpError = null
                                                scope.launch {
                                                    val connRes = Ka2HotspotConnector.ensureConnected(
                                                        ctx,
                                                        dl.baseUrl,
                                                        dl.ssid,
                                                        dl.password,
                                                    )
                                                    if (connRes.isFailure) {
                                                        httpError = connRes.exceptionOrNull()?.message
                                                        return@launch
                                                    }
                                                    val res = downloadClipFromHotspot(ctx, dl) { bytes ->
                                                        repo.updateVideoDownloadProgress(bytes, phase = "downloading")
                                                    }
                                                    res.onSuccess { uri ->
                                                        repo.updateVideoDownloadProgress(dl.totalBytes, localPath = uri.toString(), phase = "saved")
                                                        onReplay(uri, dl)
                                                    }.onFailure { err ->
                                                        httpError = "Save failed: ${err.message}"
                                                    }
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Save MP4", maxLines = 1, softWrap = false)
                                        }
                                    } else if (dl.phase == "saved" && !dl.localPath.isNullOrBlank()) {
                                        Button(
                                            onClick = { onReplay(Uri.parse(dl.localPath), dl) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Play Saved Clip", maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (videoDrives.isEmpty() && !isLoadingList) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No drives found on KA2 SD card (minimum 2 segments per drive).",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF9CA3AF),
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(videoDrives, key = { it.driveId }) { drive ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF111827),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = drive.driveId,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1F2937)) {
                                                Text(
                                                    text = "${drive.segments.size} segs",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFFD1D5DB),
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            OutlinedButton(
                                                onClick = { repo.requestDriveLog(drive.driveId) },
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Load Map Log", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                            }
                                            Button(
                                                onClick = {
                                                    if (expandedDriveId == drive.driveId) {
                                                        expandedDriveId = null
                                                        repo.closeVideoDrive()
                                                    } else {
                                                        expandedDriveId = drive.driveId
                                                        repo.openVideoDrive(drive.driveId)
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(
                                                    if (expandedDriveId == drive.driveId) "Hide Clips" else "Dashcam Clips",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }

                                        if (expandedDriveId == drive.driveId) {
                                            HorizontalDivider(color = Color(0xFF1F2937))
                                            drive.segments.forEach { seg ->
                                                val thumbBytes = thumbnails["${drive.driveId}__${seg.segment}__road"]
                                                    ?: thumbnails["${drive.driveId}__${seg.segment}__wide"]
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    ) {
                                                        if (thumbBytes != null) {
                                                            val bmp = remember(thumbBytes) {
                                                                BitmapFactory.decodeByteArray(thumbBytes, 0, thumbBytes.size)
                                                            }
                                                            if (bmp != null) {
                                                                Image(
                                                                    bitmap = bmp.asImageBitmap(),
                                                                    contentDescription = null,
                                                                    contentScale = ContentScale.Crop,
                                                                    modifier = Modifier
                                                                        .size(width = 72.dp, height = 42.dp)
                                                                        .clip(RoundedCornerShape(8.dp)),
                                                                )
                                                            }
                                                        } else {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(width = 72.dp, height = 42.dp)
                                                                    .clip(RoundedCornerShape(8.dp))
                                                                    .background(Color(0xFF1F2937)),
                                                            )
                                                        }
                                                        Text("Seg ${seg.segment}", color = Color.White, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                                    }
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        if (seg.hasRoad) {
                                                            FilledTonalButton(
                                                                onClick = { repo.requestVideoDownload(drive.driveId, seg.segment, "road") },
                                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                            ) {
                                                                Text("Road", style = MaterialTheme.typography.labelMedium)
                                                            }
                                                        }
                                                        if (seg.hasWide) {
                                                            FilledTonalButton(
                                                                onClick = { repo.requestVideoDownload(drive.driveId, seg.segment, "wide") },
                                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                            ) {
                                                                Text("Wide", style = MaterialTheme.typography.labelMedium)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    activeStream?.let { dl ->
        DashcamStreamPlayerDialog(
            dl = dl,
            onError = { msg ->
                httpError = msg
                activeStream = null
            },
            onDismiss = { activeStream = null },
        )
    }
}

@Composable
private fun DashcamStreamPlayerDialog(
    dl: Ka2VideoDownloadState,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val baseUrl = dl.baseUrl.orEmpty()
    val streamUrl = "$baseUrl/video/download/${dl.transferId}?token=${dl.token}"
    var statusText by remember { mutableStateOf("Connecting to KA2 Wi-Fi (${dl.ssid ?: "hotspot"})...") }
    var serverReady by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var retryKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(streamUrl, retryKey) {
        serverReady = false
        buffering = true
        statusText = "Connecting to KA2 Wi-Fi (${dl.ssid ?: "hotspot"})..."
        val res = Ka2HotspotConnector.ensureConnected(ctx, baseUrl, dl.ssid, dl.password)
        if (res.isFailure) {
            onError(res.exceptionOrNull()?.message ?: "Failed to connect to KA2 Wi-Fi")
            return@LaunchedEffect
        }
        statusText = "Buffering video stream..."
        serverReady = true
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF161B22),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${dl.driveId} • Seg ${dl.segment} (${dl.camera})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFF9CA3AF))
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    if (serverReady) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { context ->
                                VideoView(context).apply {
                                    val controller = MediaController(context)
                                    controller.setAnchorView(this)
                                    setMediaController(controller)
                                    setOnPreparedListener { mp ->
                                        buffering = false
                                        mp.isLooping = false
                                        start()
                                    }
                                    setOnErrorListener { _, what, extra ->
                                        buffering = false
                                        onError("Stream failed ($what/$extra). KA2 session may have expired — tap Road/Wide again.")
                                        true
                                    }
                                    setVideoURI(Uri.parse(streamUrl))
                                }
                            },
                        )
                    }
                    if (!serverReady || buffering) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(16.dp),
                        ) {
                            CircularProgressIndicator(color = Color(0xFF4ADE80))
                            Text(statusText, color = Color(0xFFD1D5DB), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { retryKey++ }) { Text("Retry") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

private suspend fun downloadClipFromHotspot(
    context: Context,
    dl: Ka2VideoDownloadState,
    onProgress: (Long) -> Unit,
): Result<Uri> = withContext(Dispatchers.IO) {
    runCatching {
        val url = URL("${dl.baseUrl}/video/download/${dl.transferId}?token=${dl.token}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 30000
        }
        try {
        val code = conn.responseCode
        if (code !in 200..299) error("HTTP $code")

        val fileName = "${dl.driveId}_seg${dl.segment}_${dl.camera}.mp4"
        val resolver = context.contentResolver
        val uri: Uri
        val outStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KommuDashcam")
            }
            uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            resolver.openOutputStream(uri) ?: error("Cannot open output stream")
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "KommuDashcam").apply { mkdirs() }
            val outFile = File(dir, fileName)
            uri = Uri.fromFile(outFile)
            outFile.outputStream()
        }

        var totalRead = 0L
        outStream.use { out ->
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    totalRead += n
                    onProgress(totalRead)
                }
            }
        }
        uri
        } finally {
            conn.disconnect()
        }
    }
}

private data class ReplayRequest(
    val uri: Uri,
    val title: String,
    val driveId: String,
    val segmentStartMs: Long?,
)

@Composable
private fun TripSummaryContent(
    trip: DriveLogEntry,
    isLive: Boolean,
    onDelete: () -> Unit,
) {
    val totalKm = trip.totalDistanceM / 1000.0
    val assistedKm = trip.assistedDistanceM / 1000.0
    val totalMins = (trip.totalDurationMs / 60000L).coerceAtLeast(1L)
    val assistedMins = (trip.assistedDurationMs / 60000L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isLive) "Live Drive • Recording" else formatDateHeader(trip.startTimeMs),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isLive) Color(0xFF4ADE80) else Color(0xFF9CA3AF),
                    fontWeight = FontWeight.SemiBold,
                )
                if (!isLive) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete trip",
                            tint = Color(0xFF6B7280),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = Color(0xFF9CA3AF))
                    Column {
                        Text(trip.startLabel, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Start", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                    }
                }
                Text(
                    text = formatTime(trip.startTimeMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFD1D5DB),
                )
            }

            Text(
                text = "%.1f km • %d mins".format(totalKm, totalMins),
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF9CA3AF),
                modifier = Modifier.padding(start = 34.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = Color(0xFF9CA3AF))
                    Column {
                        Text(trip.endLabel, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("End", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                    }
                }
                Text(
                    text = formatTime(trip.endTimeMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFFD1D5DB),
                )
            }
        }

        HorizontalDivider(color = Color(0xFF262C3A))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Assisted by KommuAssist",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("DISTANCE", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                    Text(
                        text = "${trip.assistedDistancePct}%",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFA855F7),
                    )
                    LinearProgressIndicator(
                        progress = { trip.assistedDistancePct / 100f },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFFA855F7),
                        trackColor = Color(0xFF262C3A),
                    )
                    Text(
                        text = "%.1f km of %.1f km".format(assistedKm, totalKm),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("DURATION", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                    Text(
                        text = "${trip.assistedDurationPct}%",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFA855F7),
                    )
                    LinearProgressIndicator(
                        progress = { trip.assistedDurationPct / 100f },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                        color = Color(0xFFA855F7),
                        trackColor = Color(0xFF262C3A),
                    )
                    Text(
                        text = "$assistedMins mins of $totalMins mins",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

private fun updateTripMapLayers(
    map: MapLibreMap,
    style: Style,
    trip: DriveLogEntry?,
) {
    val manualSrc = style.getSourceAs<GeoJsonSource>(LOG_MANUAL_SOURCE) ?: return
    val assistedSrc = style.getSourceAs<GeoJsonSource>(LOG_ASSISTED_SOURCE) ?: return
    if (trip == null || trip.points.size < 2) {
        manualSrc.setGeoJson(emptyFeatureCollection())
        assistedSrc.setGeoJson(emptyFeatureCollection())
        return
    }

    val manualFeatures = JSONArray()
    val assistedFeatures = JSONArray()

    var currentCoords = JSONArray()
    var currentEngaged = trip.points.first().engaged

    fun flushSegment() {
        if (currentCoords.length() >= 2) {
            val feature = JSONObject().apply {
                put("type", "Feature")
                put(
                    "geometry",
                    JSONObject().apply {
                        put("type", "LineString")
                        put("coordinates", currentCoords)
                    },
                )
            }
            if (currentEngaged) assistedFeatures.put(feature) else manualFeatures.put(feature)
        }
    }

    val boundsBuilder = LatLngBounds.Builder()
    for ((idx, pt) in trip.points.withIndex()) {
        boundsBuilder.include(LatLng(pt.lat, pt.lon))
        val coord = JSONArray().put(pt.lon).put(pt.lat)
        if (idx == 0) {
            currentCoords.put(coord)
            currentEngaged = pt.engaged
        } else if (pt.engaged == currentEngaged) {
            currentCoords.put(coord)
        } else {
            currentCoords.put(coord)
            flushSegment()
            currentCoords = JSONArray().put(coord)
            currentEngaged = pt.engaged
        }
    }
    flushSegment()

    manualSrc.setGeoJson(JSONObject().apply { put("type", "FeatureCollection"); put("features", manualFeatures) }.toString())
    assistedSrc.setGeoJson(JSONObject().apply { put("type", "FeatureCollection"); put("features", assistedFeatures) }.toString())

    try {
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(boundsBuilder.build(), 90), 500)
    } catch (_: Exception) {
    }
}

private fun emptyFeatureCollection(): String = """{"type":"FeatureCollection","features":[]}"""

private fun formatDateHeader(tsMs: Long): String =
    SimpleDateFormat("EEE d MMM • h:mm a", Locale.getDefault()).format(Date(tsMs))

private fun formatTime(tsMs: Long): String =
    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(tsMs))
