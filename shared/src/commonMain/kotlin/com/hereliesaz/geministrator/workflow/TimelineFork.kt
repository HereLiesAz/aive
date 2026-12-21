package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.RunForked
import com.hereliesaz.geministrator.events.WorkflowEvent

/*
 * Fork from a tick (docs/RUST-ENGINE-RUNLOOP.md, default 57). Branches a new run from the state a run's journal shows at one
 * tick, with changed constraints. The tasks that had completed by then keep their result (carried as `TaskRerunPlanner` carries
 * them); everything else starts fresh under the new role budgets, step allowance and objective. The parent run and its journal
 * are not touched: the fork is a new run that continues it (`parentWorkflowRunIds`) and says so in its own first event.
 */

/** Whether a fork is well formed; throws [IllegalArgumentException] with the reason in the keeper's words. Rust decides. */
internal expect fun checkFork(
    journalLen: Long,
    tick: Long,
    roleBudgets: Map<String, Long>,
    stepAllowance: Long?,
    objective: String?,
)

/** What the keeper changes for the branch. Null or empty is unchanged; at least one must change. */
data class ForkRequest(
    val parentTick: Long,
    /** Token budget by role id, replacing the role's own for the branch. */
    val roleBudgets: Map<RoleDefinitionId, Long> = emptyMap(),
    /** Token allowance for each step made from a template (the steps a contract can limit). */
    val stepAllowance: Long? = null,
    /** The objective the branch works to. */
    val objective: String? = null,
)

/** A fork ready to store: the definition the branch follows, the run and its journal entry. */
data class TimelineForkResult(
    val definition: WorkflowDefinition,
    val run: WorkflowRun,
    val event: RunForked,
)

object TimelineFork {
    fun fork(
        definition: WorkflowDefinition,
        source: WorkflowRun,
        sourceEvents: List<WorkflowEvent>,
        request: ForkRequest,
        workflowRunId: WorkflowRunId,
        nowEpochMillis: Long,
        taskRunIdFactory: (TaskDefinitionId) -> TaskRunId,
        /** The branch's definition id (a copy, so earlier runs keep showing what they were given). */
        forkedDefinitionId: WorkflowDefinitionId,
    ): TimelineForkResult {
        require(source.workflowDefinitionId == definition.id) {
            "Run ${source.id.value} does not follow workflow ${definition.id.value}"
        }
        require(workflowRunId != source.id) { "A fork is a new run" }
        val roleBudgets = request.roleBudgets.mapKeys { it.key.value }
        val objective = request.objective?.trim()
        checkFork(lastTick(sourceEvents), request.parentTick, roleBudgets, request.stepAllowance, objective)
        val knownRoles = source.roleSnapshot.mapTo(mutableSetOf()) { it.id }
        request.roleBudgets.keys.forEach { require(it in knownRoles) { "Role ${it.value} is not part of this run" } }

        val completed = replayRunAt(sourceEvents, request.parentTick).tasks
            .filter { it.status == ReplayTaskState.Completed }
            .mapTo(mutableSetOf()) { TaskDefinitionId(it.task) }
        val seeds = definition.tasks.map(TaskDefinition::id).filterNotTo(mutableSetOf()) { it in completed }
        require(seeds.isNotEmpty()) { "Every task had finished by then, so there is nothing left to run differently" }
        val rerun = TaskRerunPlanner.rerunSet(definition, seeds)
        val kept = TaskRerunPlanner.keptTasks(definition, source, rerun)

        val allowance = request.stepAllowance
        val forkDefinition = definition.copy(
            id = forkedDefinitionId,
            tasks = definition.tasks.map { task ->
                val contract = task.contract
                if (allowance != null && contract != null) task.copy(contract = contract.copy(tokenAllowance = allowance)) else task
            },
        )
        val roles = source.roleSnapshot.map { role -> request.roleBudgets[role.id]?.let { role.copy(tokenBudget = it) } ?: role }
        val changedObjective = objective?.takeIf { it != source.objective }
        val fresh = WorkflowRunFactory.create(
            definition = forkDefinition,
            workflowRunId = workflowRunId,
            projectId = source.projectId,
            objective = changedObjective ?: source.objective,
            nowEpochMillis = nowEpochMillis,
            taskRunIdFactory = taskRunIdFactory,
            repository = source.repositorySnapshot,
            roles = roles,
            parentWorkflowRunIds = listOf(source.id),
            objectiveProvenance = if (changedObjective != null) ContextProvenance.KeeperWritten else source.objectiveProvenance,
        )
        val taskRuns = fresh.taskRuns.mapValues { (id, freshTaskRun) ->
            val prior = source.taskRuns[id]
            if (id in kept && prior != null) {
                TaskRerunPlanner.carry(prior, freshTaskRun.id, null, nowEpochMillis)
            } else {
                freshTaskRun
            }
        }
        val run = WorkflowRunFactory.refreshReadiness(
            definition = forkDefinition,
            run = fresh.copy(taskRuns = taskRuns),
            nowEpochMillis = nowEpochMillis,
        )
        return TimelineForkResult(
            definition = forkDefinition,
            run = run,
            event = RunForked(
                workflowRunId = workflowRunId,
                parentWorkflowRunId = source.id,
                parentTick = request.parentTick,
                roleBudgets = roleBudgets,
                stepAllowance = allowance,
                objective = changedObjective,
                occurredAtEpochMillis = nowEpochMillis,
            ),
        )
    }
}
