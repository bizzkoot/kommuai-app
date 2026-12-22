package com.kommu.companion.ui

import android.app.Activity
import com.kommu.companion.nav.MalaysiaOsmClient
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.kommu.companion.nav.LaneInfo
import com.kommu.companion.nav.NavCoordinator
import com.kommu.companion.nav.NavForegroundService
import com.kommu.companion.nav.OsmRoute
import com.kommu.companion.nav.formatDistance
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun NavigationScreen(navCoordinator: NavCoordinator) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val navState by navCoordinator.uiState.collectAsState()
    val ka2State by navCoordinator.ka2State.collectAsState()
    val ka2Banner by navCoordinator.ka2Banner.collectAsState()
    val ka2Connected by navCoordinator.ka2Connected.collectAsState()
    val gps by NavForegroundService.gpsState.collectAsState()
    var recenterTrigger by remember { mutableIntStateOf(0) }
    var isFollowingGps by remember { mutableStateOf(true) }
    var is3dTilt by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kommu_nav", android.content.Context.MODE_PRIVATE) }
    // User-tuned zoom per speed zone (0=<15, 1=15-45, 2=45-80, 3=>80 km/h); defaults match the auto-zoom table
    var zoneZooms by remember {
        mutableStateOf(
            listOf(17.2, 16.7, 16.0, 15.0).mapIndexed { i, d ->
                prefs.getFloat("zoom_zone_$i", d.toFloat()).toDouble()
            }
        )
    }
    var showNavOptions by remember { mutableStateOf(false) }
    var showRouteChooserSheet by remember { mutableStateOf(false) }
    var showFavoritesDialog by remember { mutableStateOf(false) }
    var showSearchDuringNav by remember { mutableStateOf(false) }
    var editSavedTarget by remember { mutableStateOf<String?>(null) } // "home" or "work"
    var manageSavedTarget by remember { mutableStateOf<String?>(null) } // long-press menu for "home" or "work"

    // Pin Preview / Drag-to-adjust state
    var pendingPin by remember { mutableStateOf<com.kommu.companion.nav.PlaceResult?>(null) }
    var pinPurpose by remember { mutableStateOf("navigate") } // "navigate" | "home" | "work" | "fav"
    var pendingSavedKind by remember { mutableStateOf<String?>(null) } // "home" | "work" | null
    var jumpToPinTrigger by remember { mutableIntStateOf(0) }
    var mapAppearanceMode by remember {
        val saved = prefs.getString("map_theme_mode", null)
        val initial = if (saved != null) {
            MapAppearanceMode.fromId(saved)
        } else if (prefs.getBoolean("dark_map_mode", false)) {
            MapAppearanceMode.DARK
        } else {
            MapAppearanceMode.LIGHT
        }
        mutableStateOf(initial)
    }
    var sunCheckMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(mapAppearanceMode) {
        if (mapAppearanceMode != MapAppearanceMode.AUTO) return@LaunchedEffect
        while (true) {
            sunCheckMillis = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000L)
        }
    }
    val sunSchedule = remember(gps.latitude, gps.longitude, sunCheckMillis) {
        computeSunSchedule(gps.latitude, gps.longitude, sunCheckMillis)
    }
    val darkMapMode = when (mapAppearanceMode) {
        MapAppearanceMode.AUTO -> sunSchedule.isNight
        MapAppearanceMode.LIGHT -> false
        MapAppearanceMode.DARK -> true
    }
    var satelliteMode by remember { mutableStateOf(prefs.getBoolean("satellite_mode", false)) }
    var darkColorTheme by remember {
        mutableStateOf(MapColorTheme.fromId(prefs.getString("map_theme_dark", MapColorTheme.DEFAULT.id)))
    }
    var lightColorTheme by remember {
        mutableStateOf(MapColorTheme.fromId(prefs.getString("map_theme_light", MapColorTheme.DEFAULT.id)))
    }
    val activeColorTheme = if (darkMapMode) darkColorTheme else lightColorTheme

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                navCoordinator.updateSearchQuery(spoken)
                navCoordinator.search(gps.latitude, gps.longitude)
            }
        }
    }

    val previewRoute = if (navState.isRoutePreview) {
        navState.alternativeRoutes.getOrNull(navState.selectedRouteIndex)
    } else {
        null
    }
    val displayedRoute = navState.activeRoute ?: previewRoute

    Box(modifier = Modifier.fillMaxSize()) {
        MalaysiaOsmMapView(
            lat = gps.latitude,
            lon = gps.longitude,
            bearing = gps.bearing,
            speedMps = gps.speedMps,
            route = displayedRoute,
            allRoutes = navState.alternativeRoutes,
            isNavigating = navState.activeRoute != null,
            isRoutePreview = navState.isRoutePreview,
            simulating = navState.simulating,
            isFollowingGps = isFollowingGps,
            recenterTrigger = recenterTrigger,
            is3dTilt = is3dTilt,
            zoneZooms = zoneZooms,
            darkMapMode = darkMapMode,
            satelliteMode = satelliteMode,
            colorTheme = activeColorTheme,
            pendingPin = pendingPin,
            jumpToPinTrigger = jumpToPinTrigger,
            onUserPanMap = { isFollowingGps = false },
            onCameraTargetChanged = { newLat, newLon ->
                pendingPin?.let { cur ->
                    pendingPin = cur.copy(latitude = newLat, longitude = newLon)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Center Crosshair Pin when adjusting a location on the map
        if (pendingPin != null) {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = "Adjust Pin",
                tint = Color(0xFF4ADE80),
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(y = (-18).dp)
                    .size(44.dp),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Search Bar (auto-hidden during active navigation or route preview unless user taps Search icon)
            if ((navState.activeRoute == null && !navState.isRoutePreview) || showSearchDuringNav) {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE141821)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = navState.searchQuery,
                            onValueChange = { navCoordinator.updateSearchQuery(it) },
                            placeholder = { Text("Search Malaysia (e.g. KLCC)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    focusManager.clearFocus()
                                    navCoordinator.search(gps.latitude, gps.longitude)
                                }
                            ),
                        )
                        IconButton(onClick = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            navCoordinator.search(gps.latitude, gps.longitude)
                        }) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }
                        IconButton(onClick = {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (navState.useMalayVoice) "ms-MY" else Locale.getDefault().toLanguageTag())
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Say destination in Malaysia")
                            }
                            try {
                                voiceLauncher.launch(intent)
                            } catch (_: Exception) {
                            }
                        }) {
                            Icon(Icons.Default.Mic, contentDescription = "Voice Search", tint = Color(0xFF4ADE80))
                        }
                        IconButton(onClick = {
                            if (navState.activeRoute != null && showSearchDuringNav) {
                                showSearchDuringNav = false
                            } else {
                                showNavOptions = true
                            }
                        }) {
                            Icon(
                                imageVector = if (navState.activeRoute != null && showSearchDuringNav) Icons.Default.Close else Icons.Default.Tune,
                                contentDescription = if (navState.activeRoute != null && showSearchDuringNav) "Hide Search" else "Nav Options",
                                tint = Color(0xFF93C5FD),
                            )
                        }
                    }
                }
            }

            // Quick Saved Places: Home, Work, Favourites (tap to go, long-press to edit/clear)
            if (navState.activeRoute == null && !navState.isRoutePreview && pendingPin == null) {
                Row(
                    // scrollable: unbounded child width stops the last chip from being squeezed and wrapped
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xEE141821),
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                navState.savedPlaces.home?.let {
                                    pendingPin = it
                                    pinPurpose = "navigate"
                                    pendingSavedKind = "home"
                                    jumpToPinTrigger++
                                } ?: run { editSavedTarget = "home" }
                            },
                            onLongClick = {
                                if (navState.savedPlaces.home != null) manageSavedTarget = "home"
                                else editSavedTarget = "home"
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF4ADE80))
                            Text(navState.savedPlaces.home?.name?.take(10) ?: "Set Home", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xEE141821),
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                navState.savedPlaces.work?.let {
                                    pendingPin = it
                                    pinPurpose = "navigate"
                                    pendingSavedKind = "work"
                                    jumpToPinTrigger++
                                } ?: run { editSavedTarget = "work" }
                            },
                            onLongClick = {
                                if (navState.savedPlaces.work != null) manageSavedTarget = "work"
                                else editSavedTarget = "work"
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Work, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFF93C5FD))
                            Text(navState.savedPlaces.work?.name?.take(10) ?: "Set Work", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xEE141821),
                        modifier = Modifier.clickable { showFavoritesDialog = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, tint = Color(0xFFFDE68A), modifier = Modifier.size(16.dp))
                            Text("Favs (${navState.savedPlaces.favorites.size})", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // Recent destinations (idle only, after search results are cleared)
            if (navState.activeRoute == null && !navState.isRoutePreview && pendingPin == null &&
                navState.searchResults.isEmpty() && navState.savedPlaces.recents.isNotEmpty()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    navState.savedPlaces.recents.take(4).forEach { recent ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xEE141821),
                            modifier = Modifier.clickable {
                                pendingPin = recent
                                pinPurpose = "navigate"
                                pendingSavedKind = null
                                jumpToPinTrigger++
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Default.History, contentDescription = null, tint = Color(0xFF9CA3AF), modifier = Modifier.size(16.dp))
                                Text(recent.name.take(12), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            if (navState.isSearching) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Search Results with quick Save as Home / Work / Fav
            if (navState.searchResults.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xF5141821)),
                ) {
                    LazyColumn(modifier = Modifier.heightIn(max = 270.dp)) {
                        items(navState.searchResults) { place ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        navCoordinator.clearSearchResults()
                                        pendingPin = place
                                        pinPurpose = "navigate"
                                        pendingSavedKind = null
                                        jumpToPinTrigger++
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(place.name, fontWeight = FontWeight.SemiBold, color = Color.White)
                                if (place.address.isNotBlank()) {
                                    Text(place.address, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { navCoordinator.setHome(place) }, contentPadding = PaddingValues(0.dp)) {
                                        Text("Save Home", style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(onClick = { navCoordinator.setWork(place) }, contentPadding = PaddingValues(0.dp)) {
                                        Text("Save Work", style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(onClick = { navCoordinator.addFavorite(place) }, contentPadding = PaddingValues(0.dp)) {
                                        Text("+ Fav", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFDE68A))
                                    }
                                    // Stops are owned by KA2, so adding one needs a live BLE link
                                    if (ka2Connected && ka2State.navStops.size < 10) {
                                        TextButton(
                                            onClick = {
                                                keyboardController?.hide()
                                                focusManager.clearFocus()
                                                navCoordinator.addStop(place)
                                                navCoordinator.clearSearchResults()
                                            },
                                            contentPadding = PaddingValues(0.dp),
                                        ) {
                                            Text("+ Stop", style = MaterialTheme.typography.labelSmall, color = Color(0xFF93C5FD))
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262C3A))
                        }
                    }
                }
            }

            // Active Turn-by-Turn Guidance Banner (Clean Top Guidance Card)
            navState.activeRoute?.let { route ->
                val currentStep = route.steps.getOrNull(navState.currentStepIndex)
                val hint = navState.upcomingHint
                val hintDist = navState.upcomingHintDistanceM
                val speedKph = gps.speedMps * 3.6
                val laneThresholdM = if (speedKph >= 70.0) 750.0 else 450.0
                // Prefer lane arrows from an imminent mid-step bypass/split when it is closer than the main turn.
                val activeLanes = when {
                    hint != null && hint.lanes.isNotEmpty() && hintDist <= laneThresholdM && hintDist < navState.distanceToTurnM ->
                        hint.lanes
                    navState.distanceToTurnM <= laneThresholdM ->
                        currentStep?.lanes.orEmpty()
                    else -> emptyList()
                }
                // Mirror KA2's `nv` banner only when it is driving the SAME route we drew on the map
                // (after an app restart the phone may have rebuilt a different alternative).
                val ka2Driving = ka2State.navStatus == "route_active" &&
                    ka2State.navInstalledRouteId == route.routeId &&
                    !ka2Banner?.primary.isNullOrBlank()
                val bannerDistance = if (ka2Driving) ka2Banner?.maneuverDistanceM ?: 0.0 else navState.distanceToTurnM
                val bannerPrimary = if (ka2Driving) ka2Banner?.primary.orEmpty() else navState.nextInstruction
                val bannerSecondary = if (ka2Driving) ka2Banner?.secondary.orEmpty() else navState.afterNextInstruction

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE0F3D2E)),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val turnPreviewThresholdM = when (speedZone(gps.speedMps * 3.6)) {
                                3 -> 1500.0
                                2 -> 1000.0
                                1 -> 500.0
                                else -> 400.0
                            }
                            val isStraightAhead = !navState.previewingStep && bannerDistance > turnPreviewThresholdM
                            val displayPrimary = if (isStraightAhead && bannerPrimary.isNotBlank()) {
                                val shortNext = MalaysiaOsmClient.abbreviateMalayRoad(bannerPrimary)
                                    .replaceFirstChar { it.lowercase() }
                                "Continue, then $shortNext"
                            } else {
                                MalaysiaOsmClient.abbreviateMalayRoad(bannerPrimary).ifBlank { "Go straight" }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF14532D),
                                modifier = Modifier.size(92.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clipToBounds(),
                                ) {
                                    val ka2Maneuver = if (ka2Driving && !ka2Banner?.maneuverType.isNullOrBlank()) {
                                        listOfNotNull(
                                            ka2Banner?.maneuverType?.takeIf { it.isNotBlank() },
                                            ka2Banner?.maneuverModifier?.takeIf { it.isNotBlank() },
                                        ).joinToString(" ")
                                    } else {
                                        ""
                                    }
                                    val effectiveManeuver = when {
                                        isStraightAhead -> "straight"
                                        ka2Maneuver.isNotBlank() -> ka2Maneuver
                                        else -> currentStep?.maneuver ?: ""
                                    }
                                    val useStepExit = !isStraightAhead && (
                                        ka2Maneuver.isBlank() ||
                                            ka2Banner?.maneuverType.equals(currentStep?.maneuverType, ignoreCase = true)
                                        )
                                    val stepTurnDeg = if (useStepExit) currentStep?.let { s ->
                                        val bb = s.bearingBeforeDeg
                                        val ba = s.bearingAfterDeg
                                        if (bb != null && ba != null) ((ba - bb + 540.0) % 360.0) - 180.0 else null
                                    } else null
                                    ManeuverSign(
                                        maneuver = effectiveManeuver,
                                        exitNumber = if (useStepExit) currentStep?.exitNumber ?: 0 else 0,
                                        junctionAltDegs = if (useStepExit) currentStep?.junctionAltDegs.orEmpty() else emptyList(),
                                        turnDeg = stepTurnDeg,
                                        rbEntryDeg = if (useStepExit) currentStep?.roundaboutEntryDeg else null,
                                        rbExitDeg = if (useStepExit) currentStep?.roundaboutExitDeg else null,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = 20.dp),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Color(0xCC0B2E1E))
                                            .padding(vertical = 2.dp, horizontal = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = formatDistance(bannerDistance),
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontSize = 16.sp,
                                                lineHeight = 18.sp,
                                            ),
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color(0xFF4ADE80),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                var primaryFontSize by remember(displayPrimary) { mutableStateOf(21.sp) }
                                var primaryMaxLines by remember(displayPrimary) { mutableStateOf(2) }
                                Text(
                                    text = displayPrimary,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontSize = primaryFontSize,
                                        lineHeight = (primaryFontSize.value + 3f).sp,
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = primaryMaxLines,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { result ->
                                        // `maxLines` caps lineCount, so overflow must be detected via
                                        // ellipsis/visual overflow rather than lineCount.
                                        val ellipsized = result.lineCount > 0 &&
                                            result.isLineEllipsized(result.lineCount - 1)
                                        if (result.hasVisualOverflow || ellipsized) {
                                            if (primaryFontSize > 16.sp) {
                                                primaryFontSize = (primaryFontSize.value - 1).sp
                                            } else if (primaryMaxLines < 3) {
                                                primaryMaxLines = 3
                                            }
                                        }
                                    },
                                )
                                val destLabel = listOfNotNull(
                                    currentStep?.exits?.takeIf { it.isNotBlank() }?.let { "Exit $it" },
                                    (currentStep?.destinations?.takeIf { it.isNotBlank() }
                                        ?: hint?.destination?.takeIf { it.isNotBlank() }),
                                ).joinToString(" · ")
                                if (destLabel.isNotBlank() && !displayPrimary.contains(destLabel, ignoreCase = true)) {
                                    Text(
                                        text = destLabel,
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                        color = Color(0xFFA7F3D0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val formattedSecondary = if (bannerSecondary.isNotBlank()) {
                                    MalaysiaOsmClient.abbreviateMalayRoad(bannerSecondary)
                                        .replace("You have arrived at your destination", "Arrive at destination")
                                        .replace(Regex("(?i)\\bonto\\s+(.+)$")) { m -> "[${m.groupValues[1].trim()}]" }
                                } else {
                                    ""
                                }
                                val secondaryDuplicate = formattedSecondary.equals(displayPrimary, ignoreCase = true) ||
                                    bannerSecondary.equals(bannerPrimary, ignoreCase = true)
                                val showDistinctHint = hint != null && (
                                    isStraightAhead ||
                                        kotlin.math.abs(hintDist - bannerDistance) > 25.0 ||
                                        hint.isTunnel
                                    )
                                if (showDistinctHint && hint != null) {
                                    val hintManeuver = when (hint.type) {
                                        com.kommu.companion.nav.RoadHintType.SPLIT_KEEP_LEFT -> "fork left"
                                        com.kommu.companion.nav.RoadHintType.SPLIT_KEEP_RIGHT -> "fork right"
                                        com.kommu.companion.nav.RoadHintType.SPLIT_CENTER -> "straight"
                                        com.kommu.companion.nav.RoadHintType.EXIT -> "fork right"
                                        com.kommu.companion.nav.RoadHintType.TUNNEL -> "straight"
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (hint.isTunnel) Color(0xFF1E3A5F) else Color(0xFF14532D),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            ManeuverSign(
                                                maneuver = hintManeuver,
                                                exitNumber = 0,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = buildString {
                                                    append(hint.label)
                                                    if (hintDist >= 10.0) append(" · ${formatDistance(hintDist)}")
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (hint.isTunnel) Color(0xFF93C5FD) else Color(0xFFD1FAE5),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (navState.ka2SlopeLabel.isNotBlank()) {
                                                Text(
                                                    text = if (navState.ka2SlopeLabel == "Ascending") "↗" else "↘",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(0xFFFDE68A),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                } else if (formattedSecondary.isNotBlank() && !secondaryDuplicate) {
                                    Text(
                                        text = if (formattedSecondary.startsWith("Then", ignoreCase = true)) {
                                            formattedSecondary
                                        } else {
                                            "Then · $formattedSecondary"
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                        color = Color(0xFFA7F3D0),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (navState.ka2FeedbackWarning.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color(0xFF78350F),
                                    ) {
                                        Text(
                                            text = navState.ka2FeedbackWarning,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFFDE68A),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                IconButton(onClick = { showSearchDuringNav = !showSearchDuringNav }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Search, contentDescription = "Search New Destination", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { navCoordinator.toggleMute() }, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        if (navState.voiceMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                        contentDescription = "Voice",
                                        tint = Color(0xFF4ADE80),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(onClick = { showNavOptions = true }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Tune, contentDescription = "Nav Options", tint = Color(0xFF93C5FD), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (activeLanes.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                LaneGuidanceStrip(lanes = activeLanes)
                            }
                        }
                    }
                }
                if (navState.steerTakeoverText.isNotBlank()) {
                    val urgent = navState.steerTakeoverUrgent
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (urgent) Color(0xF07F1D1D) else Color(0xF078350F),
                        ),
                        border = BorderStroke(2.dp, if (urgent) Color(0xFFEF4444) else Color(0xFFF59E0B)),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = navState.steerTakeoverText,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1,
                            )
                            Text(
                                text = navState.steerTakeoverDetail,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (urgent) Color(0xFFFECACA) else Color(0xFFFDE68A),
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }

        // Recenter GPS & 3D Tilt Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = 12.dp,
                    bottom = when {
                        navState.isRoutePreview && pendingPin == null -> 250.dp
                        navState.activeRoute != null && pendingPin == null -> 84.dp
                        else -> 12.dp
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (navState.activeRoute != null) {
                SmallFloatingActionButton(
                    onClick = { navCoordinator.cycleSimSpeed() },
                    containerColor = Color(0xEE141821),
                    contentColor = if (navState.simSpeedMult > 1) Color(0xFFFBBF24) else Color.White,
                ) {
                    Text("${navState.simSpeedMult}x", fontWeight = FontWeight.Bold)
                }
                SmallFloatingActionButton(
                    onClick = { navCoordinator.cycleSimulation() },
                    containerColor = when {
                        navState.simulating -> Color(0xFF22C55E)
                        navState.simPaused -> Color(0xFFF59E0B)
                        else -> Color(0xEE141821)
                    },
                    contentColor = if (navState.simulating || navState.simPaused) Color(0xFF0B1320) else Color.White,
                ) {
                    Text(
                        when {
                            navState.simulating -> "Pause"
                            navState.simPaused -> "Stop"
                            else -> "Sim"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            listOf(0.5 to "+", -0.5 to "−").forEach { (delta, label) ->
                SmallFloatingActionButton(
                    onClick = {
                        val zone = speedZone(gps.speedMps * 3.6)
                        val next = zoneZooms.toMutableList().also {
                            it[zone] = (it[zone] + delta).coerceIn(12.0, 19.0)
                        }
                        zoneZooms = next
                        prefs.edit().putFloat("zoom_zone_$zone", next[zone].toFloat()).apply()
                        isFollowingGps = true
                        recenterTrigger++
                    },
                    containerColor = Color(0xEE141821),
                    contentColor = Color.White,
                ) {
                    Text(label, fontWeight = FontWeight.Bold)
                }
            }
            SmallFloatingActionButton(
                onClick = {
                    is3dTilt = !is3dTilt
                    isFollowingGps = true
                    recenterTrigger++
                },
                containerColor = Color(0xEE141821),
                contentColor = if (is3dTilt) Color(0xFF4ADE80) else Color.White,
            ) {
                Text(if (is3dTilt) "3D" else "2D", fontWeight = FontWeight.Bold)
            }
            FloatingActionButton(
                onClick = {
                    isFollowingGps = true
                    recenterTrigger++
                },
                containerColor = if (!isFollowingGps && navState.activeRoute != null) Color(0xFF22C55E) else Color(0xEE141821),
                contentColor = if (!isFollowingGps && navState.activeRoute != null) Color(0xFF0B1320) else Color(0xFF4ADE80),
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = "Recenter GPS")
            }
        }

        // Pin Preview & Drag-to-Adjust Bottom Card
        pendingPin?.let { pin ->
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, bottom = 54.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xF0141821)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = when (pinPurpose) {
                            "home" -> "Drag map to fine-tune Home"
                            "work" -> "Drag map to fine-tune Work"
                            "fav" -> "Drag map to fine-tune Favourite"
                            else -> "Drag map to adjust pin, then start"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF4ADE80),
                    )
                    Text(pin.name, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("%.5f, %.5f".format(pin.latitude, pin.longitude), style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        when (pinPurpose) {
                            "home" -> Button(onClick = { navCoordinator.setHome(pin); pendingPin = null }) { Text("Save Home") }
                            "work" -> Button(onClick = { navCoordinator.setWork(pin); pendingPin = null }) { Text("Save Work") }
                            "fav" -> Button(onClick = { navCoordinator.addFavorite(pin); pendingPin = null }) { Text("Save Fav") }
                            else -> {
                                Button(onClick = {
                                    navCoordinator.selectDestinationAndRoute(pin, gps.latitude, gps.longitude)
                                    pendingPin = null
                                    pendingSavedKind = null
                                    recenterTrigger++
                                }) { Text("Start Nav") }
                                if (pendingSavedKind == "home") {
                                    OutlinedButton(onClick = { navCoordinator.setHome(pin) }) { Text("Update Home") }
                                } else if (pendingSavedKind == "work") {
                                    OutlinedButton(onClick = { navCoordinator.setWork(pin) }) { Text("Update Work") }
                                } else {
                                    OutlinedButton(onClick = { navCoordinator.addFavorite(pin) }) { Text("★ Fav") }
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { pendingPin = null; pendingSavedKind = null }) { Text("Cancel", color = Color(0xFFFCA5A5)) }
                    }
                }
            }
        }

        // Route Preview & Alternative Route Chooser (before pressing Start)
        if (navState.isRoutePreview && navState.alternativeRoutes.isNotEmpty() && pendingPin == null) {
            val fastestSec = navState.alternativeRoutes.minOf { it.durationSec }
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xF2141821)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = navState.selectedDestination?.name ?: "Choose Route",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${navState.alternativeRoutes.size} route${if (navState.alternativeRoutes.size > 1) "s" else ""} found",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF9CA3AF),
                            )
                        }
                        IconButton(
                            onClick = { navCoordinator.clearNavigation() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel", tint = Color(0xFFFCA5A5))
                        }
                    }

                    navState.alternativeRoutes.forEachIndexed { idx, alt ->
                        RouteOptionRow(
                            route = alt,
                            index = idx,
                            selected = idx == navState.selectedRouteIndex,
                            fastestSec = fastestSec,
                            onClick = { navCoordinator.selectRoute(idx) },
                        )
                    }

                    Button(
                        onClick = {
                            isFollowingGps = true
                            navCoordinator.startNavigation()
                            recenterTrigger++
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                    ) {
                        Icon(Icons.Default.Navigation, contentDescription = null, tint = Color(0xFF0B1320))
                        Spacer(Modifier.width(8.dp))
                        Text("Start Navigation", fontWeight = FontWeight.Bold, color = Color(0xFF0B1320))
                    }
                }
            }
        }

        // Bottom Trip Bar (when navigating) OR subtle GPS Pill (when idle, above MapLibre watermark)
        val activeRoute = navState.activeRoute
        if (activeRoute != null && pendingPin == null) {
            // Recomputed on every guidance update so the ETA clock and distance count down live
            val remainingM = if (navState.remainingDistanceM > 0.0) navState.remainingDistanceM else activeRoute.distanceM
            val remainingSec = if (navState.remainingDurationSec > 0.0) navState.remainingDurationSec else activeRoute.durationSec
            val etaText = formatEta(remainingSec)
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xEE141821)),
            ) {
                Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "ETA $etaText",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4ADE80),
                        )
                        Text(
                            text = "${formatDistance(remainingM)} • %.0f min".format(remainingSec / 60.0),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD1D5DB),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { showRouteChooserSheet = true },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            border = BorderStroke(1.dp, Color(0xFF334155)),
                        ) {
                            Icon(
                                Icons.Default.AltRoute,
                                contentDescription = "Routes",
                                tint = Color(0xFF93C5FD),
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (navState.alternativeRoutes.size > 1) {
                                    "Routes (${navState.alternativeRoutes.size})"
                                } else {
                                    "Routes"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                            )
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1F2937)) {
                            IconButton(onClick = { navCoordinator.previewStep(-1) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "Previous Step", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFF1F2937)) {
                            IconButton(onClick = { navCoordinator.previewStep(1) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "Next Step", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                        Button(
                            onClick = {
                                showSearchDuringNav = false
                                navCoordinator.clearNavigation()
                            },
                            modifier = Modifier.height(36.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B)),
                        ) { Text("End", color = Color.White) }
                    }
                }
                // KA2-owned stop list (rendered once there is more than one leg)
                if (ka2State.navStops.size >= 2) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ka2State.navStops.take(3).forEachIndexed { idx, stop ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (idx == 0) Color(0xFF14532D) else Color(0xFF1F2937),
                                // shortcut: tap removes the stop without a confirm dialog; add undo if stops become editable while driving
                                modifier = Modifier.clickable { navCoordinator.removeStop(stop.id) },
                            ) {
                                Text(
                                    text = "${idx + 1}. ${stop.name.take(10)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (idx == 0) Color(0xFF4ADE80) else Color(0xFFD1D5DB),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                        }
                        if (ka2State.navStops.size > 3) {
                            Text("+${ka2State.navStops.size - 3}", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { navCoordinator.skipCurrentStop() },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) {
                            Text("Skip", style = MaterialTheme.typography.labelMedium, color = Color(0xFF93C5FD))
                        }
                    }
                }
                }
            }
        }
    }

    // In-Drive Alternative Route Chooser Sheet
    if (showRouteChooserSheet && navState.alternativeRoutes.isNotEmpty()) {
        val fastestSec = navState.alternativeRoutes.minOf { it.durationSec }
        ModalBottomSheet(
            onDismissRequest = { showRouteChooserSheet = false },
            containerColor = Color(0xFF141821),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Choose Route (${navState.alternativeRoutes.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                navState.alternativeRoutes.forEachIndexed { idx, alt ->
                    RouteOptionRow(
                        route = alt,
                        index = idx,
                        selected = idx == navState.selectedRouteIndex,
                        fastestSec = fastestSec,
                        onClick = {
                            navCoordinator.selectRoute(idx)
                            showRouteChooserSheet = false
                        },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Set Home / Work Address Dialog
    editSavedTarget?.let { target ->
        val title = if (target == "home") "Set Home Address" else "Set Work Address"
        var query by remember(target) { mutableStateOf("") }
        var searching by remember(target) { mutableStateOf(false) }
        var results by remember(target) { mutableStateOf<List<com.kommu.companion.nav.PlaceResult>>(emptyList()) }
        val scope = rememberCoroutineScope()

        AlertDialog(
            onDismissRequest = { editSavedTarget = null },
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val currentPlace = com.kommu.companion.nav.PlaceResult(
                                name = if (target == "home") "Home" else "Work",
                                address = "%.5f, %.5f".format(gps.latitude, gps.longitude),
                                latitude = gps.latitude,
                                longitude = gps.longitude,
                            )
                            if (target == "home") navCoordinator.setHome(currentPlace) else navCoordinator.setWork(currentPlace)
                            editSavedTarget = null
                        },
                        enabled = gps.hasFix,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Use Current GPS Location")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search address in Malaysia") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            if (query.isNotBlank()) {
                                scope.launch {
                                    searching = true
                                    results = com.kommu.companion.nav.MalaysiaOsmClient.searchPlaces(query, gps.latitude, gps.longitude)
                                    searching = false
                                }
                            }
                        }) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }
                    }
                    if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                        items(results) { p ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pendingPin = p
                                        pinPurpose = target
                                        jumpToPinTrigger++
                                        editSavedTarget = null
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(p.name, fontWeight = FontWeight.SemiBold)
                                if (p.address.isNotBlank()) {
                                    Text(p.address, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262C3A))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editSavedTarget = null }) { Text("Cancel") }
            },
        )
    }

    // Sygic-style Navigation Options Dialog
    if (showNavOptions) {
        AlertDialog(
            onDismissRequest = { showNavOptions = false },
            title = { Text("Navigation Options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Avoid Tolls (where supported)")
                        Switch(
                            checked = navState.avoidTolls,
                            onCheckedChange = { navCoordinator.setAvoidTolls(it, gps.latitude, gps.longitude) },
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Avoid Highways")
                        Switch(
                            checked = navState.avoidHighways,
                            onCheckedChange = { navCoordinator.setAvoidHighways(it, gps.latitude, gps.longitude) },
                        )
                    }
                    if (!satelliteMode) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Map Mode",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFF9CA3AF),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MapAppearanceMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = mapAppearanceMode == mode,
                                        onClick = {
                                            mapAppearanceMode = mode
                                            prefs.edit().putString("map_theme_mode", mode.id).apply()
                                        },
                                        label = {
                                            Text(
                                                mode.label,
                                                maxLines = 1,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            if (mapAppearanceMode == MapAppearanceMode.AUTO) {
                                Text(
                                    text = "${if (sunSchedule.isNight) "Night" else "Day"} now • Sunrise ${sunSchedule.sunriseLabel} / Sunset ${sunSchedule.sunsetLabel}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF9CA3AF),
                                )
                            }
                        }
                    }
                    if (!satelliteMode) {
                        Text(
                            text = if (darkMapMode) "Night Map Colour" else "Day Map Colour",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF9CA3AF),
                        )
                        val themeOptions = MapColorTheme.entries
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            themeOptions.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { option ->
                                        val selected = activeColorTheme == option
                                        val swatch = when {
                                            option == MapColorTheme.DEFAULT && darkMapMode -> Color(0xFF3A3A3A)
                                            option == MapColorTheme.DEFAULT -> Color(0xFFD6DCE5)
                                            option == MapColorTheme.BALANCED_SLATE && darkMapMode -> Color(0xFFB88A44)
                                            option == MapColorTheme.BALANCED_SLATE -> Color(0xFFF4B942)
                                            option == MapColorTheme.COCKPIT_CYAN && darkMapMode -> Color(0xFF73B3D9)
                                            option == MapColorTheme.COCKPIT_CYAN -> Color(0xFF3898C9)
                                            darkMapMode -> Color(0xFFD19847)
                                            else -> Color(0xFFD98A3C)
                                        }
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                if (darkMapMode) {
                                                    darkColorTheme = option
                                                    prefs.edit().putString("map_theme_dark", option.id).apply()
                                                } else {
                                                    lightColorTheme = option
                                                    prefs.edit().putString("map_theme_light", option.id).apply()
                                                }
                                            },
                                            leadingIcon = {
                                                Box(
                                                    modifier = Modifier
                                                        .size(10.dp)
                                                        .background(swatch, RoundedCornerShape(50))
                                                )
                                            },
                                            label = {
                                                Text(
                                                    option.label,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Satellite / Aerial View")
                        Switch(
                            checked = satelliteMode,
                            onCheckedChange = {
                                satelliteMode = it
                                prefs.edit().putBoolean("satellite_mode", it).apply()
                            },
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Bahasa Melayu Voice (TTS)")
                        Switch(
                            checked = navState.useMalayVoice,
                            onCheckedChange = { navCoordinator.toggleMalayVoice() },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showNavOptions = false; editSavedTarget = "home" }, modifier = Modifier.weight(1f)) {
                            Text("Edit Home")
                        }
                        OutlinedButton(onClick = { showNavOptions = false; editSavedTarget = "work" }, modifier = Modifier.weight(1f)) {
                            Text("Edit Work")
                        }
                    }
                    HorizontalDivider(color = Color(0xFF262C3A))
                    Text(
                        text = "Traffic & 360° Street View: Free OSM/OSRM does not include live traffic or 360° street panoramas (those require paid APIs). Light/Dark 3D OSM and Satellite Aerial views are 100% free.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showNavOptions = false }) { Text("Done") }
            },
        )
    }

    // Long-press menu for saved Home / Work
    manageSavedTarget?.let { target ->
        val label = if (target == "home") "Home" else "Work"
        val saved = if (target == "home") navState.savedPlaces.home else navState.savedPlaces.work
        AlertDialog(
            onDismissRequest = { manageSavedTarget = null },
            title = { Text("$label: ${saved?.name ?: ""}") },
            text = { Text("Choose an action for your saved $label address:") },
            confirmButton = {
                Button(onClick = {
                    manageSavedTarget = null
                    editSavedTarget = target
                }) { Text("Change Address") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        if (target == "home") navCoordinator.setHome(null) else navCoordinator.setWork(null)
                        manageSavedTarget = null
                    }) { Text("Clear", color = Color(0xFFFCA5A5)) }
                    TextButton(onClick = { manageSavedTarget = null }) { Text("Cancel") }
                }
            },
        )
    }

    // Favourites Picker Dialog
    if (showFavoritesDialog) {
        AlertDialog(
            onDismissRequest = { showFavoritesDialog = false },
            title = { Text("Favourite Places") },
            text = {
                if (navState.savedPlaces.favorites.isEmpty()) {
                    Text("No favourites saved yet. Search a place and tap '+ Fav'.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(navState.savedPlaces.favorites) { fav ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showFavoritesDialog = false
                                        pendingPin = fav
                                        pinPurpose = "navigate"
                                        jumpToPinTrigger++
                                    }
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(fav.name, fontWeight = FontWeight.SemiBold)
                                    if (fav.address.isNotBlank()) {
                                        Text(fav.address, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                                    }
                                }
                                IconButton(onClick = {
                                    showFavoritesDialog = false
                                    pendingPin = fav
                                    pinPurpose = "fav"
                                    jumpToPinTrigger++
                                }) {
                                    Icon(Icons.Default.EditLocationAlt, contentDescription = "Adjust Pin")
                                }
                                IconButton(onClick = { navCoordinator.removeFavorite(fav) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove")
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262C3A))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFavoritesDialog = false }) { Text("Close") }
            },
        )
    }
}

private fun formatEta(durationSec: Double): String {
    val etaMs = System.currentTimeMillis() + (durationSec * 1000.0).toLong()
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(etaMs))
}

/**
 * Maneuver sign drawn as a path: the leg the driver takes is bright and the other physical
 * junction arms are shaded. Uses OSRM's real bearings (`turnDeg`) and roundabout ring geometry
 * when available, falling back to the modifier table only when geometry is missing.
 */
@Composable
private fun ManeuverSign(
    maneuver: String,
    exitNumber: Int,
    junctionAltDegs: List<Double> = emptyList(),
    turnDeg: Double? = null,
    rbEntryDeg: Double? = null,
    rbExitDeg: Double? = null,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val bright = Color(0xFF4ADE80)
        val dim = Color(0xFF35735A)
        val w = size.width
        val h = size.height
        val s = kotlin.math.min(w, h)
        val sw = s * 0.135f
        val dimW = sw * 0.62f
        val cx = w / 2f
        val margin = s * 0.08f
        val raw = maneuver.trim().lowercase()
        val type = when {
            raw.startsWith("exit roundabout") -> "exit roundabout"
            raw.startsWith("exit rotary") -> "exit rotary"
            raw.startsWith("roundabout turn") -> "roundabout turn"
            raw.startsWith("on ramp") -> "on ramp"
            raw.startsWith("off ramp") -> "off ramp"
            raw.startsWith("end of road") -> "end of road"
            raw.startsWith("new name") -> "new name"
            else -> raw.substringBefore(' ')
        }
        val mod = raw.removePrefix(type).trim()

        // Compass degrees: 0 = up, clockwise positive.
        fun at(ox: Float, oy: Float, deg: Double, r: Float) = Offset(
            ox + kotlin.math.sin(Math.toRadians(deg)).toFloat() * r,
            oy - kotlin.math.cos(Math.toRadians(deg)).toFloat() * r,
        )

        fun head(
            tip: Offset,
            deg: Double,
            color: Color,
            hl: Float = sw * 2.25f,
            hw: Float = sw * 1.45f,
        ) {
            val base = at(tip.x, tip.y, deg + 180.0, hl)
            val a = at(base.x, base.y, deg + 90.0, hw)
            val b = at(base.x, base.y, deg - 90.0, hw)
            val p = androidx.compose.ui.graphics.Path()
            p.moveTo(tip.x, tip.y)
            p.lineTo(a.x, a.y)
            p.lineTo(b.x, b.y)
            p.close()
            drawPath(p, color)
        }

        fun straightArrow(from: Offset, to: Offset, color: Color, width: Float) {
            val lineEnd = at(to.x, to.y, 180.0, width * 2.25f * 0.85f)
            drawLine(color, from, lineEnd, width, StrokeCap.Round)
            head(to, 0.0, color)
        }

        if (raw.contains("roundabout") || raw.contains("rotary")) {
            // Roundabout glyph uses its own proportions so the exit arrow stem starts at the
            // rim and the whole arrowhead clears the ring instead of overlapping it.
            val rsw = s * 0.115f
            val r = s * 0.18f
            val cy = h * 0.50f
            val c = Offset(cx, cy)
            val ringW = rsw * 0.85f
            val tipR = s * 0.435f
            val entryR = s * 0.42f
            val rbHl = s * 0.17f
            val rbHw = s * 0.105f
            // Always draw the ring with entry at the bottom (like map apps do) but keep the
            // exit positioned at its true clockwise offset from entry.
            val relExitDeg = if (rbEntryDeg != null && rbExitDeg != null) {
                ((rbExitDeg - rbEntryDeg + 360.0) % 360.0)
            } else null
            val entryDeg = 180.0
            val exitDeg = relExitDeg?.let { (180.0 + it) % 360.0 } ?: when (exitNumber) {
                1 -> 270.0
                2 -> 0.0
                3 -> 90.0
                4 -> 135.0
                5 -> 158.0
                6 -> 170.0
                else -> {
                    if (mod.contains("slight left")) 240.0
                    else if (mod.contains("left")) 270.0
                    else if (mod.contains("slight right")) 30.0
                    else if (mod.contains("right")) 90.0
                    else if (mod.contains("uturn") || mod.contains("u-turn")) 135.0
                    else 0.0
                }
            }
            // Shaded full ring, bright entry stem, clockwise arc to the exit, bright exit arrow.
            drawCircle(dim, r, c, style = Stroke(ringW, cap = StrokeCap.Round))
            val entryOuter = at(c.x, c.y, entryDeg, entryR)
            val entryRing = at(c.x, c.y, entryDeg, r)
            drawLine(bright, entryOuter, entryRing, rsw, StrokeCap.Round)
            val sweep = ((exitDeg - entryDeg + 360.0) % 360.0).let { if (it < 20.0) it + 360.0 else it }
            val startCompose = (entryDeg - 90.0 + 360.0) % 360.0
            drawArc(
                color = bright,
                startAngle = startCompose.toFloat(),
                sweepAngle = sweep.toFloat(),
                useCenter = false,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2, r * 2),
                style = Stroke(rsw, cap = StrokeCap.Round),
            )
            val tip = at(c.x, c.y, exitDeg, tipR)
            val exitRing = at(c.x, c.y, exitDeg, r)
            val exitLineEnd = at(
                c.x, c.y, exitDeg,
                kotlin.math.max(r, tipR - rbHl * 0.85f),
            )
            drawLine(bright, exitRing, exitLineEnd, rsw, StrokeCap.Round)
            head(tip, exitDeg, bright, hl = rbHl, hw = rbHw)
            if (exitNumber in 1..99) {
                val badgeR = r * 0.62f
                drawCircle(Color(0xFFE8F7EF), badgeR, c)
                val layout = textMeasurer.measure(
                    text = exitNumber.toString(),
                    style = TextStyle(
                        color = Color(0xFF0F3D2E),
                        fontWeight = FontWeight.Bold,
                        fontSize = (badgeR * 1.25f).toSp(),
                    ),
                )
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(c.x - layout.size.width / 2f, c.y - layout.size.height / 2f),
                )
            }
        } else {
            val isMerge = type == "merge"
            val isUturn = mod.contains("uturn") || mod.contains("u-turn")
            val isForkOrRamp = type == "fork" || type == "on ramp" || type == "off ramp"
            val fallbackDeg = when {
                mod.contains("slight left") || mod.contains("keep left") -> -34.0
                mod.contains("slight right") || mod.contains("keep right") -> 34.0
                mod.contains("sharp left") -> -105.0
                mod.contains("sharp right") -> 105.0
                mod.contains("left") -> if (isForkOrRamp) -45.0 else -78.0
                mod.contains("right") -> if (isForkOrRamp) 45.0 else 78.0
                else -> 0.0
            }
            val hasDir = mod.contains("left") || mod.contains("right")
            val realDeg = if (turnDeg != null && (!hasDir || kotlin.math.abs(turnDeg) >= 8.0)) {
                turnDeg.coerceIn(-105.0, 105.0)
            } else {
                fallbackDeg
            }
            // Real angles can be tiny (e.g. a 10° fork); keep the glyph readable by enforcing a
            // minimum bend per modifier class while preserving the real direction/sign.
            val minDeg = when {
                !hasDir -> 0.0
                mod.contains("sharp") -> 85.0
                mod.contains("slight") || mod.contains("keep") -> 30.0
                else -> 55.0
            }
            val readableDeg = if (hasDir && kotlin.math.abs(realDeg) < minDeg) {
                (if (mod.contains("left")) -minDeg else minDeg)
            } else {
                realDeg
            }
            val deg = when {
                type == "depart" || type == "arrive" || raw == "straight" -> 0.0
                mod.contains("straight") && !hasDir -> 0.0
                else -> readableDeg
            }

            when {
                isMerge -> {
                    val center = Offset(cx, h * 0.63f)
                    val brightDeg = if (mod.contains("left")) 146.0 else 214.0
                    val armLen = s * 0.42f
                    drawLine(
                        dim,
                        at(center.x, center.y, 360.0 - brightDeg, armLen),
                        center,
                        dimW,
                        StrokeCap.Round,
                    )
                    drawLine(
                        bright,
                        at(center.x, center.y, brightDeg, armLen),
                        center,
                        sw,
                        StrokeCap.Round,
                    )
                    straightArrow(center, Offset(cx, margin), bright, sw)
                }
                isUturn -> {
                    val r = s * 0.22f
                    val cy = h * 0.47f
                    drawLine(bright, Offset(cx - r, h - margin), Offset(cx - r, cy), sw, StrokeCap.Round)
                    drawArc(
                        color = bright,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(cx - r, cy - r),
                        size = Size(r * 2, r * 2),
                        style = Stroke(sw, cap = StrokeCap.Round),
                    )
                    val tip = Offset(cx + r, cy + s * 0.26f)
                    drawLine(bright, Offset(cx + r, cy), tip, sw, StrokeCap.Round)
                    head(tip, 180.0, bright)
                }
                else -> {
                    val jy = h * 0.63f
                    val center = Offset(cx, jy)
                    val base = Offset(cx, h - margin)
                    val altDegs = if (deg == 0.0 || type == "depart" || type == "arrive") {
                        emptyList()
                    } else {
                        val fromStep = junctionAltDegs
                            .filter { kotlin.math.abs(it - deg) > 12.0 }
                            .take(3)
                        when {
                            fromStep.isNotEmpty() -> fromStep
                            isForkOrRamp || type == "end of road" -> listOf(-deg)
                            else -> listOf(0.0)
                        }
                    }
                    for (alt in altDegs) {
                        val a = alt.coerceIn(-125.0, 125.0)
                        drawLine(
                            dim,
                            center,
                            at(center.x, center.y, a, s * 0.32f),
                            dimW,
                            StrokeCap.Round,
                        )
                    }
                    if (kotlin.math.abs(deg) < 1.0) {
                        straightArrow(base, Offset(cx, margin), bright, sw)
                    } else {
                        val cosD = kotlin.math.max(
                            kotlin.math.cos(Math.toRadians(deg)).toFloat(), 0.15f,
                        )
                        val sinAbs = kotlin.math.max(
                            kotlin.math.abs(kotlin.math.sin(Math.toRadians(deg))).toFloat(), 0.15f,
                        )
                        val maxUp = (jy - margin) / cosD
                        val maxSide = ((w / 2f) - margin) / sinAbs
                        val len = kotlin.math.min(maxUp, maxSide).coerceIn(s * 0.34f, s * 0.68f)
                        val cornerR = (sw * 1.0f).coerceAtMost(len * 0.35f)
                        val entry = Offset(cx, jy + cornerR)
                        val exitStart = at(center.x, center.y, deg, cornerR)
                        val tip = at(center.x, center.y, deg, len)
                        val lineEndDist = kotlin.math.max(cornerR, len - sw * 2.25f * 0.85f)
                        val lineEnd = at(center.x, center.y, deg, lineEndDist)
                        val p = androidx.compose.ui.graphics.Path()
                        p.moveTo(base.x, base.y)
                        p.lineTo(entry.x, entry.y)
                        p.quadraticTo(center.x, center.y, exitStart.x, exitStart.y)
                        p.lineTo(lineEnd.x, lineEnd.y)
                        drawPath(
                            path = p,
                            color = bright,
                            style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        head(tip, deg, bright)
                    }
                }
            }
        }
    }
}

