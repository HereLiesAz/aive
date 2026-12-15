package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.putIfAbsent
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * Memory is organised like git history.
 *
 * - Every workflow run has its own **memory bank**: the records it appended.
 * - A **continuation** (a run with one parent) inherits its parent's bank by reference and adds to
 *   it; a **merge** (a run with several parents) marries those lineages. A workflow's **lineage
 *   bank** is its own records plus, read-through, every ancestor's records ([LineageMemoryStore]);
 *   nothing is copied and nothing is ever written into an ancestor's bank.
 * - A **project** is the set of workflow runs regarding it. A project can expand at any time to
 *   incorporate another project and so all its workflows (an append-only record).
 * - Within a project, the banks of workflows outside a workflow's lineage are readable at recall,
 *   read-only, ranked after the lineage and labelled. Nothing outside the project is accessible.
 *
 * This graph is add-only: workflows, parent links and project expansions are appended and never
 * removed, except that the oldest records past a generous limit are dropped ([MemoryLineageLog.capped]). Which memory is right is never decided here.
 */
@Serializable
data class MemoryWorkflowRecord(
    val workflowId: String,
    val projectId: String? = null,
    val recordedAtEpochMillis: Long,
)

@Serializable
data class MemoryParentRecord(
    val workflowId: String,
    val parentWorkflowId: String,
    val recordedAtEpochMillis: Long,
)

@Serializable
data class MemoryProjectExpansion(
    val projectId: String,
    /** The project whose workflows [projectId] now includes. */
    val incorporatesProjectId: String,
    val by: String,
    val reason: String,
    val recordedAtEpochMillis: Long,
)

@Serializable
data class MemoryLineageLog(
    val workflows: List<MemoryWorkflowRecord> = emptyList(),
    val parents: List<MemoryParentRecord> = emptyList(),
    val expansions: List<MemoryProjectExpansion> = emptyList(),
) {
    /**
     * The log with each list cut to its newest records, so the stored text cannot grow without limit.
     * The oldest runs then stop being read as ancestors or project members (their banks are untouched);
     * the limits are generous: [MAX_WORKFLOW_RECORDS], [MAX_PARENT_RECORDS], [MAX_EXPANSIONS].
     */
    fun capped(): MemoryLineageLog =
        if (workflows.size <= MAX_WORKFLOW_RECORDS && parents.size <= MAX_PARENT_RECORDS && expansions.size <= MAX_EXPANSIONS) {
            this
        } else {
            val keptWorkflows = workflows.takeLast(MAX_WORKFLOW_RECORDS)
            val kept = keptWorkflows.mapTo(hashSetOf()) { it.workflowId }
            MemoryLineageLog(
                workflows = keptWorkflows,
                // A link to a workflow that was cut is cut with it, so an evicted workflow is not still read as an ancestor.
                parents = parents.filter { it.workflowId in kept && it.parentWorkflowId in kept }.takeLast(MAX_PARENT_RECORDS),
                expansions = expansions.takeLast(MAX_EXPANSIONS),
            )
        }

    companion object {
        const val MAX_WORKFLOW_RECORDS: Int = 5_000
        const val MAX_PARENT_RECORDS: Int = 10_000
        const val MAX_EXPANSIONS: Int = 1_000
    }
}

/** What [MemoryLineage.registerWorkflow] changed. */
data class MemoryLineageChange(val newWorkflow: Boolean, val newParents: List<String>) {
    val changed: Boolean get() = newWorkflow || newParents.isNotEmpty()
}

/**
 * The workflow lineage DAG and project membership, add-only. [settings] persists it; null keeps it
 * in memory (tests, previews).
 */
