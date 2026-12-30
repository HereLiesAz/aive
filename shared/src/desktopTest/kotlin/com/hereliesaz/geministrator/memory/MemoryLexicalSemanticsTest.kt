package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryLexicalSemanticsTest {
    @Test
    fun technicalNounAndVerbPacketsBypassFallbackModels() = runBlocking {
        val nounFallback = RecordingTagAgent(MemoryMicroAgentRole.NounTagger)
        val verbFallback = RecordingTagAgent(MemoryMicroAgentRole.VerbTagger)
        val packet = technicalTagPacket()

        val nounBatch = ProgrammaticSemanticTaggerMicroAgent(nounFallback) { 1_234L }.process(packet)
        val verbBatch = ProgrammaticSemanticTaggerMicroAgent(verbFallback) { 1_234L }.process(packet)

        assertEquals(0, nounFallback.calls)
        assertEquals(0, verbFallback.calls)
        assertTrue(nounBatch.nodesToAdd.isNotEmpty())
        assertTrue(nounBatch.nodesToAdd.all { it.kind == MemoryNodeKind.NounTag })
        assertTrue(nounBatch.edgesToAdd.all { it.relation == MemoryRelationKind.Indexes })
        // A tag is in the text's own words, not their plain form.
        assertTrue(verbBatch.nodesToAdd.any { it.text == "persists" || it.text == "writes" }, "${verbBatch.nodesToAdd.map { it.text }}")
        assertTrue(verbBatch.nodesToAdd.all { it.kind == MemoryNodeKind.VerbTag })
        assertTrue(verbBatch.nodesToAdd.all { it.createdAtEpochMillis == 1_234L })
    }

    @Test
    fun ambiguousNaturalLanguageFallsBackToTrainedSpecialist() = runBlocking {
        val fallback = RecordingTagAgent(MemoryMicroAgentRole.VerbTagger)
        val packet = technicalTagPacket().copy(
            items = listOf(
                technicalTagPacket().items.single().copy(
                    text = "The mural felt different after the rain.",
                ),
            ),
        )

        ProgrammaticSemanticTaggerMicroAgent(fallback) { 1_234L }.process(packet)

        assertEquals(1, fallback.calls)
    }

    private fun technicalTagPacket(): MemoryWorkPacket = MemoryWorkPacket(
        queueId = MemoryQueueId("queue"),
        episodeId = MemoryEpisodeId("episode"),
        stage = MemoryConsolidationStage.Tags,
        packetKey = "tags-0",
        items = listOf(
            MemoryWorkItem(
                id = "context-1",
                kind = "node:${MemoryNodeKind.Context.name}",
                text = "`UserRepository.saveUser()` writes /users and persists user data.",
                metadata = mapOf(
                    "sourceEpisodeIds" to "episode",
                    "sourceSectionIds" to "section-1",
                    "salience" to "0.8",
                ),
            ),
        ),
        instruction = "tag",
    )

    private class RecordingTagAgent(
        override val role: MemoryMicroAgentRole,
    ) : MemoryMicroAgent {
        override val model = MemoryMicroAgentModelSpec(modelId = "test-${role.name.lowercase()}")
        var calls: Int = 0

        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
            calls += 1
            return MemoryMutationBatch()
        }
    }
}
