package com.kommu.companion.nav

import android.content.Context
import android.util.Log
import com.kommu.companion.ble.Ka2Repository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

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
    val nextInstruction: String = "",
    val distanceToTurnM: Double = 0.0,
    val voiceMuted: Boolean = false,
    val useMalayVoice: Boolean = false,
    val avoidTolls: Boolean = false,
    val avoidHighways: Boolean = false,
    val savedPlaces: SavedPlacesState = SavedPlacesState(),
    val statusText: String = "Search a Malaysian destination",
)

class NavCoordinator(
    context: Context,
    private val ka2Repo: Ka2Repository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val savedStore = SavedPlacesStore(context)
    val voiceAssistant = NavVoiceAssistant(context)

    private val _uiState = MutableStateFlow(NavUiState(savedPlaces = savedStore.load()))
    val uiState: StateFlow<NavUiState> = _uiState.asStateFlow()

    private var lastHandledRequestId: String = ""

    init {
        scope.launch {
            ka2Repo.deviceState
                .mapNotNull { it.navRouteRequest }
                .collect { req ->
                    handleKa2RouteRequest(req)
                }
        }
    }

    fun updateSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun search(nearLat: Double, nearLon: Double) {
        val query = _uiState.value.searchQuery.trim()
        if (query.isEmpty()) return
        scope.launch {
            _uiState.update { it.copy(isSearching = true, statusText = "Searching Malaysia OSM...") }
            val results = MalaysiaOsmClient.searchPlaces(query, nearLat, nearLon)
            Log.i("KommuNav", "OSM search query='$query' near=($nearLat,$nearLon) results=${results.size}")
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchResults = results,
                    statusText = if (results.isEmpty()) "No places found" else "${results.size} places found",
                )
            }
        }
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
            if (autoStart) {
                _uiState.update {
                    it.copy(
                        isRoutePreview = false,
                        alternativeRoutes = routes,
                        selectedRouteIndex = 0,
                    )
                }
                startNavigation()
            } else {
                _uiState.update {
                    it.copy(
                        isRoutePreview = true,
                        alternativeRoutes = routes,
                        selectedRouteIndex = 0,
                        activeRoute = null,
                        statusText = "${routes.size} route${if (routes.size > 1) "s" else ""} to ${place.name}",
                    )
                }
            }
        }
    }

    fun startNavigation() {
        val state = _uiState.value
        val route = state.alternativeRoutes.getOrNull(state.selectedRouteIndex) ?: return
        val place = state.selectedDestination
        val firstInst = route.steps.firstOrNull()?.instruction ?: "Proceed to route"
        _uiState.update {
            it.copy(
                isRoutePreview = false,
                activeRoute = route,
                currentStepIndex = 0,
                nextInstruction = firstInst,
                distanceToTurnM = route.steps.firstOrNull()?.distanceM ?: 0.0,
                statusText = "Navigating: ${place?.name ?: "Destination"}",
            )
        }
        voiceAssistant.speak("Starting navigation to ${place?.name ?: "destination"}. $firstInst")

        // Sync stop + phone GPS mode to KA2 if connected
        if (place != null) {
            ka2Repo.setNavLocationSource("phone")
            ka2Repo.navAddStop(place.name, place.latitude, place.longitude, place.address)
            ka2Repo.deviceState.value.navRouteRequest?.let { handleKa2RouteRequest(it) }
        }
    }

    fun selectRoute(index: Int) {
        val routes = _uiState.value.alternativeRoutes
        val route = routes.getOrNull(index) ?: return
        if (_uiState.value.isRoutePreview) {
            _uiState.update { it.copy(selectedRouteIndex = index) }
            return
        }
        val firstInst = route.steps.firstOrNull()?.instruction ?: "Proceed to route"
        _uiState.update {
            it.copy(
                selectedRouteIndex = index,
                activeRoute = route,
                currentStepIndex = 0,
                nextInstruction = firstInst,
                distanceToTurnM = route.steps.firstOrNull()?.distanceM ?: 0.0,
            )
        }
        ka2Repo.deviceState.value.navRouteRequest?.let { handleKa2RouteRequest(it) }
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

    fun removeFavorite(place: PlaceResult) {
        _uiState.update { it.copy(savedPlaces = savedStore.removeFavorite(place)) }
    }

    fun setAvoidTolls(avoid: Boolean, curLat: Double, curLon: Double) {
        val wasNavigating = _uiState.value.activeRoute != null
        _uiState.update { it.copy(avoidTolls = avoid) }
        _uiState.value.selectedDestination?.let { selectDestinationAndRoute(it, curLat, curLon, autoStart = wasNavigating) }
    }

    fun setAvoidHighways(avoid: Boolean, curLat: Double, curLon: Double) {
        val wasNavigating = _uiState.value.activeRoute != null
        _uiState.update { it.copy(avoidHighways = avoid) }
        _uiState.value.selectedDestination?.let { selectDestinationAndRoute(it, curLat, curLon, autoStart = wasNavigating) }
    }

    fun clearNavigation() {
        _uiState.update {
            it.copy(
                selectedDestination = null,
                isRoutePreview = false,
                alternativeRoutes = emptyList(),
                selectedRouteIndex = 0,
                activeRoute = null,
                currentStepIndex = 0,
                nextInstruction = "",
                distanceToTurnM = 0.0,
                statusText = "Navigation cleared",
            )
        }
        lastHandledRequestId = ""
        ka2Repo.navClearStops()
    }

    fun toggleMute() {
        val next = !_uiState.value.voiceMuted
        voiceAssistant.muted = next
        _uiState.update { it.copy(voiceMuted = next) }
    }

    fun toggleMalayVoice() {
        val next = !_uiState.value.useMalayVoice
        voiceAssistant.setMalayLanguage(next)
        _uiState.update { it.copy(useMalayVoice = next) }
    }

    fun previewStep(delta: Int) {
        val route = _uiState.value.activeRoute ?: return
        if (route.steps.isEmpty()) return
        val nextIdx = (_uiState.value.currentStepIndex + delta).coerceIn(0, route.steps.lastIndex)
        val step = route.steps[nextIdx]
        _uiState.update {
            it.copy(
                currentStepIndex = nextIdx,
                nextInstruction = step.instruction,
                distanceToTurnM = step.distanceM,
            )
        }
    }

    fun onPhoneLocation(lat: Double, lon: Double, bearing: Double?, speedMps: Double) {
        val route = _uiState.value.activeRoute
        if (route != null && route.steps.isNotEmpty()) {
            var idx = _uiState.value.currentStepIndex.coerceIn(0, route.steps.lastIndex)
            val target = route.steps[idx]
            val dist = MalaysiaOsmClient.distanceMeters(lat, lon, target.latitude, target.longitude)
            if (dist < 25.0 && idx < route.steps.lastIndex) {
                idx++
            }
            val activeStep = route.steps[idx]
            val distToActive = MalaysiaOsmClient.distanceMeters(lat, lon, activeStep.latitude, activeStep.longitude)
            _uiState.update {
                it.copy(
                    currentStepIndex = idx,
                    nextInstruction = activeStep.instruction,
                    distanceToTurnM = distToActive,
                )
            }
            voiceAssistant.announceStepIfNeeded(idx, distToActive, activeStep.instruction)
        }

        // Stream phone GPS to KA2
        ka2Repo.sendNavRoadMatch(
            latitude = lat,
            longitude = lon,
            bearing = bearing,
            speedMps = speedMps,
            stationaryHold = speedMps < 0.4,
        )
    }

    private fun handleKa2RouteRequest(req: Map<String, Any?>) {
        val route = _uiState.value.activeRoute ?: return
        val requestId = req["requestId"] as? String ?: return
        if (requestId == lastHandledRequestId) return
        val sessionId = req["sessionId"] as? String ?: return
        val destKey = req["destKey"] as? String ?: return
        val generation = (req["routeGeneration"] as? Number)?.toInt() ?: 0

        lastHandledRequestId = requestId
        ka2Repo.sendRouteResponse(
            requestId = requestId,
            sessionId = sessionId,
            destKey = destKey,
            routeGeneration = generation,
            routeId = route.routeId,
            routeJsonBytes = route.ka2JsonBytes,
        )
    }
}
