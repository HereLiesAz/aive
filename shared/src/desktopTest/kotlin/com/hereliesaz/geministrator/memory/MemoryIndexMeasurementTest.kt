package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Measures, by counting and not by timing, what the memory layer holds and reads when it recalls over a lineage
 * (docs/architecture/BOUNDED_MEMORY.md): how many times each physical bank's recall index is built, how many index instances that cover a
 * bank are alive at once, and how many whole-bank reads the stores take per recall.
 *
 * The world: a chain of [CHAIN] banks (each the continuation of the one before) and [LONE] banks that are nobody's ancestor, all in one
 * project, [PER_BANK] memories each. Each chain workflow recalls, in order, [ROUNDS] times.
 *
 * Set AIVE_MEASURE_OUT to a file to append the numbers to it; AIVE_MEASURE_ONLY=1 prints them without the ratchet assertions.
 */
class MemoryIndexMeasurementTest {
    private class CountingStore(val name: String, private val inner: MemoryStore) : MemoryStore by inner {
        val reads = AtomicInteger()
        val keyed = AtomicInteger()
        override suspend fun read(): MemorySnapshot { reads.incrementAndGet(); return inner.read() }
        override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> { keyed.incrementAndGet(); return inner.nodesByIds(ids) }
        override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> { keyed.incrementAndGet(); return inner.edgesTouching(id, limit) }
        override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> { keyed.incrementAndGet(); return inner.episodesByIds(ids) }
    }

    private class Built(val index: WeakReference<Any>, val banks: Map<String, Int>)

    private class Result(
        val buildsByBank: Map<String, Int>,
        val totalBuilds: Int,
        val nodesIndexed: Long,
        val peakAliveByBank: Map<String, Int>,
        val peakAliveIndexes: Int,
        val peakAliveBankEquivalents: Double,
        val readsPerRecall: List<Int>,
        val readsByBank: Map<String, Int>,
        val publishReads: Int,
        val nodeForHostReads: Int,
        val heapDeltaMb: Double,
        val checksum: Int,
        val peakHeldMemories: Long,
        val evictions: Int,
        /** Memories in the bank snapshots the budget holds (one decoded copy per bank, shared by every reader), at the end and at the most. */
        val heldSnapshotMemories: Long,
        val peakHeldSnapshotMemories: Long,
    )

    private fun bankSnapshot(bank: String): MemorySnapshot {
        val nodes = (0 until PER_BANK).map { j ->
            MemoryNode(
                MemoryNodeId("$bank-m$j"), MemoryNodeKind.Context,
                "topic $bank item$j alpha${j % 37} beta${(j * 7) % 53} gamma${(j * 13) % 101} shared${j % 11} note$bank$j",
                createdAtEpochMillis = 1_000L + j, metadata = mapOf(PRODUCED_BY_WORKFLOW to bank),
            )
        }
        val edges = (0 until PER_BANK step 10).map { j ->
            MemoryEdge(MemoryEdgeId("$bank-e$j"), MemoryNodeId("$bank-m$j"), MemoryNodeId("$bank-m${j + 1}"), MemoryRelationKind.CondensedFrom, 1f, 1_000L + j)
        }
        return MemorySnapshot(nodes = nodes, edges = edges)
    }

    private fun bankOf(node: MemoryNode): String = node.id.value.substringBeforeLast("-m")

    private fun usedMb(): Double {
        repeat(3) { System.gc() }
        val rt = Runtime.getRuntime()
        return (rt.totalMemory() - rt.freeMemory()) / 1048576.0
    }

