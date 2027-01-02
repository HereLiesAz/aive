package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.DeviceResources
import com.hereliesaz.geministrator.vector.space
import com.hereliesaz.geministrator.putIfAbsent
import kotlin.concurrent.Volatile
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.net.backoffMillis
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.SPATIAL_MEMORY_NODE_LIMIT
import com.hereliesaz.geministrator.spatialLayoutIterations
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceReader
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import com.hereliesaz.geministrator.memory.procedural.ProcedureBankCatalog
import com.hereliesaz.geministrator.memory.procedural.ProcedureMutation
import com.hereliesaz.geministrator.memory.procedural.addedWith
import com.hereliesaz.geministrator.memory.procedural.ProcedureArchives
import com.hereliesaz.geministrator.memory.procedural.ProcedurePattern
import com.hereliesaz.geministrator.memory.procedural.ProcedureOperationDescriptor
import com.hereliesaz.geministrator.memory.procedural.ProcedureCandidateProposalService
import com.hereliesaz.geministrator.memory.procedural.ProcedureReference
import com.hereliesaz.geministrator.memory.procedural.describeHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.eligibleHabitRefsNatively
import com.hereliesaz.geministrator.memory.procedural.formHabitsNatively
import com.hereliesaz.geministrator.memory.procedural.formSequencesNatively
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import com.hereliesaz.geministrator.log.LogJournal
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution

/** What consolidation is doing right now, and what it did last. Drives the terrarium. */
data class MemoryActivity(
    /** Stage of the packet being processed now; null when idle. */
    val working: MemoryConsolidationStage? = null,
    val workingQueueId: MemoryQueueId? = null,
    val last: MemoryConsolidationResult? = null,
    val lastStage: MemoryConsolidationStage? = null,
    val lastAtEpochMillis: Long? = null,
    /**
     * When a packet last did consolidation work ([consolidatedSomething]) since this start; null until
     * then. In memory only: nothing durable records when a queue entry finished, so the Memory swarm's
     * status line says "since this start".
     */
    val lastConsolidatedAtEpochMillis: Long? = null,
    /** Sessions banked since the app started. */
    val banked: Int = 0,
)

/** One downloadable on-device model: a memory clerk, or the LiteRT-LM small-task model. */
data class MemoryLocalModelStatus(
    /** Stable key: a clerk's role name, or a runtime model's catalog id. */
    val id: String,
    /** The small label above the name: the clerk's role, or the runtime that runs the model. */
    val eyebrow: String,
    val name: String,
    val installed: Boolean,
    val installing: Boolean = false,
    val error: String? = null,
)

/** Platform hook for downloading and removing on-device memory models. */
interface MemoryLocalModelManager {
    val models: StateFlow<List<MemoryLocalModelStatus>>

    suspend fun install(id: String)

    suspend fun remove(id: String)
}

/**
 * The memory layer as one controllable unit, shared by every platform: workflow banks, user
 * settings, per-stage engines, consolidation, banking, recall, and the operations the Memory screen
 * offers.
 *
 * Every workflow run has its own memory bank ([MemoryBanks]); its lineage bank reads through its
 * ancestors' ([LineageMemoryStore], [MemoryLineage]). A session banks into its workflow's bank and
 * recalls from that workflow's lineage first, then, read-only and labelled, from the other workflows
 * of its project and then of its repository ([MemoryLineage.heredityOf]). Each workflow has its own complete memory layer over its lineage bank (queue,
 * clerks, consolidation, associations, register). The screen's data operations act on the workflow
 * selected with [selectBank].
 *
 * Settings changes rebuild the layer between packets. [attach] makes it the app's memory; the
 * workflow gateway reads [MemoryRuntimeBridge.observer] when it is constructed, so attach before the
 * application runtime is created.
 */
