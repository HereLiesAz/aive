package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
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
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.memory.WebHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What a task and a run say to the swarm's clocks, and a creature's notes. What the run's records say to the light is Rust's (`aive_core::signals`; NativeRunSignalsTest crosses to it). */
class SpatialSignalsTest {
    private val role = BuiltInRoles.ImplementationEngineer
    private val build = TaskDefinitionId("build")
    private val check = TaskDefinitionId("check")

    private fun def(id: TaskDefinitionId, vararg deps: TaskDefinitionId) = TaskDefinition(
        id = id, name = id.value, objective = "o", roleId = role.id, dependsOn = deps.toSet(),
        executor = TaskExecutor.RoleAgent(role.id),
    )

    private val definition = WorkflowDefinition(WorkflowDefinitionId("w"), "W", tasks = listOf(def(build), def(check, build)))

    private fun taskRun(id: TaskDefinitionId, status: TaskRunStatus = TaskRunStatus.Completed, progress: Float? = null) = TaskRun(
        id = TaskRunId("tr-${id.value}"), taskDefinitionId = id, status = status, assignedRoleId = role.id,
        assignedProviderId = AgentProviderId("p"), providerRunId = ProviderRunId("s-${id.value}"), progress = progress,
        artifacts = listOf(ArtifactRef(ArtifactId("a-${id.value}"), ArtifactKind.Research, TaskRunId("tr-${id.value}"), id.value,
            textContent = "work", createdAtEpochMillis = 1L)),
    )

    private val run = WorkflowRun(
        id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
        status = WorkflowRunStatus.Running, taskRuns = mapOf(build to taskRun(build), check to taskRun(check)),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L, roleSnapshot = listOf(role), definitionSnapshot = definition,
    )

    @Test
    fun aCreaturesNotesAreWhatItsWorkReleasedAndWhatItWasGiven() {
        fun note(id: String) = WebHead(id, "title of $id", 1L, emptyList())
        val signals = RunSignals.None.copy(
            uses = listOf(SporeUse(build, "node:given", 1), SporeUse(build, "node:given", 2), SporeUse(build, "node:own", 2), SporeUse(build, "node:unnamed", 2), SporeUse(check, "node:theirs", 1)),
            released = mapOf(build to setOf("node:own", "episode:ep-1")),
        )
        assertEquals(
            listOf(
                MemoryNoteRef("episode:ep-1", "title of episode:ep-1", wrote = true), MemoryNoteRef("node:own", "title of node:own", wrote = true),
                MemoryNoteRef("node:given", "a given note", wrote = false),
            ),
            memoryNoteRefs("build", signals, listOf(note("node:own"), note("episode:ep-1")), mapOf("node:given" to "a given note", "node:theirs" to "theirs")),
        )
    }

    @Test
    fun aTaskIsReadAsWorkingCompletedOrIdleWithItsOwnProgressAndParse() {
        assertNull(swarmTaskFacts(null, null))
        for (working in listOf(TaskRunStatus.Planning, TaskRunStatus.Running, TaskRunStatus.Verifying, TaskRunStatus.Retrying)) {
            assertEquals(SwarmTaskFacts(SwarmPhase.Working, .4f, null), swarmTaskFacts(taskRun(build, working, progress = .4f), null))
        }
        assertEquals(SwarmTaskFacts(SwarmPhase.Completed, null, ContextParse.Parsing), swarmTaskFacts(taskRun(build, TaskRunStatus.Completed), ContextParse.Parsing))
        for (idle in listOf(TaskRunStatus.Created, TaskRunStatus.Blocked, TaskRunStatus.Ready, TaskRunStatus.AwaitingApproval,
            TaskRunStatus.Failed, TaskRunStatus.Escalated, TaskRunStatus.Cancelled)) {
            assertEquals(SwarmPhase.Idle, swarmTaskFacts(taskRun(build, idle), null)?.phase)
        }
    }

    @Test
    fun aRunIsReadAsLiveWhileCreatedOrRunning() {
        assertNull(swarmRunFacts(null))
        assertEquals(SwarmRunFacts(keeperPaused = false, live = true), swarmRunFacts(run))
        assertEquals(SwarmRunFacts(keeperPaused = false, live = true), swarmRunFacts(run.copy(status = WorkflowRunStatus.Created)))
        for (over in listOf(WorkflowRunStatus.AwaitingHuman, WorkflowRunStatus.Completed, WorkflowRunStatus.Failed, WorkflowRunStatus.Cancelled)) {
            assertEquals(false, swarmRunFacts(run.copy(status = over))?.live)
        }
    }
}
