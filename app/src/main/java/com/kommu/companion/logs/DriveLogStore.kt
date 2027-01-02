package com.kommu.companion.logs

import android.content.Context
import android.location.Location
import com.kommu.companion.ble.BleConnectionStatus
import com.kommu.companion.ble.Ka2Repository
import com.kommu.companion.nav.NavForegroundService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class DriveLogPoint(
    val lat: Double,
    val lon: Double,
    val engaged: Boolean,
    val speedKph: Double,
    val timestampMs: Long,
)

data class DriveLogEntry(
    val id: String,
    val carName: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val startLabel: String,
    val endLabel: String,
    val totalDistanceM: Double,
    val assistedDistanceM: Double,
    val totalDurationMs: Long,
    val assistedDurationMs: Long,
    val points: List<DriveLogPoint>,
    // First GPS timestamp of each realdata segment (1-minute chunks); empty for phone-recorded trips.
    val segmentStartsMs: Map<Int, Long> = emptyMap(),
) {
    val assistedDistancePct: Int
        get() = if (totalDistanceM > 1.0) ((assistedDistanceM / totalDistanceM) * 100.0).toInt().coerceIn(0, 100) else 0

    val assistedDurationPct: Int
        get() = if (totalDurationMs > 1000L) ((assistedDurationMs.toDouble() / totalDurationMs) * 100.0).toInt().coerceIn(0, 100) else 0
}

/**
 * Records real drive trips locally by combining live KA2 BLE telemetry
 * (engagement state, speed, car name) with phone GPS coordinates.
 */
