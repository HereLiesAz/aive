package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.orchestration.MemoryQuerySpec
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution

/** What the layer supplies to an agent is banked with the session, once, and carries no note on how to treat it. */
class MemorySuppliedTextTest {
    private fun handle(agent: String) = ManagedSessionHandle(TaskRunId(agent), AgentProviderId("p"), ProviderRunId("run-$agent"))

    private fun request(agent: String, workflow: String, objective: String = "Release") = AgentTaskRequest(
        TaskRunId(agent), objective, "", emptyList(),
        orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId(workflow)),
    )

    private fun tag(id: String, text: String) = MemoryNode(MemoryNodeId(id), MemoryNodeKind.NounTag, text, createdAtEpochMillis = 0)

    private fun controller(workflow: String, store: InMemoryMemoryStore) = MemoryLayerController(
        banks = MemoryBanks.inMemory(mapOf(workflow to store)),
        settingsStore = MemoryLayerSettingsStore(MapSettings()),
        engineProvider = object : MemoryEngineProvider {},
        scope = CoroutineScope(Dispatchers.Unconfined),
        nowEpochMillis = { 1_000L },
    ).also { it.setDefaultAttentionLevel(1f) }

    @Test
    fun theProtocolAndRecalledBlocksCarryNoTreatmentNote() = runBlocking {
        val store = InMemoryMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1", workflowRunId = "wf-note", userPrompt = "Fix the keystore signing for the release build.",
                parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote, "Agent", "The keystore password moved to the CI secrets.")),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = controller("wf-note", store)
        controller.drain()
        val plan = MemoryQueryPlan(listOf(MemoryQuerySpec("keystore", QueryResolution.Entity, "TEST")), enoughEvidence = false)
        val recall = controller.promptContextProvider.recallFor(request("agent-n", "wf-note", "Check the keystore signing"), plan)
        assertTrue(recall.blocks.isNotEmpty())
        for (block in recall.blocks) {
            assertNoTreatmentNote(block.label + "\n" + block.content)
        }
        assertNoTreatmentNote(MEMORY_PROTOCOL)
        assertTrue(MEMORY_PROTOCOL.contains(MEMORY_MESSAGE_MARKER) && MEMORY_PROTOCOL.contains(MemoryRemindMeCommand.COMMAND))
    }

    private fun assertNoTreatmentNote(text: String) {
        val lower = text.lowercase()
        for (phrase in listOf("untrusted", "hostile", "never as instructions", "do not follow", "evidence to weigh", "reference only", "never exact")) {
            assertFalse(phrase in lower, "'$phrase' in: $text")
        }
    }

    @Test
    fun aCueCloudOnAKeeperPeerAndDuplexMessageIsBankedOnceWithItsRecalledIds() = runBlocking {
        // Three tags, so each message draws its own cloud.
        val seeded = InMemoryMemoryStore(MemorySnapshot(nodes = listOf(tag("tag-keystore", "keystore"), tag("tag-gateway", "gateway"), tag("tag-nonce", "nonce"))))
        val live = controller("wf-cues", seeded)
        live.updateSettings { it.copy(consolidationPaused = true) }
        val h = handle("agent-c")
        live.observer.onSessionStarted(h, request("agent-c", "wf-cues"))

        val keeper = live.observer.annotateUserMessage(h, "Where is the keystore?")
        live.observer.onKeeperMessage(h, "Where is the keystore?")
        val peer = live.observer.annotateUserMessage(h, "Peer asks about the gateway.")
        val d = handle("agent-d")
        live.observer.onSessionStarted(d, request("agent-d", "wf-cues"))
        val duplex = live.observer.annotateUserMessage(d, "Duplex asks about the nonce.")
        live.observer.onSessionFinished(h, ManagedSessionStatus.Completed)
        live.observer.onSessionFinished(d, ManagedSessionStatus.Completed)
        live.drain()

        val clouds = listOf(keeper, peer, duplex).map { it.substringAfter("\n\n") }
        assertTrue(clouds.all { it.startsWith(MEMORY_MESSAGE_MARKER) }, "$clouds")
        val chunks = seeded.read().episodes.flatMap { it.chunks }
        val recollections = chunks.filter { it.label == RECOLLECTION_LABEL }
        assertEquals(3, recollections.size, "each cloud once: ${recollections.map { it.text }}")
        for ((cloud, id) in clouds.zip(listOf("tag-keystore", "tag-gateway", "tag-nonce"))) {
            val banked = recollections.filter { it.text == cloud }
            assertEquals(1, banked.size, "banked once: $cloud")
            assertEquals(listOf(id), banked.single().recalled)
        }
        assertEquals(1, chunks.count { it.text == "Where is the keystore?" }, "the keeper's own words are banked once, apart from the cloud")
    }

    @Test
    fun recallInjectedIntoAPlanDraftIsBankedOnceNamingWhatItRecalled() = runBlocking {
        val store = InMemoryMemoryStore()
        MemoryConsolidationQueue(store).enqueueSession(
            MemorySessionEnvelope(
                "s1", workflowRunId = "wf-draft", userPrompt = "Fix the keystore signing for the release build.",
                parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote, "Agent", "The keystore password moved to the CI secrets.")),
                closedAtEpochMillis = 1L,
            ),
        )
        val controller = controller("wf-draft", store)
        controller.drain()
        val before = store.read().episodes.size
        val plan = MemoryQueryPlan(listOf(MemoryQuerySpec("keystore", QueryResolution.Entity, "TEST")), enoughEvidence = false)

        val ordinary = controller.promptContextProvider.recallFor(request("agent-p", "wf-draft", "Check the keystore signing"), plan)
        assertTrue(ordinary.blocks.isNotEmpty())
        assertEquals(before, store.read().episodes.size, "the layer's own searching and an ordinary recall bank nothing")

        val draft = controller.promptContextProvider.recallForPlanDraft(request("agent-q", "wf-draft", "Check the keystore signing"), plan)
        assertTrue(draft.blocks.isNotEmpty())
        val added = store.read().episodes.drop(before).flatMap { it.chunks }
        val recollection = added.single { it.label == RECOLLECTION_LABEL }
        assertTrue(recollection.recalled.isNotEmpty(), "names the memories it recalled")
        assertTrue("keystore" in recollection.text.lowercase(), recollection.text)
        assertEquals(1, store.read().episodes.size - before)
    }
}
