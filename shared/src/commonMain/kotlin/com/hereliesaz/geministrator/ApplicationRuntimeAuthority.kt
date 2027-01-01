package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.domain.isRoleCollectionMarkerId
import com.hereliesaz.geministrator.domain.isUntrusted
import com.hereliesaz.geministrator.domain.isUntrustedContext
import com.hereliesaz.geministrator.domain.resolveRoleCollection
import com.hereliesaz.geministrator.events.ApprovalDecisionReceived
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.hereliesaz.geministrator.orchestration.RunExtension
import com.hereliesaz.geministrator.queen.AuthorityCreature
import com.hereliesaz.geministrator.queen.AuthorityRun
import com.hereliesaz.geministrator.queen.AuthoritySituation
import com.hereliesaz.geministrator.queen.AuthorityStep
import com.hereliesaz.geministrator.queen.AuthorityVerdict
import com.hereliesaz.geministrator.queen.QueenAct
import com.hereliesaz.geministrator.queen.QueenChange
import com.hereliesaz.geministrator.queen.QueenRefusalReason
import com.hereliesaz.geministrator.queen.askWithin
import com.hereliesaz.geministrator.queen.authorityCheck
import com.hereliesaz.geministrator.queen.authorityOptions
import com.hereliesaz.geministrator.queen.authorityPrompt
import com.hereliesaz.geministrator.queen.authorityReview
import com.hereliesaz.geministrator.queen.trainingRunInfo
import com.hereliesaz.geministrator.workflow.HabitApproval
import com.hereliesaz.geministrator.workflow.canMutate
import com.hereliesaz.geministrator.workflow.definitionFor
import com.hereliesaz.geministrator.workflow.isTerminal as isRunTerminal

/*
 * An agent queen changes the ecology and the swarm herself (docs/architecture/REWARD_LEARNING.md, "Ruled 2026-12-30").
 * What she may change and what is denied is decided in Rust (aive-queen/src/authority.rs); this applies what was
 * accepted and records every change, the refused ones too.
 */

private const val TURN_TIMEOUT_MILLIS = 90_000L

/** Whether [definition] is a swarm of hers to change: a training, habit or dispute test swarm runs as it was made. */
internal fun authorityCovers(definition: WorkflowDefinition, run: WorkflowRun): Boolean {
    if (run.id.value.startsWith("dispute-test-run-") || trainingRunInfo(definition) != null) return false
    val work = definition.tasks.filter { it.executor !is TaskExecutor.HumanApproval }
    return work.isEmpty() || work.any { HabitApproval.operationOf(it.name) == null }
}

/**
 * One turn of hers over the run [runId]. Only where her role is filled by an agent: a programmatic queen is asked for
 * nothing and chooses, by rule, from [queenOptions].
 */
internal suspend fun ApplicationRuntime.takeQueenTurn(runId: WorkflowRunId) {
    val (models, roles) = trainingModels()
    models ?: return
    if (roles.firstOrNull { it.id == BuiltInRoles.Orchestrator.id }?.executionSource != RoleExecutionSource.Agent) return
    val situation = authoritySituation(runId) ?: return
    val id = runId.value
    val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(listOf(id), captureWorkflowId = id)
    val reply = try {
        val queen = memory.configuredVoice(models.queen, BuiltInRoles.Orchestrator.id.value, "authority:$id", rolesInEffect())
        askWithin(queen, authorityPrompt(situation), TURN_TIMEOUT_MILLIS, models.mayCall)
    } finally {
        memory.flushReplies()
    } ?: return
    applyQueenReply(runId, reply)
}

/** Takes her reply about [runId]: what is hers to change is changed, what is not is refused, and both are recorded. */
internal suspend fun ApplicationRuntime.applyQueenReply(runId: WorkflowRunId, reply: String) {
    // Read again: the swarm may have moved while she thought.
    val situation = authoritySituation(runId) ?: return
    val verdict = authorityReview(situation, reply)
    if (!verdict.readable) {
        AppLog.record("queen", "Her reply about ${runId.value} was not in the form asked for; nothing changed.")
        return
    }
    applyQueenVerdict(runId, verdict)
}

/** The changes of a fixed shape a queen that chooses by rule may make now. */
internal suspend fun ApplicationRuntime.queenOptions(runId: WorkflowRunId): List<QueenChange> =
    authoritySituation(runId)?.let(::authorityOptions).orEmpty()

