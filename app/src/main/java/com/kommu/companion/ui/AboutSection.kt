package com.kommu.companion.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private const val APP_REPO_URL = "https://github.com/bizzkoot/kommuai-app"
private const val UPSTREAM_FW_URL = "https://github.com/kommuai/bukapilot"
private const val FORK_FW_URL = "https://github.com/bizzkoot/bukapilot"
private const val LATEST_RELEASE_API = "https://api.github.com/repos/bizzkoot/kommuai-app/releases/latest"

private val CURRENT_VERSION_NOTES = listOf(
    "BLE bridge with auto-reconnect to the last paired KA2.",
    "Free Malaysia GPS navigation (MapLibre + OpenFreeMap + Photon/Nominatim + OSRM) with EN/BM voice guidance.",
    "60fps frame-interpolated Drive HUD with live lanes, path, and lead cars.",
    "Local phone-GPS drive logs, SD card dashcam streaming, and optional BLE qlog summary sync.",
    "Automatic capability detection that works on upstream bukapilot: custom-fork-only controls are hidden or gated with hints.",
    "Portable Backup & Restore (JSON) compatible between debug and release builds, plus in-app GitHub release update check.",
)

private sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class UpToDate(val latestTag: String) : UpdateCheckState
    data class UpdateAvailable(val latestTag: String, val htmlUrl: String, val notes: String) : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

@Composable
fun AboutSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var updateState by remember { mutableStateOf<UpdateCheckState>(UpdateCheckState.Idle) }

    val (versionName, versionCode) = remember(context) {
        try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            (info.versionName ?: "0.0.0") to code
        } catch (_: Exception) {
            "0.0.0" to 0L
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    ExpandableSection(
        title = "About",
        subtitle = "Kommu Companion v$versionName (build $versionCode)",
        expanded = expanded,
        onToggle = { expanded = !expanded },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Independent open-source Android companion app for KommuAssist 2 (KA2) running bukapilot. Local-first & offline-friendly — works directly with original upstream firmware or custom forks.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFD1D5DB),
            )
            Text(
                text = "Credits to the Kommu team for their hard work on the KA2 hardware, bukapilot firmware, and official Play Store app.",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF9CA3AF),
            )

            HorizontalDivider(color = Color(0xFF262C3A))

            // Update checker
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App Version", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text("v$versionName (build $versionCode)", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
                }
                Button(
                    onClick = {
                        updateState = UpdateCheckState.Checking
                        scope.launch {
                            updateState = fetchLatestRelease(versionName)
                        }
                    },
                    enabled = updateState !is UpdateCheckState.Checking,
                ) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (updateState is UpdateCheckState.Checking) "Checking..." else "Check for Update")
                }
            }

            when (val s = updateState) {
                UpdateCheckState.Idle -> Unit
                UpdateCheckState.Checking -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                is UpdateCheckState.UpToDate -> {
                    Text(
                        text = "You're up to date (latest release: ${s.latestTag}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF4ADE80),
                    )
                }
                is UpdateCheckState.UpdateAvailable -> {
                    Surface(
                        color = Color(0xFF1E3A5F).copy(alpha = 0.55f),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Update available: ${s.latestTag}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF93C5FD),
                            )
                            if (s.notes.isNotBlank()) {
                                Text(
                                    text = s.notes.take(500),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFE5E7EB),
                                )
                            }
                            OutlinedButton(onClick = { openUrl(s.htmlUrl) }) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open Release Page")
                            }
                        }
                    }
                }
                is UpdateCheckState.Error -> {
                    Text(
                        text = s.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFCA5A5),
                    )
                }
            }

            HorizontalDivider(color = Color(0xFF262C3A))

            // Current version changelog
            Text(
                text = "What's New in v$versionName",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CURRENT_VERSION_NOTES.forEach { bullet ->
                    Text(
                        text = "• $bullet",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD1D5DB),
                    )
                }
            }

            HorizontalDivider(color = Color(0xFF262C3A))

            // Links
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { openUrl(APP_REPO_URL) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text("App Repo", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { openUrl(UPSTREAM_FW_URL) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text("Upstream FW", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { openUrl(FORK_FW_URL) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text("Fork FW", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private suspend fun fetchLatestRelease(currentVersion: String): UpdateCheckState = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()
        val req = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "kommu-companion/$currentVersion")
            .build()
        client.newCall(req).execute().use { resp ->
            when (resp.code) {
                404 -> return@withContext UpdateCheckState.Error("No GitHub release published yet.")
                !in 200..299 -> return@withContext UpdateCheckState.Error("GitHub returned HTTP ${resp.code}.")
            }
            val body = resp.body?.string().orEmpty()
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            val url = json.optString("html_url").ifBlank { "$APP_REPO_URL/releases" }
            val notes = json.optString("body").trim()
            if (tag.isBlank()) {
                return@withContext UpdateCheckState.Error("Release response missing version tag.")
            }
            if (isNewerVersion(tag, currentVersion)) {
                UpdateCheckState.UpdateAvailable(tag, url, notes)
            } else {
                UpdateCheckState.UpToDate(tag)
            }
        }
    } catch (e: Exception) {
        UpdateCheckState.Error("Could not check for updates: ${e.localizedMessage ?: "network error"}")
    }
}

private fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
    fun parseParts(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .substringBefore("-")
            .split(".")
            .map { it.toIntOrNull() ?: 0 }

    val latest = parseParts(latestTag)
    val current = parseParts(currentVersion)
    val maxLen = maxOf(latest.size, current.size)
    for (i in 0 until maxLen) {
        val l = latest.getOrElse(i) { 0 }
        val c = current.getOrElse(i) { 0 }
        if (l != c) return l > c
    }
    return false
}
