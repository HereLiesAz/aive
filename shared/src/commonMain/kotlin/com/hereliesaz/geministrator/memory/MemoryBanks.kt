package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/**
 * The physical memory banks: one store per workflow run, holding only the records that workflow
 * appended (its own SQLite database, or its own Settings keys). A workflow reads its ancestors' banks
 * through [LineageMemoryStore]; nothing is copied between banks. See [MemoryLineage] for the model.
 *
 * Each bank's store is opened with external references allowed (its records may cite its ancestors'),
 * and [store] wraps it in [WorkflowBankStore], which refuses any other workflow's episode.
 */
class MemoryBanks(
    private val openBank: suspend (workflowId: String) -> MemoryStore,
    private val registry: MemoryBankRegistry = InMemoryMemoryBankRegistry(),
    /** How many banks that hold a connection are kept open; the least recently used idle ones are closed past it. */
    private val maxOpen: Int = DEFAULT_MAX_OPEN_BANKS,
) {
    private class Slot(val store: MemoryStore) {
        var inUse = 0
    }

    private val mutex = Mutex()

    /** Open banks, least recently used first. */
    private val open = LinkedHashMap<String, Slot>()
    private val handles = HashMap<String, MemoryStore>()

    /**
     * Where the decoded copy of each bank is held, once, under the app's one memory budget (set by the layer controller; null keeps no copy, and every
     * read decodes the bank, as a bare store does). A bank's [WorkflowBankStore.read] returns the held copy advanced by the rows written since.
     */
    @kotlin.concurrent.Volatile
    internal var snapshotBudget: BankSnapshotBudget? = null

    /** How many writes each bank has taken through [store] since this start; see [stamp]. */
    private val writes = HashMap<String, Long>()

    private suspend fun noteWrite(key: String) {
        withContext(NonCancellable) { mutex.withLock { writes[key] = (writes[key] ?: 0L) + 1L } }
    }

    /**
     * A token that changes whenever [workflowId]'s bank does: the writes it has taken through [store], and, while its
     * store is held open, that store's own revision (which also catches a write made on the store directly). Equal
     * tokens mean the bank holds what it held when the first was taken, so a caller may keep a per-bank total and
     * re-read only the banks whose token moved. Throws what the bank's revision read throws when its open store is unreadable.
     */
    suspend fun stamp(workflowId: String): Pair<Long, Long> {
        val key = requireNotNull(memoryBankKey(workflowId)) { "A memory bank belongs to a workflow" }
        return mutex.withLock { (writes[key] ?: 0L) to (open[key]?.store?.revision() ?: -1L) }
    }

    /** [workflowId]'s own bank, opened on first use and reopened if it was closed while idle. */
    suspend fun store(workflowId: String): MemoryStore {
        val key = requireNotNull(memoryBankKey(workflowId)) { "A memory bank belongs to a workflow" }
        return mutex.withLock {
            handles.getOrPut(key) {
                registry.add(key)
                WorkflowBankStore(key, LeasedBankStore(key)) { snapshotBudget }
            }
        }
    }

    /**
     * Keeps [workflowId]'s bank open while [block] makes several reads of it, so a read of another bank meanwhile
     * cannot close it between them.
     */
    suspend fun <T> holding(workflowId: String, block: suspend () -> T): T {
        val key = requireNotNull(memoryBankKey(workflowId)) { "A memory bank belongs to a workflow" }
        return withBank(key) { block() }
    }

    /**
     * Runs [block] on the bank's open store. The bank counts as in use meanwhile, so it is never closed under
     * the call; once idle it may be closed (only a store with a connection to release) when too many are open.
     */
    private suspend fun <T> withBank(key: String, block: suspend (MemoryStore) -> T): T {
        val slot = mutex.withLock {
            val found = open.remove(key) ?: Slot(openBank(key))
            open[key] = found
            found.inUse++
            found
        }
        try {
            return block(slot.store)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    slot.inUse--
                    closeIdleBeyondLimit()
                }
            }
        }
    }

    private fun closeIdleBeyondLimit() {
        if (open.size <= maxOpen) return
        val iterator = open.entries.iterator()
        while (open.size > maxOpen && iterator.hasNext()) {
            val entry = iterator.next()
            val store = entry.value.store
            // A store with no connection to release (Settings, in memory) keeps its data in the slot: never dropped.
            if (entry.value.inUse == 0 && store is ClosableMemoryStore) {
                store.close()
                iterator.remove()
            }
        }
    }

    /**
     * Closes every open bank that holds a connection and is not in use; a closed bank reopens on its next call. A process that is
     * about to exit, or to hand its files to another reader, calls this: a writable bank folds its write-ahead log into its file when
     * it closes, and until then the file alone is not the bank.
     */
    suspend fun closeIdle() = mutex.withLock {
        val iterator = open.entries.iterator()
        while (iterator.hasNext()) {
            val slot = iterator.next().value
            val store = slot.store
            if (slot.inUse == 0 && store is ClosableMemoryStore) {
                store.close()
                iterator.remove()
            }
        }
    }

    private inner class LeasedBankStore(private val key: String) : MemoryStore {
        /** The bank's file, learned when the bank is first asked for its physical banks (the lease opens it for that). */
        @kotlin.concurrent.Volatile
        private var filePath: String? = null

        override val bankFilePath: String? get() = filePath

        override suspend fun physicalBanks(): List<PhysicalBank> {
            filePath = withBank(key) { it.bankFilePath }
            return super.physicalBanks()
        }

        override suspend fun read(): MemorySnapshot = withBank(key) { it.read() }

        override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot = withBank(key) { it.readSince(previous) }

        override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = withBank(key) { it.nodesByIds(ids) }

        override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = withBank(key) { it.edgesTouching(id, limit) }

        override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> =
            withBank(key) { it.candidatesByTerms(terms, limit) }

        override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = withBank(key) { it.episodesByIds(ids) }
        override suspend fun episodeIds(): List<MemoryEpisodeId> = withBank(key) { it.episodeIds() }
        override suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? = withBank(key) { it.episodeIdsAfter(counted, last) }
        override suspend fun revision(): Long = withBank(key) { it.revision() }
        override suspend fun firstNodeId(): MemoryNodeId? = withBank(key) { it.firstNodeId() }
        override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> = withBank(key) { it.sectionsByIds(ids) }
        override suspend fun sectionsInEpisode(episodeId: MemoryEpisodeId): List<MemorySection> = withBank(key) { it.sectionsInEpisode(episodeId) }
        override suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> = withBank(key) { it.tagsByWords(words) }
        override suspend fun lastQueueSequence(): Long = withBank(key) { it.lastQueueSequence() }
        override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = withBank(key) { it.queueEntries(status) }
        override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = withBank(key) { it.episodesBySource(sourceSessionId) }
        override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = withBank(key) { it.nodesInEpisode(episodeId, kinds) }
        override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = withBank(key) { it.relatedCandidates(terms, ids) }
        override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = withBank(key) { it.edgesOfRelation(relation, minWeight) }
        override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> = withBank(key) { it.edgesOfRelationTouching(relation, ids) }

        // A leased bank is a database bank: it answers keyed reads from its indexes.

        override suspend fun memoryCount(): Int = withBank(key) { it.memoryCount() }

        override suspend fun termMemoryCount(term: String): Int? = withBank(key) { it.termMemoryCount(term) }

        override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = withBank(key) { it.recentClerkNodes(limit, offset) }

        override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> =
            withBank(key) { it.clerkNodesWithoutVectors(space, limit) }

        /** The bank's vectors, reached through the lease like everything else (a closed bank is opened for the call). */
        override val vectors: MemoryVectorStore = object : MemoryVectorStore {
            override suspend fun load(space: String, action: (String, Int, FloatArray) -> Unit) {
                withBank(key) { it.vectors?.load(space, action) }
            }

            override suspend fun save(space: String, vectors: List<StoredVector>) {
                withBank(key) { it.vectors?.save(space, vectors) }
            }

            override suspend fun fetch(space: String, nodeIds: Collection<String>): Map<String, FloatArray> =
                withBank(key) { it.vectors?.fetch(space, nodeIds) } ?: emptyMap()

            override suspend fun fetchHashed(space: String, nodeIds: Collection<String>): Map<String, StoredVector> =
                withBank(key) { it.vectors?.fetchHashed(space, nodeIds) } ?: emptyMap()

            override suspend fun tagsWithoutVectors(space: String, limit: Int): List<String> =
                withBank(key) { it.vectors?.tagsWithoutVectors(space, limit) }.orEmpty()

            override suspend fun linkTags(space: String, tags: List<String>, vectors: List<FloatArray>) {
                withBank(key) { it.vectors?.linkTags(space, tags, vectors) }
            }
        }

        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
            withBank(key) { it.commit(expectedRevision, mutation) }.also { noteWrite(key) }

    }

    /** Every workflow with a bank, by id. */
    suspend fun known(): List<String> =
        (registry.known() + mutex.withLock { handles.keys.toList() }).distinct().sorted()

    companion object {
        const val DEFAULT_MAX_OPEN_BANKS: Int = 8
    }
}

