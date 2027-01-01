package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.CreatureTab
import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.creatureNeedsYou
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.domain.isUntrustedContext
import com.hereliesaz.geministrator.domain.roleDisplayName
import com.hereliesaz.geministrator.workflow.STEP_ALLOWANCE_EXCEEDED
import com.hereliesaz.geministrator.workflow.SpendCaps
import com.hereliesaz.geministrator.workflow.canMutate
import com.hereliesaz.geministrator.workflow.formatUsd
import com.hereliesaz.geministrator.workflow.hasUnpricedUsage
import com.hereliesaz.geministrator.workflow.isHeldForRoleBudget
import com.hereliesaz.geministrator.workflow.knownCostUsd
import com.hereliesaz.geministrator.workflow.roleTokensSpent
import com.hereliesaz.geministrator.workflow.slowCreatureAllowedMinutes
import com.hereliesaz.geministrator.workflow.stepTokenAllowance
import com.hereliesaz.geministrator.workflow.stepTokensUsed
import com.hereliesaz.geministrator.workflow.taintInputs
import kotlinx.serialization.Serializable

/*
 * What the queen's counting, suggestion and update rules (`rust/crates/aive-queen`, module `signals`) are told of a swarm
 * and a run, and how what they say comes back.
 */

/** A step. The facts after [dependsOn] are filled in for the rules that read them. */
@Serializable
internal data class SignalsStep(
    val id: String,
    val name: String,
    val roleId: String?,
    val dependsOn: List<String>,
    /** What it is given to work from holds content from outside the keeper's own. */
    val outside: Boolean = false,
    val canMutate: Boolean = false,
    /** It is itself behind a human approval. */
    val gated: Boolean = false,
    val allowance: Long? = null,
    val inboxKey: String? = null,
    val inboxKind: String? = null,
)

@Serializable
internal data class SignalsTaskRun(
    val taskId: String,
    val status: String,
    val attempt: Int,
    val failedProviders: Int,
    val heldAttempts: Int,
    val assignedRoleId: String?,
    val blockingCode: String?,
    val needsYou: Boolean,
    val heldForBudget: Boolean,
    val stoppedAtAllowance: Boolean,
    val tokensUsed: Long,
    val timedOutAttempts: Int,
    val slowMinutes: Int?,
)

@Serializable
internal data class SignalsRun(
    val id: String,
    val status: String,
    val taskRuns: List<SignalsTaskRun>,
    val globalPause: Boolean,
    val spendPause: Boolean,
    val keeperPause: Boolean,
    val objectiveOutside: Boolean,
    val knownCostUsd: Double,
    val costText: String,
    val unpriced: Boolean,
)

@Serializable
internal data class SignalsRole(val id: String, val name: String, val label: String, val budget: Long?)

/** The warning thresholds an agent queen has set; an absent one stands at what her Rust rules use. */
@Serializable
internal data class SignalsLimits(
    val budgetPercent: Int? = null,
    val costPacePercent: Int? = null,
    val stepsLeftPercent: Int? = null,
    val failedAttempts: Int? = null,
    val blockedSteps: Int? = null,
)

@Serializable
internal data class SignalsSwarm(
    val steps: List<SignalsStep>,
    val run: SignalsRun,
    val roles: List<SignalsRole>,
    val spent: Map<String, Long>,
    val limits: SignalsLimits = SignalsLimits(),
)

internal fun signalsStep(task: TaskDefinition): SignalsStep = SignalsStep(
    id = task.id.value,
    name = task.name,
    roleId = task.roleId?.value,
    dependsOn = task.dependsOn.map { it.value },
    allowance = stepTokenAllowance(task),
)

/** [task] with what it may change and whether an approval stands in front of it. */
internal fun signalsGatedStep(task: TaskDefinition, rolesById: Map<RoleDefinitionId, RoleDefinition>): SignalsStep {
    val role = task.roleId?.let { rolesById[it] }
    val executor = task.effectiveExecutor(role)
    return signalsStep(task).copy(
        canMutate = executor.canMutate(task, role),
        gated = task.approvalPolicy == ApprovalPolicy.HumanApproval || executor is TaskExecutor.HumanApproval,
    )
}

internal fun signalsGatedSteps(definition: WorkflowDefinition, roles: Collection<RoleDefinition>): List<SignalsStep> {
    val rolesById = roles.associateBy { it.id }
    return definition.tasks.map { signalsGatedStep(it, rolesById) }
}

/** The steps as her suggestions read them: what each may change, and whether outside content reaches it. */
internal fun signalsCandidateSteps(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition>,
): List<SignalsStep> = signalsGatedSteps(definition, roles).zip(definition.tasks) { step, task ->
    step.copy(outside = definition.taintInputs(run, task).any { it.isUntrustedContext() })
}

internal fun signalsTaskRun(key: String, taskRun: TaskRun, task: TaskDefinition? = null): SignalsTaskRun = SignalsTaskRun(
    taskId = key,
    status = taskRun.status.name,
    attempt = taskRun.attempt,
    failedProviders = taskRun.failedProviders.size,
    heldAttempts = taskRun.heldAttempts,
    assignedRoleId = taskRun.assignedRoleId?.value,
    blockingCode = taskRun.blockingReason?.code,
    needsYou = creatureNeedsYou(taskRun),
    heldForBudget = taskRun.isHeldForRoleBudget(),
    stoppedAtAllowance = taskRun.blockingReason?.code == STEP_ALLOWANCE_EXCEEDED,
    tokensUsed = stepTokensUsed(taskRun),
    timedOutAttempts = taskRun.timedOutAttempts,
    slowMinutes = task?.let { slowCreatureAllowedMinutes(it, taskRun) },
)

