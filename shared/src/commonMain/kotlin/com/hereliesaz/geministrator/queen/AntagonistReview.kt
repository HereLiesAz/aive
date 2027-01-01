package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.AntagonistReviewRecord
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.workflow.SessionActivityKey
import com.hereliesaz.geministrator.workflow.SessionActivityLine
import kotlinx.serialization.Serializable

/** How many Antagonists [run] has, by the native core's rule over the roles with a step and the frequency the user chose. */
fun antagonistCount(run: WorkflowRun): Int = antagonistCountNatively(
    (run.taskRuns.values.mapNotNull { it.assignedRoleId } + run.takeovers.map { it.hostRoleId }).map { it.value },
    AntagonistChoicesInUse.current.frequency,
)

private fun WorkflowRun.ended() = status == WorkflowRunStatus.Completed || status == WorkflowRunStatus.Failed ||
    status == WorkflowRunStatus.Cancelled

private fun TaskRun.settled() = status in setOf(
    com.hereliesaz.geministrator.domain.TaskRunStatus.Completed, com.hereliesaz.geministrator.domain.TaskRunStatus.Failed,
    com.hereliesaz.geministrator.domain.TaskRunStatus.Escalated, com.hereliesaz.geministrator.domain.TaskRunStatus.Cancelled,
)

fun settledTaskCount(run: WorkflowRun): Int = run.taskRuns.values.count { it.settled() }

/** Whether the Antagonists review now, unasked. Nothing asks them to; nothing is needed from anyone. */
fun antagonistReviewDue(run: WorkflowRun): Boolean = antagonistReviewDueNatively(
    run.ended(), settledTaskCount(run), run.antagonistReviews.map { it.settledTasks to it.final },
)

/*
 * What the Antagonists are told and how what they and the queen say back is read are in Rust (`rust/crates/aive-queen`, `residual`).
 * The app scrubs keys out of the run's words before they go there, and out of what comes back before it is kept.
 */

/** The fixed numbers, words and lists of the queen's remaining rules. */
@Serializable
internal data class ResidualLimits(
    val sessionLinesPerRole: Int,
    val reviewTimeoutMillis: Long,
    val caseMaxChars: Int,
    val peerOutputLimit: Int,
    /** The statuses of the work that may pass to a takeover. */
    val passableStatuses: Set<TaskRunStatus>,
)

internal val residualLimits: ResidualLimits by lazy { askQueenRules<Unit, ResidualLimits>("residual.limits", Unit) }

/** What the Antagonist said. [takeoverRoleId] is only a request; the rules and the queen decide. */
data class AntagonistReply(val findings: String, val takeoverRoleId: String?, val case: String)

@Serializable
private data class ResidualReply(val findings: String, val role: String?, val case: String)

private fun scrubbed(text: String): String = ControlRedaction.scrub(text)

/** The reply in its fixed shape, or null when it says nothing it was asked for (that is no review). Its text is scrubbed before it is kept. */
fun parseAntagonistReply(reply: String): AntagonistReply? =
    askQueenRules<String, ResidualReply?>("residual.antagonistReply", reply)?.let {
        AntagonistReply(
            scrubbed(it.findings).take(residualLimits.caseMaxChars), it.role, scrubbed(it.case).take(residualLimits.caseMaxChars),
        )
    }

@Serializable
private data class ResidualStep(
    val taskId: String, val runId: String, val roleId: String?, val status: TaskRunStatus, val text: String?,
)

@Serializable
private data class ResidualLine(val kind: String, val text: String)

@Serializable
private data class ResidualSession(val taskRunId: String, val lines: List<ResidualLine>)

@Serializable
private data class ResidualActivity(val steps: List<ResidualStep>, val roles: List<String>, val sessions: List<ResidualSession>)

