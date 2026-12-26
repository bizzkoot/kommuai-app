package com.kommu.companion.ui

import android.content.Context
import com.kommu.companion.ble.Ka2DiagState

/** PASS/FAIL + driver notes for one guided self-test step. */
data class SelfTestResult(
    val status: String = "",
    val notes: String = "",
)

/** Tiny SharedPreferences store: PASS/FAIL + notes per test (t1..t6) and the T6 checklist. */
class SelfTestStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kommu_selftest", Context.MODE_PRIVATE)

    fun result(id: String): SelfTestResult = SelfTestResult(
        status = prefs.getString("$id.status", "").orEmpty(),
        notes = prefs.getString("$id.notes", "").orEmpty(),
    )

    fun save(id: String, result: SelfTestResult) {
        prefs.edit().putString("$id.status", result.status).putString("$id.notes", result.notes).apply()
    }

    fun t6Checked(): Set<Int> =
        prefs.getStringSet("t6.checked", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()

    fun saveT6Checked(checked: Set<Int>) {
        prefs.edit().putStringSet("t6.checked", checked.map { it.toString() }.toSet()).apply()
    }

    fun reset() {
        prefs.edit().clear().apply()
    }
}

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

/**
 * Builds the exact "what to send back" block from TOBETESTED.md.
 * `results` is keyed t1..t6; T5 also carries the stop-analysis tool output.
 */
internal fun buildSelfTestReport(
    diag: Ka2DiagState?,
    results: Map<String, SelfTestResult>,
    t5Output: String = "",
    t6CheckedCount: Int = 0,
): String {
    fun r(id: String) = results[id] ?: SelfTestResult()
    fun status(v: SelfTestResult) = v.status.ifBlank { "PASS/FAIL" }
    fun notes(v: SelfTestResult) = v.notes.trim().ifEmpty { "-" }

    val t1 = r("t1")
    val t2 = r("t2")
    val t3 = r("t3")
    val t4 = r("t4")
    val t5 = r("t5")
    val t6 = r("t6")
    val t5Body = t5Output.trim().ifEmpty { "no tool output" }

    return listOf(
        "Device state: ${buildDeviceStateLine(diag)}",
        "Test 1 pedals: ${status(t1)} — notes: ${notes(t1)}",
        "Test 2 MADS: ${status(t2)} — notes: ${notes(t2)}",
        "Test 3 speed cap JSON: ${status(t3)} — notes: ${notes(t3)}",
        "Test 4 modeld log: ${status(t4)} — notes: ${notes(t4)}",
        "Test 5 stop analysis: $t5Body + driver impression: ${notes(t5)}",
        "Test 6 regression: ${status(t6)} ($t6CheckedCount/6 items checked) — notes: ${notes(t6)}",
    ).joinToString("\n")
}
