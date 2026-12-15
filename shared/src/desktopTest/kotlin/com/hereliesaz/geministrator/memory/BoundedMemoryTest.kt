package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Memory use must not grow with the size of a bank: a phone's heap is capped at 512 MB and a long-lived bank
 * filled it (see the CHANGELOG entries on recall indexes and pair summaries).
 *
 * This runs recall and a pair-summary pass over a synthetic bank, in a fresh store opened from its file (as the
 * app does at start), in a JVM whose heap is held small by the `desktopBoundedMemoryTest` Gradle task. An
 * out-of-memory error fails it (the JVM exits, see the Gradle task); so does heap still held after the work and a
 * collection above [RETAINED_SHARE] of the limit. Peak used heap is only printed: with a small fixed heap it
 * climbs to the limit on garbage alone, so it cannot be asserted. The printed numbers are for tightening the
 * sizes and the heap from measurement, not guesswork.
 *
 * Sizes come from `AIVE_BOUNDED_NODES` (default [DEFAULT_NODES]) and `AIVE_BOUNDED_LINKS_PER_NODE` (default 4).
 * The bank is written through the store itself, so the generator is bounded by the same design as the code under
 * test; once the store reads through queries, the generator should insert rows directly and the sizes can rise.
 */
class BoundedMemoryTest {
    @Test
    fun recallAndPairSummariesStayWithinTheHeapOnAFreshlyOpenedBank() = runBlocking {
        val nodes = System.getenv("AIVE_BOUNDED_NODES")?.toIntOrNull() ?: DEFAULT_NODES
        val linksPerNode = System.getenv("AIVE_BOUNDED_LINKS_PER_NODE")?.toIntOrNull() ?: 4
        val file = File.createTempFile("aive-bounded-memory", ".db").apply { deleteOnExit() }
        writeBank(file, nodes, linksPerNode)

        val sampler = PeakHeapSampler().also { it.start() }
        val store = desktopSqlMemoryStore(file)
        try {
            val snapshot = store.read()
            val tool = GraphMemoryTool(store, MemoryConsolidationQueue(store))
            val hits = tool.grip(MemoryQuery(text = "alpha delta", maxResults = 12)).hits
            val pending = MemoryPairSummaries.pending(snapshot).size
            val written = MemoryPairSummaries.step(store, NOW, MemorySummarizerChain(), limit = 8)
            val peak = sampler.stop()
            val max = Runtime.getRuntime().maxMemory()
            // What the work leaves held: the snapshot and the tool are still referenced here, so a design that keeps the bank
            // in memory shows up as a growing figure, whatever the collector has not yet cleared.
            repeat(2) { System.gc(); Thread.sleep(50) }
            val retained = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
            println(
                "AiveBoundedMemory: $nodes nodes, ${nodes * linksPerNode} links, heap limit ${max shr 20} MB, peak used ${peak shr 20} MB, " +
                    "held after collection ${retained shr 20} MB, " +
                    "${hits.size} hits, $pending pairs pending, $written written",
            )
            assertTrue(
                retained <= (max * RETAINED_SHARE).toLong(),
                "${retained shr 20} MB is still held after the work, over ${(RETAINED_SHARE * 100).toInt()}% of the ${max shr 20} MB limit",
            )
            check(snapshot.nodes.size == nodes)
        } finally {
            sampler.stop()
            store.close()
        }
    }

    private suspend fun writeBank(file: File, nodes: Int, linksPerNode: Int) {
        val store = desktopSqlMemoryStore(file)
        try {
            val random = Random(11)
            var from = 0
            while (from < nodes) {
                val to = minOf(from + BATCH, nodes)
                val added = (from until to).map { i ->
                    MemoryNode(
                        MemoryNodeId("n$i"), MemoryNodeKind.Context,
                        "${WORDS[random.nextInt(WORDS.size)]} ${WORDS[random.nextInt(WORDS.size)]} memory $i keeps note ${WORDS[random.nextInt(WORDS.size)]} about build $i.",
                        createdAtEpochMillis = i.toLong(),
                    )
                }
                val links = (from until to).flatMap { i ->
                    (0 until linksPerNode).mapNotNull { k ->
                        val other = random.nextInt(maxOf(1, to))
                        if (other == i) null
                        else MemoryEdge(
                            MemoryEdgeId("e$i-$k"), MemoryNodeId("n$i"), MemoryNodeId("n$other"), MemoryRelationKind.AssociatedWith,
                            weight = .3f + .6f * random.nextFloat(), createdAtEpochMillis = i.toLong(),
                        )
                    }
                }
                val current = store.read()
                check(store.commit(current.revision, MemoryStoreMutation(nodesToAdd = added, edgesToAdd = links)))
                from = to
            }
        } finally {
            store.close()
        }
    }

    /** Samples used heap on a background thread; the highest reading is the peak. */
    private class PeakHeapSampler {
        @Volatile private var running = false
        @Volatile private var peak = 0L
        private var thread: Thread? = null

        fun start() {
            running = true
            thread = Thread {
                val runtime = Runtime.getRuntime()
                while (running) {
                    peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory())
                    Thread.sleep(5)
                }
            }.apply { isDaemon = true; start() }
        }

        fun stop(): Long {
            running = false
            thread?.join(1_000)
            return peak
        }
    }

    private companion object {
        const val DEFAULT_NODES = 4_000
        const val BATCH = 500
        const val NOW = 1_000_000L
        /** Of the heap limit, held after the work and a collection. Generous to start; tighten it from the printed numbers. */
        const val RETAINED_SHARE = .6
        val WORDS = listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliet", "kilo", "lima")
    }
}