class DriveLogStore(
    context: Context,
    private val ka2Repo: Ka2Repository,
) {
    private val file = File(context.filesDir, "drive_logs.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _logs = MutableStateFlow<List<DriveLogEntry>>(loadFromDisk())
    val logs: StateFlow<List<DriveLogEntry>> = _logs.asStateFlow()

    fun reloadFromDisk() {
        _logs.value = loadFromDisk()
    }

    private val _activeTrip = MutableStateFlow<DriveLogEntry?>(null)
    val activeTrip: StateFlow<DriveLogEntry?> = _activeTrip.asStateFlow()

    private val points = mutableListOf<DriveLogPoint>()
    private var currentId: String? = null
    private var startTimeMs: Long = 0L
    private var lastSampleMs: Long = 0L
    private var totalDistanceM: Double = 0.0
    private var assistedDistanceM: Double = 0.0
    private var assistedDurationMs: Long = 0L
    private var carName: String = ""
    private var lastActiveMs: Long = 0L

    init {
        scope.launch {
            ka2Repo.ka2DriveLog.collect { entry ->
                importTrip(entry)
            }
        }
        scope.launch {
            combine(
                ka2Repo.ble.status,
                ka2Repo.driveState,
                ka2Repo.deviceState,
                NavForegroundService.gpsState,
            ) { bleStatus, drive, dev, gps ->
                Quad(bleStatus, drive, dev, gps)
            }.collect { (bleStatus, drive, dev, gps) ->
                val now = System.currentTimeMillis()
                val connected = bleStatus == BleConnectionStatus.CONNECTED
                val isDriving = connected && (!dev.isOffroad || drive.vEgoKph >= 2.0 || drive.enabled)

                if (isDriving && gps.hasFix) {
                    lastActiveMs = now
                    onDriveSample(
                        lat = gps.latitude,
                        lon = gps.longitude,
                        engaged = drive.enabled,
                        speedKph = drive.vEgoKph,
                        car = dev.carName.ifBlank { "KommuAssist 2" },
                        now = now,
                    )
                } else if (currentId != null && (!connected || (now - lastActiveMs > 30_000L))) {
                    finalizeCurrentTrip()
                }
            }
        }
    }

    @Synchronized
    private fun onDriveSample(
        lat: Double,
        lon: Double,
        engaged: Boolean,
        speedKph: Double,
        car: String,
        now: Long,
    ) {
        if (currentId == null) {
            currentId = "trip-${UUID.randomUUID()}"
            startTimeMs = now
            lastSampleMs = now
            totalDistanceM = 0.0
            assistedDistanceM = 0.0
            assistedDurationMs = 0L
            carName = car
            points.clear()
            points.add(DriveLogPoint(lat, lon, engaged, speedKph, now))
            publishActive(now)
            return
        }

        if (car.isNotBlank()) carName = car
        val prev = points.last()
        val distM = distanceBetween(prev.lat, prev.lon, lat, lon)
        val dtMs = (now - lastSampleMs).coerceAtLeast(0L)

        if (dtMs >= 2000L || distM >= 10.0) {
            if (distM in 0.5..500.0) {
                totalDistanceM += distM
                if (engaged || prev.engaged) {
                    assistedDistanceM += distM
                }
            }
            if (engaged) {
                assistedDurationMs += dtMs
            }
            lastSampleMs = now
            points.add(DriveLogPoint(lat, lon, engaged, speedKph, now))
            publishActive(now)
        }
    }

    private fun publishActive(now: Long) {
        val id = currentId ?: return
        _activeTrip.value = DriveLogEntry(
            id = id,
            carName = carName.ifBlank { "KommuAssist 2" },
            startTimeMs = startTimeMs,
            endTimeMs = now,
            startLabel = formatCoordLabel(points.firstOrNull()),
            endLabel = "Recording live...",
            totalDistanceM = totalDistanceM,
            assistedDistanceM = assistedDistanceM,
            totalDurationMs = (now - startTimeMs).coerceAtLeast(0L),
            assistedDurationMs = assistedDurationMs,
            points = points.toList(),
        )
    }

    @Synchronized
    fun finalizeCurrentTrip() {
        val id = currentId ?: return
        if (points.size >= 2 && totalDistanceM >= 30.0) {
            val endMs = points.last().timestampMs
            val entry = DriveLogEntry(
                id = id,
                carName = carName.ifBlank { "KommuAssist 2" },
                startTimeMs = startTimeMs,
                endTimeMs = endMs,
                startLabel = formatCoordLabel(points.first()),
                endLabel = formatCoordLabel(points.last()),
                totalDistanceM = totalDistanceM,
                assistedDistanceM = assistedDistanceM,
                totalDurationMs = (endMs - startTimeMs).coerceAtLeast(1000L),
                assistedDurationMs = assistedDurationMs,
                points = points.toList(),
            )
            val updated = (listOf(entry) + _logs.value).take(50)
            _logs.value = updated
            saveToDisk(updated)
        }
        currentId = null
        points.clear()
        _activeTrip.value = null
    }

    @Synchronized
    fun importTrip(entry: DriveLogEntry) {
        val updated = (listOf(entry) + _logs.value.filterNot { it.id == entry.id })
            .sortedByDescending { it.startTimeMs }
            .take(50)
        _logs.value = updated
        saveToDisk(updated)
    }

    @Synchronized
    fun deleteTrip(id: String) {
        val updated = _logs.value.filterNot { it.id == id }
        _logs.value = updated
        saveToDisk(updated)
    }

    private fun formatCoordLabel(pt: DriveLogPoint?): String {
        if (pt == null) return "Unknown"
        return "%.4f, %.4f".format(pt.lat, pt.lon)
    }

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val res = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, res)
        return res[0].toDouble()
    }

    private fun saveToDisk(entries: List<DriveLogEntry>) {
        try {
            val arr = JSONArray()
            for (e in entries) {
                val obj = JSONObject()
                obj.put("id", e.id)
                obj.put("carName", e.carName)
                obj.put("startTimeMs", e.startTimeMs)
                obj.put("endTimeMs", e.endTimeMs)
                obj.put("startLabel", e.startLabel)
                obj.put("endLabel", e.endLabel)
                obj.put("totalDistanceM", e.totalDistanceM)
                obj.put("assistedDistanceM", e.assistedDistanceM)
                obj.put("totalDurationMs", e.totalDurationMs)
                obj.put("assistedDurationMs", e.assistedDurationMs)
                val pts = JSONArray()
                for (p in e.points) {
                    pts.put(
                        JSONObject().apply {
                            put("lat", p.lat)
                            put("lon", p.lon)
                            put("eng", p.engaged)
                            put("spd", p.speedKph)
                            put("ts", p.timestampMs)
                        }
                    )
                }
                obj.put("points", pts)
                val segs = JSONArray()
                for ((seg, ts) in e.segmentStartsMs) {
                    segs.put(JSONArray().apply { put(seg); put(ts) })
                }
                obj.put("segStarts", segs)
                arr.put(obj)
            }
            file.writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    private fun loadFromDisk(): List<DriveLogEntry> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val ptsArr = obj.optJSONArray("points") ?: JSONArray()
                    val pts = buildList {
                        for (j in 0 until ptsArr.length()) {
                            val p = ptsArr.getJSONObject(j)
                            add(
                                DriveLogPoint(
                                    lat = p.getDouble("lat"),
                                    lon = p.getDouble("lon"),
                                    engaged = p.optBoolean("eng", false),
                                    speedKph = p.optDouble("spd", 0.0),
                                    timestampMs = p.optLong("ts", 0L),
                                )
                            )
                        }
                    }
                    add(
                        DriveLogEntry(
                            id = obj.getString("id"),
                            carName = obj.optString("carName", "KommuAssist 2"),
                            startTimeMs = obj.getLong("startTimeMs"),
                            endTimeMs = obj.getLong("endTimeMs"),
                            startLabel = obj.optString("startLabel", "Start"),
                            endLabel = obj.optString("endLabel", "End"),
                            totalDistanceM = obj.optDouble("totalDistanceM", 0.0),
                            assistedDistanceM = obj.optDouble("assistedDistanceM", 0.0),
                            totalDurationMs = obj.optLong("totalDurationMs", 0L),
                            assistedDurationMs = obj.optLong("assistedDurationMs", 0L),
                            points = pts,
                            segmentStartsMs = obj.optJSONArray("segStarts")?.let { segArr ->
                                buildMap {
                                    for (i in 0 until segArr.length()) {
                                        val pair = segArr.optJSONArray(i) ?: continue
                                        put(pair.optInt(0), pair.optLong(1))
                                    }
                                }
                            } ?: emptyMap(),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
