package com.hereliesaz.geministrator.memory

/**
 * Public orchestration boundary for long-term agent memory.
 *
 * The live workflow uses [sessionObserver] for lifecycle banking and [tool] for tag-first recall and
 * explicit drill-down. Consolidation remains a separate operation and is available only when a Memory
 * Manager has been configured.
 *
 * Memories are not linked to each other. Each lists its tags, and the tags are linked by meaning (docs/architecture/GRAPH_OF_TAGS.md);
 * organization by time is derived when it is asked for.
 */
class AgentMemoryLayer private constructor(
    val store: MemoryStore,
    val tool: MemoryTool,
    val queue: MemoryConsolidationQueue,
    val sessionObserver: MemorySessionObserver,
    private val consolidator: MemoryConsolidator?,
    private val embedder: com.hereliesaz.geministrator.vector.TextEmbedder?,
    private val summarizer: MemorySummarizerChain,
) {
    /** Summarizer cost: model and embedding calls, time, per-engine counts, pair-summary violations. */
    val summaryMetrics: MemorySummaryMetrics get() = summarizer.metrics

    /**
     * The next packet. Small and bounded by one packet, so a scheduler can put the next packet of any bank ahead of [maintain] and run it when
     * it likes.
     */
    suspend fun consolidateOne(nowEpochMillis: Long): MemoryConsolidationResult =
        consolidator?.processNext(nowEpochMillis) ?: MemoryConsolidationResult.Idle

    /** Merges what overlaps between the banks of the lineage ([MemoryConsolidator.consolidateLineage]): deep REM's work. */
    suspend fun consolidateLineage(views: List<List<Int>>, nowEpochMillis: Long): Boolean =
        consolidator?.consolidateLineage(views, nowEpochMillis) ?: false

    /**
     * Upkeep: makes the vectors the bank's memories and tags lack, and puts those tags in its graph ([MemoryReembedder]). It runs once the queue
     * is quiet rather than after every packet; [shouldYield] is asked between batches and, when it says smaller work is waiting, the pass stops
     * and carries on from the same place next time. Returns how many vectors were made.
     */
    suspend fun maintain(shouldYield: () -> Boolean = { false }): Int {
        val vectors = store.vectors ?: return 0
        val embedder = embedder ?: return 0
        return MemoryReembedder(embedder, vectors, { space, limit -> store.clerkNodesWithoutVectors(space, limit) }).run({ shouldYield() })
    }

    /**
     * Returns the active derived temporal index. Building it is deterministic and non-destructive;
     * no model call or persistence mutation is required.
     */
    suspend fun temporalIndex(axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): MemoryTemporalIndex =
        MemoryTemporalIndex.build(
            // Only the times are wanted: a page of chats is let go of before the next is read.
            store.episodeIds().chunked(EPISODES_PER_READ).flatMap { page ->
                store.episodesByIds(page).map { it.copy(userPrompt = "", chunks = emptyList()) }
            },
            axis,
        )

    /**
     * The other episodes that happened around the same time as [episodeId]: those in its finest time bucket on [axis] (ingest time, or the time
     * the facts were true). Empty when the episode is unknown.
     */
    suspend fun episodesAround(episodeId: MemoryEpisodeId, axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): Set<MemoryEpisodeId> =
        temporalIndex(axis).bucketsForEpisode(episodeId).minByOrNull { it.endEpochMillisExclusive - it.startEpochMillis }
            ?.episodeIds.orEmpty() - episodeId

    suspend fun pendingEpisodes(): List<MemoryQueueEntry> = store.unfinishedQueue()
        .sortedWith(
            compareByDescending<MemoryQueueEntry> { it.priority.ordinal }
                .thenBy { it.sequence },
        )

    companion object {
        /** Chats read at a time by a pass that wants a line of each. */
        private const val EPISODES_PER_READ = 32

        fun create(
            store: MemoryStore,
            manager: MemoryManagerAgent? = null,
            policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
            maxChunkChars: Int = 6_000,
            summarizer: MemorySummarizerChain = MemorySummarizerChain(),
            /** Semantic recall; `null` keeps recall lexical (docs/architecture/VECTOR_STORES.md). */
            embedder: com.hereliesaz.geministrator.vector.TextEmbedder? = MemoryVectorEmbedder(),
            /** What recall reads when it is not [store]: a workflow's consolidators work on its own bank, and recall on the lineage. */
            recallStore: MemoryStore = store,
            /** The better embedder of the second stage, if one is ready: recall re-ranks its top hits with the vectors it made. */
            secondEmbedder: suspend () -> com.hereliesaz.geministrator.vector.TextEmbedder? = { null },
        ): AgentMemoryLayer {
            val queue = MemoryConsolidationQueue(
                store,
                minOf(maxChunkChars, policy.maxPacketChars),
            )
            // Waiting embedding requests are embedded together, the most urgent first; a model takes its own processor lane when it runs.
            val laneEmbedder = embedder?.let { com.hereliesaz.geministrator.scheduling.BatchingTextEmbedder(it) }
            // Recall is Rust's over the banks' files; a store with no file is recalled through a Rust-owned mirror.
            val recallTool: MemoryTool = NativeBackedMemoryTool(recallStore, queue, embedder = laneEmbedder, secondEmbedder = secondEmbedder)
            return AgentMemoryLayer(
                store = store,
                tool = LexicalMemoryTool(recallTool),
                queue = queue,
                sessionObserver = QueuedMemorySessionObserver(queue),
                consolidator = manager?.let { MemoryConsolidator(store, it, policy, summarizer, laneEmbedder) },
                embedder = laneEmbedder,
                summarizer = summarizer,
            )
        }

        /**
         * Preferred production path for local memory maintenance. NounTagger and VerbTagger are
         * automatically wrapped with conservative deterministic technical fast paths; their trained
         * specialists remain the fallback for ambiguous or natural-language packets. Other clerks
         * remain unchanged.
         */
        fun createWithMicroAgents(
            store: MemoryStore,
            agents: Collection<MemoryMicroAgent>,
            policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
            maxChunkChars: Int = 6_000,
            programmaticSemanticFastPaths: Boolean = true,
            summarizer: MemorySummarizerChain = summarizerChainFor(agents),
            embedder: com.hereliesaz.geministrator.vector.TextEmbedder? = embedderFor(agents),
            recallStore: MemoryStore = store,
            secondEmbedder: suspend () -> com.hereliesaz.geministrator.vector.TextEmbedder? = { null },
        ): AgentMemoryLayer {
            val routedAgents = if (programmaticSemanticFastPaths) {
                agents.withProgrammaticSemanticFastPaths()
            } else {
                agents.toList()
            }
            val router = MemoryMicroAgentRouter(routedAgents)
            val constrainedPolicy = router.constrainPolicy(policy)
            return create(
                store = store,
                manager = router,
                policy = constrainedPolicy,
                maxChunkChars = minOf(maxChunkChars, constrainedPolicy.maxPacketChars),
                summarizer = summarizer,
                embedder = embedder,
                recallStore = recallStore,
                secondEmbedder = secondEmbedder,
            )
        }

        /**
         * The embedder the [agents] support: the AssociationLinker's
         * installed MiniLM model, falling back to the built-in space if it cannot answer; the
         * built-in space alone without one.
         */
        fun embedderFor(agents: Collection<MemoryMicroAgent>): com.hereliesaz.geministrator.vector.TextEmbedder =
            agents.filterIsInstance<EmbeddingAssociationLinkerMicroAgent>().firstOrNull()
                ?.let { linker -> ModelTextEmbedder(linker.model.modelId, linker::embedTexts, hold = linker::whileLoaded) }
                ?: MemoryVectorEmbedder()

        /**
         * The summarizer chain the [agents] support: with the AssociationLinker's embedder when it is a model.
         */
        fun summarizerChainFor(agents: Collection<MemoryMicroAgent>): MemorySummarizerChain {
            val linker = agents.filterIsInstance<EmbeddingAssociationLinkerMicroAgent>().firstOrNull() ?: return MemorySummarizerChain()
            return MemorySummarizerChain(embedder = MemoryTextEmbedder { texts -> linker.embedTexts(texts) }, hold = linker::whileLoaded)
        }
    }
}
