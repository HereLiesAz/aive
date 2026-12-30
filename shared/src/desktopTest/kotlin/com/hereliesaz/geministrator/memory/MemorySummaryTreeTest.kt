package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemorySummaryTreeTest {
    private val paragraphs = listOf(
        "The build failed because the Gradle daemon ran out of memory while compiling the shared module.",
        "We decided to raise the Gradle daemon heap to 4 GB and to enable the configuration cache for the shared module.",
        "The shared module compiled after the Gradle daemon heap change, and the desktop tests passed.",
        "Lunch was pizza; nobody remembered which toppings were ordered for the team.",
        "Next step: measure Gradle daemon memory on CI so the shared module build stays under the heap limit.",
    )

    private fun request(limit: Int, ps: List<String> = paragraphs) = MemorySummaryRequest(ps, limit, ps.map { 0.5 })

    private fun embedderOf(calls: IntArray = IntArray(1)) = MemoryTextEmbedder { texts ->
        calls[0] += 1
        // A toy embedding: counts of a few topic words, so related paragraphs point the same way.
        texts.map { t ->
            val l = t.lowercase()
            listOf("gradle", "daemon", "heap", "shared", "module", "pizza").map { w -> Regex(w).findAll(l).count().toFloat() + 0.01f }
        }
    }

    @Test
    fun chainFallsBackCentroidThenLexRankThenLuhn() = runBlocking {
        val limit = 220
        val centroid = MemorySummarizerChain(embedder = embedderOf()).summarize(request(limit))
        assertEquals(MemorySummarizerChain.ENGINE_CENTROID, centroid.engine)
        assertEquals(paragraphs.indices.toList(), centroid.selected, "a weight sets a paragraph's share, not whether it is in")
        assertTrue("Lunch" in centroid.text, centroid.text)

        val noEmbedder = MemoryTextEmbedder { error("embedder unavailable") }
        val lexChain = MemorySummarizerChain(embedder = noEmbedder)
        assertEquals(MemorySummarizerChain.ENGINE_LEXRANK, lexChain.summarize(request(limit)).engine)
        assertEquals(1, lexChain.metrics.embeddingFailures)

        val short = listOf("Gradle heap 4 GB.", "Daemon restarted; heap ok.")
        assertEquals(MemorySummarizerChain.ENGINE_LUHN, MemorySummarizerChain().summarize(request(20, short)).engine)
    }

    @Test
    fun lexRankIsDeterministicAndRanksTheCentralParagraphFirst() {
        val first = lexRank(paragraphs)
        repeat(5) { assertEquals(first, lexRank(paragraphs)) }
        assertEquals(1.0, first.max())
        assertTrue(first[3] < first.max(), "the off-topic paragraph is not the most central: $first")
        assertEquals(lexRankEdmundsonWeights(paragraphs, setOf("gradle")), lexRankEdmundsonWeights(paragraphs, setOf("gradle")))
    }

    @Test
    fun theSummarySaysSomethingOfEveryParagraphInSourceOrder() = runBlocking {
        listOf(null, embedderOf()).forEach { embedder ->
            listOf(120, 220, 320).forEach { limit ->
                val out = MemorySummarizerChain(embedder = embedder).summarize(request(limit))
                assertEquals(out.selected.sorted(), out.selected)
                assertEquals(out.selected.size < paragraphs.size, out.lastResort)
                val parts = out.text.split(PARAGRAPH_SEPARATOR)
                assertEquals(out.selected.size, parts.size)
                // Each part is said in its own paragraph's words.
                parts.zip(out.selected).forEach { (part, i) -> assertTrue(part.split(' ').all { it in paragraphs[i] }, part) }
                // 120 characters cannot hold a few words of all five; 220 can.
                assertEquals(limit >= 220, out.selected.size == paragraphs.size, out.text)
                assertTrue(out.text.length <= limit)
            }
        }
        // With no room for a few words of each, some are left out, and it says so.
        val tiny = MemorySummarizerChain().summarize(request(40))
        assertTrue(tiny.lastResort)
        assertTrue(tiny.text.length <= 40)
    }

    @Test
    fun episodeTreeHasLevelsLeavesBudgetsCuesAndWorkflowTag() = runBlocking {
        val store = rustMemoryStore()
        val layer = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all { 1_000L })
        layer.queue.enqueueSession(
            MemorySessionEnvelope(
                sourceSessionId = "s1",
                workflowRunId = "wf",
                userPrompt = "Fix the Gradle build.",
                parts = listOf(
                    MemorySessionPart(MemorySourceKind.Plan, "Plan", paragraphs.take(2).joinToString("\n\n")),
                    MemorySessionPart(MemorySourceKind.Message, "Agent", paragraphs.drop(2).joinToString("\n\n")),
                ),
                closedAtEpochMillis = 1_000L,
            ),
        )
        drain(layer)
        val snapshot = store.read()
        val outline = snapshot.nodes.filter { it.kind == MemoryNodeKind.Outline }
        val byId = outline.associateBy(MemoryNode::id)
        val children = snapshot.edges.filter { it.relation == MemoryRelationKind.Outlines }.groupBy({ it.from }, { byId.getValue(it.to) })
        val episode = snapshot.episodes.single().id
        val root = byId[MemorySummaryTree.rootId(episode)] ?: error("no root; outline=${byId.keys} queue=${snapshot.queue} sections=${snapshot.sections.size}")
        assertEquals("0", root.metadata[OUTLINE_LEVEL])
        assertTrue(children.getValue(root.id).size >= 3, "prompt, plan and message are the root's phases")

        outline.forEach { node ->
            val kids = children[node.id].orEmpty()
            if (node.metadata[OUTLINE_LEAF] == "true") {
                assertTrue(kids.isEmpty())
                assertEquals(1, textBlocksNatively(node.text).size, "a leaf is one paragraph: ${node.text}")
            } else {
                assertTrue(kids.size >= 2)
                kids.forEach { assertEquals(node.metadata[OUTLINE_LEVEL]!!.toInt() + 1, it.metadata[OUTLINE_LEVEL]!!.toInt()) }
                val states = kids.sortedBy { it.metadata[OUTLINE_PATH]!!.split('.').map(String::toInt).joinToString(".") { n -> n.toString().padStart(4, '0') } }.map {
                    MemorySizeState(it.text.length, it.metadata[MEMORY_ORIGINAL_SIZE]!!.toInt(), it.metadata[MEMORY_REWRITE_PASS]!!.toDouble(), memoryContributorWeight(it.salience.toDouble(), 1.0, 0.0))
                }
                assertTrue(node.text.length <= memoryRewriteLimit(states), "budget broken at ${node.metadata[OUTLINE_PATH]}")
            }
        }
        // Leaves in path order are the episode's paragraphs in source order.
        val leaves = outline.filter { it.metadata[OUTLINE_LEAF] == "true" }
            .sortedBy { it.metadata[OUTLINE_PATH]!!.split('.').joinToString(".") { n -> n.padStart(4, '0') } }
        assertEquals(paragraphs, leaves.map { it.text }.filter { it in paragraphs })
        assertTrue(root.metadata[OUTLINE_CUES].orEmpty().isNotBlank())

        // Written through a workflow's lineage store, every tree node carries the producing workflow.
        val bank = LineageMemoryStore("wf", rustMemoryStore()) { emptyList() }
        assertTrue(bank.commit(0, MemoryStoreMutation(episodesToAdd = snapshot.episodes, sectionsToAdd = snapshot.sections)))
        val view = bank.read()
        assertTrue(bank.commit(view.revision, MemorySummaryTree.mutationFor(bank, episode, 5L, MemorySummarizerChain())))
        val banked = bank.read().nodes.filter { it.kind == MemoryNodeKind.Outline }
        assertEquals(outline.size, banked.size)
        assertTrue(banked.all { it.metadata[PRODUCED_BY_WORKFLOW] == "wf" })

        // Recall shows the hit's tree levels.
        val recall = layer.tool.grip(MemoryQuery("Gradle daemon heap", resolution = MemoryResolution.Context))
        assertTrue(recall.hits.any { hit -> hit.outline.firstOrNull()?.id == root.id }, "outline: ${recall.hits.map { it.outline.map(MemoryNode::id) }}")
    }

    private suspend fun drain(layer: AgentMemoryLayer) {
        var guard = 0
        while (layer.consolidateOne(1_000L) != MemoryConsolidationResult.Idle) check(++guard < 500) { "consolidation did not settle" }
    }
}
