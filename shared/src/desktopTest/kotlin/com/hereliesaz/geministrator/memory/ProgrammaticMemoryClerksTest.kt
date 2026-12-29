package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProgrammaticMemoryClerksTest {
    @Test
    fun wholePipelineRunsWithoutAModelAndRecallFindsIt() = runBlocking {
        val store = rustMemoryStore()
        val layer = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all { 1_000L })
        layer.queue.enqueueSession(
            MemorySessionEnvelope(
                sourceSessionId = "s1",
                projectId = "aive",
                userPrompt = "Move the memory store off JSON settings because every commit re-encodes it.",
                parts = listOf(
                    MemorySessionPart(
                        MemorySourceKind.Message,
                        "Agent",
                        """
                        # Findings
                        SettingsMemoryStore.commit() serializes the whole snapshot on every write.
                        We decided to replace it with an append-only log in `MemoryLog.kt`.

                        ok

                        The Gradle build and unit tests pass after the change.
                        """.trimIndent(),
                    ),
                ),
                closedAtEpochMillis = 1_000L,
            ),
        )

        var guard = 0
        while (layer.consolidateOne(1_000L) != MemoryConsolidationResult.Idle) {
            check(++guard < 200) { "consolidation did not settle" }
        }

        val snapshot = store.read()
        assertTrue(snapshot.queue.all { it.status == MemoryQueueStatus.Complete }, "queue: ${snapshot.queue}")
        val kinds = snapshot.nodes.groupingBy { it.kind }.eachCount()
        listOf(
            MemoryNodeKind.Context, MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag,
            MemoryNodeKind.Phrase, MemoryNodeKind.Summary, MemoryNodeKind.Category,
        ).forEach { assertTrue((kinds[it] ?: 0) > 0, "no $it nodes: $kinds") }
        assertTrue(snapshot.nodes.any { it.kind == MemoryNodeKind.Context && "ok" in it.text }, "a short remark is a memory too")
        // Each tag is one record, and every memory a tag is of says it is held by it.
        val tags = snapshot.nodes.filter { it.kind == MemoryNodeKind.NounTag || it.kind == MemoryNodeKind.VerbTag }
        assertEquals(tags.map { memoryTagId(it.text) }, tags.map { it.id })
        assertEquals(tags.map { it.id }.toSet(), snapshot.tagged.map { it.tag }.toSet())
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Indexes })

        val recall = layer.tool.grip(MemoryQuery("SettingsMemoryStore commit", resolution = MemoryResolution.Context))
        assertTrue(recall.hits.any { "append-only log" in it.node.text }, "recall: ${recall.hits.map { it.node.text }}")
    }

    @Test
    fun sentencesNeverSplitInsideVersionsPathsIdentifiersOrAbbreviations() {
        val sentences = memorySentences(
            "Bumped Kotlin to v2.1.0, e.g. for `foo.bar()` in src/a.kt. It calls client.send() now! Done? Yes.",
        )
        assertEquals(
            listOf("Bumped Kotlin to v2.1.0, e.g. for `foo.bar()` in src/a.kt.", "It calls client.send() now!", "Done?", "Yes."),
            sentences,
        )
    }

    @Test
    fun laterSectionsEarnASmallRecencyFeature() {
        val early = MemorySalienceFeatures.score("The build passed.", "Message", emptySet(), emptyMap(), 0, position = 0f)
        val late = MemorySalienceFeatures.score("The build passed.", "Message", emptySet(), emptyMap(), 0, position = 1f)
        assertTrue(late.score > early.score)
        assertTrue(late.parts.any { it.first == "recency" })
    }

    @Test
    fun aTagIsAWordOfTheTextAndAPhraseIsTaggedWithItsOwnWords() = runBlocking {
        val packet = MemoryWorkPacket(
            queueId = MemoryQueueId("q"),
            episodeId = MemoryEpisodeId("e"),
            stage = MemoryConsolidationStage.Tags,
            packetKey = "p",
            items = listOf(MemoryWorkItem("ctx-1", "node:Context", "The runner cleared the cache.", mapOf("sourceSectionIds" to "s1"))),
            instruction = "",
        )
        val nouns = ProgrammaticMemoryClerks.forRole(MemoryMicroAgentRole.NounTagger) { 1L }.process(packet)
        assertTrue(memoryTagId("cache") in nouns.nodesToAdd.map { it.id }, "nouns: ${nouns.nodesToAdd.map { it.text }}")
        assertTrue(nouns.edgesToAdd.all { it.relation == MemoryRelationKind.Indexes && it.to.value == "ctx-1" })

        val phrases = ProgrammaticMemoryClerks.forRole(MemoryMicroAgentRole.PhraseSynthesizer) { 1L }
            .process(packet.copy(stage = MemoryConsolidationStage.Phrases))
        val phrase = phrases.nodesToAdd.single { it.kind == MemoryNodeKind.Phrase }
        assertTrue("cache" in phrase.text, phrase.text)
        assertTrue(phrases.edgesToAdd.any { it.from == memoryTagId("cache") && it.to == phrase.id }, "${phrases.edgesToAdd}")
    }
}
