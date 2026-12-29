package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.net.retryAfterHintMillis
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.vector.FlatVectorIndex
import com.hereliesaz.geministrator.vector.HnswVectorIndex
import com.hereliesaz.geministrator.vector.TextEmbedder
import com.hereliesaz.geministrator.vector.VectorIndex
import com.hereliesaz.geministrator.vector.space
import kotlinx.coroutines.CancellationException

/**
 * The manager is intentionally narrow: one bounded packet in, declarative graph mutations out.
 * It never receives the complete memory tree and never writes persistence directly.
 */
interface MemoryManagerAgent {
    suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch

    /**
     * Whether [packet]'s primary items fit the input budget of every clerk that will receive it,
     * measured the way the manager measures it (ids, kinds, metadata, routed instruction). The
     * consolidator sizes each packet with this before sending it, so a packet is never built that
     * its stage must reject. The neighborhood is excluded: the manager trims it to the remainder.
     */
    fun fitsInput(packet: MemoryWorkPacket): Boolean = true
}

class MemoryConsolidationQueue(
    private val store: MemoryStore,
    private val maxChunkChars: Int = 6_000,
) {
    init {
        require(maxChunkChars > 0)
    }

    suspend fun enqueueSession(
        envelope: MemorySessionEnvelope,
        priority: MemoryQueuePriority = MemoryQueuePriority.Normal,
    ): MemoryQueueEntry {
        require(envelope.sourceSessionId.isNotBlank())
        require(envelope.userPrompt.isNotBlank())
        val episodeId = envelope.episodeId()
        return enqueueEpisode(envelope.toEpisode(episodeId, maxChunkChars), priority)
    }

    /**
     * Append a bounded batch of lifecycle envelopes atomically. The same stable episode IDs
     * as enqueueSession make exact archive retries idempotent without a second memory store.
     */
    internal suspend fun enqueueSessionBatch(envelopes: List<MemorySessionEnvelope>): Int {
        require(envelopes.size in 1..64)
        val incoming = envelopes.map { envelope ->
            require(envelope.sourceSessionId.isNotBlank() && envelope.userPrompt.isNotBlank())
            envelope.toEpisode(envelope.episodeId(), maxChunkChars)
        }.distinctBy { it.id }
        while (true) {
            val snapshot = store.read()
            val retained = snapshot.episodes.mapTo(hashSetOf()) { it.id }
            val episodes = incoming.filterNot { it.id in retained }
            if (episodes.isEmpty()) return 0
            val first = snapshot.nextQueueSequence()
            val entries = episodes.mapIndexed { index, episode ->
                val sequence = first + index
                MemoryQueueEntry(
                    id = MemoryQueueId("queue-$sequence-${episode.id.value}"),
                    sequence = sequence,
                    episodeId = episode.id,
                    priority = MemoryQueuePriority.Normal,
                    createdAtEpochMillis = episode.createdAtEpochMillis,
                )
            }
            if (store.commit(snapshot.revision, MemoryStoreMutation(episodesToAdd = episodes, queueUpserts = entries))) {
                return episodes.size
            }
        }
    }

    /**
     * Deliberate in-session banks jump ahead of ordinary lifecycle backlog. Once consolidated,
     * they are ordinary memory and retain no special reminder or retrieval semantics.
     *
     * Unlike lifecycle envelopes, every deliberate bank is an event. Its identity is allocated
     * from the CAS-protected queue sequence so two same-text, same-millisecond deposits cannot
     * collide or silently replace one another.
     */
    suspend fun enqueueBank(
        request: MemoryBankRequest,
        priority: MemoryQueuePriority = MemoryQueuePriority.Next,
    ): MemoryQueueEntry {
        while (true) {
            val snapshot = store.read()
            val sequence = snapshot.nextQueueSequence()
            val episodeId = request.episodeId(sequence)
            val episode = request.toEpisode(episodeId, maxChunkChars)
            val entry = MemoryQueueEntry(
                id = MemoryQueueId("queue-$sequence-${episode.id.value}"),
                sequence = sequence,
                episodeId = episode.id,
                priority = priority,
                createdAtEpochMillis = episode.createdAtEpochMillis,
            )
            if (
                store.commit(
                    expectedRevision = snapshot.revision,
                    mutation = MemoryStoreMutation(
                        episodesToAdd = listOf(episode),
                        queueUpserts = listOf(entry),
                    ),
                )
            ) {
                return entry
            }
        }
    }

    /**
     * One atomic, bounded deposit of historical transcript utterances into a fresh bank. The
     * caller separately checks the durable bank registry; an existing bank must not be backfilled.
     * Never retries a changed bank or replaces anything.
     */
    internal suspend fun enqueueBankBatch(requests: List<MemoryBankRequest>): Boolean {
        require(requests.isNotEmpty())
        val snapshot = store.read()
        if (snapshot.episodes.isNotEmpty() || snapshot.queue.isNotEmpty() || snapshot.nodes.isNotEmpty() ||
            snapshot.sections.isNotEmpty() || snapshot.edges.isNotEmpty()) return false
        val first = snapshot.nextQueueSequence()
        val episodes = requests.mapIndexed { index, request ->
            request.toEpisode(request.episodeId(first + index), maxChunkChars)
        }
        val entries = episodes.mapIndexed { index, episode ->
            val sequence = first + index
            MemoryQueueEntry(
                id = MemoryQueueId("queue-$sequence-${episode.id.value}"),
                sequence = sequence,
                episodeId = episode.id,
                priority = MemoryQueuePriority.Normal,
                createdAtEpochMillis = episode.createdAtEpochMillis,
            )
        }
        return store.commit(snapshot.revision, MemoryStoreMutation(episodesToAdd = episodes, queueUpserts = entries))
    }

    private suspend fun enqueueEpisode(
        episode: MemoryEpisode,
        priority: MemoryQueuePriority,
    ): MemoryQueueEntry {
        while (true) {
            val snapshot = store.read()
            val existing = snapshot.queue.firstOrNull { it.episodeId == episode.id }
            if (existing != null) {
                if (
                    existing.status != MemoryQueueStatus.Complete &&
                    priority.ordinal > existing.priority.ordinal
                ) {
                    val promoted = existing.copy(priority = priority)
                    if (store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(promoted)))) {
                        return promoted
                    }
                    continue
                }
                return existing
            }

            val sequence = snapshot.nextQueueSequence()
            val entry = MemoryQueueEntry(
                id = MemoryQueueId("queue-$sequence-${episode.id.value}"),
                sequence = sequence,
                episodeId = episode.id,
                priority = priority,
                createdAtEpochMillis = episode.createdAtEpochMillis,
            )
            if (
                store.commit(
                    expectedRevision = snapshot.revision,
                    mutation = MemoryStoreMutation(
                        episodesToAdd = listOf(episode),
                        queueUpserts = listOf(entry),
                    ),
                )
            ) {
                return entry
            }
        }
    }
}

