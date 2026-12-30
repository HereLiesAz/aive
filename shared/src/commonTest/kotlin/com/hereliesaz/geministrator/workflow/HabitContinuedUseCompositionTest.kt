package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A habit step is added behind an approval task until the keeper approves its continued use; the graph rules still hold after. */
class HabitContinuedUseCompositionTest {
    private val composition = WorkflowCompositionService(InMemoryWorkflowPersistence())
    private val base = WorkflowDefinition(
        id = WorkflowDefinitionId("w"), name = "w",
        tasks = listOf(
            TaskDefinition(
                id = TaskDefinitionId("start"), name = "Start", objective = "Start", roleId = null,
                executor = TaskExecutor.GitHubAction("start.yml"),
            ),
        ),
    )

    private fun proposal(operation: String, executor: TaskExecutor) = TaskDefinition(
        id = TaskDefinitionId("habit-1"), name = "Habit: $operation", objective = "Carry out $operation",
        roleId = null, executor = executor, approvalPolicy = ApprovalPolicy.HumanApproval,
    )

    private val ci = proposal("github-action:ci.yml", TaskExecutor.GitHubAction("ci.yml"))
    private val tails = setOf(TaskDefinitionId("start"))

    @Test
    fun beforeApprovalTheStepIsBehindAnApprovalTaskThatSaysItApprovesContinuedUse() {
        val out = composition.addProposedTasks(base, listOf(ci), tails)
        val gate = out.tasks.single { it.name == "Approve: Habit: github-action:ci.yml" }
        assertIs<TaskExecutor.HumanApproval>(gate.executor)
        assertTrue(gate.objective.contains("continued use"))
        assertEquals(setOf(gate.id), out.tasks.single { it.id == ci.id }.dependsOn)
    }

    @Test
    fun aStepThatNeedNotAskIsAddedWithoutAnApprovalTask() {
        val out = composition.addProposedTasks(base, listOf(ci), tails, unasked = setOf("github-action:ci.yml"))
        assertEquals(2, out.tasks.size)
        assertEquals(tails, out.tasks.single { it.id == ci.id }.dependsOn)
    }

    @Test
    fun aRepositoryMutationKeepsItsApprovalTaskBecauseTheGraphRulesRequireIt() {
        val merge = proposal("repository:merge", TaskExecutor.RepositoryOperation("merge"))
        val out = composition.addProposedTasks(base, listOf(merge), tails, unasked = setOf("repository:merge"))
        val gate = out.tasks.single { it.name == "Approve: Habit: repository:merge" }
        assertTrue(gate.objective.contains("always waits for you"))
        assertTrue("continued use" !in gate.objective)
    }
}