@OptIn(ExperimentalTime::class)
class MemoryLayerController(
    private val banks: MemoryBanks,
    private val settingsStore: MemoryLayerSettingsStore,
    private val engineProvider: MemoryEngineProvider,
    private val scope: CoroutineScope,
    /** Null where the platform has no on-device memory models. */
    val localModels: MemoryLocalModelManager? = null,
    /** The workflow lineage DAG and project membership (add-only). */
    val lineage: MemoryLineage = MemoryLineage(),
    /** Durable per-workflow procedural receipts; optional for tests/previews. Never an executor. */
    val procedureCatalog: ProcedureBankCatalog? = null,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** How the drain waits after a failed packet; a test swaps it for one that does not sleep. */
    private val pause: suspend (millis: Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** The better embedder of the second stage (MiniLM), or null where the platform has none installed. Asked each time, so installing one takes effect at once. */
    private val secondEmbedder: suspend () -> com.hereliesaz.geministrator.vector.TextEmbedder? = { null },
    /** Whether the second stage is on at all; tests turn it off. */
    private val secondStage: Boolean = true,
) {
    /**
     * Told of each keeper message to a managed session, with the time. The app uses it to note the message
     * against the role that held the task (procedural memory: standing corrections). It only observes.
     */
    @Volatile
    var keeperMessageListener: ((ManagedSessionHandle, String, Long) -> Unit)? = null

    private val drainMutex = Mutex()
    /** Serialize conversation staging, recovery, release and explicit erasure. */
    private val collectiveCaptureMutex = Mutex()
    private val liveCollectiveCaptures = mutableSetOf<String>()
    /** Prevent repeated terminal reconciliation from banking duplicate receipts in one process. */
    private val proceduralTraceMutex = Mutex()

    val settings: StateFlow<MemoryLayerSettings> = settingsStore.state

    private val mutableEngines = MutableStateFlow(settings.value.assembleAgents(engineProvider, nowEpochMillis))
    /** What each stage actually runs after fallbacks. */
    val engines: StateFlow<MemoryEngineAssembly> = mutableEngines.asStateFlow()

    private val mutableQueue = MutableStateFlow(emptyList<MemoryQueueEntry>())
    /** The selected workflow's queue entries that are not done, oldest first. Its memories are read from the bank when a screen shows them. */
    val queue: StateFlow<List<MemoryQueueEntry>> = mutableQueue.asStateFlow()

    private val mutableWebRevision = MutableStateFlow(0L)
    /** Invalidate run-scoped views when the existing controller publishes memory changes. */
    val webRevision: StateFlow<Long> = mutableWebRevision.asStateFlow()

    private val mutableSelectedBank = MutableStateFlow<String?>(null)
    /** The workflow whose bank the Memory screen shows and acts on; null until one exists. */
    val selectedBank: StateFlow<String?> = mutableSelectedBank.asStateFlow()

    private val mutableRawUsage = MutableStateFlow(MemoryRawUsage())
    /** Raw history (full session context) held across every workflow bank. */
    val rawUsage: StateFlow<MemoryRawUsage> = mutableRawUsage.asStateFlow()

    private val mutableUnreadableBanks = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Banks whose store could not be read the last time they were looked at. Consolidation and the raw-usage
     * total skip them and go on with the rest; each is tried again on the next drain and leaves this set once it reads.
     */
    val unreadableBanks: StateFlow<Set<String>> = mutableUnreadableBanks.asStateFlow()

    /** What one bank held when [MemoryBanks.stamp] last read [stamp]: its raw usage, and whether any queue entry is unfinished. */
    private class BankSummary(
        val stamp: Pair<Long, Long>,
        val usage: MemoryRawUsage,
        val hasWork: Boolean,
        val hasNodes: Boolean,
        /** The last episode counted in [usage]: episodes are add-only, so the next summary counts only those after it. */
        val lastEpisodeId: MemoryEpisodeId? = null,
    )

    /**
     * Whether [bank] has nothing for idle upkeep (vectors, a mycelial layout) to work on: it holds no memories and has no ancestors to
     * read through. Answered from the cached summary, so an idle empty bank is not reopened for it (a bank that cannot be read is not called empty).
     */
    private suspend fun isEmptyBank(bank: String): Boolean =
        lineage.ancestorsOf(bank).isEmpty() && summaryOf(bank)?.hasNodes == false

    /**
     * One summary per bank, kept for every bank: a summary is a few numbers, and publish asks for all of them each time, so a bound smaller than the
     * number of banks would make every publish count the banks past it again from their first episode.
     */
    private val bankSummaries = HashMap<String, BankSummary>()
    private val summaryMutex = Mutex()

    /** One bank is totalled at a time: overlapping publishes would otherwise each total it, reopening it under one another. */
    private val summarizeMutex = Mutex()

    private fun markBank(bank: String, readable: Boolean) {
        mutableUnreadableBanks.value = if (readable) mutableUnreadableBanks.value - bank else mutableUnreadableBanks.value + bank
    }

    /**
     * [bank]'s summary, re-read only when its stamp moved; null (and the bank marked unreadable) when it cannot be read.
     * An unreadable bank is never cached, so it is tried again next time.
     */
    private suspend fun summaryOf(bank: String): BankSummary? {
        try {
            return summarizeMutex.withLock {
                val stamp = banks.stamp(bank)
                // The revision half is -1 while the bank is closed, which says nothing: it only counts as a change when
                // both sides saw the open store. Otherwise a bank would be re-read each time it was opened or closed.
                summaryMutex.withLock { bankSummaries[bank] }?.takeIf {
                    it.stamp.first == stamp.first && (it.stamp.second == -1L || stamp.second == -1L || it.stamp.second == stamp.second)
                }?.let {
                    markBank(bank, readable = true)
                    return@withLock it
                }
                val summary = banks.holding(bank) { summarize(banks.store(bank), stamp, summaryMutex.withLock { bankSummaries[bank] }) }
                summaryMutex.withLock { bankSummaries[bank] = summary }
                markBank(bank, readable = true)
                summary
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            summaryMutex.withLock { bankSummaries.remove(bank) }
            markBank(bank, readable = false)
            journal.record(bank, "Memory bank is unreadable and was skipped: ${failure.message ?: failure::class.simpleName}".take(500))
            return null
        }
    }

    /**
     * What [store] holds now, read by key and added to what the last summary counted, never the bank whole: the revision, the episode ids (one
     * column) with only the episodes added since read for their size, the queue entries still to do, and whether any memory exists. The bank is
     * add-only, so the episodes counted before are the first ones in the order they were added; if the last one counted is no longer where it was
     * (a restore replaced the bank), everything is counted again.
     *
     * Kept under the revision read BEFORE the rest (and the write count from before it, so a write through the banks that lands meanwhile still
     * moves the stamp): a stamp taken while the bank was closed has no revision in it, and a summary kept under that would match whatever the
     * bank later holds, so a write made straight on its store would never be noticed.
     */
    private suspend fun summarize(store: MemoryStore, stamp: Pair<Long, Long>, previous: BankSummary?): BankSummary {
        val revision = store.revision()
        // Only the ids after the ones already counted are read (a tail, not the whole column); null says the bank no longer starts as it did.
        val counted = previous?.usage?.episodes ?: 0
        val tail = if (previous == null) null else store.episodeIdsAfter(counted, previous.lastEpisodeId)
        val reuse = tail != null
        val newIds = tail ?: store.episodeIdsAfter(0, null).orEmpty()
        var characters = if (reuse) previous!!.usage.characters else 0L
        newIds.chunked(SUMMARY_EPISODES_PER_READ).forEach { chunk ->
            store.episodesByIds(chunk).forEach { characters += it.rawCharacters() }
        }
        val totalEpisodes = (if (reuse) counted else 0) + newIds.size
        val lastId = newIds.lastOrNull() ?: if (reuse) previous!!.lastEpisodeId else null
        val hasWork = MemoryQueueStatus.entries.any { it != MemoryQueueStatus.Complete && store.queueEntries(it).isNotEmpty() }
        return BankSummary(stamp.first to revision, MemoryRawUsage(characters, totalEpisodes), hasWork, store.firstNodeId() != null, lastId)
    }

    private val mutableKnownBanks = MutableStateFlow<List<String>>(emptyList())
    /** Every workflow with a memory bank. */
    val knownBanks: StateFlow<List<String>> = mutableKnownBanks.asStateFlow()

    private val mutableSummaryMetrics = MutableStateFlow(MemorySummaryMetricsView())
    /** Summarizer cost (model calls, time, pair-summary violations) of the selected workflow's layer. */
    val summaryMetrics: StateFlow<MemorySummaryMetricsView> = mutableSummaryMetrics.asStateFlow()

    private val mutableLineageLog = MutableStateFlow(MemoryLineageLog())
    /** Workflows, their parents, project membership and expansions, as last published. */
    val lineageLog: StateFlow<MemoryLineageLog> = mutableLineageLog.asStateFlow()

    private val mutableActivity = MutableStateFlow(MemoryActivity())
    val activity: StateFlow<MemoryActivity> = mutableActivity.asStateFlow()

    /**
     * What consolidation did, line by line: one dated line per packet it worked on or failed, with the
     * workflow it was for. The Log tab's Memory source. In memory only (the newest 500), starting
     * with this launch: nothing durable records when a queue entry finished (see [MemoryActivity]).
     */
    val journal: LogJournal = LogJournal()

    /** One memory layer per workflow, over its lineage bank; rebuilt after a settings change. */
    private val layers = RecentlyUsedMap<String, AgentMemoryLayer>(MAX_CACHED_WORKFLOWS)
    private val layersMutex = Mutex()

    private suspend fun lineageStore(workflowId: String): LineageMemoryStore =
        LineageMemoryStore(workflowId, banks.store(workflowId)) { lineage.ancestorsOf(workflowId).map { banks.store(it) } }

    private suspend fun layerFor(workflowId: String): AgentMemoryLayer {
        val store = lineageStore(workflowId)
        return layersMutex.withLock {
            layers.getOrPut(workflowId) {
                // The consolidators work on the workflow's own bank (short-term memory); recall reads the whole lineage (docs/architecture/SLEEP.md).
                build(ShortTermView(store), settings.value, recallStore = store)
            }
        }
    }

    /** [limit] of [workflowId]'s memories and tags, its ancestors' among them, newest first, from [offset]. */
    suspend fun memories(workflowId: String, limit: Int, offset: Int = 0): List<MemoryNode> {
        // Opening a store registers its bank: a swarm that holds nothing, itself or by descent, is not given one by looking.
        val known = banks.known()
        if (workflowId !in known && lineage.ancestorsOf(workflowId).none { it in known }) return emptyList()
        return lineageStore(workflowId).recentClerkNodes(limit, offset)
    }

    /** What the Memory screen shows around [node]: see [MemoryInspection.around]. */
    suspend fun around(workflowId: String, node: MemoryNode): MemorySnapshot = MemoryInspection.around(lineageStore(workflowId), node)

    private suspend fun resetLayers() {
        layersMutex.withLock {
            layers.clear()
        }
        cueMutex.withLock {
            settingsStore.managedAttention.clear()
            attention.clear()
            // Scope remains bound, but transient cue history and pending recalled text cannot
            // survive a memory reset or explicit erasure.
            cueSessions.entries.toList().forEach { (id, session) ->
                cueSessions[id] = CueSession(MemoryCueWatcher(attentionPolicy), session.request,
                    binding = session.binding)
            }
        }
    }

    /** Workflow of each running agent (task run), fixed when its session starts. */
    private val agentWorkflows = HashMap<String, String>()

    private suspend fun workflowOfAgent(agentId: String): String = cueMutex.withLock {
        agentWorkflows[agentId] ?: cueSessions[agentId]?.request?.let { memoryWorkflowOf(it) } ?: memoryWorkflowOf(null, agentId)
    }

    private val attentionPolicy = MemoryAttentionPolicy()

    /** Attention Deficit Dial state, one per agent (task run). */
    private val attention = PerAgentAttention(attentionPolicy)

    /** Per agent: the recall-trigger watcher, the session's scope, and recalls waiting for its next turn. */
    private class CueSession(
        val watcher: MemoryCueWatcher,
        val request: AgentTaskRequest?,
        val pending: MutableList<HeldRecall> = mutableListOf(),
        /** Cue clouds that workflow events drew for this session, delivered with its next event. */
        val eventClouds: MutableList<HeldCloud> = mutableListOf(),
        /** The protocol is starting context: given once, not with every prompt or cue. */
        var protocolGiven: Boolean = false,
        /** What the agent is dwelling on and how deep injections go; this session only, never stored. */
        val dwell: MemoryDwell = MemoryDwell(),
        /** Exact host-bound provider session; null before provider start. */
        var binding: ManagedAttentionBinding? = null,
        /** The blocks the entry recall built and what each carries: recorded as delivered when the session starts with them. */
        var supplied: List<Pair<String, List<SuppliedMemory>>> = emptyList(),
    )

    /** A recall the provider could not take, waiting for the next prompt. */
    private class HeldRecall(val text: String, val memories: List<SuppliedMemory>) {
        /** The text as a prompt block carries it. */
        fun body(): String = text.removePrefix(MEMORY_MESSAGE_MARKER).trim()
    }

    private class HeldCloud(val cloud: String, val recalled: List<String>, val memories: List<SuppliedMemory>)

    /** The ledger ids of one running session, so what is observed later can be added to them. Guarded by [cueMutex]. */
    private class SessionDeliveries {
        val all = mutableListOf<Long>()
        val atStart = mutableListOf<Long>()
        /** Delivered tags, normalized, to the records that carried them. */
        val tags = HashMap<String, MutableList<Long>>()
    }

    private val sessionDeliveries = HashMap<ManagedSessionHandle, SessionDeliveries>()

    /** How many memories have been delivered, by level and origin ([MemoryDeliveryLedger]). */
    val deliveryCounts: StateFlow<MemoryDeliveryCounts> get() = settingsStore.deliveries.counts

    suspend fun loadDeliveryCounts() {
        // Every record is read once: never on the caller's thread.
        runCatchingCancellable { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { settingsStore.deliveries.load() } }
    }

    /** Every delivery record, oldest first. */
    suspend fun deliveries(): List<MemoryDelivery> = settingsStore.deliveries.all()

    /** Delivery counts for a window, as a shared report carries them. */
    suspend fun recallCounts(sinceExclusive: Long, untilInclusive: Long): List<com.hereliesaz.geministrator.share.RecallCount> =
        settingsStore.deliveries.recallCounts(sinceExclusive, untilInclusive)

    /**
     * Where [bank] (null: the reader's own lineage) stands to the runs [readers]. Read from the lineage only; it changes nothing
     * about what is recalled. A lineage that cannot be read counts an unplaced bank as outside.
     */
    private suspend fun originOf(readers: List<String>, bank: String?, projectId: String?): MemoryOrigin {
        if (readers.isEmpty()) return MemoryOrigin.Unscoped
        if (bank == null || bank in readers) return MemoryOrigin.Lineage
        return runCatchingCancellable {
            val levels = readers.map { lineage.heredityLevelsOf(it, projectId) }
            when {
                readers.any { bank in lineage.ancestorsOf(it) } -> MemoryOrigin.Lineage
                levels.any { bank in it.descendants } -> MemoryOrigin.Lineage
                levels.any { bank in it.project } -> MemoryOrigin.Project
                levels.any { bank in it.repository } -> MemoryOrigin.Repository
                else -> MemoryOrigin.Outside
            }
        }.getOrDefault(MemoryOrigin.Outside)
    }

    private fun supplied(hit: MemoryRecallHit, level: MemoryDeliveryLevel): SuppliedMemory =
        SuppliedMemory(hit.node.id.value, hit.provenance?.readOnlyFromWorkflow, level,
            tag = if (level == MemoryDeliveryLevel.Tag) MemoryCueWatcher.normalizeTag(hit.node.text) else null)

    /** Records [memories] as delivered. A record that cannot be written never stops the delivery. */
    private suspend fun recordDeliveries(
        /** The runs whose heredity the origin is measured against; the first is recorded as the receiving run. */
        readers: List<String>,
        taskRunId: String?,
        handle: ManagedSessionHandle?,
        memories: List<SuppliedMemory>,
        uptake: MemoryUptake = MemoryUptake.Unknown,
        atStart: Boolean = false,
        /** The receiving run's project, for one not registered in the lineage yet. */
        projectId: String? = null,
    ) {
        if (memories.isEmpty()) return
        runCatchingCancellable {
            val at = nowEpochMillis()
            val ids = settingsStore.deliveries.append(
                memories.map { MemoryDelivery(at, readers.firstOrNull(), taskRunId, it.nodeId, originOf(readers, it.bank, projectId), it.level, uptake) },
            )
            if (handle != null) cueMutex.withLock {
                // Only a session still being captured has anything left to observe.
                if (handle !in captureBindings) return@withLock
                val session = sessionDeliveries.getOrPut(handle) { SessionDeliveries() }
                session.all += ids
                if (atStart) session.atStart += ids
                memories.forEachIndexed { index, memory -> memory.tag?.let { session.tags.getOrPut(it) { mutableListOf() } += ids[index] } }
            }
        }
    }

    private data class ManagedAttentionBinding(
        val handle: ManagedSessionHandle, val parts: List<String>, val workflow: String,
    )

    // Banking follows exact provider handles even while a replacement prepares its entry prompt.
    // Losing attention ownership must not discard the old invocation's real final observations.
    private val captureBindings = mutableMapOf<ManagedSessionHandle, ManagedAttentionBinding>()

    /** When each live managed session started, so the work planner can tell how soon it will bank (guarded by [cueMutex] like [captureBindings]). */
    private val sessionStartedAt = mutableMapOf<ManagedSessionHandle, Long>()

    /** How long this device takes over each kind of work, learned from what it has measured (docs/architecture/SCHEDULING.md). */
    private val costs = WorkCostModel()

    /** A task ID alone is not a provider session. Scope and role are included without storing raw IDs. */
    private fun managedBinding(handle: ManagedSessionHandle, request: AgentTaskRequest, workflow: String): ManagedAttentionBinding {
        val context = request.orchestrationContext
        return ManagedAttentionBinding(handle, listOf("managed-v1", handle.taskRunId.value,
            handle.providerId.value, handle.providerRunId.value, handle.specialistId.orEmpty(), workflow,
            context.projectId?.value.orEmpty(), context.workflowDefinitionId?.value.orEmpty(),
            context.roleId?.value.orEmpty()) + context.parentWorkflowRunIds.map { it.value }.distinct().sorted(), workflow)
    }

    /** Serialize checkpoint writes with rebinding and erasure; no stale session can restore its gate. */
    private suspend fun saveManagedAttention(agentId: String, session: CueSession) = cueMutex.withLock {
        val binding = session.binding ?: return@withLock
        if (cueSessions[agentId] !== session) return@withLock
        settingsStore.managedAttention.save(binding.parts, attention.forAgent(agentId))
    }

    private suspend fun managedCueSession(handle: ManagedSessionHandle): CueSession? = cueMutex.withLock {
        cueSessions[handle.taskRunId.value]?.takeIf { it.binding?.handle == handle }
    }

    private val cueMutex = Mutex()

    /** Explicit history of a memory in [workflowId]'s lineage: what it was made from. */
    suspend fun history(workflowId: String, nodeId: MemoryNodeId): List<MemoryNode> = lineageStore(workflowId).historyOfKeyed(nodeId)

    private val cueSessions = mutableMapOf<String, CueSession>()

    private suspend fun cueSession(agentId: String, request: AgentTaskRequest? = null): CueSession = cueMutex.withLock {
        cueSessions.getOrPut(agentId) { CueSession(MemoryCueWatcher(attentionPolicy), request) }
    }

    /** Turns the dial for agents that have not started yet, and keeps it ([MemoryLayerSettings.attentionLevel]). */
    fun setDefaultAttentionLevel(level: Float) {
        attention.defaultLevel = level
        settingsStore.update { it.copy(attentionLevel = level) }
    }

    /** What an agent queen reads and sets of these settings, while this is the app's memory. */
    private val valuePort = object : MemoryValuePort {
        override fun named() = settings.value.memoryValues()

        override suspend fun set(name: String, number: Int) {
            when (name) {
                MEMORY_ATTENTION_VALUE -> setDefaultAttentionLevel(number / 100f)
                // Read each time a habit forms: no layer has to be rebuilt.
                MEMORY_HABIT_RUNS_VALUE, MEMORY_HABIT_SHARE_VALUE, MEMORY_HABIT_WINDOW_VALUE ->
                    settingsStore.update { it.withMemoryValue(name, number) }
                else -> updateSettings { it.withMemoryValue(name, number) }
            }
        }
    }

    /** The dials of the agents at work, for the keeper, in the order their sessions began. */
    suspend fun runningAttention(): List<RunningAttention> {
        val running = cueMutex.withLock { cueSessions.mapNotNull { (id, session) -> session.request?.takeIf { session.binding != null }?.let { id to it } } }
        return running.map { (id, request) ->
            val state = attention.forAgent(id).currentState()
            RunningAttention(id, request.orchestrationContext.roleId?.value, request.objective, state.baselineLevel, state.effectiveLevel)
        }
    }

    /** Turns one running agent's dial persistently. */
    suspend fun setAttentionLevel(taskRunId: String, level: Float) {
        attention.setLevel(taskRunId, level)
        cueMutex.withLock { cueSessions[taskRunId] }?.let { saveManagedAttention(taskRunId, it) }
    }

    /** Temporarily lowers one agent's dial; its own token use recovers it. */
    suspend fun suppressAttention(taskRunId: String, level: Float) {
        attention.suppress(taskRunId, level)
        cueMutex.withLock { cueSessions[taskRunId] }?.let { saveManagedAttention(taskRunId, it) }
    }


    init {
        attention.defaultLevel = settingsStore.state.value.attentionLevel.coerceIn(0f, 1f)
        scope.launch { publish() }
    }

    private fun build(store: MemoryStore, settings: MemoryLayerSettings, recallStore: MemoryStore = store): AgentMemoryLayer =
        AgentMemoryLayer.createWithMicroAgents(store, mutableEngines.value.agents, settings.policy, recallStore = recallStore, secondEmbedder = { secondEmbedder() ?: installedSecondEmbedder() }).also { layer ->
            (layer.sessionObserver as? QueuedMemorySessionObserver)?.let { observer ->
                observer.journal = settingsStore.captureJournal
                observer.flushScope = scope
            }
        }

    /**
     * Sends what sessions had captured but not sent when the app last stopped: the journal's leftovers go
     * into their workflows' queues, then the journal lets go of them. Returns how many were sent.
     */
    suspend fun recoverCapturedSessions(): Int = collectiveCaptureMutex.withLock {
        val held = settingsStore.captureJournal
        var sent = 0
        val all = held.pending()
        // A session that outgrew its live record left shards (`<session>#shard#<n>`): contiguous slices of one chat, in order.
        val shardsBySession = all.entries.mapNotNull { (k, v) -> shardSession(k)?.let { Triple(it, k, v) } }
            .groupBy({ it.first }, { it.second to it.third })
            .mapValues { (_, list) -> list.sortedBy { it.first } }
        val sessions = (all.keys.filter { shardSession(it) == null } + shardsBySession.keys).distinct()
        for (key in sessions) {
            if (key in liveCollectiveCaptures) continue
            val shards = shardsBySession[key].orEmpty()
            val tail = all[key]
            val template = tail ?: shards.first().second
            // One envelope for the whole chat: every shard in order, then what came after; one episode id, so a retry adds nothing.
            val envelope = template.copy(parts = shards.flatMap { it.second.parts } + (tail?.parts ?: emptyList()))
            val workflow = envelope.workflowRunId ?: memoryWorkflowOf(null, envelope.taskRunId, envelope.sourceSessionId)
            val recovered = runCatchingCancellable {
                registerWorkflow(workflow, envelope.projectId)
                layerFor(workflow).queue.enqueueSession(envelope)
            }.isSuccess
            if (recovered) {
                held.recordAll((shards.map { it.first } + key).associateWith { null })
                sent++
            }
        }
        if (sent > 0) drainSoon()
        sent
    }

    /** Shows (and directs the screen's data operations at) [workflowId]'s bank. */
    suspend fun selectBank(workflowId: String) {
        mutableSelectedBank.value = requireNotNull(memoryBankKey(workflowId))
        publish()
    }

    private suspend fun selectedWorkflow(): String? =
        selectedBank.value ?: banks.known().firstOrNull()?.also { mutableSelectedBank.value = it }

    /** The selected workflow's own bank (only the records it appended). */
    private suspend fun selectedOwnStore(): MemoryStore? = selectedWorkflow()?.let { banks.store(it) }

    private suspend fun requireSelectedOwnStore(): MemoryStore =
        selectedOwnStore() ?: throw IllegalStateException("No workflow's memory bank is selected")

    /** The other episodes of [workflow]'s bank that happened around the same time as [episodeId] (its finest time bucket); empty when none or unknown. */
    suspend fun episodesAround(workflow: String, episodeId: MemoryEpisodeId, axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): Set<MemoryEpisodeId> {
        if (workflow !in banks.known()) return emptySet()
        return runCatchingCancellable { layerFor(workflow).episodesAround(episodeId, axis) }.getOrDefault(emptySet())
    }

    /**
     * The other sessions that were remembered around the same time as [node]'s own, oldest first and without their chats. They are looked for in
     * the bank that holds [node]'s session: [workflow]'s, or one it inherits.
     */
    suspend fun sessionsAround(workflow: String, node: MemoryNode): List<MemoryEpisode> {
        val from = node.sourceEpisodeIds.firstOrNull() ?: return emptyList()
        val ids = (listOf(workflow) + lineage.ancestorsOf(workflow)).firstNotNullOfOrNull { bank -> episodesAround(bank, from).takeIf { it.isNotEmpty() } }.orEmpty()
        val store = lineageStore(workflow)
        // A page of chats is let go of before the next is read.
        return ids.chunked(SESSIONS_PER_READ).flatMap { page -> store.episodesByIds(page).map { it.copy(chunks = emptyList()) } }.sortedBy { it.createdAtEpochMillis }
    }

    /** An approximate layout of [workflow]'s memory web from the one made in sleep (new memories set beside their neighbours); null when there is none or the web has grown past it. */
    suspend fun cachedMycelialLayout(workflow: String, prepared: WebGraph): WebLayout? {
        if (workflow !in banks.known()) return null
        val vectors = runCatchingCancellable { lineageStore(workflow).vectors }.getOrNull() ?: return null
        return runCatchingCancellable { MycelialLayoutCache.approximate(vectors, prepared) }.getOrNull()
    }

    /** Keeps a layout the hive had to compute itself, so the next hive finds it. */
    suspend fun saveMycelialLayout(workflow: String, layout: WebLayout) {
        if (workflow !in banks.known()) return
        val vectors = runCatchingCancellable { lineageStore(workflow).vectors }.getOrNull() ?: return
        runCatchingCancellable { MycelialLayoutCache.save(vectors, layout) }
    }

    /** Builds and keeps a fresh layout of one bank's memory web whose saved layout is missing or too far out of date; true when it built one. Long heavy work (sleep). */
    private suspend fun buildMycelium(meshed: MutableSet<String>): Boolean {
        for (workflow in banks.known()) {
            if (workflow in meshed || isEmptyBank(workflow)) continue
            val prepared = runCatchingCancellable { spatialWebFor(workflow) }.getOrNull() ?: continue
            if (prepared.nodes.isEmpty()) continue
            val vectors = runCatchingCancellable { lineageStore(workflow).vectors }.getOrNull() ?: continue
            if (runCatchingCancellable { MycelialLayoutCache.approximate(vectors, prepared) }.getOrNull() != null) continue
            meshed += workflow
            val layout = webLayoutNatively(prepared, iterations = spatialLayoutIterations(prepared.nodes.size))
            runCatchingCancellable { MycelialLayoutCache.save(vectors, layout) }
            return true
        }
        return false
    }

    /** What [read] answers, or null when it failed, which the log then says: a bank that cannot be read is not one that holds nothing. */
    private suspend fun <T> habitsRead(what: String, read: suspend () -> T): T? = try {
        read()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        com.hereliesaz.geministrator.appLog("Habits", "$what could not be read: ${failure.message ?: failure::class.simpleName}")
        null
    }

    private suspend fun webParts(workflow: String): Triple<List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>, List<com.hereliesaz.geministrator.memory.procedural.FormedSequence>, List<com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition>> {
        val habits = habitsRead("Habits") { formedHabits(workflow) }.orEmpty()
        val sequences = habitsRead("Habit sequences") { formedSequences(workflow) }.orEmpty()
        val procedures = habitsRead("Procedures") { procedureCatalog?.visible(workflow).orEmpty().map { it.definition } }.orEmpty()
        return Triple(habits, sequences, procedures)
    }

    /** A mirror per bank of a lineage that has no file, by the bank's identity: the copy Rust reads (a store only tests build). */
    private val webMirrors = HashMap<Any, NativeBankMirror>()

    /** The files of [workflow]'s lineage's banks, own bank first: a bank's own file, or its mirror's, brought up to date. */
    private suspend fun lineageBankPaths(workflow: String): List<String> =
        lineageStore(workflow).physicalBanks().map { bank ->
            bank.store.bankFilePath ?: synchronized(webMirrors) { webMirrors.getOrPut(bank.identity) { NativeBankMirror(bank.store) } }.path()
        }.distinct()

    /**
     * The graph the spatial world draws for [workflow]: the largest [SPATIAL_MEMORY_NODE_LIMIT] nodes and the edges among them. Rust builds it from the
     * lineage's files without building the rest (`web_graph`).
     */
    private suspend fun spatialWebFor(workflow: String): WebGraph {
        val (habits, sequences, procedures) = webParts(workflow)
        return webGraphNatively(lineageBankPaths(workflow), habits, sequences, procedures, SPATIAL_MEMORY_NODE_LIMIT)
    }

    /** What the hive holds of [workflow]'s Memory Web ([WebHive]), made in one crossing per rebuild. Empty when the workflow has no bank. */
    internal suspend fun hiveWebForRun(workflow: String, taskRuns: Collection<String>): WebHive =
        ofWeb(workflow, WebHive.Empty) { paths, habits, sequences, procedures ->
            webHiveNatively(paths, habits, sequences, procedures, SPATIAL_MEMORY_NODE_LIMIT, taskRuns)
        }

    /** The note [id] of [workflow]'s Memory Web, read from the banks now; null when there is none. */
    internal suspend fun webNoteForRun(workflow: String, id: String): WebNote? =
        ofWeb(workflow, null) { paths, habits, sequences, procedures -> webNoteNatively(paths, habits, sequences, procedures, id) }

    /** The notes of [workflow]'s Memory Web that hold [query]: a title before a body, the largest first; none for a blank query. */
    internal suspend fun webSearchForRun(workflow: String, query: String): List<WebTitle> =
        if (query.isBlank()) emptyList()
        else ofWeb(workflow, emptyList()) { paths, habits, sequences, procedures -> webSearchNatively(paths, habits, sequences, procedures, query) }

    /** The titles, by id, of those of [ids] that are notes of [workflow]'s Memory Web. */
    internal suspend fun webTitlesForRun(workflow: String, ids: Collection<String>): Map<String, String> =
        if (ids.isEmpty()) emptyMap()
        else ofWeb(workflow, emptyList()) { paths, habits, sequences, procedures -> webTitlesNatively(paths, habits, sequences, procedures, ids) }
            .associate { it.id to it.title }

    /** [read] over [workflow]'s banks' files and its habits, sequences and procedures; [none] when it has no bank. */
    private suspend fun <T> ofWeb(
        workflow: String,
        none: T,
        read: (
            List<String>,
            List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>,
            List<com.hereliesaz.geministrator.memory.procedural.FormedSequence>,
            List<com.hereliesaz.geministrator.memory.procedural.ProcedureDefinition>,
        ) -> T,
    ): T {
        if (workflow !in banks.known()) return none
        val (habits, sequences, procedures) = webParts(workflow)
        return read(lineageBankPaths(workflow), habits, sequences, procedures)
    }

    /** Every note of [workflow]'s Memory Web as the markdown file Obsidian opens (the export), made in one crossing. Empty when the workflow has no bank. */
    internal suspend fun webNoteFilesForRun(workflow: String): List<WebNoteFile> {
        if (workflow !in banks.known()) return emptyList()
        val (habits, sequences, procedures) = webParts(workflow)
        return webNoteFilesNatively(lineageBankPaths(workflow), habits, sequences, procedures)
    }

    /**
     * Explicit Keeper import of external chat history. Parse all documents before mutating.
     * Imported utterances are ordinary collective experience, with their original source attribution.
     * Nothing held is replaced or skipped: importing the same document again adds it again.
     */
    suspend fun importChatArchives(documents: List<ChatArchiveDocument>): ChatArchiveImportResult {
        val episodes = ChatArchiveParser.parse(documents)
        require(episodes.isNotEmpty()) { "No supported chat messages found." }
        var added = 0
        // Every import run is its own: a message brought in again is held again, and weighted that way.
        val run = nowEpochMillis().toString(36) + "-" + kotlin.random.Random.nextLong().toULong().toString(36)
        try {
            drainMutex.withLock {
                collectiveCaptureMutex.withLock {
                    val known = banks.known().toMutableSet()
                    for ((source, messages) in episodes.groupBy { it.source }) {
                        if (source !in known) {
                            registerWorkflow(source, null)
                            known += source
                        }
                        val queue = layerFor(source).queue
                        for (batch in messages.chunked(64)) {
                            val now = nowEpochMillis()
                            val count = queue.enqueueSessionBatch(batch.map { message ->
                                MemorySessionEnvelope(
                                    sourceSessionId = "${message.id}#import:$run",
                                    workflowRunId = source,
                                    userPrompt = message.text,
                                    parts = listOf(MemorySessionPart(message.kind, message.label, message.text)),
                                    closedAtEpochMillis = now,
                                    occurredAtEpochMillis = message.occurredAt,
                                    sequence = 1,
                                )
                            })
                            added += count
                        }
                    }
                }
            }
        } finally {
            drainSoon()
        }
        publish()
        return ChatArchiveImportResult(added)
    }

    /**
     * The keeper's own memory, written in the Memory Web (docs/Memory-Web.md), banked into the selected swarm's bank the way an agent's
     * deliberate note is: the same queue and consolidation, so afterwards it is an ordinary memory, recalled and linked like any other.
     * Null when no swarm's bank is selected or [text] is blank.
     */
    suspend fun bankKeeperMemory(
        text: String,
        title: String = "Keeper memory",
        suggestMechanisms: Boolean = true,
        /** Who the note is from, in the stored source id: the keeper's own vault by default; a host's note the keeper allowed says `external:<host>`. */
        source: String = "keeper:vault",
        /** The swarm whose bank it goes into; the selected one when null. */
        into: String? = null,
    ): MemoryQueueEntry? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val workflow = into ?: selectedWorkflow() ?: return null
        val now = nowEpochMillis()
        val entry = layerFor(workflow).queue.enqueueBank(
            MemoryBankRequest(
                sourceSessionId = "$source:$now",
                text = body,
                label = title.trim().ifEmpty { "Keeper memory" },
                sourceKind = MemorySourceKind.Message,
                scope = MemoryBankScope(workflowRunId = workflow),
                bankedAtEpochMillis = now,
                occurredAtEpochMillis = now,
            ),
        )
        publish()
        drainSoon()
        if (suggestMechanisms) proposeMechanismsSoon(body)
        return entry
    }

    /**
     * Bridges a gap the Memory Web shows between two clusters (`BridgeCards.kt`): one new link between the two ends ([from], [to]: the clusters'
     * heaviest notes), weighed [weight] and marked with the specialist who [owner]s the handoff, added to [workflow]'s own bank. It is the same
     * link an associator adds, so the pair-summary path writes what the two say together on its next pass. Nothing is deleted, merged or
     * deduplicated: both clusters stay as they are, and a link already there is left as it is. False when either end is not a memory of the
     * lineage (a habit or a procedure has no place for a link) or the bank was changed under it; the card stays and the keeper may try again.
     */
    suspend fun synthesizeBridge(workflow: String, from: String, to: String, weight: Float, owner: String?): Boolean {
        if (from == to || workflow !in banks.known()) return false
        val ends = lineageStore(workflow).nodesByIds(listOf(MemoryNodeId(from), MemoryNodeId(to)))
        if (ends.size < 2) return false
        val store = layerFor(workflow).store
        val revision = store.revision()
        val id = MemoryEdgeId("bridge:$from|$to")
        if (store.edgesTouching(MemoryNodeId(from), Int.MAX_VALUE).any { it.id == id }) return true
        val edge = MemoryEdge(
            id = id,
            from = MemoryNodeId(from),
            to = MemoryNodeId(to),
            relation = MemoryRelationKind.AssociatedWith,
            weight = weight.coerceIn(0f, 1f),
            createdAtEpochMillis = nowEpochMillis(),
            metadata = buildMap {
                put("origin", "bridge-card")
                if (!owner.isNullOrBlank()) put("owner", owner)
            },
        )
        if (!store.commit(revision, MemoryStoreMutation(edgesToAdd = listOf(edge)))) return false
        publish()
        drainSoon()
        return true
    }

    /**
     * What a provider host may read through the control API's tie-in (docs/MCP.md): the best matches in the selected swarm's memory,
     * bounded. Empty when no bank is selected. Read-only; it records no recall, banks nothing and changes no attention.
     */
    suspend fun recallForHost(text: String, max: Int): List<MemoryRecallHit> {
        val workflow = selectedWorkflow() ?: return emptyList()
        return recallFor(workflow, text, MemoryResolution.Context, max.coerceIn(1, 10))
    }

    /** One memory of the selected swarm's lineage by id, for a provider host's read; null when there is none or no bank is selected. */
    suspend fun nodeForHost(id: String): MemoryNode? {
        val workflow = selectedWorkflow() ?: return null
        // By key through the lineage view (own bank first, then each ancestor): the whole lineage is not merged to fetch one memory.
        return lineageStore(workflow).nodesByIds(listOf(MemoryNodeId(id))).firstOrNull()
    }

    /**
     * Mechanism extraction for a new note (docs/Bisociation.md): deterministic, bounded, off the caller's thread, and run only while memory is on,
     * consolidation is not held and the device allows consolidation. It reads the lexicon of an installed data package; with none installed it does
     * nothing, silently. It only stores proposals for the Keeper; it never links, and it adds nothing to the note or its tags.
     */
    private fun proposeMechanismsSoon(body: String) {
        if (drainHeld || (DeviceResources.auto && !DeviceResources.levers.consolidate)) return
        scope.launch(Dispatchers.Default) {
            runCatchingCancellable {
                val store = com.hereliesaz.geministrator.azphalt.SettingsAzphaltTextAssetStore(Settings())
                val files = store.installed().firstNotNullOfOrNull { (id, _) ->
                    store.files(id).takeIf { f -> f.keys.any { it.substringAfterLast('/') == "lexicon.tsv" } }
                } ?: return@runCatchingCancellable
                val suggester = BisociationMechanisms.suggesterFromInstalled(files) ?: return@runCatchingCancellable
                val found = BisociationMechanisms.suggestWith(suggester, body)
                if (found.isNotEmpty()) MechanismProposalStore.device.add(body, found, nowEpochMillis())
            }
        }
    }

    // ---- lineage --------------------------------------------------------------------------------

    /**
     * Records [workflowId] (in [projectId]) and its [parents]: one parent continues a lineage, several
     * marry lineages. Add-only. When a workflow gains a second (or further) parent, the contrasts
     * between the married lineages are marked in its bank; nothing is resolved. [repositoryId] is the
     * repository the project is linked to ([memoryRepositoryKey]), which puts it in that collective.
     */
    suspend fun registerWorkflow(
        workflowId: String,
        projectId: String?,
        parents: List<String> = emptyList(),
        repositoryId: String? = null,
    ) {
        val change = lineage.registerWorkflow(workflowId, projectId, parents, nowEpochMillis(), repositoryId)
        banks.store(workflowId)
        if (change.newParents.isNotEmpty() && lineage.isMerge(workflowId)) markMergeContrasts(workflowId)
    }

    /**
     * Banks one finished session whole, as a single episode, into its workflow's own bank: the workflow (and its project, repository and parents) is
     * recorded, then the envelope goes through the same [MemoryConsolidationQueue.enqueueSession] a live session's last send uses. Nothing is
     * consolidated here; [drain] does that. For a host that holds a finished chat rather than a live provider session (the headless engine,
     * docs/architecture/HEADLESS_MEMORY_ENGINE.md). The app's own paths do not call it.
     */
    suspend fun bankFinishedSession(
        envelope: MemorySessionEnvelope,
        parents: List<String> = emptyList(),
        repositoryId: String? = null,
    ): MemoryQueueEntry {
        val workflow = requireNotNull(memoryBankKey(envelope.workflowRunId)) { "A finished session belongs to a workflow run" }
        registerWorkflow(workflow, envelope.projectId, parents, repositoryId)
        return layerFor(workflow).queue.enqueueSession(envelope)
    }

    /**
     * Banks a specialist role's [lessons] (each already with its source and fetch date) into that role's own memory bank, with the
     * generic [parentRoleId]'s bank as its lineage parent (the same bank and lineage mechanism as a workflow's; nothing is copied
     * and the parent's bank is never written). False when there is nothing to bank, the ids are blank or equal, or it failed.
     */
    suspend fun bankRoleLessons(roleId: String, parentRoleId: String, lessons: List<String>): Boolean {
        val bank = roleBankId(roleId)
        val parentBank = roleBankId(parentRoleId)
        val requests = roleLessonRequests(roleId, lessons, nowEpochMillis())
        if (bank.isEmpty() || parentBank.isEmpty() || bank == parentBank || requests.isEmpty()) return false
        return try {
            registerWorkflow(parentBank, null)
            registerWorkflow(bank, null, listOf(parentBank))
            val tool = layerFor(bank).tool
            requests.forEach { tool.bank(it) }
            drainSoon()
            publish()
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** The lessons banked for [roleId] (its own and its generic parent's); empty when the role has no bank. */
    suspend fun roleLessons(roleId: String): List<String> {
        val bank = roleBankId(roleId)
        if (bank.isEmpty() || bank !in banks.known()) return emptyList()
        // Only the episodes are read (a lesson is an episode's chunk), by key, in the lineage's order: no bank is read whole or merged.
        val view = lineageStore(bank)
        val ids = view.episodeIds()
        val byId = ids.chunked(SUMMARY_EPISODES_PER_READ).flatMap { view.episodesByIds(it) }.associateBy { it.id }
        return roleLessonsIn(MemorySnapshot(episodes = ids.mapNotNull { byId[it] }))
    }

    /**
     * The retained banks within [roots]' heredity: each root and its ancestors, the runs that continue it, then the banks of their projects
     * and of their repositories ([MemoryLineage.heredityOf]). Recall that reaches a model before a prompt searches these and no other bank
     * (the owner's ruling, 2026-12-25). Every bank is still retained; [recallFor], an explicit search, reads them all.
     */
    private suspend fun heredityReach(roots: List<String>): List<String> {
        val held = banks.known().toHashSet()
        return (roots + roots.flatMap { lineage.ancestorsOf(it) } + roots.flatMap { lineage.heredityOf(it) })
            .distinct().filter { it in held }
    }

    /**
     * The banks recall reads one by one beside [reader]'s lineage view (the view already covers [reader] and its ancestors): the
     * rest of its heredity, and with [everyBank], for an explicit search only, every other retained bank after them. In walk
     * order, so equal relevance keeps it.
     */
    private suspend fun sharedRecallBanks(reader: String, everyBank: Boolean = false): List<String> {
        val covered = lineage.ancestorsOf(reader).toSet() + reader
        val inherited = heredityReach(listOf(reader))
        val reach = if (everyBank) inherited + banks.known() else inherited
        return reach.distinct().filterNot { it in covered }
    }

    /** Refuse writes from recall, including the recall tool's missing-pair-summary repair fallback. */
    private fun readOnlyBank(store: MemoryStore): MemoryStore = object : MemoryStore by store {
        // A shared bank is never written, not even a cache.
        override val vectors: MemoryVectorStore? get() = null
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
            error("Recall cannot modify a shared bank")

        // Recall works on the banks beneath, so they are read-only too. Each keeps its identity: its index is still shared.
        override suspend fun physicalBanks(): List<PhysicalBank> = store.physicalBanks().map { bank ->
            PhysicalBank(bank.identity, if (bank.store === store) this else readOnlyBank(bank.store))
        }
    }

    private val readOnlyToolsLock = kotlinx.coroutines.sync.Mutex()
    private val readOnlyTools = LinkedHashMap<String, ReadOnlyRecall>()

    private class ReadOnlyRecall(val agents: Any?, val tool: MemoryTool)

    /**
     * A recall tool over another bank, kept so its mirror (for a bank with no file) is made once and reused until that bank changes; Rust holds
     * the recall index. At most [MAX_READ_ONLY_TOOLS] tool objects are kept, and they are dropped when the engines change.
     */
    private suspend fun readOnlyTool(bank: String, withEmbedder: Boolean): MemoryTool = readOnlyRecall(bank, withEmbedder).tool

    private suspend fun readOnlyRecall(bank: String, withEmbedder: Boolean): ReadOnlyRecall = readOnlyToolsLock.withLock {
        val agents = mutableEngines.value.agents
        val key = if (withEmbedder) "$bank\u0000e" else bank
        readOnlyTools.remove(key)?.let { held ->
            if (held.agents === agents) { readOnlyTools[key] = held; return@withLock held }
        }
        val store = readOnlyBank(banks.store(bank))
        val embedder = if (withEmbedder) AgentMemoryLayer.embedderFor(agents) else null
        // Rust reads the bank's file.
        val tool: MemoryTool = NativeBackedMemoryTool(store, MemoryConsolidationQueue(store), embedder = embedder)
        val recall = ReadOnlyRecall(agents, tool)
        readOnlyTools[key] = recall
        // The tools are light (Rust holds the indexes). Only the number of tool objects is capped.
        while (readOnlyTools.size > MAX_READ_ONLY_TOOLS) readOnlyTools.remove(readOnlyTools.keys.first())
        recall
    }

    /** Appends: [projectId] now also includes every workflow of [incorporatesProjectId]. */
    suspend fun expandProject(projectId: String, incorporatesProjectId: String, by: String, reason: String): MemoryProjectExpansion =
        lineage.expandProject(projectId, incorporatesProjectId, by, reason, nowEpochMillis()).also { publish() }

    private suspend fun markMergeContrasts(workflowId: String) {
        // The lineage view: the merge compares the married ancestries, which the layer's own-bank (short-term) store does not show.
        val store = lineageStore(workflowId)
        val sides = lineage.parentsOf(workflowId).map { parent -> lineage.ancestorsOf(parent) + parent }
        while (true) {
            // Read before the banks are: a commit between the two is refused below, and the comparison is made again.
            val revision = store.revision()
            val paths = store.physicalBanks().map { it.store.bankFilePath ?: NativeBankMirror(it.store).path() }
            val batch = checkNotNull(consolidateMergeContrastNatively(paths, sides, nowEpochMillis())) { "The native core has the contrast step" }
            if (batch.edgesToAdd.isEmpty() && batch.nodesToAdd.isEmpty()) return
            if (store.commit(revision, MemoryStoreMutation(nodesToAdd = batch.nodesToAdd, edgesToAdd = batch.edgesToAdd))) return
        }
    }

    // ---- settings -------------------------------------------------------------------------------

    /** Applies a settings change; the layer is rebuilt between packets, never during one. */
    suspend fun updateSettings(transform: (MemoryLayerSettings) -> MemoryLayerSettings) {
        drainMutex.withLock {
            val next = collectiveCaptureMutex.withLock { settingsStore.update(transform) }
            // What is saved is applied, even if the page that asked for it is left while the rebuild runs.
            withContext(NonCancellable) {
                // Changing settings never touches the replay ledger: approvals, counters and templates persist.
                // Assembling can load a model: never on the caller's thread, which is the UI's.
                mutableEngines.value = withContext(Dispatchers.Default) { next.assembleAgents(engineProvider, nowEpochMillis) }
                // The dial may have been turned during the rebuild: the saved level now, not the one this change started from.
                attention.defaultLevel = settings.value.attentionLevel.coerceIn(0f, 1f)
                resetLayers()
            }
        }
        drainSoon()
    }

    // ---- consolidation --------------------------------------------------------------------------

    /**
     * Test seam, not a setting: while true no drain runs and mechanism extraction waits, so a test can bank and read the queue before it
     * consolidates. Nothing in the app sets it; consolidation is automatic.
     */
    internal var drainHeld: Boolean = false

    fun drainSoon() {
        packetHint = true
        scope.launch { drain() }
    }

    /**
     * Consolidates until idle, held or disabled, one small unit at a time and always the most urgent next, across every workflow's bank
     * (docs/architecture/SCHEDULING.md): the next packet of any bank, the keeper's own banked memories (`Next`) before the backlog and the
     * oldest first, goes ahead of any upkeep; upkeep (the associators and pair summaries, which read the whole bank) runs once no packet is
     * waiting, and stops between its chunks when one arrives. A bank whose clerk is failing waits out its own backoff without holding the others.
     */
    suspend fun drain() = com.hereliesaz.geministrator.scheduling.withWorkClass(com.hereliesaz.geministrator.scheduling.WorkClass.Heavy) { drainUnclassified() }

    private suspend fun drainUnclassified() = drainMutex.withLock {
        publish()
        val upkeepSince = LinkedHashMap<String, Long>()
        // Banks whose layout this drain already built: a layout that cannot be read back (no vector store, a refused save) must not be rebuilt for ever.
        val meshed = HashSet<String>()
        val longTermDone = HashSet<String>()
        val heldFor = HashSet<String>()
        val coolingUntil = HashMap<String, Long>()
        val failures = HashMap<String, Int>()
        while (!drainHeld && (!DeviceResources.auto || DeviceResources.levers.consolidate)) {
            val now = nowEpochMillis()
            val cooling = coolingUntil.filterValues { it > now }.keys
            val queued = nextPacket(skip = cooling)
            val state = updateSleep(backlogPending = queued != null)
            // While the swarm works only the keeper's own banked memories go; the rest of the backlog waits for the swarm to stop.
            val packet = queued?.takeIf { state.allowsBacklog || it.second.priority == MemoryQueuePriority.Next }
            // Heavy upkeep only once asleep, and the long kind only when no short kind is left.
            upkeepPendingBanks = upkeepSince.keys.toSet()
            val shortUpkeep = upkeepSince.filter { (bank, _) -> costs.estimate("upkeep:$bank", DEFAULT_UPKEEP_MILLIS) <= SleepState.HEAVY_SHORT_MILLIS }
            val eligibleUpkeep = when {
                !state.allowsHeavyShort -> emptyMap()
                shortUpkeep.isNotEmpty() -> shortUpkeep
                state.allowsHeavyLong -> upkeepSince
                else -> emptyMap()
            }
            val choice = MemoryWorkPlanner.next(
                packet = packet,
                upkeep = eligibleUpkeep.map { (bank, since) -> MemoryWorkPlanner.UpkeepRequest(bank, since) },
                now = now,
                packetsWaitingSince = packetsWaitingSince,
                upcomingInMillis = upcomingPackets(now),
            )
            when (choice) {
                is MemoryWorkPlanner.Choice.Packet -> {
                    val entry = packet?.takeIf { it.first == choice.bank }?.second ?: continue
                    val workflow = choice.bank
                    val result: MemoryConsolidationResult? = runCatchingCancellable { consolidatePacketOf(workflow, entry) }.getOrElse { failure ->
                        markBank(workflow, readable = false)
                        journal.record(workflow, "Memory bank could not be consolidated and was skipped: ${failure.message ?: failure::class.simpleName}".take(500))
                        coolingUntil[workflow] = now + UNREADABLE_BANK_COOLDOWN_MILLIS
                        null
                    }
                    if (result == null) continue
                    if (result is MemoryConsolidationResult.Failed) {
                        // A failing clerk (a rate limit, an outage) is asked again after a growing wait that honours its Retry-After, not at once:
                        // a tight retry loop is what turns one 429 into a ban. Only this bank waits.
                        val count = (failures[workflow] ?: 0) + 1
                        failures[workflow] = count
                        coolingUntil[workflow] = nowEpochMillis() + backoffMillis(count, result.retryAfterMillis)
                    } else {
                        failures.remove(workflow)
                        // Upkeep is requested once however many packets a bank finishes; the earliest request stands.
                        if (result.consolidatedSomething) upkeepSince.putIfAbsent(workflow, nowEpochMillis())
                    }
                }
                is MemoryWorkPlanner.Choice.Upkeep -> {
                    // A pass that is due is held back when a session about to bank would make a merged pass cheaper than two (see MemoryMergePlan).
                    val hold = holdDecision(choice.bank, since = upkeepSince[choice.bank] ?: now, now = now)
                    if (hold != null && hold.merge) {
                        if (heldFor.add(choice.bank)) journal.record(choice.bank, "Upkeep held for a session about to bank: ${hold.reason}".take(300))
                        pause(HOLD_POLL_MILLIS)
                        continue
                    }
                    heldFor -= choice.bank
                    packetHint = false
                    val finished = runCatchingCancellable { upkeepOf(choice.bank) }.getOrElse { failure ->
                        journal.record(choice.bank, "Memory upkeep stopped: ${failure.message ?: failure::class.simpleName}".take(500))
                        true
                    }
                    if (finished) upkeepSince -= choice.bank else upkeepSince[choice.bank] = upkeepSince[choice.bank] ?: now
                }
                MemoryWorkPlanner.Choice.Nothing -> {
                    // Nothing to do now. A bank that is only cooling is waited for; otherwise the drain is done.
                    val waiting = coolingUntil.filterValues { it > now }
                    // Idle: the second embedding stage gets the time, a batch at a time, and stops the moment a packet is waiting.
                    if (reembedWhileIdle()) continue
                    if (mutableSleep.value.allowsHeavyLong && buildMycelium(meshed)) continue
                    if (mutableSleep.value.allowsLongTerm && runLongTermWhileDeepRem(longTermDone)) continue
                    if (runResponsibilityWhileIdle()) continue
                    if (waiting.isEmpty()) break
                    pause((waiting.values.min() - now).coerceAtLeast(MINIMUM_PAUSE_MILLIS))
                }
            }
        }
        mutableActivity.value = mutableActivity.value.copy(working = null, workingQueueId = null, lastAtEpochMillis = nowEpochMillis())
    }

    /**
     * Whether to hold [bank]'s upkeep for a merge. The second pass is expected when a live session of the bank closes (it banks then): its typical
     * length, learned from past sessions, less how long it has run. Null when no session of the bank is open, since nothing is then expected.
     */
    private suspend fun holdDecision(bank: String, since: Long, now: Long): MergeDecision? {
        val elapsed = cueMutex.withLock {
            captureBindings.filterValues { it.workflow == bank }.keys.map { handle -> now - (sessionStartedAt[handle] ?: now) }
        }
        if (elapsed.isEmpty()) return null
        val typicalSession = costs.estimate("session", DEFAULT_SESSION_MILLIS)
        // The expectation is recalculated from how long each session has run (overdue ones are expected later and less likely); the nearest counts.
        val expected = elapsed.map { SessionExpectation.of(it, typicalSession, OPEN_SESSION_BANKS_PROBABILITY, MINIMUM_UNTIL_READY_MILLIS) }.minBy { it.untilReadyMillis }
        // A session that has run longer than a typical one is overdue: what was expected of it has not come, so it no longer justifies holding.
        val untilReady = elapsed.map { typicalSession - it }.filter { it > 0 }.minOfOrNull { it.coerceAtLeast(MINIMUM_UNTIL_READY_MILLIS) } ?: return null
        val first = costs.estimate("upkeep:$bank", DEFAULT_UPKEEP_MILLIS)
        val packet = costs.estimate("packet", DEFAULT_PACKET_MILLIS)
        // Sessions that close before the last one each bring a small packet that goes first.
        val between = elapsed.size - 1
        return MemoryMergePlan.decide(
            MergeInputs(
                firstPassMillis = first,
                untilSecondReadyMillis = expected.untilReadyMillis,
                secondPassMillis = first,
                // One pass over both costs the first pass plus a fifth of the second: most of a whole-bank pass is the same scan.
                mergedPassMillis = first + first / 5,
                interveningMillis = between * packet,
                interveningCount = between,
                secondArrivesProbability = expected.probability,
                maxHoldMillis = (MemoryWorkPlanner.DEFAULT_MAX_DEFERRAL_MILLIS - (now - since)).coerceAtLeast(0L),
            ),
        )
    }

    private val mutableSleep = kotlinx.coroutines.flow.MutableStateFlow(SleepState.Sleeping)

    /** How asleep the layer is now (docs/architecture/SLEEP.md): the app's swarm activity from [setSwarm], and whether a backlog is left, from the drain. */
    val sleep: kotlinx.coroutines.flow.StateFlow<SleepState> = mutableSleep

    private var swarmWorking = false
    private var appRunning = true

    /** The host says the app is not running: a background process drives the layer and it is in deep REM. */
    fun setAppRunning(running: Boolean) {
        appRunning = running
        mutableSleep.value = SleepState.of(appRunning = running, swarmWorking = swarmWorking, backlogPending = true)
    }

    /** The host says what the swarm is doing (the app is running whenever this is called). A swarm that stops working lets the backlog catch up. */
    fun setSwarm(running: Boolean, paused: Boolean) {
        val working = running && !paused
        if (swarmWorking == working) return
        swarmWorking = working
        mutableSleep.value = SleepState.of(appRunning = appRunning, swarmWorking = working, backlogPending = mutableSleep.value != SleepState.Sleeping)
        if (!working) drainSoon()
    }

    /** The banks the drain last saw waiting for upkeep (what a drain that stopped early leaves for deep REM). */
    @Volatile private var upkeepPendingBanks: Set<String> = emptySet()

    /** What processing is left, for deciding whether deep REM's background process must be scheduled when the app closes. */
    suspend fun pendingSleepWork(): PendingSleepWork {
        var packets = 0
        for (workflow in banks.known()) {
            val summary = summaryOf(workflow) ?: continue
            if (!summary.hasWork) continue
            packets += runCatchingCancellable { layerFor(workflow).store.unfinishedQueue().workable(settings.value.policy).size }.getOrDefault(0)
        }
        val (short, long) = upkeepPendingBanks.partition { costs.estimate("upkeep:$it", DEFAULT_UPKEEP_MILLIS) <= SleepState.HEAVY_SHORT_MILLIS }
        // Memories and tags the second stage has not vectored yet (a bounded count), and banks whose mycelial layout was never made.
        val second = secondEmbedder() ?: installedSecondEmbedder()
        var secondLeft = 0
        var noLayout = 0
        var lineages = 0
        for (workflow in banks.known()) {
            if (runCatchingCancellable { lineageWaits(workflow) }.getOrDefault(false)) lineages++
            val store = runCatchingCancellable { banks.store(workflow) }.getOrNull() ?: continue
            if (second != null) secondLeft += runCatchingCancellable { store.clerkNodesWithoutVectors(second.space, SECOND_STAGE_COUNT_CAP).size }.getOrDefault(0)
            val vectors = store.vectors ?: continue
            if (second != null) secondLeft += runCatchingCancellable { vectors.tagsWithoutVectors(second.space, SECOND_STAGE_COUNT_CAP).size }.getOrDefault(0)
            val first = runCatchingCancellable { store.firstNodeId() }.getOrNull() ?: continue
            if (runCatchingCancellable { vectors.fetch(MycelialLayoutCache.SPACE, listOf(first.value)) }.getOrNull().isNullOrEmpty()) noLayout++
        }
        return PendingSleepWork(packets, short.size, long.size, secondLeft, noLayout, lineages)
    }

    /** Recomputes the state from what the drain just saw. */
    private fun updateSleep(backlogPending: Boolean): SleepState =
        SleepState.of(appRunning = appRunning, swarmWorking = swarmWorking, backlogPending = backlogPending).also { mutableSleep.value = it }

    private var openedSecond: SecondModelEmbedder? = null

    /** The installed MiniLM, as the platform's AssociationLinker offers it (whatever engine that stage runs), opened once; null until it can answer. */
    private suspend fun installedSecondEmbedder(): SecondModelEmbedder? {
        if (!secondStage) return null
        openedSecond?.let { return it }
        val linker = engineProvider.localAgent(MemoryMicroAgentRole.AssociationLinker) as? EmbeddingAssociationLinkerMicroAgent ?: return null
        return SecondModelEmbedder.open(linker.model.modelId, linker::whileLoaded, linker::embedTexts)?.also { openedSecond = it }
    }

    private val responsibilityLedger = settingsStore.responsibilities.also { MemoryResponsibilityDefaults.ensure(it) }
    private var lastHabitReviewNote: String? = null
    private val lastProcedureReviewNotes = HashMap<String, String>()

    /**
     * Set by the app: runs one idle pass of creatures weighting memories ([MemorySortPlanner]) with the queen's model, given the paged
     * candidate source and the weight store. Null until the app sets it, so nothing runs without it; and nothing runs unless the keeper's
     * switch ([MemoryLayerSettings.creaturesSortMemory]) is on.
     */
    var creatureSort: (suspend (store: RoleRelevanceStore, candidates: suspend (Set<String>) -> List<SortCandidate>) -> Int)? = null

    /** The newest notes of every bank, a few pages at a time, skipping [skip]: never a whole bank. */
    private suspend fun sortCandidates(skip: Set<String>): List<SortCandidate> {
        val out = ArrayList<SortCandidate>()
        for (workflow in banks.known()) {
            val store = banks.store(workflow)
            for (page in 0 until SORT_PAGES) {
                val nodes = store.recentClerkNodes(SORT_PAGE_SIZE, page * SORT_PAGE_SIZE)
                nodes.filter { it.id.value !in skip && it.text.isNotBlank() }.forEach { out += SortCandidate(it.id.value, it.text.take(MemorySortPlanner.MAX_EXCERPT)) }
                if (nodes.size < SORT_PAGE_SIZE || out.size >= SORT_POOL) break
            }
            if (out.size >= SORT_POOL) break
        }
        return out.take(SORT_POOL)
    }

    /** The ongoing idle responsibilities and when each last ran, for the Keeper to read (read only). */
    val responsibilities: List<MemoryResponsibility> get() = responsibilityLedger.all

    private val responsibilityRunner by lazy {
        MemoryResponsibilityRunner(
            responsibilityLedger,
            mapOf(
                MemoryResponsibilityDefaults.HABIT_REVIEW to { _: Int ->
                    val flagged = MemoryRuntimeBridge.replayLedger?.state?.value?.let(HabitReview::flagged).orEmpty()
                    val note = HabitReview.note(flagged)
                    if (note != null && note != lastHabitReviewNote) journal.record("habits", note)
                    lastHabitReviewNote = note
                    flagged.size
                },
                MemoryResponsibilityDefaults.PROCEDURE_REVIEW to { budget: Int ->
                    // Facts only, journaled when they change; no habit is disabled, demoted, merged or deleted.
                    var remaining = budget
                    for (workflow in banks.known()) {
                        if (remaining <= 0) break
                        runCatchingCancellable {
                            val (note, spent) = ProcedureReview.review(formedHabits(workflow), remaining)
                            remaining -= spent
                            if (note != null && lastProcedureReviewNotes[workflow] != note) journal.record("procedures", "$workflow: $note".take(500))
                            if (note == null) lastProcedureReviewNotes.remove(workflow) else lastProcedureReviewNotes[workflow] = note
                        }.onFailure { f -> journal.record("responsibility:${MemoryResponsibilityDefaults.PROCEDURE_REVIEW}", "Reviewing $workflow stopped: ${f.message ?: f::class.simpleName}".take(500)) }
                    }
                    budget - remaining
                },
                MemoryResponsibilityDefaults.MEMORY_SORT to { _: Int ->
                    // Only when the keeper switched it on and the app wired a pass; the scheduler already waits out a working swarm (Awake).
                    val sort = creatureSort
                    if (!settings.value.creaturesSortMemory || sort == null) 0 else sort(settingsStore.roleRelevance, ::sortCandidates)
                },
            ),
            nowEpochMillis,
            onFailure = { id, f -> journal.record("responsibility:$id", "Responsibility stopped: ${f.message ?: f::class.simpleName}".take(500)) },
        )
    }

    /** Runs the one idle responsibility that is due (see [MemoryResponsibilityScheduler]); true when one ran. */
    private suspend fun runResponsibilityWhileIdle(): Boolean =
        responsibilityRunner.runOne(mutableSleep.value, RESPONSIBILITY_UNITS_PER_PASS)

    /** Runs one bounded batch of the second embedding stage on the first bank that has memories left to embed; true when it did some work. */
    private suspend fun reembedWhileIdle(): Boolean {
        if (!mutableSleep.value.allowsHeavyLong) return false
        val embedder = secondEmbedder() ?: installedSecondEmbedder() ?: return false
        for (workflow in banks.known()) {
            val store = layerFor(workflow).store
            val vectors = store.vectors ?: continue
            val done = runCatchingCancellable {
                MemoryReembedder(
                    embedder, vectors, { space, limit -> store.clerkNodesWithoutVectors(space, limit) },
                ).run(shouldYield = { nextPacket(skip = emptySet()) != null }, maxBatches = 1)
            }.getOrDefault(0)
            if (done > 0) return true
        }
        return false
    }

    /** Packets expected but not yet queued: a live session of a bank banks one when it closes, in about its typical length less how long it has run (recalculated, and weighted by how likely it is, once overdue). */
    private suspend fun upcomingPackets(now: Long): List<Long> {
        val typicalSession = costs.estimate("session", DEFAULT_SESSION_MILLIS)
        return cueMutex.withLock {
            captureBindings.keys.map { handle ->
                SessionExpectation.of(now - (sessionStartedAt[handle] ?: now), typicalSession, OPEN_SESSION_BANKS_PROBABILITY, MINIMUM_UNTIL_READY_MILLIS).weightedMillis
            }
        }
    }

    /** When each packet seen at the last [nextPacket] was queued: the small tasks whose weights add up against a large one. */
    private var packetsWaitingSince: List<Long> = emptyList()

    /** The next packet to consolidate, over every bank that has queued work and is not in [skip]: the most urgent, then the oldest. */
    private suspend fun nextPacket(skip: Set<String>): Pair<String, MemoryQueueEntry>? {
        var best: Pair<String, MemoryQueueEntry>? = null
        val since = ArrayList<Long>()
        for (workflow in banks.known()) {
            if (workflow in skip) continue
            val summary = summaryOf(workflow) ?: continue
            if (!summary.hasWork) continue
            val entries = runCatchingCancellable { layerFor(workflow).store.unfinishedQueue().workable(settings.value.policy) }.getOrNull().orEmpty()
            val entry = entries.firstOrNull() ?: continue
            since += entries.map { it.createdAtEpochMillis }
            best = mostUrgent(best, workflow to entry)
        }
        packetsWaitingSince = since
        return best
    }

    private suspend fun consolidatePacketOf(workflow: String, entry: MemoryQueueEntry): MemoryConsolidationResult {
        val layer = layerFor(workflow)
        mutableActivity.value = mutableActivity.value.copy(working = entry.stage, workingQueueId = entry.id)
        val startedAt = nowEpochMillis()
        val result = layer.consolidateOne(startedAt)
        costs.record("packet", nowEpochMillis() - startedAt)
        mutableActivity.value = mutableActivity.value.copy(
            working = null,
            workingQueueId = null,
            last = result,
            lastStage = entry.stage,
            lastAtEpochMillis = nowEpochMillis(),
            lastConsolidatedAtEpochMillis = if (result.consolidatedSomething) nowEpochMillis() else mutableActivity.value.lastConsolidatedAtEpochMillis,
        )
        result.logText()?.let { journal.record(workflow, it) }
        publish()
        return result
    }

    /**
     * Set whenever something may have been queued ([drainSoon]); upkeep looks at it between its chunks, as plain code that cannot ask the
     * banks, and stops to let the drain take the packet.
     */
    @Volatile
    private var packetHint = false

    /** One bank's upkeep, stopping between chunks when a packet may be waiting. True when it ran to its end. */
    private suspend fun upkeepOf(workflow: String): Boolean {
        val layer = layerFor(workflow)
        val startedAt = nowEpochMillis()
        layer.maintain { packetHint }
        // Only a pass that ran to its end says how long a whole one takes.
        if (!packetHint) costs.record("upkeep:$workflow", nowEpochMillis() - startedAt)
        publish()
        // A pass that stopped for a packet is not at its end.
        return !packetHint
    }

    /**
     * Deep REM long-term pass, when [SleepState.allowsLongTerm] holds: once per non-empty bank, what overlaps between the banks of its lineage is
     * merged into its own, then its upkeep runs. It stops between banks so any arriving packet still goes first. An ancestor's turn comes before
     * those of the runs that continue it, so they find what it merged.
     */
    private suspend fun runLongTermWhileDeepRem(done: MutableSet<String>): Boolean {
        if (!mutableSleep.value.allowsLongTerm) return false
        val waiting = banks.known().filterTo(linkedSetOf()) { it !in done && !isEmptyBank(it) }
        val workflow = waiting.firstOrNull { bank -> lineage.ancestorsOf(bank).none { it in waiting } } ?: waiting.firstOrNull() ?: return false
        done += workflow
        packetHint = false
        runCatchingCancellable { consolidateLineageOf(workflow) }.onFailure { failure ->
            journal.record(workflow, "Consolidation across the lineage stopped: ${failure.message ?: failure::class.simpleName}".take(500))
        }
        runCatchingCancellable { upkeepOf(workflow) }.onFailure { failure ->
            journal.record(workflow, "Deep REM upkeep stopped: ${failure.message ?: failure::class.simpleName}".take(500))
        }
        return true
    }

    /**
     * Merges what overlaps between the banks [workflow] reads into its own bank, until nothing more does or a packet arrives. Nothing is written
     * to an ancestor's bank. A lineage that is as it was when this last ended is not read again.
     */
    private suspend fun consolidateLineageOf(workflow: String) {
        if (!lineageWaits(workflow)) return
        val members = listOf(workflow) + lineage.ancestorsOf(workflow)
        val views = members.drop(1).map { ancestor -> (listOf(ancestor) + lineage.ancestorsOf(ancestor)).map { members.indexOf(it) } }
        val layer = layerFor(workflow)
        while (layer.consolidateLineage(views, nowEpochMillis())) {
            if (packetHint) return
        }
        settingsStore.lineageSleep.record(workflow, lineageRevisions(workflow), banks.known())
    }

    private suspend fun lineageRevisions(workflow: String): List<Long> =
        (listOf(workflow) + lineage.ancestorsOf(workflow)).map { banks.store(it).revision() }

    /** Whether [workflow] reads other banks than its own and any of them has changed since deep REM last consolidated across them. */
    private suspend fun lineageWaits(workflow: String): Boolean =
        lineage.ancestorsOf(workflow).isNotEmpty() && settingsStore.lineageSleep.of(workflow) != lineageRevisions(workflow)

    // ---- queue ----------------------------------------------------------------------------------

    /** Gives a parked entry a fresh set of attempts. */
    suspend fun retry(queueId: MemoryQueueId) = updateQueue(queueId) {
        it.copy(status = MemoryQueueStatus.Pending, attempt = 0)
    }

    suspend fun retryAllParked() {
        (selectedOwnStore() ?: return).queueEntries(MemoryQueueStatus.Failed)
            .forEach { entry -> retry(entry.id) }
    }

    private suspend fun updateQueue(queueId: MemoryQueueId, change: (MemoryQueueEntry) -> MemoryQueueEntry) {
        drainMutex.withLock {
            val store = selectedOwnStore() ?: return@withLock
            while (true) {
                val revision = store.revision()
                val entry = store.queueEntry { it.id == queueId } ?: break
                if (store.commit(revision, MemoryStoreMutation(queueUpserts = listOf(change(entry))))) break
            }
        }
        publish()
        drainSoon()
    }

    // ---- data -----------------------------------------------------------------------------------

    /** The selected workflow's own records (not its ancestors', which stay in their own banks). */
    suspend fun exportJson(): String =
        MemoryPersistence.defaultJson.encodeToString(MemorySnapshot.serializer(), requireSelectedOwnStore().read())

    // ---- the keeper's controls over everything held (the Memory place) ---------------------------------

    /** Every swarm with a memory bank, read now (unlike [knownBanks], which is as last published). */
    suspend fun heldBanks(): List<String> = banks.known()

    /**
     * Every swarm's own records as one JSON document ([MemoryBackupPayload]), unsealed: the keeper's plain export, and what a sealed
     * backup is made from. A bank that cannot be read is left out, and named in [MemoryExport.unreadable] so the keeper hears that the
     * document is not whole.
     */
    suspend fun exportEverything(): MemoryExport {
        val held = linkedMapOf<String, MemorySnapshot>()
        val unreadable = mutableListOf<String>()
        for (bank in banks.known()) {
            val snapshot = try {
                banks.store(bank).read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                markBank(bank, readable = false)
                unreadable += bank
                continue
            }
            held[bank] = snapshot
        }
        return MemoryExport(MemoryBackupPayloadJson.encodePayload(MemoryBackupPayload(banks = held)), held.size, unreadable)
    }

    /**
     * Adds the swarms' memory of an [exportEverything] document to what each swarm named in it already holds; nothing held is replaced,
     * overwritten or removed, what is already held is discarded and what differs is added beside it. The whole document is checked first (every episode must
     * belong to the swarm it is listed under, every note must come from an episode held in the document, and carry no other swarm's mark) and
     * nothing is written if it does not hold together.
     * Returns how many swarms' memory was added to.
     */
    suspend fun restoreEverythingJson(json: String): Int {
        val payload = MemoryBackupPayloadJson.decodePayload(json)
        require(payload.formatVersion == 1) { "Memory backup payload version ${payload.formatVersion} is not supported" }
        for ((bank, snapshot) in payload.banks) {
            requireNotNull(memoryBankKey(bank)) { "A memory bank belongs to a swarm" }
            // The bank refuses a foreign episode when it commits; finding that here keeps the restore from stopping halfway.
            require(snapshot.episodes.all { it.workflowRunId == bank }) { "A memory bank holds episodes of its own swarm only: $bank" }
            val others = payload.banks.filterKeys { it != bank }.values
            snapshot.requireConsistentGraph(
                MemoryIdIndex(
                    MemorySnapshot(
                        episodes = others.flatMap { it.episodes },
                        sections = others.flatMap { it.sections },
                        nodes = others.flatMap { it.nodes },
                        edges = others.flatMap { it.edges },
                    ),
                ),
            )
            snapshot.nodes.forEach { node ->
                val tagged = node.metadata[PRODUCED_BY_WORKFLOW]
                require(tagged == null || tagged == bank) { "Memory ${node.id.value} is tagged with swarm $tagged but is restored into $bank" }
            }
        }
        drainMutex.withLock {
            val names = payload.banks.keys.toList()
            val added = addedRecordsOf(names.map { payload.banks.getValue(it) }, names.map { banks.store(it).read() })
            names.forEachIndexed { index, bank -> depositAll(banks.store(bank), added[index]) }
            resetLayers()
        }
        publish()
        drainSoon()
        return payload.banks.size
    }

    /**
     * Adds an exported graph to the selected workflow's own records: what they already hold is discarded, what differs or is new is added
     * beside them, and nothing is replaced or removed. Refused ([MemoryCrossBankException]) when the export holds another workflow's episode.
     */
    suspend fun importJson(json: String) {
        val snapshot = MemoryPersistence.defaultJson.decodeFromString(MemorySnapshot.serializer(), json)
        drainMutex.withLock {
            val workflowId = selectedWorkflow() ?: throw IllegalStateException("No workflow's memory bank is selected")
            // An export is untrusted input: it must form a whole graph (citing at most this
            // workflow's ancestors) before anything of it is deposited, as every commit must.
            snapshot.requireConsistentGraph(MemoryIdIndex(snapshot.citedIn(lineage.ancestorsOf(workflowId).map { banks.store(it) })))
            snapshot.nodes.forEach { node ->
                val tagged = node.metadata[PRODUCED_BY_WORKFLOW]
                require(tagged == null || tagged == workflowId) {
                    "Memory ${node.id.value} is tagged with workflow $tagged but is imported into $workflowId"
                }
            }
            val own = requireSelectedOwnStore()
            depositAll(own, addedRecordsOf(listOf(snapshot), listOf(own.read())).single())
            resetLayers()
        }
        publish()
        drainSoon()
    }

    /**
     * Deposits [records] into [own] as a commit against the revision just read: a session banked since is never dropped, the commit is read
     * and tried again. The queue entries of the records are numbered after the ones the bank already has, as every queue entry's sequence is unique.
     */
    private suspend fun depositAll(own: MemoryStore, records: MemoryStoreMutation) {
        if (records == MemoryStoreMutation()) return
        while (true) {
            val revision = own.revision()
            val after = own.lastQueueSequence()
            val numbered = records.copy(queueUpserts = records.queueUpserts.map { it.copy(sequence = it.sequence + after) })
            if (own.commit(revision, numbered)) return
        }
    }

    /** Inspection-only patterns extracted from recorded, provenance-linked executor observations. */
    suspend fun discoverProceduralPatterns(): List<ProcedurePattern> {
        val workflow = selectedWorkflow() ?: return emptyList()
        val catalog = procedureCatalog ?: return emptyList()
        return ProcedureCandidateProposalService(catalog, banks).discover(workflow)
    }

    /**
     * Explicitly save a provisional candidate using host-supplied typed operation descriptors.
     * This does not validate, authorize, invoke, or promote the proposed procedure.
     */
    suspend fun proposeProceduralCandidate(
        pattern: ProcedurePattern,
        name: String,
        operationDescriptors: Map<String, ProcedureOperationDescriptor>,
    ): ProcedureReference {
        val workflow = selectedWorkflow() ?: error("No memory bank selected")
        val catalog = procedureCatalog ?: error("Procedural memory is unavailable")
        return ProcedureCandidateProposalService(catalog, banks).propose(
            workflow, pattern, name, operationDescriptors, nowEpochMillis(),
        )
    }

    /** Export only the selected workflow's procedural bank; ancestors remain in their own banks. */
    suspend fun exportProceduresJson(): String {
        val workflow = selectedWorkflow() ?: error("No memory bank selected")
        val catalog = procedureCatalog ?: error("Procedural memory is unavailable")
        return ProcedureArchives.export(workflow, catalog.own(workflow).read())
    }

    /**
     * A deliberate, validated, non-executable procedure import. It only adds: a procedure version, evidence record or receipt that is
     * already held is discarded, one that differs from the held one of the same name is added beside it; nothing held is replaced or
     * removed. (A source is addressed by the digest of its bytes, so identical bytes are not stored a second time.)
     * No cross-project re-homing.
     */
    suspend fun importProceduresJson(serialized: String) {
        drainMutex.withLock {
            val workflow = selectedWorkflow() ?: error("No memory bank selected")
            val catalog = procedureCatalog ?: error("Procedural memory is unavailable")
            val sources = (listOf(workflow) + lineage.ancestorsOf(workflow)).flatMap { bank ->
                banks.store(bank).episodeIds()
            }.toSet()
            val imported = ProcedureArchives.decode(serialized, workflow, sources)
            val own = catalog.own(workflow)
            while (true) {
                val current = own.read()
                val additions = imported.addedWith(current)
                if (additions == ProcedureMutation()) break
                if (own.commit(current.revision, additions)) break
            }
        }
        publish()
    }

    // ---- banking and recall -----------------------------------------------------------------------

    val observer: MemorySessionObserver = object : MemorySessionObserver {
        override suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest) =
            bindSession(handle, request, reconnect = false)

        override suspend fun onSessionReconnected(handle: ManagedSessionHandle, request: AgentTaskRequest) =
            bindSession(handle, request, reconnect = true)

        private suspend fun bindSession(handle: ManagedSessionHandle, request: AgentTaskRequest, reconnect: Boolean) {
            val workflow = memoryWorkflowOf(request, handle.providerRunId.value)
            registerWorkflow(
                workflow,
                request.orchestrationContext.projectId?.value,
                request.orchestrationContext.parentWorkflowRunIds.map { it.value },
                request.orchestrationContext.repositoryId,
            )
            val id = handle.taskRunId.value
            val binding = managedBinding(handle, request, workflow)
            val session = cueMutex.withLock {
                val previous = cueSessions[id]
                captureBindings[handle] = binding
                if (!reconnect) sessionStartedAt.putIfAbsent(handle, nowEpochMillis())
                if (previous != null && previous.binding == binding) return@withLock previous
                agentWorkflows[id] = workflow
                val checkpoint = if (reconnect) runCatchingCancellable {
                    settingsStore.managedAttention.load(binding.parts)
                }.getOrNull() else null
                // A normal start may retain the just-generated entry cues; replacement and
                // reconstruction never inherit another session's task-keyed gate.
                val preflight = !reconnect && previous != null && previous.binding == null &&
                    previous.request?.orchestrationContext == request.orchestrationContext
                if (!preflight) attention.restore(id, checkpoint)
                val next = if (preflight) checkNotNull(previous).also { it.binding = binding }
                    else CueSession(MemoryCueWatcher(attentionPolicy), request, binding = binding)
                cueSessions[id] = next
                next
            }
            val sessions = layerFor(workflow).sessionObserver
            if (reconnect) sessions.onSessionReconnected(handle, request) else sessions.onSessionStarted(handle, request)
            if (!reconnect) {
                // What context packing kept is what was delivered.
                val carried = (request.promptContext.stablePrefix + request.promptContext.dynamicContext).mapTo(HashSet()) { it.content }
                val delivered = cueMutex.withLock { session.supplied.also { session.supplied = emptyList() } }
                    .filter { it.first in carried }.flatMap { it.second }
                recordDeliveries(listOf(workflow), id, handle, delivered, atStart = true)
            }
            runCatchingCancellable { saveManagedAttention(id, session) }
        }

        override suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent) {
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            layerFor(binding.workflow).sessionObserver.onSessionEvent(handle, event)
            // The provider saying it rendered the whole prompt confirms what the request carried.
            if (event is AgentEvent.UsageReported && event.deliveredArtifactIds != null && event.rendersPromptContextWhole) {
                val ids = cueMutex.withLock { sessionDeliveries[handle]?.atStart?.toList().orEmpty() }
                runCatchingCancellable { settingsStore.deliveries.update(ids, uptake = MemoryUptake.Confirmed) }
            }
            // An action's exact call becomes a body in the procedure sidecar, and one use of its habit.
            if (event is AgentEvent.ActionPerformed) runCatchingCancellable { recordAction(binding.workflow, handle, event.action) }
            val session = managedCueSession(handle) ?: return
            val agentId = handle.taskRunId.value
            val text = when (event) {
                is AgentEvent.Message -> event.content
                is AgentEvent.PlanGenerated -> event.summary
                is AgentEvent.Thinking -> event.content
                // Any other event cues by what it says (EventCues): a failure, a progress line, an action.
                else -> EventCues.nativeCueTextOf(event).takeIf(String::isNotBlank)
            }
            val tokenCount = AttentionGatedRecall.approximateTokens(text, APPROXIMATE_CHARS_PER_TOKEN)
            if (tokenCount == 0) return
            cueMutex.withLock {
                if (cueSessions[agentId] !== session) return@withLock
                attention.forAgent(agentId).consumeTokens(tokenCount)
                session.dwell.consumeTokens(tokenCount)
            }
            runCatchingCancellable { saveManagedAttention(agentId, session) }
        }

        override suspend fun onSessionEvent(
            handle: ManagedSessionHandle,
            event: AgentEvent,
            reply: suspend (String) -> com.hereliesaz.geministrator.providers.ProviderActionResult,
        ) {
            onSessionEvent(handle, event)
            deliverEventClouds(handle, reply)
            val text = when (event) {
                is AgentEvent.Message -> event.content
                is AgentEvent.PlanGenerated -> event.summary
                is AgentEvent.Thinking -> event.content
                else -> EventCues.nativeCueTextOf(event).takeIf(String::isNotBlank)
            } ?: return
            if (text.isBlank() || text.startsWith(MEMORY_MESSAGE_MARKER)) return
            val session = managedCueSession(handle) ?: return
            // The agent's own message asking for the session so far to be sent to memory now.
            if (event is AgentEvent.Message && MemoryRemindMeCommand.isIn(text)) {
                layerFor(checkNotNull(session.binding).workflow).sessionObserver.onRemindMe(handle)
                drainSoon()
            }
            respondToThought(handle.taskRunId.value, text, reply, session)
            runCatchingCancellable { saveManagedAttention(handle.taskRunId.value, session) }
        }

        override suspend fun annotateUserMessage(handle: ManagedSessionHandle, text: String): String {
            if (text.isBlank()) return text
            val agentId = handle.taskRunId.value
            val session = managedCueSession(handle) ?: return text
            val tokenCount = AttentionGatedRecall.approximateTokens(text, APPROXIMATE_CHARS_PER_TOKEN)
            val gate = cueMutex.withLock {
                if (cueSessions[agentId] !== session) return text
                attention.forAgent(agentId).also { it.consumeTokens(tokenCount) }
            }
            cueMutex.withLock { session.dwell.consumeTokens(tokenCount) }
            val recalled = mutableListOf<String>()
            val memories = mutableListOf<SuppliedMemory>()
            val cloud = runCatchingCancellable {
                cueCloud(agentId, text, expected = session, boundGate = gate, recalledOut = recalled, suppliedOut = memories)
            }.getOrNull()
            runCatchingCancellable { saveManagedAttention(agentId, session) }
            if (cloud == null || managedCueSession(handle) !== session) return text
            // The cue cloud is part of what the session was given: bank it once, naming what it recalled.
            val workflow = checkNotNull(session.binding).workflow
            val layer = layerFor(workflow)
            runCatchingCancellable { layer.sessionObserver.noteIssued(cloud) }
            runCatchingCancellable {
                if (cueMutex.withLock { captureBindings[handle] } != null) layer.sessionObserver.noteRecollection(handle, cloud, recalled)
                else bankSuppliedRecall(workflow, "cue:$agentId", cloud, recalled)
            }
            recordDeliveries(listOf(workflow), agentId, handle, memories)
            return "$text\n\n$cloud"
        }

        override suspend fun onKeeperMessage(handle: ManagedSessionHandle, text: String) {
            if (text.isBlank()) return
            runCatchingCancellable { keeperMessageListener?.invoke(handle, text, nowEpochMillis()) }
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            layerFor(binding.workflow).sessionObserver.onKeeperMessage(handle, text)
            // What the keeper says is a cue to the engine too, as an event is: it may recall a macro (EventHabitCues).
            runCatchingCancellable {
                com.hereliesaz.geministrator.workflow.EventHabitCues.Shared.onKeeperMessage(
                    com.hereliesaz.geministrator.domain.WorkflowRunId(binding.workflow), text, nowEpochMillis(),
                )
            }
        }

        override suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus) {
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            layerFor(binding.workflow).sessionObserver.onSessionFinished(handle, status)
            val outcome = when (status) {
                ManagedSessionStatus.Completed -> MemoryDeliveryOutcome.Completed
                ManagedSessionStatus.Failed -> MemoryDeliveryOutcome.Failed
                else -> MemoryDeliveryOutcome.Unknown
            }
            val delivered = cueMutex.withLock { sessionDeliveries.remove(handle)?.all.orEmpty() }
            runCatchingCancellable { settingsStore.deliveries.update(delivered, outcome = outcome) }
            cueMutex.withLock {
                if (captureBindings[handle] != binding) return@withLock
                captureBindings.remove(handle)
                sessionStartedAt.remove(handle)?.let { started -> costs.record("session", nowEpochMillis() - started) }
                runCatchingCancellable {
                    settingsStore.managedAttention.remove(binding.parts)
                }
                val id = handle.taskRunId.value
                if (cueSessions[id]?.binding != binding) return@withLock
                attention.forget(id)
                cueSessions.remove(id)
                agentWorkflows.remove(id)
            }
            mutableActivity.value = mutableActivity.value.copy(banked = mutableActivity.value.banked + 1)
            publish()
            drainSoon()
        }
    }

    /**
     * Non-executing receipt hook, intentionally separate from provider-session memory.
     * Only conservative, allowlisted metadata is banked; the underlying script/output is omitted.
     * The bank itself is checked for the same receipt, so restart/reconciliation does not replay it.
     */
    val procedureTraceSink: ProcedureTraceSink = ProcedureTraceSink { trace ->
        val inserted = proceduralTraceMutex.withLock {
            registerWorkflow(trace.workflowId, trace.projectId)
            procedureCatalog?.own(trace.workflowId)?.addMissing(ProcedureMutation(tracesToAdd = listOf(trace)))
            val bank = banks.store(trace.workflowId)
            val source = "executor:${trace.taskRunId}:${trace.attempt}"
            val description = "Execution receipt ${trace.receiptKey}: ${trace.contextualSummary()}"
            val alreadyRecorded = bank.episodesBySource(source).any { episode -> episode.userPrompt == description }
            if (alreadyRecorded) {
                false
            } else {
                layerFor(trace.workflowId).queue.enqueueBank(
                    MemoryBankRequest(
                        sourceSessionId = source,
                        text = description,
                        label = "System executor receipt",
                        sourceKind = MemorySourceKind.Artifact,
                        scope = MemoryBankScope(
                            projectId = trace.projectId,
                            workflowRunId = trace.workflowId,
                            taskRunId = trace.taskRunId,
                            taskDefinitionId = trace.taskDefinitionId,
                        ),
                        bankedAtEpochMillis = trace.recordedAtEpochMillis,
                        // The receipt's own execution time: the valid-from of what it records.
                        occurredAtEpochMillis = trace.recordedAtEpochMillis,
                    ),
                    priority = MemoryQueuePriority.Normal,
                )
                true
            }
        }
        if (inserted) drainSoon()
    }

    /**
     * Read-only receipts of one workflow bank, for role-instruction proposals. Empty when the workflow has no bank; one that cannot be read is an error.
     */
    val procedureTraceReader: ProcedureTraceReader = ProcedureTraceReader { workflowId ->
        if (memoryBankKey(workflowId) == null) {
            emptyList()
        } else {
            procedureCatalog?.own(workflowId)?.read()?.traces.orEmpty()
        }
    }

    /**
     * The habits [workflowId] has formed: repeated runs of one named operation, from this workflow's
     * lineage and the other runs of its project, read-only. Empty while memory or procedural capture
     * is off. A habit is information for a model to weigh; this does not run anything.
     */
    suspend fun formedHabits(
        workflowId: String,
        habitSettings: com.hereliesaz.geministrator.memory.procedural.HabitSettings =
            com.hereliesaz.geministrator.memory.procedural.HabitSettings(),
    ): List<com.hereliesaz.geministrator.memory.procedural.FormedHabit> {
        if (memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return catalog.formedHabits(workflowId, habitSettings)
    }

    /**
     * The receipts behind the habits of [workflowId], one line each, newest first (all named operations,
     * or just [operation]). The same reach as [formedHabits], read-only. Empty while memory or
     * procedural capture is off.
     */
    suspend fun habitLog(
        workflowId: String,
        operation: String? = null,
        limit: Int = com.hereliesaz.geministrator.memory.procedural.HabitLog.DEFAULT_LIMIT,
    ): List<com.hereliesaz.geministrator.memory.procedural.HabitLogEntry> {
        if (memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return catalog.habitEntries(workflowId, operation, limit)
    }

    /**
     * The keeper's own flag on a habit (docs/architecture/HABITS_AS_MEMORY.md, 5.4). It needs no
     * window and no clerk: it is recorded whole, as the keeper wrote it and scrubbed, as a flag
     * receipt beside the habit's others. Returns false when capture is off, the operation is not a
     * plain operation name, or the text is empty.
     */
    suspend fun flagHabit(workflowId: String, operation: String, text: String): Boolean {
        if (!operation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION)) return false
        val quote = com.hereliesaz.geministrator.control.ControlRedaction.scrub(text.trim())
        if (quote.isBlank()) return false
        val project = lineage.projectOf(workflowId) ?: return false
        procedureTraceSink.record(
            com.hereliesaz.geministrator.memory.procedural.ProcedureTrace(
                workflowId = workflowId,
                projectId = project,
                taskRunId = "keeper",
                taskDefinitionId = "keeper-flag",
                attempt = 0,
                phase = com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase.Flag,
                executorKind = "Keeper",
                outcome = com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome.Running,
                recordedAtEpochMillis = nowEpochMillis(),
                operation = operation,
                flag = com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag(
                    source = com.hereliesaz.geministrator.memory.procedural.ProcedureFlagSource.Keeper,
                    author = "keeper",
                    text = quote,
                ),
            ),
        )
        return true
    }

    /**
     * A written decision about a habit, by the keeper (`author` "keeper") or by a model (its role id):
     * the habit stands, or an alternative overrides it. It answers a contrast; it never
     * edits the habit, which is a set of receipts, and hides none of its uses. Recorded whole as a Deliberation receipt,
     * scrubbed. Returns false when capture is off, the operation is not a plain operation name, or the
     * text or author is empty.
     */
    suspend fun deliberateHabit(
        workflowId: String,
        operation: String,
        outcome: com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome,
        author: String,
        text: String,
        alternative: String? = null,
        alternativeOperation: String? = null,
    ): Boolean {
        if (!operation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION)) return false
        val quote = com.hereliesaz.geministrator.control.ControlRedaction.scrub(text.trim())
        if (quote.isBlank() || author.isBlank() || author.characterCount() > 128) return false
        val isOverride = outcome == com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome.Overrides
        val instead = alternative?.let {
            com.hereliesaz.geministrator.control.ControlRedaction.scrub(it.trim())
        }?.takeIf { it.isNotBlank() }
        if (isOverride != (instead != null)) return false
        if (alternativeOperation != null &&
            (!isOverride || !alternativeOperation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION))
        ) return false
        val project = lineage.projectOf(workflowId) ?: return false
        procedureTraceSink.record(
            com.hereliesaz.geministrator.memory.procedural.ProcedureTrace(
                workflowId = workflowId,
                projectId = project,
                taskRunId = "deliberation",
                taskDefinitionId = "habit-deliberation",
                attempt = 0,
                phase = com.hereliesaz.geministrator.memory.procedural.ProcedureTracePhase.Deliberation,
                executorKind = "Deliberation",
                outcome = com.hereliesaz.geministrator.memory.procedural.ProcedureTraceOutcome.Running,
                recordedAtEpochMillis = nowEpochMillis(),
                operation = operation,
                deliberation = com.hereliesaz.geministrator.memory.procedural.ProcedureTraceDeliberation(
                    outcome = outcome,
                    author = author.trim(),
                    text = quote,
                    alternative = instead,
                    alternativeOperation = alternativeOperation,
                ),
            ),
        )
        return true
    }

    /**
     * A task someone may add to a workflow to do what a formed habit does, or a refusal. It runs
     * nothing: the result is an ordinary task, which WorkflowCompositionService.addProposedTasks adds to a workflow
     * (behind an approval task when the habit asks, HabitApproval) and which is then
     * run, or not, by the workflow engine under its own gates (see HabitInvocation).
     */
    suspend fun proposeHabitTask(
        workflowId: String,
        operation: String,
        taskId: String,
        ref: String? = null,
        inputs: Map<String, String> = emptyMap(),
    ): com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result {
        val habit = formedHabits(workflowId).firstOrNull { it.operation == operation }
            ?: return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused(
                "No habit has formed for that operation.",
            )
        if (taskId.isBlank()) {
            return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused("A task needs an id.")
        }
        return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.propose(
            habit,
            com.hereliesaz.geministrator.domain.TaskDefinitionId(taskId),
            ref,
            inputs,
        )
    }

    /**
     * The text of a "Habits" prompt block for a task that states [objective], or null. Only habits
     * already offered (three uses) whose operation the objective names appear, as
     * counts and facts. Null while memory or procedural capture is off; a bank that cannot be read is an error.
     */
    suspend fun habitOfferText(workflowId: String, objective: String): String? {
        val traces = habitTraces(workflowId)
        val now = nowEpochMillis()
        // The habits, the sequences and the offer are worked out by the native core over the receipts; a missing library is NativeCoreUnavailable.
        val offers = com.hereliesaz.geministrator.memory.procedural.habitOfferTextNatively(traces, objective, now).text
        // The keeper's approved habits, as references the agent may choose with a line of its own.
        val catalogue = MemoryRuntimeBridge.replayLedger?.readable?.let { com.hereliesaz.geministrator.memory.procedural.habitCatalogueNatively(traces, it) }
        return listOfNotNull(offers, catalogue).joinToString("\n").ifBlank { null }
    }

    /**
     * Every record behind the habits of [workflowId], folded or whole, none dropped, or none while memory or procedural capture is off.
     * The native core forms the sequences, the offer and the eligibility from these.
     */
    suspend fun habitTraces(workflowId: String): List<com.hereliesaz.geministrator.memory.procedural.ProcedureTrace> {
        if (memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return catalog.habitTraces(workflowId)
    }

    /**
     * The references (`proc:<operation>@<version>`) of the executor habits of [workflowId] the replay ledger lets a task propose now,
     * as the native core decides them ([eligibleHabitRefsNatively]). Empty when habit replay is off or its ledger cannot be read.
     */
    private suspend fun eligibleRefs(workflowId: String): Set<String> {
        val ledger = MemoryRuntimeBridge.replayLedger?.readable ?: return emptySet()
        return eligibleHabitRefsNatively(habitTraces(workflowId), ledger).toSet()
    }

    /** Each formed habit of [workflowId] as the facts its offer states, by operation ([describeHabitsNatively]). */
    suspend fun habitDescriptions(workflowId: String, nowEpochMillis: Long): Map<String, String> {
        val traces = habitTraces(workflowId)
        val habits = formHabitsNatively(traces)
        return habits.map { it.operation }.zip(describeHabitsNatively(traces, nowEpochMillis)).toMap()
    }

    /**
     * Tasks the keeper's approved executor habits propose for [objective]: the same proposals the Habits panel
     * makes by hand, empty when none is approved and verified. They are ordinary tasks; adding them to a workflow
     * puts a human-approval task in front of each.
     */
    suspend fun habitStepTasks(workflowId: String, objective: String): List<com.hereliesaz.geministrator.domain.TaskDefinition> {
        if (MemoryRuntimeBridge.replayLedger == null) return emptyList()
        val refs = eligibleRefs(workflowId)
        val record = MemoryRuntimeBridge.choiceRecord?.invoke()
        return com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.plan(
            formedHabits(workflowId), formedSequences(workflowId), objective, { it.ref in refs },
            choose = { record?.choose(it, kotlin.random.Random.nextDouble()) },
        )
    }

    /**
     * What the uses of the action habit [operation] were, or null when there is no such habit nor body. A call a slotted fold made has no habit
     * of its own: its body carries the strictest gate and effect of the fold's calls, and it is sensitive when its own arguments are, or any use
     * of a call of its frame was.
     */
    private suspend fun actionHabitUse(workflow: String, operation: String): com.hereliesaz.geministrator.memory.procedural.ActionHabitUse? {
        val actions = com.hereliesaz.geministrator.memory.procedural.ActionHabits
        val habits = formedHabits(workflow)
        habits.firstOrNull { it.operation == operation }?.let {
            return com.hereliesaz.geministrator.memory.procedural.ActionHabitUse(actions.needsApproval(it), actions.onlyReads(it))
        }
        val body = actions.addressOf(operation)?.let { actionBody(workflow, it) } ?: return null
        val frame = body.frame()
        val needsApproval = body.sensitive() || habits.any { habit ->
            val address = actions.addressOf(habit.operation)
            address != null && actions.needsApproval(habit) && actionBody(workflow, address)?.frame() == frame
        }
        return com.hereliesaz.geministrator.memory.procedural.ActionHabitUse(needsApproval, onlyReads = !body.gated)
    }

    /**
     * One thing an agent did (an MCP call), kept so it can be replayed: its exact body goes to the procedure sidecar of
     * [workflow], content-addressed, and a receipt makes the call one use of the habit named by that address
     * ([com.hereliesaz.geministrator.memory.procedural.ActionHabits]). It is written to the sidecar alone: the action is banked
     * once already, as the chat's own `Action` part. A call that must not become a body (a CLI agent's own, or too large)
     * is banked and nothing more.
     */
    private suspend fun recordAction(workflow: String, handle: ManagedSessionHandle, action: com.hereliesaz.geministrator.providers.ActionRecord) {
        val project = lineage.projectOf(workflow) ?: return
        val bank = procedureCatalog?.own(workflow) ?: return
        // The native core decides whether the call may become a body and writes its canonical source; Kotlin reads that source back as the body it stores.
        val native = com.hereliesaz.geministrator.memory.procedural.actionBodyOfNatively(action) ?: return
        val body = com.hereliesaz.geministrator.memory.procedural.ActionBody.parse(native.source) ?: return
        val artifact = body.artifact(workflow) ?: return
        val trace = com.hereliesaz.geministrator.memory.procedural.ActionHabits.receipt(
            workflowId = workflow,
            projectId = project,
            taskRunId = "action:${handle.taskRunId.value}:${action.startedAt}:${artifact.digest.takeLast(12)}",
            address = artifact.digest,
            failed = action.isError,
            atEpochMillis = action.finishedAt,
            gated = native.gated,
            sensitive = native.sensitive,
        )
        bank.addMissing(ProcedureMutation(tracesToAdd = listOf(trace), artifactsToAdd = listOf(artifact)))
    }

    /**
     * A workflow event, as a cue to the live agents of its run (the same cue read an agent's own words get, section 5 of the macro-capture
     * design): its text counts as tokens consumed, so an event-heavy run refills the dial as an agent's own text does, and what the dial lets
     * surface is kept for the session's next event, where it can be sent. Never blocks the append that told it; never fails.
     */
    internal suspend fun cueAgentsOfRun(event: com.hereliesaz.geministrator.events.WorkflowEvent) {
        val text = EventCues.nativeCueTextOf(event).takeIf(String::isNotBlank) ?: return
        val workflow = event.workflowRunId.value
        val targets = cueMutex.withLock {
            cueSessions.entries.filter { (_, session) -> session.binding?.workflow == workflow }.map { it.key to it.value }
        }
        for ((agentId, session) in targets) {
            val tokenCount = AttentionGatedRecall.approximateTokens(text, APPROXIMATE_CHARS_PER_TOKEN)
            val gate = cueMutex.withLock {
                if (cueSessions[agentId] !== session) null else attention.forAgent(agentId).also { it.consumeTokens(tokenCount) }
            } ?: continue
            cueMutex.withLock { session.dwell.consumeTokens(tokenCount) }
            val recalled = mutableListOf<String>()
            val memories = mutableListOf<SuppliedMemory>()
            val cloud = runCatchingCancellable {
                cueCloud(agentId, text, expected = session, boundGate = gate, recalledOut = recalled, suppliedOut = memories)
            }.getOrNull() ?: continue
            cueMutex.withLock {
                if (cueSessions[agentId] === session) {
                    session.eventClouds += HeldCloud(cloud, recalled.toList(), memories)
                    while (session.eventClouds.size > MAX_EVENT_CLOUDS) session.eventClouds.removeAt(0)
                }
            }
        }
    }

    /** Sends the cue clouds that events drew for [handle]'s session, banked once with the memories they recalled; one the provider cannot take now waits for its next prompt. */
    private suspend fun deliverEventClouds(
        handle: ManagedSessionHandle,
        reply: suspend (String) -> com.hereliesaz.geministrator.providers.ProviderActionResult,
    ) {
        val session = managedCueSession(handle) ?: return
        val due = cueMutex.withLock { session.eventClouds.toList().also { session.eventClouds.clear() } }
        if (due.isEmpty()) return
        val layer = layerFor(checkNotNull(session.binding).workflow)
        for (held in due) {
            val cloud = held.cloud
            val recalled = held.recalled
            if (cueMutex.withLock { cueSessions[handle.taskRunId.value] !== session }) return
            runCatchingCancellable { layer.sessionObserver.noteIssued(cloud) }
            runCatchingCancellable { layer.sessionObserver.noteRecollection(handle, cloud, recalled) }
            val accepted = runCatchingCancellable { reply(cloud) }.getOrNull() is com.hereliesaz.geministrator.providers.ProviderActionResult.Accepted
            if (accepted) {
                recordDeliveries(listOfNotNull(session.binding?.workflow), handle.taskRunId.value, handle, held.memories, MemoryUptake.Confirmed)
            } else cueMutex.withLock {
                session.pending += HeldRecall(cloud, held.memories)
                while (session.pending.size > MAX_PENDING_RECALLS) session.pending.removeAt(0)
            }
        }
    }

    /** Workflow events waiting to cue agents: bounded, newest kept, read one at a time so a busy run cannot flood the memory index. */
    private val eventQueue = kotlinx.coroutines.channels.Channel<com.hereliesaz.geministrator.events.WorkflowEvent>(
        capacity = MAX_QUEUED_EVENT_CUES, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    private var eventCueJob: kotlinx.coroutines.Job? = null

    /**
     * The calls an event filled ([habitRefsFor]), by address. An event recalls far more calls than are ever proposed, so one is written to the
     * sidecar only when it is ([keepFilled]); until then the newest are held here, and an older one is made again by the next event that says it.
     */
    private val filledBodies = LinkedHashMap<String, com.hereliesaz.geministrator.memory.procedural.ActionBody>()

    private fun holdFilled(address: String, body: com.hereliesaz.geministrator.memory.procedural.ActionBody) = synchronized(filledBodies) {
        filledBodies.remove(address)
        filledBodies[address] = body
        while (filledBodies.size > MAX_FILLED_BODIES) filledBodies.remove(filledBodies.keys.first())
    }

    /** Writes the call of [operation] to [workflow]'s sidecar when it is one an event filled: it has been proposed, so it may run. */
    private suspend fun keepFilled(workflow: String, operation: String) {
        val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation) ?: return
        val body = synchronized(filledBodies) { filledBodies[address] } ?: return
        val artifact = body.artifact(workflow) ?: return
        procedureCatalog?.own(workflow)?.addMissing(ProcedureMutation(artifactsToAdd = listOf(artifact)))
    }

    /** The body at [address] for [workflowId]: one an event filled, or from its own sidecar, its ancestors' or its project's, checked against its address. */
    suspend fun actionBody(workflowId: String, address: String): com.hereliesaz.geministrator.memory.procedural.ActionBody? {
        if (memoryBankKey(workflowId) == null) return null
        synchronized(filledBodies) { filledBodies[address] }?.let { return it }
        val artifact = procedureCatalog?.habitArtifact(workflowId, address) ?: return null
        return com.hereliesaz.geministrator.memory.procedural.ActionBody.parse(artifact.source)
    }

    /**
     * The references of the action habits an event's cue recalls in the run it belongs to: the engine reading the same cues an
     * agent would (see [EventCues] and [com.hereliesaz.geministrator.workflow.EventHabitCues]). Only a habit that could be
     * proposed now is answered; what is added, and whether it asks for approval, is decided where it is added.
     */
    suspend fun eventHabitRefs(event: com.hereliesaz.geministrator.events.WorkflowEvent): List<String> =
        habitRefsFor(event.workflowRunId.value, EventCues.nativeCueTextOf(event), EventCues.fillTextOf(event))

    /**
     * The action habits of [workflow] whose cue words [text] says all of (an event's cue text, or a keeper's message); see [eventHabitRefs].
     * Then the slotted folds: calls of one frame that differ in an argument an event can fill, filled from [fillText].
     */
    suspend fun habitRefsFor(workflow: String, text: String, fillText: String = text): List<String> {
        val ledger = MemoryRuntimeBridge.replayLedger?.readable ?: return emptyList()
        if (text.isBlank()) return emptyList()
        val catalog = procedureCatalog ?: return emptyList()
        // The native core recalls the exact calls, the chains (exact and slotted) and the slotted folds; the bodies stay in the sidecar and only
        // the address is in memory, so the sidecar bodies of the action habits in reach go in and the calls an event filled come back to be held until one is proposed.
        val traces = habitTraces(workflow)
        val bodies = traces.mapNotNull { it.operation }.distinct().mapNotNull { operation ->
            val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation) ?: return@mapNotNull null
            catalog.habitArtifact(workflow, address)?.let { com.hereliesaz.geministrator.memory.procedural.ActionBody.parse(it.source) }
        }
        val found = com.hereliesaz.geministrator.memory.procedural.habitRefsRecallNatively(
            workflow, traces, bodies, ledger, text, fillText,
        )
        found.filled.forEach { body -> body.artifact(workflow)?.let { holdFilled(it.digest, body) } }
        return found.refs
    }

    /**
     * The chained tasks a sequence reference proposes for [workflowId]: the formed sequence of exactly those operations, each step an
     * eligible action habit, each approval showing its exact call. Refused otherwise, with the reason.
     */
    suspend fun habitSequenceTasks(
        workflowId: String,
        ref: String,
        idPrefix: String,
    ): com.hereliesaz.geministrator.memory.procedural.HabitInvocation.SequenceResult {
        val refused = { why: String -> com.hereliesaz.geministrator.memory.procedural.HabitInvocation.SequenceResult.Refused(why) }
        val state = MemoryRuntimeBridge.replayLedger?.readable ?: return refused(REPLAY_OFF)
        val operations = com.hereliesaz.geministrator.memory.procedural.HabitSequences.operationsOf(ref) ?: return refused("That is not a sequence reference.")
        if (operations.any { !com.hereliesaz.geministrator.memory.procedural.ActionHabits.isAction(it) }) return refused("Only a sequence of an agent's own calls is replayed this way.")
        val habits = formedHabits(workflowId)
        val refs = eligibleRefs(workflowId)
        val formed = formedSequences(workflowId).firstOrNull { it.operations == operations }
        // A chain the native recall filled from a slotted sequence: the calls have no habit of their own, so each stands for the fold of its frame.
        val slotted = if (formed == null) slottedChain(workflowId, operations, habits) else null
        val sequence = formed ?: slotted?.first ?: return refused("No sequence of those steps has formed.")
        val stands = slotted?.second.orEmpty()
        val usable = habits.filter { it.ref in refs } +
            stands.filter { com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.eligible(it, state) }
        val result = com.hereliesaz.geministrator.memory.procedural.HabitInvocation.proposeSequence(sequence, usable, idPrefix)
        if (result !is com.hereliesaz.geministrator.memory.procedural.HabitInvocation.SequenceResult.Proposed) return result
        operations.forEach { keepFilled(workflowId, it) }
        return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.SequenceResult.Proposed(
            result.tasks.mapIndexed { index, task ->
                val body = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operations[index])?.let { actionBody(workflowId, it) }
                if (body == null) task else task.copy(objective = body.describe() + ". " + task.objective)
            },
        )
    }

    /** The sequence, and the stand-in habits of its steps, a `seq:` chain of filled calls stands for: the slotted sequence with those calls' frames in that order, or null. */
    private suspend fun slottedChain(
        workflowId: String,
        operations: List<String>,
        habits: List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>,
    ): Pair<com.hereliesaz.geministrator.memory.procedural.FormedSequence, List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>>? {
        val frames = operations.map { operation ->
            val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation) ?: return null
            com.hereliesaz.geministrator.memory.procedural.SlottedActionBody.frameOf(actionBody(workflowId, address) ?: return null)
        }
        val formed = formedSlottedSequences(workflowId).firstOrNull { it.frames == frames } ?: return null
        val stands = operations.mapNotNull { operation ->
            if (habits.any { it.operation == operation }) return@mapNotNull null
            val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation) ?: return null
            slottedStandIn(workflowId, address, operation, habits) ?: return null
        }
        return com.hereliesaz.geministrator.memory.procedural.FormedSequence(operations, formed.runs, formed.cleanRuns, formed.lastSeenAtEpochMillis, offered = true) to stands
    }

    /** The exact bodies of [habits] from the sidecar, each with the habit that holds it. A habit whose body is not there is left out. */
    private suspend fun bodiesOf(
        workflow: String,
        habits: List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>,
    ): List<Pair<com.hereliesaz.geministrator.memory.procedural.FormedHabit, com.hereliesaz.geministrator.memory.procedural.ActionBody>> =
        habits.mapNotNull { habit ->
            val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(habit.operation) ?: return@mapNotNull null
            actionBody(workflow, address)?.let { habit to it }
        }

    /** The one task the approved executor habit [ref] proposes, or why not (see HabitStepReplay.planFor). */
    suspend fun habitRefTask(
        workflowId: String,
        ref: String,
        idPrefix: String,
    ): com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result {
        val state = MemoryRuntimeBridge.replayLedger?.readable
            ?: return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused(REPLAY_OFF)
        val habits = formedHabits(workflowId)
        val operation = ref.removePrefix("proc:").substringBeforeLast('@')
        val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation)
        // A call a slotted fold made (no habit of its own yet) stands for the fold: the habits of its frame, added up.
        val standingFor = if (address != null && habits.none { it.operation == operation }) slottedStandIn(workflowId, address, operation, habits) else null
        // A habit formed from receipts is eligible as the native core says; a slotted fold's stand-in has no receipts of its own, so the ledger's bounds decide it here.
        val refs = eligibleRefs(workflowId)
        val result = com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.planFor(
            habits + listOfNotNull(standingFor), ref,
            { if (it === standingFor) com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.eligible(it, state) else it.ref in refs },
            idPrefix,
        )
        if (result is com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Proposed) keepFilled(workflowId, operation)
        // An approval of an agent's own call shows the call, not the name of its address.
        val body = address?.let { actionBody(workflowId, it) }
        return if (result is com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Proposed && body != null) {
            com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Proposed(
                result.task.copy(objective = body.describe() + ". " + result.task.objective),
            )
        } else {
            result
        }
    }

    /** The habit that stands for the call at [address] as one of a slotted fold, or null when no fold of its frame has the weight. */
    private suspend fun slottedStandIn(
        workflowId: String,
        address: String,
        operation: String,
        habits: List<com.hereliesaz.geministrator.memory.procedural.FormedHabit>,
    ): com.hereliesaz.geministrator.memory.procedural.FormedHabit? {
        val body = actionBody(workflowId, address) ?: return null
        val frame = com.hereliesaz.geministrator.memory.procedural.SlottedActionBody.frameOf(body)
        val members = bodiesOf(workflowId, habits.filter { com.hereliesaz.geministrator.memory.procedural.ActionHabits.isAction(it.operation) })
            .filter { (_, other) -> com.hereliesaz.geministrator.memory.procedural.SlottedActionBody.frameOf(other) == frame }
        if (members.map { it.second.args }.distinct().size < 2) return null
        return com.hereliesaz.geministrator.memory.procedural.ActionHabits.aggregate(members.map { it.first }, operation)
    }

    /**
     * The sequences of operations [workflowId] has seen repeat in the same order across runs, from the
     * same reach as [formedHabits]. Empty while memory or procedural capture is off.
     */
    suspend fun formedSequences(
        workflowId: String,
        habitSettings: com.hereliesaz.geministrator.memory.procedural.HabitSettings =
            com.hereliesaz.geministrator.memory.procedural.HabitSettings(),
    ): List<com.hereliesaz.geministrator.memory.procedural.FormedSequence> {
        if (memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return formSequencesNatively(catalog.habitTraces(workflowId), habitSettings)
    }

    /**
     * The multi-step macros [workflowId] has seen repeat whose steps are the same calls of one frame (a tool and its argument names) whatever the arguments
     * were: the sequences [formedSequences] cannot see, since no exact call repeated. Formed by the native core from the same receipts, each action
     * habit's frame read from its body in the sidecar. Empty while memory or procedural capture is off.
     */
    internal suspend fun formedSlottedSequences(
        workflowId: String,
        habitSettings: com.hereliesaz.geministrator.memory.procedural.HabitSettings =
            com.hereliesaz.geministrator.memory.procedural.HabitSettings(),
    ): List<com.hereliesaz.geministrator.memory.procedural.FormedSlottedSequence> {
        if (memoryBankKey(workflowId) == null) return emptyList()
        val catalog = procedureCatalog ?: return emptyList()
        val traces = catalog.habitTraces(workflowId)
        val frames = traces.mapNotNull { it.operation }.distinct().mapNotNull { operation ->
            val address = com.hereliesaz.geministrator.memory.procedural.ActionHabits.addressOf(operation) ?: return@mapNotNull null
            val body = catalog.habitArtifact(workflowId, address)?.let { com.hereliesaz.geministrator.memory.procedural.ActionBody.parse(it.source) }
                ?: return@mapNotNull null
            operation to com.hereliesaz.geministrator.memory.procedural.SlottedActionBody.frameOf(body)
        }.toMap()
        return com.hereliesaz.geministrator.memory.procedural.formSlottedSequencesNatively(traces, frames, habitSettings)
    }

    val promptContextProvider: MemoryPromptContextProvider = object : MemoryPromptContextProvider {
        // Every entry runs on Default: the recall reads banks, the settings store and the index, and an ANR trace showed the
        // main thread parked here (the usage drain and withRecalledMemory call in from a Compose frame).
        override suspend fun recallFor(request: AgentTaskRequest, queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan): MemoryPromptRecall =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { recallForPrompt(request, queryPlan) }

        override suspend fun recallForNewSession(request: AgentTaskRequest,
            queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan): MemoryPromptRecall =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { recallForPrompt(request, queryPlan, newSession = true) }

        override suspend fun recallForPlanDraft(request: AgentTaskRequest,
            queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan): MemoryPromptRecall =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { recallForPrompt(request, queryPlan, newSession = true, bankSupplied = true) }

        override suspend fun directChatTags(workflowIds: List<String>, roleId: String, text: String): List<String> =
            openDirectChat(workflowIds, roleId).tags(text)

        override fun openDirectChat(workflowIds: List<String>, roleId: String): DirectChatCueSession =
            directSession(workflowIds, roleId, null, null)

        override fun resumeDirectChat(workflowIds: List<String>, roleId: String, conversationId: String,
            participantId: String): DirectChatCueSession =
            directSession(workflowIds, roleId, conversationId, participantId)

        private fun directSession(workflowIds: List<String>, roleId: String, conversationId: String?,
            participantId: String?): DirectChatCueSession {
            val attentionScope = workflowIds.distinct().take(8)
            return object : DirectChatCueSession {
                private val mutex = Mutex()
                private var localGate = AttentionGatedRecall(attentionPolicy, MemoryAttentionState(baselineLevel = attention.defaultLevel))

                private suspend fun <T> advance(block: suspend (AttentionGatedRecall) -> T): T =
                    if (conversationId != null && participantId != null) {
                        settingsStore.directAttention.advance(attentionScope, roleId, conversationId, participantId,
                            attentionPolicy, attention.defaultLevel, block)
                    } else block(localGate)

                override suspend fun tags(text: String): List<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { tagsNow(text) }

                private suspend fun tagsNow(text: String): List<String> = mutex.withLock {
                    if (text.isBlank()) return@withLock emptyList()
                    // Cues reach a model before its prompt: the heredity of the conversation's runs, no other bank.
                    val sources = heredityReach(workflowIds.distinct())
                    val bounded = text.take(12_000)
                    advance { gate ->
                    gate.setBaseline(attention.defaultLevel)
                    gate.consumeTokens(AttentionGatedRecall.approximateTokens(bounded))
                    val bankOfNode = HashMap<MemoryNodeId, String>()
                    val hits = sources.flatMap { bank ->
                        tagCandidates(bank, bounded, null, physicalOnly = true).onEach { if (it.node.id !in bankOfNode) bankOfNode[it.node.id] = bank }
                    }
                        .filter { hit ->
                            val tag = MemoryCueWatcher.hashtag(hit.node.text)
                            tag.length in 2..81 && tag.drop(1).all { it.isLetterOrDigit() || it in "-_." }
                        }
                        .groupBy { it.node.id }.values.mapNotNull { group -> group.maxByOrNull { it.score } }
                        .sortedByDescending { it.score }.take(attentionPolicy.maximumCueTags)
                    val selected = gate.selectAlongside(hits).take(MemoryAttentionGate(attentionPolicy).cuePolicy(gate.currentState()).maxTags)
                    val delivered = selected.distinctBy { MemoryCueWatcher.hashtag(it.node.text) }
                    recordDeliveries(attentionScope, null, null, delivered.map {
                        // A bank of the conversation's own runs is lineage, which originOf sees from the id.
                        SuppliedMemory(it.node.id.value, bankOfNode[it.node.id], MemoryDeliveryLevel.Tag)
                    })
                    delivered.map { MemoryCueWatcher.hashtag(it.node.text) }
                    }
                }

                override suspend fun observeReply(text: String) = mutex.withLock {
                    advance { gate -> gate.consumeTokens(AttentionGatedRecall.approximateTokens(text)) }
                }
            }
        }

        /** Validate the host-owned bank and attribution for both capture and release. */
        private fun validateCollectiveRequests(conversationId: String, requests: List<MemoryBankRequest>) {
            require(conversationId.startsWith("collective:") && conversationId.length <= 128)
            require(requests.isNotEmpty() && requests.count { it.sourceKind != MemorySourceKind.AgentNote } <= 1)
            require(requests.map { it.sourceSessionId }.distinct().size == requests.size)
            require(requests.all { request ->
                val scope = request.scope
                request.sourceSessionId.startsWith("$conversationId:turn:") &&
                    scope == MemoryBankScope(workflowRunId = conversationId, roleId = scope.roleId) &&
                    when (request.sourceKind) {
                        MemorySourceKind.UserPrompt -> scope.roleId == null && request.label == "Keeper question"
                        MemorySourceKind.Message -> scope.roleId == null && request.label == com.hereliesaz.geministrator.queen.PROGRAM_QUESTION_LABEL
                        MemorySourceKind.AgentNote -> !scope.roleId.isNullOrBlank()
                        else -> false
                    }
            })
        }

        override suspend fun stageCollectiveContributions(conversationId: String, requests: List<MemoryBankRequest>) =
            collectiveCaptureMutex.withLock {
                if (requests.isEmpty()) return@withLock
                validateCollectiveRequests(conversationId, requests)
                registerWorkflow(conversationId, null)
                val held = settingsStore.captureJournal
                for (request in requests) {
                    // Sequence 1 suppresses the implicit UserPrompt chunk; the explicit part is the
                    // original attributed utterance, not a fabricated prompt or duplicate question.
                    val envelope = MemorySessionEnvelope(
                        sourceSessionId = request.sourceSessionId,
                        workflowRunId = conversationId,
                        roleId = request.scope.roleId,
                        userPrompt = request.text,
                        parts = listOf(MemorySessionPart(request.sourceKind, request.label, request.text)),
                        closedAtEpochMillis = request.bankedAtEpochMillis,
                        occurredAtEpochMillis = request.occurredAtEpochMillis,
                        sequence = 1,
                    )
                    held.record(request.sourceSessionId, envelope)
                    check(held.get(request.sourceSessionId) == envelope) {
                        "Collective reply could not be retained in the memory capture journal."
                    }
                    liveCollectiveCaptures += request.sourceSessionId
                }
            }

        override suspend fun bankCollectiveContributions(conversationId: String, requests: List<MemoryBankRequest>) {
            if (requests.isEmpty()) return
            validateCollectiveRequests(conversationId, requests)
            try {
                collectiveCaptureMutex.withLock {
                    val held = settingsStore.captureJournal
                    val pending = held.pending()
                    try {
                        for (request in requests) {
                            // A cleared or disabled-at-capture record must never be recreated from RAM.
                            val envelope = pending[request.sourceSessionId] ?: continue
                            check(envelope.workflowRunId == conversationId)
                            registerWorkflow(conversationId, null)
                            layerFor(conversationId).queue.enqueueSession(envelope)
                            held.record(request.sourceSessionId, null)
                        }
                    } finally {
                        liveCollectiveCaptures.removeAll(requests.map { it.sourceSessionId }.toSet())
                    }
                }
            } finally {
                drainSoon()
            }
        }

        /** Host-owned direct exchanges stage returned agent text, never their synthesized prompt. */
        override suspend fun stageRunDirectReply(workflowId: String, request: MemoryBankRequest) =
            collectiveCaptureMutex.withLock {
                require(!workflowId.startsWith("collective:") && !workflowId.startsWith(ROLE_BANK_PREFIX))
                val standalone = STANDALONE_CHAT.matches(workflowId)
                if (!standalone && workflowId !in banks.known()) return@withLock
                require(request.sourceSessionId.startsWith("direct-reply:") &&
                    request.sourceKind == MemorySourceKind.AgentNote && !request.scope.roleId.isNullOrBlank() &&
                    request.scope == MemoryBankScope(workflowRunId = workflowId, roleId = request.scope.roleId))
                val text = request.text.trim()
                if (text.isBlank()) return@withLock
                if (standalone && workflowId !in banks.known()) registerWorkflow(workflowId, null)
                val envelope = MemorySessionEnvelope(
                    sourceSessionId = request.sourceSessionId,
                    workflowRunId = workflowId,
                    projectId = lineage.projectOf(workflowId),
                    roleId = request.scope.roleId,
                    userPrompt = text,
                    parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote,
                        request.label.take(512), text)),
                    closedAtEpochMillis = request.bankedAtEpochMillis,
                    occurredAtEpochMillis = request.occurredAtEpochMillis,
                    sequence = 1,
                )
                val held = settingsStore.captureJournal
                // Reserve the live identity before the journal write: a partial write failure
                // must not allow recovery to expose this response mid-exchange.
                liveCollectiveCaptures += request.sourceSessionId
                held.record(request.sourceSessionId, envelope)
                check(held.get(request.sourceSessionId) == envelope) {
                    "Direct reply could not be retained in the memory capture journal."
                }
            }

        /** Only journaled replies from this live exchange can be released into the original run. */
        override suspend fun bankRunDirectReplies(workflowId: String, sourceIds: List<String>) {
            require(sourceIds.all { it.startsWith("direct-reply:") })
            try {
                collectiveCaptureMutex.withLock {
                    val held = settingsStore.captureJournal
                    try {
                        val pending = held.pending()
                        for (key in sourceIds.distinct()) {
                            if (key !in liveCollectiveCaptures) continue
                            val envelope = pending[key] ?: continue
                            check(envelope.workflowRunId == workflowId)
                            layerFor(workflowId).queue.enqueueSession(envelope)
                            held.record(key, null)
                        }
                    } finally {
                        liveCollectiveCaptures.removeAll(sourceIds.toSet())
                    }
                }
            } finally {
                drainSoon()
            }
        }

        override suspend fun placeDirectChat(chatBank: String, projectId: String) {
            if (STANDALONE_CHAT.matches(chatBank) && chatBank in banks.known()) registerWorkflow(chatBank, projectId)
        }

        override suspend fun importCollectiveHistory(conversationId: String, requests: List<MemoryBankRequest>): Int? {
            if (requests.isEmpty()) return null
            require(conversationId.startsWith("collective:") && conversationId.length <= 128)
            require(requests.map { it.sourceSessionId }.distinct().size == requests.size)
            require(requests.all { request ->
                val scope = request.scope
                request.sourceSessionId.startsWith("$conversationId:turn:transcript:") &&
                    scope == MemoryBankScope(workflowRunId = conversationId, roleId = scope.roleId) &&
                    request.occurredAtEpochMillis == null &&
                    when (request.sourceKind) {
                        MemorySourceKind.UserPrompt -> scope.roleId == null && request.label == "Keeper question (retained transcript)"
                        MemorySourceKind.Message -> scope.roleId == null && request.label == com.hereliesaz.geministrator.queen.PROGRAM_QUESTION_LABEL + " (retained transcript)"
                        MemorySourceKind.AgentNote -> !scope.roleId.isNullOrBlank()
                        else -> false
                    }
            })
            val count = collectiveCaptureMutex.withLock {
                // The registry is add-only. Refuse mixed-era/previously banked histories rather than guess which text came first.
                if (conversationId in banks.known() ||
                    settingsStore.captureJournal.pending().values.any { it.workflowRunId == conversationId }) return@withLock null
                registerWorkflow(conversationId, null)
                if (layerFor(conversationId).queue.enqueueBankBatch(requests)) requests.size else null
            }
            if (count != null) drainSoon()
            return count
        }

        override suspend fun collectiveExpertise(workflowIds: List<String>, question: String): List<CollectiveExpertiseMatch> {
            if (question.isBlank()) return emptyList()
            val sources = banks.known().filter { it.startsWith("collective:") }
            val query = com.hereliesaz.geministrator.control.ControlRedaction.scrub(question).take(1500)
            val counts = mutableMapOf<Pair<String, String>, Int>()
            val latest = mutableMapOf<Pair<String, String>, Long>()
            for (bank in sources) {
                // Re-read the physical bank, not a lineage view: only retained local provenance
                // can contribute.
                // Keyed reads: only the matching memories and the episodes they cite, not the bank.
                val store = banks.store(bank)
                val matchingNodes = tagsNamed(bank, query)
                val matchingEpisodes = store.nodesByIds(matchingNodes).asSequence()
                    .filter { it.kind in AttentionGatedRecall.CUE_KINDS }
                    .flatMap { it.sourceEpisodeIds.asSequence() }.toSet()
                for (episode in store.episodesByIds(matchingEpisodes)) {
                    val role = episode.roleId ?: continue
                    if (episode.workflowRunId != bank ||
                        !episode.sourceSessionId.startsWith("$bank:turn:") ||
                        !role.matches(Regex("[A-Za-z0-9._:-]{1,128}"))) continue
                    val identities = episode.chunks.asSequence().filter { it.kind == MemorySourceKind.AgentNote }
                        .mapNotNull { chunk ->
                            // Labels are host-generated attribution, not text extracted by the model.
                            val prefix = listOf("Agent advisory reply (unverified); role=$role; instance=",
                                "Historical agent advisory excerpt (unverified); role=$role; instance=")
                                .firstOrNull { chunk.label.startsWith(it) } ?: return@mapNotNull null
                            chunk.label.removePrefix(prefix).substringBefore("; configured Source=")
                                .takeIf { it.matches(Regex("[a-f0-9]{64}")) }
                        }.distinct().toList()
                    val identity = identities.singleOrNull() ?: continue
                    val key = role to identity
                    counts[key] = (counts[key] ?: 0) + 1
                    latest[key] = maxOf(latest[key] ?: Long.MIN_VALUE, episode.createdAtEpochMillis)
                }
            }
            return counts.map { (key, count) -> CollectiveExpertiseMatch(key.first, key.second, count, latest[key]) }
                .sortedWith(compareByDescending<CollectiveExpertiseMatch> { it.matchedEpisodes }
                    .thenBy { it.roleId }.thenBy { it.specialistId }).take(16)
        }

        override suspend fun managedExpertise(projectId: String, runId: String, question: String): List<CollectiveExpertiseMatch> {
            if (projectId.isBlank() || runId.isBlank() || question.isBlank() ||
                runId.startsWith("collective:") || runId !in banks.known()) return emptyList()
            // Only the exact physical run/project is eligible, never its lineage.
            return expertiseIn(listOf(runId), projectId, question)
        }

        override suspend fun projectExpertise(projectId: String, exceptRunId: String, question: String): List<CollectiveExpertiseMatch> {
            if (projectId.isBlank() || question.isBlank()) return emptyList()
            val runs = banks.known().filter { it != exceptRunId && !it.startsWith("collective:") && lineage.projectOf(it) == projectId }
            return expertiseIn(runs, projectId, question)
        }

        /** Who, in the banks of [runs] of [projectId], has spoken of [question], and how often: attributed messages only, and none of what was said. */
        private suspend fun expertiseIn(runs: List<String>, projectId: String, question: String): List<CollectiveExpertiseMatch> {
            val query = com.hereliesaz.geministrator.control.ControlRedaction.scrub(question).take(160)
            val counts = mutableMapOf<Pair<String, String>, Int>()
            val latest = mutableMapOf<Pair<String, String>, Long>()
            for (runId in runs) {
                val matchingNodes = tagsNamed(runId, query)
                // Keyed reads: the matching memories, their sections, and the episodes those sections belong to (an episode with no
                // matching section yields no identity, so the others need not be read).
                val store = banks.store(runId)
                val sections = store.nodesByIds(matchingNodes).asSequence()
                    .filter { it.kind in AttentionGatedRecall.CUE_KINDS }
                    .flatMap { it.sourceSectionIds.asSequence() }.toSet()
                val matchingByEpisode = store.sectionsByIds(sections).groupBy { it.episodeId }
                for (episode in store.episodesByIds(matchingByEpisode.keys)) {
                    val role = episode.roleId ?: continue
                    if (episode.workflowRunId != runId || episode.projectId != projectId ||
                        !role.matches(Regex("[A-Za-z0-9._:-]{1,128}"))) continue
                    val chunks = episode.chunks.associateBy { it.id }
                    val identities = matchingByEpisode[episode.id].orEmpty().mapNotNull { section ->
                        // Require a section exclusively backed by the actual host-attributed messages.
                        // A tag sourced only from the question, instructions or Keeper text is not experience.
                        if (section.sourceChunkIds.isEmpty()) return@mapNotNull null
                        val ids = section.sourceChunkIds.map { id ->
                            val chunk = chunks[id] ?: return@mapNotNull null
                            if (chunk.kind != MemorySourceKind.Message || !chunk.label.startsWith("Agent message; managed specialist="))
                                return@mapNotNull null
                            chunk.label.removePrefix("Agent message; managed specialist=")
                                .takeIf { it.matches(Regex("[a-f0-9]{64}")) } ?: return@mapNotNull null
                        }.distinct()
                        ids.singleOrNull()
                    }.distinct()
                    val identity = identities.singleOrNull() ?: continue
                    val key = role to identity
                    counts[key] = (counts[key] ?: 0) + 1
                    latest[key] = maxOf(latest[key] ?: Long.MIN_VALUE, episode.createdAtEpochMillis)
                }
            }
            return counts.map { (key, count) -> CollectiveExpertiseMatch(key.first, key.second, count, latest[key]) }
                .sortedWith(compareByDescending<CollectiveExpertiseMatch> { it.matchedEpisodes }
                    .thenBy { it.roleId }.thenBy { it.specialistId }).take(16)
        }

        override suspend fun queryHints(request: AgentTaskRequest): MemoryQueryHints =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatchingCancellable { queryHintsFor(request) }.getOrDefault(MemoryQueryHints())
            }

        override suspend fun feedbackTerms(
            request: AgentTaskRequest,
            queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
        ): Map<String, Int> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatchingCancellable { feedbackTermsFor(request, queryPlan) }.getOrDefault(emptyMap())
        }
    }

    /**
     * One grip per planned query over the run's own banks and the rest of its heredity. Every hit is returned, however many there are, each with its best
     * score, ordered by the best place a bank gave it (which weighs relevance, weight and age together) and then by score; and the ids a
     * chronological query found. What a prompt shows of them is what it has room for ([fittingRecallRoom]).
     */
    private suspend fun gripPlan(
        request: AgentTaskRequest,
        queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
    ): Pair<List<MemoryRecallHit>, Set<String>> {
        val workflow = memoryWorkflowOf(request)
        val layer = layerFor(workflow)
        val hitsById = linkedMapOf<String, MemoryRecallHit>()
        val chronological = HashSet<String>()
        val places = HashMap<String, Int>()
        fun placed(hits: List<MemoryRecallHit>) = hits.forEachIndexed { place, hit ->
            places[hit.node.id.value] = minOf(place, places[hit.node.id.value] ?: place)
        }
        queryPlan.queries.forEach { querySpec ->
            val resolution = querySpec.resolution.toMemoryResolution()
            // Rank by association, not the producing workflow or task.
            val recall = layer.tool.grip(
                MemoryQuery(
                    text = querySpec.text,
                    resolution = resolution,
                    maxResults = MOST_RECALL_LINES,
                    expansionTerms = querySpec.expansionTerms,
                ),
            )
            placed(recall.hits)
            recall.hits.forEach { hit ->
                val current = hitsById[hit.node.id.value]
                if (current == null || hit.score > current.score) hitsById[hit.node.id.value] = hit
                if (querySpec.chronological) chronological += hit.node.id.value
            }
        }
        val own = withProvenance(
            workflow,
            hitsById.values.toList(),
        )
        // The rest of the heredity participates under the same relevance ranking.
        val readOnly = readOnlyHits(workflow) { tool ->
            queryPlan.queries.flatMap { querySpec ->
                val hits = tool.grip(MemoryQuery(querySpec.text, querySpec.resolution.toMemoryResolution(), MOST_RECALL_LINES, expansionTerms = querySpec.expansionTerms)).hits
                placed(hits)
                if (querySpec.chronological) hits.forEach { chronological += it.node.id.value }
                hits
            }
        }
        return (own + readOnly).groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedWith(
                compareBy<MemoryRecallHit> { places[it.node.id.value] ?: Int.MAX_VALUE }
                    .thenByDescending { it.score }.thenBy { it.node.id.value },
            ) to chronological
    }

    /**
     * An explicit search of every retained bank, asked for by a person or a provider host ([recallForHost]); it is not the recall
     * that runs before a prompt, which stops at heredity ([sharedRecallBanks]). [workflowId] identifies the reader for provenance.
     * Other physical sources are read-only. [maxResults] is per bank; without one, everything found comes back (up to 10,000 a bank).
     */
    suspend fun recallFor(
        workflowId: String,
        text: String,
        resolution: MemoryResolution = MemoryResolution.Context,
        maxResults: Int = Int.MAX_VALUE,
    ): List<MemoryRecallHit> {
        val query = MemoryQuery(text, resolution, maxResults)
        return withProvenance(workflowId, layerFor(workflowId).tool.grip(query).hits) + readOnlyHits(workflowId, everyBank = true) { it.grip(query).hits }
    }

    /** Tags each hit of [reader]'s lineage with its producing workflow and the lineage path from it. */
    private suspend fun withProvenance(reader: String, hits: List<MemoryRecallHit>): List<MemoryRecallHit> {
        // Only a hit that does not say which workflow made it needs its episodes, and those are read by key, not by merging the lineage.
        val unattributed = hits.filter { PRODUCED_BY_WORKFLOW !in it.node.metadata }.flatMap { it.node.sourceEpisodeIds }.distinct()
        val episodes = if (unattributed.isEmpty()) emptyMap() else lineageStore(reader).episodesByIds(unattributed).associateBy { it.id }
        return hits.map { hit ->
            val producer = hit.node.metadata[PRODUCED_BY_WORKFLOW]
                ?: hit.node.sourceEpisodeIds.firstNotNullOfOrNull { episodes[it]?.workflowRunId }
            hit.copy(
                provenance = MemoryHitProvenance(
                    producedByWorkflow = producer,
                    producedBySession = hit.node.metadata[PRODUCED_BY_SESSION],
                    projectId = producer?.let { lineage.projectOf(it) },
                    lineagePath = producer?.let { lineage.lineagePath(it, reader) },
                ),
            )
        }
    }

    /**
     * Hits from the banks of [sharedRecallBanks], read one by one and labelled: the reader's heredity beyond its lineage view,
     * or with [everyBank] (an explicit search) every retained bank beyond it.
     */
    private suspend fun readOnlyHits(reader: String, everyBank: Boolean = false,
        search: suspend (MemoryTool) -> List<MemoryRecallHit>): List<MemoryRecallHit> =
        sharedRecallBanks(reader, everyBank).flatMap { other ->
            search(readOnlyTool(other, withEmbedder = true))
                .groupBy { it.node.id }.values.map { group -> group.maxBy(MemoryRecallHit::score) }
                .sortedWith(compareByDescending<MemoryRecallHit> { it.score }.thenBy { it.node.id.value })
                .map { hit ->
                    hit.copy(
                        provenance = MemoryHitProvenance(
                            producedByWorkflow = hit.node.metadata[PRODUCED_BY_WORKFLOW] ?: other,
                            producedBySession = hit.node.metadata[PRODUCED_BY_SESSION],
                            projectId = lineage.projectOf(other),
                            lineagePath = null,
                            readOnlyFromWorkflow = other,
                        ),
                    )
                }
        }

    /** The objective's entities, actions and code symbols, with each word's memory count. */
    private suspend fun queryHintsFor(request: AgentTaskRequest): MemoryQueryHints {
        val objective = request.objective
        if (objective.isBlank()) return MemoryQueryHints()
        // The hints are the first read before a prompt, so the recaller's heredity is recorded here too.
        registerRecaller(request)
        // Never wait on loading the language data at task start; the clerks load it in the background, and until then only code is named.
        val names = textNamesNatively(objective)
        val entities = names.entities
            .filterNot { entity -> names.codeSymbols.any { it.equals(entity, ignoreCase = true) } }
            .distinctBy(String::lowercase)
            .take(MAX_HINTS)
        val actions = (names.actions + names.codeActions).distinctBy(String::lowercase).take(MAX_HINTS)
        val symbols = names.codeSymbols.take(MAX_HINTS)
        val words = (listOf(objective) + entities + actions + symbols)
            .flatMap { com.hereliesaz.geministrator.orchestration.queryWords(it) }
            .toSet()
        val frequencies = heredityFrequencies(memoryWorkflowOf(request), words)
        return MemoryQueryHints(
            entities = entities,
            actions = actions,
            codeSymbols = symbols,
            documentFrequency = frequencies.mapValues { it.value.memories },
        )
    }

    /**
     * Uncommon words from the top first-pass results that the plan did not already ask about, with
     * their memory counts. Reads only: nothing is gated, delivered or counted toward attention.
     */
    private suspend fun feedbackTermsFor(
        request: AgentTaskRequest,
        queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
    ): Map<String, Int> {
        val (ranked, _) = gripPlan(request, queryPlan)
        if (ranked.isEmpty()) return emptyMap()
        val asked = queryPlan.queries.flatMap { com.hereliesaz.geministrator.orchestration.queryWords(it.text) }.toSet()
        val terms = ranked.sortedByDescending { it.score }.take(FEEDBACK_RESULTS).flatMap { MemorySalienceFeatures.terms(it.node.text) }
            .filterNot { it in asked }.toSet()
        return heredityFrequencies(memoryWorkflowOf(request), terms).filterValues { frequency ->
            frequency.memories > 0 && frequency.memories <= maxOf(
                attentionPolicy.commonWordMinimumMemories.toFloat(), attentionPolicy.commonWordShare * frequency.total)
        }.entries.sortedBy { it.value.memories }.take(FEEDBACK_TERMS).associate { it.key to it.value.memories }
    }

    /** Count terms once per physical bank of [workflow]'s heredity, without role affinity or duplicate ancestry. */
    private suspend fun heredityFrequencies(workflow: String, words: Set<String>): Map<String, MemoryTermFrequency> {
        val counts = words.associateWith { MemoryTermFrequency(0, 0) }.toMutableMap()
        if (counts.isEmpty()) return counts
        for (bank in heredityReach(listOf(workflow))) {
            if (summaryOf(bank) == null) continue
            // The same tool recall uses for this bank, so its index is held once: termFrequency reads only the lexical half of it.
            val tool = readOnlyTool(bank, withEmbedder = true)
            for (word in words) {
                val old = counts.getValue(word)
                val frequency = tool.termFrequency(word)
                counts[word] = MemoryTermFrequency(old.memories + frequency.memories, old.total + frequency.total)
            }
        }
        return counts
    }

    /** Banks text the layer supplied where no session handle carries it, as a recollection naming [recalled]. */
    private suspend fun bankSuppliedRecall(workflow: String, source: String, text: String, recalled: List<String>) {
        if (text.isBlank()) return
        val now = nowEpochMillis()
        layerFor(workflow).queue.enqueueBank(
            MemoryBankRequest(
                sourceSessionId = "$source:$now",
                text = text,
                label = RECOLLECTION_LABEL,
                sourceKind = MemorySourceKind.Message,
                scope = MemoryBankScope(workflowRunId = workflow),
                bankedAtEpochMillis = now,
                occurredAtEpochMillis = now,
                recalled = recalled,
            ),
        )
        drainSoon()
    }

    /**
     * Records where a prompt's recaller stands (project, parents, repository) before it recalls: a session is bound only after
     * its provider starts, and recall reaches no further than the heredity on record, so the first prompt needs it too.
     */
    private suspend fun registerRecaller(request: AgentTaskRequest) {
        val context = request.orchestrationContext
        if (context.projectId == null && context.repositoryId == null && context.parentWorkflowRunIds.isEmpty()) return
        registerWorkflow(memoryWorkflowOf(request), context.projectId?.value,
            context.parentWorkflowRunIds.map { it.value }, context.repositoryId)
    }

    private suspend fun recallForPrompt(
        request: AgentTaskRequest,
        queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
        newSession: Boolean = false,
        /** No session will carry this recall (a plan draft): bank what is supplied here, once, naming what it recalled. */
        bankSupplied: Boolean = false,
    ): MemoryPromptRecall {
        val agentId = request.taskRunId.value
        registerRecaller(request)
        // A new provider launch is not the next turn of an existing session. In particular it
        // cannot consume that session's pending recalled text or novelty state under a reused task ID.
        val (session, agentAttention) = cueMutex.withLock {
            val previous = cueSessions[agentId]
            val sameScope = previous?.request?.orchestrationContext == request.orchestrationContext &&
                previous?.request?.let { memoryWorkflowOf(it) } == memoryWorkflowOf(request)
            if (newSession || (previous != null && !sameScope)) {
                attention.forget(agentId)
                agentWorkflows.remove(agentId)
                cueSessions.remove(agentId)
            }
            val session = cueSessions.getOrPut(agentId) { CueSession(MemoryCueWatcher(attentionPolicy), request) }
            session to attention.forAgent(agentId)
        }
        // The incoming task prompt is cognition the agent is about to spend; count it toward recovery.
        agentAttention.consumeTokens(
            AttentionGatedRecall.approximateTokens(request.objective + request.roleInstructions, APPROXIMATE_CHARS_PER_TOKEN),
        )
        // The query plan gates only this heavy grip; the cue cloud below is drawn from the prompt's own words.
        val planned = !queryPlan.enoughEvidence && queryPlan.queries.isNotEmpty()
        val (ranked, chronological) = if (planned) gripPlan(request, queryPlan) else emptyList<MemoryRecallHit>() to emptySet<String>()
        // Cue-first: the Attention Deficit Dial decides whether deeper resolutions may surface.
        // Attention selects from the collective ranking; provenance is descriptive only.
        // A role's own weights may reorder only the hits that tie on score, after attention has chosen them: the set is never changed.
        var noRoom = 0
        val hits = MemorySortPlanner.tieBreakByRelevance(
            agentAttention.select(ranked, room = { offered -> offered.fittingRecallRoom().also { noRoom = offered.size - it.size } }).sortedByDescending { it.score },
            request.orchestrationContext.roleId?.value?.let { role -> settingsStore.roleRelevance.forRole(role).associate { it.memoryId to it.weight } }.orEmpty(),
        )
        // Recalls the agent asked for that its provider could not take mid-session arrive now.
        val (pending, firstPrompt) = cueMutex.withLock {
            val first = !session.protocolGiven
            session.protocolGiven = true
            // Held recalls go whole, oldest first, as far as one block holds them; the rest wait for the next prompt.
            val due = session.pending.take(session.pending.map { it.body() }.countThatFit(MAX_RECALL_CHARS))
            repeat(due.size) { session.pending.removeAt(0) }
            due to first
        }
        // Hits a chronological query found read in time order, apart from the rest.
        val (timeline, relevant) = hits.partition { it.node.id.value in chronological }
        // The stored memory nodes whose text each block actually carries, in block order. Only the two hit blocks
        // name nodes; the cue cloud, habits and on-request recalls carry text no node address identifies.
        val blockAddresses = mutableListOf<Set<String>>()
        val cloudRecalled = mutableListOf<String>()
        val cloudMemories = mutableListOf<SuppliedMemory>()
        val workflow = memoryWorkflowOf(request)
        // What each block carries, by the block's text, for the delivery records.
        val carriedByBlock = mutableListOf<Pair<String, List<SuppliedMemory>>>()
        val memoriesByHit = hits.associate { it.node.id to supplied(it, deliveryLevelOfLine(it.node.kind)) }
        var cutToFit = if (hits.isEmpty()) 0 else noRoom
        val blocks = buildList {
            fun put(block: PromptContextBlock, nodes: Set<String> = emptySet()) {
                add(block)
                blockAddresses += nodes
            }
            fun hitBlock(label: String, hits: List<MemoryRecallHit>) {
                val content = relevantMemoryText(hits)
                carriedByBlock += content to hits.mapNotNull { memoriesByHit[it.node.id] }
                put(
                    PromptContextBlock(label, content),
                    hits.mapTo(linkedSetOf()) { "memory-node:${it.node.id.value}" },
                )
            }
            if (firstPrompt) put(PromptContextBlock(MEMORY_PROTOCOL_PROMPT_LABEL, MEMORY_PROTOCOL))
            // The user's prompt draws its own cue cloud, like any thought.
            runCatchingCancellable { cueCloud(agentId, request.objective, request, alongside = true,
                expected = session, boundGate = agentAttention, recalledOut = cloudRecalled, suppliedOut = cloudMemories) }.getOrNull()?.let {
                carriedByBlock += it to cloudMemories
                put(PromptContextBlock("Memory", it))
            }
            if (pending.isNotEmpty()) {
                val texts = pending.map { it.body() }
                // Only a single recall longer than the block is cut: the rest were chosen to fit.
                val content = texts.joinInShares(MAX_RECALL_CHARS)
                cutToFit += texts.count { it !in content }
                carriedByBlock += content to pending.flatMap { it.memories }
                put(PromptContextBlock(RECALLED_ON_REQUEST_LABEL, content))
            }
            // Habits already formed from earlier runs that this task names: counts and facts, offer only.
            habitsRead("The habits a task names") { habitOfferText(memoryWorkflowOf(request), request.objective) }
                ?.let { put(PromptContextBlock("Habits", it)) }
            if (relevant.isNotEmpty()) hitBlock("Relevant memory", relevant)
            if (timeline.isNotEmpty()) {
                hitBlock("Memory timeline", timeline.sortedWith(compareBy<MemoryRecallHit> { it.node.createdAtEpochMillis }.thenBy { it.node.id.value }))
            }
        }
        if (cueMutex.withLock { cueSessions[agentId] !== session }) return MemoryPromptRecall()
        runCatchingCancellable { saveManagedAttention(agentId, session) }
        if (!bankSupplied) cueMutex.withLock { session.supplied = carriedByBlock }
        if (bankSupplied && blocks.isNotEmpty()) {
            val recalled = (cloudRecalled + hits.map { it.node.id.value }).distinct().take(MAX_RECALLED_PER_PART)
            runCatchingCancellable {
                bankSuppliedRecall(memoryWorkflowOf(request), "plan-draft:$agentId", blocks.joinToString("\n\n") { it.label + "\n" + it.content }, recalled)
            }
        }
        // A plan draft has no session: supplying it is the delivery. After banking, which registers the run.
        if (bankSupplied) {
            val parents = request.orchestrationContext.parentWorkflowRunIds.map { it.value }
            recordDeliveries(listOf(workflow) + parents, agentId, null, carriedByBlock.flatMap { it.second },
                projectId = request.orchestrationContext.projectId?.value)
        }
        return MemoryPromptRecall(
            blocks = blocks,
            blockAddresses = blockAddresses,
            memoryAddresses = hits.mapTo(linkedSetOf()) { "memory-node:${it.node.id.value}" },
            leftOut = cutToFit,
            // No total: each block is bounded where it is made, and a total the size of one full block would push another out.
        )
    }

    // ---- recall triggers in the agent's own thinking -------------------------------------------

    /**
     * Reads a chunk of an agent's thinking or output. Triggers (an echoed cue, a doubled word, or a
     * #tag or "what I remember about …" the agent happens to write) recall summaries; otherwise the text's uncommon words may draw
     * an ambient cue cloud of #tags. Both go back into the session through [reply]; a provider that
     * cannot take a message mid-session gets them with its next turn's prompt.
     */
    private suspend fun respondToThought(
        agentId: String,
        text: String,
        reply: suspend (String) -> com.hereliesaz.geministrator.providers.ProviderActionResult,
        session: CueSession,
    ) {
        val gate = cueMutex.withLock {
            if (cueSessions[agentId] !== session) return
            attention.forAgent(agentId)
        }
        val workflow = checkNotNull(session.binding).workflow
        val layer = layerFor(workflow)
        val tool = layer.tool
        val triggers = cueMutex.withLock { session.watcher }.read(text)

        suspend fun deliver(message: String, recalled: List<String> = emptyList(), memories: List<SuppliedMemory> = emptyList()) {
            if (cueMutex.withLock { cueSessions[agentId] !== session }) return
            runCatchingCancellable { layer.sessionObserver.noteIssued(message) }
            // Remembering is part of the memory: what is delivered is saved with the session, naming the memories it recalled.
            if (recalled.isNotEmpty()) session.binding?.handle?.let { handle ->
                runCatchingCancellable { layer.sessionObserver.noteRecollection(handle, message, recalled) }
            }
            val accepted = runCatchingCancellable { reply(message) }.getOrNull() is com.hereliesaz.geministrator.providers.ProviderActionResult.Accepted
            if (accepted) {
                recordDeliveries(listOf(workflow), agentId, session.binding?.handle, memories, MemoryUptake.Confirmed)
            } else cueMutex.withLock {
                session.pending += HeldRecall(message, memories)
                while (session.pending.size > MAX_PENDING_RECALLS) session.pending.removeAt(0)
            }
        }

        if (triggers.isNotEmpty()) {
            triggers.take(MAX_TRIGGERS_PER_THOUGHT).forEach { trigger ->
                // Each follow raises the topic's dwell, and the injection goes one level deeper.
                val depth = cueMutex.withLock { session.dwell.hit(trigger.subject) }
                // The agent's own words took up a tag it was given.
                val followed = cueMutex.withLock {
                    session.binding?.handle?.let { sessionDeliveries[it] }?.tags?.get(MemoryCueWatcher.normalizeTag(trigger.subject))?.toList().orEmpty()
                }
                runCatchingCancellable { settingsStore.deliveries.update(followed, uptake = MemoryUptake.Followed) }
                val hits = recallSummaries(workflow, trigger, session.request, depth)
                val shown = if (trigger.deliberate) gate.fresh(hits, depth.ordinal) else gate.select(hits, depth = depth.ordinal)
                if (shown.isNotEmpty()) {
                    // Only the deepest level cuts by importance, so only it reads each memory's links.
                    val strengths = if (depth != MemoryDepth.Detail) emptyMap() else shown.associate { it.node.id to deliveredStrength(workflow, it) }
                    deliver(
                        buildString {
                            append(MEMORY_MESSAGE_MARKER).append(' ').append(MemoryCueWatcher.hashtag(trigger.subject)).append('\n')
                            shown.forEach {
                                val chars = recallChars(it.node, depth, strengths[it.node.id] ?: 0.0)
                                append("- ").append(it.sourceLabel()).append(gistOf(it.node.text, chars)).append(it.gistNotes()).append('\n')
                            }
                        }.trimEnd(),
                        shown.map { it.node.id.value },
                        shown.map { supplied(it, deliveryLevelOfDepth(depth)) },
                    )
                }
            }
            return
        }

        // Ambient cue cloud from the thought's uncommon words, paced by the dial.
        val cloudRecalled = mutableListOf<String>()
        val cloudMemories = mutableListOf<SuppliedMemory>()
        cueCloud(agentId, text, expected = session, boundGate = gate, recalledOut = cloudRecalled, suppliedOut = cloudMemories)
            ?.let { deliver(it, cloudRecalled, cloudMemories) }
    }

    /**
     * The cue cloud for [text] (an agent's thought or a user's prompt): its uncommon words seed a
     * Tag recall, the dial decides whether cues surface, and surfaced cues count as offered so the
     * agent can follow them. Null when nothing surfaces.
     */
    /** A cue is what an agent is waiting on right now: it is interactive work, ahead of the background memory work on any shared lane. */
    private suspend fun cueCloud(agentId: String, text: String, request: AgentTaskRequest? = null,
        alongside: Boolean = false, expected: CueSession? = null, boundGate: AttentionGatedRecall? = null,
        recalledOut: MutableList<String>? = null,
        suppliedOut: MutableList<SuppliedMemory>? = null): String? =
        com.hereliesaz.geministrator.scheduling.withWorkClass(com.hereliesaz.geministrator.scheduling.WorkClass.Interactive) {
            cueCloudClassified(agentId, text, request, alongside, expected, boundGate, recalledOut, suppliedOut)
        }

    private suspend fun cueCloudClassified(agentId: String, text: String, request: AgentTaskRequest? = null,
        alongside: Boolean = false, expected: CueSession? = null, boundGate: AttentionGatedRecall? = null,
        /** Receives the ids of the memories (tags) the cloud recalled, when given. */
        recalledOut: MutableList<String>? = null,
        /** Receives what the cloud puts in front of the model, tags and key phrases, when given. */
        suppliedOut: MutableList<SuppliedMemory>? = null): String? {
        val session = expected ?: cueSession(agentId, request)
        val gate = boundGate ?: attention.forAgent(agentId)
        val workflow = request?.let { memoryWorkflowOf(it) } ?: session.request?.let {
            memoryWorkflowOf(it, session.binding?.handle?.providerRunId?.value ?: agentId)
        } ?: workflowOfAgent(agentId)
        val own = tagCandidates(workflow, text, agentId)
        // Which bank each tag from outside the lineage came from, for the delivery records.
        val bankOfNode = HashMap<MemoryNodeId, String>()
        val hits = (own + sharedRecallBanks(workflow).flatMap { bank ->
            tagCandidates(bank, text, agentId, physicalOnly = true).onEach { if (it.node.id !in bankOfNode) bankOfNode[it.node.id] = bank }
        })
            .groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(attentionPolicy.maximumCueTags)
        val cues = (if (alongside) gate.selectAlongside(hits) else gate.select(hits)).take(MemoryAttentionGate(attentionPolicy).cuePolicy(gate.currentState()).maxTags)
        if (cues.isEmpty()) return null
        cueMutex.withLock {
            if (cueSessions[agentId] !== session) return null
            session.watcher.offered(cues.map { it.node.text })
            cues.forEach { session.dwell.hit(it.node.text) }
        }
        // Key phrases ride after the tags, as "- " lines like any other injection.
        val phrases = runCatchingCancellable { cuePhrases(workflow, cues, gate, agentId) }.getOrDefault(emptyList())
        recalledOut?.addAll(cues.map { it.node.id.value })
        if (suppliedOut != null) {
            val ownIds = own.mapTo(HashSet()) { it.node.id }
            cues.forEach {
                val bank = if (it.node.id in ownIds) null else bankOfNode[it.node.id]
                suppliedOut += SuppliedMemory(it.node.id.value, bank, MemoryDeliveryLevel.Tag,
                    tag = MemoryCueWatcher.normalizeTag(it.node.text))
            }
            phrases.forEach { suppliedOut += supplied(it, MemoryDeliveryLevel.Phrase) }
        }
        return cueCloudText(cues.map { it.node.text }, phrases.map { it.sourceLabel() + gistOf(it.node.text, CLOUD_PHRASE_CHARS) })
    }

    /** Shared tag lookup; external banks are read physically, not through their lineage. No passages returned. */
    private suspend fun tagCandidates(workflow: String, text: String, agentId: String?,
        physicalOnly: Boolean = false): List<MemoryRecallHit> =
        // Reads the memory's index and scores every uncommon word against it: never on the caller's thread (a phone's log showed the main thread held here).
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { tagCandidatesNow(workflow, text, agentId, physicalOnly) }

    private suspend fun tagCandidatesNow(workflow: String, text: String, agentId: String?,
        physicalOnly: Boolean = false): List<MemoryRecallHit> {
        val physical = if (physicalOnly) readOnlyRecall(workflow, withEmbedder = true) else null
        val tool = physical?.tool ?: layerFor(workflow).tool
        val tags: MemoryStore = if (physical == null) lineageStore(workflow) else banks.store(workflow)
        val words = CONTENT_WORD.findAll(text).map { it.value }
            // A word of two letters is only a cue when it is written as a name: AR, UI, CI.
            .filter { it.length > 2 || it == it.uppercase() }
            .map { it.lowercase() }.filter { it !in CLOUD_STOPWORDS && it !in SHORT_STOPWORDS }.distinct().toList()
        val cueWords = words.filterNot { isCommonWord(tool, it) }
        // The text's words and 2–3 word phrases looked up in the bank's word index, each firing the tags it names.
        val keywordHits = keywordCueHits(text, tool, tags)
        if (cueWords.isEmpty() && keywordHits.isEmpty()) return emptyList()
        // Each uncommon word seeds its own cues (a word should not be diluted by its neighbours); a long text's share a search with
        // the words beside them, so none goes unsearched. A tag reached by several searches, or by a keyword too, keeps its best score.
        val best = LinkedHashMap<MemoryNodeId, MemoryRecallHit>()
        keywordHits.forEach { hit -> best[hit.node.id] = hit }
        cueSearches(cueWords, MAX_CLOUD_SEARCHES).forEach { searched ->
            tool.grip(
                MemoryQuery(
                    text = searched,
                    resolution = MemoryResolution.Tag,
                    maxResults = attentionPolicy.maximumCueTags,
                ),
            ).hits.filter { it.node.kind in AttentionGatedRecall.CUE_KINDS }.forEach { hit ->
                if ((best[hit.node.id]?.score ?: -1f) < hit.score) best[hit.node.id] = hit
            }
        }
        return best.values.sortedByDescending { it.score }.take(attentionPolicy.maximumCueTags)
    }

    /**
     * The key phrases under the cloud's [cues], at most [MAX_CLOUD_PHRASES] (the top
     * [MAX_CLOUD_PHRASE_TAGS] tags' best), each a short gist. They are the depth ladder's phrase level, so a
     * phrase shown in the last novelty window is not shown again, here or when the agent follows the tag.
     * Read only; nothing stored changes.
     */
    private suspend fun cuePhrases(
        workflow: String,
        cues: List<MemoryRecallHit>,
        gate: AttentionGatedRecall,
        agentId: String,
    ): List<MemoryRecallHit> {
        suspend fun search(tool: MemoryTool, taskRunId: String?): List<MemoryRecallHit> =
            cues.take(MAX_CLOUD_PHRASE_TAGS).flatMap { cue ->
                tool.grip(
                    MemoryTagQuery(
                        tags = listOf(cue.node.text),
                        resolution = MemoryResolution.Phrase,
                        maxResults = MAX_CLOUD_PHRASES,
                        scope = MemoryBankScope(taskRunId = taskRunId),
                    ),
                ).hits
            }
        val hits = withProvenance(workflow, search(layerFor(workflow).tool, null)) +
            readOnlyHits(workflow) { search(it, null) }
        val best = hits
            .filter { it.node.kind == MemoryNodeKind.Phrase }
            .distinctBy { it.node.id }
            .sortedByDescending { it.score }
            .take(MAX_CLOUD_PHRASES)
        return gate.fresh(best, MemoryDepth.Phrases.ordinal)
    }

    /**
     * The tags [text] names by a word of theirs: single words pass the same stopword and common-word filter as the searched cue words; 2–3
     * word phrases are matched as-is. Scored [KEYWORD_RELEVANCE], under an exact tag-search hit.
     */
    private suspend fun keywordCueHits(text: String, tool: MemoryTool, tags: MemoryStore): List<MemoryRecallHit> {
        val asked = MemoryTagWords.asked(text) { word ->
            word.length < 3 || word in CLOUD_STOPWORDS || word in SHORT_STOPWORDS || isCommonWord(tool, word)
        }
        return tags.tagsByWords(asked)
            .filter { it.kind in AttentionGatedRecall.CUE_KINDS }
            .map { MemoryRecallHit(it, KEYWORD_RELEVANCE) }
    }

    /**
     * The tags of [bank]'s own that [question] names by a word of theirs. Recall leaves nothing out for being less alike, which is no
     * ground for saying that an agent knows a subject: the expertise directories count only what was spoken of by name. Unlike a cue
     * ([keywordCueHits]), a subject spoken of often counts, for that is what expertise is; so does a two-letter name: AR, UI, CI.
     */
    private suspend fun tagsNamed(bank: String, question: String): Set<MemoryNodeId> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val names = CONTENT_WORD.findAll(question).map { it.value }
                .filter { it.length == 2 && it == it.uppercase() }.map { it.lowercase() }.toSet()
            val asked = MemoryTagWords.asked(question) { word ->
                (word.length < 3 && word !in names) || word in CLOUD_STOPWORDS || word in SHORT_STOPWORDS
            }
            banks.store(bank).tagsByWords(asked)
                .filter { it.kind in AttentionGatedRecall.CUE_KINDS }.mapTo(HashSet()) { it.id }
        }

    /**
     * What a followed topic brings back at [depth]: a gist (summaries), key phrases, finer summaries
     * (more of them), or the memories those were made from. Read only; nothing stored changes.
     */
    private suspend fun recallSummaries(
        workflow: String,
        trigger: MemoryRecallTrigger,
        request: AgentTaskRequest?,
        depth: MemoryDepth = MemoryDepth.Gist,
    ): List<MemoryRecallHit> {
        val resolution = if (depth == MemoryDepth.Phrases) MemoryResolution.Phrase else MemoryResolution.Summary
        val limit = if (depth >= MemoryDepth.Summaries) MAX_TRIGGER_SUMMARIES + DEEPER_EXTRA_SUMMARIES else MAX_TRIGGER_SUMMARIES
        suspend fun search(tool: MemoryTool, taskRunId: String?): List<MemoryRecallHit> = when (trigger) {
            is MemoryRecallTrigger.Phrase -> tool.grip(
                MemoryQuery(
                    text = trigger.subject,
                    resolution = resolution,
                    maxResults = limit,
                    taskRunId = taskRunId,
                ),
            ).hits
            else -> tool.grip(
                MemoryTagQuery(
                    tags = listOf(trigger.subject),
                    resolution = resolution,
                    maxResults = limit,
                    scope = MemoryBankScope(taskRunId = taskRunId),
                ),
            ).hits
        }
        // Every recall depth has the same heredity reach.
        val own = withProvenance(workflow, search(layerFor(workflow).tool, null))
        val shared = readOnlyHits(workflow) { search(it, null) }
            .groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(limit)
        if (depth == MemoryDepth.Detail) {
            val detail = shared.groupBy { it.provenance?.readOnlyFromWorkflow }.flatMap { (bank, hits) ->
                if (bank == null) emptyList() else madeFrom(bank, hits, physicalOnly = true)
            }
            return (madeFrom(workflow, own) + detail).distinctBy { it.node.id }
        }
        return (own + shared).groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(limit)
    }

    /**
     * [hit]'s associative strength, from its links by key in the bank view it was recalled through (a shared bank is read, never
     * written). A read that fails counts as no links, so recall is still delivered.
     */
    private suspend fun deliveredStrength(workflow: String, hit: MemoryRecallHit): Double = runCatchingCancellable {
        val shared = hit.provenance?.readOnlyFromWorkflow
        val store: MemoryStore = if (shared != null) banks.store(shared) else lineageStore(workflow)
        associativeStrength(hit.node.id, store.edgesTouching(hit.node.id, Int.MAX_VALUE))
    }.getOrDefault(0.0)

    /** One step down, restricted to the same authorized bank view as the parent hits. */
    private suspend fun madeFrom(workflow: String, hits: List<MemoryRecallHit>,
        physicalOnly: Boolean = false): List<MemoryRecallHit> {
        // By key: the links that start at each hit, then the memories they reach. Neither the bank nor its lineage is read whole or merged.
        val store: MemoryStore = if (physicalOnly) banks.store(workflow) else lineageStore(workflow)
        return hits.filter { it.provenance?.readOnlyFromWorkflow == (if (physicalOnly) workflow else null) }
            .flatMap { hit ->
                // A memory that was rewritten from others points at them (ConsolidatedFrom); an ordinary summary points at its phrases.
                val outgoing = store.edgesTouching(hit.node.id, Int.MAX_VALUE).filter { it.from == hit.node.id }
                val chosen = outgoing.filter { it.relation == MemoryRelationKind.ConsolidatedFrom }
                    .ifEmpty { outgoing.filter { it.relation == MemoryRelationKind.Summarizes } }
                val byId = store.nodesByIds(chosen.map { it.to }).associateBy { it.id }
                chosen.mapNotNull { edge -> byId[edge.to] }
                    .map { source -> MemoryRecallHit(source, hit.score, provenance = hit.provenance) }
            }
            .distinctBy { it.node.id }
            .take(MAX_TRIGGER_SUMMARIES + DEEPER_EXTRA_SUMMARIES)
    }

    /** The frequency filter: a word in more than the policy's share (and count) of memories is common. */
    private suspend fun isCommonWord(tool: MemoryTool, word: String): Boolean {
        val frequency = tool.termFrequency(word)
        if (frequency.total == 0) return false
        val limit = maxOf(attentionPolicy.commonWordMinimumMemories.toFloat(), attentionPolicy.commonWordShare * frequency.total)
        return frequency.memories > limit
    }

    /** Makes this the app's memory and starts consolidating any backlog. */
    /** The Bisociate action on a note or goal: unlinked pairs from every bank there is, up to the reach, one plain line each. */
    suspend fun bisociate(text: String, reach: BisociationReach): List<String> =
        banks.known().flatMap { BisociateAction.pairLines(lineageStore(it), text, reach) }.distinct().take(reach.pairs)

    fun attach() {
        // What a shared report counts of recall, while this is the app's memory.
        com.hereliesaz.geministrator.share.ShareSources.recall = recallCountSource
        MemoryRuntimeBridge.observer = observer
        MemoryRuntimeBridge.values = valuePort
        MemoryRuntimeBridge.promptContextProvider = promptContextProvider
        MemoryRuntimeBridge.heredityBanks = { workflowId, projectId ->
            lineage.heredityLevelsOf(workflowId, projectId).all
        }
        MemoryRuntimeBridge.procedureTraceSink = procedureTraceSink
        MemoryRuntimeBridge.procedureTraceReader = procedureTraceReader
        MemoryRuntimeBridge.memoryAuthors = { runId, addresses ->
            // A run with no bank has no memory authors; reading would only create an empty one.
            if (runId !in banks.known()) emptyMap() else {
                val store = lineageStore(runId)
                val nodes = store.nodesByIds(addresses.map { MemoryNodeId(it.removePrefix(MEMORY_NODE_ADDRESS_PREFIX)) })
                val episodes = nodes.flatMapTo(linkedSetOf()) { it.sourceEpisodeIds }.chunked(SUMMARY_EPISODES_PER_READ)
                    .flatMap { page -> store.episodesByIds(page).map { it.copy(userPrompt = "", chunks = emptyList()) } }
                com.hereliesaz.geministrator.memoryAuthorsOf(MemorySnapshot(episodes = episodes, nodes = nodes))
            }
        }
        MemoryRuntimeBridge.bisociationCandidates = { goal, runIds, projectId ->
            val known = banks.known()
            val continued = runIds.filter { it in known }
            // These go into the planner's prompt, so they stop at heredity: the continued runs' lineages, the runs that already continue them, then the banks
            // of the project and repository. A goal that continues no run has the latter only, and without a project none.
            val inherited = runIds.ifEmpty { listOf("") }.flatMap { lineage.heredityLevelsOf(it, projectId).all }.distinct().filter { it in known && it !in continued }
            BisociateAction.plannerPairsOf(continued + inherited, goal, BisociationReachStore.device.reach) {
                if (it in continued) lineageStore(it) else banks.store(it)
            }
        }
        MemoryRuntimeBridge.habitLearningOn = { true }
        MemoryRuntimeBridge.habitFormationSettings = { settings.value.habitFormation }
        MemoryRuntimeBridge.updateHabitFormation = { formation -> settingsStore.update { it.copy(habitFormation = formation) } }
        MemoryRuntimeBridge.habitStepProposer = { objective ->
            // A run starts without its habits' steps when they cannot be read.
            habitsRead("The habits an objective names") { selectedWorkflow()?.let { habitStepTasks(it, objective) } }.orEmpty()
        }
        MemoryRuntimeBridge.actionBodyReader = { workflowId, address -> actionBody(workflowId, address) }
        MemoryRuntimeBridge.actionHabitUse = { operation -> selectedWorkflow()?.let { actionHabitUse(it, operation) } }
        MemoryRuntimeBridge.eventCueSink = { event -> habitsRead("The habits an event recalls") { eventHabitRefs(event) }.orEmpty() }
        MemoryRuntimeBridge.textCueSink = { workflowId, text -> habitsRead("The habits a message recalls") { habitRefsFor(workflowId, text) }.orEmpty() }
        MemoryRuntimeBridge.workflowEventCue = { event -> eventQueue.trySend(event) }
        if (eventCueJob?.isActive != true) {
            eventCueJob = scope.launch {
                for (event in eventQueue) runCatchingCancellable { cueAgentsOfRun(event) }
            }
        }
        MemoryRuntimeBridge.habitLaunchProposer = { workflowId, ref, idPrefix -> habitRefTask(workflowId, ref, idPrefix) }
        MemoryRuntimeBridge.habitSequenceProposer = { workflowId, ref, idPrefix -> habitSequenceTasks(workflowId, ref, idPrefix) }
        MemoryRuntimeBridge.habitRefProposer = { ref, idPrefix ->
            val workflow = selectedWorkflow()
            if (workflow == null) {
                com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused("Memory is not attached to a workflow.")
            } else {
                habitsRead("The habit an agent chose") { habitRefTask(workflow, ref, idPrefix) }
                    ?: com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused("The habits could not be read.")
            }
        }
        scope.launch { runCatchingCancellable { recoverCapturedSessions() } }
        drainSoon()
    }

    private val recallCountSource = com.hereliesaz.geministrator.share.RecallCountSource { since, until -> recallCounts(since, until) }

    fun detach() {
        if (com.hereliesaz.geministrator.share.ShareSources.recall === recallCountSource) com.hereliesaz.geministrator.share.ShareSources.recall = null
        if (MemoryRuntimeBridge.observer === observer) MemoryRuntimeBridge.reset()
    }

    private suspend fun publish() {
        loadDeliveryCounts()
        mutableKnownBanks.value = banks.known()
        // Totals come from per-bank summaries: only a bank that changed since the last publish is read again.
        mutableRawUsage.value = banks.known().mapNotNull { summaryOf(it)?.usage }.fold(MemoryRawUsage()) { total, usage ->
            MemoryRawUsage(total.characters + usage.characters, total.episodes + usage.episodes)
        }
        val selected = selectedWorkflow()
        var selectedQueue = emptyList<MemoryQueueEntry>()
        var selectedMetrics = MemorySummaryMetricsView()
        if (selected != null) {
            try {
                selectedMetrics = MemorySummaryMetricsView.of(layerFor(selected).summaryMetrics)
                selectedQueue = lineageStore(selected).unfinishedQueue()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // The selected bank (or an ancestor) cannot be read: show it empty, flag it, and publish the rest.
                markBank(selected, readable = false)
            }
        }
        mutableQueue.value = selectedQueue
        mutableSummaryMetrics.value = selectedMetrics
        mutableLineageLog.value = lineage.log()
        mutableWebRevision.value += 1
    }

    private companion object {
        /** Workflows whose layer, trigger table and linker are kept; the least recently used go (all are rebuilt on demand). */
        const val MAX_CACHED_WORKFLOWS = 64

        /** Episodes read by key per query when a bank's raw usage is counted. */
        const val SUMMARY_EPISODES_PER_READ = 200
        const val MAX_TRIGGERS_PER_THOUGHT = 3
        const val MAX_TRIGGER_SUMMARIES = 3
        /** Key phrases that ride with a cloud: from how many of its tags, how many in all, and how long each. */
        const val MAX_CLOUD_PHRASE_TAGS = 3
        const val MAX_CLOUD_PHRASES = 3
        const val CLOUD_PHRASE_CHARS = 100
        /** Finer summaries and sources: how many more may come back once the agent has lingered. */
        const val DEEPER_EXTRA_SUMMARIES = 2
        /** Recalls held for an agent's later prompts, newest kept. */
        const val MAX_PENDING_RECALLS = 64
        /** Event-drawn cue clouds held for a session's next event, where each is sent on its own. */
        const val MAX_EVENT_CLOUDS = 8
        const val MAX_QUEUED_EVENT_CUES = 32

        /** Calls events filled that are held until one is proposed. */
        const val MAX_FILLED_BODIES = 1_024
        const val REPLAY_OFF = "Habit replay is off, or its ledger cannot be read."
        /** Searches one text's cue cloud makes, however many words it has ([cueSearches]). */
        const val MAX_CLOUD_SEARCHES = 12
        /** Other banks' recall tools kept ready. */
        const val MAX_READ_ONLY_TOOLS = 64
        /** Three-letter function words, which keyword lookup (unlike the searched cue words) would otherwise keep. */
        val SHORT_STOPWORDS = setOf(
            "the", "and", "for", "but", "not", "you", "are", "was", "can", "has", "had", "its", "our", "out", "all",
            "any", "how", "who", "why", "may", "use", "get", "set", "new", "one", "two", "now", "see", "did", "let",
        )
        val CONTENT_WORD = Regex("\\p{L}[\\p{L}\\p{N}_-]+")
        val CLOUD_STOPWORDS = setOf(
            "that", "this", "with", "from", "have", "will", "would", "should", "could", "there", "their", "they", "them",
            "then", "than", "what", "when", "where", "which", "while", "about", "into", "also", "just", "only", "very",
            "some", "more", "most", "other", "such", "need", "make", "like", "want", "know", "think", "look", "here",
            "were", "been", "being", "does", "done", "each", "your", "let's", "it's", "i'll", "going",
        )

        const val MAX_HINTS = 4
        const val FEEDBACK_RESULTS = 3
        const val FEEDBACK_TERMS = 5
        const val APPROXIMATE_CHARS_PER_TOKEN = 4
    }
}