private fun MemorySnapshot.nextQueueSequence(): Long =
    (queue.maxOfOrNull(MemoryQueueEntry::sequence) ?: 0L) + 1L

sealed interface MemoryConsolidationResult {
    data object Idle : MemoryConsolidationResult

    data class Applied(
        val queueId: MemoryQueueId,
        val stage: MemoryConsolidationStage,
        val itemCount: Int,
    ) : MemoryConsolidationResult

    data class Completed(val queueId: MemoryQueueId) : MemoryConsolidationResult

    data class Failed(
        val queueId: MemoryQueueId,
        val stage: MemoryConsolidationStage,
        val reason: String,
        /** How long the provider asked to be left alone (its `Retry-After`), when it said. */
        val retryAfterMillis: Long? = null,
    ) : MemoryConsolidationResult

    /** No queue work was due, but [count] pending pair summaries were written ([MemoryPairSummaries]). */
    data class PairSummaries(val count: Int) : MemoryConsolidationResult
}

class MemoryConsolidator(
    private val store: MemoryStore,
    private val manager: MemoryManagerAgent,
    private val policy: MemoryConsolidationPolicy = MemoryConsolidationPolicy(),
    /** The on-device summarizer chain for the episode summary tree ([MemorySummaryTree]). */
    private val summarizer: MemorySummarizerChain = MemorySummarizerChain(),
    /**
     * With an embedder, association neighbourhoods also draw on memories anywhere in the bank that
     * mean the same thing without sharing a word, not only lexical neighbours.
     */
    private val embedder: TextEmbedder? = null,
) {
    /** Node text is immutable, so each node is tokenized once for neighborhood search. */
    private val neighborhoodTerms = hashMapOf<MemoryNodeId, Set<String>>()

    /**
     * Whole-bank similarity index over memory text; node text is immutable, so each is embedded once. The index is held here;
     * a model's vectors under it are saved in the bank ([neighborhoodVectors]), so a restart rebuilds it without embedding again.
     */
    private var neighborhoodIndex: VectorIndex? = null

    /** The embedding space [neighborhoodIndex] holds. */
    private var neighborhoodSpace: String? = null

    /** Episodes whose contrast step has been committed by this instance (the step is idempotent anyway). */
    private val registeredEpisodes = hashSetOf<MemoryEpisodeId>()

    /** Episodes whose summary tree has been committed (or found) by this instance. */
    private val outlinedEpisodes = hashSetOf<MemoryEpisodeId>()

    /**
     * Processes at most one manager packet. Priority-next entries preempt ordinary backlog between
     * packets; entries at the same priority remain FIFO by sequence. An entry that has failed
     * [MemoryConsolidationPolicy.maxAttempts] times is parked and skipped, so one permanent failure
     * cannot hold the head of the queue forever.
     */
    suspend fun processNext(nowEpochMillis: Long): MemoryConsolidationResult {
        while (true) {
            val snapshot = store.read()
            val entry = snapshot.queue
                .asSequence()
                .filter { it.status != MemoryQueueStatus.Complete && !it.isParked() }
                .sortedWith(
                    compareByDescending<MemoryQueueEntry> { it.priority.ordinal }
                        .thenBy { it.sequence },
                )
                .firstOrNull()
                ?: return MemoryConsolidationResult.Idle

            // Deterministic contrast step, once the episode's memories are associated and before similar memories are
            // consolidated: divergence markers and the variant register, written by code for every engine.
            if (entry.stage == MemoryConsolidationStage.Consolidation && entry.episodeId !in registeredEpisodes) {
                val register = contrastStep(entry.episodeId, nowEpochMillis)
                if (register.nodesToAdd.isEmpty() && register.edgesToAdd.isEmpty()) {
                    registeredEpisodes += entry.episodeId
                } else if (store.commit(snapshot.revision, register)) {
                    registeredEpisodes += entry.episodeId
                }
                continue
            }

            // The episode's top-down summary tree, once, after the contrast step.
            // Deterministic apart from an optional model clerk.
            if (entry.stage == MemoryConsolidationStage.Consolidation && entry.episodeId !in outlinedEpisodes) {
                val tree = MemorySummaryTree.mutationFor(snapshot, entry.episodeId, nowEpochMillis, summarizer)
                if (tree.nodesToAdd.isEmpty() || store.commit(snapshot.revision, tree)) outlinedEpisodes += entry.episodeId
                continue
            }

            // Consolidation: each group of similar memories becomes one text made from all of them. It needs no clerk and leaves
            // nothing half done, so the entry finishes with it.
            if (entry.stage == MemoryConsolidationStage.Consolidation) {
                val similar = consolidateSimilar(snapshot, entry, nowEpochMillis)
                val completed = entry.copy(
                    stage = MemoryConsolidationStage.Complete,
                    cursor = 0,
                    part = 0,
                    status = MemoryQueueStatus.Complete,
                    attempt = 0,
                    lastError = null,
                )
                if (
                    store.commit(
                        snapshot.revision,
                        MemoryStoreMutation(nodesToAdd = similar.nodesToAdd, edgesToAdd = similar.edgesToAdd, queueUpserts = listOf(completed)),
                    )
                ) {
                    return MemoryConsolidationResult.Completed(entry.id)
                }
                continue
            }

            if (entry.stage == MemoryConsolidationStage.Complete) {
                val completed = entry.copy(status = MemoryQueueStatus.Complete, lastError = null)
                if (store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(completed)))) {
                    return MemoryConsolidationResult.Completed(entry.id)
                }
                continue
            }

            val plan = try {
                buildPacket(snapshot, entry)
            } catch (failure: IllegalArgumentException) {
                val reason = failure.message ?: "Oversized memory work item prevented packet construction"
                markFailed(entry, reason)
                return MemoryConsolidationResult.Failed(entry.id, entry.stage, reason)
            }
            if (plan == null) {
                val advanced = entry.copy(
                    stage = entry.stage.next(),
                    cursor = 0,
                    part = 0,
                    status = MemoryQueueStatus.Pending,
                    lastError = null,
                )
                store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(advanced)))
                continue
            }

            val processing = entry.copy(status = MemoryQueueStatus.Processing, lastError = null)
            if (!store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(processing)))) {
                continue
            }

            val validated = try {
                manager.process(plan.packet)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                val reason = failure.message ?: failure::class.simpleName ?: "Memory manager failed"
                return failed(processing, reason, failure.retryAfterHintMillis())
            }

            try {
                validateBatch(entry.stage, plan, validated)
            } catch (failure: Throwable) {
                val reason = failure.message ?: "Invalid memory mutation batch"
                return failed(processing, reason)
            }

            // Valid time is the engine's: an extracted memory became true when its source says it happened.
            val batch = validated.copy(nodesToAdd = MemoryValidTime.stampExtracted(snapshot, validated.nodesToAdd))

            while (true) {
                val latest = store.read()
                val current = latest.queue.firstOrNull { it.id == entry.id }
                    ?: error("Memory queue entry ${entry.id.value} disappeared")
                if (current.stage != entry.stage) break

                val nextEntry = when {
                    plan.hasMore -> current.copy(
                        cursor = current.cursor + plan.consumed,
                        part = plan.nextPart,
                        status = MemoryQueueStatus.Pending,
                        attempt = 0,
                        lastError = null,
                    )
                    else -> current.copy(
                        stage = current.stage.next(),
                        cursor = 0,
                        part = 0,
                        status = MemoryQueueStatus.Pending,
                        attempt = 0,
                        lastError = null,
                    )
                }

                if (
                    store.commit(
                        expectedRevision = latest.revision,
                        mutation = MemoryStoreMutation(
                            sectionsToAdd = batch.sectionsToAdd,
                            nodesToAdd = batch.nodesToAdd,
                            edgesToAdd = batch.edgesToAdd,
                            queueUpserts = listOf(nextEntry),
                        ),
                    )
                ) {
                    return MemoryConsolidationResult.Applied(
                        queueId = entry.id,
                        stage = entry.stage,
                        itemCount = plan.packet.items.size,
                    )
                }
            }
        }
    }

    /** The Rust-owned mirror of what the store reads, when the own bank has no file of its own (an in-memory or settings store, which only tests build). */
    private var mirror: NativeBankMirror? = null

    /**
     * The file of the one bank this consolidator works on ([MemoryStore.physicalBanks], which the app's wrappers hand on). A store that reads more
     * than one bank (a workflow with ancestors) or whose bank has no file is given a Rust-owned mirror of everything it reads, brought up to date
     * ([NativeBankMirror]): the own file alone does not hold the inherited memories. The
     * contrast step and the consolidation of similar memories are Rust's over that file; a native core that is missing or refuses the call throws
     * [com.hereliesaz.geministrator.NativeCoreUnavailable], and there is no fallback.
     */
    private suspend fun nativePath(): String {
        store.physicalBanks().singleOrNull()?.store?.bankFilePath?.let { return it }
        val current = mirror ?: NativeBankMirror(store).also { mirror = it }
        return current.path()
    }

    /** The contrast step for [episodeId] (docs/RUST-MEMORY-SWITCHOVER.md, slice 5: `consolidate_contrast`). */
    private suspend fun contrastStep(episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryStoreMutation {
        val batch = checkNotNull(consolidateContrastNatively(nativePath(), episodeId, nowEpochMillis)) { "The native core has the contrast step" }
        return MemoryStoreMutation(sectionsToAdd = batch.sectionsToAdd, nodesToAdd = batch.nodesToAdd, edgesToAdd = batch.edgesToAdd)
    }

    /**
     * One memory for those that can be said as one, linked to them (`consolidate_similar`). A memory of an episode whose own stages are
     * unfinished waits until they are, so nothing is made from part of a session. The vectors choose the sentence, so the core is asked
     * again with the ones it lacks until it lacks none; if they cannot be made it chooses without them.
     */
    private suspend fun consolidateSimilar(snapshot: MemorySnapshot, entry: MemoryQueueEntry, nowEpochMillis: Long): MemoryMutationBatch {
        val unfinished = snapshot.queue
            .filter { it.status != MemoryQueueStatus.Complete && it.id != entry.id }
            .mapTo(linkedSetOf()) { it.episodeId }
        val projectId = snapshot.episodes.firstOrNull { it.id == entry.episodeId }?.projectId
        // Without the dictionary and the tagger only sentences that share words are made one.
        runCatchingCancellable { MemoryLanguage.load() }
        val path = nativePath()
        fun pass(vectors: Map<String, FloatArray>?): SimilarConsolidated =
            checkNotNull(consolidateSimilarNatively(path, unfinished, projectId, policy, nowEpochMillis, vectors)) { "The native core consolidates" }

        val embedder = embedder ?: return pass(null).batch
        val vectors = hashMapOf<String, FloatArray>()
        var space: String? = null
        while (true) {
            val made = pass(vectors)
            if (made.wanted.isEmpty()) return made.batch
            val fresh = runCatchingCancellable { embedder.embed(made.wanted) }.getOrNull()
            if (fresh == null || fresh.size != made.wanted.size) return pass(null).batch
            // Vectors of two spaces never meet: when a model falls back, those it made are asked for again.
            if (space != null && space != embedder.space) vectors.clear()
            space = embedder.space
            made.wanted.zip(fresh).toMap(vectors)
        }
    }

    private fun MemoryQueueEntry.isParked(): Boolean =
        status == MemoryQueueStatus.Failed && attempt >= policy.maxAttempts

    private suspend fun failed(entry: MemoryQueueEntry, reason: String, retryAfterMillis: Long? = null): MemoryConsolidationResult {
        markFailed(entry, reason)
        return MemoryConsolidationResult.Failed(entry.id, entry.stage, reason, retryAfterMillis)
    }

    private suspend fun markFailed(entry: MemoryQueueEntry, reason: String) {
        while (true) {
            val snapshot = store.read()
            val current = snapshot.queue.firstOrNull { it.id == entry.id } ?: return
            if (current.stage != entry.stage) return
            val failed = current.copy(
                status = MemoryQueueStatus.Failed,
                attempt = current.attempt + 1,
                lastError = reason.take(1_000),
            )
            if (store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(failed)))) return
        }
    }

    private suspend fun buildPacket(snapshot: MemorySnapshot, entry: MemoryQueueEntry): PacketPlan? {
        val episode = snapshot.episodes.firstOrNull { it.id == entry.episodeId }
            ?: error("Memory episode ${entry.episodeId.value} is missing")

        val allItems = when (entry.stage) {
            MemoryConsolidationStage.Sectioning -> episode.chunks.map(MemorySourceChunk::asWorkItem)
            MemoryConsolidationStage.Salience -> snapshot.sections
                .filter { it.episodeId == entry.episodeId }
                .sortedBy(MemorySection::ordinal)
                .map(MemorySection::asWorkItem)
            MemoryConsolidationStage.Tags -> store.episodeNodes(entry.episodeId, setOf(MemoryNodeKind.Context))
                .map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Phrases -> store.episodeNodes(
                entry.episodeId,
                setOf(MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag),
            ).map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Summaries -> store.episodeNodes(entry.episodeId, setOf(MemoryNodeKind.Context))
                .map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Categories -> store.episodeNodes(entry.episodeId, setOf(MemoryNodeKind.Summary))
                .map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Associations -> store.episodeNodes(
                entry.episodeId,
                MemoryNodeKind.CLERK_MEMORY_KINDS,
            ).map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Consolidation,
            MemoryConsolidationStage.Complete,
            -> emptyList()
        }

        // Phrases pair a verb with its object. A stage too large for one packet must not be cut between the two.
        if (entry.stage == MemoryConsolidationStage.Phrases && !(entry.cursor == 0 && fits(entry, allItems))) {
            return pairedPacket(entry, allItems)
        }
        if (entry.cursor >= allItems.size) return null
        val candidate = allItems.boundedSlice(entry.cursor, policy.maxPacketItems, policy.maxPacketChars)
        if (candidate.isEmpty()) return null
        // Sized to what the stage's clerks will actually accept, not only by item count and text
        // length: the longest fitting prefix goes now, the rest starts the next packet.
        var selected = fitPrefix(entry, candidate)
        var packetKey = "${entry.stage.name.lowercase()}-${entry.cursor}"
        var partCount = 1
        if (selected.isEmpty()) {
            // One item alone is over budget: send it in paragraph parts, one part per packet.
            val item = allItems[entry.cursor]
            val parts = splitToFit(entry, item)
            partCount = parts.size
            require(entry.part < partCount) {
                "Memory work item ${item.id} has ${parts.size} parts; queue cursor points at part ${entry.part}"
            }
            selected = listOf(parts[entry.part])
            packetKey += "-part${entry.part}"
        }
        val lastPart = entry.part >= partCount - 1
        val remainingChars = (policy.maxPacketChars - selected.sumOf { it.text.length }).coerceAtLeast(0)
        val remainingItems = (policy.maxPacketItems - selected.size).coerceAtLeast(0)
        val neighborhood = if (
            entry.stage == MemoryConsolidationStage.Associations &&
            remainingChars > 0 &&
            remainingItems > 0
        ) {
            if (neighborhoodTerms.size > MAX_CACHED_TERMS) neighborhoodTerms.clear()
            store.relatedNeighborhoodKeyed(
                episodeId = entry.episodeId,
                needles = selected,
                maxItems = remainingItems,
                maxChars = remainingChars,
                termsOf = { node -> neighborhoodTerms.getOrPut(node.id) { node.text.memoryTerms().toSet() } },
                similarity = semanticNeighbours(snapshot, selected, remainingItems),
            )
        } else {
            emptyList()
        }

        return PacketPlan(
            packet = MemoryWorkPacket(
                queueId = entry.id,
                episodeId = entry.episodeId,
                stage = entry.stage,
                packetKey = packetKey,
                items = selected,
                neighborhood = neighborhood,
                instruction = instructionFor(entry.stage),
            ),
            consumed = if (partCount > 1) (if (lastPart) 1 else 0) else selected.size,
            hasMore = !lastPart || entry.cursor + selected.size < allItems.size,
            nextPart = if (lastPart) 0 else entry.part + 1,
        )
    }

    /**
     * The memories across the whole bank nearest the packet's items, by similarity; none is left out for being less alike. New memories are embedded into the persistent index as they appear;
     * past [HNSW_THRESHOLD] the index is rebuilt as HNSW.
     */
    private suspend fun semanticNeighbours(
        snapshot: MemorySnapshot,
        needles: List<MemoryWorkItem>,
        maxItems: Int,
    ): Map<MemoryNodeId, Float> {
        val embedder = embedder ?: return emptyMap()
        val text = needles.joinToString("\n") { it.text }
        if (text.isBlank()) return emptyMap()
        val memories = snapshot.nodes.filter { it.kind.isClerkMemory }
        val index = updatedNeighborhoodIndex(embedder, memories) ?: return emptyMap()
        val query = embedder.embed(listOf(text)).single()
        if (query.size != index.dimension || neighborhoodSpace != embedder.space) {
            neighborhoodIndex = null
            return emptyMap()
        }
        // Over-fetch: the neighbourhood filters out the packet's own episode.
        return index.search(query, maxItems * 4 + needles.size)
            .filter { it.score > 0f }
            .associate { MemoryNodeId(it.id) to it.score }
    }

    /**
     * [neighborhoodIndex] brought up to date with [memories]: new memories embedded into it, or a
     * rebuild when the embedder's space changed (first use, or a model falling back mid-call) or the
     * bank outgrew exact search.
     */
    private suspend fun updatedNeighborhoodIndex(embedder: TextEmbedder, memories: List<MemoryNode>): VectorIndex? {
        if (memories.isEmpty()) return neighborhoodIndex.takeIf { neighborhoodSpace == embedder.space }
        val current = neighborhoodIndex.takeIf { neighborhoodSpace == embedder.space }
        val fresh = if (current == null) memories else memories.filter { it.id.value !in current }
        if (fresh.isEmpty()) return current
        val spaceBefore = embedder.space
        val vectors = neighborhoodVectors(embedder, fresh)
        val index = if (current != null && embedder.space == spaceBefore &&
            !(current is FlatVectorIndex && current.size + fresh.size > HNSW_THRESHOLD)
        ) {
            current.also { vectors.forEachIndexed { i, v -> it.upsert(fresh[i].id.value, v) } }
        } else {
            val all = if (current == null && embedder.space == spaceBefore) vectors else neighborhoodVectors(embedder, memories)
            val rebuilt: VectorIndex = if (memories.size > HNSW_THRESHOLD) HnswVectorIndex(embedder.dimension) else FlatVectorIndex(embedder.dimension)
            all.forEachIndexed { i, v -> rebuilt.upsert(memories[i].id.value, v) }
            rebuilt
        }
        neighborhoodIndex = index
        neighborhoodSpace = embedder.space
        return index
    }

    /**
     * The vectors of [memories] in [embedder]'s space, in order. A model's vector is read from the bank where one was saved
     * for the same text, and is made and saved where none was; the table is the one recall fills, so each uses the other's.
     * The built-in hashing embedder is cheap and is never saved. If the space changes part way (a model falling back),
     * everything is embedded again and nothing further is saved: the caller compares the space before and after.
     */
    private suspend fun neighborhoodVectors(embedder: TextEmbedder, memories: List<MemoryNode>): List<FloatArray> {
        val cache = store.vectors
        if (cache == null || embedder.id.startsWith(NativeBackedMemoryTool.HASHING_ID)) return embedder.embed(memories.map { it.text })
        val space = embedder.space
        val result = ArrayList<FloatArray>(memories.size)
        for (chunk in memories.chunked(SAVED_VECTOR_CHUNK)) {
            val saved = runCatchingCancellable { cache.fetchHashed(space, chunk.map { it.id.value }) }.getOrDefault(emptyMap())
            val usable = HashMap<MemoryNodeId, FloatArray>()
            chunk.forEach { node ->
                val stored = saved[node.id.value] ?: return@forEach
                if (stored.textHash == node.text.hashCode() && stored.vector.size == embedder.dimension) usable[node.id] = stored.vector
            }
            val missing = chunk.filter { it.id !in usable }
            if (missing.isNotEmpty()) {
                val made = embedder.embed(missing.map { it.text })
                if (embedder.space != space) return embedder.embed(memories.map { it.text })
                missing.forEachIndexed { i, node -> usable[node.id] = made[i] }
                // A cache of work: a bank that cannot take it (a shared, read-only one) only costs the next start.
                runCatchingCancellable {
                    cache.save(space, missing.mapIndexed { i, node -> StoredVector(node.id.value, node.text.hashCode(), made[i]) })
                }.onSuccess { NativeVectorsEpoch.saved() }
            }
            chunk.forEach { result += usable.getValue(it.id) }
        }
        return result
    }

    private fun validateBatch(
        stage: MemoryConsolidationStage,
        plan: PacketPlan,
        batch: MemoryMutationBatch,
    ) {
        require(plan.packet.items.size + plan.packet.neighborhood.size <= policy.maxPacketItems) {
            "Memory work packet exceeded its item budget"
        }
        require(
            plan.packet.items.sumOf { it.text.length } + plan.packet.neighborhood.sumOf { it.text.length } <=
                policy.maxPacketChars,
        ) { "Memory work packet exceeded its character budget" }

        val visibleNodeIds = (plan.packet.items + plan.packet.neighborhood)
            .filter { it.kind.startsWith("node:") }
            .mapTo(hashSetOf()) { MemoryNodeId(it.id) }
        val proposedNodeIds = batch.nodesToAdd.mapTo(hashSetOf(), MemoryNode::id)
        val legalEdgeEndpoints = visibleNodeIds + proposedNodeIds
        require(batch.edgesToAdd.all { it.from in legalEdgeEndpoints && it.to in legalEdgeEndpoints }) {
            "Memory manager attempted to link a node outside its bounded packet"
        }

        require(batch.nodesToAdd.all { plan.packet.episodeId in it.sourceEpisodeIds }) {
            "New memory nodes must preserve their source episode"
        }

        when (stage) {
            MemoryConsolidationStage.Sectioning -> {
                require(batch.nodesToAdd.isEmpty() && batch.edgesToAdd.isEmpty())
                val visibleChunks = plan.packet.items.mapTo(hashSetOf()) { MemoryChunkId(it.id) }
                require(batch.sectionsToAdd.all { section ->
                    section.episodeId == plan.packet.episodeId &&
                        section.sourceChunkIds.isNotEmpty() &&
                        section.sourceChunkIds.all { it in visibleChunks }
                }) { "Memory sections must point only to chunks in their packet" }
            }
            MemoryConsolidationStage.Salience -> {
                require(batch.sectionsToAdd.isEmpty() && batch.edgesToAdd.isEmpty())
                val visibleSections = plan.packet.items.mapTo(hashSetOf()) { MemorySectionId(it.id) }
                require(batch.nodesToAdd.all {
                    it.kind == MemoryNodeKind.Context &&
                        it.sourceSectionIds.isNotEmpty() &&
                        it.sourceSectionIds.all { sectionId -> sectionId in visibleSections }
                }) { "Context memories must retain direct evidence-section provenance" }
            }
            MemoryConsolidationStage.Tags -> validateSemanticStage(
                batch,
                setOf(MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag),
                setOf(MemoryRelationKind.Indexes),
            )
            MemoryConsolidationStage.Phrases -> validateSemanticStage(
                batch,
                setOf(MemoryNodeKind.Phrase),
                setOf(MemoryRelationKind.Composes),
            )
            MemoryConsolidationStage.Summaries -> validateSemanticStage(
                batch,
                setOf(MemoryNodeKind.Summary),
                setOf(MemoryRelationKind.Summarizes),
            )
            MemoryConsolidationStage.Categories -> validateSemanticStage(
                batch,
                setOf(MemoryNodeKind.Category),
                setOf(MemoryRelationKind.Categorizes),
            )
            MemoryConsolidationStage.Associations -> {
                require(batch.sectionsToAdd.isEmpty() && batch.nodesToAdd.isEmpty())
                require(batch.edgesToAdd.all {
                    it.relation == MemoryRelationKind.SimilarTo ||
                        it.relation == MemoryRelationKind.AssociatedWith
                }) { "Association clerks may create only neutral similarity/association edges" }
            }
            MemoryConsolidationStage.Consolidation, MemoryConsolidationStage.Complete -> error("This stage has no clerk")
        }
    }

    private fun validateSemanticStage(
        batch: MemoryMutationBatch,
        allowedKinds: Set<MemoryNodeKind>,
        allowedRelations: Set<MemoryRelationKind>,
    ) {
        require(batch.sectionsToAdd.isEmpty())
        require(batch.nodesToAdd.all { it.kind in allowedKinds })
        require(batch.edgesToAdd.all { it.relation in allowedRelations })
    }

    private fun probe(entry: MemoryQueueEntry, items: List<MemoryWorkItem>) = MemoryWorkPacket(
        queueId = entry.id,
        episodeId = entry.episodeId,
        stage = entry.stage,
        packetKey = "${entry.stage.name.lowercase()}-${entry.cursor}-part${entry.part}",
        items = items,
        instruction = instructionFor(entry.stage),
    )

    /**
     * The next Phrases packet of a stage that does not fit one: as many whole units ([verbObjectUnits]) as the clerk accepts, each tag once. The
     * queue cursor counts units here.
     */
    private fun pairedPacket(entry: MemoryQueueEntry, tags: List<MemoryWorkItem>): PacketPlan? {
        val units = verbObjectUnits(entry, tags)
        if (entry.cursor >= units.size) return null
        var selected = units[entry.cursor]
        var used = 1
        while (entry.cursor + used < units.size) {
            val next = (selected + units[entry.cursor + used]).distinctBy(MemoryWorkItem::id)
            if (!fits(entry, next)) break
            selected = next
            used += 1
        }
        var packetKey = "${entry.stage.name.lowercase()}-${entry.cursor}"
        var partCount = 1
        // Only a lone tag can be over budget here: a pair that does not fit was never made one unit.
        if (!fits(entry, selected)) {
            val parts = splitToFit(entry, selected.single())
            partCount = parts.size
            require(entry.part < partCount) {
                "Memory work item ${selected.single().id} has ${parts.size} parts; queue cursor points at part ${entry.part}"
            }
            selected = listOf(parts[entry.part])
            packetKey += "-part${entry.part}"
        }
        val lastPart = entry.part >= partCount - 1
        return PacketPlan(
            packet = MemoryWorkPacket(
                queueId = entry.id,
                episodeId = entry.episodeId,
                stage = entry.stage,
                packetKey = packetKey,
                items = selected,
                instruction = instructionFor(entry.stage),
            ),
            consumed = if (partCount > 1) (if (lastPart) 1 else 0) else used,
            hasMore = !lastPart || entry.cursor + used < units.size,
            nextPart = if (lastPart) 0 else entry.part + 1,
        )
    }

    /**
     * [tags] as the pieces a packet may not divide: each thing a verb's tag is said of ([TAG_OBJECTS]) with that verb, when the two fit a
     * packet, and alone every tag that is in no such pair, so each tag is still sent. The tag of a thing is the one from the same section,
     * or any with the same words when it is named in an earlier one, as the clerk finds it.
     */
    private fun verbObjectUnits(entry: MemoryQueueEntry, tags: List<MemoryWorkItem>): List<List<MemoryWorkItem>> {
        val nouns = tags.filter { it.kind == "node:${MemoryNodeKind.NounTag.name}" }
            .mapNotNull { noun -> noun.metadata[TAG_KEY]?.let { it to noun } }
            .groupBy({ it.first }, { it.second })
        fun sections(tag: MemoryWorkItem) = tag.metadata["sourceSectionIds"].orEmpty().split(',')
        fun list(tag: MemoryWorkItem, key: String) = tag.metadata[key]?.split(TAG_LIST_SEPARATOR).orEmpty()
        val pairs = tags.filter { it.kind == "node:${MemoryNodeKind.VerbTag.name}" }.flatMap { verb ->
            val own = sections(verb)
            val places = list(verb, TAG_PLACES)
            list(verb, TAG_OBJECTS).mapIndexedNotNull { at, key ->
                val section = places.getOrNull(at)?.toIntOrNull()?.let(own::getOrNull)
                val named = nouns[key].orEmpty()
                val noun = named.firstOrNull { section in sections(it) } ?: named.firstOrNull() ?: return@mapIndexedNotNull null
                listOf(noun, verb).takeIf { fits(entry, it) }
            }
        }
        val paired = pairs.flatten().mapTo(HashSet()) { it.id }
        return pairs + tags.filter { it.id !in paired }.map(::listOf)
    }

    private fun fits(entry: MemoryQueueEntry, items: List<MemoryWorkItem>): Boolean =
        items.size <= policy.maxPacketItems &&
            items.sumOf { it.text.length } <= policy.maxPacketChars &&
            manager.fitsInput(probe(entry, items))

    /** The longest prefix of [items] the stage accepts; empty when even the first item alone does not fit. */
    private fun fitPrefix(entry: MemoryQueueEntry, items: List<MemoryWorkItem>): List<MemoryWorkItem> {
        var end = items.size
        while (end > 0 && !fits(entry, items.subList(0, end))) end -= 1
        return items.subList(0, end).toList()
    }

    /**
     * Splits one item that alone exceeds its stage's budget into ordered parts that each fit; together they are its text. Parts keep the
     * item's id and kind (so provenance and edges still name the real source) and carry [MEMORY_PART] = "i/n". Deterministic for a given
     * item and budget, so a resumed entry sees the same parts.
     */
    private fun splitToFit(entry: MemoryQueueEntry, item: MemoryWorkItem): List<MemoryWorkItem> {
        var limit = item.text.length
        while (limit >= MIN_PART_CHARS) {
            val texts = slices(item.text, limit)
            val parts = texts.mapIndexed { index, text ->
                item.copy(text = text, metadata = item.metadata + (MEMORY_PART to "${index + 1}/${texts.size}"))
            }
            if (parts.size > 1 && parts.all { fits(entry, listOf(it)) }) return parts
            limit = limit * 3 / 4
        }
        throw IllegalArgumentException(
            "Memory work item ${item.id} cannot fit the ${entry.stage} input budget even split into parts; " +
                "its id, kind and metadata alone exceed it",
        )
    }

    private data class PacketPlan(
        val packet: MemoryWorkPacket,
        val consumed: Int,
        val hasMore: Boolean,
        val nextPart: Int = 0,
    )
}

