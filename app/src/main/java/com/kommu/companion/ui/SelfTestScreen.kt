package com.kommu.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.BleConstants
import com.kommu.companion.ble.Ka2Repository
import kotlinx.coroutines.delay

private val ST_GREEN = Color(0xFF4ADE80)
private val ST_RED = Color(0xFFFCA5A5)
private val ST_AMBER = Color(0xFFFDE68A)
private val ST_GREY = Color(0xFF9CA3AF)
private val ST_BORDER = Color(0xFF262C3A)

/**
 * Guided self-test: walks the physical TOBETESTED.md sheet in plain language, runs the
 * firmware-driven checks and builds the "what to send back" report.
 */
@Composable
fun SelfTestScreen(repo: Ka2Repository) {
    val bleStatus by repo.ble.status.collectAsState()
    val dev by repo.deviceState.collectAsState()
    val drive by repo.driveState.collectAsState()
    val context = LocalContext.current
    val store = remember { SelfTestStore(context) }
    val isConnected = bleStatus == BleConnectionStatus.CONNECTED

    var results by remember { mutableStateOf((1..6).associate { "t$it" to store.result("t$it") }) }
    fun setResult(id: String, r: SelfTestResult) {
        results = results + (id to r)
        store.save(id, r)
    }
    var t6Checked by remember { mutableStateOf(store.t6Checked()) }
    var copied by remember { mutableStateOf(false) }

    // 1 Hz freshness ticker so the snapshot card visibly refreshes while on this tab.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var diagAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dev.diag) { diagAt = System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }

    // T1 pedal watch (needs the visualisation stream for controlsAllowed/pedal state)
    var t1Running by remember { mutableStateOf(false) }
    var t1Remaining by remember { mutableIntStateOf(0) }
    var t1Phase by remember { mutableStateOf("") }
    var t1Log by remember { mutableStateOf(listOf<String>()) }
    var t1NoDiag by remember { mutableStateOf(false) }

    LaunchedEffect(t1Running) {
        if (!t1Running) return@LaunchedEffect
        repo.selectChannel(BleConstants.CHANNEL_VISUALISATION)
        val startedAt = System.currentTimeMillis()
        var brakeBlocked = false
        var brakeReleased = false
        var gasBlocked = false
        var gasReleased = false
        var sawFrame = false
        var faultsSeen = false
        val seq = mutableListOf<String>()
        var lastLine = ""
        try {
            while (true) {
                val elapsed = (System.currentTimeMillis() - startedAt) / 1000.0
                if (elapsed >= 15.0) break
                t1Remaining = (15.0 - elapsed).toInt() + 1
                val phase = when {
                    elapsed < 2.0 -> "Release all pedals"
                    elapsed < 5.0 -> "Press & hold BRAKE"
                    elapsed < 7.0 -> "Release BRAKE"
                    elapsed < 10.0 -> "Press & hold ACCELERATOR"
                    elapsed < 12.0 -> "Release ACCELERATOR"
                    else -> "Hold still — finishing"
                }
                t1Phase = phase
                val d = repo.driveState.value
                val ca = d.controlsAllowed
                if (ca != null) {
                    sawFrame = true
                    if ((d.pandaFaults ?: 0) > 0 || (d.safetyTxBlocked ?: 0) > 0) faultsSeen = true
                    val line = "$phase: controls_allowed=$ca brake=${d.brakePressed} gas=${d.gasPressed}"
                    if (line != lastLine) {
                        lastLine = line
                        seq.add("%.1fs %s".format(elapsed, line))
                        t1Log = seq.toList()
                    }
                    when {
                        elapsed in 2.0..5.0 && d.brakePressed && !ca -> brakeBlocked = true
                        elapsed in 5.0..7.0 && ca -> brakeReleased = true
                        elapsed in 7.0..10.0 && d.gasPressed && !ca -> gasBlocked = true
                        elapsed in 10.0..12.0 && ca -> gasReleased = true
                    }
                }
                delay(120)
            }
        } finally {
            repo.selectChannel(BleConstants.CHANNEL_SETTINGS)
            t1Running = false
            t1Remaining = 0
            t1Phase = ""
        }
        t1NoDiag = !sawFrame
        val verdict = when {
            !sawFrame -> null
            brakeBlocked && brakeReleased && gasBlocked && gasReleased && !faultsSeen -> "PASS"
            else -> "FAIL"
        }
        if (verdict != null) {
            setResult("t1", (results["t1"] ?: SelfTestResult()).copy(status = verdict))
        }
    }

    // T3 speed-limit watch (frame keys only arrive on the visualisation stream)
    var t3Running by remember { mutableStateOf(false) }
    var t3Remaining by remember { mutableIntStateOf(0) }
    var t3Live by remember { mutableStateOf("") }
    var t3Summary by remember { mutableStateOf("") }

    LaunchedEffect(t3Running) {
        if (!t3Running) return@LaunchedEffect
        repo.selectChannel(BleConstants.CHANNEL_VISUALISATION)
        val startedAt = System.currentTimeMillis()
        var sawLimit = false
        var sawCapActive = false
        var sawCapCleared = false
        try {
            while (true) {
                val elapsed = (System.currentTimeMillis() - startedAt) / 1000.0
                if (elapsed >= 12.0) break
                t3Remaining = (12.0 - elapsed).toInt() + 1
                val d = repo.driveState.value
                val limit = d.speedLimitKph
                val cap = d.appliedCapKph
                if (limit != null) sawLimit = true
                if (cap != null && d.speedLimitActive) sawCapActive = true
                if (limit != null && cap == null && sawCapActive) sawCapCleared = true
                t3Live = "LIMIT ${limit ?: "--"} · CAP ${cap ?: "--"} · active=${d.speedLimitActive}"
                t3Summary = "limit seen=$sawLimit · cap active=$sawCapActive · cap cleared=$sawCapCleared"
                delay(200)
            }
        } finally {
            repo.selectChannel(BleConstants.CHANNEL_SETTINGS)
            t3Running = false
            t3Remaining = 0
        }
        if (sawLimit && sawCapActive && sawCapCleared) {
            setResult("t3", (results["t3"] ?: SelfTestResult()).copy(status = "PASS"))
        }
    }

    var t4Detail by remember { mutableStateOf("") }

    val report = buildSelfTestReport(
        diag = dev.diag,
        results = results,
        t5Output = dev.stopAnalysisResult,
        t6CheckedCount = t6Checked.size,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // --- Device snapshot ---
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Device snapshot",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (isConnected) {
                                val age = if (diagAt > 0) ((nowMs - diagAt) / 1000).coerceAtLeast(0) else 0
                                "live · ${age}s ago"
                            } else {
                                "disconnected"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isConnected) ST_GREEN else ST_GREY,
                        )
                    }
                    val diag = dev.diag
                    if (diag == null) {
                        Text(
                            text = "Diagnostics need KA2 firmware with diag support (≥ d1c6b2409). " +
                                "Tests 2, 3 and 6 still work; the rest stay manual.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ST_AMBER,
                        )
                    } else {
                        val lines = buildList {
                            add("Firmware: ${diag.commit.ifBlank { "?" }} · dirty=${diag.dirty}")
                            add(
                                "Panda: ${diag.pandaFw.ifBlank { "?" }} · faults ${diag.pandaFaults ?: "?"}" +
                                    " · fault_status ${diag.pandaFaultStatus.ifBlank { "?" }}"
                            )
                            add(
                                "Safety: mode ${diag.safetyMode.ifBlank { "?" }}" +
                                    " · tx_blocked ${diag.txBlocked ?: "?"}" +
                                    " · controls_allowed ${diag.controlsAllowed ?: "?"}" +
                                    " · hb_lost ${diag.heartbeatLost ?: "?"}"
                            )
                            add(
                                "Model: ${diag.modelBackend.ifBlank { "?" }}" +
                                    " · models loaded in ${"%.1f".format(diag.modelLoadSeconds)}s"
                            )
                            if (diag.modelSha.isNotBlank()) add("SHA-256: ${diag.modelSha.take(16)}…")
                            if (diag.latestRoute.isNotBlank()) add("Latest route: ${diag.latestRoute}")
                        }
                        lines.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD1D5DB))
                        }
                    }
                    Text(
                        text = "Live: controls_allowed=${drive.controlsAllowed ?: "--"} · faults=${drive.pandaFaults ?: "--"}" +
                            " · gas=${drive.gasPressed} · brake=${drive.brakePressed}" +
                            " · LIMIT ${drive.speedLimitKph ?: "--"} · CAP ${drive.appliedCapKph ?: "--"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ST_GREY,
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            store.reset()
                            results = (1..6).associate { "t$it" to SelfTestResult() }
                            t6Checked = emptySet()
                            t1Log = emptyList()
                            t4Detail = ""
                            t3Live = ""
                            t3Summary = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Reset all test results") }
                }
            }
        }

        // --- Test 1: pedals block commands ---
        item {
            TestCard(
                title = "1 · Pedals block commands (stationary)",
                what = "With ignition ON and the car parked, pressing a pedal must make the safety board revoke " +
                    "controls_allowed, and releasing it must restore. Needs the car's CAN bus awake (ignition ON).",
                precondition = "Car parked · ignition ON · openpilot not engaged",
                result = results["t1"] ?: SelfTestResult(),
                onResult = { setResult("t1", it) },
            ) {
                if (t1Running) {
                    Text(
                        text = "${t1Remaining}s — $t1Phase",
                        style = MaterialTheme.typography.titleSmall,
                        color = ST_AMBER,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Button(
                    onClick = {
                        t1NoDiag = false
                        t1Log = emptyList()
                        t1Running = true
                    },
                    enabled = isConnected && !t1Running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (t1Running) "Watching pedals…" else "Start 15 s pedal watch") }
                if (t1NoDiag) {
                    Text(
                        text = "No live controls_allowed in the frames — update KA2 firmware to run this test.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ST_AMBER,
                    )
                }
                if (t1Log.isNotEmpty()) {
                    Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            t1Log.forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFD1D5DB),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "Auto-verdict fills PASS when controls_allowed drops on brake, returns, drops on accelerator, " +
                        "returns, with 0 faults and 0 tx_blocked.",
                    style = MaterialTheme.typography.labelSmall,
                    color = ST_GREY,
                )
            }
        }

        // --- Test 2: MADS ---
        item {
            TestCard(
                title = "2 · Keep steering while braking (MADS)",
                what = "Engage openpilot, press the brake for ~2 s, release. Steering must keep centring the lane while " +
                    "braking, and speed control must resume on release. Leave it OFF unless you are happy.",
                precondition = "Stationary first, then empty parking lot",
                result = results["t2"] ?: SelfTestResult(),
                onResult = { setResult("t2", it) },
            ) {
                if (dev.supportsMadsEnabled) {
                    Text(
                        text = "MadsEnabled is currently ${if (dev.madsEnabled) "ON" else "OFF"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (dev.madsEnabled) ST_AMBER else ST_GREEN,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { repo.saveConfig(mapOf("MadsEnabled" to "1")) },
                            enabled = isConnected && !dev.madsEnabled,
                            modifier = Modifier.weight(1f),
                        ) { Text("Turn MADS on", maxLines = 1) }
                        OutlinedButton(
                            onClick = { repo.saveConfig(mapOf("MadsEnabled" to "0")) },
                            enabled = isConnected && dev.madsEnabled,
                            modifier = Modifier.weight(1f),
                        ) { Text("Turn it back off", maxLines = 1) }
                    }
                    Text(
                        text = "Live: state=${drive.state.ifBlank { "--" }} · engaged=${drive.enabled} · brake=${drive.brakePressed}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ST_GREY,
                    )
                    Text(
                        text = "Reminder: turn MADS back OFF after the test unless you decided to keep it.",
                        style = MaterialTheme.typography.labelSmall,
                        color = ST_AMBER,
                    )
                } else {
                    Text(
                        text = "Needs KA2 firmware ≥ 5eb113878 (MadsEnabled). Update firmware to enable the toggle here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ST_AMBER,
                    )
                }
            }
        }

        // --- Test 3: speed limit / applied cap ---
        item {
            TestCard(
                title = "3 · Speed limit + applied cap",
                what = "Drive on a tagged road with set speed above the posted limit: the cap should appear; drop the set " +
                    "speed below the limit and the cap clears while the limit stays. Ceiling-only — the cluster never changes.",
                precondition = "Tagged road · openpilot engaged (or parked with OSM match)",
                result = results["t3"] ?: SelfTestResult(),
                onResult = { setResult("t3", it) },
            ) {
                if (t3Running) {
                    Text(
                        text = "${t3Remaining}s — watching frames",
                        style = MaterialTheme.typography.titleSmall,
                        color = ST_AMBER,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (t3Live.isNotBlank()) {
                    Text(t3Live, style = MaterialTheme.typography.labelSmall, color = Color(0xFFD1D5DB))
                }
                if (t3Summary.isNotBlank()) {
                    Text(t3Summary, style = MaterialTheme.typography.labelSmall, color = ST_GREY)
                }
                Button(
                    onClick = { t3Running = true },
                    enabled = isConnected && !t3Running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (t3Running) "Watching frames…" else "Watch live frames 12 s") }
                Text(
                    text = "Auto-verdict fills PASS when a limit is seen, the cap is active, then the cap clears " +
                        "while the limit stays. Needs firmware ≥ 84c8e8d59.",
                    style = MaterialTheme.typography.labelSmall,
                    color = ST_GREY,
                )
            }
        }

        // --- Test 4: model startup ---
        item {
            TestCard(
                title = "4 · Model start-up log",
                what = "After a drive, the driving model should be running on the RKNN backend with the known SHA-256 — " +
                    "a tinygrad fallback means the NPU path failed and the model runs slowly.",
                precondition = "First onroad after boot",
                result = results["t4"] ?: SelfTestResult(),
                onResult = { setResult("t4", it) },
            ) {
                Button(
                    onClick = {
                        val diag = dev.diag
                        if (diag == null) {
                            t4Detail = "Needs KA2 firmware with diag support (≥ d1c6b2409)."
                        } else {
                            val backend = diag.modelBackend.ifBlank { "?" }
                            val sha = diag.modelSha.ifBlank { "?" }
                            t4Detail = buildString {
                                appendLine("using ${backend.uppercase()} driving backend sha256=$sha")
                                appendLine("KA2 driving backend=$backend sha256=$sha")
                                append("models loaded in ${"%.1f".format(diag.modelLoadSeconds)}s")
                            }
                            val pass = backend == "rknn" && sha.startsWith("e075747c")
                            setResult("t4", (results["t4"] ?: SelfTestResult()).copy(status = if (pass) "PASS" else "FAIL"))
                        }
                    },
                    enabled = isConnected,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Check model backend") }
                if (t4Detail.isNotBlank()) {
                    Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = t4Detail,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFD1D5DB),
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                Text(
                    text = "PASS requires backend rknn and a SHA-256 starting e075747c; tinygrad_fallback is FAIL.",
                    style = MaterialTheme.typography.labelSmall,
                    color = ST_GREY,
                )
            }
        }

        // --- Test 5: stop data ---
        item {
            TestCard(
                title = "5 · Stop analysis (last drive)",
                what = "Reads the newest route's logs for engaged stops and plan sources. Note whether the car stopped " +
                    "short, late or not at all and roughly when.",
                precondition = "After a normal drive",
                result = results["t5"] ?: SelfTestResult(),
                notesLabel = "Driver impression (red light / stop sign / stopped traffic)",
                onResult = { setResult("t5", it) },
            ) {
                Button(
                    onClick = { repo.runStopAnalysis() },
                    enabled = isConnected && dev.diag != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Run stop analysis for last drive") }
                if (dev.diag == null) {
                    Text(
                        text = "Needs KA2 firmware with diag support (≥ d1c6b2409).",
                        style = MaterialTheme.typography.bodySmall,
                        color = ST_AMBER,
                    )
                }
                if (dev.stopAnalysisResult.isNotBlank()) {
                    Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = dev.stopAnalysisResult,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFD1D5DB),
                            modifier = Modifier
                                .padding(8.dp)
                                .heightIn(max = 240.dp),
                        )
                    }
                }
            }
        }

        // --- Test 6: regression checklist ---
        item {
            TestCard(
                title = "6 · Regression sanity",
                what = "Confirm the features from the previous deployment still work while you do the Test 5 drive.",
                result = results["t6"] ?: SelfTestResult(),
                notesLabel = "Which items, notes",
                onResult = { setResult("t6", it) },
            ) {
                val items = listOf(
                    "Green-light / lead-departing chimes sound at a stop",
                    "Sharp-curve chime fires on a bend",
                    "OSM speed-limit cap holds below limit + offset",
                    "Lane-change blinker + steering normal, no \"invalid LKAS\"",
                    "Companion app connects over BLE, toggles save",
                    "No faults: free space > 1.5 GB, no crash files, 0 tracebacks",
                )
                items.forEachIndexed { idx, label ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = idx in t6Checked,
                            onCheckedChange = { checked ->
                                val next = if (checked) t6Checked + idx else t6Checked - idx
                                t6Checked = next
                                store.saveT6Checked(next)
                            },
                        )
                        Text(label, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD1D5DB))
                    }
                }
                Text(
                    text = "${t6Checked.size}/6 checked",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (t6Checked.size == items.size) ST_GREEN else ST_GREY,
                )
            }
        }

        // --- Report ---
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Report",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = report,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFFD1D5DB),
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("KA2 self-test report", report))
                                copied = true
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(if (copied) "Copied ✓" else "Copy report", maxLines = 1) }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, report)
                                }
                                context.startActivity(Intent.createChooser(intent, "Share self-test report"))
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Share", maxLines = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TestCard(
    title: String,
    what: String,
    result: SelfTestResult,
    onResult: (SelfTestResult) -> Unit,
    precondition: String? = null,
    notesLabel: String = "Notes",
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(text = what, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD1D5DB))
            if (precondition != null) {
                Surface(
                    color = Color(0xFF1F2937),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, ST_BORDER),
                ) {
                    Text(
                        text = precondition,
                        style = MaterialTheme.typography.labelSmall,
                        color = ST_AMBER,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            content()
            PassFailRow(status = result.status, onStatus = { onResult(result.copy(status = it)) })
            OutlinedTextField(
                value = result.notes,
                onValueChange = { onResult(result.copy(notes = it)) },
                label = { Text(notesLabel, style = MaterialTheme.typography.labelSmall) },
                textStyle = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PassFailRow(status: String, onStatus: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        val pass = status == "PASS"
        val fail = status == "FAIL"
        if (pass) {
            Button(
                onClick = { onStatus("PASS") },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D)),
                modifier = Modifier.weight(1f),
            ) { Text("PASS") }
        } else {
            OutlinedButton(onClick = { onStatus("PASS") }, modifier = Modifier.weight(1f)) { Text("PASS") }
        }
        if (fail) {
            Button(
                onClick = { onStatus("FAIL") },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF991B1B)),
                modifier = Modifier.weight(1f),
            ) { Text("FAIL") }
        } else {
            OutlinedButton(onClick = { onStatus("FAIL") }, modifier = Modifier.weight(1f)) { Text("FAIL") }
        }
    }
}
