package com.hereliesaz.geministrator.memory

import kotlinx.serialization.Serializable

@Serializable
data class MemoryEpisodeId(val value: String)

@Serializable
data class MemoryChunkId(val value: String)

@Serializable
data class MemorySectionId(val value: String)

@Serializable
data class MemoryNodeId(val value: String)

@Serializable
data class MemoryEdgeId(val value: String)

@Serializable
data class MemoryQueueId(val value: String)

@Serializable
enum class MemorySourceKind {
    UserPrompt,
    Objective,
    /** An agent's deliberation about a divergence, as an older release recorded it (read only; nothing writes one now). */
    Deliberation,
    Role,
    PromptContext,
    Plan,
    Message,
    AgentNote,
    Artifact,
    /**
     * Something an agent did that the app saw whole (an MCP tool call), as the canonical text of [ActionFrameText]. Only a chunk of
     * this kind is an action frame: the same words typed as a message are a message ([ActionFrameText.of]).
     */
    Action,
    Failure,
    Other,
}

@Serializable
data class MemorySourceChunk(
    val id: MemoryChunkId,
    val episodeId: MemoryEpisodeId,
    val ordinal: Int,
    val kind: MemorySourceKind,
    val label: String,
    val text: String,
    /** Ids of the memories this chunk recalls, when it is a recollection (see [MemorySessionPart.recalled]); empty for anything else. */
    val recalled: List<String> = emptyList(),
)

@Serializable
data class MemoryEpisode(
    val id: MemoryEpisodeId,
    val sourceSessionId: String,
    val projectId: String? = null,
    val workflowRunId: String? = null,
    val workflowDefinitionId: String? = null,
    val taskRunId: String? = null,
    val taskDefinitionId: String? = null,
    val roleId: String? = null,
    val userPrompt: String,
    val chunks: List<MemorySourceChunk>,
    val createdAtEpochMillis: Long,
    /**
     * When what this episode records happened, if its source carries a time (an artifact's or event's
     * own time, a commit time); null otherwise. Valid time of the memories extracted from it
     * ([MemoryValidTime]); [createdAtEpochMillis] stays the ingest time.
     */
    val occurredAtEpochMillis: Long? = null,
)

