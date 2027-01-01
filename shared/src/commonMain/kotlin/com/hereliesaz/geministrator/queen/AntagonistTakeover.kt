package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.RoleTakeover
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.workflow.roleTokensSpent
import kotlinx.serialization.Serializable

/**
 * What an Antagonist is told before it pleads. It may take over one role in a hive run, once, and may put its case twice; the
 * takeover ends with the run and a rerun starts without it; it stays the Antagonist while it acts; and it needs the queen or the
 * keeper to be persuaded. The words are fixed: the counts actually held to are the user's ([AntagonistChoices]).
 */
val ANTAGONIST_TAKEOVER_RULES: String get() = residualLimits.takeoverRules

private fun ended(run: WorkflowRun) =
    run.status in setOf(WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)

private fun seatFacts(run: WorkflowRun, seat: Int) =
    SeatFacts(
        ended(run), takeoversHeld(run, seat), run.antagonistAttacks.any { it.seat == seat },
        casesPut(run, seat),
    )

private fun takeoversHeld(run: WorkflowRun, seat: Int): Int = run.takeovers.count { it.seat == seat }

/** How many cases the Antagonist in [seat] has put to the queen in [run]. */
fun casesPut(run: WorkflowRun, seat: Int): Int = run.antagonistCases.count { it == seat }

private fun hostFacts(run: WorkflowRun, host: RoleDefinition, seat: Int) = HostFacts(
    antagonist = host.id == BuiltInRoles.Antagonist.id,
    nanny = host.id == com.hereliesaz.geministrator.domain.HallMonitorRole.id,
    agent = host.executionSource == RoleExecutionSource.Agent,
    enabled = host.enabled,
    mine = run.takeovers.any { it.seat == seat && it.hostRoleId == host.id },
    spokenFor = host.id in rolesSpokenFor(run, seat),
    unstartedWork = run.taskRuns.values.any { it.assignedRoleId == host.id && it.canPassToTakeover() },
)

/** Why the Antagonist in [seat] has no takeover left to ask for, whatever the role; null when it has. */
fun takeoverSpent(run: WorkflowRun, seat: Int): String? =
    antagonistSpentNatively(seatFacts(run, seat), AntagonistChoicesInUse.current)

@Serializable
private data class ResidualAttackOf(val seat: Int, val host: String)

@Serializable
private data class ResidualOthers(val takeovers: List<ResidualAttackOf>, val attacks: List<ResidualAttackOf>, val seat: Int)

/** The roles another Antagonist than [seat]'s has: taken over, or with a case being made against them. */
fun rolesSpokenFor(run: WorkflowRun, seat: Int): List<com.hereliesaz.geministrator.domain.RoleDefinitionId> =
    askQueenRules<ResidualOthers, List<String>>(
        "residual.spokenFor",
        ResidualOthers(
            run.takeovers.map { ResidualAttackOf(it.seat, it.hostRoleId.value) },
            run.antagonistAttacks.map { ResidualAttackOf(it.seat, it.hostRoleId.value) },
            seat,
        ),
    ).map { com.hereliesaz.geministrator.domain.RoleDefinitionId(it) }

/** Why the Antagonist in [seat] cannot put a case for [host] now; null when it can. No two go after the same role. */
fun takeoverRefusal(run: WorkflowRun, host: RoleDefinition?, seat: Int = 0): String? =
    antagonistCaseRefusalNatively(seatFacts(run, seat), host?.let { hostFacts(run, it, seat) }, AntagonistChoicesInUse.current)

/** Work passes only while it has not begun, so nothing executes twice. */
fun TaskRun.canPassToTakeover(): Boolean = status in residualLimits.passableStatuses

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
 * own token budget (once, however many roles it takes) and whatever is left of [host]'s in this run (what the role has not spent),
 * never a fresh allowance for the role. The Antagonists spend from one total, the sum of what each takeover brought.
 */
fun grantTakeover(
    run: WorkflowRun, host: RoleDefinition?, approvedBy: com.hereliesaz.geministrator.domain.TakeoverApprover,
    plea: String, nowEpochMillis: Long, seat: Int = 0,
): WorkflowRun? {
    val refusal = antagonistGrantRefusalNatively(
        seatFacts(run, seat), host?.let { hostFacts(run, it, seat) }, AntagonistChoicesInUse.current,
    )
    if (refusal != null || host == null) return null
    val own = (run.roleSnapshot.firstOrNull { it.id == BuiltInRoles.Antagonist.id } ?: BuiltInRoles.Antagonist).effectiveTokenBudget()
    val ceiling = antagonistCeilingNatively(
        host.effectiveTokenBudget(), run.roleTokensSpent(host.id), own, takeoversHeld(run, seat) > 0,
    )
    return run.copy(
        takeovers = run.takeovers + RoleTakeover(
            host.id, approvedBy, plea.take(residualLimits.caseMaxChars), nowEpochMillis, ceiling, run.roleTokensSpent(host.id), seat,
        ),
        antagonistAttacks = run.antagonistAttacks.filter { it.seat != seat },
    )
}

@Serializable
private data class ResidualAttack(val seat: Int, val hostRoleId: String, val sinceEpochMillis: Long)

@Serializable
private data class ResidualNewAttack(
    val ended: Boolean, val taken: Boolean, val attacks: List<ResidualAttack>, val host: String, val seat: Int, val now: Long,
)

@Serializable
private data class ResidualSince(val since: Long)

/** The case of the Antagonist in [seat] against [host] at [stage]; the run is unchanged once it has ended or that one has all its takeovers. */
fun withAttack(
    run: WorkflowRun, host: com.hereliesaz.geministrator.domain.RoleDefinitionId, stage: com.hereliesaz.geministrator.domain.AntagonistStage,
    nowEpochMillis: Long, seat: Int = 0,
): WorkflowRun {
    val began = askQueenRules<ResidualNewAttack, ResidualSince?>(
        "residual.attack",
        ResidualNewAttack(
            ended(run), antagonistHoldsAllNatively(takeoversHeld(run, seat), AntagonistChoicesInUse.current),
            run.antagonistAttacks.map { ResidualAttack(it.seat, it.hostRoleId.value, it.sinceEpochMillis) },
            host.value, seat, nowEpochMillis,
        ),
    ) ?: return run
    val attack = com.hereliesaz.geministrator.domain.AntagonistAttack(host, stage, began.since, seat)
    return run.copy(antagonistAttacks = (run.antagonistAttacks.filter { it.seat != seat } + attack).sortedBy { it.seat })
}

/** The run with no case being made by [seat], or by anyone when null. */
fun withoutAttack(run: WorkflowRun, seat: Int? = null): WorkflowRun {
    val left = if (seat == null) emptyList() else run.antagonistAttacks.filter { it.seat != seat }
    return if (left.size == run.antagonistAttacks.size) run else run.copy(antagonistAttacks = left)
}
