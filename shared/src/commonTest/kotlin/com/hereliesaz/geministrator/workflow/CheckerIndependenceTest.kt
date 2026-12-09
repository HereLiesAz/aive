package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.queen.qRun
import com.hereliesaz.geministrator.queen.qTask
import com.hereliesaz.geministrator.queen.qTaskRun
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** A checker does not run on the provider that made what it checks, unless there is no other. */
class CheckerIndependenceTest {
    private val writerProvider = AgentProviderId("writer-ai")
    private val otherProvider = AgentProviderId("other-ai")

    private fun checker(vararg kinds: ArtifactKind, after: String = "write") =
        qTask("check").copy(requiredArtifacts = kinds.toSet(), dependsOn = setOf(TaskDefinitionId(after)))

    private val written = qRun(qTaskRun("write", TaskRunStatus.Completed).copy(assignedProviderId = writerProvider))

    @Test
    fun aReviewOrVerificationStepAvoidsTheProvidersThatMadeItsInputs() {
        assertEquals(setOf(writerProvider), checkerAvoidedProviders(checker(ArtifactKind.Verification), written))
        assertEquals(setOf(writerProvider), checkerAvoidedProviders(checker(ArtifactKind.Review), written))
    }

    @Test
    fun aStepThatChecksNothingAvoidsNothing() {
        assertEquals(emptySet(), checkerAvoidedProviders(checker(ArtifactKind.CodeChange), written))
        assertEquals(emptySet(), checkerAvoidedProviders(checker(ArtifactKind.Review, after = "missing"), written))
    }

    @Test
    fun theRouterMovesACheckerOffTheWritersProviderWhenAnotherCanDoIt() = runBlocking {
        val registry = AgentProviderRegistry(listOf(Bare(writerProvider), Bare(otherProvider)), inferenceSettings = InMemorySettings())
        val request = ProviderSelectionRequest(avoidProviderIds = setOf(writerProvider))
        assertEquals(otherProvider, registry.select(request).id)
    }

    @Test
    fun withNoOtherProviderTheCheckerStillRuns() = runBlocking {
        val registry = AgentProviderRegistry(listOf(Bare(writerProvider)), inferenceSettings = InMemorySettings())
        assertEquals(writerProvider, registry.select(ProviderSelectionRequest(avoidProviderIds = setOf(writerProvider))).id)
    }

    @Test
    fun aCreaturePinnedToAProviderKeepsItEvenForAChecker() = runBlocking {
        val registry = AgentProviderRegistry(listOf(Bare(writerProvider), Bare(otherProvider)), inferenceSettings = InMemorySettings())
        val request = ProviderSelectionRequest(preferredProviderId = writerProvider, avoidProviderIds = setOf(writerProvider))
        assertEquals(writerProvider, registry.select(request).id)
    }

    private class Bare(override val id: AgentProviderId) : AgentProvider {
        override suspend fun capabilities(): AgentCapabilities = AgentCapabilities(setOf(AgentCapability.Messaging))
        override suspend fun supportsRepository(repository: RepositoryRef?): Boolean = true
        override suspend fun start(request: AgentTaskRequest): AgentRunHandle = error("not started")
        override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
        override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
        override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
        override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
    }
}
