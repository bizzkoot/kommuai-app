package com.kommu.companion.nav

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.*

data class PlaceResult(
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
)

data class RoutePoint(
    val latitude: Double,
    val longitude: Double,
)

data class LaneInfo(
    val directions: List<String>,
    val active: Boolean,
)

data class RouteStep(
    val latitude: Double,
    val longitude: Double,
    val distanceM: Double,
    val durationSec: Double,
    val maneuver: String,
    val instruction: String,
    val lanes: List<LaneInfo> = emptyList(),
)

data class OsmRoute(
    val routeId: String,
    val distanceM: Double,
    val durationSec: Double,
    val geometry: List<RoutePoint>,
    val steps: List<RouteStep>,
    val ka2JsonBytes: ByteArray,
)

/**
 * Free OpenStreetMap client for Malaysia:
 * - Geocoding: Photon (komoot) + Nominatim fallback (Malaysia countrycodes=my)
 * - Routing: OSRM public driving router -> KA2 schemaVersion=1 JSON adapter
 */
object MalaysiaOsmClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private const val USER_AGENT = "KommuCompanion/0.1 (KA2 Android)"

    suspend fun searchPlaces(
        query: String,
        nearLat: Double = 3.1390,
        nearLon: Double = 101.6869,
    ): List<PlaceResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        // 1. Direct "lat, lon" coordinate paste (e.g., from Google Maps)
        parseCoordinates(trimmed)?.let { (lat, lon) ->
            return@withContext listOf(
                PlaceResult(
                    name = "Pinned Location",
                    address = "%.5f, %.5f".format(lat, lon),
                    latitude = lat,
                    longitude = lon,
                )
            )
        }

        // 2. Normalize Malaysian lot/unit/no prefixes (e.g., "Lot PT 4047, Jalan Kancing Jaya 8" -> "Jalan Kancing Jaya 8")
        val normalized = normalizeMalaysiaQuery(trimmed)
        val candidates = LinkedHashMap<String, PlaceResult>()

        if (normalized.isNotBlank() && !normalized.equals(trimmed, ignoreCase = true)) {
            for (p in queryPhoton(normalized, nearLat, nearLon)) {
                candidates.putIfAbsent("${p.name}|${"%.4f".format(p.latitude)}", p)
            }
            if (candidates.isEmpty()) {
                for (p in queryNominatim(normalized)) {
                    candidates.putIfAbsent("${p.name}|${"%.4f".format(p.latitude)}", p)
                }
            }
        }

        for (p in queryPhoton(trimmed, nearLat, nearLon)) {
            candidates.putIfAbsent("${p.name}|${"%.4f".format(p.latitude)}", p)
        }
        if (candidates.isEmpty()) {
            for (p in queryNominatim(trimmed)) {
                candidates.putIfAbsent("${p.name}|${"%.4f".format(p.latitude)}", p)
            }
        }

        // Prioritize results inside Malaysia and closer to user GPS
        candidates.values
            .sortedWith(
                compareByDescending<PlaceResult> { isInMalaysia(it.latitude, it.longitude) }
                    .thenBy { distanceMeters(nearLat, nearLon, it.latitude, it.longitude) }
            )
            .take(10)
    }

    private fun parseCoordinates(raw: String): Pair<Double, Double>? {
        val m = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*$""").matchEntire(raw) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
    }

    private fun isInMalaysia(lat: Double, lon: Double): Boolean =
        lat in 0.8..7.5 && lon in 99.5..119.5

    private fun normalizeMalaysiaQuery(raw: String): String {
        var q = raw
        // Strip Lot / PT / No / Unit / Blok / Tingkat prefixes common in Malaysian addresses
        q = q.replace(Regex("""(?i)\b(?:lot\s*(?:pt)?|pt|no\.?|unit|blok|block|tingkat|level)\s*[a-z0-9/-]+\s*,?\s*"""), " ")
        // Collapse extra commas/spaces
        q = q.replace(Regex("""\s*,\s*"""), ", ").replace(Regex("""\s+"""), " ").trim(' ', ',')
        return q
    }

    private fun queryPhoton(query: String, lat: Double, lon: Double): List<PlaceResult> {
        return try {
            val url = "https://photon.komoot.io/api/".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("lat", lat.toString())
                .addQueryParameter("lon", lon.toString())
                .addQueryParameter("limit", "10")
                .build()
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
                val list = ArrayList<PlaceResult>(features.length())
                for (i in 0 until features.length()) {
                    val f = features.getJSONObject(i)
                    val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
                    val pLon = coords.getDouble(0)
                    val pLat = coords.getDouble(1)
                    val props = f.optJSONObject("properties") ?: JSONObject()
                    val name = props.optString("name").ifBlank {
                        props.optString("street").ifBlank { query }
                    }
                    val parts = listOfNotNull(
                        props.optString("street").takeIf { it.isNotBlank() && it != name },
                        props.optString("city").takeIf { it.isNotBlank() },
                        props.optString("state").takeIf { it.isNotBlank() },
                        props.optString("country").takeIf { it.isNotBlank() },
                    )
                    list.add(PlaceResult(name, parts.joinToString(", "), pLat, pLon))
                }
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun queryNominatim(query: String): List<PlaceResult> {
        return try {
            val url = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("countrycodes", "my")
                .addQueryParameter("format", "jsonv2")
                .addQueryParameter("limit", "10")
                .build()
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val arr = JSONArray(body)
                val list = ArrayList<PlaceResult>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val display = item.optString("display_name")
                    val name = item.optString("name").ifBlank { display.substringBefore(",").trim() }
                    list.add(
                        PlaceResult(
                            name = name,
                            address = display,
                            latitude = item.getDouble("lat"),
                            longitude = item.getDouble("lon"),
                        )
                    )
                }
                list
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun fetchRoute(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
    ): OsmRoute? = fetchRoutes(startLat, startLon, endLat, endLon).firstOrNull()

    suspend fun fetchRoutes(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        avoidTolls: Boolean = false,
        avoidHighways: Boolean = false,
    ): List<OsmRoute> = withContext(Dispatchers.IO) {
        val excludes = buildList {
            if (avoidTolls) add("toll")
            if (avoidHighways) add("motorway")
        }
        if (excludes.isNotEmpty()) {
            val excluded = queryOsrmRoutes(startLat, startLon, endLat, endLon, excludes.joinToString(","))
            if (excluded.isNotEmpty()) return@withContext excluded
        }
        queryOsrmRoutes(startLat, startLon, endLat, endLon, null)
    }

    private fun queryOsrmRoutes(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        excludeParam: String?,
    ): List<OsmRoute> {
        return try {
            val excl = if (!excludeParam.isNullOrBlank()) "&exclude=$excludeParam" else ""
            val url =
                "https://router.project-osrm.org/route/v1/driving/$startLon,$startLat;$endLon,$endLat" +
                    "?overview=full&geometries=geojson&steps=true&alternatives=true$excl"
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val root = JSONObject(body)
                val routes = root.optJSONArray("routes") ?: return emptyList()
                val result = ArrayList<OsmRoute>(routes.length())
                for (rIdx in 0 until routes.length()) {
                    val r = routes.getJSONObject(rIdx)
                    val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
                    val geometry = ArrayList<RoutePoint>(coords.length())
                    for (i in 0 until coords.length()) {
                        val pt = coords.getJSONArray(i)
                        geometry.add(RoutePoint(latitude = pt.getDouble(1), longitude = pt.getDouble(0)))
                    }

                    val steps = ArrayList<RouteStep>()
                    val legs = r.optJSONArray("legs") ?: JSONArray()
                    for (l in 0 until legs.length()) {
                        val legSteps = legs.getJSONObject(l).optJSONArray("steps") ?: continue
                        for (s in 0 until legSteps.length()) {
                            val st = legSteps.getJSONObject(s)
                            val man = st.optJSONObject("maneuver") ?: JSONObject()
                            val loc = man.optJSONArray("location") ?: continue
                            val type = man.optString("type", "turn")
                            val mod = man.optString("modifier", "")
                            val street = st.optString("name", "").trim()
                            val instruction = buildInstruction(type, mod, street)
                            val maneuverStr = if (mod.isNotBlank()) "$type $mod" else type
                            val lanes = parseOsrmLanes(st.optJSONArray("intersections"))
                            steps.add(
                                RouteStep(
                                    latitude = loc.getDouble(1),
                                    longitude = loc.getDouble(0),
                                    distanceM = st.optDouble("distance", 0.0),
                                    durationSec = st.optDouble("duration", 0.0),
                                    maneuver = maneuverStr.take(64),
                                    instruction = instruction.take(500),
                                    lanes = lanes,
                                )
                            )
                        }
                    }

                    if (geometry.size >= 2 && steps.isNotEmpty()) {
                        val routeId = "osm-${System.currentTimeMillis()}-$rIdx"
                        val ka2Json = buildKa2RouteJson(routeId, geometry, steps)
                        result.add(
                            OsmRoute(
                                routeId = routeId,
                                distanceM = r.optDouble("distance", 0.0),
                                durationSec = r.optDouble("duration", 0.0),
                                geometry = geometry,
                                steps = steps,
                                ka2JsonBytes = ka2Json,
                            )
                        )
                    }
                }
                result
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseOsrmLanes(intersections: JSONArray?): List<LaneInfo> {
        if (intersections == null || intersections.length() == 0) return emptyList()
        for (i in (intersections.length() - 1) downTo 0) {
            val lanesArr = intersections.optJSONObject(i)?.optJSONArray("lanes") ?: continue
            if (lanesArr.length() == 0) continue
            val result = ArrayList<LaneInfo>(lanesArr.length())
            for (j in 0 until lanesArr.length()) {
                val laneObj = lanesArr.optJSONObject(j) ?: continue
                val indArr = laneObj.optJSONArray("indications") ?: JSONArray()
                val dirs = ArrayList<String>(indArr.length())
                for (k in 0 until indArr.length()) {
                    val d = indArr.optString(k)
                    if (d.isNotBlank()) dirs.add(d)
                }
                result.add(LaneInfo(directions = dirs, active = laneObj.optBoolean("valid", false)))
            }
            if (result.isNotEmpty()) return result
        }
        return emptyList()
    }

    private fun buildInstruction(type: String, modifier: String, street: String): String {
        val onto = if (street.isNotBlank()) " onto $street" else ""
        return when (type) {
            "depart" -> "Head ${modifier.ifBlank { "straight" }}$onto"
            "arrive" -> "You have arrived at your destination"
            "roundabout", "rotary" -> "Enter roundabout and take exit$onto"
            "merge" -> "Merge ${modifier.ifBlank { "" }}$onto".trim()
            "fork" -> "Keep ${modifier.ifBlank { "straight" }} at the fork$onto"
            "on ramp", "off ramp" -> "Take ramp ${modifier.ifBlank { "" }}$onto".trim()
            else -> {
                val dir = modifier.replace("-", " ").ifBlank { "ahead" }
                "Turn $dir$onto"
            }
        }
    }

    private fun buildKa2RouteJson(
        routeId: String,
        geometry: List<RoutePoint>,
        steps: List<RouteStep>,
    ): ByteArray {
        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("routeId", routeId)

        val geoArr = JSONArray()
        for (pt in geometry) {
            geoArr.put(JSONObject().apply {
                put("latitude", pt.latitude)
                put("longitude", pt.longitude)
            })
        }
        root.put("geometry", geoArr)

        val stepsArr = JSONArray()
        val speechArr = JSONArray()
        for (st in steps) {
            stepsArr.put(JSONObject().apply {
                put("location", JSONObject().apply {
                    put("latitude", st.latitude)
                    put("longitude", st.longitude)
                })
                put("distance", st.distanceM)
                put("duration", st.durationSec)
                put("maneuver", st.maneuver)
                put("instruction", st.instruction)
                val banners = JSONArray()
                if (st.lanes.isNotEmpty()) {
                    val subComponents = JSONArray()
                    for (lane in st.lanes.take(16)) {
                        subComponents.put(JSONObject().apply {
                            put("type", "lane")
                            put("text", lane.directions.joinToString(","))
                            put("active", lane.active)
                            put("directions", JSONArray(lane.directions))
                        })
                    }
                    banners.put(JSONObject().apply {
                        put("distanceAlongGeometry", st.distanceM)
                        put("primary", JSONObject().apply { put("text", st.instruction) })
                        put("sub", JSONObject().apply {
                            put("text", "")
                            put("components", subComponents)
                        })
                    })
                }
                put("bannerInstructions", banners)
            })
            if (st.instruction.isNotBlank()) {
                speechArr.put(JSONObject().apply {
                    put("announcement", st.instruction)
                })
            }
        }
        root.put("steps", stepsArr)
        root.put("speechInstructions", speechArr)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
