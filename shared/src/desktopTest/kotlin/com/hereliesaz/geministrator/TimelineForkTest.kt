package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskBecameReady
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.workflow.ForkRequest
import com.hereliesaz.geministrator.workflow.TimelineFork
import com.hereliesaz.geministrator.workflow.WorkflowRunFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFailsWith

/** Forking a run at a tick: what had completed by then is kept, the rest runs again under the changed constraints (needs the native core). */
class TimelineForkTest {
    private val first = TaskDefinitionId("first")
    private val second = TaskDefinitionId("second")
    private val run = WorkflowRunId("parent")
    private fun task(id: TaskDefinitionId, vararg dependsOn: TaskDefinitionId) = TaskDefinition(
        id = id,
        name = id.value,
        objective = "Do ${id.value}",
        roleId = BuiltInRoles.Architect.id,
        dependsOn = dependsOn.toSet(),
    )
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("wf"),
        name = "Fork",
        tasks = listOf(task(first), task(second, first)),
        testDesignPolicy = TestDesignPolicy.None,
    )
    private val created = WorkflowRunFactory.create(
        definition = definition,
        workflowRunId = run,
        projectId = ProjectId("p"),
        objective = "Ship it",
        nowEpochMillis = 1L,
        taskRunIdFactory = { TaskRunId("parent-${it.value}") },
        roles = BuiltInRoles.all,
    )
    private val source = created.copy(
        taskRuns = created.taskRuns.mapValues { (_, t) -> t.copy(status = TaskRunStatus.Completed) },
    )
    private val journal = listOf(
        TaskBecameReady(run, first, 1),
        TaskCompleted(run, first, 2),
        TaskBecameReady(run, second, 3),
        TaskCompleted(run, second, 4),
    )

    private fun fork(request: ForkRequest) = TimelineFork.fork(
        definition = definition,
        source = source,
        sourceEvents = journal,
        request = request,
        workflowRunId = WorkflowRunId("child"),
        nowEpochMillis = 9L,
        taskRunIdFactory = { TaskRunId("child-${it.value}") },
        forkedDefinitionId = WorkflowDefinitionId("wf-fork"),
    )

    @Test
    fun whatHadCompletedByTheTickIsKeptAndTheRestRunsAgainUnderTheNewObjectiveAndBudget() {
        val architect = BuiltInRoles.Architect.id
        val result = fork(ForkRequest(parentTick = 2, roleBudgets = mapOf(architect to 5_000L), objective = "Ship it smaller"))
        assertEquals(TaskRunStatus.Completed, result.run.taskRuns.getValue(first).status)
        assertNotEquals(TaskRunStatus.Completed, result.run.taskRuns.getValue(second).status)
        assertEquals("Ship it smaller", result.run.objective)
        assertEquals(listOf(run), result.run.parentWorkflowRunIds)
        assertEquals(5_000L, result.run.roleSnapshot.single { it.id == architect }.tokenBudget)
        assertEquals(run, result.event.parentWorkflowRunId)
        assertEquals(2L, result.event.parentTick)
        assertEquals("Ship it", source.objective, "the parent is not touched")
    }

    @Test
    fun aForkThatChangesNothingOrIsPastTheEndOrLeavesNothingToRunIsRefused() {
        assertFailsWith<IllegalArgumentException> { fork(ForkRequest(parentTick = 1)) }
        assertFailsWith<IllegalArgumentException> { fork(ForkRequest(parentTick = 99, objective = "x")) }
        assertFailsWith<IllegalArgumentException> { fork(ForkRequest(parentTick = 4, objective = "x")) }
    }
}
