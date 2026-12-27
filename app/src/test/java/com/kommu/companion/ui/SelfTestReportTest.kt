package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DiagState
import org.junit.Assert.assertEquals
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
            "split" to encodeVerifyEntry(VerifyStatus.PASS, "rknn_split"),
            "rss" to encodeVerifyEntry(VerifyStatus.FAIL, "grew 200 MB/h"),
            "drops" to encodeVerifyEntry(VerifyStatus.NONE, ""),
        )
        val lines = buildVerifyReport(entries).lines()
        assertEquals(BUILD_VERIFY_ITEMS.size, lines.size)
        assertTrue(lines.any { it == "[PASS] Split RKNN backend is live — rknn_split" })
        assertTrue(lines.any { it == "[FAIL] modeld RSS stays flat — grew 200 MB/h" })
        assertTrue(lines.any { it.startsWith("[TODO] Few frame drops") })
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