private fun QueryResolution.toMemoryResolution(): MemoryResolution = when (this) {
    QueryResolution.Category -> MemoryResolution.Category
    QueryResolution.Summary -> MemoryResolution.Summary
    QueryResolution.Phrase -> MemoryResolution.Phrase
    QueryResolution.Entity, QueryResolution.Action -> MemoryResolution.Tag
    QueryResolution.GranularEvidence -> MemoryResolution.Context
}

/**
 * Where a hit came from, as a prefix: read-only from another workflow of the project, or from an
 * ancestor through the lineage path (merge points included). Empty for the reader's own memory.
 */
internal fun MemoryRecallHit.sourceLabel(): String = timeLabel() + lineageLabel()

/** A consolidated memory's time range (exact times only through the history). */
private fun MemoryRecallHit.timeLabel(): String = MemoryTimeRange.label(node)?.let { "[$it] " }.orEmpty()

private fun MemoryRecallHit.lineageLabel(): String {
    val provenance = provenance ?: return ""
    provenance.readOnlyFromWorkflow?.let { return "[read-only from workflow $it] " }
    val path = provenance.lineagePath ?: return ""
    return if (path.size > 1) "[from workflow ${path.first()} via ${path.joinToString(" → ")}] " else ""
}

/** The entry [MemoryConsolidator.processNext] would pick next, for display. */
internal fun MemorySnapshot.nextWorkable(policy: MemoryConsolidationPolicy): MemoryQueueEntry? = workable(policy).firstOrNull()

