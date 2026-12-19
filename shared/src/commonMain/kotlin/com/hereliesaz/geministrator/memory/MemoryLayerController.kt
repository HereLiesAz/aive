package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.DeviceResources
import com.hereliesaz.geministrator.vector.space
import com.hereliesaz.geministrator.putIfAbsent
import kotlin.concurrent.Volatile
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.net.backoffMillis
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.spatialLayoutIterations
import com.hereliesaz.geministrator.spatialMemoryGraph
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceReader
import com.hereliesaz.geministrator.memory.procedural.ProcedureTraceSink
import com.hereliesaz.geministrator.memory.procedural.ProcedureBankCatalog
import com.hereliesaz.geministrator.memory.procedural.ProcedureMutation
import com.hereliesaz.geministrator.memory.procedural.ProcedureArchives
import com.hereliesaz.geministrator.memory.procedural.ProcedurePattern
import com.hereliesaz.geministrator.memory.procedural.ProcedureOperationDescriptor
import com.hereliesaz.geministrator.memory.procedural.ProcedureCandidateProposalService
import com.hereliesaz.geministrator.memory.procedural.ProcedureReference
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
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

/** One episode the keeper can forget: where it is held, when it was banked, and the start of what was said. */
data class MemoryEpisodeListing(
    /** The swarm whose own bank holds it. */
    val bank: String,
    val id: MemoryEpisodeId,
    val createdAtEpochMillis: Long,
    /** The first line of the prompt, at most [EPISODE_PREVIEW_CHARS] characters; empty once the raw text was purged. */
    val preview: String,
    /** The raw text was removed by the retention setting; the memories made from it stay. */
    val purged: Boolean,
)

const val EPISODE_PREVIEW_CHARS: Int = 80

