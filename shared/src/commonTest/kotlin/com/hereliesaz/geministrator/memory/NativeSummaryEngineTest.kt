package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NativeSummaryEngineTest {
    private class Engine : NativeSummaryEngine {
        var closed = false
        override fun close() {
            closed = true
        }
    }

    private val role = MemoryMicroAgentRole.SummarySynthesizer

    private fun packet() = MemoryWorkPacket(
        queueId = MemoryQueueId("q"),
        episodeId = MemoryEpisodeId("e"),
        stage = MemoryConsolidationStage.Summaries,
        packetKey = "k",
        items = emptyList(),
        instruction = "summarize",
    )

    @Test
    fun theLocalSummaryStageHandsItsEngineToTheChain() {
        val engine = Engine()
        val agent = NativeSummaryMicroAgent(MemoryEpoch8ModelCatalog.modelSpec(role), engine)
        val chain = AgentMemoryLayer.summarizerChainFor(listOf(agent))
        assertSame(engine, chain.nativeEngine)
        // The Kotlin chain has no model clerk of its own: only the native pair-summary pass asks the engine.
        assertTrue(!chain.hasModel)
    }

    @Test
    fun aProgrammaticOrAbsentSummaryStageGivesTheChainNoEngine() {
        assertNull(AgentMemoryLayer.summarizerChainFor(ProgrammaticMemoryClerks.all()).nativeEngine)
        assertNull(AgentMemoryLayer.summarizerChainFor(emptyList()).nativeEngine)
    }

    @Test
    fun theStageClerkOfTheNativeAgentIsTheDeterministicOne() = runTest {
        val seen = mutableListOf<MemoryWorkPacket>()
        val stage = object : MemoryMicroAgent {
            override val role = MemoryMicroAgentRole.SummarySynthesizer
            override val model = MemoryEpoch8ModelCatalog.modelSpec(MemoryMicroAgentRole.SummarySynthesizer)
            override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
                seen += packet
                return MemoryMutationBatch()
            }
        }
        val agent = NativeSummaryMicroAgent(MemoryEpoch8ModelCatalog.modelSpec(role), Engine(), stage)
        assertEquals(MemoryMutationBatch(), agent.process(packet()))
        assertEquals(1, seen.size)
        assertEquals(role, agent.role)
    }
}
