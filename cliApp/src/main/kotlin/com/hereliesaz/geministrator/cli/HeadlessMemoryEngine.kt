package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.memory.InMemoryMemoryBankRegistry
import com.hereliesaz.geministrator.memory.MemoryBankRegistry
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.MemoryReach
import com.hereliesaz.geministrator.memory.MemorySessionEnvelope
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.SettingsMemoryBankRegistry
import com.hereliesaz.geministrator.memory.desktopMemoryBank
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** What `drain` found and did, per bank that held work. */
data class DrainReport(val queuedBefore: Int, val queuedAfter: Int, val banks: Map<String, BankCounts>)

data class BankCounts(val episodes: Int, val memories: Int, val unfinished: Int)

/**
 * What a read-only engine looks at from one run: how far its lineage reaches, and the bank directories of other repositories searched beside
 * this one ([neighbours]; their projects count as part of [project] for this process only).
 */
class RecallView(
    val run: String,
    val parents: List<String>,
    val project: String?,
    val reach: MemoryReach = MemoryReach(),
    val neighbours: List<File> = emptyList(),
)

/**
 * The app's memory layer without the app: the same [MemoryLayerController], banks, lineage, queue and programmatic clerks, wired to a
 * directory instead of the app's settings, with no embedder or model (the hashing embedder and programmatic clerks only), no UI, no Compose
 * display and no network. See docs/architecture/HEADLESS_MEMORY_ENGINE.md.
 *
 * Bank files are `<bankDir>/w-<hash>-<id>.db`, exactly the layout [com.hereliesaz.geministrator.memory.desktopSqlMemoryBanks] writes below
 * `banks/`. The lineage log and the bank registry are in `<bankDir>/memory-index.json` ([FileSettings]).
 *
 * With [readOnly] nothing under [bankDir] is created or changed: a bank that has no file is read as empty, and the lineage the caller
 * describes (a run and its parents) lives only in this process.
 */