private fun MemoryConsolidationStage.next(): MemoryConsolidationStage = when (this) {
    MemoryConsolidationStage.Sectioning -> MemoryConsolidationStage.Salience
    MemoryConsolidationStage.Salience -> MemoryConsolidationStage.Tags
    MemoryConsolidationStage.Tags -> MemoryConsolidationStage.Phrases
    MemoryConsolidationStage.Phrases -> MemoryConsolidationStage.Summaries
    MemoryConsolidationStage.Summaries -> MemoryConsolidationStage.Categories
    MemoryConsolidationStage.Categories -> MemoryConsolidationStage.Associations
    MemoryConsolidationStage.Associations -> MemoryConsolidationStage.Consolidation
    MemoryConsolidationStage.Consolidation -> MemoryConsolidationStage.Complete
    MemoryConsolidationStage.Complete -> MemoryConsolidationStage.Complete
}

private fun MemorySessionEnvelope.episodeId(): MemoryEpisodeId = MemoryEpisodeId(
    // Collective deposits are host-assigned unique utterances, not a hash of mutable text.
    // Recovery after queue commit but before journal removal must address the exact same episode.
    if (workflowRunId?.startsWith("archive:") == true &&
        sourceSessionId.startsWith("$workflowRunId:message:") && sequence == 1) {
        "episode-archive-$sourceSessionId"
    } else if (workflowRunId?.startsWith("collective:") == true &&
        sourceSessionId.startsWith("$workflowRunId:turn:") && sequence == 1) {
        "episode-collective-$sourceSessionId"
    } else {
        "episode-${closedAtEpochMillis}-${sourceSessionId.hashCode().toString(16)}" + if (sequence > 0) "-$sequence" else ""
    },
)

