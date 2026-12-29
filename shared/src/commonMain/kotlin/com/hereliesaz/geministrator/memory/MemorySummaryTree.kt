package com.hereliesaz.geministrator.memory

import kotlin.math.sqrt
import kotlin.time.TimeSource

/**
 * The top-down summary tree of one banked episode.
 *
 * The units are the episode's paragraphs: the Sectioner's sections in order, each split into its
 * paragraph-level typed blocks (MemorySectioning.kt). The root summarizes the whole episode; a range
 * of units is split at its largest natural boundaries and each part is summarized and split again,
 * down to leaves of one paragraph (one claim or action), which keep the paragraph verbatim.
 *
 * Boundaries, largest first (the first level that has a boundary inside the range is used):
 *  1. task phases: a change of source part (the session part a section's chunks came from);
 *  2. section groups: section boundaries where the topic shifts — the similarity between the
 *     adjacent sections drops below mean − sd/2 of the range's boundary similarities — or, when no
 *     boundary stands out, every section boundary;
 *  3. paragraphs within one section, by the same topic-shift rule.
 * Similarity is the cosine of the units' embeddings (the on-device MiniLM embedder) averaged per
 * side, or of TF-IDF vectors when no embedder is available. Every split yields at least two parts,
 * so the recursion ends.
 *
 * Every node is an [MemoryNodeKind.Outline] memory node with `Outlines` edges parent → child, its
 * level (root 0), path, cues (top TF-IDF terms) and `Indexes` edges from the episode's existing noun
 * and verb tags it mentions; the producing-workflow tag is stamped by the lineage store as on every
 * memory. An interior node is a summary of its children under the existing size rules: its children
 * are the contributors of a combined rewrite (MemoryRewrite.kt), so its limit is
 * `memoryRewriteLimit(children)` and it records the folded original size and life position. No
 * tighter budget is imposed toward the root; the combining rule alone makes upper levels shorter
 * and further along the curve. Built once, before the episode's memories are consolidated.
 */
internal object MemorySummaryTree {
    fun rootId(episodeId: MemoryEpisodeId) = MemoryNodeId("outline:${episodeId.value}:0")

    private data class Para(val text: String, val section: MemorySectionId?, val part: String, val heading: Boolean)

    private class Built(val node: MemoryNode, val state: MemorySizeState)

