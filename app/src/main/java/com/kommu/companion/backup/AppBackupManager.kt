package com.kommu.companion.backup

import android.content.Context
import android.net.Uri
import com.kommu.companion.KommuCompanionApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val BACKUP_SCHEMA_VERSION = 1
private const val BACKUP_APP_ID = "com.kommu.companion"

private val BACKUP_PREFS_NAMES = listOf(
    "kommu_ble_prefs",
    "kommu_nav",
    "kommu_saved_places",
)

data class BackupSummary(
    val prefsCount: Int,
    val tripsCount: Int,
)

object AppBackupManager {

    suspend fun exportToUri(context: Context, uri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val prefsObj = JSONObject()
            var nonEmptyPrefsCount = 0

            for (name in BACKUP_PREFS_NAMES) {
                val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
                val entries = prefs.all
                val storeObj = JSONObject()
                for ((key, value) in entries) {
                    val encoded = encodePrefValue(value) ?: continue
                    storeObj.put(key, encoded)
                }
                if (storeObj.length() > 0) nonEmptyPrefsCount++
                prefsObj.put(name, storeObj)
            }

            val driveLogsFile = File(context.filesDir, "drive_logs.json")
            val driveLogsRaw = if (driveLogsFile.exists()) driveLogsFile.readText(Charsets.UTF_8) else "[]"
            val tripsCount = runCatching { JSONArray(driveLogsRaw).length() }.getOrDefault(0)

            val root = JSONObject().apply {
                put("schemaVersion", BACKUP_SCHEMA_VERSION)
                put("app", BACKUP_APP_ID)
                put("exportedAtMs", System.currentTimeMillis())
                put("sharedPrefs", prefsObj)
                put("driveLogsJson", driveLogsRaw)
            }

            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Could not open destination file for writing.")

            BackupSummary(prefsCount = nonEmptyPrefsCount, tripsCount = tripsCount)
        }
    }

    suspend fun restoreFromUri(context: Context, uri: Uri): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: error("Could not open selected backup file.")

            val root = JSONObject(raw)
            val version = root.optInt("schemaVersion", -1)
            if (version != BACKUP_SCHEMA_VERSION) {
                error("Unsupported backup format (schemaVersion=$version).")
            }

            val prefsObj = root.optJSONObject("sharedPrefs") ?: JSONObject()
            var restoredPrefsCount = 0

            for (name in BACKUP_PREFS_NAMES) {
                val storeObj = prefsObj.optJSONObject(name) ?: continue
                val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                editor.clear()
                val keys = storeObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val entryObj = storeObj.optJSONObject(key) ?: continue
                    putDecodedPrefValue(editor, key, entryObj)
                }
                if (!editor.commit()) {
                    error("Failed to write preferences for $name.")
                }
                if (storeObj.length() > 0) restoredPrefsCount++
            }

            var tripsCount = 0
            if (root.has("driveLogsJson")) {
                val driveLogsRaw = root.optString("driveLogsJson", "[]")
                // Validate it is valid JSON array before overwriting local logs.
                val parsed = JSONArray(driveLogsRaw)
                tripsCount = parsed.length()
                val driveLogsFile = File(context.filesDir, "drive_logs.json")
                driveLogsFile.writeText(parsed.toString(), Charsets.UTF_8)
            }

            // The restored prefs are on disk: push them back into the live singletons, else the
            // saved KA2 device / nav settings stay at the pre-restore values until app restart.
            (context.applicationContext as? KommuCompanionApp)?.let { app ->
                app.bleManager.reloadSavedDevice()
                app.navCoordinator.reloadFromPrefs()
                app.driveLogStore.reloadFromDisk()
            }

            BackupSummary(prefsCount = restoredPrefsCount, tripsCount = tripsCount)
        }
    }

    private fun encodePrefValue(value: Any?): JSONObject? = when (value) {
        is String -> JSONObject().put("type", "string").put("value", value)
        is Boolean -> JSONObject().put("type", "boolean").put("value", value)
        is Int -> JSONObject().put("type", "int").put("value", value)
        is Long -> JSONObject().put("type", "long").put("value", value)
        is Float -> JSONObject().put("type", "float").put("value", value.toDouble())
        is Set<*> -> {
            val arr = JSONArray()
            value.filterIsInstance<String>().forEach { arr.put(it) }
            JSONObject().put("type", "stringSet").put("value", arr)
        }
        else -> null
    }

    private fun putDecodedPrefValue(
        editor: android.content.SharedPreferences.Editor,
        key: String,
        entry: JSONObject,
    ) {
        when (entry.optString("type")) {
            "string" -> editor.putString(key, entry.optString("value"))
            "boolean" -> editor.putBoolean(key, entry.optBoolean("value"))
            "int" -> editor.putInt(key, entry.optInt("value"))
            "long" -> editor.putLong(key, entry.optLong("value"))
            "float" -> editor.putFloat(key, entry.optDouble("value").toFloat())
            "stringSet" -> {
                val arr = entry.optJSONArray("value") ?: JSONArray()
                val set = mutableSetOf<String>()
                for (i in 0 until arr.length()) {
                    set.add(arr.optString(i))
                }
                editor.putStringSet(key, set)
            }
        }
    }
}
