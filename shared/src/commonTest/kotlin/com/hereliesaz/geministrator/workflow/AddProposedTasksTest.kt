package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.memory.procedural.formHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formSequencesNatively
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.HabitInvocation
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AddProposedTasksTest {
    private val service = WorkflowCompositionService(InMemoryWorkflowPersistence())
    private val a = "github-action:ci.yml"
    private val b = "deployment:production"

    private fun step(run: String, at: Long, operation: String) = ProcedureTrace(
        workflowId = run, projectId = "p", taskRunId = "tr-$run-$operation", taskDefinitionId = operation, attempt = 1,
        phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction",
        outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = at, operation = operation,
    )

    private val receipts = listOf("r1", "r2", "r3").flatMap { listOf(step(it, 10, a), step(it, 11, b)) }

    private val base = WorkflowDefinition(
        id = WorkflowDefinitionId("base"),
        name = "Base",
        tasks = listOf(
            TaskDefinition(
                id = TaskDefinitionId("prepare"), name = "Prepare", objective = "Prepare",
                roleId = BuiltInRoles.QaEngineer.id, executor = TaskExecutor.RoleAgent(BuiltInRoles.QaEngineer.id),
            ),
        ),
    )

    private fun proposed(prefix: String = "habit"): List<TaskDefinition> {
        val sequence: FormedSequence = formSequencesNatively(receipts).single()
        val result = HabitInvocation.proposeSequence(sequence, formHabitsNatively(receipts), prefix)
        return assertIs<HabitInvocation.SequenceResult.Proposed>(result).tasks
    }

    @Test
    fun everyProposedStepWaitsOnAnApprovalTaskThatWaitsOnTheStepBeforeIt() {
        val merged = service.addProposedTasks(base, proposed(), connectFrom = setOf(TaskDefinitionId("prepare")))
        assertEquals(
            listOf("prepare", "habit-1-approval", "habit-1", "habit-2-approval", "habit-2"),
            merged.tasks.map { it.id.value },
        )
        val byId = merged.tasks.associateBy { it.id.value }
        assertEquals(setOf(TaskDefinitionId("prepare")), byId.getValue("habit-1-approval").dependsOn)
        assertEquals(setOf(TaskDefinitionId("habit-1-approval")), byId.getValue("habit-1").dependsOn)
        assertEquals(setOf(TaskDefinitionId("habit-1")), byId.getValue("habit-2-approval").dependsOn)
        assertEquals(setOf(TaskDefinitionId("habit-2-approval")), byId.getValue("habit-2").dependsOn)
        assertTrue(byId.filterKeys { it.endsWith("-approval") }.values.all { it.executor is TaskExecutor.HumanApproval })
        assertTrue(listOf("habit-1", "habit-2").all { byId.getValue(it).approvalPolicy == ApprovalPolicy.HumanApproval })
    }

    @Test
    fun anIdAlreadyInUseARepeatedIdOrAnUndefinedTaskToFollowIsRefused() {
        assertFailsWith<IllegalArgumentException> { service.addProposedTasks(base, proposed() + base.tasks) }
        assertFailsWith<IllegalArgumentException> { service.addProposedTasks(base, proposed() + proposed()) }
        assertFailsWith<IllegalArgumentException> {
            service.addProposedTasks(base, proposed(), connectFrom = setOf(TaskDefinitionId("nothing")))
        }
        assertFailsWith<IllegalArgumentException> { service.addProposedTasks(base, emptyList()) }
    }

    @Test
    fun aProposedRepositoryStepIsAcceptedByTheGraphBecauseItsApprovalTaskPrecedesIt() {
        val merge = "repository:merge"
        val runs = listOf("r1", "r2", "r3").flatMap { listOf(step(it, 10, a), step(it, 11, merge)) }
        val sequence = formSequencesNatively(runs).single()
        val tasks = assertIs<HabitInvocation.SequenceResult.Proposed>(
            HabitInvocation.proposeSequence(sequence, formHabitsNatively(runs), "habit"),
        ).tasks

        val merged = service.addProposedTasks(base, tasks, connectFrom = setOf(TaskDefinitionId("prepare")))

        assertEquals(emptyList(), WorkflowGraphValidator.validate(merged))
        val mergeTask = merged.tasks.single { it.executor is TaskExecutor.RepositoryOperation }
        val gate = merged.tasks.single { it.id in mergeTask.dependsOn && it.executor is TaskExecutor.HumanApproval }
        assertEquals(setOf(TaskDefinitionId("habit-1")), gate.dependsOn)
        assertEquals(setOf(gate.id), mergeTask.dependsOn)
        assertEquals(ApprovalPolicy.HumanApproval, mergeTask.approvalPolicy)
    }

    @Test
    fun aProposalCanBeAddedTwiceBecauseTheSecondGetsFreshIdsThatKeepTheirOrder() {
        val first = service.addProposedTasks(base, service.withFreshIds(base, proposed()), connectFrom = setOf(TaskDefinitionId("prepare")))
        // No clash on the first: the ids are the proposal's own.
        assertEquals(base.tasks.size + 4, first.tasks.size)
        assertTrue(first.tasks.any { it.id.value == "habit-1" })

        val again = service.withFreshIds(first, proposed())
        assertEquals(listOf("habit-1-2", "habit-2-2"), again.map { it.id.value })
        assertEquals(setOf(TaskDefinitionId("habit-1-2")), again[1].dependsOn, "the second step still follows the first")

        val tails = setOf(TaskDefinitionId("habit-2"))
        val second = service.addProposedTasks(first, again, connectFrom = tails)
        assertEquals(WorkflowGraphValidator.validate(second), emptyList())
        assertEquals(base.tasks.size + 8, second.tasks.size)
        // A third time clears the suffix again.
        assertEquals(listOf("habit-1-3", "habit-2-3"), service.withFreshIds(second, proposed()).map { it.id.value })
    }
}

