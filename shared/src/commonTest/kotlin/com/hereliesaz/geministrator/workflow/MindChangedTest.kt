package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class MindChangedTest {
    private val design = TaskDefinition(
        id = TaskDefinitionId("design"), name = "Design", objective = "Say how", roleId = BuiltInRoles.ImplementationEngineer.id,
    )
    private val build = TaskDefinition(
        id = TaskDefinitionId("build"), name = "Build", objective = "Build it", roleId = BuiltInRoles.ImplementationEngineer.id,
        dependsOn = setOf(design.id),
    )
    private val definition = WorkflowDefinition(id = WorkflowDefinitionId("w"), name = "W", tasks = listOf(design, build))

    private fun artifact(id: String, task: String, text: String) = ArtifactRef(
        id = ArtifactId(id), kind = ArtifactKind.CommandOutput, taskRunId = TaskRunId(task), label = id, textContent = text,
        createdAtEpochMillis = 1L,
    )

    private val run = WorkflowRun(
        id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "Build it", status = WorkflowRunStatus.Running,
        taskRuns = mapOf(
            design.id to TaskRun(
                id = TaskRunId("design"), taskDefinitionId = design.id, status = TaskRunStatus.Completed, assignedRoleId = null,
                artifacts = listOf(artifact("plan", "design", "Use a table.")),
            ),
        ),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    @Test
    fun anAnswerThatNamesWhatChangedItsMindIsRecordedOnce() {
        val answers = listOf(artifact("a", "build", "Done.\nPERSUADED: #1"), artifact("b", "build", "PERSUADED: #1, #9"))
        val events = mindsChanged(definition, run, build, answers, 5L)
        assertEquals(listOf(design.id to ArtifactId("plan")), events.map { it.saidByTaskDefinitionId to it.artifactId })
        assertEquals(build.id, events.single().taskDefinitionId)
    }

    @Test
    fun anAnswerWithNoMarkRecordsNothing() {
        assertEquals(emptyList(), mindsChanged(definition, run, build, listOf(artifact("a", "build", "Nothing persuaded me.")), 5L))
        assertEquals(emptyList(), mindsChanged(definition, run, design, listOf(artifact("a", "design", "PERSUADED: #1")), 5L))
    }
}