class HeadlessMemoryEngine(
    val bankDir: File,
    val readOnly: Boolean = false,
    nowEpochMillis: () -> Long = System::currentTimeMillis,
    private val view: RecallView? = null,
) : AutoCloseable {
    init {
        require(view == null || readOnly) { "A view is for reading" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock: Pair<FileChannel, FileLock>? = if (readOnly) null else acquireLock(bankDir)
    private val index = FileSettings(File(bankDir, INDEX_FILE), readOnly)
    private val scratchDir: File? by lazy { if (readOnly) java.nio.file.Files.createTempDirectory("aive-memory-readonly").toFile() else null }

    /** A private copy of [file] (an empty bank's path when it has none) that a read-only engine's bank may open and write without touching [bankDir]. */
    private fun scratchCopyOf(file: File): File {
        val copy = File(checkNotNull(scratchDir), file.name)
        if (file.isFile && !copy.exists()) {
            // A writer that has not closed (the app running, or one that died) has committed rows still only in the write-ahead log.
            val log = File(file.path + "-wal")
            // Null for a log that is not there.
            fun stamp() = listOf(file, log).map { it.length() to runCatching { java.nio.file.Files.getLastModifiedTime(it.toPath()) }.getOrNull() }
            // The writer may move rows from the log into the file between the two copies, and this process may not lock its bank: a pair
            // is kept only if neither changed while it was copied.
            repeat(COPY_ATTEMPTS) { attempt ->
                if (attempt > 0) Thread.sleep(COPY_RETRY_MILLIS)
                val before = stamp()
                file.copyTo(copy, overwrite = true)
                val copiedLog = File(copy.path + "-wal").also(File::delete)
                try {
                    if (log.isFile) log.copyTo(copiedLog)
                } catch (gone: java.io.IOException) {
                    // The log was removed as it was read; the stamp says so too.
                }
                if (stamp() == before) return copy
            }
            copy.delete()
            error("The memory bank ${file.name} is being written and could not be read whole; try again")
        }
        return copy
    }

    val lineage: MemoryLineage = if (view == null) MemoryLineage(index) else runBlocking { lineageSeenFrom(view) }

    private suspend fun lineageSeenFrom(view: RecallView): MemoryLineage {
        val seen = MemoryLineage()
        seen.absorb(MemoryLineage(index).log())
        view.neighbours.forEach { dir ->
            val theirs = MemoryLineage(FileSettings(File(dir, INDEX_FILE), readOnly = true)).log()
            seen.absorb(theirs)
            val project = view.project ?: return@forEach
            theirs.workflows.mapNotNull { it.projectId }.distinct().filter { it != project }.forEach { other ->
                seen.expandProject(project, other, by = "user", reason = "neighbourhood", atEpochMillis = 0L)
            }
        }
        return seen.withinReach(view.run, view.parents, view.reach)
    }

    /** The banks that exist; a view adds its neighbours', for this process only. */
    private fun registryOf(view: RecallView?): MemoryBankRegistry {
        val own = SettingsMemoryBankRegistry(index)
        if (view == null || view.neighbours.isEmpty()) return own
        return InMemoryMemoryBankRegistry(
            runBlocking {
                own.known() + view.neighbours.flatMap { SettingsMemoryBankRegistry(FileSettings(File(it, INDEX_FILE), readOnly = true)).known() }
            },
        )
    }

    /** The file of [workflowId]'s bank: this directory's own, else a neighbour's when only a neighbour holds it. */
    private fun bankFile(workflowId: String): File {
        val name = memoryBankFileStem(workflowId) + ".db"
        val own = File(bankDir, name)
        return if (own.isFile) own else view?.neighbours.orEmpty().map { File(it, name) }.firstOrNull { it.isFile } ?: own
    }
    val banks = MemoryBanks(
        openBank = { workflowId ->
            val file = bankFile(workflowId)
            // Every bank is Rust's (rust/crates/aive-memory/README.md). A read-only engine opens a scratch copy (or an empty scratch bank where there is
            // no file), so nothing under [bankDir] is created or changed and recall still has a file to read.
            desktopMemoryBank(if (readOnly) scratchCopyOf(file) else file, allowExternalReferences = true)
        },
        registry = registryOf(view),
    )
    val controller = MemoryLayerController(
        banks = banks,
        // The layer's own settings (programmatic clerks, memory on) and its cue/attention state are this process's; nothing of them persists.
        settingsStore = MemoryLayerSettingsStore(InMemorySettings()),
        engineProvider = object : MemoryEngineProvider {},
        scope = scope,
        lineage = lineage,
        nowEpochMillis = nowEpochMillis,
        secondStage = false,
    )

    /** Banks [parts] (every shard, in order) as one session of [run], one episode. Returns the bank's episode count afterwards. */
    suspend fun bank(
        run: String,
        parents: List<String>,
        project: String?,
        repository: String?,
        sessionId: String,
        userPrompt: String,
        parts: List<MemorySessionPart>,
        closedAtEpochMillis: Long,
        /** Which piece of its session this is; the prompt goes in with the first (0) only. */
        sequence: Int = 0,
    ): Int {
        check(!readOnly) { "A read-only engine cannot bank" }
        val envelope = MemorySessionEnvelope(
            sourceSessionId = sessionId,
            projectId = project ?: repository,
            workflowRunId = run,
            userPrompt = userPrompt,
            parts = parts,
            closedAtEpochMillis = closedAtEpochMillis,
            sequence = sequence,
        )
        // A repository is the collective above its projects; a repository with no project is used as the project.
        controller.bankFinishedSession(envelope, parents, repository)
        return banks.store(run).episodeIds().size
    }

    /** True when [run]'s bank already holds a session with this source id. */
    suspend fun alreadyBanked(run: String, sessionId: String): Boolean =
        File(bankDir, memoryBankFileStem(run) + ".db").isFile && banks.store(run).episodesBySource(sessionId).isNotEmpty()

    /** Consolidates every bank's queue until the layer is idle (deep REM: nothing is running, so all upkeep may run). */
    suspend fun drain(): DrainReport {
        controller.setAppRunning(false)
        val before = unfinishedAcrossBanks()
        controller.drain()
        val after = unfinishedAcrossBanks()
        val counts = banks.known().associateWith { id ->
            BankCounts(banks.store(id).episodeIds().size, banks.store(id).memoryCount(), unfinishedIn(id))
        }
        return DrainReport(before, after, counts)
    }

    private suspend fun unfinishedAcrossBanks(): Int = banks.known().sumOf { unfinishedIn(it) }

    /** By status, by key: the queue is not read from a bank decoded whole. */
    private suspend fun unfinishedIn(id: String): Int =
        MemoryQueueStatus.entries.filter { it != MemoryQueueStatus.Complete }.sumOf { status -> banks.store(id).queueEntries(status).size }

    /**
     * What the app would add to a user's message in [run]'s lineage: the `⟦memory⟧` cue cloud (tags, then key phrases as `- ` lines), or null
     * when nothing surfaces. The run and [parents] are recorded for this process only when the engine is read-only.
     */
    suspend fun cues(run: String, parents: List<String>, project: String?, text: String, attention: Float?, repository: String? = null): String? {
        if (attention != null) controller.setDefaultAttentionLevel(attention)
        // With no generation back in reach, the run's parents are not in its lineage at all.
        val continued = if (view?.reach?.back == 0) emptyList() else parents
        val handle = ManagedSessionHandle(TaskRunId("cues-$run"), AgentProviderId("aive-cli"), ProviderRunId("cues-$run"))
        val request = AgentTaskRequest(
            TaskRunId("cues-$run"), "cues", "", emptyList(),
            orchestrationContext = AgentOrchestrationContext(
                projectId = (project ?: repository)?.let(::ProjectId),
                repositoryId = repository,
                workflowRunId = WorkflowRunId(run),
                parentWorkflowRunIds = continued.map(::WorkflowRunId),
            ),
        )
        controller.observer.onSessionStarted(handle, request)
        val annotated = controller.observer.annotateUserMessage(handle, text)
        return annotated.removePrefix(text).trim().takeIf(String::isNotEmpty)
    }

    override fun close() {
        scope.cancel()
        // Closing folds each bank's write-ahead log into its file, before the directory's lock is released.
        runBlocking { banks.closeIdle() }
        if (readOnly) scratchDir?.deleteRecursively()
        lock?.let { (channel, held) -> held.release(); channel.close() }
    }

    companion object {
        const val INDEX_FILE = "memory-index.json"
        private const val COPY_ATTEMPTS = 50
        private const val COPY_RETRY_MILLIS = 100L
        private const val LOCK_FILE = ".aive-memory.lock"

        private fun acquireLock(dir: File): Pair<FileChannel, FileLock> {
            require(dir.isDirectory || dir.mkdirs()) { "Cannot create the bank directory $dir" }
            val channel = FileChannel.open(File(dir, LOCK_FILE).toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val held = try {
                channel.tryLock()
            } catch (overlap: java.nio.channels.OverlappingFileLockException) {
                null
            }
            if (held == null) {
                channel.close()
                throw BankDirBusy(dir)
            }
            return channel to held
        }
    }
}

/** Another writer holds the bank directory. */
class BankDirBusy(dir: File) : IllegalStateException("Another aive memory command is writing $dir")
