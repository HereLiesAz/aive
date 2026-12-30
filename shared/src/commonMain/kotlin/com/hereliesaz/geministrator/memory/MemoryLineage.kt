package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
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
 * - A **repository** collective is the set of projects linked to the same repository (an append-only
 *   record, [memoryRepositoryKey]). It is a view over its runs' banks: nothing is copied into it.
 * - Recall walks run (its lineage), then the runs that continue it, then project, then repository: the banks of
 *   workflows outside a workflow's own lineage bank are read, read-only.
 *
 * This graph is add-only: workflows, parent links, project expansions and repository links are appended
 * and never removed, and never cut to a limit: it holds ids, not memories. Which memory is right is never decided here.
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

/** [projectId] is part of the repository [repositoryId] ([memoryRepositoryKey]). Appended, never removed. */
@Serializable
data class MemoryRepositoryRecord(
    val projectId: String,
    val repositoryId: String,
    val recordedAtEpochMillis: Long,
)

/**
 * The identity two projects must have in common to share a repository collective: the forge and `owner/name`
 * (case-insensitive, as GitHub and GitLab compare them), or a local repository's folder. Null without a repository
 * or without enough to name one. A local clone and its remote are different identities: nothing here reads Git.
 */
fun memoryRepositoryKey(repository: RepositoryRef?): String? {
    if (repository == null) return null
    return when (repository.source) {
        RepositorySource.Local ->
            repository.localPath?.trim()?.trimEnd('/', '\\')?.takeIf(String::isNotEmpty)?.let { "local:$it" }
        RepositorySource.GitHub, RepositorySource.GitLab -> {
            val owner = repository.owner.trim().trim('/')
            val name = repository.name.trim().trim('/').removeSuffix(".git")
            if (owner.isEmpty() || name.isEmpty()) null
            else "${repository.source.name.lowercase()}:${owner.lowercase()}/${name.lowercase()}"
        }
    }
}

@Serializable
data class MemoryLineageLog(
    val workflows: List<MemoryWorkflowRecord> = emptyList(),
    val parents: List<MemoryParentRecord> = emptyList(),
    val expansions: List<MemoryProjectExpansion> = emptyList(),
    val repositories: List<MemoryRepositoryRecord> = emptyList(),
)

/**
 * How many generations of a run's lineage recall reaches: [back] through its parents, [forward] through the runs that continue it.
 * Null is all of them. It is a reach only: what lies beyond it stays in its bank, and a wider reach finds it again.
 */
data class MemoryReach(val back: Int? = null, val forward: Int? = null) {
    init {
        require((back ?: 0) >= 0 && (forward ?: 0) >= 0) { "A reach is a number of generations, 0 or more" }
    }
}

/** What [MemoryLineage.registerWorkflow] changed. */
data class MemoryLineageChange(val newWorkflow: Boolean, val newParents: List<String>) {
    val changed: Boolean get() = newWorkflow || newParents.isNotEmpty()
}

/**
 * The workflow lineage DAG and project and repository membership, add-only. [settings] persists it; null keeps it
 * in memory (tests, previews).
 */
