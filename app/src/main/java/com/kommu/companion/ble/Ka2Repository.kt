package com.kommu.companion.ble

import android.util.Base64
import android.util.Log
import com.kommu.companion.logs.DriveLogEntry
import com.kommu.companion.logs.DriveLogPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.security.MessageDigest
import java.util.UUID

data class Ka2EventHistoryItem(
    val title: String = "",
    val alertStatus: String = "",
    val lastSeenAt: String = "",
)

data class Ka2NavControl(
    val steerTorqueCmd: Double? = null,
    val steerTorqueApplied: Double? = null,
    val steerTorqueDelta: Double? = null,
    val steeringAngleCmdDeg: Double? = null,
    val steeringAngleAppliedDeg: Double? = null,
    val steeringAngleDeltaDeg: Double? = null,
    val accelCmdMps2: Double? = null,
    val accelTargetMps2: Double? = null,
    val longControlState: String = "",
    val shouldStop: Boolean = false,
    val overrides: String = "",
)

data class Ka2DiagState(
    val commit: String = "",
    val dirty: Int = 0,
    val pandaFw: String = "",
    val pandaFaults: Int? = null,
    val pandaFaultStatus: String = "",
    val safetyMode: String = "",
    val txBlocked: Int? = null,
    val controlsAllowed: Boolean? = null,
    val heartbeatLost: Boolean? = null,
    val modelBackend: String = "",
    val modelName: String = "",
    val modelSha: String = "",
    val modelLoadSeconds: Double = 0.0,
    val modeldRssMb: Double = 0.0,
    val frameDropPerc: Double = 0.0,
    val droppedFrames: Int = 0,
    val madsActive: Boolean? = null,
    val madsEnabled: Boolean? = null,
    val madsState: String = "",
    val latestRoute: String = "",
    // Lateral controller + Tier-1 learner telemetry (TODO-e7a4c291)
    val lateralState: String = "",
    val angleError: Double = 0.0,
    val latSaturated: Boolean? = null,
    val steerPressed: Boolean? = null,
    val steerAuthorityLimited: Boolean? = null,
    val ltpValid: Boolean? = null,
    val ltpFactor: Double = 0.0,
    val ltpFactorRaw: Double = 0.0,
    val ltpFriction: Double = 0.0,
    val ltpFrictionRaw: Double = 0.0,
    val ltpOffset: Double = 0.0,
    val ltpCalPerc: Int = 0,
    val ltpUseParams: Boolean? = null,
    val latDelay: Double = 0.0,
    val latDelayStatus: String = "",
    val latDelayBlocks: Int = 0,
    val steerRatio: Double = 0.0,
    val stiffnessFactor: Double = 0.0,
    val angleOffsetDeg: Double = 0.0,
)

data class Ka2GpsPosition(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyM: Double? = null,
    val bearingDeg: Double? = null,
    val speedMps: Double? = null,
    val hasFix: Boolean = true,
    val timestampMs: Long = 0L,
)

data class Ka2DeviceState(
    val dongleId: String = "",
    val currentVersion: String = "",
    val osVersion: String = "",
    val gitCommit: String = "",
    val state: String = "",
    val isOffroad: Boolean = true,
    val isMetric: Boolean = true,
    val localIp: String = "",
    val activeWlanSsid: String = "",
    val hotspotEnabled: Boolean = false,
    val hotspotIp: String = "",
    val networkType: String = "",
    val simStatus: String = "",
    val remainingDataUpload: String = "",
    val carName: String = "",
    val carNames: List<String> = emptyList(),
    val toggles: Map<String, Boolean> = emptyMap(),
    val navStatus: String = "idle",
    val navActive: Boolean = false,
    val navStopCount: Int = 0,
    val navStops: List<Ka2NavStop> = emptyList(),
    val navStopIndex: Int = 0,
    val navStopListVersion: Int = 0,
    val navInstalledRouteId: String = "",
    val navRouteRequest: Map<String, Any?>? = null,
    val wifiList: List<Map<String, Any?>> = emptyList(),
    val updaterTargetBranch: String = "",
    val updaterOriginRepo: String = "",
    val updaterAvailableCommit: String = "",
    val updaterState: String = "",
    val updateFailedCount: String = "",
    val lastUpdateTime: String = "",
    val githubUsername: String = "",
    val gsmApn: String = "",
    val drivePathOffset: String = "",
    val cornerLookahead: String = "",
    val dngaSteerDeltaUp: String = "",
    val cemModelStop: Boolean = false,
    val cemLowSpeed: Boolean = false,
    val updateModeActive: Boolean = false,
    val canEnterUpdateMode: Boolean = false,
    val standstill: Boolean = false,
    val updateModeError: String = "",
    val dtcResetError: String = "",
    val featuresPackage: String = "",
    val supportTunnelOutput: String = "",
    val supportsCemModelStop: Boolean = false,
    val supportsCemLowSpeed: Boolean = false,
    val supportsDrivePathOffset: Boolean = false,
    val supportsCornerLookahead: Boolean = false,
    val supportsDngaSteerDeltaUp: Boolean = false,
    val supportsUpdaterRemote: Boolean = false,
    val supportsParkedUpdateMode: Boolean = false,
    val supportsDtcReset: Boolean = false,
    // Phase 1 diagnostics
    val navControl: Ka2NavControl? = null,
    val lastNavPosition: Ka2GpsPosition? = null,
    // Phase 2 persistent settings
    val longitudinalPersonality: Int = 1,
    val initialCruiseSpeedKph: Int = 40,
    val disengageOnAccelerator: Boolean = false,
    val alwaysOnDm: Boolean = false,
    val alwaysOnDmLock: Boolean = false,
    val recordAudio: Boolean = false,
    val showDebugInfo: Boolean = false,
    val navigationEnabled: Boolean = false,
    val supportsLongitudinalPersonality: Boolean = false,
    val supportsInitialCruiseSpeedKph: Boolean = false,
    val supportsDisengageOnAccelerator: Boolean = false,
    val supportsAlwaysOnDm: Boolean = false,
    val supportsAlwaysOnDmLock: Boolean = false,
    val supportsRecordAudio: Boolean = false,
    val supportsShowDebugInfo: Boolean = false,
    val supportsNavigationEnabled: Boolean = false,
    // Phase 6 Curve Speed Controller
    val curveSpeedControllerEnabled: Boolean = false,
    val curveSpeedMaxLatAccel: String = "1.8",
    val supportsCurveSpeedController: Boolean = false,
    // KA2 fork store: driver alerts + OSM speed limit / stop signs
    val greenLightAlert: Boolean = true,
    val leadDepartingAlert: Boolean = true,
    val sharpCurveAlert: Boolean = true,
    val speedLimitControllerEnabled: Boolean = true,
    val speedLimitOffsetKph: Int = 0,
    val stopSignStopsEnabled: Boolean = true,
    // Default OFF on firmware (BOOL_DEFAULTS["MadsEnabled"] == "0")
    val madsEnabled: Boolean = false,
    val supportsMadsEnabled: Boolean = false,
    // Highway weave smoothing (0 = off .. 100 = strongest)
    val highwaySmoothingLevel: Int = 0,
    val supportsHighwaySmoothingLevel: Boolean = false,
    // Longitudinal feel: jerk % of stock (25..200, 100 = stock) and follow time s (0 = personality default)
    val longJerkPct: Int = 100,
    val longFollowTimeS: String = "0",
    val supportsLongitudinalTuning: Boolean = false,
    // Lateral controller: "pid" (stock angle PID) or "torque" (LatControlTorque prototype)
    val lateralController: String = "pid",
    val supportsLateralController: Boolean = false,
    // Lateral curvature source: false = plan-derived (default), true = model action head
    val useActionHeadCurvature: Boolean = false,
    val supportsUseActionHeadCurvature: Boolean = false,
    // Lane centering assist: slow bounded nudge added to plan-derived curvature (firmware default OFF)
    val laneCenteringAssist: Boolean = false,
    val supportsLaneCenteringAssist: Boolean = false,
    val supportsGreenLightAlert: Boolean = false,
    val supportsLeadDepartingAlert: Boolean = false,
    val supportsSharpCurveAlert: Boolean = false,
    val supportsSpeedLimitController: Boolean = false,
    val supportsSpeedLimitOffset: Boolean = false,
    val supportsStopSignStops: Boolean = false,
    // KA2 onboarding state (null = firmware does not report it)
    val termsAccepted: Boolean? = null,
    val trainingCompleted: Boolean? = null,
    // Self-test diagnostics (null = firmware has no diag support)
    val diag: Ka2DiagState? = null,
    val stopAnalysisResult: String = "",
)

