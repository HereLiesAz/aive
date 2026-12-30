package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.queen.DecisionRules
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.template.BuiltInTemplates
import com.hereliesaz.geministrator.template.RevisionMode
import com.hereliesaz.geministrator.template.TemplateCatalog
import com.hereliesaz.geministrator.template.TemplateKind
import com.hereliesaz.geministrator.template.TemplateRevisionDraft
import com.hereliesaz.geministrator.template.TemplateRevisionRules
import com.hereliesaz.geministrator.template.TemplateStatus
import com.hereliesaz.geministrator.template.TemplateTarget
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class ImprovementPlanRole(val id: String, val instructions: String)

@Serializable
private data class ImprovementPlanStep(val id: TaskDefinitionId)

@Serializable
private data class ImprovementPlanHive(val id: WorkflowDefinitionId, val tasks: List<ImprovementPlanStep>)

/** The decision rule a proposal may name; [current] is null when the caller has no rules at hand. */
@Serializable
private data class ImprovementPlanRule(val name: String, val current: Int?, val min: Int, val max: Int)

/** What the template rules found for a proposed template change. */
@Serializable
private data class ImprovementPlanTemplate(
    val readable: Boolean,
    val targetKey: String?,
    val kindLabel: String,
    val templateId: String,
    val targetVersion: Int,
    val baseVersion: Int?,
    val refused: List<String>?,
    val loosens: List<String>,
    val hasIntent: Boolean,
    val genetic: Boolean,
    val parentGeneration: Int,
    val nextVersion: Int,
)

@Serializable
private data class ImprovementPlanAsk(
    val kind: ImprovementKind,
    val target: String,
    val newText: String,
    val roles: List<ImprovementPlanRole>,
    val hives: List<ImprovementPlanHive>,
    val rule: ImprovementPlanRule,
    val template: ImprovementPlanTemplate?,
)

@Serializable
private data class ImprovementPlanAnswer(
    val plan: String,
    val why: String = "",
    val roleId: String = "",
    val after: String = "",
    val hiveId: String = "",
    val taskId: String = "",
    val value: Int = 0,
    val version: Int = 0,
    val parentVersion: Int = 0,
    val generation: Int = 0,
    val candidate: Boolean = false,
    val stale: Boolean = false,
)

/** A template proposal as read: what is sent to be judged, and what an accepted revision is built from. */
private class ImprovementTemplateRead(
    val facts: ImprovementPlanTemplate,
    val draft: TemplateRevisionDraft?,
    val target: TemplateTarget?,
    val base: com.hereliesaz.geministrator.template.TemplateBase?,
    val check: TemplateRevisionRules.Check?,
)

@Serializable
private data class ImprovementAdopting(
    val definition: WorkflowDefinition,
    val roles: List<RoleDefinition>,
    val taskId: String,
    val objective: String,
)

@Serializable
private data class ImprovementRevert(val status: ProposalStatus, val appliedAfter: String?, val currentText: String?)

/**
 * What adopting a proposal would change, worked out purely so the keeper can see the exact text before
 * approving it. It takes **no account of whether the proposal is about the loop**: the loop's own hive, role
 * and schedule go through the same code as everything else (the amendment clause, SELF_IMPROVEMENT.md §4).
 */
object ImprovementApplier {
    sealed interface Plan {
        /** Replace a role's instructions. */
        data class RoleInstructions(val roleId: String, val before: String, val after: String) : Plan

        /** Replace one creature's objective in a hive. */
        data class HiveStepObjective(val hiveId: String, val taskId: String, val before: String, val after: String) : Plan

        /**
         * Adopt a revision of a step template or a role: a new version in its lineage. [stale] when the template moved
         * on since the proposal was drafted (nothing is applied); [revision] is what the store records.
         */
        data class TemplateRevision(
            val kind: TemplateKind,
            val templateId: String,
            val fromVersion: Int,
            val before: String,
            val after: String,
            val revision: com.hereliesaz.geministrator.template.TemplateRevision,
            val stale: Boolean = false,
        ) : Plan

