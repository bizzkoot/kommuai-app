package com.kommu.companion.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SteerLimitAlertTest {
    private val step = 0.00008983 // ~10 m at the equator

    private fun points(vararg deltas: Double): List<RoutePoint> {
        var lat = 3.0
        var lon = 101.0
        val out = mutableListOf(RoutePoint(lat, lon))
        for (d in deltas) {
            lat += d * step
            out.add(RoutePoint(lat, lon))
        }
        return out
    }

    private fun cum(points: List<RoutePoint>): DoubleArray =
        DoubleArray(points.size) { i -> i * 10.0 }

    @Test
    fun straightRoadNeverWarns() {
        val pts = points(1.0, 1.0, 1.0, 1.0)
        val profile = SteerLimitAlert.curvatureProfile(pts, cum(pts))
        val (maxCurv, _) = SteerLimitAlert.maxCurvatureAhead(profile, cum(pts), 0.0, 50.0)
        val warn = SteerLimitAlert.warning(16.7, maxCurv, 30.0, "0", engaged = true)
        assertNull(warn)
    }

    @Test
    fun sharpCornerWarnsAndGoesUrgent() {
        // 10 m east then 10 m north: ~90 degree corner.
        val pts = listOf(
            RoutePoint(3.0, 101.0),
            RoutePoint(3.0, 101.0 + step),
            RoutePoint(3.0 + step, 101.0 + step),
            RoutePoint(3.0 + 2 * step, 101.0 + step),
        )
        val rc = cum(pts)
        val profile = SteerLimitAlert.curvatureProfile(pts, rc)
        val (maxCurv, idx) = SteerLimitAlert.maxCurvatureAhead(profile, rc, 2.0, 45.0)
        assertEquals(1, idx)
        val early = SteerLimitAlert.warning(16.7, maxCurv, 80.0, idx.toString(), engaged = true)
        assertNotNull(early)
        assertEquals("TAKE OVER STEERING", early!!.text)
        assertEquals(false, early.urgent)
        val urgent = SteerLimitAlert.warning(16.7, maxCurv, 20.0, idx.toString(), engaged = true)
        assertEquals(true, urgent!!.urgent)
    }

    @Test
    fun slowCornerDoesNotWarn() {
        val pts = listOf(
            RoutePoint(3.0, 101.0),
            RoutePoint(3.0, 101.0 + step),
            RoutePoint(3.0 + step, 101.0 + step),
            RoutePoint(3.0 + 2 * step, 101.0 + step),
        )
        val rc = cum(pts)
        val profile = SteerLimitAlert.curvatureProfile(pts, rc)
        val (maxCurv, _) = SteerLimitAlert.maxCurvatureAhead(profile, rc, 2.0, 45.0)
        // 10 km/h (2.78 m/s) on ~0.157 1/m corner is below the 1.5 m/s^2 warning threshold.
        assertNull(SteerLimitAlert.warning(2.78, maxCurv, 40.0, "1", engaged = true))
    }

    @Test
    fun fastGentleHighwayCurveDoesNotWarn() {
        // R ~333 m (curvature ~0.003), 80 km/h (22.2 m/s) -> ~1.48 m/s^2.
        assertNull(SteerLimitAlert.warning(22.2, 0.003, 100.0, "0", engaged = true))
    }

    @Test
    fun loggedEpsSaturationCornerWarnsBelowClipLimit() {
        // From route 09-14-44 at 17:24:17: 44 km/h, dcurv ~0.0154, steering lagged 32 deg.
        val warn = SteerLimitAlert.warning(12.2, 0.0154, 20.0, "7", engaged = true)
        assertNotNull(warn)
        assertEquals(true, warn!!.urgent)
    }

    @Test
    fun sensitivityPresetsAdjustSharpCornerThreshold() {
        // Curvature 0.012 (R ~83 m) at 11.0 m/s (~40 km/h) -> latAccel = 1.452 m/s^2
        assertNotNull(
            SteerLimitAlert.warning(11.0, 0.012, 30.0, "c", engaged = true, sensitivity = SteerAlertSensitivity.CONSERVATIVE)
        )
        assertNull(
            SteerLimitAlert.warning(11.0, 0.012, 30.0, "c", engaged = true, sensitivity = SteerAlertSensitivity.STANDARD)
        )
        assertNull(
            SteerLimitAlert.warning(11.0, 0.012, 30.0, "c", engaged = true, sensitivity = SteerAlertSensitivity.RELAXED)
        )
        // At 13.0 m/s (~47 km/h) -> latAccel = 2.028 m/s^2 -> exceeds RELAXED (1.9)
        assertNotNull(
            SteerLimitAlert.warning(13.0, 0.012, 30.0, "c", engaged = true, sensitivity = SteerAlertSensitivity.RELAXED)
        )
    }

    @Test
    fun highSpeedCeilingRemainsHardCappedForRelaxed() {
        // Curvature 0.004 (gentle sweeper), 25.0 m/s (90 km/h) -> latAccel = 2.5 m/s^2 > 2.4 ceiling
        val warn = SteerLimitAlert.warning(
            25.0, 0.004, 60.0, "h", engaged = true, sensitivity = SteerAlertSensitivity.RELAXED,
        )
        assertNotNull(warn)
    }

    @Test
    fun parseOsmMaxSpeedHandlesCommonMalaysianFormats() {
        assertEquals(60, MalaysiaOsmClient.parseOsmMaxSpeedKph("60"))
        assertEquals(80, MalaysiaOsmClient.parseOsmMaxSpeedKph("80 km/h"))
        assertEquals(110, MalaysiaOsmClient.parseOsmMaxSpeedKph("110kph"))
        assertEquals(90, MalaysiaOsmClient.parseOsmMaxSpeedKph("MY:national"))
        assertEquals(110, MalaysiaOsmClient.parseOsmMaxSpeedKph("MY:motorway"))
        assertEquals(110, MalaysiaOsmClient.parseOsmMaxSpeedKph("MY:expressway"))
        assertEquals(60, MalaysiaOsmClient.parseOsmMaxSpeedKph("MY:urban"))
        assertEquals(90, MalaysiaOsmClient.parseOsmMaxSpeedKph("MY:rural"))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph(null))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph(""))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph("none"))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph("signals"))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph("999"))
        assertNull(MalaysiaOsmClient.parseOsmMaxSpeedKph("0"))
    }
}
