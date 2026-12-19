package com.kommu.companion.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kommu.companion.nav.LaneInfo
import com.kommu.companion.nav.NavCoordinator
import com.kommu.companion.nav.NavForegroundService
import com.kommu.companion.nav.OsmRoute
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NavigationScreen(navCoordinator: NavCoordinator) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val navState by navCoordinator.uiState.collectAsState()
    val gps by NavForegroundService.gpsState.collectAsState()
    var recenterTrigger by remember { mutableIntStateOf(0) }
    var is3dTilt by remember { mutableStateOf(true) }
    var showNavOptions by remember { mutableStateOf(false) }
    var showFavoritesDialog by remember { mutableStateOf(false) }
    var showSearchDuringNav by remember { mutableStateOf(false) }
    var editSavedTarget by remember { mutableStateOf<String?>(null) } // "home" or "work"
    var manageSavedTarget by remember { mutableStateOf<String?>(null) } // long-press menu for "home" or "work"

    // Pin Preview / Drag-to-adjust state
    var pendingPin by remember { mutableStateOf<com.kommu.companion.nav.PlaceResult?>(null) }
    var pinPurpose by remember { mutableStateOf("navigate") } // "navigate" | "home" | "work" | "fav"
    var pendingSavedKind by remember { mutableStateOf<String?>(null) } // "home" | "work" | null
    var jumpToPinTrigger by remember { mutableIntStateOf(0) }
    var darkMapMode by remember { mutableStateOf(false) }
    var satelliteMode by remember { mutableStateOf(false) }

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

    Box(modifier = Modifier.fillMaxSize()) {
        MalaysiaOsmMapView(
            lat = gps.latitude,
            lon = gps.longitude,
            bearing = gps.bearing,
            route = navState.activeRoute,
            allRoutes = navState.alternativeRoutes,
            recenterTrigger = recenterTrigger,
            is3dTilt = is3dTilt,
            darkMapMode = darkMapMode,
            satelliteMode = satelliteMode,
            pendingPin = pendingPin,
            jumpToPinTrigger = jumpToPinTrigger,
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
            // Search Bar (auto-hidden during active navigation unless user taps Search icon)
            if (navState.activeRoute == null || showSearchDuringNav) {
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
            if (navState.activeRoute == null && pendingPin == null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                val nextStep = route.steps.getOrNull(navState.currentStepIndex + 1)
                val activeLanes = currentStep?.lanes?.takeIf { it.isNotEmpty() }
                    ?: nextStep?.lanes?.takeIf { it.isNotEmpty() }
                    ?: emptyList()

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xEE0F3D2E)),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF14532D),
                                    modifier = Modifier.size(64.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = maneuverIcon(currentStep?.maneuver ?: ""),
                                            contentDescription = null,
                                            tint = Color(0xFF4ADE80),
                                            modifier = Modifier.size(50.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${navState.distanceToTurnM.toInt()} m",
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color(0xFF4ADE80),
                                    )
                                    Text(
                                        text = navState.nextInstruction,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (nextStep != null && nextStep.instruction.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "Then: ${nextStep.instruction}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFFA7F3D0),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            Column(
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                IconButton(onClick = { showSearchDuringNav = !showSearchDuringNav }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Search, contentDescription = "Search New Destination", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { navCoordinator.toggleMute() }, modifier = Modifier.size(30.dp)) {
                                    Icon(
                                        if (navState.voiceMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                        contentDescription = "Voice",
                                        tint = Color(0xFF4ADE80),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(onClick = { showNavOptions = true }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Default.Tune, contentDescription = "Nav Options", tint = Color(0xFF93C5FD), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (activeLanes.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                LaneGuidanceStrip(lanes = activeLanes)
                            }
                        }

                        // Alternative Route Chooser (when OSRM returns > 1 route)
                        if (navState.alternativeRoutes.size > 1) {
                            Spacer(Modifier.height(8.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(navState.alternativeRoutes) { idx, alt ->
                                    val selected = idx == navState.selectedRouteIndex
                                    FilterChip(
                                        selected = selected,
                                        onClick = { navCoordinator.selectRoute(idx) },
                                        label = {
                                            Text(
                                                "Route ${idx + 1}: %.1f km • %.0f min".format(alt.distanceM / 1000.0, alt.durationSec / 60.0),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Recenter GPS & 3D Tilt Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = if (navState.activeRoute != null && pendingPin == null) 76.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            SmallFloatingActionButton(
                onClick = {
                    is3dTilt = !is3dTilt
                    recenterTrigger++
                },
                containerColor = Color(0xEE141821),
                contentColor = if (is3dTilt) Color(0xFF4ADE80) else Color.White,
            ) {
                Text(if (is3dTilt) "3D" else "2D", fontWeight = FontWeight.Bold)
            }
            FloatingActionButton(
                onClick = { recenterTrigger++ },
                containerColor = Color(0xEE141821),
                contentColor = Color(0xFF4ADE80),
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

        // Bottom Trip Bar (when navigating) OR subtle GPS Pill (when idle, above MapLibre watermark)
        val activeRoute = navState.activeRoute
        if (activeRoute != null && pendingPin == null) {
            val etaText = remember(activeRoute.routeId) { formatEta(activeRoute.durationSec) }
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xEE141821)),
            ) {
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
                            text = "%.1f km • %.0f min".format(activeRoute.distanceM / 1000.0, activeRoute.durationSec / 60.0),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD1D5DB),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
            }
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 30.dp)
                    .background(Color(0xCC141821), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (gps.hasFix) {
                        "GPS: %.5f, %.5f • %s".format(gps.latitude, gps.longitude, navState.statusText)
                    } else {
                        "Waiting for phone GPS • ${navState.statusText}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFD1D5DB),
                )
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Dark Map Theme")
                        Switch(checked = darkMapMode, onCheckedChange = { darkMapMode = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Satellite / Aerial View")
                        Switch(checked = satelliteMode, onCheckedChange = { satelliteMode = it })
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

private fun maneuverIcon(maneuver: String) = when {
    maneuver.contains("roundabout") || maneuver.contains("rotary") -> Icons.Default.RoundaboutRight
    maneuver.contains("fork") && maneuver.contains("left") -> Icons.Default.ForkLeft
    maneuver.contains("fork") -> Icons.Default.ForkRight
    maneuver.contains("slight left") -> Icons.Default.TurnSlightLeft
    maneuver.contains("slight right") -> Icons.Default.TurnSlightRight
    maneuver.contains("left") -> Icons.Default.TurnLeft
    maneuver.contains("right") -> Icons.Default.TurnRight
    maneuver.contains("uturn") -> Icons.Default.UTurnRight
    else -> Icons.Default.ArrowUpward
}

private fun createCarArrowBitmap(): Bitmap {
    val size = 112
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val cx = size / 2f
    val cy = size / 2f

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    canvas.drawCircle(cx, cy, 46f, ringPaint)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.parseColor("#0F172A") }
    canvas.drawCircle(cx, cy, 40f, bgPaint)

    val arrowPath = Path().apply {
        moveTo(cx, cy - 28f)
        lineTo(cx + 22f, cy + 20f)
        lineTo(cx, cy + 10f)
        lineTo(cx - 22f, cy + 20f)
        close()
    }
    val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.parseColor("#4ADE80")
        style = Paint.Style.FILL
    }
    canvas.drawPath(arrowPath, arrowPaint)
    return bmp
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

@Composable
private fun LaneGuidanceStrip(lanes: List<LaneInfo>) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xCC0B1320),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "${lanes.size} lanes",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFA7F3D0),
            )
            Spacer(Modifier.height(5.dp))
            Row(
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp).size(24.dp),
                        )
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
    route: OsmRoute?,
    allRoutes: List<OsmRoute>,
    recenterTrigger: Int,
    is3dTilt: Boolean,
    darkMapMode: Boolean,
    satelliteMode: Boolean,
    pendingPin: com.kommu.companion.nav.PlaceResult?,
    jumpToPinTrigger: Int,
    onCameraTargetChanged: (Double, Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnTargetChanged by rememberUpdatedState(onCameraTargetChanged)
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
                map.setStyle(styleBuilder) {
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(lat, lon))
                        .zoom(15.0)
                        .tilt(if (is3dTilt) 50.0 else 0.0)
                        .build()
                }
                map.addOnCameraIdleListener {
                    val target = map.cameraPosition.target ?: return@addOnCameraIdleListener
                    currentOnTargetChanged(target.latitude, target.longitude)
                }
            }
        }
    }

    LaunchedEffect(darkMapMode, satelliteMode) {
        mapView.getMapAsync { map ->
            map.setStyle(styleBuilder)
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

    LaunchedEffect(recenterTrigger, is3dTilt) {
        mapView.getMapAsync { map ->
            val pos = CameraPosition.Builder()
                .target(LatLng(lat, lon))
                .zoom(if (route != null) 16.0 else 15.0)
                .tilt(if (is3dTilt) 50.0 else 0.0)
                .bearing(bearing ?: 0.0)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 600)
        }
    }

    LaunchedEffect(route, allRoutes, lat, lon) {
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

            // Directional Car / Arrow Puck
            val heading = bearing ?: route?.geometry?.let { g ->
                if (g.size >= 2) bearingBetween(g[0].latitude, g[0].longitude, g[1].latitude, g[1].longitude) else 0.0
            } ?: 0.0
            val gpsSourceId = "ka2-gps-source"
            val gpsLayerId = "ka2-gps-layer"
            val puckImageId = "ka2-car-puck"
            if (style.getImage(puckImageId) == null) {
                style.addImage(puckImageId, createCarArrowBitmap())
            }
            val gpsGeoJson = """{"type":"Feature","geometry":{"type":"Point","coordinates":[$lon,$lat]}}"""
            val existingGps = style.getSourceAs<GeoJsonSource>(gpsSourceId)
            if (existingGps != null) {
                existingGps.setGeoJson(gpsGeoJson)
                (style.getLayer(gpsLayerId) as? SymbolLayer)?.setProperties(
                    PropertyFactory.iconRotate(heading.toFloat())
                )
            } else {
                style.addSource(GeoJsonSource(gpsSourceId, gpsGeoJson))
                style.addLayer(
                    SymbolLayer(gpsLayerId, gpsSourceId).withProperties(
                        PropertyFactory.iconImage(puckImageId),
                        PropertyFactory.iconSize(0.65f),
                        PropertyFactory.iconRotate(heading.toFloat()),
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                    )
                )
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

    AndroidView(factory = { mapView }, modifier = modifier)
}
