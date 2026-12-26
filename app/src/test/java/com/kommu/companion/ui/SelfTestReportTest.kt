package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DiagState
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTestReportTest {
    @Test
    fun reportMatchesTobetestedBlock() {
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
            results = mapOf(
                "t1" to SelfTestResult("PASS", "brake+gas ok"),
                "t2" to SelfTestResult("FAIL", "cluster cancelled ACC"),
                "t3" to SelfTestResult("PASS", "limit 90 / cap 90"),
                "t4" to SelfTestResult("PASS", ""),
                "t5" to SelfTestResult("", "stopped late at red light"),
                "t6" to SelfTestResult("PASS", "all good"),
            ),
            t5Output = "engaged stop: 12:31:00",
            t6CheckedCount = 6,
        )
        val lines = report.lines()
        assertTrue(lines[0].startsWith("Device state: commit d1c6b2409 dirty=0"))
        assertTrue(lines[0].contains("safety_mode=19"))
        assertTrue(lines[0].contains("backend=rknn"))
        assertTrue(lines[1] == "Test 1 pedals: PASS — notes: brake+gas ok")
        assertTrue(lines[2] == "Test 2 MADS: FAIL — notes: cluster cancelled ACC")
        assertTrue(lines[3] == "Test 3 speed cap JSON: PASS — notes: limit 90 / cap 90")
        assertTrue(lines[4] == "Test 4 modeld log: PASS — notes: -")
        assertTrue(lines[5] == "Test 5 stop analysis: engaged stop: 12:31:00 + driver impression: stopped late at red light")
        assertTrue(lines[6] == "Test 6 regression: PASS (6/6 items checked) — notes: all good")
    }

    @Test
    fun blankResultsFallBackToPassOrFail() {
        val report = buildSelfTestReport(diag = null, results = emptyMap())
        assertTrue(report.contains("Test 1 pedals: PASS/FAIL — notes: -"))
        assertTrue(report.contains("Test 5 stop analysis: no tool output + driver impression: -"))
        assertTrue(report.contains("Device state: unavailable"))
    }

    @Test
    fun deviceStateLineHandlesMissingDiag() {
        assertTrue(buildDeviceStateLine(null).startsWith("unavailable"))
    }
}
