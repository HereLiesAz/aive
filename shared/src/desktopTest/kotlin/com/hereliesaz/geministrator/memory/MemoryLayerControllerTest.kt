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
        store: MemoryStore = rustMemoryStore(),
        provider: MemoryEngineProvider = object : MemoryEngineProvider {},
        advancing: Boolean = false,
        pause: suspend (Long) -> Unit = {},
    ): MemoryLayerController {
        var clock = 1_000L
        return MemoryLayerController(
            banks = rustMemoryBanks(mapOf(WORKFLOW to store)),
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
        val store = rustMemoryStore()
        store.bank("a", "Replace the settings store with SQLDelight because commits re-encode everything.")
        val controller = controller(store)
        controller.drain()
        assertTrue(store.read().queue.all { it.status == MemoryQueueStatus.Complete })
        assertEquals(emptyList(), controller.queue.value, "nothing is left to do")
        val memories = controller.memories(WORKFLOW, limit = Int.MAX_VALUE)
        assertEquals(store.read().nodes.filter { it.kind.isClerkMemory }.mapTo(hashSetOf()) { it.id }, memories.mapTo(hashSetOf()) { it.id })
        assertTrue(memories.isNotEmpty())
        assertEquals(null, controller.activity.value.working)
        val last = controller.activity.value.last
        assertTrue(last is MemoryConsolidationResult.Completed, "the drain ended cleanly: $last")
    }

    @Test
    fun aHeldDrainDoesNotConsolidate() = runBlocking {
        val store = rustMemoryStore()
        store.bank("a", "Something worth remembering about the gradle build.")
        val controller = controller(store)
        controller.drainHeld = true
        controller.drain()
        assertTrue(store.read().queue.single().status != MemoryQueueStatus.Complete)
    }

    @Test
    fun habitApprovalsAndTemplatesSurviveChangesToSettings() = runBlocking {
        val ledger = com.hereliesaz.geministrator.memory.procedural.HabitReplayLedger()
        ledger.approveContinuedUse("deployment:staging")
        ledger.recordSource(
            com.hereliesaz.geministrator.memory.procedural.ReplaySourceRun(
                "w", "t", 1, "writer", com.hereliesaz.geministrator.memory.procedural.ReplayInputs("Write note", listOf("short")),
                "Research", "Note", 10, 5, 1L,
            ),
        )
        val before = ledger.state.value
        MemoryRuntimeBridge.replayLedger = ledger
        try {
            val controller = controller()
            controller.updateSettings { it.copy(attentionLevel = 0.5f) }
            assertEquals(0.5f, controller.settings.value.attentionLevel)
            assertEquals(before, ledger.state.value)
            assertTrue(ledger.isContinuedUseApproved("deployment:staging"))
        } finally {
            MemoryRuntimeBridge.replayLedger = null
        }
    }

    @Test
    fun aFailingClerkIsAskedAgainAfterAGrowingWaitThatHonoursRetryAfter() = runBlocking {
        val store = rustMemoryStore()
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
    fun aParkedEntryWaitsUntilItIsRetriedAndThenBecomesMemory() = runBlocking {
        val store = rustMemoryStore()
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
        val waiting = store.read().queue.associateBy { it.id }
        assertEquals(MemoryQueueStatus.Complete, waiting.getValue(parked[0].id).status)
        assertEquals(MemoryQueueStatus.Failed, waiting.getValue(parked[1].id).status, "a chat that failed is kept to be tried again")
        controller.retryAllParked()
        controller.drain()
        assertTrue(store.read().queue.all { it.status == MemoryQueueStatus.Complete })
    }

    /** A store that banks one more episode right after the first read, as a deposit landing mid-operation would. */
    private class DepositingStore(val inner: MemoryStore, val deposit: suspend () -> Unit) : MemoryStore {
        var fired = true
        override suspend fun read(): MemorySnapshot = inner.read().also {
            if (!fired) { fired = true; deposit() }
        }
        override suspend fun commit(expectedRevision: Long, mutation: MemoryStoreMutation) = inner.commit(expectedRevision, mutation)
    }

    @Test
    fun anEpisodeBankedWhileImportingIsNotLost() = runBlocking {
        val source = rustMemoryStore()
        source.bank("b", "A memory from somewhere else.")
        val exported = controller(source).also { it.drain() }.exportJson()
        val inner = rustMemoryStore()
        inner.bank("a", "The gradle build fails on Windows because of path length.")
        controller(inner).drain()
        val depositing = DepositingStore(inner) { inner.bank("late", "A late deposit that must survive importing.") }
        val controller = controller(depositing)
        controller.selectBank(WORKFLOW)
        depositing.fired = false
        controller.importJson(exported)
        val after = inner.read()
        assertTrue(after.episodes.any { it.sourceSessionId == "late" }, "the deposit made during importing was lost")
        assertTrue(after.episodes.any { it.sourceSessionId == "a" })
        assertTrue(after.episodes.any { it.sourceSessionId == "b" })
        assertEquals(3, after.episodes.size)
    }

    @Test
    fun anImportAddsWhatIsNewOnceAndDiscardsWhatMatches() = runBlocking {
        val store = rustMemoryStore()
        store.bank("a", "An export brought back over itself adds nothing.")
        val controller = controller(store)
        controller.drain()
        val held = store.read()

        controller.importJson(controller.exportJson())
        assertEquals(held.episodes, store.read().episodes)
        assertEquals(held.nodes.size, store.read().nodes.size)
        assertEquals(held.edges.size, store.read().edges.size)

        val other = rustMemoryStore()
        other.bank("b", "Something this bank has never heard.")
        val theirs = controller(other).also { it.drain() }.exportJson()
        controller.importJson(theirs)
        val once = store.read()
        assertEquals(2, once.episodes.size)
        assertTrue(once.episodes.containsAll(held.episodes))
        controller.importJson(theirs)
        assertEquals(once.episodes, store.read().episodes)
        assertEquals(once.nodes.size, store.read().nodes.size)
        assertEquals(once.edges.size, store.read().edges.size)
    }

    @Test
    fun partsLeftBehindByACrashAreSentOnceAtTheNextStart() = runBlocking {
        val settings = MapSettings()
        val store = rustMemoryStore()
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
            banks = rustMemoryBanks(mapOf(WORKFLOW to store)),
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
        val store = rustMemoryStore()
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
            banks = rustMemoryBanks(mapOf(WORKFLOW to store)),
            settingsStore = MemoryLayerSettingsStore(settings),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        fun banked() = runBlocking { store.read().episodes.flatMap { e -> e.chunks }.filter { it.label == "Agent message" }.joinToString("") { it.text }.filterNot(Char::isWhitespace) }
        assertEquals(1, controller.recoverCapturedSessions(), "one session, one envelope")
        assertEquals(1, store.read().episodes.size)
        assertEquals(pieces.joinToString("").filterNot(Char::isWhitespace), banked(), "assembled in order")
        assertTrue(journal.pending().isEmpty())
        // A crash after the queue took it but before the journal let go: the exact retry adds nothing.
        val episodesBefore = store.read().episodes.size
        journal.recordAll(snapshot)
        controller.recoverCapturedSessions()
        assertEquals(episodesBefore, store.read().episodes.size)
        assertEquals(pieces.joinToString("").filterNot(Char::isWhitespace), banked(), "still exactly once")
    }
}