/** Takes what a rule chose from [queenOptions]; each is checked again against things as they now stand. */
internal suspend fun ApplicationRuntime.applyQueenOptions(runId: WorkflowRunId, chosen: List<QueenChange>) {
    val situation = authoritySituation(runId) ?: return
    applyQueenVerdict(runId, authorityCheck(situation, chosen))
}

private suspend fun ApplicationRuntime.applyQueenVerdict(runId: WorkflowRunId, verdict: AuthorityVerdict) {
    for (refusal in verdict.refused) {
        val target = refusal.target.takeIf { it.isNotEmpty() }
        val change = QueenChange(
            op = refusal.op,
            step = target?.takeIf { refusal.op.startsWith("step.") },
            creature = target?.takeIf { refusal.op.startsWith("creature.") },
            value = target?.takeIf { refusal.op.startsWith("value.") },
            why = refusal.why,
        )
        recordAct(QueenAct(queenNow(), runId.value, change, refusal.reason))
    }
    for (change in verdict.accepted) {
        val before = previous(runId, change)
        val failed = runCatchingCancellable { applyChange(runId, change) }
            .getOrElse { it.message ?: it::class.simpleName.orEmpty() }
        recordAct(
            QueenAct(
                queenNow(), runId.value, change,
                refused = QueenRefusalReason.NotPossible.takeIf { failed != null },
                detail = failed ?: before,
            ),
        )
    }
    if (verdict.refused.isNotEmpty() || verdict.accepted.isNotEmpty()) queenRecorded()
}

