package com.hereliesaz.geministrator.memory

/**
 * Agent-facing memory surface. Agents bank experience and query this service; they do not read
 * persistence directly.
 *
 * GRIP means Global Regular IMpression Print: Aive's memory-specific direct-recall operation.
 * Normal associative recall is cue-first. An agent that already carries semantic tags in its CoTR
 * can pass those tags directly to [grip] and request a deeper resolution only when the tags
 * themselves are not enough to recollect what it needs. Semantic cue tags include noun/entity,
 * verb/action, and category/subject tags.
 */
interface MemoryTool {
    /**
     * Deliberately bank a note, small plan, checkpoint, procedure, resource, or other context now.
     * The deposit enters the same clerical pipeline as lifecycle banking but jumps to next in line
     * for consolidation. Once consolidated, it has no special reminder retrieval semantics.
     */
    suspend fun bank(request: MemoryBankRequest): MemoryQueueEntry

    /** Free-text GRIP. Defaults to tag-level cues. */
    suspend fun grip(query: MemoryQuery): MemoryRecallBundle

    /** Tag-addressed GRIP for semantic tags already present in an agent's CoTR. */
    suspend fun grip(query: MemoryTagQuery): MemoryRecallBundle

    /**
     * How many active memories contain [term], out of how many. Recall triggers use it to keep words
     * that appear everywhere ("build", "test") from firing on their own.
     */
    suspend fun termFrequency(term: String): MemoryTermFrequency = MemoryTermFrequency(0, 0)

    /** Explicitly descend or ascend from a known memory node when tag cues are insufficient. */
    suspend fun expand(
        nodeId: MemoryNodeId,
        resolution: MemoryResolution,
        maxResults: Int = 12,
        includeConflicts: Boolean = true,
    ): List<MemoryRecallHit>
}

/** [memories] of [total] active memories contain a term. */
data class MemoryTermFrequency(val memories: Int, val total: Int)

/** Below this cosine similarity a memory is not offered as a meaning match. */
internal const val SEMANTIC_MIN_SIMILARITY = 0.45f

/** Above this many active memories the semantic index is HNSW rather than exact. */
internal const val HNSW_THRESHOLD = 5_000

/** Edge metadata naming the shared feature whose members the edge links (read as a hub). */
internal const val EDGE_GROUP = "group"

internal fun MemoryTagQuery.asMemoryQuery(): MemoryQuery = MemoryQuery(
    text = tags.joinToString(" "),
    resolution = resolution,
    maxResults = maxResults,
    includeConflicts = includeConflicts,
    projectId = scope.projectId,
    workflowRunId = scope.workflowRunId,
    workflowDefinitionId = scope.workflowDefinitionId,
    taskRunId = scope.taskRunId,
    taskDefinitionId = scope.taskDefinitionId,
    roleId = scope.roleId,
    validAtEpochMillis = validAtEpochMillis,
)

/** Bookkeeping metadata whose values are ids, provenance or scores, not content. */
private val UNINDEXED_METADATA = setOf(
    "microAgentRole", "semanticSource", "salienceFeatures", TAG_KEY, TAG_SENSE, TAG_IMPLIED_BY, TAG_OBJECTS,
    TAG_ALIASES, TAG_KEYWORDS, "sourceEpisodeIds", "sourceSectionIds", "representative", "appendedFrom", "salience",
    "confidence", "collapsedRepeatedLines", "nearDuplicatesDropped", "summaryMethod", "taxonomy",
)

/** The words a memory is found by: its text, its tag aliases and its indexed metadata. */
internal fun memoryIndexTerms(node: MemoryNode): Set<String> =
    node.text.memoryTermCounts().keys +
        node.metadata[TAG_ALIASES].orEmpty().memoryTermCounts().keys +
        node.metadata.filterKeys { it !in UNINDEXED_METADATA }.values.joinToString(" ").memoryTermCounts().keys +
        // A tag is also found by its stored keywords (the lexicon's related words), as the keyword index finds it.
        MemoryTagKeywords.decode(node.metadata[TAG_KEYWORDS]).joinToString(" ") { it.first }.memoryTermCounts().keys

/** The words of a query, as an index of [memoryIndexTerms] holds them. */
internal fun memoryQueryTerms(text: String): Set<String> = text.memoryTermCounts().keys


private fun String.memoryTermCounts(): Map<String, Int> {
    val counts = HashMap<String, Int>()
    val token = StringBuilder()
    fun flush() {
        if (token.length > 1) counts[token.toString()] = (counts[token.toString()] ?: 0) + 1
        token.clear()
    }
    lowercase().forEach { char -> if (char.isLetterOrDigit() || char == '_' || char == '-') token.append(char) else flush() }
    flush()
    return counts
}

private const val MAX_OUTLINE_DEPTH = 64

/** The summary-tree levels above [node] (root first), as recall shows them under a hit: from the leaf paragraph of its first source section up to the root, the leaf excluded; or just its episode's root. */
internal fun MemorySnapshot.outlineAbove(node: MemoryNode): List<MemoryNode> {
    val byId = nodes.associateBy(MemoryNode::id)
    val leafBySection = nodes.filter { it.kind == MemoryNodeKind.Outline && it.metadata[OUTLINE_LEAF] == "true" }
        .sortedBy { it.id.value }
        .flatMap { leaf -> leaf.sourceSectionIds.map { it to leaf } }
        .distinctBy { it.first }
        .toMap()
    val outlineParent = HashMap<MemoryNodeId, MemoryNodeId>()
    for (edge in edges) if (edge.relation == MemoryRelationKind.Outlines) outlineParent[edge.to] = edge.from
    val leaf = node.sourceSectionIds.firstNotNullOfOrNull { leafBySection[it] }
    if (leaf != null) {
        val path = mutableListOf<MemoryNode>()
        var at = outlineParent[leaf.id]
        while (at != null && path.size < MAX_OUTLINE_DEPTH) {
            byId[at]?.let(path::add)
            at = outlineParent[at]
        }
        return path.reversed()
    }
    val root = node.sourceEpisodeIds.singleOrNull()?.let { byId[MemorySummaryTree.rootId(it)] } ?: return emptyList()
    return if (root.metadata[OUTLINE_LEAF] == "true") emptyList() else listOf(root)
}
