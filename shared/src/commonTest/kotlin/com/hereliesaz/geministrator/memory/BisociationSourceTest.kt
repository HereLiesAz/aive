package com.hereliesaz.geministrator.memory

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

    @Test
    fun anUnlinkedPairFromAnotherEpisodeThatSharesAHubIsOffered() {
        val pairs = BisociationSource.pairsFor(memory(), MemoryNodeId("loss"))
        assertEquals(listOf("hyst"), pairs.map { it.remote.id.value })
        assertEquals(listOf("cat"), pairs.single().bridges.map { it.id.value })
        assertNull(pairs.single().semanticDistance, "no vectors were supplied, so no distance is invented")
    }

    @Test
    fun aPairTheMemoryAlreadyLinksIsNeverOffered() {
        val linked = memory(listOf(edge("loss", "hyst", MemoryRelationKind.AssociatedWith)))
        assertTrue(BisociationSource.pairsFor(linked, MemoryNodeId("loss")).isEmpty())
    }

    @Test
    fun noMemoryIsLeftOutForTheSizeOfTheBank() {
        val base = memory()
        val others = (1..600).map { node("other$it", MemoryNodeKind.Summary, "an unrelated matter $it", "e9", 1f) }
        val pairs = BisociationSource.pairsFor(base.copy(nodes = others + base.nodes), MemoryNodeId("loss"))
        assertEquals(listOf("hyst"), pairs.map { it.remote.id.value })
    }

    @Test
    fun supplyingVectorsAddsADistanceAndOnlyThen() {
        val vectors = mapOf(
            "loss of trust in a team after a broken promise" to listOf(1.0, 0.0),
            "magnets keep their magnetisation after the field is gone" to listOf(0.0, 1.0),
        )
        val pair = BisociationSource.pairsFor(memory(), MemoryNodeId("loss"), embed = { vectors[it] }).single()
        assertEquals(1.0, pair.semanticDistance)
    }

    @Test
    fun theSeedIsTheMemoryThatSharesTheMostWordsWithTheGoal() {
        assertEquals("loss", BisociationSource.seedFor(memory(), "Write about trust after a broken promise")?.id?.value)
        assertNull(BisociationSource.seedFor(memory(), "quantum chromodynamics"))
        assertNull(BisociationSource.seedFor(memory(), ""))
    }

    @Test
    fun aCandidateLineHoldsEachMemorysWholeWordsOnOneLine() {
        val long = "`magnets` <b>keep</b>\nfield " + "and hold it ".repeat(30) + "to the end"
        val whole = memory().copy(nodes = memory().nodes.map { if (it.id.value == "hyst") it.copy(text = long) else it })
        val line = assertNotNull(BisociationSource.candidatesFor(whole, "trust broken promise").singleOrNull())
        assertEquals("loss of trust in a team after a broken promise × ${long.replace('\n', ' ')} via irreversible thresholds", line)
    }
}