        /** Change one number in how the swarm decides ([com.hereliesaz.geministrator.queen.DecisionRules]). */
        data class DecisionRule(val rule: String, val before: Int, val after: Int) : Plan

        /** Nothing the app can do by itself: it is recorded as noted and the keeper does it by hand. */
        data class Manual(val why: String) : Plan

        /** The proposal cannot be applied as written (target not found, no text). Says why; never about who it targets. */
        data class Cannot(val why: String) : Plan
    }

    val ADOPTED_MARK: String get() = improvementLimits.adoptedMark

    /**
     * The most characters adopted improvements may add to one role's instructions in total (everything from the first
     * [ADOPTED_MARK] on), so a role's prompt does not grow without limit as proposals are adopted over time.
     */
    val MAX_ADOPTED_CHARS: Int get() = improvementLimits.maxAdoptedChars

    /** The characters adopted improvements have added to [instructions] so far. */
    fun adoptedChars(instructions: String): Int = askQueenRules("improvement.adoptedChars", instructions)

    fun plan(
        proposal: ImprovementProposal,
        roles: Collection<RoleDefinition>,
        hives: Collection<WorkflowDefinition>,
        /** The adopted revisions on this device; none when the caller has no template store. */
        templateRevisions: List<com.hereliesaz.geministrator.template.TemplateRevision> = emptyList(),
        nowEpochMillis: Long = 0L,
        /** The decision rules in force; null when the caller has none at hand. */
        decisionRules: DecisionRules? = null,
    ): Plan {
        val template = if (proposal.kind == ImprovementKind.TaskTemplate) readTemplate(proposal, roles, templateRevisions) else null
        val range = DecisionRules.DISPUTE_ROUNDS_RANGE
        val answer = askQueenRules<ImprovementPlanAsk, ImprovementPlanAnswer>(
            "improvement.plan",
            ImprovementPlanAsk(
                kind = proposal.kind,
                target = proposal.target,
                newText = proposal.newText,
                // Only the role it names: the rules read no other's instructions.
                roles = roles.filter { it.id.value == proposal.target }.map { ImprovementPlanRole(it.id.value, it.instructions) },
                hives = hives.map { hive -> ImprovementPlanHive(hive.id, hive.tasks.map { ImprovementPlanStep(it.id) }) },
                rule = ImprovementPlanRule(DecisionRules.DISPUTE_ROUNDS, decisionRules?.disputeRounds, range.first, range.last),
                template = template?.facts,
            ),
        )
        return when (answer.plan) {
            "RoleInstructions" -> {
                val role = roles.first { it.id.value == answer.roleId }
                Plan.RoleInstructions(answer.roleId, role.instructions, answer.after)
            }
            "HiveStepObjective" -> {
                val task = hives.first { it.id.value == answer.hiveId }.tasks.first { it.id.value == answer.taskId }
                Plan.HiveStepObjective(answer.hiveId, answer.taskId, task.objective, proposal.newText)
            }
            "TemplateRevision" -> revisionPlan(proposal, checkNotNull(template), answer, nowEpochMillis)
            "DecisionRule" -> Plan.DecisionRule(proposal.target, checkNotNull(decisionRules).disputeRounds, answer.value)
            "Manual" -> Plan.Manual(answer.why)
            else -> Plan.Cannot(answer.why)
        }
    }

