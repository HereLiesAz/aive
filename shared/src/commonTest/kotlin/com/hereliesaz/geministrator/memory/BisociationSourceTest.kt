package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BisociationSourceTest {
    private fun node(id: String, kind: MemoryNodeKind, text: String, episode: String? = null, salience: Float = 0.5f) = MemoryNode(
        id = MemoryNodeId(id), kind = kind, text = text,
        sourceEpisodeIds = if (episode == null) emptySet() else setOf(MemoryEpisodeId(episode)),
        salience = salience, createdAtEpochMillis = 0L,
    )

    private fun edge(from: String, to: String, relation: MemoryRelationKind, weight: Float = 1f) = MemoryEdge(
        id = MemoryEdgeId("$from>$to"), from = MemoryNodeId(from), to = MemoryNodeId(to), relation = relation, weight = weight, createdAtEpochMillis = 0L,
    )

    /** Three summaries under one category: two from different episodes (a gap) and one from the seed's own episode. */
    private fun memory(extraEdges: List<MemoryEdge> = emptyList()) = MemorySnapshot(
        nodes = listOf(
            node("cat", MemoryNodeKind.Category, "irreversible thresholds"),
            node("loss", MemoryNodeKind.Summary, "loss of trust in a team after a broken promise", "e1", 0.9f),
            node("hyst", MemoryNodeKind.Summary, "magnets keep their magnetisation after the field is gone", "e2"),
            node("mourn", MemoryNodeKind.Summary, "mourning follows its own slow schedule", "e1"),
            node("lone", MemoryNodeKind.Summary, "a recipe for sourdough", "e3"),
        ),
        edges = listOf(
            edge("cat", "loss", MemoryRelationKind.Categorizes),
            edge("cat", "hyst", MemoryRelationKind.Categorizes),
            edge("cat", "mourn", MemoryRelationKind.Categorizes),
        ) + extraEdges,
    )

    /** A phrase hangs from the categories of the summaries made of the same part of the chat, and nothing it does not need is read. */
    @Test
    fun aPhraseIsPairedThroughTheSummariesOfItsPartOfTheChat() = runTest {
        val base = memory()
        fun MemoryNode.of(section: String) = copy(sourceSectionIds = setOf(MemorySectionId(section)))
        val nodes = base.nodes.map { if (it.id.value == "loss") it.of("s1") else if (it.id.value == "hyst") it.of("s2") else it } +
            node("vow", MemoryNodeKind.Phrase, "she never kept the vow", "e1").of("s1") +
            node("coil", MemoryNodeKind.Phrase, "the coil stays magnetic", "e2").of("s2") +
            node("elsewhere", MemoryNodeKind.Phrase, "the coil was expensive", "e2").of("s3")
        val pairs = BisociationSource.pairsFor(held(base.copy(nodes = nodes)), MemoryNodeId("vow"), topK = 9)
        assertEquals(setOf("hyst", "coil"), pairs.map { it.remote.id.value }.toSet())
    }

    @Test
    fun anUnlinkedPairFromAnotherEpisodeThatSharesAHubIsOffered() = runTest {
        val pairs = BisociationSource.pairsFor(held(memory()), MemoryNodeId("loss"))
        assertEquals(listOf("hyst"), pairs.map { it.remote.id.value })
        assertEquals(listOf("cat"), pairs.single().bridges.map { it.id.value })
        assertNull(pairs.single().semanticDistance, "no vectors were supplied, so no distance is invented")
    }

    @Test
    fun aPairTheMemoryAlreadyLinksIsNeverOffered() = runTest {
        val linked = memory(listOf(edge("loss", "hyst", MemoryRelationKind.AssociatedWith)))
        assertTrue(BisociationSource.pairsFor(held(linked), MemoryNodeId("loss")).isEmpty())
    }

    @Test
    fun noMemoryIsLeftOutForTheSizeOfTheBank() = runTest {
        val base = memory()
        val others = (1..600).map { node("other$it", MemoryNodeKind.Summary, "an unrelated matter $it", "e9", 1f) }
        val pairs = BisociationSource.pairsFor(held(base.copy(nodes = others + base.nodes)), MemoryNodeId("loss"))
        assertEquals(listOf("hyst"), pairs.map { it.remote.id.value })
    }

    @Test
    fun supplyingVectorsAddsADistanceAndOnlyThen() = runTest {
        val vectors = mapOf(
            "loss of trust in a team after a broken promise" to listOf(1.0, 0.0),
            "magnets keep their magnetisation after the field is gone" to listOf(0.0, 1.0),
        )
        val pair = BisociationSource.pairsFor(held(memory()), MemoryNodeId("loss"), embed = { vectors[it] }).single()
        assertEquals(1.0, pair.semanticDistance)
    }

    @Test
    fun theSeedIsTheMemoryThatSharesTheMostWordsWithTheGoal() = runTest {
        assertEquals("loss", BisociationSource.seedFor(held(memory()), "Write about trust after a broken promise")?.id?.value)
        assertNull(BisociationSource.seedFor(held(memory()), "quantum chromodynamics"))
        assertNull(BisociationSource.seedFor(held(memory()), ""))
    }

    /** The words of a goal are found in any script, spaced or not. */
    @Test
    fun theSeedIsFoundInALanguageWithoutLatinLetters() = runTest {
        val nodes = listOf(
            node("ru", MemoryNodeKind.Summary, "доверие команды после обещания", "e1"),
            node("zh", MemoryNodeKind.Summary, "构建缓存经常失效", "e2"),
            node("hi", MemoryNodeKind.Summary, "सर्वर रात को बंद हुआ", "e3"),
        )
        val store = held(MemorySnapshot(nodes = nodes))
        assertEquals("ru", BisociationSource.seedFor(store, "Как вернуть доверие")?.id?.value)
        assertEquals("zh", BisociationSource.seedFor(store, "修复构建缓存")?.id?.value)
        assertEquals("hi", BisociationSource.seedFor(store, "सर्वर ठीक करो")?.id?.value)
        assertNull(BisociationSource.seedFor(store, "天气很好"))
    }

    @Test
    fun aCandidateLineHoldsEachMemorysWholeWordsOnOneLine() = runTest {
        val long = "`magnets` <b>keep</b>\nfield " + "and hold it ".repeat(30) + "to the end"
        val whole = memory().copy(nodes = memory().nodes.map { if (it.id.value == "hyst") it.copy(text = long) else it })
        val line = assertNotNull(BisociationSource.candidatesFor(held(whole), "trust broken promise").singleOrNull())
        assertEquals("loss of trust in a team after a broken promise × ${long.replace('\n', ' ')} via irreversible thresholds", line)
    }
}
