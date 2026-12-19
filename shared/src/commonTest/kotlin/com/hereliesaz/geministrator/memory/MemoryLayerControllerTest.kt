package com.hereliesaz.geministrator.memory

import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WORKFLOW = "wf"

class MemoryLayerControllerTest {
    /**
     * The clock stands still, and a pause returns at once, unless [advancing]: then a pause moves the clock on by that long, as a real wait
     * would. A test with a failing clerk needs that: a bank cooling after a failure is never done cooling on a clock that does not move,
     * and the drain loops for ever. The others keep the still clock, so no idle work falls due while they look at the last result.
     */
    private fun controller(
        store: MemoryStore = InMemoryMemoryStore(),
        provider: MemoryEngineProvider = object : MemoryEngineProvider {},
        advancing: Boolean = false,
        pause: suspend (Long) -> Unit = {},
    ): MemoryLayerController {
        var clock = 1_000L
        return MemoryLayerController(
            banks = MemoryBanks.inMemory(mapOf(WORKFLOW to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = provider,
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { clock },
            pause = { millis -> pause(millis); if (advancing) clock += millis },
        )
    }

    private suspend fun MemoryStore.bank(id: String, text: String) {
        MemoryConsolidationQueue(this).enqueueSession(
            MemorySessionEnvelope(id, workflowRunId = WORKFLOW, userPrompt = text, parts = emptyList(), closedAtEpochMillis = id.hashCode().toLong() and 0xffff),
        )
    }

    @Test
    fun drainConsolidatesAndPublishes() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "Replace the settings store with SQLDelight because commits re-encode everything.")
        val controller = controller(store)
        controller.drain()
        assertTrue(controller.snapshot.value.queue.all { it.status == MemoryQueueStatus.Complete })
        assertTrue(controller.snapshot.value.nodes.isNotEmpty())
        assertEquals(null, controller.activity.value.working)
        // With no queue work left the idle step may write pair summaries (it reports them as the last result); either way nothing failed.
        val last = controller.activity.value.last
        assertTrue(last == MemoryConsolidationResult.Idle || last is MemoryConsolidationResult.PairSummaries, "the drain ended cleanly: $last")
    }

