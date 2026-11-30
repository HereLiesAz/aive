package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.RoleTakeover
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.workflow.roleTokensSpent

/**
 * What the Antagonist is told before it pleads. It may take over one role in a hive run, once; the takeover ends with the run and
 * a rerun starts without it; it stays the Antagonist while it acts; and it needs the queen or the keeper to be persuaded.
 */
const val ANTAGONIST_TAKEOVER_RULES: String =
    "You may take over one role in this hive run, once. It ends when this run ends; a rerun starts without it, and you may not " +
        "ask for a second. You stay the Antagonist while you act: the role keeps its authorities and tools, and only work that has " +
        "not started passes to you. It happens only if the queen or the keeper is persuaded."

/** Why a takeover cannot be pleaded for now; null when it can. */
fun takeoverRefusal(run: WorkflowRun, host: RoleDefinition?): String? = when {
    run.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled) -> "This run has ended."
    run.takeover != null -> "This run already has its one takeover."
    host == null -> "That role is not in this run."
    host.id == BuiltInRoles.Antagonist.id -> "The Antagonist cannot take over itself."
    host.id == com.hereliesaz.geministrator.domain.HallMonitorRole.id -> "The Nanny's governance work cannot be taken over."
    host.executionSource != RoleExecutionSource.Agent -> "Only an agent role can be taken over."
    !host.enabled -> "That role is switched off."
    run.taskRuns.values.none { it.assignedRoleId == host.id && it.canPassToTakeover() } -> "That role has no work left that has not started."
    else -> null
}

/** Work passes only while it has not begun, so nothing executes twice. */
fun TaskRun.canPassToTakeover(): Boolean = when (status) {
    TaskRunStatus.Created, TaskRunStatus.Blocked, TaskRunStatus.Ready -> true
    else -> false
}

/**
 * The role that acts on [taskRun] for a takeover: the Antagonist's own identity and instructions, so everything the task does,
 * earns or breaks is the Antagonist's (it stays the Antagonist), with the host's authorities, capabilities, surfaces, tool ceiling,
 * provider and token allowance, so it can do nothing the host could not. Work that has begun (and is not already the Antagonist's,
 * so a retry stays with it) is returned as it is, and so is any other role: nothing runs twice.
 */
fun actingRole(run: WorkflowRun, taskRun: TaskRun, role: RoleDefinition, antagonist: RoleDefinition): RoleDefinition {
    val takeover = run.takeover ?: return role
    if (role.id != takeover.hostRoleId) return role
    if (!taskRun.canPassToTakeover() && taskRun.assignedRoleId != antagonist.id) return role
    return antagonist.copy(
        enabled = true,
        authorities = role.authorities,
        capabilitiesRequired = role.capabilitiesRequired,
        surfaces = role.surfaces,
        toolCeiling = role.toolCeiling,
        preferredProviderId = role.preferredProviderId,
    )
}

/**
 * The takeover this run would hold once [approvedBy] is persuaded; null when [takeoverRefusal] says no. The Antagonist keeps its own
 * token budget and gains whatever is left of [host]'s in this run (what the role has not spent), so it can spend its own allowance
 * plus that remainder in all, never a fresh allowance for the role.
 */
fun grantTakeover(
    run: WorkflowRun, host: RoleDefinition?, approvedBy: com.hereliesaz.geministrator.domain.TakeoverApprover,
    plea: String, nowEpochMillis: Long,
): WorkflowRun? {
    if (takeoverRefusal(run, host) != null || host == null) return null
    val remainder = host.effectiveTokenBudget()?.let { (it - run.roleTokensSpent(host.id)).coerceAtLeast(0L) }
    val own = (run.roleSnapshot.firstOrNull { it.id == BuiltInRoles.Antagonist.id } ?: BuiltInRoles.Antagonist).effectiveTokenBudget()
    val ceiling = if (remainder == null || own == null) null else own + remainder
    return run.copy(
        takeover = RoleTakeover(host.id, approvedBy, plea.take(1200), nowEpochMillis, ceiling, run.roleTokensSpent(host.id)),
        antagonistAttack = null,
    )
}

/** The case against [host] at [stage] as the run records it; the run is unchanged once it has ended or already has its takeover. */
fun withAttack(
    run: WorkflowRun, host: com.hereliesaz.geministrator.domain.RoleDefinitionId, stage: com.hereliesaz.geministrator.domain.AntagonistStage,
    nowEpochMillis: Long,
): WorkflowRun = if (run.takeover != null || run.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)) run
else run.copy(antagonistAttack = com.hereliesaz.geministrator.domain.AntagonistAttack(
    host, stage, run.antagonistAttack?.takeIf { it.hostRoleId == host }?.sinceEpochMillis ?: nowEpochMillis,
))

/** The run with no case being made (the queen or the keeper was not persuaded, or it could not be made). */
fun withoutAttack(run: WorkflowRun): WorkflowRun = if (run.antagonistAttack == null) run else run.copy(antagonistAttack = null)