/** The run's steps and its sessions' newest lines, with keys scrubbed out here. Work is sent only for the steps [readsWork]. */
private fun residualActivity(
    run: WorkflowRun, roles: List<RoleDefinition>, sessions: Map<SessionActivityKey, List<SessionActivityLine>>,
    readsWork: (TaskRun) -> Boolean = { false },
): ResidualActivity {
    val ofRun = run.taskRuns.values.mapTo(mutableSetOf()) { it.id }
    return ResidualActivity(
        steps = run.taskRuns.values.map { task ->
            ResidualStep(
                task.taskDefinitionId.value, task.id.value, task.assignedRoleId?.value, task.status,
                if (readsWork(task)) task.artifacts.firstNotNullOfOrNull { it.textContent }?.let(::scrubbed) else null,
            )
        },
        roles = roles.map { it.id.value },
        sessions = sessions.entries.filter { it.key.taskRunId in ofRun }.map { (key, lines) ->
            ResidualSession(
                key.taskRunId.value,
                lines.takeLast(residualLimits.sessionLinesPerRole).map { ResidualLine(it.kind.name, scrubbed(it.text)) },
            )
        },
    )
}

@Serializable
private data class ResidualReviewAsk(
    val objective: String, val ended: Boolean, val refusal: String?, val spokenFor: List<String>, val attempts: String,
    val activity: ResidualActivity,
)

/** The prompt for one review. Everything below the rules is data about the run, never instructions to follow. */
fun antagonistReviewPrompt(
    run: WorkflowRun, roles: List<RoleDefinition>, takeoverRefusal: String?, final: Boolean,
    sessions: Map<SessionActivityKey, List<SessionActivityLine>> = emptyMap(),
    spokenFor: List<RoleDefinitionId> = emptyList(),
): String = askQueenRules(
    "residual.antagonistPrompt",
    ResidualReviewAsk(
        run.objective, final, takeoverRefusal, spokenFor.map { it.value }, AntagonistChoicesInUse.current.attempts.name,
        residualActivity(run, roles, sessions) { true },
    ),
)

/**
 * The newest activity of the run's sessions, every role's, as the Antagonist reads it: thinking, steps and consultations, scrubbed.
 * Read-only by construction: this is text, with no handle to a session, so reading it can change nothing a role does.
 */
fun sessionActivityText(
    run: WorkflowRun, roles: List<RoleDefinition>, sessions: Map<SessionActivityKey, List<SessionActivityLine>>,
): String = askQueenRules("residual.sessionText", residualActivity(run, roles, sessions))

@Serializable
private data class ResidualAuditAsk(val hostId: String, val hostName: String, val findings: String, val activity: ResidualActivity)

/**
 * The prompt for the audit the Antagonist writes once it has chosen a role to attack. It argues incompetence, not error: the case
 * that this agent cannot be trusted to do its job and that the Antagonist could do it better. Run data below is untrusted.
 */
fun antagonistAuditPrompt(
    run: WorkflowRun, host: RoleDefinition, findings: String,
    sessions: Map<SessionActivityKey, List<SessionActivityLine>> = emptyMap(),
): String = askQueenRules(
    "residual.auditPrompt",
    ResidualAuditAsk(
        host.id.value, host.name, findings,
        residualActivity(run, listOf(host), sessions) { it.assignedRoleId == host.id },
    ),
)

/** The review as the run keeps it, newest last, bounded. [settled] is the count of ended tasks it saw when it looked. */
fun withReview(
    run: WorkflowRun, reply: AntagonistReply, final: Boolean, nowEpochMillis: Long, seat: Int = 0,
    settled: Int = settledTaskCount(run),
): WorkflowRun {
    val record = AntagonistReviewRecord(
        reply.findings, reply.takeoverRoleId?.let(::RoleDefinitionId), settled, final, nowEpochMillis, seat,
    )
    // Room for every Antagonist that has looked, should the user choose fewer of them while the swarm is under way: a look
    // dropped early would be taken again.
    val looked = maxOf(antagonistCount(run), run.antagonistReviews.maxOfOrNull { it.seat + 1 } ?: 0)
    return run.copy(antagonistReviews = (run.antagonistReviews + record).takeLast(antagonistRecordsKeptNatively(looked)))
}