data class Ka2NavLane(
    val directions: List<String> = emptyList(),
    val active: Boolean = false,
    val activeDirection: String = "",
)

data class Ka2NavBanner(
    val primary: String = "",
    val secondary: String = "",
    val maneuverDistanceM: Double = 0.0,
    val distanceRemainingM: Double = 0.0,
    val maneuverType: String = "",
    val maneuverModifier: String = "",
    val destinationName: String = "",
    val lanes: List<Ka2NavLane> = emptyList(),
)

/** One KA2-owned waypoint. `id` is device-assigned, so stop edits must use it verbatim. */
data class Ka2NavStop(
    val id: String = "",
    val name: String = "",
    val placeName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
)

data class ModelPolyline(
    val x: List<Double> = emptyList(),
    val y: List<Double> = emptyList(),
    val z: List<Double> = emptyList(),
)

data class LeadVehicle(
    val status: Boolean = false,
    val dRel: Double = 0.0,
    val yRel: Double = 0.0,
)

data class Ka2DriveState(
    val enabled: Boolean = false,
    val state: String = "",
    val experimentalMode: Boolean = false,
    val isDriverMonitoringActive: Boolean = false,
    val vEgoKph: Double = 0.0,
    val vEgoMps: Double = 0.0,
    val vCruiseKph: Double = 0.0,
    val steeringDemand: Double = 0.0,
    val leftBlinker: Boolean = false,
    val rightBlinker: Boolean = false,
    val yawRateRadS: Double = 0.0,
    val roadSlope: Double = 0.0,
    val receivedAtMs: Long = 0L,
    val alertText1: String = "",
    val alertText2: String = "",
    val alertStatus: String = "",
    val alertSize: String = "",
    val personality: String = "",
    val cameraHeightM: Double? = null,
    val eventHistory: List<Ka2EventHistoryItem> = emptyList(),
    val leadOne: LeadVehicle? = null,
    val leadTwo: LeadVehicle? = null,
    val path: ModelPolyline = ModelPolyline(),
    val laneLines: List<ModelPolyline> = emptyList(),
    val laneProbs: List<Double> = emptyList(),
    val roadEdges: List<ModelPolyline> = emptyList(),
    val nav: Ka2NavBanner? = null,
    // OSM speed-limit ceiling (ceiling-only; driver's set speed is unchanged)
    val speedLimitKph: Int? = null,
    val appliedCapKph: Int? = null,
    val speedLimitActive: Boolean = false,
    // Live panda/pedal state for the self-test screen
    val controlsAllowed: Boolean? = null,
    val pandaFaults: Int? = null,
    val safetyTxBlocked: Int? = null,
    val gasPressed: Boolean = false,
    val brakePressed: Boolean = false,
    // ECO/PWR drive-mode candidate CAN bits (Test tab watch)
    val driveModeCandidates: Map<String, Boolean> = emptyMap(),
)

data class Ka2VideoSegment(
    val segment: Int,
    val hasRoad: Boolean,
    val hasWide: Boolean,
)

data class Ka2VideoDrive(
    val driveId: String,
    val segments: List<Ka2VideoSegment>,
)

data class Ka2VideoDownloadState(
    val transferId: Int,
    val driveId: String,
    val segment: Int,
    val camera: String,
    val phase: String,
    val baseUrl: String? = null,
    val token: String? = null,
    val ssid: String? = null,
    val password: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val localPath: String? = null,
)

data class Ka2VideoState(
    val videoDlValid: Boolean = false,
    val isLoadingList: Boolean = false,
    val isLoadingLog: Boolean = false,
    val drives: List<Ka2VideoDrive> = emptyList(),
    val thumbnails: Map<String, ByteArray> = emptyMap(),
    val download: Ka2VideoDownloadState? = null,
    val lastError: String? = null,
)