/** A non-blank id, or null. */
fun memoryBankKey(id: String?): String? = id?.takeIf(String::isNotBlank)

/** Prefix of the workflow identity a session outside any workflow run gets. */
const val SESSION_WORKFLOW_PREFIX: String = "session:"

/**
 * The workflow a session's memory belongs to: its workflow run, or, outside any workflow, the
 * session itself as a root workflow (`session:` plus its task run id, else its session id).
 */
fun memoryWorkflowOf(workflowRunId: String?, taskRunId: String?, sessionId: String? = null): String =
    memoryBankKey(workflowRunId)
        ?: SESSION_WORKFLOW_PREFIX + requireNotNull(memoryBankKey(taskRunId) ?: memoryBankKey(sessionId)) {
            "A session outside any workflow needs a task run or session id"
        }

/** A file- and key-safe, collision-free stem: `w-` plus the id's stable hash and a readable prefix. */
fun memoryBankFileStem(workflowId: String): String {
    val key = requireNotNull(memoryBankKey(workflowId)) { "A memory bank belongs to a workflow" }
    val readable = key.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32)
    return "w-${stableHash(key)}" + if (readable.isEmpty()) "" else "-$readable"
}

/** One workflow's own bank. Refuses to store an episode of any other workflow (commit and replace). */
class WorkflowBankStore(
    val workflowId: String,
    private val delegate: MemoryStore,
    /** The budget that holds this bank's decoded copy, or null for none (every read then decodes the bank). */
    private val snapshotBudget: () -> BankSnapshotBudget? = { null },
) : MemoryStore {
    /** This bank decoded whole: the copy held under the budget, advanced by the rows written since, else read from the start. */
    override suspend fun read(): MemorySnapshot {
        val budget = snapshotBudget() ?: return delegate.read()
        return budget.bankSnapshot(this) { previous ->
            when {
                previous == null -> delegate.read()
                delegate.revision() == previous.revision -> previous
                else -> delegate.readSince(previous)
            }
        }
    }

    override suspend fun readSince(previous: MemorySnapshot): MemorySnapshot = delegate.readSince(previous)

    override val vectors: MemoryVectorStore? get() = delegate.vectors

    /** The delegate's file: the native core reads the bank by it. This store stays its own physical bank. */
    override val bankFilePath: String? get() = delegate.bankFilePath

    override suspend fun physicalBanks(): List<PhysicalBank> {
        delegate.physicalBanks() // a leased delegate learns its file here
        return super.physicalBanks()
    }

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> = delegate.nodesByIds(ids)

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> = delegate.edgesTouching(id, limit)

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> = delegate.candidatesByTerms(terms, limit)

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> = delegate.episodesByIds(ids)
    override suspend fun episodeIds(): List<MemoryEpisodeId> = delegate.episodeIds()
    override suspend fun episodeIdsAfter(counted: Int, last: MemoryEpisodeId?): List<MemoryEpisodeId>? = delegate.episodeIdsAfter(counted, last)
    override suspend fun revision(): Long = delegate.revision()
    override suspend fun firstNodeId(): MemoryNodeId? = delegate.firstNodeId()
    override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> = delegate.sectionsByIds(ids)
    override suspend fun sectionsInEpisode(episodeId: MemoryEpisodeId): List<MemorySection> = delegate.sectionsInEpisode(episodeId)
    override suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> = delegate.tagsByWords(words)
    override suspend fun lastQueueSequence(): Long = delegate.lastQueueSequence()
    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = delegate.queueEntries(status)
    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> = delegate.episodesBySource(sourceSessionId)
    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = delegate.nodesInEpisode(episodeId, kinds)
    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = delegate.relatedCandidates(terms, ids)
    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = delegate.edgesOfRelation(relation, minWeight)
    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> = delegate.edgesOfRelationTouching(relation, ids)

    override suspend fun memoryCount(): Int = delegate.memoryCount()

    override suspend fun termMemoryCount(term: String): Int? = delegate.termMemoryCount(term)

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> = delegate.recentClerkNodes(limit, offset)
    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> = delegate.clerkNodesWithoutVectors(space, limit)

    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean {
        requireOwn(mutation.episodesToAdd)
        return delegate.commit(expectedRevision, mutation)
    }

    private fun requireOwn(episodes: List<MemoryEpisode>) {
        val foreign = episodes.filter { it.workflowRunId != workflowId }
        if (foreign.isNotEmpty()) {
            throw MemoryCrossBankException(
                "Workflow $workflowId's bank cannot hold episodes of another workflow: " +
                    foreign.joinToString { "${it.id.value} (${it.workflowRunId ?: "no workflow"})" },
            )
        }
    }
}