@Serializable
data class MemorySection(
    val id: MemorySectionId,
    val episodeId: MemoryEpisodeId,
    val sourceChunkIds: Set<MemoryChunkId>,
    val ordinal: Int,
    val text: String,
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * The semantic ladder intentionally keeps noun and verb indexes distinct. Category nodes serve as
 * broader category/subject tags. Memory can be traversed in either direction:
 * Context <-> noun/verb tags <-> phrases <-> summaries <-> category/subject tags.
 */
@Serializable
enum class MemoryNodeKind {
    Context,
    NounTag,
    VerbTag,
    Phrase,
    Summary,
    Category,

    /**
     * Variant register: one frame (what a set of contrasting memories is about). Written only by the
     * engine's deterministic contrast step; never a recall result, never consolidated.
     */
    Frame,

    /**
     * Variant register: one filler encountered for a frame. Add-only; its occurrences are the
     * [MemoryRelationKind.Attests] edges into it. No variant is ranked as correct.
     */
    Variant,

    /**
     * An agent's conscious conclusion about a divergence, citing the memories and evidence it
     * considered ([MemoryRelationKind.Deliberates]). Written only through [MemoryTool.deliberate];
     * never consolidated.
     */
    Deliberation,

    /**
     * One node of a banked episode's top-down summary tree ([MemorySummaryTree]): the root summarizes
     * the whole episode, an interior node one segment, a leaf one paragraph verbatim. Engine-owned;
     * never a ranked recall result, never consolidated; recall shows a hit's tree levels with it.
     */
    Outline,

    /**
     * Read from older banks; nothing makes one. It was the summary of two linked memories.
     */
    PairSummary,
    ;

    /** The six kinds the clerk pipeline produces; the others are engine-owned records. */
    val isClerkMemory: Boolean get() = this in CLERK_MEMORY_KINDS

    companion object {
        val CLERK_MEMORY_KINDS: Set<MemoryNodeKind> = setOf(Context, NounTag, VerbTag, Phrase, Summary, Category)
    }
}

@Serializable
data class MemoryNode(
    val id: MemoryNodeId,
    val kind: MemoryNodeKind,
    val text: String,
    val sourceEpisodeIds: Set<MemoryEpisodeId> = emptySet(),
    val sourceSectionIds: Set<MemorySectionId> = emptySet(),
    val salience: Float = 0.5f,
    val confidence: Float = 1f,
    /** Ingest time: when the memory layer recorded this node. */
    val createdAtEpochMillis: Long,
    val metadata: Map<String, String> = emptyMap(),
    /**
     * Valid time: when the fact became true. The source's own time when extraction had one, else the
     * ingest time; stored rows without it read as [createdAtEpochMillis]. See [MemoryValidTime].
     */
    val validFromEpochMillis: Long = createdAtEpochMillis,
) {
    init {
        require(text.isNotBlank()) { "Memory node text must not be blank" }
        require(salience in 0f..1f) { "Memory node salience must be normalized" }
        require(confidence in 0f..1f) { "Memory node confidence must be normalized" }
    }
}

@Serializable
enum class MemoryRelationKind {
    /** Tag -> memory: how a clerk says the memory holds the tag. The bank keeps it in the tag's list ([MemoryTagged]), not as a link. */
    Indexes,

    /** Read from older banks; nothing makes one. A phrase holds its tags as any memory does. */
    Composes,

    /** Summary -> the contexts it is made of. */
    Summarizes,

    /** Category/subject tag -> summaries. */
    Categorizes,

    /** Read from older banks; nothing makes one. */
    SimilarTo,

    /** Two memories the keeper joined by a bridge card. What a memory is about is in its tags, and only tags are linked to each other. */
    AssociatedWith,

    /** A memory consolidation made -> each memory whose text it was made from. They stay as they are. */
    ConsolidatedFrom,

    /**
     * Divergence marker: two memories share a frame and differ in filler (a contrast). Structural and
     * advisory: it says the memories differ, never which is right. Recall
     * returns marked partners together. Written only by the deterministic contrast step.
     */
    Diverges,

    /** Variant register: a memory node -> the variant (filler) it attests. Metadata carries age and context. */
    Attests,

    /** Variant register: variant -> its frame. */
    VariantOf,

    /** Deliberation -> each memory (or other deliberation) it cites. */
    Deliberates,

    /**
     * Read from older banks; nothing makes one. A recollection (`MemorySourceChunk.recalled`) says what was recalled.
     */
    Recalled,

    /** Summary tree: parent -> child ([MemoryNodeKind.Outline]). Engine-owned; not ranking evidence. */
    Outlines,
}

/** Relations a model-backed clerk may write; the others are the engine's. */
val MODEL_WRITABLE_RELATIONS: Set<MemoryRelationKind> = setOf(
    MemoryRelationKind.Indexes,
    MemoryRelationKind.Summarizes,
    MemoryRelationKind.Categorizes,
)

@Serializable
data class MemoryEdge(
    val id: MemoryEdgeId,
    val from: MemoryNodeId,
    val to: MemoryNodeId,
    val relation: MemoryRelationKind,
    val weight: Float = 1f,
    val createdAtEpochMillis: Long,
    val metadata: Map<String, String> = emptyMap(),
) {
    init {
        require(from != to) { "Memory edges must connect distinct nodes" }
        require(weight in 0f..1f) { "Memory edge weight must be normalized" }
    }
}

@Serializable
enum class MemoryConsolidationStage {
    Sectioning,
    Salience,
    Tags,
    Phrases,
    Summaries,
    Categories,
    Consolidation,
    Complete,
}

@Serializable
enum class MemoryQueueStatus {
    Pending,
    Processing,
    Failed,
    Complete,
}

/**
 * Deliberate in-session banks are processed before ordinary lifecycle backlog. Priority affects
 * consolidation order only; it does not survive as special retrieval or reminder semantics.
 */
@Serializable
enum class MemoryQueuePriority {
    Normal,
    Next,
}

@Serializable
data class MemoryQueueEntry(
    val id: MemoryQueueId,
    val sequence: Long,
    val episodeId: MemoryEpisodeId,
    val stage: MemoryConsolidationStage = MemoryConsolidationStage.Sectioning,
    val cursor: Int = 0,
    /**
     * Which part of the item at [cursor] comes next, when that one item alone exceeds its stage's
     * input budget and is sent in paragraph parts. 0 otherwise. Advances atomically with the part's
     * mutations, so a crash mid-split resumes at the same part with the same packet key.
     */
    val part: Int = 0,
    val status: MemoryQueueStatus = MemoryQueueStatus.Pending,
    val priority: MemoryQueuePriority = MemoryQueuePriority.Normal,
    val attempt: Int = 0,
    val lastError: String? = null,
    val createdAtEpochMillis: Long,
)

/** What the id of every tag's record begins with. */
private const val TAG_ID = "tag:"

/** The id of the one record of the tag [text] names, in every bank (`aive_memory::bank::tags::tag_id`). */
internal fun memoryTagId(text: String) = MemoryNodeId(TAG_ID + text.trim().lowercase())

/** Whether this is the id of a tag's record. */
internal val MemoryNodeId.isTag: Boolean get() = value.startsWith(TAG_ID)

/**
 * The memories that hold one tag, by id, each with how many memories that say it were folded into it. A tag is one record however often it is
 * said, and which memories hold it is no link of the graph. A clerk says a memory holds a tag with an `Indexes` link, which the bank keeps here.
 */
@Serializable
data class MemoryTagged(
    val tag: MemoryNodeId,
    val memories: Map<String, Float>,
)

/** The tags of several banks as those of one: of two that both say a memory holds a tag, the heavier. */
internal fun mergedTags(parts: List<List<MemoryTagged>>): List<MemoryTagged> {
    val merged = LinkedHashMap<MemoryNodeId, LinkedHashMap<String, Float>>()
    parts.forEach { part ->
        part.forEach { tagged ->
            val memories = merged.getOrPut(tagged.tag) { LinkedHashMap() }
            tagged.memories.forEach { (id, weight) -> memories[id] = maxOf(weight, memories[id] ?: 0f) }
        }
    }
    return merged.map { (tag, memories) -> MemoryTagged(tag, memories) }
}

@Serializable
data class MemorySnapshot(
    val revision: Long = 0,
    val episodes: List<MemoryEpisode> = emptyList(),
    val sections: List<MemorySection> = emptyList(),
    val nodes: List<MemoryNode> = emptyList(),
    val edges: List<MemoryEdge> = emptyList(),
    val tagged: List<MemoryTagged> = emptyList(),
    val queue: List<MemoryQueueEntry> = emptyList(),
)

@Serializable
data class MemoryStoreMutation(
    val episodesToAdd: List<MemoryEpisode> = emptyList(),
    val sectionsToAdd: List<MemorySection> = emptyList(),
    val nodesToAdd: List<MemoryNode> = emptyList(),
    val edgesToAdd: List<MemoryEdge> = emptyList(),
    /** Who holds which tag, for records that come from another bank. */
    val taggedToAdd: List<MemoryTagged> = emptyList(),
    val queueUpserts: List<MemoryQueueEntry> = emptyList(),
)

@Serializable
data class MemorySessionPart(
    val kind: MemorySourceKind,
    val label: String,
    val text: String,
    /**
     * Ids of the memories memory delivered into the session, when this part is the recollection of them: remembering is saved with the
     * memory ([docs/architecture/RECONSOLIDATION.md]). Empty for everything else.
     */
    val recalled: List<String> = emptyList(),
)

@Serializable
data class MemorySessionEnvelope(
    val sourceSessionId: String,
    val projectId: String? = null,
    val workflowRunId: String? = null,
    val workflowDefinitionId: String? = null,
    val taskRunId: String? = null,
    val taskDefinitionId: String? = null,
    val roleId: String? = null,
    val userPrompt: String,
    val parts: List<MemorySessionPart>,
    val closedAtEpochMillis: Long,
    /** When what the session records happened, if known; the episode's [MemoryEpisode.occurredAtEpochMillis]. */
    val occurredAtEpochMillis: Long? = null,
    /** Which envelope of its session this is (0 for the first); a session sent in pieces has one id per piece. */
    val sequence: Int = 0,
)

/**
 * Scope is chosen by the active agent when it deliberately banks a note, plan, checkpoint, or
 * other small piece of context. Null fields intentionally broaden eligibility.
 */
@Serializable
data class MemoryBankScope(
    val projectId: String? = null,
    val workflowRunId: String? = null,
    val workflowDefinitionId: String? = null,
    val taskRunId: String? = null,
    val taskDefinitionId: String? = null,
    val roleId: String? = null,
)

/**
 * An early intentional deposit into the same memory pipeline used by lifecycle banking. It gains
 * queue priority so it is consolidated next, but receives no special retrieval behavior later.
 */
@Serializable
data class MemoryBankRequest(
    val sourceSessionId: String,
    val text: String,
    val label: String = "Agent note",
    val sourceKind: MemorySourceKind = MemorySourceKind.AgentNote,
    val scope: MemoryBankScope = MemoryBankScope(),
    val bankedAtEpochMillis: Long,
    /** When what is banked happened, if the source says (an event or commit time); else null. */
    val occurredAtEpochMillis: Long? = null,
    /** Ids of the memories this deposit recalls, when it is a recollection (see [MemorySessionPart.recalled]); empty for anything else. */
    val recalled: List<String> = emptyList(),
) {
    init {
        require(sourceSessionId.isNotBlank()) { "Memory bank source session must not be blank" }
        require(text.isNotBlank()) { "Memory bank text must not be blank" }
        require(label.isNotBlank()) { "Memory bank label must not be blank" }
    }
}

@Serializable
data class MemoryConsolidationPolicy(
    val maxPacketItems: Int = 24,
    val maxPacketChars: Int = 12_000,
    /**
     * How near in meaning (0 to 1) two memories must be to be merged for that alone. Below it a pair is merged only when the two are found to
     * say the same.
     */
    val likenessThreshold: Float = 0.75f,
    /**
     * Failed attempts before a queue entry is parked (left `Failed`, skipped by consolidation, error
     * kept in `lastError`).
     */
    val maxAttempts: Int = 3,
) {
    init {
        require(maxPacketItems > 0)
        require(maxPacketChars > 0)
        require(likenessThreshold in 0f..1f)
        require(maxAttempts > 0)
    }
}

@Serializable
enum class MemoryResolution {
    Category,
    Summary,
    Phrase,
    Tag,
    Context,
}

/**
 * Free-text associative lookup. Its default resolution is Tag because semantic noun/entity,
 * verb/action, and category/subject tags are Aive's normal ambient memory cues; deeper content is
 * requested deliberately.
 */
@Serializable
data class MemoryQuery(
    val text: String,
    val resolution: MemoryResolution = MemoryResolution.Tag,
    val maxResults: Int = 12,
    /** Divergent partners (and their deliberations) come back with each hit. On by default. */
    val includeConflicts: Boolean = true,
    val projectId: String? = null,
    val workflowRunId: String? = null,
    val workflowDefinitionId: String? = null,
    val taskRunId: String? = null,
    val taskDefinitionId: String? = null,
    val roleId: String? = null,
    /**
     * Normalized variants of the query's words (lemmas, synonyms) added by query expansion. They
     * count at reduced weight and never dilute the caller's own terms.
     */
    val expansionTerms: List<String> = emptyList(),
    /**
     * As of: recall only memories already true at this time (epoch millis): [MemoryNode.validFromEpochMillis] at or before it.
     * Null: every memory, as always.
     */
    val validAtEpochMillis: Long? = null,
) {
    init {
        require(text.isNotBlank()) { "Memory query must not be blank" }
        require(maxResults > 0) { "Memory query result limit must be positive" }
    }
}

/**
 * Tag-addressed recall for agents that already carry semantic tags in their CoTR. Tags may address
 * noun/entity nodes, verb/action nodes, or broader category/subject nodes. No prose query synthesis
 * is required: the tags themselves are sufficient addresses into the memory graph.
 */
@Serializable
data class MemoryTagQuery(
    val tags: List<String>,
    val resolution: MemoryResolution = MemoryResolution.Tag,
    val maxResults: Int = 12,
    val includeConflicts: Boolean = true,
    val scope: MemoryBankScope = MemoryBankScope(),
    /** As of, as in [MemoryQuery.validAtEpochMillis]. */
    val validAtEpochMillis: Long? = null,
) {
    init {
        require(tags.isNotEmpty()) { "Memory tag query must contain at least one tag" }
        require(tags.all { it.isNotBlank() }) { "Memory tag query tags must not be blank" }
        require(maxResults > 0) { "Memory tag query result limit must be positive" }
    }
}

/**
 * One recall unit. [conflicts] are the hit's divergent partners (memories sharing its frame with a
 * different filler, via `Diverges`), returned whether or not they matched,
 * ranked, or are otherwise hidden; [deliberations] are agents' recorded conclusions about them. The
 * unit is ranked, budgeted and gated as one item, so nothing downstream can show one side alone.
 * Partners and deliberations always come from the bank the hit was read from.
 */
@Serializable
data class MemoryRecallHit(
    val node: MemoryNode,
    val score: Float,
    val conflicts: List<MemoryNode> = emptyList(),
    val deliberations: List<MemoryNode> = emptyList(),
    /** Where the memory came from and how it reaches the reading workflow. Set by workflow-bank recall. */
    val provenance: MemoryHitProvenance? = null,
    /**
     * The hit's place in its episode's summary tree, root first, down to the deepest summary above
     * the paragraph it came from ([MemorySummaryTree]); empty when its episode has no tree.
     */
    val outline: List<MemoryNode> = emptyList(),
)

/**
 * A recall hit's provenance. [producedByWorkflow] is the workflow whose bank the memory was written
 * to (for a derived memory, the workflow that derived it; its sources keep their own tags, reachable
 * through `ConsolidatedFrom`). The lineage is derived from the workflow DAG at read time, never stored.
 */
@Serializable
data class MemoryHitProvenance(
    val producedByWorkflow: String?,
    val producedBySession: String?,
    val projectId: String?,
    /**
     * Producing workflow to reading workflow through parent links (merge points included), when the
     * memory is in the reader's own lineage; null for a read-only memory of another workflow.
     */
    val lineagePath: List<String>?,
    /** Set when the hit was read from an authorized external physical bank without write access. */
    val readOnlyFromWorkflow: String? = null,
)

@Serializable
data class MemoryRecallBundle(
    val query: MemoryQuery,
    val hits: List<MemoryRecallHit>,
)

@Serializable
data class MemoryWorkItem(
    val id: String,
    val kind: String,
    val text: String,
    val metadata: Map<String, String> = emptyMap(),
)

@Serializable
data class MemoryWorkPacket(
    val queueId: MemoryQueueId,
    val episodeId: MemoryEpisodeId,
    val stage: MemoryConsolidationStage,
    /** Stable within a specific bounded batch; prevents generated IDs colliding across packets. */
    val packetKey: String,
    val items: List<MemoryWorkItem>,
    val neighborhood: List<MemoryWorkItem> = emptyList(),
    val instruction: String,
)

@Serializable
data class MemoryMutationBatch(
    val sectionsToAdd: List<MemorySection> = emptyList(),
    val nodesToAdd: List<MemoryNode> = emptyList(),
    val edgesToAdd: List<MemoryEdge> = emptyList(),
) {
    val size: Int get() = sectionsToAdd.size + nodesToAdd.size + edgesToAdd.size
}
