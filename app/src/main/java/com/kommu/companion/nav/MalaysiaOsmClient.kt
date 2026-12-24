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

enum class RoadHintType {
    SPLIT_KEEP_LEFT,
    SPLIT_KEEP_RIGHT,
    SPLIT_CENTER,
    TUNNEL,
    EXIT,
}

/** Mid-step road structure hint (bypass split, fork, exit sign, tunnel) derived from OSRM intersections. */
data class RoadHint(
    val latitude: Double,
    val longitude: Double,
    val type: RoadHintType,
    val label: String,
    val detail: String = "",
    val lanes: List<LaneInfo> = emptyList(),
    val destination: String = "",
    val exitNumber: String = "",
    val chosenBearing: Double? = null,
    val altBearings: List<Double> = emptyList(),
    val isTunnel: Boolean = false,
)

data class RouteStep(
    val latitude: Double,
    val longitude: Double,
    val distanceM: Double,
    val durationSec: Double,
    val maneuver: String,
    val instruction: String,
    val lanes: List<LaneInfo> = emptyList(),
    val hasTollClass: Boolean = false,
    val roadRef: String = "",
    val maneuverType: String = "",
    val maneuverModifier: String = "",
    val destinations: String = "",
    val exits: String = "",
    /** OSRM `maneuver.exit`: which roundabout exit to take (0 when not a roundabout). */
    val exitNumber: Int = 0,
    /** Relative angles of other physical road arms at `intersections[0]` (drawn shaded). */
    val junctionAltDegs: List<Double> = emptyList(),
    val roadName: String = "",
    /** OSRM maneuver bearings (compass degrees); their delta is the real turn angle. */
    val bearingBeforeDeg: Double? = null,
    val bearingAfterDeg: Double? = null,
    /** Compass angles from the roundabout centre to entry/exit nodes (real ring geometry). */
    val roundaboutEntryDeg: Double? = null,
    val roundaboutExitDeg: Double? = null,
    val hasTunnelClass: Boolean = false,
    val hints: List<RoadHint> = emptyList(),
)

/** Steps worth announcing: drops OSRM's "continue"/"new name"/"turn straight" road-name noise. */
fun isGuidanceNoOp(step: RouteStep): Boolean {
    val m = step.maneuver.trim()
    val type = when {
        m.startsWith("exit roundabout") || m.startsWith("exit rotary") -> "exit roundabout"
        m.startsWith("new name") -> "new name"
        m.startsWith("on ramp") -> "on ramp"
        m.startsWith("off ramp") -> "off ramp"
        m.startsWith("end of road") -> "end of road"
        m.startsWith("roundabout") || m.startsWith("rotary") -> "roundabout"
        else -> m.substringBefore(' ')
    }
    val modifier = m.removePrefix(type).trim()
    return type == "depart" || type == "continue" || type == "new name" ||
        type == "exit roundabout" || (type == "turn" && modifier == "straight")
}

fun meaningfulStepIndices(steps: List<RouteStep>): List<Int> {
    if (steps.isEmpty()) return emptyList()
    return steps.indices.filter { !isGuidanceNoOp(steps[it]) }.ifEmpty { listOf(steps.lastIndex) }
}

data class TollSummary(
    val tollCount: Int = 0,
    val tolledKm: Double = 0.0,
    val plazaNames: List<String> = emptyList(),
    val estimatedRm: Double = 0.0,
)

