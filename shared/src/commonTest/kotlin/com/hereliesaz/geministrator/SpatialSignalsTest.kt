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
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.TaskCompleted
import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.WebGroup
import com.hereliesaz.geministrator.memory.WebNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The hive's light is read from the run's own records: memory in use, deliveries, a finish, and what a task and a run say to the swarm's clocks (the clocks and the glow are Rust's, `aive_core::live`). */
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

    private fun report(task: TaskDefinitionId, at: Long, memory: Set<String>? = null, delivered: Set<String>? = emptySet()) =
        ProviderUsageRecorded(run.id, task, AgentProviderId("p"), ProviderRunId("s-${task.value}"), occurredAtEpochMillis = at,
            deliveredArtifactIds = delivered, deliveredMemoryAddresses = memory)

    @Test
    fun carriedMemoryOfEveryKindIsActivatedAndAnUnreportedOneIsNot() {
        val uses = memorySporeUses(run, listOf(report(check, 5_000, memory = setOf("memory-node:tag-1", "memory-node:sum-2")),
            report(build, 1_000, memory = null)))
        assertEquals(listOf("node:sum-2", "node:tag-1"), uses.map { it.sporeId })
        assertEquals("node:x", sporeIdOfAddress("memory-node:x"))
        assertNull(sporeIdOfAddress("artifact:x"))
        assertNull(sporeIdOfAddress("memory-node:"))
    }

    @Test
    fun aDeliveryIsAPulseFromTheSenderToTheReceiver() {
        val pulses = transferPulses(run, listOf(report(check, 7_000, delivered = setOf("a-build"))))
        assertEquals(listOf(TransferPulse(build, check, 7_000)), pulses)
        assertEquals(emptyList(), transferPulses(run, listOf(report(check, 7_000, delivered = null))))
        assertEquals(emptyList(), transferPulses(run, listOf(report(check, 7_000, delivered = setOf("unrelated")))))
    }

    @Test
    fun aFinishBurstsAndReleasesOnlyTheSporesMadeFromItsOwnWork() {
        val episode = MemoryEpisode(MemoryEpisodeId("ep-1"), sourceSessionId = "sess", taskRunId = "tr-build",
            userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val other = episode.copy(id = MemoryEpisodeId("ep-2"), taskRunId = "tr-check")
        fun node(id: String, vararg sources: String) = WebNode(id, WebGroup.Tag, "NounTag", id, "t", .5f, 1L, sources.toList())
        val nodes = listOf(node("episode:ep-1"), node("node:own", "ep-1 (sess)"), node("node:bare", "ep-1"),
            node("node:theirs", "ep-2 (sess)"), node("node:stray"))
        val done = completionBursts(run, listOf(TaskCompleted(run.id, build, 9_000)), listOf(episode, other), nodes)
        assertEquals(listOf(CompletionBurst(build, 9_000, setOf("episode:ep-1", "node:own", "node:bare"))), done)
        // No memory episode, no spores, but the finish is still real and still bursts.
        assertEquals(emptySet(), completionBursts(run, listOf(TaskCompleted(run.id, build, 9_000)), emptyList(), nodes).single().spores)
        // A completion event for a task the run does not show as completed draws nothing.
        val running = run.copy(taskRuns = run.taskRuns + (build to taskRun(build, TaskRunStatus.Running)))
        assertEquals(emptyList(), completionBursts(running, listOf(TaskCompleted(run.id, build, 9_000)), listOf(episode), nodes))
    }

    @Test
    fun aFinishedCreatureKeepsPulsingUntilAllItsContextIsParsedAndThenBurstsWithEveryOneOfItsSpores() {
        val episode = MemoryEpisode(MemoryEpisodeId("ep-1"), sourceSessionId = "sess", taskRunId = "tr-build",
            userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
        val done = taskRun(build)
        fun node(id: String, at: Long, vararg sources: String) = WebNode(id, WebGroup.Tag, "NounTag", id, "t", .5f, at, sources.toList())
        val nodes = listOf(node("episode:ep-1", 1), node("node:a", 20_000, "ep-1"), node("node:b", 25_000, "ep-1"))
        val finish = listOf(TaskCompleted(run.id, build, 9_000))

        // Its episode is still queued: the context is not all parsed, so it does not burst yet (it keeps beating: `aive_core::live::pulse_rate_hz`).
        assertEquals(ContextParse.Parsing, contextParse(done, listOf(episode), setOf("ep-1")))
        assertEquals(emptyList(), completionBursts(run, finish, listOf(episode), nodes, queuedEpisodes = setOf("ep-1")))

        // Parsed: it bursts with all its spores, no earlier than the last of them was recorded.
        assertEquals(ContextParse.Parsed, contextParse(done, listOf(episode), emptySet()))
        val burst = completionBursts(run, finish, listOf(episode), nodes).single()
        assertEquals(setOf("episode:ep-1", "node:a", "node:b"), burst.spores)
        assertEquals(25_000L, burst.atEpochMillis)

        // Nothing banked: it does not wait, and bursts at its finish with no spores.
        assertEquals(ContextParse.Unbanked, contextParse(done, emptyList(), emptySet()))
        assertEquals(CompletionBurst(build, 9_000, emptySet()), completionBursts(run, finish, emptyList(), nodes).single())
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
