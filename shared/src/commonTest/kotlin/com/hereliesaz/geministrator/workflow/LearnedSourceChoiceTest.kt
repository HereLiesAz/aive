package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.SourcePreference
import com.hereliesaz.geministrator.workflow.improvement.ChoiceOutcomeRecord
import com.hereliesaz.geministrator.workflow.improvement.ChoicePart
import com.hereliesaz.geministrator.workflow.improvement.InMemoryQueenScoreStore
import com.hereliesaz.geministrator.workflow.improvement.QueenScoreBatch
import com.hereliesaz.geministrator.workflow.improvement.standingOutcomes
import com.hereliesaz.geministrator.workflow.improvement.workerChoiceKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private class NamedFake(name: String, override val choosableModels: List<String> = emptyList()) : AgentProvider {
    override val id = AgentProviderId(name)
    override suspend fun capabilities() = AgentCapabilities(supported = setOf(AgentCapability.RepositoryRead))
    override suspend fun start(request: AgentTaskRequest) = AgentRunHandle(ProviderRunId("$id-run"))
    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}

/** Work left to the app goes mostly to the Source that has done best in the role, and a result taken back stops counting. */
class LearnedSourceChoiceTest {
    private val writer = RoleDefinitionId("writer")
    private val request = ProviderSelectionRequest(requiredCapabilities = setOf(AgentCapability.RepositoryRead), roleId = writer)

    private fun outcome(provider: String, run: String, succeeded: Boolean, retries: Int = 0, withdraws: Boolean = false, at: Long = 1L) =
        ChoiceOutcomeRecord(workerChoiceKey("writer", provider, "m1"), run, "t", succeeded, retries, atEpochMillis = at, withdraws = withdraws)

    private fun registry(store: InMemoryQueenScoreStore, roll: Double = 0.9) = AgentProviderRegistry(
        listOf(NamedFake("a"), NamedFake("b"), NamedFake("c")), inferenceSettings = InMemorySettings(),
        preference = { SourcePreference() },
        choiceRecord = { part -> store.state().standingOutcomes(part) }, exploreRoll = { roll },
    )

    private suspend fun AgentProviderRegistry.next(times: Int) = List(times) { select(request).id.value }

    @Test
    fun withNothingRecordedTheTurnDecides() = runBlocking<Unit> {
        assertEquals(listOf("a", "b", "c"), registry(InMemoryQueenScoreStore()).next(3))
    }

    @Test
    fun theSourceThatHasDoneBestInTheRoleGoesFirst() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        store.append { QueenScoreBatch(choices = listOf(outcome("b", "r1", true), outcome("a", "r2", false))) }
        assertEquals(listOf("b", "b", "b"), registry(store).next(3))
        // Another role has no record of its own yet.
        assertEquals("a", registry(store).select(request.copy(roleId = RoleDefinitionId("tester"))).id.value)
    }

    @Test
    fun theModelThatHasDoneBestInTheRoleIsPickedAmongThoseLeftToTheApp() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        val open = NamedFake("a", listOf("m1", "m2"))
        assertEquals(null, registry(store).chooseModel(open, writer), "nothing recorded: the usual model")
        store.append {
            QueenScoreBatch(choices = listOf(
                outcome("a", "r1", false),
                outcome("a", "r2", true).copy(choiceKey = workerChoiceKey("writer", "a", "m2")),
            ))
        }
        assertEquals("m2", registry(store).chooseModel(open, writer))
        assertEquals("m1", registry(store, roll = 0.0).chooseModel(open, writer), "sometimes another")
        assertEquals(null, registry(store).chooseModel(open, RoleDefinitionId("tester")), "another role has no record of its own")
        assertEquals(null, registry(store).chooseModel(NamedFake("a"), writer), "the keeper chose the model")
    }

    @Test
    fun theRoleThatHasDoneBestTakesAStepThatOnlyAnAuthorityIsAskedOf() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        val usual = BuiltInRoles.QaEngineer
        val other = usual.copy(id = RoleDefinitionId("second-verifier"))
        val asked = setOf(RoleAuthority.Verify)
        assertEquals(emptyMap(), registry(store).chosenRoles(listOf(usual, other), asked))
        store.append {
            QueenScoreBatch(choices = listOf(
                outcome("a", "r1", false).copy(choiceKey = workerChoiceKey(usual.id.value, "a", "m1")),
                outcome("b", "r2", true).copy(choiceKey = workerChoiceKey(other.id.value, "b", "m1")),
            ))
        }
        val chosen = registry(store).chosenRoles(listOf(usual, other), asked)
        assertEquals(mapOf(RoleAuthority.Verify to other.id), chosen)
        assertEquals(other.id, listOf(usual, other).preferredRole(RoleAuthority.Verify, usual.id, "checking", chosen).id)
        // What showed it was right is taken back: neither is known to do better, and the untried result no longer counts for it.
        store.append {
            QueenScoreBatch(choices = listOf(
                outcome("b", "r2", false, withdraws = true, at = 2L).copy(choiceKey = workerChoiceKey(other.id.value, "b", "m1")),
            ))
        }
        assertEquals(0, store.state().standingOutcomes(ChoicePart.Role).count(workerChoiceKey(other.id.value, null)))
    }

    @Test
    fun aLowRollTriesASourceNotSeenYet() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        store.append { QueenScoreBatch(choices = listOf(outcome("b", "r1", true), outcome("a", "r2", false))) }
        assertEquals("c", registry(store, roll = 0.0).select(request).id.value)
    }

    @Test
    fun aSuccessTakenBackLaterStopsCountingAtOnce() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        store.append { QueenScoreBatch(choices = listOf(outcome("b", "r1", true))) }
        val sources = registry(store)
        assertEquals("b", sources.select(request).id.value)
        store.append { QueenScoreBatch(choices = listOf(outcome("b", "r1", false, withdraws = true, at = 2L))) }
        // Nothing stands for any of them, so the turn decides: the second choice of this registry.
        assertEquals("b", sources.select(request).id.value)
        assertEquals("c", sources.select(request).id.value)
        assertEquals(2, store.state().choices.size)
    }

    @Test
    fun retriesCountAgainstASourceAndOneLuckySuccessDoesNotOutrankALongRecord() = runBlocking<Unit> {
        val store = InMemoryQueenScoreStore()
        store.append {
            QueenScoreBatch(choices = List(9) { outcome("a", "r$it", true) } + outcome("b", "x", true) + outcome("c", "y", true, retries = 2))
        }
        assertEquals(
            listOf("a", "b", "c").map { workerChoiceKey("writer", it) },
            store.state().standingOutcomes().rankedCandidates(listOf("c", "b", "a").map { workerChoiceKey("writer", it) }),
        )
    }
}
