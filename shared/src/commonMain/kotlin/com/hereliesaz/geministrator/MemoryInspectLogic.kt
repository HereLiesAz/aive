package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryEpisode
import com.hereliesaz.geministrator.memory.MemoryInspection
import com.hereliesaz.geministrator.memory.MemoryLinkRow
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryOutlineRow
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
    val links: List<MemoryLinkRow>,
    /** The summary-tree levels above the memory, root first. */
    val levels: List<MemoryNode>,
    /** The whole summary tree of the memory's first session, depth-first; empty when it has none. */
    val outline: List<MemoryOutlineRow>,
    /** The other sessions remembered around the same time, oldest first, each by the first line of what it was asked. */
    val around: List<String>,
)

/** [node] read against [snapshot] ([MemoryInspection.around] it), with the [history] and the [sessions] around the same time the controller returned for it. */
internal fun inspect(snapshot: MemorySnapshot, node: MemoryNode, history: List<MemoryNode>, sessions: List<MemoryEpisode>): MemoryInspected {
    val episode = node.sourceEpisodeIds.firstOrNull()
    return MemoryInspected(
        node = node,
        history = history.filter { it.id != node.id },
        links = MemoryInspection.links(snapshot, node.id),
        levels = MemoryInspection.outlineAbove(snapshot, node),
        outline = if (episode == null) emptyList() else MemoryInspection.outline(snapshot, episode),
        around = sessions.map { firstLine(it.userPrompt.ifBlank { it.sourceSessionId }) },
    )
}

/** The first line of a memory's text, cut to [max] characters, for lists. */
internal fun memoryTitle(node: MemoryNode, max: Int = 80): String = firstLine(node.text, max)

private fun firstLine(text: String, max: Int = 80): String {
    val line = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    return if (line.length > max) line.take(max - 1) + "…" else line
}

/** Whether the summarizer has done anything yet worth showing. */
internal fun hasSummaryCost(metrics: MemorySummaryMetricsView): Boolean =
    metrics.embeddingCalls > 0 || metrics.summaries > 0 || metrics.treeNodes > 0

/** Whole seconds of summarizing time, rounded down. */
internal fun summarySeconds(metrics: MemorySummaryMetricsView): Long = (metrics.millis / 1000L).coerceAtLeast(0L)