private fun build3dCarGeoJson(
    lat: Double,
    lon: Double,
    headingDeg: Double,
    zoom: Double,
): String {
    // Constant calibrated on device: metres-per-pixel at `zoom`, times ~6x because the follow camera
    // magnifies geometry near the bottom of the screen. 12 -> ~70 px wide while driving.
    // Clamp matches the user zoom range (12..19) so the car keeps a constant screen width instead of
    // growing huge when zoomed all the way in (e.g. tuned 18.5 at 0 km/h).
    val scale = 12.0 * Math.pow(2.0, (16.2 - zoom).coerceIn(-3.0, 4.0))
    val cosLat = kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.2)
    val rad = Math.toRadians(headingDeg)
    val sinH = kotlin.math.sin(rad)
    val cosH = kotlin.math.cos(rad)

    fun localRect(
        xMin: Double,
        xMax: Double,
        yMin: Double,
        yMax: Double,
        base: Double,
        height: Double,
        color: String,
    ): String {
        val corners = listOf(
            xMin to yMin,
            xMax to yMin,
            xMax to yMax,
            xMin to yMax,
            xMin to yMin,
        )
        val ring = corners.joinToString(",") { (lx, ly) ->
            val rx = (lx * cosH + ly * sinH) * scale
            val ry = (-lx * sinH + ly * cosH) * scale
            val dLat = ry / 111_320.0
            val dLon = rx / (111_320.0 * cosLat)
            "[${lon + dLon},${lat + dLat}]"
        }
        return """{"type":"Feature","properties":{"base":$base,"height":$height,"color":"$color"},"geometry":{"type":"Polygon","coordinates":[[$ring]]}}"""
    }

    // Slightly oversize car (2.8 m wide x 6.0 m long x 2.0 m tall)
    val features = listOf(
        // Main 3D chassis
        localRect(-1.4, 1.4, -3.0, 3.0, 0.0, 1.2 * scale, "#1E293B"),
        // Tinted cabin / windshield block
        localRect(-1.12, 1.12, -1.5, 1.8, 1.2 * scale, 1.8 * scale, "#38BDF8"),
        // Kommu emerald roof cap
        localRect(-1.04, 1.04, -1.1, 1.25, 1.8 * scale, 2.0 * scale, "#22C55E"),
        // Front headlights
        localRect(-1.2, -0.56, 2.72, 3.06, 0.5 * scale, 1.0 * scale, "#FEF08A"),
        localRect(0.56, 1.2, 2.72, 3.06, 0.5 * scale, 1.0 * scale, "#FEF08A"),
        // Rear taillights
        localRect(-1.2, -0.56, -3.06, -2.72, 0.5 * scale, 1.0 * scale, "#EF4444"),
        localRect(0.56, 1.2, -3.06, -2.72, 0.5 * scale, 1.0 * scale, "#EF4444"),
    ).joinToString(",")

    return """{"type":"FeatureCollection","features":[$features]}"""
}

