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
import com.hereliesaz.geministrator.memory.HiveEpisode
import com.hereliesaz.geministrator.memory.WebHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A run's records cross to Rust and come back as its light ([runSignals], `aive_core::signals`, where the rules have their own tests). What is
 * held here is the crossing: which facts go over, and that the delivery rule still agrees with the one Echo reads ([artifactDelivered]).
 */
class NativeRunSignalsTest {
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

    private fun note(id: String, at: Long, vararg sources: String) = WebHead(id, id, at, sources.toList())

    @Test
    fun aRunWithNoRecordsSaysNothing() {
        assertEquals(RunSignals.None, runSignals(run, emptyList(), emptyList(), null))
    }

    @Test
    fun usesDeliveriesBurstsParsesAndReleasesAllComeBackTogether() {
        val signals = runSignals(
            run,
            listOf(
                report(check, 5_000, memory = setOf("memory-node:tag-1", "memory-node:sum-2", "artifact:x"), delivered = setOf("a-build")),
                report(build, 1_000, memory = null, delivered = null),
            ),
            listOf(TaskCompleted(run.id, build, 9_000), TaskCompleted(run.id, check, 9_500)),
            RunMemory(
                listOf(HiveEpisode("ep-1", taskRunId = "tr-build", queued = false), HiveEpisode("ep-2", taskRunId = "tr-check", queued = true)),
                listOf(note("episode:ep-1", 1), note("node:own", 25_000, "ep-1 (sess)"), note("node:theirs", 30_000, "ep-2 (sess)")),
            ),
        )
        val own = setOf("episode:ep-1", "node:own")
        assertEquals(
            RunSignals(
                uses = listOf(SporeUse(check, "node:sum-2", 5_000), SporeUse(check, "node:tag-1", 5_000)),
                pulses = listOf(TransferPulse(build, check, 5_000)),
                // check's episode is still queued: it keeps pulsing, with no burst yet.
                bursts = listOf(CompletionBurst(build, 25_000, own)),
                parses = mapOf(build to ContextParse.Parsed, check to ContextParse.Parsing),
                released = mapOf(build to own, check to setOf("node:theirs")),
            ),
            signals,
        )
    }

    @Test
    fun aTaskWithNothingBankedBurstsAtItsFinishAndNoneBurstsBeforeTheMemoryIsRead() {
        val finish = listOf(TaskCompleted(run.id, build, 9_000))
        val signals = runSignals(run, emptyList(), finish, RunMemory(emptyList(), emptyList()))
        assertEquals(listOf(CompletionBurst(build, 9_000, emptySet())), signals.bursts)
        assertEquals(ContextParse.Unbanked, signals.parses[build])
        assertEquals(RunSignals.None, runSignals(run, emptyList(), finish, null))
    }

    @Test
    fun anotherRunsRecordsAndAReplaySayNothing() {
        val carried = report(check, 5_000, memory = setOf("memory-node:m"), delivered = setOf("a-build"))
        val elsewhere = WorkflowRunId("another")
        val signals = runSignals(
            run, listOf(carried.copy(workflowRunId = elsewhere), carried.copy(tokensAvoided = 7L)), listOf(TaskCompleted(elsewhere, build, 9_000)),
            RunMemory(emptyList(), emptyList()),
        )
        assertTrue(signals.uses.isEmpty() && signals.pulses.isEmpty() && signals.bursts.isEmpty())
    }

    @Test
    fun aPulseIsDrawnExactlyWhereEchoReadsADelivery() {
        fun artifact(id: String, madeBy: String, text: String?) = ArtifactRef(ArtifactId(id), ArtifactKind.Research, TaskRunId(madeBy), id,
            uri = "https://example.invalid/$id", textContent = text, createdAtEpochMillis = 1L)
        val held = listOf(artifact("text", "tr-build", "work"), artifact("blank", "tr-build", " "), artifact("link", "tr-build", null), artifact("inherited", "tr-other", "work"))
        val carried: List<Set<String>?> = listOf(null, emptySet(), setOf("text"), setOf("blank"), setOf("link"), setOf("inherited"), setOf("unrelated"), setOf("text", "link"))
        val seen = mutableSetOf<Boolean?>()
        for (status in TaskRunStatus.entries) for (consumer in listOf(TaskRunStatus.Running, TaskRunStatus.Ready)) {
            for (delivered in carried) {
                val now = run.copy(taskRuns = mapOf(build to taskRun(build, status).copy(artifacts = held), check to taskRun(check, consumer)))
                val reports = listOf(report(check, 7_000, delivered = delivered))
                val answer = artifactDelivered(now, build, check, reportedArtifactDeliveries(now, reports))
                seen += answer
                assertEquals(answer == true, runSignals(now, reports, emptyList(), null).pulses.isNotEmpty(), "$status, $consumer, $delivered")
            }
        }
        assertEquals(setOf(true, false, null), seen)
    }
}
