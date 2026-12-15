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
 * persistence costs the size of the change. The decoded snapshot and ID index stay in memory for the
 * snapshot-based consolidator and GRIP; the database is the source of truth on open.
 *
 * The schema must already exist on [driver] (platform factories create it). One instance per
 * database per process: the cache assumes nothing else writes those tables.
 */
class SqlMemoryStore(
    private val driver: SqlDriver,
    private val json: Json = SettingsMemoryStore.defaultJson,
    /** A workflow's own records in a lineage bank: may reference its ancestors' records (see [LineageMemoryStore]). */
    private val allowExternalReferences: Boolean = false,
) : ClosableMemoryStore {
    private val database = MemoryDatabase(driver)
    private val queries = database.memoryQueries
    private val mutex = Mutex()
    private var cached: MemorySnapshot? = null
    private var ids: MemoryIdIndex? = null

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

        override suspend fun save(space: String, vectors: List<StoredVector>) {
            if (vectors.isEmpty()) return
            database.transaction {
                vectors.forEach { queries.upsertVector(it.nodeId, space, it.textHash.toLong(), VectorCodec.encode(it.vector)) }
            }
        }
    }

    /** Releases the database connection; the store is reopened from its file, not reused. */
    override fun close() = driver.close()

    override suspend fun read(): MemorySnapshot = mutex.withLock { loadUnlocked() }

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

    /** Whether every memory already in the bank has its words in `memory_term` (a bank made before the table existed is filled once). */
    private var termsReady = false

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = mutex.withLock {
        if (terms.isEmpty() || limit <= 0) return@withLock emptyList()
        ensureTermIndexUnlocked()
        terms.distinct().chunked(ID_CHUNK).flatMap { chunk -> queries.termCandidates(chunk, limit.toLong()).awaitAsList().map { it.node_id to it.hits } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, hits) -> hits.sum() }.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(limit).map { MemoryNodeId(it.key) }
    }

    override val supportsKeyedRecall: Boolean get() = true

    override suspend fun memoryCount(): Int = mutex.withLock { queries.clerkCount().awaitAsOne().toInt() }

    override suspend fun termMemoryCount(term: String): Int? = mutex.withLock {
        ensureTermIndexUnlocked()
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

    /** Whether every episode already in the bank has its source session recorded in the column (a bank made before it existed is filled once, a page at a time). */
    private var sourcesReady = false

    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = mutex.withLock {
        ensureEpisodeSourcesUnlocked()
        queries.episodesBySource(sourceSessionId).awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) }
    }

    private suspend fun ensureEpisodeSourcesUnlocked() {
        if (sourcesReady) return
        var after = ""
        while (true) {
            val page = queries.episodesWithoutSource(after, TERM_PAGE.toLong()).awaitAsList()
            if (page.isEmpty()) break
            database.transaction {
                page.forEach { row -> queries.setEpisodeSource(decodeRow(MemoryEpisode.serializer(), row.body).sourceSessionId, row.id) }
            }
            after = page.last().id
            if (page.size < TERM_PAGE) break
        }
        sourcesReady = true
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

    override suspend fun revision(): Long = mutex.withLock { cached?.revision ?: (queries.revision().awaitAsOneOrNull()?.toLong() ?: 0L) }

    override suspend fun episodeIds(): List<MemoryEpisodeId> = mutex.withLock { queries.allEpisodeIds().awaitAsList().map { MemoryEpisodeId(it) } }

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = mutex.withLock {
        ids.map { it.value }.distinct().chunked(ID_CHUNK).flatMap { chunk ->
            queries.episodesByIds(chunk).awaitAsList().map { decodeRow(MemoryEpisode.serializer(), it) }
        }
    }

    /** Fills the word index for memories written before it existed: a page at a time, resuming where it stopped. */
    private suspend fun ensureTermIndexUnlocked() {
        if (termsReady) return
        if (queries.metaValue(TERMS_COMPLETE).awaitAsOneOrNull() == "1") { termsReady = true; return }
        var after = queries.metaValue(TERMS_CURSOR).awaitAsOneOrNull().orEmpty()
        while (true) {
            val page = queries.nodesAfterRow(after, TERM_PAGE.toLong()).awaitAsList()
            if (page.isEmpty()) break
            database.transaction {
                page.forEach { row ->
                    val node = decodeRow(MemoryNode.serializer(), row.body)
                    if (node.kind.isClerkMemory) memoryIndexTerms(node).forEach { term -> queries.insertTerm(term, node.id.value) }
                }
                after = page.last().id
                queries.setMeta(TERMS_CURSOR, after)
            }
            if (page.size < TERM_PAGE) break
        }
        queries.setMeta(TERMS_COMPLETE, "1")
        termsReady = true
    }

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
        mutex.withLock {
            // One validation path, loaded or not: the revision row and the rows the mutation names (commitByKeyUnlocked).
            if (!commitByKeyUnlocked(expectedRevision, mutation)) return@withLock false
            // A bank held in memory follows the commit incrementally; if that ever disagrees with the keyed verdict it is dropped and reloaded.
            val held = cached
            val heldIds = ids
            if (held != null && heldIds != null) {
                cached = try { held.applyMutation(mutation, heldIds) } catch (failure: Exception) { ids = null; null }
            }
            true
        }

    /**
     * A commit, on a bank held in memory or not: it reads the revision and only the rows the mutation names
     * (by key), runs the same validation ([applyMutation]) over that slice, and writes. A bank not held
     * in memory stays unloaded (the next [read] loads it fresh); one that is held is advanced by [commit].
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

    override suspend fun replace(snapshot: MemorySnapshot) {
        mutex.withLock {
            database.transaction {
                deleteAll()
                writeMutation(
                    MemoryStoreMutation(
                        episodesToAdd = snapshot.episodes,
                        sectionsToAdd = snapshot.sections,
                        nodesToAdd = snapshot.nodes,
                        edgesToAdd = snapshot.edges,
                        queueUpserts = snapshot.queue,
                        condensationDeclinesToAdd = snapshot.declinedCondensations,
                    ),
                )
                queries.setRevision(snapshot.revision.toString())
                // Every memory was just written with its words: nothing is left to fill.
                queries.setMeta(TERMS_COMPLETE, "1")
            }
            termsReady = true
            cached = snapshot
            ids = MemoryIdIndex(snapshot, allowExternalReferences)
        }
    }

    override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot): Boolean = mutex.withLock {
        if (loadUnlocked().revision != expectedRevision) return@withLock false
        val next = snapshot.copy(revision = expectedRevision + 1)
        try {
            database.transaction {
                deleteAll()
                writeMutation(
                    MemoryStoreMutation(
                        episodesToAdd = next.episodes,
                        sectionsToAdd = next.sections,
                        nodesToAdd = next.nodes,
                        edgesToAdd = next.edges,
                        queueUpserts = next.queue,
                        condensationDeclinesToAdd = next.declinedCondensations,
                    ),
                )
                queries.setRevision(next.revision.toString())
                // Every memory was just written with its words: nothing is left to fill.
                queries.setMeta(TERMS_COMPLETE, "1")
            }
            termsReady = true
        } catch (failure: Throwable) {
            cached = null
            ids = null
            throw failure
        }
        cached = next
        ids = MemoryIdIndex(next, allowExternalReferences)
        true
    }

    suspend fun clear() = replace(MemorySnapshot())

    /** A keyed read that cannot decode a row is a corrupt bank, like a failed whole-bank read, not a raw serialization error. */
    private fun <T> decodeRow(serializer: kotlinx.serialization.KSerializer<T>, text: String): T =
        try { json.decodeFromString(serializer, text) } catch (failure: kotlinx.serialization.SerializationException) {
            throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired or cleared.", failure)
        } catch (failure: IllegalArgumentException) {
            throw MemoryStoreCorruptionException("Memory database holds an unreadable record and must be repaired or cleared.", failure)
        }

    private suspend fun loadUnlocked(): MemorySnapshot {
        cached?.let { return it }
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
            throw MemoryStoreCorruptionException("Memory database is unreadable and must be repaired or cleared.", failure)
        }
        cached = snapshot
        ids = MemoryIdIndex(snapshot, allowExternalReferences)
        // What a bank holds is the first thing to know when memory runs short: logged once per load (to logcat on Android, as the world's build lines are).
        println(memoryLoadLine(snapshot, started.elapsedNow().inWholeMilliseconds))
        return snapshot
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

    private suspend fun deleteAll() {
        queries.deleteTerms()
        termsReady = false
        queries.deleteMeta()
        queries.deleteEpisodes()
        queries.deleteSections()
        queries.deleteNodes()
        queries.deleteEdges()
        queries.deleteQueue()
        queries.deleteDeclined()
        // The cached vectors belong to the records just cleared.
        queries.deleteVectors()
    }

}

/** The one line logged when a bank is read from disk: how many records it holds and how long reading them took. Counts only, never content. */
internal fun memoryLoadLine(snapshot: MemorySnapshot, millis: Long): String =
    "AiveMemory bank loaded: revision ${snapshot.revision}, ${snapshot.episodes.size} episodes, ${snapshot.sections.size} sections, " +
        "${snapshot.nodes.size} nodes, ${snapshot.edges.size} links, ${snapshot.queue.size} queued, in $millis ms"

/** Vectors read back at a time, so a large bank is not held twice while it loads. */
private const val VECTOR_PAGE = 1_000
private const val ID_CHUNK = 500
private const val TERM_PAGE = 500
private const val TERMS_COMPLETE = "terms_complete"
private const val TERMS_CURSOR = "terms_cursor_id"
