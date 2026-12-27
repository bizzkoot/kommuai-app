package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DiagState

internal fun buildDeviceStateLine(diag: Ka2DiagState?): String {
    if (diag == null) return "unavailable (KA2 firmware has no diag support)"
    return buildString {
        append("commit ${diag.commit.ifBlank { "?" }}")
        append(" dirty=${diag.dirty}")
        if (diag.pandaFw.isNotBlank()) append(" panda=${diag.pandaFw}")
        diag.pandaFaults?.let { append(" faults=$it") }
        if (diag.pandaFaultStatus.isNotBlank()) append(" fault_status=${diag.pandaFaultStatus}")
        if (diag.safetyMode.isNotBlank()) append(" safety_mode=${diag.safetyMode}")
        diag.txBlocked?.let { append(" tx_blocked=$it") }
        diag.controlsAllowed?.let { append(" controls_allowed=$it") }
        diag.heartbeatLost?.let { append(" heartbeat_lost=$it") }
        if (diag.modelBackend.isNotBlank()) append(" backend=${diag.modelBackend}")
        if (diag.modelName.isNotBlank()) append(" model=${diag.modelName}")
        if (diag.modelSha.isNotBlank()) append(" sha256=${diag.modelSha}")
        if (diag.modelLoadSeconds > 0.0) append(" models_loaded=${"%.1f".format(diag.modelLoadSeconds)}s")
        if (diag.modeldRssMb > 0.0) append(" modeld_rss_mb=${"%.1f".format(diag.modeldRssMb)}")
        if (diag.droppedFrames > 0 || diag.frameDropPerc > 0.0) {
            append(" drops=${diag.droppedFrames}")
            append(" drop_pct=${"%.1f".format(diag.frameDropPerc)}")
        }
        if (diag.madsState.isNotBlank()) append(" mads=${diag.madsState}")
        diag.madsEnabled?.let { append(" mads_enabled=$it") }
        diag.madsActive?.let { append(" mads_active=$it") }
        if (diag.latestRoute.isNotBlank()) append(" route=${diag.latestRoute}")
    }
}

/** One build-verification checklist row for the Test tab (AUDIT §5 / §7.4). */
internal data class VerifyItem(val id: String, val title: String, val hint: String)

internal val BUILD_VERIFY_ITEMS = listOf(
    VerifyItem("split", "Split RKNN backend is live", "Model row shows rknn_split — first on-road start of the new runner"),
    VerifyItem("rss", "modeld RSS stays flat", "Watch modeld RSS (MB) over a 45 min+ drive; ~180 MB/h growth means the CL leak is still open"),
    VerifyItem("drops", "Few frame drops", "Dropped frames / drop % stay near zero on the split backend"),
    VerifyItem("lateral", "Action-head lateral feel", "CornerLookahead=0.0 / DngaSteerDeltaUp=3 — no inner-line hugging"),
    VerifyItem("mads", "MADS state machine", "Engage, brake hold, gas override, ACC cancel, LKC button"),
    VerifyItem("panda", "DNGA / panda bench", "safety_mode=19, tx_blocked=0, controls_allowed follows the pedals"),
    VerifyItem("led", "Status LED states", "Solid blue on disengage, solid green on override, red/orange blink by severity"),
    VerifyItem("audio", "es8388 chimes + mic", "Chimes and mic use es8388, not HDMI/DP"),
    VerifyItem("camerad", "Camera thumbnails", "Thumbnails still arrive after the duplicate-publisher removal"),
)

internal enum class VerifyStatus { NONE, PASS, FAIL }

internal fun verifyStatusLabel(status: VerifyStatus): String = when (status) {
    VerifyStatus.NONE -> "TODO"
    VerifyStatus.PASS -> "PASS"
    VerifyStatus.FAIL -> "FAIL"
}

internal fun encodeVerifyEntry(status: VerifyStatus, note: String): String =
    "${status.name}|${note.replace('\n', ' ')}"

internal fun decodeVerifyEntry(raw: String?): Pair<VerifyStatus, String> {
    if (raw.isNullOrBlank()) return VerifyStatus.NONE to ""
    val status = VerifyStatus.entries.firstOrNull { it.name == raw.substringBefore('|') } ?: VerifyStatus.NONE
    return status to raw.substringAfter('|', "")
}

/** Build-verification lines for the report: every item, with PASS/FAIL when recorded. */
internal fun buildVerifyReport(entries: Map<String, String>): String =
    BUILD_VERIFY_ITEMS.joinToString("\n") { item ->
        val (status, note) = decodeVerifyEntry(entries[item.id])
        "[${verifyStatusLabel(status)}] ${item.title}" + if (note.isNotBlank()) " — $note" else ""
    }

/** Builds the "what to send back" block: device state plus the live drive-mode candidate bits. */
internal fun buildSelfTestReport(
    diag: Ka2DiagState?,
    candidates: Map<String, Boolean>,
    checklist: Map<String, String> = emptyMap(),
): String {
    val bits = candidates.toSortedMap().entries.joinToString(" ") { (k, v) -> "$k=${if (v) 1 else 0}" }
    return listOf(
        "Device state: ${buildDeviceStateLine(diag)}",
        "Drive mode candidates: ${bits.ifEmpty { "none" }}",
        "Build checklist:",
        buildVerifyReport(checklist),
    ).joinToString("\n")
}
