package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.HallMonitorReport
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.template.BuiltInTemplates
import com.hereliesaz.geministrator.template.RevisionAim
import com.hereliesaz.geministrator.template.TemplateCatalog
import com.hereliesaz.geministrator.template.TemplateRevisionRules
import com.hereliesaz.geministrator.template.TemplateRevisionDraft
import com.hereliesaz.geministrator.template.TemplateTarget
import com.hereliesaz.geministrator.workflow.improvement.ImprovementKind
import com.hereliesaz.geministrator.workflow.improvement.ImprovementProposal
import com.hereliesaz.geministrator.workflow.improvement.ImprovementSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Template findings (docs/Step-Templates.md). The Nanny names a template as a finding's subject, `template:<kind>:<id>@<version>`
 * (kind is step or role), and offers a Rewrite solution (a quick change) or a Restructure solution (a new generation)
 * whose target is the proposed wording. Her words are model text and untrusted; the numbers, the aim and the
 * thresholds come from the run's own record, counted by the queen's rules, never read from her text.
 */

/** Plain counts of one template's steps (or one role's) in one run. */
@Serializable
data class TemplateTally(
    val steps: Int,
    val completed: Int,
    val failed: Int,
    val rejectedOutputs: Int,
    val retried: Int,
    val tokens: Long,
)

@Serializable
private data class NannyCount(val kind: String, val id: String, val steps: List<NannyStep>, val run: NannyRun)

/** The tally for [target] in [run]: steps made from that template (any version), or steps a role was assigned. */
fun tallyFor(target: TemplateTarget, definition: WorkflowDefinition, run: WorkflowRun): TemplateTally =
    askQueenRules("nanny.tally", NannyCount(target.kind.name, target.id, definition.nannySteps(), run.nannyRun()))

/** The aim the evidence points at, decided by the counts: rejected outputs first, then retries, then cost. */
fun aimFor(tally: TemplateTally): RevisionAim = RevisionAim.valueOf(askQueenRules<TemplateTally, String>("nanny.aim", tally))

/** For each subject, the template it names, or null. */
internal fun templateTargets(subjects: List<String>): List<TemplateTarget?> =
    askQueenRules<List<String>, List<String?>>("nanny.templateSubjects", subjects).map { text -> text?.let { TemplateTarget.parse(it) } }

/** The template a finding is about, or null when its subject names none. */
fun templateTargetOf(finding: NannyFinding): TemplateTarget? = templateTargets(listOf(finding.subject)).single()

@Serializable
private data class NannySplit(val target: String, val maxTools: Int)

@Serializable
private data class NannyCeiling(val tools: List<String>, val wording: String?)

/**
 * A role solution's target split into a proposed tool ceiling (the names after `TOOLS:`, at most
 * [TemplateRevisionRules.MAX_CEILING_TOOLS]) and the wording that remains (null when only a ceiling was proposed). A target without
 * the line is all wording. Text only: the rules check the names, and only a keeper's selection applies them.
 */
internal fun splitToolCeiling(target: String): Pair<List<String>, String?> {
    val split = askQueenRules<NannySplit, NannyCeiling>(
        "nanny.splitToolCeiling",
        NannySplit(target, TemplateRevisionRules.MAX_CEILING_TOOLS),
    )
    return split.tools to split.wording
}

@Serializable
internal data class NannyTarget(val kind: String, val id: String, val key: String)

internal fun nannyTarget(target: TemplateTarget): NannyTarget = NannyTarget(target.kind.name, target.id, target.key)

/** The words of each aim, by name. */
internal fun nannyAimLabels(): Map<String, String> = RevisionAim.entries.associate { it.name to it.label }

@Serializable
private data class NannyDrafting(
    val target: NannyTarget,
    val findingId: String,
    val observation: String,
    val report: HallMonitorReport,
    val steps: List<NannyStep>,
    val run: NannyRun,
    val aimLabels: Map<String, String>,
    val maxTools: Int,
)

@Serializable
private data class NannyDraft(val draft: TemplateRevisionDraft, val summary: String, val evidence: String)

private fun nannyDraft(
    target: TemplateTarget,
    finding: NannyFinding,
    report: HallMonitorReport,
    definition: WorkflowDefinition,
    run: WorkflowRun,
): NannyDraft? = askQueenRules<NannyDrafting, NannyDraft?>(
    "nanny.templateDraft",
    NannyDrafting(
        target = nannyTarget(target),
        findingId = finding.id,
        observation = finding.observation,
        report = report,
        steps = definition.nannySteps(),
        run = run.nannyRun(),
        aimLabels = nannyAimLabels(),
        maxTools = TemplateRevisionRules.MAX_CEILING_TOOLS,
    ),
)

