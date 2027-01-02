package com.kommu.companion.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kommu.companion.backup.AppBackupManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent KA2 param keys covered by Phase 2 & Phase 6 backup/restore metadata.
 */
val KA2_PERSISTENT_BACKUP_KEYS = listOf(
    "FeaturesPackage",
    "LongitudinalPersonality",
    "InitialCruiseSpeedKph",
    "DisengageOnAccelerator",
    "AlwaysOnDM",
    "AlwaysOnDMLock",
    "RecordAudio",
    "ShowDebugInfo",
    "NavigationEnabled",
    "CurveSpeedControllerEnabled",
    "CurveSpeedMaxLatAccel",
    "GreenLightAlert",
    "LeadDepartingAlert",
    "SharpCurveAlert",
    "SpeedLimitControllerEnabled",
    "SpeedLimitOffsetKph",
    "StopSignStopsEnabled",
    "MadsEnabled",
    "HighwaySmoothingLevel",
    "LongJerkPct",
    "LongFollowTimeS",
    "LateralController",
    "UseActionHeadCurvature",
    "LaneCenteringAssist",
)

@Composable
fun BackupRestoreSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        statusText = null
        scope.launch {
            AppBackupManager.exportToUri(context, uri)
                .onSuccess { summary ->
                    statusIsError = false
                    statusText = "Backup saved (${summary.prefsCount} settings group(s), ${summary.tripsCount} drive trip(s))."
                }
                .onFailure { err ->
                    statusIsError = true
                    statusText = "Backup failed: ${err.localizedMessage ?: "unknown error"}"
                }
            busy = false
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        statusText = null
        scope.launch {
            AppBackupManager.restoreFromUri(context, uri)
                .onSuccess { summary ->
                    statusIsError = false
                    statusText = "Restored ${summary.prefsCount} settings group(s) and ${summary.tripsCount} drive trip(s). Restart the app to reload all navigation preferences."
                }
                .onFailure { err ->
                    statusIsError = true
                    statusText = "Restore failed: ${err.localizedMessage ?: "invalid backup file"}"
                }
            busy = false
        }
    }

    ExpandableSection(
        title = "Backup & Restore",
        subtitle = "Export or import app data (works between debug & release)",
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Exports your paired KA2 address, navigation preferences, saved Home/Work/Favourites/Recents, local drive logs, and persistent KA2 tuning keys (${KA2_PERSISTENT_BACKUP_KEYS.joinToString(", ")}) into a portable JSON file.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFD1D5DB),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        exportLauncher.launch("kommu-companion-backup-$stamp.json")
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Backup Data", maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        restoreLauncher.launch(arrayOf("application/json", "text/*"))
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Restore Data", maxLines = 1)
                }
            }
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            statusText?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusIsError) Color(0xFFFCA5A5) else Color(0xFF4ADE80),
                )
            }
        }
    }
}
