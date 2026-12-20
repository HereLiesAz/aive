package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import com.hereliesaz.geministrator.NativeCoreUnavailable
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition
import uniffi.aive_ffi.FfiException
import uniffi.aive_ffi.LayoutEdge
import uniffi.aive_ffi.LayoutNode
import uniffi.aive_ffi.WebHabitRecord
import uniffi.aive_ffi.WebProcedureRecord
import uniffi.aive_ffi.WebSequenceRecord
import uniffi.aive_ffi.associateLexical
import uniffi.aive_ffi.associateProgrammatic
import uniffi.aive_ffi.webGraph
import uniffi.aive_ffi.webLayout

/** The bank's own JSON codec: the one the SQLite rows are written in, which Rust's record bodies are proved equal to (`bank_parity.rs`). */
private val bodies get() = SettingsMemoryStore.defaultJson

private fun <T> refusing(block: () -> T): T {
    NativeCore.require()
    return try {
        block()
    } catch (refused: FfiException) {
        throw NativeCoreUnavailable("the native core refused the call: ${refused.message}", refused)
    }
}

private fun List<String>.edges(): List<MemoryEdge> = map { bodies.decodeFromString(MemoryEdge.serializer(), it) }

private fun Int.limit(): UInt = coerceAtLeast(0).toUInt()

internal actual fun associateLexicallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<MemoryEdge> =
    refusing { associateLexical(bankPath, nowEpochMillis, limit.limit()).edges() }

internal actual fun associateProgrammaticallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int, overlapOnly: Boolean): List<MemoryEdge> =
    refusing { associateProgrammatic(bankPath, nowEpochMillis, limit.limit(), overlapOnly).edges() }

internal actual fun webGraphNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int?,
): WebGraph = refusing {
    val web = webGraph(
        bankPaths,
        habits.map {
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
        },
        sequences.map { WebSequenceRecord(it.operations, it.runs, it.cleanRuns, it.lastSeenAtEpochMillis) },
        procedures.map {
            WebProcedureRecord(
                workflowId = it.ref.workflowId,
                name = it.ref.name,
                version = it.ref.version,
                summary = it.summary,
                createdAt = it.createdAtEpochMillis,
                sourceEpisodeIds = it.sourceEpisodeIds.map { id -> id.value },
            )
        },
        limit?.limit(),
    )
    WebGraph(
        nodes = web.nodes.map {
            WebNode(it.id, WebGroup.valueOf(it.group), it.kind, it.title, it.text, it.size, it.createdAt, it.sources)
        },
        edges = web.edges.map { WebEdge(it.from, it.to, it.relation, it.weight, it.summary) },
    )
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
