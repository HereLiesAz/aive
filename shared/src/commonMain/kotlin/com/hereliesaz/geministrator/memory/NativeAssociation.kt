package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.SPATIAL_MEMORY_NODE_LIMIT
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition

/*
 * The bounded associators and the Memory Web across the boundary (rust/crates/aive-ffi/src/assoc_web.rs; docs/RUST-MEMORY-SWITCHOVER.md, slice 5 and
 * the web). Each call is pure: the associators read the bank's file through a read-only connection opened for the call and return the new edges as
 * the bank's JSON bodies, which Kotlin commits through the store it still holds under its own revision check (Rust writes nothing); the web reads
 * the lineage's files, the layout reads a graph's ids, sizes and links. On Android and the desktop a library that is missing or from another API
 * version throws [com.hereliesaz.geministrator.NativeCoreUnavailable], and so does a bank Rust cannot read: there is no fallback. The programmatic
 * associator and the web's layout are Rust's alone (their Kotlin rules were removed; the Java goldens `jvm_programmatic_parity.rs` and
 * `jvm_web_parity.rs` keep them frozen); a store with no file, which only tests build, is associated over a [NativeBankMirror]. The Kotlin
 * [MemoryLexicalAssociator] rule (`snapshot.lexicalAssociationCandidates`) stays for a lexicon other than the rule-based one (Rust has only that
 * one) and for a store with no file. The Memory Web is Rust's whole: the top-K graph sleep lays out, the hive's whole graph with its notes and the
 * graph the world draws, and the Obsidian export's markdown (the Kotlin `MemoryWeb.graph`, `notes`, `markdown` and `spatialMemoryGraph` were removed;
 * the frozen Java golden `jvm_web_parity.rs` keeps them); a lineage with a bank that has no file, which only tests build, is read over a [NativeBankMirror].
 */

/** What [MemoryLexicalAssociator] would add to the bank at [bankPath], at most [limit] edges, in Kotlin's order. */
internal expect fun associateLexicallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<MemoryEdge>

/** What [MemoryProgrammaticAssociator] would add to the bank at [bankPath] ([overlapOnly]: the condensation-overlap rule alone). */
internal expect fun associateProgrammaticallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int, overlapOnly: Boolean): List<MemoryEdge>

/**
 * The Memory Web of the lineage whose banks' files are [bankPaths] (own bank first), made from the habits, sequences and procedures given. With
 * [limit] only the [limit] largest nodes and the edges among them are built (the graph the world draws, bounded; the rest is never made); a
 * limited web's titles are unique among its own nodes.
 */
internal expect fun webGraphNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int?,
): WebGraph

/** The force layout of [graph], [iterations] ticks (deterministic: the same graph is laid out the same way every time). */
internal expect fun webLayoutNatively(graph: WebGraph, iterations: Int): WebLayout

/**
 * What the hive reads of the Memory Web, from one crossing: [graph] (every node, with its text and sources), [spatial] (the graph the world draws:
 * the [SPATIAL_MEMORY_NODE_LIMIT] largest nodes with finite sizes and weights and the links among them) and [notes] (a note for every node of
 * [graph], by node id, with its links and backlinks strongest first).
 */
internal data class WebHive(val graph: WebGraph, val spatial: WebGraph, val notes: Map<String, WebNote>)

/** [web] and the [source] it was made beside: the bank's episodes and queue the hive's bursts are read from. */
internal class HiveWebRead(val source: MemoryWebSource, val web: WebHive)

/** A note as the file Obsidian opens: [title] names it, [markdown] is its content. */
internal data class WebNoteFile(val title: String, val markdown: String)

/** The hive's reads of the Memory Web of the lineage whose banks' files are [bankPaths] (one call; [limit] bounds the graph the world draws). */
internal expect fun webHiveNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int,
): WebHive

/** Every note of that Memory Web as a markdown file, in the graph's order (one call). */
internal expect fun webNoteFilesNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
): List<WebNoteFile>
