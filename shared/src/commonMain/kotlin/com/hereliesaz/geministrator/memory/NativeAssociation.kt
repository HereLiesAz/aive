package com.hereliesaz.geministrator.memory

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
 * one) and for a store with no file; [MemoryWeb.graph] with `spatialMemoryGraph` stays for the hive's full graph for its notes.
 */

/** What [MemoryLexicalAssociator] would add to the bank at [bankPath], at most [limit] edges, in Kotlin's order. */
internal expect fun associateLexicallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int): List<MemoryEdge>

/** What [MemoryProgrammaticAssociator] would add to the bank at [bankPath] ([overlapOnly]: the condensation-overlap rule alone). */
internal expect fun associateProgrammaticallyNatively(bankPath: String, nowEpochMillis: Long, limit: Int, overlapOnly: Boolean): List<MemoryEdge>

/**
 * The Memory Web of the lineage whose banks' files are [bankPaths] (own bank first), made from the habits, sequences and procedures given. With
 * [limit] it is `spatialMemoryGraph(MemoryWeb.graph(source))` built without the rest: the [limit] largest nodes and the edges among them; a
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