/** The first non-blank line of [prompt], trimmed and cut to [EPISODE_PREVIEW_CHARS] characters. */
internal fun episodePreview(prompt: String): String =
    prompt.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(EPISODE_PREVIEW_CHARS)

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
 * of its project. Each workflow has its own complete memory layer over its lineage bank (queue,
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

    private val mutableSnapshot = MutableStateFlow(MemorySnapshot())
    /** The selected workflow's lineage bank (its own records and its ancestors'). */
    val snapshot: StateFlow<MemorySnapshot> = mutableSnapshot.asStateFlow()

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
     * Banks whose store could not be read the last time they were looked at. Consolidation, retention and the raw-usage
     * total skip them and go on with the rest; each is tried again on the next drain and leaves this set once it reads.
     */
    val unreadableBanks: StateFlow<Set<String>> = mutableUnreadableBanks.asStateFlow()

    /** What one bank held when [MemoryBanks.stamp] last read [stamp]: its raw usage, and whether any queue entry is unfinished. */
    private class BankSummary(val stamp: Pair<Long, Long>, val usage: MemoryRawUsage, val hasWork: Boolean)

    private val bankSummaries = HashMap<String, BankSummary>()
    private val summaryMutex = Mutex()

    private fun markBank(bank: String, readable: Boolean) {
        mutableUnreadableBanks.value = if (readable) mutableUnreadableBanks.value - bank else mutableUnreadableBanks.value + bank
    }

    /**
     * [bank]'s summary, re-read only when its stamp moved; null (and the bank marked unreadable) when it cannot be read.
     * An unreadable bank is never cached, so it is tried again next time.
     */
    private suspend fun summaryOf(bank: String): BankSummary? {
        try {
            val stamp = banks.stamp(bank)
            // The revision half is -1 while the bank is closed, which says nothing: it only counts as a change when
            // both sides saw the open store. Otherwise a bank would be re-read each time it was opened or closed.
            summaryMutex.withLock { bankSummaries[bank] }?.takeIf {
                it.stamp.first == stamp.first && (it.stamp.second == -1L || stamp.second == -1L || it.stamp.second == stamp.second)
            }?.let {
                markBank(bank, readable = true)
                return it
            }
            val snapshot = banks.store(bank).read()
            // Kept under the revision of what was read (the write count from before the read, so a write through the banks that lands
            // meanwhile still moves the stamp): a stamp taken while the bank was closed has no revision in it, and a summary kept under that
            // would match whatever the bank later holds, so a write made straight on its store would never be noticed.
            val summary = BankSummary(
                stamp.first to snapshot.revision,
                listOf(snapshot).rawUsage(),
                snapshot.queue.any { it.status != MemoryQueueStatus.Complete },
            )
            summaryMutex.withLock { bankSummaries[bank] = summary }
            markBank(bank, readable = true)
            return summary
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            summaryMutex.withLock { bankSummaries.remove(bank) }
            markBank(bank, readable = false)
            journal.record(bank, "Memory bank is unreadable and was skipped: ${failure.message ?: failure::class.simpleName}".take(500))
            return null
        }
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
    private val layers = HashMap<String, AgentMemoryLayer>()
    private val layersMutex = Mutex()

    private suspend fun lineageStore(workflowId: String): LineageMemoryStore =
        LineageMemoryStore(workflowId, banks.store(workflowId)) { lineage.ancestorsOf(workflowId).map { banks.store(it) } }

    private suspend fun layerFor(workflowId: String): AgentMemoryLayer {
        val store = lineageStore(workflowId)
        return layersMutex.withLock {
            layers.getOrPut(workflowId) {
                // Every commit through the layer reaches its keyword trigger table at once.
                val triggers = keywordTriggers.getOrPut(workflowId) { MemoryKeywordTriggers() }
                lineageViews[workflowId] = store
                // The consolidators work on the workflow's own bank (short-term memory); recall reads the whole lineage (docs/architecture/SLEEP.md).
                build(KeywordTriggeringStore(ShortTermView(store), triggers), settings.value, recallStore = KeywordTriggeringStore(store, triggers))
            }
        }
    }

    /** Each workflow layer's lineage view (its own bank plus its ancestors', read through), kept so its merge is reused between reads. */
    private val lineageViews = HashMap<String, LineageMemoryStore>()

    /** [workflowId]'s whole lineage as one snapshot: what recall and provenance read, not what consolidation works on. */
    private suspend fun lineageSnapshot(workflowId: String): MemorySnapshot {
        layerFor(workflowId)
        val view = layersMutex.withLock { lineageViews.getValue(workflowId) }
        return view.read()
    }

    /** Each workflow layer's cue trigger table (keyword -> tags), held ready for [cueCloud]. */
    private val keywordTriggers = HashMap<String, MemoryKeywordTriggers>()

    private suspend fun triggersFor(workflowId: String): MemoryKeywordTriggers {
        val layer = layerFor(workflowId)
        val triggers = layersMutex.withLock { keywordTriggers.getValue(workflowId) }
        triggers.ensureCurrent(lineageSnapshot(workflowId))
        return triggers
    }

    private suspend fun resetLayers() {
        layersMutex.withLock {
            layers.clear()
            lineageViews.clear()
            recollectionLinkers.clear()
            keywordTriggers.clear()
        }
        settingsStore.directAttention.clear()
        settingsStore.roleRelevance.clear()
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
        val pending: MutableList<String> = mutableListOf(),
        /** The protocol is starting context: given once, not with every prompt or cue. */
        var protocolGiven: Boolean = false,
        /** What the agent is dwelling on and how deep injections go; this session only, never stored. */
        val dwell: MemoryDwell = MemoryDwell(),
        /** Exact host-bound provider session; null before provider start. */
        var binding: ManagedAttentionBinding? = null,
    )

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
        if (!active || cueSessions[agentId] !== session) return@withLock
        settingsStore.managedAttention.save(binding.parts, nowEpochMillis(), attention.forAgent(agentId))
    }

    private suspend fun managedCueSession(handle: ManagedSessionHandle): CueSession? = cueMutex.withLock {
        cueSessions[handle.taskRunId.value]?.takeIf { it.binding?.handle == handle }
    }

    private val cueMutex = Mutex()

    /** Explicit history of a memory in [workflowId]'s lineage: what it replaced and was condensed from. */
    suspend fun history(workflowId: String, nodeId: MemoryNodeId): List<MemoryNode> = lineageStore(workflowId).read().historyOf(nodeId)

    private val cueSessions = mutableMapOf<String, CueSession>()

    private suspend fun cueSession(agentId: String, request: AgentTaskRequest? = null): CueSession = cueMutex.withLock {
        cueSessions.getOrPut(agentId) { CueSession(MemoryCueWatcher(attentionPolicy), request) }
    }

    /** Turns the dial for agents that have not started yet. */
    fun setDefaultAttentionLevel(level: Float) { attention.defaultLevel = level }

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

    private val active: Boolean get() = settings.value.enabled

    init {
        scope.launch { publish() }
    }

    private fun build(store: MemoryStore, settings: MemoryLayerSettings, recallStore: MemoryStore = store): AgentMemoryLayer =
        AgentMemoryLayer.createWithMicroAgents(store, mutableEngines.value.agents, settings.policy, recallStore = recallStore, subgraphRecall = settings.subgraphRecall, secondEmbedder = { secondEmbedder() ?: installedSecondEmbedder() }).also { layer ->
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
        if (!active) return@withLock 0
        val held = settingsStore.captureJournal
        var sent = 0
        for ((key, envelope) in held.pending()) {
            if (key in liveCollectiveCaptures) continue
            val workflow = envelope.workflowRunId ?: memoryWorkflowOf(null, envelope.taskRunId, envelope.sourceSessionId)
            val recovered = runCatchingCancellable {
                registerWorkflow(workflow, envelope.projectId)
                layerFor(workflow).queue.enqueueSession(envelope)
            }.isSuccess
            if (recovered) {
                held.record(key, null)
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

    /**
     * Everything the selected swarm's memory layer holds, for the Memory Web (docs/Memory-Web.md): its bank (own and inherited), the
     * habits and sequences its runs formed, and its procedures. Empty when no swarm's bank is selected.
     */
    suspend fun webSource(): MemoryWebSource {
        val workflow = selectedWorkflow() ?: return MemoryWebSource(MemorySnapshot())
        return webSourceForRun(workflow)
    }

    /** The other episodes of [workflow]'s bank that happened around the same time as [episodeId] (its finest time bucket); empty when none or unknown. */
    suspend fun episodesAround(workflow: String, episodeId: MemoryEpisodeId, axis: MemoryTimeAxis = MemoryTimeAxis.Ingest): Set<MemoryEpisodeId> {
        if (workflow !in banks.known()) return emptySet()
        return runCatchingCancellable { layerFor(workflow).episodesAround(episodeId, axis) }.getOrDefault(emptySet())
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
            if (workflow in meshed) continue
            val source = runCatchingCancellable { webSourceForRun(workflow) }.getOrNull() ?: continue
            val prepared = spatialMemoryGraph(MemoryWeb.graph(source))
            if (prepared.nodes.isEmpty()) continue
            val vectors = runCatchingCancellable { lineageStore(workflow).vectors }.getOrNull() ?: continue
            if (runCatchingCancellable { MycelialLayoutCache.approximate(vectors, prepared) }.getOrNull() != null) continue
            meshed += workflow
            val layout = MemoryWebLayout.layout(prepared, iterations = spatialLayoutIterations(prepared.nodes.size))
            runCatchingCancellable { MycelialLayoutCache.save(vectors, layout) }
            return true
        }
        return false
    }

    /** Read the named run's own and inherited bank without changing the Keeper's selected bank. */
    suspend fun webSourceForRun(workflow: String): MemoryWebSource {
        if (workflow !in banks.known()) return MemoryWebSource(MemorySnapshot())
        val habits = runCatchingCancellable { formedHabits(workflow) }.getOrDefault(emptyList())
        val sequences = runCatchingCancellable { formedSequences(workflow) }.getOrDefault(emptyList())
        val procedures = runCatchingCancellable { procedureCatalog?.visible(workflow).orEmpty().map { it.definition } }.getOrDefault(emptyList())
        return MemoryWebSource(lineageStore(workflow).read(), habits, sequences, procedures)
    }

    /**
     * Explicit Keeper import of external chat history. Parse all documents before mutating.
     * Imported utterances are ordinary collective experience, with their original source attribution.
     * Exact source-document retries resume by stable utterance identity; no existing memory is replaced.
     */
    suspend fun importChatArchives(documents: List<ChatArchiveDocument>): ChatArchiveImportResult {
        val episodes = ChatArchiveParser.parse(documents)
        require(episodes.isNotEmpty()) { "No supported chat messages found." }
        var added = 0
        var existing = 0
        try {
            drainMutex.withLock {
                collectiveCaptureMutex.withLock {
                    check(active) { "Enable memory before importing history." }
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
                                    sourceSessionId = message.id,
                                    workflowRunId = source,
                                    userPrompt = message.text,
                                    parts = listOf(MemorySessionPart(message.kind, message.label, message.text)),
                                    closedAtEpochMillis = now,
                                    occurredAtEpochMillis = message.occurredAt,
                                    sequence = 1,
                                )
                            })
                            added += count
                            existing += batch.size - count
                        }
                    }
                }
            }
        } finally {
            if (active) drainSoon()
        }
        publish()
        return ChatArchiveImportResult(added, existing)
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
    ): MemoryQueueEntry? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val workflow = selectedWorkflow() ?: return null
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
        return lineageSnapshot(workflow).nodes.firstOrNull { it.id.value == id }
    }

    /**
     * Mechanism extraction for a new note (docs/Bisociation.md): deterministic, bounded, off the caller's thread, and run only while memory is on,
     * consolidation is not paused and the device allows consolidation. It reads the lexicon of an installed data package; with none installed it does
     * nothing, silently. It only stores proposals for the Keeper; it never links, and it adds nothing to the note or its tags.
     */
    private fun proposeMechanismsSoon(body: String) {
        if (!active || settings.value.consolidationPaused || (DeviceResources.auto && !DeviceResources.levers.consolidate)) return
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
     * between the married lineages are marked in its bank; nothing is resolved.
     */
    suspend fun registerWorkflow(workflowId: String, projectId: String?, parents: List<String> = emptyList()) {
        val change = lineage.registerWorkflow(workflowId, projectId, parents, nowEpochMillis())
        banks.store(workflowId)
        if (change.newParents.isNotEmpty() && lineage.isMerge(workflowId)) markMergeContrasts(workflowId)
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
        return roleLessonsIn(lineageStore(bank).read())
    }

    /**
     * Every retained physical bank belongs to one collective associative memory.
     * Exclude roots and ancestors already read through a lineage view only to avoid duplicate
     * work, never because of their project, role, conversation, or registration age.
     */
    private suspend fun sharedRecallBanks(roots: List<String>): List<String> {
        val covered = roots.flatMap { lineage.ancestorsOf(it) }.toSet() + roots
        return banks.known().filterNot { it in covered }
    }

    /** Refuse writes from recall, including the graph tool's missing-pair-summary repair fallback. */
    private fun readOnlyBank(store: MemoryStore): MemoryStore = object : MemoryStore by store {
        // A shared bank is never written, not even a cache.
        override val vectors: MemoryVectorStore? get() = null
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation): Boolean =
            error("Recall cannot modify a shared bank")
        override suspend fun replace(snapshot: MemorySnapshot) {
            error("Recall cannot replace a shared bank")
        }
        override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot): Boolean =
            error("Recall cannot replace a shared bank")
    }

    private val readOnlyToolsLock = kotlinx.coroutines.sync.Mutex()
    private val readOnlyTools = LinkedHashMap<String, ReadOnlyRecall>()

    private class ReadOnlyRecall(val agents: Any?, val tool: GraphMemoryTool, val triggers: MemoryKeywordTriggers = MemoryKeywordTriggers())

    /**
     * A recall tool over another bank, kept so its recall index is built once and reused until that bank changes (the tool checks the snapshot
     * itself). Making a new tool per call rebuilt and tokenized the whole bank every time, which a phone's log showed filling a 512 MB heap.
     * At most [MAX_READ_ONLY_TOOLS] are kept, least recently used out first, since each holds an index; they are dropped when the engines change.
     */
    private suspend fun readOnlyTool(bank: String, withEmbedder: Boolean): GraphMemoryTool = readOnlyRecall(bank, withEmbedder).tool

    private suspend fun readOnlyRecall(bank: String, withEmbedder: Boolean): ReadOnlyRecall = readOnlyToolsLock.withLock {
        val agents = mutableEngines.value.agents
        val key = if (withEmbedder) "$bank\u0000e" else bank
        readOnlyTools.remove(key)?.takeIf { it.agents === agents }?.let { readOnlyTools[key] = it; return@withLock it }
        val store = readOnlyBank(banks.store(bank))
        val tool = if (withEmbedder) GraphMemoryTool(store, MemoryConsolidationQueue(store), embedder = AgentMemoryLayer.embedderFor(agents))
            else GraphMemoryTool(store, MemoryConsolidationQueue(store))
        val recall = ReadOnlyRecall(agents, tool)
        readOnlyTools[key] = recall
        while (readOnlyTools.size > MAX_READ_ONLY_TOOLS) readOnlyTools.remove(readOnlyTools.keys.first())
        recall
    }

    /** Appends: [projectId] now also includes every workflow of [incorporatesProjectId]. */
    suspend fun expandProject(projectId: String, incorporatesProjectId: String, by: String, reason: String): MemoryProjectExpansion =
        lineage.expandProject(projectId, incorporatesProjectId, by, reason, nowEpochMillis()).also { publish() }

    /** Sets [projectId]'s own raw-history retention, or (null) returns it to the global setting. */
    suspend fun setProjectRawRetention(projectId: String, retention: MemoryRawRetention?) = updateSettings { current ->
        current.copy(
            rawRetentionByProject = if (retention == null) current.rawRetentionByProject - projectId
            else current.rawRetentionByProject + (projectId to retention),
        )
    }

    private suspend fun markMergeContrasts(workflowId: String) {
        val store = layerFor(workflowId).store
        val parents = lineage.parentsOf(workflowId)
        while (true) {
            val view = store.read()
            val producers = view.nodes.associate { it.id to it.metadata[PRODUCED_BY_WORKFLOW] }
            val sides = parents.map { parent ->
                val side = (lineage.ancestorsOf(parent) + parent).toSet()
                producers.filterValues { it in side }.keys
            }
            val mutation = MemoryVariantRegister.mergeMutationFor(view, sides, nowEpochMillis())
            if (mutation.edgesToAdd.isEmpty() && mutation.nodesToAdd.isEmpty()) return
            if (store.commit(view.revision, mutation)) return
        }
    }

    // ---- settings -------------------------------------------------------------------------------

    /** Applies a settings change; the layer is rebuilt between packets, never during one. */
    suspend fun updateSettings(transform: (MemoryLayerSettings) -> MemoryLayerSettings) {
        drainMutex.withLock {
            val next = collectiveCaptureMutex.withLock { settingsStore.update(transform) }
            if (!next.enabled || !next.proceduralTraceCaptureEnabled) MemoryRuntimeBridge.replayLedger?.invalidateAll()
            mutableEngines.value = next.assembleAgents(engineProvider, nowEpochMillis)
            resetLayers()
        }
        drainSoon()
    }

    // ---- consolidation --------------------------------------------------------------------------

    /**
     * The keeper's **Consolidate now**: starts a drain of every workflow's queue unless memory is off
     * or consolidation is paused (or a drain is already working). Returns why it did or did not start.
     */
    fun consolidateNow(): ConsolidateNowState {
        val state = consolidateNowState(settings.value, activity.value)
        if (state == ConsolidateNowState.Ready) drainSoon()
        return state
    }

    fun drainSoon() {
        packetHint = true
        scope.launch {
            drain()
            // The user's raw-retention setting, if any (the default keeps everything).
            runCatchingCancellable { applyRawRetention() }
        }
    }

    /**
     * Consolidates until idle, paused or disabled, one small unit at a time and always the most urgent next, across every workflow's bank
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
        val heldFor = HashSet<String>()
        val coolingUntil = HashMap<String, Long>()
        val failures = HashMap<String, Int>()
        while (active && !settings.value.consolidationPaused && (!DeviceResources.auto || DeviceResources.levers.consolidate)) {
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
            packets += runCatchingCancellable { layerFor(workflow).store.read().workable(settings.value.policy).size }.getOrDefault(0)
        }
        val (short, long) = upkeepPendingBanks.partition { costs.estimate("upkeep:$it", DEFAULT_UPKEEP_MILLIS) <= SleepState.HEAVY_SHORT_MILLIS }
        // Memories the second stage has not vectored yet (a bounded count), and banks whose mycelial layout was never made.
        val second = secondEmbedder() ?: installedSecondEmbedder()
        var secondLeft = 0
        var noLayout = 0
        for (workflow in banks.known()) {
            val store = runCatchingCancellable { banks.store(workflow) }.getOrNull() ?: continue
            if (second != null) secondLeft += runCatchingCancellable { store.clerkNodesWithoutVectors(second.space, SECOND_STAGE_COUNT_CAP).size }.getOrDefault(0)
            val vectors = store.vectors ?: continue
            val first = runCatchingCancellable { store.firstNodeId() }.getOrNull() ?: continue
            if (runCatchingCancellable { vectors.fetch(MycelialLayoutCache.SPACE, listOf(first.value)) }.getOrNull().isNullOrEmpty()) noLayout++
        }
        return PendingSleepWork(packets, short.size, long.size, secondLeft, noLayout)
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
        return SecondModelEmbedder.open(linker.model.modelId, linker::embedTexts)?.also { openedSecond = it }
    }

    private val responsibilityLedger = settingsStore.responsibilities.also { MemoryResponsibilityDefaults.ensure(it) }
    private var lastHabitReviewNote: String? = null
    private val recollectionLinkers = HashMap<String, MemoryRecollectionLinker>()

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
                MemoryResponsibilityDefaults.MEMORY_SORT to { _: Int ->
                    // Only when the keeper switched it on and the app wired a pass; the scheduler already waits out a working swarm (Awake).
                    val sort = creatureSort
                    if (!settings.value.creaturesSortMemory || !active || sort == null) 0 else sort(settingsStore.roleRelevance, ::sortCandidates)
                },
                MemoryResponsibilityDefaults.RECOLLECTION_LINK to { budget: Int ->
                    // Only adds Recalled/AssociatedWith edges; nothing is merged, discarded or resolved.
                    var remaining = budget
                    for (workflow in banks.known()) {
                        // A waiting packet goes first: stop between banks, and carry on next pass.
                        if (remaining <= 0 || nextPacket(skip = emptySet()) != null) break
                        // One bank failing is reported and the rest carry on; the linker is kept so its cursor is incremental.
                        runCatchingCancellable {
                            val linker = recollectionLinkers.getOrPut(workflow) { MemoryRecollectionLinker(layerFor(workflow).store) }
                            remaining -= linker.refresh(nowEpochMillis(), remaining)
                        }.onFailure { f -> journal.record("responsibility:${MemoryResponsibilityDefaults.RECOLLECTION_LINK}", "Linking $workflow stopped: ${f.message ?: f::class.simpleName}".take(500)) }
                    }
                    budget - remaining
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
                    onBatch = { nodes -> MemorySemanticAssociator(store, vectors, embedder.space).link(nodes.map { it.id.value }, nowEpochMillis()) },
                )
                    .run(shouldYield = { nextPacket(skip = emptySet()) != null }, maxBatches = 1)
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
            val entries = runCatchingCancellable { layerFor(workflow).store.read().workable(settings.value.policy) }.getOrNull().orEmpty()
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
        val result = layer.consolidatePacket(startedAt)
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
        val result = layer.maintain(startedAt) { packetHint }
        // Only a pass that ran to its end says how long a whole one takes.
        if (!packetHint) costs.record("upkeep:$workflow", nowEpochMillis() - startedAt)
        result.logText()?.let { journal.record(workflow, it) }
        if (result.consolidatedSomething) {
            mutableActivity.value = mutableActivity.value.copy(last = result, lastAtEpochMillis = nowEpochMillis(), lastConsolidatedAtEpochMillis = nowEpochMillis())
        }
        publish()
        // A pair-summary pass is bounded and more may be pending, and a pass that stopped for a packet is not at its end.
        return !packetHint && result == MemoryConsolidationResult.Idle
    }

    // ---- queue ----------------------------------------------------------------------------------

    /** Gives a parked entry a fresh set of attempts. */
    suspend fun retry(queueId: MemoryQueueId) = updateQueue(queueId) {
        it.copy(status = MemoryQueueStatus.Pending, attempt = 0)
    }

    /** Stops consolidating an entry. Its episode and anything already derived stay in memory. */
    suspend fun discard(queueId: MemoryQueueId) = updateQueue(queueId) {
        it.copy(status = MemoryQueueStatus.Complete, lastError = "Discarded: ${it.lastError.orEmpty()}".take(1_000))
    }

    suspend fun retryAllParked() {
        (selectedOwnStore() ?: return).queueEntries(MemoryQueueStatus.Failed)
            .forEach { entry -> retry(entry.id) }
    }

    private suspend fun updateQueue(queueId: MemoryQueueId, change: (MemoryQueueEntry) -> MemoryQueueEntry) {
        drainMutex.withLock {
            val store = selectedOwnStore() ?: return@withLock
            while (true) {
                val snapshot = store.read()
                val entry = snapshot.queue.firstOrNull { it.id == queueId } ?: break
                if (store.commit(snapshot.revision, MemoryStoreMutation(queueUpserts = listOf(change(entry))))) break
            }
        }
        publish()
        drainSoon()
    }

    // ---- raw retention ----------------------------------------------------------------------------

    /**
     * Applies the user's raw-retention settings: per project ([MemoryLayerSettings.rawRetentionByProject])
     * or global. With the default (keep all) nothing happens. Otherwise the selected episodes' raw text
     * is purged with a tombstone — the one audited exception to add-only. Returns the purged episodes.
     */
    suspend fun applyRawRetention(): List<MemoryEpisodeId> = drainMutex.withLock {
        val current = settings.value
        // An unreadable bank is skipped (and shown in [unreadableBanks]); the rest are still purged.
        val byScope = banks.known().filter { summaryOf(it) != null }.groupBy { workflow ->
            val project = lineage.projectOf(workflow)
            if (project != null && project in current.rawRetentionByProject) "project:$project" else "global"
        }
        val purged = mutableListOf<MemoryEpisodeId>()
        byScope.forEach { (scope, workflows) ->
            val retention = if (scope == "global") current.rawRetention else current.rawRetentionByProject.getValue(scope.removePrefix("project:"))
            // Keeping everything purges nothing: skip reading the scope's banks at all.
            if (retention.mode == MemoryRawRetention.Mode.KeepAll) return@forEach
            val stores = workflows.associateWith { banks.store(it) }
            // Raw history still waiting for consolidation is never purged.
            val episodes = stores.values.flatMap { store ->
                val snapshot = store.read()
                val pending = snapshot.queue.filter { it.status != MemoryQueueStatus.Complete }.mapTo(hashSetOf()) { it.episodeId }
                snapshot.episodes.filter { it.id !in pending }
            }
            val selected = rawPurgeSelection(episodes, retention, nowEpochMillis())
            if (selected.isEmpty()) return@forEach
            stores.forEach { (workflow, store) ->
                // Compare-and-set: a session banked between the read and the write forces a re-read.
                while (true) {
                    val snapshot = store.read()
                    val mine = snapshot.episodes.map { it.id }.filter { it in selected }.toSet()
                    if (mine.isEmpty()) break
                    snapshot.episodes.filter { it.id in mine }.forEach { source ->
                        eraseDerivedProcedures(workflow, source.id, source)
                    }
                    if (store.replaceIfRevision(snapshot.revision, snapshot.purgeRaw(mine, retention, scope, nowEpochMillis()))) {
                        purged += mine
                        break
                    }
                }
            }
        }
        if (purged.isNotEmpty()) resetLayers()
        purged
    }.also { publish() }

    // ---- data -----------------------------------------------------------------------------------

    /** The selected workflow's own records (not its ancestors', which stay in their own banks). */
    suspend fun exportJson(): String =
        SettingsMemoryStore.defaultJson.encodeToString(MemorySnapshot.serializer(), requireSelectedOwnStore().read())

    // ---- the keeper's controls over everything held (Settings > Memory) ---------------------------------

    /**
     * Every episode (one banked session or note) held in any swarm's own bank, newest first, for the keeper's Forget list. A bank that
     * cannot be read is left out (and shown in [unreadableBanks]). The preview is the first line of what the keeper or agent said, cut
     * short; it is empty once the raw text was purged by the retention setting.
     */
    suspend fun episodeListing(): List<MemoryEpisodeListing> {
        val rows = mutableListOf<MemoryEpisodeListing>()
        for (bank in banks.known()) {
            val snapshot = try {
                banks.store(bank).read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                markBank(bank, readable = false)
                continue
            }
            snapshot.episodes.mapTo(rows) { episode ->
                MemoryEpisodeListing(bank, episode.id, episode.createdAtEpochMillis, episodePreview(episode.userPrompt), episode.purged != null)
            }
        }
        return rows.sortedWith(compareByDescending<MemoryEpisodeListing> { it.createdAtEpochMillis }.thenBy { it.id.value })
    }

    /**
     * How many episodes would lose their raw text if [retention] were the keeper's setting now (everything older than its age, bar what still
     * waits for consolidation), in swarms that follow the general setting. Nothing is changed.
     */
    suspend fun rawHistoryThatWouldGo(retention: MemoryRawRetention): Int {
        val current = settings.value
        var count = 0
        for (bank in banks.known()) {
            val project = lineage.projectOf(bank)
            if (project != null && project in current.rawRetentionByProject) continue
            val snapshot = try {
                banks.store(bank).read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                continue
            }
            val pending = snapshot.queue.filter { it.status != MemoryQueueStatus.Complete }.mapTo(hashSetOf()) { it.episodeId }
            count += rawPurgeSelection(snapshot.episodes.filter { it.id !in pending }, retention, nowEpochMillis()).size
        }
        return count
    }

    /** Every swarm with a memory bank, read now (unlike [knownBanks], which is as last published). */
    suspend fun heldBanks(): List<String> = banks.known()

    /** Forgets one episode of [bank]'s own records and everything derived only from it ([forgetEpisode]). */
    suspend fun forgetEpisodeFrom(bank: String, episodeId: MemoryEpisodeId) {
        selectBank(bank)
        forgetEpisode(episodeId)
    }

    /** Clears every swarm's own records, bank by bank ([clearAll]); the Memory screen's selection is put back after. */
    suspend fun clearEverything() {
        val before = selectedBank.value
        for (bank in banks.known()) {
            selectBank(bank)
            clearAll()
        }
        if (before != null) selectBank(before)
    }

    /**
     * Every swarm's own records as one JSON document ([MemoryBackupPayload]), unsealed: the keeper's plain export, and what a sealed
     * backup is made from. A bank that cannot be read is left out.
     */
    suspend fun exportEverythingJson(): String {
        val held = linkedMapOf<String, MemorySnapshot>()
        for (bank in banks.known()) {
            val snapshot = try {
                banks.store(bank).read()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                markBank(bank, readable = false)
                continue
            }
            held[bank] = snapshot
        }
        return MemoryBackupPayloadJson.encodePayload(MemoryBackupPayload(banks = held))
    }

    /**
     * Puts back the swarms' memory of an [exportEverythingJson] document, replacing what is held for each swarm named in it; other swarms'
     * memory stays. The whole document is checked first (every note must come from an episode held in the document, and carry no other swarm's
     * mark) and nothing is written if it does not hold together. Returns how many swarms' memory was put back.
     */
    suspend fun restoreEverythingJson(json: String): Int {
        val payload = MemoryBackupPayloadJson.decodePayload(json)
        require(payload.formatVersion == 1) { "Memory backup payload version ${payload.formatVersion} is not supported" }
        for ((bank, snapshot) in payload.banks) {
            requireNotNull(memoryBankKey(bank)) { "A memory bank belongs to a swarm" }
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
            for ((bank, snapshot) in payload.banks) replaceWhole(banks.store(bank), snapshot)
            resetLayers()
        }
        publish()
        drainSoon()
        return payload.banks.size
    }

    /**
     * Replaces the selected workflow's own records with an exported graph. Refused
     * ([MemoryCrossBankException]) when the export holds another workflow's episode.
     */
    suspend fun importJson(json: String) {
        val snapshot = SettingsMemoryStore.defaultJson.decodeFromString(MemorySnapshot.serializer(), json)
        drainMutex.withLock {
            val workflowId = selectedWorkflow() ?: throw IllegalStateException("No workflow's memory bank is selected")
            // An export is untrusted input: it must form a whole graph (citing at most this
            // workflow's ancestors) before it replaces anything, as every commit must.
            val ancestorParts = lineage.ancestorsOf(workflowId).map { banks.store(it).read() }
            snapshot.requireConsistentGraph(
                MemoryIdIndex(
                    MemorySnapshot(
                        episodes = ancestorParts.flatMap { it.episodes },
                        sections = ancestorParts.flatMap { it.sections },
                        nodes = ancestorParts.flatMap { it.nodes },
                        edges = ancestorParts.flatMap { it.edges },
                    ),
                ),
            )
            snapshot.nodes.forEach { node ->
                val tagged = node.metadata[PRODUCED_BY_WORKFLOW]
                require(tagged == null || tagged == workflowId) {
                    "Memory ${node.id.value} is tagged with workflow $tagged but is imported into $workflowId"
                }
            }
            // Compare-and-set, as forgetting does: a session banked since the read is never silently dropped
            // by a stale write; the revision is re-read and the (already validated) import installed again.
            replaceWhole(requireSelectedOwnStore(), snapshot)
            resetLayers()
        }
        publish()
        drainSoon()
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

    /** A deliberate, validated, non-executable procedure import. No cross-project re-homing. */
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
                if (own.replace(current.revision, imported)) break
            }
        }
        publish()
    }

    /**
     * Installs [snapshot] over all of [own], as a compare-and-set against the revision just read. A bank whose records cannot
     * be decoded has no revision to compare with, and it is exactly what Clear all and an import are for: it is replaced outright.
     */
    private suspend fun replaceWhole(own: MemoryStore, snapshot: MemorySnapshot) {
        while (true) {
            // The revision is a one-row read; a bank that cannot be decoded shows itself when the compare-and-set loads it.
            try {
                if (own.replaceIfRevision(own.revision(), snapshot)) return
            } catch (_: MemoryStoreCorruptionException) {
                own.replace(snapshot)
                return
            }
        }
    }

    /** Clears the selected workflow's own records. Ancestors' and other workflows' banks are untouched. */
    suspend fun clearAll() {
        drainMutex.withLock {
            val own = selectedOwnStore() ?: return@withLock
            val workflowId = selectedWorkflow() ?: return@withLock
            // Erase the procedure sidecar first; it must not remain after "clear all memory".
            procedureCatalog?.own(workflowId)?.let { bank ->
                while (true) {
                    val current = bank.read()
                    if (bank.clear(current.revision)) break
                }
            }
            collectiveCaptureMutex.withLock {
                // Erase staged collective replies before clearing the bank, so release cannot resurrect them.
                val held = settingsStore.captureJournal
                for ((key, envelope) in held.pending()) {
                    val owner = envelope.workflowRunId ?: memoryWorkflowOf(null, envelope.taskRunId, envelope.sourceSessionId)
                    if (owner == workflowId) {
                        if (key.startsWith("collective:") || key.startsWith("direct-reply:")) held.record(key, null)
                        else runCatchingCancellable { held.record(key, null) }
                    }
                }
                // Compare-and-set, as forgetting does, so a deposit racing the clear is not half-erased.
                replaceWhole(own, MemorySnapshot())
            }
            resetLayers()
            // Replay templates were generalised from what this memory held: they go with it.
            MemoryRuntimeBridge.replayLedger?.invalidateAll()
            responsibilityLedger.clear()
            recollectionLinkers.clear()
            MemoryResponsibilityDefaults.ensure(responsibilityLedger)
        }
        publish()
    }

    /**
     * Removes one episode and everything derived only from it. Memories that also came from other
     * episodes stay, without this episode in their provenance.
     */
    suspend fun forgetEpisode(episodeId: MemoryEpisodeId) {
        drainMutex.withLock {
            val store = selectedOwnStore() ?: return@withLock
            val workflow = selectedWorkflow() ?: return@withLock
            collectiveCaptureMutex.withLock {
                // Read, erase (suspending I/O), then commit only if nothing was deposited meanwhile.
                while (true) {
                    val contextual = store.read()
                    val sourceEpisode = contextual.episodes.firstOrNull { it.id == episodeId }
                    if (sourceEpisode != null && (workflow.startsWith("collective:") ||
                        sourceEpisode.sourceSessionId.startsWith("direct-reply:"))) {
                        settingsStore.captureJournal.record(sourceEpisode.sourceSessionId, null)
                    }
                    // Remove procedure dependencies first; a crash cannot leave a runnable orphan.
                    eraseDerivedProcedures(workflow, episodeId, sourceEpisode)
                    if (store.replaceIfRevision(contextual.revision, contextual.without(episodeId))) break
                }
            }
            resetLayers()
            // A forgotten episode may be a source of a replay template; none outlives forgetting.
            MemoryRuntimeBridge.replayLedger?.invalidateAll()
        }
        publish()
    }

    /** Both explicit forgetting and raw-retention purging erase executable-source candidates. */
    private suspend fun eraseDerivedProcedures(
        workflow: String,
        episodeId: MemoryEpisodeId,
        sourceEpisode: MemoryEpisode?,
    ) {
        val catalog = procedureCatalog ?: return
        // A descendant may store a version derived from an ancestor episode. Delete it physically.
        val descendants = (lineage.log().workflows.map { it.workflowId } + workflow).distinct()
            .filter { it == workflow || workflow in lineage.ancestorsOf(it) }
        for (owner in descendants) {
            val bank = catalog.own(owner)
            while (true) {
                val current = bank.read()
                val receiptKeys = current.traces.mapNotNull { trace ->
                    trace.receiptKey.takeIf { key ->
                        owner == workflow &&
                            sourceEpisode?.userPrompt?.startsWith("Execution receipt $key: ") == true
                    }
                }.toSet()
                if (bank.forgetEpisode(current.revision, episodeId, receiptKeys)) break
            }
        }
    }

    // ---- banking and recall -----------------------------------------------------------------------

    val observer: MemorySessionObserver = object : MemorySessionObserver {
        override suspend fun onSessionStarted(handle: ManagedSessionHandle, request: AgentTaskRequest) =
            bindSession(handle, request, reconnect = false)

        override suspend fun onSessionReconnected(handle: ManagedSessionHandle, request: AgentTaskRequest) =
            bindSession(handle, request, reconnect = true)

        private suspend fun bindSession(handle: ManagedSessionHandle, request: AgentTaskRequest, reconnect: Boolean) {
            if (!active) return
            val workflow = memoryWorkflowOf(request, handle.providerRunId.value)
            registerWorkflow(
                workflow,
                request.orchestrationContext.projectId?.value,
                request.orchestrationContext.parentWorkflowRunIds.map { it.value },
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
                    settingsStore.managedAttention.load(binding.parts, nowEpochMillis())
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
            layerFor(workflow).sessionObserver.onSessionStarted(handle, request)
            runCatchingCancellable { saveManagedAttention(id, session) }
        }

        override suspend fun onSessionEvent(handle: ManagedSessionHandle, event: AgentEvent) {
            if (!active) return
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            layerFor(binding.workflow).sessionObserver.onSessionEvent(handle, event)
            val session = managedCueSession(handle) ?: return
            val agentId = handle.taskRunId.value
            val text = when (event) {
                is AgentEvent.Message -> event.content
                is AgentEvent.PlanGenerated -> event.summary
                is AgentEvent.Thinking -> event.content
                else -> null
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
            if (!active) return
            val text = when (event) {
                is AgentEvent.Message -> event.content
                is AgentEvent.PlanGenerated -> event.summary
                is AgentEvent.Thinking -> event.content
                else -> null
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
            if (!active || text.isBlank()) return text
            val agentId = handle.taskRunId.value
            val session = managedCueSession(handle) ?: return text
            val tokenCount = AttentionGatedRecall.approximateTokens(text, APPROXIMATE_CHARS_PER_TOKEN)
            val gate = cueMutex.withLock {
                if (cueSessions[agentId] !== session) return text
                attention.forAgent(agentId).also { it.consumeTokens(tokenCount) }
            }
            cueMutex.withLock { session.dwell.consumeTokens(tokenCount) }
            val cloud = runCatchingCancellable { cueCloud(agentId, text, expected = session, boundGate = gate) }.getOrNull()
            runCatchingCancellable { saveManagedAttention(agentId, session) }
            return if (cloud != null && active && managedCueSession(handle) === session) "$text\n\n$cloud" else text
        }

        override suspend fun onKeeperMessage(handle: ManagedSessionHandle, text: String) {
            if (!active || text.isBlank()) return
            runCatchingCancellable { keeperMessageListener?.invoke(handle, text, nowEpochMillis()) }
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            layerFor(binding.workflow).sessionObserver.onKeeperMessage(handle, text)
        }

        override suspend fun onSessionFinished(handle: ManagedSessionHandle, status: ManagedSessionStatus) {
            val binding = cueMutex.withLock { captureBindings[handle] } ?: return
            if (active) layerFor(binding.workflow).sessionObserver.onSessionFinished(handle, status)
            cueMutex.withLock {
                if (captureBindings[handle] != binding) return@withLock
                captureBindings.remove(handle)
                sessionStartedAt.remove(handle)?.let { started -> costs.record("session", nowEpochMillis() - started) }
                runCatchingCancellable {
                    settingsStore.managedAttention.remove(binding.parts, nowEpochMillis())
                }
                val id = handle.taskRunId.value
                if (cueSessions[id]?.binding != binding) return@withLock
                attention.forget(id)
                cueSessions.remove(id)
                agentWorkflows.remove(id)
            }
            if (!active) return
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
        if (active && settings.value.proceduralTraceCaptureEnabled) {
            val inserted = proceduralTraceMutex.withLock {
                registerWorkflow(trace.workflowId, trace.projectId)
                procedureCatalog?.own(trace.workflowId)?.let { procedureBank ->
                    while (true) {
                        val current = procedureBank.read()
                        if (current.traces.any { it.receiptKey == trace.receiptKey }) break
                        if (procedureBank.commit(current.revision, ProcedureMutation(tracesToAdd = listOf(trace)))) break
                    }
                }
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
    }

    /**
     * Read-only receipts of one workflow bank, for role-instruction proposals. Empty while memory or
     * procedural capture is off; a bank that cannot be read reads as empty.
     */
    val procedureTraceReader: ProcedureTraceReader = ProcedureTraceReader { workflowId ->
        if (!active || !settings.value.proceduralTraceCaptureEnabled || memoryBankKey(workflowId) == null) {
            emptyList()
        } else {
            try {
                procedureCatalog?.own(workflowId)?.read()?.traces.orEmpty()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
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
        if (!active || !settings.value.proceduralTraceCaptureEnabled || memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return com.hereliesaz.geministrator.memory.procedural.HabitFormation.form(
            catalog.habitTraces(workflowId),
            habitSettings,
        )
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
        if (!active || !settings.value.proceduralTraceCaptureEnabled || memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return com.hereliesaz.geministrator.memory.procedural.HabitLog.entries(
            catalog.habitTraces(workflowId),
            operation,
            limit,
        )
    }

    /**
     * The keeper's own flag on a habit (docs/architecture/HABITS_AS_MEMORY.md, 5.4). It needs no
     * window and no clerk: it is recorded as the keeper wrote it, bounded and scrubbed, as a flag
     * receipt beside the habit's others. Returns false when capture is off, the operation is not a
     * plain operation name, or the text is empty.
     */
    suspend fun flagHabit(workflowId: String, operation: String, text: String): Boolean {
        if (!active || !settings.value.proceduralTraceCaptureEnabled) return false
        if (!operation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION)) return false
        val quote = com.hereliesaz.geministrator.control.ControlRedaction.scrub(text.trim())
            .take(com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag.MAX_TEXT)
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
     * the habit stands, or it is superseded and a new version begins. It answers a contrast; it never
     * edits the habit, which is a set of receipts. Recorded as a Deliberation receipt, bounded and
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
        if (!active || !settings.value.proceduralTraceCaptureEnabled) return false
        if (!operation.matches(com.hereliesaz.geministrator.memory.procedural.ProcedureTrace.OPERATION)) return false
        val quote = com.hereliesaz.geministrator.control.ControlRedaction.scrub(text.trim())
            .take(com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag.MAX_TEXT)
        if (quote.isBlank() || author.isBlank() || author.length > 128) return false
        val isOverride = outcome == com.hereliesaz.geministrator.memory.procedural.ProcedureDeliberationOutcome.Overrides
        val instead = alternative?.let {
            com.hereliesaz.geministrator.control.ControlRedaction.scrub(it.trim())
                .take(com.hereliesaz.geministrator.memory.procedural.ProcedureTraceFlag.MAX_TEXT)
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
     * nothing: the result is an ordinary task that a person's approval gates once it is added to a workflow
     * (WorkflowCompositionService.addProposedTasks puts an approval task in front of it) and is then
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
     * already offered (three uses) whose operation the objective names appear, at most a few, as
     * counts and facts. Null while memory or procedural capture is off, or on any read failure.
     */
    suspend fun habitOfferText(workflowId: String, objective: String): String? {
        val habits = try {
            formedHabits(workflowId)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        val now = nowEpochMillis()
        val offers = com.hereliesaz.geministrator.memory.procedural.HabitOffers.offerText(habits, formedSequences(workflowId), objective, now)
        // The keeper's approved habits, as references the agent may choose with a line of its own.
        val catalogue = MemoryRuntimeBridge.replayLedger?.state?.value
            ?.let { com.hereliesaz.geministrator.memory.procedural.HabitCatalogue.render(it, habits) }
        return listOfNotNull(offers, catalogue).joinToString("\n").ifBlank { null }
    }

    /**
     * Tasks the keeper's approved executor habits propose for [objective]: the same proposals the Habits panel
     * makes by hand, empty when none is approved and verified. They are ordinary tasks; adding them to a workflow
     * puts a human-approval task in front of each.
     */
    suspend fun habitStepTasks(workflowId: String, objective: String): List<com.hereliesaz.geministrator.domain.TaskDefinition> {
        val state = MemoryRuntimeBridge.replayLedger?.state?.value ?: return emptyList()
        return com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.plan(
            formedHabits(workflowId), formedSequences(workflowId), objective, state,
        )
    }

    /** The one task the approved executor habit [ref] proposes, or why not (see HabitStepReplay.planFor). */
    suspend fun habitRefTask(
        workflowId: String,
        ref: String,
        idPrefix: String,
    ): com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result {
        val state = MemoryRuntimeBridge.replayLedger?.state?.value
            ?: return com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused("Habit replay is off.")
        return com.hereliesaz.geministrator.memory.procedural.HabitStepReplay.planFor(formedHabits(workflowId), ref, state, idPrefix)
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
        if (!active || !settings.value.proceduralTraceCaptureEnabled || memoryBankKey(workflowId) == null) {
            return emptyList()
        }
        val catalog = procedureCatalog ?: return emptyList()
        return com.hereliesaz.geministrator.memory.procedural.HabitSequences.form(
            catalog.habitTraces(workflowId),
            habitSettings,
        )
    }

    val promptContextProvider: MemoryPromptContextProvider = object : MemoryPromptContextProvider {
        // Every entry runs on Default: the recall reads banks, the settings store and the index, and an ANR trace showed the
        // main thread parked here (the usage drain and withRecalledMemory call in from a Compose frame).
        override suspend fun recallFor(request: AgentTaskRequest, queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan): MemoryPromptRecall =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { recallForPrompt(request, queryPlan) }

        override suspend fun recallForNewSession(request: AgentTaskRequest,
            queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan): MemoryPromptRecall =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { recallForPrompt(request, queryPlan, newSession = true) }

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
                            nowEpochMillis(), attentionPolicy, attention.defaultLevel, block)
                    } else block(localGate)

                override suspend fun tags(text: String): List<String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { tagsNow(text) }

                private suspend fun tagsNow(text: String): List<String> = mutex.withLock {
                    if (!active) {
                        localGate = AttentionGatedRecall(attentionPolicy, MemoryAttentionState(baselineLevel = attention.defaultLevel))
                        return@withLock emptyList()
                    }
                    if (text.isBlank()) return@withLock emptyList()
                    val sources = banks.known()
                    val bounded = text.take(12_000)
                    advance { gate ->
                    gate.setBaseline(attention.defaultLevel)
                    gate.consumeTokens(AttentionGatedRecall.approximateTokens(bounded))
                    val hits = sources.flatMap { tagCandidates(it, bounded, null, physicalOnly = true) }
                        .filter { hit ->
                            val tag = MemoryCueWatcher.hashtag(hit.node.text)
                            tag.length in 2..81 && tag.drop(1).all { it.isLetterOrDigit() || it in "-_." } &&
                                com.hereliesaz.geministrator.control.ControlRedaction.scrub(tag) == tag
                        }
                        .groupBy { it.node.id }.values.mapNotNull { group -> group.maxByOrNull { it.score } }
                        .sortedByDescending { it.score }.take(MAX_RECALL_RESULTS)
                    if (!active) return@advance emptyList()
                    val selected = gate.selectAlongside(hits).take(MemoryAttentionGate(attentionPolicy).cuePolicy(gate.currentState()).maxTags)
                    selected.map { MemoryCueWatcher.hashtag(it.node.text) }.distinct()
                    }
                }

                override suspend fun observeReply(text: String) = mutex.withLock {
                    if (active) advance { gate -> gate.consumeTokens(AttentionGatedRecall.approximateTokens(text)) }
                }
            }
        }

        /** Validate the host-owned bank and attribution for both capture and release. */
        private fun validateCollectiveRequests(conversationId: String, requests: List<MemoryBankRequest>) {
            require(conversationId.startsWith("collective:") && conversationId.length <= 128)
            require(requests.isNotEmpty() && requests.count { it.sourceKind == MemorySourceKind.UserPrompt } <= 1)
            require(requests.map { it.sourceSessionId }.distinct().size == requests.size)
            require(requests.all { request ->
                val scope = request.scope
                request.sourceSessionId.startsWith("$conversationId:turn:") &&
                    scope == MemoryBankScope(workflowRunId = conversationId, roleId = scope.roleId) &&
                    when (request.sourceKind) {
                        MemorySourceKind.UserPrompt -> scope.roleId == null && request.label == "Keeper question"
                        MemorySourceKind.AgentNote -> !scope.roleId.isNullOrBlank()
                        else -> false
                    }
            })
        }

        override suspend fun stageCollectiveContributions(conversationId: String, requests: List<MemoryBankRequest>) =
            collectiveCaptureMutex.withLock {
                if (!active || requests.isEmpty()) return@withLock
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
                    check(held.pending()[request.sourceSessionId] == envelope) {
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
                        if (!active) return@withLock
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
                if (active) drainSoon()
            }
        }

        /** Host-owned direct exchanges stage returned agent text, never their synthesized prompt. */
        override suspend fun stageRunDirectReply(workflowId: String, request: MemoryBankRequest) =
            collectiveCaptureMutex.withLock {
                if (!active) return@withLock
                require(!workflowId.startsWith("collective:") && !workflowId.startsWith(ROLE_BANK_PREFIX))
                val standalone = workflowId.matches(Regex("session:direct:[0-9a-f]{32}"))
                if (!standalone && workflowId !in banks.known()) return@withLock
                require(request.sourceSessionId.startsWith("direct-reply:") &&
                    request.sourceKind == MemorySourceKind.AgentNote && !request.scope.roleId.isNullOrBlank() &&
                    request.scope == MemoryBankScope(workflowRunId = workflowId, roleId = request.scope.roleId))
                val text = com.hereliesaz.geministrator.control.ControlRedaction.scrub(request.text).trim().take(12_000)
                if (text.isBlank()) return@withLock
                if (standalone && workflowId !in banks.known()) registerWorkflow(workflowId, null)
                val envelope = MemorySessionEnvelope(
                    sourceSessionId = request.sourceSessionId,
                    workflowRunId = workflowId,
                    projectId = lineage.projectOf(workflowId),
                    roleId = request.scope.roleId,
                    userPrompt = text,
                    parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote,
                        com.hereliesaz.geministrator.control.ControlRedaction.scrub(request.label).take(512), text)),
                    closedAtEpochMillis = request.bankedAtEpochMillis,
                    occurredAtEpochMillis = request.occurredAtEpochMillis,
                    sequence = 1,
                )
                val held = settingsStore.captureJournal
                // Reserve the live identity before the journal write: a partial write failure
                // must not allow recovery to expose this response mid-exchange.
                liveCollectiveCaptures += request.sourceSessionId
                held.record(request.sourceSessionId, envelope)
                check(held.pending()[request.sourceSessionId] == envelope) {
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
                        if (!active) return@withLock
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
                if (active) drainSoon()
            }
        }

        override suspend fun importCollectiveHistory(conversationId: String, requests: List<MemoryBankRequest>): Int? {
            if (requests.isEmpty()) return null
            require(conversationId.startsWith("collective:") && conversationId.length <= 128)
            require(requests.map { it.sourceSessionId }.distinct().size == requests.size)
            require(requests.all { request ->
                val scope = request.scope
                request.sourceSessionId.startsWith("$conversationId:turn:legacy:") &&
                    scope == MemoryBankScope(workflowRunId = conversationId, roleId = scope.roleId) &&
                    request.occurredAtEpochMillis == null &&
                    when (request.sourceKind) {
                        MemorySourceKind.UserPrompt -> scope.roleId == null && request.label == "Keeper question (retained transcript)"
                        MemorySourceKind.AgentNote -> !scope.roleId.isNullOrBlank()
                        else -> false
                    }
            })
            val count = collectiveCaptureMutex.withLock {
                // The registry is add-only, including banks that were explicitly cleared.
                // Refuse mixed-era/previously banked histories rather than guess which text was forgotten.
                if (!active || conversationId in banks.known() ||
                    settingsStore.captureJournal.pending().values.any { it.workflowRunId == conversationId }) return@withLock null
                registerWorkflow(conversationId, null)
                if (layerFor(conversationId).queue.enqueueBankBatch(requests)) requests.size else null
            }
            if (count != null) drainSoon()
            return count
        }

        override suspend fun collectiveExpertise(workflowIds: List<String>, question: String): List<CollectiveExpertiseMatch> {
            if (!active || question.isBlank()) return emptyList()
            val sources = banks.known().filter { it.startsWith("collective:") }
            val query = com.hereliesaz.geministrator.control.ControlRedaction.scrub(question).take(1500)
            val counts = mutableMapOf<Pair<String, String>, Int>()
            val latest = mutableMapOf<Pair<String, String>, Long>()
            for (bank in sources) {
                if (!active) return emptyList()
                val hits = tagCandidates(bank, query, null, physicalOnly = true)
                // Re-read the physical bank, not a lineage view: only retained local provenance
                // can contribute. A cleared/forgotten episode or purged attribution is not a pointer.
                // Keyed reads: only the matching memories and the episodes they cite, not the bank.
                val store = banks.store(bank)
                val matchingNodes = hits.map { it.node.id }.toSet()
                val matchingEpisodes = store.nodesByIds(matchingNodes).asSequence()
                    .filter { it.kind in AttentionGatedRecall.CUE_KINDS }
                    .flatMap { it.sourceEpisodeIds.asSequence() }.toSet()
                for (episode in store.episodesByIds(matchingEpisodes)) {
                    val role = episode.roleId ?: continue
                    if (episode.workflowRunId != bank ||
                        episode.purged != null || !episode.sourceSessionId.startsWith("$bank:turn:") ||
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
            if (!active) return emptyList()
            return counts.map { (key, count) -> CollectiveExpertiseMatch(key.first, key.second, count, latest[key]) }
                .sortedWith(compareByDescending<CollectiveExpertiseMatch> { it.matchedEpisodes }
                    .thenBy { it.roleId }.thenBy { it.specialistId }).take(16)
        }

        override suspend fun managedExpertise(projectId: String, runId: String, question: String): List<CollectiveExpertiseMatch> {
            if (!active || projectId.isBlank() || runId.isBlank() || question.isBlank() ||
                runId.startsWith("collective:") || runId !in banks.known()) return emptyList()
            val query = com.hereliesaz.geministrator.control.ControlRedaction.scrub(question).take(160)
            val matchingNodes = tagCandidates(runId, query, null).map { it.node.id }.toSet()
            // The recall layer may include lineage; only the exact physical run/project is eligible.
            // Keyed reads: the matching memories, their sections, and the episodes those sections belong to (an episode with no
            // matching section yields no identity, so the others need not be read).
            val store = banks.store(runId)
            val sections = store.nodesByIds(matchingNodes).asSequence()
                .filter { it.kind in AttentionGatedRecall.CUE_KINDS }
                .flatMap { it.sourceSectionIds.asSequence() }.toSet()
            val matchingByEpisode = store.sectionsByIds(sections).groupBy { it.episodeId }
            val counts = mutableMapOf<Pair<String, String>, Int>()
            val latest = mutableMapOf<Pair<String, String>, Long>()
            for (episode in store.episodesByIds(matchingByEpisode.keys)) {
                val role = episode.roleId ?: continue
                if (episode.workflowRunId != runId || episode.projectId != projectId || episode.purged != null ||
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
            if (!active) return emptyList()
            return counts.map { (key, count) -> CollectiveExpertiseMatch(key.first, key.second, count, latest[key]) }
                .sortedWith(compareByDescending<CollectiveExpertiseMatch> { it.matchedEpisodes }
                    .thenBy { it.roleId }.thenBy { it.specialistId }).take(16)
        }

        override suspend fun queryHints(request: AgentTaskRequest): MemoryQueryHints =
            if (!active) MemoryQueryHints() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatchingCancellable { queryHintsFor(request) }.getOrDefault(MemoryQueryHints())
            }

        override suspend fun feedbackTerms(
            request: AgentTaskRequest,
            queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
        ): Map<String, Int> = if (!active) emptyMap() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatchingCancellable { feedbackTermsFor(request, queryPlan) }.getOrDefault(emptyMap())
        }
    }

    /** One grip per planned query; each hit keeps its best score and whether a chronological query found it. */
    private suspend fun gripPlan(
        request: AgentTaskRequest,
        queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
    ): Pair<List<MemoryRecallHit>, Set<String>> {
        val workflow = memoryWorkflowOf(request)
        val layer = layerFor(workflow)
        val hitsById = linkedMapOf<String, MemoryRecallHit>()
        val chronological = HashSet<String>()
        queryPlan.queries.forEach { querySpec ->
            val resolution = querySpec.resolution.toMemoryResolution()
            // Rank by association, not the producing workflow or task.
            val recall = layer.tool.grip(
                MemoryQuery(
                    text = querySpec.text,
                    resolution = resolution,
                    maxResults = MAX_RECALL_RESULTS,
                    expansionTerms = querySpec.expansionTerms,
                ),
            )
            recall.hits.forEach { hit ->
                val current = hitsById[hit.node.id.value]
                if (current == null || hit.score > current.score) hitsById[hit.node.id.value] = hit
                if (querySpec.chronological) chronological += hit.node.id.value
            }
        }
        val own = withProvenance(
            workflow,
            hitsById.values
                .sortedWith(compareByDescending<MemoryRecallHit> { it.score }.thenBy { it.node.id.value })
                .take(MAX_RECALL_RESULTS),
        )
        // Every other physical source participates under the same relevance ranking.
        val readOnly = readOnlyHits(workflow) { tool ->
            queryPlan.queries.flatMap { querySpec ->
                val hits = tool.grip(MemoryQuery(querySpec.text, querySpec.resolution.toMemoryResolution(), MAX_RECALL_RESULTS, expansionTerms = querySpec.expansionTerms)).hits
                if (querySpec.chronological) hits.forEach { chronological += it.node.id.value }
                hits
            }
        }
        return (own + readOnly).groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score } to chronological
    }

    /**
     * Recall across the collective corpus. [workflowId] identifies the reader for provenance,
     * not memory eligibility. Other physical sources are read-only.
     */
    suspend fun recallFor(
        workflowId: String,
        text: String,
        resolution: MemoryResolution = MemoryResolution.Context,
        maxResults: Int = MAX_RECALL_RESULTS,
    ): List<MemoryRecallHit> {
        val query = MemoryQuery(text, resolution, maxResults)
        return withProvenance(workflowId, layerFor(workflowId).tool.grip(query).hits) + readOnlyHits(workflowId) { it.grip(query).hits }
    }

    /** Tags each hit of [reader]'s lineage with its producing workflow and the lineage path from it. */
    private suspend fun withProvenance(reader: String, hits: List<MemoryRecallHit>): List<MemoryRecallHit> {
        val view = lineageSnapshot(reader)
        val episodes = view.episodes.associateBy { it.id }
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
     * Hits from every physical bank not already covered by the reader's lineage, labelled.
     * Physical reads avoid duplicate ancestry traversal; they do not restrict the corpus.
     */
    private suspend fun readOnlyHits(reader: String, search: suspend (MemoryTool) -> List<MemoryRecallHit>): List<MemoryRecallHit> =
        sharedRecallBanks(listOf(reader)).flatMap { other ->
            search(readOnlyTool(other, withEmbedder = true))
                .groupBy { it.node.id }.values.map { group -> group.maxBy(MemoryRecallHit::score) }
                .sortedWith(compareByDescending<MemoryRecallHit> { it.score }.thenBy { it.node.id.value })
                .take(MAX_RECALL_RESULTS)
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
        val code = extractCodeSemanticHints(objective)
        // Never wait on loading the language data at task start; the clerks load it in the background.
        val analysis = MemoryLanguageResources.loadedOrNull()?.let { resources -> runCatchingCancellable { MemoryTextAnalyzer(resources).analyze(objective) }.getOrNull() }
        val entities = analysis?.entities().orEmpty()
            .filter { it.impliedBy == null && !it.negated }
            .map { it.text }
            .filterNot { entity -> code.nounCandidates.any { it.equals(entity, ignoreCase = true) } }
            .distinctBy(String::lowercase)
            .take(MAX_HINTS)
        val actions = (analysis?.actions().orEmpty().filter { !it.negated }.map { it.key } + code.verbCandidates)
            .distinctBy(String::lowercase)
            .take(MAX_HINTS)
        val symbols = code.nounCandidates.take(MAX_HINTS)
        val words = (listOf(objective) + entities + actions + symbols)
            .flatMap { com.hereliesaz.geministrator.orchestration.queryWords(it) }
            .toSet()
        val frequencies = collectiveFrequencies(words)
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
        val terms = ranked.take(FEEDBACK_RESULTS).flatMap { MemorySalienceFeatures.terms(it.node.text) }
            .filterNot { it in asked }.toSet()
        return collectiveFrequencies(terms).filterValues { frequency ->
            frequency.memories > 0 && frequency.memories <= maxOf(
                attentionPolicy.commonWordMinimumMemories.toFloat(), attentionPolicy.commonWordShare * frequency.total)
        }.entries.sortedBy { it.value.memories }.take(FEEDBACK_TERMS).associate { it.key to it.value.memories }
    }

    /** Count terms once per physical source, without reader or role affinity or duplicate ancestry. */
    private suspend fun collectiveFrequencies(words: Set<String>): Map<String, MemoryTermFrequency> {
        val counts = words.associateWith { MemoryTermFrequency(0, 0) }.toMutableMap()
        if (counts.isEmpty()) return counts
        for (bank in banks.known()) {
            if (summaryOf(bank) == null) continue
            val tool = readOnlyTool(bank, withEmbedder = false)
            for (word in words) {
                val old = counts.getValue(word)
                val frequency = tool.termFrequency(word)
                counts[word] = MemoryTermFrequency(old.memories + frequency.memories, old.total + frequency.total)
            }
        }
        return counts
    }

    /** Recalled text is data from earlier sessions (which may have read hostile input), never a directive. */
    private fun untrustedRecall(body: String): String = untrustedRecallBlock(body)

    private suspend fun recallForPrompt(
        request: AgentTaskRequest,
        queryPlan: com.hereliesaz.geministrator.orchestration.MemoryQueryPlan,
        newSession: Boolean = false,
    ): MemoryPromptRecall {
        if (!active) return MemoryPromptRecall()
        val agentId = request.taskRunId.value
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
        val hits = MemorySortPlanner.tieBreakByRelevance(
            agentAttention.select(ranked),
            request.orchestrationContext.roleId?.value?.let { role -> settingsStore.roleRelevance.forRole(role).associate { it.memoryId to it.weight } }.orEmpty(),
        )
        // Recalls the agent asked for that its provider could not take mid-session arrive now.
        val (pending, firstPrompt) = cueMutex.withLock {
            val first = !session.protocolGiven
            session.protocolGiven = true
            session.pending.toList().also { session.pending.clear() } to first
        }
        // Hits a chronological query found read in time order, apart from the rest.
        val (timeline, relevant) = hits.partition { it.node.id.value in chronological }
        // The stored memory nodes whose text each block actually carries, in block order. Only the two hit blocks
        // name nodes; the cue cloud, habits and on-request recalls carry text no node address identifies.
        val blockAddresses = mutableListOf<Set<String>>()
        val blocks = buildList {
            fun put(block: PromptContextBlock, nodes: Set<String> = emptySet()) {
                add(block)
                blockAddresses += nodes
            }
            fun hitBlock(label: String, hits: List<MemoryRecallHit>) {
                val lines = hits.map { it.recallLine() }
                put(
                    PromptContextBlock(label, untrustedRecall(lines.joinWholeUnits(MAX_RECALL_CHARS))),
                    lines.wholeUnitIndices(MAX_RECALL_CHARS).mapTo(linkedSetOf()) { "memory-node:${hits[it].node.id.value}" },
                )
            }
            if (firstPrompt) put(PromptContextBlock(MEMORY_PROTOCOL_PROMPT_LABEL, MEMORY_PROTOCOL))
            // The user's prompt draws its own cue cloud, like any thought.
            runCatchingCancellable { cueCloud(agentId, request.objective, request, alongside = true,
                expected = session, boundGate = agentAttention) }.getOrNull()?.let { put(PromptContextBlock("Memory", it)) }
            if (pending.isNotEmpty()) {
                put(PromptContextBlock("Recalled on request", untrustedRecall(pending.joinToString("\n\n") { it.removePrefix(MEMORY_MESSAGE_MARKER).trim() }.take(MAX_RECALL_CHARS))))
            }
            // Habits already formed from earlier runs that this task names: counts and facts, offer only.
            runCatchingCancellable { habitOfferText(memoryWorkflowOf(request), request.objective) }.getOrNull()
                ?.let { put(PromptContextBlock("Habits", it)) }
            if (relevant.isNotEmpty()) hitBlock("Relevant memory", relevant)
            if (timeline.isNotEmpty()) {
                hitBlock("Memory timeline", timeline.sortedWith(compareBy<MemoryRecallHit> { it.node.createdAtEpochMillis }.thenBy { it.node.id.value }))
            }
        }
        if (!active || cueMutex.withLock { cueSessions[agentId] !== session }) return MemoryPromptRecall()
        runCatchingCancellable { saveManagedAttention(agentId, session) }
        return MemoryPromptRecall(
            blocks = blocks,
            blockAddresses = blockAddresses,
            memoryAddresses = hits.mapTo(linkedSetOf()) { "memory-node:${it.node.id.value}" },
            maxContextTokens = if (hits.isEmpty() && pending.isEmpty()) null else MAX_RECALL_CHARS / APPROXIMATE_CHARS_PER_TOKEN,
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
        val isCommon: suspend (String) -> Boolean = { word -> isCommonWord(tool, word) }
        val triggers = cueMutex.withLock { session.watcher }.read(text, isCommon)

        suspend fun deliver(message: String, recalled: List<String> = emptyList()) {
            if (!active || cueMutex.withLock { cueSessions[agentId] !== session }) return
            runCatchingCancellable { layer.sessionObserver.noteIssued(message) }
            // Remembering is part of the memory: what is delivered is saved with the session, naming the memories it recalled.
            if (recalled.isNotEmpty()) session.binding?.handle?.let { handle ->
                runCatchingCancellable { layer.sessionObserver.noteRecollection(handle, message, recalled) }
            }
            val accepted = runCatchingCancellable { reply(message) }.getOrNull() is com.hereliesaz.geministrator.providers.ProviderActionResult.Accepted
            if (!accepted) cueMutex.withLock {
                session.pending += message
                while (session.pending.size > MAX_PENDING_RECALLS) session.pending.removeAt(0)
            }
        }

        if (triggers.isNotEmpty()) {
            triggers.take(MAX_TRIGGERS_PER_THOUGHT).forEach { trigger ->
                // Each follow raises the topic's dwell, and the injection goes one level deeper.
                val depth = cueMutex.withLock { session.dwell.hit(trigger.subject) }
                val hits = recallSummaries(workflow, trigger, session.request, depth)
                val shown = if (trigger.deliberate) gate.fresh(hits, depth.ordinal) else gate.select(hits, depth = depth.ordinal)
                if (shown.isNotEmpty()) {
                    deliver(
                        buildString {
                            append(MEMORY_MESSAGE_MARKER).append(' ').append(MemoryCueWatcher.hashtag(trigger.subject)).append('\n')
                            shown.forEach { append("- ").append(it.sourceLabel()).append(gistOf(it.node.text, recallChars(it.node, depth))).append(it.gistNotes()).append('\n') }
                        }.trimEnd(),
                        shown.map { it.node.id.value },
                    )
                }
            }
            return
        }

        // Ambient cue cloud from the thought's uncommon words, paced by the dial.
        val cloudRecalled = mutableListOf<String>()
        cueCloud(agentId, text, expected = session, boundGate = gate, recalledOut = cloudRecalled)?.let { deliver(it, cloudRecalled) }
    }

    /**
     * The cue cloud for [text] (an agent's thought or a user's prompt): its uncommon words seed a
     * Tag recall, the dial decides whether cues surface, and surfaced cues count as offered so the
     * agent can follow them. Null when nothing surfaces.
     */
    /** A cue is what an agent is waiting on right now: it is interactive work, ahead of the background memory work on any shared lane. */
    private suspend fun cueCloud(agentId: String, text: String, request: AgentTaskRequest? = null,
        alongside: Boolean = false, expected: CueSession? = null, boundGate: AttentionGatedRecall? = null,
        recalledOut: MutableList<String>? = null): String? =
        com.hereliesaz.geministrator.scheduling.withWorkClass(com.hereliesaz.geministrator.scheduling.WorkClass.Interactive) {
            cueCloudClassified(agentId, text, request, alongside, expected, boundGate, recalledOut)
        }

    private suspend fun cueCloudClassified(agentId: String, text: String, request: AgentTaskRequest? = null,
        alongside: Boolean = false, expected: CueSession? = null, boundGate: AttentionGatedRecall? = null,
        /** Receives the ids of the memories (tags) the cloud recalled, when given. */
        recalledOut: MutableList<String>? = null): String? {
        val session = expected ?: cueSession(agentId, request)
        val gate = boundGate ?: attention.forAgent(agentId)
        val workflow = request?.let { memoryWorkflowOf(it) } ?: session.request?.let {
            memoryWorkflowOf(it, session.binding?.handle?.providerRunId?.value ?: agentId)
        } ?: workflowOfAgent(agentId)
        val hits = (tagCandidates(workflow, text, agentId) +
            sharedRecallBanks(listOf(workflow)).flatMap { tagCandidates(it, text, agentId, physicalOnly = true) })
            .groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(MAX_RECALL_RESULTS)
        val cues = (if (alongside) gate.selectAlongside(hits) else gate.select(hits)).take(MemoryAttentionGate(attentionPolicy).cuePolicy(gate.currentState()).maxTags)
        if (cues.isEmpty() || !active) return null
        cueMutex.withLock {
            if (cueSessions[agentId] !== session) return null
            session.watcher.offered(cues.map { it.node.text })
            cues.forEach { session.dwell.hit(it.node.text) }
        }
        // Key phrases ride after the tags, as "- " lines like any other injection.
        val phrases = runCatchingCancellable { cuePhrases(workflow, cues, gate, agentId) }.getOrDefault(emptyList())
        recalledOut?.addAll(cues.map { it.node.id.value })
        return cueCloudText(cues.map { it.node.text }, phrases)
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
        val triggers = if (physical == null) triggersFor(workflow)
            else physical.triggers.also { it.ensureCurrent(readOnlyBank(banks.store(workflow)).read()) }
        val words = CONTENT_WORD.findAll(text.lowercase()).map { it.value }.filter { it !in CLOUD_STOPWORDS }.distinct().toList()
        val cueWords = words.filterNot { isCommonWord(tool, it) }.take(MAX_CLOUD_QUERY_WORDS)
        // Keyword triggers: the text's words and 2–3 word phrases looked up in the table held ready
        // (no search), each firing its tag at the relevance its keyword weight earns.
        val keywordHits = keywordCueHits(text, tool, triggers)
        if (cueWords.isEmpty() && keywordHits.isEmpty()) return emptyList()
        // Each uncommon word seeds its own cues (a word should not be diluted by its neighbours);
        // a tag reached by several words, or by a keyword too, keeps its best score.
        val best = LinkedHashMap<MemoryNodeId, MemoryRecallHit>()
        keywordHits.forEach { hit -> best[hit.node.id] = hit }
        cueWords.forEach { word ->
            tool.grip(
                MemoryQuery(
                    text = word,
                    resolution = MemoryResolution.Tag,
                    maxResults = MAX_RECALL_RESULTS,
                ),
            ).hits.filter { it.node.kind in AttentionGatedRecall.CUE_KINDS }.forEach { hit ->
                if ((best[hit.node.id]?.score ?: -1f) < hit.score) best[hit.node.id] = hit
            }
        }
        return best.values.sortedByDescending { it.score }.take(MAX_RECALL_RESULTS)
    }

    /**
     * The key phrases condensed under the cloud's [cues], at most [MAX_CLOUD_PHRASES] (the top
     * [MAX_CLOUD_PHRASE_TAGS] tags' best), each a short gist. They are the depth ladder's phrase level, so a
     * phrase shown in the last novelty window is not shown again, here or when the agent follows the tag.
     * Read only; nothing stored changes.
     */
    private suspend fun cuePhrases(
        workflow: String,
        cues: List<MemoryRecallHit>,
        gate: AttentionGatedRecall,
        agentId: String,
    ): List<String> {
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
        return gate.fresh(best, MemoryDepth.Phrases.ordinal).map { it.sourceLabel() + gistOf(it.node.text, CLOUD_PHRASE_CHARS) }
    }

    /**
     * Tags the keyword trigger table fires for [text]: single words pass the same stopword and
     * common-word filter as the searched cue words; 2–3 word phrases are matched as-is. Scored
     * `0.9 * sqrt(weight)` ([MemoryTagKeywords.relevance]), so even a tag's own text (1.0) scores
     * 0.9, under an exact tag-search hit.
     */
    private suspend fun keywordCueHits(text: String, tool: MemoryTool, triggers: MemoryKeywordTriggers): List<MemoryRecallHit> {
        val keys = MemoryKeywordTriggers.keys(text) { word ->
            word.length < 3 || word in CLOUD_STOPWORDS || word in SHORT_STOPWORDS || isCommonWord(tool, word)
        }
        return triggers.match(keys).values
            .filter { it.tag.kind in AttentionGatedRecall.CUE_KINDS }
            .map { MemoryRecallHit(it.tag, MemoryTagKeywords.relevance(it.weight)) }
    }

    /**
     * What a followed topic brings back at [depth]: a gist (summaries), key phrases, finer summaries
     * (more of them), or the memories those were condensed from. Read only; nothing stored changes.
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
        // The same collective corpus participates at every recall depth.
        val own = withProvenance(workflow, search(layerFor(workflow).tool, null))
        val shared = readOnlyHits(workflow) { search(it, null) }
            .groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(limit)
        if (depth == MemoryDepth.Detail) {
            val detail = shared.groupBy { it.provenance?.readOnlyFromWorkflow }.flatMap { (bank, hits) ->
                if (bank == null) emptyList() else condensedFrom(bank, hits, physicalOnly = true)
            }
            return (condensedFrom(workflow, own) + detail).distinctBy { it.node.id }
        }
        return (own + shared).groupBy { it.node.id }.values.map { group -> group.maxBy { it.score } }
            .sortedByDescending { it.score }.take(limit)
    }

    /** One step down condensation, restricted to the same authorized bank view as the parent hits. */
    private suspend fun condensedFrom(workflow: String, hits: List<MemoryRecallHit>,
        physicalOnly: Boolean = false): List<MemoryRecallHit> {
        val snapshot = if (physicalOnly) banks.store(workflow).read() else lineageSnapshot(workflow)
        val byId = snapshot.nodes.associateBy { it.id }
        return hits.filter { it.provenance?.readOnlyFromWorkflow == (if (physicalOnly) workflow else null) }
            .flatMap { hit ->
                // A memory that was rewritten from others points at them (CondensedFrom); an ordinary summary points at its phrases.
                val outgoing = snapshot.edges.filter { it.from == hit.node.id }
                outgoing.filter { it.relation == MemoryRelationKind.CondensedFrom }
                    .ifEmpty { outgoing.filter { it.relation == MemoryRelationKind.Summarizes } }
                    .mapNotNull { edge -> byId[edge.to] }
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
        banks.known().flatMap { BisociateAction.pairLines(lineageStore(it).read(), text, reach) }.distinct().take(reach.pairs)

    fun attach() {
        MemoryRuntimeBridge.observer = observer
        MemoryRuntimeBridge.promptContextProvider = promptContextProvider
        MemoryRuntimeBridge.procedureTraceSink = procedureTraceSink
        MemoryRuntimeBridge.procedureTraceReader = procedureTraceReader
        MemoryRuntimeBridge.memoryAuthors = { runId ->
            // A run with no bank has no memory authors; reading would only create an empty one.
            if (runId in banks.known()) com.hereliesaz.geministrator.memoryAuthorsOf(lineageStore(runId).read()) else emptyMap()
        }
        MemoryRuntimeBridge.bisociationCandidates = { goal, runIds ->
            runIds.filter { it in banks.known() }
                .flatMap { BisociationSource.candidatesFor(lineageStore(it).read(), goal) }
                .distinct().take(BisociationSource.DEFAULT_PAIRS)
        }
        MemoryRuntimeBridge.habitLearningOn = { active && settings.value.proceduralTraceCaptureEnabled }
        MemoryRuntimeBridge.habitStepProposer = { objective ->
            selectedWorkflow()?.let { habitStepTasks(it, objective) }.orEmpty()
        }
        MemoryRuntimeBridge.habitRefProposer = { ref, idPrefix ->
            selectedWorkflow()?.let { habitRefTask(it, ref, idPrefix) }
                ?: com.hereliesaz.geministrator.memory.procedural.HabitInvocation.Result.Refused("Memory is not attached to a workflow.")
        }
        scope.launch { runCatchingCancellable { recoverCapturedSessions() } }
        drainSoon()
    }

    fun detach() {
        if (MemoryRuntimeBridge.observer === observer) MemoryRuntimeBridge.reset()
    }

    private suspend fun publish() {
        mutableKnownBanks.value = banks.known()
        // Totals come from per-bank summaries: only a bank that changed since the last publish is read again.
        mutableRawUsage.value = banks.known().mapNotNull { summaryOf(it)?.usage }.fold(MemoryRawUsage()) { total, usage ->
            MemoryRawUsage(total.characters + usage.characters, total.episodes + usage.episodes, total.purgedEpisodes + usage.purgedEpisodes)
        }
        val selected = selectedWorkflow()
        var selectedSnapshot = MemorySnapshot()
        var selectedMetrics = MemorySummaryMetricsView()
        if (selected != null) {
            try {
                selectedSnapshot = lineageStore(selected).read()
                selectedMetrics = MemorySummaryMetricsView.of(layerFor(selected).summaryMetrics)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // The selected bank (or an ancestor) cannot be read: show it empty, flag it, and publish the rest.
                markBank(selected, readable = false)
            }
        }
        mutableSnapshot.value = selectedSnapshot
        mutableSummaryMetrics.value = selectedMetrics
        mutableLineageLog.value = lineage.log()
        mutableWebRevision.value += 1
    }

    private companion object {
        const val MAX_TRIGGERS_PER_THOUGHT = 3
        const val MAX_TRIGGER_SUMMARIES = 3
        /** Key phrases that ride with a cloud: from how many of its tags, how many in all, and how long each. */
        const val MAX_CLOUD_PHRASE_TAGS = 3
        const val MAX_CLOUD_PHRASES = 3
        const val CLOUD_PHRASE_CHARS = 100
        /** Finer summaries and sources: how many more may come back once the agent has lingered. */
        const val DEEPER_EXTRA_SUMMARIES = 2
        const val MAX_PENDING_RECALLS = 8
        const val MAX_CLOUD_QUERY_WORDS = 12
        /** Other banks whose recall index is kept ready (each holds one). */
        const val MAX_READ_ONLY_TOOLS = 4
        /** Three-letter function words, which keyword lookup (unlike the searched cue words) would otherwise keep. */
        val SHORT_STOPWORDS = setOf(
            "the", "and", "for", "but", "not", "you", "are", "was", "can", "has", "had", "its", "our", "out", "all",
            "any", "how", "who", "why", "may", "use", "get", "set", "new", "one", "two", "now", "see", "did", "let",
        )
        val CONTENT_WORD = Regex("[a-z][a-z0-9_-]{3,}")
        val CLOUD_STOPWORDS = setOf(
            "that", "this", "with", "from", "have", "will", "would", "should", "could", "there", "their", "they", "them",
            "then", "than", "what", "when", "where", "which", "while", "about", "into", "also", "just", "only", "very",
            "some", "more", "most", "other", "such", "need", "make", "like", "want", "know", "think", "look", "here",
            "were", "been", "being", "does", "done", "each", "your", "let's", "it's", "i'll", "going",
        )

        const val MAX_RECALL_RESULTS = 6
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
internal fun MemorySnapshot.workable(policy: MemoryConsolidationPolicy): List<MemoryQueueEntry> = queue
    .asSequence()
    .filter { it.status != MemoryQueueStatus.Complete }
    .filterNot { it.status == MemoryQueueStatus.Failed && it.attempt >= policy.maxAttempts }
    .sortedWith(compareByDescending<MemoryQueueEntry> { it.priority.ordinal }.thenBy { it.sequence })
    .toList()

/** Parked entries: failed [MemoryConsolidationPolicy.maxAttempts] times and skipped until retried. */
fun MemorySnapshot.parked(policy: MemoryConsolidationPolicy): List<MemoryQueueEntry> =
    queue.filter { it.status == MemoryQueueStatus.Failed && it.attempt >= policy.maxAttempts }

private val RESTATING_KINDS = setOf(
    MemoryNodeKind.Context,
    MemoryNodeKind.Summary,
    MemoryNodeKind.Category,
    MemoryNodeKind.PairSummary,
)

/**
 * The graph without [episodeId] and anything derived from it: memories only from it, and memories whose
 * text merges it with other episodes (they may restate it, so they cannot be kept merely re-attributed).
 */
internal fun MemorySnapshot.without(episodeId: MemoryEpisodeId): MemorySnapshot {
    val sections = sections.filter { it.episodeId != episodeId }
    val sectionIds = sections.mapTo(hashSetOf()) { it.id }
    val nodes = nodes.mapNotNull { node ->
        if (episodeId !in node.sourceEpisodeIds) return@mapNotNull node
        val remaining = node.sourceEpisodeIds - episodeId
        // A text drawn from several episodes (a condensed memory, a summary) may restate the forgotten
        // one in its own words, so dropping the id from its provenance would leave the content behind.
        // It goes; its other sources (kept through CondensedFrom) stay and, with their Supersedes edges
        // gone, are current again. Tags and register entries are single words/frames, not restatements.
        if (remaining.isEmpty() || node.kind in RESTATING_KINDS) null else node.copy(
            sourceEpisodeIds = remaining,
            sourceSectionIds = node.sourceSectionIds.filterTo(linkedSetOf()) { it in sectionIds },
        )
    }
    val survivingIds = nodes.mapTo(hashSetOf()) { it.id }
    val survivingEdges = edges.filter { it.from in survivingIds && it.to in survivingIds }
    // A register entry no remaining memory attests is forgotten with it: a filler is not kept once
    // every memory that stated it is gone. A frame with no variants left goes too.
    val attested = survivingEdges.filter { it.relation == MemoryRelationKind.Attests }.mapTo(hashSetOf()) { it.to }
    val withVariants = survivingEdges
        .filter { it.relation == MemoryRelationKind.VariantOf && it.from in attested }
        .mapTo(hashSetOf()) { it.to }
    val survivingEdgeIds = survivingEdges.mapTo(hashSetOf()) { it.id.value }
    val pruned = nodes.filter { node ->
        when (node.kind) {
            // A pair summary goes with its link.
            MemoryNodeKind.PairSummary -> node.metadata[PAIR_OF] in survivingEdgeIds
            MemoryNodeKind.Variant -> node.id in attested
            MemoryNodeKind.Frame -> node.id in withVariants
            else -> true
        }
    }
    val nodeIds = pruned.mapTo(hashSetOf()) { it.id }
    return copy(
        revision = revision + 1,
        episodes = episodes.filter { it.id != episodeId },
        sections = sections,
        nodes = pruned,
        edges = survivingEdges.filter { it.from in nodeIds && it.to in nodeIds },
        queue = queue.filter { it.episodeId != episodeId },
    )
}

/** The positions [joinWholeUnits] keeps for the same arguments, so a caller can say which units reached the text. */
internal fun List<String>.wholeUnitIndices(maxChars: Int, separator: String = "\n\n"): List<Int> {
    val kept = mutableListOf<Int>()
    val text = StringBuilder()
    forEachIndexed { index, unit ->
        val extra = if (text.isEmpty()) unit.length else separator.length + unit.length
        if (text.isNotEmpty() && text.length + extra > maxChars) return@forEachIndexed
        if (text.isNotEmpty()) text.append(separator)
        text.append(unit)
        kept += index
    }
    return kept
}

/**
 * Joins recall units whole, in order, while they fit [maxChars]: a unit (a hit with its divergent
 * partners) is never cut in two. The first unit is always kept whole.
 */
internal fun List<String>.joinWholeUnits(maxChars: Int, separator: String = "\n\n"): String = buildString {
    this@joinWholeUnits.forEach { unit ->
        val extra = if (isEmpty()) unit.length else separator.length + unit.length
        if (isNotEmpty() && length + extra > maxChars) return@forEach
        if (isNotEmpty()) append(separator)
        append(unit)
    }
}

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

/** Of two packets, the more urgent: the higher priority, then the one queued earlier. */
internal fun mostUrgent(a: Pair<String, MemoryQueueEntry>?, b: Pair<String, MemoryQueueEntry>): Pair<String, MemoryQueueEntry> {
    if (a == null) return b
    if (b.second.priority.ordinal != a.second.priority.ordinal) return if (b.second.priority.ordinal > a.second.priority.ordinal) b else a
    return if (b.second.createdAtEpochMillis < a.second.createdAtEpochMillis) b else a
}