/** Every entry that could be worked, in the order it would be: the most urgent, then the oldest. */
internal fun MemorySnapshot.workable(policy: MemoryConsolidationPolicy): List<MemoryQueueEntry> = queue.workable(policy)

/** Of these entries, those that could be worked: the most urgent, then the oldest. */
internal fun List<MemoryQueueEntry>.workable(policy: MemoryConsolidationPolicy): List<MemoryQueueEntry> = this
    .asSequence()
    .filter { it.status != MemoryQueueStatus.Complete }
    .filterNot { it.status == MemoryQueueStatus.Failed && it.attempt >= policy.maxAttempts }
    .sortedWith(compareByDescending<MemoryQueueEntry> { it.priority.ordinal }.thenBy { it.sequence })
    .toList()

/** Parked entries: failed [MemoryConsolidationPolicy.maxAttempts] times and skipped until retried. */
fun MemorySnapshot.parked(policy: MemoryConsolidationPolicy): List<MemoryQueueEntry> =
    queue.filter { it.status == MemoryQueueStatus.Failed && it.attempt >= policy.maxAttempts }

/** How many of these, from the first, fit whole in [maxChars]; at least one when there is one, so none waits for ever. */
internal fun List<String>.countThatFit(maxChars: Int, separator: String = "\n\n"): Int {
    var used = 0
    forEachIndexed { i, unit ->
        used += unit.length + if (i == 0) 0 else separator.length
        if (used > maxChars) return maxOf(i, 1)
    }
    return size
}