    /**
     * A template proposal worked out on the DATA: the draft is decoded, the version it targets is resolved, and
     * [TemplateRevisionRules] compares every locked field and limit. What that comes to is decided by the queen's rules.
     */
    private fun readTemplate(
        proposal: ImprovementProposal,
        roles: Collection<RoleDefinition>,
        revisions: List<com.hereliesaz.geministrator.template.TemplateRevision>,
    ): ImprovementTemplateRead {
        val draft = try {
            Json { ignoreUnknownKeys = true }.decodeFromString(TemplateRevisionDraft.serializer(), proposal.newText)
        } catch (_: Exception) {
            null
        }
        val target = draft?.let { TemplateTarget.parse(it.target) }
        val catalog = TemplateCatalog(BuiltInTemplates.bases(roles), revisions)
        val base = target?.let { catalog.at(it.kind, it.id, it.version) }
        val check = if (draft != null && base != null) TemplateRevisionRules.check(base, draft) else null
        val facts = ImprovementPlanTemplate(
            readable = draft != null,
            targetKey = target?.key,
            kindLabel = target?.kind?.label.orEmpty(),
            templateId = target?.id.orEmpty(),
            targetVersion = target?.version ?: 0,
            baseVersion = base?.version,
            refused = (check as? TemplateRevisionRules.Check.Refused)?.reasons,
            loosens = (check as? TemplateRevisionRules.Check.Accepted)?.loosens.orEmpty(),
            hasIntent = draft?.intent != null,
            genetic = draft?.mode == RevisionMode.Genetic,
            parentGeneration = target?.let { catalog.generationOf(it.kind, it.id, it.version) } ?: 0,
            nextVersion = target?.let { catalog.nextVersion(it.kind, it.id) } ?: 0,
        )
        return ImprovementTemplateRead(facts, draft, target, base, check)
    }

    /** The revision the queen's rules accepted, built as the store records it. */
    private fun revisionPlan(proposal: ImprovementProposal, read: ImprovementTemplateRead, answer: ImprovementPlanAnswer, now: Long): Plan {
        val draft = checkNotNull(read.draft)
        val target = checkNotNull(read.target)
        val base = checkNotNull(read.base)
        val check = read.check as TemplateRevisionRules.Check.Accepted
        val revision = com.hereliesaz.geministrator.template.TemplateRevision(
            kind = target.kind,
            templateId = target.id,
            version = answer.version,
            parentVersion = answer.parentVersion,
            generation = answer.generation,
            mutation = check.changed,
            body = check.body,
            locked = base.locked,
            before = base.body.wording,
            after = check.body.wording,
            fitness = proposal.evidence,
            proposalId = proposal.id,
            status = if (answer.candidate) TemplateStatus.Candidate else TemplateStatus.Approved,
            adoptedAtEpochMillis = now,
            mode = draft.mode,
            intent = checkNotNull(draft.intent),
            donor = draft.donor,
        )
        return Plan.TemplateRevision(target.kind, target.id, target.version, base.body.wording, check.body.wording, revision, answer.stale)
    }

    /**
     * What the card shows beside the exact new text: the text it replaces and, for the loop's own hive, what the
     * change would break. Null for a proposal that is not a replacement of one step's objective.
     */
    data class Preview(val before: String, val after: String, val loopViolations: List<String>)

    fun preview(proposal: ImprovementProposal, roles: Collection<RoleDefinition>, hives: Collection<WorkflowDefinition>): Preview? {
        if (proposal.kind == ImprovementKind.TaskTemplate) {
            val template = plan(proposal, roles, hives) as? Plan.TemplateRevision ?: return null
            return Preview(template.before, template.after, emptyList())
        }
        val plan = plan(proposal, roles, hives) as? Plan.HiveStepObjective ?: return null
        return Preview(plan.before, plan.after, loopViolations(hives.first { it.id.value == plan.hiveId }, plan, roles))
    }

    /** What the loop's integrity ([LoopIntegrity]) says of [hive] once [plan] is applied; empty for any hive that is not the loop. */
    fun loopViolations(hive: WorkflowDefinition, plan: Plan.HiveStepObjective, roles: Collection<RoleDefinition>): List<String> =
        askQueenRules("improvement.adoptionViolations", ImprovementAdopting(hive, roles.toList(), plan.taskId, plan.after))

    /** The hive with [plan]'s step objective replaced. */
    fun applyTo(hive: WorkflowDefinition, plan: Plan.HiveStepObjective): WorkflowDefinition =
        hive.copy(tasks = hive.tasks.map { if (it.id.value == plan.taskId) it.copy(objective = plan.after) else it })

    /** Whether the text is still as it was when adopted, so a revert will not undo a later edit. */
    fun canRevert(proposal: ImprovementProposal, currentText: String?): Boolean =
        askQueenRules("improvement.canRevert", ImprovementRevert(proposal.status, proposal.appliedAfter, currentText))
}
