package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.keeperOrdered
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The keeper's drag order: kept across restarts, and the order Sources are attempted in. */
class SourceOrderTest {
    @AfterTest
    fun restore() {
        SourceOrder.useStore(null)
    }

    private val store = MapSettings()

    private fun fresh() = DurableUiStateStore(store).also { SourceOrder.useStore(it) }

    @Test
    fun withNoOrderNothingChanges() {
        fresh()
        assertTrue(!SourceOrder.isSet)
        assertEquals(listOf("a", "b", "c"), SourceOrder.ordered(listOf("a", "b", "c")) { it })
    }

    @Test
    fun theOrderIsKeptAcrossRestarts() {
        fresh()
        SourceOrder.set(listOf("c", "a", "b", "a"))
        assertEquals(listOf("c", "a", "b"), SourceOrder.placed)
        // A new process reads the same settings.
        SourceOrder.useStore(DurableUiStateStore(store))
        assertEquals(listOf("c", "a", "b"), SourceOrder.placed)
        SourceOrder.clear()
        assertTrue(!SourceOrder.isSet)
    }

    @Test
    fun placedSourcesComeFirstAndUnplacedKeepTheirOrderAfter() {
        assertEquals(listOf("c", "a", "x", "y"), orderBy(listOf("c", "a"), listOf("x", "a", "y", "c")) { it })
    }

    @Test
    fun arrangingWhatIsShownKeepsThePlacesOfWhatIsNot() {
        assertEquals(listOf("b", "a", "z"), mergedOrder(placed = listOf("a", "z"), visible = listOf("b", "a")))
    }

    @Test
    fun aRowMovesOnePlaceOncePastTheMiddleOfItsNeighbour() {
        val heights = listOf(100, 100, 100)
        assertEquals(0, dragTarget(0, 49f, heights))
        assertEquals(1, dragTarget(0, 51f, heights))
        assertEquals(1, dragTarget(2, -51f, heights))
        assertEquals(2, dragTarget(2, 400f, heights))
        assertEquals(0, dragTarget(0, -400f, heights))
    }

    @Test
    fun theKeepersOrderIsTheOrderOfAttemptAndTheBenchedAndOverLimitFallBack() {
        val all = listOf("claude", "kilo", "llm7", "openai").map { Fake(it, keyless = it == "kilo" || it == "llm7") to it }
        val placed = listOf("kilo", "claude", "llm7", "openai")
        fun ids(benched: Set<String> = emptySet(), noRoom: Set<String> = emptySet()) =
            keeperOrdered(all, placed, { it in benched }, { it !in noRoom }).map { it.second }
        // A keyless gateway the keeper put first is asked first, ahead of their paid key.
        assertEquals(listOf("kilo", "claude", "llm7", "openai"), ids())
        // It falls to the back while it is benched or over its limit, and nothing is dropped.
        assertEquals(listOf("claude", "llm7", "openai", "kilo"), ids(benched = setOf("kilo")))
        assertEquals(listOf("claude", "openai", "kilo", "llm7"), ids(noRoom = setOf("kilo", "llm7")))
    }
}

private class Fake(name: String, override val keyless: Boolean) : AgentProvider {
    override val id = AgentProviderId(name)
    override suspend fun capabilities() = AgentCapabilities(supported = emptySet())
    override suspend fun start(request: AgentTaskRequest): AgentRunHandle = AgentRunHandle(ProviderRunId("x"))
    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}