/**
 * Joins recall units (a hit with what diverges from it) in order, within [maxChars]. When they do not all fit whole, each is given an equal
 * share of the room, what a short one leaves goes to the others, and one longer than its share is cut at a word: none is left out.
 */
internal fun List<String>.joinInShares(maxChars: Int, separator: String = "\n\n"): String {
    if (sumOf(String::length) + separator.length * (size - 1) <= maxChars) return joinToString(separator)
    val shares = MemoryBlend.shares(map(String::length), List(size) { 1.0 }, maxChars, separator.length)
    return mapIndexedNotNull { i, unit ->
        when {
            shares[i] == 0 -> null
            unit.length <= shares[i] -> unit
            else -> unit.take(shares[i]).let { cut -> cut.substringBeforeLast(' ', cut) }
        }
    }.joinToString(separator)
}

/** The bank of a direct exchange that belongs to no run ([DirectChatMemory]). */
private val STANDALONE_CHAT = Regex("session:direct:[0-9a-f]{32}")

private const val UNREADABLE_BANK_COOLDOWN_MILLIS = 60_000L
private const val HOLD_POLL_MILLIS = 1_000L
private const val DEFAULT_SESSION_MILLIS = 120_000L
private const val DEFAULT_UPKEEP_MILLIS = 5_000L
private const val SECOND_STAGE_COUNT_CAP = 1_000
private const val DEFAULT_PACKET_MILLIS = 800L
private const val MINIMUM_UNTIL_READY_MILLIS = 1_000L
private const val OPEN_SESSION_BANKS_PROBABILITY = 0.9
private const val MINIMUM_PAUSE_MILLIS = 250L
private const val RESPONSIBILITY_UNITS_PER_PASS = 500

/** How many notes a memory-sort pass reads at once, in how many pages, and the most it keeps as its pool. */
private const val SORT_PAGE_SIZE = 25
private const val SORT_PAGES = 4
private const val SORT_POOL = 40

/** Chats read at a time when only what they were asked is wanted. */
private const val SESSIONS_PER_READ = 32

/** Of two packets, the more urgent: the higher priority, then the one queued earlier. */
internal fun mostUrgent(a: Pair<String, MemoryQueueEntry>?, b: Pair<String, MemoryQueueEntry>): Pair<String, MemoryQueueEntry> {
    if (a == null) return b
    if (b.second.priority.ordinal != a.second.priority.ordinal) return if (b.second.priority.ordinal > a.second.priority.ordinal) b else a
    return if (b.second.createdAtEpochMillis < a.second.createdAtEpochMillis) b else a
}

/**
 * [words] as at most [most] searches, in order and as even as they go: one word each while they fit, else neighbours together. Every word is
 * in exactly one.
 */
internal fun cueSearches(words: List<String>, most: Int): List<String> {
    val searches = minOf(words.size, most)
    return words.withIndex().groupBy({ it.index * searches / words.size }, { it.value }).values.map { it.joinToString(" ") }
}