class MemoryLineage(
    settings: Settings? = null,
    private val key: String = "${MemoryPersistence.DEFAULT_STORAGE_KEY}.lineage",
) {
    private val settings: Settings? = settings?.let { ChunkedStringSettings.unbounded(it) }

    private val mutex = Mutex()
    private var memoryOnly = State(MemoryLineageLog())

    suspend fun log(): MemoryLineageLog = mutex.withLock { load().toLog() }

    /**
     * Records [workflowId] (in [projectId], if any) and any of [parents] not yet recorded. Parents
     * are only ever added. A parent that would make the graph cyclic is refused. With [repositoryId],
     * the project is also recorded as part of that repository ([linkRepository]); without a project
     * there is nothing to link.
     */
    suspend fun registerWorkflow(
        workflowId: String,
        projectId: String?,
        parents: List<String> = emptyList(),
        atEpochMillis: Long,
        repositoryId: String? = null,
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
        val repository = repositoryId?.takeIf(String::isNotBlank)
        if (project != null && repository != null && !state.hasRepositoryLink(project, repository)) {
            state.addRepository(MemoryRepositoryRecord(project, repository, atEpochMillis))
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

    /** Records that [projectId] is part of [repositoryId]. False when that was already recorded. */
    suspend fun linkRepository(projectId: String, repositoryId: String, atEpochMillis: Long): Boolean {
        require(projectId.isNotBlank() && repositoryId.isNotBlank()) { "A repository link names a project and a repository" }
        return mutex.withLock {
            val state = load()
            if (state.hasRepositoryLink(projectId, repositoryId)) return@withLock false
            state.addRepository(MemoryRepositoryRecord(projectId, repositoryId, atEpochMillis))
            save(state)
            true
        }
    }

    /** The repositories [projectId] has been linked to, in the order recorded. */
    suspend fun repositoriesOf(projectId: String): List<String> = mutex.withLock { load().repositoriesOf(projectId) }

    /** Every workflow of [projectId], including those of the projects it has incorporated (transitively). */
    suspend fun projectWorkflows(projectId: String): List<String> = mutex.withLock {
        val state = load()
        state.workflowsIn(state.expanded(listOf(projectId)))
    }

    /** Every workflow of every project linked to [repositoryId] (with their expansions), in the order registered. */
    suspend fun repositoryWorkflows(repositoryId: String): List<String> = mutex.withLock {
        val state = load()
        state.workflowsIn(state.expanded(state.projectsIn(repositoryId)))
    }

    /** The banks a run recalls from besides its own lineage bank, by how near they are. No bank is in two of them. */
    internal class Heredity(
        /** The runs that continue it, and theirs, nearest first. */
        val descendants: List<String>,
        /** The other runs of its project (with expansions). */
        val project: List<String>,
        /** Those of the other projects of its repository. */
        val repository: List<String>,
    ) {
        val all: List<String> get() = descendants + project + repository
    }

    /**
     * The walk beyond [workflowId]'s own lineage bank. What a finished run remembers is for its ancestors and its children alike (the
     * owner's design), so the runs that continue this one come first, project or none; then its project's and its repository's, in the order
     * registered. Never [workflowId] itself or an ancestor. [projectId] is the project of a run not registered yet.
     */
    internal suspend fun heredityLevelsOf(workflowId: String, projectId: String? = null): Heredity = mutex.withLock {
        val state = load()
        val seen = (state.ancestorsOf(workflowId) + workflowId).toHashSet()
        val descendants = state.descendantsOf(workflowId).filter(seen::add)
        val project = state.projectOf(workflowId) ?: memoryBankKey(projectId)
            ?: return@withLock Heredity(descendants, emptyList(), emptyList())
        val inProject = state.workflowsIn(state.expanded(listOf(project))).filter(seen::add)
        val siblings = state.repositoriesOf(project).flatMap(state::projectsIn)
        val inRepository = state.workflowsIn(state.expanded(siblings)).filter(seen::add)
        Heredity(descendants, inProject, inRepository)
    }

    /** The banks beyond [workflowId]'s lineage bank, all of them, in the order recall walks them ([heredityLevelsOf]). */
    suspend fun heredityOf(workflowId: String): List<String> = heredityLevelsOf(workflowId).all

    /**
     * The workflows whose banks [workflowId]'s habits may read, read-only: those that continue it, its project's and its repository's
     * ([heredityOf]), the newest [MAX_READ_ONLY_NEIGHBOURS] of each.
     */
    suspend fun readOnlyNeighboursOf(workflowId: String): List<String> {
        // These banks are searched whole at each task start, and a collective only gains workflows:
        // the most recently registered of each level are searched, not all of them.
        val heredity = heredityLevelsOf(workflowId)
        return listOf(heredity.descendants, heredity.project, heredity.repository).flatMap { it.takeLast(MAX_READ_ONLY_NEIGHBOURS) }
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

    /**
     * Adds every record of [other] this log does not hold yet, in one write: the same lineage grown on two devices becomes one. A parent
     * link that would make the graph cyclic is left out. False when nothing was new.
     */
    suspend fun absorb(other: MemoryLineageLog): Boolean = mutex.withLock {
        val state = load()
        var changed = false
        other.workflows.forEach { record ->
            if (!state.hasWorkflow(record.workflowId) || (record.projectId != null && state.projectOf(record.workflowId) == null)) {
                state.addWorkflow(record)
                changed = true
            }
        }
        other.parents.forEach { record ->
            val known = state.hasParentLink(record.workflowId, record.parentWorkflowId)
            val cyclic = record.workflowId == record.parentWorkflowId || state.isAncestor(record.workflowId, record.parentWorkflowId)
            if (!known && !cyclic) {
                state.addParent(record)
                changed = true
            }
        }
        other.expansions.forEach { record ->
            if (record.incorporatesProjectId !in state.incorporatedBy(record.projectId)) {
                state.addExpansion(record)
                changed = true
            }
        }
        other.repositories.forEach { record ->
            if (!state.hasRepositoryLink(record.projectId, record.repositoryId)) {
                state.addRepository(record)
                changed = true
            }
        }
        if (changed) save(state)
        changed
    }

    /**
     * This lineage as a reader sees it from [workflowId] (with [parents], when it is not recorded yet) within [reach]: a copy in memory
     * without the runs of its own line that lie further back or forward. Runs beside its line are not on it, and stay. This log is unchanged.
     */
    suspend fun withinReach(workflowId: String, parents: List<String>, reach: MemoryReach): MemoryLineage {
        val log = log()
        val up = HashMap<String, MutableSet<String>>()
        val down = HashMap<String, MutableSet<String>>()
        fun link(child: String, parent: String) {
            up.getOrPut(child) { linkedSetOf() } += parent
            down.getOrPut(parent) { linkedSetOf() } += child
        }
        log.parents.forEach { link(it.workflowId, it.parentWorkflowId) }
        parents.forEach { if (it.isNotBlank() && it != workflowId) link(workflowId, it) }
        val beyond = generationsBeyond(workflowId, up, reach.back) + generationsBeyond(workflowId, down, reach.forward)
        val seen = log.copy(
            workflows = log.workflows.filter { it.workflowId !in beyond },
            parents = log.parents.filter { it.workflowId !in beyond && it.parentWorkflowId !in beyond },
        )
        return MemoryLineage().also { it.memoryOnly = State(seen) }
    }

    /** Every run whose nearest way from [start] along [links] is longer than [limit] steps; none without a limit. */
    private fun generationsBeyond(start: String, links: Map<String, Set<String>>, limit: Int?): Set<String> {
        if (limit == null) return emptySet()
        val seen = hashSetOf(start)
        val beyond = hashSetOf<String>()
        var frontier = listOf(start)
        var generation = 0
        while (frontier.isNotEmpty()) {
            generation++
            frontier = frontier.flatMap { links[it].orEmpty() }.filter(seen::add)
            if (generation > limit) beyond += frontier
        }
        return beyond
    }

    companion object {
        /** How many other workflows' banks, per level (continuations, project, repository), a habit is formed from (the newest by registration). */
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
        private val childrenByParent = HashMap<String, ArrayList<String>>()
        private val links = HashSet<Pair<String, String>>()
        private val expansionsByProject = HashMap<String, ArrayList<String>>()
        private val repositories = ArrayList<MemoryRepositoryRecord>(log.repositories.size)
        private val repositoriesByProject = HashMap<String, ArrayList<String>>()
        private val projectsByRepository = HashMap<String, ArrayList<String>>()

        init {
            log.workflows.forEach(::addWorkflow)
            log.parents.forEach(::addParent)
            log.expansions.forEach(::addExpansion)
            log.repositories.forEach(::addRepository)
        }

        fun toLog() = MemoryLineageLog(workflows.toList(), parents.toList(), expansions.toList(), repositories.toList())

        fun hasWorkflow(id: String) = id in lastProject
        fun lastRecordProject(id: String): String? = lastProject[id]
        fun hasParentLink(child: String, parent: String) = (child to parent) in links
        fun workflowIds(): List<String> = workflows.map { it.workflowId }.distinct()
        fun projectOf(id: String): String? = latestProject[id]
        fun parentsOf(id: String): List<String> = parentsByChild[id] ?: emptyList()
        fun incorporatedBy(project: String): List<String> = expansionsByProject[project] ?: emptyList()
        fun repositoriesOf(project: String): List<String> = repositoriesByProject[project] ?: emptyList()
        fun projectsIn(repository: String): List<String> = projectsByRepository[repository] ?: emptyList()
        fun hasRepositoryLink(project: String, repository: String) = repository in repositoriesOf(project)

        /** [roots] and every project they have incorporated, transitively. */
        fun expanded(roots: List<String>): Set<String> {
            val projects = roots.toCollection(linkedSetOf())
            var frontier = projects.toList()
            while (frontier.isNotEmpty()) {
                frontier = frontier.flatMap { incorporatedBy(it) }.filter { projects.add(it) }
            }
            return projects
        }

        fun workflowsIn(projects: Set<String>): List<String> =
            if (projects.isEmpty()) emptyList() else workflowIds().filter { projectOf(it) in projects }

        fun addRepository(record: MemoryRepositoryRecord) {
            repositories += record
            repositoriesByProject.getOrPut(record.projectId) { ArrayList() } += record.repositoryId
            projectsByRepository.getOrPut(record.repositoryId) { ArrayList() } += record.projectId
        }

        fun addWorkflow(record: MemoryWorkflowRecord) {
            workflows += record
            lastProject[record.workflowId] = record.projectId
            record.projectId?.let { latestProject[record.workflowId] = it }
        }

        fun addParent(record: MemoryParentRecord) {
            parents += record
            parentsByChild.getOrPut(record.workflowId) { ArrayList() } += record.parentWorkflowId
            childrenByParent.getOrPut(record.parentWorkflowId) { ArrayList() } += record.workflowId
            links += record.workflowId to record.parentWorkflowId
        }

        fun addExpansion(expansion: MemoryProjectExpansion) {
            expansions += expansion
            expansionsByProject.getOrPut(expansion.projectId) { ArrayList() } += expansion.incorporatesProjectId
        }

        /** Whether [candidate] is an ancestor of [workflowId]. A workflow nobody continues is nobody's ancestor. */
        fun isAncestor(candidate: String, workflowId: String): Boolean {
            if (candidate !in childrenByParent) return false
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
        fun ancestorsOf(workflowId: String): List<String> = reachedFrom(workflowId, ::parentsOf)

        /** Every run that continues [workflowId], directly or through others (not itself), nearest first. */
        fun descendantsOf(workflowId: String): List<String> = reachedFrom(workflowId) { childrenByParent[it] ?: emptyList() }

        private fun reachedFrom(workflowId: String, next: (String) -> List<String>): List<String> {
            val seen = linkedSetOf<String>()
            var frontier = listOf(workflowId)
            while (frontier.isNotEmpty()) {
                frontier = frontier.flatMap(next).filter { it != workflowId && seen.add(it) }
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
        return State(MemoryPersistence.defaultJson.decodeFromString(MemoryLineageLog.serializer(), raw)).also {
            decodedFrom = raw
            decoded = it
        }
    }

    private fun save(state: State) {
        val settings = settings ?: run { memoryOnly = state; return }
        val raw = MemoryPersistence.defaultJson.encodeToString(MemoryLineageLog.serializer(), state.toLog())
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
     * The lineage as one snapshot, merged now from the banks' own snapshots (each one decoded copy of its bank, shared with every other
     * reader, see [WorkflowBankStore.read]). Nothing is kept here: a merge held per view would pin every bank it merged past the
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
            tagged = mergedTags(parts.map { it.tagged }),
            queue = ownPart.queue,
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
            .distinctBy { it.id }.sortedWith(compareByDescending<MemoryNode> { it.createdAtEpochMillis }.thenBy(CHARACTER_ORDER) { it.id.value }).drop(offset).take(limit)
    }

    override suspend fun clerkNodesWithoutVectors(space: String, limit: Int): List<MemoryNode> {
        val found = ArrayList<MemoryNode>()
        for (bank in banks()) {
            if (found.size >= limit) break
            found += bank.clerkNodesWithoutVectors(space, limit - found.size)
        }
        return found
    }

    /** The workflow's own bank alone (its short-term memory), for the reads of [ShortTermView]. */
    internal val ownBank: MemoryStore get() = own

    /** The lineage view's revision is its own bank's: the queue and the revision are the workflow's own, so no bank is read for it. */
    override suspend fun revision(): Long = own.revision()

    /** The queue is the workflow's own, as in [read]. */
    override suspend fun queueEntries(status: MemoryQueueStatus): List<MemoryQueueEntry> = own.queueEntries(status)

    override suspend fun lastQueueSequence(): Long = own.lastQueueSequence()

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

    override suspend fun sectionsInEpisode(episodeId: MemoryEpisodeId): List<MemorySection> =
        banks().flatMap { it.sectionsInEpisode(episodeId) }.distinctBy { it.id }

    /** Own bank first, then the ancestors, nearest first; a tag has one id in every bank. */
    override suspend fun tagsByWords(words: Collection<String>): List<MemoryNode> = banks().flatMap { it.tagsByWords(words) }.distinctBy { it.id }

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
