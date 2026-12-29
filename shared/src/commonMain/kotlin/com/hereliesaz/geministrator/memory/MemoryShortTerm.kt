package com.hereliesaz.geministrator.memory

/**
 * What the consolidators work on while the app is awake: the workflow's own bank, its short-term memory, as a store. Reading it never loads the
 * ancestors' banks (the long-term memory); writing it goes through the lineage store, which stamps the records and checks that anything an edge
 * cites in an ancestor exists there, by key. Recall still reads the whole lineage (docs/architecture/SLEEP.md).
 *
 * Every read is the own bank's, except the three that look up single memories by their ids or their links: those may be an ancestor's.
 */
internal class ShortTermView(private val lineage: LineageMemoryStore) : MemoryStore by lineage.ownBank {
    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean = lineage.commit(expectedRevision, mutation)

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = lineage.nodesByIds(ids)

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = lineage.edgesTouching(id, limit)

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = lineage.candidatesByTerms(terms, limit)

    /** The lineage's banks, own first: what is indexed and embedded reaches the ancestors too. */
    override suspend fun physicalBanks(): List<PhysicalBank> = lineage.physicalBanks()

    override suspend fun memoryCount(): Int = lineage.memoryCount()

    override suspend fun termMemoryCount(term: String): Int? = lineage.termMemoryCount(term)

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = lineage.recentClerkNodes(limit, offset)

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> = lineage.clerkNodesWithoutVectors(space, limit)
}
