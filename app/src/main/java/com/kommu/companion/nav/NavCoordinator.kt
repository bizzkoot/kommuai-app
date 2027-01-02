package com.kommu.companion.nav

import android.content.Context
import android.util.Log
import com.kommu.companion.ble.Ka2DeviceState
import com.kommu.companion.ble.Ka2NavStop
import com.kommu.companion.ble.Ka2Repository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

data class NavUiState(
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<PlaceResult> = emptyList(),
    val selectedDestination: PlaceResult? = null,
    val isRoutePreview: Boolean = false,
    val alternativeRoutes: List<OsmRoute> = emptyList(),
    val selectedRouteIndex: Int = 0,
    val activeRoute: OsmRoute? = null,
    val currentStepIndex: Int = 0,
    val nextStepIndex: Int = -1,
    /** True while the user is peeking a step via the prev/next buttons. */
    val previewingStep: Boolean = false,
    val nextInstruction: String = "",
    val afterNextInstruction: String = "",
    val distanceToTurnM: Double = 0.0,
    val remainingDistanceM: Double = 0.0,
    val remainingDurationSec: Double = 0.0,
    val offRoute: Boolean = false,
    val upcomingHint: RoadHint? = null,
    val upcomingHintDistanceM: Double = 0.0,
    val isDeadReckoning: Boolean = false,
    val ka2FeedbackWarning: String = "",
    val ka2SlopeLabel: String = "",
    val steerTakeoverText: String = "",
    val steerTakeoverDetail: String = "",
    val steerTakeoverUrgent: Boolean = false,
    val voiceMuted: Boolean = false,
    val useMalayVoice: Boolean = false,
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val steerAlertSensitivity: SteerAlertSensitivity = SteerAlertSensitivity.STANDARD,
    val currentSpeedLimitKph: Int? = null,
    val savedPlaces: SavedPlacesState = SavedPlacesState(),
    val statusText: String = "Search a Malaysian destination",
    val simulating: Boolean = false,
    val simPaused: Boolean = false,
    val simSpeedMult: Int = 3,
)

/** Google-style guidance distance: 1.7 km, 350 m, 60 m. */
fun formatDistance(meters: Double): String = when {
    meters >= 10000.0 -> "%.0f km".format(meters / 1000.0)
    meters >= 1000.0 -> "%.1f km".format(meters / 1000.0)
    meters >= 100.0 -> "${((meters / 10.0).roundToInt() * 10)} m"
    else -> "${meters.roundToInt()} m"
}