private fun bearingBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLon = Math.toRadians(lon2 - lon1)
    val y = kotlin.math.sin(dLon) * kotlin.math.cos(phi2)
    val x = kotlin.math.cos(phi1) * kotlin.math.sin(phi2) -
        kotlin.math.sin(phi1) * kotlin.math.cos(phi2) * kotlin.math.cos(dLon)
    return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0
}

// Speed zones matching the nav auto-zoom: 0=<15, 1=15-45, 2=45-80, 3=>80 km/h
private fun speedZone(speedKph: Double): Int = when {
    speedKph > 80.0 -> 3
    speedKph > 45.0 -> 2
    speedKph > 15.0 -> 1
    else -> 0
}

private fun offsetLatLon(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): LatLng {
    if (distanceM <= 0.0) return LatLng(lat, lon)
    val r = 6_371_000.0
    val d = distanceM / r
    val brng = Math.toRadians(bearingDeg)
    val lat1 = Math.toRadians(lat)
    val lon1 = Math.toRadians(lon)
    val lat2 = kotlin.math.asin(
        kotlin.math.sin(lat1) * kotlin.math.cos(d) +
            kotlin.math.cos(lat1) * kotlin.math.sin(d) * kotlin.math.cos(brng)
    )
    val lon2 = lon1 + kotlin.math.atan2(
        kotlin.math.sin(brng) * kotlin.math.sin(d) * kotlin.math.cos(lat1),
        kotlin.math.cos(d) - kotlin.math.sin(lat1) * kotlin.math.sin(lat2)
    )
    return LatLng(Math.toDegrees(lat2), Math.toDegrees(lon2))
}