private fun MemoryBankRequest.episodeId(sequence: Long): MemoryEpisodeId = MemoryEpisodeId(
    "episode-bank-$bankedAtEpochMillis-$sequence",
)

private fun MemorySessionEnvelope.toEpisode(
    episodeId: MemoryEpisodeId,
    maxChunkChars: Int,
): MemoryEpisode {
    val source = buildList {
        // The prompt goes into memory once, with a session's first envelope; later pieces of the same session do not repeat it.
        if (sequence == 0) add(MemorySessionPart(MemorySourceKind.UserPrompt, "User prompt", userPrompt))
        addAll(parts)
    }
    var ordinal = 0
    val chunks = buildList {
        source.forEachIndexed { partIndex, part ->
            slices(part.text, maxChunkChars).forEachIndexed { pieceIndex, piece ->
                add(
                    MemorySourceChunk(
                        id = MemoryChunkId("${episodeId.value}:chunk:$partIndex:$pieceIndex"),
                        episodeId = episodeId,
                        ordinal = ordinal++,
                        kind = part.kind,
                        label = part.label,
                        text = piece,
                        recalled = part.recalled,
                    ),
                )
            }
        }
    }
    return MemoryEpisode(
        id = episodeId,
        sourceSessionId = sourceSessionId,
        projectId = projectId,
        workflowRunId = workflowRunId,
        workflowDefinitionId = workflowDefinitionId,
        taskRunId = taskRunId,
        taskDefinitionId = taskDefinitionId,
        roleId = roleId,
        userPrompt = userPrompt,
        chunks = chunks,
        createdAtEpochMillis = closedAtEpochMillis,
        occurredAtEpochMillis = occurredAtEpochMillis,
    )
}

