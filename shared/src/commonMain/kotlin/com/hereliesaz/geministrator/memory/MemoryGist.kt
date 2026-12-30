package com.hereliesaz.geministrator.memory

/*
 * How recall is rendered when it is injected into an agent's chat: as gist. A short summary line, the
 * time range and lineage, and under it the memories that diverge from it; never a note about them, a score or a node id. Storage is unchanged: this only loosens what is shown.
 */

/** Characters of a gist line; the detail level of the depth ladder may show [DETAIL_GIST_CHARS]. */
internal const val GIST_CHARS = 240
internal const val DETAIL_GIST_CHARS = 400

/** The most characters of one recalled memory shown at the deepest level, however large and important it is (a block is cut at [MAX_RECALL_CHARS] besides). */
internal const val DETAIL_RECALL_CEILING_CHARS = 1_500

/**
 * How many characters of [node] to show, and so to save again with the session, at [depth]. The shallower levels keep the gist line. At
 * the deepest level it follows the memory's size and importance: its current text cut to `size × importance` (importance is its weight,
 * `confidence × (1 − (1 − salience)(1 − strength))`, the measure a fold keeps sentences by), never below the detail gist line, never above
 * the text or [DETAIL_RECALL_CEILING_CHARS]. A memory saved in great detail and weighty therefore shows much of it; a thin or slight one shows its gist.
 * [strength] is the memory's associative strength ([associativeStrength] of its links).
 */
internal fun recallChars(node: MemoryNode, depth: MemoryDepth, strength: Double = 0.0): Int {
    if (depth != MemoryDepth.Detail) return GIST_CHARS
    val size = node.text.length
    val weight = memoryContributorWeight(node.salience.toDouble(), node.confidence.toDouble(), strength)
    val wanted = (size * weight).toInt()
    return minOf(size, DETAIL_RECALL_CEILING_CHARS, maxOf(DETAIL_GIST_CHARS, wanted))
}

/**
 * How strongly [id] is associated: the associative links ([isAssociativeEvidence]) of [edges] that start or end at it, accumulated
 * with diminishing returns ([accumulateAssociationEvidence]), the same strength a fold weighs a contributor by.
 */
internal fun associativeStrength(id: MemoryNodeId, edges: List<MemoryEdge>): Double =
    accumulateAssociationEvidence(edges.filter { it.relation.isAssociativeEvidence() && (it.from == id || it.to == id) }).toDouble()

/** [text] on one line, cut at a word boundary to at most [maxChars] (plus an ellipsis when cut). */
internal fun gistOf(text: String, maxChars: Int = GIST_CHARS): String {
    val flat = text.trim().replace(GIST_WHITESPACE, " ")
    if (flat.length <= maxChars) return flat
    val head = flat.substring(0, maxChars)
    val cut = if (flat[maxChars] == ' ' || !head.contains(' ')) head else head.substring(0, head.lastIndexOf(' '))
    return cut.trimEnd() + "…"
}

/** The lines under a gist, in the memories' own words: what diverges from the hit. */
internal fun MemoryRecallHit.gistNotes(): String =
    conflicts.joinToString("") { "\n  " + gistOf(it.text) }

/** The label of the first-prompt block that carries [MEMORY_PROTOCOL] in a prompt context. */
internal const val MEMORY_PROTOCOL_PROMPT_LABEL: String = "Memory protocol"

/** The label of the prompt block that holds what an agent called up and its provider could not take mid-session. */
internal const val RECALLED_ON_REQUEST_LABEL: String = "Recalled on request"

/** Characters of recalled text in one prompt block. */
internal const val MAX_RECALL_CHARS = 6_000

/** More memories than [MAX_RECALL_CHARS] can hold however short they are, so asking a bank for this many leaves nothing out of a prompt that could have been in it. */
internal val MOST_RECALL_LINES: Int =
    MAX_RECALL_CHARS / (MemoryNodeKind.entries.minOf { it.name.length } + ": ".length + 1 + RECALL_SEPARATOR.length)

/** Between two recalled memories of one block. */
internal const val RECALL_SEPARATOR = "\n\n"

/**
 * A hint, not a requirement: recall runs on what an agent thinks and writes anyway (cue
 * clouds, echoes, doubled words). This only tells it what the marked lines are, once.
 */
internal val MEMORY_PROTOCOL = "Lines starting $MEMORY_MESSAGE_MARKER are your memory. It arrives by itself as you think and write, " +
    "and goes deeper the longer you stay on a topic. " +
    "A line of just ${MemoryRemindMeCommand.COMMAND} sends this session so far to memory."

/** One recall hit as a line of the `Relevant memory` and `Memory timeline` blocks (source, kind, gist, notes). */
internal fun MemoryRecallHit.recallLine(): String = "${sourceLabel()}${node.kind.name}: ${gistOf(node.text)}${gistNotes()}"

/**
 * The hits a prompt has room for, in the order given: each whole, until the next would pass [MAX_RECALL_CHARS]. There is no count.
 * The first is always kept; alone and longer than the room, it is cut by [relevantMemoryText].
 */
internal fun List<MemoryRecallHit>.fittingRecallRoom(): List<MemoryRecallHit> {
    var used = 0
    val kept = indexOfFirst { hit ->
        used += hit.recallLine().length + RECALL_SEPARATOR.length
        used - RECALL_SEPARATOR.length > MAX_RECALL_CHARS
    }
    return if (kept < 0) this else take(maxOf(1, kept))
}

/** The `Relevant memory` block text for [hits] in the order given: something of every one of them. */
internal fun relevantMemoryText(hits: List<MemoryRecallHit>): String =
    hits.map { it.recallLine() }.joinInShares(MAX_RECALL_CHARS)

/** The cue cloud: the marker and #tags, then key phrases as "- " lines. */
internal fun cueCloudText(cues: List<String>, phrases: List<String>): String {
    val tags = "$MEMORY_MESSAGE_MARKER " + cues.joinToString(" ") { MemoryCueWatcher.hashtag(it) }
    return if (phrases.isEmpty()) tags else tags + phrases.joinToString("") { "\n- $it" }
}

/** Compiled once: these are called for every memory and every word of a large bank, and a regex built per call was most of the time. */
private val GIST_WHITESPACE = Regex("\\s+")