class NavCoordinator(
    context: Context,
    private val ka2Repo: Ka2Repository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val savedStore = SavedPlacesStore(context)
    private val prefs = context.getSharedPreferences("kommu_nav", Context.MODE_PRIVATE)
    val voiceAssistant = NavVoiceAssistant(context)

    private val _uiState = MutableStateFlow(
        NavUiState(
            savedPlaces = savedStore.load(),
            voiceMuted = prefs.getBoolean("voiceMuted", false),
            useMalayVoice = prefs.getBoolean("useMalayVoice", false),
            avoidTolls = prefs.getBoolean("avoidTolls", false),
            avoidHighways = prefs.getBoolean("avoidHighways", false),
            steerAlertSensitivity = prefs.getString("steerAlertSensitivity", null)
                ?.let { runCatching { SteerAlertSensitivity.valueOf(it) }.getOrNull() }
                ?: SteerAlertSensitivity.STANDARD,
        )
    )
    val uiState: StateFlow<NavUiState> = _uiState.asStateFlow()

    /** Re-reads kommu_nav / kommu_saved_places after a backup restore overwrote them on disk. */
    fun reloadFromPrefs() {
        val muted = prefs.getBoolean("voiceMuted", false)
        voiceAssistant.muted = muted
        val malay = prefs.getBoolean("useMalayVoice", false)
        voiceAssistant.setMalayLanguage(malay)
        _uiState.update {
            it.copy(
                savedPlaces = savedStore.load(),
                voiceMuted = muted,
                useMalayVoice = malay,
                avoidTolls = prefs.getBoolean("avoidTolls", false),
                avoidHighways = prefs.getBoolean("avoidHighways", false),
                steerAlertSensitivity = prefs.getString("steerAlertSensitivity", null)
                    ?.let { raw -> runCatching { SteerAlertSensitivity.valueOf(raw) }.getOrNull() }
                    ?: SteerAlertSensitivity.STANDARD,
            )
        }
    }

    /** KA2-owned state (stops, nav status, live `nv` banner) mirrored for the UI. */
    val ka2State: StateFlow<Ka2DeviceState> = ka2Repo.deviceState
    val ka2Banner: StateFlow<com.kommu.companion.ble.Ka2NavBanner?> = ka2Repo.driveState
        .map { it.nav }
        .stateIn(scope, SharingStarted.Eagerly, null)
    val ka2Connected: StateFlow<Boolean> = ka2Repo.ble.status
        .map { it == com.kommu.companion.ble.BleConnectionStatus.CONNECTED }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private var lastHandledRequestId: String = ""
    private var ka2RouteJob: Job? = null

    // Route progress (see prepareRoute / projectOnRoute)
    private var routeCum = DoubleArray(0)
    private var routeCurv = DoubleArray(0)
    private var lastSteerAlertKey = ""
    private var stepCum = DoubleArray(0)
    private var preparedHints: List<Pair<Double, RoadHint>> = emptyList()
    private var lastProgressM = 0.0
    private var previewStepIndex: Int = -1
    private var liveStepIndex: Int = -1
    private var lastLat = 0.0
    private var lastLon = 0.0
    private var hasPosition = false
    private var lastGoodGpsAtMs = 0L
    private var lastDeadReckonTickMs = 0L
    private var offRouteSinceMs = 0L
    private var lastRerouteAtMs = 0L
    private var rerouteHoldUntilMs = 0L
    private var rerouteHoldLat = 0.0
    private var rerouteHoldLon = 0.0
    private var rerouting = false
    private var arrivalAnnounced = false
    private var startupAdoptDone = false
    private var pendingAdoptStop: Ka2NavStop? = null

    init {
        voiceAssistant.muted = _uiState.value.voiceMuted
        voiceAssistant.setMalayLanguage(_uiState.value.useMalayVoice)
        scope.launch {
            ka2Repo.deviceState
                .mapNotNull { it.navRouteRequest }
                .distinctUntilChanged()
                .collect { req ->
                    handleKa2RouteRequest(req)
                }
        }
        // KA2 owns the stop list and keeps it across app restarts. If this app starts while KA2 is
        // already navigating (killed by the OS, reopened mid-drive), adopt the active stop so both
        // screens agree instead of the phone sitting idle while KA2 guides.
        scope.launch {
            ka2Repo.deviceState
                .map { it.navStops }
                .distinctUntilChanged()
                .collect { stops ->
                    if (startupAdoptDone) return@collect
                    val head = stops.firstOrNull() ?: return@collect // first non-empty stop list only
                    startupAdoptDone = true
                    val s = _uiState.value
                    if (s.selectedDestination == null && s.activeRoute == null && !s.isRoutePreview && !s.isSearching) {
                        // routing needs a real start position, else the leg collapses to 0 m
                        if (hasPosition) adoptKa2Stop(head) else pendingAdoptStop = head
                    }
                }
        }
    }

    /** Rebuilds phone-side navigation for a stop KA2 already has (app restart / OS kill). */
    private fun adoptKa2Stop(stop: Ka2NavStop) {
        val name = stop.name.ifBlank { stop.placeName }.ifBlank { "KA2 Destination" }
        val place = PlaceResult(name = name, address = stop.placeName.ifBlank { name }, latitude = stop.latitude, longitude = stop.longitude)
        val opts = _uiState.value
        val sLat = if (hasPosition) lastLat else place.latitude
        val sLon = if (hasPosition) lastLon else place.longitude
        scope.launch {
            val routes = MalaysiaOsmClient.fetchRoutes(
                sLat, sLon, place.latitude, place.longitude,
                avoidTolls = opts.avoidTolls, avoidHighways = opts.avoidHighways,
            )
            val fresh = routes.firstOrNull()?.takeIf { it.distanceM > 30.0 } ?: return@launch
            prepareRoute(fresh)
            arrivalAnnounced = false
            val currentIdx = firstMeaningfulIndex(fresh)
            val nextIdx = nextMeaningfulIndex(fresh, currentIdx)
            _uiState.update {
                it.copy(
                    selectedDestination = place,
                    alternativeRoutes = routes,
                    selectedRouteIndex = 0,
                    activeRoute = fresh,
                    isRoutePreview = false,
                    currentStepIndex = currentIdx,
                    nextStepIndex = nextIdx,
                    nextInstruction = fresh.steps.getOrNull(currentIdx)?.instruction.orEmpty(),
                    afterNextInstruction = if (nextIdx >= 0) fresh.steps[nextIdx].instruction else "",
                    remainingDistanceM = fresh.distanceM,
                    remainingDurationSec = fresh.durationSec,
                    statusText = "Resumed: ${place.name}",
                )
            }
            ka2Repo.setNavLocationSource("phone")
            Log.i("KommuNav", "Adopted KA2 stop '${place.name}' on app start, routes=${routes.size}")
        }
    }

    fun updateSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun search(nearLat: Double, nearLon: Double) {
        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) return
        // While navigating, searching means "along the route ahead" — bias to a point ~2 km ahead
        // and keep only results within 3 km of the route corridor.
        val activeRoute = _uiState.value.activeRoute
        val alongRoute = activeRoute != null
        val bias = if (alongRoute) pointAlongRoute(activeRoute!!, lastProgressM + 2000.0) else nearLat to nearLon
        scope.launch {
            _uiState.update { it.copy(isSearching = true, statusText = "Searching Malaysia OSM...") }
            var results = MalaysiaOsmClient.searchPlaces(query, bias.first, bias.second)
            if (activeRoute != null) {
                results = results.filter {
                    MalaysiaOsmClient.distanceToPolylineMeters(activeRoute.geometry, it.latitude, it.longitude) <= 3000.0
                }
            }
            Log.i("KommuNav", "OSM search query='$query' near=(${bias.first},${bias.second}) alongRoute=$alongRoute results=${results.size}")
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchResults = results,
                    statusText = when {
                        results.isEmpty() && alongRoute -> "Nothing found along the route"
                        results.isEmpty() -> "No places found"
                        alongRoute -> "${results.size} places along the route"
                        else -> "${results.size} places found"
                    },
                )
            }
        }
    }

    private fun pointAlongRoute(route: OsmRoute, cum: Double): Pair<Double, Double> {
        if (routeCum.size == route.geometry.size && route.geometry.isNotEmpty()) {
            return pointOnRoute(route, cum.coerceIn(0.0, routeCum.last()))
        }
        val g = route.geometry
        return g[g.size / 2].latitude to g[g.size / 2].longitude
    }

    fun selectDestinationAndRoute(
        place: PlaceResult,
        startLat: Double,
        startLon: Double,
        autoStart: Boolean = false,
    ) {
        scope.launch {
            _uiState.update {
                it.copy(
                    selectedDestination = place,
                    searchResults = emptyList(),
                    savedPlaces = savedStore.addRecent(place),
                    statusText = "Calculating routes to ${place.name}...",
                )
            }
            val opts = _uiState.value
            val routes = MalaysiaOsmClient.fetchRoutes(
                startLat, startLon, place.latitude, place.longitude,
                avoidTolls = opts.avoidTolls, avoidHighways = opts.avoidHighways,
            )
            if (routes.isEmpty()) {
                Log.w("KommuNav", "OSRM route failed to ${place.name}")
                _uiState.update { it.copy(statusText = "Failed to fetch OSM route") }
                return@launch
            }
            Log.i("KommuNav", "OSRM routes=${routes.size} primary id=${routes.first().routeId} dist=${routes.first().distanceM.toInt()}m")
            _uiState.update {
                it.copy(
                    isRoutePreview = !autoStart,
                    alternativeRoutes = routes,
                    selectedRouteIndex = 0,
                    activeRoute = null,
                    statusText = "${routes.size} route${if (routes.size > 1) "s" else ""} to ${place.name}",
                )
            }
            if (autoStart) startNavigation()
        }
    }

    fun startNavigation() {
        stopSimulation()
        val state = _uiState.value
        val route = state.alternativeRoutes.getOrNull(state.selectedRouteIndex) ?: return
        val place = state.selectedDestination
        prepareRoute(route)
        arrivalAnnounced = false
        offRouteSinceMs = 0L
        lastRerouteAtMs = 0L
        rerouteHoldUntilMs = 0L
        val currentIdx = firstMeaningfulIndex(route)
        val nextIdx = nextMeaningfulIndex(route, currentIdx)
        val instruction = route.steps.getOrNull(currentIdx)?.instruction.orEmpty()
        _uiState.update {
            it.copy(
                isRoutePreview = false,
                activeRoute = route,
                currentStepIndex = currentIdx,
                nextStepIndex = nextIdx,
                nextInstruction = instruction,
                afterNextInstruction = if (nextIdx >= 0) route.steps[nextIdx].instruction else "",
                distanceToTurnM = stepCum.getOrElse(currentIdx) { 0.0 },
                remainingDistanceM = route.distanceM,
                remainingDurationSec = route.durationSec,
                statusText = "Navigating: ${place?.name ?: "Destination"}",
            )
        }
        voiceAssistant.speak("Starting navigation to ${place?.name ?: "destination"}. $instruction")

        // KA2 asks for a fresh route once the stop is added (see handleKa2RouteRequest).
        // Skip the add when KA2 already has this destination as its head stop (resumed trip).
        if (place != null) {
            ka2Repo.setNavLocationSource("phone")
            val head = ka2Repo.deviceState.value.navStops.firstOrNull()
            val alreadyHead = head != null &&
                Math.abs(head.latitude - place.latitude) < 1e-5 && Math.abs(head.longitude - place.longitude) < 1e-5
            if (!alreadyHead) ka2Repo.navAddStop(place.name, place.latitude, place.longitude, place.address)
        }
    }

    fun selectRoute(index: Int) {
        val routes = _uiState.value.alternativeRoutes
        val route = routes.getOrNull(index) ?: return
        if (_uiState.value.isRoutePreview) {
            _uiState.update { it.copy(selectedRouteIndex = index) }
            return
        }
        prepareRoute(route)
        arrivalAnnounced = false
        val currentIdx = firstMeaningfulIndex(route)
        val nextIdx = nextMeaningfulIndex(route, currentIdx)
        _uiState.update {
            it.copy(
                selectedRouteIndex = index,
                activeRoute = route,
                currentStepIndex = currentIdx,
                nextStepIndex = nextIdx,
                nextInstruction = route.steps.getOrNull(currentIdx)?.instruction.orEmpty(),
                afterNextInstruction = if (nextIdx >= 0) route.steps[nextIdx].instruction else "",
                distanceToTurnM = (stepCum.getOrElse(currentIdx) { 0.0 } - lastProgressM).coerceAtLeast(0.0),
                remainingDistanceM = (route.distanceM - lastProgressM).coerceAtLeast(0.0),
                remainingDurationSec = remainingDurationSec(route, lastProgressM),
            )
        }
        // appbridged rejects a second response for an already-answered requestId, so re-push the stop
        // list to make KA2 request a route again and answer that one with the newly selected route.
        if (_uiState.value.selectedDestination != null) pushStopsToKa2()
    }

    /**
     * Makes KA2 re-request a route (only a stop-list or source change triggers that). Re-adds the
     * WHOLE stop list with the existing ids so a multi-stop trip is not reduced to one leg.
     */
    private fun pushStopsToKa2() {
        val stops = ka2Repo.deviceState.value.navStops
        ka2Repo.navClearStops()
        if (stops.isNotEmpty()) {
            stops.forEach { s ->
                ka2Repo.navAddStop(
                    name = s.name.ifBlank { s.placeName },
                    latitude = s.latitude,
                    longitude = s.longitude,
                    address = s.placeName,
                    stopId = s.id,
                )
            }
            return
        }
        _uiState.value.selectedDestination?.let { place ->
            ka2Repo.navAddStop(place.name, place.latitude, place.longitude, place.address)
        }
    }

    fun clearSearchResults() {
        _uiState.update { it.copy(searchResults = emptyList()) }
    }

    fun setHome(place: PlaceResult?) {
        _uiState.update { it.copy(savedPlaces = savedStore.setHome(place)) }
    }

    fun setWork(place: PlaceResult?) {
        _uiState.update { it.copy(savedPlaces = savedStore.setWork(place)) }
    }

    fun addFavorite(place: PlaceResult) {
        _uiState.update { it.copy(savedPlaces = savedStore.addFavorite(place)) }
    }

    // --- Multi-stop: KA2 owns the stop list (max 10), the phone mirrors and edits it by stop id ---

    fun addStop(place: PlaceResult) {
        ka2Repo.navAddStop(place.name, place.latitude, place.longitude, place.address)
        _uiState.update { it.copy(savedPlaces = savedStore.addRecent(place)) }
    }

    fun skipCurrentStop() {
        val head = ka2Repo.deviceState.value.navStops.firstOrNull() ?: return
        ka2Repo.navSkipStop(head.id)
    }

    fun removeStop(stopId: String) {
        ka2Repo.navRemoveStop(stopId)
    }

    fun moveStop(stopId: String, delta: Int) {
        val ids = ka2Repo.deviceState.value.navStops.map { it.id }.toMutableList()
        val from = ids.indexOf(stopId)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.removeAt(from)
        ids.add(to, stopId)
        ka2Repo.navReorderStops(ids)
    }

    fun removeFavorite(place: PlaceResult) {
        _uiState.update { it.copy(savedPlaces = savedStore.removeFavorite(place)) }
    }

    fun setAvoidTolls(avoid: Boolean, curLat: Double, curLon: Double) {
        prefs.edit().putBoolean("avoidTolls", avoid).apply()
        val wasNavigating = _uiState.value.activeRoute != null
        _uiState.update { it.copy(avoidTolls = avoid) }
        _uiState.value.selectedDestination?.let { selectDestinationAndRoute(it, curLat, curLon, autoStart = wasNavigating) }
    }

    fun setAvoidHighways(avoid: Boolean, curLat: Double, curLon: Double) {
        prefs.edit().putBoolean("avoidHighways", avoid).apply()
        val wasNavigating = _uiState.value.activeRoute != null
        _uiState.update { it.copy(avoidHighways = avoid) }
        _uiState.value.selectedDestination?.let { selectDestinationAndRoute(it, curLat, curLon, autoStart = wasNavigating) }
    }

    fun clearNavigation() {
        previewStepIndex = -1
        liveStepIndex = -1
        _uiState.update {
            it.copy(
                selectedDestination = null,
                isRoutePreview = false,
                alternativeRoutes = emptyList(),
                selectedRouteIndex = 0,
                activeRoute = null,
                currentStepIndex = 0,
                nextStepIndex = -1,
                previewingStep = false,
                nextInstruction = "",
                afterNextInstruction = "",
                distanceToTurnM = 0.0,
                remainingDistanceM = 0.0,
                remainingDurationSec = 0.0,
                offRoute = false,
                upcomingHint = null,
                upcomingHintDistanceM = 0.0,
                isDeadReckoning = false,
                ka2FeedbackWarning = "",
                ka2SlopeLabel = "",
                steerTakeoverText = "",
                steerTakeoverDetail = "",
                steerTakeoverUrgent = false,
                statusText = "Navigation cleared",
            )
        }
        stopSimulation()
        routeCum = DoubleArray(0)
        routeCurv = DoubleArray(0)
        lastSteerAlertKey = ""
        stepCum = DoubleArray(0)
        preparedHints = emptyList()
        lastProgressM = 0.0
        lastGoodGpsAtMs = 0L
        lastDeadReckonTickMs = 0L
        arrivalAnnounced = false
        offRouteSinceMs = 0L
        lastRerouteAtMs = 0L
        rerouteHoldUntilMs = 0L
        ka2Repo.navClearStops()
    }

    // --- Navigation simulation ---

    private var simJob: Job? = null
    private var simCum = 0.0

    private companion object {
        const val SIM_SUBSTEPS = 10
        const val SIM_STEP_SECONDS = 1.0 / SIM_SUBSTEPS
        const val REROUTE_HOLD_MS = 30_000L
        const val REROUTE_HOLD_DISTANCE_M = 40.0
    }

    /** Sim button cycle: idle -> running ("Pause") -> paused at this exact spot ("Stop") -> idle. */
    fun cycleSimulation() {
        when {
            _uiState.value.simPaused -> stopSimulation()
            _uiState.value.simulating -> pauseSimulation()
            else -> startSimulation()
        }
    }

    /** Freezes the sim where it is: car, camera and banner stop, live GPS stays suppressed. */
    private fun pauseSimulation() {
        simJob?.cancel()
        simJob = null
        _uiState.update { it.copy(simulating = false, simPaused = true) }
    }

    /** Walks the active route at real route speed, feeding the same path as real GPS. */
    private fun startSimulation() {
        val route = _uiState.value.activeRoute ?: return
        if (route.geometry.size < 2 || routeCum.size != route.geometry.size) return
        simCum = lastProgressM.coerceIn(0.0, routeCum.last())
        NavForegroundService.setSimulating(true)
        _uiState.update { it.copy(simulating = true, simPaused = false) }
        simJob = scope.launch {
            val baseSpeed = (route.distanceM / route.durationSec.coerceAtLeast(1.0)).coerceIn(3.0, 40.0)
            var sub = 0
            while (isActive) {
                val currentStep = route.steps.getOrNull(_uiState.value.currentStepIndex)
                val sectionSpeed = if (currentStep != null && currentStep.durationSec > 0.0 && currentStep.distanceM > 0.0) {
                    (currentStep.distanceM / currentStep.durationSec).coerceIn(3.0, 40.0)
                } else {
                    baseSpeed
                }
                val speed = sectionSpeed * _uiState.value.simSpeedMult
                // 10 Hz sub-steps so the map car/camera glide instead of jumping a car length per tick
                simCum = (simCum + speed * SIM_STEP_SECONDS).coerceAtMost(routeCum.last())
                val (lat, lon) = pointOnRoute(route, simCum)
                val bearing = bearingOnRoute(route, simCum)
                // Publish the real route section speed (not the sim time multiplier) so zoom, look-ahead and
                // speed display in Sim match what real driving on that road section looks like.
                NavForegroundService.publishSimulatedLocation(lat, lon, bearing, sectionSpeed)
                val arrived = simCum >= routeCum.last()
                if (sub % SIM_SUBSTEPS == 0 || arrived) {
                    onPhoneLocation(lat, lon, bearing, if (arrived) 0.0 else sectionSpeed, 5.0)
                }
                if (arrived) {
                    stopSimulation()
                    return@launch
                }
                sub++
                delay((SIM_STEP_SECONDS * 1000).toLong())
            }
        }
    }

    fun stopSimulation() {
        simJob?.cancel()
        simJob = null
        NavForegroundService.setSimulating(false)
        _uiState.update { it.copy(simulating = false, simPaused = false) }
    }

    /** Cycles simulation speed multiplier: 3x (default) -> 5x -> 10x -> 20x -> 30x -> 1x -> 3x. */
    fun cycleSimSpeed() {
        val next = when (_uiState.value.simSpeedMult) {
            1 -> 3
            3 -> 5
            5 -> 10
            10 -> 20
            20 -> 30
            else -> 1
        }
        _uiState.update { it.copy(simSpeedMult = next) }
    }

    private fun bearingOnRoute(route: OsmRoute, cum: Double): Double {
        val a = pointOnRoute(route, cum)
        val b = pointOnRoute(route, (cum + 8.0).coerceAtMost(routeCum.last()))
        val dLon = Math.toRadians(b.second - a.second)
        val lat1 = Math.toRadians(a.first)
        val lat2 = Math.toRadians(b.first)
        val y = kotlin.math.sin(dLon) * kotlin.math.cos(lat2)
        val x = kotlin.math.cos(lat1) * kotlin.math.sin(lat2) -
            kotlin.math.sin(lat1) * kotlin.math.cos(lat2) * kotlin.math.cos(dLon)
        return (Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0
    }

    fun toggleMute() {
        val next = !_uiState.value.voiceMuted
        voiceAssistant.muted = next
        prefs.edit().putBoolean("voiceMuted", next).apply()
        _uiState.update { it.copy(voiceMuted = next) }
    }

    fun toggleMalayVoice() {
        val next = !_uiState.value.useMalayVoice
        voiceAssistant.setMalayLanguage(next)
        prefs.edit().putBoolean("useMalayVoice", next).apply()
        _uiState.update { it.copy(useMalayVoice = next) }
    }

    fun setSteerAlertSensitivity(sensitivity: SteerAlertSensitivity) {
        prefs.edit().putString("steerAlertSensitivity", sensitivity.name).apply()
        _uiState.update { it.copy(steerAlertSensitivity = sensitivity) }
    }

    fun previewStep(delta: Int) {
        val route = _uiState.value.activeRoute ?: return
        val meaningful = meaningfulStepIndices(route)
        if (meaningful.isEmpty()) return
        val base = if (previewStepIndex >= 0) previewStepIndex else _uiState.value.currentStepIndex
        val cur = meaningful.indexOf(base).let { if (it < 0) 0 else it }
        val pos = (cur + delta).coerceIn(0, meaningful.lastIndex)
        val idx = meaningful[pos]
        previewStepIndex = idx
        val after = meaningful.getOrNull(pos + 1) ?: -1
        _uiState.update {
            it.copy(
                currentStepIndex = idx,
                nextStepIndex = after,
                previewingStep = true,
                nextInstruction = route.steps[idx].instruction,
                afterNextInstruction = if (after >= 0) route.steps[after].instruction else "",
                distanceToTurnM = (stepCum.getOrElse(idx) { 0.0 } - lastProgressM).coerceAtLeast(0.0),
            )
        }
    }

    fun onPhoneLocation(
        lat: Double,
        lon: Double,
        bearing: Double?,
        speedMps: Double,
        accuracyM: Double = 8.0,
    ) {
        val nowMs = System.currentTimeMillis()
        lastLat = lat
        lastLon = lon
        hasPosition = true
        pendingAdoptStop?.let { stop ->
            pendingAdoptStop = null
            adoptKa2Stop(stop)
        }

        var sendLat = lat
        var sendLon = lon
        var confidence = 0.95
        var effectiveSpeedMps = speedMps
        var deadReckoning = false
        val ka2 = ka2Repo.driveState.value
        val ka2Fresh = ka2Connected.value && ka2.receivedAtMs > 0L && (nowMs - ka2.receivedAtMs) <= 2500L
        if (ka2Fresh && ka2.vEgoMps >= 0.0 && accuracyM > 40.0) {
            effectiveSpeedMps = ka2.vEgoMps
        }

        val route = _uiState.value.activeRoute
        if (route != null && route.geometry.size >= 2 && stepCum.size == route.steps.size && routeCum.size == route.geometry.size) {
            if (accuracyM <= 40.0) {
                lastGoodGpsAtMs = nowMs
                lastDeadReckonTickMs = nowMs
                val (cum, offRouteM) = projectOnRoute(route, lat, lon)
                // Ignore backwards GPS jitter so the banner does not flicker to the previous turn
                lastProgressM = maxOf(lastProgressM, cum)
                updateGuidance(route, lastProgressM, offRouteM, effectiveSpeedMps, ka2, ka2Fresh, deadReckoning = false)
                maybeReroute(route, offRouteM, lat, lon, nowMs)
                if (offRouteM < 40.0) {
                    val onRoute = pointOnRoute(route, lastProgressM)
                    sendLat = onRoute.first
                    sendLon = onRoute.second
                }
                confidence = when {
                    accuracyM <= 8.0 -> 0.95
                    accuracyM <= 20.0 -> 0.9
                    else -> 0.82
                }
            } else if (ka2Fresh && lastGoodGpsAtMs > 0L && (nowMs - lastGoodGpsAtMs) <= 60_000L) {
                // Bounded dead-reckoning inside tunnels / under stacked flyovers using KA2 wheel speed.
                val dtSec = ((nowMs - lastDeadReckonTickMs).coerceIn(0L, 3000L)) / 1000.0
                lastDeadReckonTickMs = nowMs
                lastProgressM = (lastProgressM + effectiveSpeedMps * dtSec).coerceAtMost(routeCum.last())
                deadReckoning = true
                val onRoute = pointOnRoute(route, lastProgressM)
                sendLat = onRoute.first
                sendLon = onRoute.second
                confidence = 0.8
                updateGuidance(route, lastProgressM, offRouteM = 0.0, effectiveSpeedMps, ka2, ka2Fresh, deadReckoning = true)
            } else {
                val (cum, offRouteM) = projectOnRoute(route, lat, lon)
                lastProgressM = maxOf(lastProgressM, cum)
                updateGuidance(route, lastProgressM, offRouteM, effectiveSpeedMps, ka2, ka2Fresh, deadReckoning = false)
                confidence = 0.8
            }
        }

        // Stream phone GPS (route-snapped or bounded dead-reckoned when available) to KA2
        ka2Repo.sendNavRoadMatch(
            latitude = sendLat,
            longitude = sendLon,
            bearing = bearing,
            speedMps = effectiveSpeedMps,
            stationaryHold = effectiveSpeedMps < 0.4 && !deadReckoning,
            confidence = confidence,
        )
    }

    // --- Route progress ---

    private fun prepareRoute(route: OsmRoute) {
        val g = route.geometry
        routeCum = DoubleArray(g.size)
        for (i in 1 until g.size) {
            routeCum[i] = routeCum[i - 1] + MalaysiaOsmClient.distanceMeters(
                g[i - 1].latitude, g[i - 1].longitude, g[i].latitude, g[i].longitude,
            )
        }
        routeCurv = SteerLimitAlert.curvatureProfile(g, routeCum)
        lastSteerAlertKey = ""
        stepCum = DoubleArray(route.steps.size) { i ->
            val s = route.steps[i]
            projectOnRoute(route, s.latitude, s.longitude).first
        }
        preparedHints = route.steps.flatMap { step ->
            step.hints.map { hint ->
                projectOnRoute(route, hint.latitude, hint.longitude).first to hint
            }
        }.sortedBy { it.first }
        lastProgressM = 0.0
        lastGoodGpsAtMs = 0L
        lastDeadReckonTickMs = 0L
        previewStepIndex = -1
        liveStepIndex = -1
    }

    /** (distance along the route, distance off the route) for a GPS point. */
    private fun projectOnRoute(route: OsmRoute, lat: Double, lon: Double): Pair<Double, Double> {
        val g = route.geometry
        if (g.isEmpty()) return 0.0 to Double.MAX_VALUE
        if (g.size == 1 || routeCum.size != g.size) {
            return 0.0 to MalaysiaOsmClient.distanceMeters(lat, lon, g[0].latitude, g[0].longitude)
        }
        val mPerLat = 111320.0
        val mPerLon = 111320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        var bestOff = Double.MAX_VALUE
        var bestCum = 0.0
        for (i in 0 until g.size - 1) {
            val ax = (g[i].longitude - lon) * mPerLon
            val ay = (g[i].latitude - lat) * mPerLat
            val dx = (g[i + 1].longitude - g[i].longitude) * mPerLon
            val dy = (g[i + 1].latitude - g[i].latitude) * mPerLat
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 1e-6) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val off = hypot(ax + dx * t, ay + dy * t)
            if (off < bestOff) {
                bestOff = off
                bestCum = routeCum[i] + t * (routeCum[i + 1] - routeCum[i])
            }
        }
        return bestCum to bestOff
    }

    private fun pointOnRoute(route: OsmRoute, cum: Double): Pair<Double, Double> {
        val g = route.geometry
        var i = 0
        while (i < g.size - 2 && routeCum[i + 1] < cum) i++
        val segLen = (routeCum[i + 1] - routeCum[i]).coerceAtLeast(1e-6)
        val t = ((cum - routeCum[i]) / segLen).coerceIn(0.0, 1.0)
        return (g[i].latitude + (g[i + 1].latitude - g[i].latitude) * t) to
            (g[i].longitude + (g[i + 1].longitude - g[i].longitude) * t)
    }

    private fun meaningfulStepIndices(route: OsmRoute): List<Int> = meaningfulStepIndices(route.steps)

    private fun firstMeaningfulIndex(route: OsmRoute): Int = meaningfulStepIndices(route).firstOrNull() ?: 0

    private fun nextMeaningfulIndex(route: OsmRoute, currentIdx: Int): Int =
        meaningfulStepIndices(route).firstOrNull { it > currentIdx } ?: -1

    private fun updateGuidance(
        route: OsmRoute,
        cum: Double,
        offRouteM: Double,
        speedMps: Double = 0.0,
        ka2: com.kommu.companion.ble.Ka2DriveState? = null,
        ka2Fresh: Boolean = false,
        deadReckoning: Boolean = false,
    ) {
        val steps = route.steps
        val meaningful = meaningfulStepIndices(route)
        if (steps.isEmpty() || meaningful.isEmpty()) return
        val upcomingIdx = meaningful.firstOrNull { stepCum.getOrElse(it) { 0.0 } > cum + 3.0 } ?: meaningful.last()
        val afterIdx = meaningful.firstOrNull { it > upcomingIdx } ?: -1
        val distToTurn = (stepCum.getOrElse(upcomingIdx) { 0.0 } - cum).coerceAtLeast(0.0)
        val remainingM = (route.distanceM - cum).coerceAtLeast(0.0)

        // Speed-scaled look-ahead for mid-step bypass splits / forks / tunnels.
        val speedKph = speedMps * 3.6
        val hintLookaheadM = if (speedKph >= 70.0) 900.0 else 600.0
        val nextHintPair = preparedHints.firstOrNull { (hCum, _) -> hCum >= cum - 15.0 && (hCum - cum) <= hintLookaheadM }
        val upcomingHint = nextHintPair?.second
        val upcomingHintDist = nextHintPair?.let { (it.first - cum).coerceAtLeast(0.0) } ?: 0.0

        // Advisory-only 2-way KA2 feedback: never overrides route or triggers steering.
        var feedbackWarning = ""
        var slopeLabel = ""
        if (deadReckoning) {
            feedbackWarning = "Weak GPS — using KA2 speed"
        } else if (ka2Fresh && ka2 != null && upcomingHint != null) {
            val nearSplit = upcomingHintDist <= 180.0
            if (nearSplit && upcomingHint.type == RoadHintType.SPLIT_KEEP_LEFT && ka2.rightBlinker && !ka2.leftBlinker) {
                feedbackWarning = "Right blinker — route keeps left"
            } else if (nearSplit && upcomingHint.type == RoadHintType.SPLIT_KEEP_RIGHT && ka2.leftBlinker && !ka2.rightBlinker) {
                feedbackWarning = "Left blinker — route keeps right"
            } else if (upcomingHintDist <= 60.0 && ka2.vEgoMps > 3.0) {
                // Positive curvature/yawRate = turning left in openpilot convention; negative = turning right.
                val turningRight = ka2.yawRateRadS < -0.12
                val turningLeft = ka2.yawRateRadS > 0.12
                if (upcomingHint.type == RoadHintType.SPLIT_KEEP_LEFT && turningRight) {
                    feedbackWarning = "Veering right? Route keeps left"
                } else if (upcomingHint.type == RoadHintType.SPLIT_KEEP_RIGHT && turningLeft) {
                    feedbackWarning = "Veering left? Route keeps right"
                }
            }
            if (upcomingHintDist <= 250.0 || upcomingHint.isTunnel) {
                slopeLabel = when {
                    ka2.roadSlope >= 0.035 -> "Ascending"
                    ka2.roadSlope <= -0.035 -> "Descending"
                    else -> ""
                }
            }
        }

        // Advisory steering-limit alert: compare current speed with the corner curvature ahead.
        var steerTakeover: SteerTakeoverWarning? = null
        if (route.geometry.size >= 3 && routeCurv.size == route.geometry.size && speedMps >= 2.5) {
            val horizon = SteerLimitAlert.horizonForSpeed(speedMps)
            val (maxCurv, cornerIdx) = SteerLimitAlert.maxCurvatureAhead(
                routeCurv, routeCum, cum + 2.0, cum + horizon,
            )
            if (cornerIdx >= 0) {
                val cornerDist = (routeCum[cornerIdx] - cum).coerceAtLeast(0.0)
                steerTakeover = SteerLimitAlert.warning(
                    speedMps = speedMps,
                    maxCurvature = maxCurv,
                    cornerDistanceM = cornerDist,
                    cornerKey = cornerIdx.toString(),
                    engaged = ka2Fresh && ka2?.enabled == true,
                    sensitivity = _uiState.value.steerAlertSensitivity,
                )
            }
        }
        val steerAlertKey = steerTakeover?.key.orEmpty()
        if (steerAlertKey.isNotEmpty() && steerAlertKey != lastSteerAlertKey) {
            voiceAssistant.speak(steerTakeover!!.phrase)
        }
        lastSteerAlertKey = steerAlertKey

        if (liveStepIndex != upcomingIdx) {
            liveStepIndex = upcomingIdx
            previewStepIndex = -1
        }
        val displayIdx = if (previewStepIndex >= 0) previewStepIndex else upcomingIdx
        val displayAfter = if (previewStepIndex >= 0) {
            meaningful.firstOrNull { it > previewStepIndex } ?: -1
        } else {
            afterIdx
        }
        val displayDist = if (previewStepIndex >= 0) {
            (stepCum.getOrElse(previewStepIndex) { 0.0 } - cum).coerceAtLeast(0.0)
        } else {
            distToTurn
        }
        _uiState.update {
            it.copy(
                currentStepIndex = displayIdx,
                nextStepIndex = displayAfter,
                previewingStep = previewStepIndex >= 0,
                nextInstruction = steps.getOrNull(displayIdx)?.instruction.orEmpty(),
                afterNextInstruction = if (displayAfter >= 0) steps.getOrNull(displayAfter)?.instruction.orEmpty() else "",
                distanceToTurnM = displayDist,
                remainingDistanceM = remainingM,
                remainingDurationSec = remainingDurationSec(route, cum),
                offRoute = offRouteM > 60.0,
                upcomingHint = upcomingHint,
                upcomingHintDistanceM = upcomingHintDist,
                isDeadReckoning = deadReckoning,
                ka2FeedbackWarning = feedbackWarning,
                ka2SlopeLabel = slopeLabel,
                steerTakeoverText = steerTakeover?.text.orEmpty(),
                steerTakeoverDetail = steerTakeover?.detail.orEmpty(),
                steerTakeoverUrgent = steerTakeover?.urgent == true,
            )
        }
        if (!arrivalAnnounced && remainingM <= 60.0) {
            arrivalAnnounced = true
            voiceAssistant.speak("You have arrived at ${_uiState.value.selectedDestination?.name ?: "your destination"}")
        } else if (!arrivalAnnounced) {
            voiceAssistant.announceStepIfNeeded(upcomingIdx, distToTurn, steps[upcomingIdx].instruction)
        }
    }

    private fun remainingDurationSec(route: OsmRoute, cum: Double): Double {
        val steps = route.steps
        if (steps.isEmpty() || stepCum.size != steps.size) {
            return route.durationSec * ((route.distanceM - cum) / route.distanceM.coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
        }
        var idx = 0
        for (i in steps.indices) if (stepCum[i] <= cum + 0.5) idx = i
        var remaining = 0.0
        for (i in idx until steps.size) {
            val start = stepCum[i]
            val end = if (i + 1 < steps.size) stepCum[i + 1] else maxOf(start + steps[i].distanceM, route.distanceM)
            val total = (end - start).coerceAtLeast(1.0)
            val left = (end - maxOf(cum, start)).coerceIn(0.0, total)
            remaining += steps[i].durationSec * (left / total)
        }
        return remaining
    }

    private fun maybeReroute(route: OsmRoute, offRouteM: Double, lat: Double, lon: Double, now: Long) {
        if (offRouteM <= 60.0) {
            offRouteSinceMs = 0L
            return
        }
        if (offRouteSinceMs == 0L) {
            offRouteSinceMs = now
            return
        }
        if (now - offRouteSinceMs < 5000 || now - lastRerouteAtMs < 15000 || rerouting) return
        // Same-route guard (mirrors KA2 navigationd SAME_ROUTE_REROUTE_HOLD): a fresh route that still
        // reads as off-route from GPS drift must not re-reroute in place and re-announce in a loop.
        if (now < rerouteHoldUntilMs &&
            MalaysiaOsmClient.distanceMeters(lat, lon, rerouteHoldLat, rerouteHoldLon) < REROUTE_HOLD_DISTANCE_M
        ) return
        val dest = _uiState.value.selectedDestination ?: return
        lastRerouteAtMs = now
        offRouteSinceMs = 0L
        rerouteHoldLat = lat
        rerouteHoldLon = lon
        rerouteHoldUntilMs = now + REROUTE_HOLD_MS
        val opts = _uiState.value
        scope.launch {
            rerouting = true
            try {
                val routes = MalaysiaOsmClient.fetchRoutes(
                    lat, lon, dest.latitude, dest.longitude,
                    avoidTolls = opts.avoidTolls, avoidHighways = opts.avoidHighways,
                )
                val fresh = routes.firstOrNull() ?: return@launch
                prepareRoute(fresh)
                arrivalAnnounced = false
                _uiState.update {
                    it.copy(alternativeRoutes = routes, selectedRouteIndex = 0, activeRoute = fresh)
                }
                voiceAssistant.speak("Rerouting to ${dest.name}")
                // Let KA2 pick up the new route: re-pushing the stops makes it request a fresh route.
                pushStopsToKa2()
            } catch (e: Exception) {
                Log.w("KommuNav", "Reroute failed: ${e.message}")
            } finally {
                rerouting = false
            }
        }
        Log.i("KommuNav", "Off route by ${offRouteM.toInt()}m, rerouting")
    }

    // --- KA2 ---

    @Suppress("UNCHECKED_CAST")
    private fun handleKa2RouteRequest(req: Map<String, Any?>) {
        val requestId = req["requestId"] as? String ?: return
        if (requestId == lastHandledRequestId) return
        val sessionId = req["sessionId"] as? String ?: return
        val generation = (req["routeGeneration"] as? Number)?.toInt() ?: 0
        val sourceMode = req["sourceMode"] as? String ?: "phone"
        val stopVersion = (req["stopVersion"] as? Number)?.toInt()
        val dest = req["destination"] as? Map<String, Any?>
        // navigationd does not send destKey; appbridged expects "lat|lon" at 5 decimals.
        val destKey = req["destKey"] as? String ?: dest?.let { d ->
            val dLat = (d["latitude"] as? Number)?.toDouble()
            val dLon = (d["longitude"] as? Number)?.toDouble()
            // Locale.US: appbridged compares this string against f"{lat:.5f}|{lon:.5f}" (dot decimal)
            if (dLat != null && dLon != null) "%.5f|%.5f".format(java.util.Locale.US, dLat, dLon) else null
        } ?: return
        val reason = req["reason"] as? String ?: ""
        val start = req["start"] as? Map<String, Any?>

        lastHandledRequestId = requestId
        Log.i("KommuNav", "KA2 route request=$requestId reason=$reason destKey=$destKey gen=$generation stopVersion=$stopVersion")

        // Out-of-order OSRM answers from a superseded request must not overwrite the active route.
        ka2RouteJob?.cancel()
        ka2RouteJob = scope.launch {
            var route = _uiState.value.activeRoute
            val localKey = _uiState.value.selectedDestination?.let {
                "%.5f|%.5f".format(java.util.Locale.US, it.latitude, it.longitude)
            }
            // Rebuild when there is no route, KA2 reroutes, or KA2 advanced to another stop
            // (multi-stop arrival bumps the session and sends the next leg's destination).
            if (route == null || reason == "reroute" || localKey != destKey) {
                val destPlace = destinationFromRequest(dest) ?: _uiState.value.selectedDestination
                if (destPlace != null) {
                    val sLat = (start?.get("latitude") as? Number)?.toDouble() ?: if (hasPosition) lastLat else destPlace.latitude
                    val sLon = (start?.get("longitude") as? Number)?.toDouble() ?: if (hasPosition) lastLon else destPlace.longitude
                    val opts = _uiState.value
                    val routes = runCatching {
                        MalaysiaOsmClient.fetchRoutes(
                            sLat, sLon, destPlace.latitude, destPlace.longitude,
                            avoidTolls = opts.avoidTolls, avoidHighways = opts.avoidHighways,
                        )
                    }.getOrElse { err ->
                        Log.w("KommuNav", "KA2 route fetch failed: ${err.message}")
                        emptyList()
                    }
                    val fresh = routes.firstOrNull()
                    if (fresh != null) {
                        route = fresh
                        prepareRoute(fresh)
                        arrivalAnnounced = false
                        val currentIdx = firstMeaningfulIndex(fresh)
                        val nextIdx = nextMeaningfulIndex(fresh, currentIdx)
                        _uiState.update {
                            it.copy(
                                selectedDestination = destPlace,
                                alternativeRoutes = routes,
                                selectedRouteIndex = 0,
                                activeRoute = fresh,
                                isRoutePreview = false,
                                currentStepIndex = currentIdx,
                                nextStepIndex = nextIdx,
                                nextInstruction = fresh.steps.getOrNull(currentIdx)?.instruction.orEmpty(),
                                afterNextInstruction = if (nextIdx >= 0) fresh.steps[nextIdx].instruction else "",
                                remainingDistanceM = fresh.distanceM,
                                remainingDurationSec = fresh.durationSec,
                                statusText = "Navigating: ${destPlace.name}",
                            )
                        }
                        if (reason == "reroute") voiceAssistant.speak("Rerouting to ${destPlace.name}")
                        Log.i("KommuNav", "KA2 route rebuilt id=${fresh.routeId} dist=${fresh.distanceM.toInt()}m")
                    }
                }
            }
            val finalRoute = route
            if (finalRoute == null) {
                Log.w("KommuNav", "KA2 route request=$requestId has no route to send")
                // Fail fast: otherwise KA2 keeps the request pending until its own timeout.
                ka2Repo.sendRouteFailure(
                    requestId = requestId,
                    sessionId = sessionId,
                    destKey = destKey,
                    routeGeneration = generation,
                    sourceMode = sourceMode,
                    stopVersion = stopVersion,
                )
                return@launch
            }
            ka2Repo.sendRouteResponse(
                requestId = requestId,
                sessionId = sessionId,
                destKey = destKey,
                routeGeneration = generation,
                routeId = finalRoute.routeId,
                routeJsonBytes = finalRoute.ka2JsonBytes,
                sourceMode = sourceMode,
                stopVersion = stopVersion,
            )
            Log.i("KommuNav", "KA2 route sent id=${finalRoute.routeId} bytes=${finalRoute.ka2JsonBytes.size}")
        }
    }

    private fun destinationFromRequest(dest: Map<String, Any?>?): PlaceResult? {
        if (dest == null) return null
        val dLat = (dest["latitude"] as? Number)?.toDouble() ?: return null
        val dLon = (dest["longitude"] as? Number)?.toDouble() ?: return null
        val name = (dest["place_name"] as? String)?.takeIf { it.isNotBlank() }
            ?: (dest["name"] as? String)?.takeIf { it.isNotBlank() }
            ?: "KA2 Destination"
        return PlaceResult(name = name.take(80), address = name.take(160), latitude = dLat, longitude = dLon)
    }
}