class Ka2Repository(val ble: Ka2BleManager) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _deviceState = MutableStateFlow(Ka2DeviceState())
    val deviceState: StateFlow<Ka2DeviceState> = _deviceState.asStateFlow()

    private val _driveState = MutableStateFlow(Ka2DriveState())
    val driveState: StateFlow<Ka2DriveState> = _driveState.asStateFlow()

    private val _videoState = MutableStateFlow(Ka2VideoState())
    val videoState: StateFlow<Ka2VideoState> = _videoState.asStateFlow()

    private val _ka2DriveLog = MutableSharedFlow<DriveLogEntry>(extraBufferCapacity = 8)
    val ka2DriveLog: SharedFlow<DriveLogEntry> = _ka2DriveLog.asSharedFlow()

    private var lastChannel: Int? = null
    private var navPanelSubscribed = false

    init {
        // appbridged clears its send channel on every manager start (KA2 reboot), so without a
        // fresh curPage it streams nothing and the app keeps showing pre-reboot values.
        scope.launch {
            var prevStatus = BleConnectionStatus.DISCONNECTED
            ble.status.collect { st ->
                if (st == BleConnectionStatus.CONNECTED && prevStatus != BleConnectionStatus.CONNECTED) {
                    lastChannel?.let { sendSettingsPayload(it, mapOf("msgType" to "curPage")) }
                    if (navPanelSubscribed) setNavPanelSubscribed(true)
                }
                prevStatus = st
            }
        }
        scope.launch {
            ble.messages.collect { msg ->
                when (msg.channel) {
                    BleConstants.CHANNEL_SETTINGS -> handleSettingsMessage(msg.data)
                    BleConstants.CHANNEL_VISUALISATION -> {
                        sendLatestAck(msg.msgId)
                        handleVisualisationMessage(msg.data)
                    }
                    BleConstants.CHANNEL_VIDEO -> handleVideoMessage(msg.data)
                }
            }
        }
    }

    fun selectChannel(channel: Int) {
        lastChannel = channel
        sendSettingsPayload(channel, mapOf("msgType" to "curPage"))
    }

    fun setToggle(key: String, value: Boolean) {
        // appbridged echoes nothing for saveToggle and only streams settings on CHANNEL_SETTINGS,
        // which is not the active curPage on the Drive tab: flip the value locally or the chip
        // never changes and every tap re-sends the same stale value. Only mirror when the write
        // actually went out, else the UI would claim a change KA2 never received.
        if (!sendSettings(mapOf("msgType" to "saveToggle", key to value))) return
        _deviceState.update { st ->
            when (key) {
                "CurveSpeedControllerEnabled" -> st.copy(curveSpeedControllerEnabled = value)
                "CemModelStop" -> st.copy(cemModelStop = value)
                "CemLowSpeed" -> st.copy(cemLowSpeed = value)
                else -> st.copy(toggles = st.toggles + (key to value))
            }
        }
    }

    fun saveConfig(entries: Map<String, Any?>) {
        // Same echo gap as setToggle; mirror what we just sent so the UI does not snap back.
        if (!sendSettings(mapOf("msgType" to "saveConfig") + entries)) return
        _deviceState.update { st ->
            entries.entries.fold(st) { s, (key, raw) ->
                when (key) {
                    "DrivePathOffset" -> s.copy(drivePathOffset = raw?.toString() ?: s.drivePathOffset)
                    "CornerLookahead" -> s.copy(cornerLookahead = raw?.toString() ?: s.cornerLookahead)
                    "DngaSteerDeltaUp" -> s.copy(dngaSteerDeltaUp = raw?.toString() ?: s.dngaSteerDeltaUp)
                    "CurveSpeedMaxLatAccel" -> s.copy(curveSpeedMaxLatAccel = raw?.toString() ?: s.curveSpeedMaxLatAccel)
                    "LongFollowTimeS" -> s.copy(longFollowTimeS = raw?.toString() ?: s.longFollowTimeS)
                    "LateralController" -> s.copy(lateralController = raw?.toString() ?: s.lateralController)
                    "HighwaySmoothingLevel" -> s.copy(highwaySmoothingLevel = parseIntParam(raw) ?: s.highwaySmoothingLevel)
                    "LongJerkPct" -> s.copy(longJerkPct = parseIntParam(raw) ?: s.longJerkPct)
                    "SpeedLimitOffsetKph" -> s.copy(speedLimitOffsetKph = parseIntParam(raw) ?: s.speedLimitOffsetKph)
                    "MadsEnabled" -> s.copy(madsEnabled = parseBoolParam(raw) ?: s.madsEnabled)
                    "UseActionHeadCurvature" -> s.copy(useActionHeadCurvature = parseBoolParam(raw) ?: s.useActionHeadCurvature)
                    "LaneCenteringAssist" -> s.copy(laneCenteringAssist = parseBoolParam(raw) ?: s.laneCenteringAssist)
                    "GreenLightAlert" -> s.copy(greenLightAlert = parseBoolParam(raw) ?: s.greenLightAlert)
                    "LeadDepartingAlert" -> s.copy(leadDepartingAlert = parseBoolParam(raw) ?: s.leadDepartingAlert)
                    "SharpCurveAlert" -> s.copy(sharpCurveAlert = parseBoolParam(raw) ?: s.sharpCurveAlert)
                    "SpeedLimitControllerEnabled" -> s.copy(speedLimitControllerEnabled = parseBoolParam(raw) ?: s.speedLimitControllerEnabled)
                    "StopSignStopsEnabled" -> s.copy(stopSignStopsEnabled = parseBoolParam(raw) ?: s.stopSignStopsEnabled)
                    else -> s
                }
            }
        }
    }

    fun scanWifi() = sendSettings(mapOf("msgType" to "scanWifi"))

    fun connectWifi(ssid: String, password: String) = sendSettings(
        mapOf("msgType" to "wifi", "action" to "connect", "ssid" to ssid, "password" to password)
    )

    fun forgetWifi(ssid: String) = sendSettings(
        mapOf("msgType" to "wifi", "action" to "forget", "ssid" to ssid)
    )

    fun setHotspot(enable: Boolean) = sendSettings(
        mapOf("msgType" to if (enable) "enableHotspot" else "disableHotspot")
    )

    fun reboot() = sendSettings(mapOf("msgType" to "reboot"))
    fun resetCalibration() = sendSettings(mapOf("msgType" to "resetCalibration"))
    fun clearDtc() = sendSettings(mapOf("msgType" to "dtcReset"))
    fun formatSd() = sendSettings(mapOf("msgType" to "formatSD"))
    fun remoteSupport() = sendSettings(mapOf("msgType" to "remoteSupport"))
    fun acceptTerms() = sendSettings(mapOf("msgType" to "tncAccepted"))
    fun runStopAnalysis() {
        _deviceState.update { it.copy(stopAnalysisResult = "") }
        sendSettings(mapOf("msgType" to "runStopAnalysis"))
    }

    fun updateAction(action: String) = sendSettings(mapOf("msgType" to "update", "action" to action))
    fun enterUpdateMode() = sendSettings(
        mapOf("msgType" to "enterUpdateMode", "source" to "kommuai-app", "confirm" to true)
    )
    fun exitUpdateMode() = sendSettings(mapOf("msgType" to "exitUpdateMode"))
    fun changeTargetBranch(branch: String) = sendSettings(mapOf("msgType" to "changeTargetBranch", "targetBranch" to branch))
    fun setUpdaterRemote(repo: String) = sendSettings(mapOf("msgType" to "setUpdaterRemote", "repo" to repo))
    fun setGithubSsh(username: String, keys: String? = null) = sendSettings(
        buildMap {
            put("msgType", "ssh")
            put("username", username)
            if (!keys.isNullOrBlank()) put("keys", keys)
        }
    )

    // --- Video & Drive Logs (CHANNEL_VIDEO 0x03) ---

    private var videoListTimeoutJob: Job? = null
    private var driveLogTimeoutJob: Job? = null

    fun requestVideoList() {
        _videoState.update { it.copy(isLoadingList = true, lastError = null) }
        sendSettingsPayload(BleConstants.CHANNEL_VIDEO, mapOf("msgType" to "videoListReq"))
        videoListTimeoutJob?.cancel()
        videoListTimeoutJob = scope.launch {
            delay(10_000)
            _videoState.update {
                if (it.isLoadingList) it.copy(isLoadingList = false, lastError = "Timed out waiting for KA2 video list") else it
            }
        }
    }

    fun openVideoDrive(driveId: String) {
        sendSettingsPayload(BleConstants.CHANNEL_VIDEO, mapOf("msgType" to "videoDriveOpen", "driveId" to driveId))
    }

    fun closeVideoDrive() {
        sendSettingsPayload(BleConstants.CHANNEL_VIDEO, mapOf("msgType" to "videoDriveClose"))
        // Thumbnail JPEGs are only useful while the drive browser is open.
        _videoState.update { it.copy(drives = emptyList(), thumbnails = emptyMap()) }
    }

    fun requestVideoDownload(driveId: String, segment: Int, camera: String) {
        _videoState.update {
            it.copy(
                lastError = null,
                download = Ka2VideoDownloadState(
                    transferId = -1,
                    driveId = driveId,
                    segment = segment,
                    camera = camera,
                    phase = "requesting",
                ),
            )
        }
        sendSettingsPayload(
            BleConstants.CHANNEL_VIDEO,
            mapOf("msgType" to "videoDownloadReq", "driveId" to driveId, "segment" to segment, "camera" to camera),
        )
    }

    fun cancelVideoDownload(transferId: Int? = null) {
        val payload = buildMap<String, Any?> {
            put("msgType", "videoDownloadCancel")
            if (transferId != null && transferId > 0) put("transferId", transferId)
        }
        sendSettingsPayload(BleConstants.CHANNEL_VIDEO, payload)
        _videoState.update { it.copy(download = null) }
    }

    fun requestDriveLog(driveId: String) {
        _videoState.update { it.copy(isLoadingLog = true, lastError = null) }
        sendSettingsPayload(BleConstants.CHANNEL_VIDEO, mapOf("msgType" to "driveLogReq", "driveId" to driveId))
        driveLogTimeoutJob?.cancel()
        driveLogTimeoutJob = scope.launch {
            delay(12_000)
            _videoState.update {
                if (it.isLoadingLog) {
                    it.copy(
                        isLoadingLog = false,
                        lastError = "Drive log sync requires custom forked firmware (not available on upstream KommuAssist).",
                    )
                } else {
                    it
                }
            }
        }
    }

    fun updateVideoDownloadProgress(downloadedBytes: Long, localPath: String? = null, phase: String? = null) {
        _videoState.update { state ->
            val cur = state.download ?: return@update state
            state.copy(
                download = cur.copy(
                    downloadedBytes = downloadedBytes,
                    localPath = localPath ?: cur.localPath,
                    phase = phase ?: cur.phase,
                )
            )
        }
    }

    // --- Navigation Commands ---

    // KA2 keeps NavLocationSource in params across disconnects/reboots; "phone" must be released
    // back to "device" when this app stops streaming, or KA2 waits for GPS that will never come.
    // There is no UI toggle any more: KA2's own GNSS (EC25 modem behind qcomgpsd) never reports a
    // fix, so "device" would leave KA2 without a position and clear the installed route.
    fun setNavLocationSource(mode: String = "phone") = sendSettings(
        mapOf("msgType" to "navLocationSource", "sourceMode" to mode)
    )

    fun setNavPanelSubscribed(active: Boolean) {
        navPanelSubscribed = active
        sendSettings(mapOf("msgType" to "navPanelSubscription", "active" to active))
    }

    fun navAddStop(name: String, latitude: Double, longitude: Double, address: String = "", stopId: String? = null) {
        sendSettings(
            mapOf(
                "msgType" to "navAddStop",
                "operationId" to "op-${UUID.randomUUID()}",
                // firmware's normalize_destination_payload prefers place_name, so it must be the
                // place name (not the address) or KA2 shows the whole address as the destination.
                "stop" to mapOf(
                    "id" to (stopId?.takeIf { it.isNotBlank() } ?: "stop-${UUID.randomUUID()}"),
                    "name" to name.take(80),
                    "place_name" to name.take(80),
                    "town" to address.take(80),
                    "latitude" to latitude,
                    "longitude" to longitude,
                ),
            )
        )
    }

    // appbridged requires expectedStopId to match the current head stop, else "active_stop_changed".
    fun navSkipStop(expectedStopId: String) = sendSettings(
        mapOf(
            "msgType" to "navSkipStop",
            "operationId" to "op-${UUID.randomUUID()}",
            "expectedStopId" to expectedStopId,
        )
    )

    fun navRemoveStop(stopId: String) = sendSettings(
        mapOf(
            "msgType" to "navRemoveStop",
            "operationId" to "op-${UUID.randomUUID()}",
            "stopId" to stopId,
        )
    )

    fun navReorderStops(stopIds: List<String>) = sendSettings(
        mapOf(
            "msgType" to "navReorderStops",
            "operationId" to "op-${UUID.randomUUID()}",
            "stopIds" to stopIds,
        )
    )

    fun navClearStops() {
        _deviceState.update { it.copy(navRouteRequest = null) }
        sendSettings(
            mapOf("msgType" to "navClearStops", "operationId" to "op-${UUID.randomUUID()}")
        )
    }

    fun sendNavRoadMatch(
        latitude: Double,
        longitude: Double,
        bearing: Double?,
        speedMps: Double?,
        stationaryHold: Boolean,
        confidence: Double = 0.95,
    ) {
        val nowMs = System.currentTimeMillis()
        val payload = HashMap<String, Any?>()
        payload["msgType"] = "navRoadMatch"
        payload["sourceTimestamp"] = nowMs
        payload["mapboxMatchedAt"] = nowMs
        payload["sourceMode"] = "phone"
        payload["latitude"] = latitude
        payload["longitude"] = longitude
        payload["confidence"] = confidence.coerceIn(0.8, 1.0)
        payload["stationaryHold"] = stationaryHold
        if (bearing != null && bearing.isFinite() && bearing >= 0.0 && bearing < 360.0) {
            payload["bearing"] = bearing
        }
        if (speedMps != null && speedMps.isFinite() && speedMps >= 0.0) {
            payload["speedMps"] = speedMps
        }
        sendSettings(payload)
    }

    /** Tells KA2 the route could not be built (routePayloadUtf8=null) so it stops waiting. */
    fun sendRouteFailure(
        requestId: String,
        sessionId: String,
        destKey: String,
        routeGeneration: Int,
        sourceMode: String,
        stopVersion: Int?,
        error: String = "route_unavailable",
    ) {
        val identity = HashMap<String, Any?>()
        identity["msgType"] = "navRouteResponse"
        identity["requestId"] = requestId
        identity["sessionId"] = sessionId
        identity["destKey"] = destKey
        identity["routeGeneration"] = routeGeneration
        identity["sourceMode"] = sourceMode
        if (stopVersion != null) identity["stopVersion"] = stopVersion
        identity["routePayloadUtf8"] = null
        identity["error"] = error
        sendSettings(identity)
    }

    /**
     * Streams a schemaVersion=1 route JSON to KA2 over BLE using navRouteResponseStart + navRouteResponsePart.
     */
    fun sendRouteResponse(
        requestId: String,
        sessionId: String,
        destKey: String,
        routeGeneration: Int,
        routeId: String,
        routeJsonBytes: ByteArray,
        sourceMode: String,
        stopVersion: Int?,
    ) {
        val transferId = "tr-${UUID.randomUUID()}"
        val candidateSetId = "cs-${UUID.randomUUID()}"
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(routeJsonBytes)
            .joinToString("") { "%02x".format(it) }

        // Keep each base64 part comfortably under BLE chunk limits (~4 KB raw -> ~5.4 KB b64)
        val rawChunkSize = 4096
        val totalParts = (routeJsonBytes.size + rawChunkSize - 1) / rawChunkSize

        // appbridged validates every start/part against the pending request: sourceMode, stopVersion
        // and the candidate manifest (payloadSha256/payloadBytes) are mandatory or it is dropped.
        val identity = HashMap<String, Any?>()
        identity["requestId"] = requestId
        identity["transferId"] = transferId
        identity["sessionId"] = sessionId
        identity["destKey"] = destKey
        identity["routeGeneration"] = routeGeneration
        identity["sourceMode"] = sourceMode
        if (stopVersion != null) identity["stopVersion"] = stopVersion
        identity["totalBytes"] = routeJsonBytes.size
        identity["partCount"] = totalParts

        sendSettings(
            identity + mapOf(
                "msgType" to "navRouteResponseStart",
                "candidateSetId" to candidateSetId,
                "activeRouteId" to routeId,
                "candidateRoutes" to listOf(
                    mapOf(
                        "routeId" to routeId,
                        "payloadSha256" to sha256,
                        "payloadBytes" to routeJsonBytes.size,
                    )
                ),
            )
        )

        for (partIndex in 0 until totalParts) {
            val start = partIndex * rawChunkSize
            val end = minOf(start + rawChunkSize, routeJsonBytes.size)
            val slice = routeJsonBytes.copyOfRange(start, end)
            val b64 = Base64.encodeToString(slice, Base64.NO_WRAP)
            sendSettings(
                identity + mapOf(
                    "msgType" to "navRouteResponsePart",
                    "partIndex" to partIndex,
                    "routePartBase64" to b64,
                )
            )
        }
    }

    private fun sendLatestAck(msgId: Int) {
        if (msgId in 1..255) {
            sendSettings(mapOf("msgType" to "latestAck", "msgId" to msgId))
        }
    }

    private fun sendSettings(payload: Map<String, Any?>): Boolean =
        sendSettingsPayload(BleConstants.CHANNEL_SETTINGS, payload)

    private fun sendSettingsPayload(channel: Int, payload: Map<String, Any?>): Boolean {
        val full = HashMap<String, Any?>(payload.size + 1)
        full.putAll(payload)
        full["devMode"] = true
        return ble.sendMap(channel, full)
    }

    @Suppress("UNCHECKED_CAST")
    private fun handleSettingsMessage(m: Map<String, Any?>) {
        val prev = _deviceState.value
        val toggleKeys = listOf(
            "OpenpilotEnabledToggle", "QuietMode", "IsAlcEnabled", "IsLdwEnabled",
            "SshEnabled", "ExperimentalMode", "ConditionalExperimentalMode", "RecordFront",
            "UpdateAvailable", "UpdaterFetchAvailable",
            "NavDesiresAllowed", "NavLongitudinalAllowed", "NavLanePositioningAllowed",
        )
        val newToggles = prev.toggles.toMutableMap()
        for (k in toggleKeys) {
            (m[k] as? Boolean)?.let { newToggles[k] = it }
        }
        if ("ExperimentalMode" !in m) newToggles.remove("ExperimentalMode")
        if ("ConditionalExperimentalMode" !in m) newToggles.remove("ConditionalExperimentalMode")
        val stopList = m["navStopList"] as? List<*>
        val stops = stopList?.mapNotNull { raw ->
            val s = raw as? Map<*, *> ?: return@mapNotNull null
            val sLat = (s["latitude"] as? Number)?.toDouble() ?: return@mapNotNull null
            val sLon = (s["longitude"] as? Number)?.toDouble() ?: return@mapNotNull null
            Ka2NavStop(
                id = (s["id"] as? String).orEmpty(),
                name = (s["name"] as? String).orEmpty(),
                placeName = (s["place_name"] as? String).orEmpty(),
                latitude = sLat,
                longitude = sLon,
            )
        }
        if (stopList != null && stops.orEmpty().map { it.id } != prev.navStops.map { it.id }) {
            Log.i("KommuBLE", "navStops=${stops.orEmpty().size} head=${stops.orEmpty().firstOrNull()?.name.orEmpty()} ids=${stops.orEmpty().map { it.id.take(12) }}")
        }
        _deviceState.value = prev.copy(
            dongleId = (m["dongleID"] as? String) ?: prev.dongleId,
            currentVersion = (m["currentVersion"] as? String) ?: prev.currentVersion,
            osVersion = (m["osVersion"] as? String) ?: prev.osVersion,
            gitCommit = (m["gitCommit"] as? String) ?: prev.gitCommit,
            state = (m["state"] as? String) ?: prev.state,
            isOffroad = (m["isOffroad"] as? Boolean) ?: prev.isOffroad,
            isMetric = (m["IsMetric"] as? Boolean) ?: prev.isMetric,
            localIp = (m["localIP"] as? String) ?: prev.localIp,
            activeWlanSsid = (m["activeWlanSSID"] as? String) ?: prev.activeWlanSsid,
            hotspotEnabled = (m["hotspotEnabled"] as? Boolean) ?: prev.hotspotEnabled,
            hotspotIp = (m["hotspotIp"] as? String) ?: prev.hotspotIp,
            networkType = (m["networkType"] as? String) ?: prev.networkType,
            simStatus = (m["simStatus"] as? String) ?: prev.simStatus,
            remainingDataUpload = (m["remainingDataUpload"] as? String) ?: prev.remainingDataUpload,
            carName = (m["CarName"] as? String) ?: prev.carName,
            carNames = (m["carNames"] as? List<String>) ?: prev.carNames,
            toggles = newToggles,
            navStatus = (m["navStatus"] as? String) ?: prev.navStatus,
            navActive = (m["navActive"] as? Boolean) ?: prev.navActive,
            navStopCount = stopList?.size ?: prev.navStopCount,
            navStops = if (stopList != null) stops.orEmpty() else prev.navStops,
            navStopIndex = (m["navStopIndex"] as? Number)?.toInt() ?: prev.navStopIndex,
            navStopListVersion = (m["navStopListVersion"] as? Number)?.toInt() ?: prev.navStopListVersion,
            // appbridged only publishes this while an installed route is active: it is the routeId we sent
            navInstalledRouteId = (m["navRouteCandidateContext"] as? Map<*, *>)?.get("activeRouteId") as? String
                ?: prev.navInstalledRouteId,
            navRouteRequest = if (m.containsKey("navRouteRequest")) {
                m["navRouteRequest"] as? Map<String, Any?>
            } else {
                prev.navRouteRequest
            },
            wifiList = (m["wifiList"] as? List<Map<String, Any?>>) ?: prev.wifiList,
            updaterTargetBranch = (m["UpdaterTargetBranch"] as? String) ?: prev.updaterTargetBranch,
            updaterOriginRepo = (m["UpdaterOriginRepo"] as? String) ?: prev.updaterOriginRepo,
            updaterAvailableCommit = (m["UpdaterAvailableCommit"] as? String) ?: prev.updaterAvailableCommit,
            updaterState = (m["UpdaterState"] as? String) ?: prev.updaterState,
            updateFailedCount = (m["UpdateFailedCount"] as? String) ?: prev.updateFailedCount,
            lastUpdateTime = (m["LastUpdateTime"] as? String) ?: prev.lastUpdateTime,
            githubUsername = (m["GithubUsername"] as? String) ?: prev.githubUsername,
            gsmApn = (m["GsmApn"] as? String) ?: prev.gsmApn,
            drivePathOffset = (m["DrivePathOffset"] as? String) ?: prev.drivePathOffset,
            cornerLookahead = (m["CornerLookahead"] as? String) ?: prev.cornerLookahead,
            dngaSteerDeltaUp = (m["DngaSteerDeltaUp"] as? String) ?: prev.dngaSteerDeltaUp,
            cemModelStop = when (val v = m["CemModelStop"]) {
                is Boolean -> v
                is String -> v == "1" || v.equals("true", ignoreCase = true)
                else -> prev.cemModelStop
            },
            cemLowSpeed = when (val v = m["CemLowSpeed"]) {
                is Boolean -> v
                is String -> v == "1" || v.equals("true", ignoreCase = true)
                else -> prev.cemLowSpeed
            },
            updateModeActive = (m["updateModeActive"] as? Boolean) ?: prev.updateModeActive,
            canEnterUpdateMode = (m["canEnterUpdateMode"] as? Boolean) ?: prev.canEnterUpdateMode,
            standstill = (m["standstill"] as? Boolean) ?: prev.standstill,
            updateModeError = (m["updateModeError"] as? String) ?: prev.updateModeError,
            dtcResetError = (m["dtcResetError"] as? String) ?: prev.dtcResetError,
            featuresPackage = (m["FeaturesPackage"] as? String) ?: prev.featuresPackage,
            supportTunnelOutput = (m["supportTunnelOutput"] as? String) ?: prev.supportTunnelOutput,
            supportsCemModelStop = prev.supportsCemModelStop || m.containsKey("CemModelStop"),
            supportsCemLowSpeed = prev.supportsCemLowSpeed || m.containsKey("CemLowSpeed"),
            supportsDrivePathOffset = prev.supportsDrivePathOffset || m.containsKey("DrivePathOffset"),
            supportsCornerLookahead = prev.supportsCornerLookahead || m.containsKey("CornerLookahead"),
            supportsDngaSteerDeltaUp = prev.supportsDngaSteerDeltaUp || m.containsKey("DngaSteerDeltaUp"),
            supportsUpdaterRemote = prev.supportsUpdaterRemote || m.containsKey("UpdaterOriginRepo"),
            supportsParkedUpdateMode = prev.supportsParkedUpdateMode || m.containsKey("updateModeActive") || m.containsKey("canEnterUpdateMode"),
            supportsDtcReset = prev.supportsDtcReset || m.containsKey("dtcResetSupported"),
            navControl = if (m.containsKey("navControl")) parseNavControl(m["navControl"] as? Map<*, *>) else prev.navControl,
            lastNavPosition = if (m.containsKey("lastNavPosition")) parseGpsPosition(m["lastNavPosition"] as? Map<*, *>) else prev.lastNavPosition,
            longitudinalPersonality = parseIntParam(m["LongitudinalPersonality"]) ?: prev.longitudinalPersonality,
            initialCruiseSpeedKph = parseIntParam(m["InitialCruiseSpeedKph"]) ?: prev.initialCruiseSpeedKph,
            disengageOnAccelerator = parseBoolParam(m["DisengageOnAccelerator"]) ?: prev.disengageOnAccelerator,
            alwaysOnDm = parseBoolParam(m["AlwaysOnDM"]) ?: prev.alwaysOnDm,
            alwaysOnDmLock = parseBoolParam(m["AlwaysOnDMLock"]) ?: prev.alwaysOnDmLock,
            recordAudio = parseBoolParam(m["RecordAudio"]) ?: prev.recordAudio,
            showDebugInfo = parseBoolParam(m["ShowDebugInfo"]) ?: prev.showDebugInfo,
            navigationEnabled = parseBoolParam(m["NavigationEnabled"]) ?: prev.navigationEnabled,
            supportsLongitudinalPersonality = prev.supportsLongitudinalPersonality || m.containsKey("LongitudinalPersonality"),
            supportsInitialCruiseSpeedKph = prev.supportsInitialCruiseSpeedKph || m.containsKey("InitialCruiseSpeedKph"),
            supportsDisengageOnAccelerator = prev.supportsDisengageOnAccelerator || m.containsKey("DisengageOnAccelerator"),
            supportsAlwaysOnDm = prev.supportsAlwaysOnDm || m.containsKey("AlwaysOnDM"),
            supportsAlwaysOnDmLock = prev.supportsAlwaysOnDmLock || m.containsKey("AlwaysOnDMLock"),
            supportsRecordAudio = prev.supportsRecordAudio || m.containsKey("RecordAudio"),
            supportsShowDebugInfo = prev.supportsShowDebugInfo || m.containsKey("ShowDebugInfo"),
            supportsNavigationEnabled = prev.supportsNavigationEnabled || m.containsKey("NavigationEnabled"),
            curveSpeedControllerEnabled = parseBoolParam(m["CurveSpeedControllerEnabled"]) ?: prev.curveSpeedControllerEnabled,
            curveSpeedMaxLatAccel = (m["CurveSpeedMaxLatAccel"] as? String)
                ?: (m["CurveSpeedMaxLatAccel"] as? Number)?.toString()
                ?: prev.curveSpeedMaxLatAccel,
            supportsCurveSpeedController = prev.supportsCurveSpeedController ||
                m.containsKey("CurveSpeedControllerEnabled") ||
                m.containsKey("CurveSpeedMaxLatAccel"),
            greenLightAlert = parseBoolParam(m["GreenLightAlert"]) ?: prev.greenLightAlert,
            leadDepartingAlert = parseBoolParam(m["LeadDepartingAlert"]) ?: prev.leadDepartingAlert,
            sharpCurveAlert = parseBoolParam(m["SharpCurveAlert"]) ?: prev.sharpCurveAlert,
            speedLimitControllerEnabled = parseBoolParam(m["SpeedLimitControllerEnabled"]) ?: prev.speedLimitControllerEnabled,
            speedLimitOffsetKph = parseIntParam(m["SpeedLimitOffsetKph"]) ?: prev.speedLimitOffsetKph,
            stopSignStopsEnabled = parseBoolParam(m["StopSignStopsEnabled"]) ?: prev.stopSignStopsEnabled,
            madsEnabled = parseBoolParam(m["MadsEnabled"]) ?: prev.madsEnabled,
            supportsMadsEnabled = prev.supportsMadsEnabled || m.containsKey("MadsEnabled"),
            highwaySmoothingLevel = parseIntParam(m["HighwaySmoothingLevel"]) ?: prev.highwaySmoothingLevel,
            supportsHighwaySmoothingLevel = prev.supportsHighwaySmoothingLevel || m.containsKey("HighwaySmoothingLevel"),
            longJerkPct = parseIntParam(m["LongJerkPct"]) ?: prev.longJerkPct,
            longFollowTimeS = (m["LongFollowTimeS"] as? String)
                ?: (m["LongFollowTimeS"] as? Number)?.toString()
                ?: prev.longFollowTimeS,
            supportsLongitudinalTuning = prev.supportsLongitudinalTuning ||
                m.containsKey("LongJerkPct") || m.containsKey("LongFollowTimeS"),
            lateralController = (m["LateralController"] as? String) ?: prev.lateralController,
            supportsLateralController = prev.supportsLateralController || m.containsKey("LateralController"),
            useActionHeadCurvature = parseBoolParam(m["UseActionHeadCurvature"]) ?: prev.useActionHeadCurvature,
            supportsUseActionHeadCurvature = prev.supportsUseActionHeadCurvature || m.containsKey("UseActionHeadCurvature"),
            laneCenteringAssist = parseBoolParam(m["LaneCenteringAssist"]) ?: prev.laneCenteringAssist,
            supportsLaneCenteringAssist = prev.supportsLaneCenteringAssist || m.containsKey("LaneCenteringAssist"),
            supportsGreenLightAlert = prev.supportsGreenLightAlert || m.containsKey("GreenLightAlert"),
            supportsLeadDepartingAlert = prev.supportsLeadDepartingAlert || m.containsKey("LeadDepartingAlert"),
            supportsSharpCurveAlert = prev.supportsSharpCurveAlert || m.containsKey("SharpCurveAlert"),
            supportsSpeedLimitController = prev.supportsSpeedLimitController || m.containsKey("SpeedLimitControllerEnabled"),
            supportsSpeedLimitOffset = prev.supportsSpeedLimitOffset || m.containsKey("SpeedLimitOffsetKph"),
            supportsStopSignStops = prev.supportsStopSignStops || m.containsKey("StopSignStopsEnabled"),
            termsAccepted = parseBoolParam(m["TermsAccepted"]) ?: prev.termsAccepted,
            trainingCompleted = parseBoolParam(m["TrainingCompleted"]) ?: prev.trainingCompleted,
            diag = if (m.containsKey("diag")) parseDiagMap(m["diag"] as? Map<*, *>) ?: prev.diag else prev.diag,
            stopAnalysisResult = (m["stopAnalysisResult"] as? String) ?: prev.stopAnalysisResult,
        )
        // Newer firmware repeats the Test-tab live fields in the settings frame so they still
        // update while curPage is on CHANNEL_SETTINGS (only one stream runs at a time).
        (m["live"] as? Map<*, *>)?.let { applyLiveFields(it) }
    }

    private fun applyLiveFields(live: Map<*, *>) {
        _driveState.update { d ->
            d.copy(
                controlsAllowed = live["controlsAllowed"] as? Boolean,
                pandaFaults = parseIntParam(live["pandaFaults"]),
                safetyTxBlocked = parseIntParam(live["safetyTxBlocked"]),
                gasPressed = (live["gasPressed"] as? Boolean) ?: false,
                brakePressed = (live["brakePressed"] as? Boolean) ?: false,
                vEgoKph = (live["vEgoKph"] as? Number)?.toDouble() ?: d.vEgoKph,
                driveModeCandidates = parseDriveModeCandidates(live["dmCand"]),
            )
        }
    }

    private fun parseBoolParam(raw: Any?): Boolean? = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> when (raw.trim().lowercase()) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> null
        }
        else -> null
    }

    private fun parseIntParam(raw: Any?): Int? = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull()
        else -> null
    }

    private fun parseEventHistory(raw: List<*>?): List<Ka2EventHistoryItem> {
        if (raw == null) return emptyList()
        return raw.mapNotNull { item ->
            val ev = item as? Map<*, *> ?: return@mapNotNull null
            val title = (ev["title"] as? String).orEmpty().trim()
            if (title.isEmpty()) return@mapNotNull null
            Ka2EventHistoryItem(
                title = title,
                alertStatus = (ev["alertStatus"] as? String).orEmpty(),
                lastSeenAt = ev["lastSeenAt"]?.toString().orEmpty(),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun handleVisualisationMessage(m: Map<String, Any?>) {
        val nvMap = m["nv"] as? Map<String, Any?>
        val navBanner = nvMap?.let {
            Ka2NavBanner(
                primary = (it["p"] as? String).orEmpty(),
                secondary = (it["q"] as? String).orEmpty(),
                maneuverDistanceM = (it["md"] as? Number)?.toDouble() ?: 0.0,
                distanceRemainingM = (it["rd"] as? Number)?.toDouble() ?: 0.0,
                maneuverType = (it["mt"] as? String).orEmpty(),
                maneuverModifier = (it["mm"] as? String).orEmpty(),
                destinationName = (it["dn"] as? String).orEmpty(),
                lanes = parseNavLanes(it["l"] as? List<*>),
            )
        }
        val leadOne = parseLead(m["o"] as? Map<String, Any?>)
        val leadTwo = parseLead(m["t"] as? Map<String, Any?>)
        val path = parsePolyline(m["p"] as? Map<String, Any?>)
        val lanes = listOf("l1", "l2", "l3", "l4").map { parsePolyline(m[it] as? Map<String, Any?>) }
        val laneProbs = listOf("p1", "p2", "p3", "p4").map { (m[it] as? Number)?.toDouble() ?: 0.0 }
        val roadEdges = listOf("r1", "r2").map { parsePolyline(m[it] as? Map<String, Any?>) }
        val vEgoClusterMs = (m["vEgoCluster"] as? Number)?.toDouble() ?: 0.0
        val vMps = (m["vMps"] as? Number)?.toDouble() ?: vEgoClusterMs
        val blinkerMask = (m["bl"] as? Number)?.toInt() ?: 0
        val yawRate = (m["yr"] as? Number)?.toDouble() ?: 0.0
        val roadSlope = (m["pt"] as? Number)?.toDouble() ?: 0.0
        val prevDrive = _driveState.value
        val speedLimit = parseSpeedLimitFrame(m)
        val parsedEvents = if (m.containsKey("eventHistory")) {
            val next = parseEventHistory(m["eventHistory"] as? List<*>)
            if (next == prevDrive.eventHistory) prevDrive.eventHistory else next
        } else {
            prevDrive.eventHistory
        }
        val personality = (m["personality"] as? String)
            ?: when (parseIntParam(m["personality"])) {
                0 -> "Aggressive"
                1 -> "Standard"
                2 -> "Relaxed"
                else -> prevDrive.personality
            }
        val alertSize = (m["alertSize"] as? String).orEmpty()
        val cameraHeightM = (m["h"] as? Number)?.toDouble() ?: prevDrive.cameraHeightM
        // _nav_ble_sync rides on every visualisation frame too; parse it here or the Nav/Drive/Logs
        // tabs never see KA2's own GPS fix (only the settings message was parsed before).
        (m["lastNavPosition"] as? Map<*, *>)?.let { rawPos ->
            parseGpsPosition(rawPos)?.let { pos ->
                if (_deviceState.value.lastNavPosition != pos) {
                    _deviceState.update { it.copy(lastNavPosition = pos) }
                }
            }
        }
        _driveState.value = Ka2DriveState(
            enabled = (m["enabled"] as? Boolean) ?: false,
            state = (m["state"] as? String).orEmpty(),
            experimentalMode = (m["experimentalMode"] as? Boolean) ?: false,
            isDriverMonitoringActive = (m["isActiveMode"] as? Boolean) ?: false,
            vEgoKph = vEgoClusterMs * 3.6,
            vEgoMps = vMps,
            vCruiseKph = (m["vCruiseCluster"] as? Number)?.toDouble() ?: 0.0,
            steeringDemand = (m["steeringDemand"] as? Number)?.toDouble() ?: 0.0,
            leftBlinker = (blinkerMask and 1) != 0,
            rightBlinker = (blinkerMask and 2) != 0,
            yawRateRadS = yawRate,
            roadSlope = roadSlope,
            receivedAtMs = System.currentTimeMillis(),
            alertText1 = (m["alertText1"] as? String).orEmpty(),
            alertText2 = (m["alertText2"] as? String).orEmpty(),
            alertStatus = (m["alertStatus"] as? String).orEmpty(),
            alertSize = alertSize,
            personality = personality,
            cameraHeightM = cameraHeightM,
            eventHistory = parsedEvents,
            leadOne = leadOne,
            leadTwo = leadTwo,
            path = path,
            laneLines = lanes,
            laneProbs = laneProbs,
            roadEdges = roadEdges,
            nav = navBanner,
            speedLimitKph = speedLimit.speedLimitKph,
            appliedCapKph = speedLimit.appliedCapKph,
            speedLimitActive = speedLimit.speedLimitActive,
            // Firmware omits these when pandaStates / carState is unavailable: absence clears them,
            // otherwise a stale controlsAllowed=true or brakePressed=true survives offroad.
            controlsAllowed = m["controlsAllowed"] as? Boolean,
            pandaFaults = parseIntParam(m["pandaFaults"]),
            safetyTxBlocked = parseIntParam(m["safetyTxBlocked"]),
            gasPressed = (m["gasPressed"] as? Boolean) ?: false,
            brakePressed = (m["brakePressed"] as? Boolean) ?: false,
            driveModeCandidates = parseDriveModeCandidates(m["dmCand"]),
        )
    }

    // nv.l = [[directions...], active, activeDirection] per lane (appbridged.py visualization)
    private fun parseNavLanes(raw: List<*>?): List<Ka2NavLane> {
        if (raw == null) return emptyList()
        return raw.mapNotNull { entry ->
            val lane = entry as? List<*> ?: return@mapNotNull null
            val dirs = (lane.getOrNull(0) as? List<*>)?.mapNotNull { it as? String }.orEmpty()
            Ka2NavLane(
                directions = dirs,
                active = (lane.getOrNull(1) as? Boolean) ?: false,
                activeDirection = (lane.getOrNull(2) as? String).orEmpty(),
            )
        }
    }

    private fun parseLead(m: Map<String, Any?>?): LeadVehicle? {
        if (m == null || m.isEmpty()) return null
        val status = (m["s"] as? Boolean) ?: false
        if (!status) return null
        val d = (m["d"] as? Number)?.toDouble() ?: return null
        val y = (m["y"] as? Number)?.toDouble() ?: 0.0
        return LeadVehicle(status = true, dRel = d, yRel = y)
    }

    @Suppress("UNCHECKED_CAST")
    private fun handleVideoMessage(m: Map<String, Any?>) {
        when (m["msgType"] as? String) {
            "videoListResp" -> {
                videoListTimeoutJob?.cancel()
                val valid = (m["videoDlValid"] as? Boolean) ?: false
                val rawDrives = (m["drives"] as? List<Map<String, Any?>>).orEmpty()
                val drives = rawDrives.mapNotNull { d ->
                    val id = d["driveId"] as? String ?: return@mapNotNull null
                    val segs = (d["segments"] as? List<Map<String, Any?>>).orEmpty().mapNotNull { s ->
                        val segNum = (s["segment"] as? Number)?.toInt() ?: return@mapNotNull null
                        Ka2VideoSegment(
                            segment = segNum,
                            hasRoad = (s["hasRoad"] as? Boolean) ?: false,
                            hasWide = (s["hasWide"] as? Boolean) ?: false,
                        )
                    }
                    Ka2VideoDrive(driveId = id, segments = segs)
                }
                _videoState.update { it.copy(videoDlValid = valid, drives = drives, isLoadingList = false) }
            }
            "videoThumbnail" -> {
                val driveId = m["driveId"] as? String ?: return
                val seg = (m["segment"] as? Number)?.toInt() ?: return
                val cam = m["camera"] as? String ?: return
                val bytes = m["thumbnailJpeg"] as? ByteArray ?: return
                _videoState.update {
                    val next = it.thumbnails.toMutableMap()
                    next["${driveId}__${seg}__${cam}"] = bytes
                    it.copy(thumbnails = next)
                }
            }
            "videoConvertProgress" -> {
                val tid = (m["transferId"] as? Number)?.toInt() ?: -1
                val driveId = m["driveId"] as? String ?: ""
                val seg = (m["segment"] as? Number)?.toInt() ?: 0
                val cam = m["camera"] as? String ?: "road"
                val phase = m["phase"] as? String ?: "converting"
                _videoState.update {
                    it.copy(
                        download = (it.download ?: Ka2VideoDownloadState(tid, driveId, seg, cam, phase))
                            .copy(transferId = tid, phase = phase),
                    )
                }
            }
            "videoHotspotReady" -> {
                val tid = (m["transferId"] as? Number)?.toInt() ?: -1
                val ssid = m["ssid"] as? String
                val pw = m["password"] as? String
                val baseUrl = m["baseUrl"] as? String
                _videoState.update {
                    val cur = it.download ?: return@update it
                    it.copy(download = cur.copy(transferId = tid, ssid = ssid, password = pw, baseUrl = baseUrl, phase = "hotspot_ready"))
                }
            }
            "videoDownloadTransport" -> {
                val tid = (m["transferId"] as? Number)?.toInt() ?: -1
                val baseUrl = m["baseUrl"] as? String
                val token = m["token"] as? String
                val ssid = m["ssid"] as? String
                val pw = m["password"] as? String
                val total = (m["totalBytes"] as? Number)?.toLong() ?: 0L
                _videoState.update {
                    val cur = it.download ?: return@update it
                    it.copy(
                        download = cur.copy(
                            transferId = tid,
                            baseUrl = baseUrl,
                            token = token,
                            ssid = ssid,
                            password = pw,
                            totalBytes = total,
                            phase = "ready",
                        )
                    )
                }
            }
            "videoKeepalive" -> {
                val valid = (m["videoDlValid"] as? Boolean) ?: true
                _videoState.update { it.copy(videoDlValid = valid) }
            }
            "videoError" -> {
                val err = (m["error"] as? String) ?: (m["reason"] as? String) ?: "video_error"
                // Drop the in-flight transfer card, else it stays stuck on the last phase.
                _videoState.update {
                    it.copy(lastError = err, isLoadingList = false, isLoadingLog = false, download = null)
                }
            }
            "driveLogResp" -> {
                driveLogTimeoutJob?.cancel()
                _videoState.update { it.copy(isLoadingLog = false) }
                val ok = (m["ok"] as? Boolean) ?: false
                val driveId = m["driveId"] as? String ?: return
                if (!ok) {
                    val err = m["error"] as? String ?: "No GPS log in qlog"
                    _videoState.update { it.copy(lastError = "$driveId: $err") }
                    return
                }
                val rawPts = (m["points"] as? List<*>).orEmpty()
                val pts = rawPts.mapNotNull { item ->
                    val arr = item as? List<*> ?: return@mapNotNull null
                    val lat = (arr.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
                    val lon = (arr.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
                    val eng = ((arr.getOrNull(2) as? Number)?.toInt() ?: 0) == 1
                    DriveLogPoint(
                        lat = lat,
                        lon = lon,
                        engaged = eng,
                        speedKph = (arr.getOrNull(4) as? Number)?.toDouble() ?: 0.0,
                        timestampMs = (arr.getOrNull(3) as? Number)?.toLong() ?: 0L,
                    )
                }
                if (pts.size >= 2) {
                    val entry = DriveLogEntry(
                        id = "ka2-$driveId",
                        carName = _deviceState.value.carName.ifBlank { "KommuAssist 2" },
                        startTimeMs = (m["startTimeMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                        endTimeMs = (m["endTimeMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                        startLabel = "KA2 Drive • $driveId",
                        endLabel = "%.4f, %.4f".format(pts.last().lat, pts.last().lon),
                        totalDistanceM = (m["totalDistanceM"] as? Number)?.toDouble() ?: 0.0,
                        assistedDistanceM = (m["assistedDistanceM"] as? Number)?.toDouble() ?: 0.0,
                        totalDurationMs = (m["totalDurationMs"] as? Number)?.toLong() ?: 0L,
                        assistedDurationMs = (m["assistedDurationMs"] as? Number)?.toLong() ?: 0L,
                        points = pts,
                        segmentStartsMs = (m["segmentStartsMs"] as? Map<*, *>).orEmpty()
                            .mapNotNull { (k, v) ->
                                val seg = (k as? Number)?.toInt() ?: (k as? String)?.toIntOrNull() ?: return@mapNotNull null
                                val ts = (v as? Number)?.toLong() ?: return@mapNotNull null
                                seg to ts
                            }.toMap(),
                    )
                    _ka2DriveLog.tryEmit(entry)
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parsePolyline(m: Map<String, Any?>?): ModelPolyline {
        if (m == null) return ModelPolyline()
        fun nums(k: String): List<Double> =
            (m[k] as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() } ?: emptyList()
        return ModelPolyline(x = nums("x"), y = nums("y"), z = nums("z"))
    }
}

// dmCand = { "752.6.6": 0/1, ... } raw CAN bits watched for the ECO/PWR drive-mode signal.
internal fun parseNavControl(m: Map<*, *>?): Ka2NavControl? {
    if (m == null || m.isEmpty()) return null
    return Ka2NavControl(
        steerTorqueCmd = (m["steerTorqueCmd"] as? Number)?.toDouble(),
        steerTorqueApplied = (m["steerTorqueApplied"] as? Number)?.toDouble(),
        steerTorqueDelta = (m["steerTorqueDelta"] as? Number)?.toDouble(),
        steeringAngleCmdDeg = (m["steeringAngleCmdDeg"] as? Number)?.toDouble(),
        steeringAngleAppliedDeg = (m["steeringAngleAppliedDeg"] as? Number)?.toDouble(),
        steeringAngleDeltaDeg = (m["steeringAngleDeltaDeg"] as? Number)?.toDouble(),
        accelCmdMps2 = (m["accelCmdMps2"] as? Number)?.toDouble(),
        accelTargetMps2 = (m["accelTargetMps2"] as? Number)?.toDouble(),
        longControlState = (m["longControlState"] as? String).orEmpty(),
        shouldStop = (m["shouldStop"] as? Boolean) ?: false,
        // Firmware reports driver overrides as booleans, not a string.
        overrides = (m["overrides"] as? String) ?: listOf(
            "steer" to m["steeringPressed"],
            "gas" to m["gasPressed"],
            "brake" to m["brakePressed"],
        ).filter { (_, v) -> v == true }.joinToString("+") { it.first }.ifEmpty { "none" },
    )
}

internal fun parseGpsPosition(m: Map<*, *>?): Ka2GpsPosition? {
    if (m == null || m.isEmpty()) return null
    val lat = (m["latitude"] as? Number)?.toDouble() ?: (m["lat"] as? Number)?.toDouble() ?: return null
    val lon = (m["longitude"] as? Number)?.toDouble() ?: (m["lon"] as? Number)?.toDouble() ?: return null
    return Ka2GpsPosition(
        latitude = lat,
        longitude = lon,
        accuracyM = (m["horizontalAccuracyM"] as? Number)?.toDouble()
            ?: (m["accuracy"] as? Number)?.toDouble()
            ?: (m["accuracyM"] as? Number)?.toDouble(),
        bearingDeg = (m["bearing"] as? Number)?.toDouble() ?: (m["bearingDeg"] as? Number)?.toDouble(),
        speedMps = (m["speed"] as? Number)?.toDouble() ?: (m["speedMps"] as? Number)?.toDouble(),
        hasFix = (m["hasFix"] as? Boolean) ?: true,
        timestampMs = (m["unixTimestampMillis"] as? Number)?.toLong() ?: 0L,
    )
}

internal fun parseDriveModeCandidates(raw: Any?): Map<String, Boolean> {
    val map = raw as? Map<*, *> ?: return emptyMap()
    return map.mapNotNull { (k, v) ->
        val key = k as? String ?: return@mapNotNull null
        val bit = when (v) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            else -> return@mapNotNull null
        }
        key to bit
    }.toMap()
}

internal data class SpeedLimitFrame(
    val speedLimitKph: Int? = null,
    val appliedCapKph: Int? = null,
    val speedLimitActive: Boolean = false,
)

// Firmware omits these keys when there is no OSM match / the cap is not binding, so absence must clear them.
internal fun parseSpeedLimitFrame(m: Map<String, Any?>): SpeedLimitFrame {
    val limit = (m["speedLimitKph"] as? Number)?.toInt()?.takeIf { it > 0 }
    val cap = (m["appliedCapKph"] as? Number)?.toInt()?.takeIf { it > 0 }
    return SpeedLimitFrame(
        speedLimitKph = limit,
        appliedCapKph = cap,
        speedLimitActive = cap != null && (m["speedLimitActive"] as? Boolean ?: false),
    )
}

private fun parseDiagBool(raw: Any?): Boolean? = when (raw) {
    is Boolean -> raw
    is Number -> raw.toInt() != 0
    is String -> when (raw.trim().lowercase()) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }
    else -> null
}

internal fun parseDiagMap(raw: Map<*, *>?): Ka2DiagState? {
    if (raw == null || raw.isEmpty()) return null
    fun str(key: String) = (raw[key] as? String).orEmpty()
    fun int(key: String): Int? = when (val v = raw[key]) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }
    return Ka2DiagState(
        commit = str("commit"),
        // Firmware sends a msgpack bool here; int() returns null for Boolean.
        dirty = when (val d = parseDiagBool(raw["dirty"])) { true -> 1; false -> 0; null -> int("dirty") ?: 0 },
        pandaFw = str("pandaFw"),
        pandaFaults = int("pandaFaults"),
        pandaFaultStatus = str("pandaFaultStatus"),
        safetyMode = str("safetyMode"),
        txBlocked = int("txBlocked"),
        controlsAllowed = raw["controlsAllowed"] as? Boolean,
        heartbeatLost = raw["heartbeatLost"] as? Boolean,
        modelBackend = str("modelBackend"),
        modelName = str("modelName"),
        modelSha = str("modelSha"),
        modelLoadSeconds = (raw["modelLoadSeconds"] as? Number)?.toDouble() ?: 0.0,
        modeldRssMb = (raw["modeldRssMb"] as? Number)?.toDouble() ?: 0.0,
        frameDropPerc = (raw["frameDropPerc"] as? Number)?.toDouble() ?: 0.0,
        droppedFrames = int("droppedFrames") ?: 0,
        madsActive = raw["madsActive"] as? Boolean,
        madsEnabled = raw["madsEnabled"] as? Boolean,
        madsState = str("madsState"),
        latestRoute = str("latestRoute"),
        lateralState = str("lateralState"),
        angleError = (raw["angleError"] as? Number)?.toDouble() ?: 0.0,
        latSaturated = raw["latSaturated"] as? Boolean,
        steerPressed = raw["steerPressed"] as? Boolean,
        steerAuthorityLimited = raw["steerAuthorityLimited"] as? Boolean,
        ltpValid = raw["ltpValid"] as? Boolean,
        ltpFactor = (raw["ltpFactor"] as? Number)?.toDouble() ?: 0.0,
        ltpFactorRaw = (raw["ltpFactorRaw"] as? Number)?.toDouble() ?: 0.0,
        ltpFriction = (raw["ltpFriction"] as? Number)?.toDouble() ?: 0.0,
        ltpFrictionRaw = (raw["ltpFrictionRaw"] as? Number)?.toDouble() ?: 0.0,
        ltpOffset = (raw["ltpOffset"] as? Number)?.toDouble() ?: 0.0,
        ltpCalPerc = int("ltpCalPerc") ?: 0,
        ltpUseParams = raw["ltpUseParams"] as? Boolean,
        latDelay = (raw["latDelay"] as? Number)?.toDouble() ?: 0.0,
        latDelayStatus = str("latDelayStatus"),
        latDelayBlocks = int("latDelayBlocks") ?: 0,
        steerRatio = (raw["steerRatio"] as? Number)?.toDouble() ?: 0.0,
        stiffnessFactor = (raw["stiffnessFactor"] as? Number)?.toDouble() ?: 0.0,
        angleOffsetDeg = (raw["angleOffsetDeg"] as? Number)?.toDouble() ?: 0.0,
    )
}