class MemoryLineage(
    settings: Settings? = null,
    private val key: String = "${SettingsMemoryStore.DEFAULT_STORAGE_KEY}.lineage",
) {
    private val settings: Settings? = settings?.let { ChunkedStringSettings.unbounded(it) }

    private val mutex = Mutex()
    private var memoryOnly = MemoryLineageLog()

    suspend fun log(): MemoryLineageLog = mutex.withLock { load() }

    /**
     * Records [workflowId] (in [projectId], if any) and any of [parents] not yet recorded. Parents
     * are only ever added. A parent that would make the graph cyclic is refused.
     */
    suspend fun registerWorkflow(
        workflowId: String,
        projectId: String?,
        parents: List<String> = emptyList(),
        atEpochMillis: Long,
    ): MemoryLineageChange = mutex.withLock {
        require(workflowId.isNotBlank()) { "A workflow needs an id" }
        var log = load()
        val project = memoryBankKey(projectId)
        val known = log.workflows.associateBy { it.workflowId }
        val newWorkflow = workflowId !in known
        if (newWorkflow) {
            log = log.copy(workflows = log.workflows + MemoryWorkflowRecord(workflowId, project, atEpochMillis))
        } else if (known.getValue(workflowId).projectId == null && project != null) {
            // A workflow first seen without a project joins its project once (still add-only: a new record).
            log = log.copy(workflows = log.workflows + MemoryWorkflowRecord(workflowId, project, atEpochMillis))
        }
        val added = mutableListOf<String>()
        parents.distinct().filter(String::isNotBlank).forEach { parent ->
            val existing = log.parents.any { it.workflowId == workflowId && it.parentWorkflowId == parent }
            if (existing) return@forEach
            require(parent != workflowId && workflowId !in ancestorsIn(log, parent) ) {
                "Workflow $workflowId cannot continue $parent: that would make the lineage cyclic"
            }
            if (log.workflows.none { it.workflowId == parent }) {
                log = log.copy(workflows = log.workflows + MemoryWorkflowRecord(parent, null, atEpochMillis))
            }
            log = log.copy(parents = log.parents + MemoryParentRecord(workflowId, parent, atEpochMillis))
            added += parent
        }
        save(log.capped())
        MemoryLineageChange(newWorkflow, added)
    }

    /** Appends: [projectId] now also includes every workflow of [incorporatesProjectId]. */
    suspend fun expandProject(projectId: String, incorporatesProjectId: String, by: String, reason: String, atEpochMillis: Long): MemoryProjectExpansion {
        require(projectId.isNotBlank() && incorporatesProjectId.isNotBlank() && projectId != incorporatesProjectId) {
            "A project expansion names two different projects"
        }
        require(by.isNotBlank() && reason.isNotBlank()) { "A project expansion records who and why" }
        return mutex.withLock {
            val log = load()
            val expansion = MemoryProjectExpansion(projectId, incorporatesProjectId, by, reason, atEpochMillis)
            save(log.copy(expansions = log.expansions + expansion).capped())
            expansion
        }
    }

    suspend fun parentsOf(workflowId: String): List<String> = mutex.withLock { parentsIn(load(), workflowId) }

    /** Every ancestor of [workflowId] (not itself), nearest first. */
    suspend fun ancestorsOf(workflowId: String): List<String> = mutex.withLock { ancestorsIn(load(), workflowId) }

    /** The project a workflow belongs to (its latest membership record), or null. */
    suspend fun projectOf(workflowId: String): String? = mutex.withLock { projectIn(load(), workflowId) }

    /** Every workflow of [projectId], including those of the projects it has incorporated (transitively). */
    suspend fun projectWorkflows(projectId: String): List<String> = mutex.withLock {
        val log = load()
        val projects = linkedSetOf(projectId)
        var frontier = listOf(projectId)
        while (frontier.isNotEmpty()) {
            frontier = frontier.flatMap { p -> log.expansions.filter { it.projectId == p }.map { it.incorporatesProjectId } }
                .filter { projects.add(it) }
        }
        log.workflows.map { it.workflowId }.distinct().filter { projectIn(log, it) in projects }
    }

    /**
     * Workflows whose banks [workflowId] may read, read-only, at recall: the other workflows of its
     * project (with expansions) that are neither it nor its ancestors. Empty without a project.
     */
    suspend fun readOnlyNeighboursOf(workflowId: String): List<String> {
        val project = projectOf(workflowId) ?: return emptyList()
        val lineage = (ancestorsOf(workflowId) + workflowId).toSet()
        // Recall searches every neighbour's bank at each task start, and a project only gains workflows:
        // the most recently registered [MAX_READ_ONLY_NEIGHBOURS] are searched, not all of them.
        return projectWorkflows(project).filter { it !in lineage }.takeLast(MAX_READ_ONLY_NEIGHBOURS)
    }

    /**
     * The lineage path from [producer] to [reader] through parent links (shortest; merge points are
     * the workflows on it with several parents), or null when [producer] is not [reader] or one of
     * its ancestors.
     */
    suspend fun lineagePath(producer: String, reader: String): List<String>? = mutex.withLock {
        val log = load()
        if (producer == reader) return@withLock listOf(reader)
        val cameFrom = HashMap<String, String>()
        val queue = ArrayDeque(listOf(reader))
        val seen = hashSetOf(reader)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            parentsIn(log, current).forEach { parent ->
                if (seen.add(parent)) {
                    cameFrom[parent] = current
                    if (parent == producer) {
                        val path = mutableListOf(producer)
                        var step = producer
                        while (step != reader) {
                            step = cameFrom.getValue(step)
                            path += step
                        }
                        return@withLock path
                    }
                    queue.addLast(parent)
                }
            }
        }
        null
    }

    suspend fun isMerge(workflowId: String): Boolean = parentsOf(workflowId).size > 1

    companion object {
        /** How many sibling workflows' banks one recall reads (the newest by registration). */
        const val MAX_READ_ONLY_NEIGHBOURS: Int = 12

        /** The lineage persisted in the platform's default settings. */
        fun createDefault(): MemoryLineage = MemoryLineage(Settings())
    }

    private fun parentsIn(log: MemoryLineageLog, workflowId: String) =
        log.parents.filter { it.workflowId == workflowId }.map { it.parentWorkflowId }

    private fun ancestorsIn(log: MemoryLineageLog, workflowId: String): List<String> {
        val seen = linkedSetOf<String>()
        var frontier = listOf(workflowId)
        while (frontier.isNotEmpty()) {
            frontier = frontier.flatMap { parentsIn(log, it) }.filter { it != workflowId && seen.add(it) }
        }
        return seen.toList()
    }

    private fun projectIn(log: MemoryLineageLog, workflowId: String): String? =
        log.workflows.lastOrNull { it.workflowId == workflowId && it.projectId != null }?.projectId

    /** The log as last decoded, with the stored text it came from: every task start reads the log, and it only grows. */
    private var decodedFrom: String? = null
    private var decoded: MemoryLineageLog = MemoryLineageLog()

    private fun load(): MemoryLineageLog {
        val settings = settings ?: return memoryOnly
        val raw = settings.getStringOrNull(key) ?: return MemoryLineageLog()
        if (raw == decodedFrom) return decoded
        // A log saved before the limits existed is cut to them when it is read.
        return SettingsMemoryStore.defaultJson.decodeFromString(MemoryLineageLog.serializer(), raw).capped().also {
            decodedFrom = raw
            decoded = it
        }
    }

    private fun save(log: MemoryLineageLog) {
        val settings = settings ?: run { memoryOnly = log; return }
        val raw = SettingsMemoryStore.defaultJson.encodeToString(MemoryLineageLog.serializer(), log)
        settings.putString(key, raw)
        decodedFrom = raw
        decoded = log
    }
}