    suspend fun mutationFor(snapshot: MemorySnapshot, episodeId: MemoryEpisodeId, nowEpochMillis: Long, chain: MemorySummarizerChain): MemoryStoreMutation {
        val rootId = rootId(episodeId)
        if (snapshot.nodes.any { it.id == rootId }) return MemoryStoreMutation()
        val episode = snapshot.episodes.firstOrNull { it.id == episodeId } ?: return MemoryStoreMutation()
        val units = unitsOf(snapshot, episode)
        if (units.isEmpty()) return MemoryStoreMutation()
        val mark = TimeSource.Monotonic.markNow()
        val embedBefore = chain.metrics.embeddingCalls

        val texts = units.map(Para::text)
        val idf = MemorySalienceFeatures.idf(texts)
        val promptTerms = MemorySalienceFeatures.terms(episode.userPrompt).toSet()
        val salience = units.mapIndexed { i, unit ->
            MemorySalienceFeatures.score(unit.text, null, promptTerms, idf, duplicates = 0, position = if (units.size > 1) i.toFloat() / (units.size - 1) else 0f).score.toDouble()
        }
        val dense = chain.embeddings(texts)?.map { v -> v.withIndex().associate { (d, x) -> d.toString() to x.toDouble() } }
        val vectors = dense ?: memoryTfIdf(texts)
        val tags = snapshot.nodes.filter { episodeId in it.sourceEpisodeIds && (it.kind == MemoryNodeKind.NounTag || it.kind == MemoryNodeKind.VerbTag) }

        val nodes = mutableListOf<MemoryNode>()
        val edges = mutableListOf<MemoryEdge>()

        fun cues(text: String): String = MemorySalienceFeatures.terms(text).groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value * (idf[it.key] ?: 0.0) }.thenBy { it.key })
            .take(CUES_PER_NODE).joinToString(",") { it.key }

        suspend fun build(range: IntRange, path: String, level: Int): Built {
            val id = MemoryNodeId("outline:${episodeId.value}:$path")
            val sections = range.mapNotNullTo(linkedSetOf()) { units[it].section }
            val base = mapOf(
                OUTLINE_EPISODE to episodeId.value,
                OUTLINE_LEVEL to level.toString(),
                OUTLINE_PATH to path,
                OUTLINE_CUES to cues(range.joinToString(" ") { units[it].text }),
            )
            if (range.first == range.last) {
                val text = units[range.first].text
                val node = MemoryNode(
                    id = id, kind = MemoryNodeKind.Outline, text = text, sourceEpisodeIds = setOf(episodeId), sourceSectionIds = sections,
                    salience = salience[range.first].toFloat(), createdAtEpochMillis = nowEpochMillis,
                    metadata = base + mapOf(OUTLINE_LEAF to "true", MEMORY_ORIGINAL_SIZE to text.length.toString(), MEMORY_REWRITE_PASS to "0.0"),
                )
                nodes += node
                return Built(node, MemorySizeState(text.length, text.length, 0.0, memoryContributorWeight(node.salience.toDouble(), 1.0, 0.0)))
            }
            val parts = segment(range, units, vectors)
            val children = parts.mapIndexed { i, part -> build(part, "$path.$i", level + 1) }
            val states = children.map(Built::state)
            val limit = memoryRewriteLimit(states)
            val (original, pass) = memoryRewriteState(states)
            val titleTerms = range.filter { units[it].heading }.flatMapTo(hashSetOf()) { MemorySalienceFeatures.terms(units[it].text.lineSequence().first()) }
            val summary = chain.summarize(
                MemorySummaryRequest(
                    paragraphs = range.map { units[it].text },
                    limit = limit,
                    salience = range.map { salience[it] },
                    titleTerms = titleTerms,
                ),
            )
            val nodeSalience = MemorySalienceFeatures.score(summary.text, null, promptTerms, idf, duplicates = 0).score
            val node = MemoryNode(
                id = id, kind = MemoryNodeKind.Outline, text = summary.text, sourceEpisodeIds = setOf(episodeId), sourceSectionIds = sections,
                salience = nodeSalience, createdAtEpochMillis = nowEpochMillis,
                metadata = base + mapOf(
                    OUTLINE_CHILDREN to children.size.toString(),
                    SUMMARIZER to summary.engine,
                    SUMMARY_MILLIS to summary.millis.toString(),
                    MEMORY_ORIGINAL_SIZE to original.toString(),
                    MEMORY_REWRITE_PASS to pass.toString(),
                ) + (if (summary.lastResort) mapOf(SUMMARY_LAST_RESORT to "true") else emptyMap()),
            )
            nodes += node
            children.forEach { child ->
                edges += MemoryEdge(
                    MemoryEdgeId("outlines:${id.value}|${child.node.id.value}"), id, child.node.id, MemoryRelationKind.Outlines,
                    createdAtEpochMillis = nowEpochMillis,
                )
            }
            return Built(node, MemorySizeState(summary.text.length, original, pass, memoryContributorWeight(nodeSalience.toDouble(), 1.0, 0.0)))
        }

        build(units.indices, "0", 0)
        // Cues at every level: the episode's existing noun/verb tags each node mentions.
        nodes.forEach { node ->
            val lower = node.text.lowercase()
            tags.filter { tag -> tag.text.isNotBlank() && Regex("\\b${Regex.escape(tag.text.lowercase())}\\b").containsMatchIn(lower) }.forEach { tag ->
                edges += MemoryEdge(
                    MemoryEdgeId("outline-cue:${tag.id.value}|${node.id.value}"), tag.id, node.id, MemoryRelationKind.Indexes,
                    createdAtEpochMillis = nowEpochMillis, metadata = mapOf("basis" to "outline-cue", "deterministic" to "true"),
                )
            }
        }
        chain.metrics.treeNodes += nodes.size
        val cost = mapOf(
            TREE_NODES to nodes.size.toString(),
            TREE_EMBEDDING_CALLS to (chain.metrics.embeddingCalls - embedBefore).toString(),
            TREE_MILLIS to mark.elapsedNow().inWholeMilliseconds.toString(),
        )
        val withCost = nodes.map { if (it.id == rootId) it.copy(metadata = it.metadata + cost) else it }
        return MemoryStoreMutation(nodesToAdd = withCost, edgesToAdd = edges)
    }

    /** The episode's paragraphs in order: each section's paragraph-level blocks (chunks when unsectioned). */
    private fun unitsOf(snapshot: MemorySnapshot, episode: MemoryEpisode): List<Para> {
        val sections = snapshot.sections.filter { it.episodeId == episode.id }.sortedBy(MemorySection::ordinal)
        if (sections.isNotEmpty()) {
            return sections.flatMap { section ->
                val part = section.sourceChunkIds.minOfOrNull { partOf(it.value) } ?: ""
                blocks(section.text).map { (text, heading) -> Para(text, section.id, part, heading) }
            }
        }
        return episode.chunks.sortedBy(MemorySourceChunk::ordinal).flatMap { chunk ->
            blocks(chunk.text).map { (text, heading) -> Para(text, null, partOf(chunk.id.value), heading) }
        }
    }

    private fun blocks(text: String): List<Pair<String, Boolean>> =
        text.typedBlocks().map { it.text.trim() to (it.type == MemoryBlockType.Heading || it.text.trimStart().startsWith("#")) }
            .filter { it.first.isNotBlank() }
            .ifEmpty { listOfNotNull(text.trim().takeIf(String::isNotBlank)?.let { it to false }) }

    /** `<episode>:chunk:<part>:<piece>` → the zero-padded part, so parts order as numbers. */
    private fun partOf(chunkId: String): String =
        chunkId.substringAfter(":chunk:", "").substringBefore(':').padStart(6, '0')

    /** Splits [range] (two or more units) at its largest natural boundaries. */
    private fun segment(range: IntRange, units: List<Para>, vectors: List<Map<String, Double>>): List<IntRange> {
        val inner = (range.first + 1)..range.last
        val phases = inner.filter { units[it].part != units[it - 1].part }
        if (phases.isNotEmpty()) return cut(range, phases)
        val sectionStarts = inner.filter { units[it].section != units[it - 1].section }
        if (sectionStarts.isNotEmpty()) {
            val groups = cut(range, sectionStarts)
            return cut(range, topicShifts(groups, vectors).ifEmpty { sectionStarts })
        }
        val singles = range.map { it..it }
        return cut(range, topicShifts(singles, vectors).ifEmpty { inner.toList() })
    }

    /**
     * Boundaries between consecutive [groups] where the similarity of the two sides (mean vectors)
     * drops below mean − sd/2 of all the boundaries' similarities. Empty when none stands out.
     */
    private fun topicShifts(groups: List<IntRange>, vectors: List<Map<String, Double>>): List<Int> {
        if (groups.size < 3) return emptyList()
        val sims = (1 until groups.size).map { k -> sparseCosine(mean(groups[k - 1], vectors), mean(groups[k], vectors)) }
        val m = sims.average()
        val sd = sqrt(sims.sumOf { (it - m) * (it - m) } / sims.size)
        if (sd == 0.0) return emptyList()
        return (1 until groups.size).filter { k -> sims[k - 1] < m - sd / 2 }.map { groups[it].first }
    }

    private fun mean(range: IntRange, vectors: List<Map<String, Double>>): Map<String, Double> {
        val sum = HashMap<String, Double>()
        range.forEach { i -> vectors[i].forEach { (k, v) -> sum[k] = (sum[k] ?: 0.0) + v / (range.last - range.first + 1) } }
        return sum
    }

    private fun cut(range: IntRange, starts: List<Int>): List<IntRange> {
        val bounds = (listOf(range.first) + starts.filter { it > range.first && it <= range.last }.distinct().sorted() + (range.last + 1))
        return bounds.zipWithNext { a, b -> a until b }
    }
}

/** Summary-tree nodes' cue terms (top TF-IDF terms of the node's span). */
private const val CUES_PER_NODE = 6

const val OUTLINE_EPISODE: String = "outlineEpisode"
const val OUTLINE_LEVEL: String = "outlineLevel"
const val OUTLINE_PATH: String = "outlinePath"
const val OUTLINE_LEAF: String = "outlineLeaf"
const val OUTLINE_CHILDREN: String = "outlineChildren"
const val OUTLINE_CUES: String = "cues"
const val SUMMARIZER: String = "summarizer"
const val SUMMARY_MILLIS: String = "summaryMillis"
const val SUMMARY_LAST_RESORT: String = "summaryLastResort"
const val TREE_NODES: String = "treeNodes"
const val TREE_EMBEDDING_CALLS: String = "treeEmbeddingCalls"
const val TREE_MILLIS: String = "treeMillis"