private fun MemoryBankRequest.toEpisode(
    episodeId: MemoryEpisodeId,
    maxChunkChars: Int,
): MemoryEpisode {
    val chunks = slices(text, maxChunkChars).mapIndexed { index, piece ->
        MemorySourceChunk(
            id = MemoryChunkId("${episodeId.value}:chunk:0:$index"),
            episodeId = episodeId,
            ordinal = index,
            kind = sourceKind,
            label = label,
            text = piece,
            recalled = recalled,
        )
    }
    return MemoryEpisode(
        id = episodeId,
        sourceSessionId = sourceSessionId,
        projectId = scope.projectId,
        workflowRunId = scope.workflowRunId,
        workflowDefinitionId = scope.workflowDefinitionId,
        taskRunId = scope.taskRunId,
        taskDefinitionId = scope.taskDefinitionId,
        roleId = scope.roleId,
        userPrompt = text,
        chunks = chunks,
        createdAtEpochMillis = bankedAtEpochMillis,
        occurredAtEpochMillis = occurredAtEpochMillis,
    )
}

/** Metadata key on a work item that is one part ("i/n") of a source item too large for one packet. */
const val MEMORY_PART = "memory.part"

private const val MIN_PART_CHARS = 16

/**
 * [text] in consecutive slices of about [limit] characters, cut after a paragraph, else a line, a sentence or a word: together they are
 * exactly the text. No slice is blank (white space goes with what it is next to), and none ends inside a character. Blank text has none.
 */
