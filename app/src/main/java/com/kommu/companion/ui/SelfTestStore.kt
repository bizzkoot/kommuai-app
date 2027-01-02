package com.kommu.companion.ui

import com.kommu.companion.ble.Ka2DeviceState
import com.kommu.companion.ble.Ka2DiagState
import kotlin.math.abs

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
        // Lateral controller + Tier-1 learner telemetry (TODO-e7a4c291)
        if (diag.lateralState.isNotBlank()) {
            append(" lat_state=${diag.lateralState}")
            append(" angle_err=${"%.2f".format(diag.angleError)}")
        }
        diag.latSaturated?.let { append(" lat_sat=$it") }
        diag.steerPressed?.let { append(" steer_pressed=$it") }
        diag.steerAuthorityLimited?.let { append(" auth_limited=$it") }
        if (diag.ltpValid != null || diag.ltpCalPerc > 0) {
            append(" ltp_valid=${diag.ltpValid}")
            append(" ltp_factor=${"%.2f".format(diag.ltpFactor)}")
            append(" ltp_factor_raw=${"%.2f".format(diag.ltpFactorRaw)}")
            append(" ltp_friction=${"%.3f".format(diag.ltpFriction)}")
            append(" ltp_friction_raw=${"%.3f".format(diag.ltpFrictionRaw)}")
            append(" ltp_offset=${"%.3f".format(diag.ltpOffset)}")
            append(" ltp_cal=${diag.ltpCalPerc}%")
            diag.ltpUseParams?.let { append(" ltp_used=$it") }
        }
        if (diag.latDelay > 0.0 || diag.latDelayStatus.isNotBlank()) {
            append(" lat_delay=${"%.2f".format(diag.latDelay)}")
            append(" lat_delay_status=${diag.latDelayStatus.ifBlank { "?" }}")
            append(" lat_delay_blocks=${diag.latDelayBlocks}")
        }
        if (diag.steerRatio > 0.0) {
            append(" steer_ratio=${"%.2f".format(diag.steerRatio)}")
            append(" stiffness=${"%.3f".format(diag.stiffnessFactor)}")
            append(" angle_offset=${"%.2f".format(diag.angleOffsetDeg)}")
        }
        if (diag.latestRoute.isNotBlank()) append(" route=${diag.latestRoute}")
    }
}

/** Current ka2_lat_tune values the app already receives, one compact line for the Test tab/report. */
internal fun buildTuneLine(dev: Ka2DeviceState): String =
    "controller=${dev.lateralController}" +
        " smoothing=${dev.highwaySmoothingLevel}" +
        " jerk=${dev.longJerkPct}%" +
        " follow=${dev.longFollowTimeS}s" +
        " lookahead=${dev.cornerLookahead.ifBlank { "?" }}" +
        " deltaUp=${dev.dngaSteerDeltaUp.ifBlank { "?" }}" +
        " lca=${if (dev.laneCenteringAssist) "on" else "off"}"

// torqued sanity band = PERODUA_ALZA prior [1.75, 1.75, 0.12] +/- factor_sanity (0.3), override.toml
internal const val LTP_FACTOR_MIN = 1.225
internal const val LTP_FACTOR_MAX = 2.275

/** The torqued sanity band clips the filtered factor to the prior +/- 30%; flag a learner pinned at either edge. */
internal fun torquedPinWarning(diag: Ka2DiagState?): String? {
    val d = diag ?: return null
    if (d.ltpFactorRaw <= 0.0) return null
    if (abs(d.ltpFactor - LTP_FACTOR_MIN) < 0.02 && d.ltpFactorRaw < d.ltpFactor - 0.05) {
        return "torqued pinned at the ${LTP_FACTOR_MIN} floor (raw ${"%.2f".format(d.ltpFactorRaw)}) — lower the PERODUA_ALZA prior in override.toml"
    }
    if (abs(d.ltpFactor - LTP_FACTOR_MAX) < 0.02 && d.ltpFactorRaw > d.ltpFactor + 0.05) {
        return "torqued pinned at the ${LTP_FACTOR_MAX} ceiling (raw ${"%.2f".format(d.ltpFactorRaw)}) — raise the PERODUA_ALZA prior in override.toml"
    }
    return null
}

/** One build-verification checklist row for the Test tab (open TODOs + road-unvalidated fixes). */
internal data class VerifyItem(val id: String, val title: String, val hint: String)

internal val BUILD_VERIFY_ITEMS = listOf(
    VerifyItem("torque_ab", "LateralController torque A/B drive", "Set LateralController=torque + restart; drive sweepers ≥ 64 kph; compare angle error and |out| saturation vs pid"),
    VerifyItem("torqued_pin", "torqued factor is not pinned at the band edge", "On the torque drive: ltp_factor pinned at 1.23 (raw below) or 2.28 (raw above) means the PERODUA_ALZA prior in override.toml is off"),
    VerifyItem("lagd", "lagd lateralDelay fills", "Needs > 50 mph (80 kph) for 25 s: lat_delay_status=estimated and lat_delay_blocks > 0 (was unestimated / 0)"),
    VerifyItem("steer_pressed", "steeringPressed is driver-only", "steer_pressed stays low in turns (was ~25% self-triggered by EPS torque)"),
    VerifyItem("weave", "HighwaySmoothingLevel A/B", "Set 30 + restart, drive a ≥ 64 kph highway stretch: compare weave vs 0 while watching lat_sat"),
    VerifyItem("long_feel", "LongJerkPct / LongFollowTimeS A/B", "Set LongJerkPct=50 / LongFollowTimeS=1.30 one at a time + restart; judge engage/brake feel vs defaults"),
    VerifyItem("standstill", "Standstill gate — no creep", "ACC+MADS traffic stop: release brake behind a stopped car → stays put; a departing lead, gas or RES resumes"),
    VerifyItem("stop_sign", "Stop-sign braking ramp", "Needs active app route + OSM stop node: hold ramps in only at the stop point (no crawl, no slam)"),
    VerifyItem("hold_warning", "HOLD_WARNING echo", "Cluster shows the hands-on prompt when the stock camera raises it (never asserted in logs yet)"),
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

/** Builds the "what to send back" block: device state, tune, live drive-mode candidate bits and the checklist. */
internal fun buildSelfTestReport(
    diag: Ka2DiagState?,
    candidates: Map<String, Boolean>,
    checklist: Map<String, String> = emptyMap(),
    tune: String = "",
): String {
    val bits = candidates.toSortedMap().entries.joinToString(" ") { (k, v) -> "$k=${if (v) 1 else 0}" }
    return listOfNotNull(
        "Device state: ${buildDeviceStateLine(diag)}",
        tune.takeIf { it.isNotBlank() }?.let { "Tune: $it" },
        "Drive mode candidates: ${bits.ifEmpty { "none" }}",
        "Build checklist:",
        buildVerifyReport(checklist),
    ).joinToString("\n")
}
