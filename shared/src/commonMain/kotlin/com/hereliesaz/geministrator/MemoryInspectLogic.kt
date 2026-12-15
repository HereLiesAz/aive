package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryInspection
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryOutlineRow
import com.hereliesaz.geministrator.memory.MemoryPairRow
import com.hereliesaz.geministrator.memory.MemorySnapshot
import com.hereliesaz.geministrator.memory.MemorySummaryMetricsView

/*
 * Pure pieces of the inspection section of Settings > Memory (SettingsMemoryInspect.kt): one memory's history, links and the summary
 * levels of its session, and what the summarizer cost.
 */

/** Everything the section shows about one memory. */
internal data class MemoryInspected(
    val node: MemoryNode,
    /** Earlier wordings, oldest first, as the controller reads them from the lineage. */
    val history: List<MemoryNode>,
    val links: List<MemoryPairRow>,
    /** The summary-tree levels above the memory, root first. */
    val levels: List<MemoryNode>,
    /** The whole summary tree of the memory's first session, depth-first; empty when it has none. */
    val outline: List<MemoryOutlineRow>,
)

/** Memories to pick from, newest first. */
internal fun inspectableMemories(snapshot: MemorySnapshot, limit: Int = 24): List<MemoryNode> = MemoryInspection.inspectable(snapshot, limit)

/** [node] read against [snapshot], with [history] the controller returned for it. */
internal fun inspect(snapshot: MemorySnapshot, node: MemoryNode, history: List<MemoryNode>): MemoryInspected {
    val episode = node.sourceEpisodeIds.firstOrNull()
    return MemoryInspected(
        node = node,
        history = history.filter { it.id != node.id },
        links = MemoryInspection.pairs(snapshot, node.id),
        levels = MemoryInspection.outlineAbove(snapshot, node),
        outline = if (episode == null) emptyList() else MemoryInspection.outline(snapshot, episode),
    )
}

/** The memory with [id] in [snapshot], if it is still there. */
internal fun findMemory(snapshot: MemorySnapshot, id: MemoryNodeId): MemoryNode? = snapshot.nodes.firstOrNull { it.id == id }

/** The first line of a memory's text, cut to [max] characters, for lists. */
internal fun memoryTitle(node: MemoryNode, max: Int = 80): String {
    val line = node.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    return if (line.length > max) line.take(max - 1) + "…" else line
}

/** Whether the summarizer has done anything yet worth showing. */
internal fun hasSummaryCost(metrics: MemorySummaryMetricsView): Boolean =
    metrics.modelCalls > 0 || metrics.embeddingCalls > 0 || metrics.summaries > 0 || metrics.pairSummaries > 0 || metrics.treeNodes > 0

/** Whole seconds of summarizing time, rounded down. */
internal fun summarySeconds(metrics: MemorySummaryMetricsView): Long = (metrics.millis / 1000L).coerceAtLeast(0L)
