package com.kommu.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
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
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.Ka2Repository
import kotlinx.coroutines.delay

private val ST_GREEN = Color(0xFF4ADE80)
private val ST_AMBER = Color(0xFFFDE68A)
private val ST_GREY = Color(0xFF9CA3AF)

/**
 * Test tab: device snapshot (incl. model backend/RSS/drops/MADS), the per-build verification
 * checklist and the ECO/PWR drive-mode candidate watch. Press the car's ECO/PWR button while on
 * this tab; the bit that flips is the drive-mode CAN signal.
 */
@Composable
fun SelfTestScreen(repo: Ka2Repository) {
    val bleStatus by repo.ble.status.collectAsState()
    val dev by repo.deviceState.collectAsState()
    val drive by repo.driveState.collectAsState()
    val context = LocalContext.current
    val isConnected = bleStatus == BleConnectionStatus.CONNECTED

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var diagAt by remember { mutableLongStateOf(0L) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(dev.diag) { diagAt = System.currentTimeMillis() }

    // MainActivity owns the BLE channel: the Test tab stays on CHANNEL_SETTINGS and gets the
    // drive-mode candidates from the firmware's settings frame (curPage only allows one stream).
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

    // Remember every bit's last value and when it flipped.
    val cand = drive.driveModeCandidates
    val prev = remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val flippedAt = remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(cand) {
        if (cand.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            val flips = cand.filter { (k, v) -> prev.value[k]?.let { it != v } == true }.keys
            if (flips.isNotEmpty()) flippedAt.value = flippedAt.value + flips.associateWith { now }
            prev.value = cand
        }
    }

    val prefs = remember { context.getSharedPreferences("kommu_selftest", Context.MODE_PRIVATE) }
    var verifyEntries by remember { mutableStateOf(emptyMap<String, String>()) }
    val buildCommit = dev.diag?.commit.orEmpty()
    // per-build: a new firmware commit clears the recorded results
    LaunchedEffect(buildCommit) {
        if (buildCommit.isBlank()) return@LaunchedEffect
        if (prefs.getString("verify_commit", "") != buildCommit) {
            prefs.edit().clear().putString("verify_commit", buildCommit).apply()
            verifyEntries = emptyMap()
        } else {
            verifyEntries = BUILD_VERIFY_ITEMS.mapNotNull { item ->
                prefs.getString("verify_${item.id}", null)?.let { item.id to it }
            }.toMap()
        }
    }

    fun setVerify(item: VerifyItem, status: VerifyStatus, note: String) {
        val encoded = encodeVerifyEntry(status, note)
        verifyEntries = verifyEntries + (item.id to encoded)
        prefs.edit().putString("verify_${item.id}", encoded).apply()
    }

    val report = buildSelfTestReport(
        diag = dev.diag,
        candidates = cand,
        checklist = verifyEntries,
        tune = buildTuneLine(dev),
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
                            text = "Diagnostics need KA2 firmware with diag support (≥ d1c6b2409).",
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
                            if (diag.modelName.isNotBlank()) add("Model file: ${diag.modelName}")
                            if (diag.modeldRssMb > 0.0 || diag.droppedFrames > 0 || diag.frameDropPerc > 0.0) {
                                add(
                                    "modeld RSS: ${"%.1f".format(diag.modeldRssMb)} MB" +
                                        " · drops ${diag.droppedFrames} (${"%.1f".format(diag.frameDropPerc)} %)"
                                )
                            }
                            if (diag.madsState.isNotBlank() || diag.madsActive != null || diag.madsEnabled != null) {
                                add(
                                    "MADS: ${diag.madsState.ifBlank { "?" }}" +
                                        " · enabled ${diag.madsEnabled ?: "?"}" +
                                        " · active ${diag.madsActive ?: "?"}"
                                )
                            }
                            if (diag.lateralState.isNotBlank() || diag.latSaturated != null) {
                                add(
                                    "Lateral: ${diag.lateralState.ifBlank { "?" }}" +
                                        " · angleErr ${"%.2f".format(diag.angleError)}°" +
                                        " · saturated ${diag.latSaturated ?: "?"}" +
                                        " · steerPressed ${diag.steerPressed ?: "?"}" +
                                        " · authLimited ${diag.steerAuthorityLimited ?: "?"}"
                                )
                            }
                            if (diag.ltpValid != null || diag.ltpCalPerc > 0) {
                                add(
                                    "torqued: factor ${"%.2f".format(diag.ltpFactor)} (raw ${"%.2f".format(diag.ltpFactorRaw)})" +
                                        " · friction ${"%.3f".format(diag.ltpFriction)} (raw ${"%.3f".format(diag.ltpFrictionRaw)})" +
                                        " · offset ${"%.3f".format(diag.ltpOffset)}" +
                                        " · cal ${diag.ltpCalPerc}% · valid ${diag.ltpValid ?: "?"} · used ${diag.ltpUseParams ?: "?"}"
                                )
                            }
                            if (diag.latDelayStatus.isNotBlank() || diag.latDelay > 0.0) {
                                add(
                                    "lagd: delay ${"%.2f".format(diag.latDelay)} s" +
                                        " · ${diag.latDelayStatus.ifBlank { "?" }}" +
                                        " · validBlocks ${diag.latDelayBlocks}"
                                )
                            }
                            if (diag.steerRatio > 0.0) {
                                add(
                                    "paramsd: steerRatio ${"%.2f".format(diag.steerRatio)}" +
                                        " · stiffness ${"%.3f".format(diag.stiffnessFactor)}" +
                                        " · angleOffset ${"%.2f".format(diag.angleOffsetDeg)}°"
                                )
                            }
                            torquedPinWarning(diag)?.let { add("⚠ ${it}") }
                            if (diag.modelSha.isNotBlank()) add("SHA-256: ${diag.modelSha.take(16)}…")
                            if (diag.latestRoute.isNotBlank()) add("Latest route: ${diag.latestRoute}")
                        }
                        lines.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD1D5DB))
                        }
                    }
                    Text(
                        text = "Live: controls_allowed=${drive.controlsAllowed ?: "--"} · faults=${drive.pandaFaults ?: "--"}" +
                            " · gas=${drive.gasPressed} · brake=${drive.brakePressed}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ST_GREY,
                    )
                    val speedOk = drive.vEgoKph >= 64.0
                    Text(
                        text = "Tune: ${buildTuneLine(dev)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = ST_GREY,
                    )
                    Text(
                        text = "Speed: ${if (drive.vEgoKph > 0.0) "%.0f".format(drive.vEgoKph) else "--"} kph" +
                            (if (drive.vEgoKph > 0.0) (if (speedOk) " · highway gate ok (≥ 64 kph)" else " · below highway gate (64 kph)") else ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (speedOk) ST_GREEN else ST_GREY,
                    )
                    OutlinedButton(
                        onClick = { repo.runStopAnalysis() },
                        enabled = isConnected,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Run stop-event analysis", style = MaterialTheme.typography.labelMedium) }
                    if (dev.stopAnalysisResult.isNotBlank()) {
                        Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                            Text(
                                text = dev.stopAnalysisResult,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFD1D5DB),
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    }
                }
            }
        }

        // --- ECO/PWR drive-mode candidate watch ---
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "ECO / PWR drive mode candidates",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "The drive-mode CAN signal is not identified yet. With the car awake, press the " +
                            "ECO / NORMAL / POWER mode button while watching: the bit that flips is the candidate.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                    if (cand.isEmpty()) {
                        Text(
                            text = if (isConnected) "Waiting for CAN candidate bits from KA2…"
                            else "Connect to KA2 over BLE to watch the candidates.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ST_AMBER,
                        )
                    } else {
                        val nowRealtime = SystemClock.elapsedRealtime()
                        Surface(color = Color(0xFF0B101A), shape = RoundedCornerShape(8.dp)) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                cand.toSortedMap().forEach { (key, bit) ->
                                    val at = flippedAt.value[key]
                                    val age = if (at != null) nowRealtime - at else null
                                    val fresh = age != null && age < 10_000
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = key,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = Color(0xFFD1D5DB),
                                        )
                                        Text(
                                            text = (if (bit) "1" else "0") + (if (fresh) " · flipped ${age / 1000}s ago" else ""),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (fresh) ST_AMBER else ST_GREY,
                                            fontWeight = if (fresh) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = "Keys are address.byte.bit on the car bus: 520 = PCM_BUTTONS (NS1/NS2), " +
                                "427 = BUTTONS (PWR_BTN).",
                            style = MaterialTheme.typography.labelSmall,
                            color = ST_GREY,
                        )
                    }
                }
            }
        }

        // --- Build verification checklist ---
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Verify this build",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (buildCommit.isBlank()) "build unknown" else "build $buildCommit",
                            style = MaterialTheme.typography.labelSmall,
                            color = ST_GREY,
                        )
                    }
                    Text(
                        text = "Results are kept per firmware build and cleared when a new commit shows up. " +
                            "Mark PASS / FAIL, add a note, then Copy/Share the report below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                    BUILD_VERIFY_ITEMS.forEach { item ->
                        val (status, note) = decodeVerifyEntry(verifyEntries[item.id])
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFE5E7EB),
                            )
                            Text(item.hint, style = MaterialTheme.typography.labelSmall, color = ST_GREY)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = status == VerifyStatus.PASS,
                                    onClick = {
                                        setVerify(item, if (status == VerifyStatus.PASS) VerifyStatus.NONE else VerifyStatus.PASS, note)
                                    },
                                    label = { Text("PASS") },
                                )
                                FilterChip(
                                    selected = status == VerifyStatus.FAIL,
                                    onClick = {
                                        setVerify(item, if (status == VerifyStatus.FAIL) VerifyStatus.NONE else VerifyStatus.FAIL, note)
                                    },
                                    label = { Text("FAIL") },
                                )
                            }
                            OutlinedTextField(
                                value = note,
                                onValueChange = { setVerify(item, status, it) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelSmall,
                                placeholder = { Text("note (optional)", style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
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
                                    ?.setPrimaryClip(ClipData.newPlainText("KA2 test report", report))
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
                                context.startActivity(Intent.createChooser(intent, "Share test report"))
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Share", maxLines = 1) }
                    }
                }
            }
        }
    }
}
