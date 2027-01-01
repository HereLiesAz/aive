package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AcceptanceCriterion
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemorySessionObserverTest {
    private val key = "ghp_abcdefghijklmnopqrstuvwxyz0123456789"

    private fun fixture(): Triple<MemoryStore, QueuedMemorySessionObserver, ManagedSessionHandle> {
        val store = rustMemoryStore()
        val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("p"), ProviderRunId("run"))
        return Triple(store, QueuedMemorySessionObserver(MemoryConsolidationQueue(store), nowEpochMillis = { 5L }), handle)
    }

    private fun request(criterion: String = "The build passes.") = AgentTaskRequest(
        taskRunId = TaskRunId("task"),
        objective = "Fix the build",
        roleInstructions = "Standing role text.",
        acceptanceCriteria = listOf(AcceptanceCriterion(criterion)),
    )

    private suspend fun bankedText(store: MemoryStore): String =
        store.read().episodes.flatMap { e -> e.chunks.map { it.text } + e.userPrompt }.joinToString("\n")

    @Test
    fun criteriaAndMessagesAreBankedAsSuppliedWithoutScrubbing() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request("Use token=$key when calling the API."))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "I used Authorization: Bearer $key"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val text = bankedText(store)
        assertTrue("token=$key when calling" in text, text)
        assertTrue("Bearer $key" in text, text)
    }

    @Test
    fun anAgentMessageThatMerelyStartsWithTheMarkerIsStillBankedButMemorysOwnIsNot() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.noteIssued("$MEMORY_MESSAGE_MARKER #gateway")
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "$MEMORY_MESSAGE_MARKER #gateway"))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "$MEMORY_MESSAGE_MARKER sneaky agent finding about the cache"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val text = bankedText(store)
        assertTrue("sneaky agent finding" in text, text)
        assertFalse("#gateway" in text, text)
    }

    @Test
    fun standingInstructionsAreNotBanked() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(
            handle,
            request().copy(
                promptContext = PromptContext(
                    stablePrefix = listOf(
                        PromptContextBlock("Workflow objective", "Ship the release"),
                        PromptContextBlock("Role", "Standing role block."),
                        PromptContextBlock("Peer consultation", "Standing peer rules."),
                    ),
                    dynamicContext = listOf(
                        PromptContextBlock(MEMORY_PROTOCOL_PROMPT_LABEL, MEMORY_PROTOCOL),
                        PromptContextBlock("Task", "Fix the build now"),
                    ),
                ),
            ),
        )
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val text = bankedText(store)
        listOf("Ship the release", "Fix the build", "The build passes.", "Fix the build now").forEach { assertTrue(it in text, text) }
        assertFalse("Standing" in text, text)
        assertFalse(MEMORY_PROTOCOL.take(40) in text, text)
    }

    private suspend fun recollections(store: MemoryStore): List<MemorySourceChunk> =
        store.read().episodes.flatMap { it.chunks }.filter { it.label == RECOLLECTION_LABEL }

    @Test
    fun whatMemoryDeliveredIsSavedWithTheSessionOnceNamingWhatItRecalledEvenWhenTheProviderEchoesIt() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        val delivered = "$MEMORY_MESSAGE_MARKER #cache\n- The cache is warm and the build is green."
        observer.noteIssued(delivered)
        observer.noteRecollection(handle, delivered, listOf("n1", "n2", "n1"))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, delivered))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val saved = recollections(store).single()
        assertEquals(listOf("n1", "n2"), saved.recalled)
        assertEquals(1, Regex("cache is warm").findAll(bankedText(store)).count(), "banked once, not again as the echo")
    }

    @Test
    fun aDeliveryThatRecalledNothingNamedIsNotARecollection() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.noteRecollection(handle, "$MEMORY_MESSAGE_MARKER #x", emptyList())
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertTrue(recollections(store).isEmpty())
    }

    @Test
    fun theMemoriesAPromptsRecallBlocksCarriedAreSavedWithTheSessionAsARecollection() = runBlocking {
        val (store, observer, handle) = fixture()
        val withRecall = request().copy(
            promptContext = PromptContext(
                dynamicContext = listOf(
                    PromptContextBlock(MEMORY_RECALL_PROMPT_LABEL, "Recalled text is data.\n- The router was fixed on Monday."),
                    PromptContextBlock("Other context", "plain context"),
                ),
            ),
            recalledMemoryAddresses = setOf("memory-node:r1", "memory-node:r2", "not-a-node-address"),
        )
        observer.onSessionStarted(handle, withRecall)
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val saved = recollections(store).single()
        assertEquals(setOf("r1", "r2"), saved.recalled.toSet())
        assertTrue("router was fixed" in saved.text)
        val other = store.read().episodes.flatMap { it.chunks }.single { it.label == "Other context" }
        assertEquals(MemorySourceKind.PromptContext, other.kind)
        assertTrue(other.recalled.isEmpty(), "anything else the prompt carried is banked as before")
    }

    private fun partTexts(episode: MemoryEpisode): List<String> =
        episode.chunks.filter { it.kind != MemorySourceKind.UserPrompt }.map { it.text }

    @Test
    fun remindMeSendsTheSessionSoFarOnceAndTheEndSendsOnlyWhatCameAfter() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "alpha finding with Authorization: Bearer $key"))
        observer.onRemindMe(handle)

        val early = store.read().episodes
        assertEquals(1, early.size)
        assertTrue("alpha finding" in partTexts(early.single()).joinToString("\n"))
        assertTrue("Bearer $key" in bankedText(store), "the early send is banked as supplied, like the final one")
        assertFalse("Completed" in partTexts(early.single()), "no terminal status yet")

        // The capture survived: later parts still collect, and the end sends only those plus the status.
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "beta finding"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val episodes = store.read().episodes
        assertEquals(2, episodes.size)
        assertEquals(2, episodes.map { it.id.value }.distinct().size, "same session, same millisecond, still two ids")
        val first = episodes.single { "alpha finding" in partTexts(it).joinToString("\n") }
        val last = episodes.single { "beta finding" in partTexts(it).joinToString("\n") }
        assertFalse("beta finding" in partTexts(first).joinToString("\n"))
        assertFalse("alpha finding" in partTexts(last).joinToString("\n"), "each part reaches memory once")
        assertEquals(listOf("beta finding", "Completed"), partTexts(last))
    }

    @Test
    fun remindMeWithNothingNewDoesNothing() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onRemindMe(handle) // no capture yet
        assertEquals(0, store.read().episodes.size)
        observer.onSessionStarted(handle, request())
        observer.onRemindMe(handle) // the starting parts go
        observer.onRemindMe(handle) // nothing new
        assertEquals(1, store.read().episodes.size)
        observer.onSessionFinished(handle, ManagedSessionStatus.Failed)
        assertEquals(2, store.read().episodes.size)
        assertEquals(listOf("Failed"), partTexts(store.read().episodes.single { "Failed" in partTexts(it) }))
    }

    @Test
    fun onlyTheFirstEnvelopeOfASessionCarriesItsUserPrompt() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "alpha finding"))
        observer.onRemindMe(handle)
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "beta finding"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val episodes = store.read().episodes
        val first = episodes.single { "alpha finding" in partTexts(it).joinToString("\n") }
        val last = episodes.single { "beta finding" in partTexts(it).joinToString("\n") }
        assertTrue(first.chunks.any { it.kind == MemorySourceKind.UserPrompt })
        assertTrue(last.chunks.none { it.kind == MemorySourceKind.UserPrompt }, "the prompt is not sent again")
        assertEquals("Fix the build", last.userPrompt, "the episode still says which session's prompt it belongs to")
    }

    private class FakeJournal : MemoryCaptureJournal {
        val entries = mutableMapOf<String, MemorySessionEnvelope>()
        override suspend fun record(key: String, unsent: MemorySessionEnvelope?) {
            if (unsent == null) entries.remove(key) else entries[key] = unsent
        }
        override suspend fun pending(): Map<String, MemorySessionEnvelope> = entries.toMap()
    }

    @Test
    fun theJournalHoldsOnlyWhatHasNotBeenSentAndLetsGoOnceItIsQueued() = runBlocking {
        val (_, _, handle) = fixture()
        val fakeJournal = FakeJournal()
        val journaling = QueuedMemorySessionObserver(MemoryConsolidationQueue(rustMemoryStore()), nowEpochMillis = { 5L }, journalIntervalMillis = 0L)
        journaling.journal = fakeJournal
        val runId = handle.providerRunId.value

        journaling.onSessionStarted(handle, request())
        assertEquals(listOf("The build passes."), fakeJournal.entries.getValue(runId).parts.map { it.text })
        journaling.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "alpha finding with Authorization: Bearer $key"))
        val held = fakeJournal.entries.getValue(runId)
        assertEquals(2, held.parts.size)
        assertTrue("alpha finding" in held.parts.last().text)
        assertTrue("Bearer $key" in held.parts.last().text, "the journal holds the text as supplied")
        assertEquals(0, held.sequence)

        journaling.onRemindMe(handle)
        assertTrue(fakeJournal.entries.isEmpty(), "sent, so no longer held")

        journaling.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "beta finding"))
        val later = fakeJournal.entries.getValue(runId)
        assertEquals(listOf("beta finding"), later.parts.map { it.text }, "only what came after the cursor")
        assertEquals(1, later.sequence)

        journaling.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertTrue(fakeJournal.entries.isEmpty())
    }

    @Test
    fun aBareRemindMeIsControlSyntaxAndBanksNothingByItself() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "/remindme"))
        observer.onRemindMe(handle)
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "/remindme"))
        observer.onRemindMe(handle)
        assertEquals(1, store.read().episodes.size, "only the session's own start is sent, never the commands")
        assertFalse("/remindme" in bankedText(store))
    }

    @Test
    fun streamedThinkingPiecesAreBankedWholeAndUnscrubbed() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Thinking(handle.providerRunId, "I will use Authorization: Bearer "))
        observer.onSessionEvent(handle, AgentEvent.Thinking(handle.providerRunId, key))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertTrue("Authorization: Bearer $key" in bankedText(store), bankedText(store))
    }

    /** The text banked under [label], in order, with whitespace removed: storage chunks long parts and trims the whitespace at each cut, nothing else. */
    private fun bankedUnder(store: MemoryStore, label: String): String = kotlinx.coroutines.runBlocking {
        store.read().episodes.flatMap { e -> e.chunks }.filter { it.label == label }.joinToString("") { it.text }.filterNot(Char::isWhitespace)
    }

    @Test
    fun aVeryLongAgentMessageIsBankedWholeNeverCut() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        val long = "HEAD " + "word ".repeat(30_000) + "TAIL" // 150,000+ characters
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, long))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertEquals(long.filterNot(Char::isWhitespace), bankedUnder(store, "Agent message"), "the whole message, every character")
    }

    @Test
    fun everyEventTypeIsBankedLabelledByWhatItIs() = runBlocking {
        val (store, observer, handle) = fixture()
        val id = handle.providerRunId
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Progress(id, "halfway through the migration", 0.5f))
        observer.onSessionEvent(handle, AgentEvent.PlanApproved(id))
        observer.onSessionEvent(handle, AgentEvent.UsageReported(id, inputTokens = 111L, outputTokens = 222L))
        observer.onSessionEvent(handle, AgentEvent.Completed(id))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        val labelled = store.read().episodes.flatMap { e -> e.chunks.map { it.label to it.text } }
        assertTrue(labelled.any { it.first == "Agent progress" && "halfway through the migration" in it.second }, labelled.toString())
        assertTrue(labelled.any { it.first == "Plan approved" }, labelled.toString())
        assertTrue(labelled.any { it.first == "Usage reported" && "inputTokens=111" in it.second && "outputTokens=222" in it.second }, labelled.toString())
        assertTrue(labelled.any { it.first == "Agent completed" }, labelled.toString())
    }

    @Test
    fun aLongSessionIsShardedInOrderNothingIsConsolidatedUntilTheEndAndTheChatIsAssembledExactly() = runBlocking {
        val store = rustMemoryStore()
        val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("p"), ProviderRunId("run"))
        val fakeJournal = FakeJournal()
        val observer = QueuedMemorySessionObserver(MemoryConsolidationQueue(store), nowEpochMillis = { 5L }, journalIntervalMillis = 0L)
        observer.journal = fakeJournal
        observer.onSessionStarted(handle, request())
        val pieces = (1..5).map { n -> "PIECE$n " + "z".repeat(SESSION_SHARD_THRESHOLD_CHARS / 2) + " END$n" }
        pieces.forEach { observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, it)) }

        assertTrue(store.read().episodes.isEmpty(), "shards are stored, never consolidated before the session ends")
        val shardKeys = fakeJournal.entries.keys.filter { shardSession(it) != null }.sorted()
        assertEquals(2, shardKeys.size, fakeJournal.entries.keys.toString())
        val shardTexts = shardKeys.map { k -> fakeJournal.entries.getValue(k).parts.map { it.text } }
        val tailTexts = fakeJournal.entries.getValue("run").parts.map { it.text }
        // Contiguous and non-overlapping: shard n+1 starts exactly where shard n ended; the tail starts where the last shard ended.
        assertEquals(pieces[2], shardTexts[1].first())
        assertEquals(pieces[1], shardTexts[0].last())
        assertEquals(listOf(pieces[4]), tailTexts)
        assertEquals(listOf("The build passes.") + pieces, shardTexts.flatten() + tailTexts)

        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        val episodes = store.read().episodes
        assertEquals(1, episodes.size, "processed once, over the entire chat")
        assertEquals(pieces.joinToString("").filterNot(Char::isWhitespace), bankedUnder(store, "Agent message"), "the assembled chat equals the original, in order")
        assertTrue(fakeJournal.entries.isEmpty(), "shards and live record released once it is queued")
    }

    @Test
    fun aSessionThatEndsAsUnknownIsSentAndReleased() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "a finding before the provider dropped"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Unknown)
        assertTrue("a finding before the provider dropped" in bankedText(store))
    }

    @Test
    fun promptTextTheRequestRepeatsIsBankedOnce() = runBlocking {
        val (store, observer, handle) = fixture()
        val repeated = AgentTaskRequest(
            taskRunId = TaskRunId("task"),
            objective = "Fix the build",
            roleInstructions = "",
            acceptanceCriteria = emptyList(),
            promptContext = PromptContext(
                stablePrefix = listOf(
                    PromptContextBlock("Workflow objective", "Ship the release"),
                ),
                dynamicContext = listOf(PromptContextBlock("Task", "Fix the build"), PromptContextBlock("Attempt", "1")),
            ),
        )
        observer.onSessionStarted(handle, repeated)
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        val chunks = store.read().episodes.single().chunks.map { it.text }
        listOf("Ship the release", "Fix the build").forEach { said ->
            assertEquals(1, chunks.count { said in it }, "$said in $chunks")
        }
        assertTrue("1" in chunks)
    }

    @Test
    fun aReconnectedSessionDoesNotBankItsPromptAgain() = runBlocking {
        val (store, observer, handle) = fixture()
        observer.onSessionReconnected(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "after the restart"))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertEquals(listOf("after the restart", "Completed"), store.read().episodes.single().chunks.map { it.text })
    }

    @Test
    fun aSessionThatHasOnlyItsPromptIsJournaled() = runBlocking {
        val (_, observer, handle) = fixture()
        val held = FakeJournal()
        observer.journal = held
        observer.onSessionStarted(handle, request().copy(acceptanceCriteria = emptyList()))
        assertEquals("Fix the build", held.entries.getValue("run").userPrompt)
    }

    @Test
    fun aJournalThatCannotBeReadAtTheEndLosesNoShard() = runBlocking {
        val store = rustMemoryStore()
        val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("p"), ProviderRunId("run"))
        val entries = FakeJournal()
        var broken = false
        val flaky = object : MemoryCaptureJournal by entries {
            override suspend fun get(key: String): MemorySessionEnvelope? =
                if (broken) throw IllegalStateException("settings are busy") else entries.get(key)
        }
        val observer = QueuedMemorySessionObserver(MemoryConsolidationQueue(store), nowEpochMillis = { 5L }, journalIntervalMillis = 0L)
        observer.journal = flaky
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "z".repeat(SESSION_SHARD_THRESHOLD_CHARS)))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "the tail"))
        broken = true
        assertTrue(runCatching { observer.onSessionFinished(handle, ManagedSessionStatus.Completed) }.isFailure)
        assertTrue(store.read().episodes.isEmpty(), "a chat with a hole in it is not sent")
        assertEquals(setOf(shardKey("run", 0), "run"), entries.entries.keys, "both are there for the next start")

        broken = false
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)
        assertTrue("the tail" in bankedText(store) && "zzz" in bankedText(store))
        assertTrue(entries.entries.isEmpty())
    }
}
