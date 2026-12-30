package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.HallMonitorReport
import kotlinx.serialization.json.Json

private const val HALL_MONITOR_TRIAL_LAUNCH_PREFIX = "__AIVE_HALL_MONITOR_TEST_SOLUTION__"
private const val HALL_MONITOR_TRIAL_LAUNCH_SEPARATOR = "::"

internal data class HallMonitorTrialLaunchRequest(
    val findingId: String,
    val solutionIndex: Int,
)

internal fun hallMonitorTrialLaunchObjective(findingId: String, solutionIndex: Int): String {
    require(findingId.isNotBlank()) { "Nanny finding id is required" }
    require(solutionIndex >= 0) { "Nanny solution index must not be negative" }
    return "$HALL_MONITOR_TRIAL_LAUNCH_PREFIX$solutionIndex$HALL_MONITOR_TRIAL_LAUNCH_SEPARATOR$findingId"
}

internal fun parseHallMonitorTrialLaunchObjective(objective: String): HallMonitorTrialLaunchRequest? =
    parseHallMonitorTrialRequest(objective, HALL_MONITOR_TRIAL_LAUNCH_PREFIX)

private fun parseHallMonitorTrialRequest(value: String, prefix: String): HallMonitorTrialLaunchRequest? {
    if (!value.startsWith(prefix)) return null
    val payload = value.removePrefix(prefix)
    val separator = payload.indexOf(HALL_MONITOR_TRIAL_LAUNCH_SEPARATOR)
    require(separator > 0) { "Malformed Nanny solution trial request" }
    val solutionIndex = payload.substring(0, separator).toIntOrNull()
        ?: error("Malformed Nanny solution index")
    val findingId = payload.substring(separator + HALL_MONITOR_TRIAL_LAUNCH_SEPARATOR.length)
    require(findingId.isNotBlank()) { "Malformed Nanny finding id" }
    return HallMonitorTrialLaunchRequest(findingId, solutionIndex)
}

/**
 * Findings are told apart by id everywhere (rows, carried findings, template drafts), and the report is a model's, so a
 * repeated id is given a number instead of being dropped with its solutions.
 */
private fun HallMonitorReport.withDistinctFindingIds(): HallMonitorReport {
    val taken = findings.mapTo(mutableSetOf()) { it.id }
    val seen = mutableSetOf<String>()
    return copy(
        findings = findings.map { finding ->
            if (seen.add(finding.id)) {
                finding
            } else {
                val id = generateSequence(2) { it + 1 }.map { "${finding.id}-$it" }.first { it !in taken }
                taken += id
                finding.copy(id = id)
            }
        },
    )
}

/** Tolerates old fenced Hall Monitor output while new prompts require raw JSON. */
internal fun decodeHallMonitorReportPayload(raw: String): HallMonitorReport {
    require(raw.isNotBlank()) { "Nanny report has no machine-readable payload" }
    val trimmed = raw.trim()
    val normalized = if (trimmed.startsWith("```")) {
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline < 0) {
            trimmed.removePrefix("```").removeSuffix("```").trim()
        } else {
            trimmed.substring(firstNewline + 1).removeSuffix("```").trim()
        }
    } else {
        trimmed
    }
    val firstBrace = normalized.indexOf('{')
    val lastBrace = normalized.lastIndexOf('}')
    val candidates = buildList {
        add(normalized)
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            add(normalized.substring(firstBrace, lastBrace + 1))
        }
    }.distinct()
    candidates.forEach { candidate ->
        runCatching { HallMonitorReportJson.decodeFromString(HallMonitorReport.serializer(), candidate) }
            .getOrNull()
            ?.let { return it.withDistinctFindingIds() }
    }
    error(
        "Nanny report is not machine-readable HallMonitorReport JSON. " +
            "Request a revised report before testing a proposed solution.",
    )
}

internal val HallMonitorReportJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}