/** The ledger row (source Nanny, kind task-template) that carries [draft]. */
internal fun nannyTemplateRow(
    id: String,
    draft: TemplateRevisionDraft,
    summary: String,
    evidence: String,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    now: Long,
): ImprovementProposal = ImprovementProposal(
    id = id,
    cycleRunId = run.id.value,
    kind = ImprovementKind.TaskTemplate,
    target = draft.target,
    summary = summary,
    newText = Json.encodeToString(TemplateRevisionDraft.serializer(), draft),
    expectedEffect = draft.intent?.aim?.label.orEmpty(),
    undo = "Revert puts back the version it came from.",
    meta = false,
    createdAtEpochMillis = now,
    source = ImprovementSource.Nanny,
    sourceRef = definition.id.value,
    evidence = evidence,
)

/**
 * The ledger row (source Nanny, kind task-template) for a template finding of a finished run, or null when the finding
 * is not about a template or offers no Rewrite or Restructure solution. The draft is carried as the row's text and
 * checked again, on the data, when the keeper adopts it.
 */
fun templateProposalFor(
    finding: NannyFinding,
    report: HallMonitorReport,
    definition: WorkflowDefinition,
    run: WorkflowRun,
    now: Long,
): ImprovementProposal? {
    val target = templateTargetOf(finding) ?: return null
    val made = nannyDraft(target, finding, report, definition, run) ?: return null
    return nannyTemplateRow(nannyCarriedId(finding), made.draft, made.summary, made.evidence, definition, run, now)
}

@Serializable
private data class NannyChecked(
    val finding: NannyNumbered,
    val targetId: String,
    val targetVersion: Int,
    val baseVersion: Int?,
    val accepted: Boolean,
    val loosens: List<String>,
    val evidenceSteps: Int,
)

@Serializable
private data class NannyOffer(val subject: String, val action: String, val voice: String, val args: List<String>)

/**
 * The Nanny's mid-run finding about a template, as the queen decides it. She puts it before the keeper only when the
 * change would be accepted as it stands: the aim and evidence are counted from this run, the thresholds (3 steps for a
 * quick change, 10 for a new generation) are met, no locked field is touched and no limit is loosened. Anything else is
 * not offered now and is carried to the next swarm as before ([nannyCarryForward]). Pure; no model. The check here is
 * against the built-in versions; adopting it checks again against the lineage the keeper has.
 */
internal fun nannyTemplateCandidates(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition> = emptyList(),
): List<QueenCandidate> {
    val report = newestReport(run) ?: return emptyList()
    val catalog = TemplateCatalog(if (roles.isEmpty()) BuiltInTemplates.bases() else BuiltInTemplates.bases(roles))
    val findings = nannyFindings(definition, run)
    return findings.zip(templateTargets(findings.map { it.subject })).mapNotNull { (finding, target) ->
        if (target == null) return@mapNotNull null
        val draft = nannyDraft(target, finding, report, definition, run)?.draft ?: return@mapNotNull null
        val base = catalog.at(target.kind, target.id, target.version)
        val check = base?.let { TemplateRevisionRules.check(it, draft) } as? TemplateRevisionRules.Check.Accepted
        val offer = askQueenRules<NannyChecked, NannyOffer?>(
            "nanny.templateOffer",
            NannyChecked(
                finding = NannyNumbered(finding.reportId, finding.id),
                targetId = target.id,
                targetVersion = target.version,
                baseVersion = base?.version,
                accepted = check != null,
                loosens = check?.loosens.orEmpty(),
                evidenceSteps = draft.evidenceSteps,
            ),
        ) ?: return@mapNotNull null
        QueenCandidate(
            QueenAction.valueOf(offer.action), offer.subject, QueenVoice.valueOf(offer.voice), offer.args,
            outside = false,
        )
    }
}

@Serializable
private data class NannyWanted(val key: String, val findings: List<NannyNumbered>)

/**
 * The ledger row (source Nanny) for the template finding [findingId] of the newest report, made now instead of at the end
 * of the swarm; null when the finding or the report is gone. Its id is the one [nannyCarryForward] uses, so it is never twice.
 */
internal fun nannyTemplateProposal(definition: WorkflowDefinition, run: WorkflowRun, findingId: String, now: Long): ImprovementProposal? {
    val report = newestReport(run) ?: return null
    val findings = nannyFindings(definition, run)
    val wanted = NannyWanted(findingId, findings.map { NannyNumbered(it.reportId, it.id) })
    val at = askQueenRules<NannyWanted, Int?>("nanny.findingFor", wanted) ?: return null
    return templateProposalFor(findings[at], report, definition, run, now)
}