internal fun slices(text: String, limit: Int): List<String> {
    if (text.isBlank()) return emptyList()
    val out = mutableListOf<String>()
    var pending = ""
    var start = 0
    while (start < text.length) {
        val end = if (text.length - start <= limit) text.length else cutBefore(text, start, start + limit)
        val slice = pending + text.substring(start, end)
        pending = ""
        when {
            slice.isNotBlank() -> out += slice
            out.isEmpty() -> pending = slice
            else -> out[out.lastIndex] += slice
        }
        start = end
    }
    return out
}

private val CUTS = listOf("\n\n", "\n", ". ", "! ", "? ", " ")

private fun cutBefore(text: String, start: Int, end: Int): Int {
    for (cut in CUTS) {
        val at = text.lastIndexOf(cut, end - cut.length)
        if (at > start + (end - start) / 2) return at + cut.length
    }
    return when {
        !text[end - 1].isHighSurrogate() -> end
        end - 1 > start -> end - 1
        else -> end + 1
    }
}

private fun List<MemoryWorkItem>.boundedSlice(
    start: Int,
    maxItems: Int,
    maxChars: Int,
): List<MemoryWorkItem> {
    val result = mutableListOf<MemoryWorkItem>()
    var chars = 0
    var index = start
    while (index < size && result.size < maxItems) {
        val item = this[index]
        // An item over the limit on its own is still returned (alone); the caller splits it into parts.
        if (result.isNotEmpty() && chars + item.text.length > maxChars) break
        result += item
        chars += item.text.length
        index += 1
    }
    return result
}

