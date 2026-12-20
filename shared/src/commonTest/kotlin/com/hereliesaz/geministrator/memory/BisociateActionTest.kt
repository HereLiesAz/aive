package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.persistence.InMemorySettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BisociateActionTest {
    private fun node(id: String, kind: MemoryNodeKind, text: String, episode: String? = null) = MemoryNode(
        id = MemoryNodeId(id), kind = kind, text = text,
        sourceEpisodeIds = if (episode == null) emptySet() else setOf(MemoryEpisodeId(episode)),
        salience = 0.5f, createdAtEpochMillis = 0L,
    )

    private fun edge(from: String, to: String) = MemoryEdge(
        id = MemoryEdgeId("$from>$to"), from = MemoryNodeId(from), to = MemoryNodeId(to),
        relation = MemoryRelationKind.Categorizes, weight = 1f, createdAtEpochMillis = 0L,
    )

    private val memory = MemorySnapshot(
        nodes = listOf(
            node("cat", MemoryNodeKind.Category, "irreversible thresholds"),
            node("loss", MemoryNodeKind.Summary, "loss of trust in a team after a broken promise", "e1"),
            node("hyst", MemoryNodeKind.Summary, "magnets keep their magnetisation after the field is gone", "e2"),
        ),
        edges = listOf(edge("cat", "loss"), edge("cat", "hyst")),
    )

    @Test fun aNoteGetsTheExistingSearchsPairAndAnEnginePrompt() {
        val lines = BisociateAction.pairLines(memory, "trust broken promise", BisociationReach.Usual)
        assertEquals(1, lines.size)
        val prompts = BisociateAction.prompts(memory, "trust broken promise", BisociationReach.Usual)
        assertEquals(1, prompts.size)
        assertTrue(prompts.single().contains("magnet", ignoreCase = true))
    }

    @Test fun aNoteMatchingNothingGetsNothing() {
        assertTrue(BisociateAction.prompts(memory, "zebra", BisociationReach.Wide).isEmpty())
    }

    @Test fun reachIsKeptAndDefaultsToUsual() {
        val settings = InMemorySettings()
        assertEquals(BisociationReach.Usual, BisociationReachStore(settings).reach)
        BisociationReachStore(settings).reach = BisociationReach.Wide
        assertEquals(BisociationReach.Wide, BisociationReachStore(settings).reach)
        settings.putString(BisociationReachStore.KEY, "bogus")
        assertEquals(BisociationReach.Usual, BisociationReachStore(settings).reach)
    }

    @Test fun aPlanThatContinuesNoRunDrawsOnEveryBankAndOneThatDoesDrawsOnlyOnItsOwn() {
        val other = MemorySnapshot()
        val fresh = BisociateAction.plannerPairs(emptyList(), listOf(other, memory), "trust broken promise", BisociationReach.Usual)
        assertEquals(1, fresh.size)
        val continued = BisociateAction.plannerPairs(listOf(other), listOf(memory), "trust broken promise", BisociationReach.Usual)
        assertTrue(continued.isEmpty())
    }
}
