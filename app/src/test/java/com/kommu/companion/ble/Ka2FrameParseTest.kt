package com.kommu.companion.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Ka2FrameParseTest {
    @Test
    fun speedLimitKeysPresentAreParsed() {
        val frame = parseSpeedLimitFrame(
            mapOf("speedLimitKph" to 90, "appliedCapKph" to 95, "speedLimitActive" to true)
        )
        assertEquals(90, frame.speedLimitKph)
        assertEquals(95, frame.appliedCapKph)
        assertTrue(frame.speedLimitActive)
    }

    @Test
    fun absentSpeedLimitKeysAreCleared() {
        val frame = parseSpeedLimitFrame(mapOf("vMps" to 12.0))
        assertNull(frame.speedLimitKph)
        assertNull(frame.appliedCapKph)
        assertFalse(frame.speedLimitActive)
    }

    @Test
    fun zeroCapIsTreatedAsAbsent() {
        val frame = parseSpeedLimitFrame(mapOf("speedLimitKph" to 90, "appliedCapKph" to 0, "speedLimitActive" to true))
        assertEquals(90, frame.speedLimitKph)
        assertNull(frame.appliedCapKph)
        assertFalse(frame.speedLimitActive)
    }

    @Test
    fun diagMapIsParsed() {
        val diag = parseDiagMap(
            mapOf(
                "commit" to "d1c6b2409",
                "dirty" to 0,
                "pandaFw" to "DEV-21df61f1-DEBUG",
                "pandaFaults" to 0,
                "pandaFaultStatus" to "0",
                "safetyMode" to "19",
                "txBlocked" to 0,
                "controlsAllowed" to true,
                "heartbeatLost" to false,
                "modelBackend" to "rknn",
                "modelSha" to "e075747c74ed35d2",
                "modelLoadSeconds" to 1.2,
                "modelName" to "ka2/vision_fp16.rknn.gz+policy_additive_mask.rknn.gz",
                "modeldRssMb" to 384.2,
                "frameDropPerc" to 0.4,
                "droppedFrames" to 7,
                "madsActive" to true,
                "madsEnabled" to true,
                "madsState" to "enabled",
                "latestRoute" to "/data/media/0/realdata/2026-12-26--09-10-00",
            )
        )
        assertNotNull(diag)
        diag!!
        assertEquals("d1c6b2409", diag.commit)
        assertEquals(0, diag.pandaFaults)
        assertEquals("19", diag.safetyMode)
        assertEquals(true, diag.controlsAllowed)
        assertEquals("rknn", diag.modelBackend)
        assertTrue(diag.modelSha.startsWith("e075747c"))
        assertEquals(1.2, diag.modelLoadSeconds, 0.0001)
        assertEquals("ka2/vision_fp16.rknn.gz+policy_additive_mask.rknn.gz", diag.modelName)
        assertEquals(384.2, diag.modeldRssMb, 0.0001)
        assertEquals(0.4, diag.frameDropPerc, 0.0001)
        assertEquals(7, diag.droppedFrames)
        assertEquals(true, diag.madsActive)
        assertEquals(true, diag.madsEnabled)
        assertEquals("enabled", diag.madsState)
    }

    @Test
    fun missingDiagYieldsNull() {
        assertNull(parseDiagMap(null))
        assertNull(parseDiagMap(emptyMap<String, Any?>()))
    }

    @Test
    fun driveModeCandidatesAreParsed() {
        val cand = parseDriveModeCandidates(mapOf("752.6.6" to 1, "427.3.4" to 0, "520.1.3" to true))
        assertEquals(mapOf("752.6.6" to true, "427.3.4" to false, "520.1.3" to true), cand)
        assertTrue(parseDriveModeCandidates(null).isEmpty())
    }

    @Test
    fun diagDirtyBoolIsParsed() {
        // Firmware sends a msgpack bool; int("dirty") used to swallow it and always report 0.
        assertEquals(1, parseDiagMap(mapOf("commit" to "abc", "dirty" to true))!!.dirty)
        assertEquals(0, parseDiagMap(mapOf("commit" to "abc", "dirty" to false))!!.dirty)
        assertEquals(1, parseDiagMap(mapOf("commit" to "abc", "dirty" to 1))!!.dirty)
    }

    @Test
    fun gpsPositionReadsFirmwareFieldNames() {
        val pos = parseGpsPosition(
            mapOf(
                "latitude" to 3.1,
                "longitude" to 101.6,
                "horizontalAccuracyM" to 7.5,
                "hasFix" to false,
                "speedMps" to 12.0,
                "unixTimestampMillis" to 1_700_000_000_000L,
            )
        )!!
        assertEquals(7.5, pos.accuracyM!!, 0.0001)
        assertFalse(pos.hasFix)
        assertEquals(12.0, pos.speedMps!!, 0.0001)
        assertEquals(1_700_000_000_000L, pos.timestampMs)
        assertTrue(parseGpsPosition(mapOf("latitude" to 3.1, "longitude" to 101.6))!!.hasFix)
    }

    @Test
    fun navControlOverridesComeFromBooleans() {
        val nc = parseNavControl(mapOf("gasPressed" to true, "brakePressed" to false, "steeringPressed" to false))!!
        assertEquals("gas", nc.overrides)
        assertEquals("steer+brake", parseNavControl(mapOf("steeringPressed" to true, "brakePressed" to true))!!.overrides)
        assertEquals("none", parseNavControl(mapOf("shouldStop" to false))!!.overrides)
    }
}
