package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two cheap ways to associate memories: they share a subject (category), or what they record happened together (valid time). */
class MemoryCategoryAndValidTimeAssociationTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    private fun episode(id: String, created: Long, occurred: Long? = null) = MemoryEpisode(
        id = MemoryEpisodeId(id), sourceSessionId = "s-$id", userPrompt = id, chunks = emptyList(),
        createdAtEpochMillis = created, occurredAtEpochMillis = occurred,
    )

    private fun node(id: String, text: String, episode: String, created: Long) = MemoryNode(
        MemoryNodeId(id), MemoryNodeKind.Phrase, text, sourceEpisodeIds = setOf(MemoryEpisodeId(episode)), createdAtEpochMillis = created,
    )

    private fun basesOf(snapshot: MemorySnapshot) =
        snapshot.programmaticAssociationCandidates(0L, Int.MAX_VALUE).map { it.metadata["basis"].orEmpty() }

    @Test
    fun memoriesAboutTheSameSubjectAreLinkedByCategory() {
        val texts = listOf("Rotate the auth tokens before release", "Encrypt the secrets at rest", "Paint the kitchen yellow", "Walk the dog", "Water the fern", "Buy oat milk")
        val snapshot = MemorySnapshot(
            episodes = texts.indices.map { episode("e$it", it * 10 * day) },
            nodes = texts.mapIndexed { i, t -> node("n$i", t, "e$i", i * 10 * day) },
        )
        val edges = snapshot.programmaticAssociationCandidates(0L, Int.MAX_VALUE)
        val security = edges.filter { it.metadata["basis"] == "category:security" }
        assertEquals(1, security.size)
        assertEquals(setOf("n0", "n1"), setOf(security.single().from.value, security.single().to.value))
    }

    @Test
    fun episodesThatHappenedTogetherAreLinkedEvenWhenBankedMonthsApart() {
        // Banked ten days apart, but both messages were written within the same quarter hour.
        val snapshot = MemorySnapshot(
            episodes = listOf(episode("a", 0L, occurred = 100 * day), episode("b", 10 * day, occurred = 100 * day + 5 * 60_000)),
            nodes = listOf(node("na", "first", "a", 0L), node("nb", "second", "b", 10 * day)),
        )
        assertTrue(basesOf(snapshot).any { it.startsWith("valid-time:") }, basesOf(snapshot).toString())
    }

    @Test
    fun episodesWithNoTimeOfTheirOwnGetNoValidTimeLinks() {
        val snapshot = MemorySnapshot(
            episodes = listOf(episode("a", 0L), episode("b", 60_000L)),
            nodes = listOf(node("na", "first", "a", 0L), node("nb", "second", "b", 60_000L)),
        )
        assertTrue(basesOf(snapshot).none { it.startsWith("valid-time:") })
    }
}
