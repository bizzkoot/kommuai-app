package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DeviceState
import com.kommu.companion.ble.Ka2DiagState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTestReportTest {
    @Test
    fun reportListsDeviceStateAndCandidates() {
        val diag = Ka2DiagState(
            commit = "d1c6b2409",
            dirty = 0,
            pandaFw = "DEV-21df61f1-DEBUG",
            pandaFaults = 0,
            pandaFaultStatus = "0",
            safetyMode = "19",
            txBlocked = 0,
            controlsAllowed = true,
            modelBackend = "rknn",
            modelSha = "e075747c74ed35d2",
            modelLoadSeconds = 1.2,
        )
        val report = buildSelfTestReport(
            diag = diag,
            candidates = mapOf("752.6.6" to true, "427.3.4" to false),
        )
        val lines = report.lines()
        assertTrue(lines[0].startsWith("Device state: commit d1c6b2409 dirty=0"))
        assertTrue(lines[0].contains("safety_mode=19"))
        assertTrue(lines[0].contains("backend=rknn"))
        assertTrue(lines[1] == "Drive mode candidates: 427.3.4=0 752.6.6=1")
        assertEquals("Build checklist:", lines[2])
        assertEquals(BUILD_VERIFY_ITEMS.size, lines.size - 3)
    }

    @Test
    fun deviceStateLineCarriesNewBuildFields() {
        val diag = Ka2DiagState(
            commit = "586a2eedc",
            modelBackend = "rknn_split",
            modelName = "ka2/vision_fp16.rknn.gz+policy_additive_mask.rknn.gz",
            modeldRssMb = 384.2,
            droppedFrames = 7,
            frameDropPerc = 0.4,
            madsState = "enabled",
            madsEnabled = true,
            madsActive = false,
        )
        val line = buildDeviceStateLine(diag)
        assertTrue(line.contains("backend=rknn_split"))
        assertTrue(line.contains("model=ka2/vision_fp16.rknn.gz+policy_additive_mask.rknn.gz"))
        assertTrue(line.contains("modeld_rss_mb=384.2"))
        assertTrue(line.contains("drops=7"))
        assertTrue(line.contains("drop_pct=0.4"))
        assertTrue(line.contains("mads=enabled"))
        assertTrue(line.contains("mads_enabled=true"))
        assertTrue(line.contains("mads_active=false"))
    }

    @Test
    fun verifyEntriesRoundTrip() {
        val encoded = encodeVerifyEntry(VerifyStatus.PASS, "no inner-line hugging")
        val (status, note) = decodeVerifyEntry(encoded)
        assertEquals(VerifyStatus.PASS, status)
        assertEquals("no inner-line hugging", note)
        assertEquals(VerifyStatus.NONE to "", decodeVerifyEntry(null))
        assertEquals(VerifyStatus.NONE to "", decodeVerifyEntry(""))
        assertEquals(VerifyStatus.FAIL, decodeVerifyEntry("FAIL|").first)
    }

    @Test
    fun verifyReportShowsTodoPassFail() {
        val entries = mapOf(
            "torque_ab" to encodeVerifyEntry(VerifyStatus.PASS, "sweepers ok"),
            "lagd" to encodeVerifyEntry(VerifyStatus.FAIL, "still unestimated"),
            "weave" to encodeVerifyEntry(VerifyStatus.NONE, ""),
        )
        val lines = buildVerifyReport(entries).lines()
        assertEquals(BUILD_VERIFY_ITEMS.size, lines.size)
        assertTrue(lines.any { it == "[PASS] LateralController torque A/B drive — sweepers ok" })
        assertTrue(lines.any { it == "[FAIL] lagd lateralDelay fills — still unestimated" })
        assertTrue(lines.any { it.startsWith("[TODO] HighwaySmoothingLevel A/B") })
    }

    @Test
    fun deviceStateLineCarriesLateralLearnerTelemetry() {
        val diag = Ka2DiagState(
            commit = "4fe01e8",
            lateralState = "pidState",
            angleError = 1.25,
            latSaturated = false,
            steerPressed = false,
            steerAuthorityLimited = true,
            ltpValid = true,
            ltpFactor = 0.0,
            ltpFactorRaw = 0.562,
            ltpFriction = 0.0,
            ltpFrictionRaw = 0.286,
            ltpOffset = 0.143,
            ltpCalPerc = 100,
            ltpUseParams = false,
            latDelay = 0.68,
            latDelayStatus = "unestimated",
            latDelayBlocks = 0,
            steerRatio = 19.53,
            stiffnessFactor = 0.999,
            angleOffsetDeg = 0.5,
        )
        val line = buildDeviceStateLine(diag)
        assertTrue(line.contains("lat_state=pidState"))
        assertTrue(line.contains("angle_err=1.25"))
        assertTrue(line.contains("lat_sat=false"))
        assertTrue(line.contains("steer_pressed=false"))
        assertTrue(line.contains("auth_limited=true"))
        assertTrue(line.contains("ltp_valid=true"))
        assertTrue(line.contains("ltp_factor=0.00"))
        assertTrue(line.contains("ltp_factor_raw=0.56"))
        assertTrue(line.contains("ltp_friction_raw=0.286"))
        assertTrue(line.contains("ltp_cal=100%"))
        assertTrue(line.contains("ltp_used=false"))
        assertTrue(line.contains("lat_delay=0.68"))
        assertTrue(line.contains("lat_delay_status=unestimated"))
        assertTrue(line.contains("lat_delay_blocks=0"))
        assertTrue(line.contains("steer_ratio=19.53"))
        assertTrue(line.contains("stiffness=0.999"))
        assertTrue(line.contains("angle_offset=0.50"))
    }

    @Test
    fun torquedPinWarningFiresOnlyWhenPinnedAtBandEdge() {
        assertNull(torquedPinWarning(null))
        assertNull(torquedPinWarning(Ka2DiagState(ltpFactor = 1.75, ltpFactorRaw = 1.75)))
        assertNull(torquedPinWarning(Ka2DiagState(ltpFactor = 1.75, ltpFactorRaw = 1.66)))
        assertNotNull(torquedPinWarning(Ka2DiagState(ltpFactor = 1.225, ltpFactorRaw = 1.10)))
        assertNotNull(torquedPinWarning(Ka2DiagState(ltpFactor = 2.275, ltpFactorRaw = 2.45)))
    }

    @Test
    fun tuneLineAndReportCarryCurrentTune() {
        val dev = Ka2DeviceState(
            lateralController = "torque",
            highwaySmoothingLevel = 30,
            longJerkPct = 50,
            longFollowTimeS = "1.30",
            cornerLookahead = "0.10",
            dngaSteerDeltaUp = "5",
        )
        val tune = buildTuneLine(dev)
        assertEquals("controller=torque smoothing=30 jerk=50% follow=1.30s lookahead=0.10 deltaUp=5 lca=off", tune)
        assertEquals("controller=torque smoothing=30 jerk=50% follow=1.30s lookahead=0.10 deltaUp=5 lca=on",
            buildTuneLine(dev.copy(laneCenteringAssist = true)))
        val report = buildSelfTestReport(diag = null, candidates = emptyMap(), tune = tune)
        assertTrue(report.contains("Tune: controller=torque smoothing=30"))
    }

    @Test
    fun missingDiagAndCandidatesFallBack() {
        val report = buildSelfTestReport(diag = null, candidates = emptyMap())
        assertTrue(report.contains("Device state: unavailable"))
        assertTrue(report.contains("Drive mode candidates: none"))
        assertTrue(report.contains("Build checklist:"))
    }

    @Test
    fun deviceStateLineHandlesMissingDiag() {
        assertTrue(buildDeviceStateLine(null).startsWith("unavailable"))
    }
}
