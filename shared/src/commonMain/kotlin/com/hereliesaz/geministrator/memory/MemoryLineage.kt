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
 * removed, and never cut to a limit (storage is never the concern). Which memory is right is never decided here.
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
)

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
    private var memoryOnly = State(MemoryLineageLog())

    suspend fun log(): MemoryLineageLog = mutex.withLock { load().toLog() }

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
        val state = load()
        val project = memoryBankKey(projectId)
        val newWorkflow = !state.hasWorkflow(workflowId)
        if (newWorkflow || (state.lastRecordProject(workflowId) == null && project != null)) {
            // A workflow first seen without a project joins its project once (still add-only: a new record).
            state.addWorkflow(MemoryWorkflowRecord(workflowId, project, atEpochMillis))
        }
        val added = mutableListOf<String>()
        parents.distinct().filter(String::isNotBlank).forEach { parent ->
            if (state.hasParentLink(workflowId, parent)) return@forEach
            require(parent != workflowId && !state.isAncestor(workflowId, parent)) {
                "Workflow $workflowId cannot continue $parent: that would make the lineage cyclic"
            }
            if (!state.hasWorkflow(parent)) state.addWorkflow(MemoryWorkflowRecord(parent, null, atEpochMillis))
            state.addParent(MemoryParentRecord(workflowId, parent, atEpochMillis))
            added += parent
        }
        save(state)
        MemoryLineageChange(newWorkflow, added)
    }

    /** Appends: [projectId] now also includes every workflow of [incorporatesProjectId]. */
    suspend fun expandProject(projectId: String, incorporatesProjectId: String, by: String, reason: String, atEpochMillis: Long): MemoryProjectExpansion {
        require(projectId.isNotBlank() && incorporatesProjectId.isNotBlank() && projectId != incorporatesProjectId) {
            "A project expansion names two different projects"
        }
        require(by.isNotBlank() && reason.isNotBlank()) { "A project expansion records who and why" }
        return mutex.withLock {
            val state = load()
            val expansion = MemoryProjectExpansion(projectId, incorporatesProjectId, by, reason, atEpochMillis)
            state.addExpansion(expansion)
            save(state)
            expansion
        }
    }

    suspend fun parentsOf(workflowId: String): List<String> = mutex.withLock { load().parentsOf(workflowId) }

    /** Every ancestor of [workflowId] (not itself), nearest first. */
    suspend fun ancestorsOf(workflowId: String): List<String> = mutex.withLock { load().ancestorsOf(workflowId) }

    /** The project a workflow belongs to (its latest membership record), or null. */
    suspend fun projectOf(workflowId: String): String? = mutex.withLock { load().projectOf(workflowId) }

    /** Every workflow of [projectId], including those of the projects it has incorporated (transitively). */
    suspend fun projectWorkflows(projectId: String): List<String> = mutex.withLock {
        val state = load()
        val projects = linkedSetOf(projectId)
        var frontier = listOf(projectId)
        while (frontier.isNotEmpty()) {
            frontier = frontier.flatMap { p -> state.incorporatedBy(p) }.filter { projects.add(it) }
        }
        state.workflowIds().filter { state.projectOf(it) in projects }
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
        val state = load()
        if (producer == reader) return@withLock listOf(reader)
        val cameFrom = HashMap<String, String>()
        val queue = ArrayDeque(listOf(reader))
        val seen = hashSetOf(reader)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            state.parentsOf(current).forEach { parent ->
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

    /**
     * The log with the indexes that keep every append and walk proportional to what it touches, not to the
     * whole log: the lists stay the append-only record (and the stored format); the maps are derived from them.
     */
    private class State(log: MemoryLineageLog) {
        private val workflows = ArrayList<MemoryWorkflowRecord>(log.workflows.size)
        private val parents = ArrayList<MemoryParentRecord>(log.parents.size)
        private val expansions = ArrayList<MemoryProjectExpansion>(log.expansions.size)
        private val lastProject = HashMap<String, String?>()
        private val latestProject = HashMap<String, String>()
        private val parentsByChild = HashMap<String, ArrayList<String>>()
        private val childCount = HashMap<String, Int>()
        private val links = HashSet<Pair<String, String>>()
        private val expansionsByProject = HashMap<String, ArrayList<String>>()

        init {
            log.workflows.forEach(::addWorkflow)
            log.parents.forEach(::addParent)
            log.expansions.forEach(::addExpansion)
        }

        fun toLog() = MemoryLineageLog(workflows.toList(), parents.toList(), expansions.toList())

        fun hasWorkflow(id: String) = id in lastProject
        fun lastRecordProject(id: String): String? = lastProject[id]
        fun hasParentLink(child: String, parent: String) = (child to parent) in links
        fun workflowIds(): List<String> = workflows.map { it.workflowId }.distinct()
        fun projectOf(id: String): String? = latestProject[id]
        fun parentsOf(id: String): List<String> = parentsByChild[id] ?: emptyList()
        fun incorporatedBy(project: String): List<String> = expansionsByProject[project] ?: emptyList()

        fun addWorkflow(record: MemoryWorkflowRecord) {
            workflows += record
            lastProject[record.workflowId] = record.projectId
            record.projectId?.let { latestProject[record.workflowId] = it }
        }

        fun addParent(record: MemoryParentRecord) {
            parents += record
            parentsByChild.getOrPut(record.workflowId) { ArrayList() } += record.parentWorkflowId
            childCount.merge(record.parentWorkflowId, 1, Int::plus)
            links += record.workflowId to record.parentWorkflowId
        }

        fun addExpansion(expansion: MemoryProjectExpansion) {
            expansions += expansion
            expansionsByProject.getOrPut(expansion.projectId) { ArrayList() } += expansion.incorporatesProjectId
        }

        /** Whether [candidate] is an ancestor of [workflowId]. A workflow nobody continues is nobody's ancestor. */
        fun isAncestor(candidate: String, workflowId: String): Boolean {
            if (candidate !in childCount) return false
            val seen = hashSetOf(workflowId)
            val stack = ArrayDeque(listOf(workflowId))
            while (stack.isNotEmpty()) {
                for (parent in parentsOf(stack.removeLast())) {
                    if (parent == candidate) return true
                    if (seen.add(parent)) stack.addLast(parent)
                }
            }
            return false
        }

        /** Every ancestor of [workflowId] (not itself), nearest first. */
        fun ancestorsOf(workflowId: String): List<String> {
            val seen = linkedSetOf<String>()
            var frontier = listOf(workflowId)
            while (frontier.isNotEmpty()) {
                frontier = frontier.flatMap { parentsOf(it) }.filter { it != workflowId && seen.add(it) }
            }
            return seen.toList()
        }
    }

    /** The state as last decoded, with the stored text it came from: every task start reads the log, and it only grows. */
    private var decodedFrom: String? = null
    private var decoded: State? = null

    private fun load(): State {
        val settings = settings ?: return memoryOnly
        val raw = settings.getStringOrNull(key) ?: return State(MemoryLineageLog())
        decoded?.let { if (raw == decodedFrom) return it }
        return State(SettingsMemoryStore.defaultJson.decodeFromString(MemoryLineageLog.serializer(), raw)).also {
            decodedFrom = raw
            decoded = it
        }
    }

    private fun save(state: State) {
        val settings = settings ?: run { memoryOnly = state; return }
        val raw = SettingsMemoryStore.defaultJson.encodeToString(MemoryLineageLog.serializer(), state.toLog())
        settings.putString(key, raw)
        decodedFrom = raw
        decoded = state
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
 * - [commit] reads only what the mutation names (so own records may cite ancestors', looked up by key),
 *   stamps every new memory with [PRODUCED_BY_WORKFLOW] (and [PRODUCED_BY_SESSION] when it came from
 *   one episode), and writes only into the workflow's own store. An episode of another workflow, a
 *   memory tagged with another workflow, or a queue entry for an ancestor's episode is refused.
 */
class LineageMemoryStore(
    val workflowId: String,
    private val own: MemoryStore,
    private val ancestors: suspend () -> List<MemoryStore>,
) : MemoryStore {
    /** The vectors of a workflow's lineage view are saved in its own bank, whichever bank a memory came from: they are a cache. */
    override val vectors: MemoryVectorStore? get() = own.vectors

    /**
     * The lineage as one snapshot, merged now from the banks' own snapshots (each one decoded copy of its bank, shared with recall's index and
     * every other reader, see [WorkflowBankStore.read]). Nothing is kept here: a merge held per view would pin every bank it merged past the
     * budget, and once per workflow. A caller that needs the lineage whole more than once keeps the result for as long as it needs it.
     */
    override suspend fun read(): MemorySnapshot {
        val parts = listOf(own.read()) + ancestors().map { it.read() }
        // A workflow with no ancestors reads just its own bank: the union is that bank, so hand it back as it is, not as a copy of every list.
        if (parts.size == 1) return parts.first()
        val ownPart = parts.first()
        return MemorySnapshot(
            revision = ownPart.revision,
            episodes = parts.flatMap { it.episodes }.distinctBy { it.id },
            sections = parts.flatMap { it.sections }.distinctBy { it.id },
            nodes = parts.flatMap { it.nodes }.distinctBy { it.id },
            edges = parts.flatMap { it.edges }.distinctBy { it.id },
            queue = ownPart.queue,
            declinedCondensations = parts.flatMap { it.declinedCondensations }.distinct(),
        )
    }

    // Keyed reads go to each bank in turn, own first, and never build the merged view.
    private suspend fun banks(): List<MemoryStore> = listOf(own) + ancestors()

    /** The workflow's own bank and every ancestor's, each by its own identity: what recall indexes, once per bank, however many views read it. */
    override suspend fun physicalBanks(): List<PhysicalBank> = banks().flatMap { it.physicalBanks() }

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

    /** The lineage view's revision is its own bank's: the queue and the revision are the workflow's own, so no bank is read for it. */
    override suspend fun revision(): Long = own.revision()

    /** The queue is the workflow's own, as in [read]. */
    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = own.queueEntries(status)

    /** The first memory the merged lineage holds: the own bank's, else the first ancestor's that has one. */
    override suspend fun firstNodeId(): MemoryNodeId? {
        for (bank in banks()) bank.firstNodeId()?.let { return it }
        return null
    }

    override suspend fun episodeIds(): List<MemoryEpisodeId> = banks().flatMap { it.episodeIds() }.distinct()

    override suspend fun episodesBySource(sourceSessionId: String): List<MemoryEpisode> =
        banks().flatMap { it.episodesBySource(sourceSessionId) }.distinctBy { it.id }

    override suspend fun nodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> =
        banks().flatMap { it.nodesInEpisode(episodeId, kinds) }.distinctBy { it.id }

    override suspend fun relatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> =
        banks().flatMap { it.relatedCandidates(terms, ids) }.distinctBy { it.id }

    override suspend fun supersededAmong(ids: Collection<MemoryNodeId>): Set<MemoryNodeId> =
        banks().flatMapTo(hashSetOf()) { it.supersededAmong(ids) }

    /** The own bank's alone, as [ownSnapshot] is: what [ShortTermView] answers from. */
    suspend fun ownNodesInEpisode(episodeId: MemoryEpisodeId, kinds: Set<MemoryNodeKind>): List<MemoryNode> = own.nodesInEpisode(episodeId, kinds)

    suspend fun ownRelatedCandidates(terms: Collection<String>, ids: Collection<MemoryNodeId>): List<MemoryNode> = own.relatedCandidates(terms, ids)

    suspend fun ownSupersededAmong(ids: Collection<MemoryNodeId>): Set<MemoryNodeId> = own.supersededAmong(ids)

    suspend fun ownEdgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> = own.edgesOfRelation(relation, minWeight)

    suspend fun ownEdgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> =
        own.edgesOfRelationTouching(relation, ids)

    // The merged lineage's edges are the own bank's, then each ancestor's, each once.
    override suspend fun edgesOfRelation(relation: MemoryRelationKind, minWeight: Float): List<MemoryEdge> =
        banks().flatMap { it.edgesOfRelation(relation, minWeight) }.distinctBy { it.id }

    override suspend fun edgesOfRelationTouching(relation: MemoryRelationKind, ids: Collection<MemoryNodeId>): List<MemoryEdge> =
        banks().flatMap { it.edgesOfRelationTouching(relation, ids) }.distinctBy { it.id }

    override suspend fun sectionsByIds(ids: Collection<MemorySectionId>): List<MemorySection> {
        val found = LinkedHashMap<MemorySectionId, MemorySection>()
        for (bank in banks()) {
            val missing = ids.filter { it !in found }
            if (missing.isEmpty()) break
            bank.sectionsByIds(missing).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    /**
     * A commit needs only the workflow's own bank, and only the records the mutation names: the revision, the own episodes it queues or cites
     * (looked up by key), and, for a reference to a record the bank does not hold (an ancestor's memory, which an association or a marked contrast
     * may cite), the ancestors by key. The own bank's store checks every other rule (no duplicate id, rewrites never grow, queue sequences
     * immutable) when it commits, against the rows it holds; the bank is not read whole for a commit.
     */
    override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean {
        if (own.revision() != expectedRevision) return false
        val stamped = stamp(mutation)
        requireAncestorNodes(stamped)
        return own.commit(expectedRevision, stamped)
    }

    /** Every memory an edge cites that is neither in the own bank nor new in [mutation] must exist in an ancestor. */
    private suspend fun requireAncestorNodes(mutation: MemoryStoreMutation) {
        val added = mutation.nodesToAdd.mapTo(HashSet()) { it.id }
        val cited = mutation.edgesToAdd.flatMapTo(LinkedHashSet()) { listOf(it.from, it.to) }.filter { it !in added }
        if (cited.isEmpty()) return
        val found = HashSet<MemoryNodeId>()
        own.nodesByIds(cited).forEach { found += it.id }
        ancestors().forEach { ancestor ->
            val missing = cited.filter { it !in found }
            if (missing.isNotEmpty()) ancestor.nodesByIds(missing).forEach { found += it.id }
        }
        val absent = cited.filter { it !in found }
        require(absent.isEmpty()) { "Memory edge references missing node ${absent.first().value}" }
    }

    private suspend fun stamp(mutation: MemoryStoreMutation): MemoryStoreMutation {
        val episodes = mutation.episodesToAdd.map { if (it.workflowRunId == null) it.copy(workflowRunId = workflowId) else it }
        requireOwnEpisodes(episodes)
        val added = episodes.mapTo(HashSet()) { it.id }
        // Only the own episodes the mutation names are read: the ones it queues, and the single source of each memory it adds.
        val named = (mutation.queueUpserts.map { it.episodeId } + mutation.nodesToAdd.mapNotNull { it.sourceEpisodeIds.singleOrNull() })
            .filter { it !in added }.distinct()
        val held = if (named.isEmpty()) emptyList() else own.episodesByIds(named)
        val ownEpisodeIds = held.filter { it.workflowRunId == workflowId }.mapTo(HashSet()) { it.id } + added
        require(mutation.queueUpserts.all { it.episodeId in ownEpisodeIds }) {
            "Workflow $workflowId may queue only its own episodes"
        }
        val sessions = (held + episodes).associate { it.id to it.sourceSessionId }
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
