package com.kommu.companion.ui

import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.expressions.Expression
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

// 3D building scaling: halve OpenFreeMap's render_height and cap it so no tower hides the road.
private const val BUILDING_HEIGHT_SCALE = 0.5f
private const val BUILDING_HEIGHT_CAP_M = 30f

enum class MapAppearanceMode(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromId(id: String?): MapAppearanceMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

data class SunSchedule(
    val isNight: Boolean,
    val sunriseLabel: String,
    val sunsetLabel: String,
)

/**
 * Pure-Kotlin astronomical sunrise/sunset calculation (zenith 90.833°) for the given coordinates.
 * Works fully offline and handles UTC midnight wrap-around (e.g. Malaysia UTC+8).
 */
fun computeSunSchedule(lat: Double, lon: Double, nowMillis: Long = System.currentTimeMillis()): SunSchedule {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMillis }
    val dayOfYear = utcCal.get(Calendar.DAY_OF_YEAR).toDouble()
    val nowUtcHours = utcCal.get(Calendar.HOUR_OF_DAY) +
        utcCal.get(Calendar.MINUTE) / 60.0 +
        utcCal.get(Calendar.SECOND) / 3600.0

    val localTz = TimeZone.getDefault()
    val tzOffsetHours = localTz.getOffset(nowMillis) / 3_600_000.0

    fun calcUtcHour(isSunrise: Boolean): Double? {
        val lngHour = lon / 15.0
        val t = dayOfYear + (((if (isSunrise) 6.0 else 18.0) - lngHour) / 24.0)
        val m = 0.9856 * t - 3.289
        val mRad = m * PI / 180.0
        val l = (m + 1.916 * sin(mRad) + 0.020 * sin(2.0 * mRad) + 282.634).let { ((it % 360.0) + 360.0) % 360.0 }
        val lRad = l * PI / 180.0

        var ra = (atan(0.91764 * tan(lRad)) * 180.0 / PI).let { ((it % 360.0) + 360.0) % 360.0 }
        val lQuadrant = floor(l / 90.0) * 90.0
        val raQuadrant = floor(ra / 90.0) * 90.0
        ra = (ra + (lQuadrant - raQuadrant)) / 15.0

        val sinDec = 0.39782 * sin(lRad)
        val cosDec = cos(asin(sinDec))
        val latRad = lat.coerceIn(-89.9, 89.9) * PI / 180.0
        val cosZenith = cos(90.833 * PI / 180.0)
        val cosH = (cosZenith - sinDec * sin(latRad)) / (cosDec * cos(latRad))
        if (cosH > 1.0 || cosH < -1.0) return null

        val hDeg = acos(cosH) * 180.0 / PI
        val h = (if (isSunrise) 360.0 - hDeg else hDeg) / 15.0
        val localMeanTime = h + ra - 0.06571 * t - 6.622
        return ((localMeanTime - lngHour) % 24.0 + 24.0) % 24.0
    }

    fun formatLocalHour(utcHour: Double): String {
        val localHour = ((utcHour + tzOffsetHours) % 24.0 + 24.0) % 24.0
        val totalMinutes = ((localHour * 60.0) + 0.5).toInt() % (24 * 60)
        return String.format(Locale.US, "%02d:%02d", totalMinutes / 60, totalMinutes % 60)
    }

    val sunriseUtc = calcUtcHour(isSunrise = true)
    val sunsetUtc = calcUtcHour(isSunrise = false)

    if (sunriseUtc == null || sunsetUtc == null) {
        val fallbackLocalHour = ((nowUtcHours + tzOffsetHours) % 24.0 + 24.0) % 24.0
        val night = fallbackLocalHour < 6.5 || fallbackLocalHour >= 19.0
        return SunSchedule(isNight = night, sunriseLabel = "06:30", sunsetLabel = "19:00")
    }

    val isDay = if (sunriseUtc < sunsetUtc) {
        nowUtcHours >= sunriseUtc && nowUtcHours < sunsetUtc
    } else {
        nowUtcHours >= sunriseUtc || nowUtcHours < sunsetUtc
    }
    return SunSchedule(
        isNight = !isDay,
        sunriseLabel = formatLocalHour(sunriseUtc),
        sunsetLabel = formatLocalHour(sunsetUtc),
    )
}

enum class MapColorTheme(val id: String, val label: String) {
    DEFAULT("default", "Default"),
    BALANCED_SLATE("balanced_slate", "Balanced Slate"),
    COCKPIT_CYAN("cockpit_cyan", "Cockpit Cyan"),
    WARM_OLED("warm_oled", "Warm OLED");