internal fun signalsRun(definition: WorkflowDefinition, run: WorkflowRun): SignalsRun {
    val tasks = definition.tasks.associateBy { it.id }
    val cost = run.knownCostUsd()
    return SignalsRun(
        id = run.id.value,
        status = run.status.name,
        taskRuns = run.taskRuns.map { (id, taskRun) -> signalsTaskRun(id.value, taskRun, tasks[id]) },
        globalPause = run.globalPause != null,
        spendPause = run.spendPause != null,
        keeperPause = run.keeperPause != null,
        objectiveOutside = run.objectiveProvenance.isUntrusted(),
        knownCostUsd = cost,
        costText = formatUsd(cost),
        unpriced = run.hasUnpricedUsage(),
    )
}

/** The swarm and its run, with the roles they name and what each has spent. */
internal fun signalsSwarm(
    definition: WorkflowDefinition,
    run: WorkflowRun,
    roles: Collection<RoleDefinition> = emptyList(),
    steps: List<SignalsStep> = definition.tasks.map(::signalsStep),
): SignalsSwarm {
    val named = (run.taskRuns.values.mapNotNull { it.assignedRoleId } + definition.tasks.mapNotNull { it.roleId }).toSet()
    val values = EcologyValueBook.at(run.createdAtEpochMillis)
    return SignalsSwarm(
        limits = SignalsLimits(
            budgetPercent = values.warnBudgetPercent,
            costPacePercent = values.warnCostPacePercent,
            stepsLeftPercent = values.warnStepsLeftPercent,
            failedAttempts = values.warnFailedAttempts,
            blockedSteps = values.warnBlockedSteps,
        ),
        steps = steps,
        run = signalsRun(definition, run),
        roles = roles.filter { it.id in named }
            .map { SignalsRole(it.id.value, it.name, roleDisplayName(it.name), it.effectiveTokenBudget()) },
        spent = named.associate { it.value to run.roleTokensSpent(it) },
    )
}

/** The run's allowance; one that is not a finite amount paces nothing and cannot be written. */
@Serializable
internal data class SignalsCap(val usd: Double, val text: String)

internal fun signalsCap(caps: SpendCaps?): SignalsCap? =
    caps?.runCostCapUsd?.takeIf { it.isFinite() }?.let { SignalsCap(it, formatUsd(it)) }

/** A [QueenSignal] as the rules read and write it: its kind by name, and that kind's own facts. */
@Serializable
internal data class SignalsSignal(
    val kind: String,
    val taskId: String,
    val failedAttempts: Int = 0,
    val roleName: String = "",
    val roleLabel: String = "",
    val percent: Int = 0,
    val minutes: Int = 0,
    val code: String = "",
    val steps: Int = 0,
    val capUsd: String = "",
) {
    fun signal(): QueenSignal = when (kind) {
        "RepeatedFailure" -> QueenSignal.RepeatedFailure(taskId, failedAttempts)
        "FailedOver" -> QueenSignal.FailedOver(taskId)
        "BudgetBurn" -> QueenSignal.BudgetBurn(taskId, roleName, percent)
        "Stalled" -> QueenSignal.Stalled(taskId, minutes)
        "RepeatedBlock" -> QueenSignal.RepeatedBlock(taskId, code, steps)
        "CostPace" -> QueenSignal.CostPace(taskId, percent, capUsd)
        "NannyPending" -> QueenSignal.NannyPending(taskId)
        else -> error("Unknown signal: $kind")
    }
}

internal fun QueenSignal.signalsWire(): SignalsSignal = when (this) {
    is QueenSignal.RepeatedFailure -> SignalsSignal("RepeatedFailure", taskId, failedAttempts = failedAttempts)
    is QueenSignal.FailedOver -> SignalsSignal("FailedOver", taskId)
    is QueenSignal.BudgetBurn ->
        SignalsSignal("BudgetBurn", taskId, roleName = roleName, roleLabel = roleDisplayName(roleName), percent = percent)
    is QueenSignal.Stalled -> SignalsSignal("Stalled", taskId, minutes = minutes)
    is QueenSignal.RepeatedBlock -> SignalsSignal("RepeatedBlock", taskId, code = code, steps = steps)
    is QueenSignal.CostPace -> SignalsSignal("CostPace", taskId, percent = percent, capUsd = capUsd)
    is QueenSignal.NannyPending -> SignalsSignal("NannyPending", taskId)
}

@Serializable
internal data class SignalsLink(val kind: String, val id: String?, val tab: String?) {
    fun link(): QueenLink = when (kind) {
        "Creature" -> QueenLink.Creature(requireNotNull(id), CreatureTab.valueOf(requireNotNull(tab)))
        "Limits" -> QueenLink.Limits
        "Story" -> QueenLink.Story
        "Message" -> QueenLink.Message(requireNotNull(id))
        "Library" -> QueenLink.Library(requireNotNull(id))
        else -> error("Unknown link: $kind")
    }
}

@Serializable
internal data class SignalsNote(
    val id: String,
    val voice: String,
    val args: List<String>,
    val link: SignalsLink?,
    val attachedTo: String?,
    val extra: String?,
) {
    fun note(): QueenNote = QueenNote(
        id = id,
        voice = QueenVoice.valueOf(voice),
        args = args,
        link = link?.link(),
        attachedTo = attachedTo,
        extra = extra?.let(QueenVoice::valueOf),
    )
}
