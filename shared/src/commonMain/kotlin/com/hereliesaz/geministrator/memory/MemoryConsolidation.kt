package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.net.retryAfterHintMillis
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
            snapshot.sections.isNotEmpty() || snapshot.edges.isNotEmpty() || snapshot.declinedCondensations.isNotEmpty()) return false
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

    /** A condensation cluster was declined (or kept failing) and will not be offered again. */
    data class Declined(
        val queueId: MemoryQueueId,
        val reason: String,
    ) : MemoryConsolidationResult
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

    /** Whole-bank similarity index over memory text; node text is immutable, so each is embedded once. */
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

            // Deterministic contrast step, once the episode's memories are associated and before any
            // condensation: divergence markers and the variant register, written by code for every engine.
            if (entry.stage == MemoryConsolidationStage.Condensation && entry.episodeId !in registeredEpisodes) {
                val register = contrastStep(snapshot, entry.episodeId, nowEpochMillis)
                if (register.nodesToAdd.isEmpty() && register.edgesToAdd.isEmpty()) {
                    registeredEpisodes += entry.episodeId
                } else if (store.commit(snapshot.revision, register)) {
                    registeredEpisodes += entry.episodeId
                }
                continue
            }

            // The episode's top-down summary tree, once, after the contrast step and before any
            // condensation rewrites its memories. Deterministic apart from an optional model clerk.
            if (entry.stage == MemoryConsolidationStage.Condensation && entry.episodeId !in outlinedEpisodes) {
                val tree = MemorySummaryTree.mutationFor(snapshot, entry.episodeId, nowEpochMillis, summarizer)
                if (tree.nodesToAdd.isEmpty() || store.commit(snapshot.revision, tree)) outlinedEpisodes += entry.episodeId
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
                val advanced = if (entry.stage == MemoryConsolidationStage.Condensation) {
                    entry.copy(
                        stage = MemoryConsolidationStage.Complete,
                        cursor = 0,
                        status = MemoryQueueStatus.Complete,
                        lastError = null,
                    )
                } else {
                    entry.copy(
                        stage = entry.stage.next(),
                        cursor = 0,
                        part = 0,
                        status = MemoryQueueStatus.Pending,
                        lastError = null,
                    )
                }
                if (store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(advanced)))) {
                    if (advanced.status == MemoryQueueStatus.Complete) {
                        return MemoryConsolidationResult.Completed(entry.id)
                    }
                }
                continue
            }

            val processing = entry.copy(status = MemoryQueueStatus.Processing, lastError = null)
            if (!store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(processing)))) {
                continue
            }

            // A bridge fold is the engine's own: no clerk is asked, since a clerk would have to choose a wording.
            val validated = if (plan.bridge != null) {
                plan.bridge.batch(plan.packet, nowEpochMillis)
            } else try {
                manager.process(plan.packet)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                val reason = failure.message ?: failure::class.simpleName ?: "Memory manager failed"
                return failed(processing, plan, reason, failure.retryAfterHintMillis())
            }

            if (entry.stage == MemoryConsolidationStage.Condensation && validated.size == 0) {
                val reason = "Condensation declined"
                decline(processing, requireNotNull(plan.clusterKey), reason)
                return MemoryConsolidationResult.Declined(entry.id, reason)
            }

            try {
                validateBatch(entry.stage, plan, validated)
            } catch (failure: Throwable) {
                val reason = failure.message ?: "Invalid memory mutation batch"
                return failed(processing, plan, reason)
            }

            // Tag keywords are the engine's, not the clerk's: every new noun/verb tag gets its WordNet
            // trigger keywords once, here, whichever clerk engine named it.
            val keyworded = if (entry.stage == MemoryConsolidationStage.Tags) {
                val wordNet = runCatching { MemoryLanguageResources.get().wordNet }.getOrNull()
                validated.copy(nodesToAdd = MemoryTagKeywords.withKeywords(validated.nodesToAdd, wordNet))
            } else {
                validated
            }
            // Valid time is the engine's too: an extracted memory became true when its source says it
            // happened, if the source carries a time. A condensed version's is set when it is fitted.
            val batch = if (entry.stage == MemoryConsolidationStage.Condensation) {
                keyworded
            } else {
                keyworded.copy(nodesToAdd = MemoryValidTime.stampExtracted(snapshot, keyworded.nodesToAdd))
            }

            while (true) {
                val latest = store.read()
                val current = latest.queue.firstOrNull { it.id == entry.id }
                    ?: error("Memory queue entry ${entry.id.value} disappeared")
                if (current.stage != entry.stage) break

                val nextEntry = when {
                    entry.stage == MemoryConsolidationStage.Condensation -> current.copy(
                        cursor = 0,
                        status = MemoryQueueStatus.Pending,
                        attempt = 0,
                        lastError = null,
                    )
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

                // A memory never grows: the condensed version is fitted to its sources by weight, whatever
                // clerk wrote it, and the detail it drops becomes a separate linked memory.
                val nativeFit = if (entry.stage == MemoryConsolidationStage.Condensation) fitNatively(plan, batch) else null
                val fitted = nativeFit ?: if (entry.stage == MemoryConsolidationStage.Condensation) fitCondensation(latest, plan, batch) else batch
                // Fitting can cut a claim ("Port 8080 is not exposed" -> "Port 8080 is"). The signature
                // check in validateBatch ran on the unfitted text, so it is repeated on what is committed;
                // a fitted version that no longer states its sources' values is declined, never superseding.
                if (entry.stage == MemoryConsolidationStage.Condensation) {
                    val committed = fitted.nodesToAdd.firstOrNull()
                    if (committed != null && memoryClaimSignature(committed.text) != memoryClaimSignature(plan.claimText)) {
                        val reason = "Condensation fitted to its size limit no longer restates its sources' values"
                        decline(processing, requireNotNull(plan.clusterKey), reason)
                        return MemoryConsolidationResult.Declined(entry.id, reason)
                    }
                    // A bridge fold that lost one of its two sides to the size limit would have picked the other:
                    // the pair stays side by side, marked, until a memory that fits says both.
                    if (committed != null && plan.bridge?.terms != null && !MemoryContrast.statesFillers(plan.bridge.terms, committed.text)) {
                        val reason = "Bridge fold fitted to its size limit no longer says both values"
                        decline(processing, requireNotNull(plan.clusterKey), reason)
                        return MemoryConsolidationResult.Declined(entry.id, reason)
                    }
                }
                // An action fold fitted to its size limit must still be its frame's skeleton: a cut that lost an argument line would
                // be another frame's memory. The fold is declined and its members stay side by side.
                val actionFold = plan.bridge?.action
                val version = fitted.nodesToAdd.firstOrNull()
                if (entry.stage == MemoryConsolidationStage.Condensation && actionFold != null && version != null &&
                    ActionFold.readFolded(version.text)?.frame != actionFold.frame
                ) {
                    val reason = "Action fold fitted to its size limit is no longer its frame's skeleton"
                    decline(processing, requireNotNull(plan.clusterKey), reason)
                    return MemoryConsolidationResult.Declined(entry.id, reason)
                }
                val register = if (actionFold != null && version != null) {
                    ActionFold.register(latest, actionFold, version, plan.packet.items.mapTo(hashSetOf()) { MemoryNodeId(it.id) }, nowEpochMillis)
                } else {
                    MemoryStoreMutation()
                }
                if (
                    store.commit(
                        expectedRevision = latest.revision,
                        mutation = MemoryStoreMutation(
                            sectionsToAdd = fitted.sectionsToAdd,
                            nodesToAdd = fitted.nodesToAdd + register.nodesToAdd,
                            edgesToAdd = fitted.edgesToAdd + (if (nativeFit != null) emptyList() else condensationEngineEdges(latest, entry.stage, plan, batch)) + register.edgesToAdd,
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

    /**
     * The file of the bank this consolidator works on (the own bank, first of [MemoryStore.physicalBanks], which the app's wrappers hand on), or
     * null when it has none (an in-memory or settings store, which only tests build): those run the Kotlin passes, the parity oracle. A bank
     * with a file always runs the native ones, and a native core that is missing or refuses the call throws
     * [com.hereliesaz.geministrator.NativeCoreUnavailable]; there is no fallback for that.
     */
    private suspend fun nativePath(): String? = store.physicalBanks().firstOrNull()?.store?.bankFilePath

    /** The contrast step for [episodeId] (docs/RUST-MEMORY-SWITCHOVER.md, slice 5: `consolidate_contrast`, otherwise [MemoryVariantRegister.mutationFor]). */
    private suspend fun contrastStep(snapshot: MemorySnapshot, episodeId: MemoryEpisodeId, nowEpochMillis: Long): MemoryStoreMutation {
        val path = nativePath() ?: return MemoryVariantRegister.mutationFor(snapshot, episodeId, nowEpochMillis)
        val batch = checkNotNull(consolidateContrastNatively(path, episodeId, nowEpochMillis)) { "The native core has the contrast step" }
        return MemoryStoreMutation(sectionsToAdd = batch.sectionsToAdd, nodesToAdd = batch.nodesToAdd, edgesToAdd = batch.edgesToAdd)
    }

    /**
     * [batch] fitted to its sources' size budget with the edges only the engine writes (`consolidate_fit_condensation`), or null for a store with no
     * file, which fits through [fitCondensation] and [condensationEngineEdges].
     */
    private suspend fun fitNatively(plan: PacketPlan, batch: MemoryMutationBatch): MemoryMutationBatch? {
        val path = nativePath() ?: return null
        return checkNotNull(consolidateFitCondensationNatively(path, plan.packet.items.map { MemoryNodeId(it.id) }, batch)) { "The native core fits a condensation" }
    }

    /**
     * The condensation cluster search: the native core's for a bank with a file (it reads the contrast lexicon WordNet gives it, as the Kotlin search
     * does; [snapshot] is what the ids resolve against), the Kotlin search for a store with no file, which only tests build and which is the oracle.
     */
    private suspend fun condensationClusters(
        snapshot: MemorySnapshot,
        protectedEpisodeIds: Set<MemoryEpisodeId>,
        projectId: String?,
        newestSettles: Boolean,
    ): Sequence<List<MemoryNode>> {
        val path = nativePath() ?: return store.condensationClusters(policy, protectedEpisodeIds, projectId, newestSettles)
        val ids = checkNotNull(consolidateCondensationClustersNatively(path, protectedEpisodeIds, projectId, newestSettles)) { "The native core has the cluster search" }
        val nodes = snapshot.nodes.associateBy { it.id }
        return ids.asSequence().map { cluster -> cluster.mapNotNull(nodes::get) }
    }

    private fun MemoryQueueEntry.isParked(): Boolean =
        status == MemoryQueueStatus.Failed && attempt >= policy.maxAttempts

    /**
     * Records a failed attempt. A condensation cluster that has used up its attempts is declined
     * rather than parking the entry: the entry's own stages are done, only that cluster is stuck.
     */
    private suspend fun failed(
        entry: MemoryQueueEntry,
        plan: PacketPlan,
        reason: String,
        retryAfterMillis: Long? = null,
    ): MemoryConsolidationResult {
        val clusterKey = plan.clusterKey
        if (clusterKey != null && entry.attempt + 1 >= policy.maxAttempts) {
            decline(entry, clusterKey, reason)
            return MemoryConsolidationResult.Declined(entry.id, reason)
        }
        markFailed(entry, reason)
        return MemoryConsolidationResult.Failed(entry.id, entry.stage, reason, retryAfterMillis)
    }

    private suspend fun decline(entry: MemoryQueueEntry, clusterKey: String, reason: String) {
        while (true) {
            val snapshot = store.read()
            val current = snapshot.queue.firstOrNull { it.id == entry.id } ?: return
            if (current.stage != entry.stage) return
            val next = current.copy(status = MemoryQueueStatus.Pending, attempt = 0, lastError = reason.take(1_000))
            if (
                store.commit(
                    snapshot.revision,
                    MemoryStoreMutation(queueUpserts = listOf(next), condensationDeclinesToAdd = listOf(clusterKey)),
                )
            ) {
                return
            }
        }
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

        if (entry.stage == MemoryConsolidationStage.Condensation) {
            // Priority preemption must not let a newly banked episode condense/supersede nodes that
            // belong to another unfinished queue entry. Otherwise that paused entry's numeric cursor
            // can shift underneath it and skip unprocessed memories when it resumes.
            val protectedEpisodeIds = snapshot.queue
                .asSequence()
                .filter { it.status != MemoryQueueStatus.Complete && it.id != entry.id }
                .mapTo(linkedSetOf()) { it.episodeId }
            val declined = snapshot.declinedCondensations.toHashSet()
            // A later memory that says both sides of a contrasting pair folds the pair with it, before any ordinary cluster.
            snapshot.bridgeFolds(policy, entry.episodeId, protectedEpisodeIds, episode.projectId).firstNotNullOfOrNull { fold ->
                val items = fold.members.map(MemoryNode::asWorkItem)
                if (items.clusterKey() in declined || items.size > policy.maxPacketItems || items.sumOf { it.text.length } > policy.maxPacketChars) return@firstNotNullOfOrNull null
                val clusterKey = items.clusterKey()
                PacketPlan(
                    packet = MemoryWorkPacket(
                        queueId = entry.id,
                        episodeId = entry.episodeId,
                        stage = entry.stage,
                        packetKey = "bridge-${clusterKey.hashCode().toString(16)}",
                        items = items,
                        instruction = BRIDGE_INSTRUCTION,
                    ),
                    consumed = items.size,
                    hasMore = true,
                    condensationKind = fold.bridge.kind,
                    clusterKey = clusterKey,
                    bridge = BridgeFold(fold.terms, fold.bridge.text),
                )
            }?.let { return it }
            // Repeated actions of one frame whose arguments vary fold into one memory with the varying arguments as slots.
            snapshot.actionFolds(policy, entry.episodeId, protectedEpisodeIds, episode.projectId).firstNotNullOfOrNull { fold ->
                val items = fold.members.map(MemoryNode::asWorkItem)
                if (items.clusterKey() in declined || items.size > policy.maxPacketItems || items.sumOf { it.text.length } > policy.maxPacketChars) return@firstNotNullOfOrNull null
                val clusterKey = items.clusterKey()
                PacketPlan(
                    packet = MemoryWorkPacket(
                        queueId = entry.id,
                        episodeId = entry.episodeId,
                        stage = entry.stage,
                        packetKey = "action-${clusterKey.hashCode().toString(16)}",
                        items = items,
                        instruction = ACTION_FOLD_INSTRUCTION,
                    ),
                    consumed = items.size,
                    hasMore = true,
                    condensationKind = MemoryNodeKind.Context,
                    clusterKey = clusterKey,
                    bridge = BridgeFold(null, fold.plan.text, fold.plan),
                )
            }?.let { return it }
            // A newest member that states what its older members differ on carries the result in its own words.
            condensationClusters(snapshot, protectedEpisodeIds, episode.projectId, newestSettles = true).mapNotNull { cluster ->
                val items = cluster.map(MemoryNode::asWorkItem)
                if (cluster.size < 2 || items.clusterKey() in declined || items.size > policy.maxPacketItems || items.sumOf { it.text.length } > policy.maxPacketChars) return@mapNotNull null
                val clusterKey = items.clusterKey()
                PacketPlan(
                    packet = MemoryWorkPacket(
                        queueId = entry.id, episodeId = entry.episodeId, stage = entry.stage,
                        packetKey = "settled-${clusterKey.hashCode().toString(16)}", items = items, instruction = BRIDGE_INSTRUCTION,
                    ),
                    consumed = items.size, hasMore = true, condensationKind = cluster.first().kind, clusterKey = clusterKey,
                    bridge = BridgeFold(null, cluster.first().text),
                )
            }.firstOrNull()?.let { return it }
            val (cluster, items) = condensationClusters(snapshot, protectedEpisodeIds, episode.projectId, newestSettles = false)
                .map { cluster ->
                    cluster to fitPrefix(
                        entry,
                        cluster.map(MemoryNode::asWorkItem).boundedSlice(0, policy.maxPacketItems, policy.maxPacketChars),
                    )
                }
                // A cluster whose members assert different values or contrast (same frame, different
                // filler) is never offered: merging it would pick a claim, whichever engine runs the
                // clerk. Its members stay side by side.
                .firstOrNull { (_, items) ->
                    items.size >= 2 && items.clusterKey() !in declined &&
                        !condensationWouldAdjudicate(items.map(MemoryWorkItem::text))
                }
                ?: return null
            val clusterKey = items.clusterKey()
            val packetKey = "condense-${clusterKey.hashCode().toString(16)}"
            return PacketPlan(
                packet = MemoryWorkPacket(
                    queueId = entry.id,
                    episodeId = entry.episodeId,
                    stage = entry.stage,
                    packetKey = packetKey,
                    items = items,
                    instruction = instructionFor(entry.stage),
                ),
                consumed = items.size,
                hasMore = true,
                condensationKind = cluster.first().kind,
                clusterKey = clusterKey,
            )
        }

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
            MemoryConsolidationStage.Summaries -> store.episodeNodes(entry.episodeId, setOf(MemoryNodeKind.Phrase))
                .map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Categories -> store.episodeNodes(entry.episodeId, setOf(MemoryNodeKind.Summary))
                .map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Associations -> store.episodeNodes(
                entry.episodeId,
                MemoryNodeKind.CLERK_MEMORY_KINDS,
            ).map(MemoryNode::asWorkItem)
            MemoryConsolidationStage.Condensation,
            MemoryConsolidationStage.Complete,
            -> emptyList()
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
     * Memories across the whole bank at least [SEMANTIC_MIN_SIMILARITY] similar to the packet's
     * items, by similarity. New memories are embedded into the persistent index as they appear;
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
        // Over-fetch: the neighbourhood filters out the packet's own episode and superseded memories.
        return index.search(query, maxItems * 4 + needles.size)
            .filter { it.score >= SEMANTIC_MIN_SIMILARITY }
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
        val vectors = embedder.embed(fresh.map { it.text })
        val index = if (current != null && embedder.space == spaceBefore &&
            !(current is FlatVectorIndex && current.size + fresh.size > HNSW_THRESHOLD)
        ) {
            current.also { vectors.forEachIndexed { i, v -> it.upsert(fresh[i].id.value, v) } }
        } else {
            val all = if (current == null && embedder.space == spaceBefore) vectors else embedder.embed(memories.map { it.text })
            val rebuilt: VectorIndex = if (memories.size > HNSW_THRESHOLD) HnswVectorIndex(embedder.dimension) else FlatVectorIndex(embedder.dimension)
            all.forEachIndexed { i, v -> rebuilt.upsert(memories[i].id.value, v) }
            rebuilt
        }
        neighborhoodIndex = index
        neighborhoodSpace = embedder.space
        return index
    }

    private fun validateBatch(
        stage: MemoryConsolidationStage,
        plan: PacketPlan,
        batch: MemoryMutationBatch,
    ) {
        require(batch.size <= policy.maxMutationsPerPacket) {
            "Memory manager returned ${batch.size} mutations; limit is ${policy.maxMutationsPerPacket}"
        }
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

        if (stage != MemoryConsolidationStage.Condensation) {
            require(batch.nodesToAdd.all { plan.packet.episodeId in it.sourceEpisodeIds }) {
                "New memory nodes must preserve their source episode"
            }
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
            MemoryConsolidationStage.Condensation -> {
                require(batch.sectionsToAdd.isEmpty())
                require(batch.nodesToAdd.size == 1) {
                    "One condensation packet must create exactly one generalized memory"
                }
                val generalized = batch.nodesToAdd.single()
                require(generalized.kind == plan.condensationKind)
                // The members agree (clashing clusters are never offered, except a bridge fold's), so the
                // generalized memory must assert exactly their values: none dropped, none invented, negation kept.
                // A bridge fold is checked against the bridge's own claims (it already states both values and the
                // negation), not the pair's, which differ by design.
                require(memoryClaimSignature(generalized.text) == memoryClaimSignature(plan.claimText)) {
                    "Condensation must restate its sources' values unchanged"
                }
                val expectedSourceEpisodes = plan.packet.items
                    .flatMap { item ->
                        item.metadata["sourceEpisodeIds"].orEmpty()
                            .split(',')
                            .map(String::trim)
                            .filter(String::isNotEmpty)
                    }
                    .mapTo(linkedSetOf(), ::MemoryEpisodeId)
                require(generalized.sourceEpisodeIds.containsAll(expectedSourceEpisodes)) {
                    "Condensation must preserve source-episode provenance from the complete cluster"
                }
                val sourceIds = plan.packet.items.mapTo(linkedSetOf()) { MemoryNodeId(it.id) }
                require(sourceIds.isNotEmpty())
                require(sourceIds.all { sourceId ->
                    batch.edgesToAdd.any {
                        it.from == generalized.id &&
                            it.to == sourceId &&
                            it.relation == MemoryRelationKind.CondensedFrom
                    }
                }) { "Condensation must link every source memory through CondensedFrom" }
                // Supersedes is the engine's to write (coverageSupersessions), never a clerk's.
                require(batch.edgesToAdd.all {
                    it.relation == MemoryRelationKind.CondensedFrom ||
                        it.relation == MemoryRelationKind.AssociatedWith
                }) { "A condensation clerk may emit only CondensedFrom and AssociatedWith links" }
            }
            MemoryConsolidationStage.Complete -> error("Complete memory jobs cannot be processed")
        }
    }

    private fun fitCondensation(snapshot: MemorySnapshot, plan: PacketPlan, batch: MemoryMutationBatch): MemoryMutationBatch {
        val generalized = batch.nodesToAdd.singleOrNull() ?: return batch
        val sources = plan.packet.items.map { MemoryNodeId(it.id) }
        val fitted = MemoryRewrite.fit(snapshot, generalized.text, sources)
        val version = generalized.copy(
            text = fitted.text,
            metadata = generalized.metadata + MemoryRewrite.versionMetadata(snapshot, sources),
            // It restates its sources, so it holds once all of them do; they stop at that time.
            validFromEpochMillis = MemoryValidTime.versionValidFrom(snapshot, sources) ?: generalized.validFromEpochMillis,
        )
        val spill = MemoryRewrite.spillFor(version, fitted.dropped)
        return batch.copy(
            nodesToAdd = listOfNotNull(version, spill?.first),
            edgesToAdd = batch.edgesToAdd + listOfNotNull(spill?.second),
        )
    }

    /**
     * Edges only the engine writes for a condensation:
     *
     * - `Supersedes` from the generalized memory to every source: consolidation rewrites. The members
     *   are the same memory (similar, never contrasting: a contrasting cluster is never offered), so the
     *   generalized memory is the new current version and the sources become history, kept and
     *   reachable through `CondensedFrom`, faded from default recall. Each edge records when its source
     *   stopped being valid ([MEMORY_VALID_UNTIL]): the version's valid-from.
     * - The sources' divergence markers and variant attestations, carried over to the generalized
     *   memory (its sources agree, so it states what they state), so recalling it still brings the
     *   contrasting partners.
     */
    private fun condensationEngineEdges(
        snapshot: MemorySnapshot,
        stage: MemoryConsolidationStage,
        plan: PacketPlan,
        batch: MemoryMutationBatch,
    ): List<MemoryEdge> {
        if (stage != MemoryConsolidationStage.Condensation) return emptyList()
        val generalized = batch.nodesToAdd.singleOrNull() ?: return emptyList()
        val sourceIds = plan.packet.items.mapTo(hashSetOf()) { MemoryNodeId(it.id) }
        val validUntil = MemoryValidTime.versionValidFrom(snapshot, sourceIds) ?: generalized.validFromEpochMillis
        val existing = snapshot.edges.mapTo(hashSetOf()) { it.id }
        val inherited = linkedMapOf<MemoryEdgeId, MemoryEdge>()
        snapshot.edges.forEach { edge ->
            when (edge.relation) {
                MemoryRelationKind.Diverges -> {
                    val partner = when {
                        edge.from in sourceIds && edge.to !in sourceIds -> edge.to
                        edge.to in sourceIds && edge.from !in sourceIds -> edge.from
                        else -> return@forEach
                    }
                    val (from, to) = if (generalized.id.value <= partner.value) generalized.id to partner else partner to generalized.id
                    val id = MemoryEdgeId("diverges:${from.value}|${to.value}")
                    if (id !in existing) {
                        inherited[id] = edge.copy(id = id, from = from, to = to, createdAtEpochMillis = generalized.createdAtEpochMillis, metadata = edge.metadata + ("inheritedFrom" to edge.id.value))
                    }
                }
                MemoryRelationKind.Attests -> if (edge.from in sourceIds) {
                    val id = MemoryEdgeId("attests:${generalized.id.value}|${edge.to.value}")
                    if (id !in existing) {
                        inherited[id] = edge.copy(
                            id = id,
                            from = generalized.id,
                            createdAtEpochMillis = generalized.createdAtEpochMillis,
                            metadata = edge.metadata + mapOf(
                                MemoryVariantRegister.RECORDED_AT to generalized.createdAtEpochMillis.toString(),
                                "sourceEpisodeIds" to generalized.sourceEpisodeIds.joinToString(",") { it.value },
                                "inheritedFrom" to edge.from.value,
                            ),
                        )
                    }
                }
                else -> Unit
            }
        }
        return inherited.values.toList() + plan.packet.items
            .map { item ->
                MemoryEdge(
                    id = MemoryEdgeId("${generalized.id.value}:supersedes:${item.id}"),
                    from = generalized.id,
                    to = MemoryNodeId(item.id),
                    relation = MemoryRelationKind.Supersedes,
                    createdAtEpochMillis = generalized.createdAtEpochMillis,
                    metadata = mapOf("basis" to "condensation", MEMORY_VALID_UNTIL to validUntil.toString()),
                )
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
     * Splits one item that alone exceeds its stage's budget into ordered parts that each fit. Parts
     * keep the item's id and kind (so provenance and edges still name the real source) and carry
     * [MEMORY_PART] = "i/n". Paragraphs are kept whole while they fit; a paragraph that alone is too
     * long is cut at whitespace. Deterministic for a given item and budget, so a resumed entry sees
     * the same parts.
     */
    private fun splitToFit(entry: MemoryQueueEntry, item: MemoryWorkItem): List<MemoryWorkItem> {
        val paragraphs = item.text.split(PARAGRAPH_BREAK).map(String::trim).filter(String::isNotEmpty)
        var limit = item.text.length
        while (limit >= MIN_PART_CHARS) {
            val texts = packParagraphs(paragraphs, limit)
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
        val condensationKind: MemoryNodeKind? = null,
        val clusterKey: String? = null,
        /** Set when the cluster is a contrasting pair and the later memory that says both sides. */
        val bridge: BridgeFold? = null,
    ) {
        /** The text whose claims (values, negation) a condensation of this cluster must restate. */
        val claimText: String get() = bridge?.text ?: packet.items.first().text
    }
}

private fun List<MemoryWorkItem>.clusterKey(): String = map { it.id }.sorted().joinToString("|")

private fun MemoryConsolidationStage.next(): MemoryConsolidationStage = when (this) {
    MemoryConsolidationStage.Sectioning -> MemoryConsolidationStage.Salience
    MemoryConsolidationStage.Salience -> MemoryConsolidationStage.Tags
    MemoryConsolidationStage.Tags -> MemoryConsolidationStage.Phrases
    MemoryConsolidationStage.Phrases -> MemoryConsolidationStage.Summaries
    MemoryConsolidationStage.Summaries -> MemoryConsolidationStage.Categories
    MemoryConsolidationStage.Categories -> MemoryConsolidationStage.Associations
    MemoryConsolidationStage.Associations -> MemoryConsolidationStage.Condensation
    MemoryConsolidationStage.Condensation -> MemoryConsolidationStage.Complete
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
            part.text.trim().takeIf(String::isNotEmpty)?.chunkedText(maxChunkChars)?.forEachIndexed { pieceIndex, piece ->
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
    val chunks = text.trim().chunkedText(maxChunkChars).mapIndexed { index, piece ->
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

private fun String.chunkedText(maxChars: Int): List<String> {
    if (length <= maxChars) return listOf(this)
    val result = mutableListOf<String>()
    var start = 0
    while (start < length) {
        val hardEnd = minOf(start + maxChars, length)
        var end = hardEnd
        if (hardEnd < length) {
            val soft = lastIndexOfAny(charArrayOf('\n', '.', '!', '?', ' '), startIndex = hardEnd - 1)
            if (soft > start + maxChars / 2) end = soft + 1
        }
        result += substring(start, end).trim()
        start = end
    }
    return result.filter(String::isNotEmpty)
}

/** Metadata key on a work item that is one part ("i/n") of a source item too large for one packet. */
const val MEMORY_PART = "memory.part"

private val PARAGRAPH_BREAK = Regex("\\n\\s*\\n")
private const val MIN_PART_CHARS = 16

/** Greedily packs whole paragraphs into texts of at most [limit] chars; an overlong paragraph is cut at whitespace. */
private fun packParagraphs(paragraphs: List<String>, limit: Int): List<String> {
    val pieces = paragraphs.flatMap { paragraph -> cutAtWhitespace(paragraph, limit) }
    val out = mutableListOf<String>()
    val current = StringBuilder()
    for (piece in pieces) {
        if (current.isNotEmpty() && current.length + 2 + piece.length > limit) {
            out += current.toString()
            current.clear()
        }
        if (current.isNotEmpty()) current.append("\n\n")
        current.append(piece)
    }
    if (current.isNotEmpty()) out += current.toString()
    return out
}

private fun cutAtWhitespace(text: String, limit: Int): List<String> {
    val out = mutableListOf<String>()
    var rest = text
    while (rest.length > limit) {
        val space = rest.lastIndexOf(' ', limit).takeIf { it > 0 } ?: limit
        out += rest.substring(0, space).trim()
        rest = rest.substring(space).trim()
    }
    if (rest.isNotEmpty()) out += rest
    return out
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
    // Tag keywords serve recall only; they would crowd a clerk's packet budget.
    metadata = (metadata - TAG_KEYWORDS) + mapOf(
        "salience" to salience.toString(),
        "confidence" to confidence.toString(),
        "sourceEpisodeIds" to sourceEpisodeIds.joinToString(",") { it.value },
        "sourceSectionIds" to sourceSectionIds.joinToString(",") { it.value },
    ),
)

/**
 * The memories of [kinds] that came from [episodeId] and are not superseded, in stage order. Read by key from [MemoryStore.nodesInEpisode] and
 * [MemoryStore.supersededAmong]: the episode's own memories and the links that replace them, never the bank
 * (docs/architecture/BOUNDED_MEMORY.md). The result is the one [MemorySnapshot.episodeNodesWhole] gives.
 */
internal suspend fun MemoryStore.episodeNodes(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> {
    val inEpisode = nodesInEpisode(episodeId, kinds)
    if (inEpisode.isEmpty()) return emptyList()
    val superseded = supersededAmong(inEpisode.map(MemoryNode::id))
    return inEpisode.filter { it.id !in superseded }.inStageOrder()
}

private fun List<MemoryNode>.inStageOrder(): List<MemoryNode> =
    sortedWith(compareBy<MemoryNode> { it.kind.ordinal }.thenBy { it.createdAtEpochMillis }.thenBy { it.id.value })

/** The whole-bank form of [episodeNodes]: what the stage read before it read by key. Kept as the reference the keyed read is proved equal to. */
internal fun MemorySnapshot.episodeNodesWhole(
    episodeId: MemoryEpisodeId,
    kinds: Set<MemoryNodeKind>,
): List<MemoryNode> {
    val superseded = edges
        .filter { it.relation == MemoryRelationKind.Supersedes }
        .mapTo(hashSetOf()) { it.to }
    return nodes
        .filter { episodeId in it.sourceEpisodeIds && it.kind in kinds && it.id !in superseded }
        .inStageOrder()
}

private const val MAX_CACHED_TERMS = 200_000

private class Neighbour(val node: MemoryNode, val sameKind: Boolean, val overlap: Int, val similarity: Float)

/**
 * The neighbourhood of a packet over the whole bank: the reference [relatedNeighborhoodKeyed] is proved equal to (a clerk-made memory from another
 * episode, not superseded, that shares a word with the packet or is near it in meaning).
 */
internal fun MemorySnapshot.relatedNeighborhood(
    episodeId: MemoryEpisodeId,
    needles: List<MemoryWorkItem>,
    maxItems: Int,
    maxChars: Int,
    termsOf: (MemoryNode) -> Set<String> = { it.text.memoryTerms().toSet() },
    similarity: Map<MemoryNodeId, Float> = emptyMap(),
): List<MemoryWorkItem> {
    val terms = needles.flatMap { it.text.memoryTerms() }.toSet()
    if ((terms.isEmpty() && similarity.isEmpty()) || maxItems <= 0 || maxChars <= 0) return emptyList()
    val superseded = edges
        .filter { it.relation == MemoryRelationKind.Supersedes }
        .mapTo(hashSetOf()) { it.to }
    return neighborhoodOf(nodes.filter { it.kind.isClerkMemory }, superseded::contains, terms, episodeId, needles, maxItems, maxChars, termsOf, similarity)
}

/**
 * [relatedNeighborhood] read by key: the candidates are the clerk-made memories that hold one of the packet's words in the word index
 * (`memory_term`, a superset of a memory's text words) or are in [similarity], in bank order, and which of them are superseded is asked of the store;
 * the same ranking then runs over them. A memory outside that list shares no text word with the packet and has no similarity, so the whole-bank pass
 * drops it too: the answer is equal, which `MemoryRelatedNeighborhoodKeyedEqualityTest` proves on random banks.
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
    val superseded = supersededAmong(found.map { it.id })
    return neighborhoodOf(found, superseded::contains, terms, episodeId, needles, maxItems, maxChars, termsOf, similarity)
}

/** The ranking both reads share: [clerkNodes] are clerk-made, in bank order (ties keep that order). */
private fun neighborhoodOf(
    clerkNodes: List<MemoryNode>,
    isSuperseded: (MemoryNodeId) -> Boolean,
    terms: Set<String>,
    episodeId: MemoryEpisodeId,
    needles: List<MemoryWorkItem>,
    maxItems: Int,
    maxChars: Int,
    termsOf: (MemoryNode) -> Set<String>,
    similarity: Map<MemoryNodeId, Float>,
): List<MemoryWorkItem> {
    // Same-kind memories come first: the programmatic linker links only those, and only they can
    // later condense together. Other kinds fill the remaining slots for linkers that relate across
    // kinds (embeddings). A superseded memory is already represented by its condensation.
    val kinds = needles.mapTo(hashSetOf()) { it.kind }
    var chars = 0
    val candidates = clerkNodes
        .asSequence()
        .filter { episodeId !in it.sourceEpisodeIds && !isSuperseded(it.id) }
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

/**
 * What [condensationClustersFrom] reads: the similarity links and the few facts about the memories they join. Made from the whole bank by
 * [condensationClustersWhole] and, by key, from the link rows and the memories they touch by [condensationClusters].
 */
internal class CondensationInputs(
    /** Every `SimilarTo` link at or above the policy's weight, oldest first. */
    val similarLinks: List<MemoryEdge>,
    /** At least the memories those links join; others are ignored. */
    val nodes: Collection<MemoryNode>,
    /** At least those of the linked memories that a `Supersedes` link replaces. */
    val superseded: Set<MemoryNodeId>,
    /** At least those of the linked memories already folded into a generalized one (`CondensedFrom` ends). */
    val folded: Set<MemoryNodeId>,
    /** For each linked memory, every memory a `Diverges` link joins it to. */
    val divergent: Map<MemoryNodeId, Set<MemoryNodeId>>,
    /** At least the episodes the linked memories came from. */
    val episodesById: Map<MemoryEpisodeId, MemoryEpisode>,
)

/** Candidate clusters from the whole bank: what the pass read before it read by key, kept as the reference [condensationClusters] is proved equal to. */
internal fun MemorySnapshot.condensationClustersWhole(
    policy: MemoryConsolidationPolicy,
    protectedEpisodeIds: Set<MemoryEpisodeId> = emptySet(),
    projectId: String? = null,
    newestSettles: Boolean = false,
): Sequence<List<MemoryNode>> = condensationClustersFrom(
    CondensationInputs(
        similarLinks = edges.filter { it.relation == MemoryRelationKind.SimilarTo && it.weight >= policy.minimumSimilarityWeight },
        nodes = nodes,
        superseded = edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to },
        folded = edges.filter { it.relation == MemoryRelationKind.CondensedFrom }.mapTo(hashSetOf()) { it.to },
        divergent = divergenceMap(edges.filter { it.relation == MemoryRelationKind.Diverges }),
        episodesById = episodes.associateBy(MemoryEpisode::id),
    ),
    policy, protectedEpisodeIds, projectId, newestSettles,
)

private fun divergenceMap(links: List<MemoryEdge>): Map<MemoryNodeId, Set<MemoryNodeId>> = links
    .flatMap { listOf(it.from to it.to, it.to to it.from) }
    .groupBy({ it.first }, { it.second })
    .mapValues { (_, partners) -> partners.toHashSet() }

/**
 * Candidate clusters, largest first, read by key (docs/architecture/BOUNDED_MEMORY.md): the `SimilarTo` link rows, then, for only the memories they
 * join, the memories, the links that supersede, fold or diverge them, and their episodes. The pass is not scoped to an episode (it takes the largest
 * similar component anywhere in the bank), so its result is not windowed; it is the same as [condensationClustersWhole]'s.
 */
internal suspend fun MemoryStore.condensationClusters(
    policy: MemoryConsolidationPolicy,
    protectedEpisodeIds: Set<MemoryEpisodeId> = emptySet(),
    projectId: String? = null,
    newestSettles: Boolean = false,
): Sequence<List<MemoryNode>> {
    val similar = edgesOfRelation(MemoryRelationKind.SimilarTo, policy.minimumSimilarityWeight)
    if (similar.isEmpty()) return emptySequence()
    val ids = similar.flatMapTo(LinkedHashSet()) { listOf(it.from, it.to) }
    val linked = nodesByIds(ids)
    return condensationClustersFrom(
        CondensationInputs(
            similarLinks = similar,
            nodes = linked,
            superseded = supersededAmong(ids),
            folded = edgesOfRelationTouching(MemoryRelationKind.CondensedFrom, ids).mapTo(hashSetOf()) { it.to },
            divergent = divergenceMap(edgesOfRelationTouching(MemoryRelationKind.Diverges, ids)),
            episodesById = episodesByIds(linked.flatMapTo(LinkedHashSet()) { it.sourceEpisodeIds }).associateBy(MemoryEpisode::id),
        ),
        policy, protectedEpisodeIds, projectId, newestSettles,
    )
}

/**
 * Each cluster is trimmed to its largest group of members asserting the same values (`memoryClaimSignature`), strongest similarity first: members
 * that differ stay apart, and the rest can still condense.
 */
private fun condensationClustersFrom(
    inputs: CondensationInputs,
    policy: MemoryConsolidationPolicy,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
    /** Offer only clusters whose newest member settles its older members' differences (see [MemoryContrast.settles]), newest first. */
    newestSettles: Boolean,
): Sequence<List<MemoryNode>> {
    val superseded = inputs.superseded
    // A memory already folded into a generalized one is not offered again (it may stay active).
    val folded = inputs.folded
    val divergent = inputs.divergent
    val episodesById = inputs.episodesById
    val activeById = inputs.nodes
        .filter { node ->
            node.kind.isClerkMemory &&
                node.id !in superseded &&
                node.id !in folded &&
                node.sourceEpisodeIds.none { it in protectedEpisodeIds } &&
                node.sourceEpisodeIds.isNotEmpty() &&
                node.sourceEpisodeIds.all { sourceEpisodeId ->
                    episodesById[sourceEpisodeId]?.projectId == projectId
                }
        }
        .associateBy(MemoryNode::id)
    val similarEdges = inputs.similarLinks.filter {
        it.relation == MemoryRelationKind.SimilarTo &&
            it.weight >= policy.minimumSimilarityWeight &&
            it.from in activeById &&
            it.to in activeById &&
            activeById[it.from]?.kind == activeById[it.to]?.kind
    }
    if (similarEdges.isEmpty()) return emptySequence()

    val adjacency = mutableMapOf<MemoryNodeId, MutableSet<MemoryNodeId>>()
    similarEdges.forEach { edge ->
        adjacency.getOrPut(edge.from) { mutableSetOf() } += edge.to
        adjacency.getOrPut(edge.to) { mutableSetOf() } += edge.from
    }

    val visited = mutableSetOf<MemoryNodeId>()
    val qualifying = mutableListOf<List<MemoryNode>>()
    adjacency.keys.forEach { start ->
        if (!visited.add(start)) return@forEach
        val component = mutableListOf<MemoryNodeId>()
        val frontier = ArrayDeque<MemoryNodeId>()
        frontier.addLast(start)
        while (frontier.isNotEmpty()) {
            val id = frontier.removeFirst()
            component += id
            adjacency[id].orEmpty().forEach { next ->
                if (visited.add(next)) frontier.addLast(next)
            }
        }
        val componentNodes = component.mapNotNull(activeById::get)
        val kind = componentNodes.firstOrNull()?.kind ?: return@forEach
        val threshold = policy.maxSimilarPerKind[kind] ?: Int.MAX_VALUE
        if (componentNodes.size > threshold) qualifying += componentNodes
    }

    val weights = similarEdges
        .flatMap { edge -> listOf(edge.from to edge.weight, edge.to to edge.weight) }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, values) -> values.sum() }
    return qualifying
        .sortedByDescending { it.size }
        .asSequence()
        .map { component ->
            if (newestSettles) {
                fun latest(node: MemoryNode) = node.sourceEpisodeIds.mapNotNull { episodesById[it]?.createdAtEpochMillis }.maxOrNull() ?: Long.MIN_VALUE
                val newest = component.maxWith(compareBy<MemoryNode> { latest(it) }.thenBy { it.createdAtEpochMillis }.thenBy { it.id.value })
                val settled = component.filter { it.id != newest.id && memoryClaimSignature(it.text) != memoryClaimSignature(newest.text) && MemoryContrast.settles(it.text, newest.text) }
                    .sortedByDescending { weights[it.id] ?: 0f }
                // Members that state what the newest states join it; this path exists for the settled ones.
                val agreeing = component.filter { it.id != newest.id && memoryClaimSignature(it.text) == memoryClaimSignature(newest.text) && !MemoryContrast.contrasts(it.text, newest.text) }
                    .sortedByDescending { weights[it.id] ?: 0f }
                if (settled.isEmpty()) emptyList() else (listOf(newest) + settled + agreeing).take(policy.condensationBatchSize)
            } else component
                .groupBy { memoryClaimSignature(it.text) }
                .values
                .maxWith(compareBy<List<MemoryNode>> { it.size }.thenBy { group -> group.sumOf { (weights[it.id] ?: 0f).toDouble() } })
                .sortedByDescending { weights[it.id] ?: 0f }
                // Greedy: keep a member only if it neither carries a divergence marker to nor
                // contrasts with (same frame, different filler) any member already kept.
                .fold(mutableListOf<MemoryNode>()) { kept, node ->
                    if (
                        kept.size < policy.condensationBatchSize &&
                        kept.none { other ->
                            divergent[node.id]?.contains(other.id) == true || MemoryContrast.contrasts(node.text, other.text)
                        }
                    ) {
                        kept += node
                    }
                    kept
                }
        }
}

private const val BRIDGE_INSTRUCTION: String =
    "Fold a contrasting pair with the later memory that says both of its sides, in that memory's own words. The engine writes this; no clerk is asked."

/**
 * A bridge fold: a contrasting pair and the memory that says both sides. [text] is the bridge's own
 * wording (the agent's words); [terms] are what it, and its fitted version, must still say.
 */
private class BridgeFold(val terms: MemoryContrast.BridgeTerms?, val text: String, val action: ActionFold.Plan? = null) {
    /**
     * The version the cluster folds into: the bridge's text, linked (`CondensedFrom`) to every member.
     * Fitting to the size budget, the claim check against the bridge's claims and the `Supersedes` edges
     * are the ordinary condensation steps that follow; this only chooses nothing, since the wording is
     * the bridge's.
     */
    fun batch(packet: MemoryWorkPacket, nowEpochMillis: Long): MemoryMutationBatch {
        val items = packet.items
        val prefix = if (action != null) ActionFold.ID_PREFIX else "bridge:"
        val id = MemoryNodeId("$prefix${MemoryVariantRegister.stableHash(items.map { it.id }.sorted().joinToString("|"))}")
        fun ids(key: String) = items.flatMap { it.metadata[key].orEmpty().split(',').map(String::trim).filter(String::isNotEmpty) }
        val node = MemoryNode(
            id = id,
            kind = items.first().kind.removePrefix("node:").let { MemoryNodeKind.valueOf(it) },
            text = text,
            sourceEpisodeIds = ids("sourceEpisodeIds").mapTo(linkedSetOf(), ::MemoryEpisodeId),
            sourceSectionIds = ids("sourceSectionIds").mapTo(linkedSetOf(), ::MemorySectionId),
            salience = items.maxOf { it.metadata["salience"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f },
            confidence = items.minOf { it.metadata["confidence"]?.toFloatOrNull() ?: 1f },
            createdAtEpochMillis = nowEpochMillis,
            metadata = if (action != null) {
                mapOf(
                    "semanticSource" to ActionFold.SOURCE,
                    ActionFold.FRAME to action.frame,
                    ActionFold.SLOTS to action.step.slots.joinToString(","),
                    "folded" to items.joinToString(",") { it.id },
                )
            } else {
                mapOf("semanticSource" to "bridge-fold", "bridge" to items.first().id, "folded" to items.joinToString(",") { it.id })
            },
        )
        val edges = items.map { item ->
            MemoryEdge(
                id = MemoryEdgeId("${id.value}:condensedfrom:${item.id}"),
                from = id,
                to = MemoryNodeId(item.id),
                relation = MemoryRelationKind.CondensedFrom,
                createdAtEpochMillis = nowEpochMillis,
            )
        }
        return MemoryMutationBatch(nodesToAdd = listOf(node), edgesToAdd = edges)
    }
}

/** The cluster of a bridge fold: [bridge] first, then the pair it bridges, then agreeing members. */
private class BridgeCluster(val bridge: MemoryNode, val members: List<MemoryNode>, val terms: MemoryContrast.BridgeTerms)

/**
 * The clusters in which a later memory says both sides of a contrasting pair. Deterministic and
 * judgment-free: a memory M of the episode being condensed is a **bridge** of the pair (A, B), two
 * current memories of M's kind that carry a divergence marker, when
 *
 * - M comes from an episode later than both A's and B's;
 * - M is about the pair's subject (its `SimilarTo` strength to A or B joined with the share of the frame's words it states) and its text
 *   states both fillers, in any wording ([MemoryContrast.statesFillers], with the contrast step's alias folding).
 *
 * The cluster is M, A and B, plus current members of the same kind that are similar to one of them
 * (`SimilarTo` at the condensation threshold) and state one side of the pair, up to the batch size.
 * Which side is right is never read: M's own wording is what the fold carries.
 */
private fun MemorySnapshot.bridgeFolds(
    policy: MemoryConsolidationPolicy,
    episodeId: MemoryEpisodeId,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
): List<BridgeCluster> {
    val episodesById = episodes.associateBy(MemoryEpisode::id)
    // Cheap exit: this runs before every ordinary cluster search, and most episodes bring no bridge.
    val bridgeable = nodes.filter { episodeId in it.sourceEpisodeIds && it.kind in MemoryVariantRegister.CLAIM_KINDS }
    if (bridgeable.isEmpty()) return emptyList()
    val superseded = edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to }
    val folded = edges.filter { it.relation == MemoryRelationKind.CondensedFrom }.mapTo(hashSetOf()) { it.to }
    fun current(node: MemoryNode) =
        node.kind in MemoryVariantRegister.CLAIM_KINDS &&
            node.id !in superseded &&
            node.id !in folded &&
            node.sourceEpisodeIds.isNotEmpty() &&
            node.sourceEpisodeIds.none { it in protectedEpisodeIds } &&
            node.sourceEpisodeIds.all { episodesById[it]?.projectId == projectId }
    val candidates = bridgeable.filter(::current).sortedBy { it.id.value }
    if (candidates.isEmpty()) return emptyList()
    val nodesById = nodes.associateBy(MemoryNode::id)
    fun latest(node: MemoryNode): Long? = node.sourceEpisodeIds.mapNotNull { episodesById[it]?.createdAtEpochMillis }.maxOrNull()

    class ContrastPair(val a: MemoryNode, val b: MemoryNode, val terms: MemoryContrast.BridgeTerms)
    val pairs = edges.asSequence()
        .filter { it.relation == MemoryRelationKind.Diverges }
        .mapNotNull { edge ->
            val a = nodesById[edge.from]?.takeIf(::current) ?: return@mapNotNull null
            val b = nodesById[edge.to]?.takeIf(::current) ?: return@mapNotNull null
            if (a.kind != b.kind) return@mapNotNull null
            val terms = MemoryContrast.bridgeTerms(
                edge.metadata[MemoryVariantRegister.FRAME_KEY].orEmpty(),
                edge.metadata["fromFiller"].orEmpty(),
                edge.metadata["toFiller"].orEmpty(),
            ) ?: return@mapNotNull null
            ContrastPair(a, b, terms)
        }
        .distinctBy { it.a.id.value + "\u0000" + it.b.id.value }
        .sortedWith(compareBy<ContrastPair>({ it.a.id.value }, { it.b.id.value }))
        .toList()
    if (pairs.isEmpty()) return emptyList()

    val similar = edges.filter { it.relation == MemoryRelationKind.SimilarTo && it.weight >= policy.minimumSimilarityWeight }
    val batch = maxOf(policy.condensationBatchSize, 3)
    // About the subject: two independent associations of M with the pair, the vector's (SimilarTo to A or B, the strongest) and the
    // words' (the share of the frame's content words M states), joined by the layer's complementary rule. A missing signal adds
    // nothing, so words alone qualify a clear case, a strong vector alone qualifies, and two middling ones together can.
    val similarTo = edges.filter { it.relation == MemoryRelationKind.SimilarTo }
        .flatMap { listOf(it.from to (it.to to it.weight), it.to to (it.from to it.weight)) }
        .groupBy({ it.first }, { it.second })
    fun aboutSubject(m: MemoryNode, p: ContrastPair): Boolean {
        val vector = similarTo[m.id].orEmpty().filter { it.first == p.a.id || it.first == p.b.id }.maxOfOrNull { it.second.toDouble() } ?: 0.0
        val words = MemoryContrast.frameShare(p.terms, m.text)
        return memoryJoin(vector, words) >= policy.minimumSimilarityWeight
    }
    return candidates.flatMap { m ->
        val latestM = latest(m) ?: return@flatMap emptyList<BridgeCluster>()
        pairs.filter { p ->
            p.a.kind == m.kind && p.a.id != m.id && p.b.id != m.id &&
                (latest(p.a) ?: Long.MAX_VALUE) < latestM && (latest(p.b) ?: Long.MAX_VALUE) < latestM &&
                MemoryContrast.statesFillers(p.terms, m.text) && aboutSubject(m, p)
        }.map { p ->
            val core = listOf(m, p.a, p.b)
            val coreIds = core.mapTo(hashSetOf()) { it.id }
            val extras = similar.asSequence()
                .mapNotNull { edge ->
                    when {
                        edge.from in coreIds && edge.to !in coreIds -> edge.to to edge.weight
                        edge.to in coreIds && edge.from !in coreIds -> edge.from to edge.weight
                        else -> null
                    }
                }
                .mapNotNull { (id, weight) -> nodesById[id]?.takeIf { it.kind == m.kind && current(it) && MemoryContrast.statesSide(p.terms, it.text) }?.let { it to weight } }
                .sortedWith(compareByDescending<kotlin.Pair<MemoryNode, Float>> { it.second }.thenBy { it.first.id.value })
                .map { it.first }
                .distinctBy(MemoryNode::id)
                .take(batch - core.size)
                .toList()
            BridgeCluster(m, core + extras, p.terms)
        }
    }
}

private const val ACTION_FOLD_INSTRUCTION: String =
    "Fold repeated actions of one frame, whose arguments vary, into one memory whose varying arguments are slots. The engine writes this; no clerk is asked."

/** A cluster of one frame's current action memories and the fold they make ([ActionFold]). */
private class ActionCluster(val members: List<MemoryNode>, val plan: ActionFold.Plan)

/**
 * The clusters of current action memories (Context memories that state an action, or that this engine folded from some) of one
 * frame, at least one of them from the episode being condensed. Deterministic and judgment-free: the frame is the operation, the
 * sorted argument names and ok or error ([ActionFold.Step.frame]); an earlier fold comes first, then the rest by time, up to the
 * batch size, and the next pass folds what is left into the version. Repeats count: members that state the same values fold too.
 */
private fun MemorySnapshot.actionFolds(
    policy: MemoryConsolidationPolicy,
    episodeId: MemoryEpisodeId,
    protectedEpisodeIds: Set<MemoryEpisodeId>,
    projectId: String?,
): List<ActionCluster> {
    val sections = ActionFold.actionSections(this)
    val steps = ActionFold.stepsOf(this, sections)
    if (steps.isEmpty()) return emptyList()
    val episodesById = episodes.associateBy(MemoryEpisode::id)
    val superseded = edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to }
    val folded = edges.filter { it.relation == MemoryRelationKind.CondensedFrom }.mapTo(hashSetOf()) { it.to }
    val current = nodes.filter { node ->
        node.id in steps && node.id !in superseded && node.id !in folded &&
            node.sourceEpisodeIds.isNotEmpty() &&
            node.sourceEpisodeIds.none { it in protectedEpisodeIds } &&
            node.sourceEpisodeIds.all { episodesById[it]?.projectId == projectId }
    }
    fun latest(node: MemoryNode): Long = node.sourceEpisodeIds.mapNotNull { episodesById[it]?.createdAtEpochMillis }.maxOrNull() ?: Long.MAX_VALUE
    val batch = maxOf(policy.condensationBatchSize, 3)
    return current.groupBy { steps.getValue(it.id).frame }
        .filterValues { group -> group.size >= 2 && group.any { episodeId in it.sourceEpisodeIds } }
        .entries.sortedBy { it.key }
        .mapNotNull { (_, group) ->
            val members = group
                .sortedWith(compareByDescending<MemoryNode> { it.metadata["semanticSource"] == ActionFold.SOURCE }.thenBy { latest(it) }.thenBy { it.id.value })
                .take(batch)
            ActionFold.plan(members.map { it to steps.getValue(it.id) })?.let { ActionCluster(members, it) }
        }
}

private fun instructionFor(stage: MemoryConsolidationStage): String = when (stage) {
    MemoryConsolidationStage.Sectioning ->
        "Split only these source chunks into granular, self-contained memory sections. Preserve source links."
    MemoryConsolidationStage.Salience ->
        "Keep only information worth remembering under the retention rules. Create Context nodes for retained sections; omit only bookkeeping noise and transient chatter."
    MemoryConsolidationStage.Tags ->
        "Create as many useful semantic noun/entity and verb/action index tags as the retained context supports, then link each tag to its evidence. Code symbols and operations are first-class semantic candidates."
    MemoryConsolidationStage.Phrases ->
        "Combine noun/entity and verb/action indexes into short, precise phrases supported by the supplied context. Do not decide which interpretation is correct."
    MemoryConsolidationStage.Summaries ->
        "Generalize related phrases into compact paragraphs that preserve their ideas and purposes without inventing facts or adjudicating them."
    MemoryConsolidationStage.Categories ->
        "Assign reusable conceptual category/subject tags to the summaries. Categorize for recall only; do not judge truth or preference."
    MemoryConsolidationStage.Associations ->
        "Link only neutral semantic similarity or association supported by shared topics, concepts, entities, actions, or proximity. Do not infer contradiction, truth, falsity, or reconciliation."
    MemoryConsolidationStage.Condensation ->
        "Mechanically restate these highly similar same-level representations as exactly one compact representation that keeps every source's values. Link it to every supplied source with CondensedFrom. Do not judge which source is right; the sources stay in memory."
    MemoryConsolidationStage.Complete -> "No work."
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
