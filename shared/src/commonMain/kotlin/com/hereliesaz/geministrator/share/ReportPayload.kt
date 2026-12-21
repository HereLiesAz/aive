package com.hereliesaz.geministrator.share

import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import kotlin.concurrent.Volatile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The report a person may share with the maintainer (docs/PRIVACY.md, "Sharing with the maintainer"). Everything in it is a count over
 * short fixed words, except [bugReports]: text the person typed for this, redacted when they add it. It has no field for memory text,
 * prompts, artifacts, names, accounts or devices. The relay accepts these fields and no others (relay/src/reports.js).
 */
@Serializable
data class SharedReport(
    val schema: Int = 1,
    val appVersion: String,
    val platform: String,
    val recall: List<RecallCount> = emptyList(),
    val improvements: List<ImprovementCount> = emptyList(),
    val bugReports: List<String> = emptyList(),
)

/**
 * How many deliveries of remembered things had this [origin], [sizeLevel] (tag, key phrase, summary and so on), [uptake] and task
 * [outcome]. Each is one short fixed word (`[a-z0-9_-]`, at most 32); a row holding anything else is left out of the report.
 */
@Serializable
data class RecallCount(val origin: String, val sizeLevel: String, val uptake: String, val outcome: String, val count: Long)

/** How many improvement proposals from [source], of [kind], reached [status]. No proposal text. */
@Serializable
data class ImprovementCount(val source: String, val kind: String, val status: String, val count: Long)

/** The one thing the memory layer's delivery records plug into: aggregate counts of deliveries after [sinceExclusive], up to [untilInclusive]. */
fun interface RecallCountSource {
    suspend fun recallCounts(sinceExclusive: Long, untilInclusive: Long): List<RecallCount>
}

/** Where [MaintainerShare] finds the recall counts; null (the report has no recall rows) until the memory layer sets it. */
object ShareSources {
    @Volatile var recall: RecallCountSource? = null
}

/** Proposals made or decided after [sinceExclusive], up to [untilInclusive], counted by source, kind and status. */
fun improvementCounts(proposals: List<ImprovementProposal>, sinceExclusive: Long, untilInclusive: Long): List<ImprovementCount> =
    proposals
        .filter { maxOf(it.createdAtEpochMillis, it.decidedAtEpochMillis ?: 0L) in (sinceExclusive + 1)..untilInclusive }
        .groupingBy { Triple(it.source.name.lowercase(), it.kind.name.lowercase(), it.status.name.lowercase()) }
        .eachCount()
        .map { (key, n) -> ImprovementCount(key.first, key.second, key.third, n.toLong()) }

/** Bounds on a report, matched by the relay's. */
object ReportBounds {
    const val MAX_BYTES = 64 * 1024
    const val MAX_RECALL_ROWS = 200
    const val MAX_IMPROVEMENT_ROWS = 100
    const val MAX_BUG_REPORTS = 5
    const val MAX_BUG_CHARS = 2000
}

private val slug = Regex("^[a-z0-9_-]{1,32}$")

private val reportJson = Json { prettyPrint = true; encodeDefaults = true }

/**
 * The exact text that is shown and sent, or null when there is nothing to report. Rows that are not fixed words are left out, the biggest
 * counts are kept when there are too many, and rows are dropped from the end until the text fits [ReportBounds.MAX_BYTES].
 */
internal fun encodeReport(
    appVersion: String,
    platform: String,
    recall: List<RecallCount>,
    improvements: List<ImprovementCount>,
    bugReports: List<String>,
): String? {
    var rows = recall.filter { it.count > 0 && listOf(it.origin, it.sizeLevel, it.uptake, it.outcome).all(slug::matches) }
        .sortedByDescending { it.count }.take(ReportBounds.MAX_RECALL_ROWS)
    val proposals = improvements.filter { it.count > 0 && listOf(it.source, it.kind, it.status).all(slug::matches) }
        .sortedByDescending { it.count }.take(ReportBounds.MAX_IMPROVEMENT_ROWS)
    val notes = bugReports.take(ReportBounds.MAX_BUG_REPORTS)
    if (rows.isEmpty() && proposals.isEmpty() && notes.isEmpty()) return null
    val version = appVersion.filter { it.isLetterOrDigit() && it.code < 128 || it in ".+_-" }.take(32).ifEmpty { "unknown" }
    while (true) {
        val text = reportJson.encodeToString(SharedReport.serializer(), SharedReport(appVersion = version, platform = platform, recall = rows, improvements = proposals, bugReports = notes))
        if (rows.isEmpty() || text.encodeToByteArray().size <= ReportBounds.MAX_BYTES) return text
        rows = rows.dropLast(rows.size / 10 + 1)
    }
}
