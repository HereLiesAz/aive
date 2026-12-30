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
 * What an Antagonist is told before it pleads. It may take over one role in a hive run, once, and may put its case twice; the
 * takeover ends with the run and a rerun starts without it; it stays the Antagonist while it acts; and it needs the queen or the
 * keeper to be persuaded.
 */
const val ANTAGONIST_TAKEOVER_RULES: String =
    "You may take over one role in this hive run, once, and you may put your case for it twice. It ends when this run ends; a rerun " +
        "starts without it, and you may not ask for a second role. You stay the Antagonist while you act: the role keeps its " +
        "authorities and tools, and only work that has not started passes to you. It happens only if the queen or the user is persuaded."

private fun ended(run: WorkflowRun) =
    run.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)

private fun seatFacts(run: WorkflowRun, seat: Int) =
    SeatFacts(
        ended(run), run.takeovers.any { it.seat == seat }, run.antagonistAttacks.any { it.seat == seat },
        casesPut(run, seat),
    )

/** How many cases the Antagonist in [seat] has put to the queen in [run]. */
fun casesPut(run: WorkflowRun, seat: Int): Int = run.antagonistCases.count { it == seat }

private fun hostFacts(run: WorkflowRun, host: RoleDefinition, seat: Int) = HostFacts(
    antagonist = host.id == BuiltInRoles.Antagonist.id,
    nanny = host.id == com.hereliesaz.geministrator.domain.HallMonitorRole.id,
    agent = host.executionSource == RoleExecutionSource.Agent,
    enabled = host.enabled,
    spokenFor = host.id in rolesSpokenFor(run, seat),
    unstartedWork = run.taskRuns.values.any { it.assignedRoleId == host.id && it.canPassToTakeover() },
)

/** Why the Antagonist in [seat] has no takeover left to ask for, whatever the role; null when it has. */
fun takeoverSpent(run: WorkflowRun, seat: Int): String? = antagonistSpentNatively(seatFacts(run, seat))

/** The roles no Antagonist but [seat]'s may go for: taken over, or with a case being made against them. */
fun rolesSpokenFor(run: WorkflowRun, seat: Int): List<com.hereliesaz.geministrator.domain.RoleDefinitionId> =
    (run.takeovers.map { it.hostRoleId } + run.antagonistAttacks.filter { it.seat != seat }.map { it.hostRoleId }).distinct()

/** Why the Antagonist in [seat] cannot put a case for [host] now; null when it can. No two go after the same role. */
fun takeoverRefusal(run: WorkflowRun, host: RoleDefinition?, seat: Int = 0): String? =
    antagonistCaseRefusalNatively(seatFacts(run, seat), host?.let { hostFacts(run, it, seat) })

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
    if (run.takeovers.none { it.hostRoleId == role.id }) return role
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
 * The run once [approvedBy] is persuaded by the Antagonist in [seat]; null when the role can no longer be taken. That Antagonist brings its
 * own token budget and whatever is left of [host]'s in this run (what the role has not spent), never a fresh allowance for the role.
 * The Antagonists spend from one total, the sum of what each takeover brought.
 */
fun grantTakeover(
    run: WorkflowRun, host: RoleDefinition?, approvedBy: com.hereliesaz.geministrator.domain.TakeoverApprover,
    plea: String, nowEpochMillis: Long, seat: Int = 0,
): WorkflowRun? {
    val refusal = antagonistGrantRefusalNatively(seatFacts(run, seat), host?.let { hostFacts(run, it, seat) })
    if (refusal != null || host == null) return null
    val own = (run.roleSnapshot.firstOrNull { it.id == BuiltInRoles.Antagonist.id } ?: BuiltInRoles.Antagonist).effectiveTokenBudget()
    val ceiling = antagonistCeilingNatively(host.effectiveTokenBudget(), run.roleTokensSpent(host.id), own)
    return run.copy(
        takeovers = run.takeovers + RoleTakeover(
            host.id, approvedBy, plea.take(1200), nowEpochMillis, ceiling, run.roleTokensSpent(host.id), seat,
        ),
        antagonistAttacks = run.antagonistAttacks.filter { it.seat != seat },
    )
}

/** The case of the Antagonist in [seat] against [host] at [stage]; the run is unchanged once it has ended or that one has its takeover. */
fun withAttack(
    run: WorkflowRun, host: com.hereliesaz.geministrator.domain.RoleDefinitionId, stage: com.hereliesaz.geministrator.domain.AntagonistStage,
    nowEpochMillis: Long, seat: Int = 0,
): WorkflowRun {
    if (run.takeovers.any { it.seat == seat } ||
        run.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)
    ) return run
    val made = run.antagonistAttacks.firstOrNull { it.seat == seat && it.hostRoleId == host }
    // The same case keeps when it began.
    val attack = com.hereliesaz.geministrator.domain.AntagonistAttack(host, stage, made?.sinceEpochMillis ?: nowEpochMillis, seat)
    return run.copy(antagonistAttacks = (run.antagonistAttacks.filter { it.seat != seat } + attack).sortedBy { it.seat })
}

/** The run with no case being made by [seat], or by anyone when null. */
fun withoutAttack(run: WorkflowRun, seat: Int? = null): WorkflowRun {
    val left = if (seat == null) emptyList() else run.antagonistAttacks.filter { it.seat != seat }
    return if (left.size == run.antagonistAttacks.size) run else run.copy(antagonistAttacks = left)
}