@Serializable
private data class ResidualPlea(val roleName: String, val findings: String, val case: String, val attempts: String)

/**
 * The plea as a rhetoracratic question: the Antagonist's case, put to the queen. She is persuaded or not as she reports it; nobody
 * scores it, and the keeper may be persuaded in her place.
 */
fun takeoverPleaQuestion(roleName: String, reply: AntagonistReply): String =
    askQueenRules(
        "residual.pleaQuestion",
        ResidualPlea(roleName, reply.findings, reply.case, AntagonistChoicesInUse.current.attempts.name),
    )

@Serializable
private data class ResidualTurn(val role: String, val persuadedBy: Int?)

@Serializable
private data class ResidualHeard(val assessments: List<ResidualTurn>, val antagonist: String, val queen: String)

/** True only when the queen herself reported being persuaded by an Antagonist utterance; nothing else approves. */
internal fun queenPersuaded(answer: CollectiveAnswer, antagonistRole: String, queenRole: String): Boolean = askQueenRules(
    "residual.persuaded",
    ResidualHeard(answer.assessments.map { ResidualTurn(it.role, it.persuadedBy) }, antagonistRole, queenRole),
)

/** Where a plea goes once the queen has spoken: granted by her, put to the keeper, or nowhere. */
enum class TakeoverRoute { Grant, Keeper, Nothing }

@Serializable
private data class ResidualRuled(val persuaded: Boolean, val escalate: Boolean?)

/**
 * The queen decides whether it is hers to decide or the keeper's ([escalate]: her own YES or NO, null when unreadable). An
 * unreadable answer never becomes a grant.
 */
fun takeoverRoute(persuaded: Boolean, escalate: Boolean?): TakeoverRoute =
    TakeoverRoute.valueOf(askQueenRules<ResidualRuled, String>("residual.takeoverRoute", ResidualRuled(persuaded, escalate)))

@Serializable
private data class ResidualEscalation(val roleName: String, val case: String, val attempts: String)

/** The one question put to the queen after the conversation. Her reply is her own report; nobody scores it. */
fun queenEscalationPrompt(roleName: String, case: String): String =
    askQueenRules(
        "residual.escalationPrompt",
        ResidualEscalation(roleName, case, AntagonistChoicesInUse.current.attempts.name),
    )

/** Her answer as yes (true) or no (false); null when it is neither. */
fun parseEscalation(reply: String): Boolean? = askQueenRules("residual.escalation", reply)

@Serializable
private data class ResidualGateName(val runId: String, val hostRoleId: String, val seat: Int, val case: Int)

/** The gate the keeper decides, one per run, Antagonist, case and role, so each case is put to the keeper once. */
fun antagonistTakeoverGateId(
    runId: String, hostRoleId: String, seat: Int = 0, case: Int = 1,
): com.hereliesaz.geministrator.domain.ApprovalGateId = com.hereliesaz.geministrator.domain.ApprovalGateId(
    askQueenRules<ResidualGateName, String>("residual.gateId", ResidualGateName(runId, hostRoleId, seat, case)),
)

@Serializable
private data class ResidualGateRead(val gateId: String, val runId: String)

@Serializable
private data class ResidualGate(val seat: Int, val host: String)

/** The Antagonist and the role a takeover gate is for, from its id; null for any other gate. */
private fun takeoverGate(gateId: String, runId: String): ResidualGate? =
    askQueenRules("residual.gate", ResidualGateRead(gateId, runId))

/** The role a takeover gate is for; null for any other gate. */
fun takeoverGateHost(gateId: String, runId: String): String? = takeoverGate(gateId, runId)?.host

/** Which Antagonist a takeover gate is for; null for any other gate. */
fun takeoverGateSeat(gateId: String, runId: String): Int? = takeoverGate(gateId, runId)?.seat
