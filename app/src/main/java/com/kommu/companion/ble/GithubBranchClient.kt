package com.kommu.companion.ble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RepoBranchInfo(
    val name: String,
    val shortSha: String,
    val commitDateIso: String,
    val commitMessage: String,
)

data class SafetyCheckResult(
    val passed: Boolean,
    val blockers: List<String>,
    val warnings: List<String>,
    val agnosVersion: String?,
    val hasPrebuilt: Boolean,
)

object GithubBranchClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun fetchBranchesSorted(ownerRepo: String): Result<List<RepoBranchInfo>> = withContext(Dispatchers.IO) {
        try {
            val cleanRepo = ownerRepo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
            val url = "https://api.github.com/repos/$cleanRepo/branches?per_page=40"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KommuCompanion/0.1")
                .build()

            val branchesJson = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("GitHub API ${resp.code}: ${resp.message}"))
                }
                JSONArray(resp.body?.string() ?: "[]")
            }

            val items = coroutineScope {
                (0 until branchesJson.length()).map { i ->
                    async {
                        val obj = branchesJson.getJSONObject(i)
                        val name = obj.getString("name")
                        val sha = obj.getJSONObject("commit").getString("sha")
                        fetchCommitMeta(cleanRepo, name, sha)
                    }
                }.awaitAll()
            }

            Result.success(items.sortedByDescending { it.commitDateIso })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchCommitMeta(cleanRepo: String, branchName: String, sha: String): RepoBranchInfo {
        return try {
            val url = "https://api.github.com/repos/$cleanRepo/commits/$sha"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KommuCompanion/0.1")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return RepoBranchInfo(branchName, sha.take(7), "", "")
                }
                val root = JSONObject(resp.body?.string() ?: "{}")
                val commit = root.optJSONObject("commit") ?: JSONObject()
                val committer = commit.optJSONObject("committer") ?: commit.optJSONObject("author") ?: JSONObject()
                val date = committer.optString("date", "")
                val msg = commit.optString("message", "").lineSequence().firstOrNull().orEmpty().take(72)
                RepoBranchInfo(branchName, sha.take(7), date, msg)
            }
        } catch (_: Exception) {
            RepoBranchInfo(branchName, sha.take(7), "", "")
        }
    }

    suspend fun runAntiBrickSafetyCheck(
        ownerRepo: String,
        branch: String,
        device: Ka2DeviceState,
    ): SafetyCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = ownerRepo.trim().removePrefix("https://github.com/").removeSuffix(".git").trim('/')
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (!device.isOffroad) {
            blockers.add("Vehicle is ON-ROAD. Updates and branch switches are blocked while driving.")
        }
        if (device.dongleId.isBlank()) {
            blockers.add("KA2 is not connected over BLE.")
        }

        val hasKa2Hardware =
            headOk("https://raw.githubusercontent.com/$cleanRepo/$branch/system/hardware/ka2/hardware.py") ||
                headOk("https://raw.githubusercontent.com/$cleanRepo/$branch/openpilot/common/hardware/ka2/hardware.py")
        val hasLaunchScript = headOk("https://raw.githubusercontent.com/$cleanRepo/$branch/launch_chffrplus.sh")
        if (!hasKa2Hardware || !hasLaunchScript) {
            blockers.add("Branch '$branch' is missing KA2 boot/hardware files (hardware.py or launch_chffrplus.sh). Refusing to prevent bricking.")
        }

        val launchEnv = fetchText("https://raw.githubusercontent.com/$cleanRepo/$branch/launch_env.sh")
        val agnosMatch = launchEnv?.let { Regex("""AGNOS_VERSION="([^"]+)"""").find(it)?.groupValues?.getOrNull(1) }
        if (agnosMatch != null && device.osVersion.isNotBlank() && agnosMatch != device.osVersion) {
            warnings.add("AGNOS version mismatch: branch expects $agnosMatch, KA2 has ${device.osVersion}. Switching may trigger an OS reflash/overlay wipe.")
        }

        val hasPrebuilt = headOk("https://raw.githubusercontent.com/$cleanRepo/$branch/prebuilt")
        if (!hasPrebuilt) {
            warnings.add("No 'prebuilt' marker on '$branch'. KA2 will compile C/C++ on-device on next boot—keep USB-C power connected.")
        }

        if (device.activeWlanSsid.isBlank()) {
            warnings.add("KA2 has no active Wi-Fi SSID. Ensure cellular/internet is working before updating.")
        }

        SafetyCheckResult(
            passed = blockers.isEmpty(),
            blockers = blockers,
            warnings = warnings,
            agnosVersion = agnosMatch,
            hasPrebuilt = hasPrebuilt,
        )
    }

    private fun headOk(url: String): Boolean {
        return try {
            val req = Request.Builder().url(url).head().header("User-Agent", "KommuCompanion/0.1").build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchText(url: String): String? {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "KommuCompanion/0.1").build()
            client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
        } catch (_: Exception) {
            null
        }
    }
}