@OptIn(kotlin.time.ExperimentalTime::class)
private fun queenNow(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

private fun ApplicationRuntime.recordAct(act: QueenAct) {
    authority.add(act)
    val change = act.change
    val target = change.step ?: change.creature ?: change.value ?: act.runId
    val said = listOfNotNull(
        change.objective, change.instructions, change.name, change.description, change.role, change.source,
        change.number?.toString(),
    ).joinToString(" | ")
    val outcome = act.refused?.let { "refused ($it)" } ?: "changed"
    AppLog.record(
        "queen",
        "Queen $outcome: ${change.op} $target" +
            (if (said.isEmpty()) "" else " -> $said") +
            (if (act.detail.isEmpty()) "" else if (act.refused != null) ". ${act.detail}" else " (was: ${act.detail})") +
            (if (change.why.isEmpty()) "" else ". Why: ${change.why}"),
    )
}

private suspend fun ApplicationRuntime.storedRoles(): List<RoleDefinition> =
    resolveRoleCollection(persistence.roles.all()).filterNot { isRoleCollectionMarkerId(it.id.value) }

/** What a change writes over, for the record; empty when it writes over nothing. */
private suspend fun ApplicationRuntime.previous(runId: WorkflowRunId, change: QueenChange): String {
    val task = change.step?.let { id -> queenDefinition(runId)?.tasks?.firstOrNull { it.id.value == id } }
    val role = change.creature?.let { id -> storedRoles().firstOrNull { it.id.value == id } }
    return when (change.op) {
        "step.reword" -> task?.let { it.objective + it.acceptanceCriteria.joinToString("") { c -> " / " + c.description } }
        "step.assign" -> task?.roleId?.value
        "creature.instructions" -> role?.instructions
        "creature.describe" -> role?.let { it.name + ": " + it.description }
        "creature.source" -> role?.preferredProviderId?.value
        "value.set", "swarm.atOnce", "creature.echo", "creature.reserve" -> change.was?.toString()
        else -> null
    }.orEmpty()
}

internal suspend fun ApplicationRuntime.authoritySituation(runId: WorkflowRunId): AuthoritySituation? {
    val run = persistence.runs.get(runId) ?: return null
    val definition = queenDefinition(runId) ?: return null
    if (!authorityCovers(definition, run)) return null
    val roles = storedRoles()
    val rolesById = (roles + run.roleSnapshot).associateBy { it.id }
    val approved = persistence.events.forRun(runId).filterIsInstance<ApprovalDecisionReceived>()
        .filter { it.approved }.mapNotNullTo(mutableSetOf()) { it.taskDefinitionId }
    val tasks = definition.tasks.associateBy { it.id }
    fun afterApproval(task: TaskDefinition, seen: MutableSet<TaskDefinitionId>): Boolean = task.dependsOn.any { id ->
        id in approved || (seen.add(id) && tasks[id]?.let { afterApproval(it, seen) } == true)
    }
    val steps = definition.tasks.map { task ->
        val state = run.taskRuns[task.id]
        val role = task.roleId?.let(rolesById::get)
        AuthorityStep(
            id = task.id.value,
            name = ControlRedaction.scrub(task.name),
            status = (state?.status ?: TaskRunStatus.Created).name,
            roleId = task.roleId?.value,
            dependsOn = task.dependsOn.map { it.value },
            objective = ControlRedaction.scrub(task.objective),
            acceptance = task.acceptanceCriteria.map { ControlRedaction.scrub(it.description) },
            // An approval step's words are what a person is asked to approve; a step that changes something after an
            // approval was approved as it is written.
            approved = task.executor is TaskExecutor.HumanApproval || task.id in approved ||
                (task.effectiveExecutor().canMutate(task, role) && afterApproval(task, mutableSetOf())),
            requiresAuthority = task.requiredRoleAuthority?.name,
        )
    }
    val held = creatureHoldings(roles.filter { it.executionSource == RoleExecutionSource.Agent })
    // Instructions go with the creatures that have a step here; the rest of the roster is named only.
    val working = definition.tasks.mapNotNullTo(mutableSetOf()) { it.roleId }
    return AuthoritySituation(
        objective = ControlRedaction.scrub(run.objective),
        run = AuthorityRun(
            live = !run.status.isRunTerminal(),
            awaitingPlan = definition.tasks.any {
                it.id.value == RunExtension.GATE_STEP_ID && run.taskRuns[it.id]?.status != TaskRunStatus.Completed
            },
            frozen = run.globalPause != null || run.spendPause != null,
            keeperPaused = run.keeperPause != null,
            pausedByQueen = authority.restIsHers(runId.value, run.keeperPause?.pausedAtEpochMillis),
            untrusted = run.objectiveProvenance.isUntrusted() ||
                run.taskRuns.values.any { state -> state.artifacts.any { it.isUntrustedContext() } },
            atOnce = definition.concurrencyPolicy.maxConcurrentTasks,
        ),
        steps = steps,
        creatures = roles.map { role ->
            AuthorityCreature(
                id = role.id.value,
                name = role.name,
                enabled = role.enabled,
                agent = role.executionSource == RoleExecutionSource.Agent,
                source = role.preferredProviderId?.value,
                capabilities = role.capabilitiesRequired.map { it.name },
                authorities = role.authorities.map { it.name },
                tools = role.toolCeiling,
                surfaces = role.surfaces.map { it.alias },
                instructions = if (role.id in working) ControlRedaction.scrub(role.instructions) else "",
                echo = held[role.id]?.first,
                reserve = held[role.id]?.second,
            )
        },
        sources = providerRegistry.providerIds.map { it.value }.sorted(),
        // The dispute rounds stand at the keeper's adopted number until she sets her own. The memory values are the
        // keeper's memory settings.
        values = EcologyValueBook.now().let { values ->
            values.named() + (EcologyValues.DISPUTE_ROUNDS_NAME to
                (values.disputeRounds ?: providerRegistry.decisionRules.rules().disputeRounds)) +
                MemoryRuntimeBridge.values?.named().orEmpty()
        },
    )
}

/** Applies one accepted change; null when done, else why it could not be. */
private suspend fun ApplicationRuntime.applyChange(runId: WorkflowRunId, change: QueenChange): String? {
    val step = change.step?.let(::TaskDefinitionId)
    return when (change.op) {
        "step.reword" -> queenEditSteps(runId, added = false) { tasks ->
            tasks.map { task ->
                if (task.id != step) task else task.copy(
                    objective = change.objective ?: task.objective,
                    acceptanceCriteria = change.acceptance?.map(::AcceptanceCriterion) ?: task.acceptanceCriteria,
                )
            }
        }
        "step.assign" -> {
            val role = RoleDefinitionId(requireNotNull(change.role))
            queenEditSteps(runId, added = false, reassigned = requireNotNull(step) to role) { tasks ->
                tasks.map { task ->
                    if (task.id != step) task else task.copy(
                        roleId = role,
                        executor = (task.executor as? TaskExecutor.RoleAgent)?.copy(roleId = role) ?: task.executor,
                    )
                }
            }
        }
        "step.wait" -> queenEditSteps(runId, added = true) { tasks ->
            tasks.map { task ->
                if (task.id != step) task else task.copy(dependsOn = task.dependsOn + change.after.map(::TaskDefinitionId))
            }
        }
        "step.add" -> queenEditSteps(runId, added = true) { tasks ->
            val id = requireNotNull(step)
            tasks.map { task ->
                if (task.id.value !in change.then) task else task.copy(dependsOn = task.dependsOn + id)
            } + TaskDefinition(
                id = id,
                name = requireNotNull(change.name),
                objective = requireNotNull(change.objective),
                roleId = RoleDefinitionId(requireNotNull(change.role)),
                dependsOn = change.after.mapTo(linkedSetOf(), ::TaskDefinitionId),
                approvalPolicy = if (change.gate) ApprovalPolicy.HumanApproval else ApprovalPolicy.None,
            )
        }
        "step.redo" -> {
            rewindToTask(requireNotNull(step), runId)
            null
        }
        "swarm.rest" -> {
            setKeeperPause(true, runId)
            val since = persistence.runs.get(runId)?.keeperPause?.pausedAtEpochMillis
            if (since == null) "The swarm did not pause." else {
                authority.rested(runId.value, since)
                null
            }
        }
        "swarm.resume" -> {
            if (!authority.restIsHers(runId.value, persistence.runs.get(runId)?.keeperPause?.pausedAtEpochMillis)) {
                "That pause is not her rest."
            } else {
                setKeeperPause(false, runId)
                null
            }
        }
        "swarm.stop" -> if (cancelActiveRun(runId)) null else "The swarm was not running."
        "swarm.atOnce" -> queenSetAtOnce(runId, requireNotNull(change.number))
        "creature.instructions" -> editRole(change.creature) { it.copy(instructions = requireNotNull(change.instructions)) }
        "creature.describe" -> editRole(change.creature) {
            it.copy(name = change.name ?: it.name, description = change.description ?: it.description)
        }
        "creature.source" -> editRole(change.creature) {
            it.copy(preferredProviderId = AgentProviderId(requireNotNull(change.source)))
        }
        "creature.echo" -> setHolding(change, CreatureHolding.Echo)
        // A dormant creature given a reserve wakes, as it does when what starved it is taken back.
        "creature.reserve" -> setHolding(change, CreatureHolding.Reserve).also { if (it == null) wakeDormantRoles() }
        "creature.sleep" -> editRole(change.creature) { it.copy(enabled = false, dormant = false) }
        "creature.wake" -> editRole(change.creature) { it.copy(enabled = true, dormant = false) }
        "creature.make" -> {
            val roles = storedRoles()
            val parent = roles.firstOrNull { it.id.value == change.parent } ?: return "The parent is gone."
            val id = RoleDefinitionId(requireNotNull(change.creature))
            if (roles.any { it.id == id }) return "There is a creature by that name already."
            // Everything it may do, use and spend is the parent's.
            saveRole(
                parent.copy(
                    id = id,
                    name = requireNotNull(change.name),
                    description = change.description ?: parent.description,
                    instructions = requireNotNull(change.instructions),
                    enabled = true,
                    dormant = false,
                    parents = listOf(parent.id),
                    hatchedFromRunId = null,
                ),
            )
            null
        }
        "value.set" -> {
            val name = requireNotNull(change.value)
            val number = requireNotNull(change.number)
            if (name.startsWith("memory.")) {
                val memory = MemoryRuntimeBridge.values ?: return "Memory is not attached."
                memory.set(name, number)
            } else {
                authority.setValue(name, number, queenNow())
            }
            null
        }
        else -> "There is no such change."
    }
}

private suspend fun ApplicationRuntime.setHolding(change: QueenChange, holding: CreatureHolding): String? {
    val id = RoleDefinitionId(requireNotNull(change.creature))
    if (storedRoles().none { it.id == id }) return "The creature is gone."
    authority.setCreature(CreatureSet(queenNow(), holding, id, requireNotNull(change.number), requireNotNull(change.was)))
    return null
}

private suspend fun ApplicationRuntime.editRole(id: String?, edit: (RoleDefinition) -> RoleDefinition): String? =
    if (id != null && changeRole(id, edit)) null else "The creature is gone."

/** The live definition of [runId], or the one kept with the run. */
private suspend fun ApplicationRuntime.queenDefinition(runId: WorkflowRunId): WorkflowDefinition? =
    liveDefinition(runId) ?: persistence.runs.get(runId)?.let { it.definitionSnapshot ?: persistence.definitionFor(it) }
