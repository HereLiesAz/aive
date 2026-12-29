package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.SPATIAL_MEMORY_NODE_LIMIT
import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition

/*
 * The Memory Web across the boundary (rust/crates/aive-ffi/src/assoc_web.rs; docs/archive/RUST-MEMORY-SWITCHOVER.md, "the web"). Each call is pure: the web
 * reads the lineage's files, the layout reads a graph's ids, sizes and links. On Android and the desktop a library that is missing or from another
 * API version throws [com.hereliesaz.geministrator.NativeCoreUnavailable], and so does a bank Rust cannot read: there is no fallback. It is Rust's
 * whole: the top-K graph sleep lays out, the graph the world draws, a note when it is opened, and the Obsidian export's markdown
 * (the frozen Java golden `jvm_web_parity.rs` keeps them); a lineage with a bank that has no file, which only tests build, is read over a
 * [NativeBankMirror].
 */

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

/** An episode of the web that [taskRunId] made; [queued] while it waits to be parsed. */
internal data class HiveEpisode(val id: String, val taskRunId: String, val queued: Boolean)

/** A note without its text and links; [sources] as in [WebNode.sources]. */
internal data class WebHead(val id: String, val title: String, val createdAtEpochMillis: Long, val sources: List<String>)

/** A note's name. */
internal data class WebTitle(val id: String, val title: String)

/**
 * What the hive holds of the Memory Web, from one crossing: [spatial] (the graph the world draws: the [SPATIAL_MEMORY_NODE_LIMIT] largest nodes
 * with finite sizes and weights and the links among them), [size] (how many notes there are), the [episodes] the run's tasks made and the notes
 * [made] from those. Every other note stays on disk and is read when it is opened ([webNoteNatively]), looked for ([webSearchNatively]) or named
 * ([webTitlesNatively]).
 */
internal data class WebHive(val spatial: WebGraph, val size: Int, val episodes: List<HiveEpisode>, val made: List<WebHead>) {
    companion object { val Empty = WebHive(WebGraph(emptyList(), emptyList()), 0, emptyList(), emptyList()) }
}

/** A note as the file Obsidian opens: [title] names it, [markdown] is its content. */
internal data class WebNoteFile(val title: String, val markdown: String)

/** The hive's read of the Memory Web of the lineage whose banks' files are [bankPaths] (one call; [limit] bounds the graph the world draws, [taskRuns] are the run's). */
internal expect fun webHiveNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    limit: Int,
    taskRuns: Collection<String>,
): WebHive

/** One note of that Memory Web with its links, or null when it has none of this [id]. */
internal expect fun webNoteNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    id: String,
): WebNote?

/** The notes of that Memory Web that hold [query], in their title first and then in their text, the largest first; none for a blank query. */
internal expect fun webSearchNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    query: String,
): List<WebTitle>

/** The titles of those of [ids] that are notes of that Memory Web. */
internal expect fun webTitlesNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
    ids: Collection<String>,
): List<WebTitle>

/** Every note of that Memory Web as a markdown file, in the graph's order (one call). */
internal expect fun webNoteFilesNatively(
    bankPaths: List<String>,
    habits: List<FormedHabit>,
    sequences: List<FormedSequence>,
    procedures: List<ProcedureDefinition>,
): List<WebNoteFile>
