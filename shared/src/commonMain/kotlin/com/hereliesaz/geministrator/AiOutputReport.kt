package com.hereliesaz.geministrator

import androidx.compose.runtime.compositionLocalOf

/**
 * One piece of AI-generated text the keeper chose to report as offensive: what a creature said, who said it and which creature it was.
 * Nothing else leaves the device with it: no keys, no provider credentials, no other lines of the log.
 */
data class AiOutputReport(
    /** The creature's name as the log shows it, or null for a line with no speaker. */
    val speaker: String?,
    /** The id of the creature (its task) that said it, or null. This is the "source id" a developer can match against a run. */
    val sourceId: String?,
    /** The whole text the keeper was shown. */
    val text: String,
)

/** The subject line of a report. */
const val AI_OUTPUT_REPORT_SUBJECT = "The Aive: report of offensive AI output"

/** The body of a report, plain text the keeper sees in their mail or share app before anything is sent. */
fun AiOutputReport.reportBody(): String = buildString {
    appendLine("Report of AI-generated content from The Aive.")
    appendLine("Why it is offensive (add a line if you like):")
    appendLine()
    appendLine("Said by: ${speaker ?: "(no speaker)"}")
    appendLine("Source id: ${sourceId ?: "(none)"}")
    appendLine("Output:")
    append(text)
}

/**
 * Where a build lets the keeper report offensive AI output (Google Play's AI-generated content policy asks for an in-app way). Null where the
 * build offers none: the log then draws no Report link. The Android Google Play build sets it to its share sheet; see docs/Platform-Parity.md.
 */
val LocalAiOutputReport = compositionLocalOf<((AiOutputReport) -> Unit)?> { null }
