package com.hereliesaz.geministrator.memory

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.db.SqlDriver
import com.hereliesaz.geministrator.memory.db.MemoryDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.hereliesaz.geministrator.vector.VectorCodec
import kotlinx.serialization.json.Json
import kotlin.time.TimeSource

/**
 * The memory graph in SQLite (SQLDelight), one row per record.
 *
 * Every commit is one transaction that inserts only the mutation's rows and bumps the revision, so
 * persistence costs the size of the change. The store holds no decoded copy of the bank: [read] decodes it
 * from the database, [readSince] decodes only the rows added since an earlier read, and whoever wants to keep
 * a bank in memory (recall's per-bank index, the bank snapshot held under [RecallIndexBudget]) holds it once,
 * under one budget (docs/architecture/BOUNDED_MEMORY.md).
 *
 * The schema must already exist on [driver] (platform factories create it). One instance per
 * database per process: the store's mutex is what keeps a revision read and the rows read after it consistent.
 */
class SqlMemoryStore(
    private val driver: SqlDriver,
    private val json: Json = SettingsMemoryStore.defaultJson,
    /** A workflow's own records in a lineage bank: may reference its ancestors' records (see [LineageMemoryStore]). */
    private val allowExternalReferences: Boolean = false,
    /** The database file, when there is one ([MemoryStore.bankFilePath]). */
    override val bankFilePath: String? = null,
) : ClosableMemoryStore {
    private val database = MemoryDatabase(driver)
    private val queries = database.memoryQueries
    private val mutex = Mutex()

    override val vectors: MemoryVectorStore = object : MemoryVectorStore {
        override suspend fun load(space: String, action: (String, Int, FloatArray) -> Unit) {
            var after = ""
            while (true) {
                val page = queries.vectorsOfSpace(space, after, VECTOR_PAGE.toLong()).awaitAsList()
                page.forEach { row ->
                    // A row that cannot be read is a cache miss, not an error: the vector is embedded again.
                    runCatching { VectorCodec.decode(row.bytes) }.getOrNull()?.let { action(row.node_id, row.text_hash.toInt(), it) }
                }
                if (page.size < VECTOR_PAGE) return
                after = page.last().node_id
            }
        }

        override suspend fun fetch(space: String, nodeIds: Collection<String>): Map<String, FloatArray> {
            val found = HashMap<String, FloatArray>()
            nodeIds.distinct().chunked(ID_CHUNK).forEach { chunk ->
                queries.vectorsByIds(space, chunk).awaitAsList().forEach { row ->
                    runCatching { VectorCodec.decode(row.bytes) }.getOrNull()?.let { found[row.node_id] = it }
                }
            }
            return found
        }

        override suspend fun fetchHashed(space: String, nodeIds: Collection<String>): Map<String, StoredVector> {
            val found = HashMap<String, StoredVector>()
            nodeIds.distinct().chunked(ID_CHUNK).forEach { chunk ->
                queries.vectorsByIds(space, chunk).awaitAsList().forEach { row ->
                    runCatching { VectorCodec.decode(row.bytes) }.getOrNull()?.let { found[row.node_id] = StoredVector(row.node_id, row.text_hash.toInt(), it) }
                }
            }
            return found
        }

        override suspend fun save(space: String, vectors: List<StoredVector>) {
            if (vectors.isEmpty()) return
            database.transaction {
                vectors.forEach { queries.upsertVector(it.nodeId, space, it.textHash.toLong(), VectorCodec.encode(it.vector)) }
            }
        }
    }

    /** Releases the database connection; the store is reopened from its file, not reused. */
    override fun close() = driver.close()

    /**
     * The file Rust reads this bank from for a whole-bank read (docs/RUST-MEMORY-SWITCHOVER.md, slice 3): on Android and the desktop, the bank's
     * file; null for a store with none and in the browser, which read through [driver].
     */
    private val nativePath: String? get() = bankFilePath?.takeIf { nativeBankReadSupported }

    override suspend fun read(): MemorySnapshot = mutex.withLock {
        val path = nativePath ?: return@withLock loadUnlocked()
        val started = TimeSource.Monotonic.markNow()
        val rows = readBankNatively(path) ?: return@withLock loadUnlocked()
        snapshotOf(rows, null).also { println(memoryLoadLine(it, started.elapsedNow().inWholeMilliseconds)) }
    }

    override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot = mutex.withLock {
        val path = nativePath ?: return@withLock readSinceUnlocked(previous)
        val started = TimeSource.Monotonic.markNow()
        val rows = readBankSinceNatively(path, previous) ?: return@withLock readSinceUnlocked(previous)
        snapshotOf(rows, previous).also { if (rows.whole && !rows.unchanged) println(memoryLoadLine(it, started.elapsedNow().inWholeMilliseconds)) }
    }

    /** [read] through this store's own driver: what Rust's whole-bank read is compared with (`NativeCoreParityTest`). */
    internal suspend fun readInKotlin(): MemorySnapshot = mutex.withLock { loadUnlocked() }

    /** [readSince] through this store's own driver: the oracle of Rust's incremental read. */
    internal suspend fun readSinceInKotlin(previous: MemorySnapshot): MemorySnapshot = mutex.withLock { readSinceUnlocked(previous) }

    private suspend fun readSinceUnlocked(previous: MemorySnapshot): MemorySnapshot {
        val revision = queries.revision().awaitAsOneOrNull()?.toLong() ?: 0L
        // Add-only: the same revision is the same bank (a queue change is a commit too), so what was read then is what is here.
        if (revision == previous.revision) return previous
        if (revision < previous.revision) return loadUnlocked()
        return tailUnlocked(previous, revision) ?: loadUnlocked()
    }

    /**
     * What Rust read ([rows], undecoded bodies) as a snapshot: the bank whole, or [previous] with the rows added since (every record [previous] holds is
     * shared, not decoded again), or [previous] itself when the bank has not moved. A body that cannot be decoded is a corrupt bank, as in [loadUnlocked].
     */
    private fun snapshotOf(rows: NativeBankRows, previous: MemorySnapshot?): MemorySnapshot {
        if (rows.unchanged && previous != null) return previous
        val held = previous?.takeUnless { rows.whole }
        try {
            return MemorySnapshot(
                revision = rows.revision,
                episodes = held?.episodes.orEmpty() + rows.episodes.map { decodeRow(MemoryEpisode.serializer(), it) },
                sections = held?.sections.orEmpty() + rows.sections.map { json.decodeFromString(MemorySection.serializer(), it) },
                nodes = held?.nodes.orEmpty() + rows.nodes.map { decodeRow(MemoryNode.serializer(), it) },
                edges = held?.edges.orEmpty() + rows.edges.map { decodeRow(MemoryEdge.serializer(), it) },
                queue = rows.queue.map { json.decodeFromString(MemoryQueueEntry.serializer(), it) },
                declinedCondensations = rows.declinedCondensations,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (corrupt: MemoryStoreCorruptionException) {
            throw corrupt
        } catch (failure: Exception) {
            throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired.", failure)
        }
    }

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = mutex.withLock {
        // SQLite caps the variables of one statement: ask in chunks.
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMap { chunk ->
            queries.nodesByIds(chunk).awaitAsList().map { decodeRow(MemoryNode.serializer(), it) }
        }
    }

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = mutex.withLock {
        if (limit <= 0) emptyList()
        else queries.edgesTouching(id.value, id.value, limit.toLong()).awaitAsList().map { decodeRow(MemoryEdge.serializer(), it) }
    }

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = mutex.withLock {
        if (terms.isEmpty() || limit <= 0) return@withLock emptyList()
        terms.distinct().chunked(ID_CHUNK).flatMap { chunk -> queries.termCandidates(chunk, limit.toLong()).awaitAsList().map { it.node_id to it.hits } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, hits) -> hits.sum() }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(limit).map { MemoryNodeId(it.key) }
    }

    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = mutex.withLock {
        // Each row comes with its place in the bank (its rowid: rows are never deleted, so it is the order they were written), so the answer is in bank order.
        val byPlace = HashMap<Long, MemoryNode>()
        terms.distinct().chunked(ID_CHUNK).forEach { chunk ->
            queries.nodesHoldingTerms(chunk).awaitAsList().forEach { row -> byPlace[row.place] = decodeRow(MemoryNode.serializer(), row.body) }
        }
        ids.map { it.value }.distinct().chunked(ID_CHUNK).forEach { chunk ->
            queries.nodesWithPlace(chunk).awaitAsList().forEach { row -> byPlace[row.place] = decodeRow(MemoryNode.serializer(), row.body) }
        }
        byPlace.entries.sortedBy { it.key }.map { it.value }.filter { it.kind.isClerkMemory }
    }

    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = mutex.withLock {
        if (kinds.isEmpty()) emptyList()
        else queries.nodesInEpisode(episodeId.value, kinds.map { it.name }).awaitAsList().map { decodeRow(MemoryNode.serializer(), it) }
    }

    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = mutex.withLock {
        queries.edgesOfRelation(relation.name).awaitAsList().map { decodeRow(MemoryEdge.serializer(), it) }.filter { it.weight >= minWeight }
    }

    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> = mutex.withLock {
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMap { chunk ->
            queries.edgesOfRelationTouching(relation.name, chunk, chunk).awaitAsList().map { decodeRow(MemoryEdge.serializer(), it) }
        }.distinctBy { it.id }
    }

    override suspend fun supersededAmong(ids: Collection<MemoryNodeId>): Set<MemoryNodeId> = mutex.withLock {
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMapTo(hashSetOf()) { chunk ->
            queries.supersededAmong(chunk).awaitAsList().map { MemoryNodeId(it) }
        }
    }

    override val supportsKeyedRecall: Boolean get() = true

    override suspend fun memoryCount(): Int = mutex.withLock { queries.clerkCount().awaitAsOne().toInt() }

    override suspend fun termMemoryCount(term: String): Int? = mutex.withLock {
        queries.termMemoryCount(term).awaitAsOne().toInt()
    }

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = mutex.withLock {
        if (limit <= 0 || offset < 0) emptyList()
        else queries.recentClerkNodes(limit.toLong(), offset.toLong()).awaitAsList().map { decodeRow(MemoryNode.serializer(), it) }
    }

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> = mutex.withLock {
        if (limit <= 0) emptyList()
        else queries.nodesWithoutVectors(space, limit.toLong()).awaitAsList().map { decodeRow(MemoryNode.serializer(), it) }
    }

    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = mutex.withLock {
        queries.episodesBySource(sourceSessionId).awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) }
    }

    override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> = mutex.withLock {
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMap { chunk ->
            queries.sectionsByIds(chunk).awaitAsList().map { decodeRow(MemorySection.serializer(), it) }
        }
    }

    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = mutex.withLock {
        queries.queueByStatus(status.name).awaitAsList().map { decodeRow(MemoryQueueEntry.serializer(), it) }
    }

    override suspend fun firstNodeId(): MemoryNodeId? = mutex.withLock { queries.firstNodeId().awaitAsOneOrNull()?.let { MemoryNodeId(it) } }

    override suspend fun revision(): Long = mutex.withLock { queries.revision().awaitAsOneOrNull()?.toLong() ?: 0L }

    override suspend fun episodeIds(): List<MemoryEpisodeId> = mutex.withLock { queries.allEpisodeIds().awaitAsList().map { MemoryEpisodeId(it) } }

    /**
     * Rows are never deleted and a plain insert takes the next rowid, so the episode at position [counted] (1-based) has rowid [counted]: the
     * ids after it are a rowid range, read in the time of the new rows. Null when that row is not [last] (the bank no longer starts as it did).
     */
    override suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? = mutex.withLock {
        if (counted < 0) return@withLock null
        if (counted > 0 && queries.episodeIdAtRowid(counted.toLong()).awaitAsOneOrNull() != last?.value) return@withLock null
        queries.episodeIdsAfterRowid(counted.toLong()).awaitAsList().map { MemoryEpisodeId(it) }
    }

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = mutex.withLock {
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMap { chunk ->
            queries.episodesByIds(chunk).awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) }
        }
    }

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
        // The revision row and the rows the mutation names (commitByKeyUnlocked): the bank is never loaded for a commit.
        mutex.withLock { commitByKeyUnlocked(expectedRevision, mutation) }

    /**
     * A commit: it reads the revision and only the rows the mutation names (by key), runs the same validation
     * ([applyMutation]) over that slice, and writes. The bank is not loaded by it.
     */
    private suspend fun commitByKeyUnlocked(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean {
        val revision = queries.revision().awaitAsOneOrNull()?.toLong() ?: 0L
        if (revision != expectedRevision) return false
        val slice = sliceFor(mutation, revision)
        val index = MemoryIdIndex(MemorySnapshot(), allowExternalReferences).also { it.addExisting(mutation) }
        // Validates against the slice; the result is discarded, only the verdict matters.
        slice.applyMutation(mutation, index)
        database.transaction {
            writeMutation(mutation)
            queries.setRevision((revision + 1).toString())
        }
        return true
    }

    private suspend fun MemoryIdIndex.addExisting(mutation: MemoryStoreMutation) {
        val episodes = mutation.episodesToAdd.map { it.id.value } + mutation.sectionsToAdd.map { it.episodeId.value } +
            mutation.nodesToAdd.flatMap { n -> n.sourceEpisodeIds.map { it.value } } + mutation.queueUpserts.map { it.episodeId.value }
        val sections = mutation.sectionsToAdd.map { it.id.value } + mutation.nodesToAdd.flatMap { n -> n.sourceSectionIds.map { it.value } }
        val nodes = mutation.nodesToAdd.map { it.id.value } + mutation.edgesToAdd.flatMap { listOf(it.from.value, it.to.value) }
        val edges = mutation.edgesToAdd.map { it.id.value }
        this.episodes += keyed(episodes) { queries.existingEpisodeIds(it).awaitAsList() }.map(::MemoryEpisodeId)
        this.sections += keyed(sections) { queries.existingSectionIds(it).awaitAsList() }.map(::MemorySectionId)
        this.nodes += keyed(nodes) { queries.existingNodeIds(it).awaitAsList() }.map(::MemoryNodeId)
        this.edges += keyed(edges) { queries.existingEdgeIds(it).awaitAsList() }.map(::MemoryEdgeId)
    }

    private suspend fun <T> keyed(keys: Collection<String>, ask: suspend (List<String>) -> List<T>): List<T> =
        keys.distinct().chunked(ID_CHUNK).flatMap { ask(it) }

    /** The queue entries the upserts collide with, and, for rewrites, the superseded memories with the links that give them their weight. */
    private suspend fun sliceFor(mutation: MemoryStoreMutation, revision: Long): MemorySnapshot {
        val queue = (
            keyed(mutation.queueUpserts.map { it.id.value }) { queries.queueByIds(it).awaitAsList() } +
                keyed(mutation.queueUpserts.map { it.sequence.toString() }) { chunk -> queries.queueBySequences(chunk.map(String::toLong)).awaitAsList() }
            ).distinct().map { json.decodeFromString(MemoryQueueEntry.serializer(), it) }
        val superseded = mutation.edgesToAdd.filter { it.relation == MemoryRelationKind.Supersedes }.map { it.to.value }
        val nodes = keyed(superseded) { queries.nodesByIds(it).awaitAsList() }.map { json.decodeFromString(MemoryNode.serializer(), it) }
        val edges = nodes.flatMap { node ->
            queries.edgesTouching(node.id.value, node.id.value, Int.MAX_VALUE.toLong()).awaitAsList()
        }.distinct().map { json.decodeFromString(MemoryEdge.serializer(), it) }
        return MemorySnapshot(revision = revision, nodes = nodes, edges = edges, queue = queue)
    }

    /** A keyed read that cannot decode a row is a corrupt bank, like a failed whole-bank read, not a raw serialization error. */
    private fun <T> decodeRow(serializer: kotlinx.serialization.KSerializer<T>, text: String): T =
        try { json.decodeFromString(serializer, text) } catch (failure: kotlinx.serialization.SerializationException) {
            throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
        } catch (failure: IllegalArgumentException) {
            throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired.", failure)
        }

    private suspend fun loadUnlocked(): MemorySnapshot {
        val started = TimeSource.Monotonic.markNow()
        val snapshot = try {
            MemorySnapshot(
                revision = queries.revision().awaitAsOneOrNull()?.toLong() ?: 0L,
                episodes = queries.allEpisodes().awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) },
                sections = queries.allSections().awaitAsList().map { json.decodeFromString(MemorySection.serializer(), it) },
                nodes = queries.allNodes().awaitAsList().map { decodeRow(MemoryNode.serializer(), it) },
                edges = queries.allEdges().awaitAsList().map { decodeRow(MemoryEdge.serializer(), it) },
                queue = queries.allQueue().awaitAsList().map { json.decodeFromString(MemoryQueueEntry.serializer(), it) },
                declinedCondensations = queries.allDeclined().awaitAsList(),
            )
        } catch (cancelled: CancellationException) {
            // A cancelled read says nothing about the database; it must not read as corruption.
            throw cancelled
        } catch (failure: Exception) {
            throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired.", failure)
        }
        // What a bank holds is the first thing to know when memory runs short: logged once per load (to logcat on Android, as the world's build lines are).
        println(memoryLoadLine(snapshot, started.elapsedNow().inWholeMilliseconds))
        return snapshot
    }

    /**
     * [previous] advanced to [revision] by the rows written since: each add-only table's rows after the count [previous] holds (a rowid range; the
     * last row [previous] holds must still be where it was, else null and the caller reads the bank whole), and the queue and declined clusters,
     * which change in place, read fresh. Every record [previous] holds is shared, not decoded again.
     */
    private suspend fun tailUnlocked(previous: MemorySnapshot, revision: Long): MemorySnapshot? {
        try {
            val episodes = previous.episodes.size.toLong()
            val sections = previous.sections.size.toLong()
            val nodes = previous.nodes.size.toLong()
            val edges = previous.edges.size.toLong()
            if (episodes > 0 && queries.episodeIdAtRowid(episodes).awaitAsOneOrNull() != previous.episodes.last().id.value) return null
            if (sections > 0 && queries.sectionIdAtRowid(sections).awaitAsOneOrNull() != previous.sections.last().id.value) return null
            if (nodes > 0 && queries.nodeIdAtRowid(nodes).awaitAsOneOrNull() != previous.nodes.last().id.value) return null
            if (edges > 0 && queries.edgeIdAtRowid(edges).awaitAsOneOrNull() != previous.edges.last().id.value) return null
            return MemorySnapshot(
                revision = revision,
                episodes = previous.episodes + queries.episodesAfterRowid(episodes).awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) },
                sections = previous.sections + queries.sectionsAfterRowid(sections).awaitAsList().map { json.decodeFromString(MemorySection.serializer(), it) },
                nodes = previous.nodes + queries.nodesAfterRowid(nodes).awaitAsList().map { decodeRow(MemoryNode.serializer(), it) },
                edges = previous.edges + queries.edgesAfterRowid(edges).awaitAsList().map { decodeRow(MemoryEdge.serializer(), it) },
                queue = queries.allQueue().awaitAsList().map { json.decodeFromString(MemoryQueueEntry.serializer(), it) },
                declinedCondensations = queries.allDeclined().awaitAsList(),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (corrupt: MemoryStoreCorruptionException) {
            throw corrupt
        } catch (failure: Exception) {
            throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired.", failure)
        }
    }

    private suspend fun writeMutation(mutation: MemoryStoreMutation) {
        mutation.episodesToAdd.forEach {
            queries.insertEpisode(it.id.value, it.projectId, it.createdAtEpochMillis, json.encodeToString(MemoryEpisode.serializer(), it), it.sourceSessionId)
        }
        mutation.sectionsToAdd.forEach {
            queries.insertSection(it.id.value, it.episodeId.value, json.encodeToString(MemorySection.serializer(), it))
        }
        mutation.nodesToAdd.filter { it.kind.isClerkMemory }.forEach { node ->
            memoryIndexTerms(node).forEach { term -> queries.insertTerm(term, node.id.value) }
        }
        mutation.nodesToAdd.forEach { node ->
            node.sourceEpisodeIds.forEach { queries.insertNodeEpisode(it.value, node.id.value) }
        }
        mutation.nodesToAdd.forEach {
            queries.insertNode(
                it.id.value, it.kind.name, it.text, it.createdAtEpochMillis,
                json.encodeToString(MemoryNode.serializer(), it),
            )
        }
        mutation.edgesToAdd.forEach {
            queries.insertEdge(
                it.id.value, it.from.value, it.to.value, it.relation.name,
                json.encodeToString(MemoryEdge.serializer(), it),
            )
        }
        mutation.queueUpserts.forEach {
            queries.upsertQueue(
                it.id.value, it.sequence, it.episodeId.value, it.stage.name, it.status.name,
                json.encodeToString(MemoryQueueEntry.serializer(), it),
            )
        }
        mutation.condensationDeclinesToAdd.forEach { queries.insertDeclined(it) }
    }

}

/** The one line logged when a bank is read from disk: how many records it holds and how long reading them took. Counts only, never content. */
internal fun memoryLoadLine(snapshot: MemorySnapshot, millis: Long): String =
    "AiveMemory bank loaded: revision ${snapshot.revision}, ${snapshot.episodes.size} episodes, ${snapshot.sections.size} sections, " +
        "${snapshot.nodes.size} nodes, ${snapshot.edges.size} links, ${snapshot.queue.size} queued, in $millis ms"

/** Vectors read back at a time, so a large bank is not held twice while it loads. */
private const val VECTOR_PAGE = 1_000
private const val ID_CHUNK = 500