private fun MemorySourceChunk.asWorkItem() = MemoryWorkItem(
    id = id.value,
    kind = "source:${kind.name}",
    text = text,
    metadata = mapOf("label" to label, "ordinal" to ordinal.toString()),
)

private fun MemorySection.asWorkItem() = MemoryWorkItem(
    id = id.value,
    kind = "section",
    text = text,
    metadata = metadata + ("ordinal" to ordinal.toString()),
)

private fun MemoryNode.asWorkItem() = MemoryWorkItem(
    id = id.value,
    kind = "node:${kind.name}",
    text = text,
    metadata = metadata + mapOf(
        "salience" to salience.toString(),
        "confidence" to confidence.toString(),
        "sourceEpisodeIds" to sourceEpisodeIds.joinToString(",") { it.value },
        "sourceSectionIds" to sourceSectionIds.joinToString(",") { it.value },
    ),
)

/**
 * The memories of [kinds] that came from [episodeId], in stage order. Read by key from [MemoryStore.nodesInEpisode]: the episode's own
 * memories, never the bank (docs/architecture/BOUNDED_MEMORY.md).
 */
internal suspend fun MemoryStore.episodeNodes(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> =
    nodesInEpisode(episodeId, kinds).inStageOrder()

private fun List<MemoryNode>.inStageOrder(): List<MemoryNode> =
    sortedWith(compareBy<MemoryNode> { it.kind.ordinal }.thenBy { it.createdAtEpochMillis }.thenBy { it.id.value })

private const val MAX_CACHED_TERMS = 200_000

/** Memories whose saved vectors are read, made and saved together. */
private const val SAVED_VECTOR_CHUNK = 1_000

private class Neighbour(val node: MemoryNode, val sameKind: Boolean, val overlap: Int, val similarity: Float)

/**
 * The neighbourhood of a packet, read by key: the candidates are the clerk-made memories that hold one of the packet's words in the word index
 * (`memory_term`, a superset of a memory's text words) or are in [similarity], in bank order, and they are ranked here. A memory outside that list shares no text word with the packet and has no similarity, so it never ranks.
 */
internal suspend fun MemoryStore.relatedNeighborhoodKeyed(
    episodeId: MemoryEpisodeId,
    needles: List<MemoryWorkItem>,
    maxItems: Int,
    maxChars: Int,
    termsOf: (MemoryNode) -> Set<String> = { it.text.memoryTerms().toSet() },
    similarity: Map<MemoryNodeId, Float> = emptyMap(),
): List<MemoryWorkItem> {
    val terms = needles.flatMap { it.text.memoryTerms() }.toSet()
    if ((terms.isEmpty() && similarity.isEmpty()) || maxItems <= 0 || maxChars <= 0) return emptyList()
    val found = relatedCandidates(terms, similarity.keys)
    // Same-kind memories come first: the programmatic linker links only those, and only they can
    // later be consolidated together. Other kinds fill the remaining slots for linkers that relate
    // across kinds (embeddings).
    val kinds = needles.mapTo(hashSetOf()) { it.kind }
    var chars = 0
    val candidates = found
        .asSequence()
        .filter { episodeId !in it.sourceEpisodeIds }
        .map { node ->
            val candidateTerms = termsOf(node)
            Neighbour(node, "node:${node.kind.name}" in kinds, terms.count { it in candidateTerms }, similarity[node.id] ?: 0f)
        }
        .filter { it.overlap > 0 || it.similarity > 0f }
        .toList()
    // Within each kind group, shared words and similarity are fused by reciprocal rank, so a
    // meaning-only neighbour can rank beside a lexical one without either scale dominating.
    val overlapRank = candidates.sortedByDescending { it.overlap }.withIndex().associate { (i, n) -> n.node.id to i }
    val similarityRank = candidates.sortedByDescending { it.similarity }.withIndex().associate { (i, n) -> n.node.id to i }
    fun fused(n: Neighbour): Double =
        (if (n.overlap > 0) 1.0 / (10 + overlapRank.getValue(n.node.id)) else 0.0) +
            (if (n.similarity > 0f) 1.0 / (10 + similarityRank.getValue(n.node.id)) else 0.0)
    val ordered = candidates
        .sortedWith(compareByDescending<Neighbour> { it.sameKind }.thenByDescending(::fused).thenBy { it.node.id.value })
        .map { it.node.asWorkItem() }

    return buildList {
        for (item in ordered) {
            if (size >= maxItems) break
            if (isNotEmpty() && chars + item.text.length > maxChars) break
            val bounded = if (isEmpty() && item.text.length > maxChars) item.copy(text = item.text.take(maxChars)) else item
            add(bounded)
            chars += bounded.text.length
        }
    }
}

private fun instructionFor(stage: MemoryConsolidationStage): String = when (stage) {
    MemoryConsolidationStage.Sectioning ->
        "Cut these source chunks into sections. A section is a piece of one chunk, copied exactly; in order, a chunk's sections are the whole chunk."
    MemoryConsolidationStage.Salience ->
        "Create one Context node for every section, with the section as its source and its text exactly as it is. Leave none out. Salience is how much the section stands out among the others, not what it is worth."
    MemoryConsolidationStage.Tags ->
        "Tag these memories with the names, things and actions their text mentions, in the text's own words, and link each tag to the memories that say it."
    MemoryConsolidationStage.Phrases ->
        "Pair each action with what the text says it of, as a short phrase in the text's own words, linked to its tags."
    MemoryConsolidationStage.Summaries ->
        "Make summaries out of the text of these memories: each uses text from every memory it summarizes, and every memory is summarized. The words are theirs; they may be trimmed, reworded and put in another order. Add nothing of your own."
    MemoryConsolidationStage.Categories ->
        "Group these summaries by the words they share. A category's text is such a word."
    MemoryConsolidationStage.Associations ->
        "Link memories that are alike. Do not infer contradiction, truth, falsity or preference."
    MemoryConsolidationStage.Consolidation, MemoryConsolidationStage.Complete -> error("This stage has no clerk")
}

private fun String.memoryTerms(): List<String> {
    val result = mutableListOf<String>()
    val token = StringBuilder()
    lowercase().forEach { char ->
        if (char.isLetterOrDigit() || char == '_' || char == '-') {
            token.append(char)
        } else if (token.isNotEmpty()) {
            if (token.length > 1) result += token.toString()
            token.clear()
        }
    }
    if (token.length > 1) result += token.toString()
    return result.distinct()
}
