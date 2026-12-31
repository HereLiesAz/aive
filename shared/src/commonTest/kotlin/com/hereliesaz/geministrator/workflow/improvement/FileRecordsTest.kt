package com.hereliesaz.geministrator.workflow.improvement

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.workflow.RepositoryFileProposal
import com.hereliesaz.geministrator.workflow.RepositoryProposedFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class FileRecordsTest {
    private val blob = "a".repeat(40)
    private val base = "b".repeat(40)

    private fun proposal(content: String) =
        Json.encodeToString(RepositoryFileProposal(base, listOf(RepositoryProposedFile("a.txt", blob, content))))

    private fun step(id: String, on: Set<String> = emptySet(), executor: TaskExecutor? = null) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = id, roleId = null, executor = executor,
        dependsOn = on.map { TaskDefinitionId(it) }.toSet(),
    )

    private fun done(id: String, kind: ArtifactKind, text: String, at: Long, metadata: Map<String, String> = emptyMap()) =
        TaskDefinitionId(id) to TaskRun(
            id = TaskRunId("run:$id"), taskDefinitionId = TaskDefinitionId(id), status = TaskRunStatus.Completed,
            assignedRoleId = null,
            artifacts = listOf(
                ArtifactRef(
                    id = ArtifactId("a:$id"), kind = kind, taskRunId = TaskRunId("run:$id"), label = id, textContent = text,
                    metadata = metadata, createdAtEpochMillis = at,
                ),
            ),
        )

    @Test
    fun aCommitIsReadAsWhatItsFilesHeldBeforeAndAfter() {
        val definition = WorkflowDefinition(
            WorkflowDefinitionId("d"), "work",
            tasks = listOf(
                step("read"),
                step("propose", setOf("read")),
                step("commit", setOf("propose"), TaskExecutor.RepositoryOperation("commit-files:propose:auto")),
            ),
        )
        val run = WorkflowRun(
            id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Completed,
            taskRuns = mapOf(
                done(
                    "read", ArtifactKind.CommandOutput, proposal("old"), 1,
                    mapOf("operation" to RepositoryFileProposal.READ_CONTEXT_OPERATION),
                ),
                done("propose", ArtifactKind.CodeChange, proposal("new"), 2),
                done("commit", ArtifactKind.CodeChange, "COMMIT", 3),
            ),
            createdAtEpochMillis = 1, updatedAtEpochMillis = 3, repositorySnapshot = RepositoryRef("o", "n"),
        )
        val records = fileRecords(listOf(run to definition))
        val changed = records.commits.single().files.single()
        assertEquals(listOf("a.txt", 3L), listOf(changed.path, records.commits.single().atEpochMillis))
        assertEquals(listOf(changed.before to true, changed.after to false), records.seen.map { it.content to it.read })
    }
}
