package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the Memory screen reads: summary trees, links, summarizer metrics, project controls. */
class MemoryInspectionTest {
    private val episode = MemoryEpisodeId("e1")

    private fun node(id: String, text: String, kind: MemoryNodeKind = MemoryNodeKind.Context, metadata: Map<String, String> = emptyMap()) =
        MemoryNode(MemoryNodeId(id), kind, text, sourceEpisodeIds = setOf(episode), createdAtEpochMillis = 1L, metadata = metadata)

    private fun outline(path: String, text: String, leaf: Boolean) = node(
        "outline:e1:$path", text, MemoryNodeKind.Outline,
        mapOf(OUTLINE_PATH to path, OUTLINE_LEVEL to path.count { it == '.' }.toString(), OUTLINE_LEAF to leaf.toString()),
    )

    private fun edge(id: String, from: String, to: String, relation: MemoryRelationKind) =
        MemoryEdge(MemoryEdgeId(id), MemoryNodeId(from), MemoryNodeId(to), relation, createdAtEpochMillis = 1L)

    @Test
    fun outlineListsTheTreeDepthFirstInPathOrderWithLevels() {
        val snapshot = MemorySnapshot(
            nodes = listOf(outline("0", "Root", false), outline("0.10", "Second", true), outline("0.2", "First", false), outline("0.2.1", "Leaf", true)),
            edges = listOf(
                edge("o1", "outline:e1:0", "outline:e1:0.10", MemoryRelationKind.Outlines),
                edge("o2", "outline:e1:0", "outline:e1:0.2", MemoryRelationKind.Outlines),
                edge("o3", "outline:e1:0.2", "outline:e1:0.2.1", MemoryRelationKind.Outlines),
            ),
        )
        val rows = MemoryInspection.outline(snapshot, episode)
        assertEquals(listOf("Root", "First", "Leaf", "Second"), rows.map { it.node.text })
        assertEquals(listOf(0, 1, 2, 1), rows.map { it.level })
        assertEquals(listOf(false, false, true, true), rows.map { it.leaf })
        assertTrue(MemoryInspection.outline(snapshot, MemoryEpisodeId("other")).isEmpty())
    }

    @Test
    fun linksShowWhatAMemoryWasMergedFromAndDivergesFrom() {
        val snapshot = MemorySnapshot(
            nodes = listOf(node("a", "Gradle cache moved."), node("b", "CI restores the cache."), node("c", "Release signing."), node("t", "cache", MemoryNodeKind.NounTag)),
            edges = listOf(
                edge("ab", "a", "b", MemoryRelationKind.ConsolidatedFrom),
                edge("ca", "c", "a", MemoryRelationKind.Diverges),
            ),
            tagged = listOf(MemoryTagged(MemoryNodeId("t"), mapOf("a" to 1f))),
        )
        assertEquals(
            listOf("ab" to "b", "ca" to "c"),
            MemoryInspection.links(snapshot, MemoryNodeId("a")).map { it.edge.id.value to it.partner.id.value },
        )
    }

    /** The same views from the part of a bank read by key as from the whole of it, without the bank being read whole. */
    @Test
    fun whatIsReadAroundAMemoryShowsWhatTheWholeBankWould() = runBlocking<Unit> {
        val whole = MemorySnapshot(
            episodes = listOf(MemoryEpisode(episode, "s", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)),
            nodes = listOf(node("a", "Gradle cache moved."), node("b", "CI restores the cache."), node("c", "Release signing."),
                outline("0", "Root", false), outline("0.1", "Leaf", true)),
            edges = listOf(edge("ab", "a", "b", MemoryRelationKind.ConsolidatedFrom), edge("bc", "b", "c", MemoryRelationKind.Diverges),
                edge("o1", "outline:e1:0", "outline:e1:0.1", MemoryRelationKind.Outlines)),
        )
        val bank = rustMemoryStore(whole)
        val stored = bank.read()
        val neverWhole = object : MemoryStore by bank {
            override suspend fun read(): MemorySnapshot = error("the bank was read whole")
        }
        for (memory in stored.nodes.filter { it.kind.isClerkMemory }) {
            val around = MemoryInspection.around(neverWhole, memory)
            assertEquals(MemoryInspection.links(stored, memory.id).toSet(), MemoryInspection.links(around, memory.id).toSet())
            assertEquals(MemoryInspection.outline(stored, episode), MemoryInspection.outline(around, episode))
            assertEquals(MemoryInspection.outlineAbove(stored, memory), MemoryInspection.outlineAbove(around, memory))
        }
        assertEquals(2, MemoryInspection.outline(stored, episode).size)
    }

    @Test
    fun everyOutlineRowIsListed() {
        val leaves = (1..500).map { outline("0.$it", "Leaf $it", true) }
        val snapshot = MemorySnapshot(
            nodes = listOf(outline("0", "Root", false)) + leaves,
            edges = (1..500).map { edge("o$it", "outline:e1:0", "outline:e1:0.$it", MemoryRelationKind.Outlines) },
        )
        assertEquals(501, MemoryInspection.outline(snapshot, episode).size)
    }

    @Test
    fun controllerPublishesMetricsAndLineage() = runBlocking<Unit> {
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        memory.registerWorkflow("wf-a", "P")
        memory.registerWorkflow("wf-b", "Q")
        memory.selectBank("wf-a")
        assertEquals(0, memory.summaryMetrics.value.summaries)
        assertEquals(setOf("P", "Q"), memory.lineageLog.value.workflows.mapNotNull { it.projectId }.toSet())

        memory.expandProject("P", "Q", by = "user", reason = "shared release tooling")
        assertEquals(listOf("Q"), memory.lineageLog.value.expansions.filter { it.projectId == "P" }.map { it.incorporatesProjectId })
    }
}