/** Metadata tag: the workflow whose bank a memory was written to (for a derived memory, the workflow that derived it). */
const val PRODUCED_BY_WORKFLOW: String = "producedByWorkflow"

/** Metadata tag: the session a memory came from, when it came from exactly one episode. */
const val PRODUCED_BY_SESSION: String = "producedBySession"

/**
 * One workflow's lineage bank: its own store, plus every ancestor's store read through by reference.
 *
 * - [read] is the union of the workflow's own records and its ancestors' (own first; the queue is the
 *   workflow's own only), at the workflow's own revision.
 * - [commit] validates the mutation against that whole view (so own records may cite ancestors'),
 *   stamps every new memory with [PRODUCED_BY_WORKFLOW] (and [PRODUCED_BY_SESSION] when it came from
 *   one episode), and writes only into the workflow's own store. An episode of another workflow, a
 *   memory tagged with another workflow, or a queue entry for an ancestor's episode is refused.
 */
class LineageMemoryStore(
    val workflowId: String,
    private val own: MemoryStore,
    private val ancestors: suspend () -> List<MemoryStore>,
) : MemoryStore {
    private val mutex = Mutex()
    private var cacheKey: List<MemorySnapshot>? = null
    private var cached: MemorySnapshot? = null

    /** The vectors of a workflow's lineage view are saved in its own bank, whichever bank a memory came from: they are a cache. */
    override val vectors: MemoryVectorStore? get() = own.vectors

    override suspend fun read(): MemorySnapshot {
        val parts = listOf(own.read()) + ancestors().map { it.read() }
        // A workflow with no ancestors reads just its own bank: the union is that bank, so hand it back as it is, not as a copy of every list.
        if (parts.size == 1) return parts.first()
        return mutex.withLock {
            val key = cacheKey
            if (key != null && key.size == parts.size && key.indices.all { key[it] === parts[it] }) return@withLock cached!!
            val ownPart = parts.first()
            val merged = MemorySnapshot(
                revision = ownPart.revision,
                episodes = parts.flatMap { it.episodes }.distinctBy { it.id },
                sections = parts.flatMap { it.sections }.distinctBy { it.id },
                nodes = parts.flatMap { it.nodes }.distinctBy { it.id },
                edges = parts.flatMap { it.edges }.distinctBy { it.id },
                queue = ownPart.queue,
                declinedCondensations = parts.flatMap { it.declinedCondensations }.distinct(),
            )
            cacheKey = parts
            cached = merged
            merged
        }
    }

    // Keyed reads go to each bank in turn, own first, and never build the merged view.
    private suspend fun banks(): List<MemoryStore> = listOf(own) + ancestors()

    override suspend fun nodesByIds(ids: Collection<MemoryNodeId>): List<MemoryNode> {
        val found = LinkedHashMap<MemoryNodeId, MemoryNode>()
        for (bank in banks()) {
            val missing = ids.filter { it !in found }
            if (missing.isEmpty()) break
            bank.nodesByIds(missing).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    override suspend fun edgesTouching(id: MemoryNodeId, limit: Int): List<MemoryEdge> {
        val found = LinkedHashMap<MemoryEdgeId, MemoryEdge>()
        for (bank in banks()) {
            if (found.size >= limit) break
            bank.edgesTouching(id, limit - found.size).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    override suspend fun candidatesByTerms(terms: Collection<String>, limit: Int): List<MemoryNodeId> =
        banks().flatMap { it.candidatesByTerms(terms, limit) }.distinct().take(limit * 2)

    override suspend fun episodesByIds(ids: Collection<MemoryEpisodeId>): List<MemoryEpisode> {
        val found = LinkedHashMap<MemoryEpisodeId, MemoryEpisode>()
        for (bank in banks()) {
            val missing = ids.filter { it !in found }
            if (missing.isEmpty()) break
            bank.episodesByIds(missing).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    override val supportsKeyedRecall: Boolean get() = own.supportsKeyedRecall

    override suspend fun memoryCount(): Int = banks().sumOf { it.memoryCount() }

    override suspend fun termMemoryCount(term: String): Int? {
        var total = 0
        for (bank in banks()) total += bank.termMemoryCount(term) ?: return null
        return total
    }

    override suspend fun recentClerkNodes(limit: Int, offset: Int): List<MemoryNode> {
        if (limit <= 0 || offset < 0) return emptyList()
        // Each bank gives its own newest (offset + limit) at most, then they are merged; never a whole bank.
        return banks().flatMap { it.recentClerkNodes(limit + offset, 0) }
            .distinctBy { it.id }.sortedWith(compareByDescending<MemoryNode> { it.createdAtEpochMillis }.thenBy { it.id.value }).drop(offset).take(limit)
    }

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> {
        val found = ArrayList<MemoryNode>()
        for (bank in banks()) {
            if (found.size >= limit) break
            found += bank.clerkNodesWithoutVectors(space, limit - found.size)
        }
        return found
    }

    /** The workflow's own bank alone (its short-term memory); the ancestors are not read. See [ShortTermView]. */
    suspend fun ownSnapshot(): MemorySnapshot = own.read()

    /**
     * A commit needs only the workflow's own bank: ids are checked for duplicates against it, and a reference to a record it does not hold
     * (an ancestor's memory, which an association or a marked contrast may cite) is looked up by key in the ancestors, not by merging them.
     */
    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean {
        val view = own.read()
        if (view.revision != expectedRevision) return false
        val stamped = stamp(mutation, view)
        view.applyMutation(stamped, MemoryIdIndex(view, allowExternalReferences = true))
        requireAncestorNodes(stamped, view)
        return own.commit(expectedRevision, stamped)
    }

    /** Every memory an edge cites that is neither in the own bank nor new in [mutation] must exist in an ancestor. */
    private suspend fun requireAncestorNodes(mutation: MemoryStoreMutation, view: MemorySnapshot) {
        val known = HashSet<MemoryNodeId>(view.nodes.size * 2)
        view.nodes.forEach { known += it.id }
        mutation.nodesToAdd.forEach { known += it.id }
        val missing = mutation.edgesToAdd.flatMapTo(hashSetOf()) { listOf(it.from, it.to) }.filter { it !in known }
        if (missing.isEmpty()) return
        val found = HashSet<MemoryNodeId>()
        ancestors().forEach { ancestor -> ancestor.nodesByIds(missing.filter { it !in found }).forEach { found += it.id } }
        val absent = missing.filter { it !in found }
        require(absent.isEmpty()) { "Memory edge references missing node ${absent.first().value}" }
    }

    override suspend fun replace(snapshot: MemorySnapshot) {
        requireOwnEpisodes(snapshot.episodes)
        own.replace(snapshot)
    }

    override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot): Boolean {
        requireOwnEpisodes(snapshot.episodes)
        return own.replaceIfRevision(expectedRevision, snapshot)
    }

    private fun stamp(mutation: MemoryStoreMutation, view: MemorySnapshot): MemoryStoreMutation {
        val episodes = mutation.episodesToAdd.map { if (it.workflowRunId == null) it.copy(workflowRunId = workflowId) else it }
        requireOwnEpisodes(episodes)
        val ownEpisodeIds = (view.episodes.filter { it.workflowRunId == workflowId }.map { it.id } + episodes.map { it.id }).toSet()
        require(mutation.queueUpserts.all { it.episodeId in ownEpisodeIds }) {
            "Workflow $workflowId may queue only its own episodes"
        }
        val sessions = (view.episodes + episodes).associate { it.id to it.sourceSessionId }
        val nodes = mutation.nodesToAdd.map { node ->
            val tagged = node.metadata[PRODUCED_BY_WORKFLOW]
            require(tagged == null || tagged == workflowId) {
                "Memory ${node.id.value} is tagged with workflow $tagged but is written by $workflowId"
            }
            val session = node.sourceEpisodeIds.singleOrNull()?.let(sessions::get)
            node.copy(metadata = node.metadata + (PRODUCED_BY_WORKFLOW to workflowId) + listOfNotNull(session?.let { PRODUCED_BY_SESSION to it }))
        }
        return mutation.copy(episodesToAdd = episodes, nodesToAdd = nodes)
    }

    private fun requireOwnEpisodes(episodes: List<MemoryEpisode>) {
        val foreign = episodes.filter { it.workflowRunId != workflowId }
        if (foreign.isNotEmpty()) {
            throw MemoryCrossBankException(
                "Workflow $workflowId's bank cannot hold episodes of another workflow: " +
                    foreign.joinToString { "${it.id.value} (${it.workflowRunId ?: "no workflow"})" },
            )
        }
    }
}
