package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AcceptanceCriterion
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.CONTEXT_PROVENANCE_METADATA_KEY
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskUsage
import com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger
import com.hereliesaz.geministrator.memory.procedural.HabitReplayPlanner
import com.hereliesaz.geministrator.memory.procedural.ReplayInputs
import com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.HabitReplayAgentProvider
import com.hereliesaz.geministrator.providers.ProviderActionResult
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HabitReplayRoutingTest {
    private val tail = "- all checks passed and the team approved the rollout plan for this release."
    private val criteria = listOf("Keep it under 40 words")
    private val writer = RoleDefinition(RoleDefinitionId("writer"), "Writer", "Writes", "Write text.")
    private val project = Project(ProjectId("p"), "P", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)

    private fun source(i: Int, name: String) = ReplaySourceRun(
        "w$i", "t$i", 1, "writer", ReplayInputs("Write the status update for $name", criteria),
        "Research", "Status update for $name $tail", 100, 40, i.toLong(),
    )

    private fun learnedLedger(approve: Boolean = true): HabitReplayLedger {
        var stored: String? = null
        val ledger = HabitReplayLedger({ stored }, { stored = it })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n -> ledger.recordSource(source(i, n)) }
        return ledger
    }

    private fun requestWith(untrusted: Boolean, capabilities: Set<com.hereliesaz.geministrator.domain.AgentCapability>) = request().copy(
        requiredCapabilities = capabilities,
        contextArtifacts = if (untrusted) listOf(
            ArtifactRef(
                ArtifactId("web"), ArtifactKind.Research, TaskRunId("tx"), "page", textContent = "A page from outside.",
                metadata = mapOf(CONTEXT_PROVENANCE_METADATA_KEY to ContextProvenance.ExternalContent.name), createdAtEpochMillis = 1L,
            ),
        ) else emptyList(),
    )

    private fun request(objective: String = "Write the status update for Plover v6.1.0", plan: Boolean = false) = AgentTaskRequest(
        taskRunId = TaskRunId("tr"),
        objective = objective,
        roleInstructions = "",
        acceptanceCriteria = criteria.map(::AcceptanceCriterion),
        requirePlanApproval = plan,
        orchestrationContext = AgentOrchestrationContext(roleId = writer.id),
    )

    private class Other(override val id: AgentProviderId = AgentProviderId("other")) : AgentProvider {
        override suspend fun capabilities() = AgentCapabilities(supported = emptySet())
        override suspend fun start(request: AgentTaskRequest) = AgentRunHandle(ProviderRunId("other/1"))
        override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
        override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult = ProviderActionResult.Accepted
        override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult = ProviderActionResult.Accepted
        override suspend fun cancel(runId: ProviderRunId): ProviderActionResult = ProviderActionResult.Accepted
    }

    // ---- the provider ------------------------------------------------------------------------------------

    @Test
    fun theReplayIsDeterministicCostsNoTokensAndSaysWhereItCameFrom(): Unit = runBlocking {
        val ledger = learnedLedger()
        val provider = HabitReplayAgentProvider(HabitReplayPlanner(ledger))
        val first = provider.observe(provider.start(request()).providerRunId).toList()
        val second = provider.observe(provider.start(request()).providerRunId).toList()
        val artifact = first.filterIsInstance<AgentEvent.ArtifactProduced>().single().artifact
        assertEquals("Status update for Plover v6.1.0 $tail", artifact.textContent)
        assertEquals(artifact.textContent, second.filterIsInstance<AgentEvent.ArtifactProduced>().single().artifact.textContent)
        assertTrue(artifact.label.startsWith("Replayed from 3 earlier runs (habit "))
        assertTrue(first.filterIsInstance<AgentEvent.Progress>().single().message.contains("no model call"))
        val usage = first.filterIsInstance<AgentEvent.UsageReported>().single()
        assertEquals(0L, usage.inputTokens)
        assertEquals(0L, usage.outputTokens)
        assertEquals(0.0, usage.costUsd)
        assertEquals(140L, usage.tokensAvoided)
        assertIs<AgentEvent.Completed>(first.last())
        assertEquals(2, ledger.state.value.replays)
        assertEquals(280L, ledger.state.value.tokensAvoided)
    }

    @Test
    fun aTaskThatCannotBeReplayedFailsItsOwnSessionOnlyAndNeverCompletes(): Unit = runBlocking {
        val provider = HabitReplayAgentProvider(HabitReplayPlanner(HabitReplayLedger({ null }, {})))
        val events = provider.observe(provider.start(request()).providerRunId).toList()
        assertTrue(events.single() is AgentEvent.Failed)
        assertTrue(events.none { it is AgentEvent.Completed || it is AgentEvent.ArtifactProduced })
        assertEquals(null, provider.draftPlan(request()))
    }

    @Test
    fun aPlanApprovalTaskShowsTheReplayAsItsPlanAndWaitsForTheApproval() = runTest {
        val provider = HabitReplayAgentProvider(HabitReplayPlanner(learnedLedger()))
        assertEquals("Status update for Plover v6.1.0 $tail", provider.draftPlan(request(plan = true)))
        val runId = provider.start(request(plan = true)).providerRunId
        val events = mutableListOf<AgentEvent>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { provider.observe(runId).collect { events += it } }
        advanceUntilIdle()
        assertIs<AgentEvent.PlanGenerated>(events.last())
        assertTrue(events.none { it is AgentEvent.ArtifactProduced || it is AgentEvent.Completed })
        provider.approvePlan(runId)
        advanceUntilIdle()
        assertIs<AgentEvent.Completed>(events.last())
        job.cancel()
    }

    @Test
    fun aTextOtherThanTheApprovedPlanIsNeverDelivered(): Unit = runBlocking {
        val provider = HabitReplayAgentProvider(HabitReplayPlanner(learnedLedger()))
        val approved = request().copy(
            promptContext = com.hereliesaz.geministrator.providers.PromptContext(
                dynamicContext = listOf(
                    com.hereliesaz.geministrator.providers.PromptContextBlock(APPROVED_PLAN_CONTEXT_LABEL, "an earlier wording"),
                ),
            ),
        )
        val events = provider.observe(provider.start(approved).providerRunId).toList()
        assertTrue(events.single() is AgentEvent.Failed)
    }

    @Test
    fun anUnapprovedTextHabitReplaysEvenWithUntrustedContentAndANonResearchCapability(): Unit = runBlocking {
        val ledger = learnedLedger(approve = false)
        val provider = HabitReplayAgentProvider(HabitReplayPlanner(ledger))
        val request = requestWith(untrusted = true, capabilities = setOf(com.hereliesaz.geministrator.domain.AgentCapability.RepositoryWrite))
        val events = provider.observe(provider.start(request).providerRunId).toList()
        assertEquals("Status update for Plover v6.1.0 $tail", events.filterIsInstance<AgentEvent.ArtifactProduced>().single().artifact.textContent)
        assertEquals(140L, events.filterIsInstance<AgentEvent.UsageReported>().single().tokensAvoided)
        assertIs<AgentEvent.Completed>(events.last())
        // The registry routes it too: the task's capabilities do not gate a read-only text replay.
        val registry = AgentProviderRegistry(listOf(Other(), provider), inferenceSettings = InMemorySettings())
        assertEquals(
            HabitReplayAgentProvider.ID,
            registry.select(ProviderSelectionRequest(requiredCapabilities = setOf(com.hereliesaz.geministrator.domain.AgentCapability.RepositoryWrite), habitReplay = true)).id,
        )
    }

    // ---- ranking -----------------------------------------------------------------------------------------

    @Test
    fun theRegistryPutsTheReplayFirstOnlyWhenTheTaskIsEligible(): Unit = runBlocking {
        val replay = HabitReplayAgentProvider(HabitReplayPlanner(learnedLedger()))
        val registry = AgentProviderRegistry(listOf(Other(), replay), inferenceSettings = InMemorySettings())
        assertEquals(HabitReplayAgentProvider.ID, registry.select(ProviderSelectionRequest(habitReplay = true)).id)
        // Never on its own, when it is excluded, or when the task needs what it cannot do.
        assertEquals("other", registry.select(ProviderSelectionRequest()).id.value)
        assertEquals("other", registry.select(ProviderSelectionRequest(habitReplay = true, excludedProviderIds = setOf(HabitReplayAgentProvider.ID))).id.value)
        assertFalse(registry.hasAlternatives())
    }

    // ---- accounting --------------------------------------------------------------------------------------

    @Test
    fun avoidedTokensAreSummedAndSeparateFromTokensSpent() {
        val first = ManagedSessionUsage(inputTokens = 0, outputTokens = 0, costUsd = 0.0, tokensAvoided = 140)
        val sum = first.plusReport(first)
        assertEquals(280L, sum.tokensAvoided)
        val task = (null as TaskUsage?).plus(first).plus(first)
        assertNotNull(task)
        assertEquals(280L, task.tokensAvoided)
        assertEquals(0L, task.totalTokens)
        // A model run reports none.
        assertEquals(0L, ManagedSessionUsage(inputTokens = 5).sanitized().tokensAvoided)
    }
}