data class OsmRoute(
    val routeId: String,
    val distanceM: Double,
    val durationSec: Double,
    val geometry: List<RoutePoint>,
    val steps: List<RouteStep>,
    val ka2JsonBytes: ByteArray,
    val label: String = "",
    val tollSummary: TollSummary? = null,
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

    private val overpassClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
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
        val baseRoutes = if (excludes.isNotEmpty()) {
            val excluded = queryOsrmRoutes(startLat, startLon, endLat, endLon, excludes.joinToString(","))
            excluded.ifEmpty { queryOsrmRoutes(startLat, startLon, endLat, endLon, null) }
        } else {
            queryOsrmRoutes(startLat, startLon, endLat, endLon, null)
        }.toMutableList()

        // If OSRM returned < 3 alternatives, try perpendicular via-waypoints to discover distinct corridors
        if (baseRoutes.size in 1..2) {
            val primary = baseRoutes.first()
            val dLat = endLat - startLat
            val dLon = endLon - startLon
            val span = hypot(dLat, dLon)
            if (span > 0.02) { // > ~2 km trip
                val midLat = (startLat + endLat) / 2.0
                val midLon = (startLon + endLon) / 2.0
                val offset = span * 0.16
                val perpLat = -dLon / span * offset
                val perpLon = dLat / span * offset
                val vias = listOf(
                    midLat + perpLat to midLon + perpLon,
                    midLat - perpLat to midLon - perpLon,
                )
                for ((vLat, vLon) in vias) {
                    if (baseRoutes.size >= 3) break
                    val viaRoute = queryOsrmViaRoute(startLat, startLon, vLat, vLon, endLat, endLon) ?: continue
                    val tooLong = viaRoute.durationSec > primary.durationSec * 1.5
                    val isDistinct = baseRoutes.none { existing ->
                        abs(existing.distanceM - viaRoute.distanceM) < 400.0 &&
                            abs(existing.durationSec - viaRoute.durationSec) < 45.0
                    }
                    if (!tooLong && isDistinct) {
                        baseRoutes.add(viaRoute)
                    }
                }
            }
        }

        val capped = baseRoutes.take(3)
        val minDuration = capped.minOfOrNull { it.durationSec } ?: 0.0
        val labeled = capped.mapIndexed { idx, r ->
            val autoLabel = when {
                r.label.isNotBlank() -> r.label
                r.durationSec <= minDuration + 1.0 && idx == 0 -> "Fastest"
                else -> "Route ${idx + 1}"
            }
            r.copy(label = autoLabel)
        }
        enrichRoutesWithTolls(labeled)
    }

    private fun queryOsrmViaRoute(
        startLat: Double,
        startLon: Double,
        viaLat: Double,
        viaLon: Double,
        endLat: Double,
        endLon: Double,
    ): OsmRoute? {
        val url =
            "https://router.project-osrm.org/route/v1/driving/$startLon,$startLat;$viaLon,$viaLat;$endLon,$endLat" +
                "?overview=full&geometries=geojson&steps=true&continue_straight=true"
        return parseOsrmUrl(url).firstOrNull()
    }

    private fun queryOsrmRoutes(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        excludeParam: String?,
    ): List<OsmRoute> {
        val excl = if (!excludeParam.isNullOrBlank()) "&exclude=$excludeParam" else ""
        val url =
            "https://router.project-osrm.org/route/v1/driving/$startLon,$startLat;$endLon,$endLat" +
                "?overview=full&geometries=geojson&steps=true&alternatives=3$excl"
        return parseOsrmUrl(url)
    }

    private fun parseOsrmUrl(url: String): List<OsmRoute> {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    android.util.Log.w("KommuNav", "OSRM HTTP ${resp.code} for $url")
                    return emptyList()
                }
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
                            val ref = st.optString("ref", "").trim()
                            val destinations = st.optString("destinations", "").trim()
                            val exits = st.optString("exits", "").trim()
                            val exitNumber = man.optInt("exit", 0)
                            val instruction = buildInstruction(type, mod, street, exitNumber)
                            val maneuverStr = if (mod.isNotBlank()) "$type $mod" else type
                            val intersections = st.optJSONArray("intersections")
                            val isRoundaboutStep = type.contains("roundabout") || type.contains("rotary")
                            val junctionAltDegs = if (isRoundaboutStep) {
                                emptyList()
                            } else {
                                parseJunctionAltDegs(intersections, man)
                            }
                            val rbAngles = if (isRoundaboutStep) parseRoundaboutAngles(st) else null
                            val bearingBefore =
                                if (man.has("bearing_before")) man.optDouble("bearing_before") else null
                            val bearingAfter =
                                if (man.has("bearing_after")) man.optDouble("bearing_after") else null
                            val lanes = parseOsrmLanes(intersections, man)
                            val hasToll = hasTollIntersection(intersections) || isMalaysianTollRoad(ref, street)
                            val hasTunnel = hasClassIntersection(intersections, "tunnel")
                            val hints = parseIntersectionHints(
                                intersections = intersections,
                                roadName = street,
                                roadRef = ref,
                                destinations = destinations,
                                exits = exits,
                            )
                            steps.add(
                                RouteStep(
                                    latitude = loc.getDouble(1),
                                    longitude = loc.getDouble(0),
                                    distanceM = st.optDouble("distance", 0.0),
                                    durationSec = st.optDouble("duration", 0.0),
                                    maneuver = maneuverStr.take(64),
                                    instruction = instruction.take(500),
                                    lanes = lanes,
                                    hasTollClass = hasToll,
                                    roadRef = ref,
                                    maneuverType = type.take(32),
                                    maneuverModifier = mod.take(32),
                                    destinations = destinations.take(120),
                                    exits = exits.take(32),
                                    exitNumber = exitNumber,
                                    junctionAltDegs = junctionAltDegs,
                                    roadName = street.take(120),
                                    bearingBeforeDeg = bearingBefore,
                                    bearingAfterDeg = bearingAfter,
                                    roundaboutEntryDeg = rbAngles?.first,
                                    roundaboutExitDeg = rbAngles?.second,
                                    hasTunnelClass = hasTunnel,
                                    hints = hints,
                                )
                            )
                        }
                    }

                    val mergedSteps = mergeRoundaboutExitSteps(steps)
                    if (geometry.size >= 2 && mergedSteps.isNotEmpty()) {
                        val routeId = "osm-${System.currentTimeMillis()}-$rIdx"
                        val distanceM = r.optDouble("distance", 0.0)
                        val durationSec = r.optDouble("duration", 0.0)
                        val ka2Json = buildKa2RouteJson(routeId, geometry, mergedSteps, distanceM, durationSec)
                        result.add(
                            OsmRoute(
                                routeId = routeId,
                                distanceM = distanceM,
                                durationSec = durationSec,
                                geometry = geometry,
                                steps = mergedSteps,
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

    /**
     * Lane guidance for the step's own maneuver: use the intersection at the maneuver location
     * (allowing a small offset for micro-nodes), never a later junction along a long step.
     * Scanning from the last intersection used to show lanes for a junction far ahead.
     */
    private fun parseOsrmLanes(intersections: JSONArray?, maneuver: JSONObject): List<LaneInfo> {
        if (intersections == null || intersections.length() == 0) return emptyList()
        val mLoc = maneuver.optJSONArray("location") ?: return emptyList()
        val mLon = mLoc.optDouble(0, Double.NaN)
        val mLat = mLoc.optDouble(1, Double.NaN)
        if (mLat.isNaN() || mLon.isNaN()) return emptyList()
        var bestIdx = -1
        var bestDist = 60.0
        for (i in 0 until intersections.length()) {
            val inter = intersections.optJSONObject(i) ?: continue
            val loc = inter.optJSONArray("location") ?: continue
            val lon = loc.optDouble(0, Double.NaN)
            val lat = loc.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val parsed = parseLaneArray(inter.optJSONArray("lanes"))
            if (parsed.isEmpty()) continue
            val d = distanceMeters(mLat, mLon, lat, lon)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestIdx < 0) return emptyList()
        return parseLaneArray(intersections.optJSONObject(bestIdx)?.optJSONArray("lanes"))
    }

    private fun parseLaneArray(lanesArr: JSONArray?): List<LaneInfo> {
        if (lanesArr == null || lanesArr.length() == 0) return emptyList()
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
        return result
    }

    /** Signed angle difference in [-180, 180] from [fromDeg] to [toDeg]. */
    private fun signedAngleDelta(fromDeg: Double, toDeg: Double): Double {
        return ((toDeg - fromDeg + 540.0) % 360.0) - 180.0
    }

    /**
     * Extracts the relative angles of the other physical road arms at `intersections[0]` so
     * shaded non-navigation paths (including one-way cross streets at T-junctions) match the map.
     */
    private fun parseJunctionAltDegs(
        intersections: JSONArray?,
        maneuverObj: JSONObject,
    ): List<Double> {
        val inter0 = intersections?.optJSONObject(0) ?: return emptyList()
        val bearingsArr = inter0.optJSONArray("bearings") ?: return emptyList()
        val inIdx = if (inter0.has("in")) inter0.optInt("in", -1) else -1
        val outIdx = if (inter0.has("out")) inter0.optInt("out", -1) else -1
        val bearingAfter =
            if (maneuverObj.has("bearing_after")) maneuverObj.optDouble("bearing_after") else null

        val approachHeading: Double = when {
            inIdx in 0 until bearingsArr.length() -> (bearingsArr.optDouble(inIdx) + 180.0) % 360.0
            maneuverObj.has("bearing_before") -> maneuverObj.optDouble("bearing_before")
            else -> return emptyList()
        }

        // The arm matching `bearing_after` is the road we take; exclude it so only other arms are shaded.
        val chosen: Int = run {
            if (bearingAfter != null) {
                var best = -1
                var bestDiff = 25.0
                for (b in 0 until bearingsArr.length()) {
                    if (b == inIdx) continue
                    val diff = abs(signedAngleDelta(bearingsArr.optDouble(b), bearingAfter))
                    if (diff < bestDiff) {
                        bestDiff = diff
                        best = b
                    }
                }
                if (best >= 0) return@run best
            }
            if (outIdx in 0 until bearingsArr.length() && outIdx != inIdx) outIdx else -1
        }

        val altDegs = ArrayList<Double>()
        for (b in 0 until bearingsArr.length()) {
            if (b == inIdx || b == chosen) continue
            val rel = signedAngleDelta(approachHeading, bearingsArr.optDouble(b))
            if (abs(rel) > 125.0) continue
            if (altDegs.any { abs(it - rel) < 10.0 }) continue
            altDegs.add(rel)
        }
        return altDegs.sortedBy { abs(it) }.take(3)
    }

    /**
     * Fits a circle to the roundabout step geometry and returns the compass angles (0 = up,
     * clockwise) of the entry and exit nodes relative to the ring centre, so the icon matches
     * the real roundabout rather than a hardcoded exit-position table.
     */
    private fun parseRoundaboutAngles(stepObj: JSONObject): Pair<Double, Double>? {
        val coords = stepObj.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
        val n = coords.length()
        if (n < 3) return null
        val lat0 = coords.getJSONArray(0).optDouble(1, Double.NaN)
        val lon0 = coords.getJSONArray(0).optDouble(0, Double.NaN)
        if (lat0.isNaN() || lon0.isNaN()) return null
        val cosLat = kotlin.math.cos(Math.toRadians(lat0))
        val xs = DoubleArray(n)
        val ys = DoubleArray(n)
        for (i in 0 until n) {
            val pt = coords.getJSONArray(i)
            xs[i] = (pt.optDouble(0) - lon0) * 111320.0 * cosLat
            ys[i] = (pt.optDouble(1) - lat0) * 110540.0
        }
        val mid = n / 2
        val center = circumcenter(xs[0], ys[0], xs[mid], ys[mid], xs[n - 1], ys[n - 1])
            ?: return null
        val (cx, cy) = center
        val radius = kotlin.math.hypot(xs[0] - cx, ys[0] - cy)
        if (radius < 3.0 || radius > 300.0) return null
        fun angleAt(i: Int): Double =
            (Math.toDegrees(kotlin.math.atan2(xs[i] - cx, ys[i] - cy)) + 360.0) % 360.0
        return angleAt(0) to angleAt(n - 1)
    }

    private fun circumcenter(
        ax: Double, ay: Double,
        bx: Double, by: Double,
        cx: Double, cy: Double,
    ): Pair<Double, Double>? {
        val d = 2.0 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by))
        if (abs(d) < 1e-6) return null
        val a2 = ax * ax + ay * ay
        val b2 = bx * bx + by * by
        val c2 = cx * cx + cy * cy
        val ux = (a2 * (by - cy) + b2 * (cy - ay) + c2 * (ay - by)) / d
        val uy = (a2 * (cx - bx) + b2 * (ax - cx) + c2 * (bx - ax)) / d
        return ux to uy
    }

    /**
     * OSRM emits a roundabout step (entry + ring traversal) followed by an `exit roundabout`
     * step (exit node + exit road name). Fold the exit step into the roundabout step so the
     * banner shows one instruction with the exit road name and no duplicate "continue" step.
     */
    private fun mergeRoundaboutExitSteps(steps: List<RouteStep>): List<RouteStep> {
        if (steps.isEmpty()) return steps
        val out = ArrayList<RouteStep>(steps.size)
        var i = 0
        while (i < steps.size) {
            val st = steps[i]
            val next = steps.getOrNull(i + 1)
            val isRb = st.maneuverType.contains("roundabout") || st.maneuverType.contains("rotary")
            val isExit = next != null && (
                next.maneuverType == "exit roundabout" || next.maneuverType == "exit rotary"
                )
            if (isRb && next != null && isExit) {
                val exitName = next.roadName
                out.add(
                    st.copy(
                        distanceM = st.distanceM + next.distanceM,
                        durationSec = st.durationSec + next.durationSec,
                        instruction = buildInstruction(
                            st.maneuverType, st.maneuverModifier, exitName, st.exitNumber,
                        ),
                        roadName = exitName.ifBlank { st.roadName },
                        destinations = st.destinations.ifBlank { next.destinations },
                        exits = st.exits.ifBlank { next.exits },
                        hints = st.hints + next.hints,
                    )
                )
                i += 2
            } else {
                out.add(st)
                i += 1
            }
        }
        return out
    }

    /**
     * Walks EVERY intersection along a step to detect mid-step bypass splits, forks, exits,
     * and tunnel entries that OSRM hides inside "continue"/"new name"/"go straight" legs.
     */
    private fun parseIntersectionHints(
        intersections: JSONArray?,
        roadName: String,
        roadRef: String,
        destinations: String,
        exits: String,
    ): List<RoadHint> {
        if (intersections == null || intersections.length() == 0) return emptyList()
        val hints = ArrayList<RoadHint>()
        val shortRoadName = abbreviateMalayRoad(roadName)
        val roadLabel = when {
            roadRef.isNotBlank() && shortRoadName.isNotBlank() -> "$shortRoadName ($roadRef)"
            roadRef.isNotBlank() -> roadRef
            shortRoadName.isNotBlank() -> shortRoadName
            else -> ""
        }
        val cleanDest = abbreviateMalayRoad(destinations.replace(";", " / ").trim()).take(36)
        var prevWasTunnel = false

        for (i in 0 until intersections.length()) {
            val obj = intersections.optJSONObject(i) ?: continue
            val loc = obj.optJSONArray("location") ?: continue
            val lon = loc.optDouble(0, Double.NaN)
            val lat = loc.optDouble(1, Double.NaN)
            if (!lat.isFinite() || !lon.isFinite()) continue

            val classes = obj.optJSONArray("classes")
            val isTunnel = jsonArrayContains(classes, "tunnel")
            if (isTunnel && !prevWasTunnel) {
                hints.add(
                    RoadHint(
                        latitude = lat,
                        longitude = lon,
                        type = RoadHintType.TUNNEL,
                        label = "Tunnel",
                        detail = if (roadLabel.isNotBlank()) "[$roadLabel]" else if (cleanDest.isNotBlank()) "[$cleanDest]" else "",
                        destination = cleanDest,
                        isTunnel = true,
                    )
                )
            }
            prevWasTunnel = isTunnel

            val bearingsArr = obj.optJSONArray("bearings")
            val entryArr = obj.optJSONArray("entry")
            val outIdx = if (obj.has("out")) obj.optInt("out", -1) else -1
            val inIdx = if (obj.has("in")) obj.optInt("in", -1) else -1
            val lanes = parseLaneArray(obj.optJSONArray("lanes"))
            val hasMixedLanes = lanes.any { it.active } && lanes.any { !it.active }

            val altBearings = ArrayList<Double>()
            var chosenBearing: Double? = null
            if (bearingsArr != null && entryArr != null && outIdx in 0 until bearingsArr.length()) {
                chosenBearing = bearingsArr.optDouble(outIdx)
                for (b in 0 until bearingsArr.length()) {
                    if (b == outIdx || b == inIdx) continue
                    if (!entryArr.optBoolean(b, false)) continue
                    val altB = bearingsArr.optDouble(b)
                    val delta = kotlin.math.abs(signedAngleDelta(chosenBearing, altB))
                    // Ignore perpendicular T-junction side streets unless lane arrows confirm a split.
                    if (delta in 8.0..65.0 || (hasMixedLanes && delta <= 95.0)) {
                        altBearings.add(altB)
                    }
                }
            }

            if (altBearings.isEmpty() && !hasMixedLanes) continue

            val rightAlts = chosenBearing?.let { cb -> altBearings.count { signedAngleDelta(cb, it) > 8.0 } } ?: 0
            val leftAlts = chosenBearing?.let { cb -> altBearings.count { signedAngleDelta(cb, it) < -8.0 } } ?: 0

            val (type, label) = when {
                exits.isNotBlank() && i == 0 -> RoadHintType.EXIT to "Exit $exits"
                leftAlts > 0 && rightAlts > 0 -> RoadHintType.SPLIT_CENTER to "Stay centre"
                rightAlts > 0 && leftAlts == 0 -> RoadHintType.SPLIT_KEEP_LEFT to "Keep left"
                leftAlts > 0 && rightAlts == 0 -> RoadHintType.SPLIT_KEEP_RIGHT to "Keep right"
                hasMixedLanes -> {
                    val activeLeft = lanes.firstOrNull { it.active }?.directions?.any { it.contains("left") } == true
                    val activeRight = lanes.firstOrNull { it.active }?.directions?.any { it.contains("right") } == true
                    when {
                        activeLeft && !activeRight -> RoadHintType.SPLIT_KEEP_LEFT to "Keep left"
                        activeRight && !activeLeft -> RoadHintType.SPLIT_KEEP_RIGHT to "Keep right"
                        else -> RoadHintType.SPLIT_CENTER to "Follow lanes"
                    }
                }
                else -> continue
            }

            val detail = when {
                cleanDest.isNotBlank() && roadLabel.isNotBlank() -> "[$roadLabel] [$cleanDest]"
                cleanDest.isNotBlank() -> "[$cleanDest]"
                roadLabel.isNotBlank() -> "[$roadLabel]"
                else -> ""
            }

            // Dedupe very close hints of the same type inside a single step
            val dup = hints.lastOrNull()?.let { prev ->
                prev.type == type && distanceMeters(prev.latitude, prev.longitude, lat, lon) < 40.0
            } ?: false
            if (!dup) {
                hints.add(
                    RoadHint(
                        latitude = lat,
                        longitude = lon,
                        type = type,
                        label = label,
                        detail = detail,
                        lanes = lanes,
                        destination = cleanDest,
                        exitNumber = exits,
                        chosenBearing = chosenBearing,
                        altBearings = altBearings,
                        isTunnel = isTunnel,
                    )
                )
            }
        }
        return hints
    }

    private fun jsonArrayContains(arr: JSONArray?, target: String): Boolean {
        if (arr == null) return false
        for (i in 0 until arr.length()) {
            if (arr.optString(i) == target) return true
        }
        return false
    }

    /** Shortens common Malaysian road prefixes so banner pills fit cleanly without truncation. */
    fun abbreviateMalayRoad(raw: String): String {
        if (raw.isBlank()) return raw
        return raw
            .replace(Regex("(?i)\\bJalan\\s+"), "Jln ")
            .replace(Regex("(?i)\\bLebuhraya\\s+"), "Lbh ")
            .replace(Regex("(?i)\\bPersiaran\\s+"), "Psrn ")
            .replace(Regex("(?i)\\bLorong\\s+"), "Lrg ")
            .replace(Regex("(?i)\\bTaman\\s+"), "Tmn ")
            .replace(Regex("(?i)\\bLingkaran\\s+"), "Lgkrn ")
            .trim()
    }

    private fun buildInstruction(
        type: String,
        modifier: String,
        street: String,
        exitNumber: Int = 0,
    ): String {
        val onto = if (street.isNotBlank()) " onto $street" else ""
        return when (type) {
            "depart" -> "Head ${modifier.ifBlank { "straight" }}$onto"
            "arrive" -> "You have arrived at your destination"
            "new name", "continue" -> "Continue$onto"
            "roundabout", "rotary", "roundabout turn" -> {
                if (exitNumber > 0) "Take the ${ordinal(exitNumber)} exit$onto"
                else "At the roundabout, go ${modifier.replace("-", " ").ifBlank { "straight" }}$onto"
            }
            "merge" -> "Merge ${modifier.ifBlank { "" }}$onto".trim()
            "fork" -> "Keep ${modifier.ifBlank { "straight" }} at the fork$onto"
            "on ramp", "off ramp" -> "Take ramp ${modifier.ifBlank { "" }}$onto".trim()
            "end of road" -> {
                val dir = modifier.replace("-", " ").ifBlank { "ahead" }
                "At the end of the road, turn $dir$onto"
            }
            else -> {
                val dir = modifier.replace("-", " ").ifBlank { "ahead" }
                if (dir == "straight") "Continue$onto" else "Turn $dir$onto"
            }
        }
    }

    private fun ordinal(n: Int): String = when {
        n % 100 in 11..13 -> "${n}th"
        n % 10 == 1 -> "${n}st"
        n % 10 == 2 -> "${n}nd"
        n % 10 == 3 -> "${n}rd"
        else -> "${n}th"
    }

    private fun buildKa2RouteJson(
        routeId: String,
        geometry: List<RoutePoint>,
        steps: List<RouteStep>,
        distanceM: Double,
        durationSec: Double,
    ): ByteArray {
        // KA2 aborts a route request after 20 s, so the JSON has to stay small enough for BLE.
        val simplified = simplifyGeometry(geometry, 8.0)
        val root = JSONObject()
        root.put("schemaVersion", 1)
        root.put("routeId", routeId)
        // KA2's route_engine derives remaining distance/time from these; without them remaining is always 0.
        root.put("totalDistance", round1(distanceM))
        root.put("totalDuration", round1(durationSec))

        val geoArr = JSONArray()
        for (pt in simplified) {
            geoArr.put(JSONObject().apply {
                put("latitude", round6(pt.latitude))
                put("longitude", round6(pt.longitude))
            })
        }
        root.put("geometry", geoArr)

        val stepsArr = JSONArray()
        val speechArr = JSONArray()
        val guidance = meaningfulStepIndices(steps)
        for (i in steps.indices) {
            val st = steps[i]
            val afterIdx = guidance.firstOrNull { it > i } ?: -1
            val afterText = if (afterIdx >= 0) steps[afterIdx].instruction else ""
            stepsArr.put(JSONObject().apply {
                put("location", JSONObject().apply {
                    put("latitude", round6(st.latitude))
                    put("longitude", round6(st.longitude))
                })
                put("distance", round1(st.distanceM))
                put("duration", round1(st.durationSec))
                put("maneuver", st.maneuver)
                put("instruction", st.instruction)
                put("bannerInstructions", buildBanners(st, afterText))
            })
            if (st.instruction.isNotBlank()) {
                speechArr.put(JSONObject().apply {
                    put("announcement", st.instruction)
                })
            }
        }
        root.put("steps", stepsArr)
        root.put("speechInstructions", speechArr)
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        android.util.Log.i(
            "KommuNav",
            "KA2 route json geometry=${simplified.size}/${geometry.size} steps=${steps.size} bytes=${bytes.size}",
        )
        return bytes
    }

    /**
     * Every step gets banner instructions (KA2 reads maneuver type/modifier + lane active_direction
     * from the current step's banner to drive nav desires and lane positioning).
     * route_engine keeps the last banner whose distanceAlongGeometry exceeds the remaining distance,
     * so banners are emitted far-first.
     */
    private fun buildBanners(st: RouteStep, afterText: String): JSONArray {
        val arr = JSONArray()
        val legM = st.distanceM
        if (legM > 320.0) {
            arr.put(bannerJson(st, round1(minOf(legM, 800.0)), afterText))
            arr.put(bannerJson(st, 300.0, ""))
        } else {
            arr.put(bannerJson(st, round1(maxOf(legM, 1.0)), afterText))
        }
        return arr
    }

    private fun bannerJson(st: RouteStep, distanceAlongGeometry: Double, secondaryText: String): JSONObject {
        val banner = JSONObject()
        banner.put("distanceAlongGeometry", distanceAlongGeometry)
        banner.put("primary", JSONObject().apply {
            put("text", st.instruction.take(256))
            put("type", st.maneuverType.take(32))
            put("modifier", st.maneuverModifier.take(32))
            if (st.exitNumber > 0) put("exit", st.exitNumber)
        })
        if (secondaryText.isNotBlank()) {
            banner.put("secondary", JSONObject().apply { put("text", "Then ${secondaryText.take(200)}") })
        }
        if (st.lanes.isNotEmpty()) {
            val subComponents = JSONArray()
            for (lane in st.lanes.take(16)) {
                subComponents.put(JSONObject().apply {
                    put("type", "lane")
                    put("text", lane.directions.joinToString(",").take(256))
                    put("active", lane.active)
                    // firmware reads snake_case active_direction -> activeLaneDirection
                    put("active_direction", laneActiveDirection(lane, st.maneuverModifier))
                    put("directions", JSONArray(lane.directions))
                })
            }
            banner.put("sub", JSONObject().apply {
                put("text", "")
                put("components", subComponents)
            })
        }
        return banner
    }

    private fun laneActiveDirection(lane: LaneInfo, maneuverModifier: String): String {
        if (!lane.active) return "none"
        if (lane.directions.size == 1) return normalizeLaneDirection(lane.directions[0])
        val mapped = normalizeLaneDirection(maneuverModifier)
        if (mapped != "none") return mapped
        return lane.directions.firstOrNull()?.let(::normalizeLaneDirection) ?: "none"
    }

    /**
     * Firmware's string_to_direction() is case-sensitive and space-separated ("slight left" ->
     * slightLeft); "slightLeft" would normalise to "none". Sharp variants fold into left/right.
     */
    private fun normalizeLaneDirection(raw: String): String {
        val d = raw.lowercase().replace("-", " ")
        return when {
            d.contains("slight") && d.contains("left") -> "slight left"
            d.contains("slight") && d.contains("right") -> "slight right"
            d.contains("left") -> "left"
            d.contains("right") -> "right"
            d.contains("straight") -> "straight"
            else -> "none"
        }
    }

    private fun round1(v: Double): Double = round(v * 10.0) / 10.0

    private fun round6(v: Double): Double = round(v * 1_000_000.0) / 1_000_000.0

    /** Douglas-Peucker: drops geometry points that deviate less than [toleranceM] from the line. */
    private fun simplifyGeometry(points: List<RoutePoint>, toleranceM: Double): List<RoutePoint> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.lastIndex] = true
        val stack = ArrayDeque<Int>()
        stack.addLast(0)
        stack.addLast(points.lastIndex)
        while (stack.isNotEmpty()) {
            val end = stack.removeLast()
            val start = stack.removeLast()
            if (end - start < 2) continue
            var maxDev = 0.0
            var maxIdx = -1
            for (i in start + 1 until end) {
                val dev = perpendicularMeters(points[i], points[start], points[end])
                if (dev > maxDev) {
                    maxDev = dev
                    maxIdx = i
                }
            }
            if (maxDev > toleranceM && maxIdx > 0) {
                keep[maxIdx] = true
                stack.addLast(start)
                stack.addLast(maxIdx)
                stack.addLast(maxIdx)
                stack.addLast(end)
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    private fun perpendicularMeters(p: RoutePoint, a: RoutePoint, b: RoutePoint): Double {
        val mPerLat = 111320.0
        val mPerLon = 111320.0 * cos(Math.toRadians(a.latitude)).coerceAtLeast(0.1)
        val bx = (b.longitude - a.longitude) * mPerLon
        val by = (b.latitude - a.latitude) * mPerLat
        val px = (p.longitude - a.longitude) * mPerLon
        val py = (p.latitude - a.latitude) * mPerLat
        val len2 = bx * bx + by * by
        if (len2 <= 1e-9) return hypot(px, py)
        val t = ((px * bx + py * by) / len2).coerceIn(0.0, 1.0)
        return hypot(px - bx * t, py - by * t)
    }

    private val malaysianTollRefs = setOf(
        "E1", "E2", "E3", "E5", "E6", "E7", "E8", "E9", "E10", "E11", "E12", "E13",
        "E14", "E15", "E17", "E18", "E19", "E20", "E21", "E22", "E23", "E25", "E26",
        "E27", "E28", "E29", "E30", "E31", "E32", "E33", "E35", "E36", "E38", "E39",
    )

    private val malaysianTollKeywords = listOf(
        "PLAZA TOL", "LEBUHRAYA UTARA-SELATAN", "UTARA - SELATAN", "PLUS",
        "DUKE", "DUTA - ULU KELANG", "DUTA–ULU KELANG",
        "LATAR", "KUALA LUMPUR - KUALA SELANGOR",
        "KESAS", "LEBUHRAYA SHAH ALAM",
        "LDP", "DAMANSARA - PUCHONG", "DAMANSARA–PUCHONG",
        "SPRINT", "AKLEH", "AMPANG - KUALA LUMPUR",
        "MEX", "LEBUHRAYA MAJU", "MAJU EXPRESSWAY",
        "NPE", "PANTAI BARU",
        "SILK", "LINGKARAN KAJANG",
        "LEKAS", "KAJANG - SEREMBAN",
        "SKVE", "LEMBAH KLANG SELATAN",
        "NKVE", "LEMBAH KLANG BARU",
        "SUKE", "SPE", "SETIAWANGSA - PANTAI",
        "SMART", "TEROWONG SMART",
        "EKVE", "WCE", "PANTAI BARAT",
        "BESRAYA", "SUNGAI BESI",
        "GRAND SAGA", "CHERAS - KAJANG",
        "LKSA", "KEMUNING - SHAH ALAM",
        "ELITE", "HUBUNGAN TENGAH",
        "GUTHRIE", "KORIDOR GUTHRIE",
        "KARAK", "LPT", "PANTAI TIMUR",
    )

    private fun isMalaysianTollRoad(ref: String, name: String): Boolean {
        val refs = ref.uppercase().split(';', ',', ' ').map { it.trim() }
        if (refs.any { it in malaysianTollRefs }) return true
        val upperName = name.uppercase()
        return malaysianTollKeywords.any { upperName.contains(it) }
    }

    private fun hasTollIntersection(intersections: JSONArray?): Boolean =
        hasClassIntersection(intersections, "toll")

    private fun hasClassIntersection(intersections: JSONArray?, targetClass: String): Boolean {
        if (intersections == null) return false
        for (i in 0 until intersections.length()) {
            val classes = intersections.optJSONObject(i)?.optJSONArray("classes") ?: continue
            if (jsonArrayContains(classes, targetClass)) return true
        }
        return false
    }

    private fun enrichRoutesWithTolls(routes: List<OsmRoute>): List<OsmRoute> {
        if (routes.isEmpty()) return routes
        return routes.map { route ->
            val tolledKm = route.steps.filter { it.hasTollClass }.sumOf { it.distanceM } / 1000.0
            var segmentCount = 0
            var inTollSegment = false
            val refs = mutableListOf<String>()
            for (st in route.steps) {
                if (st.hasTollClass && st.distanceM >= 50.0) {
                    if (!inTollSegment) {
                        segmentCount++
                        inTollSegment = true
                    }
                    st.roadRef.split(';', ',').map { it.trim() }.filter { it.isNotBlank() }.forEach { r ->
                        if (r.uppercase() in malaysianTollRefs && r !in refs) refs.add(r)
                    }
                } else if (!st.hasTollClass && st.distanceM >= 150.0) {
                    inTollSegment = false
                }
            }

            val estimatedRm = when {
                tolledKm < 0.5 -> 0.0
                segmentCount <= 1 && tolledKm < 5.0 -> 2.50
                tolledKm >= 15.0 -> max(segmentCount * 2.0, tolledKm * 0.13)
                else -> max(segmentCount * 2.30, tolledKm * 0.14)
            }
            val roundedRm = kotlin.math.round(estimatedRm * 10.0) / 10.0
            android.util.Log.i(
                "KommuNav",
                "Toll analysis ${route.label}: segments=$segmentCount tolledKm=%.1f rm=%.2f refs=$refs".format(tolledKm, roundedRm),
            )

            route.copy(
                tollSummary = TollSummary(
                    tollCount = if (tolledKm >= 0.5) max(1, segmentCount) else 0,
                    tolledKm = tolledKm,
                    plazaNames = refs,
                    estimatedRm = roundedRm,
                )
            )
        }
    }

    /** Shortest distance from a point to a polyline (equirectangular; enough for corridor filters). */
    fun distanceToPolylineMeters(points: List<RoutePoint>, lat: Double, lon: Double): Double {
        if (points.isEmpty()) return Double.MAX_VALUE
        if (points.size == 1) return distanceMeters(lat, lon, points[0].latitude, points[0].longitude)
        val mPerLat = 111320.0
        val mPerLon = 111320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.1)
        var best = Double.MAX_VALUE
        for (i in 0 until points.size - 1) {
            val ax = (points[i].longitude - lon) * mPerLon
            val ay = (points[i].latitude - lat) * mPerLat
            val dx = (points[i + 1].longitude - points[i].longitude) * mPerLon
            val dy = (points[i + 1].latitude - points[i].latitude) * mPerLat
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 1e-6) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val off = hypot(ax + dx * t, ay + dy * t)
            if (off < best) best = off
        }
        return best
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    /**
     * Parses an OpenStreetMap `maxspeed` tag into km/h (display-only advisory).
     * Handles numeric strings (`"60"`), unit suffixes (`"60 km/h"`, `"60kph"`),
     * and common Malaysian symbolic tags (`"MY:national"`, `"MY:motorway"`, etc.).
     */
    fun parseOsmMaxSpeedKph(raw: String?): Int? {
        val s = raw?.trim()?.lowercase() ?: return null
        if (s.isEmpty() || s == "none" || s == "signals" || s == "variable" || s == "walk") return null
        when (s) {
            "my:motorway", "my:expressway" -> return 110
            "my:national", "my:rural" -> return 90
            "my:urban", "my:city" -> return 60
        }
        val match = Regex("""^(\d{1,3})(?:\s*(?:km/h|kph|kmh))?$""").matchEntire(s) ?: return null
        val value = match.groupValues[1].toIntOrNull() ?: return null
        return value.takeIf { it in 10..150 }
    }

    /**
     * Lightweight, non-blocking Overpass lookup for the nearest road `maxspeed` tag.
     * Uses a 4s timeout and returns `null` on any error or timeout so routing is never blocked.
     */
    suspend fun fetchSpeedLimitKph(lat: Double, lon: Double): Int? = withContext(Dispatchers.IO) {
        try {
            val query = "[out:json][timeout:4];way(around:25,$lat,$lon)[highway][maxspeed];out tags 1;"
            val url = "https://overpass-api.de/api/interpreter".toHttpUrl().newBuilder()
                .addQueryParameter("data", query)
                .build()
            val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            overpassClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                val elements = JSONObject(body).optJSONArray("elements") ?: return@withContext null
                for (i in 0 until elements.length()) {
                    val tags = elements.optJSONObject(i)?.optJSONObject("tags") ?: continue
                    parseOsmMaxSpeedKph(tags.optString("maxspeed", null))?.let { return@withContext it }
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
