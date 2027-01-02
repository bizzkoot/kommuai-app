package com.kommu.companion.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.GithubBranchClient
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.ble.RepoBranchInfo
import com.kommu.companion.ble.SafetyCheckResult
import kotlinx.coroutines.launch

private data class OptionHelp(
    val key: String,
    val title: String,
    val technical: String,
    val beforeOff: String,
    val afterOn: String,
)

private data class ForkToggleOption(
    val key: String,
    val label: String,
    val checked: Boolean,
    val supported: Boolean,
    val help: OptionHelp,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DeviceSettingsScreen(repo: Ka2Repository) {
    val bleStatus by repo.ble.status.collectAsState()
    val savedDevice by repo.ble.savedDevice.collectAsState()
    val scanned by repo.ble.scannedDevices.collectAsState()
    val bleError by repo.ble.lastError.collectAsState()
    val dev by repo.deviceState.collectAsState()
    val drive by repo.driveState.collectAsState()

    // Reuses the nav prefs file so app-local toggle state is included in app backups.
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("kommu_nav", Context.MODE_PRIVATE) }
    // Recall the last Lateral Curvature Source choice; default off (plan-derived curvature).
    var actionHeadEnabled by remember {
        mutableStateOf(prefs.getBoolean("use_action_head_curvature", false))
    }
    // Device echo wins once it reports the key (also picks up changes from another phone).
    LaunchedEffect(dev.supportsUseActionHeadCurvature, dev.useActionHeadCurvature) {
        if (dev.supportsUseActionHeadCurvature) {
            actionHeadEnabled = dev.useActionHeadCurvature
            prefs.edit().putBoolean("use_action_head_curvature", actionHeadEnabled).apply()
        }
    }

    val scope = rememberCoroutineScope()
    var expandedSection by remember { mutableStateOf("toggles") }
    var settingsSearch by remember { mutableStateOf("") }
    var navControlExpanded by remember { mutableStateOf(false) }
    var profileStatus by remember { mutableStateOf<String?>(null) }
    var wifiDialogSsid by remember { mutableStateOf<String?>(null) }
    var wifiPassword by remember { mutableStateOf("") }
    var confirmAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    var repoInput by remember(dev.updaterOriginRepo) {
        mutableStateOf(dev.updaterOriginRepo.ifBlank { "kommuai/bukapilot" })
    }
    var branchInput by remember(dev.updaterTargetBranch) { mutableStateOf(dev.updaterTargetBranch) }
    var branches by remember { mutableStateOf<List<RepoBranchInfo>>(emptyList()) }
    var branchesLoading by remember { mutableStateOf(false) }
    var branchError by remember { mutableStateOf<String?>(null) }
    var safetyChecking by remember { mutableStateOf(false) }
    var safetyDialog by remember { mutableStateOf<Pair<String, SafetyCheckResult>?>(null) }
    var showRebootDialog by remember { mutableStateOf(false) }
    var rebootSawDisconnect by remember { mutableStateOf(false) }
    var helpDialog by remember { mutableStateOf<OptionHelp?>(null) }
    var termsConfirm by remember { mutableStateOf(false) }
    var termsSent by remember { mutableStateOf(false) }

    // Clear the "sent" note once KA2 reports both onboarding steps as done.
    LaunchedEffect(dev.termsAccepted, dev.trainingCompleted) {
        if (dev.termsAccepted == true && dev.trainingCompleted == true) termsSent = false
    }

    val isConnected = bleStatus == BleConnectionStatus.CONNECTED

    LaunchedEffect(showRebootDialog, bleStatus) {
        if (showRebootDialog) {
            if (bleStatus != BleConnectionStatus.CONNECTED) {
                rebootSawDisconnect = true
            } else if (rebootSawDisconnect && bleStatus == BleConnectionStatus.CONNECTED) {
                showRebootDialog = false
                rebootSawDisconnect = false
            }
        }
    }
    var githubUserInput by remember(dev.githubUsername) { mutableStateOf(dev.githubUsername) }
    var githubKeyInput by remember { mutableStateOf("") }
    var apnInput by remember(dev.gsmApn) { mutableStateOf(dev.gsmApn) }
    var offsetVal by remember(dev.drivePathOffset) {
        val parsed = dev.drivePathOffset.toDoubleOrNull() ?: 0.0
        mutableDoubleStateOf(parsed.coerceIn(-0.25, 0.25))
    }
    var carSearch by remember { mutableStateOf("") }

    val toggleOptions = listOf(
        OptionHelp(
            key = "OpenpilotEnabledToggle",
            title = "KommuAssist Enabled",
            technical = "Master engagement gate (OpenpilotEnabledToggle). Enables selfdrived lateral/longitudinal control when cruise/ACC is activated.",
            beforeOff = "OFF: KA2 only logs/displays alerts; pressing cruise will NOT engage steering or speed control.",
            afterOn = "ON: Pressing cruise engages full KommuAssist lane-keeping and speed control.",
        ),
        OptionHelp(
            key = "IsLdwEnabled",
            title = "Lane Departure Warning",
            technical = "Enables visual + audio lane departure warnings (IsLdwEnabled) when drifting over lane lines without a blinker.",
            beforeOff = "OFF: No lane drift alerts when driving manually.",
            afterOn = "ON: KA2 warns you if you drift out of your lane without signaling.",
        ),
        OptionHelp(
            key = "IsAlcEnabled",
            title = "Auto Lane Change",
            technical = "Allows assisted lane changes (IsAlcEnabled) via blinker + light steering-wheel confirmation above minimum speed.",
            beforeOff = "OFF: Signaling disengages/pauses lateral steering until you finish changing lanes manually.",
            afterOn = "ON: Turn on your blinker and gently nudge the wheel; KA2 smoothly steers into the next lane.",
        ),
        OptionHelp(
            key = "QuietMode",
            title = "Quiet Mode",
            technical = "Suppresses non-critical audible chimes and voice prompts (QuietMode) while keeping critical safety alerts active.",
            beforeOff = "OFF: KA2 plays normal engagement/disengagement chimes and alerts.",
            afterOn = "ON: Silent cabin for normal engage/disengage; only urgent take-over warnings sound.",
        ),
        OptionHelp(
            key = "ExperimentalMode",
            title = "Experimental Mode (AI Speed)",
            technical = "Controls whether the op10 e2e model candidate can cap cruise acceleration (ExperimentalMode). When OFF, non-braking e2e outputs yield to set-speed cruise while lead following, negative e2e braking, curves, and stop signs remain active.",
            beforeOff = "OFF (Recommended): Cruise smoothly resumes back to your set speed after brake, gas, or +RES; braking for cars, curves, and obstacles stays active.",
            afterOn = "ON: Upstream op10 AI model fully controls speed ceiling and acceleration (may creep below set speed).",
        ),
        OptionHelp(
            key = "ConditionalExperimentalMode",
            title = "Conditional Experimental",
            technical = "Master switch that dynamically switches longitudinal planner into vision-based Experimental Mode for curves and slow leads, plus any enabled sub-toggles below.",
            beforeOff = "OFF: Uses standard highway ACC/cruise following logic all the time (sub-toggles below are paused).",
            afterOn = "ON: Enables curves + slow lead switching, plus Red Lights / Stop Signs and/or Low-Speed Vision if toggled on below.",
        ),
        OptionHelp(
            key = "RecordFront",
            title = "Record Driver Camera",
            technical = "Saves driver-facing camera video segments (RecordFront) alongside road camera logs on /data/media.",
            beforeOff = "OFF: Driver camera still monitors attention in real time, but video is NOT saved to storage.",
            afterOn = "ON: Saves interior driver-camera footage to SD card (uses extra storage).",
        ),
        OptionHelp(
            key = "NavDesiresAllowed",
            title = "Nav Lane Desires",
            technical = "Allows navigationd/nav_desire.py to emit turnLeft/turnRight desires at upcoming intersections with blinker confirmation.",
            beforeOff = "OFF: Navigation only shows directions; KA2 ignores map turns.",
            afterOn = "ON: At a junction on your route, signaling lets KA2 assist with the turn.",
        ),
        OptionHelp(
            key = "NavLongitudinalAllowed",
            title = "Nav Longitudinal",
            technical = "Allows nav_longitudinal.py to cap/reduce target cruise speed ahead of sharp route turns and exits.",
            beforeOff = "OFF: KA2 holds your set cruise speed even when approaching a sharp exit ramp.",
            afterOn = "ON: KA2 gently slows down ahead of upcoming highway exits or sharp turns on your route.",
        ),
        OptionHelp(
            key = "NavLanePositioningAllowed",
            title = "Nav Lane Positioning",
            technical = "Allows nav_desire.py to emit keepLeft/keepRight desires on slightLeft/slightRight highway forks with steering confirmation.",
            beforeOff = "OFF: You must manually steer into highway fork/exit lanes.",
            afterOn = "ON: Approaching a highway fork/exit, a light wheel nudge lets KA2 bias toward the exit lane.",
        ),
    )

    val sshHelp = OptionHelp(
        key = "SshEnabled",
        title = "SSH Enabled",
        technical = "Enables OpenSSH daemon (sshd) on KA2 port 22 using authorized keys from GithubSshKeys.",
        beforeOff = "OFF: Remote SSH login to KA2 is blocked.",
        afterOn = "ON: You can SSH into KA2 over Wi-Fi/USB for debugging and custom updates.",
    )
    val drivePathOffsetHelp = OptionHelp(
        key = "DrivePathOffset",
        title = "Drive Path Offset",
        technical = "Lateral warp offset in modeld (-0.25 m left to +0.25 m right in 0.05 m steps, default 0.0). Shifts the vision lane-centering target; openpilot 1.0 branches apply changes live (~1 Hz), and the Drive panel has quick Left/Center/Right hug buttons.",
        beforeOff = "0.0 (Default): KA2 aims for the exact center of the lane.",
        afterOn = "Negative = hug left, Positive = hug right (-0.25 to +0.25) to compensate for off-center mounting or road conditions.",
    )
    val gsmApnHelp = OptionHelp(
        key = "GsmApn",
        title = "GSM / Cellular APN",
        technical = "Configures cellular data Access Point Name (APN) in NetworkManager for KA2's built-in SIM/eSIM.",
        beforeOff = "Default / Auto: Uses carrier auto-detected APN.",
        afterOn = "Custom APN: Forces KA2's SIM to use your telco's specific APN string (e.g. celcom3g, unifi, maxis).",
    )
    val carNameHelp = OptionHelp(
        key = "CarName",
        title = "Car Model Override",
        technical = "Sets CarName param to force a specific vehicle platform fingerprint instead of auto-fingerprinting over CAN.",
        beforeOff = "Auto: KA2 detects your car model automatically from CAN bus.",
        afterOn = "Manual Model: Forces KA2 to load that exact car's steering/ACC tuning.",
    )
    val updatesHelp = OptionHelp(
        key = "UpdaterTargetBranch",
        title = "Software Updates & Branch",
        technical = "Controls system/updated/updated.py target git branch on KA2's origin remote and triggers check/fetch/install.",
        beforeOff = "No update: KA2 stays on its current version/branch.",
        afterOn = "Updated: Downloads new code directly onto KA2 over Wi-Fi, then installs on reboot.",
    )
    val wifiHotspotHelp = OptionHelp(
        key = "Hotspot",
        title = "Wi-Fi & Hotspot",
        technical = "Manages wlan0 via nmcli on KA2 (connect/forget Wi-Fi networks or broadcast KA2's local Wi-Fi hotspot).",
        beforeOff = "Hotspot OFF: KA2 connects to your home/phone Wi-Fi for internet.",
        afterOn = "Hotspot ON: KA2 creates its own Wi-Fi network for fast local dashcam/HTTP access.",
    )
    val githubSshHelp = OptionHelp(
        key = "GithubUsername / GithubSshKeys",
        title = "GitHub SSH Keys",
        technical = "Stores GithubUsername and SSH public keys so KA2 authorizes your key in ~/.ssh/authorized_keys.",
        beforeOff = "Empty: Only pre-installed keys can SSH into KA2.",
        afterOn = "Configured: Your MacBook/PC can SSH into KA2 without a password.",
    )
    val systemHelp = OptionHelp(
        key = "System Maintenance",
        title = "System & Maintenance Actions",
        technical = "Use Phone GPS sets NavLocationSource='phone'. Reset Calib clears LiveParameters/CalibrationParams. Format SD formats /data/media. Reboot restarts KA2. Accept Terms / Training marks KA2's onboarding (Terms & Conditions + driver-monitoring Training Guide) as complete.",
        beforeOff = "Normal: KA2 keeps existing calibration, dashcam videos, and default GPS.",
        afterOn = "Reset Calib requires a short straight drive to recalibrate; Format SD permanently erases driving clips; Reboot drops BLE until KA2 boots again (~1 min).",
    )
    val presetsHelp = OptionHelp(
        key = "DriveProfilePresets",
        title = "Drive Profile Presets",
        technical = "One tap writes whichever tuning keys your firmware advertises: LongitudinalPersonality, DrivePathOffset, CornerLookahead and InitialCruiseSpeedKph. Missing keys are skipped, never guessed, and the result line lists exactly what was applied.",
        beforeOff = "No change: KA2 keeps whatever tuning you set by hand.",
        afterOn = "City Comfort = Relaxed gap, 0.0 m offset, stock lookahead, 40 km/h cruise • Highway = Standard gap, 0.10 s early turn-in, 90 km/h cruise • Tune Test = Aggressive gap, 0.20 s early turn-in, 60 km/h cruise.",
    )
    val highwaySmoothingHelp = OptionHelp(
        key = "HighwaySmoothingLevel",
        title = "Highway Weave Smoothing",
        technical = "HighwaySmoothingLevel 0-100 % in ka2_lat_tune.json, read live by controlsd (~1 s). Blends desired curvature toward a 1.5 s slow baseline when the lateral demand is small and steady, only between 30 and 40 mph, and is bypassed in real bends (tight-curve / curvature-deviation checks). 100 % maps the correction gain to 0.1; 0 % or any out-of-range value = gain 1.0 (off).",
        beforeOff = "0 Off (default): stock curvature passes through untouched.",
        afterOn = "30 Light / 60 Med / 100 Max: progressively stronger damping of small steady highway weave; real curves still pass through.",
    )
    val longJerkHelp = OptionHelp(
        key = "LongJerkPct",
        title = "Acceleration Smoothness (LongJerkPct)",
        technical = "LongJerkPct 25-200 % (default 100) multiplies the MPC jerk cost in long_mpc — how strongly the planner dislikes sudden changes in acceleration. Saved to ka2_lat_tune.json and applied live; out-of-range falls back to stock.",
        beforeOff = "100 Stock: openpilot's normal speed-up and slow-down behaviour.",
        afterOn = "50 Soft = gentler, slower easing into speed and braking (smoother for passengers); 150 Firm / 200 Max = quicker, more decisive accel and brake, snappier but less smooth.",
    )
    val longFollowHelp = OptionHelp(
        key = "LongFollowTimeS",
        title = "Gap to the Car in Front (LongFollowTimeS)",
        technical = "LongFollowTimeS 0.5-3.0 s (0 = Auto) overrides the personality following time (t_follow) handed to the MPC by longitudinal_planner. Auto resolves to 1.45 s for Relaxed/Standard and 1.25 s for Aggressive. Saved to ka2_lat_tune.json and applied live; out-of-range falls back to Auto.",
        beforeOff = "Auto (0): the gap follows Longitudinal Personality below — 1.45 s for Relaxed/Standard, 1.25 s for Aggressive.",
        afterOn = "1.25 s = closer following, 1.45 s ≈ stock Standard, 1.75 s = leave a bigger gap. A value set here wins over the personality default.",
    )
    val lateralControllerHelp = OptionHelp(
        key = "LateralController",
        title = "Lateral Controller (EXPERIMENTAL)",
        technical = "LateralController = 'pid' (stock angle PID) or 'torque' (openpilot LatControlTorque prototype). Only the DNGA car interface reads it, and it is read while the car params load — so it needs a KA2 service restart. Switching automatically saves your current Steering Ramp Rate and Highway Weave Smoothing for the controller you are leaving, and restores your previously saved values for the controller you are entering (defaults: Ramp Rate 3, Smoothing 0).",
        beforeOff = "pid (stock): angle-based PID steering. Restores your saved PID ramp rate and smoothing (defaults: 3, 0).",
        afterOn = "torque (proto): torque-based steering with online learning. Restores your saved Torque ramp rate and smoothing (defaults: 3, 0).",
    )
    val useActionHeadHelp = OptionHelp(
        key = "UseActionHeadCurvature",
        title = "Lateral Curvature Source (EXPERIMENTAL)",
        technical = "Switches between plan-derived curvature (OFF) and the model's direct e2e steering output action[0,0] / max(2.5, v_ego)^2 (ON). Switching automatically saves your current lateral settings (Corner Lookahead, Steering Ramp Rate, Highway Weave Smoothing, and Lateral Controller) for the mode you are leaving, and restores your previously saved values for the mode you are entering — or loads defaults if none exist yet. Note: UseActionHeadCurvature switches live (~1 s), while Corner Lookahead and Lateral Controller apply after restarting the KA2 service.",
        beforeOff = "OFF (default): Uses plan-derived curvature (PDC). Restores your saved PDC profile (defaults: Lookahead 0.0 s, Ramp Rate 3, Smoothing 0, PID).",
        afterOn = "ON: Uses the model's direct action[0,0] curvature. Restores your saved action-head profile (defaults: Lookahead 0.0 s, Ramp Rate 3, Smoothing 0, Torque).",
    )
    val navSourceHelp = OptionHelp(
        key = "NavLocationSource",
        title = "Navigation Location Source",
        technical = "Sets the persistent NavLocationSource param: 'phone' = this app sends Mapbox road matches over BLE (NavRoadMatch), 'device' = KA2 matches its own GNSS. Switching clears the current match and forces a reroute if a route is loaded. On 'phone', KA2 falls back to its own GPS once the phone goes quiet and retakes the phone match when it returns.",
        beforeOff = "Use KA2 GPS: KA2 navigates from its own GNSS receiver, no phone needed.",
        afterOn = "Use Phone GPS: phone GPS drives guidance (usually fresher in city/tunnels); keep the app alive in the background.",
    )
    val remoteSupportHelp = OptionHelp(
        key = "remoteSupport",
        title = "Remote Support",
        technical = "Sends msgType remoteSupport: KA2 runs /usr/kommu/support_tunnel.py and reports the first output line back as Support Output.",
        beforeOff = "Idle: no support tunnel is opened.",
        afterOn = "KA2 opens the support tunnel and shows its port/address under Support Output so support can connect.",
    )
    val dtcHelp = OptionHelp(
        key = "dtcReset",
        title = "Clear Car Error Codes (DTC)",
        technical = "Sends msgType dtcReset; KA2 queues a DNGA DTC clear only when offroad, disengaged, standstill and the car ECU is alive. Any refusal is reported back as an error under the button.",
        beforeOff = "Button disabled unless the ignition is on, the car is parked and assistance is disengaged.",
        afterOn = "Stored engine/ADAS fault codes are erased; they return if the underlying fault is still active.",
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("KA2 Device & BLE", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        // BLE Connection Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Status: $bleStatus", fontWeight = FontWeight.SemiBold)
                    bleError?.let { Text(it, color = Color(0xFFFCA5A5)) }
                    savedDevice?.let { saved ->
                        if (bleStatus != BleConnectionStatus.CONNECTED) {
                            // History banner: the KA2 we last connected to, so reconnecting is one tap.
                            Surface(
                                color = Color(0xFF0B1220),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, Color(0xFF60A5FA).copy(alpha = 0.35f)),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = bleStatus != BleConnectionStatus.CONNECTING) {
                                            repo.ble.connect(saved.address)
                                        }
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Default.Bluetooth, contentDescription = null, tint = Color(0xFF60A5FA))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "LAST CONNECTED KA2",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF93C5FD),
                                        )
                                        Text(saved.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(
                                            saved.address,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF9CA3AF),
                                        )
                                    }
                                    Button(
                                        onClick = { repo.ble.connect(saved.address) },
                                        enabled = bleStatus != BleConnectionStatus.CONNECTING,
                                        contentPadding = PaddingValues(horizontal = 14.dp),
                                    ) {
                                        Text(if (bleStatus == BleConnectionStatus.CONNECTING) "Connecting" else "Connect")
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { repo.ble.startScan() }) {
                            Text(if (bleStatus == BleConnectionStatus.SCANNING) "Scanning..." else "Scan KA2")
                        }
                        if (bleStatus == BleConnectionStatus.CONNECTED || bleStatus == BleConnectionStatus.CONNECTING) {
                            OutlinedButton(onClick = { repo.ble.disconnect() }) {
                                Text("Disconnect")
                            }
                        }
                    }
                }
            }
        }

        if (scanned.isNotEmpty() && bleStatus != BleConnectionStatus.CONNECTED) {
            items(scanned) { d ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { repo.ble.connect(d.address) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(d.name, fontWeight = FontWeight.SemiBold)
                            Text(d.address, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${d.rssi} dBm", color = Color(0xFF4ADE80))
                            if (d.address == savedDevice?.address || d.name == savedDevice?.name) {
                                Text(
                                    "Last connected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF60A5FA),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (dev.dongleId.isNotBlank()) {
            val query = settingsSearch.trim().lowercase()
            val matches: (String) -> Boolean = { text -> query.isEmpty() || text.lowercase().contains(query) }
            val togglesKeywords = "driving navigation toggles kommuassist lane departure auto lane change quiet mode conditional experimental driver camera nav desires longitudinal positioning disengage accelerator always on dm record audio show debug info curve speed"
            val updatesKeywords = "software updates branch github repo check fetch install parked update mode"
            val vehicleKeywords = "vehicle drive config path offset corner lookahead dnga steering ramp rate steer delta longitudinal personality initial cruise speed features package lks-tactile ignore-dm stock-acc gsm apn car model preset presets profile highway weave smoothing jerk follow time lateral controller torque pid"
            val wifiKeywords = "wifi hotspot scan connect forget network"
            val sshKeywords = "ssh github keys public key"
            val systemKeywords = "system maintenance phone gps ka2 gps remote support reset calibration format sd reboot camera height h nav control debug last nav position accept terms training tnc dtc clear error codes location source"

            val showTogglesSection = query.isEmpty() || matches(togglesKeywords) || toggleOptions.any { matches(it.title) || matches(it.key) || matches(it.technical) }
            val showUpdatesSection = query.isEmpty() || matches(updatesKeywords)
            val showVehicleSection = query.isEmpty() || matches(vehicleKeywords)
            val showWifiSection = query.isEmpty() || matches(wifiKeywords)
            val showSshSection = query.isEmpty() || matches(sshKeywords)
            val showSystemSection = query.isEmpty() || matches(systemKeywords)

            // Settings Search Bar
            item {
                OutlinedTextField(
                    value = settingsSearch,
                    onValueChange = { settingsSearch = it },
                    label = { Text("Search settings (e.g. cruise, dm, curve, offset)") },
                    singleLine = true,
                    trailingIcon = {
                        if (settingsSearch.isNotEmpty()) {
                            TextButton(onClick = { settingsSearch = "" }) { Text("Clear") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Drive Profile Presets (only sends supported keys)
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Drive Profile Presets",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            HelpIconButton(presetsHelp) { helpDialog = it }
                        }
                        val applyProfile: (String, Int, String, String, Int) -> Unit = { name, personality, offset, lookahead, cruise ->
                            val cfg = mutableMapOf<String, Any?>()
                            val applied = mutableListOf<String>()
                            if (dev.supportsLongitudinalPersonality) {
                                cfg["LongitudinalPersonality"] = personality.toString()
                                applied.add("personality=$personality")
                            }
                            if (dev.supportsDrivePathOffset) {
                                cfg["DrivePathOffset"] = offset
                                applied.add("offset=$offset")
                            }
                            if (dev.supportsCornerLookahead) {
                                cfg["CornerLookahead"] = lookahead
                                applied.add("lookahead=${lookahead}s")
                            }
                            if (dev.supportsInitialCruiseSpeedKph) {
                                cfg["InitialCruiseSpeedKph"] = cruise.toString()
                                applied.add("cruise=${cruise}kph")
                            }
                            if (cfg.isNotEmpty()) {
                                repo.saveConfig(cfg)
                                profileStatus = "Applied $name: ${applied.joinToString(", ")}"
                            } else {
                                profileStatus = "No supported preset keys on this firmware."
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { applyProfile("City Comfort", 2, "0.0", "0.0", 40) },
                                enabled = isConnected,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) { Text("City Comfort", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            OutlinedButton(
                                onClick = { applyProfile("Highway", 1, "0.0", "0.10", 90) },
                                enabled = isConnected,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) { Text("Highway", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                            OutlinedButton(
                                onClick = { applyProfile("Tune Test", 0, "0.0", "0.20", 60) },
                                enabled = isConnected,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) { Text("Tune Test", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                        }
                        profileStatus?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xFF4ADE80))
                        }
                    }
                }
            }

            // Device Summary (dimmed when disconnected)
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (isConnected) 1f else 0.45f)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (isConnected) "Dongle ID: ${dev.dongleId}" else "Dongle ID: ${dev.dongleId} (Offline — Last Known)",
                            fontWeight = FontWeight.Bold,
                            color = if (isConnected) Color.White else Color(0xFFFCA5A5),
                        )
                        Text("Version: ${dev.currentVersion} (${dev.gitCommit}) • OS ${dev.osVersion}")
                        Text("Car: ${dev.carName.ifBlank { "Auto" }} • State: ${dev.state}")
                        drive.cameraHeightM?.let { h ->
                            Text("Camera Height (h): %.2f m".format(h), style = MaterialTheme.typography.bodySmall, color = Color(0xFF93C5FD))
                        }
                        Text("Wi-Fi: ${dev.activeWlanSsid.ifBlank { "None" }} (${dev.localIp}) • Net: ${dev.networkType}")
                        Text("SIM: ${dev.simStatus.ifBlank { "-" }} • Storage/Upload: ${dev.remainingDataUpload}")
                    }
                }
            }

            // 1. Driving & Navigation Toggles
            if (showTogglesSection) {
            item {
                ExpandableSection(
                    title = "Driving & Navigation Toggles",
                    subtitle = "Hold any option (or tap ⓘ) for full guide",
                    expanded = query.isNotEmpty() || expandedSection == "toggles",
                    enabled = isConnected,
                    onToggle = { expandedSection = if (expandedSection == "toggles") "" else "toggles" },
                ) {
                    toggleOptions
                        .filterNot { it.key == "ExperimentalMode" && !dev.toggles.containsKey("ExperimentalMode") }
                        .filterNot { it.key == "ConditionalExperimentalMode" && !dev.toggles.containsKey("ConditionalExperimentalMode") }
                        .filter { query.isEmpty() || matches(it.title) || matches(it.key) || matches(it.technical) }
                        .forEach { opt ->
                        val checked = dev.toggles[opt.key] ?: false
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { helpDialog = opt },
                                )
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(opt.title, modifier = Modifier.weight(1f, fill = false))
                                IconButton(
                                    onClick = { helpDialog = opt },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Info,
                                        contentDescription = "Info for ${opt.title}",
                                        tint = Color(0xFF9CA3AF),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Switch(checked = checked, enabled = isConnected, onCheckedChange = { repo.setToggle(opt.key, it) })
                        }
                        if (opt.key == "ConditionalExperimentalMode") {
                            val cemSubItems = listOf(
                                Triple(
                                    "CemModelStop",
                                    "Red Lights / Stop Signs",
                                    OptionHelp(
                                        key = "CemModelStop",
                                        title = "Red Lights / Stop Signs",
                                        technical = "Enables model_stopping_detected inside conditional_experimental_mode.py regardless of LongitudinalPersonality.",
                                        beforeOff = "OFF: Ignores vision-model stopping predictions (no lead car).",
                                        afterOn = "ON: Switches into Experimental Mode when the vision model predicts slowing or stopping ahead. Vision-based only — stay ready to brake.",
                                    ),
                                ) to (dev.cemModelStop to "CemModelStop"),
                                Triple(
                                    "CemLowSpeed",
                                    "Low-Speed Vision (< 30 km/h)",
                                    OptionHelp(
                                        key = "CemLowSpeed",
                                        title = "Low-Speed Vision (< 30 km/h)",
                                        technical = "Enables below_low_speed (< 30 km/h) inside conditional_experimental_mode.py regardless of LongitudinalPersonality.",
                                        beforeOff = "OFF: Stays in standard cruise mode at low speeds unless another condition triggers.",
                                        afterOn = "ON: Automatically switches into Experimental Mode below 30 km/h (city traffic / junctions).",
                                    ),
                                ) to (dev.cemLowSpeed to "CemLowSpeed"),
                            )
                            cemSubItems.forEach { (meta, statePair) ->
                                val (_, label, subHelp) = meta
                                val (remoteVal, configKey) = statePair
                                var subChecked by remember(remoteVal) { mutableStateOf(remoteVal) }
                                val supported = if (configKey == "CemModelStop") dev.supportsCemModelStop else dev.supportsCemLowSpeed
                                val subEnabled = isConnected && checked && supported
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = { helpDialog = subHelp },
                                        )
                                        .padding(start = 20.dp, top = 2.dp, bottom = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f, fill = false)) {
                                            Text(
                                                text = "↳ $label",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (subEnabled) Color.White else Color(0xFF6B7280),
                                            )
                                            if (isConnected && !supported) {
                                                Text(
                                                    text = "Custom fork only (DNGA / Perodua Alza)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFF9CA3AF),
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { helpDialog = subHelp },
                                            modifier = Modifier.size(30.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Info,
                                                contentDescription = "Info for $label",
                                                tint = Color(0xFF9CA3AF),
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = subChecked,
                                        enabled = subEnabled,
                                        onCheckedChange = { newVal ->
                                            subChecked = newVal
                                            repo.setToggle(configKey, newVal)
                                        },
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = Color(0xFF262C3A))
                    }

                    // Phase 2 capability-gated toggles
                    val phase2Helps = mapOf(
                        "DisengageOnAccelerator" to OptionHelp(
                            key = "DisengageOnAccelerator",
                            title = "Disengage on Accelerator",
                            technical = "When ON, pressing the accelerator pedal above the override threshold disengages openpilot (same as cancel).",
                            beforeOff = "OFF: Pressing gas while engaged lets you speed up temporarily and resume ACC when released.",
                            afterOn = "ON: Pressing gas cancels engagement completely; you must re-engage cruise afterwards.",
                        ),
                        "AlwaysOnDM" to OptionHelp(
                            key = "AlwaysOnDM / AlwaysOnDMLock",
                            title = "Always-On Driver Monitoring",
                            technical = "Keeps driver monitoring (DM) active even when openpilot is offroad/disengaged. AlwaysOnDMLock is read-only and locks DM on.",
                            beforeOff = "OFF: DM only monitors your attention while driving assistance is engaged.",
                            afterOn = "ON: DM watches your face/attention at all times, including manual driving (shows DM alerts).",
                        ),
                        "RecordAudio" to OptionHelp(
                            key = "RecordAudio",
                            title = "Record Audio",
                            technical = "Enables microphone audio capture in loggerd/qcamera recordings alongside dashcam segments.",
                            beforeOff = "OFF: Dashcam clips are video-only (no cabin audio).",
                            afterOn = "ON: Records cabin audio with driving clips (privacy: audio is saved to storage).",
                        ),
                        "ShowDebugInfo" to OptionHelp(
                            key = "ShowDebugInfo",
                            title = "Show Debug Info",
                            technical = "Draws openpilot on-device debug overlay/telemetry on KA2's local display output.",
                            beforeOff = "OFF: Clean driving view on KA2 display.",
                            afterOn = "ON: Overlay with frame times, state, and tuning diagnostics for debugging.",
                        ),
                        "NavigationEnabled" to OptionHelp(
                            key = "NavigationEnabled",
                            title = "Navigation Enabled",
                            technical = "Master enable for the navigation stack (navd/navigationd) and its route guidance in openpilot.",
                            beforeOff = "OFF: Navigation commands/routes are ignored by KA2.",
                            afterOn = "ON: KA2 accepts app routes and displays turn-by-turn guidance.",
                        ),
                    )
                    val phase2Toggles = listOf(
                        Triple("DisengageOnAccelerator", "Disengage on Accelerator", dev.supportsDisengageOnAccelerator to dev.disengageOnAccelerator),
                        Triple("AlwaysOnDM", "Always-On Driver Monitoring", dev.supportsAlwaysOnDm to dev.alwaysOnDm),
                        Triple("RecordAudio", "Record Audio", dev.supportsRecordAudio to dev.recordAudio),
                        Triple("ShowDebugInfo", "Show Debug Info", dev.supportsShowDebugInfo to dev.showDebugInfo),
                        Triple("NavigationEnabled", "Navigation Enabled", dev.supportsNavigationEnabled to dev.navigationEnabled),
                    )
                    phase2Toggles.filter { (key, label, cap) ->
                        val help = phase2Helps[key]
                        cap.first && (query.isEmpty() || matches(key) || matches(label) ||
                            (help != null && (matches(help.title) || matches(help.technical))))
                    }.forEach { (key, label, cap) ->
                        val help = phase2Helps.getValue(key)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { helpDialog = help },
                                )
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(label)
                                    if (key == "AlwaysOnDM" && dev.supportsAlwaysOnDmLock) {
                                        Text(
                                            text = "AlwaysOnDMLock: ${if (dev.alwaysOnDmLock) "Locked ON" else "Unlocked"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF9CA3AF),
                                        )
                                    }
                                }
                                HelpIconButton(help) { helpDialog = it }
                            }
                            Switch(
                                checked = cap.second,
                                enabled = isConnected,
                                onCheckedChange = { repo.setToggle(key, it) },
                            )
                        }
                        HorizontalDivider(color = Color(0xFF262C3A))
                    }

                    // Phase 6 Curve Speed Controller (capability-gated)
                    if (dev.supportsCurveSpeedController && (query.isEmpty() || matches("curve speed controller csc lat accel"))) {
                        val cscHelp = OptionHelp(
                            key = "CurveSpeedControllerEnabled / CurveSpeedMaxLatAccel",
                            title = "Curve Speed Controller (CSC)",
                            technical = "Opt-in automatic slowdown ahead of sharp curves using vision path curvature (min floor ~25 km/h, gentle decel limit). Only active when openpilot longitudinal control is active.",
                            beforeOff = "OFF: KA2 holds cruise speed through bends; you brake manually.",
                            afterOn = "ON: Smoothly reduces target speed into sharp bends. Always stays ready for driver gas/brake override.",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Curve Speed Controller (CSC)")
                                HelpIconButton(cscHelp) { helpDialog = it }
                            }
                            Switch(
                                checked = dev.curveSpeedControllerEnabled,
                                enabled = isConnected,
                                onCheckedChange = { repo.setToggle("CurveSpeedControllerEnabled", it) },
                            )
                        }
                        if (dev.curveSpeedControllerEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf("1.4" to "1.4 Cons.", "1.8" to "1.8 Bal.", "2.2" to "2.2 Dyn.").forEach { (valStr, label) ->
                                    val selected = (dev.curveSpeedMaxLatAccel.toDoubleOrNull() ?: 1.8) == (valStr.toDoubleOrNull() ?: 1.8)
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("CurveSpeedMaxLatAccel" to valStr)) },
                                            enabled = isConnected,
                                            modifier = Modifier.weight(1f),
                                        ) { Text("$label", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    } else {
                                        OutlinedButton(
                                            onClick = { repo.saveConfig(mapOf("CurveSpeedMaxLatAccel" to valStr)) },
                                            enabled = isConnected,
                                            modifier = Modifier.weight(1f),
                                        ) { Text("$label", style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Max lateral accel target (m/s²). Lower = earlier/slower corners.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF9CA3AF),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(OptionHelp(
                                    key = "CurveSpeedMaxLatAccel",
                                    title = "Curve Speed Max Lateral Accel",
                                    technical = "Target lateral acceleration (m/s²) used to compute safe corner speed (v = sqrt(a_lat / curvature)). Values outside 1.2-2.5 are clamped by KA2.",
                                    beforeOff = "1.4 Conservative: slows earlier, most comfortable for passengers.",
                                    afterOn = "1.8 Balanced (default) / 2.2 Dynamic: corners taken faster, less slowdown.",
                                )) { helpDialog = it }
                            }
                        }
                        HorizontalDivider(color = Color(0xFF262C3A))
                    }

                    // KA2 alerts + OSM speed limit / stop signs (fork JSON settings store, written via saveConfig)
                    val forkToggles = listOf(
                        ForkToggleOption(
                            key = "GreenLightAlert",
                            label = "Green Light Chime",
                            checked = dev.greenLightAlert,
                            supported = dev.supportsGreenLightAlert,
                            help = OptionHelp(
                                key = "GreenLightAlert",
                                title = "Green Light Chime",
                                technical = "Chimes when the driving model's stop prediction clears while you are still stopped (longitudinalPlan.shouldStop flips to false). Uses the 1.0 model's end-to-end stop output - there is no separate traffic-light model head.",
                                beforeOff = "OFF: Silent when the light turns green; you watch the signal yourself.",
                                afterOn = "ON: Short chime when the model decides it can move off (4 s cooldown, stays quiet if you are already on the gas).",
                            ),
                        ),
                        ForkToggleOption(
                            key = "LeadDepartingAlert",
                            label = "Lead Departing Chime",
                            checked = dev.leadDepartingAlert,
                            supported = dev.supportsLeadDepartingAlert,
                            help = OptionHelp(
                                key = "LeadDepartingAlert",
                                title = "Lead Departing Chime",
                                technical = "Chimes when the tracked lead car starts moving while you are stopped behind it, read from the model's own lead track (modelV2.leadsV3) - works without radar.",
                                beforeOff = "OFF: No chime when the car in front pulls away from a stop.",
                                afterOn = "ON: Chime when the stopped lead car drives off; the lead cue wins over the green-light chime.",
                            ),
                        ),
                        ForkToggleOption(
                            key = "SharpCurveAlert",
                            label = "Sharp Curve Alert",
                            checked = dev.sharpCurveAlert,
                            supported = dev.supportsSharpCurveAlert,
                            help = OptionHelp(
                                key = "SharpCurveAlert",
                                title = "Sharp Curve Alert",
                                technical = "Chimes when the active route has a bend tighter than 60 m radius within 70 m and your speed is more than 2 m/s above its safe speed. Curvature is computed from the route line itself, not map data.",
                                beforeOff = "OFF: No curve warning (the gentle cruise-speed ceiling still applies when Nav Longitudinal is on).",
                                afterOn = "ON: Chime + 'Sharp Curve Ahead' before a sharp bend (8 s cooldown).",
                            ),
                        ),
                        ForkToggleOption(
                            key = "SpeedLimitControllerEnabled",
                            label = "Speed Limit Controller (OSM)",
                            checked = dev.speedLimitControllerEnabled,
                            supported = dev.supportsSpeedLimitController,
                            help = OptionHelp(
                                key = "SpeedLimitControllerEnabled",
                                title = "Speed Limit Controller (OSM)",
                                technical = "Caps cruise to the OSM posted speed limit of the road you are on, matched from a local offline Malaysia OSM index (117k maxspeed ways, 18 m radius, heading-filtered). Your cruise SET stays the ceiling - the controller can only reduce it.",
                                beforeOff = "OFF: Cruise/autospeed ignores posted limits.",
                                afterOn = "ON: Cruise is capped at the posted limit + your offset (needs KA2 GPS; no mobile data used).",
                            ),
                        ),
                        ForkToggleOption(
                            key = "StopSignStopsEnabled",
                            label = "Stop Sign Stops (OSM)",
                            checked = dev.stopSignStopsEnabled,
                            supported = dev.supportsStopSignStops,
                            help = OptionHelp(
                                key = "StopSignStopsEnabled",
                                title = "Stop Sign Stops (OSM)",
                                technical = "Brakes to a stop at an OSM stop-sign node that lies on your active route (within 15 m of the route line), holds until you press the gas, then re-arms once the sign is behind you. Max decel 2.5 m/s2, stops about 2 m before the node. Only 1,000 stop nodes exist in Malaysia, 211 in Klang Valley.",
                                beforeOff = "OFF: No map-based stop-sign braking.",
                                afterOn = "ON: KA2 slows and holds at mapped stop signs on your route; gas releases it.",
                            ),
                        ),
                        ForkToggleOption(
                            key = "MadsEnabled",
                            label = "Keep Steering While Braking (MADS)",
                            checked = dev.madsEnabled,
                            supported = dev.supportsMadsEnabled,
                            help = OptionHelp(
                                key = "MadsEnabled",
                                title = "Keep Steering While Braking (MADS)",
                                technical = "Brake overrides longitudinal only - steering stays engaged while braking and longitudinal resumes when you release the brake. Off = openpilot disengages on brake. Still unverified on the car - bench test first. Has no Pause state and never steers without ACC set.",
                                beforeOff = "OFF (default): a brake press disengages openpilot completely, same as stock.",
                                afterOn = "ON: brake press keeps lateral steering active, drops gas/brake commands; release resumes both steering and speed control. Leave OFF unless you are happy after testing.",
                            ),
                        ),
                        ForkToggleOption(
                            key = "LaneCenteringAssist",
                            label = "Lane Centering Assist (LCA)",
                            checked = dev.laneCenteringAssist,
                            supported = dev.supportsLaneCenteringAssist,
                            help = OptionHelp(
                                key = "LaneCenteringAssist",
                                title = "Lane Centering Assist (LCA)",
                                technical = "LaneCenteringAssist in ka2_lat_tune.json, read live by modeld (~1 s). Adds a slow, bounded nudge to the plan-derived curvature: compares the planned path against the lane center 15 m ahead, low-passes that offset over 2 s, ignores anything inside ±0.20 m, then applies 0.20 m/s² per m of excess, clamped to 0.13 m/s², scaled by 1/v². Tapers to zero between 60 and 80 km/h and is off below 25 km/h. Gates: lateral active, no blinkers, no steering press, both inner lane lines at prob >= 0.7, lane width 1.8-5.5 m. Committed in firmware 0bd9dd88f (plan compared at its true 15 m x, not time-indexed).",
                                beforeOff = "OFF (default): PDC plan-derived curvature only, stock lane wander unchanged.",
                                afterOn = "ON: adds a slow gentle correction toward lane center at 25-80 km/h (strongest 45-60 km/h), cancels on blinkers/override/lost lanes; not yet verified on road — bench/off-road check first.",
                            ),
                        ),
                    )
                    forkToggles.filter { opt ->
                        opt.supported && (query.isEmpty() || matches(opt.label) || matches(opt.key) ||
                            matches(opt.help.technical))
                    }.forEach { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { helpDialog = opt.help },
                                )
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(opt.label, modifier = Modifier.weight(1f, fill = false))
                                HelpIconButton(opt.help) { helpDialog = it }
                            }
                            Switch(
                                checked = opt.checked,
                                enabled = isConnected,
                                onCheckedChange = { repo.saveConfig(mapOf(opt.key to if (it) "1" else "0")) },
                            )
                        }
                        if (opt.key == "SpeedLimitControllerEnabled" && opt.checked && dev.supportsSpeedLimitOffset) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(-5 to "-5", 0 to "0", 5 to "+5", 10 to "+10").forEach { (offset, label) ->
                                    val selected = dev.speedLimitOffsetKph == offset
                                    val onClick = {
                                        repo.saveConfig(mapOf("SpeedLimitOffsetKph" to offset.toString()))
                                    }
                                    if (selected) {
                                        Button(
                                            onClick = onClick,
                                            enabled = isConnected,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    } else {
                                        OutlinedButton(
                                            onClick = onClick,
                                            enabled = isConnected,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Speed-limit offset in km/h (currently ${if (dev.speedLimitOffsetKph > 0) "+${dev.speedLimitOffsetKph}" else dev.speedLimitOffsetKph.toString()}).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF9CA3AF),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(OptionHelp(
                                    key = "SpeedLimitOffsetKph",
                                    title = "Speed Limit Offset",
                                    technical = "Added to the OSM posted limit before capping cruise (limit + offset). KA2 clamps the value to -15..+15 km/h. The ceiling never exceeds your own cruise SET.",
                                    beforeOff = "-5 km/h: drives slightly below the posted limit.",
                                    afterOn = "0 = follow the posted limit; +5 / +10 = allow the usual small over-limit margin.",
                                )) { helpDialog = it }
                            }
                        }
                        HorizontalDivider(color = Color(0xFF262C3A))
                    }
                }
            }
            }

            // 2. Software Updates & Branch (with Anti-Brick Safety Gate)
            if (showUpdatesSection) {
            item {
                ExpandableSection(
                    title = "Software Updates & Branch",
                    subtitle = buildString {
                        append("Branch: ${dev.updaterTargetBranch.ifBlank { "-" }} • ${dev.updaterState.ifBlank { "idle" }}")
                        val targetCommit = branches
                            .firstOrNull { it.name == dev.updaterTargetBranch }
                            ?.shortSha
                            .orEmpty()
                            .ifBlank { dev.updaterAvailableCommit }
                        if (targetCommit.isNotBlank()) {
                            append(" • target: $targetCommit")
                        }
                    },
                    expanded = query.isNotEmpty() || expandedSection == "updates",
                    enabled = isConnected,
                    onHelp = { helpDialog = updatesHelp },
                    onToggle = { expandedSection = if (expandedSection == "updates") "" else "updates" },
                ) {
                    val updaterStateLower = dev.updaterState.lowercase()
                    val isBusy = updaterStateLower.contains("download") ||
                        updaterStateLower.contains("fetch") ||
                        updaterStateLower.contains("check") ||
                        updaterStateLower.contains("finaliz") ||
                        updaterStateLower.contains("install")
                    val updateReady = dev.toggles["UpdateAvailable"] == true
                    val fetchReady = dev.toggles["UpdaterFetchAvailable"] == true

                    val statusBannerText = when {
                        updaterStateLower.contains("finaliz") ->
                            "KA2 is finalizing the update on-device. Keep KA2 powered on..."
                        updaterStateLower.contains("download") || updaterStateLower.contains("fetch") ->
                            "KA2 is downloading the update on-device (over KA2 Wi-Fi). Keep KA2 powered on..."
                        updaterStateLower.contains("check") ->
                            "KA2 is checking for updates..."
                        updateReady ->
                            "Update downloaded on KA2! Safe to tap Install & Reboot now."
                        fetchReady ->
                            "New update found on GitHub. Tap Fetch to download it onto KA2."
                        else ->
                            "Up to date on '${dev.updaterTargetBranch.ifBlank { "-" }}' (updates download directly on KA2)."
                    }

                    Text(
                        text = statusBannerText,
                        color = when {
                            updateReady -> Color(0xFF4ADE80)
                            isBusy -> Color(0xFFFDE68A)
                            else -> Color(0xFFD1D5DB)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (isBusy) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (dev.lastUpdateTime.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Last Update: ${dev.lastUpdateTime} (Failures: ${dev.updateFailedCount.ifBlank { "0" }})", style = MaterialTheme.typography.bodySmall)
                    }
                    if (dev.updateModeActive) {
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            color = Color(0xFF422006).copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFACC15)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Parked Update Mode Active — Keep vehicle parked",
                                    color = Color(0xFFFACC15),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "Driving assistance is paused and KA2's parked battery/offroad shutdown is held so you can debug with the engine off. Auto-exits after 30 min, 2 min after the app disconnects, or below 11.8 V.",
                                    color = Color(0xFFFEF08A),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    } else if (!dev.isOffroad) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (dev.canEnterUpdateMode) {
                                "Vehicle is stopped & disengaged — safe to enter Parked Update Mode."
                            } else {
                                "Updates disabled while ON-ROAD. Disengage & come to a full stop for 2s to enter Update Mode."
                            },
                            color = if (dev.canEnterUpdateMode) Color(0xFFFDE68A) else Color(0xFFFCA5A5),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (dev.updateModeError.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(dev.updateModeError, color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (dev.updateModeActive) {
                        OutlinedButton(
                            onClick = { repo.exitUpdateMode() },
                            enabled = isConnected && !isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Exit Update Mode (Return to On-Road)") }
                        Spacer(Modifier.height(6.dp))
                    } else if (!dev.isOffroad) {
                        Button(
                            onClick = {
                                confirmAction = "Confirm the vehicle is parked and NOT moving. KA2 will pause driving assistance and hold off its parked shutdown while the app stays connected (resumes below 11.8 V)." to {
                                    repo.enterUpdateMode()
                                }
                            },
                            enabled = isConnected && dev.canEnterUpdateMode && !isBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Enter Update Mode (Parked Only)") }
                        Spacer(Modifier.height(6.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { repo.updateAction("check") }, enabled = dev.isOffroad && !isBusy) { Text("1. Check") }
                        OutlinedButton(onClick = { repo.updateAction("fetch") }, enabled = dev.isOffroad && !isBusy) { Text("2. Fetch") }
                        Button(
                            onClick = {
                                confirmAction = "Install update and reboot KA2? Keep USB-C power connected." to {
                                    repo.updateAction("install")
                                    rebootSawDisconnect = false
                                    showRebootDialog = true
                                }
                            },
                            enabled = isConnected && dev.isOffroad && updateReady && !isBusy,
                        ) { Text("3. Install") }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        label = { Text("GitHub Repo (owner/repo)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // KA2's updated.py only ever fetches its `origin` remote, so this field must be
                    // pushed to KA2 or the branch list and the download source disagree.
                    val repoValid = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(repoInput.trim())
                    Text(
                        text = "KA2 downloads from origin: ${dev.updaterOriginRepo.ifBlank { "unknown" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9CA3AF),
                    )
                    Spacer(Modifier.height(6.dp))
                    val originLower = dev.updaterOriginRepo.trim().lowercase()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("kommuai/bukapilot" to "kommuai", "bizzkoot/bukapilot" to "bizzkoot").forEach { (fullRepo, label) ->
                            val isOrigin = originLower == fullRepo
                            AssistChip(
                                onClick = { repoInput = fullRepo },
                                label = { Text(label, fontWeight = if (isOrigin) FontWeight.Bold else FontWeight.Normal) },
                                colors = if (isOrigin) {
                                    AssistChipDefaults.assistChipColors(
                                        containerColor = Color(0xFF052E16),
                                        labelColor = Color(0xFF4ADE80),
                                    )
                                } else {
                                    AssistChipDefaults.assistChipColors()
                                },
                                border = if (isOrigin) {
                                    androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF4ADE80))
                                } else {
                                    AssistChipDefaults.assistChipBorder(enabled = true)
                                },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                if (repoValid && repoInput.trim().lowercase() != dev.updaterOriginRepo.trim().lowercase()) {
                                    repo.setUpdaterRemote(repoInput.trim())
                                }
                                scope.launch {
                                    branchesLoading = true
                                    branchError = null
                                    GithubBranchClient.fetchBranchesSorted(repoInput)
                                        .onSuccess { branches = it }
                                        .onFailure { branchError = it.message ?: "Failed to fetch branches" }
                                    branchesLoading = false
                                }
                            },
                            enabled = !branchesLoading && repoInput.isNotBlank(),
                        ) { Text(if (branchesLoading) "Fetching..." else "Fetch Branches") }
                    }
                    branchError?.let { Text(it, color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall) }

                    if (branches.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Branches (newest commit first):", style = MaterialTheme.typography.labelMedium, color = Color(0xFF93C5FD))
                        branches.take(15).forEach { b ->
                            val isCurrent = b.name == dev.updaterTargetBranch
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { branchInput = b.name }
                                    .padding(vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = if (isCurrent) "${b.name} (active)" else b.name,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (b.name == branchInput) Color(0xFF4ADE80) else Color.White,
                                    )
                                    Text(
                                        text = "${b.commitDateIso.take(10)} • ${b.shortSha}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF9CA3AF),
                                    )
                                }
                                if (b.commitMessage.isNotBlank()) {
                                    Text(b.commitMessage, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262C3A))
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = branchInput,
                        onValueChange = { branchInput = it },
                        label = { Text("Selected Target Branch") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            val b = branchInput.trim()
                            if (b.isNotEmpty()) {
                                if (repoValid && repoInput.trim().lowercase() != dev.updaterOriginRepo.trim().lowercase()) {
                                    repo.setUpdaterRemote(repoInput.trim())
                                }
                                scope.launch {
                                    safetyChecking = true
                                    val res = GithubBranchClient.runAntiBrickSafetyCheck(repoInput, b, dev)
                                    safetyChecking = false
                                    safetyDialog = b to res
                                }
                            }
                        },
                        enabled = !safetyChecking && branchInput.isNotBlank(),
                    ) { Text(if (safetyChecking) "Running Safety Check..." else "Verify & Switch Branch") }
                }
            }
            }

            // 3. Vehicle & Drive Config
            if (showVehicleSection) {
            item {
                ExpandableSection(
                    title = "Vehicle & Drive Config",
                    subtitle = dev.carName.ifBlank { "Auto" },
                    expanded = query.isNotEmpty() || expandedSection == "vehicle",
                    enabled = isConnected,
                    onHelp = { helpDialog = carNameHelp },
                    onToggle = { expandedSection = if (expandedSection == "vehicle") "" else "vehicle" },
                ) {
                    // Visual - | + Drive Path Offset (-0.25 m to +0.25 m, 0.01 & 0.05 bumps)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Drive Path Offset: %+.2f m".format(offsetVal).replace("+0.00", "0.00"),
                            fontWeight = FontWeight.SemiBold,
                        )
                        HelpIconButton(drivePathOffsetHelp) { helpDialog = it }
                    }
                    // Visual lane track with movable | marker
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .background(Color(0xFF0B1320), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val trackWidth = maxWidth
                        val fraction = ((offsetVal + 0.25) / 0.50).toFloat().coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(14.dp)
                                .background(Color(0xFF374151))
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = (trackWidth - 6.dp) * fraction)
                                .width(6.dp)
                                .height(26.dp)
                                .background(Color(0xFF4ADE80), RoundedCornerShape(3.dp))
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    val bumpOffset: (Double) -> Unit = { delta ->
                        val next = kotlin.math.round(((offsetVal + delta).coerceIn(-0.25, 0.25)) * 100.0) / 100.0
                        offsetVal = next
                        val str = if (next == 0.0) "0.0" else "%.2f".format(next)
                        repo.saveConfig(mapOf("DrivePathOffset" to str))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { bumpOffset(-0.05) },
                            enabled = isConnected && offsetVal > -0.249,
                            modifier = Modifier.weight(1f),
                        ) { Text("-0.05 m", fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = { bumpOffset(0.05) },
                            enabled = isConnected && offsetVal < 0.249,
                            modifier = Modifier.weight(1f),
                        ) { Text("+0.05 m", fontWeight = FontWeight.Bold) }
                    }
                    Text(
                        text = "KA2 adjusts in 0.05 m increments (-0.25 m to +0.25 m).",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9CA3AF),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Left (-0.25m)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                        TextButton(
                            onClick = {
                                offsetVal = 0.0
                                repo.saveConfig(mapOf("DrivePathOffset" to "0.0"))
                            },
                            enabled = isConnected && offsetVal != 0.0,
                        ) { Text("Center (0.0)") }
                        Text("Right (+0.25m)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Corner Lookahead (earlier turn-in)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF3F4F6),
                            modifier = Modifier.weight(1f),
                        )
                        HelpIconButton(OptionHelp(
                            key = "CornerLookahead",
                            title = "Corner Lookahead",
                            technical = "Extra seconds added to the lookahead when sampling model yaw for steering, so turn-in starts earlier. Saved to KA2 ka2_lat_tune; requires service restart.",
                            beforeOff = "0.00s Stock: standard openpilot steering timing.",
                            afterOn = "+0.10s / +0.20s / +0.30s: steering starts turning earlier before a corner (can feel eager on straights).",
                        )) { helpDialog = it }
                    }
                    Text(
                        text = "Samples the model's planned yaw slightly further ahead so steering starts turning earlier before a corner. Restart KA2 service to apply.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF9CA3AF),
                    )
                    Spacer(Modifier.height(6.dp))
                    var lookaheadVal by remember(dev.cornerLookahead) { mutableStateOf(dev.cornerLookahead.ifBlank { "0.0" }) }
    var pendingRebootLabel by remember { mutableStateOf<String?>(null) }
    if (pendingRebootLabel != null) {
        AlertDialog(
            onDismissRequest = { pendingRebootLabel = null },
            title = { Text("Reboot KA2 to apply?") },
            text = {
                Text("${pendingRebootLabel} has been saved on KA2. It takes effect after KA2 restarts. Reboot now?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRebootLabel = null
                        repo.reboot()
                    }
                ) { Text("Reboot Now") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRebootLabel = null }) { Text("Later") }
            },
        )
    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("0.0" to "0.00s Stock", "0.10" to "+0.10s", "0.20" to "+0.20s", "0.30" to "+0.30s").forEach { (valStr, label) ->
                            val selected = (lookaheadVal.toDoubleOrNull() ?: 0.0) == (valStr.toDoubleOrNull() ?: 0.0)
                            val lookaheadEnabled = isConnected && dev.supportsCornerLookahead
                            if (selected) {
                                Button(
                                    onClick = {
                                        repo.saveConfig(mapOf("CornerLookahead" to valStr))
                                        if (!selected) pendingRebootLabel = "Corner Lookahead ($label)"
                                    },
                                    enabled = lookaheadEnabled,
                                    modifier = Modifier.weight(1f),
                                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        repo.saveConfig(mapOf("CornerLookahead" to valStr))
                                        lookaheadVal = valStr
                                        pendingRebootLabel = "Corner Lookahead ($label)"
                                    },
                                    enabled = lookaheadEnabled,
                                    modifier = Modifier.weight(1f),
                                ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                    }
                    if (isConnected && !dev.supportsCornerLookahead) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Custom fork only (DNGA / Perodua Alza). Not available on upstream KommuAssist.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF9CA3AF),
                        )
                    }
                    val carUpper = dev.carName.uppercase()
                    val isProtonCar = carUpper.contains("PROTON")
                    val isDngaOrPeroduaCar = carUpper.isBlank() ||
                        carUpper.contains("PERODUA") ||
                        carUpper.contains("DNGA") ||
                        carUpper.contains("ALZA") ||
                        carUpper.contains("ATIVA") ||
                        carUpper.contains("AXIA") ||
                        carUpper.contains("MYVI") ||
                        carUpper.contains("BEZZA") ||
                        carUpper.contains("ARUZ")
                    if (isDngaOrPeroduaCar) {
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            color = Color(0xFF422006).copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFACC15)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "⚠ EXPERIMENTAL: DNGA Steering Ramp Rate (STEER_DELTA_UP)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFFACC15),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(OptionHelp(
                                    key = "DngaSteerDeltaUp",
                                    title = "DNGA Steering Ramp Rate",
                                    technical = "Sets STEER_DELTA_UP steering torque ramp rate per second (3 = 150/s, 4 = 200/s, 5 = 250/s, 6 = 300/s). Saved to KA2 ka2_lat_tune; restart service to apply.",
                                    beforeOff = "3 Stock: safest, factory ramp rate; keep this if unsure.",
                                    afterOn = "4 Responsive / 5 Tight / 6 Max: faster steering torque ramp; may reduce outer-lane drift but can feel twitchy.",
                                )) { helpDialog = it }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Increases how fast EPS steering torque ramps up (3 = 150/s Stock, 4 = 200/s, 5 = 250/s, 6 = 300/s). Can reduce outer-lane drift, but higher values may feel sharper or twitchier on straight highways. Not enforced by panda safety firmware — test carefully and keep at 3 if unsure. Restart KA2 service to apply.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFEF08A),
                            )
                            Spacer(Modifier.height(8.dp))
                            val deltaUpVal = dev.dngaSteerDeltaUp.ifBlank { "3" }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf("3" to "3 Stock", "4" to "4 Resp.", "5" to "5 Tight", "6" to "6 Max").forEach { (valStr, label) ->
                                    val selected = (deltaUpVal.toDoubleOrNull()?.toInt() ?: 3) == valStr.toInt()
                                    val deltaEnabled = isConnected && dev.supportsDngaSteerDeltaUp
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("DngaSteerDeltaUp" to valStr)) },
                                            enabled = deltaEnabled,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = Color(0xFFFACC15),
                                                contentColor = Color(0xFF1F2937),
                                            ),
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                repo.saveConfig(mapOf("DngaSteerDeltaUp" to valStr))
                                                pendingRebootLabel = "DNGA Steering Ramp Rate ($label)"
                                            },
                                            enabled = deltaEnabled,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFACC15)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFEF08A)),
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                            if (isConnected && !dev.supportsDngaSteerDeltaUp) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Custom fork only (DNGA / Perodua Alza). Not available on upstream KommuAssist.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFEF08A).copy(alpha = 0.8f),
                                )
                            }
                        }
                    }
                    }
                    Spacer(Modifier.height(10.dp))
                    // KA2 lateral/longitudinal tuning added 2026-12-31
                    Surface(
                        color = Color(0xFF0B2530).copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF38BDF8)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            // Highway weave smoothing
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Highway Weave Smoothing (HighwaySmoothingLevel)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF3F4F6),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(highwaySmoothingHelp) { helpDialog = it }
                            }
                            Text(
                                text = "Blends steering curvature toward a slow baseline above 30-40 mph to damp small highway weave. 0 = off (default).",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF9CA3AF),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("0" to "0 Off", "30" to "30 Light", "60" to "60 Med", "100" to "100 Max").forEach { (valStr, label) ->
                                    val selected = dev.highwaySmoothingLevel == valStr.toInt()
                                    val enabled = isConnected && dev.supportsHighwaySmoothingLevel
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("HighwaySmoothingLevel" to valStr)) },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                repo.saveConfig(mapOf("HighwaySmoothingLevel" to valStr))
                                                pendingRebootLabel = "Highway Smoothing ($label)"
                                            },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            // Longitudinal feel
                            Text(
                                text = "Longitudinal Feel (gas, brake & gap)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF3F4F6),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Acceleration smoothness", style = MaterialTheme.typography.labelMedium, color = Color(0xFFF3F4F6))
                                    Text("How gently it speeds up and slows down", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                                }
                                HelpIconButton(longJerkHelp) { helpDialog = it }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("100" to "100 Stock", "50" to "50 Soft", "150" to "150 Firm", "200" to "200 Max").forEach { (valStr, label) ->
                                    val selected = dev.longJerkPct == valStr.toInt()
                                    val enabled = isConnected && dev.supportsLongitudinalTuning
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("LongJerkPct" to valStr)) },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                repo.saveConfig(mapOf("LongJerkPct" to valStr))
                                                pendingRebootLabel = "Longitudinal Jerk ($label)"
                                            },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Gap to the car in front", style = MaterialTheme.typography.labelMedium, color = Color(0xFFF3F4F6))
                                    Text("Bigger = further back, smaller = closer", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9CA3AF))
                                }
                                HelpIconButton(longFollowHelp) { helpDialog = it }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("0" to "Auto", "1.25" to "1.25s", "1.45" to "1.45s", "1.75" to "1.75s").forEach { (valStr, label) ->
                                    val selected = (dev.longFollowTimeS.toDoubleOrNull() ?: 0.0) == (valStr.toDoubleOrNull() ?: 0.0)
                                    val enabled = isConnected && dev.supportsLongitudinalTuning
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("LongFollowTimeS" to valStr)) },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                repo.saveConfig(mapOf("LongFollowTimeS" to valStr))
                                                pendingRebootLabel = "Follow Time ($label)"
                                            },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            // Lateral controller prototype
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Lateral Controller (EXPERIMENTAL)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF3F4F6),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(lateralControllerHelp) { helpDialog = it }
                            }
                            Text(
                                text = "pid = stock angle PID. torque = openpilot LatControlTorque prototype (placeholder calibration, learns online). Restart KA2 service to apply.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF9CA3AF),
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("pid" to "pid (stock)", "torque" to "torque (proto)").forEach { (valStr, label) ->
                                    val selected = dev.lateralController.equals(valStr, ignoreCase = true)
                                    val enabled = isConnected && dev.supportsLateralController
                                    if (selected) {
                                        Button(
                                            onClick = { repo.saveConfig(mapOf("LateralController" to valStr)) },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                val prevCtrl = dev.lateralController.ifBlank { "pid" }.lowercase()
                                                val nextCtrl = valStr.lowercase()
                                                val prevPrefix = "lat_ctrl_${prevCtrl}_"
                                                val nextPrefix = "lat_ctrl_${nextCtrl}_"
                                                val editor = prefs.edit()
                                                if (dev.dngaSteerDeltaUp.isNotBlank()) {
                                                    editor.putString("${prevPrefix}dnga_steer_delta_up", dev.dngaSteerDeltaUp)
                                                }
                                                editor.putString("${prevPrefix}highway_smoothing", dev.highwaySmoothingLevel.toString())
                                                editor.apply()

                                                val targetDeltaUp = prefs.getString("${nextPrefix}dnga_steer_delta_up", "3") ?: "3"
                                                val targetSmoothing = prefs.getString("${nextPrefix}highway_smoothing", "0") ?: "0"
                                                repo.saveConfig(
                                                    mapOf(
                                                        "LateralController" to valStr,
                                                        "DngaSteerDeltaUp" to targetDeltaUp,
                                                        "HighwaySmoothingLevel" to targetSmoothing,
                                                    )
                                                )
                                                pendingRebootLabel = "Lateral Controller ($label)"
                                            },
                                            enabled = enabled,
                                            modifier = Modifier.weight(1f),
                                        ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            // Lateral curvature source (read by modeld ~1 Hz, no restart)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "Lateral Curvature Source (EXPERIMENTAL)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF3F4F6),
                                    modifier = Modifier.weight(1f),
                                )
                                HelpIconButton(useActionHeadHelp) { helpDialog = it }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Use model action head (UseActionHeadCurvature)", modifier = Modifier.weight(1f))
                                Switch(
                                    checked = actionHeadEnabled,
                                    enabled = isConnected && dev.supportsUseActionHeadCurvature,
                                    onCheckedChange = { on ->
                                        val prevPrefix = if (actionHeadEnabled) "lat_profile_action_" else "lat_profile_pdc_"
                                        val nextPrefix = if (on) "lat_profile_action_" else "lat_profile_pdc_"
                                        val editor = prefs.edit()
                                        // Save current related lateral settings under the mode we are leaving
                                        if (dev.cornerLookahead.isNotBlank()) {
                                            editor.putString("${prevPrefix}corner_lookahead", dev.cornerLookahead)
                                        }
                                        if (dev.dngaSteerDeltaUp.isNotBlank()) {
                                            editor.putString("${prevPrefix}dnga_steer_delta_up", dev.dngaSteerDeltaUp)
                                        }
                                        editor.putString("${prevPrefix}highway_smoothing", dev.highwaySmoothingLevel.toString())
                                        editor.putString("${prevPrefix}lateral_controller", dev.lateralController.ifBlank { "pid" })
                                        editor.putBoolean("use_action_head_curvature", on)
                                        editor.apply()

                                        // Restore previously saved settings for the mode we are entering (or defaults)
                                        val targetLookahead = prefs.getString("${nextPrefix}corner_lookahead", "0.0") ?: "0.0"
                                        val targetDeltaUp = prefs.getString("${nextPrefix}dnga_steer_delta_up", "3") ?: "3"
                                        val targetSmoothing = prefs.getString("${nextPrefix}highway_smoothing", "0") ?: "0"
                                        val defaultLatCtrl = if (on) "torque" else "pid"
                                        val targetLatCtrl = prefs.getString("${nextPrefix}lateral_controller", defaultLatCtrl) ?: defaultLatCtrl

                                        actionHeadEnabled = on
                                        repo.saveConfig(
                                            mapOf(
                                                "UseActionHeadCurvature" to if (on) "1" else "0",
                                                "CornerLookahead" to targetLookahead,
                                                "DngaSteerDeltaUp" to targetDeltaUp,
                                                "HighwaySmoothingLevel" to targetSmoothing,
                                                "LateralController" to targetLatCtrl,
                                            )
                                        )
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    // Phase 1: FeaturesPackage chips (delimiter = ", ")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "FeaturesPackage",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF3F4F6),
                            modifier = Modifier.weight(1f),
                        )
                        HelpIconButton(OptionHelp(
                            key = "FeaturesPackage",
                            title = "Features Package",
                            technical = buildString {
                                append("Optional feature flags saved on KA2 (you can enable more than one):\n")
                                append("• ignore-dm: Turns off the Driver Monitoring camera requirement to stay engaged.")
                                if (isProtonCar) {
                                    append("\n• lks-tactile (Proton only): Forces tactile steering-wheel warning for Lane Keeping and turns off the audio chime.")
                                    append("\n• stock-acc (Proton only): Uses your car's built-in cruise control for gas/brake instead of openpilot (steering only).")
                                }
                            },
                            beforeOff = "None selected: standard openpilot driving with Driver Monitoring active.",
                            afterOn = "Highlighted buttons are active. Tap a button again to turn it off.",
                        )) { helpDialog = it }
                    }
                    val allowedFeatures = buildList {
                        if (isProtonCar) add("lks-tactile")
                        add("ignore-dm")
                        if (isProtonCar) add("stock-acc")
                    }
                    val activeFeatures = remember(dev.featuresPackage) {
                        dev.featuresPackage.split(",")
                            .map { it.trim().lowercase() }
                            .filter { it in allowedFeatures }
                            .toSet()
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        allowedFeatures.forEach { feat ->
                            val selected = feat in activeFeatures
                            val onToggle = {
                                val next = activeFeatures.toMutableSet()
                                if (selected) next.remove(feat) else next.add(feat)
                                val joined = allowedFeatures.filter { it in next }.joinToString(", ")
                                repo.saveConfig(mapOf("FeaturesPackage" to joined))
                            }
                            if (selected) {
                                Button(
                                    onClick = onToggle,
                                    enabled = isConnected,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(feat, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onToggle,
                                    enabled = isConnected,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(feat, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                    }

                    // Phase 2: LongitudinalPersonality selector (capability-gated)
                    if (dev.supportsLongitudinalPersonality) {
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Longitudinal Personality",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF3F4F6),
                                modifier = Modifier.weight(1f),
                            )
                            HelpIconButton(OptionHelp(
                                key = "LongitudinalPersonality",
                                title = "Longitudinal Personality",
                                technical = "Sets LongitudinalPersonality (2 Relaxed, 1 Standard, 0 Aggressive) controlling following distance and acceleration response.",
                                beforeOff = "Standard (1): balanced gap and acceleration.",
                                afterOn = "Relaxed (2): larger following gap, gentler accel; Aggressive (0): closer gap, quicker accel.",
                            )) { helpDialog = it }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(2 to "Relaxed", 1 to "Standard", 0 to "Aggressive").forEach { (valInt, label) ->
                                val selected = dev.longitudinalPersonality == valInt
                                if (selected) {
                                    Button(
                                        onClick = { repo.saveConfig(mapOf("LongitudinalPersonality" to valInt.toString())) },
                                        enabled = isConnected,
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                } else {
                                    OutlinedButton(
                                        onClick = { repo.saveConfig(mapOf("LongitudinalPersonality" to valInt.toString())) },
                                        enabled = isConnected,
                                        modifier = Modifier.weight(1f),
                                    ) { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
                                }
                            }
                        }
                    }

                    // Phase 2: InitialCruiseSpeedKph stepper (capability-gated)
                    if (dev.supportsInitialCruiseSpeedKph) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = "Initial Cruise Speed: ${dev.initialCruiseSpeedKph} km/h",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFF3F4F6),
                                )
                                HelpIconButton(OptionHelp(
                                    key = "InitialCruiseSpeedKph",
                                    title = "Initial Cruise Speed",
                                    technical = "Sets InitialCruiseSpeedKph (20-130 km/h, 5 km/h steps) used as the starting cruise set speed before the driver adjusts it.",
                                    beforeOff = "40 km/h default: conservative starting set speed.",
                                    afterOn = "Custom value: cruise engages at this speed right after resume/engage (clamped to car limits).",
                                )) { helpDialog = it }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val next = (dev.initialCruiseSpeedKph - 5).coerceIn(20, 130)
                                        repo.saveConfig(mapOf("InitialCruiseSpeedKph" to next.toString()))
                                    },
                                    enabled = isConnected && dev.initialCruiseSpeedKph > 20,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) { Text("-5") }
                                OutlinedButton(
                                    onClick = {
                                        val next = (dev.initialCruiseSpeedKph + 5).coerceIn(20, 130)
                                        repo.saveConfig(mapOf("InitialCruiseSpeedKph" to next.toString()))
                                    },
                                    enabled = isConnected && dev.initialCruiseSpeedKph < 130,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) { Text("+5") }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = apnInput,
                            onValueChange = { apnInput = it },
                            label = { Text("GSM / Cellular APN") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        HelpIconButton(gsmApnHelp) { helpDialog = it }
                    }
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = {
                        if (apnInput.isNotBlank()) {
                            repo.saveConfig(mapOf("GsmApn" to apnInput.trim()))
                        }
                    }, enabled = isConnected) { Text("Save APN") }

                    if (dev.carNames.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = carSearch,
                            onValueChange = { carSearch = it },
                            label = { Text("Filter Car Model (${dev.carNames.size} supported)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val filtered = dev.carNames.filter {
                            carSearch.isBlank() || it.contains(carSearch, ignoreCase = true)
                        }.take(12)
                        filtered.forEach { car ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { repo.saveConfig(mapOf("CarName" to car)) }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(car, color = if (car == dev.carName) Color(0xFF4ADE80) else Color.White)
                                if (car == dev.carName) Text("Selected", color = Color(0xFF4ADE80))
                            }
                        }
                    }
                }
            }
            }

            // 4. Wi-Fi & Hotspot
            if (showWifiSection) {
            item {
                ExpandableSection(
                    title = "Wi-Fi & Hotspot",
                    subtitle = dev.activeWlanSsid.ifBlank { "Disconnected" },
                    expanded = query.isNotEmpty() || expandedSection == "wifi",
                    enabled = isConnected,
                    onHelp = { helpDialog = wifiHotspotHelp },
                    onToggle = { expandedSection = if (expandedSection == "wifi") "" else "wifi" },
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { repo.scanWifi() }) { Text("Scan Wi-Fi") }
                        OutlinedButton(onClick = { repo.setHotspot(!dev.hotspotEnabled) }) {
                            Text(if (dev.hotspotEnabled) "Disable Hotspot" else "Enable Hotspot")
                        }
                    }
                    if (dev.hotspotEnabled && dev.hotspotIp.isNotBlank()) {
                        Text("Hotspot IP: ${dev.hotspotIp}", style = MaterialTheme.typography.bodySmall)
                    }
                    dev.wifiList.forEach { net ->
                        val ssid = (net["ssid"] as? String).orEmpty()
                        if (ssid.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(ssid, modifier = Modifier.weight(1f))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TextButton(onClick = {
                                        wifiPassword = ""
                                        wifiDialogSsid = ssid
                                    }) { Text("Connect") }
                                    TextButton(onClick = { repo.forgetWifi(ssid) }) { Text("Forget") }
                                }
                            }
                            HorizontalDivider(color = Color(0xFF262C3A))
                        }
                    }
                }
            }
            }

            // 5. SSH & GitHub Keys
            if (showSshSection) {
            item {
                ExpandableSection(
                    title = "SSH & GitHub Keys",
                    subtitle = "SSH: ${if (dev.toggles["SshEnabled"] == true) "On" else "Off"} • ${dev.githubUsername.ifBlank { "No GitHub user" }}",
                    expanded = query.isNotEmpty() || expandedSection == "ssh",
                    enabled = isConnected,
                    onHelp = { helpDialog = githubSshHelp },
                    onToggle = { expandedSection = if (expandedSection == "ssh") "" else "ssh" },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(onClick = {}, onLongClick = { helpDialog = sshHelp }),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("SSH Enabled")
                            IconButton(onClick = { helpDialog = sshHelp }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Info, contentDescription = "SSH Info", tint = Color(0xFF9CA3AF), modifier = Modifier.size(16.dp))
                            }
                        }
                        Switch(
                            checked = dev.toggles["SshEnabled"] ?: false,
                            enabled = isConnected,
                            onCheckedChange = { repo.setToggle("SshEnabled", it) },
                        )
                    }
                    OutlinedTextField(
                        value = githubUserInput,
                        onValueChange = { githubUserInput = it },
                        label = { Text("GitHub Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = githubKeyInput,
                        onValueChange = { githubKeyInput = it },
                        label = { Text("SSH Public Key (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = { repo.setGithubSsh(githubUserInput.trim(), githubKeyInput.trim()) },
                        enabled = githubUserInput.isNotBlank(),
                    ) { Text("Save GitHub SSH") }
                }
            }
            }

            // 6. System & Maintenance
            if (showSystemSection) {
            item {
                ExpandableSection(
                    title = "System & Maintenance",
                    expanded = query.isNotEmpty() || expandedSection == "system",
                    enabled = isConnected,
                    onHelp = { helpDialog = systemHelp },
                    onToggle = { expandedSection = if (expandedSection == "system") "" else "system" },
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { repo.setNavLocationSource("phone") }) { Text("Use Phone GPS") }
                        // recovery path if the phone app died while it owned the nav source
                        OutlinedButton(onClick = { repo.setNavLocationSource("device") }) { Text("Use KA2 GPS") }
                        HelpIconButton(navSourceHelp) { helpDialog = it }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = { repo.remoteSupport() }) { Text("Remote Support") }
                        HelpIconButton(remoteSupportHelp) { helpDialog = it }
                    }
                    Spacer(Modifier.height(8.dp))
                    val termsDone = dev.termsAccepted == true && dev.trainingCompleted == true
                    Text(
                        text = when {
                            termsDone -> "KA2 onboarding: Terms & Training accepted ✓"
                            dev.termsAccepted == null -> "KA2 onboarding: state unknown (this KA2 firmware does not report it)"
                            else -> "KA2 onboarding: not accepted — KA2 shows its Terms & Training screen on boot"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (termsDone) Color(0xFF4ADE80) else Color(0xFF93C5FD),
                    )
                    if (!termsDone) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { termsConfirm = true }, enabled = isConnected) {
                                Text("Accept Terms / Training")
                            }
                        }
                        if (termsSent) {
                            Text(
                                if (dev.termsAccepted == false) "Sent to KA2 — waiting for KA2 to confirm…"
                                else "Sent to KA2 — this firmware version does not confirm it back",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFBBF24),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    // Phase 1 readouts: lastNavPosition & collapsible navControl debug strip
                    val pos = dev.lastNavPosition
                    Text(
                        text = if (pos != null) {
                            "KA2 GPS: %.5f, %.5f".format(pos.latitude, pos.longitude) +
                                (pos.accuracyM?.let { " (±%.0fm)".format(it) }.orEmpty()) +
                                (pos.bearingDeg?.let { " • %.0f°".format(it) }.orEmpty())
                        } else {
                            "KA2 GPS: waiting for fix"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF93C5FD),
                    )
                    Spacer(Modifier.height(6.dp))
                    TextButton(
                        onClick = { navControlExpanded = !navControlExpanded },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(if (navControlExpanded) "▾ Hide navControl Debug Strip" else "▸ Show navControl Debug Strip")
                    }
                    AnimatedVisibility(visible = navControlExpanded) {
                        val nc = dev.navControl
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFF0B1320),
                        ) {
                            if (nc == null) {
                                Text(
                                    text = "Active during navigation (no navControl frame yet).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF9CA3AF),
                                    modifier = Modifier.padding(8.dp),
                                )
                            } else {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        "Torque cmd=${nc.steerTorqueCmd ?: "-"} applied=${nc.steerTorqueApplied ?: "-"} Δ=${nc.steerTorqueDelta ?: "-"}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Text(
                                        "Angle° cmd=${nc.steeringAngleCmdDeg ?: "-"} applied=${nc.steeringAngleAppliedDeg ?: "-"} Δ=${nc.steeringAngleDeltaDeg ?: "-"}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Text(
                                        "Accel cmd=${nc.accelCmdMps2 ?: "-"} target=${nc.accelTargetMps2 ?: "-"} m/s²",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Text(
                                        "State=${nc.longControlState.ifBlank { "-" }} • shouldStop=${nc.shouldStop} • overrides=${nc.overrides.ifBlank { "none" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF93C5FD),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            confirmAction = "Reset steering/camera calibration?" to { repo.resetCalibration() }
                        }) { Text("Reset Calib") }
                        OutlinedButton(
                            onClick = {
                                confirmAction = "Format SD card? All driving videos will be erased." to { repo.formatSd() }
                            },
                            enabled = dev.isOffroad,
                        ) { Text("Format SD") }
                        Button(onClick = {
                            confirmAction = "Reboot KA2 now?" to {
                                repo.reboot()
                                rebootSawDisconnect = false
                                showRebootDialog = true
                            }
                        }, enabled = isConnected) { Text("Reboot") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                confirmAction = "Clear engine / ADAS error codes (DTC)?" to { repo.clearDtc() }
                            },
                            enabled = isConnected && !dev.isOffroad && dev.standstill,
                        ) { Text("Clear Car Error Codes (DTC)") }
                        HelpIconButton(dtcHelp) { helpDialog = it }
                    }
                    if (dev.isOffroad || !dev.standstill) {
                        Text(
                            "Turn on the vehicle ignition and keep it parked to clear error codes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFCA5A5),
                        )
                    }
                    if (dev.dtcResetError.isNotBlank()) {
                        Text(dev.dtcResetError, color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall)
                    }
                    if (dev.supportTunnelOutput.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Support Output: ${dev.supportTunnelOutput}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF93C5FD))
                    }
                }
            }
            }
        }

        item {
            BackupRestoreSection()
        }

        item {
            AboutSection()
        }
    }

    wifiDialogSsid?.let { ssid ->
        AlertDialog(
            onDismissRequest = { wifiDialogSsid = null },
            title = { Text("Connect to $ssid") },
            text = {
                OutlinedTextField(
                    value = wifiPassword,
                    onValueChange = { wifiPassword = it },
                    label = { Text("Wi-Fi Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
            },
            confirmButton = {
                Button(onClick = {
                    repo.connectWifi(ssid, wifiPassword)
                    wifiDialogSsid = null
                }) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = { wifiDialogSsid = null }) { Text("Cancel") }
            },
        )
    }

    confirmAction?.let { (message, action) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text("Confirm Action") },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = {
                    action()
                    confirmAction = null
                }) { Text("Confirm") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) { Text("Cancel") }
            },
        )
    }

    safetyDialog?.let { (branch, res) ->
        AlertDialog(
            onDismissRequest = { safetyDialog = null },
            title = { Text("Anti-Brick Safety Check: $branch") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("AGNOS Target: ${res.agnosVersion ?: "unknown"} (KA2: ${dev.osVersion.ifBlank { "?" }})")
                    Text("Prebuilt marker: ${if (res.hasPrebuilt) "Present (fast update)" else "Missing (on-device compile required)"}")
                    res.blockers.forEach { b ->
                        Text("BLOCKED: $b", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
                    }
                    res.warnings.forEach { w ->
                        Text("WARNING: $w", color = Color(0xFFFDE68A))
                    }
                    if (res.passed && res.warnings.isEmpty()) {
                        Text("All safety checks passed. Keep USB-C power connected during update.", color = Color(0xFF4ADE80))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        repo.changeTargetBranch(branch)
                        safetyDialog = null
                    },
                    enabled = res.passed,
                ) { Text("Switch to $branch") }
            },
            dismissButton = {
                TextButton(onClick = { safetyDialog = null }) { Text("Cancel") }
            },
        )
    }
    if (termsConfirm) {
        AlertDialog(
            onDismissRequest = { termsConfirm = false },
            title = { Text("Accept Terms / Training on KA2?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "This sends one instruction to YOUR KA2 that marks its two onboarding steps as done, exactly as if you had tapped through them on the KA2 screen:",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("• Terms & Conditions — the upstream openpilot agreement KA2 displays (https://comma.ai/terms).", style = MaterialTheme.typography.bodySmall)
                    Text("• Training Guide — the driver-monitoring tutorial, attention notice and record-front notice.", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Afterwards KA2 boots straight to its normal screen instead of the onboarding overlay. Nothing is sent to Kommu, comma or any server — the setting stays on the device, and you can still re-read the terms on KA2 or at https://comma.ai/terms.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9CA3AF),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    repo.acceptTerms()
                    termsConfirm = false
                    termsSent = true
                }) { Text("Agree on KA2") }
            },
            dismissButton = {
                TextButton(onClick = { termsConfirm = false }) { Text("Cancel") }
            },
        )
    }
    helpDialog?.let { h ->
        AlertDialog(
            onDismissRequest = { helpDialog = null },
            title = {
                Column {
                    Text(h.title, fontWeight = FontWeight.Bold)
                    Text(h.key, style = MaterialTheme.typography.labelSmall, color = Color(0xFF93C5FD))
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Technical:", fontWeight = FontWeight.SemiBold, color = Color(0xFF93C5FD))
                    Text(h.technical, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(color = Color(0xFF262C3A))
                    Text("In Plain Words (Before vs. After):", fontWeight = FontWeight.SemiBold, color = Color(0xFF4ADE80))
                    Text("• ${h.beforeOff}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFFCA5A5))
                    Text("• ${h.afterOn}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFA7F3D0))
                }
            },
            confirmButton = {
                TextButton(onClick = { helpDialog = null }) { Text("Got it") }
            },
        )
    }

    if (showRebootDialog) {
        AlertDialog(
            onDismissRequest = { showRebootDialog = false },
            title = { Text("KA2 Rebooting & Auto-Reconnecting") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = when (bleStatus) {
                            BleConnectionStatus.CONNECTED -> "Connected to KA2!"
                            BleConnectionStatus.CONNECTING -> "Searching & reconnecting to KA2..."
                            else -> "KA2 is rebooting. App will auto-reconnect every 5s..."
                        },
                        fontWeight = FontWeight.SemiBold,
                        color = if (bleStatus == BleConnectionStatus.CONNECTED) Color(0xFF4ADE80) else Color(0xFFFDE68A),
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Text("KA2 Status LED Guide:", fontWeight = FontWeight.Bold)
                    Text("• YELLOW (solid): Booting / services starting up", color = Color(0xFFFDE68A), style = MaterialTheme.typography.bodySmall)
                    Text("• BLUE (solid): Boot finished — Ready / Standby", color = Color(0xFF93C5FD), style = MaterialTheme.typography.bodySmall)
                    Text("• GREEN (solid): Engaged / Active driving", color = Color(0xFF4ADE80), style = MaterialTheme.typography.bodySmall)
                    Text("• RED (solid/blink): Critical fault or boot/hardware error", color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showRebootDialog = false }) { Text("Hide") }
            },
        )
    }
}

@Composable
private fun HelpIconButton(help: OptionHelp, onShow: (OptionHelp) -> Unit) {
    IconButton(onClick = { onShow(help) }, modifier = Modifier.size(32.dp)) {
        Icon(
            Icons.Default.Info,
            contentDescription = "Info for ${help.title}",
            tint = Color(0xFF9CA3AF),
            modifier = Modifier.size(16.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ExpandableSection(
    title: String,
    subtitle: String = "",
    expanded: Boolean,
    enabled: Boolean = true,
    onHelp: (() -> Unit)? = null,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        enabled = enabled,
                        onClick = { onToggle() },
                        onLongClick = { onHelp?.invoke() },
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                    }
                }
                if (onHelp != null) {
                    IconButton(onClick = onHelp, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = "Info for $title",
                            tint = Color(0xFF9CA3AF),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 10.dp), content = content)
            }
        }
    }
}
