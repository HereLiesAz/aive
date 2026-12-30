package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.orchestration.MemoryQueryPlan
import com.hereliesaz.geministrator.orchestration.MemoryQuerySpec
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentOrchestrationContext
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.hereliesaz.geministrator.orchestration.MemoryResolution as QueryResolution

/** What recall delivers is recorded with where it came from and how large it was; recording changes nothing about recall. */
class MemoryDeliveryLedgerTest {
    private class World(val controller: MemoryLayerController, val stores: Map<String, MemoryStore>) {
        /** Where a memory stands to run "me": the innermost bank that holds it. */
        suspend fun originOf(nodeId: String): MemoryOrigin {
            val holders = stores.filter { (_, store) -> store.read().nodes.any { it.id.value == nodeId } }.keys
            return when {
                "me" in holders -> MemoryOrigin.Lineage
                "sibling" in holders -> MemoryOrigin.Project
                else -> MemoryOrigin.Outside
            }
        }
    }

    /** Run "me" and "sibling" in one project, "stranger" in another, each with its own note about the keystore. */
    private suspend fun world(): World {
        val notes = mapOf(
            "me" to "The keystore password moved to the CI secrets; signing reads KEYSTORE_PASSWORD.",
            "sibling" to "The keystore file is restored from a base64 secret before the release build signs.",
            "stranger" to "The keystore alias for the notarised installer is named after the old product.",
        )
        val stores = notes.keys.associateWith { rustMemoryStore() }
        notes.forEach { (bank, note) ->
            MemoryConsolidationQueue(stores.getValue(bank)).enqueueSession(
                MemorySessionEnvelope(
                    "s-$bank",
                    workflowRunId = bank,
                    userPrompt = "Fix the keystore signing for the release build.",
                    parts = listOf(MemorySessionPart(MemorySourceKind.AgentNote, "Agent", note)),
                    closedAtEpochMillis = 1L,
                ),
            )
        }
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(stores),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        )
        controller.registerWorkflow("me", "project-p")
        controller.registerWorkflow("sibling", "project-p")
        controller.registerWorkflow("stranger", "project-q")
        controller.drain()
        controller.setDefaultAttentionLevel(1f)
        return World(controller, stores)
    }

    private val handle = ManagedSessionHandle(TaskRunId("agent"), AgentProviderId("p"), ProviderRunId("run-agent"))

    private val request = AgentTaskRequest(
        TaskRunId("agent"), "Check the keystore signing", "", emptyList(),
        orchestrationContext = AgentOrchestrationContext(workflowRunId = WorkflowRunId("me")),
    )

    private val plan = MemoryQueryPlan(
        listOf(MemoryQuerySpec("keystore", QueryResolution.GranularEvidence, "TEST")),
        enoughEvidence = false,
    )

    /** The entry recall, then the session starting with what it built. */
    private suspend fun World.start(): MemoryPromptRecall {
        val recalled = controller.promptContextProvider.recallForNewSession(request, plan)
        controller.observer.onSessionStarted(handle, request.copy(promptContext = PromptContext(dynamicContext = recalled.blocks)))
        return recalled
    }

    @Test
    fun entryDeliveriesAreRecordedWithTheirOriginWhenTheSessionStartsWithThem(): Unit = runBlocking {
        val world = world()
        val recalled = world.controller.promptContextProvider.recallForNewSession(request, plan)
        assertTrue(world.controller.deliveries().isEmpty(), "Supplied is not yet delivered")
        world.controller.observer.onSessionStarted(handle, request.copy(promptContext = PromptContext(dynamicContext = recalled.blocks)))

        val records = world.controller.deliveries()
        val inBlocks = recalled.blockAddresses.flatten().map { it.removePrefix("memory-node:") }.toSet()
        assertTrue(inBlocks.isNotEmpty(), "${recalled.blocks}")
        assertTrue(records.map { it.nodeId }.containsAll(inBlocks), "$records")
        records.forEach { assertEquals(world.originOf(it.nodeId), it.origin, "$it") }
        assertTrue(records.none { it.origin == MemoryOrigin.Outside } && records.any { it.origin == MemoryOrigin.Lineage }, "$records")
        assertTrue(records.any { it.origin == MemoryOrigin.Project }, "$records")
        assertTrue(records.all { it.runId == "me" && it.taskRunId == "agent" })
        assertTrue(records.all { it.uptake == MemoryUptake.Unknown && it.outcome == MemoryDeliveryOutcome.Unknown })
        assertTrue(records.any { it.level > MemoryDeliveryLevel.Tag }, "$records")

        val counts = world.controller.deliveryCounts.value
        assertEquals(records.size.toLong(), counts.total)
        assertEquals(records.count { it.origin == MemoryOrigin.Outside }.toLong(), counts.outsideHeredity)
        assertEquals(records.count { it.origin != MemoryOrigin.Outside }.toLong(), counts.insideHeredity)
        MemoryDeliveryLevel.entries.forEach { level ->
            MemoryOrigin.entries.forEach { origin ->
                assertEquals(records.count { it.level == level && it.origin == origin }.toLong(), counts.at(level, origin), "$level $origin")
            }
        }
    }

    @Test
    fun aBlockThatContextPackingDroppedIsNotCounted(): Unit = runBlocking {
        val world = world()
        world.controller.promptContextProvider.recallForNewSession(request, plan)
        world.controller.observer.onSessionStarted(handle, request)
        assertTrue(world.controller.deliveries().isEmpty())
    }

    @Test
    fun theProviderReportAndTheSessionsEndAreAddedToTheRecords(): Unit = runBlocking {
        val world = world()
        world.start()
        world.controller.observer.onSessionEvent(
            handle,
            AgentEvent.UsageReported(ProviderRunId("run-agent"), deliveredArtifactIds = emptySet(), rendersPromptContextWhole = true),
        )
        world.controller.observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val records = world.controller.deliveries()
        assertTrue(records.isNotEmpty())
        assertTrue(records.all { it.uptake == MemoryUptake.Confirmed && it.outcome == MemoryDeliveryOutcome.Completed }, "$records")

        val rows = world.controller.recallCounts(0L, 1_000L)
        assertEquals(records.size.toLong(), rows.sumOf { it.count })
        assertTrue(rows.all { it.uptake == "confirmed" && it.outcome == "completed" }, "$rows")
        assertTrue(rows.any { it.origin == "project" } && rows.none { it.origin == "outside" }, "$rows")
        assertTrue(world.controller.recallCounts(1_000L, 2_000L).isEmpty(), "The window excludes its start")
    }

    @Test
    fun aFollowedTagIsMarkedAndTheDeeperPullIsItsOwnRecord(): Unit = runBlocking {
        val world = world()
        world.start()
        val before = world.controller.deliveries()
        assertTrue(before.any { it.level == MemoryDeliveryLevel.Tag }, "$before")

        // Each follow goes one level deeper, so the second finds what the entry cloud had not already shown.
        listOf("I should check the #keystore before signing.", "Back to the #keystore again.").forEach { thought ->
            world.controller.observer.onSessionEvent(handle, AgentEvent.Message(ProviderRunId("run-agent"), thought)) {
                ProviderActionResult.Accepted
            }
        }

        val after = world.controller.deliveries()
        val deeper = after.drop(before.size)
        assertTrue(deeper.any { it.level > MemoryDeliveryLevel.Tag }, "$after")
        deeper.forEach { assertEquals(world.originOf(it.nodeId), it.origin, "$it") }
        assertTrue(after.take(before.size).any { it.level == MemoryDeliveryLevel.Tag && it.uptake == MemoryUptake.Followed }, "$after")
    }

    @Test
    fun recordsOutliveOneSegmentAndAnUnreadableSegmentIsNeverWrittenOver(): Unit = runBlocking {
        val settings = MapSettings()
        val ledger = MemoryDeliveryLedger(settings, segmentSize = 2)
        fun delivery(node: String, origin: MemoryOrigin = MemoryOrigin.Lineage) =
            MemoryDelivery(1L, "run", "task", node, origin, MemoryDeliveryLevel.Phrase)

        val ids = ledger.append(listOf(delivery("a"), delivery("b"), delivery("c", MemoryOrigin.Outside)))
        ledger.update(listOf(ids[2]), uptake = MemoryUptake.Followed)
        ledger.update(listOf(ids[2]), uptake = MemoryUptake.Confirmed, outcome = MemoryDeliveryOutcome.Failed)
        assertEquals(listOf("a", "b", "c"), ledger.all().map { it.nodeId })
        assertEquals(MemoryUptake.Followed, ledger.all().last().uptake, "Uptake only rises")
        assertEquals(MemoryDeliveryOutcome.Failed, ledger.all().last().outcome)

        settings.putString("aive.memory.deliveries.v1.1", "not json")
        val reopened = MemoryDeliveryLedger(settings, segmentSize = 2)
        reopened.append(listOf(delivery("d")))
        assertEquals("not json", settings.getStringOrNull("aive.memory.deliveries.v1.1"))
        assertEquals(listOf("a", "b", "d"), reopened.all().map { it.nodeId })
        assertEquals(1, reopened.counts.value.unreadableSegments)
        assertEquals(3L, reopened.counts.value.total)
    }

    @Test
    fun recordsPastTheirTimeAreAddedUpAndEveryDeliveryIsStillCounted(): Unit = runBlocking {
        val settings = MapSettings()
        val day = 86_400_000L
        fun delivery(at: Long, node: String) = MemoryDelivery(at, "run", "task", node, MemoryOrigin.Lineage, MemoryDeliveryLevel.Phrase)
        val ledger = MemoryDeliveryLedger(settings, segmentSize = 2)
        val ids = ledger.append(listOf(delivery(1 * day, "a"), delivery(2 * day, "b")))
        ledger.update(listOf(ids[0]), outcome = MemoryDeliveryOutcome.Failed)
        ledger.append(listOf(delivery(3 * day, "c"), delivery(60 * day, "d")))
        ledger.append(listOf(delivery(61 * day, "e")))

        assertEquals(listOf("c", "d", "e"), ledger.all().map { it.nodeId }, "a segment goes when its newest record is old")
        assertTrue(!settings.hasKey("aive.memory.deliveries.v1.0"))
        ledger.update(listOf(ids[1]), uptake = MemoryUptake.Followed)
        for (seen in listOf(ledger, MemoryDeliveryLedger(settings, segmentSize = 2).also { it.load() })) {
            assertEquals(5L, seen.counts.value.total)
            assertEquals(0, seen.counts.value.unreadableSegments)
            assertEquals(5L, seen.recallCounts(0L, 61 * day).sumOf { it.count })
            assertEquals(1L, seen.recallCounts(0L, 2 * day).single { it.outcome == "failed" }.count)
            assertEquals(2L, seen.recallCounts(3 * day, 61 * day).sumOf { it.count })
        }

        // The app ended after the sum was written and before the segment went: it is not counted twice.
        settings.putString("aive.memory.deliveries.v1.0", settings.getStringOrNull("aive.memory.deliveries.v1.1")!!)
        settings.remove("aive.memory.deliveries.v1.segments")
        val reopened = MemoryDeliveryLedger(settings, segmentSize = 2)
        reopened.append(listOf(delivery(62 * day, "f")))
        assertEquals(6L, reopened.counts.value.total)
        assertEquals(listOf("c", "d", "e", "f"), reopened.all().map { it.nodeId })
    }

    @Test
    fun aLostSegmentCountDoesNotStartTheLedgerOverOnWhatItHolds(): Unit = runBlocking {
        for (count in listOf(null, "not a number")) {
            val settings = MapSettings()
            fun delivery(node: String) = MemoryDelivery(1L, "run", "task", node, MemoryOrigin.Lineage, MemoryDeliveryLevel.Phrase)
            MemoryDeliveryLedger(settings, segmentSize = 2).append(listOf("a", "b", "c").map(::delivery))
            if (count == null) settings.remove("aive.memory.deliveries.v1.segments") else settings.putString("aive.memory.deliveries.v1.segments", count)
            val reopened = MemoryDeliveryLedger(settings, segmentSize = 2)
            reopened.append(listOf(delivery("d"), delivery("e")))
            assertEquals(listOf("a", "b", "c", "d", "e"), reopened.all().map { it.nodeId })
        }
    }
}
