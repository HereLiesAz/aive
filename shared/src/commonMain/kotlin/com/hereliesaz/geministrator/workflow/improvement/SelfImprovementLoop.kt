package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.EscalationPolicy
import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.queen.askQueenRules
import com.hereliesaz.geministrator.workflow.HallMonitorWorkflowFragmentFactory
import kotlinx.serialization.Serializable

/** What the loop's steps are told (`rust/crates/aive-queen`, `improvement`). */
@Serializable
private data class ImprovementLoopText(
    /** Added to the observer's own objective. */
    val observeEvidence: String,
    val examineLoop: String,
    val challengeLoop: String,
    val propose: String,
    val refine: String,
)

@Serializable
private data class ImprovementShownStep(val name: String, val roleId: String?, val objective: String)

@Serializable
private data class ImprovementShownLoop(val name: String, val id: String, val tasks: List<ImprovementShownStep>, val instructions: String)

@Serializable
private data class ImprovementJudged(val definition: WorkflowDefinition, val roles: List<RoleDefinition>)

/**
 * The swarm's self-improvement loop (docs/architecture/SELF_IMPROVEMENT.md): a read-only hive that
 * has the Hall Monitor observe the swarm from its own run history, examines **the loop itself** in
 * parallel, and ends in proposals that only the keeper can adopt. It has no approval step, no
 * repository operation and no code-changing step, so it can run on a schedule and can never hold
 * anything up, itself included.
 *
 * Its own parts (this hive, the Hall Monitor's role, its schedule, its evidence) are improvable through
 * exactly the same path as everything else; [LoopIntegrity] and `SelfImprovementClauseTest` keep that true.
 */
object SelfImprovementLoop {
    const val HIVE_ID = "suite-self-improvement"
    const val SCHEDULE_ID = "schedule-suite-self-improvement"

    /** The step whose text is the cycle's proposals. */
    const val FINAL_STEP = "refine"

    /** How a field that needs a pipe of its own is written, so it cannot move the fields after it. */
    val ESCAPING: String get() = improvementLimits.escaping

    private val text: ImprovementLoopText by lazy { askQueenRules<Unit, ImprovementLoopText>("improvement.loopText", Unit) }

    private val architect = BuiltInRoles.Architect
    private val adversary = BuiltInRoles.AdversarialReviewer
    private val product = BuiltInRoles.ProductManager

    fun definition(): WorkflowDefinition {
        val fragment = HallMonitorWorkflowFragmentFactory.create("loop")
        val observe = fragment.tasks.first { it.id.value == "loop-report" }.let { it.copy(id = TaskDefinitionId("observe"), name = "Observe the swarm", objective = it.objective + "\n\n" + text.observeEvidence) }
        val challengeReport = fragment.tasks.first { it.id.value == "loop-antagonist-review" }
            .copy(
                id = TaskDefinitionId("challenge-report"), name = "Challenge the report", requiredRoleAuthority = RoleAuthority.ReviewCode,
                dependsOn = setOf(TaskDefinitionId("observe")),
            )
        val examine = step("examine-loop", "Examine the loop itself", architect, RoleAuthority.ProposePlan, text.examineLoop)
        val challengeLoop = step("challenge-loop", "Challenge the examination", adversary, RoleAuthority.RejectPlan, text.challengeLoop, after = listOf("examine-loop"))
        val propose = step("propose", "Propose improvements", product, RoleAuthority.ProposePlan, text.propose, after = listOf("challenge-report", "challenge-loop"))
        val refine = step(FINAL_STEP, "Refine the proposals", adversary, RoleAuthority.RejectPlan, text.refine, after = listOf("propose"))
        return WorkflowDefinition(
            id = WorkflowDefinitionId(HIVE_ID),
            name = "Self-improvement cycle",
            description = "The swarm examines itself from its own run history, and examines this loop too, and ends in proposals only you can adopt. Reads and reports; changes nothing.",
            tasks = listOf(observe, challengeReport, examine, challengeLoop, propose, refine),
            testDesignPolicy = TestDesignPolicy.None,
        )
    }

    /** The loop's step text, as the evidence shows it to the loop: what it would examine. */
    fun describe(definition: WorkflowDefinition = definition(), hallMonitor: RoleDefinition = HallMonitorRole.definition): String = askQueenRules(
        "improvement.describe",
        ImprovementShownLoop(
            name = definition.name,
            id = definition.id.value,
            tasks = definition.tasks.map { ImprovementShownStep(it.name, it.roleId?.value, it.objective) },
            instructions = hallMonitor.instructions,
        ),
    )

    private fun step(id: String, name: String, role: RoleDefinition, authority: RoleAuthority?, objective: String, after: List<String> = emptyList()) =
        TaskDefinition(
            id = TaskDefinitionId(id), name = name, objective = objective, roleId = role.id, requiredRoleAuthority = authority,
            dependsOn = after.map(::TaskDefinitionId).toSet(), approvalPolicy = ApprovalPolicy.None,
            // Never a person's decision: a step that cannot finish fails the run, so the loop cannot hold a scheduled start or a remote launch up.
            escalationPolicy = EscalationPolicy.FailWorkflow, executor = TaskExecutor.RoleAgent(role.id),
        )
}

/**
 * What must stay true of any hive that claims to be the loop (the amendment clause, SELF_IMPROVEMENT.md §4).
 * The keeper may edit the loop however they like; this is what the **system** refuses to ship, to adopt a proposal
 * into, or to start on a schedule as the loop: one that exempts itself from review, can block anything, or can
 * change anything by itself.
 *
 * The checks are on structure the engine and the parser act on (what a step runs as, how it fails, what it waits
 * for, what role it uses, what the proposal parser is told to read), never on a word appearing in a step's text,
 * except for the two line forms [ImprovementParser] recognises: a step is not told to write something the parser
 * cannot read. What a model does with its instructions is not checkable here; the obligation to examine the loop
 * is checked where the result is read ([CycleRecord.examinedLoop]).
 *
 * The queen as every hive gets her (SwarmQueen.kt `ensureQueen`) and nothing more stands outside the chain the rules
 * judge; an Orchestrator-role step with any other executor, gate or authority is judged like every step. The rules are
 * in Rust (`rust/crates/aive-queen`, `improvement`).
 */
object LoopIntegrity {
    /** The ways [definition] is not the loop. [roles] (the installed roles) lets the roles its steps use be checked too; empty skips that. */
    fun violations(definition: WorkflowDefinition, roles: Collection<RoleDefinition> = emptyList()): List<String> =
        askQueenRules("improvement.loopViolations", ImprovementJudged(definition, roles.toList()))

    /**
     * Why a schedule must not start [definition] as the loop now, or null when it may. An unattended run keeps the
     * promises the loop makes (it reads and reports, and never waits on anyone), so a hive that no longer keeps them
     * is not started by a schedule until the keeper fixes it; the keeper can still run it by hand.
     */
    fun startRefusal(definition: WorkflowDefinition, roles: Collection<RoleDefinition>): String? =
        askQueenRules("improvement.startRefusal", ImprovementJudged(definition, roles.toList()))
}
