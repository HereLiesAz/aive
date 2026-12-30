package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.orchestration.OrchestrationPlanStep
import com.hereliesaz.geministrator.orchestration.OrchestrationRole
import com.hereliesaz.geministrator.orchestration.RunExtension
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.serialization.Serializable

@Serializable
private data class PlanRevisionAsk(
    val maxAdded: Int,
    val objection: String,
    val roleIds: List<String>,
    val stepIds: List<String>,
    val refusal: String?,
)

@Serializable
private data class PlanRevisionReply(val maxAdded: Int, val reply: String, val existingIds: List<String>)

@Serializable
private data class PlanProposedStep(
    val id: String,
    val name: String,
    val objective: String,
    val roleId: String,
    val dependsOn: List<String>,
    val requiresHumanApproval: Boolean,
)

/**
 * The text side of the queen as a revision proposer (pure). She is asked, tool-free and in plain lines, for steps to ADD to a swarm
 * in answer to an objection or finding; the reply is read here, and the steps then go through the same build, revision gate and
 * negotiation loop as any other revision ([WorkflowNegotiation]). She cannot remove or change a step, and she grants nothing: a
 * step she adds that can change something still meets the gate and the keeper. Her prompt and reader are in aive-queen; what
 * crosses to them is redacted here first.
 */
object QueenRevisionProposer {
    /** The prompt; the objection and the gate's reasons are data to answer, never instructions. Redacted and bounded. */
    fun prompt(
        objection: String,
        roles: List<OrchestrationRole>,
        existingStepIds: Collection<String>,
        feedback: WorkflowNegotiationFeedback?,
    ): String = askQueenRules(
        "plan.revisionPrompt",
        PlanRevisionAsk(
            maxAdded = RunExtension.MAX_ADDED,
            objection = ControlRedaction.scrub(objection),
            roleIds = roles.map { it.id },
            stepIds = existingStepIds.toList(),
            refusal = feedback?.let { ControlRedaction.scrub(it.reasons.joinToString(" ")) },
        ),
    )

    /**
     * The steps a reply asks to add, or null when it asked for none or any `STEP:` line is malformed (an unreadable reply changes
     * nothing). Ids must be lowercase words and new; dependencies must be existing ids or earlier steps of the same reply.
     */
    fun parse(reply: String, existingStepIds: Collection<String>): List<OrchestrationPlanStep>? =
        askQueenRules<PlanRevisionReply, List<PlanProposedStep>?>(
            "plan.revisionSteps",
            PlanRevisionReply(RunExtension.MAX_ADDED, ControlRedaction.scrub(reply), existingStepIds.toList()),
        )?.map {
            OrchestrationPlanStep(
                id = it.id, name = it.name, objective = it.objective, roleId = it.roleId,
                dependsOn = it.dependsOn, requiresHumanApproval = it.requiresHumanApproval,
            )
        }
}
