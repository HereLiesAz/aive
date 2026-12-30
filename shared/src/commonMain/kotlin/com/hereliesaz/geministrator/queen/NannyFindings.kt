package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.decodeHallMonitorReportPayload
import com.hereliesaz.geministrator.domain.HallMonitorReport
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.template.TemplateRevisionDraft
import com.hereliesaz.geministrator.template.TemplateRevisionRules
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import com.hereliesaz.geministrator.workflow.improvement.ProposalStatus
import kotlinx.serialization.Serializable

/**
 * One finding of the Nanny's report, as the queen receives it. The Nanny works for the next hive or swarm; when she
 * has a finding before the swarm ends she hands it over here, as an input to the queen's own judgement. It is never
 * applied: it becomes at most a candidate for her closed suggestion menu (still paced, still decided by the keeper's
 * Go ahead or No thanks, still re-checked at accept time). Text from the report is bounded and never put in a sentence.
 */
data class NannyFinding(
    val id: String,
    val reportId: String,
    val subject: String,
    val observation: String,
    /** The step it is about, when the subject names one of the swarm's steps. */
    val taskId: String?,
    /** The suggestion the queen could make from it, or null when it can only be carried to the next run. */
    val action: QueenAction?,
    /** The titles of the solutions the Nanny proposed, for the record. */
    val solutions: List<String>,
)

/** The Nanny's newest completed report, or null when there is none or it cannot be read. */
internal fun newestReport(run: WorkflowRun): HallMonitorReport? =
    latestReport(run)?.textContent?.let { runCatching { decodeHallMonitorReportPayload(it) }.getOrNull() }

@Serializable
private data class NannyReading(val steps: List<NannyStep>, val report: HallMonitorReport)

@Serializable
private data class NannyPlace(val taskId: String?, val action: String?)

/** The findings of the Nanny's newest completed report, or none (no Nanny, no report, a report that cannot be read). */
fun nannyFindings(definition: WorkflowDefinition, run: WorkflowRun): List<NannyFinding> {
    val report = newestReport(run) ?: return emptyList()
    val placed = askQueenRules<NannyReading, List<NannyPlace>>("nanny.findings", NannyReading(definition.nannySteps(), report))
    return report.findings.zip(placed) { finding, place ->
        NannyFinding(
            id = finding.id,
            reportId = report.reportId,
            subject = finding.subject,
            observation = finding.observation,
            taskId = place.taskId,
            action = place.action?.let(QueenAction::valueOf),
            solutions = finding.solutions.map { it.title },
        )
    }
}

@Serializable
private data class NannyCandidate(val action: String, val taskId: String, val voice: String, val args: List<String>)

/** What the queen could suggest from the Nanny's findings: candidates only, which the pacing rules and the keeper decide. */
internal fun nannyCandidates(definition: WorkflowDefinition, run: WorkflowRun): List<QueenCandidate> {
    val report = newestReport(run) ?: return emptyList()
    return askQueenRules<NannyReading, List<NannyCandidate>>("nanny.candidates", NannyReading(definition.nannySteps(), report)).map {
        QueenCandidate(
            QueenAction.valueOf(it.action), it.taskId, QueenVoice.valueOf(it.voice), it.args,
            outsideFor(definition, run, it.taskId),
        )
    }
}

/** A finding within its own report. */
@Serializable
internal data class NannyNumbered(val reportId: String, val id: String)

/** The ledger id of a carried finding: the same report and finding give the same id, so it is carried once. */
fun nannyCarriedId(finding: NannyFinding): String = askQueenRules("nanny.carriedId", NannyNumbered(finding.reportId, finding.id))

@Serializable
private data class NannyExisting(val id: String, val adopted: Boolean)

@Serializable
private data class NannyCarry(
    val steps: List<NannyStep>,
    val run: NannyRun,
    val report: HallMonitorReport,
    val targets: List<NannyTarget?>,
    val existing: List<NannyExisting>,
    val aimLabels: Map<String, String>,
    val maxTools: Int,
)

@Serializable
private data class NannyCarried(
    val id: String,
    val target: String,
    val summary: String,
    val evidence: String,
    val draft: TemplateRevisionDraft?,
)

/**
 * Findings the queen did not use in this run, as rows of the one improvement ledger (source Nanny), the place the next
 * hive or swarm's planning already reads (the loop's evidence lists every source). A finding is used when a queen row
 * made from it was adopted; every other one is carried, once. Pure. Meant for a run that has ended.
 */
fun nannyCarryForward(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    existing: List<ImprovementProposal>,
    now: Long,
): List<ImprovementProposal> {
    val report = newestReport(run) ?: return emptyList()
    val asked = NannyCarry(
        steps = definition.nannySteps(),
        run = run.nannyRun(),
        report = report,
        targets = templateTargets(report.findings.map { it.subject }).map { it?.let(::nannyTarget) },
        existing = existing.map { NannyExisting(it.id, it.status == ProposalStatus.Adopted) },
        aimLabels = nannyAimLabels(),
        maxTools = TemplateRevisionRules.MAX_CEILING_TOOLS,
    )
    return askQueenRules<NannyCarry, List<NannyCarried>>("nanny.carryForward", asked).map { row ->
        val draft = row.draft
        if (draft != null) {
            nannyTemplateRow(row.id, draft, row.summary, row.evidence, definition, run, now)
        } else {
            ImprovementProposal(
                id = row.id,
                cycleRunId = run.id.value,
                kind = ImprovementKind.Other,
                target = row.target,
                summary = row.summary,
                newText = "",
                expectedEffect = "",
                undo = "",
                meta = false,
                createdAtEpochMillis = now,
                source = ImprovementSource.Nanny,
                sourceRef = definition.id.value,
                evidence = row.evidence,
            )
        }
    }
}
