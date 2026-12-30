package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TaskUsage
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveExecutor
import com.hereliesaz.geministrator.events.WorkflowCreated
import com.hereliesaz.geministrator.persistence.WorkflowPersistence
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs a [TaskExecutor.NestedWorkflow] node as a real child [WorkflowRun] on the same engine and
 * persistence as its parent.
 *
 * The child run ID is derived from the parent task run and attempt, so a repeated dispatch after a
 * crash and every reconcile after a restart reattach to the same child run instead of starting a
 * duplicate. Each parent reconcile advances the child by one cycle through a coordinator owned by
 * that child (coordinator cycles are not reentrant). Human gates inside the child stay pending until
 * a person decides them; see [approvePendingHumanApproval] and [decidePending]. The parent's keeper pause, spend stop and
 * lift follow into the child on the way, and a Hall Monitor freeze of the parent stops the child's sessions.
 */
class WorkflowRunNestedWorkflowClient(
    private val persistence: WorkflowPersistence,
    private val engine: WorkflowEngine,
    private val coordinatorFactory: () -> WorkflowRuntimeCoordinator,
    private val nowEpochMillis: () -> Long,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
) : NestedWorkflowClient {
    private data class ChildRuntime(
        val coordinator: WorkflowRuntimeCoordinator,
        val state: WorkflowRuntimeState,
    )

    private val children = mutableMapOf<WorkflowRunId, ChildRuntime>()
    private val childrenMutex = Mutex()

    override suspend fun start(
        project: Project,
        workflowDefinitionId: WorkflowDefinitionId,
        targetProjectId: ProjectId?,
    ): ExternalExecutionRun = throw IllegalStateException("A nested workflow needs its parent task context to start")

    override suspend fun start(
        context: TaskExecutorContext,
        workflowDefinitionId: WorkflowDefinitionId,
        targetProjectId: ProjectId?,
    ): ExternalExecutionRun {
        val depth = nestingDepth(context.run.id) + 1
        val childRunId = WorkflowRunId(
            "$CHILD_RUN_PREFIX$depth-${context.taskRun.id.value}-a${context.taskRun.attempt}",
        )
        persistence.runs.get(childRunId)?.let { return it.toExternalRun() }

        check(depth <= maxDepth) { "Nested workflow depth $depth exceeds the limit of $maxDepth" }
        val definition = checkNotNull(persistence.definitions.get(workflowDefinitionId)) {
            "Nested workflow definition ${workflowDefinitionId.value} was not found"
        }
        nestingCycle(context.definition.id, definition)?.let { cycle ->
            error("Nested workflow cycle refused: ${cycle.joinToString(" -> ") { it.value }}")
        }
        val childProject = targetProjectId
            ?.takeIf { it != context.project.id }
            ?.let { id -> checkNotNull(persistence.projects.get(id)) { "Nested workflow project ${id.value} was not found" } }
            ?: context.project

        val now = nowEpochMillis()
        val run = WorkflowRunFactory.create(
            definition = definition,
            workflowRunId = childRunId,
            projectId = childProject.id,
            objective = context.task.objective,
            nowEpochMillis = now,
            taskRunIdFactory = { id -> TaskRunId("${childRunId.value}-${id.value}") },
            repository = childProject.repository,
            roles = context.run.roleSnapshot,
            // The child's task text is the parent's: external stays external, so its taint gates fire here too.
            objectiveProvenance = context.run.objectiveProvenance,
            // A nested workflow continues the run that dispatched it: it reads that run's memory lineage.
            parentWorkflowRunIds = listOf(context.run.id),
        )
        persistence.runs.put(run)
        persistence.events.append(
            WorkflowCreated(
                workflowRunId = run.id,
                projectId = run.projectId,
                workflowDefinitionId = run.workflowDefinitionId,
                objective = run.objective,
                occurredAtEpochMillis = now,
            ),
        )
        return run.toExternalRun()
    }

    override suspend fun getRun(context: TaskExecutorContext, runId: String): ExternalExecutionRun {
        followParent(context.run, WorkflowRunId(runId))
        return getRun(context.project, runId)
    }

    /**
     * Matches child [childId] to [parent] before it is cycled: the keeper's pause or resume of the parent
     * is the child's too, and a parent that is not stopped for spend lifts the child's stop. A stop the
     * child reached by itself stops the parent in the same cycle (the coordinator's nested spend check),
     * so it is lifted only after the keeper lifts the parent's.
     */
    private suspend fun followParent(parent: WorkflowRun, childId: WorkflowRunId) {
        val stored = persistence.runs.get(childId) ?: return
        if (stored.status.isTerminal()) return
        var child = stored
        if (parent.spendPause == null && child.spendPause != null) {
            child = liftSpendPause(child, decisionTime(nowEpochMillis(), child))
        }
        if ((parent.keeperPause != null) != (child.keeperPause != null)) {
            child = child.copy(
                keeperPause = parent.keeperPause,
                updatedAtEpochMillis = decisionTime(nowEpochMillis(), child),
            )
        }
        if (child != stored) persistence.runs.put(child)
    }

    override suspend fun holdForSpendStop(project: Project, runId: String, trip: SpendCapTrip): TaskUsage? {
        val id = WorkflowRunId(runId)
        val stored = persistence.runs.get(id) ?: return null
        if (stored.status.isTerminal()) return stored.totalUsage()
        val child = open(stored)
        val held = child.coordinator.holdForSpendStop(
            child.project, child.definition, child.state, trip, nowEpochMillis(),
        )
        childrenMutex.withLock { children[id] = ChildRuntime(child.coordinator, held) }
        return held.run.totalUsage()
    }

    override suspend fun holdForFreeze(project: Project, runId: String): TaskUsage? {
        val id = WorkflowRunId(runId)
        val stored = persistence.runs.get(id) ?: return null
        if (stored.status.isTerminal()) return stored.totalUsage()
        val child = open(stored)
        val held = child.coordinator.holdForParentFreeze(child.project, child.definition, child.state, nowEpochMillis())
        childrenMutex.withLock { children[id] = ChildRuntime(child.coordinator, held) }
        return held.run.totalUsage()
    }

    private class OpenChild(
        val project: Project,
        val definition: WorkflowDefinition,
        val coordinator: WorkflowRuntimeCoordinator,
        val state: WorkflowRuntimeState,
    )

    /** Takes [stored]'s runtime out of the cache, or reconnects one, to act on it outside a cycle. */
    private suspend fun open(stored: WorkflowRun): OpenChild {
        val childProject = checkNotNull(persistence.projects.get(stored.projectId)) {
            "Project ${stored.projectId.value} was not found"
        }
        val definition = checkNotNull(persistence.definitionFor(stored)) {
            "Workflow definition ${stored.workflowDefinitionId.value} was not found"
        }
        val cached = childrenMutex.withLock { children.remove(stored.id) }
        val coordinator = cached?.coordinator ?: coordinatorFactory()
        val state = cached?.state ?: try {
            // Reconnecting provider sessions lets the coordinator cancel them too.
            coordinator.resume(stored.id)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Throwable) {
            WorkflowRuntimeState(stored)
        }
        return OpenChild(childProject, definition, coordinator, state)
    }

    override suspend fun getRun(project: Project, runId: String): ExternalExecutionRun {
        val id = WorkflowRunId(runId)
        val stored = persistence.runs.get(id)
            ?: return ExternalExecutionRun(runId, ExternalExecutionStatus.Failed, message = "Nested workflow run $runId was not found")
        // A run failed outside a cycle (a rejected escalation) is cycled once more, to end the rest of its work.
        if (stored.status.isTerminal() && !stored.hasUnsettledFailure()) {
            childrenMutex.withLock { children.remove(id) }
            return stored.toExternalRun()
        }
        return try {
            val child = childrenMutex.withLock { children[id] } ?: coordinatorFactory().let { coordinator ->
                ChildRuntime(coordinator, coordinator.resume(id))
            }
            val childProject = checkNotNull(persistence.projects.get(stored.projectId)) {
                "Project ${stored.projectId.value} was not found"
            }
            val definition = checkNotNull(persistence.definitionFor(stored)) {
                "Workflow definition ${stored.workflowDefinitionId.value} was not found"
            }
            val next = child.coordinator.cycle(childProject, definition, child.state, nowEpochMillis(), ::artifactId)
            childrenMutex.withLock {
                if (next.run.status.isTerminal()) children.remove(id) else children[id] = child.copy(state = next)
            }
            next.run.toExternalRun()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Throwable) {
            // Transient failures (for example a disconnected provider) must not fail the parent node;
            // the child is resumed from persistence on the next reconcile.
            childrenMutex.withLock { children.remove(id) }
            ExternalExecutionRun(
                id = runId,
                status = ExternalExecutionStatus.Running,
                message = "Nested workflow run $runId could not be advanced: ${failure.message ?: failure::class.simpleName}",
            )
        }
    }

    /**
     * Cancel child run [runId] through a coordinator of its own. That coordinator stops the child's
     * provider sessions and cancels the child's own external runs, nested children included, so
     * cancellation cascades down the whole tree. A finished or missing child is left alone.
     */
    override suspend fun cancel(project: Project, runId: String) {
        val id = WorkflowRunId(runId)
        val stored = persistence.runs.get(id) ?: return
        if (stored.status.isTerminal() && !stored.hasUnsettledFailure()) {
            childrenMutex.withLock { children.remove(id) }
            return
        }
        val child = open(stored)
        child.coordinator.cancel(child.project, child.definition, child.state, nowEpochMillis())
    }

    /**
     * Approve the first pending [TaskExecutor.HumanApproval] task in [childRunId] or, failing that,
     * in its own running nested children. This is the explicit human decision for a gate the parent
     * node surfaces; nothing in this client approves a gate on its own.
     */
    suspend fun approvePendingHumanApproval(childRunId: String): Boolean {
        val id = WorkflowRunId(childRunId)
        val run = persistence.runs.get(id) ?: return false
        if (run.status.isTerminal()) return false
        val definition = persistence.definitionFor(run) ?: return false
        val tasks = definition.tasks.associateBy { it.id }
        fun TaskRun.resolvedExecutor(): TaskExecutor? = executor ?: tasks[taskDefinitionId]?.effectiveExecutor()

        val gate = run.taskRuns.values.firstOrNull {
            it.status == TaskRunStatus.AwaitingApproval && it.resolvedExecutor() is TaskExecutor.HumanApproval
        }
        if (gate != null) {
            val approved = engine.completeHumanApprovalTask(definition, run, gate.taskDefinitionId, nowEpochMillis())
            persistence.runs.put(approved)
            childrenMutex.withLock {
                children[id]?.let { children[id] = it.copy(state = it.state.copy(run = approved)) }
            }
            return true
        }
        return run.taskRuns.values
            .filter { it.status == TaskRunStatus.Running && it.resolvedExecutor() is TaskExecutor.NestedWorkflow }
            .mapNotNull(TaskRun::externalRunId)
            .any { approvePendingHumanApproval(it) }
    }

    /**
     * Makes the keeper's decision in the run that waits on it: the first task awaiting approval or escalated in
     * [childRunId] or, failing that, under its running nested children. [decide] acts through that run's own
     * coordinator; the state it returns is kept for the next poll. False when nothing below [childRunId] waits.
     */
    suspend fun decidePending(
        childRunId: String,
        decide: suspend (NestedDecisionPoint) -> WorkflowRuntimeState,
    ): Boolean {
        val id = WorkflowRunId(childRunId)
        val run = persistence.runs.get(id) ?: return false
        if (run.status.isTerminal()) return false
        val waiting = run.taskRuns.values.firstOrNull {
            it.status == TaskRunStatus.AwaitingApproval || it.status == TaskRunStatus.Escalated
        }
        if (waiting == null) {
            return run.taskRuns.values
                .filter { it.status == TaskRunStatus.Running && it.executor is TaskExecutor.NestedWorkflow }
                .mapNotNull(TaskRun::externalRunId)
                .any { decidePending(it, decide) }
        }
        val child = open(run)
        val decided = decide(
            NestedDecisionPoint(child.project, child.definition, child.coordinator, child.state, waiting.taskDefinitionId),
        )
        childrenMutex.withLock { children[id] = ChildRuntime(child.coordinator, decided) }
        return true
    }

    /**
     * Return the definition path that closes a nesting cycle when [child] runs under [parentId], or
     * null. A cycle through any further ancestor also passes through the parent, so checking the
     * parent plus every cycle reachable from the child covers the whole ancestry chain.
     */
    private suspend fun nestingCycle(
        parentId: WorkflowDefinitionId,
        child: WorkflowDefinition,
    ): List<WorkflowDefinitionId>? = persistence.nestingCycle(listOf(parentId), child)

    private fun WorkflowRun.totalUsage(): com.hereliesaz.geministrator.domain.TaskUsage? {
        val spent = taskRuns.values.mapNotNull { it.usage }
        if (spent.isEmpty()) return null
        return com.hereliesaz.geministrator.domain.TaskUsage(
            inputTokens = spent.sumOf { it.inputTokens },
            outputTokens = spent.sumOf { it.outputTokens },
            costUsd = spent.mapNotNull { it.costUsd }.takeIf { it.isNotEmpty() }?.sum(),
            costUnknown = spent.any { it.costUnknown },
        )
    }

    private fun WorkflowRun.toExternalRun(): ExternalExecutionRun = toExternalRunWithoutUsage().copy(usage = totalUsage())

    private fun WorkflowRun.toExternalRunWithoutUsage(): ExternalExecutionRun {
        val total = taskRuns.size
        val done = taskRuns.values.count { it.status == TaskRunStatus.Completed || it.status == TaskRunStatus.Cancelled }
        val progress = if (total == 0) null else done.toFloat() / total
        return when (status) {
            WorkflowRunStatus.Completed ->
                ExternalExecutionRun(id.value, ExternalExecutionStatus.Completed, progress = 1f, message = "Nested workflow run ${id.value} completed")
            WorkflowRunStatus.Failed ->
                ExternalExecutionRun(id.value, ExternalExecutionStatus.Failed, progress = progress, message = "Nested workflow run ${id.value} failed")
            WorkflowRunStatus.Cancelled ->
                ExternalExecutionRun(id.value, ExternalExecutionStatus.Failed, progress = progress, message = "Nested workflow run ${id.value} was cancelled")
            else -> ExternalExecutionRun(
                id = id.value,
                status = ExternalExecutionStatus.Running,
                progress = progress,
                message = pendingDecisionMessage() ?: "Nested workflow run ${id.value}: $done/$total tasks complete",
            )
        }
    }

    private fun WorkflowRun.pendingDecisionMessage(): String? {
        taskRuns.values.firstOrNull { it.status == TaskRunStatus.AwaitingApproval || it.status == TaskRunStatus.Escalated }
            ?.let { pending ->
                val humanApproval = pending.executor as? TaskExecutor.HumanApproval
                return when {
                    humanApproval != null -> "$NESTED_HUMAN_APPROVAL_PREFIX ${id.value}: ${humanApproval.label}"
                    pending.status == TaskRunStatus.Escalated ->
                        "$NESTED_ESCALATION_PREFIX ${id.value} (${pending.taskDefinitionId.value})"
                    else -> "$NESTED_PLAN_APPROVAL_PREFIX ${id.value} (${pending.taskDefinitionId.value})"
                }
            }
        // Surface a gate from a deeper nested run through every ancestor node.
        return taskRuns.values.firstNotNullOfOrNull { taskRun ->
            taskRun.progressMessage?.takeIf {
                taskRun.executor is TaskExecutor.NestedWorkflow && it.startsWith(NESTED_DECISION_PREFIX)
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun artifactId(taskRun: TaskRun, artifact: ProviderArtifact, index: Int) =
        ArtifactId("${taskRun.id.value}:${artifact.kind}:${taskRun.attempt}:$index")

    companion object {
        const val DEFAULT_MAX_DEPTH: Int = 4
        const val NESTED_HUMAN_APPROVAL_PREFIX: String = "Awaiting human approval in nested workflow run"
        const val NESTED_PLAN_APPROVAL_PREFIX: String = "Awaiting plan approval in nested workflow run"
        const val NESTED_ESCALATION_PREFIX: String = "Awaiting a failure-escalation decision in nested workflow run"
        private const val NESTED_DECISION_PREFIX: String = "Awaiting "
        internal const val CHILD_RUN_PREFIX: String = "nested-d"
        private val CHILD_RUN_ID = Regex("^nested-d(\\d+)-.*")

        /** 0 for a top-level run; otherwise how many nested-workflow boundaries sit above [runId]. */
        fun nestingDepth(runId: WorkflowRunId): Int =
            CHILD_RUN_ID.matchEntire(runId.value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}

/** The run inside a nested workflow that waits on the keeper, with what is needed to decide there. */
class NestedDecisionPoint(
    val project: Project,
    val definition: WorkflowDefinition,
    val coordinator: WorkflowRuntimeCoordinator,
    val state: WorkflowRuntimeState,
    val taskDefinitionId: TaskDefinitionId,
)

/**
 * What a nested-workflow task waits on the keeper for inside its child run: [TaskRunStatus.AwaitingApproval]
 * (a human, plan or external-input approval), [TaskRunStatus.Escalated], or null when it waits for nothing.
 */
fun TaskRun.nestedDecision(): TaskRunStatus? {
    if (status != TaskRunStatus.Running || executor !is TaskExecutor.NestedWorkflow) return null
    val message = progressMessage ?: return null
    return when {
        message.startsWith(WorkflowRunNestedWorkflowClient.NESTED_ESCALATION_PREFIX) -> TaskRunStatus.Escalated
        message.startsWith(WorkflowRunNestedWorkflowClient.NESTED_HUMAN_APPROVAL_PREFIX) ||
            message.startsWith(WorkflowRunNestedWorkflowClient.NESTED_PLAN_APPROVAL_PREFIX) -> TaskRunStatus.AwaitingApproval
        else -> null
    }
}

/** True when a nested-workflow task is waiting on a HumanApproval gate inside its child run. */
fun TaskRun.awaitsNestedHumanApproval(): Boolean =
    status == TaskRunStatus.Running &&
        executor is TaskExecutor.NestedWorkflow &&
        progressMessage?.startsWith(WorkflowRunNestedWorkflowClient.NESTED_HUMAN_APPROVAL_PREFIX) == true

private fun WorkflowDefinition.nestedDefinitionIds(): List<WorkflowDefinitionId> = tasks.mapNotNull { task ->
    when (val executor = task.executor) {
        is TaskExecutor.NestedWorkflow -> executor.workflowDefinitionId
        is TaskExecutor.Distributed -> (executor.delegate as? TaskExecutor.NestedWorkflow)?.workflowDefinitionId
        else -> null
    }
}

/**
 * The definition path that closes a nesting cycle when [definition] runs below [ancestors], or null: every nested
 * workflow reachable from it is looked up in the store, and one that leads back to a definition already on the
 * path is a cycle. A definition the store does not have ends that branch (it fails when it is started).
 */
internal suspend fun WorkflowPersistence.nestingCycle(
    ancestors: List<WorkflowDefinitionId>,
    definition: WorkflowDefinition,
): List<WorkflowDefinitionId>? {
    val explored = mutableSetOf<WorkflowDefinitionId>()
    suspend fun visit(current: WorkflowDefinition, path: List<WorkflowDefinitionId>): List<WorkflowDefinitionId>? {
        val nextPath = path + current.id
        if (current.id in path) return nextPath
        if (!explored.add(current.id)) return null
        for (nestedId in current.nestedDefinitionIds()) {
            if (nestedId in nextPath) return nextPath + nestedId
            val nested = definitions.get(nestedId) ?: continue
            visit(nested, nextPath)?.let { return it }
        }
        return null
    }
    return visit(definition, ancestors)
}
