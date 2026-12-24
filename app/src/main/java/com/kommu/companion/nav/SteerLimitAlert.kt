package com.kommu.companion.nav

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

enum class SteerAlertSensitivity(val label: String, val warnLatAccelMps2: Double) {
    CONSERVATIVE("Conservative", 1.2),
    STANDARD("Standard", 1.5),
    RELAXED("Relaxed", 1.9),
}

data class SteerTakeoverWarning(
    val text: String,
    val detail: String,
    val urgent: Boolean,
    val phrase: String,
    val key: String,
)

/**
 * Advisory only: warns when a corner ahead is likely beyond KA2's lateral authority.
 *
 * 2026-12-22 drive logs (routes 23-05-04 and 09-14-44) show the real bottleneck is
 * DNGA EPS torque saturation at 255 + steering-angle slew lag, not just the 3.0 m/s^2
 * clip_curvature cap: turns at 37-53 km/h with desired curvature 0.011-0.0154
 * (1.7-2.5 m/s^2) saturated torque for 1.8-3.5 s and achieved only 30-60% of the
 * requested curvature while steering angle lagged 15-32 deg. So warn at ~1.5 m/s^2
 * for genuinely sharp bends (R <= ~125 m), while keeping 2.4 m/s^2 for fast sweeps.
 */
object SteerLimitAlert {
    const val KA2_MAX_LAT_ACCEL_MPS2 = 3.0
    const val WARN_LAT_ACCEL_MPS2 = 1.5
    private const val SHARP_CURVATURE = 0.008 // R <= ~125 m
    private const val HIGH_SPEED_LAT_ACCEL_MPS2 = 2.4
    private const val MIN_SPEED_MPS = 2.5
    private const val MIN_CURVATURE = 0.002 // ~500 m radius
    private const val HORIZON_SECONDS = 6.0
    private const val HORIZON_MIN_M = 45.0
    private const val HORIZON_MAX_M = 240.0
    private const val URGENT_ETA_SEC = 2.5

    /** Per-vertex curvature (1/m) from the route geometry headings. */
    fun curvatureProfile(points: List<RoutePoint>, routeCum: DoubleArray): DoubleArray {
        val n = points.size
        val out = DoubleArray(n)
        if (n < 3 || routeCum.size != n) return out
        for (i in 1 until n - 1) {
            val h1 = bearingRad(points[i - 1], points[i])
            val h2 = bearingRad(points[i], points[i + 1])
            var delta = abs(h2 - h1)
            if (delta > Math.PI) delta = 2 * Math.PI - delta
            val ds = 0.5 * ((routeCum[i] - routeCum[i - 1]) + (routeCum[i + 1] - routeCum[i]))
            out[i] = if (ds > 0.1) delta / ds else 0.0
        }
        return out
    }

    /** (max curvature, vertex index) between two cumulative distances along the route. */
    fun maxCurvatureAhead(profile: DoubleArray, routeCum: DoubleArray, fromCum: Double, toCum: Double): Pair<Double, Int> {
        var best = 0.0
        var bestIdx = -1
        if (profile.size != routeCum.size) return 0.0 to -1
        for (i in profile.indices) {
            if (routeCum[i] < fromCum) continue
            if (routeCum[i] > toCum) break
            if (profile[i] > best) {
                best = profile[i]
                bestIdx = i
            }
        }
        return best to bestIdx
    }

    fun warning(
        speedMps: Double,
        maxCurvature: Double,
        cornerDistanceM: Double,
        cornerKey: String,
        engaged: Boolean,
        sensitivity: SteerAlertSensitivity = SteerAlertSensitivity.STANDARD,
    ): SteerTakeoverWarning? {
        if (speedMps < MIN_SPEED_MPS || maxCurvature < MIN_CURVATURE) return null
        val latAccel = speedMps * speedMps * maxCurvature
        val warnLatAccel = sensitivity.warnLatAccelMps2
        val sharpCorner = maxCurvature >= SHARP_CURVATURE && latAccel > warnLatAccel
        if (!sharpCorner && latAccel <= HIGH_SPEED_LAT_ACCEL_MPS2) return null

        val safeKph = floor(sqrt(warnLatAccel / maxCurvature) * 3.6)
            .toInt().coerceAtLeast(10)
        val etaSec = cornerDistanceM / speedMps
        val urgent = etaSec <= URGENT_ETA_SEC
        val text = if (engaged) "TAKE OVER STEERING" else "SHARP TURN AHEAD"
        val detail = "Corner in ${formatDistance(cornerDistanceM)} · slow to ≤ $safeKph km/h"
        val phrase = when {
            engaged && urgent -> "Take over steering now"
            engaged -> "Get ready to take over steering, sharp turn ahead"
            urgent -> "Sharp turn ahead, slow down now"
            else -> "Sharp turn ahead, slow down"
        }
        return SteerTakeoverWarning(
            text = text,
            detail = detail,
            urgent = urgent,
            phrase = phrase,
            key = "$cornerKey:${if (urgent) "urgent" else "early"}",
        )
    }

    fun horizonForSpeed(speedMps: Double): Double =
        (speedMps * HORIZON_SECONDS).coerceIn(HORIZON_MIN_M, HORIZON_MAX_M)

    private fun bearingRad(a: RoutePoint, b: RoutePoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return atan2(y, x)
    }
}