private fun lerpAngleDeg(currentDeg: Double, targetDeg: Double, alpha: Double): Double {
    val diff = ((targetDeg - currentDeg + 540.0) % 360.0) - 180.0
    return (currentDeg + diff * alpha + 360.0) % 360.0
}

@Composable
private fun LaneGuidanceStrip(lanes: List<LaneInfo>) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC0B1320),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            lanes.forEach { lane ->
                val icon = when {
                    lane.directions.any { it.contains("slight left") } -> Icons.Default.TurnSlightLeft
                    lane.directions.any { it.contains("slight right") } -> Icons.Default.TurnSlightRight
                    lane.directions.any { it.contains("left") } -> Icons.Default.TurnLeft
                    lane.directions.any { it.contains("right") } -> Icons.Default.TurnRight
                    lane.directions.any { it.contains("uturn") } -> Icons.Default.UTurnRight
                    else -> Icons.Default.ArrowUpward
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (lane.active) Color(0xFF22C55E) else Color(0xFF1F2937),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = lane.directions.joinToString(","),
                        tint = if (lane.active) Color.Black else Color(0xFF6B7280),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp).size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RouteOptionRow(
    route: OsmRoute,
    index: Int,
    selected: Boolean,
    fastestSec: Double,
    onClick: () -> Unit,
) {
    val deltaMin = ((route.durationSec - fastestSec) / 60.0).toInt()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Color(0xFF14532D) else Color(0xFF1E2430),
        border = if (selected) BorderStroke(1.5.dp, Color(0xFF4ADE80)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (selected) Color(0xFF22C55E) else Color(0xFF334155),
                    ) {
                        Text(
                            text = route.label.ifBlank { "Route ${index + 1}" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) Color(0xFF0B1320) else Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    if (deltaMin > 0) {
                        Text(
                            text = "+$deltaMin min",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFBBF24),
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "%.1f km".format(route.distanceM / 1000.0),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                    Text(
                        text = "%.0f min".format(route.durationSec / 60.0),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) Color(0xFF4ADE80) else Color.White,
                    )
                }
            }

            route.tollSummary?.let { toll ->
                val isFree = toll.tollCount == 0 && toll.tolledKm < 0.5
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = if (isFree) Color(0xFF064E3B) else Color(0xFF451A03),
                    ) {
                        val badgeText = when {
                            isFree -> "Toll-Free"
                            toll.tollCount > 0 -> "${toll.tollCount} Toll${if (toll.tollCount > 1) "s" else ""}"
                            else -> "Toll Road"
                        }
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isFree) Color(0xFF6EE7B7) else Color(0xFFFBBF24),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (!isFree) {
                        val details = buildList {
                            if (toll.tolledKm >= 0.5) add("%.1f km tolled".format(toll.tolledKm))
                            if (toll.estimatedRm > 0.0) add("Est. RM %.2f".format(toll.estimatedRm))
                            if (toll.plazaNames.isNotEmpty()) add(toll.plazaNames.take(2).joinToString(", "))
                        }.joinToString(" • ")
                        if (details.isNotBlank()) {
                            Text(
                                text = details,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFDE68A),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MalaysiaOsmMapView(
    lat: Double,
    lon: Double,
    bearing: Double?,
    speedMps: Double,
    route: OsmRoute?,
    allRoutes: List<OsmRoute>,
    isNavigating: Boolean,
    isRoutePreview: Boolean,
    simulating: Boolean,
    isFollowingGps: Boolean,
    recenterTrigger: Int,
    is3dTilt: Boolean,
    zoneZooms: List<Double>,
    darkMapMode: Boolean,
    satelliteMode: Boolean,
    colorTheme: MapColorTheme,
    pendingPin: com.kommu.companion.nav.PlaceResult?,
    jumpToPinTrigger: Int,
    onUserPanMap: () -> Unit,
    onCameraTargetChanged: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val currentOnTargetChanged by rememberUpdatedState(onCameraTargetChanged)
    val currentOnUserPanMap by rememberUpdatedState(onUserPanMap)
    var smoothedBearing by remember { mutableDoubleStateOf(bearing ?: 0.0) }
    var followZoom by remember { mutableDoubleStateOf(0.0) }
    var styleRevision by remember { mutableIntStateOf(0) }
    var isFirstStyleLoad by remember { mutableStateOf(true) }
    val currentColorTheme by rememberUpdatedState(colorTheme)
    val styleBuilder = remember(darkMapMode, satelliteMode) {
        if (satelliteMode) {
            val satJson = """
                {
                  "version": 8,
                  "sources": {
                    "esri-sat": {
                      "type": "raster",
                      "tiles": ["https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"],
                      "tileSize": 256
                    }
                  },
                  "layers": [
                    {"id": "esri-sat-layer", "type": "raster", "source": "esri-sat"}
                  ]
                }
            """.trimIndent()
            Style.Builder().fromJson(satJson)
        } else {
            val uri = if (darkMapMode) {
                "https://tiles.openfreemap.org/styles/dark"
            } else {
                "https://tiles.openfreemap.org/styles/liberty"
            }
            Style.Builder().fromUri(uri)
        }
    }

    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                map.setStyle(styleBuilder) { loadedStyle ->
                    if (!satelliteMode) {
                        applyMapColorTheme(loadedStyle, darkMapMode, currentColorTheme)
                    }
                    styleRevision++
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(lat, lon))
                        .zoom(15.0)
                        .tilt(if (is3dTilt) 50.0 else 0.0)
                        .build()
                }
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        currentOnUserPanMap()
                    }
                }
                map.addOnCameraIdleListener {
                    val target = map.cameraPosition.target ?: return@addOnCameraIdleListener
                    currentOnTargetChanged(target.latitude, target.longitude)
                }
            }
        }
    }

    LaunchedEffect(isNavigating) {
        val density = context.resources.displayMetrics.density
        val topPx = ((if (isNavigating) 138f else 72f) * density).toInt()
        val rightPx = (12f * density).toInt()
        mapView.getMapAsync { map ->
            map.uiSettings.setCompassMargins(0, topPx, rightPx, 0)
        }
    }

    LaunchedEffect(darkMapMode, satelliteMode) {
        if (isFirstStyleLoad) {
            isFirstStyleLoad = false
            return@LaunchedEffect
        }
        mapView.getMapAsync { map ->
            map.setStyle(styleBuilder) { loadedStyle ->
                if (!satelliteMode) {
                    applyMapColorTheme(loadedStyle, darkMapMode, currentColorTheme)
                }
                styleRevision++
            }
        }
    }

    LaunchedEffect(colorTheme) {
        if (satelliteMode) return@LaunchedEffect
        mapView.getMapAsync { map ->
            val loadedStyle = map.style ?: return@getMapAsync
            if (colorTheme == MapColorTheme.DEFAULT) {
                map.setStyle(styleBuilder) { restored ->
                    // applyMapColorTheme bails out for DEFAULT, so the building cap needs its own hook
                    applyBuildingHeightLimit(restored)
                    styleRevision++
                }
            } else {
                applyMapColorTheme(loadedStyle, darkMapMode, colorTheme)
            }
        }
    }

    LaunchedEffect(jumpToPinTrigger) {
        val pin = pendingPin ?: return@LaunchedEffect
        mapView.getMapAsync { map ->
            val pos = CameraPosition.Builder()
                .target(LatLng(pin.latitude, pin.longitude))
                .zoom(16.5)
                .tilt(0.0)
                .bearing(0.0)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 600)
        }
    }

    // Fit camera to show all routes during Route Preview (flat 2D top-down with dp->px padding)
    LaunchedEffect(isRoutePreview, allRoutes) {
        if (!isRoutePreview || allRoutes.isEmpty()) return@LaunchedEffect
        val points = allRoutes.flatMap { it.geometry }
        if (points.size < 2) return@LaunchedEffect
        val leftPx = with(density) { 48.dp.roundToPx() }
        val topPx = with(density) { 72.dp.roundToPx() }
        val rightPx = with(density) { 48.dp.roundToPx() }
        val bottomPx = with(density) { (170 + allRoutes.size * 68).dp.roundToPx() }
        mapView.getMapAsync { map ->
            val bounds = LatLngBounds.Builder().apply {
                include(LatLng(lat, lon))
                points.forEach { include(LatLng(it.latitude, it.longitude)) }
            }.build()
            val cam = map.getCameraForLatLngBounds(
                bounds,
                intArrayOf(leftPx, topPx, rightPx, bottomPx),
                0.0,
                0.0,
            )
            if (cam != null) {
                map.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 650)
            } else {
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, leftPx, topPx, rightPx, bottomPx), 650)
            }
        }
    }

    // Continuous Google Maps-style car-following camera (with low-speed bearing guard, auto-zoom & look-ahead)
    LaunchedEffect(lat, lon, bearing, speedMps, isFollowingGps, isNavigating, isRoutePreview, is3dTilt, recenterTrigger, simulating, zoneZooms) {
        if (!isFollowingGps || isRoutePreview || pendingPin != null) return@LaunchedEffect
        val fallbackBearing = route?.geometry?.let { g ->
            if (g.size >= 2) bearingBetween(g[0].latitude, g[0].longitude, g[1].latitude, g[1].longitude) else null
        }
        if (speedMps >= 1.5 && bearing != null) {
            smoothedBearing = lerpAngleDeg(smoothedBearing, bearing, 0.45)
        } else if (smoothedBearing == 0.0 && fallbackBearing != null) {
            smoothedBearing = fallbackBearing
        }
        val effectiveBearing = if (isNavigating) smoothedBearing else 0.0
        val speedKph = speedMps * 3.6
        val targetZoom = if (isNavigating) zoneZooms[speedZone(speedKph)] else 15.0
        // In 3D driving mode, shift target slightly ahead so the car puck sits in the lower third of the screen.
        // Scale by zoom (45 m at the z16.7 reference) so the car keeps the same screen height in every
        // speed zone and with any user zoom tuning — otherwise low-speed close zoom pushes it too low.
        val lookAheadM = if (isNavigating && is3dTilt) 45.0 * Math.pow(2.0, 16.7 - targetZoom) else 0.0
        followZoom = targetZoom
        val targetLatLng = offsetLatLon(lat, lon, effectiveBearing, lookAheadM)
        // Top padding pushes the camera view centre down so the car sits in the lower third
        val topPadPx = mapView.height * 0.52
        mapView.getMapAsync { map ->
            val pos = CameraPosition.Builder()
                .target(targetLatLng)
                .zoom(targetZoom)
                .tilt(if (is3dTilt && isNavigating) 60.0 else if (is3dTilt) 45.0 else 0.0)
                .bearing(effectiveBearing)
                .padding(0.0, topPadPx, 0.0, 0.0)
                .build()
            if (simulating) {
                // Instant snap at 10 Hz keeps the car locked to the camera target (ease lags behind)
                map.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
            } else {
                map.easeCamera(CameraUpdateFactory.newCameraPosition(pos), 750)
            }
        }
    }

    // Route lines: only re-serialised when the route set or style changes, not on every GPS tick
    LaunchedEffect(route, allRoutes, styleRevision) {
        mapView.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync

            // Alternative routes in muted gray-blue
            val altSourceId = "ka2-alt-routes-source"
            val altLayerId = "ka2-alt-routes-layer"
            val alts = allRoutes.filter { it.routeId != route?.routeId && it.geometry.size >= 2 }
            val altFeatures = alts.joinToString(",") { alt ->
                val coords = alt.geometry.joinToString(",") { "[${it.longitude},${it.latitude}]" }
                """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coords]}}"""
            }
            val altGeoJson = """{"type":"FeatureCollection","features":[$altFeatures]}"""
            val existingAlt = style.getSourceAs<GeoJsonSource>(altSourceId)
            if (existingAlt != null) {
                existingAlt.setGeoJson(altGeoJson)
            } else {
                style.addSource(GeoJsonSource(altSourceId, altGeoJson))
                style.addLayer(
                    LineLayer(altLayerId, altSourceId).withProperties(
                        PropertyFactory.lineColor("#64748B"),
                        PropertyFactory.lineWidth(4.5f),
                        PropertyFactory.lineOpacity(0.7f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    )
                )
            }

            // Active selected route in bright green
            val sourceId = "ka2-route-source"
            val layerId = "ka2-route-layer"
            if (route != null && route.geometry.size >= 2) {
                val coordsJson = route.geometry.joinToString(",") { "[${it.longitude},${it.latitude}]" }
                val geoJson = """{"type":"Feature","geometry":{"type":"LineString","coordinates":[$coordsJson]}}"""
                val existing = style.getSourceAs<GeoJsonSource>(sourceId)
                if (existing != null) {
                    existing.setGeoJson(geoJson)
                } else {
                    style.addSource(GeoJsonSource(sourceId, geoJson))
                    style.addLayer(
                        LineLayer(layerId, sourceId).withProperties(
                            PropertyFactory.lineColor("#22C55E"),
                            PropertyFactory.lineWidth(6f),
                            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                        )
                    )
                }
            } else {
                style.getSourceAs<GeoJsonSource>(sourceId)?.setGeoJson("""{"type":"FeatureCollection","features":[]}""")
            }
        }
    }

    // True 3D Extruded Car Model (FillExtrusionLayer)
    LaunchedEffect(route, lat, lon, followZoom, isFollowingGps, isNavigating, styleRevision) {
        mapView.getMapAsync { map ->
            val style = map.style ?: return@getMapAsync
            val heading = bearing ?: route?.geometry?.let { g ->
                if (g.size >= 2) bearingBetween(g[0].latitude, g[0].longitude, g[1].latitude, g[1].longitude) else 0.0
            } ?: 0.0
            val carSourceId = "ka2-car-3d-source"
            val carLayerId = "ka2-car-3d-layer"
            val carZoom = if (isFollowingGps && isNavigating && followZoom > 0.0) followZoom else map.cameraPosition.zoom
            val carGeoJson = build3dCarGeoJson(lat, lon, heading, carZoom)
            // Rebuild layer/source: setGeoJson on the live source does not repaint while the camera
            // is animating (the car stays at its first position until some other style change).
            style.getSourceAs<GeoJsonSource>(carSourceId)?.let { old ->
                style.removeLayer(carLayerId)
                style.removeSource(old)
            }
            style.addSource(GeoJsonSource(carSourceId, carGeoJson))
            style.addLayer(
                FillExtrusionLayer(carLayerId, carSourceId).withProperties(
                    PropertyFactory.fillExtrusionColor(Expression.get("color")),
                    PropertyFactory.fillExtrusionBase(Expression.get("base")),
                    PropertyFactory.fillExtrusionHeight(Expression.get("height")),
                    PropertyFactory.fillExtrusionOpacity(0.96f),
                )
            )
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

    AndroidView(factory = { mapView }, modifier = modifier)
}
