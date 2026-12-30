package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryChunkId
import com.hereliesaz.geministrator.memory.MemoryEdge
import com.hereliesaz.geministrator.memory.MemoryEdgeId
import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryNodeKind
import com.hereliesaz.geministrator.memory.MemoryPersistence
import com.hereliesaz.geministrator.memory.MemoryRelationKind
import com.hereliesaz.geministrator.memory.MemorySourceChunk
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.MemoryStoreMutation
import com.hereliesaz.geministrator.memory.newTemporaryBankPath
import com.hereliesaz.geministrator.memory.openNativeMemoryBank
import com.hereliesaz.geministrator.memory.procedural.ProcedureMutation
import com.hereliesaz.geministrator.memory.procedural.ProcedureParameterType
import com.hereliesaz.geministrator.memory.procedural.ProcedureTrace
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome
import com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSlot
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceVerification
import com.hereliesaz.geministrator.memory.procedural.habitOfferTextNatively
import com.hereliesaz.geministrator.memory.procedural.openNativeProcedureStore
import com.hereliesaz.geministrator.memory.readBankNatively
import com.hereliesaz.geministrator.memory.snapshotOfNativeRows
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** The median of 15 timed batches, in microseconds per call, after a warm-up of at least a second. */
private fun median(block: () -> Unit): Double {
    val warm = System.nanoTime()
    var calls = 0
    while (System.nanoTime() - warm < 1_000_000_000L || calls < 5) { block(); calls++ }
    val inner = (calls / 20).coerceAtLeast(1)
    val samples = DoubleArray(15) {
        val t0 = System.nanoTime()
        repeat(inner) { block() }
        (System.nanoTime() - t0) / 1_000.0 / inner
    }
    samples.sort()
    return samples[samples.size / 2]
}

private fun row(vararg cells: Any) = println(cells.joinToString(" | ") { if (it is Double) "%.0f".format(it) else it.toString() })

/**
 * What it costs that some records cross into the native core as JSON text. Each table has the whole call the app makes and, of it, the part that
 * is Kotlin's JSON work; Rust's own JSON work is inside the native part.
 */
internal fun benchJson() {
    benchBankJson()
    benchHabitJson()
}

private fun benchBankJson() = runBlocking {
    println("memory bank, median microseconds per call")
    println("memories | whole read: native | whole read: Kotlin JSON | 50 by id: whole call | 50 by id: Kotlin JSON | commit of 50: whole call | commit of 50: Kotlin JSON")
    val json = MemoryPersistence.defaultJson
    for (size in listOf(200, 2_000, 20_000)) {
        val rng = Random(size)
        fun words(n: Int) = List(n) { "word${rng.nextInt(3_000)}" }.joinToString(" ")
        fun node(i: Int, name: String = "c$i") = MemoryNode(
            MemoryNodeId(name), if (i % 5 == 0) MemoryNodeKind.NounTag else MemoryNodeKind.Context, if (i % 5 == 0) "tag$name" else words(30),
            sourceEpisodeIds = setOf(MemoryEpisodeId("e${i / 10}")), createdAtEpochMillis = i.toLong(),
            metadata = mapOf("agentRole" to "SalienceFilter", "stage" to "Salience"),
        )
        val episodes = List(size / 10) {
            val id = MemoryEpisodeId("e$it")
            MemoryEpisode(id, "session-$it", "project", userPrompt = words(12), chunks = listOf(MemorySourceChunk(MemoryChunkId("chunk-$it"), id, 0, MemorySourceKind.entries.first(), "note", words(200))), createdAtEpochMillis = it.toLong())
        }
        val edges = List(size) { i ->
            MemoryEdge(MemoryEdgeId("l$i"), MemoryNodeId("c${i / 5 * 5}"), MemoryNodeId("c${(i / 5 * 5 + 1 + rng.nextInt(size - 1)) % size}"), MemoryRelationKind.SimilarTo, 0.9f, i.toLong())
        }.distinctBy { it.from to it.to }
        val path = newTemporaryBankPath()
        val bank = checkNotNull(openNativeMemoryBank(path, true))
        check(bank.commit(0, MemoryStoreMutation(episodesToAdd = episodes, nodesToAdd = List(size) { node(it) }, edgesToAdd = edges)))
        val rows = checkNotNull(readBankNatively(path))
        val ids = List(50) { MemoryNodeId("c${rng.nextInt(size)}") }
        val fifty = bank.nodesByIds(ids).map { json.encodeToString(MemoryNode.serializer(), it) }
        val readNative = median { readBankNatively(path) }
        val readJson = median { snapshotOfNativeRows(json, rows) }
        val byId = median { runBlocking { bank.nodesByIds(ids) } }
        val byIdJson = median { fifty.forEach { json.decodeFromString(MemoryNode.serializer(), it) } }
        // Each commit adds its own memories, so it is timed cold over 40 commits, not in batches of the same one.
        var revision = bank.revision()
        val commits = DoubleArray(40) { round ->
            val added = List(50) { node(it, "n$round-$it") }
            val t0 = System.nanoTime()
            check(bank.commit(revision, MemoryStoreMutation(nodesToAdd = added)))
            ((System.nanoTime() - t0) / 1_000.0).also { revision = bank.revision() }
        }.sorted()[20]
        val added = List(50) { node(it) }
        val commitJson = median { added.forEach { json.encodeToString(MemoryNode.serializer(), it) } }
        row(size, readNative, readJson, byId, byIdJson, commits, commitJson)
        bank.close()
    }
}

/**
 * The offer in front of a model: the receipts read from the procedure bank, then handed back to the native core to form the habits. The bank folds
 * a habit's runs together, so what crosses is what it hands back, not every run there ever was.
 */
private fun benchHabitJson() = runBlocking {
    println("habit offer, median microseconds per call")
    println("habits x runs | receipts handed back | read: whole | read: Kotlin JSON | offer: whole | offer: Kotlin JSON")
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    for ((habits, runs) in listOf(10 to 50, 100 to 50, 500 to 20)) {
        val traces = List(habits * runs) { i ->
            ProcedureTrace(
                workflowId = "bench", projectId = "project", taskRunId = "tr-$i", taskDefinitionId = "build", attempt = 1,
                phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction", outcome = ProcedureTraceOutcome.Completed,
                recordedAtEpochMillis = i.toLong(), operation = "github-action:job${i % habits}.yml",
                slots = listOf(ProcedureTraceSlot("branch", ProcedureParameterType.Identifier, "branch-${i % 7}")),
                verification = ProcedureTraceVerification.Verified, environment = "acme/app",
            )
        }
        val store = checkNotNull(openNativeProcedureStore("bench", newTemporaryBankPath()))
        check(store.commit(0, ProcedureMutation(tracesToAdd = traces)))
        val operations = store.traceOperations().keys
        val held = operations.flatMap { store.tracesFor(it) }
        val bodies = held.map { json.encodeToString(ProcedureTrace.serializer(), it) }
        val read = median { runBlocking { operations.flatMap { store.tracesFor(it) } } }
        val readJson = median { bodies.forEach { json.decodeFromString(ProcedureTrace.serializer(), it) } }
        val offer = median { habitOfferTextNatively(held, "run job3.yml", 1_000_000) }
        val offerJson = median { held.forEach { json.encodeToString(ProcedureTrace.serializer(), it) } }
        row("$habits x $runs", held.size, read, readJson, offer, offerJson)
    }
}
