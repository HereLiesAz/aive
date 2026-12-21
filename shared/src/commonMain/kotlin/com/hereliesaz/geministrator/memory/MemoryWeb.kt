package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.FormedSequence
import com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition

/*
 * The whole memory layer as one web of linked notes, the way Obsidian reads a folder of markdown (docs/Memory-Web.md).
 *
 * These are the web's types; Rust builds it (aive-memory `web`, across the boundary in NativeAssociation.kt): what the layer holds in, a
 * [WebGraph] out, read only. The mind map, the notes view and the Obsidian export all read this one model, so they cannot disagree about what
 * a memory is called or what it links to. Everything the layer keeps is in it: the contexts, keywords and tags, phrases, summaries (and the
 * summary trees and pair summaries under them), categories, generalizations and what they were condensed from, the contrasts and
 * deliberations, the episodes and sections everything came from, the keeper's own memories, the habits and sequences the keeper's swarms
 * formed, and the procedures. Nothing here writes to the bank; a keeper's own memory goes in through
 * [MemoryLayerController.bankKeeperMemory] like every other memory.
 */

/** What a node is, coarsely: the Memory Web colours by this, so each family of the layer reads at a glance. */
enum class WebGroup {
    /** Episodes and their sections: where memories came from. */
    Source,

    /** A retained context. */
    Context,

    /** Keywords: noun and verb tags. */
    Tag,

    Phrase,

    /** Summaries, with the summary tree's outlines and the pair summaries on links. */
    Summary,

    /** Category and subject tags. */
    Category,

    /** A memory condensed from others (a generalization, a compression). */
    Generalization,

    /** Frames, variants and deliberations: where memories disagree, and what was concluded. */
    Contrast,

    /** Something the keeper wrote in the Memory Web. */
    Keeper,

    /** Habits and sequences. */
    Habit,

    Procedure,
}

/** One thing in the web. [size] is its weight in the layer (0..1 and above): salience, recalls, uses. */
data class WebNode(
    val id: String,
    val group: WebGroup,
    /** The specific kind within the group ("NounTag", "Episode", "Habit"...). */
    val kind: String,
    /** Unique within the web, safe as a file name and as a `[[link]]`. */
    val title: String,
    val text: String,
    val size: Float,
    val createdAtEpochMillis: Long,
    /** Where it came from, one line each. */
    val sources: List<String>,
)

/** A connection; [weight] (0..1) is how strong it is. */
data class WebEdge(
    val from: String,
    val to: String,
    val relation: String,
    val weight: Float,
    /** What the two memories say together (the link's pair summary), when it has one. */
    val summary: String? = null,
)

data class WebGraph(val nodes: List<WebNode>, val edges: List<WebEdge>)

/** One link as a note shows it: the other note, how it relates, how strongly. */
data class WebLink(val target: String, val title: String, val relation: String, val weight: Float, val summary: String? = null)

/** A node as a note: its words, and what it links to and what links to it. */
data class WebNote(val node: WebNode, val outgoing: List<WebLink>, val backlinks: List<WebLink>)

/** Everything the hive reads of the web's source: the lineage's merged [snapshot] (its episodes and queue) and the layer's other parts, where a bank has them. */
data class MemoryWebSource(
    val snapshot: MemorySnapshot,
    val habits: List<FormedHabit> = emptyList(),
    val sequences: List<FormedSequence> = emptyList(),
    val procedures: List<ProcedureDefinition> = emptyList(),
)
