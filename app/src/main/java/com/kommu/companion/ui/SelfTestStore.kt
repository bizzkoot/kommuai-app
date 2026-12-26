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
        if (diag.modelSha.isNotBlank()) append(" sha256=${diag.modelSha}")
        if (diag.modelLoadSeconds > 0.0) append(" models_loaded=${"%.1f".format(diag.modelLoadSeconds)}s")
        if (diag.latestRoute.isNotBlank()) append(" route=${diag.latestRoute}")
    }
}

/** Builds the "what to send back" block: device state plus the live drive-mode candidate bits. */
internal fun buildSelfTestReport(
    diag: Ka2DiagState?,
    candidates: Map<String, Boolean>,
): String {
    val bits = candidates.toSortedMap().entries.joinToString(" ") { (k, v) -> "$k=${if (v) 1 else 0}" }
    return listOf(
        "Device state: ${buildDeviceStateLine(diag)}",
        "Drive mode candidates: ${bits.ifEmpty { "none" }}",
    ).joinToString("\n")
}
