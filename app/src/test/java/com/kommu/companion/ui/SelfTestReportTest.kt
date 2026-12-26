package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DiagState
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
    }

    @Test
    fun missingDiagAndCandidatesFallBack() {
        val report = buildSelfTestReport(diag = null, candidates = emptyMap())
        assertTrue(report.contains("Device state: unavailable"))
        assertTrue(report.contains("Drive mode candidates: none"))
    }

    @Test
    fun deviceStateLineHandlesMissingDiag() {
        assertTrue(buildDeviceStateLine(null).startsWith("unavailable"))
    }
}