    companion object {
        fun fromId(id: String?): MapColorTheme =
            entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

private data class MapPalette(
    val background: String,
    val water: String,
    val residential: String,
    val park: String,
    val building: String,
    val buildingOutline: String,
    val minorRoad: String,
    val roadCasing: String,
    val majorRoadInner: String,
    val majorRoadCasing: String,
    val motorwayInner: String,
    val motorwayCasing: String,
    val railway: String,
    val boundary: String,
    val roadLabel: String,
    val roadLabelHalo: String,
    val motorwayLabel: String,
    val placeLabel: String,
    val placeLabelHalo: String,
    val waterLabel: String,
)

private fun paletteFor(darkMode: Boolean, theme: MapColorTheme): MapPalette? {
    if (theme == MapColorTheme.DEFAULT) return null
    return if (darkMode) {
        when (theme) {
            MapColorTheme.BALANCED_SLATE -> MapPalette(
                background = "#131C2A",
                water = "#0D243C",
                residential = "#172233",
                park = "#142923",
                building = "#1A2638",
                buildingOutline = "#25344A",
                minorRoad = "#2F3F56",
                roadCasing = "#182230",
                majorRoadInner = "#425775",
                majorRoadCasing = "#202C3D",
                motorwayInner = "#B88A44",
                motorwayCasing = "#232B38",
                railway = "#36465C",
                boundary = "#3D4F69",
                roadLabel = "#DCE5F0",
                roadLabelHalo = "#0F1724",
                motorwayLabel = "#FFF4DC",
                placeLabel = "#E6EDF5",
                placeLabelHalo = "#0F1724",
                waterLabel = "#6FA4D4",
            )
            MapColorTheme.COCKPIT_CYAN -> MapPalette(
                background = "#0E131B",
                water = "#0A1E30",
                residential = "#121923",
                park = "#112829",
                building = "#18202C",
                buildingOutline = "#243040",
                minorRoad = "#3C4A5E",
                roadCasing = "#151D28",
                majorRoadInner = "#596D88",
                majorRoadCasing = "#1E2735",
                motorwayInner = "#3E6E8E",
                motorwayCasing = "#73B3D9",
                railway = "#38485C",
                boundary = "#3B4B61",
                roadLabel = "#F0F4F8",
                roadLabelHalo = "#0B1017",
                motorwayLabel = "#E8F6FF",
                placeLabel = "#F5F8FC",
                placeLabelHalo = "#0B1017",
                waterLabel = "#6FB8D9",
            )
            MapColorTheme.WARM_OLED -> MapPalette(
                background = "#0B0E12",
                water = "#0C1B26",
                residential = "#10141A",
                park = "#13261E",
                building = "#151920",
                buildingOutline = "#222731",
                minorRoad = "#353B45",
                roadCasing = "#14181F",
                majorRoadInner = "#4D5563",
                majorRoadCasing = "#1D2129",
                motorwayInner = "#A6722E",
                motorwayCasing = "#D19847",
                railway = "#343A45",
                boundary = "#393F4A",
                roadLabel = "#EFE8DA",
                roadLabelHalo = "#090C10",
                motorwayLabel = "#FFF1D6",
                placeLabel = "#F4EEE1",
                placeLabelHalo = "#090C10",
                waterLabel = "#6E9AB5",
            )
            MapColorTheme.DEFAULT -> null
        }
    } else {
        when (theme) {
            MapColorTheme.BALANCED_SLATE -> MapPalette(
                background = "#ECEFF3",
                water = "#A7CBE8",
                residential = "#E3E7ED",
                park = "#C8E6C9",
                building = "#D3DBE5",
                buildingOutline = "#BAC4D1",
                minorRoad = "#FFFFFF",
                roadCasing = "#B6C2D1",
                majorRoadInner = "#FFF4C4",
                majorRoadCasing = "#C7B57E",
                motorwayInner = "#F4B942",
                motorwayCasing = "#B87E1E",
                railway = "#9AA6B5",
                boundary = "#8C9AAF",
                roadLabel = "#1E293B",
                roadLabelHalo = "#FFFFFF",
                motorwayLabel = "#3B2806",
                placeLabel = "#0F172A",
                placeLabelHalo = "#FFFFFF",
                waterLabel = "#2B6A99",
            )
            MapColorTheme.COCKPIT_CYAN -> MapPalette(
                background = "#E8EEF5",
                water = "#9DCBE3",
                residential = "#DFE7F0",
                park = "#BFE6DD",
                building = "#CBD5E1",
                buildingOutline = "#AEBBCB",
                minorRoad = "#FFFFFF",
                roadCasing = "#94A3B8",
                majorRoadInner = "#DCEBFA",
                majorRoadCasing = "#7C9BB8",
                motorwayInner = "#3898C9",
                motorwayCasing = "#206E96",
                railway = "#7F93AB",
                boundary = "#6C8199",
                roadLabel = "#0F172A",
                roadLabelHalo = "#F8FAFC",
                motorwayLabel = "#FFFFFF",
                placeLabel = "#0B1220",
                placeLabelHalo = "#F8FAFC",
                waterLabel = "#1B5E80",
            )
            MapColorTheme.WARM_OLED -> MapPalette(
                background = "#F2EDE4",
                water = "#B0CED6",
                residential = "#EAE3D7",
                park = "#D1E0C8",
                building = "#DDD5C7",
                buildingOutline = "#C5BBA9",
                minorRoad = "#FFFDF8",
                roadCasing = "#C4B9A7",
                majorRoadInner = "#F4E4C1",
                majorRoadCasing = "#C7AF82",
                motorwayInner = "#D98A3C",
                motorwayCasing = "#9E5E1E",
                railway = "#9E9382",
                boundary = "#9C8F7C",
                roadLabel = "#2C241B",
                roadLabelHalo = "#FAF6EF",
                motorwayLabel = "#FFF8EB",
                placeLabel = "#231B13",
                placeLabelHalo = "#FAF6EF",
                waterLabel = "#386875",
            )
            MapColorTheme.DEFAULT -> null
        }
    }
}

/**
 * Stops tall 3D buildings from swallowing the road ahead at the 60 deg nav tilt.
 *
 * MapLibre cannot clip extrusions against a car-centred sphere (no `clip` layer property, and
 * `within` only supports point/line features), so the heights are scaled and capped and the
 * extrusions fade out as the camera closes in. Must run on EVERY style load, including the
 * DEFAULT theme that [applyMapColorTheme] bails out of.
 */
fun applyBuildingHeightLimit(style: Style) {
    val layer = style.getLayer("building-3d") as? FillExtrusionLayer ?: return
    layer.setProperties(
        PropertyFactory.fillExtrusionHeight(
            Expression.min(
                Expression.product(Expression.get("render_height"), Expression.literal(BUILDING_HEIGHT_SCALE)),
                Expression.literal(BUILDING_HEIGHT_CAP_M),
            )
        ),
        PropertyFactory.fillExtrusionBase(
            Expression.min(
                Expression.product(Expression.get("render_min_height"), Expression.literal(BUILDING_HEIGHT_SCALE)),
                Expression.literal(BUILDING_HEIGHT_CAP_M),
            )
        ),
        // Nav zooms are 17.2 (stopped) / 16.7 (crawl) / 16.0 / 15.0 (highway): the two slow zones
        // end up flat, the highway view keeps the skyline.
        PropertyFactory.fillExtrusionOpacity(
            Expression.interpolate(
                Expression.linear(),
                Expression.zoom(),
                Expression.stop(16.0, 0.8f),
                Expression.stop(17.0, 0.0f),
            )
        ),
    )
}

/**
 * Restyles an already-loaded OpenFreeMap `dark` or `liberty` MapLibre [Style] in place.
 * Leaves `DEFAULT` untouched so callers only reload the style when reverting to Default.
 */
fun applyMapColorTheme(style: Style, darkMode: Boolean, theme: MapColorTheme) {
    applyBuildingHeightLimit(style)
    val p = paletteFor(darkMode, theme) ?: return

    style.layers.forEach { layer ->
        val id = layer.id
        when (layer) {
            is BackgroundLayer -> {
                layer.setProperties(PropertyFactory.backgroundColor(p.background))
            }

            is FillLayer -> when (id) {
                "water" -> layer.setProperties(PropertyFactory.fillColor(p.water))
                "landuse_residential" -> layer.setProperties(
                    PropertyFactory.fillColor(p.residential),
                    PropertyFactory.fillOpacity(if (darkMode) 0.7f else 0.85f),
                )
                "park", "landuse_park", "landcover_grass", "landuse_pitch" -> layer.setProperties(
                    PropertyFactory.fillColor(p.park),
                    PropertyFactory.fillOpacity(if (darkMode) 0.9f else 0.95f),
                )
                "landcover_wood" -> layer.setProperties(
                    PropertyFactory.fillColor(p.park),
                    PropertyFactory.fillOpacity(if (darkMode) 0.45f else 0.6f),
                )
                "building" -> layer.setProperties(
                    PropertyFactory.fillColor(p.building),
                    PropertyFactory.fillOutlineColor(p.buildingOutline),
                )
            }

            is FillExtrusionLayer -> {
                if (id == "building-3d") {
                    layer.setProperties(PropertyFactory.fillExtrusionColor(p.building))
                }
            }

            is LineLayer -> {
                when {
                    // OpenFreeMap `dark` road layers
                    id == "highway_minor" -> layer.setProperties(
                        PropertyFactory.lineColor(p.minorRoad),
                        PropertyFactory.lineOpacity(1f),
                    )
                    id == "highway_path" -> layer.setProperties(
                        PropertyFactory.lineColor(p.roadCasing),
                        PropertyFactory.lineOpacity(0.85f),
                    )
                    id == "highway_major_casing" -> layer.setProperties(
                        PropertyFactory.lineColor(p.majorRoadCasing),
                        PropertyFactory.lineOpacity(1f),
                    )
                    id == "highway_major_inner" || id == "highway_major_subtle" -> layer.setProperties(
                        PropertyFactory.lineColor(p.majorRoadInner),
                        PropertyFactory.lineOpacity(1f),
                    )
                    id == "highway_motorway_casing" -> layer.setProperties(
                        PropertyFactory.lineColor(p.motorwayCasing),
                        PropertyFactory.lineOpacity(1f),
                    )
                    id == "highway_motorway_inner" || id == "highway_motorway_subtle" -> layer.setProperties(
                        PropertyFactory.lineColor(p.motorwayInner),
                        PropertyFactory.lineOpacity(1f),
                    )

                    // OpenFreeMap `liberty` road & bridge layers
                    id == "road_minor_casing" || id == "bridge_street_casing" || id == "road_service_track_casing" || id == "bridge_service_track_casing" -> layer.setProperties(
                        PropertyFactory.lineColor(p.roadCasing),
                    )
                    id == "road_minor" || id == "bridge_street" || id == "road_service_track" || id == "bridge_service_track" -> layer.setProperties(
                        PropertyFactory.lineColor(p.minorRoad),
                    )
                    id == "road_secondary_tertiary_casing" || id == "bridge_secondary_tertiary_casing" || id == "road_trunk_primary_casing" || id == "bridge_trunk_primary_casing" || id == "road_link_casing" || id == "bridge_link_casing" -> layer.setProperties(
                        PropertyFactory.lineColor(p.majorRoadCasing),
                    )
                    id == "road_secondary_tertiary" || id == "bridge_secondary_tertiary" || id == "road_trunk_primary" || id == "bridge_trunk_primary" || id == "road_link" || id == "bridge_link" -> layer.setProperties(
                        PropertyFactory.lineColor(p.majorRoadInner),
                    )
                    id == "road_motorway_casing" || id == "bridge_motorway_casing" || id == "road_motorway_link_casing" || id == "bridge_motorway_link_casing" -> layer.setProperties(
                        PropertyFactory.lineColor(p.motorwayCasing),
                    )
                    id == "road_motorway" || id == "bridge_motorway" || id == "road_motorway_link" || id == "bridge_motorway_link" -> layer.setProperties(
                        PropertyFactory.lineColor(p.motorwayInner),
                    )

                    id == "waterway" || id == "waterway_river" || id == "waterway_other" || id == "waterway_tunnel" -> layer.setProperties(
                        PropertyFactory.lineColor(p.water),
                    )
                    id.startsWith("railway") || id.contains("_rail") -> layer.setProperties(
                        PropertyFactory.lineColor(p.railway),
                    )
                    id.startsWith("boundary") -> layer.setProperties(
                        PropertyFactory.lineColor(p.boundary),
                    )
                }
            }

            is SymbolLayer -> {
                when {
                    id == "highway_name_other" || id == "highway-name-minor" || id == "highway-name-path" -> layer.setProperties(
                        PropertyFactory.textColor(p.roadLabel),
                        PropertyFactory.textHaloColor(p.roadLabelHalo),
                        PropertyFactory.textHaloWidth(1.6f),
                    )
                    id == "highway_name_motorway" || id == "highway-name-major" -> layer.setProperties(
                        PropertyFactory.textColor(p.motorwayLabel),
                        PropertyFactory.textHaloColor(p.roadLabelHalo),
                        PropertyFactory.textHaloWidth(1.8f),
                    )
                    id.startsWith("place_") || id.startsWith("label_") -> layer.setProperties(
                        PropertyFactory.textColor(p.placeLabel),
                        PropertyFactory.textHaloColor(p.placeLabelHalo),
                        PropertyFactory.textHaloWidth(1.5f),
                    )
                    id.startsWith("water_name") || id == "waterway_line_label" -> layer.setProperties(
                        PropertyFactory.textColor(p.waterLabel),
                        PropertyFactory.textHaloColor(p.placeLabelHalo),
                        PropertyFactory.textHaloWidth(1.3f),
                    )
                }
            }
        }
    }
}