    private fun measure(budget: Long): Result = runBlocking {
        val chain = (0 until CHAIN).map { "c$it" }
        val lone = (0 until LONE).map { "u$it" }
        val counting = (chain + lone).associateWith { CountingStore(it, InMemoryMemoryStore(bankSnapshot(it), allowExternalReferences = true)) }
        val builds = ConcurrentLinkedQueue<Built>()
        val buildsByBank = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
        var nodesIndexed = 0L
        MemoryIndexProbe.onBuild = { snapshot, index ->
            val perBank = snapshot.nodes.groupingBy { bankOf(it) }.eachCount()
            perBank.keys.forEach { buildsByBank.getOrPut(it) { AtomicInteger() }.incrementAndGet() }
            synchronized(builds) { nodesIndexed += snapshot.nodes.size }
            builds += Built(WeakReference(index), perBank)
        }
        try {
            val controller = newController(counting, budget)
            chain.forEachIndexed { i, id -> controller.registerWorkflow(id, "p", if (i == 0) emptyList() else listOf(chain[i - 1])) }
            lone.forEach { controller.registerWorkflow(it, "p") }
            val heapBefore = usedMb()
            val readsPerRecall = ArrayList<Int>()
            val peakAlive = HashMap<String, Int>()
            var peakIndexes = 0
            var peakEquivalents = 0.0
            var peakHeld = 0L
            var peakSnapshots = 0L
            var checksum = 17
            repeat(ROUNDS) {
                chain.forEach { workflow ->
                    val before = counting.values.sumOf { it.reads.get() }
                    val hits = controller.recallFor(workflow, "alpha5 beta7 shared3 topic", MemoryResolution.Context, 10)
                    readsPerRecall += counting.values.sumOf { it.reads.get() } - before
                    hits.forEach { checksum = 31 * checksum + it.node.id.value.hashCode(); checksum = 31 * checksum + it.score.toBits() }
                    checksum = 31 * checksum + hits.size
                    repeat(3) { System.gc() }
                    val live = builds.filter { it.index.get() != null }
                    peakIndexes = maxOf(peakIndexes, live.size)
                    peakEquivalents = maxOf(peakEquivalents, live.sumOf { it.banks.values.sum() } / PER_BANK.toDouble())
                    live.flatMap { it.banks.keys }.groupingBy { it }.eachCount().forEach { (bank, n) -> peakAlive[bank] = maxOf(peakAlive[bank] ?: 0, n) }
                    peakHeld = maxOf(peakHeld, controller.heldIndexMemories())
                    peakSnapshots = maxOf(peakSnapshots, controller.heldSnapshotMemories())
                }
            }
            val heapAfter = usedMb()
            val beforePublish = counting.values.sumOf { it.reads.get() }
            repeat(3) { controller.selectBank(chain.last()) }
            val publishReads = counting.values.sumOf { it.reads.get() } - beforePublish
            val beforeHost = counting.values.sumOf { it.reads.get() }
            repeat(3) { assertEquals("c0-m5", controller.nodeForHost("c0-m5")?.id?.value) }
            val hostReads = counting.values.sumOf { it.reads.get() } - beforeHost
            Result(
                buildsByBank.mapValues { it.value.get() }, builds.size, nodesIndexed, peakAlive, peakIndexes, peakEquivalents,
                readsPerRecall, counting.mapValues { it.value.reads.get() }, publishReads, hostReads, heapAfter - heapBefore, checksum,
                peakHeld, controller.indexDrops(), controller.heldSnapshotMemories(), peakSnapshots,
            )
        } finally {
            MemoryIndexProbe.onBuild = null
        }
    }

    private fun newController(stores: Map<String, MemoryStore>, budget: Long): MemoryLayerController = MemoryLayerController(
        banks = MemoryBanks.inMemory(stores), settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {}, scope = CoroutineScope(Dispatchers.Unconfined),
        nowEpochMillis = { 1_000_000L }, pause = {}, secondStage = false,
        recallIndexBudget = RecallIndexBudget(budget), // BEFORE-LINE
    )

    private fun report(label: String, r: Result): String = buildString {
        val chain = (0 until CHAIN).map { "c$it" }
        val lone = (0 until LONE).map { "u$it" }
        fun range(banks: List<String>, f: (String) -> Int) = banks.map(f).let { "${it.min()}..${it.max()}" }
        appendLine("== $label: $CHAIN-bank chain + $LONE lone banks, $PER_BANK memories each, $ROUNDS rounds of $CHAIN recalls")
        appendLine("(a) recall-index builds: total ${r.totalBuilds}, memories indexed ${r.nodesIndexed} (= ${"%.1f".format(r.nodesIndexed / PER_BANK.toDouble())} bank-equivalents; minimum possible ${CHAIN + LONE})")
        appendLine("    builds covering a bank, per bank: chain ${range(chain) { r.buildsByBank[it] ?: 0 }}, lone ${range(lone) { r.buildsByBank[it] ?: 0 }}")
        appendLine("(b) index instances alive at once (peak, sampled after each recall + GC): ${r.peakAliveIndexes}, covering ${"%.1f".format(r.peakAliveBankEquivalents)} bank-equivalents")
        appendLine("    alive instances covering one bank, peak: chain ${range(chain) { r.peakAliveByBank[it] ?: 0 }}, lone ${range(lone) { r.peakAliveByBank[it] ?: 0 }}")
        appendLine("(c) whole-bank snapshot reads per recall: total ${r.readsPerRecall.sum()} over ${r.readsPerRecall.size} recalls, min ${r.readsPerRecall.min()}, max ${r.readsPerRecall.max()}; publish x3: ${r.publishReads}; nodeForHost x3: ${r.nodeForHostReads}")
        appendLine("(d) bank snapshots held under the budget: ${"%.1f".format(r.heldSnapshotMemories / PER_BANK.toDouble())} bank-equivalents at the end, peak ${"%.1f".format(r.peakHeldSnapshotMemories / PER_BANK.toDouble())} (one decoded copy per bank, shared by the indexes and every other reader)")
        appendLine("    held-index memories peak ${r.peakHeldMemories}, evictions ${r.evictions}; heap delta ${"%.0f".format(r.heapDeltaMb)} MB (information only); recall checksum ${r.checksum}")
    }

