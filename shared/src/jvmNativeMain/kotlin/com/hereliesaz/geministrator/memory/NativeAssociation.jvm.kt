package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition
import uniffi.aive_ffi.HandoffSignalRecord
import uniffi.aive_ffi.BridgeSideRecord
import uniffi.aive_ffi.LayoutEdge
import uniffi.aive_ffi.LayoutNode
import uniffi.aive_ffi.PinRecord
import uniffi.aive_ffi.WebPointRecord
import uniffi.aive_ffi.WebGraphRecord
import uniffi.aive_ffi.WebHabitRecord
import uniffi.aive_ffi.WebLinkRecord
import uniffi.aive_ffi.WebProcedureRecord
import uniffi.aive_ffi.WebSequenceRecord
import uniffi.aive_ffi.associateLexical
import uniffi.aive_ffi.associateProgrammatic
import uniffi.aive_ffi.webGraph
import uniffi.aive_ffi.pinHold
import uniffi.aive_ffi.pinResolve
import uniffi.aive_ffi.webBridges
import uniffi.aive_ffi.webHive
import uniffi.aive_ffi.webNoteFiles
import uniffi.aive_ffi.webLayout

/** The bank's own JSON codec: the one the SQLite rows are written in, which Rust's record bodies are proved equal to (`bank_parity.rs`). */
private val bodies get() = MemoryPersistence.defaultJson

private fun List<String>.edges(): List<MemoryEdge> = map { bodies.decodeFromString(MemoryEdge.serializer(), it) }

private fun Int.limit(): UInt = coerceAtLeast(0).toUInt()

internal actual fun associateLexicallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<MemoryEdge> =
    refusing { associateLexical(bankPath, nowEpochMillis, limit.limit()).edges() }

internal actual fun associateProgrammaticallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int, overlapOnly: Boolean): List<MemoryEdge> =
    refusing { associateProgrammatic(bankPath, nowEpochMillis, limit.limit(), overlapOnly).edges() }

private fun habitRecords(habits: List<FormedHabit>) = habits.map {
    WebHabitRecord(
        executorKind = it.executorKind,
        operation = it.operation,
        uses = it.uses,
        completedUses = it.completedUses,
        failedUses = it.failedUses,
        verifiedUses = it.verifiedUses,
        verifiedUsesBeforeDecline = it.verifiedUsesBeforeDecline,
        rejectedUses = it.rejectedUses,
        firstUsedAt = it.firstUsedAtEpochMillis,
        strength = it.strength.name,
    )
}

private fun sequenceRecords(sequences: List<FormedSequence>) = sequences.map { WebSequenceRecord(it.operations, it.runs, it.cleanRuns, it.lastSeenAtEpochMillis) }

private fun procedureRecords(procedures: List<ProcedureDefinition>) = procedures.map {
    WebProcedureRecord(
        workflowId = it.ref.workflowId,
        name = it.ref.name,
        version = it.ref.version,
        summary = it.summary,
        createdAt = it.createdAtEpochMillis,
        sourceEpisodeIds = it.sourceEpisodeIds.map { id -> id.value },
    )
}

private fun WebGraphRecord.graph() = WebGraph(
    nodes = nodes.map { WebNode(it.id, WebGroup.valueOf(it.group), it.kind, it.title, it.text, it.size, it.createdAt, it.sources) },
    edges = edges.map { WebEdge(it.from, it.to, it.relation, it.weight, it.summary) },
)

private fun List<WebLinkRecord>.links() = map { WebLink(it.target, it.title, it.relation, it.weight, it.summary) }

internal actual fun webGraphNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int?,
): WebGraph = refusing {
    webGraph(bankPaths, habitRecords(habits), sequenceRecords(sequences), procedureRecords(procedures), limit?.limit()).graph()
}

internal actual fun webHiveNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int,
): WebHive = refusing {
    val hive = webHive(bankPaths, habitRecords(habits), sequenceRecords(sequences), procedureRecords(procedures), limit.limit())
    val graph = hive.graph.graph()
    // One note per node of the graph, in its order; of two nodes with one id the later is the one read, as it was.
    val notes = HashMap<String, WebNote>(graph.nodes.size * 2)
    graph.nodes.forEachIndexed { index, node -> notes[node.id] = hive.notes[index].let { WebNote(node, it.outgoing.links(), it.backlinks.links()) } }
    WebHive(graph, hive.spatial.graph(), notes)
}

internal actual fun webNoteFilesNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
): List<WebNoteFile> = refusing {
    webNoteFiles(bankPaths, habitRecords(habits), sequenceRecords(sequences), procedureRecords(procedures)).map { WebNoteFile(it.title, it.markdown) }
}

internal actual fun webLayoutNatively(graph: WebGraph, iterations: Int): WebLayout = refusing {
    val layout = webLayout(
        graph.nodes.map { LayoutNode(it.id, it.size) },
        graph.edges.map { LayoutEdge(it.from, it.to, it.weight) },
        iterations,
    )
    WebLayout(
        positions = layout.positions.associate { it.id to WebPoint(it.x, it.y) },
        radius = layout.radius,
        fitRadius = layout.fitRadius,
    )
}

private fun BridgeSideRecord.side() = BridgeSide(nodeIds, hub, terms)

internal actual fun webBridgesNatively(graph: WebGraph, handoffs: List<HandoffSignal>): List<BridgeGap> = refusing {
    val records = WebGraphRecord(
        nodes = graph.nodes.map { uniffi.aive_ffi.WebNodeRecord(it.id, it.group.name, it.kind, it.title, it.text, it.size, it.createdAtEpochMillis, it.sources) },
        edges = graph.edges.map { uniffi.aive_ffi.WebEdgeRecord(it.from, it.to, it.relation, it.weight, it.summary) },
    )
    val signals = handoffs.map { HandoffSignalRecord(it.first, it.second, it.roundTrips.toUInt(), it.progressed, it.firstNotes, it.secondNotes) }
    webBridges(records, signals).map {
        BridgeGap(it.id, BridgeKind.valueOf(it.kind), it.a.side(), it.b.side(), it.onlyA, it.onlyB, it.shared, it.owners, it.linkWeight)
    }
}

private fun Map<String, WebPoint>.pinPoints() = map { (id, p) -> WebPointRecord(id, p.x, p.y) }

private fun List<WebPointRecord>.pinMap(): Map<String, WebPoint> = LinkedHashMap<String, WebPoint>(size * 2).also { out -> forEach { out[it.id] = WebPoint(it.x, it.y) } }

internal actual fun pinHoldNatively(centerX: Float, centerY: Float, radius: Float, settleMillis: Long, current: Map<String, WebPoint>): PinState = refusing {
    val held = pinHold(centerX, centerY, radius, settleMillis, current.pinPoints())
    PinState(held.frozen.pinMap(), held.releasedAt, held.settleMs)
}

internal actual fun pinResolveNatively(pin: PinState, incoming: Map<String, WebPoint>, nowEpochMillis: Long): PinOutcome = refusing {
    val out = pinResolve(PinRecord(pin.frozen.pinPoints(), pin.releasedAtEpochMillis, pin.settleMillis), incoming.pinPoints(), nowEpochMillis)
    PinOutcome(out.positions.pinMap(), out.moved, out.settled)
}
