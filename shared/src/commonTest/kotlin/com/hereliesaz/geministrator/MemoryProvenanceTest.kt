package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.memory.MemoryPromptRecall
import com.hereliesaz.geministrator.memory.countThatFit
import com.hereliesaz.geministrator.memory.joinInShares
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.workflow.creditedMemory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemoryProvenanceTest {
    private val task = TaskDefinitionId("work")

    private val run = WorkflowRun(
        id = WorkflowRunId("run"), projectId = ProjectId("p"), workflowDefinitionId = WorkflowDefinitionId("w"),
        objective = "o", status = WorkflowRunStatus.Running,
        taskRuns = mapOf(task to TaskRun(id = TaskRunId("r"), taskDefinitionId = task, status = TaskRunStatus.Running, assignedRoleId = null,
            assignedProviderId = AgentProviderId("a"), providerRunId = ProviderRunId("session"))),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    private fun report(nodes: Set<String>?, session: String = "session", avoided: Long = 0, at: Long = 2L) =
        ProviderUsageRecorded(run.id, task, AgentProviderId("a"), ProviderRunId(session), tokensAvoided = avoided,
            occurredAtEpochMillis = at, deliveredMemoryAddresses = nodes)

    @Test
    fun onlyExactCurrentSessionReportsCountAndTheyUnion() {
        val reads = reportedMemoryReads(run, listOf(
            report(setOf("memory-node:a")), report(setOf("memory-node:b", "memory-node:a"), at = 3L),
            report(setOf("memory-node:stale"), session = "old"), report(setOf("memory-node:replayed"), avoided = 5),
            report(null),
        ))
        assertEquals(mapOf(task to setOf("memory-node:a", "memory-node:b")), reads)
    }

    @Test
    fun unreportedIsAbsentAndAnEmptyReportIsKnownNothing() {
        assertEquals(emptyMap(), reportedMemoryReads(run, listOf(report(null))))
        assertEquals(mapOf(task to emptySet()), reportedMemoryReads(run, listOf(report(emptySet()))))
        val ready = run.copy(taskRuns = run.taskRuns.mapValues { it.value.copy(status = TaskRunStatus.Ready) })
        assertEquals(emptyMap(), reportedMemoryReads(ready, listOf(report(setOf("memory-node:a")))))
    }

    @Test
    fun unitsThatDoNotAllFitEachGetAShare() {
        val units = listOf("first memory ".repeat(20).trim(), "short", "third memory ".repeat(20).trim())
        assertEquals(units.joinToString("\n\n"), units.joinInShares(1_000), "whole when there is room")
        val text = units.joinInShares(200)
        assertTrue(text.length <= 200)
        assertTrue("first memory" in text && "short" in text && "third memory" in text, text)
    }

    @Test
    fun heldRecallsThatDoNotFitWaitRatherThanBeingTrimmed() {
        val held = List(3) { "x".repeat(100) }
        assertEquals(3, held.countThatFit(304), "all three and their two separators")
        assertEquals(2, held.countThatFit(303), "the third waits")
        assertEquals(1, held.countThatFit(10), "one longer than the block still goes")
        assertEquals(0, emptyList<String>().countThatFit(10))
    }

    @Test
    fun usageIsCreditedOnlyWhenTheProviderRenderedTheContextWholeAndTheSessionIsKnown() {
        val recalled = setOf("memory-node:a")
        val whole = AgentEvent.UsageReported(runId = ProviderRunId("r"), deliveredArtifactIds = emptySet(), rendersPromptContextWhole = true)
        assertEquals(recalled, whole.creditedMemory(recalled))
        assertEquals(null, whole.creditedMemory(null), "a session whose recall is not known")
        assertEquals(null, whole.copy(rendersPromptContextWhole = false).creditedMemory(recalled))
        assertEquals(null, whole.copy(deliveredArtifactIds = null).creditedMemory(recalled))
        assertEquals(null, AgentEvent.UsageReported(runId = ProviderRunId("r"), deliveredArtifactIds = emptySet()).creditedMemory(recalled), "a provider that does not say")
    }

    @Test
    fun recallBlockAddressesMustAlignWithBlocks() {
        val block = PromptContextBlock("Relevant memory", "text")
        MemoryPromptRecall(blocks = listOf(block), blockAddresses = listOf(setOf("memory-node:a")))
        assertTrue(MemoryPromptRecall(blocks = listOf(block)).blockAddresses.isEmpty())
        assertFailsWith<IllegalArgumentException> { MemoryPromptRecall(blocks = listOf(block), blockAddresses = emptyList<Set<String>>() + listOf(emptySet(), emptySet())) }
        assertFailsWith<IllegalArgumentException> { MemoryPromptRecall(blocks = listOf(block), blockAddresses = listOf(setOf(" "))) }
    }
}
