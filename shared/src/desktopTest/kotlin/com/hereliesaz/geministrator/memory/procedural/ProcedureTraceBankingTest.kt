package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.rustMemoryStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryRuntimeBridge
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProcedureTraceBankingTest {
    private fun trace() = ProcedureTrace(
        workflowId = "workflow",
        projectId = "project",
        taskRunId = "run-task",
        taskDefinitionId = "task",
        attempt = 1,
        phase = ProcedureTracePhase.Reconcile,
        executorKind = "TestRunner",
        outcome = ProcedureTraceOutcome.Completed,
        artifactKinds = listOf("TestResult"),
        artifactCount = 1,
        recordedAtEpochMillis = 42L,
    )

    @Test
    fun optInRecordsProvenanceButDeduplicatesTerminalReconcilesAndRestarts() = runBlocking {
        val store = rustMemoryStore()
        val banks = rustMemoryBanks(mapOf("workflow" to store))
        val lineage = MemoryLineage()
        val procedures = ProcedureBankCatalog(lineage)
        val settings = MemoryLayerSettingsStore(MapSettings())
        val scope = CoroutineScope(Dispatchers.Unconfined)
        fun controller() = MemoryLayerController(
            banks = banks,
            procedureCatalog = procedures,
            lineage = lineage,
            settingsStore = settings,
            engineProvider = object : MemoryEngineProvider {},
            scope = scope,
            nowEpochMillis = { 1000L },
        )
        val first = controller()
        first.drainHeld = true
        first.procedureTraceSink.record(trace())
        first.procedureTraceSink.record(trace())
        assertEquals(1, store.read().episodes.size)
        assertEquals(1, procedures.own("workflow").read().traces.size)
        val entry = store.read().episodes.single()
        assertEquals("workflow", entry.workflowRunId)
        assertEquals("project", entry.projectId)
        assertEquals("run-task", entry.taskRunId)
        assertEquals("task", entry.taskDefinitionId)
        assertEquals("executor:run-task:1", entry.sourceSessionId)
        assertTrue(entry.userPrompt.contains("Verification: unknown"))
        assertFalse(entry.userPrompt.contains("sensitive"))

        val restarted = controller()
        restarted.procedureTraceSink.record(trace())
        assertEquals(1, procedures.own("workflow").read().traces.size)
        assertEquals(1, store.read().episodes.size)
        assertEquals(1, store.read().queue.size)
    }

    @Test
    fun detachRestoresNoOpBridge() = runBlocking {
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        val old = MemoryRuntimeBridge.procedureTraceSink
        try {
            controller.attach()
            assertTrue(MemoryRuntimeBridge.procedureTraceSink === controller.procedureTraceSink)
            controller.detach()
            assertFalse(MemoryRuntimeBridge.procedureTraceSink === controller.procedureTraceSink)
        } finally {
            MemoryRuntimeBridge.procedureTraceSink = old
        }
    }
}
