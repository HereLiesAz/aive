package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.share.RecallCount
import com.hereliesaz.geministrator.share.RecallCountSource
import com.hereliesaz.geministrator.share.ShareSources
import com.hereliesaz.geministrator.workflow.improvement.InMemoryImprovementStore
import com.hereliesaz.geministrator.workflow.improvement.SelfImprovementLoop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The improvement loop starts with the swarm's evidence in its objective (SELF_IMPROVEMENT.md §2). */
class LoopEvidenceLaunchTest {
    @Test
    fun startingTheLoopPutsTheEvidenceInItsObjectiveAsExternalContent(): Unit = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val previous = ShareSources.recall
        ShareSources.recall = RecallCountSource { _, _ -> listOf(RecallCount("lineage", "tag", "confirmed", "completed", 3)) }
        try {
            val runtime = ApplicationRuntime.create(
                providers = listOf(AnyRoleProvider()),
                scope = scope,
                persistence = persistence,
                queenLedger = InMemoryImprovementStore(),
            )
            runtime.launchSavedWorkflow(definition = SelfImprovementLoop.definition(), objective = "Run a cycle")

            val run = persistence.projects.all().flatMap { persistence.runs.byProject(it.id) }.single()
            assertTrue(run.objective.startsWith("Run a cycle\n\nSWARM EVIDENCE"), run.objective)
            assertTrue("origin lineage, size tag, uptake confirmed, outcome completed: 3" in run.objective, run.objective)
            assertTrue("THE LOOP, AS IT IS NOW" in run.objective, run.objective)
            assertEquals(ContextProvenance.ExternalContent, run.objectiveProvenance)
        } finally {
            ShareSources.recall = previous
            scope.cancel()
        }
    }

    @Test
    fun onlyTheKeeperCanStartALoopThatNoLongerKeepsItsRules(): Unit = runBlocking {
        val persistence = InMemoryWorkflowPersistence()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val loop = SelfImprovementLoop.definition()
        val broken = loop.copy(
            tasks = loop.tasks.map { if (it.id.value == SelfImprovementLoop.FINAL_STEP) it.copy(holdOutput = true) else it },
        )
        try {
            val runtime = ApplicationRuntime.create(providers = listOf(AnyRoleProvider()), scope = scope, persistence = persistence)

            val refused = assertFailsWith<IllegalArgumentException> {
                runtime.launchSavedWorkflow(definition = broken, objective = "Run a cycle")
            }
            assertTrue("withhold" in refused.message.orEmpty(), refused.message)
            assertTrue(persistence.projects.all().isEmpty(), "A refused start leaves nothing behind")

            runtime.launchSavedWorkflow(definition = broken, objective = "Run a cycle", startedByKeeper = true)
            assertEquals(1, persistence.projects.all().flatMap { persistence.runs.byProject(it.id) }.size)
        } finally {
            scope.cancel()
        }
    }
}

private class AnyRoleProvider : AgentProvider {
    override val id = AgentProviderId("any-role-provider")
    private var runs = 0

    override suspend fun capabilities() = AgentCapabilities(supported = AgentCapability.entries.toSet())

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        runs += 1
        return AgentRunHandle(ProviderRunId("any-role-run-$runs"))
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flowOf(AgentEvent.Completed(runId))

    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted

    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted

    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}
