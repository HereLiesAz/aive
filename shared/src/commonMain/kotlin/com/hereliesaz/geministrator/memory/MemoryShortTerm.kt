package com.hereliesaz.geministrator.memory

/**
 * What the consolidators work on while the app is awake: the workflow's own bank, its short-term memory, as a store. Reading it never loads the
 * ancestors' banks (the long-term memory); writing it goes through the lineage store, which stamps the records and checks that anything an edge
 * cites in an ancestor exists there, by key. Recall still reads the whole lineage (docs/architecture/SLEEP.md).
 */
internal class ShortTermView(private val lineage: LineageMemoryStore) : MemoryStore {
    override suspend fun read(): MemorySnapshot = lineage.ownSnapshot()

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = lineage.commit(expectedRevision, mutation)

    /** The revision and the queue are the workflow's own in the lineage view too, so neither reads a bank. */
    override suspend fun revision(): Long = lineage.revision()

    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = lineage.queueEntries(status)

    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = lineage.ownNodesInEpisode(episodeId, kinds)

    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = lineage.ownRelatedCandidates(terms, ids)

    override suspend fun supersededAmong(ids: Collection<MemoryNodeId>): Set<MemoryNodeId> = lineage.ownSupersededAmong(ids)

    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = lineage.ownEdgesOfRelation(relation, minWeight)

    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> =
        lineage.ownEdgesOfRelationTouching(relation, ids)

    override val vectors: MemoryVectorStore? get() = lineage.vectors

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = lineage.nodesByIds(ids)

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = lineage.edgesTouching(id, limit)

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = lineage.candidatesByTerms(terms, limit)

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = lineage.episodesByIds(ids)

    override val supportsKeyedRecall: Boolean get() = lineage.supportsKeyedRecall

    override suspend fun memoryCount(): Int = lineage.memoryCount()

    override suspend fun termMemoryCount(term: String): Int? = lineage.termMemoryCount(term)

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = lineage.recentClerkNodes(limit, offset)
    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> = lineage.clerkNodesWithoutVectors(space, limit)
    override suspend fun physicalBanks(): List<PhysicalBank> = lineage.physicalBanks()
}