    private fun emit(text: String) {
        println(text)
        System.getenv("AIVE_MEASURE_OUT")?.let { File(it).appendText(text + "\n") }
    }

    @Test
    fun countsWhatEachRecallBuildsHoldsAndReads() {
        val result = measure(budget = Long.MAX_VALUE)
        emit(report("no budget", result))
        if (System.getenv("AIVE_MEASURE_ONLY") != null) return
        val lone = (0 until LONE).map { "u$it" }
        val chain = (0 until CHAIN).map { "c$it" }
        // A lone bank is read by every chain recall; its recall index is built once and kept, not rebuilt each time.
        lone.forEach { assertEquals(1, result.buildsByBank[it], "$it's recall index was built more than once") }
        // One index per PHYSICAL bank: a chain bank is indexed once however many descendant layers read it, and is alive once.
        chain.forEach { assertEquals(1, result.buildsByBank[it], "$it's recall index was built more than once (once per descendant layer is the duplication)") }
        assertEquals(CHAIN + LONE, result.totalBuilds, "more recall indexes were built than there are banks")
        assertEquals((CHAIN + LONE).toLong() * PER_BANK, result.nodesIndexed, "a memory was indexed more than once")
        (chain + lone).forEach { assertTrue((result.peakAliveByBank[it] ?: 0) <= 1, "$it's recall index was alive ${result.peakAliveByBank[it]} times at once") }
        assertTrue(result.peakAliveBankEquivalents <= (CHAIN + LONE).toDouble(), "more than one bank's worth of index was alive per bank")
        // A recall asks each bank for its revision, never for the bank whole, and a bank is decoded once in all: the one decoded copy is held under
        // the budget and shared by the index and every other reader (the bank the screen selected was decoded at registration, before the recalls).
        assertTrue(result.readsPerRecall.sum() <= CHAIN + LONE, "recalls read banks whole beyond the one read of each bank")
        (chain + lone).forEach { assertEquals(1, result.readsByBank[it], "$it was decoded ${result.readsByBank[it]} times, not once") }
        // Publishing reads no bank for its summary; the UI's snapshot of the selected lineage is read once, and not again while no bank has changed.
        assertTrue(result.publishReads <= CHAIN, "publish read ${result.publishReads} whole banks")
        // Reaching a bank does not read it whole again just to label the hits (the index's freshness check is the one read each recall takes).
        assertTrue(result.nodeForHostReads == 0, "a memory by id read ${result.nodeForHostReads} whole banks")
        // A bank is decoded and held once: the snapshots the budget holds are at most one copy per bank, and the indexes share them.
        assertTrue(result.peakHeldSnapshotMemories <= (CHAIN + LONE).toLong() * PER_BANK, "a bank's snapshot was held more than once (${result.peakHeldSnapshotMemories} memories)")
        assertEquals(EXPECTED_CHECKSUM, result.checksum, "the recall results changed")
    }

    @Test
    fun aBudgetBoundsWhatIsHeldAndChangesNoRecall() {
        val unbounded = measure(budget = Long.MAX_VALUE)
        val tight = measure(budget = TIGHT_BUDGET)
        emit(report("budget $TIGHT_BUDGET", tight))
        assertEquals(unbounded.checksum, tight.checksum, "a budget changed what recall returned")
        assertTrue(tight.evictions > 0, "the tight budget never had to drop an index")
        // Past the budget only the index being used stays; at most one index (the largest here is the whole chain) beyond it.
        assertTrue(tight.peakHeldMemories <= TIGHT_BUDGET + CHAIN * PER_BANK, "held ${tight.peakHeldMemories} memories under a budget of $TIGHT_BUDGET")
        assertTrue(tight.peakHeldMemories < unbounded.peakHeldMemories, "the budget held no less than no budget")
        // The decoded banks are under the same budget: the snapshots held stay within it too (one bank, the one being read, may sit past it).
        assertTrue(tight.peakHeldSnapshotMemories <= TIGHT_BUDGET + (CHAIN + 1) * PER_BANK, "held ${tight.peakHeldSnapshotMemories} snapshot memories under a budget of $TIGHT_BUDGET")
    }

    private companion object {
        const val CHAIN = 8
        const val LONE = 8
        const val PER_BANK = 1_500
        const val ROUNDS = 2
        const val TIGHT_BUDGET = 20_000L
        const val EXPECTED_CHECKSUM = -1218827189
    }
}
