package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryCueWatcherTest {
    @Test
    fun explicitTagsAndTheRecallPhraseAreDeliberate() = runBlocking {
        val triggers = MemoryCueWatcher().read("Checking #gradle-cache before PR #123. Let me see what I remember about the release signing.")
        assertEquals(
            listOf(MemoryRecallTrigger.Explicit("gradle cache"), MemoryRecallTrigger.Phrase("the release signing")),
            triggers.filter { it.deliberate },
        )
    }

    @Test
    fun echoingAJustOfferedCueFollowsIt() = runBlocking {
        val watcher = MemoryCueWatcher()
        watcher.offered(listOf("rollback"))
        assertTrue(MemoryRecallTrigger.Echo("rollback") in watcher.read("A rollback might be safer here."))
        // Long after the cue, the same word is no longer an echo.
        watcher.read(List(60) { "filler$it" }.joinToString(" "))
        assertTrue(watcher.read("rollback again").none { it is MemoryRecallTrigger.Echo })
    }

    @Test
    fun aWordUsedTwiceCallsItUpHoweverCommonItIs() = runBlocking {
        val common: suspend (String) -> Boolean = { it == "build" }
        val doubled = MemoryCueWatcher().read("The build failed, so the build must be rerun.", common)
        assertTrue(MemoryRecallTrigger.Doubled("build") in doubled, "$doubled")
        val watcher = MemoryCueWatcher()
        watcher.offered(listOf("build"))
        assertTrue(MemoryRecallTrigger.Echo("build") in watcher.read("A build might be safer here.", common))
    }

    @Test
    fun aTagInTheAgentsThoughtRecallsSummariesAndFallsBackToTheNextTurn() = runBlocking {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1",
                // agent-1 runs outside any workflow, so its session is its own workflow.
                workflowRunId = "session:agent-1",
                userPrompt = "Move the memory store off JSON settings.",
                parts = listOf(
                    MemorySessionPart(
                        MemorySourceKind.AgentNote,
                        "Agent",
                        "We decided to replace SettingsMemoryStore with an append-only log in MemoryLog.kt because every commit re-encoded the snapshot.",
                    ),
                ),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("session:agent-1" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.drain()
        val handle = ManagedSessionHandle(TaskRunId("agent-1"), AgentProviderId("p"), ProviderRunId("r"))
        controller.observer.onSessionStarted(handle, AgentTaskRequest(TaskRunId("agent-1"), "Continue", "", emptyList()))
        val sent = mutableListOf<String>()
        controller.observer.onSessionEvent(handle, AgentEvent.Thinking(ProviderRunId("r"), "Now about #SettingsMemoryStore and its storage.")) {
            sent += it
            ProviderActionResult.Rejected("no mid-session messages")
        }
        val recall = sent.single()
        assertTrue(recall.startsWith(MEMORY_MESSAGE_MARKER) && "#settingsmemorystore" in recall, recall)
        assertTrue("append-only log" in recall, recall)

        // Rejected mid-session: it arrives with the next turn, under the protocol block.
        val request = AgentTaskRequest(TaskRunId("agent-1"), "Continue", "", emptyList())
        val blocks = controller.promptContextProvider.recallFor(request, MemoryQueryPlan(emptyList(), enoughEvidence = false)).blocks
        assertEquals("Memory protocol", blocks.first().label)
        assertTrue(blocks.any { it.label == "Recalled on request" && "append-only log" in it.content }, "$blocks")
        // The protocol is starting context only; later prompts and cue clouds do not repeat it.
        val later = controller.promptContextProvider.recallFor(request, MemoryQueryPlan(emptyList(), enoughEvidence = false)).blocks
        assertTrue(later.none { it.label == "Memory protocol" }, "$later")
        controller.observer.onSessionEvent(handle, AgentEvent.Thinking(ProviderRunId("r"),
            "What do I remember about SettingsMemoryStore?")) { ProviderActionResult.Rejected("no mid-session messages") }
        val fresh = controller.promptContextProvider.recallForNewSession(request, MemoryQueryPlan(emptyList(), enoughEvidence = true))
        assertTrue(fresh.blocks.any { it.label == "Memory protocol" })
        assertTrue(fresh.blocks.none { it.label == "Recalled on request" })
    }

    @Test
    fun lingeringOnATagGoesDeeperAndNeverChangesAStoredMemory() = runBlocking {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1",
                workflowRunId = "session:agent-1",
                userPrompt = "Move the memory store off JSON settings.",
                parts = listOf(
                    MemorySessionPart(
                        MemorySourceKind.AgentNote,
                        "Agent",
                        "We decided to replace SettingsMemoryStore with an append-only log in MemoryLog.kt because every commit re-encoded the snapshot.",
                    ),
                ),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("session:agent-1" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.drain()
        val before = store.read()
        val handle = ManagedSessionHandle(TaskRunId("agent-1"), AgentProviderId("p"), ProviderRunId("r"))
        controller.observer.onSessionStarted(handle, AgentTaskRequest(TaskRunId("agent-1"), "Continue", "", emptyList()))
        val sent = mutableListOf<String>()
        // Four follows of the same tag: gist, key phrases, finer summaries, then what they were condensed from.
        repeat(4) {
            controller.observer.onSessionEvent(handle, AgentEvent.Thinking(ProviderRunId("r"), "Back to #SettingsMemoryStore and its storage.")) {
                sent += it
                ProviderActionResult.Accepted
            }
        }
        assertTrue(sent.first().startsWith(MEMORY_MESSAGE_MARKER) && "append-only log" in sent.first(), sent.first())
        // Each follow is recorded at the level it brought back: a summary first, then deeper, never shallower.
        val levels = controller.deliveries().filter { it.level > MemoryDeliveryLevel.Tag }.map { it.level }
        assertEquals(MemoryDeliveryLevel.Gist, levels.first(), "$levels")
        assertTrue(levels.last() > levels.first(), "$levels")
        assertEquals(levels.sorted(), levels)
        assertEquals(before, store.read(), "surfacing writes nothing to a stored memory")
    }

    @Test
    fun userPromptsDrawACueCloudToo() = runBlocking {
        val store = rustMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1",
                workflowRunId = "wf-keys",
                userPrompt = "Fix the keystore signing for the release build.",
                parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote, "Agent", "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD.")),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-keys" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.drain()
        controller.setDefaultAttentionLevel(1f)
        // A message typed into a running session carries its cloud.
        val handle = ManagedSessionHandle(TaskRunId("agent-2"), AgentProviderId("p"), ProviderRunId("r"))
        controller.observer.onSessionStarted(
            handle,
            AgentTaskRequest(TaskRunId("agent-2"), "Release", "", emptyList(), orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf-keys"))),
        )
        val annotated = controller.observer.annotateUserMessage(handle, "What happened with the keystore?")
        assertTrue(annotated.startsWith("What happened with the keystore?") && "$MEMORY_MESSAGE_MARKER #" in annotated, annotated)
        // The task prompt carries one in its starting context.
        val request = AgentTaskRequest(
            TaskRunId("agent-3"), "Check the keystore signing", "", emptyList(),
            orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf-keys")),
        )
        val blocks = controller.promptContextProvider.recallFor(request, MemoryQueryPlan(emptyList(), enoughEvidence = false)).blocks
        assertTrue(blocks.any { it.label == "Memory" && it.content.startsWith("$MEMORY_MESSAGE_MARKER #") }, "$blocks")

        // A plan that says memory is not needed skips only the heavy grip, never the prompt's cue cloud.
        val gatedOff = MemoryQueryPlan(
            listOf(com.hereliesaz.geministrator.orchestration.MemoryQuerySpec("keystore", com.hereliesaz.geministrator.orchestration.MemoryResolution.Summary, "TEST")),
            enoughEvidence = true,
        )
        val gatedRequest = AgentTaskRequest(
            TaskRunId("agent-4"), "Check the keystore signing", "", emptyList(),
            orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("wf-keys")),
        )
        val gated = controller.promptContextProvider.recallFor(gatedRequest, gatedOff).blocks
        assertTrue(gated.any { it.label == "Memory" && it.content.startsWith("$MEMORY_MESSAGE_MARKER #") }, "$gated")
        assertTrue(gated.none { it.label == "Relevant memory" || it.label == "Memory timeline" }, "$gated")
    }
}