    @Test
    fun pausedAndDisabledDoNotConsolidate() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "Something worth remembering about the gradle build.")
        val controller = controller(store)
        controller.updateSettings { it.copy(consolidationPaused = true) }
        controller.drain()
        assertTrue(store.read().queue.single().status != MemoryQueueStatus.Complete)
        controller.updateSettings { it.copy(consolidationPaused = false, enabled = false) }
        controller.drain()
        assertTrue(store.read().queue.single().status != MemoryQueueStatus.Complete)
    }

    @Test
    fun aFailingClerkIsAskedAgainAfterAGrowingWaitThatHonoursRetryAfter() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "First episode that will fail sectioning.")
        val provider = object : MemoryEngineProvider {
            override fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine) =
                HostedMemoryGenerativeRuntime.agent(role, engine, MemoryMicroAgentPlatform.Linux) {
                    throw com.hereliesaz.geministrator.net.HttpStatusFailure(429, "Unable to generate: HTTP 429", retryAfterMillis = 30_000L)
                }
        }
        val pauses = mutableListOf<Long>()
        val controller = controller(store, provider, advancing = true) { pauses += it }
        controller.updateSettings { it.withEngine(MemoryMicroAgentRole.Sectioner, MemoryStageEngine(MemoryEngineKind.HostedModel)) }
        controller.drain()
        assertTrue(pauses.size >= 2, "every failed attempt waits before the next: $pauses")
        assertTrue(pauses.all { it >= 30_000L }, "never sooner than the provider asked: $pauses")
        assertTrue(pauses.zipWithNext().all { (a, b) -> b >= a }, "the wait does not shrink while it keeps failing: $pauses")
    }

    @Test
    fun parkedEntriesCanBeRetriedOrDiscarded() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "First episode that will fail sectioning.")
        store.bank("b", "Second episode that will fail sectioning.")
        var failing = true
        val provider = object : MemoryEngineProvider {
            override fun hostedAgent(role: MemoryMicroAgentRole, engine: MemoryStageEngine) =
                HostedMemoryGenerativeRuntime.agent(role, engine, MemoryMicroAgentPlatform.Linux) {
                    if (failing) error("provider down") else """{"sections":[],"nodes":[],"links":[]}"""
                }
        }
        val controller = controller(store, provider, advancing = true)
        controller.updateSettings { it.withEngine(MemoryMicroAgentRole.Sectioner, MemoryStageEngine(MemoryEngineKind.HostedModel)) }
        controller.drain()
        val parked = store.read().parked(controller.settings.value.policy)
        assertEquals(2, parked.size)

        failing = false
        controller.retry(parked[0].id)
        controller.drain()
        controller.discard(parked[1].id)
        val queue = store.read().queue.associateBy { it.id }
        assertEquals(MemoryQueueStatus.Complete, queue.getValue(parked[0].id).status)
        assertEquals(MemoryQueueStatus.Complete, queue.getValue(parked[1].id).status)
        assertTrue(queue.getValue(parked[1].id).lastError.orEmpty().startsWith("Discarded"))
    }

    @Test
    fun forgetRemovesOnlyWhatCameFromThatEpisode() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "The gradle build fails on Windows because of path length.")
        store.bank("b", "SettingsMemoryStore commits re-encode the whole snapshot.")
        val controller = controller(store)
        controller.drain()
        val before = store.read()
        val forgotten = before.episodes.first().id
        controller.forgetEpisode(forgotten)
        val after = store.read()
        assertTrue(after.episodes.none { it.id == forgotten })
        assertTrue(after.nodes.none { it.sourceEpisodeIds == setOf(forgotten) })
        assertTrue(after.nodes.isNotEmpty())
        val nodeIds = after.nodes.map { it.id }.toSet()
        assertTrue(after.edges.all { it.from in nodeIds && it.to in nodeIds })
    }

    /** A store that banks one more episode right after the first read, as a deposit landing mid-operation would. */
    private class DepositingStore(val inner: InMemoryMemoryStore, val deposit: suspend () -> Unit) : MemoryStore {
        var fired = true
        override suspend fun read(): MemorySnapshot = inner.read().also {
            if (!fired) { fired = true; deposit() }
        }
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation) = inner.commit(expectedRevision, mutation)
        override suspend fun replace(snapshot: MemorySnapshot) = inner.replace(snapshot)
        override suspend fun replaceIfRevision(expectedRevision: Long, snapshot: MemorySnapshot) =
            inner.replaceIfRevision(expectedRevision, snapshot)
    }

    @Test
    fun anEpisodeBankedWhileForgettingIsNotLost() = runBlocking {
        val inner = InMemoryMemoryStore()
        inner.bank("a", "The gradle build fails on Windows because of path length.")
        inner.bank("b", "SettingsMemoryStore commits re-encode the whole snapshot.")
        val depositing = DepositingStore(inner) { inner.bank("late", "A late deposit that must survive forgetting.") }
        val controller = controller(depositing)
        val forgotten = inner.read().episodes.first().id
        depositing.fired = false
        controller.forgetEpisode(forgotten)
        val after = inner.read()
        assertTrue(after.episodes.none { it.id == forgotten })
        assertTrue(after.episodes.any { it.sourceSessionId == "late" }, "the deposit made during forgetting was lost")
    }

    @Test
    fun forgettingAnEpisodeAlsoDropsACondensedTextThatRestatesIt() {
        val a = MemoryEpisodeId("a")
        val b = MemoryEpisodeId("b")
        fun node(id: String, text: String, vararg episodes: MemoryEpisodeId) =
            MemoryNode(MemoryNodeId(id), MemoryNodeKind.Context, text, sourceEpisodeIds = episodes.toSet(), createdAtEpochMillis = 1L)
        fun edge(from: String, to: String, relation: MemoryRelationKind) =
            MemoryEdge(MemoryEdgeId("$from-$to-$relation"), MemoryNodeId(from), MemoryNodeId(to), relation, createdAtEpochMillis = 1L)
        val snapshot = MemorySnapshot(
            nodes = listOf(
                node("a1", "The staging host is zebra-17.", a),
                node("b1", "Deploys run from the main branch.", b),
                node("m", "Deploys run from main and the staging host is zebra-17.", a, b),
            ),
            edges = listOf(
                edge("m", "a1", MemoryRelationKind.CondensedFrom),
                edge("m", "b1", MemoryRelationKind.CondensedFrom),
                edge("m", "a1", MemoryRelationKind.Supersedes),
                edge("m", "b1", MemoryRelationKind.Supersedes),
            ),
        )

        val after = snapshot.without(a)

        assertTrue(after.nodes.none { "zebra-17" in it.text }, after.nodes.joinToString { it.text })
        // The surviving source is current again: nothing supersedes it any more.
        assertEquals(listOf("b1"), after.nodes.map { it.id.value })
        assertTrue(after.edges.isEmpty())
    }

    @Test
    fun exportImportRoundTrips() = runBlocking {
        val store = InMemoryMemoryStore()
        store.bank("a", "Memory export must round-trip exactly.")
        val controller = controller(store)
        controller.drain()
        val exported = controller.exportJson()
        store.replace(MemorySnapshot())
        assertEquals(0, store.read().episodes.size)
        controller.importJson(exported)
        assertEquals(1, store.read().episodes.size)
        // The import commits by compare-and-set, so the store's revision advances; the records are what must round-trip.
        fun records(json: String) =
            SettingsMemoryStore.defaultJson.decodeFromString(MemorySnapshot.serializer(), json).copy(revision = 0L)
        assertEquals(records(exported), records(controller.exportJson()))
    }

    @Test
    fun partsLeftBehindByACrashAreSentOnceAtTheNextStart() = runBlocking {
        val settings = MapSettings()
        val store = InMemoryMemoryStore()
        SettingsMemoryCaptureJournal(settings).record(
            "run-1",
            MemorySessionEnvelope(
                sourceSessionId = "run-1",
                workflowRunId = WORKFLOW,
                userPrompt = "Fix the build",
                parts = listOf(MemorySessionPart(MemorySourceKind.Message, "Agent message", "gamma finding about the gradle cache")),
                closedAtEpochMillis = 7L,
                sequence = 1,
            ),
        )
        val controller = MemoryLayerController(
            banks = MemoryBanks.inMemory(mapOf(WORKFLOW to store)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        assertEquals(1, controller.recoverCapturedSessions())
        val episode = store.read().episodes.single()
        assertTrue(episode.chunks.any { "gamma finding about the gradle cache" in it.text })
        assertTrue(SettingsMemoryCaptureJournal(settings).pending().isEmpty(), "the journal let go of it")
        assertEquals(0, controller.recoverCapturedSessions(), "nothing is sent twice")
        assertEquals(1, store.read().episodes.size)
    }

    @Test
    fun aJournalHoldingShardsRecoversTheWholeChatOnceWithoutLossOrDuplicate() = runBlocking {
        val settings = MapSettings()
        val store = InMemoryMemoryStore()
        val handle = com.hereliesaz.geministrator.workflow.ManagedSessionHandle(
            com.hereliesaz.geministrator.domain.TaskRunId("task"),
            com.hereliesaz.geministrator.domain.AgentProviderId("p"),
            com.hereliesaz.geministrator.domain.ProviderRunId("run-shard"),
        )
        val request = com.hereliesaz.geministrator.providers.AgentTaskRequest(
            com.hereliesaz.geministrator.domain.TaskRunId("task"), "Long job", "", emptyList(),
            orchestrationContext = com.hereliesaz.geministrator.providers.AgentOrchestrationContext(
                workflowRunId = com.hereliesaz.geministrator.domain.WorkflowRunId(WORKFLOW),
            ),
        )
        val observer = QueuedMemorySessionObserver(MemoryConsolidationQueue(store), nowEpochMillis = { 5L }, journalIntervalMillis = 0L)
        val journal = SettingsMemoryCaptureJournal(settings)
        observer.journal = journal
        observer.onSessionStarted(handle, request)
        val half = "q".repeat(SESSION_SHARD_THRESHOLD_CHARS / 2)
        val pieces = (1..5).map { "SHARDPIECE$it $half END$it" }
        pieces.forEach { observer.onSessionEvent(handle, com.hereliesaz.geministrator.providers.AgentEvent.Message(handle.providerRunId, it)) }
        assertTrue(store.read().episodes.isEmpty(), "nothing is consolidated before the session ends")
        assertEquals(2, journal.pending().keys.count { shardSession(it) != null })
        val held = journal.pending().getValue("run-shard")
        val snapshot = journal.pending()
        // Process death here: a fresh controller sends what the journal holds.
        val controller = MemoryLayerController(
            banks = MemoryBanks.inMemory(mapOf(WORKFLOW to store)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        assertEquals(1, controller.recoverCapturedSessions(), "one session, one envelope")
        assertEquals(1, store.read().episodes.size)
        assertEquals(pieces, store.read().episodes.single().chunks.map { it.text }.filter { it.startsWith("SHARDPIECE") }, "assembled in order")
        assertTrue(journal.pending().isEmpty())
        fun counts() = runBlocking { store.read().episodes.flatMap { e -> e.chunks.map { it.text } } }
        pieces.forEach { piece -> assertEquals(1, counts().count { it == piece }, "banked exactly once: ${piece.take(16)}") }
        // A crash after the queue took it but before the journal let go: the exact retry adds nothing.
        val episodesBefore = store.read().episodes.size
        journal.recordAll(snapshot)
        controller.recoverCapturedSessions()
        assertEquals(episodesBefore, store.read().episodes.size)
        pieces.forEach { piece -> assertEquals(1, counts().count { it == piece }) }
    }
}
