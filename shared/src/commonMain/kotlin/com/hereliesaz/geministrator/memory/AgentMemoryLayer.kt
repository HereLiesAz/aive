package com.hereliesaz.geministrator.memory

/**
 * Public orchestration boundary for long-term agent memory.
 *
 * The live workflow uses [sessionObserver] for lifecycle banking and [tool] for tag-first recall and
 * explicit drill-down. Consolidation remains a separate operation and is available only when a Memory
 * Manager has been configured.
 *
 * Deterministic temporal organization and bookkeeping associations are kept outside the Memory
 * Clerks. Reproducible lexical/structural heuristics are also kept outside the model clerks, but
 * remain a distinct evidence class from facts derived from immutable provenance and scope.
 */
class AgentMemoryLayer private constructor(
    val store: MemoryStore,
    val tool: MemoryTool,
    val queue: MemoryConsolidationQueue,
    val sessionObserver: MemorySessionObserver,
    private val consolidator: MemoryConsolidator?,
    private val programmaticAssociator: MemoryProgrammaticAssociator,
    private val lexicalAssociator: MemoryLexicalAssociator,
    private val summarizer: MemorySummarizerChain,
) {
    /** Links what a consolidated session produced to the memories it recalled, and memories recalled together to each other. */
    private val recollections = MemoryRecollectionLinker(store)

    /** How many links the bank had, and the last one, when no pair summary was pending (null: unknown, or some may be). */
    private var pairsSettledAt: PairLinksMark? = null

    private data class PairLinksMark(val links: Int, val last: MemoryEdgeId?)

    /** Summarizer cost: model and embedding calls, time, per-engine counts, pair-summary violations. */
    val summaryMetrics: MemorySummaryMetrics get() = summarizer.metrics

    /**
     * The queue half of [consolidateOne]: the next packet. Small and bounded by one packet, so a scheduler can put
     * the next packet of any bank ahead of [maintain] and run it when it likes.
     */
    suspend fun consolidatePacket(nowEpochMillis: Long): MemoryConsolidationResult =
        consolidator?.processNext(nowEpochMillis) ?: MemoryConsolidationResult.Idle

    /**
     * The upkeep half of [consolidateOne]: the associators, the recollection links, then a bounded pass of pair summaries. These read the whole
     * own bank, so they run once the queue is quiet rather than after every packet; [shouldYield] is asked between chunks and, when it says
     * smaller work is waiting, the pass stops and carries on from the same place next time.
     */
    suspend fun maintain(nowEpochMillis: Long, shouldYield: () -> Boolean = { false }): MemoryConsolidationResult {
        while (!shouldYield() && programmaticAssociator.refresh(nowEpochMillis, shouldYield) > 0) { /* drain */ }
        while (!shouldYield() && lexicalAssociator.refresh(nowEpochMillis, shouldYield) > 0) { /* drain */ }
        if (shouldYield()) return MemoryConsolidationResult.Idle
        recollections.refresh(nowEpochMillis)
        if (consolidator == null) return MemoryConsolidationResult.Idle
        val links = store.read().let { PairLinksMark(it.edges.size, it.edges.lastOrNull()?.id) }
        if (pairsSettledAt == links) return MemoryConsolidationResult.Idle
        val pairs = MemoryPairSummaries.step(store, nowEpochMillis, summarizer)
        pairsSettledAt = if (pairs == 0 && MemoryPairSummaries.pending(store.read()).isEmpty()) links else null
        return if (pairs > 0) MemoryConsolidationResult.PairSummaries(pairs) else MemoryConsolidationResult.Idle
    }

    suspend fun consolidateOne(nowEpochMillis: Long): MemoryConsolidationResult {
        val result = consolidator?.processNext(nowEpochMillis) ?: MemoryConsolidationResult.Idle
        if (result is MemoryConsolidationResult.Completed) {
            while (programmaticAssociator.refresh(nowEpochMillis) > 0) { /* drain */ }
            while (lexicalAssociator.refresh(nowEpochMillis) > 0) { /* drain */ }
            // Sleep on it: what was recalled while the session ran is linked to what the session produced, now that it is consolidated.
            recollections.refresh(nowEpochMillis)
        }
        // Pair summaries for links made so far, bounded per pass; the remainder carries over.
        if (consolidator == null) return result
        // Only a new link can make a summary pending, and most packets add none, so once a look finds nothing pending the search waits for
        // the links to change. (Finding nothing pending costs a scan of every node and link.)
        val links = store.read().let { PairLinksMark(it.edges.size, it.edges.lastOrNull()?.id) }
        val skipped = pairsSettledAt == links
        val pairs = if (skipped) 0 else MemoryPairSummaries.step(store, nowEpochMillis, summarizer)
        if (!skipped) pairsSettledAt = if (pairs == 0 && MemoryPairSummaries.pending(store.read()).isEmpty()) links else null
        return if (result == MemoryConsolidationResult.Idle && pairs > 0) MemoryConsolidationResult.PairSummaries(pairs) else result
    }

    /** Refresh exact/bookkeeping associations without invoking a model. */
    suspend fun refreshProgrammaticAssociations(nowEpochMillis: Long): Int {
        var total = 0
        var batch: Int
        do {
            batch = programmaticAssociator.refresh(nowEpochMillis)
            total += batch
        } while (batch > 0)
        return total
    }

    /** Refresh deterministic lexical/structural heuristic associations without invoking a model. */
    suspend fun refreshLexicalAssociations(nowEpochMillis: Long): Int =
        lexicalAssociator.refresh(nowEpochMillis)

    /** Refresh both non-model association layers while preserving their distinct evidence metadata. */
    suspend fun refreshNonModelAssociations(nowEpochMillis: Long): Int =
        programmaticAssociator.refresh(nowEpochMillis) + lexicalAssociator.refresh(nowEpochMillis)

    /**
     * Returns the active derived temporal index. Building it is deterministic and non-destructive;
     * no model call or persistence mutation is required.
     */
    suspend fun temporalIndex(axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): MemoryTemporalIndex =
        MemoryTemporalIndex.build(store.read().episodes, axis)

    /**
     * The other episodes that happened around the same time as [episodeId]: those in its finest time bucket on [axis] (ingest time, or the time
     * the facts were true). Empty when the episode is unknown.
     */
    suspend fun episodesAround(episodeId: MemoryEpisodeId, axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): Set<MemoryEpisodeId> =
        temporalIndex(axis).bucketsForEpisode(episodeId).minByOrNull { it.endEpochMillisExclusive - it.startEpochMillis }
            ?.episodeIds.orEmpty() - episodeId

    suspend fun pendingEpisodes(): List<MemoryQueueEntry> = store.read().queue
        .filter { it.status != MemoryQueueStatus.Complete }
        .sortedWith(
            compareByDescending<MemoryQueueEntry> { it.priority.ordinal }
                .thenBy { it.sequence },
        )

    companion object {
        fun create(
            store: MemoryStore,
            manager: MemoryManagerAgent? = null,
            policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
            maxChunkChars: Int = 6_000,
            lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
            summarizer: MemorySummarizerChain = MemorySummarizerChain(),
            /** Semantic recall; `null` keeps recall lexical (docs/architecture/VECTOR_STORES.md). */
            embedder: com.hereliesaz.geministrator.vector.TextEmbedder? = MemoryVectorEmbedder(),
            /** What recall reads when it is not [store]: a workflow's consolidators work on its own bank, and recall on the lineage. */
            recallStore: MemoryStore = store,
            subgraphRecall: Boolean = false,
            /** The better embedder of the second stage, if one is ready: recall re-ranks its top hits with the vectors it made. */
            secondEmbedder: suspend () -> com.hereliesaz.geministrator.vector.TextEmbedder? = { null },
            indexBudget: RecallIndexBudget? = null,
            generationsReach: Int = 0,
        ): AgentMemoryLayer {
            val queue = MemoryConsolidationQueue(
                store,
                minOf(maxChunkChars, policy.maxPacketChars),
            )
            // Waiting embedding requests are embedded together, the most urgent first; a model takes its own processor lane when it runs.
            val laneEmbedder = embedder?.let { com.hereliesaz.geministrator.scheduling.BatchingTextEmbedder(it) }
            val graphTool = GraphMemoryTool(recallStore, queue, summarizer, embedder = laneEmbedder, subgraphRecall = subgraphRecall, secondEmbedder = secondEmbedder, indexBudget = indexBudget, generationsReach = generationsReach)
            // Android and the desktop recall in Rust over the banks' files (docs/RUST-MEMORY-SWITCHOVER.md, slice 2); the graph tool is its fallback for a
            // store with no file and the whole of the browser's recall, and stays the oracle.
            val recallTool: MemoryTool = if (nativeRecallSupported) {
                NativeBackedMemoryTool(graphTool, recallStore, summarizer, embedder = laneEmbedder, secondEmbedder = secondEmbedder)
            } else {
                graphTool
            }
            return AgentMemoryLayer(
                store = store,
                tool = LexicalMemoryTool(recallTool, lexicon),
                queue = queue,
                sessionObserver = QueuedMemorySessionObserver(queue),
                consolidator = manager?.let { MemoryConsolidator(store, it, policy, summarizer, laneEmbedder) },
                programmaticAssociator = MemoryProgrammaticAssociator(store),
                lexicalAssociator = MemoryLexicalAssociator(store, lexicon),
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
            lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
            programmaticSemanticFastPaths: Boolean = true,
            summarizer: MemorySummarizerChain = summarizerChainFor(agents),
            embedder: com.hereliesaz.geministrator.vector.TextEmbedder? = embedderFor(agents),
            recallStore: MemoryStore = store,
            subgraphRecall: Boolean = false,
            secondEmbedder: suspend () -> com.hereliesaz.geministrator.vector.TextEmbedder? = { null },
            indexBudget: RecallIndexBudget? = null,
            generationsReach: Int = 0,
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
                lexicon = lexicon,
                summarizer = summarizer,
                embedder = embedder,
                recallStore = recallStore,
                subgraphRecall = subgraphRecall,
                secondEmbedder = secondEmbedder,
                indexBudget = indexBudget,
                generationsReach = generationsReach,
            )
        }

        /**
         * The recall and association embedder the [agents] support: the AssociationLinker's
         * installed MiniLM model, falling back to the built-in space if it cannot answer; the
         * built-in space alone without one.
         */
        fun embedderFor(agents: Collection<MemoryMicroAgent>): com.hereliesaz.geministrator.vector.TextEmbedder =
            agents.filterIsInstance<EmbeddingAssociationLinkerMicroAgent>().firstOrNull()
                ?.let { linker -> ModelTextEmbedder(linker.model.modelId, linker::embedTexts) }
                ?: MemoryVectorEmbedder()

        /**
         * The summarizer chain the [agents] support: the SummarySynthesizer clerk when it is a local
         * model (never a programmatic or hosted one), and the AssociationLinker's embedder.
         */
        fun summarizerChainFor(agents: Collection<MemoryMicroAgent>): MemorySummarizerChain = MemorySummarizerChain(
            model = agents.firstOrNull {
                it.role == MemoryMicroAgentRole.SummarySynthesizer && it !is ProgrammaticMemoryMicroAgent && it.model.localOnly
            }?.let(::ClerkAbstractiveSummarizer),
            embedder = agents.filterIsInstance<EmbeddingAssociationLinkerMicroAgent>().firstOrNull()?.let { linker ->
                MemoryTextEmbedder { texts -> linker.embedTexts(texts) }
            },
        )

        fun createDefault(
            manager: MemoryManagerAgent? = null,
            policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
            lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
        ): AgentMemoryLayer = create(
            store = SettingsMemoryStore.createDefault(),
            manager = manager,
            policy = policy,
            lexicon = lexicon,
        )

        fun createDefaultWithMicroAgents(
            agents: Collection<MemoryMicroAgent>,
            policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
            lexicon: MemoryLexicon = RuleBasedMemoryLexicon,
            programmaticSemanticFastPaths: Boolean = true,
        ): AgentMemoryLayer = createWithMicroAgents(
            store = SettingsMemoryStore.createDefault(),
            agents = agents,
            policy = policy,
            lexicon = lexicon,
            programmaticSemanticFastPaths = programmaticSemanticFastPaths,
        )
    }
}