class MemoryCrossBankException(message: String) : IllegalArgumentException(message)

/** Which banks exist. */
interface MemoryBankRegistry {
    suspend fun known(): Set<String>

    suspend fun add(workflowId: String)
}

class InMemoryMemoryBankRegistry(initial: Set<String> = emptySet()) : MemoryBankRegistry {
    private val mutex = Mutex()
    private val banks = initial.toMutableSet()

    override suspend fun known(): Set<String> = mutex.withLock { banks.toSet() }

    override suspend fun add(workflowId: String) {
        mutex.withLock { memoryBankKey(workflowId)?.let { banks += it } }
    }

}

class SettingsMemoryBankRegistry(
    settings: Settings,
    private val key: String = "${MemoryPersistence.DEFAULT_STORAGE_KEY}.banks",
) : MemoryBankRegistry {
    private val settings: Settings = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = ListSerializer(String.serializer())

    override suspend fun known(): Set<String> = mutex.withLock { load() }

    override suspend fun add(workflowId: String) {
        mutex.withLock {
            val current = load()
            val key = memoryBankKey(workflowId) ?: return@withLock
            if (key in current) return@withLock
            settings.refuseIfUnreadable(this.key) { MemoryPersistence.defaultJson.decodeFromString(serializer, it) }
            settings.putString(this.key, MemoryPersistence.defaultJson.encodeToString(serializer, (current + key).toList()))
        }
    }

    private fun load(): Set<String> =
        settings.readQuarantining(key) { MemoryPersistence.defaultJson.decodeFromString(serializer, it) }
            .orEmpty()
            .mapNotNullTo(linkedSetOf(), ::memoryBankKey)
}
